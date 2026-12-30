package com.smartdoormonitor.ui.screens

import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.text.font.FontWeight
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
    var evaluation by remember { mutableStateOf(MotionEvaluation()) }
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
            evaluation = MotionEvaluation()
            return@LaunchedEffect
        }
        while (true) {
            evaluation = motionDetector.evaluatePlayerView(playerViewRef, latestConfig)
            delay(330L)
        }
    }

    val safeAspectRatio = videoAspectRatio.coerceIn(0.6f, 2.4f)
    val boxColor = if (evaluation.isOverThreshold) MonitorColors.AlertRed else MonitorColors.AccentBlue

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MonitorColors.SurfaceDark)
    ) {
        // Header bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MonitorColors.PureBlack.copy(alpha = 0.78f))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f)
            ) {
                IconButton(onClick = {
                    onSaveConfig(zoneConfig.normalized())
                    onBack()
                }) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back to Settings",
                        tint = MonitorColors.TextPrimary
                    )
                }
                Column {
                    Text(
                        text = "Motion Zone & Sensitivity",
                        color = MonitorColors.TextPrimary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    val displayUrl = remember(subStreamUrl) {
                        subStreamUrl.replace(
                            Regex("^(rtsp://)[^/]+@", RegexOption.IGNORE_CASE),
                            "$1•••@"
                        )
                    }
                    Text(
                        text = displayUrl.ifBlank { "No sub-stream URL configured" },
                        color = MonitorColors.TextMuted,
                        fontSize = 11.sp,
                        maxLines = 1
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(
                    onClick = {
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
                ) {
                    Icon(Icons.Rounded.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Reset Zone")
                }

                Button(
                    onClick = {
                        onSaveConfig(zoneConfig.normalized())
                        onBack()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MonitorColors.UnlockGreen,
                        contentColor = Color(0xFF032318)
                    ),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Save", fontWeight = FontWeight.Bold)
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Video preview locked to exact camera aspect ratio so ROI aligns 1:1 with video pixels
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(MonitorColors.PureBlack)
                    .border(1.dp, MonitorColors.BorderSubtle, RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(safeAspectRatio)
                ) {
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
                        }
                    )

                    // Interactive draggable / resizable ROI overlay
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
                                        val minSpan = 0.12f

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

                        // Subtle rule-of-thirds grid while dragging
                        if (isDragging) {
                            val gridColor = Color.White.copy(alpha = 0.22f)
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
                        val handleRadius = 9.dp.toPx()
                        listOf(
                            Offset(l, t),
                            Offset(r, t),
                            Offset(l, b),
                            Offset(r, b)
                        ).forEach { corner ->
                            drawCircle(color = Color.Black.copy(alpha = 0.6f), radius = handleRadius + 2.dp.toPx(), center = corner)
                            drawCircle(color = boxColor, radius = handleRadius, center = corner)
                            drawCircle(color = Color.White, radius = handleRadius * 0.42f, center = corner)
                        }
                    }

                    // Stream status badge top-left
                    val zoneAreaPct = ((zoneConfig.right - zoneConfig.left) * (zoneConfig.bottom - zoneConfig.top) * 100f).roundToInt()
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        when (streamState) {
                            is StreamPlaybackState.Live -> StatusBadge(
                                label = "SUB-STREAM LIVE",
                                dotColor = MonitorColors.UnlockGreen,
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
                        StatusBadge(
                            label = "Zone: $zoneAreaPct%",
                            dotColor = boxColor
                        )
                    }

                    if (!hasRenderedFirstFrame || streamState is StreamPlaybackState.Error) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.Black.copy(alpha = 0.72f))
                                .padding(horizontal = 20.dp, vertical = 14.dp)
                        ) {
                            if (streamState is StreamPlaybackState.Error) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        text = streamState.message,
                                        color = MonitorColors.TextPrimary,
                                        fontSize = 13.sp
                                    )
                                    TextButton(onClick = onRetryStream) {
                                        Icon(Icons.Rounded.Refresh, contentDescription = null)
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Retry")
                                    }
                                }
                            } else {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(20.dp),
                                        strokeWidth = 2.5.dp,
                                        color = MonitorColors.AccentBlue
                                    )
                                    Text(
                                        text = "Loading camera preview…",
                                        color = MonitorColors.TextPrimary,
                                        fontSize = 13.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Text(
                text = "Drag the corner handles to resize or drag inside the box to move it over your doorway/doormat.",
                color = MonitorColors.TextMuted,
                fontSize = 12.sp
            )

            // Real-time Motion Level Bar + Threshold Marker
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(MonitorColors.SurfaceCard)
                    .border(1.dp, MonitorColors.BorderSubtle, RoundedCornerShape(14.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = String.format(
                            Locale.US,
                            "Motion Level: %.1f%%  (Min: %d%%)",
                            evaluation.changedAreaPercent,
                            zoneConfig.minAreaPercent
                        ),
                        color = if (evaluation.isOverThreshold) MonitorColors.AlertRed else MonitorColors.TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )

                    val statusText = when {
                        evaluation.dwellTriggered -> "TRIGGERED!"
                        evaluation.isOverThreshold -> "Dwell ${(evaluation.dwellProgress * 100).roundToInt()}%"
                        else -> "Calm"
                    }
                    StatusBadge(
                        label = statusText,
                        dotColor = when {
                            evaluation.dwellTriggered -> MonitorColors.AlertRed
                            evaluation.isOverThreshold -> MonitorColors.WarningAmber
                            else -> MonitorColors.UnlockGreen
                        },
                        pulse = evaluation.isOverThreshold
                    )
                }

                // Scale bar 0%..60% so 5%..50% minArea threshold markers are clearly visible
                val scaleMax = 60f
                val fillFraction = (evaluation.changedAreaPercent / scaleMax).coerceIn(0f, 1f)
                val markerFraction = (zoneConfig.minAreaPercent / scaleMax).coerceIn(0f, 1f)

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(18.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(MonitorColors.SurfaceElevated)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(fillFraction)
                            .clip(RoundedCornerShape(9.dp))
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
                            strokeWidth = 3.dp.toPx()
                        )
                    }
                }

                // Sensitivity slider (1..100, default 70)
                ZoneSlider(
                    label = "Sensitivity",
                    valueText = "${zoneConfig.sensitivity}",
                    subtitle = "Higher detects subtler pixel changes inside the zone",
                    value = zoneConfig.sensitivity.toFloat(),
                    valueRange = 1f..100f,
                    steps = 98,
                    onValueChange = { v ->
                        val next = zoneConfig.copy(sensitivity = v.roundToInt().coerceIn(1, 100))
                        zoneConfig = next
                    },
                    onValueChangeFinished = { onSaveConfig(zoneConfig.normalized()) }
                )

                // Min Area % slider (5..50%, default 15%)
                ZoneSlider(
                    label = "Min Area %",
                    valueText = "${zoneConfig.minAreaPercent}%",
                    subtitle = "Minimum percentage of the zone that must move",
                    value = zoneConfig.minAreaPercent.toFloat(),
                    valueRange = 5f..50f,
                    steps = 44,
                    onValueChange = { v ->
                        val next = zoneConfig.copy(minAreaPercent = v.roundToInt().coerceIn(5, 50))
                        zoneConfig = next
                    },
                    onValueChangeFinished = { onSaveConfig(zoneConfig.normalized()) }
                )

                // Dwell Time slider (0.0..3.0s in 0.5s steps, default 1.0s)
                ZoneSlider(
                    label = "Dwell Time",
                    valueText = String.format(Locale.US, "%.1fs", zoneConfig.dwellTimeSeconds),
                    subtitle = "How long motion must persist before waking the monitor",
                    value = zoneConfig.dwellTimeSeconds,
                    valueRange = 0f..3f,
                    steps = 5,
                    onValueChange = { v ->
                        val snapped = ((v * 2f).roundToInt() / 2f).coerceIn(0f, 3f)
                        val next = zoneConfig.copy(dwellTimeSeconds = snapped)
                        zoneConfig = next
                    },
                    onValueChangeFinished = { onSaveConfig(zoneConfig.normalized()) }
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun ZoneSlider(
    label: String,
    valueText: String,
    subtitle: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                color = MonitorColors.TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = valueText,
                color = MonitorColors.AccentBlue,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        Text(
            text = subtitle,
            color = MonitorColors.TextMuted,
            fontSize = 11.sp
        )
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = valueRange,
            steps = steps
        )
    }
}
