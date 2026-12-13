package com.example.voice

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.util.Locale

/**
 * The platform TextToSpeech engine. This is the existing, already-working
 * read-aloud implementation, kept as the fallback when the local Kokoro
 * engine can't initialize (missing model assets, unsupported device, etc.).
 */
class AndroidTtsEngine(
    context: Context
) : SurgeTtsEngine, TextToSpeech.OnInitListener {

    override val name: String = "Android"

    private var tts: TextToSpeech? = null
    private var ready = false
    private var pendingText: String? = null
    private var pendingSpeed: Float = 1.0f
    private var speaking = false
    private var paused = false
    private var currentVoiceId = SurgeVoices.DEFAULT.id
    private var pitch = 1.0f

    private val onSpeakingChanged = mutableListOf<(Boolean) -> Unit>()

    init {
        try {
            tts = TextToSpeech(context.applicationContext, this)
        } catch (e: Exception) {
            Log.e("SurgeTTS", "Failed to instantiate TextToSpeech", e)
        }
    }

    fun setOnSpeakingChanged(cb: (Boolean) -> Unit) { onSpeakingChanged.add(cb) }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            try {
                val result = tts?.setLanguage(Locale.US)
                if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                    Log.e("SurgeTTS", "English not supported on this device.")
                } else {
                    ready = true
                    tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) { reportSpeaking(true) }
                        override fun onDone(utteranceId: String?) { reportSpeaking(false); pendingText = null }
                        override fun onError(utteranceId: String?) { reportSpeaking(false) }
                        override fun onError(utteranceId: String?, errorCode: Int) { reportSpeaking(false) }
                    })
                    pendingText?.let { speak(it, pendingSpeed) }
                    pendingText = null
                }
            } catch (e: Exception) {
                Log.e("SurgeTTS", "Error configuring TTS", e)
            }
        } else {
            Log.e("SurgeTTS", "TTS init failed: $status")
        }
    }

    private fun reportSpeaking(value: Boolean) {
        speaking = value
        onSpeakingChanged.forEach { it(value) }
    }

    override fun isReady(): Boolean = ready

    override fun speak(text: String, speed: Float): Boolean {
        if (!ready) {
            pendingText = text
            pendingSpeed = speed
            return true
        }
        return try {
            applyVoiceParams(speed)
            val clean = text
                .replace(Regex("[*#_`~]"), "")
                .replace(Regex("\\[\\d+\\]"), "")
            val params = Bundle()
            // QUEUE_ADD (not QUEUE_FLUSH) so long replies split into chunks by
            // VoiceChunker play back as one continuous utterance instead of
            // each new chunk discarding the ones before it. VoiceManager calls
            // stop() before each new reply, so the queue is always clear first.
            tts?.speak(clean, TextToSpeech.QUEUE_ADD, params, "SurgeTTS")
            true
        } catch (e: Exception) {
            Log.e("SurgeTTS", "Speak error", e)
            false
        }
    }

    override fun pause() {
        if (!paused) { tts?.stop(); paused = true; reportSpeaking(false) }
    }

    override fun resume() {
        // Android TTS has no true resume after stop; replaying the text here
        // is not possible without the chunk, so leave as a no-op shell.
        paused = false
    }

    override fun stop() {
        try {
            tts?.stop()
            paused = false
            reportSpeaking(false)
        } catch (e: Exception) {
            Log.e("SurgeTTS", "Stop error", e)
        }
    }

    override fun setVoice(voice: SurgeVoice) {
        currentVoiceId = voice.id
        // The platform fallback has no per-voice model, so every catalogue
        // voice speaks at the engine's natural pitch. The retired
        // Atlas/Nova/Pulse/Luna presets used to skew this; keep it neutral.
        pitch = 1.0f
    }

    private fun applyVoiceParams(speed: Float) {
        try {
            tts?.setPitch(pitch)
            tts?.setSpeechRate(speed.coerceIn(0.5f, 2.0f))
        } catch (e: Exception) {
            Log.e("SurgeTTS", "Params error", e)
        }
    }

    override fun destroy() {
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (e: Exception) {
            Log.e("SurgeTTS", "Destroy error", e)
        }
    }
}
