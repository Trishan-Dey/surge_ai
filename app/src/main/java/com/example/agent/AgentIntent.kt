package com.example.agent

/**
 * Coarse routing decision for one user turn.
 *
 * The agent deliberately does not own normal conversation: [Chat] is handed
 * back to Surge's existing chat pipeline, so introducing the agent cannot
 * regress the current send/stream/TTS path.
 */
sealed interface AgentIntent {
    /** Ordinary conversation - leave it to the existing Surge pipeline. */
    data class Chat(val text: String) : AgentIntent

    /** A single, named command with an optional argument. */
    data class Command(val name: String, val argument: String = "") : AgentIntent

    /** A goal that may need several validated tool steps. */
    data class Task(val goal: String) : AgentIntent

    /** A device-control request. Execution is gated by the device layer. */
    data class Device(val description: String) : AgentIntent

    /** Abort the active task or voice session. */
    data object Cancel : AgentIntent
}

/**
 * Deterministic first-pass router.
 *
 * It only claims turns with unambiguous shapes and leaves everything else as
 * normal chat. An optional classifier can be layered on later without changing
 * any caller; the rules remain the safe fallback when the model is unavailable.
 */
class AgentIntentRouter(
    private val classifier: (suspend (String) -> AgentIntent?)? = null
) {
    private val cancel = Regex(
        "^(cancel|stop|never mind|forget it)(\\s+.*)?$",
        RegexOption.IGNORE_CASE
    )
    private val remember = Regex(
        "^remember(?:\\s+that)?\\s+(.+)$",
        RegexOption.IGNORE_CASE
    )
    private val open = Regex(
        "^open\\s+([a-z0-9][\\w .&'\\-]{0,60})$",
        RegexOption.IGNORE_CASE
    )
    private val deviceCues = Regex(
        "\\b(on my (?:phone|screen)|tap|swipe|scroll|press back|notification)\\b",
        RegexOption.IGNORE_CASE
    )

    suspend fun route(raw: String): AgentIntent {
        val text = raw.trim()
        if (text.isEmpty()) return AgentIntent.Chat("")
        classifier?.invoke(text)?.let { return it }
        if (cancel.matches(text)) return AgentIntent.Cancel
        remember.find(text)?.let {
            return AgentIntent.Command("memory.remember", it.groupValues[1].trim())
        }
        open.find(text)?.let {
            return AgentIntent.Device("Open ${it.groupValues[1].trim()}")
        }
        if (deviceCues.containsMatchIn(text)) return AgentIntent.Device(text)
        return AgentIntent.Chat(text)
    }
}
