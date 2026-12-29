package com.smartdoormonitor.data

import java.util.Calendar
import java.util.Locale

enum class UnlockMode(val label: String) {
    ACCESSIBILITY("Accessibility (HomeMate Smart)"),
    WEBHOOK("HTTP Webhook");

    companion object {
        fun fromName(name: String?): UnlockMode =
            entries.firstOrNull { it.name == name } ?: ACCESSIBILITY
    }
}

enum class WebhookMethod(val label: String) {
    GET("GET"),
    POST("POST");

    companion object {
        fun fromName(name: String?): WebhookMethod =
            entries.firstOrNull { it.name == name } ?: GET
    }
}

enum class PhotoFitMode(val label: String) {
    FIT_WITH_BLUR("Fit with Blur"),
    FILL_SCREEN("Fill Screen");

    companion object {
        fun fromName(name: String?): PhotoFitMode =
            entries.firstOrNull { it.name == name } ?: FIT_WITH_BLUR
    }
}

enum class ScreenOrientationMode(val label: String) {
    AUTO("Auto / Sensor"),
    LANDSCAPE("Landscape"),
    PORTRAIT("Portrait");

    companion object {
        fun fromName(name: String?): ScreenOrientationMode =
            entries.firstOrNull { it.name == name } ?: AUTO
    }
}

