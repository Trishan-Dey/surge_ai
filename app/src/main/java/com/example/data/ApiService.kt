package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.example.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import kotlin.random.Random

object ApiService {
    private const val TAG = "ApiService"

    /** Machine-readable failure classes for provider errors. */
    enum class ProviderErrorKind(val label: String) {
        NETWORK("Connection problem"),
        AUTH("Authentication required"),
        TIMEOUT("Timed out"),
        INVALID_REQUEST("Invalid request"),
        SERVICE_UNAVAILABLE("Provider unavailable"),
        UNKNOWN("Couldn't complete")
    }

    /** Thrown when a provider (after the automatic Gemini fallback) fails. */
    class ProviderException(
        val provider: String,
        val kind: ProviderErrorKind,
        detail: String?
    ) : Exception(detail)

    /** Best-effort classification of transport/API failures into [ProviderErrorKind]. */
    fun classifyProviderError(e: Exception): ProviderErrorKind {
        val msg = ((e.message ?: "") + " " + (e.cause?.message ?: "")).lowercase()
        return when {
            e is java.net.UnknownHostException || e is java.net.NoRouteToHostException ||
                e is java.net.ConnectException || "unable to resolve host" in msg -> ProviderErrorKind.NETWORK
            e is java.net.SocketTimeoutException || e is java.util.concurrent.TimeoutException ||
                "timeout" in msg || "timed out" in msg -> ProviderErrorKind.TIMEOUT
            "401" in msg || "403" in msg || "api key is missing" in msg ||
                ("invalid" in msg && "key" in msg) || "unauthorized" in msg ||
                "authentication" in msg -> ProviderErrorKind.AUTH
            "400" in msg || "422" in msg -> ProviderErrorKind.INVALID_REQUEST
            "429" in msg || "500" in msg || "502" in msg || "503" in msg ||
                "529" in msg || "http" in msg || "overloaded" in msg -> ProviderErrorKind.SERVICE_UNAVAILABLE
            else -> ProviderErrorKind.UNKNOWN
        }
    }
    
    // Cloud Provider Gateways
    private const val URL_GEMINI = "https://generativelanguage.googleapis.com"
    private const val URL_OPENAI = "https://api.openai.com/v1/chat/completions"
    private const val URL_CLAUDE = "https://api.anthropic.com/v1/messages"
    private const val URL_GROQ = "https://api.groq.com/openai/v1/chat/completions"
    private const val URL_OPENROUTER = "https://openrouter.ai/api/v1/chat/completions"

