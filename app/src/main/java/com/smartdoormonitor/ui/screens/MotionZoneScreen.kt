package com.smartdoormonitor.ui.screens

import android.content.res.Configuration
import android.os.SystemClock
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.smartdoormonitor.data.AppSettings
import com.smartdoormonitor.data.MotionZoneConfig
import com.smartdoormonitor.player.FrameMotionDetector
import com.smartdoormonitor.player.MotionEvaluation
import com.smartdoormonitor.player.StreamPlaybackState
import com.smartdoormonitor.ui.components.StatusBadge
import com.smartdoormonitor.ui.theme.MonitorColors
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.roundToInt

private enum class DragTarget {
    NONE, TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT, MOVE_BOX
}

@OptIn(UnstableApi::class)
@Composable
fun MotionZoneScreen(
    exoPlayer: ExoPlayer,
    streamState: StreamPlaybackState,
    hasRenderedFirstFrame: Boolean,
    videoAspectRatio: Float,
    subStreamUrl: String,
    initialConfig: MotionZoneConfig,
    onSaveConfig: (MotionZoneConfig) -> Unit,
    onRetryStream: () -> Unit,
    onBack: () -> Unit
) {
    var zoneConfig by remember { mutableStateOf(initialConfig.normalized()) }
    var evaluation by remember {
        mutableStateOf(
            MotionEvaluation(
                pixelDiffThreshold = FrameMotionDetector.pixelDiffThresholdFor(initialConfig.sensitivity)
            )
        )
    }
    var sampledFps by remember { mutableFloatStateOf(0f) }
    var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }
    var isDragging by remember { mutableStateOf(false) }

    val motionDetector = remember { FrameMotionDetector() }
    val latestConfig by rememberUpdatedState(zoneConfig)
    val latestSave by rememberUpdatedState(onSaveConfig)

    DisposableEffect(Unit) {
        onDispose { motionDetector.release() }
    }

    // Live ~3 fps ROI calibration sampling while preview is visible.
    LaunchedEffect(hasRenderedFirstFrame, streamState is StreamPlaybackState.Live) {
        motionDetector.resetBaseline()
        if (!hasRenderedFirstFrame || streamState !is StreamPlaybackState.Live) {
            evaluation = MotionEvaluation(
                pixelDiffThreshold = FrameMotionDetector.pixelDiffThresholdFor(latestConfig.sensitivity)
            )
            sampledFps = 0f
            return@LaunchedEffect
        }
        var lastTickMs = 0L
        while (true) {
            val tickStartMs = SystemClock.elapsedRealtime()
            evaluation = motionDetector.evaluatePlayerView(playerViewRef, latestConfig)
            if (lastTickMs > 0L) {
                val dt = (tickStartMs - lastTickMs).coerceAtLeast(1L)
                val instantFps = 1_000f / dt.toFloat()
                sampledFps = if (sampledFps == 0f) {
                    instantFps
                } else {
                    sampledFps * 0.65f + instantFps * 0.35f
                }
            }
            lastTickMs = tickStartMs
            delay(330L)
        }
    }

    val safeAspectRatio = videoAspectRatio.coerceIn(0.6f, 2.4f)
    val boxColor = if (evaluation.isOverThreshold) MonitorColors.AlertRed else MonitorColors.AccentBlue
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE ||
        configuration.screenWidthDp >= configuration.screenHeightDp

    val displayUrl = remember(subStreamUrl) {
        subStreamUrl.replace(
            Regex("^(rtsp://)[^/]+@", RegexOption.IGNORE_CASE),
            "$1•••@"
        )
    }

    val streamLabel = when (streamState) {
        is StreamPlaybackState.Live -> "Live"
        is StreamPlaybackState.Reconnecting -> "Retry #${streamState.attempt}"
        is StreamPlaybackState.Error -> "Error"
        else -> "Connecting"
    }

    val resetZoneAction: () -> Unit = {
        val reset = MotionZoneConfig(
            left = AppSettings.DEFAULT_ZONE_LEFT,
            top = AppSettings.DEFAULT_ZONE_TOP,
            right = AppSettings.DEFAULT_ZONE_RIGHT,
            bottom = AppSettings.DEFAULT_ZONE_BOTTOM,
            sensitivity = zoneConfig.sensitivity,
            minAreaPercent = zoneConfig.minAreaPercent,
            dwellTimeSeconds = zoneConfig.dwellTimeSeconds
        ).normalized()
        zoneConfig = reset
        motionDetector.resetBaseline()
        onSaveConfig(reset)
    }

    val saveAndBackAction: () -> Unit = {
        onSaveConfig(zoneConfig.normalized())
        onBack()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MonitorColors.SurfaceDark)
    ) {
        // Compact header bar (keeps Reset Zone & Save always accessible without scrolling)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MonitorColors.PureBlack.copy(alpha = 0.85f))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.weight(1f)
            ) {
                IconButton(
                    onClick = saveAndBackAction,
                    modifier = Modifier.size(38.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back to Settings",
                        tint = MonitorColors.TextPrimary
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Motion Zone & Sensitivity",
                        color = MonitorColors.TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = displayUrl.ifBlank { "No sub-stream URL configured" },
                        color = MonitorColors.TextMuted,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = resetZoneAction,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Icon(Icons.Rounded.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Reset Zone", fontSize = 12.sp)
                }

                Button(
                    onClick = saveAndBackAction,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MonitorColors.UnlockGreen,
                        contentColor = Color(0xFF032318)
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    modifier = Modifier.height(34.dp)
                ) {
                    Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Save", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        val videoPanel: @Composable (Modifier) -> Unit = { panelModifier ->
            Box(
                modifier = panelModifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(MonitorColors.PureBlack)
                    .border(1.dp, MonitorColors.BorderSubtle, RoundedCornerShape(12.dp))
                    .padding(10.dp),
                contentAlignment = Alignment.Center
            ) {
                BoxWithConstraints(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    val containerRatio = if (maxHeight.value > 0f) {
                        maxWidth.value / maxHeight.value
                    } else {
                        safeAspectRatio
                    }
                    // Strictly match the rendered video frame bounds so ROI coordinates map 1:1
                    // to the sampled frames with zero letterbox drift or cropping.
                    val frameModifier = if (containerRatio > safeAspectRatio) {
                        Modifier
                            .fillMaxHeight()
                            .aspectRatio(safeAspectRatio, matchHeightConstraintsFirst = true)
                    } else {
                        Modifier
                            .fillMaxWidth()
                            .aspectRatio(safeAspectRatio, matchHeightConstraintsFirst = false)
                    }

                    Box(modifier = frameModifier) {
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
                                if (view.player !== exoPlayer) view.player = exoPlayer
                                if (playerViewRef !== view) playerViewRef = view
                            },
                            onRelease = { view ->
                                if (playerViewRef === view) playerViewRef = null
                            }
                        )

                        // Interactive draggable / resizable ROI overlay strictly over video pixels
                        Canvas(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(Unit) {
                                    var activeTarget = DragTarget.NONE
                                    detectDragGestures(
                                        onDragStart = { startOffset ->
                                            isDragging = true
                                            val cfg = latestConfig
                                            val w = size.width.toFloat().coerceAtLeast(1f)
                                            val h = size.height.toFloat().coerceAtLeast(1f)
                                            val l = cfg.left * w
                                            val t = cfg.top * h
                                            val r = cfg.right * w
                                            val b = cfg.bottom * h
                                            val handleRadiusPx = 38.dp.toPx()

                                            activeTarget = when {
                                                hypot(startOffset.x - l, startOffset.y - t) <= handleRadiusPx ->
                                                    DragTarget.TOP_LEFT
                                                hypot(startOffset.x - r, startOffset.y - t) <= handleRadiusPx ->
                                                    DragTarget.TOP_RIGHT
                                                hypot(startOffset.x - l, startOffset.y - b) <= handleRadiusPx ->
                                                    DragTarget.BOTTOM_LEFT
                                                hypot(startOffset.x - r, startOffset.y - b) <= handleRadiusPx ->
                                                    DragTarget.BOTTOM_RIGHT
                                                startOffset.x in l..r && startOffset.y in t..b ->
                                                    DragTarget.MOVE_BOX
                                                else -> DragTarget.NONE
                                            }
                                        },
                                        onDragEnd = {
                                            isDragging = false
                                            activeTarget = DragTarget.NONE
                                            latestSave(latestConfig.normalized())
                                            motionDetector.resetBaseline()
                                        },
                                        onDragCancel = {
                                            isDragging = false
                                            activeTarget = DragTarget.NONE
                                        },
                                        onDrag = { change, dragAmount ->
                                            if (activeTarget == DragTarget.NONE) return@detectDragGestures
                                            change.consume()
                                            val w = size.width.toFloat().coerceAtLeast(1f)
                                            val h = size.height.toFloat().coerceAtLeast(1f)
                                            val dx = dragAmount.x / w
                                            val dy = dragAmount.y / h
                                            val cur = zoneConfig
                                            val minSpan = 0.10f

                                            zoneConfig = when (activeTarget) {
                                                DragTarget.TOP_LEFT -> cur.copy(
                                                    left = (cur.left + dx).coerceIn(0f, cur.right - minSpan),
                                                    top = (cur.top + dy).coerceIn(0f, cur.bottom - minSpan)
                                                )
                                                DragTarget.TOP_RIGHT -> cur.copy(
                                                    right = (cur.right + dx).coerceIn(cur.left + minSpan, 1f),
                                                    top = (cur.top + dy).coerceIn(0f, cur.bottom - minSpan)
                                                )
                                                DragTarget.BOTTOM_LEFT -> cur.copy(
                                                    left = (cur.left + dx).coerceIn(0f, cur.right - minSpan),
                                                    bottom = (cur.bottom + dy).coerceIn(cur.top + minSpan, 1f)
                                                )
                                                DragTarget.BOTTOM_RIGHT -> cur.copy(
                                                    right = (cur.right + dx).coerceIn(cur.left + minSpan, 1f),
                                                    bottom = (cur.bottom + dy).coerceIn(cur.top + minSpan, 1f)
                                                )
                                                DragTarget.MOVE_BOX -> {
                                                    val boxW = cur.right - cur.left
                                                    val boxH = cur.bottom - cur.top
                                                    val newLeft = (cur.left + dx).coerceIn(0f, 1f - boxW)
                                                    val newTop = (cur.top + dy).coerceIn(0f, 1f - boxH)
                                                    cur.copy(
                                                        left = newLeft,
                                                        top = newTop,
                                                        right = newLeft + boxW,
                                                        bottom = newTop + boxH
                                                    )
                                                }
                                                DragTarget.NONE -> cur
                                            }
                                        }
                                    )
                                }
                        ) {
                            val l = zoneConfig.left * size.width
                            val t = zoneConfig.top * size.height
                            val r = zoneConfig.right * size.width
                            val b = zoneConfig.bottom * size.height
                            val maskColor = Color.Black.copy(alpha = 0.56f)

                            // Dim excluded regions outside the ROI (top, bottom, left, right strips)
                            drawRect(maskColor, Offset.Zero, Size(size.width, t))
                            drawRect(maskColor, Offset(0f, b), Size(size.width, size.height - b))
                            drawRect(maskColor, Offset(0f, t), Size(l, b - t))
                            drawRect(maskColor, Offset(r, t), Size(size.width - r, b - t))

                            // Subtle tint when motion exceeds threshold
                            if (evaluation.isOverThreshold) {
                                drawRect(
                                    color = MonitorColors.AlertRed.copy(alpha = 0.16f),
                                    topLeft = Offset(l, t),
                                    size = Size(r - l, b - t)
                                )
                            }

                            // Rule-of-thirds guide while dragging
                            if (isDragging) {
                                val gridColor = Color.White.copy(alpha = 0.24f)
                                val thirdW = (r - l) / 3f
                                val thirdH = (b - t) / 3f
                                drawLine(gridColor, Offset(l + thirdW, t), Offset(l + thirdW, b), 1.dp.toPx())
                                drawLine(gridColor, Offset(l + 2f * thirdW, t), Offset(l + 2f * thirdW, b), 1.dp.toPx())
                                drawLine(gridColor, Offset(l, t + thirdH), Offset(r, t + thirdH), 1.dp.toPx())
                                drawLine(gridColor, Offset(l, t + 2f * thirdH), Offset(r, t + 2f * thirdH), 1.dp.toPx())
                            }

                            // ROI border
                            drawRect(
                                color = boxColor,
                                topLeft = Offset(l, t),
                                size = Size(r - l, b - t),
                                style = Stroke(width = 2.5.dp.toPx())
                            )

                            // Draggable corner handles
                            val handleRadius = 8.dp.toPx()
                            listOf(
                                Offset(l, t),
                                Offset(r, t),
                                Offset(l, b),
                                Offset(r, b)
                            ).forEach { corner ->
                                drawCircle(
                                    color = Color.Black.copy(alpha = 0.6f),
                                    radius = handleRadius + 2.dp.toPx(),
                                    center = corner
                                )
                                drawCircle(color = boxColor, radius = handleRadius, center = corner)
                                drawCircle(color = Color.White, radius = handleRadius * 0.42f, center = corner)
                            }
                        }

                        // Compact overlay status badges inside video corner
                        val zoneAreaPct = ((zoneConfig.right - zoneConfig.left) *
                            (zoneConfig.bottom - zoneConfig.top) * 100f).roundToInt()
                        Row(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            when (streamState) {
                                is StreamPlaybackState.Live -> StatusBadge(
                                    label = "LIVE FIT",
                                    dotColor = MonitorColors.UnlockGreen,
                                    pulse = true
                                )
                                is StreamPlaybackState.Reconnecting -> StatusBadge(
                                    label = "Retry #${streamState.attempt}",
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
                            StatusBadge(
                                label = "Zone $zoneAreaPct%",
                                dotColor = boxColor
                            )
                        }

                        if (!hasRenderedFirstFrame || streamState is StreamPlaybackState.Error) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color.Black.copy(alpha = 0.78f))
                                    .padding(horizontal = 16.dp, vertical = 10.dp)
                            ) {
                                if (streamState is StreamPlaybackState.Error) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text(
                                            text = streamState.message,
                                            color = MonitorColors.TextPrimary,
                                            fontSize = 12.sp
                                        )
                                        TextButton(onClick = onRetryStream) {
                                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Retry", fontSize = 12.sp)
                                        }
                                    }
                                } else {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp,
                                            color = MonitorColors.AccentBlue
                                        )
                                        Text(
                                            text = "Loading camera preview…",
                                            color = MonitorColors.TextPrimary,
                                            fontSize = 12.sp
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        val controlsPanel: @Composable (Modifier) -> Unit = { panelModifier ->
            Column(
                modifier = panelModifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(MonitorColors.SurfaceCard)
                    .border(1.dp, MonitorColors.BorderSubtle, RoundedCornerShape(12.dp))
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Live diagnostics badge
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(MonitorColors.SurfaceElevated)
                        .border(
                            width = 1.dp,
                            color = when {
                                evaluation.dwellTriggered -> MonitorColors.AlertRed
                                evaluation.isOverThreshold -> MonitorColors.WarningAmber
                                streamState is StreamPlaybackState.Live -> MonitorColors.UnlockGreen.copy(alpha = 0.45f)
                                else -> MonitorColors.BorderSubtle
                            },
                            shape = RoundedCornerShape(8.dp)
                        )
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = String.format(
                                Locale.US,
                                "Stream: %s | FPS: %.1f | Zone Diff: %.0f%% / Threshold: %d%%",
                                streamLabel,
                                sampledFps,
                                evaluation.changedAreaPercent,
                                zoneConfig.minAreaPercent
                            ),
                            color = if (evaluation.isOverThreshold) MonitorColors.AlertRed else MonitorColors.TextPrimary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            lineHeight = 13.sp
                        )
                        Text(
                            text = String.format(
                                Locale.US,
                                "Luma Δ ≥ %.1f · %s",
                                evaluation.pixelDiffThreshold,
                                when {
                                    evaluation.dwellTriggered -> "TRIGGERED!"
                                    evaluation.isOverThreshold -> "Dwell ${(evaluation.dwellProgress * 100).roundToInt()}%"
                                    evaluation.dwellProgress > 0f -> "Hold ${(evaluation.dwellProgress * 100).roundToInt()}%"
                                    else -> "Calm"
                                }
                            ),
                            color = MonitorColors.TextMuted,
                            fontSize = 10.sp
                        )
                    }
                }

                // Real-time Motion Level Bar + Threshold Marker
                val scaleMax = 60f
                val fillFraction = (evaluation.changedAreaPercent / scaleMax).coerceIn(0f, 1f)
                val markerFraction = (zoneConfig.minAreaPercent / scaleMax).coerceIn(0f, 1f)

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Live Motion Level",
                            color = MonitorColors.TextSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = String.format(Locale.US, "%.1f%%", evaluation.changedAreaPercent),
                            color = if (evaluation.isOverThreshold) MonitorColors.AlertRed else MonitorColors.UnlockGreen,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(14.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .background(MonitorColors.SurfaceElevated)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(fillFraction)
                                .clip(RoundedCornerShape(7.dp))
                                .background(
                                    if (evaluation.isOverThreshold) {
                                        MonitorColors.AlertRed
                                    } else {
                                        MonitorColors.UnlockGreen
                                    }
                                )
                        )
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val markerX = size.width * markerFraction
                            drawLine(
                                color = Color.White,
                                start = Offset(markerX, 0f),
                                end = Offset(markerX, size.height),
                                strokeWidth = 2.5.dp.toPx()
                            )
                        }
                    }
                }

                // Compact sliders
                CompactZoneSlider(
                    label = "Sensitivity",
                    valueText = "${zoneConfig.sensitivity} (Δ≥${String.format(Locale.US, "%.0f", FrameMotionDetector.pixelDiffThresholdFor(zoneConfig.sensitivity))})",
                    value = zoneConfig.sensitivity.toFloat(),
                    valueRange = 1f..100f,
                    steps = 98,
                    onValueChange = { v ->
                        zoneConfig = zoneConfig.copy(sensitivity = v.roundToInt().coerceIn(1, 100))
                    },
                    onValueChangeFinished = { onSaveConfig(zoneConfig.normalized()) }
                )

                CompactZoneSlider(
                    label = "Min Area %",
                    valueText = "${zoneConfig.minAreaPercent}%",
                    value = zoneConfig.minAreaPercent.toFloat(),
                    valueRange = 5f..50f,
                    steps = 44,
                    onValueChange = { v ->
                        zoneConfig = zoneConfig.copy(minAreaPercent = v.roundToInt().coerceIn(5, 50))
                    },
                    onValueChangeFinished = { onSaveConfig(zoneConfig.normalized()) }
                )

                CompactZoneSlider(
                    label = "Dwell Time",
                    valueText = String.format(Locale.US, "%.1fs", zoneConfig.dwellTimeSeconds),
                    value = zoneConfig.dwellTimeSeconds,
                    valueRange = 0f..3f,
                    steps = 5,
                    onValueChange = { v ->
                        val snapped = ((v * 2f).roundToInt() / 2f).coerceIn(0f, 3f)
                        zoneConfig = zoneConfig.copy(dwellTimeSeconds = snapped)
                    },
                    onValueChangeFinished = { onSaveConfig(zoneConfig.normalized()) }
                )

                Text(
                    text = "Drag corners to resize or inside box to cover your doormat.",
                    color = MonitorColors.TextMuted,
                    fontSize = 10.sp,
                    lineHeight = 13.sp
                )
            }
        }

        if (isLandscape) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                videoPanel(
                    Modifier
                        .weight(0.65f)
                        .fillMaxHeight()
                )
                controlsPanel(
                    Modifier
                        .weight(0.35f)
                        .fillMaxHeight()
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                videoPanel(
                    Modifier
                        .fillMaxWidth()
                        .weight(0.45f)
                )
                controlsPanel(
                    Modifier
                        .fillMaxWidth()
                        .weight(0.55f)
                )
            }
        }
    }
}

@Composable
private fun CompactZoneSlider(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                color = MonitorColors.TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = valueText,
                color = MonitorColors.AccentBlue,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = valueRange,
            steps = steps,
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
        )
    }
}
