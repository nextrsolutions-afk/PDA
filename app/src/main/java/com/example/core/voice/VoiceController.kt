package com.example.core.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.content.ContextCompat
import com.example.data.preferences.AssistantLanguage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

enum class VoiceState {
    IDLE,
    LISTENING_WAKE_PHRASE,
    LISTENING_COMMAND,
    PROCESSING,
    SPEAKING
}

class VoiceController(context: Context) {
    private val appContext = context.applicationContext

    private val _voiceState = MutableStateFlow(VoiceState.IDLE)
    val voiceState: StateFlow<VoiceState> = _voiceState.asStateFlow()

    private val _partialTranscript = MutableStateFlow("")
    val partialTranscript: StateFlow<String> = _partialTranscript.asStateFlow()

    private val _lastFinalTranscript = MutableStateFlow("")
    val lastFinalTranscript: StateFlow<String> = _lastFinalTranscript.asStateFlow()

    private val _rmsLevel = MutableStateFlow(0f)
    val rmsLevel: StateFlow<Float> = _rmsLevel.asStateFlow()

    private val _voiceError = MutableStateFlow<String?>(null)
    val voiceError: StateFlow<String?> = _voiceError.asStateFlow()

    private val _lastSpokenText = MutableStateFlow("")
    val lastSpokenText: StateFlow<String> = _lastSpokenText.asStateFlow()

    private var speechRecognizer: SpeechRecognizer? = null
    private var textToSpeech: TextToSpeech? = null
    private var ttsReady = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeCallback: ((String) -> Unit)? = null
    private var activeErrorCallback: ((String) -> Unit)? = null
    private var onSpeechFinishedCallback: (() -> Unit)? = null
    private var wakePhraseMode = false
    @Volatile
    private var manuallyStopped = false
    private var currentLanguage = AssistantLanguage.ENGLISH
    private var lastSpeechRate = 1.0f
    private var lastSpeechPitch = 1.0f