    private val client = OkHttpClient.Builder()
        .connectTimeout(60, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    /**
     * Unified interface for all cloud AI providers with automatic failover.
     */
    suspend fun generateContent(
        provider: String,
        prompt: String,
        systemInstruction: String? = null,
        userApiKey: String? = null,
        modelName: String,
        history: List<ChatMessage> = emptyList(),
        webSearchEnabled: Boolean = false,
        imagePath: String? = null
    ): GeminiResponse {
        
        // 1. Input Validation
        if (prompt.isBlank()) {
            return GeminiResponse(text = "Please type a message first.")
        }
        if (modelName.isBlank()) {
            return GeminiResponse(text = "Something's not set up correctly. Please check your model selection in Settings.")
        }

        // 2. Easter Egg Interceptor
        val easterEgg = EasterEggManager.getResponse(prompt)
        if (easterEgg != null) {
            // Never log the prompt itself — logcat is readable outside the app.
            Log.d(TAG, "Easter egg triggered.")
            return GeminiResponse(text = easterEgg)
        }

        // 3. Provider Routing & Failover Logic
        try {
            return generateFromProvider(
                provider = provider,
                prompt = prompt,
                systemInstruction = systemInstruction,
                apiKey = userApiKey ?: "",
                modelName = modelName,
                history = history,
                webSearchEnabled = webSearchEnabled,
                imagePath = imagePath
            )
        } catch (e: Exception) {
            // The technical reason stays in Logcat for debugging; the person
            // never needs to see "Transmission failed on all gateways" or a
            // raw exception message \u2014 that's exactly the kind of
            // developer-facing text the redesign asks to remove.
            Log.e(TAG, "Primary provider $provider failed: ${e.localizedMessage}. Attempting fallback...", e)
            
            // Automatic Fallback to Google Gemini
            if (provider != "Google Gemini") {
                try {
                    val fallbackModel = "gemini-3.5-flash"
                    Log.d(TAG, "Falling back to Google Gemini ($fallbackModel)...")
                    val result = generateFromProvider(
                        provider = "Google Gemini",
                        prompt = prompt,
                        systemInstruction = systemInstruction,
                        apiKey = "", // Use default BuildConfig key
                        modelName = fallbackModel,
                        history = history,
                        webSearchEnabled = webSearchEnabled,
                        imagePath = imagePath
                    )
                    return result
                } catch (fallbackEx: Exception) {
                    Log.e(TAG, "Fallback also failed", fallbackEx)
                }
            }
            // Both attempts failed: throw a typed error (instead of a generic
            // success-text) so callers can show which provider failed and why,
            // with working Retry / switch-provider actions.
            throw ProviderException(provider, classifyProviderError(e), e.localizedMessage)
        }
    }

    /**
     * Streamed counterpart of [generateContent]. Instead of waiting for the
     * whole response, each provider is called with server-side streaming and
     * SSE events are surfaced as they arrive:
     *
     *  - [onFirstToken] fires once the first real content arrives, so callers
     *    can start the TTS pipeline before the first sentence even completes;
     *  - [onToken] delivers each text delta (already assembled on the caller,
     *    never mid-sentence for TTS \u2014 the caller drives that).
     *
     * Returns the fully assembled reply (sources included) once the stream
     * ends, with the same validation / easter-egg / failover behavior as
     * [generateContent]. The stream aborts promptly when the calling coroutine
     * is cancelled (the OkHttp call is torn down, not left draining).
     */
    suspend fun generateContentStream(
        provider: String,
        prompt: String,
        systemInstruction: String? = null,
        userApiKey: String? = null,
        modelName: String,
        history: List<ChatMessage> = emptyList(),
        webSearchEnabled: Boolean = false,
        imagePath: String? = null,
        onFirstToken: () -> Unit = {},
        onToken: suspend (String) -> Unit = {}
    ): GeminiResponse {
        if (prompt.isBlank()) {
            return GeminiResponse(text = "Please type a message first.")
        }
        if (modelName.isBlank()) {
            return GeminiResponse(text = "Something's not set up correctly. Please check your model selection in Settings.")
        }

        val easterEgg = EasterEggManager.getResponse(prompt)
        if (easterEgg != null) {
            onFirstToken()
            onToken(easterEgg)
            return GeminiResponse(text = easterEgg)
        }

        // Tracks whether any token reached the caller before a failure, so
        // the catch below only falls back on pre-stream errors (mid-stream
        // fallback would mix two providers' text in one bubble).
        var emitted = false
        try {
            return streamFromProvider(
                provider = provider,
                prompt = prompt,
                systemInstruction = systemInstruction,
                apiKey = userApiKey ?: "",
                modelName = modelName,
                history = history,
                webSearchEnabled = webSearchEnabled,
                imagePath = imagePath,
                onFirstToken = { emitted = true; onFirstToken() },
                onToken = { emitted = true; onToken(it) }
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Primary provider $provider stream failed: ${e.localizedMessage}. Attempting fallback...", e)
            // Only fall back when nothing was emitted yet: appending a whole
            // fallback reply after primary partials would mix two providers'
            // text (and voices) in one bubble. Mid-stream failures surface as
            // a typed error with Retry instead.
            if (emitted) throw ProviderException(provider, classifyProviderError(e), e.localizedMessage)
            if (provider != "Google Gemini") {
                try {
                    val fallbackModel = "gemini-3.5-flash"
                    Log.d(TAG, "Falling back to Google Gemini ($fallbackModel)...")
                    return streamFromProvider(
                        provider = "Google Gemini",
                        prompt = prompt,
                        systemInstruction = systemInstruction,
                        apiKey = "",
                        modelName = fallbackModel,
                        history = history,
                        webSearchEnabled = webSearchEnabled,
                        imagePath = imagePath,
                        onFirstToken = onFirstToken,
                        onToken = onToken
                    )
                } catch (c: CancellationException) {
                    throw c
                } catch (fallbackEx: Exception) {
                    Log.e(TAG, "Fallback also failed", fallbackEx)
                }
            }
            throw ProviderException(provider, classifyProviderError(e), e.localizedMessage)
        }
    }

    private suspend fun streamFromProvider(
        provider: String,
        prompt: String,
        systemInstruction: String?,
        apiKey: String,
        modelName: String,
        history: List<ChatMessage>,
        webSearchEnabled: Boolean,
        imagePath: String?,
        onFirstToken: () -> Unit,
        onToken: suspend (String) -> Unit
    ): GeminiResponse = withContext(Dispatchers.IO) {
        val imageAttachment: Pair<String, String>? = imagePath?.let { encodeImageForUpload(it) }
        val actualSystemInstruction =
            buildSystemInstruction(systemInstruction, webSearchEnabled, provider)

        when (provider) {
            "Google Gemini" -> {
                val resolvedKey = if (apiKey.isNotBlank()) apiKey else BuildConfig.GEMINI_API_KEY
                if (resolvedKey.isBlank() || resolvedKey == "MY_GEMINI_API_KEY") {
                    throw Exception("Gemini API key is not configured.")
                }
                val url = "$URL_GEMINI/v1beta/models/$modelName:streamGenerateContent?alt=sse"
                val body = buildGeminiBody(prompt, actualSystemInstruction, history, webSearchEnabled, imageAttachment)
                val headers = Headers.Builder()
                    .add("x-goog-api-key", resolvedKey)
                    .add("Content-Type", "application/json")
                    .build()

                val fullText = StringBuilder()
                val sources = LinkedHashMap<String, String>()
                var firstFired = false
                readSse(url, headers, body) { event ->
                    for (payload in SseParser.dataPayloads(event)) {
                        if (!currentCoroutineContext().isActive) throw CancellationException()
                        val json = try { JSONObject(payload) } catch (e: Exception) { continue }
                        val candidates = json.optJSONArray("candidates")
                        if (candidates == null || candidates.length() == 0) continue
                        for (i in 0 until candidates.length()) {
                            val candidate = candidates.optJSONObject(i) ?: continue
                            // Real grounding sources returned mid-stream (they
                            // repeat across chunks, so de-dupe by URL).
                            val metadata = candidate.optJSONObject("groundingMetadata")
                            val chunks = metadata?.optJSONArray("groundingChunks")
                            if (chunks != null) {
                                for (j in 0 until chunks.length()) {
                                    val web = chunks.optJSONObject(j)?.optJSONObject("web") ?: continue
                                    val uri = web.optString("uri", "")
                                    if (uri.isNotBlank() && !sources.containsKey(uri)) {
                                        sources[uri] = web.optString("title", uri)
                                    }
                                }
                            }
                            val content = candidate.optJSONObject("content") ?: continue
                            val parts = content.optJSONArray("parts") ?: continue
                            for (k in 0 until parts.length()) {
                                val text = parts.optJSONObject(k)?.optString("text", "") ?: ""
                                if (text.isNotBlank()) {
                                    if (!firstFired) { firstFired = true; onFirstToken() }
                                    fullText.append(text)
                                    onToken(text)
                                }
                            }
                        }
                    }
                }
                GeminiResponse(
                    text = fullText.toString().trim().ifBlank { "I didn't get a response. Please try again." },
                    sources = sources.entries.mapIndexed { i, (uri, title) ->
                        SearchSource(index = i + 1, title = title, url = uri)
                    }.ifEmpty { null }
                )
            }

            "OpenAI", "Groq", "OpenRouter" -> {
                if (apiKey.isBlank()) throw Exception("$provider API Key is missing.")
                val url = when (provider) {
                    "OpenAI" -> URL_OPENAI
                    "Groq" -> URL_GROQ
                    else -> URL_OPENROUTER
                }
                val body = buildOpenAiStreamBody(modelName, actualSystemInstruction, history, prompt, imageAttachment, stream = true)
                val headers = Headers.Builder()
                    .add("Authorization", "Bearer $apiKey")
                    .add("Content-Type", "application/json")
                    .build()

                val fullText = StringBuilder()
                var firstFired = false
                readSse(url, headers, body) { event ->
                    for (payload in SseParser.dataPayloads(event)) {
                        if (!currentCoroutineContext().isActive) throw CancellationException()
                        if (payload.trim() == "[DONE]") continue
                        val json = try { JSONObject(payload) } catch (e: Exception) { continue }
                        val choices = json.optJSONArray("choices")
                        if (choices == null || choices.length() == 0) continue
                        val delta = choices.optJSONObject(0)?.optJSONObject("delta") ?: continue
                        val text = delta.optString("content", "")
                        if (text.isNotBlank()) {
                            if (!firstFired) { firstFired = true; onFirstToken() }
                            fullText.append(text)
                            onToken(text)
                        }
                    }
                }
                GeminiResponse(text = fullText.toString().trim().ifBlank { "I didn't get a response. Please try again." })
            }

            "Anthropic Claude" -> {
                if (apiKey.isBlank()) throw Exception("Claude API Key is missing.")
                val body = buildClaudeStreamBody(modelName, actualSystemInstruction, history, prompt, imageAttachment, webSearchEnabled, stream = true)
                val headers = Headers.Builder()
                    .add("x-api-key", apiKey)
                    .add("anthropic-version", "2023-06-01")
                    .add("Content-Type", "application/json")
                    .build()

                val fullText = StringBuilder()
                val sources = LinkedHashMap<String, String>()
                var firstFired = false
                readSse(URL_CLAUDE, headers, body) { event ->
                    for (payload in SseParser.dataPayloads(event)) {
                        if (!currentCoroutineContext().isActive) throw CancellationException()
                        val json = try { JSONObject(payload) } catch (e: Exception) { continue }
                        when (json.optString("type")) {
                            "content_block_start" -> {
                                val block = json.optJSONObject("content_block") ?: continue
                                if (block.optString("type") != "web_search_tool_result") continue
                                val content = block.optJSONArray("content") ?: continue
                                for (j in 0 until content.length()) {
                                    val item = content.optJSONObject(j) ?: continue
                                    val uri = item.optString("url", "")
                                    if (uri.isNotBlank()) {
                                        if (!sources.containsKey(uri)) sources[uri] = item.optString("title", uri)
                                    }
                                }
                            }
                            "content_block_delta" -> {
                                val delta = json.optJSONObject("delta") ?: continue
                                if (delta.optString("type") == "text_delta") {
                                    val text = delta.optString("text", "")
                                    if (text.isNotBlank()) {
                                        if (!firstFired) { firstFired = true; onFirstToken() }
                                        fullText.append(text)
                                        onToken(text)
                                    }
                                }
                                // Inline citations ride on text deltas.
                                val citations = delta.optJSONArray("citations")
                                if (citations != null) {
                                    for (j in 0 until citations.length()) {
                                        val cite = citations.optJSONObject(j) ?: continue
                                        val uri = cite.optString("url", "")
                                        if (uri.isNotBlank() && !sources.containsKey(uri)) {
                                            sources[uri] = cite.optString("title", uri)
                                        }
                                    }
                                }
                            }
                            else -> { /* message_start / message_delta / ping etc: ignore */ }
                        }
                    }
                }
                GeminiResponse(
                    text = fullText.toString().trim().ifBlank { "I didn't get a response. Please try again." },
                    sources = sources.entries.mapIndexed { i, (uri, title) ->
                        SearchSource(index = i + 1, title = title, url = uri)
                    }.ifEmpty { null }
                )
            }

            else -> throw Exception("Unsupported provider: $provider")
        }
    }

    /** Shared system-instruction assembly used by both streaming paths. */
    private fun buildSystemInstruction(systemInstruction: String?, webSearchEnabled: Boolean, provider: String): String {
        val providerSupportsNativeSearch = webSearchEnabled && (provider == "Google Gemini" || provider == "Anthropic Claude")
        return (systemInstruction ?: "") + "\nYou are Surge. You were made and designed by Trishan Dey. Respond with extreme professional accuracy. Do not describe your own visual style, color scheme, or appearance unless the user specifically asks about your design or interface. If asked who made, built, designed, or created you, say Trishan Dey made/designed you \u2014 do not credit Google, OpenAI, Anthropic, or any other company as your creator." +
            if (webSearchEnabled && !providerSupportsNativeSearch) "\nNote: live web search is not available on this provider right now. Answer from your own knowledge and clearly say so if the question needs current information you can't verify." else ""
    }

    private suspend fun generateFromProvider(
        provider: String,
        prompt: String,
        systemInstruction: String?,
        apiKey: String,
        modelName: String,
        history: List<ChatMessage>,
        webSearchEnabled: Boolean,
        imagePath: String? = null
    ): GeminiResponse = withContext(Dispatchers.IO) {

        // For "what is this?" / "summarize this picture" style messages sent
        // with an attached photo \u2014 the merged chat experience needs to
        // actually send the image bytes to a vision-capable model, not just
        // the caption text. Encoded once here and reused by whichever
        // provider branch runs below.
        val imageAttachment: Pair<String, String>? = imagePath?.let { encodeImageForUpload(it) }

        // Web search used to be entirely fake: a hardcoded two-branch keyword
        // matcher (simulateWebSearch) that returned made-up "TechCrunch"/"MIT"
        // links regardless of the actual query, then told the model to cite
        // them as if they were real. That's worse than no search at all, since
        // it produces confident-looking fabricated citations. Real web search
        // is now delegated to each provider's own native grounding tool, which
        // returns actual retrieved sources. Providers without a supported
        // native grounding tool (OpenAI/Groq/OpenRouter here) get a system-note
        // instead, so the model doesn't imply it searched when it didn't.
        val finalPrompt = prompt
        val actualSystemInstruction = buildSystemInstruction(systemInstruction, webSearchEnabled, provider)

        when(provider) {
            "Google Gemini" -> {
                val resolvedKey = if (apiKey.isNotBlank()) apiKey else BuildConfig.GEMINI_API_KEY
                if (resolvedKey.isBlank() || resolvedKey == "MY_GEMINI_API_KEY") {
                    throw Exception("Gemini API key is not configured.")
                }
                
                val url = "$URL_GEMINI/v1beta/models/$modelName:generateContent"
                val root = JSONObject()
                val contentsArray = JSONArray()

                // Conversation history (limit to last 20 for better context)
                history.takeLast(20).forEach { msg ->
                    val turn = JSONObject()
                    turn.put("role", if (msg.role == "user") "user" else "model")
                    val partsArray = JSONArray()
                    partsArray.put(JSONObject().put("text", msg.text))
                    turn.put("parts", partsArray)
                    contentsArray.put(turn)
                }

                // Current user prompt
                val currentTurn = JSONObject()
                currentTurn.put("role", "user")
                val currentParts = JSONArray()
                currentParts.put(JSONObject().put("text", finalPrompt))
                if (imageAttachment != null) {
                    val (base64Data, mimeType) = imageAttachment
                    currentParts.put(JSONObject().put("inline_data", JSONObject().put("mime_type", mimeType).put("data", base64Data)))
                }
                currentTurn.put("parts", currentParts)
                contentsArray.put(currentTurn)

                root.put("contents", contentsArray)

                val sysInstObj = JSONObject()
                val sysParts = JSONArray()
                sysParts.put(JSONObject().put("text", actualSystemInstruction))
                sysInstObj.put("parts", sysParts)
                root.put("systemInstruction", sysInstObj)

                root.put("generationConfig", JSONObject().put("temperature", 0.7))

                // Native Google Search grounding: real, current results with
                // real source URLs, instead of the old fabricated ones.
                if (webSearchEnabled) {
                    val toolsArray = JSONArray()
                    toolsArray.put(JSONObject().put("google_search", JSONObject()))
                    root.put("tools", toolsArray)
                }

                // The API key goes in a request header rather than a URL
                // query parameter: keys in query strings get written into
                // server access logs, proxies, and crash/network captures.
                // Header auth is what Google's API docs recommend for exactly
                // this reason, and it works the same for the key that BuildConfig
                // injects and the one a user types in Settings.
                val headers = Headers.Builder()
                    .add("x-goog-api-key", resolvedKey)
                    .add("Content-Type", "application/json")
                    .build()

                val response = executePostRequestWithHeaders(url, root.toString(), headers)
                val jsonObj = JSONObject(response)
                val candidates = jsonObj.optJSONArray("candidates")
                if (candidates != null && candidates.length() > 0) {
                    val firstCand = candidates.getJSONObject(0)
                    val contentObj = firstCand.optJSONObject("content")
                    val parts = contentObj?.optJSONArray("parts")

                    // Real grounding sources returned by the API, not guessed.
                    val realSources = mutableListOf<SearchSource>()
                    val groundingMetadata = firstCand.optJSONObject("groundingMetadata")
                    val groundingChunks = groundingMetadata?.optJSONArray("groundingChunks")
                    if (groundingChunks != null) {
                        for (i in 0 until groundingChunks.length()) {
                            val web = groundingChunks.optJSONObject(i)?.optJSONObject("web") ?: continue
                            val uri = web.optString("uri", "")
                            if (uri.isNotBlank()) {
                                realSources.add(SearchSource(index = realSources.size + 1, title = web.optString("title", uri), url = uri))
                            }
                        }
                    }

                    if (parts != null && parts.length() > 0) {
                        // Concatenate all text parts rather than assuming index 0,
                        // since grounded responses can span multiple parts.
                        val combinedText = (0 until parts.length())
                            .joinToString(" ") { parts.optJSONObject(it)?.optString("text", "") ?: "" }
                            .trim()
                        return@withContext GeminiResponse(
                            text = combinedText.ifBlank { "I didn't get a response. Please try again." },
                            sources = realSources.ifEmpty { null }
                        )
                    }
                }
                throw Exception("Invalid response from Gemini.")
            }

            "OpenAI", "Groq", "OpenRouter" -> {
                if (apiKey.isBlank()) throw Exception("$provider API Key is missing.")

                val url = when(provider) {
                    "OpenAI" -> URL_OPENAI
                    "Groq" -> URL_GROQ
                    else -> URL_OPENROUTER
                }

                val root = JSONObject()
                root.put("model", modelName)
                
                val messagesArray = JSONArray()
                messagesArray.put(JSONObject().put("role", "system").put("content", actualSystemInstruction))

                history.takeLast(20).forEach { msg ->
                    val turn = JSONObject()
                    turn.put("role", if (msg.role == "user") "user" else "assistant")
                    turn.put("content", msg.text)
                    messagesArray.put(turn)
                }

                // OpenAI-compatible vision format: content becomes an array of
                // parts instead of a plain string when an image is attached.
                // Not every model on Groq/OpenRouter supports vision \u2014 if the
                // selected model can't handle it, the API call will fail and
                // the person sees the normal "something went wrong" message
                // rather than a silent wrong answer.
                if (imageAttachment != null) {
                    val (base64Data, mimeType) = imageAttachment
                    val contentArray = JSONArray()
                    contentArray.put(JSONObject().put("type", "text").put("text", finalPrompt))
                    contentArray.put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:$mimeType;base64,$base64Data")))
                    messagesArray.put(JSONObject().put("role", "user").put("content", contentArray))
                } else {
                    messagesArray.put(JSONObject().put("role", "user").put("content", finalPrompt))
                }
                root.put("messages", messagesArray)
                root.put("temperature", 0.7)

                val headers = Headers.Builder()
                    .add("Authorization", "Bearer $apiKey")
                    .add("Content-Type", "application/json")
                    .build()

                val response = executePostRequestWithHeaders(url, root.toString(), headers)
                val jsonObj = JSONObject(response)
                val choices = jsonObj.optJSONArray("choices")
                if (choices != null && choices.length() > 0) {
                    val choice = choices.getJSONObject(0)
                    val message = choice.optJSONObject("message")
                    return@withContext GeminiResponse(
                        text = message?.optString("content", "") ?: "",
                        sources = null // No native grounding tool wired up for this provider; see note above.
                    )
                }
                
                val errMsg = jsonObj.optJSONObject("error")?.optString("message") ?: "Unknown error"
                throw Exception("Server error: $errMsg")
            }

            "Anthropic Claude" -> {
                if (apiKey.isBlank()) throw Exception("Claude API Key is missing.")

                val root = JSONObject()
                root.put("model", modelName)
                root.put("max_tokens", 4096)
                root.put("system", actualSystemInstruction)

                val messagesArray = JSONArray()
                history.takeLast(20).forEach { msg ->
                    val turn = JSONObject()
                    turn.put("role", if (msg.role == "user") "user" else "assistant")
                    turn.put("content", msg.text)
                    messagesArray.put(turn)
                }
                if (imageAttachment != null) {
                    val (base64Data, mimeType) = imageAttachment
                    val contentArray = JSONArray()
                    contentArray.put(JSONObject().put("type", "image").put("source", JSONObject().put("type", "base64").put("media_type", mimeType).put("data", base64Data)))
                    contentArray.put(JSONObject().put("type", "text").put("text", finalPrompt))
                    messagesArray.put(JSONObject().put("role", "user").put("content", contentArray))
                } else {
                    messagesArray.put(JSONObject().put("role", "user").put("content", finalPrompt))
                }
                root.put("messages", messagesArray)

                // Native Claude web search tool: server-side real search, real
                // citations, no fabricated links.
                if (webSearchEnabled) {
                    val toolsArray = JSONArray()
                    toolsArray.put(JSONObject().put("type", "web_search_20250305").put("name", "web_search"))
                    root.put("tools", toolsArray)
                }

                val headers = Headers.Builder()
                    .add("x-api-key", apiKey)
                    .add("anthropic-version", "2023-06-01")
                    .add("Content-Type", "application/json")
                    .build()

                val response = executePostRequestWithHeaders(URL_CLAUDE, root.toString(), headers)
                val jsonObj = JSONObject(response)
                val contentArray = jsonObj.optJSONArray("content")
                if (contentArray != null && contentArray.length() > 0) {
                    val textBuilder = StringBuilder()
                    val realSources = mutableListOf<SearchSource>()
                    val seenUrls = mutableSetOf<String>()

                    for (i in 0 until contentArray.length()) {
                        val block = contentArray.optJSONObject(i) ?: continue
                        when (block.optString("type")) {
                            "text" -> {
                                textBuilder.append(block.optString("text", ""))
                                // Inline citations attached to this text block, if any.
                                val citations = block.optJSONArray("citations")
                                if (citations != null) {
                                    for (c in 0 until citations.length()) {
                                        val cite = citations.optJSONObject(c) ?: continue
                                        val citeUrl = cite.optString("url", "")
                                        if (citeUrl.isNotBlank() && seenUrls.add(citeUrl)) {
                                            realSources.add(SearchSource(index = realSources.size + 1, title = cite.optString("title", citeUrl), url = citeUrl))
                                        }
                                    }
                                }
                            }
                            "web_search_tool_result" -> {
                                val results = block.optJSONArray("content")
                                if (results != null) {
                                    for (r in 0 until results.length()) {
                                        val result = results.optJSONObject(r) ?: continue
                                        val resultUrl = result.optString("url", "")
                                        if (resultUrl.isNotBlank() && seenUrls.add(resultUrl)) {
                                            realSources.add(SearchSource(index = realSources.size + 1, title = result.optString("title", resultUrl), url = resultUrl))
                                        }
                                    }
                                }
                            }
                        }
                    }

                    val finalText = textBuilder.toString().trim()
                    if (finalText.isNotBlank()) {
                        return@withContext GeminiResponse(
                            text = finalText,
                            sources = realSources.ifEmpty { null }
                        )
                    }
                }

                val errMsg = jsonObj.optJSONObject("error")?.optString("message") ?: "Unknown error"
                throw Exception("Claude error: $errMsg")
            }

            else -> throw Exception("Unsupported provider: $provider")
        }
    }

    /**
     * Reads a local image file and returns (base64 data, mime type), or null
     * if the file can't be read. Downscales large images before encoding so
     * a full-resolution camera photo doesn't blow up the request payload.
     */
    private fun encodeImageForUpload(path: String, maxDimension: Int = 1536): Pair<String, String>? {
        return try {
            val file = File(path)
            if (!file.exists()) return null

            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, options)
            var sampleSize = 1
            while ((options.outWidth / sampleSize) > maxDimension || (options.outHeight / sampleSize) > maxDimension) {
                sampleSize *= 2
            }
            val decodeOptions = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val bitmap = BitmapFactory.decodeFile(path, decodeOptions) ?: return null

            val outputStream = java.io.ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, 85, outputStream)
            val base64 = android.util.Base64.encodeToString(outputStream.toByteArray(), android.util.Base64.NO_WRAP)
            Pair(base64, "image/jpeg")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to encode image for upload", e)
            null
        }
    }

