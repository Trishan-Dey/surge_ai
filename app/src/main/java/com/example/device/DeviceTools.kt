package com.example.device

/**
 * Typed, validated commands for the phone's own data and system apps.
 *
 * These never go through the AccessibilityService: they use the platform
 * ContentProviders (calendar, contacts) or documented system intents (clock
 * app), so they work with screen control switched off.
 */
sealed interface DeviceCommand {
    /** Upcoming events in the next [days] days. */
    data class ReadCalendar(val days: Int = 1) : DeviceCommand

    /** Creates a calendar event starting [startMinutesFromNow] from now. */
    data class CreateEvent(
        val title: String,
        val startMinutesFromNow: Int,
        val durationMinutes: Int = 60
    ) : DeviceCommand

    /** Looks up a contact by (part of) their display name. */
    data class FindContact(val name: String) : DeviceCommand

    /** Hands an alarm to the system clock app. */
    data class SetAlarm(val hour: Int, val minute: Int, val label: String? = null) : DeviceCommand

    /** Hands a countdown timer to the system clock app. */
    data class SetTimer(val seconds: Int, val label: String? = null) : DeviceCommand

    /** Finds a file the user shared with Surge (Library), by name. */
    data class FindFile(val query: String, val limit: Int = 5) : DeviceCommand
}

/**
 * Outcome of a device command. [message] is plain language and is fed back to
 * the planner, so a final answer can quote the real result.
 */
data class DeviceResult(
    val success: Boolean,
    val message: String,
    val error: String? = null
)

/**
 * Executes [DeviceCommand]s against the real device. Kept as an interface so
 * the agent loop is testable and so the implementation can be replaced.
 */
interface DeviceTools {
    /** Permissions this command needs and the app doesn't hold right now. */
    fun missingPermissions(command: DeviceCommand): List<String>

    suspend fun run(command: DeviceCommand): DeviceResult
}
