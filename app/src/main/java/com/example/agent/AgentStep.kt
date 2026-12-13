package com.example.agent

import org.json.JSONObject

/**
 * The fixed tool vocabulary Surge's phone-control agent may emit.
 *
 * Modelled on Jarvis' `TaskStep.supportedActions`, narrowed to the actions
 * Surge can actually perform through [com.example.control.SurgeAccessibilityService].
 * A model can only ever produce one of these — never arbitrary code.
 */
enum class AgentAction(val wire: String) {
    READ_SCREEN("read_screen"),
    OPEN_APP("open_app"),
    CLICK_TEXT("click_text"),
    TYPE_TEXT("type_text"),
    SCROLL("scroll"),
    PRESS_BACK("press_back"),
    PRESS_HOME("press_home"),
    WAIT("wait"),

    // Device tools: real platform APIs (ContentProviders + clock intents), so
    // they keep working with screen control switched off.
    READ_CALENDAR("read_calendar"),
    CREATE_EVENT("create_event"),
    FIND_CONTACT("find_contact"),
    SET_ALARM("set_alarm"),
    SET_TIMER("set_timer"),
    FIND_FILE("find_file"),

    DONE("done");

    companion object {
        fun fromWire(raw: String): AgentAction? = values().firstOrNull { it.wire == raw }
    }
}

/** True for actions that use platform providers instead of the screen. */
val AgentAction.isDeviceAction: Boolean
    get() = when (this) {
        AgentAction.READ_CALENDAR,
        AgentAction.CREATE_EVENT,
        AgentAction.FIND_CONTACT,
        AgentAction.SET_ALARM,
        AgentAction.SET_TIMER,
        AgentAction.FIND_FILE -> true
        else -> false
    }

/**
 * Screen macros can be replayed from skill memory; device actions must not be,
 * because replaying them would duplicate an event, alarm or timer.
 */
val AgentAction.isReplayable: Boolean
    get() = this != AgentAction.DONE && !isDeviceAction

/**
 * One atomic action decided by the planner, plus its parameters and reason.
 *
 * Wire format requested from the model (same shape Jarvis uses):
 * ```json
 * {"action":"click_text","params":{"text":"Wi-Fi"},"reasoning":"open Wi-Fi","is_complete":false}
 * ```
 */
