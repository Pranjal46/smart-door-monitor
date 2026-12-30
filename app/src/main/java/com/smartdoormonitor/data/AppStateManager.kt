package com.smartdoormonitor.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicLong

enum class AppMode {
    IDLE,
    LIVE_ALERT,
    SETTINGS,
    MOTION_ZONE
}

enum class VoiceUiState {
    IDLE,
    SPEAKING_PROMPT,
    LISTENING,
    CONFIRMED_UNLOCK,
    TIMED_OUT,
    DECLINED,
    ERROR
}

data class UnlockBannerState(
    val message: String,
    val isError: Boolean = false,
    val isInProgress: Boolean = false,
    val timestampMs: Long = System.currentTimeMillis()
)

data class MonitorUiState(
    val mode: AppMode = AppMode.IDLE,
    val alertSessionId: Long = 0L,
    val isTestStream: Boolean = false,
    val lastAlertSource: String = "",
    val lastAlertTimestampMs: Long = 0L,
    val remainingSeconds: Int = 0,
    val totalDurationSeconds: Int = AppSettings.DEFAULT_LIVE_DURATION_SECONDS,
    val sessionElapsedSeconds: Int = 0,
    val isPinned: Boolean = false,
    val autoExtendCount: Int = 0,
    val lastExtendMessage: String? = null,
    val lastExtendTimestampMs: Long = 0L,
    val voiceState: VoiceUiState = VoiceUiState.IDLE,
    val voiceDetail: String = "",
    val voicePromptConsumedForSession: Boolean = false,
    val unlockBanner: UnlockBannerState? = null,
    val motionEventsInSession: Int = 0
)

class AppStateManager {
    private val sessionCounter = AtomicLong(0L)
    private val _uiState = MutableStateFlow(MonitorUiState())
    val uiState: StateFlow<MonitorUiState> = _uiState.asStateFlow()

    /**
     * Handles an incoming motion notification or manual alert test.
     * Returns true if a NEW live alert session started, or false if an existing
     * live alert session simply had its countdown timer reset (no player reload!).
     */
    fun onMotionAlert(
        durationSeconds: Int,
        sourceLabel: String,
        isTestStream: Boolean = false
    ): Boolean {
        var startedNewSession = false
        val safeDuration = durationSeconds.coerceIn(15, 120)
        val now = System.currentTimeMillis()

        _uiState.update { current ->
            if (current.mode == AppMode.LIVE_ALERT && !isTestStream) {
                // Consecutive motion alert: do NOT restart player or re-run voice prompt.
                // Preserve any pinned state or extra manual extension already above safeDuration.
                val nextRemaining = maxOf(current.remainingSeconds, safeDuration)
                current.copy(
                    remainingSeconds = nextRemaining,
                    totalDurationSeconds = maxOf(current.totalDurationSeconds, nextRemaining),
                    lastAlertSource = sourceLabel,
                    lastAlertTimestampMs = now,
                    lastExtendMessage = if (current.isPinned) {
                        "New motion detected"
                    } else {
                        "Motion detected — timer reset (${safeDuration}s)"
                    },
                    lastExtendTimestampMs = now,
                    motionEventsInSession = current.motionEventsInSession + 1
                )
            } else {
                startedNewSession = true
                current.copy(
                    mode = AppMode.LIVE_ALERT,
                    alertSessionId = sessionCounter.incrementAndGet(),
                    isTestStream = isTestStream,
                    lastAlertSource = sourceLabel,
                    lastAlertTimestampMs = now,
                    remainingSeconds = safeDuration,
                    totalDurationSeconds = safeDuration,
                    sessionElapsedSeconds = 0,
                    isPinned = false,
                    autoExtendCount = 0,
                    lastExtendMessage = null,
                    lastExtendTimestampMs = 0L,
                    voiceState = VoiceUiState.IDLE,
                    voiceDetail = "",
                    voicePromptConsumedForSession = false,
                    unlockBanner = null,
                    motionEventsInSession = 1
                )
            }
        }
        return startedNewSession
    }

    fun decrementTimer(): Boolean {
        var expired = false
        _uiState.update { current ->
            if (current.mode != AppMode.LIVE_ALERT) return@update current
            val nextElapsed = current.sessionElapsedSeconds + 1
            if (current.isPinned) {
                return@update current.copy(sessionElapsedSeconds = nextElapsed)
            }
            val next = current.remainingSeconds - 1
            if (next <= 0) {
                expired = true
                current.copy(
                    mode = AppMode.IDLE,
                    isTestStream = false,
                    remainingSeconds = 0,
                    sessionElapsedSeconds = 0,
                    isPinned = false,
                    autoExtendCount = 0,
                    lastExtendMessage = null,
                    lastExtendTimestampMs = 0L,
                    voiceState = VoiceUiState.IDLE,
                    voiceDetail = "",
                    voicePromptConsumedForSession = false,
                    motionEventsInSession = 0
                )
            } else {
                current.copy(
                    remainingSeconds = next,
                    sessionElapsedSeconds = nextElapsed
                )
            }
        }
        return expired
    }

