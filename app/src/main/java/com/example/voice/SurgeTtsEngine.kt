package com.example.voice

/**
 * Unified speech-synthesis abstraction. Surge interacts with TTS through
 * [VoiceManager], which owns one of these engines at a time \u2014 the local
 * Kokoro ONNX engine when available, else the platform [AndroidTtsEngine].
 */
interface SurgeTtsEngine {
    val name: String

    /** True once the engine can accept [speak] calls. */
    fun isReady(): Boolean

    /** Synthesize and play a single (already chunked) piece of text. */
    fun speak(text: String, speed: Float): Boolean

    fun pause()
    fun resume()
    fun stop()

    /** Select the active curated voice by its SurgeVoice id (e.g. "SURGE"). */
    fun setVoice(voice: SurgeVoice)

    fun destroy()
}
