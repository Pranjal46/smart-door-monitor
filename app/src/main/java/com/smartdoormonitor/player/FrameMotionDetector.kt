package com.smartdoormonitor.player

import android.graphics.Bitmap
import android.os.Handler
import android.os.HandlerThread
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.abs

/**
 * Lightweight exposure-compensated frame-difference detector that samples tiny (64x36) frames
 * directly from ExoPlayer's active video surface without opening a second RTSP stream.
 */
class FrameMotionDetector {

    private var handlerThread: HandlerThread? = null
    private var copyHandler: Handler? = null
    private var reusableBitmap: Bitmap? = null
    private var previousLuma: IntArray? = null
    private var pixelBuffer: IntArray = IntArray(SAMPLE_WIDTH * SAMPLE_HEIGHT)

    @OptIn(UnstableApi::class)
    suspend fun checkMotion(playerView: PlayerView?): Boolean {
        val surface = playerView?.videoSurfaceView ?: return false
        val frame = captureTinyFrame(surface) ?: return false

        val currentLuma = extractLuma(frame)
        val prev = previousLuma
        previousLuma = currentLuma

        if (prev == null || prev.size != currentLuma.size) {
            return false
        }

        // Compute mean global brightness delta to cancel out uniform lighting flicker / auto-exposure changes.
        var sumDelta = 0L
        for (i in currentLuma.indices) {
            sumDelta += (currentLuma[i] - prev[i])
        }
        val globalShift = sumDelta.toFloat() / currentLuma.size.toFloat()

        var changedPixels = 0
        for (i in currentLuma.indices) {
            val compensatedDiff = abs((currentLuma[i] - prev[i]) - globalShift)
            if (compensatedDiff >= PIXEL_DIFF_THRESHOLD) {
                changedPixels++
            }
        }

        val changedRatio = changedPixels.toFloat() / currentLuma.size.toFloat()
        return changedRatio >= MOTION_AREA_RATIO_THRESHOLD
    }

    fun resetBaseline() {
        previousLuma = null
    }

    fun release() {
        previousLuma = null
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
            // Fast integer approximation of Rec.601 luminance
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
        private const val PIXEL_DIFF_THRESHOLD = 24f
        private const val MOTION_AREA_RATIO_THRESHOLD = 0.045f
    }
}