data class AppSettings(
    val rtspUrl: String = DEFAULT_RTSP_URL,
    val triggerPackageName: String = DEFAULT_TRIGGER_PACKAGE,
    val triggerKeywords: String = DEFAULT_TRIGGER_KEYWORDS,
    val liveDurationSeconds: Int = DEFAULT_LIVE_DURATION_SECONDS,
    val voicePromptEnabled: Boolean = true,
    val voicePromptText: String = DEFAULT_VOICE_PROMPT_TEXT,
    val voiceTriggerKeywords: String = DEFAULT_VOICE_KEYWORDS,
    val voiceListenTimeoutSeconds: Int = DEFAULT_VOICE_TIMEOUT_SECONDS,
    val selectedVoiceName: String = "",
    val voiceSpeechRate: Float = DEFAULT_VOICE_SPEECH_RATE,
    val voicePitch: Float = DEFAULT_VOICE_PITCH,
    val muteMicRestartBeep: Boolean = true,
    val unlockMode: UnlockMode = UnlockMode.ACCESSIBILITY,
    val homeMatePackageName: String = DEFAULT_HOMEMATE_PACKAGE,
    val homeMateButtonText: String = DEFAULT_HOMEMATE_BUTTON_TEXT,
    val unlockCooldownSeconds: Int = DEFAULT_UNLOCK_COOLDOWN_SECONDS,
    val webhookUrl: String = "",
    val webhookMethod: WebhookMethod = WebhookMethod.GET,
    val webhookAuthHeader: String = "",
    val slideshowFolderUri: String = "",
    val slideshowIntervalSeconds: Int = DEFAULT_SLIDESHOW_INTERVAL_SECONDS,
    val shuffleSlideshow: Boolean = true,
    val photoFitMode: PhotoFitMode = PhotoFitMode.FIT_WITH_BLUR,
    val screenOrientationMode: ScreenOrientationMode = ScreenOrientationMode.AUTO,
    val idleBrightness: Float = DEFAULT_IDLE_BRIGHTNESS,
    val alertBrightness: Float = DEFAULT_ALERT_BRIGHTNESS,
    val autoDimInIdle: Boolean = true,
    val muteStreamAudio: Boolean = false,
    val autoExtendOnMotion: Boolean = true,
    val maxLiveExtendCapSeconds: Int = DEFAULT_MAX_LIVE_EXTEND_CAP_SECONDS,
    val nightModeEnabled: Boolean = true,
    val nightStartHour: Int = DEFAULT_NIGHT_START_HOUR,
    val nightStartMinute: Int = DEFAULT_NIGHT_START_MINUTE,
    val nightEndHour: Int = DEFAULT_NIGHT_END_HOUR,
    val nightEndMinute: Int = DEFAULT_NIGHT_END_MINUTE,
    val nightVoiceVolumePercent: Int = DEFAULT_NIGHT_VOICE_VOLUME_PERCENT,
    val nightScreenOffEnabled: Boolean = true,
    val nightLiveBrightness: Float = DEFAULT_NIGHT_LIVE_BRIGHTNESS,
    val autoClearTriggerNotifications: Boolean = true
) {
    fun parsedTriggerKeywords(): List<String> = parseKeywords(triggerKeywords)
    fun parsedVoiceKeywords(): List<String> = parseKeywords(voiceTriggerKeywords)

    /**
     * Checks whether [nowMillis] falls inside the scheduled Night Mode window,
     * properly handling overnight ranges that cross midnight (e.g., 23:00 to 06:00).
     */
    fun isInNightMode(nowMillis: Long = System.currentTimeMillis()): Boolean {
        if (!nightModeEnabled) return false
        val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
        val currentMinutes = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        val startMinutes = nightStartHour.coerceIn(0, 23) * 60 + nightStartMinute.coerceIn(0, 59)
        val endMinutes = nightEndHour.coerceIn(0, 23) * 60 + nightEndMinute.coerceIn(0, 59)
        return when {
            startMinutes == endMinutes -> false
            startMinutes < endMinutes -> currentMinutes in startMinutes until endMinutes
            else -> currentMinutes >= startMinutes || currentMinutes < endMinutes
        }
    }

    companion object {
        const val DEFAULT_RTSP_URL = "rtsp://pranjal:YOUR_PASSWORD@192.168.1.12:554/stream2"
        const val DEFAULT_TRIGGER_PACKAGE = "com.tplink.iot"
        const val DEFAULT_TRIGGER_KEYWORDS = "motion, person, door, detected"
        const val DEFAULT_LIVE_DURATION_SECONDS = 45
        const val DEFAULT_MAX_LIVE_EXTEND_CAP_SECONDS = 180
        const val AUTO_EXTEND_SECONDS = 25
        const val AUTO_EXTEND_TRIGGER_WINDOW_SECONDS = 15
        val MAX_LIVE_CAP_OPTIONS = listOf(90, 120, 180, 300)
        const val DEFAULT_VOICE_PROMPT_TEXT = "Someone is at the door. Would you like me to unlock it?"
        const val DEFAULT_VOICE_KEYWORDS = "yes, open, unlock, haan"
        const val DEFAULT_VOICE_TIMEOUT_SECONDS = 15
        val VOICE_LISTEN_DURATION_OPTIONS = listOf(10, 15, 20, 30)
        const val DEFAULT_VOICE_SPEECH_RATE = 1.0f
        const val DEFAULT_VOICE_PITCH = 1.0f
        const val DEFAULT_HOMEMATE_PACKAGE = "homemate.smart"
        const val DEFAULT_HOMEMATE_BUTTON_TEXT = "unlock door"
        const val DEFAULT_UNLOCK_COOLDOWN_SECONDS = 5
        const val DEFAULT_SLIDESHOW_INTERVAL_SECONDS = 15
        const val DEFAULT_IDLE_BRIGHTNESS = 0.15f
        const val DEFAULT_ALERT_BRIGHTNESS = 1.0f
        const val DEFAULT_NIGHT_START_HOUR = 23
        const val DEFAULT_NIGHT_START_MINUTE = 0
        const val DEFAULT_NIGHT_END_HOUR = 6
        const val DEFAULT_NIGHT_END_MINUTE = 0
        const val DEFAULT_NIGHT_VOICE_VOLUME_PERCENT = 25
        const val DEFAULT_NIGHT_LIVE_BRIGHTNESS = 0.20f

        fun parseKeywords(raw: String): List<String> =
            raw.split(',', '\n', ';')
                .map { it.trim().lowercase() }
                .filter { it.isNotEmpty() }

        fun formatTime24(hour: Int, minute: Int): String =
            String.format(Locale.US, "%02d:%02d", hour.coerceIn(0, 23), minute.coerceIn(0, 59))
    }
}
