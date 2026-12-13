package com.example.voice

/**
 * Pure, Android-free recognition of natural Surge voice commands.
 *
 * [recognize] inspects a cleaned transcript and decides whether it is a Surge
 * command (search the web, clear chat, stop speaking, read aloud, create an
 * image, open settings, cancel) or plain dictation. Matching is intentionally
 * phrase-based and forgiving of word choice, never exact-command-string based.
 */
sealed class VoiceCommand {
    data object None : VoiceCommand()
    data class AutoSend(val text: String) : VoiceCommand()
    data class WebSearch(val query: String) : VoiceCommand()
    data class CreateImage(val prompt: String) : VoiceCommand()
    data object ReadAloud : VoiceCommand()
    data object StopSpeaking : VoiceCommand()
    data object ClearChat : VoiceCommand()
    data object OpenSettings : VoiceCommand()
    data object Cancel : VoiceCommand()
}

object VoiceCommands {

    private val CANCEL = Regex(
        "^(?:never mind|nevermind|forget it|forget that|scratch that|cancel|cancel that|not that)$",
        RegexOption.IGNORE_CASE
    )

    private val STOP_SPEAKING = Regex(
        "^(?:stop(?: speaking| talking)?|shut up|be quiet|quiet|silence)(?: now)?$",
        RegexOption.IGNORE_CASE
    )

    private val OPEN_SETTINGS = Regex(
        "^(?:open|go to|show me) (?:the |my )?settings$",
        RegexOption.IGNORE_CASE
    )

    private val CLEAR_CHAT = Regex(
        "^(?:clear|wipe|delete|empty) (?:the |this )?(?:chat|conversation|history|chat history|messages|all messages)$",
        RegexOption.IGNORE_CASE
    )

    private val READ_ALOUD = Regex(
        "^read(?: (?:that|this|it|the last reply))?(?: again| back| aloud| out loud)?$",
        RegexOption.IGNORE_CASE
    )

    private val WEB_SEARCH = Regex(
        "^search (?:the )?web(?: for (.*))?$",
        RegexOption.IGNORE_CASE
    )

    private val WEB_SEARCH_SHORT = Regex(
        "^web search(?: (?:for )?(.*))?$",
        RegexOption.IGNORE_CASE
    )

    private val CREATE_IMAGE = Regex(
        "^(?:please\\s+)?(?:generate|create|make|draw|paint|design)\\s+(?:a|an|the)?\\s*(?:image|picture|photo|painting|drawing|illustration)s?\\s*(?:of|showing|depicting)\\s+(.*)$",
        RegexOption.IGNORE_CASE
    )

    private val AUTO_SEND_QUERY = Regex(
        "^(?:explain|summarize|describe|elaborate|in short|tl;dr)(?: (?:this|that|it))?(?: (?:to|for) me)?(?: .*)?$",
        RegexOption.IGNORE_CASE
    )

    fun recognize(raw: String): VoiceCommand {
        val probe = raw.trim()
            .removeSuffix(".")
            .removeSuffix("!")
            .removeSuffix("?")
            .trim()
        if (probe.isEmpty()) return VoiceCommand.None
        return when {
            CANCEL.matches(probe) -> VoiceCommand.Cancel
            STOP_SPEAKING.matches(probe) -> VoiceCommand.StopSpeaking
            OPEN_SETTINGS.matches(probe) -> VoiceCommand.OpenSettings
            CLEAR_CHAT.matches(probe) -> VoiceCommand.ClearChat
            READ_ALOUD.matches(probe) -> VoiceCommand.ReadAloud
            WEB_SEARCH.containsMatchIn(probe) -> VoiceCommand.WebSearch(cleanQuery(WEB_SEARCH.find(probe)).orEmpty())
            WEB_SEARCH_SHORT.containsMatchIn(probe) -> VoiceCommand.WebSearch(cleanQuery(WEB_SEARCH_SHORT.find(probe)).orEmpty())
            CREATE_IMAGE.containsMatchIn(probe) -> VoiceCommand.CreateImage(cleanQuery(CREATE_IMAGE.find(probe)).orEmpty())
            AUTO_SEND_QUERY.matches(probe) -> VoiceCommand.AutoSend(raw.trim())
            else -> VoiceCommand.None
        }
    }

    private fun cleanQuery(match: MatchResult?): String? {
        val group = match?.groupValues?.getOrNull(1)?.trim().orEmpty()
        return if (group.isEmpty()) null else group
    }
}