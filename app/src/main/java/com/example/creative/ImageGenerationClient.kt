package com.example.creative

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import kotlin.random.Random

sealed interface ImageGenerationResult {
    data class Success(val file: File) : ImageGenerationResult
    data class Failure(val message: String) : ImageGenerationResult
}

/**
 * Clean-room Pollinations image client for Surge.
 *
 * Only the public API *facts* (endpoint shape, query params documented in
 * Pollinations' terms) are used - no donor code is copied (GPL). Timeouts,
 * cancellation, size validation and private-file storage are Surge-native.
 */
object ImageGenerationClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    fun buildUrl(prompt: String, width: Int, height: Int, seed: Int, model: String?): String {
        return buildLegacyUrl(prompt, width, height, seed, model)
    }

    internal fun buildLegacyUrl(prompt: String, width: Int, height: Int, seed: Int, model: String?): String {
        val base = "https://image.pollinations.ai/prompt/".toHttpUrlOrNull()
            ?.newBuilder()
            ?.addPathSegment(prompt.take(1500))
            ?.addQueryParameter("width", width.coerceIn(256, 2048).toString())
            ?.addQueryParameter("height", height.coerceIn(256, 2048).toString())
            ?.addQueryParameter("seed", seed.toString())
            ?.addQueryParameter("nologo", "true")
            ?.addQueryParameter("nofeed", "true")
        if (!model.isNullOrBlank() && model != "default") {
            base?.addQueryParameter("model", model)
        }
        return base?.build()?.toString()
            ?: "https://image.pollinations.ai/prompt/${prompt.take(200)}"
    }

    internal fun buildAuthenticatedUrl(prompt: String, width: Int, height: Int, seed: Int, model: String?): String {
        val base = "https://gen.pollinations.ai/image/".toHttpUrlOrNull()
            ?.newBuilder()
            ?.addPathSegment(prompt.take(1500))
            ?.addQueryParameter("width", width.coerceIn(256, 2048).toString())
            ?.addQueryParameter("height", height.coerceIn(256, 2048).toString())
            ?.addQueryParameter("seed", seed.toString())
            ?.addQueryParameter("nologo", "true")
            ?.addQueryParameter("nofeed", "true")
        val chosenModel = model?.takeIf { it.isNotBlank() && it != "default" } ?: "flux"
        base?.addQueryParameter("model", chosenModel)
        return base?.build()?.toString()
            ?: "https://gen.pollinations.ai/image/${prompt.take(200)}"
    }

    suspend fun generate(
        context: Context,
        request: CreativeRequest.Image,
        apiKey: String? = null
    ): ImageGenerationResult = withContext(Dispatchers.IO) {
        val imagesDir = File(context.filesDir, "generated_images").apply { if (!exists()) mkdirs() }
        val seed = request.seed ?: Random.nextInt(1, 9999999)
        val key = apiKey?.trim().orEmpty()
        val url = if (key.isNotBlank()) {
            buildAuthenticatedUrl(request.prompt, request.width, request.height, seed, request.model)
        } else {
            buildLegacyUrl(request.prompt, request.width, request.height, seed, request.model)
        }
        try {
            val builder = Request.Builder().url(url).get()
                .header("User-Agent", "SurgeAI/1.0")
            if (key.isNotBlank()) {
                builder.header("Authorization", "Bearer $key")
            }
            client.executeCancellable(builder.build()).use { response ->
                val bodyBytes = response.body?.bytes() ?: ByteArray(0)
                if (!response.isSuccessful) {
                    val detail = bodyBytes.toString(Charsets.UTF_8).take(500)
                    Log.w("ImageGen", "HTTP ${response.code}")
                    return@withContext ImageGenerationResult.Failure(friendlyImageError(response.code, detail, key.isNotBlank()))
                }
                if (bodyBytes.size < 1024) {
                    return@withContext ImageGenerationResult.Failure("The image service returned an empty image. Please try again.")
                }
                val bitmap = BitmapFactory.decodeByteArray(bodyBytes, 0, bodyBytes.size)
                    ?: return@withContext ImageGenerationResult.Failure("The image service returned an unreadable file. Please try again.")
                val file = File(imagesDir, "img_${System.currentTimeMillis()}.png")
                FileOutputStream(file).use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 95, it) }
                if (!bitmap.isRecycled) bitmap.recycle()
                ImageGenerationResult.Success(file)
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            rethrowIfCancelled()
            Log.e("ImageGen", "download failed", e)
            ImageGenerationResult.Failure("Couldn't reach the image service. Check your connection and try again.")
        }
    }

    internal fun friendlyImageError(code: Int, body: String, usedKey: Boolean): String {
        val parsed = parseError(body)
        val combined = "${parsed.code} ${parsed.message} $body".lowercase()
        return when {
            code == 401 || "unauthorized" in combined || "valid api key" in combined -> {
                "That Pollinations key didn't work for image generation. Check it in Settings > Creative, or remove it to use the free image route."
            }
            code == 402 || "free_limit" in combined || "out of pollen" in combined || "payment" in combined -> {
                if (usedKey) {
                    "Your Pollinations account is out of Pollen for image generation. Top up at enter.pollinations.ai and try again."
                } else {
                    "The free image limit was reached. Wait a moment and try again, or add a Pollinations API key in Settings > Creative for more reliable image generation."
                }
            }
            code == 429 || "rate limit" in combined || "too many" in combined || "retry after" in combined -> {
                "Image generation is rate-limited right now. Wait a moment and try again."
            }
            code == 400 -> "The image service rejected that request. Try a shorter or simpler prompt."
            code >= 500 -> "The image service is temporarily unavailable. Please try again in a moment."
            else -> "I couldn't create that image (HTTP $code). Please try again."
        }
    }

    private data class ParsedError(val code: String = "", val message: String = "")

    private fun parseError(body: String): ParsedError {
        return try {
            val root = JSONObject(body)
            val err = root.optJSONObject("error")
            ParsedError(
                code = err?.optString("code").orEmpty().ifBlank { root.optString("code") },
                message = err?.optString("message").orEmpty().ifBlank { root.optString("message") }
            )
        } catch (_: Exception) {
            ParsedError()
        }
    }
}
