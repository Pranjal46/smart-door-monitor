package com.smartdoormonitor.ui.screens

import android.os.SystemClock
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.smartdoormonitor.data.AppSettings
import com.smartdoormonitor.data.MonitorUiState
import com.smartdoormonitor.data.VoiceUiState
import com.smartdoormonitor.player.FrameMotionDetector
import com.smartdoormonitor.player.StreamPlaybackState
import com.smartdoormonitor.ui.components.StatusBadge
import com.smartdoormonitor.ui.theme.MonitorColors
import kotlinx.coroutines.delay

@OptIn(UnstableApi::class)
@Composable
fun LiveCameraScreen(
    exoPlayer: ExoPlayer,
    uiState: MonitorUiState,
    settings: AppSettings,
    streamState: StreamPlaybackState,
    hasRenderedFirstFrame: Boolean,
    isMuted: Boolean,
    cooldownRemainingSeconds: Int,
    onToggleMute: () -> Unit,
    onRetryStream: () -> Unit,
    onExtendTimer: () -> Unit,
    onTogglePin: () -> Unit,
    onAutoExtendMotionDetected: () -> Boolean,
    onUnlockDoor: () -> Unit,
    onCancelVoicePrompt: () -> Unit,
    onDismiss: () -> Unit
) {
    val targetProgress = when {
        uiState.isPinned -> 1f
        uiState.totalDurationSeconds > 0 ->
            (uiState.remainingSeconds.toFloat() / uiState.totalDurationSeconds.toFloat()).coerceIn(0f, 1f)
        else -> 0f
    }
    val smoothProgress by animateFloatAsState(
        targetValue = targetProgress,
        animationSpec = tween(durationMillis = 850),
        label = "countdownProgress"
    )

    var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }
    val motionDetector = remember { FrameMotionDetector() }
    val latestUiState by rememberUpdatedState(uiState)
    val latestAutoExtendCallback by rememberUpdatedState(onAutoExtendMotionDetected)

    DisposableEffect(Unit) {
        onDispose { motionDetector.release() }
    }

    // Lightweight ROI frame-diff motion sampling (~2 fps) during the final seconds only.
    LaunchedEffect(
        settings.autoExtendOnMotion,
        settings.motionZoneLeft,
        settings.motionZoneTop,
        settings.motionZoneRight,
        settings.motionZoneBottom,
        settings.motionSensitivity,
        settings.motionMinAreaPercent,
        settings.motionDwellSeconds,
        uiState.isPinned,
        streamState is StreamPlaybackState.Live,
        hasRenderedFirstFrame
    ) {
        motionDetector.resetBaseline()
        if (!settings.autoExtendOnMotion ||
            uiState.isPinned ||
            !hasRenderedFirstFrame ||
            streamState !is StreamPlaybackState.Live
        ) {
            return@LaunchedEffect
        }

        val zoneConfig = settings.motionZoneConfig()
        var lastAutoExtendElapsedMs = 0L
        while (true) {
            delay(500L)
            val currentRemaining = latestUiState.remainingSeconds
            if (latestUiState.isPinned) {
                motionDetector.resetBaseline()
                continue
            }

            // Start sampling 3 seconds before the final 15s window so a fresh baseline is ready.
            if (currentRemaining <= AppSettings.AUTO_EXTEND_TRIGGER_WINDOW_SECONDS + 3) {
                val evaluation = motionDetector.evaluatePlayerView(playerViewRef, zoneConfig)
                val nowElapsed = SystemClock.elapsedRealtime()
                if (evaluation.dwellTriggered &&
                    currentRemaining <= AppSettings.AUTO_EXTEND_TRIGGER_WINDOW_SECONDS &&
                    (nowElapsed - lastAutoExtendElapsedMs) >= 8_000L
                ) {
                    val extended = latestAutoExtendCallback()
                    if (extended) {
                        lastAutoExtendElapsedMs = nowElapsed
                        motionDetector.resetDwellTimer()
                    }
                }
            } else {
                motionDetector.resetBaseline()
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MonitorColors.PureBlack)
    ) {
        // Live RTSP video surface (ExoPlayer instance is preserved across consecutive alerts)
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                PlayerView(context).apply {
                    useController = false
                    keepScreenOn = true
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    player = exoPlayer
                    playerViewRef = this
                }
            },
            update = { view ->
                if (view.player !== exoPlayer) {
                    view.player = exoPlayer
                }
                if (playerViewRef !== view) {
                    playerViewRef = view
                }
            }
        )

        // Subtle top & bottom gradient scrims for crisp overlay readability
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(110.dp)
                .align(Alignment.TopCenter)
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Black.copy(alpha = 0.72f), Color.Transparent)
                    )
                )
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(150.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f))
                    )
                )
        )

        // Center status overlay while connecting / reconnecting / errored before first frame
        AnimatedVisibility(
            visible = !hasRenderedFirstFrame || streamState is StreamPlaybackState.Error,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center)
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .padding(32.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color.Black.copy(alpha = 0.72f))
                    .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(18.dp))
                    .padding(horizontal = 28.dp, vertical = 22.dp)
            ) {
                when (streamState) {
                    is StreamPlaybackState.Error -> {
                        Icon(
                            imageVector = Icons.Rounded.WarningAmber,
                            contentDescription = null,
                            tint = MonitorColors.AlertRed,
                            modifier = Modifier.size(36.dp)
                        )
                        Text(
                            text = streamState.message,
                            color = MonitorColors.TextPrimary,
                            fontSize = 14.sp,
                            textAlign = TextAlign.Center
                        )
                        TextButton(onClick = onRetryStream) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Retry Stream")
                        }
                    }

                    is StreamPlaybackState.Reconnecting -> {
                        CircularProgressIndicator(
                            color = MonitorColors.WarningAmber,
                            strokeWidth = 3.dp,
                            modifier = Modifier.size(32.dp)
                        )
                        Text(
                            text = "Reconnecting (attempt ${streamState.attempt})…",
                            color = MonitorColors.TextPrimary,
                            fontWeight = FontWeight.Medium,
                            fontSize = 15.sp
                        )
                        Text(
                            text = streamState.reason,
                            color = MonitorColors.TextSecondary,
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center
                        )
                    }

                    else -> {
                        CircularProgressIndicator(
                            color = MonitorColors.AccentBlue,
                            strokeWidth = 3.dp,
                            modifier = Modifier.size(32.dp)
                        )
                        Text(
                            text = "Connecting to front door camera…",
                            color = MonitorColors.TextPrimary,
                            fontWeight = FontWeight.Medium,
                            fontSize = 15.sp
                        )
                    }
                }
            }
        }

        // Top countdown progress bar
        LinearProgressIndicator(
            progress = { smoothProgress },
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .align(Alignment.TopCenter),
            color = when {
                uiState.isPinned -> MonitorColors.UnlockGreen
                uiState.remainingSeconds <= 10 -> MonitorColors.WarningAmber
                else -> MonitorColors.AccentBlue
            },
            trackColor = Color.White.copy(alpha = 0.16f)
        )

        // Top overlay bar: stream status on left; mute, +30s, pin, and timer pill on right
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                when (streamState) {
                    is StreamPlaybackState.Live -> StatusBadge(
                        label = if (uiState.isTestStream) "LIVE PREVIEW" else "LIVE",
                        dotColor = MonitorColors.AlertRed,
                        pulse = true
                    )
                    is StreamPlaybackState.Reconnecting -> StatusBadge(
                        label = "Reconnecting #${streamState.attempt}",
                        dotColor = MonitorColors.WarningAmber,
                        pulse = true
                    )
                    is StreamPlaybackState.Error -> StatusBadge(
                        label = "Stream Error",
                        dotColor = MonitorColors.AlertRed
                    )
                    else -> StatusBadge(
                        label = "Connecting…",
                        dotColor = MonitorColors.AccentBlue,
                        pulse = true
                    )
                }

                if (uiState.motionEventsInSession > 1) {
                    StatusBadge(
                        label = "Motion x${uiState.motionEventsInSession}",
                        dotColor = MonitorColors.WarningAmber
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onToggleMute,
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color.Black.copy(alpha = 0.58f))
                ) {
                    Icon(
                        imageVector = if (isMuted) {
                            Icons.AutoMirrored.Rounded.VolumeOff
                        } else {
                            Icons.AutoMirrored.Rounded.VolumeUp
                        },
                        contentDescription = if (isMuted) "Unmute stream" else "Mute stream",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }

                // Subtle manual +30s extend pill
                if (!uiState.isPinned) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color.Black.copy(alpha = 0.58f))
                            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(50))
                            .clickable(onClick = onExtendTimer)
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "Extend timer by 30 seconds",
                            tint = MonitorColors.AccentBlue,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "30s",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                // Pin live view toggle button
                IconButton(
                    onClick = onTogglePin,
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(50))
                        .background(
                            if (uiState.isPinned) {
                                MonitorColors.UnlockGreen.copy(alpha = 0.30f)
                            } else {
                                Color.Black.copy(alpha = 0.58f)
                            }
                        )
                        .border(
                            1.dp,
                            if (uiState.isPinned) {
                                MonitorColors.UnlockGreen.copy(alpha = 0.70f)
                            } else {
                                Color.White.copy(alpha = 0.14f)
                            },
                            RoundedCornerShape(50)
                        )
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PushPin,
                        contentDescription = if (uiState.isPinned) "Unpin live view" else "Pin live view",
                        tint = if (uiState.isPinned) MonitorColors.UnlockGreen else Color.White,
                        modifier = Modifier.size(17.dp)
                    )
                }

                StatusBadge(
                    label = if (uiState.isPinned) "PINNED" else "${uiState.remainingSeconds}s",
                    dotColor = when {
                        uiState.isPinned -> MonitorColors.UnlockGreen
                        uiState.remainingSeconds <= 10 -> MonitorColors.WarningAmber
                        else -> MonitorColors.AccentBlue
                    }
                )
            }
        }

        // Voice prompt, extend feedback & unlock status banners centered near the top-middle
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 64.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AnimatedVisibility(
                visible = uiState.voiceState == VoiceUiState.SPEAKING_PROMPT ||
                    uiState.voiceState == VoiceUiState.LISTENING ||
                    uiState.voiceState == VoiceUiState.CONFIRMED_UNLOCK ||
                    uiState.voiceState == VoiceUiState.ERROR,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                when (uiState.voiceState) {
                    VoiceUiState.SPEAKING_PROMPT -> StatusBadge(
                        label = "Asking: \"${uiState.voiceDetail}\"",
                        dotColor = MonitorColors.AccentBlue,
                        icon = Icons.Rounded.RecordVoiceOver,
                        pulse = true
                    )
                    VoiceUiState.LISTENING -> StatusBadge(
                        label = uiState.voiceDetail.ifBlank { "Listening…" },
                        dotColor = MonitorColors.UnlockGreen,
                        icon = Icons.Rounded.Mic,
                        pulse = true,
                        modifier = Modifier.clickable(onClick = onCancelVoicePrompt)
                    )
                    VoiceUiState.CONFIRMED_UNLOCK -> StatusBadge(
                        label = "Voice confirmed — Unlocking door",
                        dotColor = MonitorColors.UnlockGreen,
                        backgroundColor = MonitorColors.UnlockGreenDark.copy(alpha = 0.90f)
                    )
                    VoiceUiState.ERROR -> StatusBadge(
                        label = uiState.voiceDetail.ifBlank { "Voice unavailable" },
                        dotColor = MonitorColors.WarningAmber
                    )
                    else -> {}
                }
            }

            AnimatedVisibility(
                visible = !uiState.lastExtendMessage.isNullOrBlank(),
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                uiState.lastExtendMessage?.let { msg ->
                    StatusBadge(
                        label = msg,
                        dotColor = if (uiState.isPinned) {
                            MonitorColors.UnlockGreen
                        } else {
                            MonitorColors.AccentBlue
                        }
                    )
                }
            }

            AnimatedVisibility(
                visible = uiState.unlockBanner != null,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                uiState.unlockBanner?.let { banner ->
                    StatusBadge(
                        label = banner.message,
                        dotColor = when {
                            banner.isError -> MonitorColors.AlertRed
                            banner.isInProgress -> MonitorColors.AccentBlue
                            else -> MonitorColors.UnlockGreen
                        },
                        pulse = banner.isInProgress,
                        backgroundColor = when {
                            banner.isError -> MonitorColors.AlertRedDark.copy(alpha = 0.92f)
                            banner.isInProgress -> Color.Black.copy(alpha = 0.78f)
                            else -> MonitorColors.UnlockGreenDark.copy(alpha = 0.92f)
                        }
                    )
                }
            }
        }

        // Bottom controls: Dismiss (bottom-left) & High-Contrast Unlock Door (bottom-right)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .padding(horizontal = 24.dp, vertical = 22.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom
        ) {
            Button(
                onClick = onDismiss,
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.Black.copy(alpha = 0.70f),
                    contentColor = Color.White
                ),
                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 18.dp),
                modifier = Modifier
                    .border(
                        1.dp,
                        Color.White.copy(alpha = 0.25f),
                        RoundedCornerShape(18.dp)
                    )
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "Dismiss",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            val onCooldown = cooldownRemainingSeconds > 0
            Button(
                onClick = onUnlockDoor,
                enabled = !onCooldown,
                shape = RoundedCornerShape(20.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MonitorColors.UnlockGreen,
                    contentColor = Color(0xFF032318),
                    disabledContainerColor = MonitorColors.UnlockGreenDark.copy(alpha = 0.65f),
                    disabledContentColor = Color.White.copy(alpha = 0.78f)
                ),
                elevation = ButtonDefaults.buttonElevation(
                    defaultElevation = 8.dp,
                    pressedElevation = 2.dp
                ),
                contentPadding = PaddingValues(horizontal = 32.dp, vertical = 20.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.LockOpen,
                    contentDescription = null,
                    modifier = Modifier.size(26.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = if (onCooldown) "Unlocked (${cooldownRemainingSeconds}s)" else "Unlock Door",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}
