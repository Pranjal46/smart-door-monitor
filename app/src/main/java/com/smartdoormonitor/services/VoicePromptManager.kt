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
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.content.ContextCompat
import com.smartdoormonitor.data.AppSettings
import com.smartdoormonitor.data.VoiceUiState
import java.util.Locale
import java.util.UUID

class VoicePromptManager(
    private val context: Context,
    private val onStatusChanged: (VoiceUiState, String) -> Unit,
    private val onMutePlayerRequested: (Boolean) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var ttsEngine: TextToSpeech? = null
    private var ttsReady = false
    private var pendingSpeechTask: (() -> Unit)? = null
    private var recognizer: SpeechRecognizer? = null
    private var activeFlow = false
    private var listenDeadlineRunnable: Runnable? = null
    private var onUnlockCallback: (() -> Unit)? = null
    private var currentKeywords: List<String> = emptyList()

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
                        pendingSpeechTask?.invoke()
                        pendingSpeechTask = null
                    } else {
                        ttsReady = false
                    }
                }
            }
        }
    }

    fun isRunning(): Boolean = activeFlow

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
            onUnlockCallback = onUnlockMatched

            val promptText = settings.voicePromptText.trim()
                .ifBlank { AppSettings.DEFAULT_VOICE_PROMPT_TEXT }
            val timeoutMs = settings.voiceListenTimeoutSeconds.coerceIn(3, 15) * 1_000L

            onStatusChanged(VoiceUiState.SPEAKING_PROMPT, promptText)
            onMutePlayerRequested(true)

            speakText(promptText) {
                if (!activeFlow) return@speakText
                beginListening(timeoutMs)
            }
        }
    }

    fun speakConfirmation(text: String) {
        mainHandler.post {
            val bundle = Bundle().apply {
                putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC)
            }
            val engine = ttsEngine
            if (engine != null && ttsReady) {
                engine.setOnUtteranceProgressListener(null)
                engine.speak(text, TextToSpeech.QUEUE_FLUSH, bundle, "confirm_${UUID.randomUUID()}")
            }
        }
    }

    fun cancel() {
        mainHandler.post {
            activeFlow = false
            pendingSpeechTask = null
            onUnlockCallback = null
            clearListenTimer()
            runCatching { ttsEngine?.stop() }
            destroyRecognizer()
            onMutePlayerRequested(false)
        }
    }

    fun release() {
        cancel()
        mainHandler.post {
            runCatching { ttsEngine?.shutdown() }
            ttsEngine = null
            ttsReady = false
        }
    }

    private fun speakText(phrase: String, afterDone: () -> Unit) {
        val runSpeak = {
            val engine = ttsEngine
            if (engine == null || !ttsReady) {
                afterDone()
            } else {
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

    private fun beginListening(timeoutMs: Long) {
        destroyRecognizer()
        val sr = runCatching { SpeechRecognizer.createSpeechRecognizer(context) }.getOrNull()
        if (sr == null) {
            finishFlow(VoiceUiState.ERROR, "Unable to open microphone")
            return
        }
        recognizer = sr

        onStatusChanged(VoiceUiState.LISTENING, "Listening for response…")

        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}

            override fun onError(error: Int) {
                if (!activeFlow) return
                when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> finishFlow(VoiceUiState.TIMED_OUT, "")
                    else -> finishFlow(VoiceUiState.TIMED_OUT, "")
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

        val listenIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1_500L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 600L)
        }

        val deadline = Runnable {
            if (activeFlow) {
                finishFlow(VoiceUiState.TIMED_OUT, "")
            }
        }
        listenDeadlineRunnable = deadline
        mainHandler.postDelayed(deadline, timeoutMs)

        runCatching {
            sr.startListening(listenIntent)
        }.onFailure {
            finishFlow(VoiceUiState.ERROR, "Voice listener failed")
        }
    }

    private fun evaluateCandidates(candidates: List<String>, isFinal: Boolean) {
        val lowered = candidates.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        val matched = lowered.any { spoken ->
            currentKeywords.any { kw -> spoken.contains(kw) }
        }

        if (matched) {
            val callback = onUnlockCallback
            finishFlow(VoiceUiState.CONFIRMED_UNLOCK, "Unlocking door")
            speakConfirmation("Unlocking door")
            callback?.invoke()
            return
        }

        if (isFinal) {
            val declined = lowered.any { it.contains("no") || it.contains("cancel") || it.contains("close") }
            val label = candidates.firstOrNull().orEmpty()
            if (declined) {
                finishFlow(VoiceUiState.DECLINED, label)
            } else {
                finishFlow(VoiceUiState.TIMED_OUT, "")
            }
        }
    }

    private fun finishFlow(state: VoiceUiState, detail: String) {
        activeFlow = false
        onUnlockCallback = null
        clearListenTimer()
        destroyRecognizer()
        onMutePlayerRequested(false)
        onStatusChanged(state, detail)
    }

    private fun clearListenTimer() {
        listenDeadlineRunnable?.let { mainHandler.removeCallbacks(it) }
        listenDeadlineRunnable = null
    }

    private fun destroyRecognizer() {
        runCatching {
            recognizer?.stopListening()
            recognizer?.cancel()
            recognizer?.destroy()
        }
        recognizer = null
    }
}
