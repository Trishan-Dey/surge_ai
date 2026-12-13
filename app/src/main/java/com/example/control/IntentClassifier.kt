package com.example.control

/**
 * Distinguishes normal chat from device-control requests using Surge's
 * existing pipeline vocabulary — no second AI system.
 */
object IntentClassifier {

    enum class Kind { NORMAL_CHAT, ANDROID_ACTION, SCREEN_READING, CONSEQUENTIAL }

    private val actionVerbs = listOf(
        "open ", "launch ", "go to ", "go back", "press back",
        "scroll ", "swipe ", "click ", "tap ", "type ", "turn on ", "turn off ",
        "enable ", "disable ", "settings", "wifi", "wi-fi", "bluetooth"
    )
    private val screenReads = listOf(
        "what is on my screen", "read my screen", "what's on my screen",
        "describe my screen", "what am i looking at"
    )

    fun classify(text: String): Kind {
        val t = text.trim().lowercase()
        if (screenReads.any { it in t }) return Kind.SCREEN_READING
        if (ActionValidator.needsConfirmation(text)) return Kind.CONSEQUENTIAL
        // "Open YouTube" / "Open Settings" / "Go back" / "Scroll down"
        if (actionVerbs.any { t.startsWith(it) || " ${it.trim()} " in " $t " }) {
            // Guard: "open question", "settings of photosynthesis" stay chat.
            if (t.startsWith("open ") && t.split(" ").size <= 4) return Kind.ANDROID_ACTION
            if (listOf("go back", "press back", "scroll", "swipe", "click", "tap")
                .any { it in t } && t.length < 60
            ) return Kind.ANDROID_ACTION
            if ("settings" in t && t.length < 60) return Kind.ANDROID_ACTION
        }
        return Kind.NORMAL_CHAT
    }

    /** Minimal deterministic planner for common utterances (LLM refines the rest). */
    fun plan(text: String): List<AndroidAction> {
        val t = text.trim()
        val lower = t.lowercase()
        if (lower == "go back" || lower == "press back") return listOf(AndroidAction.PressBack)
        if ("scroll down" in lower) return listOf(AndroidAction.Scroll(AndroidAction.Scroll.Direction.DOWN))
        if ("scroll up" in lower) return listOf(AndroidAction.Scroll(AndroidAction.Scroll.Direction.UP))
        val openMatch = Regex("(?i)^(?:open|launch)\\s+(.+?)\\.?\$").find(t)
        if (openMatch != null) {
            val target = openMatch.groupValues[1].trim()
            if (target.equals("settings", ignoreCase = true)) {
                return listOf(AndroidAction.OpenApp("Settings"))
            }
            return listOf(AndroidAction.OpenApp(target))
        }
        val wifiMatch = Regex("(?i)wi-?fi").find(t)
        if (wifiMatch != null && "setting" in lower) {
            return listOf(AndroidAction.OpenApp("Settings"), AndroidAction.Click("Wi-Fi"))
        }
        if (classify(text) == Kind.SCREEN_READING) return listOf(AndroidAction.ReadScreen)
        return emptyList()
    }
}
