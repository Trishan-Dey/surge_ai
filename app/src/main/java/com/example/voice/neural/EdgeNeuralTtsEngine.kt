package com.example.voice.neural

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import com.example.voice.AndroidTtsEngine
import com.example.voice.SurgeTtsEngine
import com.example.voice.SurgeVoice
import com.example.voice.SurgeVoices
import com.example.voice.TtsDiag
import com.example.voice.TtsNormalizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * Cloud neural speech via [NeuralSynthesisClient] (Microsoft Edge neural TTS),
 * with the platform engine as its fallback.
 *
 * Segments arrive from [com.example.voice.VoiceManager] in order and are
 * synthesized one at a time by a single worker, so speech never overlaps or
 * reorders. Each finished MP3 is cached by voice + delivery + text, and
 * played through [NeuralAudioPlayer]. When the network, the service, or the
 * device codec fails, the unit is spoken by the platform engine instead —
 * Surge degrades to a local voice rather than going silent.
 *
 * Nothing here is provider-specific: swapping the client is enough to change
 * the neural backend.
 */
class EdgeNeuralTtsEngine(
    context: Context,
    private val client: NeuralSynthesisClient = EdgeTtsClient(),
    private val cache: NeuralAudioCache = NeuralAudioCache(context),
    private val player: NeuralAudioPlayer = NeuralAudioPlayer(context),
    private val fallback: AndroidTtsEngine? = null,
    private val online: () -> Boolean = { isOnline(context) }
) : SurgeTtsEngine {

    override val name: String = "Neural"

    private data class Segment(val text: String, val speed: Float, val generation: Long)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = Channel<Segment>(Channel.UNLIMITED)

    @Volatile private var generation = 0L
    @Volatile private var voice: SurgeVoice = SurgeVoices.DEFAULT
    @Volatile private var speaking = false
    @Volatile private var fallbackNoticeSent = false
    @Volatile var lastError: String? = null
        private set

    /** Called once per reply when the neural path had to fall back. */
    var onFallbackNotice: ((String) -> Unit)? = null

    private val speakingCallbacks = mutableListOf<(Boolean) -> Unit>()

    init {
        scope.launch {
            for (segment in queue) {
                try {
                    handle(segment)
                } catch (c: CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    // One failed segment must never kill the queue worker.
                    lastError = t.message
                    TtsDiag.append("Neural TTS segment failed", t)
                    speakWithFallback(segment.text, segment.speed)
                }
            }
        }
    }

    fun setOnSpeakingChanged(callback: (Boolean) -> Unit) {
        speakingCallbacks.add(callback)
    }

    /** True when a neural voice is selected and the device has a network. */
    override fun isReady(): Boolean = voice.neuralVoiceId != null && online()

    fun canSpeak(): Boolean = isReady()

    override fun speak(text: String, speed: Float): Boolean {
        if (text.isBlank()) return true
        if (!isReady()) {
            speakWithFallback(text, speed)
            return true
        }
        queue.trySend(Segment(text, speed, generation))
        return true
    }

    private suspend fun handle(segment: Segment) {
        if (segment.generation != generation) return
        val voiceId = voice.neuralVoiceId ?: run {
            speakWithFallback(segment.text, segment.speed)
            return
        }
        val rate = EdgeProtocol.ratePercent(segment.speed)
        val pitch = EdgeProtocol.pitchHz(1.0f)
        val key = EdgeProtocol.cacheKey(voiceId, segment.text, rate, pitch)

        var file = cache.get(key)
        if (file == null) {
            if (!online()) {
                speakWithFallback(segment.text, segment.speed)
                return
            }
            val ssml = EdgeProtocol.ssml(segment.text, voiceId, voice.languageTag, rate, pitch)
            val bytes = try {
                client.synthesize(voiceId, ssml)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                if (segment.generation != generation) return
                lastError = t.message
                Log.w(TAG, "Neural synthesis failed, using the platform voice", t)
                TtsDiag.append("ERROR neural synthesis failed", t)
                speakWithFallback(segment.text, segment.speed)
                return
            }
            file = cache.put(key, bytes)
            if (file == null) {
                speakWithFallback(segment.text, segment.speed)
                return
            }
        }

        if (segment.generation != generation) return
        reportSpeaking(true)
        val played = try {
            player.play(file)
        } finally {
            reportSpeaking(false)
        }
        if (!played && segment.generation == generation) {
            // Audio focus refused or the codec failed: do not leave a gap.
            speakWithFallback(segment.text, segment.speed)
        }
    }

    private fun speakWithFallback(text: String, speed: Float) {
        val engine = fallback ?: return
        if (!fallbackNoticeSent) {
            fallbackNoticeSent = true
            onFallbackNotice?.invoke(
                "Neural voice unavailable right now — using the on-device system voice."
            )
        }
        runCatching {
            engine.speak(TtsNormalizer.cleanForSystemTts(text), speed.coerceIn(0.5f, 2.0f))
        }.onFailure { TtsDiag.append("ERROR platform fallback failed", it) }
    }

    private fun reportSpeaking(value: Boolean) {
        if (speaking == value) return
        speaking = value
        speakingCallbacks.forEach { callback ->
            runCatching { callback(value) }
        }
    }

    override fun setVoice(voice: SurgeVoice) {
        this.voice = voice
        fallback?.setVoice(voice)
    }

    override fun pause() = stop()

    override fun resume() = Unit

    override fun stop() {
        generation++
        while (queue.tryReceive().isSuccess) {
            // Drop everything queued for the interrupted reply.
        }
        player.stop()
        fallback?.stop()
        reportSpeaking(false)
    }

    override fun destroy() {
        generation++
        queue.close()
        scope.cancel()
        runCatching { player.release() }
        reportSpeaking(false)
    }

    /** Cache footprint, for honest size reporting in the UI. */
    fun cacheSizeBytes(): Long = cache.sizeBytes()

    private companion object {
        const val TAG = "SurgeNeuralTts"

        fun isOnline(context: Context): Boolean = try {
            val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val network = manager?.activeNetwork ?: return false
            val capabilities = manager.getNetworkCapabilities(network) ?: return false
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (t: Throwable) {
            true // Never block speech on a capability lookup failure.
        }
    }
}
