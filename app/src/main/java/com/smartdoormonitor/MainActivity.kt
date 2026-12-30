package com.smartdoormonitor

import android.Manifest
import android.app.KeyguardManager
import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.TextureView
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.smartdoormonitor.data.AppMode
import com.smartdoormonitor.data.AppSettings
import com.smartdoormonitor.data.PermissionHelper
import com.smartdoormonitor.data.ScreenOrientationMode
import com.smartdoormonitor.data.SlideshowFolderInfo
import com.smartdoormonitor.data.VoiceUiState
import com.smartdoormonitor.player.FrameMotionDetector
import com.smartdoormonitor.player.StreamPlaybackState
import com.smartdoormonitor.services.ScreenWakeHelper
import com.smartdoormonitor.services.VoicePromptManager
import com.smartdoormonitor.ui.screens.IdleScreen
import com.smartdoormonitor.ui.screens.LiveCameraScreen
import com.smartdoormonitor.ui.screens.MotionZoneScreen
import com.smartdoormonitor.ui.screens.SettingsScreen
import com.smartdoormonitor.ui.theme.SmartDoorMonitorTheme
import com.smartdoormonitor.unlock.UnlockResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val container: AppContainer
        get() = (application as SmartDoorApplication).container

    private lateinit var voicePromptManager: VoicePromptManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        configureKioskWindow()
        enableImmersiveMode()

        voicePromptManager = VoicePromptManager(
            context = this,
            onStatusChanged = { voiceState, detail ->
                container.appStateManager.updateVoiceState(voiceState, detail)
            },
            onMutePlayerRequested = { muted ->
                container.rtspPlayerManager.setVoiceMuted(muted)
            }
        )

        handleIncomingIntent(intent)

        setContent {
            SmartDoorMonitorTheme {
                SmartDoorMonitorRoot(
                    activity = this,
                    container = container,
                    voicePromptManager = voicePromptManager,
                    onApplyBrightness = { brightness -> applyScreenBrightness(brightness) }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        enableImmersiveMode()
        ScreenWakeHelper.cancelAlertNotification(this)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            enableImmersiveMode()
        }
    }

    override fun onDestroy() {
        voicePromptManager.release()
        super.onDestroy()
    }

    private fun configureKioskWindow() {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
            )
        }

        val km = getSystemService(KEYGUARD_SERVICE) as? KeyguardManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                km?.requestDismissKeyguard(this, null)
            }
        }
    }

    private fun enableImmersiveMode() {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun applyScreenBrightness(targetBrightness: Float) {
        val params = window.attributes
        params.screenBrightness = targetBrightness
        window.attributes = params
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action != ScreenWakeHelper.ACTION_MOTION_ALERT) return
        val source = intent.getStringExtra(ScreenWakeHelper.EXTRA_ALERT_SOURCE) ?: "Tapo Motion Alert"
        ScreenWakeHelper.wakeScreenTemporarily(this)
        ScreenWakeHelper.cancelAlertNotification(this)

        lifecycleScope.launch {
            val settings = container.settingsRepository.getCurrentSettings()
            if (!settings.triggerSource.usesTapoNotifications) return@launch
            container.appStateManager.onMotionAlert(
                durationSeconds = settings.liveDurationSeconds,
                sourceLabel = source,
                isTestStream = false
            )
        }
    }
}

