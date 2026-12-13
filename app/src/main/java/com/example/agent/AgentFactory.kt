package com.example.agent

import android.content.Context
import com.example.agent.tools.ClickTextTool
import com.example.agent.tools.CreateEventTool
import com.example.agent.tools.CurrentTimeTool
import com.example.agent.tools.EchoTool
import com.example.agent.tools.FindContactTool
import com.example.agent.tools.FindFileTool
import com.example.agent.tools.ForgetMemoryTool
import com.example.agent.tools.NavigateTool
import com.example.agent.tools.OpenAppTool
import com.example.agent.tools.ReadCalendarTool
import com.example.agent.tools.ReadScreenTool
import com.example.agent.tools.RecallMemoryTool
import com.example.agent.tools.RememberMemoryTool
import com.example.agent.tools.SetAlarmTool
import com.example.agent.tools.SetTimerTool
import com.example.agent.tools.TypeTextTool
import com.example.device.DeviceTools
import kotlinx.coroutines.CoroutineScope

/**
 * Feature flag for the agent layer.
 *
 * Off by default: no existing chat, voice or account path is touched until a
 * caller explicitly opts in. This keeps Phase 1 testable without changing
 * production behaviour.
 */
object AgentFeature {
    /**
     * The typed action layer is now wired into production chat. Normal
     * conversation still bypasses it entirely: only unambiguous command
     * shapes become plans. The flag remains for tests/tools that want to
     * exercise the agent in isolation.
     */
    @Volatile
    var enabled: Boolean = true
}

/**
 * Default wiring for the safe Phase 1 capability set. Device control, research,
 * vision and productivity tools are added in later phases and must be
 * registered here explicitly.
 */
object AgentFactory {

    private val timeRe = Regex(
        "^(what(?:'s| is) the time(?: now)?|what time is it|current time|time now)\\??$",
        RegexOption.IGNORE_CASE
    )
    private val echoRe = Regex(
        "^repeat(?:\\s+after me)?[: ]\\s*(.+)$",
        RegexOption.IGNORE_CASE
    )
    private val rememberRe = Regex(
        "^remember(?:\\s+that)?\\s+(.+)$",
        RegexOption.IGNORE_CASE
    )
    private val recallRe = Regex(
        "^(?:what do you remember about|recall|do you remember)\\s+(.+)$",
        RegexOption.IGNORE_CASE
    )
    private val forgetRe = Regex(
        "^forget(?:\\s+my)?(?:\\s+memory)?(?:\\s+about)?\\s+(.+)$",
        RegexOption.IGNORE_CASE
    )

    // --- Unambiguous action shapes -----------------------------------------
    // These only claim turns that clearly name a phone action. Everything
    // else falls through to normal conversation.