    private fun executePostRequest(url: String, bodyJson: String): String {
        val body = bodyJson.toRequestBody(jsonMediaType)
        val request = Request.Builder().url(url).post(body).build()
        client.newCall(request).execute().use { response ->
            val bodyString = response.body?.string() ?: ""
            if (!response.isSuccessful) throw Exception("HTTP ${response.code}: $bodyString")
            return bodyString
        }
    }

    private fun executePostRequestWithHeaders(url: String, bodyJson: String, headers: Headers): String {
        val body = bodyJson.toRequestBody(jsonMediaType)
        val request = Request.Builder().url(url).headers(headers).post(body).build()
        client.newCall(request).execute().use { response ->
            val bodyString = response.body?.string() ?: ""
            if (!response.isSuccessful) throw Exception("HTTP ${response.code}: $bodyString")
            return bodyString
        }
    }

    /**
     * POST [bodyJson] to [url] and deliver each SSE event to [onEvent] as it
     * arrives (blank-line delimited). Runs on the caller's IO dispatcher;
     * stops promptly when the enclosing coroutine is cancelled.
     */
    private suspend fun readSse(url: String, headers: Headers, bodyJson: String, onEvent: suspend (String) -> Unit) {
        val request = Request.Builder()
            .url(url)
            .headers(headers)
            .post(bodyJson.toRequestBody(jsonMediaType))
            .build()
        val call = client.newCall(request)
        try {
            val response = call.execute()
            response.use {
                // Include a truncated slice of the error body (e.g. bad-key
                // JSON) so failures carry server diagnostics instead of a
                // bare status code — the classifier and logs can use it.
                if (!it.isSuccessful) {
                    val peek = try {
                        it.peekBody(2048).string().take(500)
                    } catch (_: Exception) { null }
                    throw Exception("HTTP ${it.code}${if (!peek.isNullOrBlank()) ": $peek" else ""}")
                }
                val input = it.body?.byteStream() ?: throw Exception("Empty streaming response")
                val reader = InputStreamReader(input, StandardCharsets.UTF_8).buffered()
                val eventLines = mutableListOf<String>()
                while (true) {
                    if (!currentCoroutineContext().isActive) throw CancellationException()
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) {
                        if (eventLines.isNotEmpty()) {
                            onEvent(eventLines.joinToString("\n"))
                            eventLines.clear()
                        }
                    } else {
                        eventLines.add(line)
                    }
                }
                if (eventLines.isNotEmpty()) onEvent(eventLines.joinToString("\n"))
            }
        } catch (c: CancellationException) {
            call.cancel()
            throw c
        } finally {
            call.cancel()
        }
    }

    /** Gemini `:streamGenerateContent?alt=sse` / `:generateContent` body. */
    private fun buildGeminiBody(
        finalPrompt: String,
        systemInstruction: String,
        history: List<ChatMessage>,
        webSearchEnabled: Boolean,
        imageAttachment: Pair<String, String>?
    ): String {
        val root = JSONObject()
        val contentsArray = JSONArray()
        history.takeLast(20).forEach { msg ->
            val turn = JSONObject()
            turn.put("role", if (msg.role == "user") "user" else "model")
            val partsArray = JSONArray()
            partsArray.put(JSONObject().put("text", msg.text))
            turn.put("parts", partsArray)
            contentsArray.put(turn)
        }
        val currentTurn = JSONObject()
        currentTurn.put("role", "user")
        val currentParts = JSONArray()
        currentParts.put(JSONObject().put("text", finalPrompt))
        if (imageAttachment != null) {
            val (base64Data, mimeType) = imageAttachment
            currentParts.put(JSONObject().put("inline_data", JSONObject().put("mime_type", mimeType).put("data", base64Data)))
        }
        currentTurn.put("parts", currentParts)
        contentsArray.put(currentTurn)
        root.put("contents", contentsArray)
        val sysInst = JSONObject()
        val sysParts = JSONArray()
        sysParts.put(JSONObject().put("text", systemInstruction))
        sysInst.put("parts", sysParts)
        root.put("systemInstruction", sysInst)
        root.put("generationConfig", JSONObject().put("temperature", 0.7))
        if (webSearchEnabled) {
            val toolsArray = JSONArray()
            toolsArray.put(JSONObject().put("google_search", JSONObject()))
            root.put("tools", toolsArray)
        }
        return root.toString()
    }

    /** OpenAI-compatible `chat/completions` body (stream or not). */
    private fun buildOpenAiStreamBody(
        modelName: String,
        systemInstruction: String,
        history: List<ChatMessage>,
        finalPrompt: String,
        imageAttachment: Pair<String, String>?,
        stream: Boolean
    ): String {
        val root = JSONObject()
        root.put("model", modelName)
        val messagesArray = JSONArray()
        messagesArray.put(JSONObject().put("role", "system").put("content", systemInstruction))
        history.takeLast(20).forEach { msg ->
            messagesArray.put(JSONObject().put("role", if (msg.role == "user") "user" else "assistant").put("content", msg.text))
        }
        if (imageAttachment != null) {
            val (base64Data, mimeType) = imageAttachment
            val contentArray = JSONArray()
            contentArray.put(JSONObject().put("type", "text").put("text", finalPrompt))
            contentArray.put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:$mimeType;base64,$base64Data")))
            messagesArray.put(JSONObject().put("role", "user").put("content", contentArray))
        } else {
            messagesArray.put(JSONObject().put("role", "user").put("content", finalPrompt))
        }
        root.put("messages", messagesArray)
        root.put("temperature", 0.7)
        root.put("stream", stream)
        return root.toString()
    }

    /** Anthropic `messages` body (stream or not). */
    private fun buildClaudeStreamBody(
        modelName: String,
        systemInstruction: String,
        history: List<ChatMessage>,
        finalPrompt: String,
        imageAttachment: Pair<String, String>?,
        webSearchEnabled: Boolean,
        stream: Boolean
    ): String {
        val root = JSONObject()
        root.put("model", modelName)
        root.put("max_tokens", 4096)
        root.put("system", systemInstruction)
        val messagesArray = JSONArray()
        history.takeLast(20).forEach { msg ->
            val turn = JSONObject()
            turn.put("role", if (msg.role == "user") "user" else "assistant")
            turn.put("content", msg.text)
            messagesArray.put(turn)
        }
        if (imageAttachment != null) {
            val (base64Data, mimeType) = imageAttachment
            val contentArray = JSONArray()
            contentArray.put(JSONObject().put("type", "image").put("source", JSONObject().put("type", "base64").put("media_type", mimeType).put("data", base64Data)))
            contentArray.put(JSONObject().put("type", "text").put("text", finalPrompt))
            messagesArray.put(JSONObject().put("role", "user").put("content", contentArray))
        } else {
            messagesArray.put(JSONObject().put("role", "user").put("content", finalPrompt))
        }
        root.put("messages", messagesArray)
        if (webSearchEnabled) {
            val toolsArray = JSONArray()
            toolsArray.put(JSONObject().put("type", "web_search_20250305").put("name", "web_search"))
            root.put("tools", toolsArray)
        }
        root.put("stream", stream)
        return root.toString()
    }

    suspend fun generateAndSaveImage(
        context: Context,
        prompt: String,
        width: Int = 1024,
        height: Int = 1024,
        apiKey: String? = null
    ): com.example.creative.ImageGenerationResult = withContext(Dispatchers.IO) {
        // Delegates to the unified creative client (clean-room Pollinations
        // implementation with timeouts + validation). Kept here so existing
        // chat call sites keep working unchanged.
        return@withContext try {
            com.example.creative.ImageGenerationClient.generate(
                context = context,
                request = com.example.creative.CreativeRequest.Image(prompt = prompt, width = width, height = height),
                apiKey = apiKey
            )
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.e(TAG, "Image download failed", e)
            com.example.creative.ImageGenerationResult.Failure("I couldn't create that image. Please try again.")
        }
    }
}

data class GeminiResponse(
    val text: String,
    val sources: List<SearchSource>? = null
)

data class SearchSource(
    val index: Int,
    val title: String,
    val url: String
)
