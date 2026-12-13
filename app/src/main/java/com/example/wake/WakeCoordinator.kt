package com.example.wake

import com.example.voice.VoiceCommand
import com.example.voice.VoiceCommands

/** Everything the coordinator needs to know; all of it is user-controlled. */
data class WakeConfig(
    /** Opt-in, default off. Nothing listens until this is true. */
    val enabled: Boolean = false,
    /** Minimum model confidence to treat as an activation. */
    val minScore: Float = 0.5f,
    /** Ignore detections for this long after an accepted one. */
    val cooldownMs: Long = 4_000L,
    /** Ignore detections while Surge's own speech is playing. */
    val ignoreWhileSpeaking: Boolean = true
)

/** Why a detection did or did not start a listening session. */
enum class WakeDecision {
    ACCEPTED,
    IGNORED_DISABLED,
    IGNORED_LOW_SCORE,
    IGNORED_SPEAKING,
    IGNORED_COOLDOWN
}

/** Whether a wake-initiated utterance may run, given the app lock. */
enum class WakeCommandGate {
    ALLOWED,
    /** The app is locked: ask for the PIN/biometric first. */
    NEEDS_UNLOCK,
    /** Destructive: show the existing confirmation before acting. */
    NEEDS_CONFIRMATION
}

/**
 * Pure decision logic for hands-free operation: score, cooldown, TTS
 * coordination, duplicate suppression and app-lock gating.
 *
 * Kept free of Android and audio types on purpose — this is the part that must
 * never behave differently from what the tests say, and it is the part that
 * prevents a wake word from firing twice, from hearing its own reply, or from
 * running a command while the app is locked.
 */
class WakeCoordinator(
    private val config: () -> WakeConfig
) {
    private var lastAcceptedAt = 0L
    private var lastCommandAt = 0L
    private var lastCommandText = ""
    private var speaking = false

    /** Records a model activation and says whether it should start a session. */
    fun onDetected(score: Float, now: Long): WakeDecision {
        val current = config()
        if (!current.enabled) return WakeDecision.IGNORED_DISABLED
        if (score < current.minScore) return WakeDecision.IGNORED_LOW_SCORE
        if (current.ignoreWhileSpeaking && speaking) return WakeDecision.IGNORED_SPEAKING
        if (lastAcceptedAt > 0 && now - lastAcceptedAt < current.cooldownMs) {
            return WakeDecision.IGNORED_COOLDOWN
        }
        lastAcceptedAt = now
        return WakeDecision.ACCEPTED
    }

    /** Surge started or stopped speaking (TTS). */
    fun onSpeaking(speaking: Boolean) {
        this.speaking = speaking
    }

    /**
     * True when this utterance is a repeat that should not run again — the
     * common failure mode of a hands-free flow where the recogniser re-delivers
     * the same final result or the model fires twice for one phrase.
     */
    fun acceptCommand(text: String, now: Long): Boolean {
        val normalized = normalize(text)
        if (normalized.isBlank()) return false
        val duplicate = normalized == lastCommandText &&
            lastCommandAt > 0 &&
            now - lastCommandAt < DUPLICATE_WINDOW_MS
        if (duplicate) return false
        lastCommandText = normalized
        lastCommandAt = now
        return true
    }

    /**
     * App-lock gate for a wake-initiated utterance.
     *
     * While the app is locked only "stop" and "cancel" are honoured; anything
     * that would read content or change state needs the normal unlock first.
     * Clearing the chat is destructive and always asks for confirmation.
     */
    fun gate(text: String, locked: Boolean): WakeCommandGate {
        val command = VoiceCommands.recognize(text)
        val safeWhileLocked = command is VoiceCommand.Cancel || command is VoiceCommand.StopSpeaking
        if (locked && !safeWhileLocked) return WakeCommandGate.NEEDS_UNLOCK
        if (command is VoiceCommand.ClearChat) return WakeCommandGate.NEEDS_CONFIRMATION
        return WakeCommandGate.ALLOWED
    }

    /** True while Surge is speaking (read-only view for the UI). */
    fun isSpeaking(): Boolean = speaking

    fun reset() {
        lastAcceptedAt = 0L
        lastCommandAt = 0L
        lastCommandText = ""
    }

    private fun normalize(text: String): String =
        text.lowercase().replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()

    companion object {
        /** One phrase delivered twice by the recogniser is still one command. */
        const val DUPLICATE_WINDOW_MS = 3_000L
    }
}
