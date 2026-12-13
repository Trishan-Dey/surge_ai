package com.example.creative

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Surge Video Generation client.
 *
 * Speaks the real Agnes 7.x contract (field names verified against
 * `web/routes/task_creation_routes.py`, `task_routes.py`, `video_routes.py`):
 *
 *   POST {base}/api/tasks/simple
 *     (multipart: prompt, mode=t2v, duration in {5,10,15,18,20},
 *      video_width, video_height)
 *     -> { "ok": true, "task_id": "...", "dir_name": "..." }
 *     (400 = server has no Agnes API key yet; 422 = bad duration/mode)
 *   GET  {base}/api/tasks/{id}
 *     -> { "status": "pending|queued|running|completed|failed",
 *          "current_progress": 0..1, "current_message": "..." }
 *   GET  {base}/api/video/{id} -> video/mp4 bytes (404 until done)
 *   GET  {base}/api/config -> server info; non-empty "api_key" means a key is set
 *
 * The UI must never freeze: this exposes a cold [Flow] of [CreativeResult]
 * (progress -> ready/failed) backed by polling with backoff. Files land in
 * app-private storage and integrate with Surge's Library via metadata.
 */
class VideoGenerationClient(
    private val baseUrl: String,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()
) : VideoBackend {

    /**
     * Full job: submit, poll to completion, download to app-private storage.
     * Emits [CreativeResult.Progress] along the way, then exactly one
     * terminal [CreativeResult.VideoReady] / [CreativeResult.Failed].
     * The polling delays are cancellation points, so chat "Stop" aborts the
     * wait; the file lands under filesDir/generated_videos for Library/chat.
     */
    override fun generateAndDownload(
        context: Context,
        request: CreativeRequest.Video
    ): Flow<CreativeResult> = flow {
        emit(CreativeResult.Progress(0f, "Starting video…"))
        val taskId = submit(request)
        if (taskId == null) {
            val why = submitError?.let { " ($it)" }.orEmpty()
            emit(CreativeResult.Failed("Couldn't start video generation$why"))
            return@flow
        }
        var waitMs = 5000L
        var elapsedMs = 0L
        val timeoutMs = 30L * 60 * 1000
        while (elapsedMs < timeoutMs) {
            delay(waitMs)
            elapsedMs += waitMs
            val state = poll(taskId)
            if (state == null) {
                waitMs = (waitMs * 1.3).toLong().coerceAtMost(30_000L)
                continue
            }
            val (status, progress, message) = state
            when (status) {
                "completed" -> {
                    val file = download(context, taskId)
                    if (file != null) emit(CreativeResult.VideoReady(file.absolutePath))
                    else emit(CreativeResult.Failed("Video finished but the download failed."))
                    return@flow
                }
                "failed" -> {
                    emit(CreativeResult.Failed(message.ifBlank { "Video generation failed." }))
                    return@flow
                }
                else -> emit(CreativeResult.Progress(progress.coerceIn(0f, 0.99f), message.ifBlank { "Generating…" }))
            }
            waitMs = (waitMs * 1.2).toLong().coerceAtMost(30_000L)
        }
        emit(CreativeResult.Failed("Video generation timed out."))
    }

    suspend fun download(context: Context, taskId: String): File? = withContext(Dispatchers.IO) {        val dir = File(context.filesDir, "generated_videos").apply { if (!exists()) mkdirs() }
        val file = File(dir, "vid_${taskId}_${System.currentTimeMillis()}.mp4")
        try {
            val req = Request.Builder().url("$baseUrl/api/video/$taskId").get().build()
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
            Log.e("VideoGen", "download failed", e)
            file.delete()
            null
        }
    }

    /** Last submit failure detail (HTTP code + server message), if any. */
    @Volatile var submitError: String? = null
        private set

    private suspend fun submit(request: CreativeRequest.Video): String? = withContext(Dispatchers.IO) {
        submitError = null
        try {
            val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("prompt", request.prompt.take(5000))
                .addFormDataPart("mode", "t2v")
                .addFormDataPart("duration", snapDuration(request.durationSec).toString())
                .addFormDataPart("video_width", request.width.coerceIn(256, 2048).toString())
                .addFormDataPart("video_height", request.height.coerceIn(256, 2048).toString())
                .build()
            val req = Request.Builder().url("$baseUrl/api/tasks/simple").post(body).build()
            client.executeCancellable(req).use { resp ->
                val payload = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    submitError = "HTTP ${resp.code}: ${errorDetail(payload)}"
                    Log.w("VideoGen", "submit failed: $submitError")
                    return@withContext null
                }
                parseSubmitResponse(payload).also {
                    if (it == null) submitError = "HTTP ${resp.code}: unexpected response"
                }
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            rethrowIfCancelled()
            submitError = e.message ?: e.javaClass.simpleName
            Log.e("VideoGen", "submit failed", e)
            null
        }
    }

    private suspend fun poll(taskId: String): Triple<String, Float, String>? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url("$baseUrl/api/tasks/$taskId").get().build()
            client.executeCancellable(req).use { resp ->
                if (!resp.isSuccessful) return@withContext null
                parseTaskState(resp.body?.string().orEmpty())
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            rethrowIfCancelled()
            null
        }
    }

    companion object {
        val JSON = "application/json; charset=utf-8".toMediaType()
        fun String.toJsonBody() = toRequestBody(JSON)

        /** Agnes v2.0 accepted durations — anything else is rejected with 422. */
        val VALID_DURATIONS = listOf(5, 10, 15, 18, 20)

        /** Snap to the nearest accepted duration so the server never 422s. */
        fun snapDuration(requestedSec: Int): Int {
            val clamped = requestedSec.coerceIn(4, 20)
            return VALID_DURATIONS.minByOrNull { kotlin.math.abs(it - clamped) } ?: 5
        }

        /** {"ok": true, "task_id": "..."} -> id, else null. Pure, unit-tested. */
        internal fun parseSubmitResponse(body: String): String? = try {
            if (jsonBool(body, "ok") == false) null
            else (jsonString(body, "task_id") ?: jsonString(body, "id"))?.ifBlank { null }
        } catch (_: Exception) { null }

        /**
         * Full Agnes state dump -> (status, progress 0..1, message).
         * Status is lowercased ("completed"/"failed" drive the flow).
         * Pure, unit-tested.
         */
        internal fun parseTaskState(body: String): Triple<String, Float, String>? = try {
            if (body.isBlank() || !body.trimStart().startsWith("{")) null
            else {
                val status = (jsonString(body, "status") ?: "running").lowercase().ifBlank { "running" }
                val progress = (jsonNumber(body, "current_progress")
                    ?: jsonNumber(body, "progress") ?: 0.0).toFloat().coerceIn(0f, 1f)
                val msg = jsonString(body, "current_message") ?: jsonString(body, "message") ?: ""
                Triple(status, progress, msg)
            }
        } catch (_: Exception) { null }

        /** FastAPI error shape {"detail": "..."} -> detail, else truncated body. */
        internal fun errorDetail(body: String): String = try {
            jsonString(body, "detail")?.ifBlank { null } ?: body.take(160)
        } catch (_: Exception) { body.take(160) }

        // Minimal JSON field readers. Deliberately dependency-free: org.json
        // is an unimplemented stub in local JVM unit tests, so anything the
        // parsers above touch must not rely on it. Good enough for the small,
        // known Agnes shapes (not a general JSON parser).
        private fun jsonString(body: String, key: String): String? =
            Regex(""""$key"\s*:\s*"((?:[^"\\]|\\.)*)"""").find(body)
                ?.groupValues?.getOrNull(1)

        private fun jsonBool(body: String, key: String): Boolean? =
            Regex(""""$key"\s*:\s*(true|false)""").find(body)
                ?.groupValues?.getOrNull(1)?.toBoolean()

        private fun jsonNumber(body: String, key: String): Double? =
            Regex(""""$key"\s*:\s*(-?\d+(?:\.\d+)?)""").find(body)
                ?.groupValues?.getOrNull(1)?.toDoubleOrNull()

        /**
         * Never surface raw transport errors in chat: 400 almost always means
         * the server has no Agnes API key configured; 422 a rejected request.
         */
        fun friendlyError(message: String): String = when {
            "HTTP 400" in message ->
                "The video server has no Agnes API key yet. Open its Web UI, add your key, then try again."
            "HTTP 422" in message ->
                "The video server rejected that request. Try a shorter prompt."
            else -> message
        }
    }
}
