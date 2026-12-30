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
    val dwellProgress: Float = 0f,
    val pixelDiffThreshold: Float = FrameMotionDetector.pixelDiffThresholdFor(70)
)

/**
 * Lightweight exposure-compensated ROI frame-difference detector.
 * Samples tiny (64x36) frames from either an active PlayerView, a TextureView, or an off-screen
 * SurfaceTexture frame grabber, computes luminance changes strictly inside the user's normalized
 * ROI rectangle, and enforces sensitivity, minimum area %, and a leaky dwell accumulator.
 */
class FrameMotionDetector {

    private var handlerThread: HandlerThread? = null
    private var copyHandler: Handler? = null
    private var reusableBitmap: Bitmap? = null
    private var previousLuma: IntArray? = null
    private var pixelBuffer: IntArray = IntArray(SAMPLE_WIDTH * SAMPLE_HEIGHT)
    private var accumulatedDwellMs: Long = 0L
    private var lastEvaluationElapsedMs: Long = 0L
    private var consecutiveQuietFrames: Int = 0

    @OptIn(UnstableApi::class)
    suspend fun evaluatePlayerView(
        playerView: PlayerView?,
        config: MotionZoneConfig
    ): MotionEvaluation {
        val surface = playerView?.videoSurfaceView ?: return MotionEvaluation(
            pixelDiffThreshold = pixelDiffThresholdFor(config.sensitivity)
        )
        val frame = captureTinyFrame(surface) ?: return MotionEvaluation(
            pixelDiffThreshold = pixelDiffThresholdFor(config.sensitivity)
        )
        return evaluateBitmap(frame, config)
    }

    suspend fun evaluateTextureView(
        textureView: TextureView?,
        config: MotionZoneConfig
    ): MotionEvaluation {
        val tv = textureView ?: return MotionEvaluation(
            pixelDiffThreshold = pixelDiffThresholdFor(config.sensitivity)
        )
        if (!tv.isAvailable || tv.width <= 0 || tv.height <= 0) {
            return MotionEvaluation(pixelDiffThreshold = pixelDiffThresholdFor(config.sensitivity))
        }
        val frame = runCatching {
            val target = ensureBitmap()
            tv.getBitmap(target)
        }.getOrNull() ?: return MotionEvaluation(
            pixelDiffThreshold = pixelDiffThresholdFor(config.sensitivity)
        )
        return evaluateBitmap(frame, config)
    }

    fun evaluateLuma(currentLuma: IntArray, rawConfig: MotionZoneConfig): MotionEvaluation {
        val config = rawConfig.normalized()
        val pixelDiffThreshold = pixelDiffThresholdFor(config.sensitivity)
        val prev = previousLuma
        previousLuma = currentLuma

        if (prev == null || prev.size != currentLuma.size || currentLuma.size != SAMPLE_WIDTH * SAMPLE_HEIGHT) {
            resetDwellTimer()
            return MotionEvaluation(pixelDiffThreshold = pixelDiffThreshold)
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
            resetDwellTimer()
            return MotionEvaluation(pixelDiffThreshold = pixelDiffThreshold)
        }

        // Cancel out uniform lighting flicker / auto-exposure shifts inside the ROI.
        val globalShift = sumDelta.toFloat() / roiPixels.toFloat()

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
        val dtMs = if (lastEvaluationElapsedMs == 0L) {
            DEFAULT_FRAME_STEP_MS
        } else {
            (nowElapsed - lastEvaluationElapsedMs).coerceIn(50L, 1_500L)
        }
        lastEvaluationElapsedMs = nowElapsed

        val dwellMs = (config.dwellTimeSeconds * 1_000f).toLong().coerceAtLeast(0L)

        var dwellTriggered = false
        val dwellProgress: Float

        if (isOverThreshold) {
            consecutiveQuietFrames = 0
            accumulatedDwellMs = if (dwellMs == 0L) {
                0L
            } else {
                (accumulatedDwellMs + dtMs).coerceAtMost(dwellMs)
            }
            if (dwellMs == 0L || accumulatedDwellMs >= dwellMs) {
                dwellTriggered = true
                dwellProgress = 1f
            } else {
                dwellProgress = (accumulatedDwellMs.toFloat() / dwellMs.toFloat()).coerceIn(0f, 1f)
            }
        } else {
            consecutiveQuietFrames += 1
            // Leaky dwell accumulator: tolerate 1 quiet frame without wiping progress to 0.
            if (consecutiveQuietFrames >= 2) {
                accumulatedDwellMs = 0L
            }
            dwellProgress = if (dwellMs == 0L) {
                0f
            } else {
                (accumulatedDwellMs.toFloat() / dwellMs.toFloat()).coerceIn(0f, 1f)
            }
        }

        return MotionEvaluation(
            changedAreaPercent = changedAreaPercent,
            isOverThreshold = isOverThreshold,
            dwellTriggered = dwellTriggered,
            dwellProgress = dwellProgress,
            pixelDiffThreshold = pixelDiffThreshold
        )
    }

    private fun evaluateBitmap(frame: Bitmap, rawConfig: MotionZoneConfig): MotionEvaluation {
        return evaluateLuma(extractLuma(frame), rawConfig)
    }

    fun resetBaseline() {
        previousLuma = null
        resetDwellTimer()
    }

    fun resetDwellTimer() {
        accumulatedDwellMs = 0L
        lastEvaluationElapsedMs = 0L
        consecutiveQuietFrames = 0
    }

    fun release() {
        previousLuma = null
        resetDwellTimer()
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
        const val SAMPLE_WIDTH = 64
        const val SAMPLE_HEIGHT = 36
        private const val DEFAULT_FRAME_STEP_MS = 350L

        /**
         * Forgiving per-pixel luminance threshold mapping for compressed H.264 stream2:
         * sensitivity=100 -> 6.0, sensitivity=70 -> 16.0, sensitivity=50 -> 22.7, sensitivity=1 -> 39.0.
         */
        fun pixelDiffThresholdFor(sensitivity: Int): Float =
            6f + (100 - sensitivity.coerceIn(1, 100)) * (10f / 30f)
    }
}
