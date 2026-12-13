package com.example.wake

/**
 * Why a wake-word detector cannot listen. Every value here is something the
 * UI can explain to the person instead of silently doing nothing.
 */
enum class WakeUnavailableReason {
    /** No on-device model bundle in assets (the normal state until one is added). */
    MODEL_NOT_INSTALLED,

    /** The bundle is there but this build has no inference runtime wired for it. */
    RUNTIME_NOT_ENABLED,

    /** Microphone permission has not been granted. */
    PERMISSION_MISSING
}

/** Whether wake-word detection can run at all right now. */
sealed interface WakeAvailability {
    data object Ready : WakeAvailability
    data class Unavailable(
        val reason: WakeUnavailableReason,
        /** One plain sentence the UI can show verbatim. */
        val message: String
    ) : WakeAvailability
}

/**
 * On-device wake-word detector.
 *
 * Contract, in order of importance:
 * 1. It never opens the microphone unless [availability] is [WakeAvailability.Ready].
 * 2. It reports the truth about why it is not listening; there is no "listening"
 *    state that isn't backed by a real model and a real audio source.
 * 3. Audio is analysed locally and never handed to another process or the network.
 *
 * Implementations must be safe to call from the main thread and must not throw
 * from [start] or [stop]; they return or store a [WakeAvailability] instead.
 */
interface WakeWordDetector {

    /** Re-evaluated on demand; cheap enough to call from a screen. */
    fun availability(): WakeAvailability

    /**
     * Begins listening. Returns the availability *after* the attempt, so a
     * caller can tell the difference between "started" and "could not start".
     * [onDetected] receives a confidence in 0..1 for each activation.
     */
    fun start(onDetected: (Float) -> Unit): WakeAvailability

    /** Stops listening and releases the audio source. Idempotent. */
    fun stop()

    /** Stops and drops everything; called when the owning service is destroyed. */
    fun release()
}
