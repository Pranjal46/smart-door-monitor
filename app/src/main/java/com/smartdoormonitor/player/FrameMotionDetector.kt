package com.smartdoormonitor.player

import android.graphics.Bitmap
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import com.smartdoormonitor.data.MotionZoneConfig
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.ceil

data class MotionEvaluation(
    val changedAreaPercent: Float = 0f,
    val isOverThreshold: Boolean = false,
    val dwellTriggered: Boolean = false,
    val dwellProgress: Float = 0f
)

/**
 * Lightweight exposure-compensated ROI frame-difference detector.
 * Samples tiny (64x36) frames from either an active PlayerView or background TextureView,
 * computes luminance changes strictly inside the user's normalized ROI rectangle, and enforces
 * sensitivity, minimum area %, and dwell time before triggering.
 */
class FrameMotionDetector {

    private var handlerThread: HandlerThread? = null
    private var copyHandler: Handler? = null
    private var reusableBitmap: Bitmap? = null
    private var previousLuma: IntArray? = null
    private var pixelBuffer: IntArray = IntArray(SAMPLE_WIDTH * SAMPLE_HEIGHT)
    private var exceededSinceElapsedMs: Long? = null

    @OptIn(UnstableApi::class)
    suspend fun evaluatePlayerView(
        playerView: PlayerView?,
        config: MotionZoneConfig
    ): MotionEvaluation {
        val surface = playerView?.videoSurfaceView ?: return MotionEvaluation()
        val frame = captureTinyFrame(surface) ?: return MotionEvaluation()
        return evaluateBitmap(frame, config)
    }

    suspend fun evaluateTextureView(
        textureView: TextureView?,
        config: MotionZoneConfig
    ): MotionEvaluation {
        val tv = textureView ?: return MotionEvaluation()
        if (!tv.isAvailable || tv.width <= 0 || tv.height <= 0) {
            return MotionEvaluation()
        }
        val frame = runCatching {
            val target = ensureBitmap()
            tv.getBitmap(target)
        }.getOrNull() ?: return MotionEvaluation()
        return evaluateBitmap(frame, config)
    }

    private fun evaluateBitmap(frame: Bitmap, rawConfig: MotionZoneConfig): MotionEvaluation {
        val config = rawConfig.normalized()
        val currentLuma = extractLuma(frame)
        val prev = previousLuma
        previousLuma = currentLuma

        if (prev == null || prev.size != currentLuma.size) {
            exceededSinceElapsedMs = null
            return MotionEvaluation()
        }

        // Convert normalized ROI (0..1) into 64x36 grid bounds.
        val minX = floor(config.left * SAMPLE_WIDTH).toInt().coerceIn(0, SAMPLE_WIDTH - 1)
        val maxX = ceil(config.right * SAMPLE_WIDTH).toInt().coerceIn(minX + 1, SAMPLE_WIDTH)
        val minY = floor(config.top * SAMPLE_HEIGHT).toInt().coerceIn(0, SAMPLE_HEIGHT - 1)
        val maxY = ceil(config.bottom * SAMPLE_HEIGHT).toInt().coerceIn(minY + 1, SAMPLE_HEIGHT)

        var roiPixels = 0
        var sumDelta = 0L
        for (y in minY until maxY) {
            val rowOffset = y * SAMPLE_WIDTH
            for (x in minX until maxX) {
                val idx = rowOffset + x
                sumDelta += (currentLuma[idx] - prev[idx])
                roiPixels++
            }
        }
        if (roiPixels == 0) {
            exceededSinceElapsedMs = null
            return MotionEvaluation()
        }

        // Cancel out uniform lighting flicker / auto-exposure shifts inside the ROI.
        val globalShift = sumDelta.toFloat() / roiPixels.toFloat()

        // Higher sensitivity (1..100) lowers the required per-pixel luma difference threshold.
        // sensitivity=100 -> 8, sensitivity=70 -> ~24.8, sensitivity=50 -> 36, sensitivity=1 -> ~63.4
        val pixelDiffThreshold = 8f + (100 - config.sensitivity) * 0.56f

        var changedPixels = 0
        for (y in minY until maxY) {
            val rowOffset = y * SAMPLE_WIDTH
            for (x in minX until maxX) {
                val idx = rowOffset + x
                val compensatedDiff = abs((currentLuma[idx] - prev[idx]) - globalShift)
                if (compensatedDiff >= pixelDiffThreshold) {
                    changedPixels++
                }
            }
        }

        val changedAreaPercent = (changedPixels * 100f) / roiPixels.toFloat()
        val isOverThreshold = changedAreaPercent >= config.minAreaPercent.toFloat()

        val nowElapsed = SystemClock.elapsedRealtime()
        val dwellMs = (config.dwellTimeSeconds * 1_000f).toLong().coerceAtLeast(0L)

        var dwellTriggered = false
        var dwellProgress = 0f

        if (isOverThreshold) {
            val startedAt = exceededSinceElapsedMs ?: nowElapsed.also {
                exceededSinceElapsedMs = it
            }
            val elapsed = (nowElapsed - startedAt).coerceAtLeast(0L)
            if (dwellMs == 0L || elapsed >= dwellMs) {
                dwellTriggered = true
                dwellProgress = 1f
            } else {
                dwellProgress = (elapsed.toFloat() / dwellMs.toFloat()).coerceIn(0f, 1f)
            }
        } else {
            exceededSinceElapsedMs = null
            dwellProgress = 0f
        }

        return MotionEvaluation(
            changedAreaPercent = changedAreaPercent,
            isOverThreshold = isOverThreshold,
            dwellTriggered = dwellTriggered,
            dwellProgress = dwellProgress
        )
    }

