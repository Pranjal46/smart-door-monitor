package com.smartdoormonitor.services

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.smartdoormonitor.MainActivity
import com.smartdoormonitor.R

object ScreenWakeHelper {

    const val ALERT_CHANNEL_ID = "door_motion_alerts"
    const val ALERT_NOTIFICATION_ID = 1001
    const val ACTION_MOTION_ALERT = "com.smartdoormonitor.ACTION_MOTION_ALERT"
    const val EXTRA_ALERT_SOURCE = "extra_alert_source"

    @Suppress("DEPRECATION")
    fun wakeScreenTemporarily(context: Context, durationMs: Long = 10_000L) {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        val wakeLock = pm.newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                PowerManager.ACQUIRE_CAUSES_WAKEUP or
                PowerManager.ON_AFTER_RELEASE,
            "SmartDoorMonitor:MotionWake"
        )
        runCatching {
            wakeLock.setReferenceCounted(false)
            wakeLock.acquire(durationMs)
        }
    }

    fun ensureAlertChannel(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = NotificationChannel(
            ALERT_CHANNEL_ID,
            context.getString(R.string.alert_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.alert_channel_description)
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(channel)
    }

    fun bringMonitorToFront(context: Context, sourceLabel: String) {
        wakeScreenTemporarily(context)
        ensureAlertChannel(context)

        val alertIntent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_MOTION_ALERT
            putExtra(EXTRA_ALERT_SOURCE, sourceLabel)
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            )
        }

        // Direct launch works when app is foregrounded, visible, or SYSTEM_ALERT_WINDOW is granted.
        val started = runCatching {
            context.startActivity(alertIntent)
            true
        }.getOrDefault(false)

        // Post a silent high-priority full-screen intent notification as fallback for locked / Android 14+ background wakeup.
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val isInteractive = pm?.isInteractive ?: true
        if (!started || !isInteractive || Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            postFullScreenAlertNotification(context, alertIntent, sourceLabel)
        }
    }

    private fun postFullScreenAlertNotification(
        context: Context,
        alertIntent: Intent,
        sourceLabel: String
    ) {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val pendingIntent = PendingIntent.getActivity(context, 1001, alertIntent, flags)

        val notification = NotificationCompat.Builder(context, ALERT_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Door Motion Detected")
            .setContentText(sourceLabel.ifBlank { "Tap to open live camera feed" })
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setTimeoutAfter(8_000L)
            .setSilent(true)
            .setContentIntent(pendingIntent)
            .setFullScreenIntent(pendingIntent, true)
            .build()

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        runCatching {
            nm.notify(ALERT_NOTIFICATION_ID, notification)
        }
    }

    fun cancelAlertNotification(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        runCatching { nm.cancel(ALERT_NOTIFICATION_ID) }
    }
}
