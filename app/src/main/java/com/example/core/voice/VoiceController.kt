package com.example.core.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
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
import java.util.concurrent.atomic.AtomicLong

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
    @Volatile
    private var ttsReady = false
    @Volatile
    private var released = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val sessionCounter = AtomicLong(0L)
    private val utteranceCounter = AtomicLong(0L)
    private val ttsLock = Any()

    private var activeUtteranceId: String? = null
    private var activeCallback: ((String) -> Unit)? = null
    private var activeErrorCallback: ((String) -> Unit)? = null
    private var onSpeechFinishedCallback: (() -> Unit)? = null
    private var processingWatchdog: Runnable? = null
    private var wakePhraseMode = false
    private var currentPreferOffline = false
    private var ownsWakePause = false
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
            val instance = TextToSpeech(appContext) { status ->
                if (released) {
                    ttsReady = false
                    runCatching { textToSpeech?.shutdown() }
                    textToSpeech = null
                    return@TextToSpeech
                }
                ttsReady = status == TextToSpeech.SUCCESS
                textToSpeech?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        if (released || !isActiveUtterance(utteranceId)) return
                        _voiceState.value = VoiceState.SPEAKING
                    }

                    override fun onDone(utteranceId: String?) {
                        val cb = completeUtteranceIfActive(utteranceId) ?: return
                        cb.invoke()
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        completeUtteranceIfActive(utteranceId)
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        completeUtteranceIfActive(utteranceId)
                    }
                })
            }
            if (released) {
                runCatching { instance.shutdown() }
            } else {
                textToSpeech = instance
            }
        }
    }

    private fun isActiveUtterance(utteranceId: String?): Boolean = synchronized(ttsLock) {
        utteranceId != null && utteranceId == activeUtteranceId
    }

    private fun completeUtteranceIfActive(utteranceId: String?): (() -> Unit)? {
        val cb: (() -> Unit)? = synchronized(ttsLock) {
            if (utteranceId == null || utteranceId != activeUtteranceId) {
                return null
            }
            activeUtteranceId = null
            val pending = onSpeechFinishedCallback
            onSpeechFinishedCallback = null
            pending
        }
        if (_voiceState.value == VoiceState.SPEAKING) {
            _voiceState.value = VoiceState.IDLE
        }
        return cb
    }

    private fun clearProcessingWatchdog() {
        processingWatchdog?.let { mainHandler.removeCallbacks(it) }
        processingWatchdog = null
    }

    private fun scheduleProcessingWatchdog(sessionId: Long) {
        clearProcessingWatchdog()
        val runnable = Runnable {
            processingWatchdog = null
            if (released || sessionId != sessionCounter.get()) return@Runnable
            if (_voiceState.value != VoiceState.PROCESSING) return@Runnable
            destroyRecognizerNow()
            _rmsLevel.value = 0f
            _voiceState.value = VoiceState.IDLE
            releasePauseIfOwned()
            val errCb = activeErrorCallback
            activeCallback = null
            activeErrorCallback = null
            val msg = "Speech processing timed out. Please try again."
            _voiceError.value = msg
            errCb?.invoke(msg)
        }
        processingWatchdog = runnable
        mainHandler.postDelayed(runnable, PROCESSING_TIMEOUT_MS)
    }

    private fun destroyRecognizerNow() {
        clearProcessingWatchdog()
        val current = speechRecognizer ?: return
        speechRecognizer = null
        runCatching { current.cancel() }
        runCatching { current.destroy() }
    }

    private fun acquirePauseForInAppVoice() {
        ownsWakePause = true
        HelloPdaBus.setPausedForInAppVoice(true)
    }

    private fun releasePauseIfOwned() {
        if (!ownsWakePause) return
        ownsWakePause = false
        HelloPdaBus.setPausedForInAppVoice(false)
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
        if (released) return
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

        val sessionId = sessionCounter.incrementAndGet()
        manuallyStopped = false

        runOnMain {
            if (released || sessionId != sessionCounter.get()) return@runOnMain
            interruptSpeech()
            acquirePauseForInAppVoice()

            wakePhraseMode = wakePhraseOnly
            currentPreferOffline = preferOffline
            currentLanguage = language
            activeCallback = onFinalTranscript
            activeErrorCallback = onError
            _partialTranscript.value = ""
            _lastFinalTranscript.value = ""
            _rmsLevel.value = 0f

            runCatching {
                destroyRecognizerNow()
                val recognizer = SpeechRecognizer.createSpeechRecognizer(appContext)
                speechRecognizer = recognizer
                recognizer.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        if (released || sessionId != sessionCounter.get()) return
                        _voiceState.value = if (wakePhraseMode) {
                            VoiceState.LISTENING_WAKE_PHRASE
                        } else {
                            VoiceState.LISTENING_COMMAND
                        }
                    }

                    override fun onBeginningOfSpeech() = Unit

                    override fun onRmsChanged(rmsdB: Float) {
                        if (released || sessionId != sessionCounter.get()) return
                        // Normalize typical speech RMS (-2..12 dB) into 0f..1f for animated bars
                        _rmsLevel.value = ((rmsdB + 2f) / 14f).coerceIn(0f, 1f)
                    }

                    override fun onBufferReceived(buffer: ByteArray?) = Unit

                    override fun onEndOfSpeech() {
                        if (released || sessionId != sessionCounter.get()) return
                        _rmsLevel.value = 0f
                        _voiceState.value = VoiceState.PROCESSING
                        scheduleProcessingWatchdog(sessionId)
                    }

                    override fun onError(error: Int) {
                        if (released || sessionId != sessionCounter.get()) return
                        destroyRecognizerNow()
                        _rmsLevel.value = 0f
                        _voiceState.value = VoiceState.IDLE
                        releasePauseIfOwned()
                        if (manuallyStopped) {
                            activeCallback = null
                            activeErrorCallback = null
                            return
                        }
                        val msg = mapSpeechError(error, language.label)
                        val errCb = activeErrorCallback
                        val wasWakePhrase = wakePhraseMode
                        activeCallback = null
                        activeErrorCallback = null
                        if (!wasWakePhrase) {
                            _voiceError.value = msg
                            errCb?.invoke(msg)
                        }
                    }

                    override fun onResults(results: Bundle?) {
                        if (released || sessionId != sessionCounter.get()) return
                        destroyRecognizerNow()
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val text = matches?.firstOrNull().orEmpty().trim()
                        _rmsLevel.value = 0f
                        _voiceState.value = VoiceState.IDLE
                        _partialTranscript.value = ""
                        releasePauseIfOwned()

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
                        val wasWakePhrase = wakePhraseMode
                        if (text.isNotEmpty()) {
                            _lastFinalTranscript.value = text
                            if (wasWakePhrase) {
                                val match = WAKE_PHRASE_REGEX.find(text)
                                if (match != null) {
                                    val stripped = text.substring(match.range.last + 1)
                                        .trim()
                                        .trimStart(',', ':', ';', '-', '.', '!')
                                        .trim()
                                    if (stripped.isNotEmpty()) {
                                        activeCallback = null
                                        activeErrorCallback = null
                                        cb?.invoke(stripped)
                                    } else {
                                        val followupSessionId = sessionCounter.get()
                                        val langSnapshot = currentLanguage
                                        val offlineSnapshot = currentPreferOffline
                                        mainHandler.post {
                                            if (released || manuallyStopped || followupSessionId != sessionCounter.get()) {
                                                return@post
                                            }
                                            startListening(
                                                language = langSnapshot,
                                                wakePhraseOnly = false,
                                                preferOffline = offlineSnapshot,
                                                onError = errCb,
                                                onFinalTranscript = onFinalTranscript
                                            )
                                        }
                                    }
                                } else {
                                    activeCallback = null
                                    activeErrorCallback = null
                                    val msg = "Say \"Hey PDA\" or \"Hello PDA\" followed by your request."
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
                            if (!wasWakePhrase) {
                                val msg = "Empty transcription. Please speak again."
                                _voiceError.value = msg
                                errCb?.invoke(msg)
                            }
                        }
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        if (released || sessionId != sessionCounter.get()) return
                        val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val partial = matches?.firstOrNull().orEmpty()
                        if (partial.isNotBlank()) {
                            _partialTranscript.value = partial
                        }
                    }

                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                })

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, language.localeTag)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, language.localeTag)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                    if (preferOffline) {
                        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                    }
                }
                recognizer.startListening(intent)
            }.onFailure { e ->
                destroyRecognizerNow()
                _rmsLevel.value = 0f
                _voiceState.value = VoiceState.IDLE
                releasePauseIfOwned()
                val errCb = activeErrorCallback
                activeCallback = null
                activeErrorCallback = null
                val msg = e.localizedMessage ?: "Failed to start voice input."
                _voiceError.value = msg
                errCb?.invoke(msg)
            }
        }
    }

    /**
     * Stops active listening and preserves any partial transcript captured so far.
     */
    fun stopListening() {
        manuallyStopped = true
        sessionCounter.incrementAndGet()
        val pendingPartial = _partialTranscript.value.trim()
        if (_lastFinalTranscript.value.isBlank() && pendingPartial.isNotEmpty()) {
            _lastFinalTranscript.value = pendingPartial
        }
        activeCallback = null
        activeErrorCallback = null
        wakePhraseMode = false
        _rmsLevel.value = 0f
        if (_voiceState.value == VoiceState.LISTENING_COMMAND ||
            _voiceState.value == VoiceState.LISTENING_WAKE_PHRASE ||
            _voiceState.value == VoiceState.PROCESSING
        ) {
            _voiceState.value = VoiceState.IDLE
        }
        runOnMain {
            runCatching { speechRecognizer?.stopListening() }
            destroyRecognizerNow()
            releasePauseIfOwned()
        }
    }

    /**
     * Explicitly cancels active listening and discards any partial transcript.
     */
    fun cancelListening() {
        manuallyStopped = true
        sessionCounter.incrementAndGet()
        activeCallback = null
        activeErrorCallback = null
        wakePhraseMode = false
        _partialTranscript.value = ""
        _rmsLevel.value = 0f
        if (_voiceState.value == VoiceState.LISTENING_COMMAND ||
            _voiceState.value == VoiceState.LISTENING_WAKE_PHRASE ||
            _voiceState.value == VoiceState.PROCESSING
        ) {
            _voiceState.value = VoiceState.IDLE
        }
        runOnMain {
            destroyRecognizerNow()
            releasePauseIfOwned()
        }
    }

    fun speak(
        text: String,
        language: AssistantLanguage,
        speechRate: Float,
        pitch: Float = 1.0f,
        onComplete: (() -> Unit)? = null
    ) {
        if (released || !ttsReady || text.isBlank()) {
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

        val utteranceId = "pda_tts_${utteranceCounter.incrementAndGet()}"
        synchronized(ttsLock) {
            activeUtteranceId = utteranceId
            onSpeechFinishedCallback = onComplete
        }

        val locale = when (language) {
            AssistantLanguage.URDU -> Locale.forLanguageTag("ur-PK")
            AssistantLanguage.ROMAN_URDU -> Locale.forLanguageTag("en-PK")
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
                val result = tts.speak(
                    cleanText,
                    TextToSpeech.QUEUE_FLUSH,
                    null,
                    utteranceId
                )
                if (result == TextToSpeech.ERROR) {
                    completeUtteranceIfActive(utteranceId)?.invoke()
                }
            } else {
                completeUtteranceIfActive(utteranceId)?.invoke()
            }
        }.onFailure {
            completeUtteranceIfActive(utteranceId)?.invoke()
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
        stopSpeaking()
    }

    fun stopSpeaking() {
        synchronized(ttsLock) {
            activeUtteranceId = null
            onSpeechFinishedCallback = null
        }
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
        released = true
        manuallyStopped = true
        sessionCounter.incrementAndGet()
        activeCallback = null
        activeErrorCallback = null
        synchronized(ttsLock) {
            activeUtteranceId = null
            onSpeechFinishedCallback = null
        }
        ttsReady = false
        clearProcessingWatchdog()
        mainHandler.removeCallbacksAndMessages(null)
        _rmsLevel.value = 0f
        _voiceState.value = VoiceState.IDLE
        releasePauseIfOwned()
        runOnMain {
            destroyRecognizerNow()
        }
        val tts = textToSpeech
        textToSpeech = null
        runCatching { tts?.stop() }
        runCatching { tts?.shutdown() }
    }

    companion object {
        private const val PROCESSING_TIMEOUT_MS = 10_000L
        private val WAKE_PHRASE_REGEX = Regex("\\b(?:hello|hey|hi)\\s+pda\\b", RegexOption.IGNORE_CASE)

        internal fun mapSpeechError(error: Int, languageLabel: String): String = when (error) {
            SpeechRecognizer.ERROR_NO_MATCH -> "Didn't catch that. Try speaking clearly."
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Listening timed out. Tap mic to try again."
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission denied."
            SpeechRecognizer.ERROR_AUDIO -> "Audio recording error."
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech recognizer is busy. Wait a moment and retry."
            SpeechRecognizer.ERROR_NETWORK,
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech recognition needs network or an offline Android voice pack for $languageLabel."
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "$languageLabel speech pack is unavailable on this device."
            else -> "Speech recognition error ($error)."
        }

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