    private val openAppRe = Regex(
        "^(?:open|launch|start|run)\\s+(?:the\\s+)?([a-z0-9][\\w .&'+\\-]{0,40}?)(?:\\s+app)?[.!?]?$",
        RegexOption.IGNORE_CASE
    )
    private val readCalendarRe = Regex(
        "^(?:what(?:'s| is)\\s+(?:on\\s+)?my\\s+(?:calendar|schedule|agenda)|" +
            "what(?:'s| is)\\s+my\\s+(?:calendar|schedule|agenda)(?:\\s+like)?|" +
            "(?:read|check|show)(?:\\s+me)?\\s+my\\s+(?:calendar|schedule|agenda|events)|" +
            "(?:my|upcoming)\\s+(?:calendar|schedule|events|agenda)|" +
            "do\\s+i\\s+have\\s+(?:any\\s+)?(?:events|meetings|appointments))(.*)$",
        RegexOption.IGNORE_CASE
    )
    private val createEventRe = Regex(
        "^(?:schedule|create|add)\\s+(?:an?\\s+)?(?:event|meeting|appointment|reminder)" +
            "(?:\\s+(?:called|titled|named))?\\s+(.+)$",
        RegexOption.IGNORE_CASE
    )
    private val findContactRe = Regex(
        "^(?:find|look\\s+up|search\\s+for|get)\\s+(?:my\\s+)?contact\\s+(.+)$",
        RegexOption.IGNORE_CASE
    )
    private val contactNumberRe = Regex(
        "^(?:what(?:'s| is)\\s+the\\s+)?(?:phone\\s+)?(?:number|contact)\\s+(?:of|for)\\s+(.+)$",
        RegexOption.IGNORE_CASE
    )
    private val contactPossessiveRe = Regex(
        "^(?:find|look\\s+up|get)\\s+(.+?)(?:'s)?\\s+(?:phone\\s+)?(?:number|contact)$",
        RegexOption.IGNORE_CASE
    )
    private val alarmRe = Regex(
        "^(?:set|create|make)\\s+(?:an?\\s+)?alarm\\s+(?:for\\s+|at\\s+)?" +
            "(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)?" +
            "(?:\\s+(?:to|for|called|labelled|labeled)\\s+(.+))?$",
        RegexOption.IGNORE_CASE
    )
    private val wakeMeRe = Regex(
        "^wake\\s+me\\s+(?:up\\s+)?at\\s+(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)?$",
        RegexOption.IGNORE_CASE
    )
    private val timerRe = Regex(
        "^(?:set|start|create|put\\s+on)\\s+(?:a\\s+)?timer\\s+(?:for\\s+)?" +
            "(\\d{1,4})\\s*(seconds?|secs?|minutes?|mins?|hours?|hrs?)" +
            "(?:\\s+(?:to|for|called|labelled|labeled)\\s+(.+))?$",
        RegexOption.IGNORE_CASE
    )
    private val timerShortRe = Regex(
        "^(?:timer|countdown)\\s+(?:for\\s+)?(\\d{1,4})\\s*" +
            "(seconds?|secs?|minutes?|mins?|hours?|hrs?)$",
        RegexOption.IGNORE_CASE
    )
    private val findFileRe = Regex(
        "^(?:find|search\\s+for|look\\s+for|locate)\\s+(?:a\\s+|my\\s+)?" +
            "file\\s+(?:called\\s+|named\\s+|about\\s+)?(.+)$",
        RegexOption.IGNORE_CASE
    )
    private val readScreenRe = Regex(
        "^(?:read|describe)\\s+(?:my|the)\\s+screen$|" +
            "^what(?:'s| is)\\s+(?:on|shown\\s+on)\\s+my\\s+screen\\??$|" +
            "^what\\s+am\\s+i\\s+looking\\s+at\\??$",
        RegexOption.IGNORE_CASE
    )
    private val navigateRe = Regex(
        "^(?:go|press)\\s+back$|^(?:press\\s+the\\s+)?back\\s+button$|" +
            "^(?:go|press)\\s+home$|^scroll\\s+(up|down|left|right)$|" +
            "^swipe\\s+(up|down|left|right)$",
        RegexOption.IGNORE_CASE
    )
    private val clickRe = Regex(
        // "click"/"tap" are UI verbs; "press" is deliberately excluded because
        // "press back/home" is handled by navigateRe and "press the issue" is
        // ordinary prose. The target is bounded so long sentences don't match.
        "^(?:click|tap)\\s+(?:on\\s+)?(?:the\\s+)?([\\w .&'+\\-]{1,40}?)(?:\\s+button)?[.!?]?$",
        RegexOption.IGNORE_CASE
    )
    private val typeRe = Regex(
        // Require a field-like destination so phrases such as "enter the room
        // in the morning" stay ordinary conversation.
        "^(?:type|enter)\\s+(.+?)\\s+(?:into|in)\\s+(?:the\\s+)?" +
            "([\\w .&'\\-]{1,40}?(?:field|box|bar|input|search|form|area|app|screen))$",
        RegexOption.IGNORE_CASE
    )

    fun defaultTools(memory: AgentMemory): ToolRegistry = ToolRegistry.of(
        EchoTool(),
        CurrentTimeTool(),
        RememberMemoryTool(memory),
        RecallMemoryTool(memory),
        ForgetMemoryTool(memory)
    )

