package com.example.agent.tools

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import com.example.agent.AgentTool
import com.example.agent.RiskLevel
import com.example.agent.ToolCall
import com.example.agent.ToolContext
import com.example.agent.ToolParameter
import com.example.agent.ToolResult
import com.example.agent.ToolSpec
import com.example.control.ScreenContext
import com.example.control.SurgeAccessibilityService
import com.example.device.DeviceCommand
import com.example.device.DeviceTools
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Typed, validated tools that perform real phone actions.
 *
 * Two separate paths, deliberately:
 *  - App launch uses the platform PackageManager/Intent APIs, so it works even
 *    when Android Control (the accessibility service) is off.
 *  - Screen reads and gestures use only the manifest-declared
 *    [SurgeAccessibilityService], never the inert duplicate control package.
 *
 * Every tool reports the outcome it actually observed. When a launch cannot be
 * confirmed by looking at the foreground package, the result says so instead
 * of pretending the app opened.
 */
internal data class ResolvedApp(
    val packageName: String,
    val label: String,
    val launchIntent: Intent
)

internal object AppResolver {

    private val aliases = mapOf(
        "settings" to "com.android.settings",
        "chrome" to "com.android.chrome",
        "youtube" to "com.google.android.youtube",
        "gmail" to "com.google.android.gm",
        "maps" to "com.google.android.apps.maps",
        "google maps" to "com.google.android.apps.maps",
        "camera" to "com.android.camera",
        "clock" to "com.android.deskclock",
        "photos" to "com.google.android.apps.photos",
        "play store" to "com.android.vending",
        "calculator" to "com.android.calculator2"
    )

    fun resolve(context: Context, rawTarget: String): ResolvedApp? {
        val target = rawTarget.trim().trim('.', '!', '?')
            .removeSuffix(" app").trim()
        if (target.isBlank()) return null
        val pm = context.packageManager

        aliases[target.lowercase()]?.let { pkg -> return fromPackage(context, pkg) }
        if (target.contains('.') && !target.contains(' ')) {
            fromPackage(context, target)?.let { return it }
        }

        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val candidates = pm.queryIntentActivities(launcherIntent, 0)
            .mapNotNull { info ->
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                val label = runCatching {
                    pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
                }.getOrDefault(pkg)
                pkg to label
            }
            .distinctBy { it.first }

        val exact = candidates.firstOrNull { it.second.equals(target, ignoreCase = true) }
        val partial = candidates.firstOrNull {
            it.second.contains(target, ignoreCase = true) ||
                it.first.contains(target.lowercase())
        }
        val chosen = exact ?: partial ?: return null
        return fromPackage(context, chosen.first, chosen.second)
    }

    private fun fromPackage(context: Context, pkg: String, knownLabel: String? = null): ResolvedApp? {
        val pm = context.packageManager
        val intent = pm.getLaunchIntentForPackage(pkg) ?: return null
        val label = knownLabel ?: runCatching {
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg)
        return ResolvedApp(pkg, label, intent)
    }
}

/** Opens an installed app through its launcher intent and verifies what came up. */
class OpenAppTool(private val context: Context) : AgentTool {
    override val spec = ToolSpec(
        id = "device_open_app",
        description = "Open an installed app by name or package.",
        risk = RiskLevel.LOW,
        parameters = listOf(
            ToolParameter(
                name = "target",
                description = "App name or package name",
                required = true,
                maxLength = 80
            )
        )
    )

