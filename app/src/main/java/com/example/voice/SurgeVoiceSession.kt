package com.example.voice

import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Jarvis-style voice-interaction state machine, brought into Surge under Surge
 * naming and wired to the existing [VoiceManager] + wake-word path.
 *
 * This is the part of the Jarvis voice/automation loop that survives the move:
 * - a discrete operational phase (idle / listening / thinking / speaking)
 * - wake-word extraction from STT hypotheses (including the "phrase + command" shape)
 * - affirmative/negative confirmation parsing
 * - proactive confirmation window
 * - follow-up continuous listening window after a reply
 *
 * It does NOT copy the Jarvis overlay, accessibility bridge, Flutter Shell,
 * Telegram, smart-home, sentry, inbox, air-gesture, macro-recorder or any other
 * SDK/backed feature. Those stay in the Jarvis source only.
 */
enum class SurgeVoicePhase {
    IDLE,
    LISTENING,
    THINKING,
    SPEAKING;

    val isActive: Boolean get() = this != IDLE

    val isListening: Boolean get() = this == LISTENING
    val isThinking: Boolean get() = this == THINKING
    val isSpeaking: Boolean get() = this == SPEAKING

    companion object {
        val IDLE: SurgeVoicePhase get() = IDLE
        val LISTENING: SurgeVoicePhase get() = LISTENING
        val THINKING: SurgeVoicePhase get() = THINKING
        val SPEAKING: SurgeVoicePhase get() = SPEAKING
    }
}

/**
 * Why a wake-related utterance did or did not move the session forward.
 */
enum class WakeExtractResult {
    /** Only the wake phrase / greeting itself — wake the session, don't run anything. */
    WOKE_ONLY,
    /** Wake phrase plus a follow-on command — return the command. */
    COMMAND,
    /** No wake phrase present. */
    NONE,
}

/**
 * Jarvis-style wake-word extraction, ported into Surge under Surge naming and
 * normalized for the "Hey Surge" phrase family and common STT variants.
 *
 * It is deliberately broad enough to absorb typical STT hypotheses (punctuation,
 * spacing, mild phonetic drift) without being a second wake model — the on-device
 * "Hey Surge" detector remains the real trigger. This helper is for the voice path
 * (manual listening) so a spoken "hey surge, ..." can be handled the same way.
 */
object SurgeWakeExtractor {

    private val wakePattern = Regex(
        """
        \b(?:(?:hey|hello|hi|okay|ok|yo|listen|wake\s+up|dear)\s+(?:surge|surg|e|sarge|sirge)|(?:surge|surg)\s+(?:wake\s+up|please|online)|(?:surge|surg)|(?:hey|okay|ok|hello|hi)\s+google)\b
        """.trimIndent(),
        RegexOption.IGNORE_CASE
    )

    private val startMarker = Regex("start")
    private val endMarker = Regex("end")

    /**
     * Returns the command portion after a wake phrase, or null when there is none.
     * An empty command means only the wake phrase was spoken.
     */
    fun extract(raw: String): WakeExtractResult = analyze(raw).result

    /**
     * The command spoken after the wake phrase.
     *
     * Returns null when [raw] contains no wake phrase at all (so the caller can
     * leave ordinary speech alone). Returns an empty string for a bare wake
     * phrase, and the stripped command otherwise.
     */
    fun commandFrom(raw: String): String? = analyze(raw).let { analyzed ->
        if (analyzed.result == WakeExtractResult.NONE) null else analyzed.command
    }

    private data class Analyzed(val result: WakeExtractResult, val command: String)

    private fun analyze(raw: String): Analyzed {
        if (raw.isBlank()) return Analyzed(WakeExtractResult.NONE, "")
        val normalized = normalize(raw)
        if (normalized.isBlank()) return Analyzed(WakeExtractResult.NONE, "")

        val m = wakePattern.find(normalized)
        if (m == null) return Analyzed(WakeExtractResult.NONE, "")

        val after = normalized.substring(m.range.last + 1)
            .replaceFirst(Regex("""^[,\s!?\-:;]+"""), "")
            .trim()

        val before = normalized.substring(0, m.range.first)
            .replaceFirst(Regex("""[,\s!?\-:;]+$"""), "")
            .trim()

        val command = if (after.isNotEmpty()) {
            after.replaceFirst(Regex("""^(?:wake\s+up|please|online)\s*""", RegexOption.IGNORE_CASE), "").trim()
        } else if (before.isNotEmpty()) {
            val lb = before.lowercase()
            if (listOf("hey", "hello", "hi", "ok", "okay", "yo", "wake up").contains(lb)) "" else before
        } else ""

        val result = if (command.isEmpty()) WakeExtractResult.WOKE_ONLY else WakeExtractResult.COMMAND
        return Analyzed(result, command)
    }

    private fun normalize(text: String): String =
        text.replace(Regex("""j\s*\.?\s*a\s*\.?\s*r\s*\.?\s*v\s*\.?\s*i\s*\.?\s*s\s*\.?"""), "surge")
            .replace(Regex("[,;:!?]+"), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
}

/**
 * Jarvis-style confirmation / dismissal parsing, under Surge naming.
 */
object SurgeVoiceConfirmation {

