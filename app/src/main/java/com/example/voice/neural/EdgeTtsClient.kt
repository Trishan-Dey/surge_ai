package com.example.voice.neural

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.io.ByteArrayOutputStream
import java.util.Random
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Anything that can turn SSML into playable speech audio.
 *
 * Kept as an interface on purpose: the Edge read-aloud service is an
 * unofficial endpoint, so a different provider can be dropped in without
 * touching [EdgeNeuralTtsEngine], the voice catalogue or the UI.
 */
interface NeuralSynthesisClient {
    /**
     * Synthesizes [ssml] with [voiceId] and returns the complete audio
     * payload (MP3, 24 kHz mono). Throws on transport or service failure.
     */
    suspend fun synthesize(voiceId: String, ssml: String, timeoutMs: Long = 20_000L): ByteArray
}

/**
 * WebSocket client for the Edge neural speech service.
 *
 * One connection per segment: the service streams the MP3 for the request and
 * closes the turn with a `turn.end` control frame. Short-lived connections keep
 * cancellation and timeouts trivial, and the audio itself is cached above this
 * layer so repeated text never pays the round trip twice.
 */
class EdgeTtsClient(
    private val client: OkHttpClient = defaultClient(),
    private val random: Random = Random()
) : NeuralSynthesisClient {

    override suspend fun synthesize(voiceId: String, ssml: String, timeoutMs: Long): ByteArray {
        // The current host is tried first; the pre-migration host is a fallback
        // because the migration is still rolling out by region.
        var lastFailure: Throwable? = null
        for (legacyHost in listOf(false, true)) {
            val requestId = EdgeProtocol.connectionId(random)
            val connectionId = EdgeProtocol.connectionId(random)
            val url = EdgeProtocol.connectUrl(
                connectionId = connectionId,
                secMsGec = EdgeProtocol.secMsGec(System.currentTimeMillis() / 1000L),
                legacyHost = legacyHost
            )
            val request = Request.Builder()
                .url(url)
                .header("Origin", "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold")
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                        "(KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36 Edg/143.0.0.0"
                )
                .header("Accept-Encoding", "gzip, deflate, br")
                .build()
            try {
                return withTimeout(timeoutMs) { runSynthesis(request, requestId, ssml) }
            } catch (timeout: kotlinx.coroutines.TimeoutCancellationException) {
                lastFailure = timeout
            } catch (c: CancellationException) {
                throw c // the caller cancelled: never retry
            } catch (t: Throwable) {
                lastFailure = t
            }
        }
        throw IllegalStateException(
            "Neural speech request failed: ${lastFailure?.message ?: "no response"}",
            lastFailure
        )
    }

    private suspend fun runSynthesis(request: Request, requestId: String, ssml: String): ByteArray =
        suspendCancellableCoroutine { continuation ->
            val finished = AtomicBoolean(false)
            val audio = ByteArrayOutputStream()

            fun finish(result: Result<ByteArray>) {
                if (!finished.compareAndSet(false, true)) return
                result.fold(
                    onSuccess = { continuation.resume(it) },
                    onFailure = { continuation.resumeWithException(it) }
                )
            }

            val listener = object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    val stamp = EdgeProtocol.timestamp()
                    val configSent = webSocket.send(EdgeProtocol.speechConfigFrame(stamp))
                    val ssmlSent = webSocket.send(EdgeProtocol.ssmlFrame(requestId, stamp, ssml))
                    if (!configSent || !ssmlSent) {
                        finish(Result.failure(IllegalStateException("Could not send the speech request")))
                        webSocket.cancel()
                    }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    val frame = EdgeProtocol.parseTextFrame(text)
                    when (frame.path) {
                        "turn.end" -> {
                            val bytes = audio.toByteArray()
                            webSocket.close(1000, null)
                            if (bytes.isEmpty()) {
                                finish(Result.failure(IllegalStateException("The speech service returned no audio")))
                            } else {
                                finish(Result.success(bytes))
                            }
                        }
                        // turn.start / response / audio.metadata carry no audio
                        // of their own and need no handling.
                        else -> Unit
                    }
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    EdgeProtocol.audioPayload(bytes.toByteArray())?.let { chunk ->
                        if (chunk.isNotEmpty()) audio.write(chunk)
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    val status = response?.code
                    val message = buildString {
                        append(t.message ?: t::class.java.simpleName)
                        if (status != null) append(" (HTTP ").append(status).append(')')
                    }
                    finish(Result.failure(IllegalStateException(message, t)))
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    val bytes = audio.toByteArray()
                    if (bytes.isNotEmpty()) finish(Result.success(bytes))
                    else finish(Result.failure(IllegalStateException("Connection closed before any audio arrived (code $code)")))
                }
            }

            val socket = client.newWebSocket(request, listener)

            continuation.invokeOnCancellation {
                socket.cancel()
            }
        }

    companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
}
