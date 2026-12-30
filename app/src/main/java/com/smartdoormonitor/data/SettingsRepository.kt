package com.smartdoormonitor.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(
    name = "smart_door_monitor_settings"
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val RTSP_URL = stringPreferencesKey("rtsp_url")
        val SUB_STREAM_RTSP_URL = stringPreferencesKey("sub_stream_rtsp_url")
        val TRIGGER_SOURCE = stringPreferencesKey("trigger_source")
        val TRIGGER_PACKAGE = stringPreferencesKey("trigger_package")
        val TRIGGER_KEYWORDS = stringPreferencesKey("trigger_keywords")
        val LIVE_DURATION_SEC = intPreferencesKey("live_duration_sec")
        val VOICE_PROMPT_ENABLED = booleanPreferencesKey("voice_prompt_enabled")
        val VOICE_PROMPT_TEXT = stringPreferencesKey("voice_prompt_text")
        val VOICE_TRIGGER_KEYWORDS = stringPreferencesKey("voice_trigger_keywords")
        val VOICE_LISTEN_TIMEOUT_SEC = intPreferencesKey("voice_listen_timeout_sec")
        val VOICE_SELECTED_NAME = stringPreferencesKey("voice_selected_name")
        val VOICE_SPEECH_RATE = floatPreferencesKey("voice_speech_rate")
        val VOICE_PITCH = floatPreferencesKey("voice_pitch")
        val MUTE_MIC_RESTART_BEEP = booleanPreferencesKey("mute_mic_restart_beep")
        val UNLOCK_MODE = stringPreferencesKey("unlock_mode")
        val HOMEMATE_PACKAGE = stringPreferencesKey("homemate_package")
        val HOMEMATE_BUTTON_TEXT = stringPreferencesKey("homemate_button_text")
        val UNLOCK_COOLDOWN_SEC = intPreferencesKey("unlock_cooldown_sec")
        val WEBHOOK_URL = stringPreferencesKey("webhook_url")
        val WEBHOOK_METHOD = stringPreferencesKey("webhook_method")
        val WEBHOOK_AUTH_HEADER = stringPreferencesKey("webhook_auth_header")
        val SLIDESHOW_FOLDER_URI = stringPreferencesKey("slideshow_folder_uri")
        val SLIDESHOW_INTERVAL_SEC = intPreferencesKey("slideshow_interval_sec")
        val SHUFFLE_SLIDESHOW = booleanPreferencesKey("shuffle_slideshow")
        val PHOTO_FIT_MODE = stringPreferencesKey("photo_fit_mode")
        val SCREEN_ORIENTATION_MODE = stringPreferencesKey("screen_orientation_mode")
        val IDLE_BRIGHTNESS = floatPreferencesKey("idle_brightness")
        val ALERT_BRIGHTNESS = floatPreferencesKey("alert_brightness")
        val AUTO_DIM_IDLE = booleanPreferencesKey("auto_dim_idle")
        val MUTE_STREAM_AUDIO = booleanPreferencesKey("mute_stream_audio")
        val AUTO_EXTEND_ON_MOTION = booleanPreferencesKey("auto_extend_on_motion")
        val MAX_LIVE_EXTEND_CAP_SEC = intPreferencesKey("max_live_extend_cap_sec")
        val NIGHT_MODE_ENABLED = booleanPreferencesKey("night_mode_enabled")
        val NIGHT_START_HOUR = intPreferencesKey("night_start_hour")
        val NIGHT_START_MINUTE = intPreferencesKey("night_start_minute")
        val NIGHT_END_HOUR = intPreferencesKey("night_end_hour")
        val NIGHT_END_MINUTE = intPreferencesKey("night_end_minute")
        val NIGHT_VOICE_VOLUME_PCT = intPreferencesKey("night_voice_volume_pct")
        val NIGHT_SCREEN_OFF_ENABLED = booleanPreferencesKey("night_screen_off_enabled")
        val NIGHT_LIVE_BRIGHTNESS = floatPreferencesKey("night_live_brightness")
        val AUTO_CLEAR_TRIGGER_NOTIFICATIONS = booleanPreferencesKey("auto_clear_trigger_notifications")
        val MOTION_ZONE_LEFT = floatPreferencesKey("motion_zone_left")
        val MOTION_ZONE_TOP = floatPreferencesKey("motion_zone_top")
        val MOTION_ZONE_RIGHT = floatPreferencesKey("motion_zone_right")
        val MOTION_ZONE_BOTTOM = floatPreferencesKey("motion_zone_bottom")
        val MOTION_SENSITIVITY = intPreferencesKey("motion_sensitivity")
        val MOTION_MIN_AREA_PCT = intPreferencesKey("motion_min_area_pct")
        val MOTION_DWELL_SECONDS = floatPreferencesKey("motion_dwell_seconds")
    }

    val settingsFlow: Flow<AppSettings> = context.dataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs -> prefs.toAppSettings() }

    suspend fun getCurrentSettings(): AppSettings = settingsFlow.first()

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        context.dataStore.edit { prefs ->
            val updated = transform(prefs.toAppSettings())
            val zone = updated.motionZoneConfig()
            prefs[Keys.RTSP_URL] = updated.rtspUrl.trim()
            prefs[Keys.SUB_STREAM_RTSP_URL] = updated.subStreamRtspUrl.trim()
            prefs[Keys.TRIGGER_SOURCE] = updated.triggerSource.name
            prefs[Keys.TRIGGER_PACKAGE] = updated.triggerPackageName.trim()
            prefs[Keys.TRIGGER_KEYWORDS] = updated.triggerKeywords
            prefs[Keys.LIVE_DURATION_SEC] = updated.liveDurationSeconds.coerceIn(15, 120)
            prefs[Keys.VOICE_PROMPT_ENABLED] = updated.voicePromptEnabled
            prefs[Keys.VOICE_PROMPT_TEXT] = updated.voicePromptText
            prefs[Keys.VOICE_TRIGGER_KEYWORDS] = updated.voiceTriggerKeywords
            prefs[Keys.VOICE_LISTEN_TIMEOUT_SEC] = updated.voiceListenTimeoutSeconds.coerceIn(10, 30)
            prefs[Keys.VOICE_SELECTED_NAME] = updated.selectedVoiceName.trim()
            prefs[Keys.VOICE_SPEECH_RATE] = updated.voiceSpeechRate.coerceIn(0.7f, 1.3f)
            prefs[Keys.VOICE_PITCH] = updated.voicePitch.coerceIn(0.7f, 1.3f)
            prefs[Keys.MUTE_MIC_RESTART_BEEP] = updated.muteMicRestartBeep
            prefs[Keys.UNLOCK_MODE] = updated.unlockMode.name
            prefs[Keys.HOMEMATE_PACKAGE] = updated.homeMatePackageName.trim()
            prefs[Keys.HOMEMATE_BUTTON_TEXT] = updated.homeMateButtonText
            prefs[Keys.UNLOCK_COOLDOWN_SEC] = updated.unlockCooldownSeconds.coerceIn(2, 30)
            prefs[Keys.WEBHOOK_URL] = updated.webhookUrl.trim()
            prefs[Keys.WEBHOOK_METHOD] = updated.webhookMethod.name
            prefs[Keys.WEBHOOK_AUTH_HEADER] = updated.webhookAuthHeader.trim()
            prefs[Keys.SLIDESHOW_FOLDER_URI] = updated.slideshowFolderUri
            prefs[Keys.SLIDESHOW_INTERVAL_SEC] = updated.slideshowIntervalSeconds.coerceIn(5, 300)
            prefs[Keys.SHUFFLE_SLIDESHOW] = updated.shuffleSlideshow
            prefs[Keys.PHOTO_FIT_MODE] = updated.photoFitMode.name
            prefs[Keys.SCREEN_ORIENTATION_MODE] = updated.screenOrientationMode.name
            prefs[Keys.IDLE_BRIGHTNESS] = updated.idleBrightness.coerceIn(0.05f, 1.0f)
            prefs[Keys.ALERT_BRIGHTNESS] = updated.alertBrightness.coerceIn(0.2f, 1.0f)
            prefs[Keys.AUTO_DIM_IDLE] = updated.autoDimInIdle
            prefs[Keys.MUTE_STREAM_AUDIO] = updated.muteStreamAudio
            prefs[Keys.AUTO_EXTEND_ON_MOTION] = updated.autoExtendOnMotion
            prefs[Keys.MAX_LIVE_EXTEND_CAP_SEC] = updated.maxLiveExtendCapSeconds.coerceIn(60, 300)
            prefs[Keys.NIGHT_MODE_ENABLED] = updated.nightModeEnabled
            prefs[Keys.NIGHT_START_HOUR] = updated.nightStartHour.coerceIn(0, 23)
            prefs[Keys.NIGHT_START_MINUTE] = updated.nightStartMinute.coerceIn(0, 59)
            prefs[Keys.NIGHT_END_HOUR] = updated.nightEndHour.coerceIn(0, 23)
            prefs[Keys.NIGHT_END_MINUTE] = updated.nightEndMinute.coerceIn(0, 59)
            prefs[Keys.NIGHT_VOICE_VOLUME_PCT] = updated.nightVoiceVolumePercent.coerceIn(0, 100)
            prefs[Keys.NIGHT_SCREEN_OFF_ENABLED] = updated.nightScreenOffEnabled
            prefs[Keys.NIGHT_LIVE_BRIGHTNESS] = updated.nightLiveBrightness.coerceIn(0.05f, 1.0f)
            prefs[Keys.AUTO_CLEAR_TRIGGER_NOTIFICATIONS] = updated.autoClearTriggerNotifications
            prefs[Keys.MOTION_ZONE_LEFT] = zone.left
            prefs[Keys.MOTION_ZONE_TOP] = zone.top
            prefs[Keys.MOTION_ZONE_RIGHT] = zone.right
            prefs[Keys.MOTION_ZONE_BOTTOM] = zone.bottom
            prefs[Keys.MOTION_SENSITIVITY] = zone.sensitivity
            prefs[Keys.MOTION_MIN_AREA_PCT] = zone.minAreaPercent
            prefs[Keys.MOTION_DWELL_SECONDS] = zone.dwellTimeSeconds
        }
    }

    private fun Preferences.toAppSettings(): AppSettings = AppSettings(
        rtspUrl = this[Keys.RTSP_URL] ?: AppSettings.DEFAULT_RTSP_URL,
        subStreamRtspUrl = this[Keys.SUB_STREAM_RTSP_URL] ?: "",
        triggerSource = TriggerSource.fromName(this[Keys.TRIGGER_SOURCE]),
        triggerPackageName = this[Keys.TRIGGER_PACKAGE] ?: AppSettings.DEFAULT_TRIGGER_PACKAGE,
        triggerKeywords = this[Keys.TRIGGER_KEYWORDS] ?: AppSettings.DEFAULT_TRIGGER_KEYWORDS,
        liveDurationSeconds = (this[Keys.LIVE_DURATION_SEC] ?: AppSettings.DEFAULT_LIVE_DURATION_SECONDS).coerceIn(15, 120),
        voicePromptEnabled = this[Keys.VOICE_PROMPT_ENABLED] ?: true,
        voicePromptText = this[Keys.VOICE_PROMPT_TEXT] ?: AppSettings.DEFAULT_VOICE_PROMPT_TEXT,
        voiceTriggerKeywords = this[Keys.VOICE_TRIGGER_KEYWORDS] ?: AppSettings.DEFAULT_VOICE_KEYWORDS,
        voiceListenTimeoutSeconds = (this[Keys.VOICE_LISTEN_TIMEOUT_SEC] ?: AppSettings.DEFAULT_VOICE_TIMEOUT_SECONDS).coerceIn(10, 30),
        selectedVoiceName = this[Keys.VOICE_SELECTED_NAME] ?: "",
        voiceSpeechRate = (this[Keys.VOICE_SPEECH_RATE] ?: AppSettings.DEFAULT_VOICE_SPEECH_RATE).coerceIn(0.7f, 1.3f),
        voicePitch = (this[Keys.VOICE_PITCH] ?: AppSettings.DEFAULT_VOICE_PITCH).coerceIn(0.7f, 1.3f),
        muteMicRestartBeep = this[Keys.MUTE_MIC_RESTART_BEEP] ?: true,
        unlockMode = UnlockMode.fromName(this[Keys.UNLOCK_MODE]),
        homeMatePackageName = this[Keys.HOMEMATE_PACKAGE] ?: AppSettings.DEFAULT_HOMEMATE_PACKAGE,
        homeMateButtonText = this[Keys.HOMEMATE_BUTTON_TEXT] ?: AppSettings.DEFAULT_HOMEMATE_BUTTON_TEXT,
        unlockCooldownSeconds = (this[Keys.UNLOCK_COOLDOWN_SEC] ?: AppSettings.DEFAULT_UNLOCK_COOLDOWN_SECONDS).coerceIn(2, 30),
        webhookUrl = this[Keys.WEBHOOK_URL] ?: "",
        webhookMethod = WebhookMethod.fromName(this[Keys.WEBHOOK_METHOD]),
        webhookAuthHeader = this[Keys.WEBHOOK_AUTH_HEADER] ?: "",
        slideshowFolderUri = this[Keys.SLIDESHOW_FOLDER_URI] ?: "",
        slideshowIntervalSeconds = (this[Keys.SLIDESHOW_INTERVAL_SEC] ?: AppSettings.DEFAULT_SLIDESHOW_INTERVAL_SECONDS).coerceIn(5, 300),
        shuffleSlideshow = this[Keys.SHUFFLE_SLIDESHOW] ?: true,
        photoFitMode = PhotoFitMode.fromName(this[Keys.PHOTO_FIT_MODE]),
        screenOrientationMode = ScreenOrientationMode.fromName(this[Keys.SCREEN_ORIENTATION_MODE]),
        idleBrightness = (this[Keys.IDLE_BRIGHTNESS] ?: AppSettings.DEFAULT_IDLE_BRIGHTNESS).coerceIn(0.05f, 1.0f),
        alertBrightness = (this[Keys.ALERT_BRIGHTNESS] ?: AppSettings.DEFAULT_ALERT_BRIGHTNESS).coerceIn(0.2f, 1.0f),
        autoDimInIdle = this[Keys.AUTO_DIM_IDLE] ?: true,
        muteStreamAudio = this[Keys.MUTE_STREAM_AUDIO] ?: false,
        autoExtendOnMotion = this[Keys.AUTO_EXTEND_ON_MOTION] ?: true,
        maxLiveExtendCapSeconds = (this[Keys.MAX_LIVE_EXTEND_CAP_SEC] ?: AppSettings.DEFAULT_MAX_LIVE_EXTEND_CAP_SECONDS).coerceIn(60, 300),
        nightModeEnabled = this[Keys.NIGHT_MODE_ENABLED] ?: true,
        nightStartHour = (this[Keys.NIGHT_START_HOUR] ?: AppSettings.DEFAULT_NIGHT_START_HOUR).coerceIn(0, 23),
        nightStartMinute = (this[Keys.NIGHT_START_MINUTE] ?: AppSettings.DEFAULT_NIGHT_START_MINUTE).coerceIn(0, 59),
        nightEndHour = (this[Keys.NIGHT_END_HOUR] ?: AppSettings.DEFAULT_NIGHT_END_HOUR).coerceIn(0, 23),
        nightEndMinute = (this[Keys.NIGHT_END_MINUTE] ?: AppSettings.DEFAULT_NIGHT_END_MINUTE).coerceIn(0, 59),
        nightVoiceVolumePercent = (this[Keys.NIGHT_VOICE_VOLUME_PCT] ?: AppSettings.DEFAULT_NIGHT_VOICE_VOLUME_PERCENT).coerceIn(0, 100),
        nightScreenOffEnabled = this[Keys.NIGHT_SCREEN_OFF_ENABLED] ?: true,
        nightLiveBrightness = (this[Keys.NIGHT_LIVE_BRIGHTNESS] ?: AppSettings.DEFAULT_NIGHT_LIVE_BRIGHTNESS).coerceIn(0.05f, 1.0f),
        autoClearTriggerNotifications = this[Keys.AUTO_CLEAR_TRIGGER_NOTIFICATIONS] ?: true,
        motionZoneLeft = (this[Keys.MOTION_ZONE_LEFT] ?: AppSettings.DEFAULT_ZONE_LEFT).coerceIn(0f, 0.9f),
        motionZoneTop = (this[Keys.MOTION_ZONE_TOP] ?: AppSettings.DEFAULT_ZONE_TOP).coerceIn(0f, 0.9f),
        motionZoneRight = (this[Keys.MOTION_ZONE_RIGHT] ?: AppSettings.DEFAULT_ZONE_RIGHT).coerceIn(0.1f, 1f),
        motionZoneBottom = (this[Keys.MOTION_ZONE_BOTTOM] ?: AppSettings.DEFAULT_ZONE_BOTTOM).coerceIn(0.1f, 1f),
        motionSensitivity = (this[Keys.MOTION_SENSITIVITY] ?: AppSettings.DEFAULT_MOTION_SENSITIVITY).coerceIn(1, 100),
        motionMinAreaPercent = (this[Keys.MOTION_MIN_AREA_PCT] ?: AppSettings.DEFAULT_MOTION_MIN_AREA_PERCENT).coerceIn(5, 50),
        motionDwellSeconds = (this[Keys.MOTION_DWELL_SECONDS] ?: AppSettings.DEFAULT_MOTION_DWELL_SECONDS).coerceIn(0f, 3f)
    )
}