    override suspend fun execute(call: ToolCall, context: ToolContext): ToolResult {
        val target = call.arguments["target"].orEmpty()
        val resolved = AppResolver.resolve(this.context, target)
            ?: return ToolResult.fail("I couldn't find an installed app called \"$target\".")

        val opened = withContext(Dispatchers.Main) {
            try {
                this@OpenAppTool.context.startActivity(
                    Intent(resolved.launchIntent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                null
            } catch (e: ActivityNotFoundException) {
                "Android has no app that can open ${resolved.label}."
            } catch (e: SecurityException) {
                "Android blocked Surge from opening ${resolved.label}."
            } catch (e: Exception) {
                "The launch request for ${resolved.label} failed: ${e.message ?: "unknown error"}."
            }
        }
        if (opened != null) return ToolResult.fail(opened)

        val service = SurgeAccessibilityService.instance
            ?: return ToolResult.ok(
                "Asked Android to open ${resolved.label}.",
                data = mapOf("verified" to "false", "package" to resolved.packageName)
            )

        // With Android Control enabled we can verify the result by looking at
        // what is actually in the foreground, rather than trusting the intent.
        var foreground: ScreenContext? = null
        for (attempt in 0 until 5) {
            delay(400)
            foreground = service.readScreen()
            if (foreground?.packageName == resolved.packageName) break
        }
        val screen = foreground
        return if (screen?.packageName == resolved.packageName) {
            ToolResult.ok(
                "Opened ${resolved.label}.",
                data = mapOf("verified" to "true", "package" to resolved.packageName)
            )
        } else {
            ToolResult.fail(
                "Android accepted the request to open ${resolved.label}, but " +
                    "${screen?.appName?.ifBlank { screen.packageName } ?: "another screen"} " +
                    "came to the front instead."
            )
        }
    }
}

/** Reads a compressed view of the foreground screen. Never returns raw trees. */
class ReadScreenTool : AgentTool {
    override val spec = ToolSpec(
        id = "device_read_screen",
        description = "Describe what is currently visible on the screen.",
        risk = RiskLevel.LOW
    )

    override suspend fun execute(call: ToolCall, context: ToolContext): ToolResult {
        val service = SurgeAccessibilityService.instance
            ?: return ToolResult.fail(
                "Android control is off. Turn it on in Settings, then ask again."
            )
        val screen = withContext(Dispatchers.Default) { service.readScreen() }
        if (screen.packageName.isBlank()) {
            return ToolResult.fail("I couldn't read the current screen.")
        }
        val title = "On screen in ${screen.appName.ifBlank { screen.packageName }}:"
        val body = screen.toPrompt()
        return ToolResult.ok("$title\n$body".take(3500))
    }
}

/** Back, home and scrolling. Navigation only; no taps on content. */
class NavigateTool : AgentTool {
    override val spec = ToolSpec(
        id = "device_navigate",
        description = "Press Back or Home, or scroll the current screen.",
        risk = RiskLevel.LOW,
        parameters = listOf(
            ToolParameter(
                name = "action",
                description = "Navigation action",
                required = true,
                allowedValues = setOf(
                    "back", "home", "scroll_up", "scroll_down", "scroll_left", "scroll_right"
                )
            )
        )
    )

    override suspend fun execute(call: ToolCall, context: ToolContext): ToolResult {
        val service = SurgeAccessibilityService.instance
            ?: return ToolResult.fail("Android control is off. Turn it on in Settings, then ask again.")
        val action = call.arguments.getValue("action")
        val ok = when (action) {
            "back" -> service.pressBack()
            "home" -> service.pressHome()
            "scroll_up" -> service.scroll(com.example.control.AndroidAction.Scroll.Direction.UP)
            "scroll_down" -> service.scroll(com.example.control.AndroidAction.Scroll.Direction.DOWN)
            "scroll_left" -> service.scroll(com.example.control.AndroidAction.Scroll.Direction.LEFT)
            "scroll_right" -> service.scroll(com.example.control.AndroidAction.Scroll.Direction.RIGHT)
            else -> false
        }
        return if (ok) ToolResult.ok("Done.") else ToolResult.fail("That navigation action wasn't accepted on this screen.")
    }
}

/** Clicks the first on-screen element matching a label. Consequential. */
class ClickTextTool : AgentTool {
    override val spec = ToolSpec(
        id = "device_click",
        description = "Tap the first visible control whose label matches the text.",
        risk = RiskLevel.HIGH,
        parameters = listOf(
            ToolParameter(
                name = "text",
                description = "Visible label of the control",
                required = true,
                maxLength = 120
            )
        )
    )

    override suspend fun execute(call: ToolCall, context: ToolContext): ToolResult {
        val service = SurgeAccessibilityService.instance
            ?: return ToolResult.fail("Android control is off. Turn it on in Settings, then ask again.")
        val label = call.arguments.getValue("text")
        return if (service.clickFirstMatch(label)) {
            ToolResult.ok("Tapped \"$label\".")
        } else {
            ToolResult.fail("I couldn't find a tappable \"$label\" on this screen.")
        }
    }
}

/** Types into the focused field. Consequential. */
class TypeTextTool : AgentTool {
    override val spec = ToolSpec(
        id = "device_type_text",
        description = "Type text into the focused input field.",
        risk = RiskLevel.HIGH,
        parameters = listOf(
            ToolParameter(
                name = "text",
                description = "Text to type",
                required = true,
                maxLength = 2000
            )
        )
    )

    override suspend fun execute(call: ToolCall, context: ToolContext): ToolResult {
        val service = SurgeAccessibilityService.instance
            ?: return ToolResult.fail("Android control is off. Turn it on in Settings, then ask again.")
        val text = call.arguments.getValue("text")
        return if (service.typeInFocused(text)) {
            ToolResult.ok("Typed the text.")
        } else {
            ToolResult.fail("No text field is focused on this screen.")
        }
    }
}

/** Upcoming calendar events read from the real CalendarProvider. */
class ReadCalendarTool(private val deviceTools: DeviceTools) : AgentTool {
    override val spec = ToolSpec(
        id = "device_read_calendar",
        description = "Read upcoming calendar events.",
        risk = RiskLevel.LOW,
        parameters = listOf(
            ToolParameter(
                name = "days",
                description = "How many days ahead to read (1-31)",
                required = false,
                maxLength = 2
            )
        )
    )

    override suspend fun execute(call: ToolCall, context: ToolContext): ToolResult {
        val days = call.arguments["days"]?.toIntOrNull() ?: 1
        return deviceTools.run(DeviceCommand.ReadCalendar(days.coerceIn(1, 31))).toToolResult()
    }
}

/** Creates a calendar event. Changes user data, so confirmation is required. */
class CreateEventTool(private val deviceTools: DeviceTools) : AgentTool {
    override val spec = ToolSpec(
        id = "device_create_event",
        description = "Create a calendar event.",
        risk = RiskLevel.MEDIUM,
        requiresConfirmation = true,
        parameters = listOf(
            ToolParameter(
                name = "title",
                description = "Event title",
                required = true,
                maxLength = 200
            ),
            ToolParameter(
                name = "start_minutes",
                description = "Minutes from now until the event starts",
                required = false,
                maxLength = 5
            ),
            ToolParameter(
                name = "duration_minutes",
                description = "Event length in minutes",
                required = false,
                maxLength = 4
            )
        )
    )

    override suspend fun execute(call: ToolCall, context: ToolContext): ToolResult {
        val title = call.arguments.getValue("title")
        val start = call.arguments["start_minutes"]?.toIntOrNull() ?: 60
        val duration = call.arguments["duration_minutes"]?.toIntOrNull() ?: 60
        return deviceTools.run(
            DeviceCommand.CreateEvent(
                title = title,
                startMinutesFromNow = start.coerceIn(0, 60 * 24 * 30),
                durationMinutes = duration.coerceIn(5, 60 * 24)
            )
        ).toToolResult()
    }
}

/** Contact lookup through the real ContactsProvider. */
class FindContactTool(private val deviceTools: DeviceTools) : AgentTool {
    override val spec = ToolSpec(
        id = "device_find_contact",
        description = "Look up a contact's phone number by name.",
        risk = RiskLevel.LOW,
        parameters = listOf(
            ToolParameter(
                name = "name",
                description = "Full or partial contact name",
                required = true,
                maxLength = 80
            )
        )
    )

    override suspend fun execute(call: ToolCall, context: ToolContext): ToolResult =
        deviceTools.run(DeviceCommand.FindContact(call.arguments.getValue("name"))).toToolResult()
}

/** Hands an alarm to the system clock app. Reversible, so no confirmation. */
class SetAlarmTool(private val deviceTools: DeviceTools) : AgentTool {
    override val spec = ToolSpec(
        id = "device_set_alarm",
        description = "Set an alarm with the system clock app.",
        risk = RiskLevel.LOW,
        parameters = listOf(
            ToolParameter(name = "hour", description = "Hour (0-23)", required = true, maxLength = 2),
            ToolParameter(name = "minute", description = "Minute (0-59)", required = true, maxLength = 2),
            ToolParameter(name = "label", description = "Optional alarm label", required = false, maxLength = 80)
        )
    )

    override suspend fun execute(call: ToolCall, context: ToolContext): ToolResult {
        val hour = call.arguments["hour"]?.toIntOrNull()
            ?: return ToolResult.fail("I need an hour between 0 and 23.")
        val minute = call.arguments["minute"]?.toIntOrNull()
            ?: return ToolResult.fail("I need a minute between 0 and 59.")
        if (hour !in 0..23 || minute !in 0..59) {
            return ToolResult.fail("That isn't a valid clock time.")
        }
        return deviceTools.run(
            DeviceCommand.SetAlarm(hour, minute, call.arguments["label"]?.takeIf { it.isNotBlank() })
        ).toToolResult()
    }
}

/** Hands a countdown timer to the system clock app. */
class SetTimerTool(private val deviceTools: DeviceTools) : AgentTool {
    override val spec = ToolSpec(
        id = "device_set_timer",
        description = "Start a countdown timer with the system clock app.",
        risk = RiskLevel.LOW,
        parameters = listOf(
            ToolParameter(name = "seconds", description = "Timer length in seconds", required = true, maxLength = 6),
            ToolParameter(name = "label", description = "Optional timer label", required = false, maxLength = 80)
        )
    )

    override suspend fun execute(call: ToolCall, context: ToolContext): ToolResult {
        val seconds = call.arguments["seconds"]?.toIntOrNull()
            ?: return ToolResult.fail("I need a timer length in seconds.")
        if (seconds !in 1..24 * 60 * 60) return ToolResult.fail("That timer length is out of range.")
        return deviceTools.run(
            DeviceCommand.SetTimer(seconds, call.arguments["label"]?.takeIf { it.isNotBlank() })
        ).toToolResult()
    }
}

/** Searches the Surge library of files the user attached in chat. */
class FindFileTool(private val deviceTools: DeviceTools) : AgentTool {
    override val spec = ToolSpec(
        id = "device_find_file",
        description = "Find a file in the Surge library by name.",
        risk = RiskLevel.LOW,
        parameters = listOf(
            ToolParameter(name = "query", description = "File name or part of it", required = true, maxLength = 120),
            ToolParameter(name = "limit", description = "Maximum results (1-20)", required = false, maxLength = 2)
        )
    )

    override suspend fun execute(call: ToolCall, context: ToolContext): ToolResult {
        val limit = call.arguments["limit"]?.toIntOrNull() ?: 5
        return deviceTools.run(
            DeviceCommand.FindFile(call.arguments.getValue("query"), limit.coerceIn(1, 20))
        ).toToolResult()
    }
}

private suspend fun com.example.device.DeviceResult.toToolResult(): ToolResult =
    if (success) ToolResult.ok(message) else ToolResult.fail(message)
