package com.example.util

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.example.MainActivity
import com.example.R
import java.util.concurrent.ConcurrentHashMap

/**
 * "If the user sends a message [...] and then minimizes/switches
 * apps/locks the device [...] and the AI finishes responding, send a simple
 * device notification." This is the one place that decides whether that
 * notification actually goes out, and keeps multiple finished responses from
 * flooding the notification shade as separate entries.
 */
object NotificationHelper {
    private const val CHANNEL_ID = "surge_responses"
    private const val GROUP_KEY = "com.example.SURGE_RESPONSES"
    private const val SUMMARY_ID = 9000
    private const val NOTIF_ID_BASE = 10000

    // Tracks which conversations currently have an un-opened notification,
    // purely to decide when to show/update the "N responses ready" summary.
    private val activeConversationIds: MutableSet<Int> = ConcurrentHashMap.newKeySet()

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(CHANNEL_ID, "Responses", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Lets you know when Surge finishes something while you're away."
                }
                manager.createNotificationChannel(channel)
            }
        }
    }

    private fun hasPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ActivityCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }

    private fun openConversationIntent(context: Context, conversationId: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(MainActivity.EXTRA_OPEN_CONVERSATION_ID, conversationId)
        }
        return PendingIntent.getActivity(
            context,
            conversationId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /**
     * Call after a response/picture/file finishes. No-ops (silently) if the
     * app is currently in the foreground \u2014 "do not send a notification
     * when the user is actively viewing Surge and the response is already
     * visible" \u2014 or if notification permission hasn't been granted.
     */
    fun notifyResponseReady(context: Context, conversationId: Int, message: String) {
        if (AppForegroundTracker.isInForeground) return
        if (!hasPermission(context)) return

        ensureChannel(context)
        val pendingIntent = openConversationIntent(context, conversationId)

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Surge")
            .setContentText(message)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .setGroup(GROUP_KEY)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()

        try {
            NotificationManagerCompat.from(context).notify(NOTIF_ID_BASE + conversationId, notification)
        } catch (e: SecurityException) {
            return // permission revoked between the check above and this call
        }

        activeConversationIds.add(conversationId)

        // Multiple different conversations finished while away: fold them
        // into one expandable summary instead of a wall of separate alerts.
        if (activeConversationIds.size > 1) {
            val summary = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("Surge")
                .setContentText("${activeConversationIds.size} responses ready")
                .setGroup(GROUP_KEY)
                .setGroupSummary(true)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()
            try {
                NotificationManagerCompat.from(context).notify(SUMMARY_ID, summary)
            } catch (e: SecurityException) {
                // Ignore \u2014 the individual notification above already posted.
            }
        }
    }

    /** Called when the app is actively opened/resumed, so stale alerts don't linger. */
    fun clearAll(context: Context) {
        activeConversationIds.clear()
        try {
            NotificationManagerCompat.from(context).cancelAll()
        } catch (e: SecurityException) {
            // Nothing to do \u2014 permission was never granted, so nothing was posted.
        }
    }
}
