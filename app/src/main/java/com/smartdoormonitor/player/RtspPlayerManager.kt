package com.smartdoormonitor.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed class StreamPlaybackState {
    data object Idle : StreamPlaybackState()
    data object Connecting : StreamPlaybackState()
    data object Live : StreamPlaybackState()
    data class Reconnecting(val attempt: Int, val reason: String) : StreamPlaybackState()
    data class Error(val message: String) : StreamPlaybackState()
}

@OptIn(UnstableApi::class)
class RtspPlayerManager(
    private val context: Context,
    private val disableAudio: Boolean = false
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var _player: ExoPlayer? = null
    val existingPlayer: ExoPlayer?
        get() = _player
    val player: ExoPlayer
        get() = getOrCreatePlayer()

    private val _streamState = MutableStateFlow<StreamPlaybackState>(StreamPlaybackState.Idle)
    val streamState: StateFlow<StreamPlaybackState> = _streamState.asStateFlow()

    private val _hasRenderedFirstFrame = MutableStateFlow(false)
    val hasRenderedFirstFrame: StateFlow<Boolean> = _hasRenderedFirstFrame.asStateFlow()

    private val _videoAspectRatio = MutableStateFlow(16f / 9f)
    val videoAspectRatio: StateFlow<Float> = _videoAspectRatio.asStateFlow()

    private var currentUrl: String? = null
    private var shouldBePlaying: Boolean = false
    private var reconnectJob: Job? = null
    private var reconnectAttempts = 0
    private var userMuted = false
    private var voiceMuted = false

    private val rtspFactory = RtspMediaSource.Factory()
        .setForceUseRtpTcp(true)
        .setTimeoutMs(8_000L)

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (!shouldBePlaying) return
            when (playbackState) {
                Player.STATE_BUFFERING -> {
                    if (_streamState.value !is StreamPlaybackState.Reconnecting) {
                        _streamState.value = StreamPlaybackState.Connecting
                    }
                }
                Player.STATE_READY -> {
                    reconnectAttempts = 0
                    reconnectJob?.cancel()
                    _streamState.value = StreamPlaybackState.Live
                }
                Player.STATE_ENDED -> {
                    scheduleReconnect("Stream ended unexpectedly")
                }
                Player.STATE_IDLE -> {
                    // Handled via error listener or intentional stop
                }
            }
        }

        override fun onRenderedFirstFrame() {
            if (shouldBePlaying) {
                _hasRenderedFirstFrame.value = true
                reconnectAttempts = 0
                _streamState.value = StreamPlaybackState.Live
            }
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (videoSize.width > 0 && videoSize.height > 0) {
                _videoAspectRatio.value =
                    (videoSize.width * videoSize.pixelWidthHeightRatio) / videoSize.height
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            if (!shouldBePlaying) return
            val reason = friendlyErrorMessage(error)
            scheduleReconnect(reason)
        }
    }

    private fun getOrCreatePlayer(): ExoPlayer {
        _player?.let { return it }

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 500,
                /* maxBufferMs = */ 2_000,
                /* bufferForPlaybackMs = */ 250,
                /* bufferForPlaybackAfterRebufferMs = */ 500
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        return ExoPlayer.Builder(context.applicationContext)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ false)
            .setHandleAudioBecomingNoisy(false)
            .build()
            .apply {
                if (disableAudio) {
                    trackSelectionParameters = trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                        .build()
                }
                playWhenReady = true
                repeatMode = Player.REPEAT_MODE_OFF
                addListener(playerListener)
                volume = effectiveVolume()
                _player = this
            }
    }

    /**
     * Starts streaming [rtspUrl], or keeps the existing ExoPlayer session alive without
     * reloading or flickering if already playing/connecting to the exact same URL.
     */
    fun startOrKeepPlaying(rtspUrl: String, muteAudio: Boolean) {
        userMuted = muteAudio
        applyVolume()

        val trimmedUrl = rtspUrl.trim()
        if (trimmedUrl.isBlank() || !trimmedUrl.startsWith("rtsp://", ignoreCase = true)) {
            shouldBePlaying = false
            currentUrl = null
            _hasRenderedFirstFrame.value = false
            _streamState.value = StreamPlaybackState.Error(
                "Invalid RTSP URL. Expected format: rtsp://user:pass@ip:554/stream2"
            )
            return
        }

        val existing = _player
        val alreadyActiveSameUrl = shouldBePlaying &&
            currentUrl == trimmedUrl &&
            existing != null &&
            (existing.playbackState == Player.STATE_READY ||
                existing.playbackState == Player.STATE_BUFFERING ||
                reconnectJob?.isActive == true)

        if (alreadyActiveSameUrl) {
            // Do not restart or flicker ExoPlayer on consecutive motion alerts.
            if (!existing.playWhenReady) {
                existing.playWhenReady = true
            }
            return
        }

        shouldBePlaying = true
        currentUrl = trimmedUrl
        reconnectAttempts = 0
        reconnectJob?.cancel()
        _hasRenderedFirstFrame.value = false
        _streamState.value = StreamPlaybackState.Connecting

        prepareStream(trimmedUrl)
    }

    fun retryNow() {
        val url = currentUrl ?: return
        if (!shouldBePlaying) return
        reconnectJob?.cancel()
        reconnectAttempts = 0
        _streamState.value = StreamPlaybackState.Connecting
        prepareStream(url)
    }

    fun setVoiceMuted(muted: Boolean) {
        voiceMuted = muted
        applyVolume()
    }

    fun setUserMuted(muted: Boolean) {
        userMuted = muted
        applyVolume()
    }

    fun stop() {
        shouldBePlaying = false
        currentUrl = null
        reconnectJob?.cancel()
        reconnectJob = null
        reconnectAttempts = 0
        voiceMuted = false
        _hasRenderedFirstFrame.value = false
        _streamState.value = StreamPlaybackState.Idle

        runCatching {
            _player?.stop()
            _player?.clearMediaItems()
        }
    }

    fun release() {
        stop()
        runCatching {
            _player?.removeListener(playerListener)
            _player?.release()
        }
        _player = null
    }

    private fun prepareStream(url: String) {
        try {
            val exo = getOrCreatePlayer()
            val mediaItem = MediaItem.Builder()
                .setUri(url)
                .build()
            val mediaSource = rtspFactory.createMediaSource(mediaItem)
            exo.setMediaSource(mediaSource)
            exo.playWhenReady = true
            exo.prepare()
            applyVolume()
        } catch (e: Exception) {
            scheduleReconnect(e.localizedMessage ?: "Failed to initialize RTSP stream")
        }
    }

    private fun scheduleReconnect(reason: String) {
        if (!shouldBePlaying) return
        val url = currentUrl ?: return
        if (reconnectJob?.isActive == true) return

        reconnectAttempts += 1
        _streamState.value = StreamPlaybackState.Reconnecting(reconnectAttempts, reason)

        val delayMs = when (reconnectAttempts) {
            1 -> 2_000L
            2 -> 3_000L
            3 -> 4_000L
            else -> 5_000L
        }

        reconnectJob = scope.launch {
            delay(delayMs)
            if (shouldBePlaying && currentUrl == url) {
                prepareStream(url)
            }
        }
    }

    private fun effectiveVolume(): Float = if (userMuted || voiceMuted) 0f else 1f

    private fun applyVolume() {
        runCatching {
            _player?.volume = effectiveVolume()
        }
    }

    private fun friendlyErrorMessage(error: PlaybackException): String {
        val message = error.cause?.localizedMessage ?: error.localizedMessage
        return when {
            message.isNullOrBlank() -> "Stream connection lost (${error.errorCodeName})"
            message.contains("401") || message.contains("Unauthorized", ignoreCase = true) ->
                "Camera auth failed (401). Check RTSP username/password."
            message.contains("404") ->
                "Stream path not found (404). Check /stream1 or /stream2."
            message.contains("timeout", ignoreCase = true) ->
                "Camera connection timed out. Checking Wi-Fi..."
            message.contains("refused", ignoreCase = true) ->
                "Camera refused connection. Ensure RTSP is enabled in Tapo."
            else -> message.take(80)
        }
    }
}
