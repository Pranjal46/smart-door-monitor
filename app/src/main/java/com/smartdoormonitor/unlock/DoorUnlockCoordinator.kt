package com.smartdoormonitor.unlock

import android.os.SystemClock
import com.smartdoormonitor.data.AppSettings
import com.smartdoormonitor.data.UnlockMode
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.ceil

class DoorUnlockCoordinator(
    private val accessibilityController: DoorUnlockController = AccessibilityDoorUnlockController(),
    private val webhookController: DoorUnlockController = WebhookDoorUnlockController()
) {
    private val lastTriggerElapsedMs = AtomicLong(0L)
    private val isUnlockRunning = AtomicBoolean(false)

    suspend fun triggerUnlock(settings: AppSettings): UnlockResult {
        val cooldownMs = settings.unlockCooldownSeconds.coerceIn(2, 30) * 1_000L
        val now = SystemClock.elapsedRealtime()
        val last = lastTriggerElapsedMs.get()
        val elapsed = now - last

        if (last > 0L && elapsed < cooldownMs) {
            val remainingSec = ceil((cooldownMs - elapsed) / 1000.0).toInt().coerceAtLeast(1)
            return UnlockResult.CooldownActive(remainingSec)
        }

        if (!isUnlockRunning.compareAndSet(false, true)) {
            return UnlockResult.CooldownActive(1)
        }

        return try {
            lastTriggerElapsedMs.set(now)
            val controller = when (settings.unlockMode) {
                UnlockMode.ACCESSIBILITY -> accessibilityController
                UnlockMode.WEBHOOK -> webhookController
            }
            controller.unlock(settings)
        } finally {
            isUnlockRunning.set(false)
        }
    }

    fun remainingCooldownSeconds(settings: AppSettings): Int {
        val cooldownMs = settings.unlockCooldownSeconds.coerceIn(2, 30) * 1_000L
        val last = lastTriggerElapsedMs.get()
        if (last <= 0L) return 0
        val elapsed = SystemClock.elapsedRealtime() - last
        if (elapsed >= cooldownMs) return 0
        return ceil((cooldownMs - elapsed) / 1000.0).toInt().coerceAtLeast(1)
    }
}