data class AgentStep(
    val action: AgentAction,
    val params: Map<String, Any?> = emptyMap(),
    val reasoning: String = "",
    val isComplete: Boolean = false
) {
    /** Stable identity used to spot the agent looping on the same action. */
    val signature: String
        get() = buildString {
            append(action.wire)
            params.toSortedMap().forEach { (k, v) -> append('|').append(k).append('=').append(v) }
        }

    /** Round-trip form used to persist learned skills. */
    fun toJson(): JSONObject = JSONObject().apply {
        put("action", action.wire)
        if (params.isNotEmpty()) {
            val jsonParams = JSONObject()
            params.forEach { (key, value) -> if (value != null) jsonParams.put(key, value) }
            put("params", jsonParams)
        }
        if (reasoning.isNotEmpty()) put("reasoning", reasoning)
    }

    fun stringParam(key: String): String? =
        params[key]?.toString()?.trim()?.takeIf { it.isNotEmpty() }

    fun intParam(key: String): Int? = when (val v = params[key]) {
        is Int -> v
        is Number -> v.toInt()
        is String -> v.toIntOrNull() ?: v.toDoubleOrNull()?.toInt()
        else -> null
    }

    companion object {
        private val FENCE = Regex("```(?:json)?\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE)
        private val KNOWN_PARAMS = listOf(
            "app", "app_name", "package", "target", "name",
            "text", "label", "value", "query",
            "direction", "millis", "duration",
            "title", "time", "hour", "minute", "minutes", "seconds",
            "days", "start_minutes", "contact", "file", "limit"
        )

        /**
         * Extracts a step from raw model output, tolerating markdown fences,
         * leading prose, action aliases and plain-English answers from small
         * local models. Returns null when nothing usable can be found, so the
         * caller can report the failure instead of guessing.
         */
        fun parse(aiText: String): AgentStep? {
            var text = aiText.trim()
            if (text.isEmpty()) return null
            FENCE.find(text)?.let { text = it.groupValues[1].trim() }

            extractJson(text)?.let { json -> fromJson(json)?.let { return it } }
            return fromProse(text)
        }

        private fun extractJson(text: String): JSONObject? {
            runCatching { JSONObject(text) }.getOrNull()?.let { if (it.has("action")) return it }
            var start = 0
            while (start < text.length) {
                val brace = text.indexOf('{', start)
                if (brace < 0) break
                var depth = 0
                var end = -1
                for (i in brace until text.length) {
                    when (text[i]) {
                        '{' -> depth++
                        '}' -> {
                            depth--
                            if (depth == 0) {
                                end = i
                                break
                            }
                        }
                    }
                }
                if (end > brace) {
                    val candidate = text.substring(brace, end + 1)
                    if ("\"action\"" in candidate) {
                        runCatching { JSONObject(candidate) }.getOrNull()?.let { return it }
                    }
                    start = brace + 1
                } else {
                    break
                }
            }
            return null
        }

        private fun fromJson(json: JSONObject): AgentStep? {
            var raw = json.optString("action", "").trim().lowercase()
            if (raw.isEmpty()) return null

            val params = LinkedHashMap<String, Any?>()
            json.optJSONObject("params")?.let { obj ->
                for (key in obj.keys()) {
                    val value = obj.opt(key)
                    params[key] = if (value == JSONObject.NULL) null else value
                }
            }
            // Some local models put parameters at the top level instead of in
            // a nested "params" object.
            if (params.isEmpty()) {
                for (key in KNOWN_PARAMS) {
                    if (json.has(key)) {
                        val value = json.opt(key)
                        params[key] = if (value == JSONObject.NULL) null else value
                    }
                }
            }

            raw = normalize(raw, params)
            val action = AgentAction.fromWire(raw) ?: return null
            return AgentStep(
                action = action,
                params = params,
                reasoning = json.optString("reasoning", ""),
                isComplete = action == AgentAction.DONE ||
                    json.optBoolean("is_complete", false) ||
                    json.optBoolean("isComplete", false)
            )
        }

        private fun MutableMap<String, Any?>.isBlankParam(key: String): Boolean {
            val value = this[key] ?: return true
            return value.toString().isBlank()
        }

        /** Maps the aliases various models produce onto the wire vocabulary. */
        private fun normalize(raw: String, params: MutableMap<String, Any?>): String = when (raw) {
            "open", "launch", "start", "openapp", "launch_app" -> {
                if (params.isBlankParam("app")) {
                    params["app"] = params["app_name"] ?: params["package"]
                        ?: params["target"] ?: params["name"] ?: ""
                }
                AgentAction.OPEN_APP.wire
            }
            "click", "tap", "press", "touch" -> {
                if (params.isBlankParam("text")) {
                    params["text"] = params["label"] ?: params["target"]
                        ?: params["name"] ?: params["value"] ?: ""
                }
                AgentAction.CLICK_TEXT.wire
            }
            "type", "input", "write", "enter_text", "set_text" -> {
                if (params.isBlankParam("text")) {
                    params["text"] = params["input"] ?: params["query"]
                        ?: params["value"] ?: params["content"] ?: ""
                }
                AgentAction.TYPE_TEXT.wire
            }
            "back" -> AgentAction.PRESS_BACK.wire
            "home" -> AgentAction.PRESS_HOME.wire
            "read", "screen", "describe_screen", "readscreen" -> AgentAction.READ_SCREEN.wire
            "wait", "sleep" -> AgentAction.WAIT.wire
            "read_calendar", "calendar", "check_calendar", "my_schedule", "read_events" ->
                AgentAction.READ_CALENDAR.wire
            "create_event", "add_event", "new_event", "schedule_event" -> AgentAction.CREATE_EVENT.wire
            "find_contact", "contact", "lookup_contact", "find_phone" -> AgentAction.FIND_CONTACT.wire
            "set_alarm", "alarm", "create_alarm", "wake_me" -> AgentAction.SET_ALARM.wire
            "set_timer", "timer", "start_timer", "countdown" -> AgentAction.SET_TIMER.wire
            "find_file", "find_files", "search_files", "file", "lookup_file" -> AgentAction.FIND_FILE.wire
            "finish", "complete", "completed", "success", "end" -> AgentAction.DONE.wire
            else -> raw
        }

        /** Last-resort parsing of prose answers ("I will launch the Play Store"). */
        private fun fromProse(text: String): AgentStep? {
            val lower = text.lowercase()

            if (lower.contains("task complete") || lower.contains("task completed") ||
                lower.contains("goal complete") || lower.contains("finished") ||
                lower.trim() in setOf("done", "done.")
            ) {
                return AgentStep(
                    action = AgentAction.DONE,
                    reasoning = text.take(120),
                    isComplete = true
                )
            }

            Regex("""(?:open|launch|start)\s+(?:the\s+)?([A-Za-z0-9 .&'+-]{2,40}?)(?:\s+app\b|\s+and\b|[.,\n]|$)""",
                RegexOption.IGNORE_CASE).find(text)?.let { match ->
                val app = match.groupValues[1].trim().removeSuffix("app").trim()
                if (app.isNotEmpty()) {
                    return AgentStep(
                        action = AgentAction.OPEN_APP,
                        params = mapOf("app" to app),
                        reasoning = "Read intent: open $app"
                    )
                }
            }

            Regex("""(?:click|tap|press)\s+(?:on\s+)?(?:the\s+)?["']?([^"'\n.]{2,50}?)["']?(?:[.,\n]|$)""",
                RegexOption.IGNORE_CASE).find(text)?.let { match ->
                val target = match.groupValues[1]
                    .replace(Regex("""^\s*\[\d+]\s*"""), "")
                    .replace(Regex("""^\s*\([A-Za-z]+\)\s*"""), "")
                    .trim()
                if (target.isNotEmpty()) {
                    return AgentStep(
                        action = AgentAction.CLICK_TEXT,
                        params = mapOf("text" to target),
                        reasoning = "Read intent: click $target"
                    )
                }
            }

            Regex("""(?:type|enter|search for)\s+["']?([^"'\n.]{1,50}?)["']?(?:[.,\n]|$)""",
                RegexOption.IGNORE_CASE).find(text)?.let { match ->
                val value = match.groupValues[1].trim()
                if (value.isNotEmpty()) {
                    return AgentStep(
                        action = AgentAction.TYPE_TEXT,
                        params = mapOf("text" to value),
                        reasoning = "Read intent: type $value"
                    )
                }
            }

            return null
        }
    }
}