@Composable
private fun SmartDoorMonitorRoot(
    activity: ComponentActivity,
    container: AppContainer,
    voicePromptManager: VoicePromptManager,
    onApplyBrightness: (Float) -> Unit
) {
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    val loadedSettings by container.settingsRepository.settingsFlow
        .collectAsStateWithLifecycle(initialValue = null)
    val settings = loadedSettings ?: return
    val uiState by container.appStateManager.uiState.collectAsStateWithLifecycle()
    val streamState by container.rtspPlayerManager.streamState.collectAsStateWithLifecycle()
    val hasRenderedFirstFrame by container.rtspPlayerManager.hasRenderedFirstFrame.collectAsStateWithLifecycle()
    val availableVoices by voicePromptManager.availableVoices.collectAsStateWithLifecycle()

    var permissions by remember { mutableStateOf(PermissionHelper.checkAll(activity)) }
    var folderInfo by remember {
        mutableStateOf(SlideshowFolderInfo(displayName = "Not selected", photoUris = emptyList()))
    }
    var photoRefreshToken by remember { mutableIntStateOf(0) }
    var isImportingPhotos by remember { mutableStateOf(false) }
    var photoStatusMessage by remember { mutableStateOf<String?>(null) }
    var isStreamMuted by remember(settings.muteStreamAudio) { mutableStateOf(settings.muteStreamAudio) }
    var cooldownRemaining by remember { mutableIntStateOf(0) }
    var testUnlockMessage by remember { mutableStateOf<String?>(null) }
    var testUnlockIsError by remember { mutableStateOf(false) }
    var scheduleClockMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    var nightWakeOverrideActive by remember { mutableStateOf(false) }

    // Periodically refresh clock so scheduled Night Mode toggles automatically across midnight/morning.
    LaunchedEffect(Unit) {
        while (true) {
            scheduleClockMillis = System.currentTimeMillis()
            delay(15_000L)
        }
    }

    val isNightModeActive = remember(
        scheduleClockMillis,
        settings.nightModeEnabled,
        settings.nightStartHour,
        settings.nightStartMinute,
        settings.nightEndHour,
        settings.nightEndMinute
    ) {
        settings.isInNightMode(scheduleClockMillis)
    }

    // Automatically return to OLED blackout after 10 seconds when temporarily woken at night.
    LaunchedEffect(nightWakeOverrideActive, uiState.mode) {
        if (nightWakeOverrideActive && uiState.mode == AppMode.IDLE) {
            delay(10_000L)
            nightWakeOverrideActive = false
        } else if (uiState.mode != AppMode.IDLE) {
            nightWakeOverrideActive = false
        }
    }

    val isNightBlackout = uiState.mode == AppMode.IDLE &&
        isNightModeActive &&
        settings.nightScreenOffEnabled &&
        !nightWakeOverrideActive

    // Apply user-configured orientation dynamically without recreating the activity
    LaunchedEffect(settings.screenOrientationMode) {
        activity.requestedOrientation = when (settings.screenOrientationMode) {
            ScreenOrientationMode.AUTO -> ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
            ScreenOrientationMode.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            ScreenOrientationMode.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
    }

    // Refresh permission status and TTS voices whenever user returns from Android Settings
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permissions = PermissionHelper.checkAll(activity)
                voicePromptManager.refreshVoices()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Android native Photo Picker (supports Google Photos cloud albums)
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia()
    ) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            isImportingPhotos = true
            photoStatusMessage = "Importing 0 / ${uris.size} photo(s)…"
            val result = container.photoRepository.importPickerPhotos(uris) { done, total ->
                photoStatusMessage = "Importing $done / $total photo(s)…"
            }
            isImportingPhotos = false
            photoRefreshToken += 1

            val parts = mutableListOf<String>()
            if (result.importedCount > 0) parts.add("Cached ${result.importedCount} new photo(s)")
            if (result.skippedDuplicates > 0) parts.add("${result.skippedDuplicates} duplicate(s) skipped")
            if (result.failedCount > 0) parts.add("${result.failedCount} failed")
            photoStatusMessage = parts.joinToString(" · ").ifBlank { "No photos imported" }
        }
    }

    // SAF folder picker launcher with persisted read URI permission
    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                activity.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            scope.launch {
                container.settingsRepository.update {
                    it.copy(slideshowFolderUri = uri.toString())
                }
            }
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        permissions = PermissionHelper.checkAll(activity)
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        permissions = PermissionHelper.checkAll(activity)
    }

    // Load unified slideshow source (cached picker photos preferred, local folder fallback)
    LaunchedEffect(settings.slideshowFolderUri, settings.shuffleSlideshow, photoRefreshToken) {
        folderInfo = container.photoRepository.loadSlideshowPhotos(
            treeUriString = settings.slideshowFolderUri,
            shuffle = settings.shuffleSlideshow
        )
    }

    // Adjust screen brightness smoothly per active mode and Night Mode schedule
    LaunchedEffect(
        uiState.mode,
        isNightModeActive,
        isNightBlackout,
        nightWakeOverrideActive,
        settings.autoDimInIdle,
        settings.idleBrightness,
        settings.alertBrightness,
        settings.nightLiveBrightness
    ) {
        when (uiState.mode) {
            AppMode.IDLE -> {
                val target = when {
                    isNightBlackout -> 0.01f
                    isNightModeActive && nightWakeOverrideActive -> 0.25f
                    isNightModeActive -> settings.idleBrightness.coerceAtMost(0.08f)
                    settings.autoDimInIdle -> settings.idleBrightness.coerceIn(0.05f, 1.0f)
                    else -> WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                }
                onApplyBrightness(target)
            }
            AppMode.LIVE_ALERT -> {
                val target = if (isNightModeActive) {
                    settings.nightLiveBrightness.coerceIn(0.05f, 1.0f)
                } else {
                    settings.alertBrightness.coerceIn(0.25f, 1.0f)
                }
                onApplyBrightness(target)
            }
            AppMode.SETTINGS, AppMode.MOTION_ZONE -> {
                val target = if (isNightModeActive) {
                    settings.nightLiveBrightness.coerceIn(0.25f, 0.70f)
                } else {
                    settings.alertBrightness.coerceAtLeast(0.65f)
                }
                onApplyBrightness(target)
            }
        }
    }

    val subStreamUrl = remember(settings.rtspUrl, settings.subStreamRtspUrl) {
        settings.effectiveSubStreamUrl()
    }
    val videoAspectRatio by container.rtspPlayerManager.videoAspectRatio.collectAsStateWithLifecycle()
    val bgHasRenderedFirstFrame by container.backgroundMotionPlayerManager.hasRenderedFirstFrame.collectAsStateWithLifecycle()
    val bgStreamState by container.backgroundMotionPlayerManager.streamState.collectAsStateWithLifecycle()
    val latestSettings by rememberUpdatedState(settings)
    var bgTextureViewRef by remember { mutableStateOf<TextureView?>(null) }
    val bgMotionDetector = remember { FrameMotionDetector() }
    var lastLiveExitElapsedMs by remember { mutableStateOf(0L) }

    DisposableEffect(Unit) {
        onDispose {
            bgMotionDetector.release()
            container.backgroundMotionPlayerManager.stop()
        }
    }

    // Track when we exit Live Alert so background motion waits a brief grace period before re-triggering.
    LaunchedEffect(uiState.mode) {
        if (uiState.mode == AppMode.IDLE) {
            lastLiveExitElapsedMs = SystemClock.elapsedRealtime()
        }
    }

    // Manage foreground player cleanly: LIVE_ALERT uses main stream, MOTION_ZONE uses sub-stream.
    // Never runs concurrently with the background stream2 monitor (max 1 RTSP stream to Tapo camera).
    LaunchedEffect(uiState.mode, settings.rtspUrl, subStreamUrl) {
        when (uiState.mode) {
            AppMode.LIVE_ALERT -> {
                container.backgroundMotionPlayerManager.stop()
                container.rtspPlayerManager.startOrKeepPlaying(
                    rtspUrl = settings.rtspUrl,
                    muteAudio = isStreamMuted
                )
            }
            AppMode.MOTION_ZONE -> {
                voicePromptManager.cancel()
                container.backgroundMotionPlayerManager.stop()
                container.rtspPlayerManager.startOrKeepPlaying(
                    rtspUrl = subStreamUrl,
                    muteAudio = true
                )
            }
            AppMode.IDLE, AppMode.SETTINGS -> {
                voicePromptManager.cancel()
                container.rtspPlayerManager.stop()
            }
        }
    }

    // Background stream2 motion monitor while IDLE (photo slideshow OR Night Mode OLED blackout).
    val runBackgroundMotion = uiState.mode == AppMode.IDLE &&
        settings.triggerSource.usesLocalRtsp &&
        subStreamUrl.startsWith("rtsp://", ignoreCase = true)

    LaunchedEffect(runBackgroundMotion, subStreamUrl) {
        if (runBackgroundMotion) {
            container.backgroundMotionPlayerManager.startOrKeepPlaying(
                rtspUrl = subStreamUrl,
                muteAudio = true
            )
            bgTextureViewRef?.let { tv ->
                runCatching { container.backgroundMotionPlayerManager.player.setVideoTextureView(tv) }
            }
        } else {
            bgMotionDetector.resetBaseline()
            container.backgroundMotionPlayerManager.stop()
        }
    }

    LaunchedEffect(runBackgroundMotion, bgHasRenderedFirstFrame, bgStreamState is StreamPlaybackState.Live) {
        bgMotionDetector.resetBaseline()
        if (!runBackgroundMotion || !bgHasRenderedFirstFrame || bgStreamState !is StreamPlaybackState.Live) {
            return@LaunchedEffect
        }
        while (true) {
            delay(400L) // ~2.5 fps low-overhead luminance check
            val nowElapsed = SystemClock.elapsedRealtime()
            if ((nowElapsed - lastLiveExitElapsedMs) < 3_000L) {
                bgMotionDetector.resetBaseline()
                continue
            }
            val cfg = latestSettings.motionZoneConfig()
            val evaluation = bgMotionDetector.evaluateTextureView(bgTextureViewRef, cfg)
            if (evaluation.dwellTriggered) {
                bgMotionDetector.resetDwellTimer()
                ScreenWakeHelper.wakeScreenTemporarily(activity)
                container.appStateManager.onMotionAlert(
                    durationSeconds = latestSettings.liveDurationSeconds,
                    sourceLabel = "Local Doorway Motion",
                    isTestStream = false
                )
                break
            }
        }
    }

    // Countdown timer loop during Live Alert Mode
    LaunchedEffect(uiState.mode, uiState.alertSessionId) {
        if (uiState.mode != AppMode.LIVE_ALERT) return@LaunchedEffect
        while (true) {
            delay(1_000L)
            cooldownRemaining = container.unlockCoordinator.remainingCooldownSeconds(settings)
            val expired = container.appStateManager.decrementTimer()
            if (expired) break
        }
    }

    // Auto-clear unlock status banner after a few seconds
    LaunchedEffect(uiState.unlockBanner?.timestampMs) {
        val banner = uiState.unlockBanner ?: return@LaunchedEffect
        if (banner.isInProgress) return@LaunchedEffect
        delay(5_000L)
        container.appStateManager.clearUnlockBanner()
    }

    // Auto-clear timer extend / pin / motion-reset status pill
    LaunchedEffect(uiState.lastExtendTimestampMs) {
        if (uiState.lastExtendMessage.isNullOrBlank()) return@LaunchedEffect
        delay(3_500L)
        container.appStateManager.clearExtendMessage()
    }

    val triggerDoorUnlock: (Boolean) -> Unit = { fromSettings ->
        scope.launch {
            if (!fromSettings) {
                container.appStateManager.setUnlockBanner("Unlocking door…", isInProgress = true)
            } else {
                testUnlockMessage = "Triggering unlock…"
                testUnlockIsError = false
            }

            when (val result = container.unlockCoordinator.triggerUnlock(settings)) {
                is UnlockResult.Success -> {
                    cooldownRemaining = container.unlockCoordinator.remainingCooldownSeconds(settings)
                    if (fromSettings) {
                        testUnlockMessage = result.message
                        testUnlockIsError = false
                    } else {
                        container.appStateManager.setUnlockBanner(result.message, isError = false)
                    }
                }
                is UnlockResult.CooldownActive -> {
                    cooldownRemaining = result.remainingSeconds
                    val msg = "Cooldown active (${result.remainingSeconds}s)"
                    if (fromSettings) {
                        testUnlockMessage = msg
                        testUnlockIsError = true
                    } else {
                        container.appStateManager.setUnlockBanner(msg, isError = true)
                    }
                }
                is UnlockResult.Error -> {
                    if (fromSettings) {
                        testUnlockMessage = result.reason
                        testUnlockIsError = true
                    } else {
                        container.appStateManager.setUnlockBanner(result.reason, isError = true)
                    }
                }
            }
        }
    }

    // Trigger Voice Prompt flow ONCE per alert session after live video frame is visible
    LaunchedEffect(
        uiState.mode,
        uiState.alertSessionId,
        hasRenderedFirstFrame,
        settings.voicePromptEnabled
    ) {
        if (uiState.mode != AppMode.LIVE_ALERT) return@LaunchedEffect
        if (!settings.voicePromptEnabled) return@LaunchedEffect
        if (uiState.isTestStream) return@LaunchedEffect
        if (uiState.voicePromptConsumedForSession) return@LaunchedEffect
        if (!hasRenderedFirstFrame) return@LaunchedEffect
        if (voicePromptManager.isRunning()) return@LaunchedEffect

        container.appStateManager.markVoicePromptConsumed(uiState.alertSessionId)
        delay(300L)
        voicePromptManager.startPromptAndListen(settings) {
            voicePromptManager.speakConfirmation("Unlocking door", settings)
            triggerDoorUnlock(false)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Hidden lightweight TextureView rendered strictly UNDER opaque IdleScreen / blackout
        // so OLED emits zero light at night while ExoPlayer still decodes stream2 frames.
        if (runBackgroundMotion) {
            AndroidView(
                modifier = Modifier
                    .size(128.dp, 72.dp)
                    .align(Alignment.TopStart),
                factory = { context ->
                    TextureView(context).apply {
                        bgTextureViewRef = this
                        runCatching {
                            container.backgroundMotionPlayerManager.player.setVideoTextureView(this)
                        }
                    }
                },
                update = { tv ->
                    if (bgTextureViewRef !== tv) {
                        bgTextureViewRef = tv
                        runCatching {
                            container.backgroundMotionPlayerManager.player.setVideoTextureView(tv)
                        }
                    }
                },
                onRelease = { tv ->
                    runCatching {
                        container.backgroundMotionPlayerManager.player.clearVideoTextureView(tv)
                    }
                    if (bgTextureViewRef === tv) {
                        bgTextureViewRef = null
                    }
                }
            )
        }

        Crossfade(
            targetState = uiState.mode,
            animationSpec = tween(durationMillis = 320),
            label = "appModeTransition"
        ) { mode ->
            when (mode) {
                AppMode.IDLE -> IdleScreen(
                    settings = settings,
                    folderInfo = folderInfo,
                    permissions = permissions,
                    isNightBlackout = isNightBlackout,
                    onWakeFromBlackout = { nightWakeOverrideActive = true },
                    onOpenSettings = {
                        nightWakeOverrideActive = false
                        testUnlockMessage = null
                        container.appStateManager.openSettings()
                    },
                    onOpenLivePreview = {
                        container.appStateManager.onMotionAlert(
                            durationSeconds = settings.liveDurationSeconds,
                            sourceLabel = "Live Preview",
                            isTestStream = true
                        )
                    }
                )

                AppMode.LIVE_ALERT -> LiveCameraScreen(
                    exoPlayer = container.rtspPlayerManager.player,
                    uiState = uiState,
                    settings = settings,
                    streamState = streamState,
                    hasRenderedFirstFrame = hasRenderedFirstFrame,
                    isMuted = isStreamMuted,
                    cooldownRemainingSeconds = cooldownRemaining,
                    onToggleMute = {
                        isStreamMuted = !isStreamMuted
                        container.rtspPlayerManager.setUserMuted(isStreamMuted)
                    },
                    onRetryStream = { container.rtspPlayerManager.retryNow() },
                    onExtendTimer = {
                        container.appStateManager.extendTimerBy(30)
                    },
                    onTogglePin = {
                        container.appStateManager.togglePinLiveView()
                    },
                    onAutoExtendMotionDetected = {
                        container.appStateManager.tryAutoExtendOnMotion(
                            extendSeconds = AppSettings.AUTO_EXTEND_SECONDS,
                            maxCapSeconds = settings.maxLiveExtendCapSeconds,
                            triggerWindowSeconds = AppSettings.AUTO_EXTEND_TRIGGER_WINDOW_SECONDS
                        )
                    },
                    onUnlockDoor = { triggerDoorUnlock(false) },
                    onCancelVoicePrompt = {
                        voicePromptManager.cancel()
                        container.appStateManager.updateVoiceState(VoiceUiState.IDLE, "")
                    },
                    onDismiss = {
                        voicePromptManager.cancel()
                        container.appStateManager.dismissLiveToIdle()
                    }
                )

                AppMode.SETTINGS -> SettingsScreen(
                    settings = settings,
                    permissions = permissions,
                    folderInfo = folderInfo,
                    availableVoices = availableVoices,
                    isImportingPhotos = isImportingPhotos,
                    photoStatusMessage = photoStatusMessage,
                    testUnlockMessage = testUnlockMessage,
                    testUnlockIsError = testUnlockIsError,
                    onUpdateSettings = { transform ->
                        scope.launch { container.settingsRepository.update(transform) }
                    },
                    onPickGooglePhotos = {
                        runCatching {
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        }.onFailure { err ->
                            photoStatusMessage = "Could not open Photo Picker: ${err.localizedMessage}"
                        }
                    },
                    onClearCachedPhotos = {
                        scope.launch {
                            val removed = container.photoRepository.clearCachedPhotos()
                            photoRefreshToken += 1
                            photoStatusMessage = if (removed > 0) {
                                "Cleared $removed cached photo(s)"
                            } else {
                                "Cache is already empty"
                            }
                        }
                    },
                    onPickSlideshowFolder = {
                        runCatching { folderPickerLauncher.launch(null) }
                    },
                    onOpenMotionZoneEditor = {
                        container.appStateManager.openMotionZoneEditor()
                    },
                    onPreviewVoice = {
                        voicePromptManager.previewPrompt(settings)
                    },
                    onOpenTtsSettings = {
                        runCatching {
                            activity.startActivity(
                                Intent("com.android.settings.TTS_SETTINGS")
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }.onFailure {
                            runCatching {
                                activity.startActivity(
                                    Intent(Settings.ACTION_SETTINGS)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                        }
                    },
                    onTestStream = {
                        container.appStateManager.onMotionAlert(
                            durationSeconds = settings.liveDurationSeconds,
                            sourceLabel = "Test Stream",
                            isTestStream = true
                        )
                    },
                    onTestUnlock = { triggerDoorUnlock(true) },
                    onTestVoicePrompt = {
                        voicePromptManager.startPromptAndListen(settings) {
                            voicePromptManager.speakConfirmation("Unlocking door", settings)
                            triggerDoorUnlock(true)
                        }
                    },
                    onOpenNotificationListenerSettings = {
                        runCatching { activity.startActivity(PermissionHelper.notificationListenerIntent()) }
                    },
                    onOpenAccessibilitySettings = {
                        runCatching { activity.startActivity(PermissionHelper.accessibilityIntent()) }
                    },
                    onOpenOverlaySettings = {
                        runCatching { activity.startActivity(PermissionHelper.overlayIntent(activity)) }
                    },
                    onOpenFullScreenIntentSettings = {
                        runCatching { activity.startActivity(PermissionHelper.fullScreenIntentSettings(activity)) }
                    },
                    onRequestMicrophone = {
                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    onRequestPostNotifications = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                    onOpenBatteryOptimization = {
                        runCatching { activity.startActivity(PermissionHelper.batteryOptimizationIntent(activity)) }
                    },
                    onOpenAppDetails = {
                        runCatching { activity.startActivity(PermissionHelper.appDetailsIntent(activity)) }
                    },
                    onBackToIdle = { container.appStateManager.closeSettings() }
                )

                AppMode.MOTION_ZONE -> MotionZoneScreen(
                    exoPlayer = container.rtspPlayerManager.player,
                    streamState = streamState,
                    hasRenderedFirstFrame = hasRenderedFirstFrame,
                    videoAspectRatio = videoAspectRatio,
                    subStreamUrl = subStreamUrl,
                    initialConfig = settings.motionZoneConfig(),
                    onSaveConfig = { updatedZone ->
                        scope.launch {
                            container.settingsRepository.update {
                                it.copy(
                                    motionZoneLeft = updatedZone.left,
                                    motionZoneTop = updatedZone.top,
                                    motionZoneRight = updatedZone.right,
                                    motionZoneBottom = updatedZone.bottom,
                                    motionSensitivity = updatedZone.sensitivity,
                                    motionMinAreaPercent = updatedZone.minAreaPercent,
                                    motionDwellSeconds = updatedZone.dwellTimeSeconds
                                )
                            }
                        }
                    },
                    onRetryStream = { container.rtspPlayerManager.retryNow() },
                    onBack = { container.appStateManager.closeMotionZoneEditor() }
                )
            }
        }
    }
}
