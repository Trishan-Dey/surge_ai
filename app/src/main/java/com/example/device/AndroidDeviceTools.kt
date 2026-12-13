package com.example.device

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import com.example.data.LibraryFileDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Real device capabilities: calendar reads/writes, contact lookup, clock-app
 * alarms and timers, and the user's Surge library files.
 *
 * Nothing here fakes an outcome. Calendar/contact reads come from the actual
 * ContentProviders, alarms/timers are handed to the system clock app through
 * its documented intents, and every failure is reported as a failure.
 */
class AndroidDeviceTools(
    private val context: Context,
    private val libraryFileDao: LibraryFileDao
) : DeviceTools {

    override fun missingPermissions(command: DeviceCommand): List<String> {
        val needed = when (command) {
            is DeviceCommand.ReadCalendar -> listOf(Manifest.permission.READ_CALENDAR)
            is DeviceCommand.CreateEvent -> listOf(Manifest.permission.WRITE_CALENDAR)
            is DeviceCommand.FindContact -> listOf(Manifest.permission.READ_CONTACTS)
            is DeviceCommand.SetAlarm, is DeviceCommand.SetTimer, is DeviceCommand.FindFile -> emptyList()
        }
        return needed.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
    }

    override suspend fun run(command: DeviceCommand): DeviceResult {
        val missing = missingPermissions(command)
        if (missing.isNotEmpty()) {
            withContext(Dispatchers.Main) { DevicePermissionBridge.request(missing) }
            val labels = missing.map(::permissionLabel).distinct().joinToString(" and ")
            return DeviceResult(
                success = false,
                message = "I need the $labels permission first. Approve the prompt on screen, then ask me again.",
                error = "permission_denied"
            )
        }
        return withContext(Dispatchers.IO) {
            runCatching { execute(command) }
                .getOrElse { error ->
                    DeviceResult(
                        success = false,
                        message = "That didn't work: ${error.message ?: error.javaClass.simpleName}.",
                        error = error.message
                    )
                }
        }
    }

    private suspend fun execute(command: DeviceCommand): DeviceResult = when (command) {
        is DeviceCommand.ReadCalendar -> readCalendar(command.days)
        is DeviceCommand.CreateEvent -> createEvent(command)
        is DeviceCommand.FindContact -> findContact(command.name)
        is DeviceCommand.SetAlarm -> setAlarm(command)
        is DeviceCommand.SetTimer -> setTimer(command)
        is DeviceCommand.FindFile -> findFile(command.query, command.limit)
    }

    // --------------------------------------------------------------- calendar

    private fun readCalendar(days: Int): DeviceResult {
        val now = System.currentTimeMillis()
        val until = now + days.coerceIn(1, 31) * DAY_MS
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
            .appendPath(now.toString())
            .appendPath(until.toString())
            .build()
        val projection = arrayOf(
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.EVENT_LOCATION
        )

        val events = ArrayList<String>()
        context.contentResolver.query(
            uri,
            projection,
            null,
            null,
            "${CalendarContract.Instances.BEGIN} ASC"
        )?.use { cursor ->
            while (cursor.moveToNext() && events.size < MAX_CALENDAR_ITEMS) {
                val title = cursor.getString(0)?.takeIf { it.isNotBlank() } ?: "(untitled event)"
                val begin = cursor.getLong(1)
                val allDay = cursor.getInt(2) == 1
                val location = cursor.getString(3).orEmpty().trim()
                val whenText = if (allDay) "all day ${dayLabel(begin)}" else timeLabel(begin)
                events += if (location.isBlank()) "$title — $whenText" else "$title — $whenText, $location"
            }
        }

        if (events.isEmpty()) {
            return DeviceResult(true, "No events in the next ${if (days == 1) "day" else "$days days"}.")
        }
        val body = events.mapIndexed { index, event -> "${index + 1}) $event" }.joinToString("; ")
        return DeviceResult(
            true,
            "${events.size} event${if (events.size == 1) "" else "s"} coming up: $body."
        )
    }

    private fun createEvent(command: DeviceCommand.CreateEvent): DeviceResult {
        val calendarId = firstWritableCalendarId()
            ?: return DeviceResult(
                false,
                "I couldn't find a calendar I'm allowed to write to on this phone.",
                "no_writable_calendar"
            )

        val start = System.currentTimeMillis() + command.startMinutesFromNow * 60_000L
        val values = ContentValues().apply {
            put(CalendarContract.Events.CALENDAR_ID, calendarId)
            put(CalendarContract.Events.TITLE, command.title)
            put(CalendarContract.Events.DTSTART, start)
            put(CalendarContract.Events.DTEND, start + command.durationMinutes * 60_000L)
            put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
        }
        // A non-null insert result is the provider's own confirmation that the
        // row exists; anything else is reported as a failure, never as success.
        context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
            ?: return DeviceResult(false, "The calendar rejected the event.", "insert_failed")

        return DeviceResult(
            true,
            "Created \"${command.title}\" on ${dayLabel(start)} at ${timeLabel(start)}."
        )
    }

    private fun firstWritableCalendarId(): Long? {
        val projection = arrayOf(CalendarContract.Calendars._ID)
        val selection = "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ?"
        val args = arrayOf(CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR.toString())
        context.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            projection,
            selection,
            args,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) return cursor.getLong(0)
        }
        return null
    }

    // --------------------------------------------------------------- contacts

    private fun findContact(query: String): DeviceResult {
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        val selection = "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?"
        val args = arrayOf("%$query%")

        val matches = LinkedHashMap<String, String>()
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            projection,
            selection,
            args,
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
        )?.use { cursor ->
            while (cursor.moveToNext() && matches.size < MAX_CONTACT_ITEMS) {
                val name = cursor.getString(0)?.trim().orEmpty()
                val number = cursor.getString(1)?.trim().orEmpty()
                if (name.isNotEmpty() && number.isNotEmpty() && name !in matches) {
                    matches[name] = number
                }
            }
        }

        if (matches.isEmpty()) {
            return DeviceResult(true, "No contact matching \"$query\".")
        }
        val body = matches.entries.take(MAX_CONTACT_ITEMS)
            .joinToString("; ") { (name, number) -> "$name — $number" }
        return DeviceResult(
            true,
            "${matches.size} contact${if (matches.size == 1) "" else "s"} found: $body."
        )
    }

    // ------------------------------------------------------------------ clock

    private fun setAlarm(command: DeviceCommand.SetAlarm): DeviceResult {
        val time = String.format(Locale.getDefault(), "%02d:%02d", command.hour, command.minute)
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, command.hour)
            putExtra(AlarmClock.EXTRA_MINUTES, command.minute)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            command.label?.let { putExtra(AlarmClock.EXTRA_MESSAGE, it) }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return startClockIntent(intent, "Alarm", time)
    }

    private fun setTimer(command: DeviceCommand.SetTimer): DeviceResult {
        val minutes = command.seconds / 60
        val seconds = command.seconds % 60
        val length = buildString {
            if (minutes > 0) append("${minutes}m")
            if (seconds > 0) {
                if (isNotEmpty()) append(" ")
                append("${seconds}s")
            }
        }
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, command.seconds)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            command.label?.let { putExtra(AlarmClock.EXTRA_MESSAGE, it) }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return startClockIntent(intent, "Timer", length)
    }

    private fun startClockIntent(intent: Intent, kind: String, length: String): DeviceResult {
        val handlers = context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        if (handlers.isEmpty()) {
            return DeviceResult(
                false,
                "There's no clock app on this phone that accepts ${kind.lowercase()} requests.",
                "no_clock_app"
            )
        }
        return try {
            context.startActivity(intent)
            DeviceResult(true, "$kind for $length sent to ${appLabel(handlers.first().activityInfo.packageName)}.")
        } catch (e: ActivityNotFoundException) {
            DeviceResult(false, "The clock app couldn't be opened.", e.message)
        } catch (e: SecurityException) {
            DeviceResult(false, "The clock app refused the request.", e.message)
        }
    }

    private fun appLabel(packageName: String): String = runCatching {
        val info = context.packageManager.getApplicationInfo(packageName, 0)
        context.packageManager.getApplicationLabel(info).toString()
    }.getOrDefault("the clock app")

    // ------------------------------------------------------------------ files

    private suspend fun findFile(query: String, limit: Int): DeviceResult {
        val files = libraryFileDao.searchFiles(query, limit.coerceIn(1, 20))
        if (files.isEmpty()) {
            return DeviceResult(
                true,
                "No file in your Surge library matches \"$query\". Files you attach in chat show up there."
            )
        }
        val body = files.joinToString("; ") { file ->
            val size = when {
                file.fileSizeKb >= 1024 -> String.format(Locale.getDefault(), "%.1f MB", file.fileSizeKb / 1024)
                else -> String.format(Locale.getDefault(), "%.0f KB", file.fileSizeKb)
            }
            "${file.fileName} ($size)"
        }
        return DeviceResult(
            true,
            "${files.size} file${if (files.size == 1) "" else "s"} in your library: $body."
        )
    }

    // --------------------------------------------------------------- helpers

    private fun permissionLabel(permission: String): String = when (permission) {
        Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR -> "Calendar"
        Manifest.permission.READ_CONTACTS -> "Contacts"
        else -> permission.substringAfterLast('.')
    }

    private fun timeLabel(epochMillis: Long): String =
        SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(Date(epochMillis))

    private fun dayLabel(epochMillis: Long): String =
        SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date(epochMillis))

    private companion object {
        const val DAY_MS = 24 * 60 * 60 * 1000L
        const val MAX_CALENDAR_ITEMS = 10
        const val MAX_CONTACT_ITEMS = 5
    }
}
