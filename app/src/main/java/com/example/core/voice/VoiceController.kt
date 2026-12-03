package com.example.core.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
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

    private val _voiceError = MutableStateFlow<String?>(null)
    val voiceError: StateFlow<String?> = _voiceError.asStateFlow()

    private var speechRecognizer: SpeechRecognizer? = null
    private var textToSpeech: TextToSpeech? = null
    private var ttsReady = false
    private var activeCallback: ((String) -> Unit)? = null
    private var wakePhraseMode = false
    private var currentLanguage = AssistantLanguage.ENGLISH

    init {
        initTts()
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
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        if (_voiceState.value == VoiceState.SPEAKING) {
                            _voiceState.value = VoiceState.IDLE
                        }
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
        onFinalTranscript: (String) -> Unit
    ) {
        _voiceError.value = null
        if (!hasAudioPermission()) {
            _voiceError.value = "Microphone permission is required for voice input."
            return
        }
        if (!isSpeechRecognitionAvailable()) {
            _voiceError.value = "Speech recognition service is not available on this device."
            return
        }
        stopSpeaking()
        wakePhraseMode = wakePhraseOnly
        currentLanguage = language
        activeCallback = onFinalTranscript
        _partialTranscript.value = ""

        runCatching {
            speechRecognizer?.destroy()
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(appContext).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        _voiceState.value = if (wakePhraseMode) {
                            VoiceState.LISTENING_WAKE_PHRASE
                        } else {
                            VoiceState.LISTENING_COMMAND
                        }
                    }

                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}

                    override fun onEndOfSpeech() {
                        _voiceState.value = VoiceState.PROCESSING
                    }

                    override fun onError(error: Int) {
                        val msg = when (error) {
                            SpeechRecognizer.ERROR_NO_MATCH -> "Didn't catch that. Try speaking clearly."
                            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Listening timed out."
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission denied."
                            SpeechRecognizer.ERROR_AUDIO -> "Audio recording error."
                            else -> "Speech recognition error ($error)."
                        }
                        _voiceState.value = VoiceState.IDLE
                        if (!wakePhraseMode) {
                            _voiceError.value = msg
                        }
                    }

                    override fun onResults(results: Bundle?) {
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val text = matches?.firstOrNull().orEmpty().trim()
                        _voiceState.value = VoiceState.IDLE
                        _partialTranscript.value = ""
                        if (text.isNotEmpty()) {
                            if (wakePhraseMode) {
                                val normalized = text.lowercase()
                                if (normalized.contains("hello pda") || normalized.contains("hey pda")) {
                                    val stripped = text
                                        .replace(Regex("(?i)hello\\s+pda[,\\s]*"), "")
                                        .replace(Regex("(?i)hey\\s+pda[,\\s]*"), "")
                                        .trim()
                                    if (stripped.isNotEmpty()) {
                                        activeCallback?.invoke(stripped)
                                    } else {
                                        // Wake phrase heard alone: immediately listen for command
                                        startListening(currentLanguage, wakePhraseOnly = false, onFinalTranscript = onFinalTranscript)
                                    }
                                } else {
                                    _voiceError.value = "Say \"Hello PDA\" followed by your request."
                                }
                            } else {
                                activeCallback?.invoke(text)
                            }
                        }
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val partial = matches?.firstOrNull().orEmpty()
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
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            speechRecognizer?.startListening(intent)
        }.onFailure { e ->
            _voiceState.value = VoiceState.IDLE
            _voiceError.value = e.localizedMessage ?: "Failed to start voice input."
        }
    }

    fun stopListening() {
        runCatching { speechRecognizer?.stopListening() }
        if (_voiceState.value == VoiceState.LISTENING_COMMAND ||
            _voiceState.value == VoiceState.LISTENING_WAKE_PHRASE
        ) {
            _voiceState.value = VoiceState.IDLE
        }
    }

    fun speak(text: String, language: AssistantLanguage, speechRate: Float) {
        if (!ttsReady || text.isBlank()) return
        val locale = when (language) {
            AssistantLanguage.URDU -> Locale("ur", "PK")
            AssistantLanguage.ROMAN_URDU -> Locale("en", "PK")
            AssistantLanguage.ENGLISH -> Locale.US
        }
        runCatching {
            textToSpeech?.language = locale
            textToSpeech?.setSpeechRate(speechRate.coerceIn(0.6f, 1.6f))
            _voiceState.value = VoiceState.SPEAKING
            textToSpeech?.speak(
                text.take(3500),
                TextToSpeech.QUEUE_FLUSH,
                null,
                "pda_tts_${System.currentTimeMillis()}"
            )
        }.onFailure {
            _voiceState.value = VoiceState.IDLE
        }
    }

    fun stopSpeaking() {
        runCatching { textToSpeech?.stop() }
        if (_voiceState.value == VoiceState.SPEAKING) {
            _voiceState.value = VoiceState.IDLE
        }
    }

    fun clearError() {
        _voiceError.value = null
    }

    fun release() {
        runCatching { speechRecognizer?.destroy() }
        runCatching { textToSpeech?.shutdown() }
    }
}