    init {
        initTts()
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    private fun initTts() {
        runCatching {
            textToSpeech = TextToSpeech(appContext) { status ->
                ttsReady = status == TextToSpeech.SUCCESS
                textToSpeech?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        _voiceState.value = VoiceState.SPEAKING
                    }

                    override fun onDone(utteranceId: String?) {
                        if (_voiceState.value == VoiceState.SPEAKING) {
                            _voiceState.value = VoiceState.IDLE
                        }
                        val cb = onSpeechFinishedCallback
                        onSpeechFinishedCallback = null
                        cb?.invoke()
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        if (_voiceState.value == VoiceState.SPEAKING) {
                            _voiceState.value = VoiceState.IDLE
                        }
                        onSpeechFinishedCallback = null
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        if (_voiceState.value == VoiceState.SPEAKING) {
                            _voiceState.value = VoiceState.IDLE
                        }
                        onSpeechFinishedCallback = null
                    }
                })
            }
        }
    }

    fun isSpeechRecognitionAvailable(): Boolean =
        SpeechRecognizer.isRecognitionAvailable(appContext)

    fun hasAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

    fun startListening(
        language: AssistantLanguage,
        wakePhraseOnly: Boolean = false,
        preferOffline: Boolean = false,
        onError: ((String) -> Unit)? = null,
        onFinalTranscript: (String) -> Unit
    ) {
        _voiceError.value = null
        if (!hasAudioPermission()) {
            val msg = "Microphone permission is required for voice input."
            _voiceError.value = msg
            onError?.invoke(msg)
            return
        }
        if (!isSpeechRecognitionAvailable()) {
            val msg = "Speech recognition service is not available on this device."
            _voiceError.value = msg
            onError?.invoke(msg)
            return
        }
        interruptSpeech()
        HelloPdaBus.setPausedForInAppVoice(true)

        manuallyStopped = false
        wakePhraseMode = wakePhraseOnly
        currentLanguage = language
        activeCallback = onFinalTranscript
        activeErrorCallback = onError
        _partialTranscript.value = ""
        _lastFinalTranscript.value = ""
        _rmsLevel.value = 0f

        runOnMain {
            runCatching {
                runCatching { speechRecognizer?.cancel() }
                runCatching { speechRecognizer?.destroy() }
                val recognizer = if (
                    preferOffline &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext)
                ) {
                    SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext)
                } else {
                    SpeechRecognizer.createSpeechRecognizer(appContext)
                }
                speechRecognizer = recognizer.apply {
                    setRecognitionListener(object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) {
                            _voiceState.value = if (wakePhraseMode) {
                                VoiceState.LISTENING_WAKE_PHRASE
                            } else {
                                VoiceState.LISTENING_COMMAND
                            }
                        }

                        override fun onBeginningOfSpeech() {}

                        override fun onRmsChanged(rmsdB: Float) {
                            // Normalize typical speech RMS (-2..12 dB) into 0f..1f for animated bars
                            _rmsLevel.value = ((rmsdB + 2f) / 14f).coerceIn(0f, 1f)
                        }

                        override fun onBufferReceived(buffer: ByteArray?) {}

                        override fun onEndOfSpeech() {
                            _rmsLevel.value = 0f
                            _voiceState.value = VoiceState.PROCESSING
                        }

                        override fun onError(error: Int) {
                            _rmsLevel.value = 0f
                            _voiceState.value = VoiceState.IDLE
                            HelloPdaBus.setPausedForInAppVoice(false)
                            if (manuallyStopped) {
                                activeCallback = null
                                activeErrorCallback = null
                                return
                            }
                            val msg = when (error) {
                                SpeechRecognizer.ERROR_NO_MATCH -> "Didn't catch that. Try speaking clearly."
                                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Listening timed out. Tap mic to try again."
                                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission denied."
                                SpeechRecognizer.ERROR_AUDIO -> "Audio recording error."
                                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech recognizer is busy. Wait a moment and retry."
                                SpeechRecognizer.ERROR_NETWORK,
                                SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech recognition needs network or an offline Android voice pack for ${language.label}."
                                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                                SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "${language.label} speech pack is unavailable on this device."
                                else -> "Speech recognition error ($error)."
                            }
                            val errCb = activeErrorCallback
                            activeCallback = null
                            activeErrorCallback = null
                            if (!wakePhraseMode) {
                                _voiceError.value = msg
                                errCb?.invoke(msg)
                            }
                        }

                        override fun onResults(results: Bundle?) {
                            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            // Prefer the first non-empty candidate when a service returns alternatives.
                            val text = matches?.firstOrNull { it.isNotBlank() }?.trim().orEmpty()
                            _rmsLevel.value = 0f
                            _voiceState.value = VoiceState.IDLE
                            _partialTranscript.value = ""
                            HelloPdaBus.setPausedForInAppVoice(false)
                            if (manuallyStopped) {
                                if (text.isNotEmpty()) {
                                    _lastFinalTranscript.value = text
                                }
                                activeCallback = null
                                activeErrorCallback = null
                                return
                            }
                            val cb = activeCallback
                            val errCb = activeErrorCallback
                            if (text.isNotEmpty()) {
                                _lastFinalTranscript.value = text
                                if (wakePhraseMode) {
                                    val wakeCommand = HelloPdaWakeService.extractWakeCommand(text)
                                    if (wakeCommand != null) {
                                        if (!wakeCommand.equals("Hello PDA", ignoreCase = true)) {
                                            activeCallback = null
                                            activeErrorCallback = null
                                            cb?.invoke(wakeCommand)
                                        } else {
                                            mainHandler.post {
                                                startListening(
                                                    language = currentLanguage,
                                                    wakePhraseOnly = false,
                                                    preferOffline = preferOffline,
                                                    onError = errCb,
                                                    onFinalTranscript = onFinalTranscript
                                                )
                                            }
                                        }
                                    } else {
                                        activeCallback = null
                                        activeErrorCallback = null
                                        val msg = "Say “Hey PDA”, “Hey PD”, “PDA” or “PD”, followed by your request."
                                        _voiceError.value = msg
                                        errCb?.invoke(msg)
                                    }
                                } else {
                                    activeCallback = null
                                    activeErrorCallback = null
                                    cb?.invoke(text)
                                }
                            } else {
                                activeCallback = null
                                activeErrorCallback = null
                                if (!wakePhraseMode) {
                                    val msg = "Empty transcription. Please speak again."
                                    _voiceError.value = msg
                                    errCb?.invoke(msg)
                                }
                            }
                        }

                        override fun onPartialResults(partialResults: Bundle?) {
                            val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            val partial = matches?.firstOrNull { it.isNotBlank() }?.trim().orEmpty()
                            if (partial.isNotBlank()) {
                                _partialTranscript.value = partial
                            }
                        }

                        override fun onEvent(eventType: Int, params: Bundle?) {}
                    })
                }

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, language.localeTag)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, language.localeTag)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                    // Bias supported Android recognition services toward common assistant
                    // and device-control phrases without forcing a particular transcript.
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        putStringArrayListExtra(
                            RecognizerIntent.EXTRA_BIASING_STRINGS,
                            arrayListOf(
                                "Hey PDA", "Hello PDA", "open ChatGPT", "open settings",
                                "call", "send a message", "battery settings",
                                "Wi-Fi", "Bluetooth", "Google Assistant"
                            )
                        )
                    }
                    if (preferOffline) {
                        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                    }
                }
                speechRecognizer?.startListening(intent)
            }.onFailure { e ->
                _rmsLevel.value = 0f
                _voiceState.value = VoiceState.IDLE
                HelloPdaBus.setPausedForInAppVoice(false)
                val errCb = activeErrorCallback
                activeCallback = null
                activeErrorCallback = null
                val msg = e.localizedMessage ?: "Failed to start voice input."
                _voiceError.value = msg
                errCb?.invoke(msg)
            }
        }
    }

    fun stopListening() {
        manuallyStopped = true
        val pendingPartial = _partialTranscript.value.trim()
        if (_lastFinalTranscript.value.isBlank() && pendingPartial.isNotEmpty()) {
            _lastFinalTranscript.value = pendingPartial
        }
        activeCallback = null
        activeErrorCallback = null
        wakePhraseMode = false
        runOnMain {
            runCatching { speechRecognizer?.stopListening() }
        }
        _rmsLevel.value = 0f
        HelloPdaBus.setPausedForInAppVoice(false)
        if (_voiceState.value == VoiceState.LISTENING_COMMAND ||
            _voiceState.value == VoiceState.LISTENING_WAKE_PHRASE ||
            _voiceState.value == VoiceState.PROCESSING
        ) {
            _voiceState.value = VoiceState.IDLE
        }
    }

    fun speak(
        text: String,
        language: AssistantLanguage,
        speechRate: Float,
        pitch: Float = 1.0f,
        onComplete: (() -> Unit)? = null
    ) {
        if (!ttsReady || text.isBlank()) {
            onComplete?.invoke()
            return
        }
        val cleanText = cleanMarkdownForSpeech(text).take(3500)
        if (cleanText.isBlank()) {
            onComplete?.invoke()
            return
        }
        currentLanguage = language
        lastSpeechRate = speechRate.coerceIn(0.6f, 1.6f)
        lastSpeechPitch = pitch.coerceIn(0.7f, 1.4f)
        _lastSpokenText.value = cleanText
        onSpeechFinishedCallback = onComplete

        val locale = when (language) {
            AssistantLanguage.URDU -> Locale("ur", "PK")
            AssistantLanguage.ROMAN_URDU -> Locale("en", "PK")
            AssistantLanguage.ENGLISH -> Locale.US
        }
        runCatching {
            val tts = textToSpeech
            if (tts != null) {
                val langStatus = tts.setLanguage(locale)
                if (langStatus == TextToSpeech.LANG_MISSING_DATA ||
                    langStatus == TextToSpeech.LANG_NOT_SUPPORTED
                ) {
                    tts.setLanguage(Locale.US)
                }
                tts.setSpeechRate(lastSpeechRate)
                tts.setPitch(lastSpeechPitch)
                _voiceState.value = VoiceState.SPEAKING
                tts.speak(
                    cleanText,
                    TextToSpeech.QUEUE_FLUSH,
                    null,
                    "pda_tts_${System.currentTimeMillis()}"
                )
            } else {
                _voiceState.value = VoiceState.IDLE
                onSpeechFinishedCallback = null
                onComplete?.invoke()
            }
        }.onFailure {
            _voiceState.value = VoiceState.IDLE
            onSpeechFinishedCallback = null
        }
    }

    fun repeatLastResponse(
        language: AssistantLanguage = currentLanguage,
        speechRate: Float = lastSpeechRate,
        pitch: Float = lastSpeechPitch
    ): Boolean {
        val last = _lastSpokenText.value
        if (last.isBlank()) return false
        speak(last, language, speechRate, pitch)
        return true
    }

    fun interruptSpeech() {
        onSpeechFinishedCallback = null
        stopSpeaking()
    }

    fun stopSpeaking() {
        onSpeechFinishedCallback = null
        runCatching { textToSpeech?.stop() }
        if (_voiceState.value == VoiceState.SPEAKING) {
            _voiceState.value = VoiceState.IDLE
        }
    }

    fun clearError() {
        _voiceError.value = null
    }

    fun clearTranscripts() {
        _partialTranscript.value = ""
        _lastFinalTranscript.value = ""
    }

    fun release() {
        activeCallback = null
        activeErrorCallback = null
        onSpeechFinishedCallback = null
        HelloPdaBus.setPausedForInAppVoice(false)
        runOnMain {
            runCatching { speechRecognizer?.cancel() }
            runCatching { speechRecognizer?.destroy() }
            speechRecognizer = null
        }
        runCatching { textToSpeech?.shutdown() }
    }

    companion object {
        fun cleanMarkdownForSpeech(raw: String): String = raw
            .replace(Regex("```[\\s\\S]*?```"), " code block omitted. ")
            .replace(Regex("`([^`]+)`"), "$1")
            .replace(Regex("\\*\\*|__|~~"), "")
            .replace(Regex("^#{1,6}\\s*", RegexOption.MULTILINE), "")
            .replace(Regex("^\\s*[-*•]\\s+", RegexOption.MULTILINE), "")
            .replace(Regex("\\|"), ", ")
            .replace(Regex("\\s{2,}"), " ")
            .trim()
    }
}
