package com.example.wake

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R

/**
 * Foreground service that owns the microphone for wake-word detection.
 *
 * Responsibilities are deliberately narrow: start/stop the detector, keep a
 * persistent notification with a real control, and relay activations. It does
 * not decide whether a detection should become a command — that is
 * [WakeCoordinator] in the app process, where TTS and app-lock state live.
 *
 * If the detector cannot listen (no model, no permission) the service says so
 * in the notification and stops itself rather than holding the microphone open.
 */
class WakeWordService : Service() {

    private var detector: WakeWordDetector? = null
    private var notifiedUnavailable = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopListeningAndSelf()
                return START_NOT_STICKY
            }
            else -> Unit
        }

        val current = detector ?: OnnxWakeWordDetector(applicationContext).also { detector = it }
        val availability = current.start { score -> WakeRelay.publish(WakeEvent(score)) }

        when (availability) {
            is WakeAvailability.Ready -> {
                WakeRelay.publishStatus(WakeStatus.Listening(PHRASE))
                startForegroundCompat(buildNotification(getString(R.string.wake_notification_listening), null))
            }
            is WakeAvailability.Unavailable -> {
                // Tell the truth, then release the microphone slot.
                WakeRelay.publishStatus(WakeStatus.Unavailable(availability.reason, availability.message))
                startForegroundCompat(buildNotification(getString(R.string.wake_notification_unavailable), availability.message))
                stopForegroundCompat()
                if (!notifiedUnavailable) {
                    notifiedUnavailable = true
                    notifyUnavailable(availability.message)
                }
                current.stop()
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        detector?.release()
        detector = null
        WakeRelay.publishStatus(WakeStatus.Stopped)
        super.onDestroy()
    }

    private fun stopListeningAndSelf() {
        detector?.stop()
        detector?.release()
        detector = null
        WakeRelay.publishStatus(WakeStatus.Stopped)
        stopForegroundCompat()
        stopSelf()
    }

    private fun startForegroundCompat(notification: Notification) {
        val type = if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
        }
    }

    private fun stopForegroundCompat() {
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
    }

    private fun buildNotification(title: String, detail: String?): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, WakeWordService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(title)
            .setContentText(detail ?: getString(R.string.wake_notification_body))
            .setStyle(NotificationCompat.BigTextStyle().bigText(detail ?: getString(R.string.wake_notification_body)))
            .setContentIntent(open)
            .addAction(0, getString(R.string.wake_notification_stop), stop)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun notifyUnavailable(message: String) {
        if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED && Build.VERSION.SDK_INT >= 33
        ) return
        runCatching {
            NotificationManagerCompat.from(this)
                .notify(NOTIFICATION_ID + 1, buildNotification(getString(R.string.wake_notification_unavailable), message))
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.wake_channel_name), NotificationManager.IMPORTANCE_LOW).apply {
                description = getString(R.string.wake_channel_description)
                setShowBadge(false)
            }
        )
    }

    companion object {
        const val ACTION_START = "com.example.wake.START"
        const val ACTION_STOP = "com.example.wake.STOP"
        private const val CHANNEL_ID = "wake_word"
        private const val NOTIFICATION_ID = 4711
        private const val PHRASE = "hey surge"

        fun start(context: Context) {
            val intent = Intent(context, WakeWordService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, WakeWordService::class.java).setAction(ACTION_STOP)
            runCatching { context.startService(intent) }
        }
    }
}