    /**
     * Tools that touch the real phone. Kept separate from the safe Phase 1
     * set so the production chat path can opt into them without changing the
     * existing agent factory contract used by unit tests.
     */
    fun actionRegistry(context: Context, deviceTools: DeviceTools): ToolRegistry = ToolRegistry.of(
        OpenAppTool(context),
        ReadScreenTool(),
        NavigateTool(),
        ClickTextTool(),
        TypeTextTool(),
        ReadCalendarTool(deviceTools),
        CreateEventTool(deviceTools),
        FindContactTool(deviceTools),
        SetAlarmTool(deviceTools),
        SetTimerTool(deviceTools),
        FindFileTool(deviceTools)
    )

    fun actionPlanner(): Planner = DeterministicPlanner(
        listOf(
            PlanningRule { goal ->
                readCalendarRe.find(goal)?.let {
                    val days = calendarDays(goal)
                    single(goal, "device_read_calendar", mapOf("days" to days.toString()), "Read the calendar")
                }
            },
            PlanningRule { goal ->
                createEventRe.find(goal)?.groupValues?.getOrNull(1)?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { title ->
                        single(
                            goal,
                            "device_create_event",
                            mapOf("title" to title.take(200)),
                            "Create a calendar event"
                        )
                    }
            },
            PlanningRule { goal ->
                val name = findContactRe.find(goal)?.groupValues?.getOrNull(1)
                    ?: contactNumberRe.find(goal)?.groupValues?.getOrNull(1)
                    ?: contactPossessiveRe.find(goal)?.groupValues?.getOrNull(1)
                name?.trim()?.takeIf { it.isNotEmpty() }?.let {
                    single(goal, "device_find_contact", mapOf("name" to it.take(80)), "Look up the contact")
                }
            },
            PlanningRule { goal ->
                val match = alarmRe.find(goal) ?: wakeMeRe.find(goal) ?: return@PlanningRule null
                val args = alarmArguments(
                    hour = match.groupValues.getOrNull(1).orEmpty(),
                    minute = match.groupValues.getOrNull(2).orEmpty(),
                    meridiem = match.groupValues.getOrNull(3).orEmpty(),
                    label = match.groupValues.getOrNull(4).orEmpty()
                ) ?: return@PlanningRule null
                single(goal, "device_set_alarm", args, "Set an alarm")
            },
            PlanningRule { goal ->
                val match = timerRe.find(goal) ?: timerShortRe.find(goal) ?: return@PlanningRule null
                val seconds = timerSeconds(
                    value = match.groupValues.getOrNull(1).orEmpty(),
                    unit = match.groupValues.getOrNull(2).orEmpty()
                ) ?: return@PlanningRule null
                val label = match.groupValues.getOrNull(3).orEmpty().trim()
                val args = buildMap {
                    put("seconds", seconds.toString())
                    if (label.isNotEmpty()) put("label", label.take(80))
                }
                single(goal, "device_set_timer", args, "Start a timer")
            },
            PlanningRule { goal ->
                findFileRe.find(goal)?.groupValues?.getOrNull(1)?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { query ->
                        single(goal, "device_find_file", mapOf("query" to query.take(120)), "Search the library")
                    }
            },
            PlanningRule { goal ->
                if (readScreenRe.matches(goal)) {
                    single(goal, "device_read_screen", emptyMap(), "Read the screen")
                } else {
                    null
                }
            },
            PlanningRule { goal ->
                val match = navigateRe.find(goal) ?: return@PlanningRule null
                val lower = goal.lowercase().trim()
                val action = when {
                    lower.endsWith("back") || lower.contains("back button") -> "back"
                    lower.endsWith("home") -> "home"
                    else -> "scroll_${match.groupValues.getOrNull(1).orEmpty().lowercase().ifBlank { "down" }}"
                }
                single(goal, "device_navigate", mapOf("action" to action), "Navigate on screen")
            },
            PlanningRule { goal ->
                if (goal.trim().length > 120) return@PlanningRule null
                clickRe.find(goal)?.groupValues?.getOrNull(1)?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { label ->
                        single(goal, "device_click", mapOf("text" to label), "Tap a visible control")
                    }
            },
            PlanningRule { goal ->
                typeRe.find(goal)?.let { match ->
                    val text = match.groupValues.getOrNull(1).orEmpty().trim()
                    if (text.isEmpty()) null
                    else single(goal, "device_type_text", mapOf("text" to text), "Type into the focused field")
                }
            },
            PlanningRule { goal ->
                openAppRe.find(goal)?.groupValues?.getOrNull(1)?.trim()
                    ?.takeIf { target ->
                        target.isNotBlank() &&
                            target.split(Regex("\\s+")).size <= 4 &&
                            !target.contains(" of ", ignoreCase = true)
                    }
                    ?.let { target ->
                        single(
                            goal,
                            "device_open_app",
                            mapOf("target" to target.removeSuffix(" app").trim()),
                            "Open an app"
                        )
                    }
            }
        )
    )

