package com.smartdoormonitor.ui.screens

import android.os.Build
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.smartdoormonitor.data.AppSettings
import com.smartdoormonitor.data.PermissionStatus
import com.smartdoormonitor.data.PhotoFitMode
import com.smartdoormonitor.data.ShuffleBag
import com.smartdoormonitor.data.SlideshowFolderInfo
import com.smartdoormonitor.ui.components.StatusBadge
import com.smartdoormonitor.ui.theme.MonitorColors
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

@Composable
fun IdleScreen(
    settings: AppSettings,
    folderInfo: SlideshowFolderInfo,
    permissions: PermissionStatus,
    isNightBlackout: Boolean,
    onWakeFromBlackout: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenLivePreview: () -> Unit
) {
    if (isNightBlackout) {
        val interactionSource = remember { MutableInteractionSource() }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MonitorColors.PureBlack)
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onWakeFromBlackout
                )
        )
        return
    }

    val context = LocalContext.current
    var currentTimeMs by remember { mutableStateOf(System.currentTimeMillis()) }

    val shuffleBag = remember(folderInfo.photoUris, settings.shuffleSlideshow) {
        if (settings.shuffleSlideshow && folderInfo.photoUris.isNotEmpty()) {
            ShuffleBag(folderInfo.photoUris, Random(System.currentTimeMillis()))
        } else {
            null
        }
    }
    var sequentialIndex by remember(folderInfo.photoUris, settings.shuffleSlideshow) {
        mutableIntStateOf(0)
    }
    var activePhotoUri by remember(folderInfo.photoUris, settings.shuffleSlideshow) {
        mutableStateOf(
            if (settings.shuffleSlideshow) {
                shuffleBag?.next()
            } else {
                folderInfo.photoUris.firstOrNull()
            }
        )
    }

    // Update ambient clock every second
    LaunchedEffect(Unit) {
        while (true) {
            currentTimeMs = System.currentTimeMillis()
            val msIntoSecond = currentTimeMs % 1000L
            delay(1000L - msIntoSecond + 10L)
        }
    }

    // Advance slideshow photo on configured interval (Fisher-Yates bag when shuffle is ON)
    LaunchedEffect(folderInfo.photoUris, settings.shuffleSlideshow, settings.slideshowIntervalSeconds) {
        if (folderInfo.photoUris.size <= 1) return@LaunchedEffect
        val intervalMs = settings.slideshowIntervalSeconds.coerceIn(5, 300) * 1_000L
        while (true) {
            delay(intervalMs)
            activePhotoUri = if (settings.shuffleSlideshow) {
                shuffleBag?.next()
            } else {
                sequentialIndex = (sequentialIndex + 1) % folderInfo.photoUris.size
                folderInfo.photoUris[sequentialIndex]
            }
        }
    }

    // Subtle periodic clock shift to reduce OLED burn-in on the OnePlus 9
    val minuteSlot = (currentTimeMs / 60_000L).toFloat()
    val clockShiftX = (sin(minuteSlot * 0.45f) * 14f).roundToInt()
    val clockShiftY = (cos(minuteSlot * 0.35f) * 8f).roundToInt()

    val timeFormat = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val dateFormat = remember { SimpleDateFormat("EEEE, d MMM", Locale.getDefault()) }
    val dateObj = remember(currentTimeMs / 60_000L) { Date(currentTimeMs) }

    val kenBurns = rememberInfiniteTransition(label = "kenBurns")
    val bgPhotoScale by kenBurns.animateFloat(
        initialValue = 1.04f,
        targetValue = 1.12f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 28_000, easing = LinearEasing)
        ),
        label = "bgPhotoScale"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MonitorColors.PureBlack)
    ) {
        val hasPhotos = activePhotoUri != null
        if (hasPhotos) {
            val activeUri = activePhotoUri!!
            Crossfade(
                targetState = activeUri,
                animationSpec = tween(durationMillis = 1_400),
                label = "photoCrossfade"
            ) { uri ->
                val imageRequest = remember(uri) {
                    ImageRequest.Builder(context)
                        .data(uri)
                        .crossfade(true)
                        .build()
                }

                if (settings.photoFitMode == PhotoFitMode.FIT_WITH_BLUR) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        // Background layer: cropped & heavily blurred to fill letterbox area with ambient color
                        val blurModifier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            Modifier.blur(24.dp)
                        } else {
                            Modifier
                        }
                        AsyncImage(
                            model = imageRequest,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    scaleX = bgPhotoScale
                                    scaleY = bgPhotoScale
                                }
                                .then(blurModifier)
                        )

                        // Dark translucent scrim keeps blurred backdrop subtle on all API levels
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.50f))
                        )

                        // Foreground layer: completely uncropped centered photo so faces/heads are never clipped
                        AsyncImage(
                            model = imageRequest,
                            contentDescription = "Slideshow photo",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .align(Alignment.Center)
                        )
                    }
                } else {
                    // Classic Fill Screen mode
                    AsyncImage(
                        model = imageRequest,
                        contentDescription = "Slideshow photo",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = bgPhotoScale - 0.04f
                                scaleY = bgPhotoScale - 0.04f
                            }
                    )
                }
            }

            // Top soft scrim for settings icons
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(100.dp)
                    .align(Alignment.TopCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Black.copy(alpha = 0.42f),
                                Color.Transparent
                            )
                        )
                    )
            )

            // Bottom dark gradient scrim behind clock/date (left) and status badge (right)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(210.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.46f),
                                Color.Black.copy(alpha = 0.78f)
                            )
                        )
                    )
            )
        } else {
            // Minimal dark ambient gradient when no photos are configured
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                Color(0xFF0E1722),
                                MonitorColors.PureBlack
                            )
                        )
                    )
            )
        }

        // Ambient clock & date overlay (bottom-left over photos, centered when no photos)
        Column(
            modifier = Modifier
                .align(if (hasPhotos) Alignment.BottomStart else Alignment.Center)
                .padding(horizontal = 36.dp, vertical = 32.dp)
                .offset { IntOffset(clockShiftX, clockShiftY) },
            horizontalAlignment = if (hasPhotos) Alignment.Start else Alignment.CenterHorizontally
        ) {
            Text(
                text = timeFormat.format(dateObj),
                style = TextStyle(
                    fontSize = if (hasPhotos) 76.sp else 104.sp,
                    fontWeight = FontWeight.ExtraLight,
                    letterSpacing = (-2.5).sp,
                    color = Color.White.copy(alpha = 0.94f),
                    shadow = Shadow(
                        color = Color.Black.copy(alpha = 0.85f),
                        blurRadius = 22f
                    )
                )
            )
            Text(
                text = dateFormat.format(dateObj),
                style = TextStyle(
                    fontSize = if (hasPhotos) 20.sp else 24.sp,
                    fontWeight = FontWeight.Normal,
                    letterSpacing = 0.5.sp,
                    color = Color.White.copy(alpha = 0.82f),
                    shadow = Shadow(
                        color = Color.Black.copy(alpha = 0.85f),
                        blurRadius = 16f
                    )
                )
            )
            if (!hasPhotos) {
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = folderInfo.errorMessage
                        ?: "Pick photos from Google Photos or select a local folder in Settings",
                    color = MonitorColors.TextMuted.copy(alpha = 0.85f),
                    fontSize = 13.sp
                )
            }
        }

        // Top-right semi-transparent controls (subtle live preview + Settings gear)
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(18.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (!permissions.notificationListenerGranted) {
                StatusBadge(
                    label = "Notification access off",
                    dotColor = MonitorColors.WarningAmber,
                    pulse = true
                )
            }

            IconButton(
                onClick = onOpenLivePreview,
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.34f))
            ) {
                Icon(
                    imageVector = Icons.Rounded.Videocam,
                    contentDescription = "Preview live camera",
                    tint = Color.White.copy(alpha = 0.65f),
                    modifier = Modifier.size(21.dp)
                )
            }

            IconButton(
                onClick = onOpenSettings,
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.34f))
            ) {
                Icon(
                    imageVector = Icons.Rounded.Settings,
                    contentDescription = "Open settings",
                    tint = Color.White.copy(alpha = 0.72f),
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        // Bottom-right armed status badge with subtle dark pill backing for readability on bright photos
        if (permissions.notificationListenerGranted) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(horizontal = 24.dp, vertical = 22.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.42f))
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            ) {
                Text(
                    text = "● Monitoring",
                    style = TextStyle(
                        color = MonitorColors.UnlockGreen.copy(alpha = 0.88f),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        shadow = Shadow(
                            color = Color.Black.copy(alpha = 0.8f),
                            blurRadius = 8f
                        )
                    )
                )
            }
        }
    }
}