    private val affirm = listOf(
        "yes", "yeah", "yep", "yup", "sure", "please", "do it", "turn it on",
        "turn on", "engage", "activate", "ok", "okay", "go ahead", "proceed",
        "definitely", "affirmative", "sounds good", "why not", "let's do it",
        "confirm", "confirmed"
    )
    private val decline = listOf(
        "no", "nope", "nah", "not now", "never mind", "nevermind", "don't",
        "cancel", "later", "dismiss", "leave it", "negative", "stop", "skip"
    )

    fun isAffirmative(input: String): Boolean {
        val t = normalize(input)
        return affirm.any { t == it || t.startsWith("$it ") }
    }

    fun isNegative(input: String): Boolean {
        val t = normalize(input)
        return decline.any { t == it || t.startsWith("$it ") }
    }

    private fun normalize(text: String): String =
        text.trim().lowercase()
            .replace(Regex("[,!?.]"), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
}

/**
 * Lightweight Jarvis-style voice session controller.
 *
 * This owns the Surge-side orchestration concerns that the existing
 * [VoiceManager] deliberately does not: phase lifecycle, wake extraction,
 * confirmation windows, follow-up windows, and speaking-coordinated state.
 * It delegates real TTS/STT to [VoiceManager] and wake detection to the
 * foreground service / [WakeRelay].
 */
class SurgeVoiceSession(
    private val voiceManager: VoiceManager,
    private val handler: Handler = Handler(Looper.getMainLooper())
) {
    var phase: SurgeVoicePhase = SurgeVoicePhase.IDLE
        private set

    fun setPhase(next: SurgeVoicePhase) {
        if (phase != next) {
            phase = next
            onPhaseChanged?.invoke(phase)
        }
    }

    /**
     * True while the session should keep listening after each reply finishes
     * (always-on or entered through a manual tap that explicitly requested it).
     */
    var shouldListenContinuously: Boolean = false

    /** Wake the session for 15s so a follow-up without the wake phrase still runs. */
    private var awakeUntil: Long = 0L

    var onPhaseChanged: ((SurgeVoicePhase) -> Unit)? = null
    var onWakeWord: (() -> Unit)? = null

    /** The spoken line last delivered to the session. */
    var lastSpoken: String = ""

    /** The spoken response most recently queued for the speaker. */
    var pendingSpoken: String = ""

    fun isWakeWordMode(): Boolean = shouldListenContinuously || awakeUntil > System.currentTimeMillis()

    fun wake() {
        awakeUntil = System.currentTimeMillis() + 15_000L
        setPhase(SurgeVoicePhase.LISTENING)
    }

    fun standDown() {
        awakeUntil = 0L
        setPhase(SurgeVoicePhase.IDLE)
    }

    /** Jarvis-style extraction applied to STT text in the voice path. */
    fun extractWake(text: String): WakeExtractResult = SurgeWakeExtractor.extract(text)

    fun parseConfirmation(text: String): Boolean = SurgeVoiceConfirmation.isAffirmative(text)
    fun parseDismissal(text: String): Boolean = SurgeVoiceConfirmation.isNegative(text)

    /**
     * Speak a spoken line through the existing voice pipeline, preserve it as
     * lastSpoken, and move the phase back to listening when continuous mode is on.
     */
    suspend fun speak(spoken: String, voiceName: String = SurgeVoices.DEFAULT.id, speed: Float = 1.0f, autoFollowUp: Boolean = true) {
        if (spoken.isBlank()) return
        lastSpoken = spoken
        pendingSpoken = spoken
        setPhase(SurgeVoicePhase.SPEAKING)
        voiceManager.speak(spoken, voiceName = voiceName, speed = speed)
        // Resume listening once speech is fully done when continuous mode is on.
        if (shouldListenContinuously || awakeUntil > System.currentTimeMillis()) {
            awaitVoiceQuiet()
            setPhase(SurgeVoicePhase.LISTENING)
            if (autoFollowUp) {
                // Jarvis-style follow-up window is opened by the caller after speak;
                // this method does not start a fresh recognizer to avoid colliding
                // with the caller's existing listening session.
            }
        } else {
            setPhase(SurgeVoicePhase.IDLE)
        }
    }

    /** Block until the voice manager is no longer speaking, then return. */
    private suspend fun awaitVoiceQuiet() {
        repeat(40) {
            if (!voiceManager.isSpeaking) return
            delay(120)
        }
    }

    /** Jarvis-style follow-up window: wait for up to [timeoutMs] then stand down. */
    suspend fun followUpWindow(timeoutMs: Long = 7_500L) {
        if (!shouldListenContinuously) {
            setPhase(SurgeVoicePhase.IDLE)
            return
        }
        awakeUntil = System.currentTimeMillis() + timeoutMs
        setPhase(SurgeVoicePhase.LISTENING)
        delay(timeoutMs)
        awakeUntil = 0L
        setPhase(SurgeVoicePhase.IDLE)
    }
}
