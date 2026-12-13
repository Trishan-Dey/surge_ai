package com.example.creative

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/**
 * Pollinations video backend: the closest thing to "picture generation for
 * video" — a single GET that returns MP4 bytes. Unlike pictures it is NOT
 * keyless: all gen.pollinations.ai generation calls need a key from
 * enter.pollinations.ai (video models bill Pollen).
 *
 * Contract (verified against the public Pollinations docs):
 *
 *   GET https://gen.pollinations.ai/video/{prompt}?model=veo&duration=4
 *       [&aspectRatio=16:9][&seed=..][&nologo=true][&private=true]
 *     Authorization: Bearer KEY (header — never the ?key= variant, so the
 *     key stays out of URLs, logs and caches)
 *     -> video/mp4 bytes (models: veo, veo-1080p, seedance-pro, seedance-2.0,
 *        wan, wan-fast, wan-pro, …, nova-reel; durations vary per model)
 *   Errors are JSON {status, error: {code, message}}:
 *     401 bad key, 402 out of pollen, 400 bad params.
 *
 * Privacy: same handling as the Agnes key — encrypted at rest, HTTPS only.
 */
class PollinationsVideoClient(
    private val apiKey: String,
    private val model: String = "veo",
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.MINUTES)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()
) : VideoBackend {

    override fun generateAndDownload(
        context: Context,
        request: CreativeRequest.Video
    ): Flow<CreativeResult> = flow {
        emit(CreativeResult.Progress(0f, "Starting video…"))
        // A single GET does submit + wait server-side; the long read timeout
        // covers generation. Progress stays indeterminate until bytes arrive.
        emit(CreativeResult.Progress(0.1f, "Generating…"))
        val file = download(context, request)
        if (file != null) emit(CreativeResult.VideoReady(file.absolutePath))
        else emit(CreativeResult.Failed(friendlyPollinationsError(lastError)))
    }

    @Volatile private var lastError: String? = null

    private suspend fun download(context: Context, request: CreativeRequest.Video): File? =
        withContext(Dispatchers.IO) {
            lastError = null
            val dir = File(context.filesDir, "generated_videos").apply { if (!exists()) mkdirs() }
            val seed = Random.nextInt(1, 9999999)
            val url = buildUrl(request.prompt, model, request.durationSec, seed)
                ?: return@withContext null
            val file = File(dir, "vid_pollinations_${System.currentTimeMillis()}.mp4")
            try {
                val httpRequest = Request.Builder().url(url).get()
                    .header("Authorization", "Bearer $apiKey")
                    .header("User-Agent", "SurgeAI/1.0")
                    .build()
                client.executeCancellable(httpRequest).use { resp ->
                    if (!resp.isSuccessful) {
                        lastError = "HTTP ${resp.code}"
                        Log.w("VideoGen", "pollinations video failed: $lastError")
                        return@withContext null
                    }
                    val body = resp.body ?: return@withContext null
                    val contentType = body.contentType()?.toString().orEmpty()
                    if (contentType.contains("json")) {
                        lastError = "HTTP ${resp.code}: ${body.string().take(160)}"
                        return@withContext null
                    }
                    file.outputStream().use { out -> body.byteStream().copyTo(out) }
                    if (file.length() < 1024) { file.delete(); return@withContext null }
                    // Sanity: must look like an mp4 (ftyp box) rather than an
                    // error page saved as bytes.
                    if (!looksLikeMp4(file)) { file.delete(); return@withContext null }
                    file
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                rethrowIfCancelled()
                lastError = e.message ?: e.javaClass.simpleName
                Log.e("VideoGen", "pollinations download failed", e)
                file.delete()
                null
            }
        }

    companion object {
        /** veo clips come in 4/6/8s — snap so the server never 400s. */
        val VALID_DURATIONS = listOf(4, 6, 8)

        fun snapDuration(requestedSec: Int): Int {
            val clamped = requestedSec.coerceIn(2, 10)
            return VALID_DURATIONS.minByOrNull { kotlin.math.abs(it - clamped) } ?: 4
        }

        fun buildUrl(prompt: String, model: String, durationSec: Int, seed: Int): String? =
            "https://gen.pollinations.ai/video/".toHttpUrlOrNull()
                ?.newBuilder()
                ?.addPathSegment(prompt.take(1500))
                ?.addQueryParameter("model", model.ifBlank { "veo" })
                ?.addQueryParameter("duration", snapDuration(durationSec).toString())
                ?.addQueryParameter("seed", seed.toString())
                ?.addQueryParameter("nologo", "true")
                ?.addQueryParameter("private", "true")
                ?.build()?.toString()

        internal fun looksLikeMp4(file: File): Boolean = try {
            file.inputStream().use { input ->
                val header = ByteArray(12)
                if (input.read(header) < 12) return false
                // 'ftyp' box at offset 4 in a valid mp4.
                header[4] == 'f'.code.toByte() && header[5] == 't'.code.toByte() &&
                    header[6] == 'y'.code.toByte() && header[7] == 'p'.code.toByte()
            }
        } catch (_: Exception) { false }

        /** Chat-facing mapping. Pure, unit-tested. */
        fun friendlyPollinationsError(detail: String?): String {
            val d = detail.orEmpty()
            return when {
                "401" in d -> "That Pollinations key didn't work. Check it on enter.pollinations.ai and try again."
                "402" in d -> "Out of Pollen for video. Top up at enter.pollinations.ai and try again."
                "400" in d -> "Pollinations rejected that request. Try a shorter prompt."
                else -> "Couldn't create that video. Please try again."
            }
        }
    }
}