    /**
     * Production action layer: typed tools, deterministic planning, and the
     * shared validate/confirm/verify executor.
     */
    fun actionLayer(context: Context, deviceTools: DeviceTools): ActionLayer {
        val registry = actionRegistry(context, deviceTools)
        return ActionLayer(
            registry = registry,
            planner = actionPlanner(),
            executor = AgentExecutor(registry)
        )
    }

    /** True when [goal] resolves to an installed app, so the caller can decide
     *  whether "open X" is an action or ordinary conversation. */
    fun canOpenApp(context: Context, target: String): Boolean =
        com.example.agent.tools.AppResolver.resolve(context, target) != null

    fun defaultPlanner(): Planner = DeterministicPlanner(
        listOf(
            PlanningRule { goal ->
                if (timeRe.matches(goal)) {
                    single(goal, "time_now", emptyMap(), "Read the clock")
                } else {
                    null
                }
            },
            PlanningRule { goal ->
                echoRe.find(goal)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
                    ?.let { text ->
                        single(goal, "tool_echo", mapOf("text" to text), "Repeat the text")
                    }
            },
            PlanningRule { goal ->
                rememberRe.find(goal)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
                    ?.let { value ->
                        single(goal, "memory_remember", mapOf("value" to value), "Remember the note")
                    }
            },
            PlanningRule { goal ->
                recallRe.find(goal)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
                    ?.let { query ->
                        single(goal, "memory_recall", mapOf("query" to query), "Recall matching notes")
                    }
            },
            PlanningRule { goal ->
                forgetRe.find(goal)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
                    ?.let { key ->
                        single(goal, "memory_forget", mapOf("key" to key), "Forget the note")
                    }
            }
        )
    )

    fun create(
        scope: CoroutineScope,
        memory: AgentMemory = AgentMemory()
    ): AgentOrchestrator {
        val registry = defaultTools(memory)
        return AgentOrchestrator(
            planner = defaultPlanner(),
            executor = AgentExecutor(registry),
            scope = scope
        )
    }

    private fun single(
        goal: String,
        toolId: String,
        arguments: Map<String, String>,
        description: String
    ): Plan = Plan(
        goal = goal,
        steps = listOf(PlanStep(0, toolId, arguments, description)),
        summary = description
    )

    private fun calendarDays(rest: String): Int {
        val text = rest.lowercase()
        return when {
            "week" in text -> 7
            "tomorrow" in text -> 2
            else -> 1
        }
    }

    private fun alarmArguments(
        hour: String,
        minute: String,
        meridiem: String,
        label: String
    ): Map<String, String>? {
        var h = hour.toIntOrNull() ?: return null
        val m = if (minute.isBlank()) 0 else minute.toIntOrNull() ?: return null
        when (meridiem.lowercase()) {
            "pm" -> if (h in 1..11) h += 12
            "am" -> if (h == 12) h = 0
        }
        if (h !in 0..23 || m !in 0..59) return null
        return buildMap {
            put("hour", h.toString())
            put("minute", m.toString())
            val cleanLabel = label.trim()
            if (cleanLabel.isNotEmpty()) put("label", cleanLabel.take(80))
        }
    }

    private fun timerSeconds(value: String, unit: String): Int? {
        val amount = value.toIntOrNull() ?: return null
        if (amount <= 0) return null
        val multiplier = when (unit.lowercase()) {
            "hour", "hours", "hr", "hrs" -> 3600
            "minute", "minutes", "min", "mins" -> 60
            else -> 1
        }
        val seconds = amount.toLong() * multiplier
        return seconds.coerceAtMost(24L * 60L * 60L).toInt()
    }
}
