package com.smartdoormonitor.services

import android.app.Notification
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.smartdoormonitor.SmartDoorApplication
import com.smartdoormonitor.data.AppMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class DoorNotificationListenerService : NotificationListenerService() {

    private val workerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var previousEventTime = 0L
    private var previousKey: String? = null

    override fun onListenerConnected() {
        super.onListenerConnected()
        Log.i(TAG, "Notification listener ready")
        clearStaleTriggerNotifications()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val item = sbn ?: return
        if (item.packageName == packageName) return

        val notif = item.notification ?: return
        val ongoing = (notif.flags and Notification.FLAG_ONGOING_EVENT) != 0
        val summary = (notif.flags and Notification.FLAG_GROUP_SUMMARY) != 0
        if (ongoing || summary) return

        val container = (application as? SmartDoorApplication)?.container ?: return

        workerScope.launch {
            val settings = runCatching {
                container.settingsRepository.getCurrentSettings()
            }.getOrNull() ?: return@launch

            val configuredPkg = settings.triggerPackageName.trim()
            if (configuredPkg.isEmpty() || !item.packageName.equals(configuredPkg, ignoreCase = true)) {
                return@launch
            }

            // Auto-clear Tapo notification immediately even if Local RTSP Only mode is active.
            if (!settings.triggerSource.usesTapoNotifications) {
                if (settings.autoClearTriggerNotifications) {
                    safelyCancelNotification(item.key)
                }
                return@launch
            }

            val searchable = collectNotificationText(notif)
            val filters = settings.parsedTriggerKeywords()
            if (filters.isNotEmpty() && filters.none { searchable.contains(it) }) {
                return@launch
            }

            val now = SystemClock.elapsedRealtime()
            if (item.key == previousKey && (now - previousEventTime) < DUPLICATE_GUARD_MS) {
                if (settings.autoClearTriggerNotifications) {
                    safelyCancelNotification(item.key)
                }
                return@launch
            }
            previousKey = item.key
            previousEventTime = now

            val title = notif.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            val body = notif.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
            val source = listOf(title, body)
                .filter { it.isNotBlank() }
                .joinToString(" - ")
                .ifBlank { "Camera Alert" }

            val currentlyLive = container.appStateManager.uiState.value.mode == AppMode.LIVE_ALERT

            container.appStateManager.onMotionAlert(
                durationSeconds = settings.liveDurationSeconds,
                sourceLabel = source,
                isTestStream = false
            )

            if (!currentlyLive) {
                ScreenWakeHelper.bringMonitorToFront(this@DoorNotificationListenerService, source)
            }

            // Immediately dismiss handled Tapo notification so alerts don't pile up on the kiosk.
            if (settings.autoClearTriggerNotifications) {
                safelyCancelNotification(item.key)
            }
        }
    }

    private fun clearStaleTriggerNotifications() {
        val container = (application as? SmartDoorApplication)?.container ?: return
        workerScope.launch {
            val settings = runCatching {
                container.settingsRepository.getCurrentSettings()
            }.getOrNull() ?: return@launch

            if (!settings.autoClearTriggerNotifications) return@launch
            val configuredPkg = settings.triggerPackageName.trim()
            if (configuredPkg.isEmpty()) return@launch

            val active = try {
                activeNotifications
            } catch (e: Exception) {
                Log.w(TAG, "Unable to read active notifications: ${e.localizedMessage}")
                return@launch
            } ?: return@launch

            for (sbn in active) {
                if (sbn.packageName.equals(configuredPkg, ignoreCase = true)) {
                    val isOngoing = ((sbn.notification?.flags ?: 0) and Notification.FLAG_ONGOING_EVENT) != 0
                    if (!isOngoing) {
                        safelyCancelNotification(sbn.key)
                    }
                }
            }
        }
    }

    private fun safelyCancelNotification(key: String?) {
        if (key.isNullOrBlank()) return
        try {
            cancelNotification(key)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to cancel notification $key: ${e.localizedMessage}")
        }
    }

    private fun collectNotificationText(notif: Notification): String {
        val bundle = notif.extras ?: return ""
        val keys = listOf(
            Notification.EXTRA_TITLE,
            Notification.EXTRA_TEXT,
            Notification.EXTRA_BIG_TEXT,
            Notification.EXTRA_SUB_TEXT,
            Notification.EXTRA_SUMMARY_TEXT
        )
        val combined = keys.mapNotNull { bundle.getCharSequence(it)?.toString() }.toMutableList()
        notif.tickerText?.toString()?.let { combined.add(it) }
        return combined.joinToString(" ").lowercase()
    }

    override fun onDestroy() {
        workerScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "DoorNotifListener"
        private const val DUPLICATE_GUARD_MS = 1_200L
    }
}
