package com.example.creative

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Direct Agnes cloud backend: uses the user's own Agnes API key, like picture
 * generation — no self-hosted server needed. Works anywhere the phone has
 * internet.
 *
 * Upstream contract (verified against Agnes 7.x `core/api/agnes_video.py`):
 *
 *   POST https://apihub.agnes-ai.com/v1/videos
 *     Authorization: Bearer KEY, JSON {model, prompt, width, height,
 *     num_frames, frame_rate} (v2.0 duration presets below)
 *     -> 200 { "video_id": "..." } (429 backoff; 401 bad key;
 *        queue-full codes need waiting, not failing)
 *   GET https://apihub.agnes-ai.com/agnesapi?video_id={id}, Bearer
 *     -> { "status": "...", "progress": 0..100-or-0..1,
 *          "video_url"|"url"|"remixed_from_video_id"|"data".video_url,
 *          "error": {"code","message"} }
 *     (404 = not yet visible, keep polling; completed/failed terminal)
 *
 * Privacy: the key is stored encrypted on-device (never in chat, logs, or
 * backups) and sent only to Agnes over HTTPS as a Bearer header.
 */
class DirectAgnesClient(
    private val apiKey: String,
    private val model: String = "agnes-video-v2.0",
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()
) : VideoBackend {

    /** Last failure detail for chat-facing mapping, if any. */
    @Volatile var lastError: String? = null
        private set

    override fun generateAndDownload(
        context: Context,
        request: CreativeRequest.Video
    ): Flow<CreativeResult> = flow {
        emit(CreativeResult.Progress(0f, "Starting video…"))
        val videoId = submit(request)
        if (videoId == null) {
            emit(CreativeResult.Failed(friendlyDirectError(lastError)))
            return@flow
        }
        var waitMs = 20_000L
        var polls = 0
        var failures = 0
        var elapsedMs = 0L
        val timeoutMs = 30L * 60 * 1000
        while (elapsedMs < timeoutMs) {
            delay(waitMs)
            elapsedMs += waitMs
            polls++
            val poll = poll(videoId)
            if (poll == null) {
                failures++
                if (failures >= 10) {
                    emit(CreativeResult.Failed("Lost contact with Agnes. Please try again."))
                    return@flow
                }
                waitMs = nextInterval(polls)
                continue
            }
            failures = 0
            val (status, progress, message, videoUrl) = poll
            when (status) {
                "completed" -> {
                    val file = downloadUrl(context, videoId, videoUrl)
                    if (file != null) emit(CreativeResult.VideoReady(file.absolutePath))
                    else emit(CreativeResult.Failed("Video finished but the download failed."))
                    return@flow
                }
                "failed" -> {
                    emit(CreativeResult.Failed(message.ifBlank { "Video generation failed." }))
                    return@flow
                }
                else -> emit(
                    CreativeResult.Progress(
                        progress.coerceIn(0f, 0.99f),
                        message.ifBlank { "Generating…" }
                    )
                )
            }
            waitMs = nextInterval(polls)
        }
        emit(CreativeResult.Failed("Video generation timed out."))
    }

    private suspend fun submit(request: CreativeRequest.Video): String? = withContext(Dispatchers.IO) {
        lastError = null
        // 429 backoff: 30s, 60s, 90s (mirrors upstream retry pacing, capped).
        repeat(3) { attempt ->
            try {
                val (frames, rate) = frameConfig(request.durationSec)
                val payload = submitPayload(
                    model = model,
                    prompt = request.prompt.take(5000),
                    width = request.width.coerceIn(256, 2048),
                    height = request.height.coerceIn(256, 2048),
                    numFrames = frames,
                    frameRate = rate
                )
                val req = Request.Builder().url("$API_BASE/videos")
                    .post(payload.toJsonBody())
                    .header("Authorization", "Bearer $apiKey")
                    .header("User-Agent", "SurgeAI/1.0")
                    .build()
                client.executeCancellable(req).use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (resp.code == 429) {
                        lastError = "HTTP 429: rate limited"
                        return@repeat
                    }
                    if (!resp.isSuccessful) {
                        val (code, msg) = upstreamError(body, resp.code)
                        lastError = "HTTP ${resp.code}: ${msg.ifBlank { code }}"
                        Log.w("VideoGen", "direct submit failed: $lastError")
                        return@withContext null
                    }
                    return@withContext parseSubmitId(body).also {
                        if (it == null) lastError = "HTTP ${resp.code}: unexpected response"
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                rethrowIfCancelled()
                lastError = e.message ?: e.javaClass.simpleName
                Log.e("VideoGen", "direct submit failed", e)
                return@withContext null
            }
            delay(30_000L * (attempt + 1))
        }
        null
    }

    internal data class PollState(
        val status: String,
        val progress: Float,
        val message: String,
        val videoUrl: String?
    )

    private suspend fun poll(videoId: String): PollState? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url("$API_ROOT/agnesapi?video_id=$videoId").get()
                .header("Authorization", "Bearer $apiKey")
                .header("User-Agent", "SurgeAI/1.0")
                .build()
            client.executeCancellable(req).use { resp ->
                if (resp.code == 404) return@withContext null // not yet visible
                if (!resp.isSuccessful) return@withContext null
                parsePollState(resp.body?.string().orEmpty())
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            rethrowIfCancelled()
            null
        }
    }

    private suspend fun downloadUrl(context: Context, videoId: String, url: String?): File? =
        withContext(Dispatchers.IO) {
            if (url.isNullOrBlank()) return@withContext null
            val dir = File(context.filesDir, "generated_videos").apply { if (!exists()) mkdirs() }
            val file = File(dir, "vid_${videoId}_${System.currentTimeMillis()}.mp4")
            try {
                val req = Request.Builder().url(url).get()
                    .header("User-Agent", "SurgeAI/1.0").build()
                client.executeCancellable(req).use { resp ->
                    if (!resp.isSuccessful) return@withContext null
                    val body = resp.body ?: return@withContext null
                    file.outputStream().use { out -> body.byteStream().copyTo(out) }
                    if (file.length() < 1024) { file.delete(); return@withContext null }
                    file
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                rethrowIfCancelled()
                Log.e("VideoGen", "direct download failed", e)
                file.delete()
                null
            }
        }

    companion object {
        const val API_BASE = "https://apihub.agnes-ai.com/v1"
        const val API_ROOT = "https://apihub.agnes-ai.com"
        private val JSON = "application/json; charset=utf-8".toMediaType()
        private fun String.toJsonBody() = toRequestBody(JSON)

        /** v2.0 duration presets: seconds -> (num_frames, frame_rate). */
        val FRAME_PRESETS = mapOf(
            5 to Pair(121, 24),
            10 to Pair(241, 24),
            15 to Pair(361, 24),
            18 to Pair(409, 24),
            20 to Pair(409, 22)
        )

        fun frameConfig(requestedSec: Int): Pair<Int, Int> {
            val snapped = VideoGenerationClient.VALID_DURATIONS
                .minByOrNull { kotlin.math.abs(it - requestedSec.coerceIn(4, 20)) } ?: 5
            return FRAME_PRESETS[snapped] ?: Pair(121, 24)
        }

        /** Adaptive poll pacing: 20s base, +5s per 5 polls, capped at 60s. */
        fun nextInterval(polls: Int): Long =
            (20_000L + (polls / 5) * 5_000L).coerceAtMost(60_000L)

        /** Minimal JSON readers (org.json is a stub in JVM unit tests). */
        private fun jsonString(body: String, key: String): String? =
            Regex(""""$key"\s*:\s*"((?:[^"\\]|\\.)*)"""").find(body)
                ?.groupValues?.getOrNull(1)

        private fun jsonNumber(body: String, key: String): Double? =
            Regex(""""$key"\s*:\s*(-?\d+(?:\.\d+)?)""").find(body)
                ?.groupValues?.getOrNull(1)?.toDoubleOrNull()

        internal fun submitPayload(
            model: String,
            prompt: String,
            width: Int,
            height: Int,
            numFrames: Int,
            frameRate: Int
        ): String =
            """{"model":"$model","prompt":${quote(prompt)},"width":$width,"height":$height,"num_frames":$numFrames,"frame_rate":$frameRate}"""

        private fun quote(s: String): String = buildString {
            append('"')
            for (c in s) when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
            }
            append('"')
        }

        /** 200 submit body -> video id, else null. Pure, unit-tested. */
        internal fun parseSubmitId(body: String): String? = try {
            (jsonString(body, "video_id")
                ?: jsonString(body, "task_id")
                ?: jsonString(body, "id"))?.ifBlank { null }
        } catch (_: Exception) { null }

        /**
         * Upstream error body -> (code, message). Handles {"code","message"}
         * and {"error": {"code","message"}} shapes. Pure, unit-tested.
         */
        internal fun upstreamError(body: String, httpCode: Int): Pair<String, String> {
            if (body.isBlank()) return Pair("", "HTTP $httpCode")
            return try {
                val errObj = Regex(""""error"\s*:\s*\{([^}]*)\}"""").find(body)?.groupValues?.getOrNull(1).orEmpty()
                val code = jsonString(body, "code") ?: jsonString(errObj, "code").orEmpty()
                var message = jsonString(body, "message") ?: jsonString(errObj, "message").orEmpty()
                if (message.isBlank() && httpCode == 401) message = "invalid key"
                Pair(code, message)
            } catch (_: Exception) { Pair("", body.take(160)) }
        }

        /**
         * Poll body -> (status, progress 0..1, message, videoUrl?).
         * Progress arrives as 0..100 or 0..1 upstream — normalized here.
         * Pure, unit-tested.
         */
        internal fun parsePollState(body: String): PollState? = try {
            if (body.isBlank() || !body.trimStart().startsWith("{")) null
            else {
                val status = (jsonString(body, "status") ?: "running").lowercase().ifBlank { "running" }
                val raw = jsonNumber(body, "progress") ?: jsonNumber(body, "internal_progress") ?: 0.0
                val progress = (if (raw > 1.0) raw / 100.0 else raw).toFloat().coerceIn(0f, 1f)
                val errObj = Regex(""""error"\s*:\s*\{([^}]*)\}"""").find(body)?.groupValues?.getOrNull(1).orEmpty()
                var message = jsonString(body, "message").orEmpty()
                if (message.isBlank()) message = jsonString(errObj, "message").orEmpty()
                val videoUrl = jsonString(body, "remixed_from_video_id")
                    ?: jsonString(body, "video_url")
                    ?: jsonString(body, "url")
                    ?: Regex(""""data"\s*:\s*\{([^}]*)\}"""").find(body)
                        ?.groupValues?.getOrNull(1)?.let { jsonString(it, "video_url") ?: jsonString(it, "url") }
                PollState(status, progress, message, videoUrl?.ifBlank { null })
            }
        } catch (_: Exception) { null }

        /** Chat-facing mapping for direct-mode failures. Pure, unit-tested. */
        fun friendlyDirectError(detail: String?): String {
            val d = detail.orEmpty()
            return when {
                "401" in d || "invalid key" in d.lowercase() ->
                    "That Agnes key didn't work. Check it on platform.agnes-ai.com and try again."
                "429" in d ->
                    "Agnes is rate-limiting right now. Wait a minute and try again."
                "queue" in d.lowercase() ->
                    "Agnes is busy. Try again in a little while."
                else -> "Couldn't start video generation."
            }
        }
    }
}