    fun resetBaseline() {
        previousLuma = null
        exceededSinceElapsedMs = null
    }

    fun resetDwellTimer() {
        exceededSinceElapsedMs = null
    }

    fun release() {
        previousLuma = null
        exceededSinceElapsedMs = null
        reusableBitmap = null
        runCatching { handlerThread?.quitSafely() }
        handlerThread = null
        copyHandler = null
    }

    private suspend fun captureTinyFrame(surfaceView: View): Bitmap? {
        if (surfaceView.width <= 0 || surfaceView.height <= 0 || !surfaceView.isShown) {
            return null
        }

        return when (surfaceView) {
            is TextureView -> runCatching {
                val target = ensureBitmap()
                surfaceView.getBitmap(target)
            }.getOrNull()

            is SurfaceView -> {
                if (!surfaceView.holder.surface.isValid) return null
                val handler = ensureHandler()
                val target = ensureBitmap()
                suspendCancellableCoroutine { continuation ->
                    val started = runCatching {
                        PixelCopy.request(
                            surfaceView,
                            target,
                            { result ->
                                if (continuation.isActive) {
                                    continuation.resume(
                                        if (result == PixelCopy.SUCCESS) target else null
                                    )
                                }
                            },
                            handler
                        )
                        true
                    }.getOrDefault(false)

                    if (!started && continuation.isActive) {
                        continuation.resume(null)
                    }
                }
            }

            else -> null
        }
    }

    private fun extractLuma(bitmap: Bitmap): IntArray {
        val count = SAMPLE_WIDTH * SAMPLE_HEIGHT
        bitmap.getPixels(pixelBuffer, 0, SAMPLE_WIDTH, 0, 0, SAMPLE_WIDTH, SAMPLE_HEIGHT)
        val luma = IntArray(count)
        for (i in 0 until count) {
            val argb = pixelBuffer[i]
            val r = (argb shr 16) and 0xFF
            val g = (argb shr 8) and 0xFF
            val b = argb and 0xFF
            luma[i] = (r * 77 + g * 150 + b * 29) shr 8
        }
        return luma
    }

    private fun ensureBitmap(): Bitmap {
        val existing = reusableBitmap
        if (existing != null && !existing.isRecycled) return existing
        return Bitmap.createBitmap(SAMPLE_WIDTH, SAMPLE_HEIGHT, Bitmap.Config.ARGB_8888).also {
            reusableBitmap = it
        }
    }

    private fun ensureHandler(): Handler {
        val existing = copyHandler
        if (existing != null) return existing
        val thread = HandlerThread("FrameMotionCopy").apply { start() }
        handlerThread = thread
        return Handler(thread.looper).also { copyHandler = it }
    }

    companion object {
        private const val SAMPLE_WIDTH = 64
        private const val SAMPLE_HEIGHT = 36
    }
}