    fun extendTimerBy(extraSeconds: Int, maxRemainingSeconds: Int = 360) {
        val now = System.currentTimeMillis()
        _uiState.update { current ->
            if (current.mode != AppMode.LIVE_ALERT) return@update current
            val targetRemaining = (current.remainingSeconds + extraSeconds).coerceAtMost(maxRemainingSeconds)
            val actualAdded = (targetRemaining - current.remainingSeconds).coerceAtLeast(0)
            current.copy(
                remainingSeconds = targetRemaining,
                totalDurationSeconds = maxOf(current.totalDurationSeconds, targetRemaining),
                isPinned = false,
                lastExtendMessage = if (actualAdded > 0) "+${actualAdded}s added" else "Max timer reached",
                lastExtendTimestampMs = now
            )
        }
    }

    fun togglePinLiveView() {
        val now = System.currentTimeMillis()
        _uiState.update { current ->
            if (current.mode != AppMode.LIVE_ALERT) return@update current
            val nextPinned = !current.isPinned
            current.copy(
                isPinned = nextPinned,
                lastExtendMessage = if (nextPinned) "Live view pinned" else "Countdown resumed",
                lastExtendTimestampMs = now
            )
        }
    }

    /**
     * Attempts to auto-extend the live view during the final seconds when frame-diff motion is detected.
     * Respects the configured [maxCapSeconds] total session duration cap.
     */
    fun tryAutoExtendOnMotion(
        extendSeconds: Int = AppSettings.AUTO_EXTEND_SECONDS,
        maxCapSeconds: Int = AppSettings.DEFAULT_MAX_LIVE_EXTEND_CAP_SECONDS,
        triggerWindowSeconds: Int = AppSettings.AUTO_EXTEND_TRIGGER_WINDOW_SECONDS
    ): Boolean {
        var extended = false
        val now = System.currentTimeMillis()
        _uiState.update { current ->
            if (current.mode != AppMode.LIVE_ALERT || current.isPinned) return@update current
            if (current.remainingSeconds > triggerWindowSeconds) return@update current

            val allowedRemaining = (maxCapSeconds - current.sessionElapsedSeconds).coerceAtLeast(0)
            if (allowedRemaining <= current.remainingSeconds) return@update current

            val targetRemaining = minOf(current.remainingSeconds + extendSeconds, allowedRemaining)
            val added = targetRemaining - current.remainingSeconds
            if (added <= 0) return@update current

            extended = true
            current.copy(
                remainingSeconds = targetRemaining,
                totalDurationSeconds = maxOf(current.totalDurationSeconds, targetRemaining),
                autoExtendCount = current.autoExtendCount + 1,
                lastExtendMessage = "Movement detected — +${added}s",
                lastExtendTimestampMs = now
            )
        }
        return extended
    }

    fun clearExtendMessage() {
        _uiState.update { current ->
            current.copy(lastExtendMessage = null)
        }
    }

    fun dismissLiveToIdle() {
        _uiState.update { current ->
            current.copy(
                mode = AppMode.IDLE,
                isTestStream = false,
                remainingSeconds = 0,
                sessionElapsedSeconds = 0,
                isPinned = false,
                autoExtendCount = 0,
                lastExtendMessage = null,
                lastExtendTimestampMs = 0L,
                voiceState = VoiceUiState.IDLE,
                voiceDetail = "",
                voicePromptConsumedForSession = false,
                motionEventsInSession = 0
            )
        }
    }

    fun openSettings() {
        _uiState.update { current ->
            current.copy(
                mode = AppMode.SETTINGS,
                isTestStream = false,
                remainingSeconds = 0,
                sessionElapsedSeconds = 0,
                isPinned = false,
                autoExtendCount = 0,
                lastExtendMessage = null,
                lastExtendTimestampMs = 0L,
                voiceState = VoiceUiState.IDLE,
                voiceDetail = "",
                voicePromptConsumedForSession = false
            )
        }
    }

    fun closeSettings() {
        _uiState.update { current ->
            if (current.mode == AppMode.SETTINGS) {
                current.copy(mode = AppMode.IDLE)
            } else {
                current
            }
        }
    }

    fun openMotionZoneEditor() {
        _uiState.update { current ->
            current.copy(
                mode = AppMode.MOTION_ZONE,
                isTestStream = false,
                remainingSeconds = 0,
                sessionElapsedSeconds = 0,
                isPinned = false,
                autoExtendCount = 0,
                lastExtendMessage = null,
                lastExtendTimestampMs = 0L,
                voiceState = VoiceUiState.IDLE,
                voiceDetail = "",
                voicePromptConsumedForSession = false
            )
        }
    }

    fun closeMotionZoneEditor() {
        _uiState.update { current ->
            if (current.mode == AppMode.MOTION_ZONE) {
                current.copy(mode = AppMode.SETTINGS)
            } else {
                current
            }
        }
    }

    fun markVoicePromptConsumed(sessionId: Long) {
        _uiState.update { current ->
            if (current.alertSessionId == sessionId) {
                current.copy(voicePromptConsumedForSession = true)
            } else {
                current
            }
        }
    }

    fun updateVoiceState(state: VoiceUiState, detail: String = "") {
        _uiState.update { current ->
            current.copy(voiceState = state, voiceDetail = detail)
        }
    }

    fun setUnlockBanner(message: String, isError: Boolean = false, isInProgress: Boolean = false) {
        _uiState.update { current ->
            current.copy(
                unlockBanner = UnlockBannerState(
                    message = message,
                    isError = isError,
                    isInProgress = isInProgress
                )
            )
        }
    }

    fun clearUnlockBanner() {
        _uiState.update { current ->
            current.copy(unlockBanner = null)
        }
    }
}
