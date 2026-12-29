package com.smartdoormonitor.services

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import androidx.core.content.ContextCompat
import com.smartdoormonitor.data.AppSettings
import com.smartdoormonitor.data.VoiceUiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID
import kotlin.math.ceil
import kotlin.math.roundToInt

data class TtsVoiceOption(
    val name: String,
    val displayLabel: String,
    val localeTag: String,
    val languageLabel: String,
    val genderLabel: String?,
    val isIndianLocale: Boolean,
    val isNetwork: Boolean,
    val quality: Int
)

class VoicePromptManager(
    private val context: Context,
    private val onStatusChanged: (VoiceUiState, String) -> Unit,
    private val onMutePlayerRequested: (Boolean) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private var ttsEngine: TextToSpeech? = null
    private var ttsReady = false
    private var pendingSpeechTask: (() -> Unit)? = null
    private var recognizer: SpeechRecognizer? = null
    private var activeFlow = false
    private var listenDeadlineMs = 0L
    private var lastDisplayedRemainingSec = -1
    private var currentListenIntent: Intent? = null
    private var currentMuteMicBeep = true
    private var listenDeadlineRunnable: Runnable? = null
    private var restartListenRunnable: Runnable? = null
    private var startAfterMuteRunnable: Runnable? = null
    private var countdownRunnable: Runnable? = null
    private var onUnlockCallback: (() -> Unit)? = null
    private var currentKeywords: List<String> = emptyList()
    private var cachedVoiceObjects: Map<String, Voice> = emptyMap()

    // Saved audio state so mic beep muting and Night Mode TTS volume always restore cleanly.
    private var streamsMutedForMic = false
    private val mutedStreamsWeChanged = mutableListOf<Int>()
    private var savedMusicVolumeForNightTts: Int? = null

    private val _availableVoices = MutableStateFlow<List<TtsVoiceOption>>(emptyList())
    val availableVoices: StateFlow<List<TtsVoiceOption>> = _availableVoices.asStateFlow()

    init {
        initTts()
    }

    private fun initTts() {
        runCatching {
            ttsEngine = TextToSpeech(context.applicationContext) { status ->
                mainHandler.post {
                    if (status == TextToSpeech.SUCCESS) {
                        val engine = ttsEngine ?: return@post
                        engine.setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build()
                        )
                        val localeResult = engine.setLanguage(Locale.getDefault())
                        if (localeResult == TextToSpeech.LANG_MISSING_DATA ||
                            localeResult == TextToSpeech.LANG_NOT_SUPPORTED
                        ) {
                            engine.setLanguage(Locale.US)
                        }
                        ttsReady = true
                        refreshVoices()
                        pendingSpeechTask?.invoke()
                        pendingSpeechTask = null
                    } else {
                        ttsReady = false
                    }
                }
            }
        }
    }

    fun refreshVoices() {
        mainHandler.post {
            val engine = ttsEngine
            if (engine == null || !ttsReady) return@post

            val rawVoices = runCatching { engine.voices }.getOrNull().orEmpty()
            val byName = mutableMapOf<String, Voice>()
            val options = mutableListOf<TtsVoiceOption>()

            for (voice in rawVoices) {
                val voiceName = voice.name ?: continue
                val locale = voice.locale ?: continue
                byName[voiceName] = voice

                val localeTag = locale.toLanguageTag()
                val isIndian = locale.country.equals("IN", ignoreCase = true) ||
                    localeTag.startsWith("en-IN", ignoreCase = true) ||
                    localeTag.startsWith("hi-IN", ignoreCase = true)
                val languageLabel = buildLanguageLabel(locale)
                val genderLabel = inferVoiceGender(voice)
                val isNetwork = voice.isNetworkConnectionRequired

                val friendlyName = buildFriendlyLabel(
                    languageLabel = languageLabel,
                    genderLabel = genderLabel,
                    voiceName = voiceName,
                    isNetwork = isNetwork
                )

                options.add(
                    TtsVoiceOption(
                        name = voiceName,
                        displayLabel = friendlyName,
                        localeTag = localeTag,
                        languageLabel = languageLabel,
                        genderLabel = genderLabel,
                        isIndianLocale = isIndian,
                        isNetwork = isNetwork,
                        quality = voice.quality
                    )
                )
            }

            cachedVoiceObjects = byName

            // Prioritize: en-IN -> hi-IN -> other *-IN -> English -> other locales; offline before network; higher quality first.
            val sorted = options.sortedWith(
                compareBy<TtsVoiceOption>(
                    { localePriorityRank(it.localeTag, it.isIndianLocale) },
                    { it.isNetwork },
                    { -it.quality },
                    { genderSortRank(it.genderLabel) },
                    { it.displayLabel.lowercase(Locale.ROOT) },
                    { it.name.lowercase(Locale.ROOT) }
                )
            )

            _availableVoices.value = sorted
        }
    }

    fun isRunning(): Boolean = activeFlow

    fun previewPrompt(settings: AppSettings) {
        mainHandler.post {
            val promptText = settings.voicePromptText.trim()
                .ifBlank { AppSettings.DEFAULT_VOICE_PROMPT_TEXT }

            val runPreview = {
                val engine = ttsEngine
                if (engine != null && ttsReady) {
                    restoreMicChimeStreams()
                    applyNightTtsVolumeIfNeeded(settings)
                    applyVoiceConfig(engine, settings)

                    val utteranceId = "preview_${UUID.randomUUID()}"
                    engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(id: String?) {}
                        override fun onDone(id: String?) {
                            if (id == utteranceId) mainHandler.post { restoreNightTtsVolume() }
                        }
                        @Deprecated("Deprecated in Java")
                        override fun onError(id: String?) {
                            if (id == utteranceId) mainHandler.post { restoreNightTtsVolume() }
                        }
                        override fun onError(id: String?, errorCode: Int) {
                            if (id == utteranceId) mainHandler.post { restoreNightTtsVolume() }
                        }
                    })
                    val params = Bundle().apply {
                        putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC)
                    }
                    val queued = engine.speak(promptText, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
                    if (queued != TextToSpeech.SUCCESS) {
                        restoreNightTtsVolume()
                    }
                }
            }

            if (ttsReady) {
                runPreview()
            } else {
                pendingSpeechTask = runPreview
            }
        }
    }

    fun startPromptAndListen(settings: AppSettings, onUnlockMatched: () -> Unit) {
        mainHandler.post {
            if (activeFlow) return@post

            val hasMicPermission = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED

            if (!hasMicPermission) {
                onStatusChanged(VoiceUiState.ERROR, "Microphone permission missing")
                return@post
            }

            if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                onStatusChanged(VoiceUiState.ERROR, "Speech recognition unavailable")
                return@post
            }

            activeFlow = true
            currentKeywords = settings.parsedVoiceKeywords()
            currentMuteMicBeep = settings.muteMicRestartBeep
            onUnlockCallback = onUnlockMatched

            val promptText = settings.voicePromptText.trim()
                .ifBlank { AppSettings.DEFAULT_VOICE_PROMPT_TEXT }
            val timeoutMs = settings.voiceListenTimeoutSeconds.coerceIn(10, 30) * 1_000L

            onStatusChanged(VoiceUiState.SPEAKING_PROMPT, promptText)
            onMutePlayerRequested(true)

            // Ensure mic-beep mute is NOT active while speaking the unlock prompt itself.
            restoreMicChimeStreams()
            applyNightTtsVolumeIfNeeded(settings)

            speakText(promptText, settings) {
                restoreNightTtsVolume()
                if (!activeFlow) return@speakText
                beginListeningWindow(timeoutMs)
            }
        }
    }

    fun speakConfirmation(text: String, settings: AppSettings) {
        mainHandler.post {
            val engine = ttsEngine
            if (engine != null && ttsReady) {
                restoreMicChimeStreams()
                applyNightTtsVolumeIfNeeded(settings)
                applyVoiceConfig(engine, settings)

                val utteranceId = "confirm_${UUID.randomUUID()}"
                engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {}
                    override fun onDone(id: String?) {
                        if (id == utteranceId) mainHandler.post { restoreNightTtsVolume() }
                    }
                    @Deprecated("Deprecated in Java")
                    override fun onError(id: String?) {
                        if (id == utteranceId) mainHandler.post { restoreNightTtsVolume() }
                    }
                    override fun onError(id: String?, errorCode: Int) {
                        if (id == utteranceId) mainHandler.post { restoreNightTtsVolume() }
                    }
                })
                val bundle = Bundle().apply {
                    putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC)
                }
                val queued = engine.speak(text, TextToSpeech.QUEUE_FLUSH, bundle, utteranceId)
                if (queued != TextToSpeech.SUCCESS) {
                    restoreNightTtsVolume()
                }
            }
        }
    }

    fun cancel() {
        mainHandler.post {
            activeFlow = false
            listenDeadlineMs = 0L
            lastDisplayedRemainingSec = -1
            currentListenIntent = null
            pendingSpeechTask = null
            onUnlockCallback = null
            clearAllTimers()
            runCatching { ttsEngine?.stop() }
            destroyRecognizer()
            restoreMicChimeStreams()
            restoreNightTtsVolume()
            onMutePlayerRequested(false)
        }
    }

    fun release() {
        cancel()
        mainHandler.post {
            restoreMicChimeStreams()
            restoreNightTtsVolume()
            runCatching { ttsEngine?.shutdown() }
            ttsEngine = null
            ttsReady = false
            cachedVoiceObjects = emptyMap()
            _availableVoices.value = emptyList()
        }
    }

    private fun applyNightTtsVolumeIfNeeded(settings: AppSettings) {
        val am = audioManager ?: return
        if (!settings.isInNightMode()) return
        if (savedMusicVolumeForNightTts == null) {
            savedMusicVolumeForNightTts = runCatching {
                am.getStreamVolume(AudioManager.STREAM_MUSIC)
            }.getOrNull()
        }
        val maxVol = runCatching { am.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }.getOrNull() ?: return
        val targetVol = ((settings.nightVoiceVolumePercent.coerceIn(0, 100) / 100f) * maxVol)
            .roundToInt()
            .coerceIn(0, maxVol)
        runCatching {
            am.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
        }
    }

    private fun restoreNightTtsVolume() {
        val saved = savedMusicVolumeForNightTts ?: return
        savedMusicVolumeForNightTts = null
        val am = audioManager ?: return
        runCatching {
            am.setStreamVolume(AudioManager.STREAM_MUSIC, saved, 0)
        }
    }

    /**
     * Temporarily mutes streams that carry Android SpeechRecognizer start/stop chimes.
     * Guarded so repeated restarts never lose the original unmuted stream states.
     */
    private fun muteMicChimeStreamsIfNeeded() {
        if (!currentMuteMicBeep || streamsMutedForMic) return
        val am = audioManager ?: return
        mutedStreamsWeChanged.clear()
        val streams = listOf(
            AudioManager.STREAM_MUSIC,
            AudioManager.STREAM_NOTIFICATION,
            AudioManager.STREAM_SYSTEM
        )
        for (stream in streams) {
            val alreadyMuted = runCatching { am.isStreamMute(stream) }.getOrDefault(false)
            if (!alreadyMuted) {
                val ok = runCatching {
                    am.adjustStreamVolume(stream, AudioManager.ADJUST_MUTE, 0)
                    true
                }.getOrDefault(false)
                if (ok) {
                    mutedStreamsWeChanged.add(stream)
                }
            }
        }
        streamsMutedForMic = true
    }

    private fun restoreMicChimeStreams() {
        if (!streamsMutedForMic) return
        val am = audioManager
        if (am != null) {
            for (stream in mutedStreamsWeChanged) {
                runCatching {
                    am.adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, 0)
                }
            }
        }
        mutedStreamsWeChanged.clear()
        streamsMutedForMic = false
    }

    private fun applyVoiceConfig(engine: TextToSpeech, settings: AppSettings) {
        val safeRate = settings.voiceSpeechRate.coerceIn(0.7f, 1.3f)
        val safePitch = settings.voicePitch.coerceIn(0.7f, 1.3f)
        runCatching { engine.setSpeechRate(safeRate) }
        runCatching { engine.setPitch(safePitch) }

        val targetName = settings.selectedVoiceName.trim()
        if (targetName.isNotEmpty()) {
            val matchedVoice = cachedVoiceObjects[targetName]
                ?: runCatching { engine.voices?.firstOrNull { it.name == targetName } }.getOrNull()
            if (matchedVoice != null) {
                runCatching { engine.voice = matchedVoice }
            }
        } else {
            val fallbackLocale = Locale.getDefault()
            runCatching {
                val res = engine.setLanguage(fallbackLocale)
                if (res == TextToSpeech.LANG_MISSING_DATA ||
                    res == TextToSpeech.LANG_NOT_SUPPORTED
                ) {
                    engine.setLanguage(Locale.US)
                }
            }
        }
    }

    private fun speakText(phrase: String, settings: AppSettings, afterDone: () -> Unit) {
        val runSpeak = {
            val engine = ttsEngine
            if (engine == null || !ttsReady) {
                afterDone()
            } else {
                applyVoiceConfig(engine, settings)

                val utteranceId = "prompt_${UUID.randomUUID()}"
                engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {}

                    override fun onDone(id: String?) {
                        if (id == utteranceId) {
                            mainHandler.post { afterDone() }
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(id: String?) {
                        if (id == utteranceId) {
                            mainHandler.post { afterDone() }
                        }
                    }

                    override fun onError(id: String?, errorCode: Int) {
                        if (id == utteranceId) {
                            mainHandler.post { afterDone() }
                        }
                    }
                })

                val params = Bundle().apply {
                    putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC)
                }
                val queued = engine.speak(phrase, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
                if (queued != TextToSpeech.SUCCESS) {
                    mainHandler.post { afterDone() }
                }
            }
        }

        if (ttsReady) {
            runSpeak()
        } else {
            pendingSpeechTask = runSpeak
            mainHandler.postDelayed({
                if (pendingSpeechTask != null && activeFlow) {
                    pendingSpeechTask = null
                    afterDone()
                }
            }, 2_000L)
        }
    }

    /**
     * Starts a total monotonic listening window (`listenDeadlineMs`) that automatically restarts
     * Android's SpeechRecognizer whenever Google cuts off early with ERROR_NO_MATCH,
     * ERROR_SPEECH_TIMEOUT, or non-matching results, keeping start/stop chimes muted when enabled.
     */
    private fun beginListeningWindow(timeoutMs: Long) {
        clearAllTimers()
        listenDeadlineMs = SystemClock.elapsedRealtime() + timeoutMs
        lastDisplayedRemainingSec = -1

        currentListenIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2_000L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 800L)
        }

        val deadlineRunnable = Runnable {
            if (activeFlow) {
                finishFlow(VoiceUiState.TIMED_OUT, "")
            }
        }
        listenDeadlineRunnable = deadlineRunnable
        mainHandler.postDelayed(deadlineRunnable, timeoutMs)

        startCountdownTick()
        startSingleRecognitionAttempt()
    }

    private fun startCountdownTick() {
        countdownRunnable?.let { mainHandler.removeCallbacks(it) }
        val tick = object : Runnable {
            override fun run() {
                if (!activeFlow) return
                val remainingMs = listenDeadlineMs - SystemClock.elapsedRealtime()
                if (remainingMs <= 0L) {
                    finishFlow(VoiceUiState.TIMED_OUT, "")
                    return
                }
                val remainingSec = ceil(remainingMs / 1000.0).toInt().coerceAtLeast(1)
                if (remainingSec != lastDisplayedRemainingSec) {
                    lastDisplayedRemainingSec = remainingSec
                    onStatusChanged(VoiceUiState.LISTENING, "Listening… ${remainingSec}s")
                }
                mainHandler.postDelayed(this, COUNTDOWN_POLL_MS)
            }
        }
        countdownRunnable = tick
        mainHandler.post(tick)
    }

    private fun startSingleRecognitionAttempt() {
        if (!activeFlow) return
        if (SystemClock.elapsedRealtime() >= listenDeadlineMs) {
            finishFlow(VoiceUiState.TIMED_OUT, "")
            return
        }

        val listenIntent = currentListenIntent ?: return
        destroyRecognizer()

        // Mute chime streams first, then pause briefly so AudioFlinger applies mute before startListening().
        val wasAlreadyMuted = streamsMutedForMic
        muteMicChimeStreamsIfNeeded()
        val preStartDelayMs = if (currentMuteMicBeep && !wasAlreadyMuted) MUTE_SETTLE_DELAY_MS else 0L

        startAfterMuteRunnable?.let { mainHandler.removeCallbacks(it) }
        val launchRunnable = Runnable {
            if (!activeFlow) return@Runnable
            if (SystemClock.elapsedRealtime() >= listenDeadlineMs) {
                finishFlow(VoiceUiState.TIMED_OUT, "")
                return@Runnable
            }

            val sr = runCatching { SpeechRecognizer.createSpeechRecognizer(context) }.getOrNull()
            if (sr == null) {
                scheduleRestartListening(RESTART_DELAY_MS)
                return@Runnable
            }
            recognizer = sr

            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}

                override fun onError(error: Int) {
                    if (!activeFlow) return
                    if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                        finishFlow(VoiceUiState.ERROR, "Microphone permission missing")
                        return
                    }

                    // Keep the listening window alive across early SpeechRecognizer cutoffs (6, 7, 8, etc.)
                    if (SystemClock.elapsedRealtime() < listenDeadlineMs) {
                        val delay = if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) {
                            BUSY_RESTART_DELAY_MS
                        } else {
                            RESTART_DELAY_MS
                        }
                        scheduleRestartListening(delay)
                    } else {
                        finishFlow(VoiceUiState.TIMED_OUT, "")
                    }
                }

                override fun onResults(results: Bundle?) {
                    if (!activeFlow) return
                    val candidates = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        .orEmpty()
                    evaluateCandidates(candidates, isFinal = true)
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    if (!activeFlow) return
                    val candidates =
                        partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            .orEmpty()
                    evaluateCandidates(candidates, isFinal = false)
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            runCatching {
                sr.startListening(listenIntent)
            }.onFailure {
                if (activeFlow && SystemClock.elapsedRealtime() < listenDeadlineMs) {
                    scheduleRestartListening(BUSY_RESTART_DELAY_MS)
                } else {
                    finishFlow(VoiceUiState.ERROR, "Voice listener failed")
                }
            }
        }
        startAfterMuteRunnable = launchRunnable
        if (preStartDelayMs > 0L) {
            mainHandler.postDelayed(launchRunnable, preStartDelayMs)
        } else {
            launchRunnable.run()
        }
    }

    private fun scheduleRestartListening(delayMs: Long) {
        restartListenRunnable?.let { mainHandler.removeCallbacks(it) }
        val restart = Runnable {
            if (!activeFlow) return@Runnable
            if (SystemClock.elapsedRealtime() < listenDeadlineMs) {
                startSingleRecognitionAttempt()
            } else {
                finishFlow(VoiceUiState.TIMED_OUT, "")
            }
        }
        restartListenRunnable = restart
        runCatching { recognizer?.cancel() }
        mainHandler.postDelayed(restart, delayMs)
    }

    private fun evaluateCandidates(candidates: List<String>, isFinal: Boolean) {
        val lowered = candidates.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }

        val unlockMatched = lowered.any { spoken ->
            currentKeywords.any { kw -> matchesPhrase(spoken, kw) }
        }
        if (unlockMatched) {
            val callback = onUnlockCallback
            finishFlow(VoiceUiState.CONFIRMED_UNLOCK, "Unlocking door")
            callback?.invoke()
            return
        }

        if (isFinal) {
            val declined = lowered.any { spoken ->
                DENY_KEYWORDS.any { kw -> matchesPhrase(spoken, kw) }
            }
            if (declined) {
                finishFlow(VoiceUiState.DECLINED, candidates.firstOrNull().orEmpty())
            } else if (SystemClock.elapsedRealtime() < listenDeadlineMs) {
                // Unrecognized utterance while time remains: silently keep listening!
                scheduleRestartListening(RESTART_DELAY_MS)
            } else {
                finishFlow(VoiceUiState.TIMED_OUT, "")
            }
        }
    }

    private fun matchesPhrase(spoken: String, keyword: String): Boolean {
        val cleanKw = keyword.trim().lowercase(Locale.ROOT)
        if (cleanKw.isEmpty()) return false
        return if (cleanKw.contains(' ')) {
            spoken.contains(cleanKw)
        } else {
            val regex = Regex("""\b${Regex.escape(cleanKw)}\b""")
            regex.containsMatchIn(spoken)
        }
    }

    private fun finishFlow(state: VoiceUiState, detail: String) {
        activeFlow = false
        listenDeadlineMs = 0L
        lastDisplayedRemainingSec = -1
        currentListenIntent = null
        onUnlockCallback = null
        clearAllTimers()
        destroyRecognizer()
        restoreMicChimeStreams()
        restoreNightTtsVolume()
        onMutePlayerRequested(false)
        onStatusChanged(state, detail)
    }

    private fun clearAllTimers() {
        listenDeadlineRunnable?.let { mainHandler.removeCallbacks(it) }
        listenDeadlineRunnable = null
        restartListenRunnable?.let { mainHandler.removeCallbacks(it) }
        restartListenRunnable = null
        startAfterMuteRunnable?.let { mainHandler.removeCallbacks(it) }
        startAfterMuteRunnable = null
        countdownRunnable?.let { mainHandler.removeCallbacks(it) }
        countdownRunnable = null
    }

    private fun destroyRecognizer() {
        runCatching {
            recognizer?.stopListening()
            recognizer?.cancel()
            recognizer?.destroy()
        }
        recognizer = null
    }

    private fun localePriorityRank(localeTag: String, isIndian: Boolean): Int {
        val tag = localeTag.lowercase(Locale.ROOT)
        return when {
            tag == "en-in" -> 0
            tag == "hi-in" -> 1
            isIndian -> 2
            tag.startsWith("en-") -> 3
            tag == "en" -> 4
            else -> 5
        }
    }

    private fun genderSortRank(genderLabel: String?): Int = when (genderLabel) {
        "Male" -> 0
        "Female" -> 1
        else -> 2
    }

    private fun buildLanguageLabel(locale: Locale): String {
        val lang = locale.displayLanguage.replaceFirstChar {
            if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString()
        }
        val country = locale.displayCountry
        return if (country.isNotBlank()) "$lang ($country)" else lang
    }

    private fun buildFriendlyLabel(
        languageLabel: String,
        genderLabel: String?,
        voiceName: String,
        isNetwork: Boolean
    ): String {
        val shortCode = voiceName
            .substringAfter("-x-", missingDelimiterValue = voiceName)
            .substringBefore("-local")
            .substringBefore("-network")
            .uppercase(Locale.ROOT)
            .take(12)
        val parts = mutableListOf(languageLabel)
        if (!genderLabel.isNullOrBlank()) parts.add(genderLabel)
        parts.add(if (isNetwork) "Network" else "Offline")
        return if (shortCode.isNotBlank()) {
            "${parts.joinToString(" · ")} [$shortCode]"
        } else {
            parts.joinToString(" · ")
        }
    }

    /**
     * Best-effort gender identification from Android TTS voice name and feature metadata.
     * Note: Android's Voice API does not expose an official gender field, so we check explicit
     * tags first and then known Google Speech Services Indian/English voice identifiers.
     */
    private fun inferVoiceGender(voice: Voice): String? {
        val nameLower = voice.name.lowercase(Locale.ROOT)
        val featuresJoined = runCatching {
            voice.features?.joinToString(" ")?.lowercase(Locale.ROOT).orEmpty()
        }.getOrDefault("")
        val combined = "$nameLower $featuresJoined"

        if (combined.contains("female") || combined.contains("#female") || combined.contains("woman")) {
            return "Female"
        }
        if (combined.contains("male") || combined.contains("#male") || combined.contains("man")) {
            return "Male"
        }

        // Known Google Speech Services voice IDs (India + common English locales)
        val knownMaleIds = listOf(
            "-x-end-", "-x-ene-", "-x-hie-", // en-IN & hi-IN male
            "-x-aub-", "-x-aud-",            // en-AU male
            "-x-gbb-", "-x-gbd-", "-x-rjs-", // en-GB male
            "-x-iol-", "-x-iom-", "-x-tpd-"  // en-US male
        )
        val knownFemaleIds = listOf(
            "-x-ena-", "-x-enc-", "-x-ahp-", // en-IN female
            "-x-hia-", "-x-hid-",            // hi-IN female
            "-x-aua-", "-x-auc-",            // en-AU female
            "-x-gba-", "-x-gbc-", "-x-fis-", // en-GB female
            "-x-sfg-", "-x-tpf-", "-x-iob-", "-x-iog-" // en-US female
        )

        if (knownMaleIds.any { nameLower.contains(it) }) return "Male"
        if (knownFemaleIds.any { nameLower.contains(it) }) return "Female"

        return null
    }

    companion object {
        private const val RESTART_DELAY_MS = 200L
        private const val BUSY_RESTART_DELAY_MS = 300L
        private const val MUTE_SETTLE_DELAY_MS = 80L
        private const val COUNTDOWN_POLL_MS = 250L
        private val DENY_KEYWORDS = listOf("no", "nope", "cancel", "close", "nahi", "nahin", "mat", "stop")
    }
}
