package com.example.voice.edge

import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * One-shot Edge neural TTS request.
 *
 * Each call opens a short-lived WebSocket, sends the speech config and SSML,
 * accumulates the MP3 frames until `turn.end`, then closes. The client never
 * throws for ordinary network/protocol failures into callers that cannot
 * handle it; callers wrap it in try/catch and fall back to a local engine.
 */
class EdgeTtsClient(
    private val httpClient: OkHttpClient = defaultClient(),
    private val tokenProvider: (Long) -> String = { EdgeTtsToken.generate(it) },
    private val nowMs: () -> Long = System::currentTimeMillis
) {

    suspend fun synthesize(
        text: String,
        voiceShortName: String,
        speed: Float = 1.0f,
        pitch: Float = 1.0f,
        volume: Float = 1.0f
    ): ByteArray {
        require(text.isNotBlank()) { "Text is blank" }
        require(text.length <= MAX_CHARS) { "Text is too long for one request" }

        val connectionId = EdgeTtsProtocol.newConnectionId()
        val token = tokenProvider(nowMs())
        val url = EdgeTtsProtocol.url(connectionId, token)
        val request = Request.Builder()
            .url(url)
            .apply {
                EdgeTtsProtocol.webSocketHeaders().forEach { (k, v) -> header(k, v) }
            }
            .build()

        return suspendCancellableCoroutine { continuation ->
            val audio = ByteArrayOutputStream()
            val finished = AtomicBoolean(false)
            var socket: WebSocket? = null

            fun finishError(error: Throwable) {
                if (finished.compareAndSet(false, true)) {
                    runCatching { socket?.cancel() }
                    if (continuation.isActive) continuation.resumeWithException(error)
                }
            }

            fun finishSuccess() {
                if (finished.compareAndSet(false, true)) {
                    val bytes = audio.toByteArray()
                    runCatching { socket?.close(1000, "done") }
                    if (continuation.isActive) {
                        if (bytes.isEmpty()) {
                            continuation.resumeWithException(
                                IllegalStateException("Edge TTS returned no audio")
                            )
                        } else {
                            continuation.resume(bytes)
                        }
                    }
                }
            }

            val listener = object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    socket = webSocket
                    val timestamp = EdgeTtsProtocol.dateToProtocolString(nowMs())
                    val ssml = EdgeTtsProtocol.buildSsml(
                        voiceShortName = voiceShortName,
                        text = text,
                        speed = speed,
                        pitch = pitch,
                        volume = volume
                    )
                    val config = EdgeTtsProtocol.speechConfigMessage(timestamp)
                    val ssmlMessage = EdgeTtsProtocol.ssmlMessage(
                        requestId = EdgeTtsProtocol.newConnectionId(),
                        timestamp = timestamp,
                        ssml = ssml
                    )
                    if (!webSocket.send(config) || !webSocket.send(ssmlMessage)) {
                        finishError(IllegalStateException("Edge TTS socket refused the request"))
                    }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    val frame = EdgeTtsProtocol.parseTextFrame(text) ?: return
                    when {
                        frame.path.equals("turn.end", ignoreCase = true) -> finishSuccess()
                        frame.path.equals("turn.start", ignoreCase = true) -> Unit
                        // Some deployments report an error inside a text frame.
                        frame.body.contains("\"error\"") &&
                            frame.body.contains("\"code\"") -> {
                            finishError(
                                IllegalStateException("Edge TTS error: ${frame.body.take(300)}")
                            )
                        }
                    }
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    val packet = EdgeTtsProtocol.parseBinaryFrame(bytes.toByteArray())
                    if (packet != null) {
                        synchronized(audio) { audio.write(packet.audio) }
                    }
                }

                override fun onFailure(
                    webSocket: WebSocket,
                    t: Throwable,
                    response: Response?
                ) {
                    finishError(
                        IllegalStateException(
                            "Edge TTS connection failed" +
                                (response?.code?.let { " (HTTP $it)" } ?: ""),
                            t
                        )
                    )
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(1000, null)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (!finished.get()) {
                        // A clean close without turn.end means the stream ended
                        // early; treat whatever audio arrived as incomplete.
                        finishError(
                            IllegalStateException("Edge TTS closed before turn.end")
                        )
                    }
                }
            }

            val ws = httpClient.newWebSocket(request, listener)
            socket = ws
            continuation.invokeOnCancellation {
                finished.set(true)
                runCatching { ws.cancel() }
            }
        }
    }

    companion object {
        /** The service rejects very large single SSML documents. */
        const val MAX_CHARS = 4_000

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()
    }
}
