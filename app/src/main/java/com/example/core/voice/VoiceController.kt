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

class VoiceController(
    context: Context,
    audioFocusFactory: ((Context, (AudioInterruptionEvent) -> Unit) -> VoiceAudioFocusManager)? = null
) {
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

    private val _ttsAvailable = MutableStateFlow(false)
    val ttsAvailable: StateFlow<Boolean> = _ttsAvailable.asStateFlow()

    private val _ttsStatusMessage = MutableStateFlow<String?>(null)
    val ttsStatusMessage: StateFlow<String?> = _ttsStatusMessage.asStateFlow()

    private val _lastInterruption = MutableStateFlow<String?>(null)
    val lastInterruption: StateFlow<String?> = _lastInterruption.asStateFlow()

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
    private var ttsWatchdog: Runnable? = null
    private var wakePhraseMode = false
    private var currentPreferOffline = false

    @Volatile
    private var listeningPauseHeld = false
    @Volatile
    private var speakingPauseHeld = false
    @Volatile
    private var manuallyStopped = false

    private var currentLanguage = AssistantLanguage.ENGLISH
    private var lastSpeechRate = 1.0f
    private var lastSpeechPitch = 1.0f

    private val audioFocusManager: VoiceAudioFocusManager = (audioFocusFactory ?: { ctx, cb ->
        VoiceAudioFocusManager(ctx, cb)
    })(appContext) { event ->
        handleAudioInterruption(event)
    }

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

    private fun updateWakePause(reason: String? = null) {
        val shouldPause = listeningPauseHeld || speakingPauseHeld
        HelloPdaBus.setPausedForInAppVoice(shouldPause, reason)
    }

    internal fun handleAudioInterruption(event: AudioInterruptionEvent) {
        if (released) return
        when (event) {
            AudioInterruptionEvent.FocusLostPermanent,
            AudioInterruptionEvent.FocusLostTransient -> {
                val msg = "Audio focus interrupted by another app."
                _lastInterruption.value = msg
                if (_voiceState.value == VoiceState.SPEAKING) {
                    stopSpeaking()
                }
                if (_voiceState.value == VoiceState.LISTENING_COMMAND ||
                    _voiceState.value == VoiceState.LISTENING_WAKE_PHRASE ||
                    _voiceState.value == VoiceState.PROCESSING
                ) {
                    _voiceError.value = msg
                    cancelListening()
                }
            }
            AudioInterruptionEvent.AudioBecomingNoisy -> {
                val msg = "Audio output disconnected; playback stopped."
                _lastInterruption.value = msg
                if (_voiceState.value == VoiceState.SPEAKING) {
                    stopSpeaking()
                }
            }
            is AudioInterruptionEvent.BluetoothRouteChanged -> {
                if (!event.connected) {
                    val msg = "Bluetooth audio disconnected."
                    _lastInterruption.value = msg
                    if (_voiceState.value == VoiceState.SPEAKING) {
                        stopSpeaking()
                    }
                }
            }
            is AudioInterruptionEvent.HeadsetRouteChanged -> {
                if (!event.connected && _voiceState.value == VoiceState.SPEAKING) {
                    _lastInterruption.value = "Headset disconnected; playback stopped."
                    stopSpeaking()
                }
            }
            AudioInterruptionEvent.FocusLostCanDuck,
            AudioInterruptionEvent.FocusGained -> Unit
        }
    }

    private fun initTts() {
        runCatching {
            val instance = TextToSpeech(appContext) { status ->
                if (released) {
                    ttsReady = false
                    _ttsAvailable.value = false
                    runCatching { textToSpeech?.shutdown() }
                    textToSpeech = null
                    return@TextToSpeech
                }
                val ok = status == TextToSpeech.SUCCESS
                ttsReady = ok
                _ttsAvailable.value = ok
                _ttsStatusMessage.value = if (ok) {
                    null
                } else {
                    "Text-to-Speech engine unavailable (status $status)."
                }
                if (!ok) return@TextToSpeech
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
                        onUtteranceError(utteranceId, "Text-to-Speech playback failed.")
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        onUtteranceError(utteranceId, "Text-to-Speech error ($errorCode).")
                    }
                })
            }
            if (released) {
                runCatching { instance.shutdown() }
            } else {
                textToSpeech = instance
            }
        }.onFailure { err ->
            ttsReady = false
            _ttsAvailable.value = false
            _ttsStatusMessage.value = err.localizedMessage ?: "Text-to-Speech initialization failed."
        }
    }

    private fun onUtteranceError(utteranceId: String?, message: String) {
        val cb = completeUtteranceIfActive(utteranceId) ?: return
        _ttsStatusMessage.value = message
        cb.invoke()
    }

    private fun isActiveUtterance(utteranceId: String?): Boolean = synchronized(ttsLock) {
        utteranceId != null && utteranceId == activeUtteranceId
    }

    private fun clearTtsWatchdog() {
        ttsWatchdog?.let { mainHandler.removeCallbacks(it) }
        ttsWatchdog = null
    }

    private fun scheduleTtsWatchdog(utteranceId: String, textLength: Int) {
        clearTtsWatchdog()
        val timeoutMs = computeTtsTimeoutMillis(textLength)
        val runnable = Runnable {
            ttsWatchdog = null
            if (released || !isActiveUtterance(utteranceId)) return@Runnable
            runCatching { textToSpeech?.stop() }
            _ttsStatusMessage.value = "Text-to-Speech timed out."
            completeUtteranceIfActive(utteranceId)?.invoke()
        }
        ttsWatchdog = runnable
        mainHandler.postDelayed(runnable, timeoutMs)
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
        clearTtsWatchdog()
        speakingPauseHeld = false
        updateWakePause()
        if (!listeningPauseHeld) {
            audioFocusManager.abandonFocus()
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
            listeningPauseHeld = false
            updateWakePause()
            if (!speakingPauseHeld) audioFocusManager.abandonFocus()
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

    private fun releaseListeningResources() {
        destroyRecognizerNow()
        listeningPauseHeld = false
        updateWakePause()
        if (!speakingPauseHeld) {
            audioFocusManager.abandonFocus()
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
        if (released) return
        _voiceError.value = null
        _lastInterruption.value = null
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
            listeningPauseHeld = true
            updateWakePause("In-app speech recognition active")
            audioFocusManager.requestFocus(VoiceFocusMode.LISTENING)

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
                        releaseListeningResources()
                        _rmsLevel.value = 0f
                        _voiceState.value = VoiceState.IDLE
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
                        releaseListeningResources()
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val text = matches?.firstOrNull().orEmpty().trim()
                        _rmsLevel.value = 0f
                        _voiceState.value = VoiceState.IDLE
                        _partialTranscript.value = ""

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
                releaseListeningResources()
                _rmsLevel.value = 0f
                _voiceState.value = VoiceState.IDLE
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
            releaseListeningResources()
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
            releaseListeningResources()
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
            if (!ttsReady && !released && text.isNotBlank()) {
                _ttsStatusMessage.value = _ttsStatusMessage.value ?: "Text-to-Speech is not ready."
            }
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
        _ttsStatusMessage.value = null

        val utteranceId = "pda_tts_${utteranceCounter.incrementAndGet()}"
        synchronized(ttsLock) {
            activeUtteranceId = utteranceId
            onSpeechFinishedCallback = onComplete
        }
        speakingPauseHeld = true
        updateWakePause("Assistant speaking (TTS)")
        audioFocusManager.requestFocus(VoiceFocusMode.SPEAKING)
        scheduleTtsWatchdog(utteranceId, cleanText.length)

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
                    _ttsStatusMessage.value = "Text-to-Speech engine refused utterance."
                    completeUtteranceIfActive(utteranceId)?.invoke()
                }
            } else {
                completeUtteranceIfActive(utteranceId)?.invoke()
            }
        }.onFailure { err ->
            _ttsStatusMessage.value = err.localizedMessage ?: "Text-to-Speech playback failed."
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
        cancelSpeaking()
    }

    /** Stops TTS cleanly and clears pending callbacks. */
    fun stopSpeaking() {
        synchronized(ttsLock) {
            activeUtteranceId = null
            onSpeechFinishedCallback = null
        }
        clearTtsWatchdog()
        runCatching { textToSpeech?.stop() }
        speakingPauseHeld = false
        updateWakePause()
        if (!listeningPauseHeld) {
            audioFocusManager.abandonFocus()
        }
        if (_voiceState.value == VoiceState.SPEAKING) {
            _voiceState.value = VoiceState.IDLE
        }
    }

    /** Explicitly cancels TTS and clears transient status messages. */
    fun cancelSpeaking() {
        stopSpeaking()
        _ttsStatusMessage.value = null
    }

    fun clearError() {
        _voiceError.value = null
        _lastInterruption.value = null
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
        _ttsAvailable.value = false
        clearProcessingWatchdog()
        clearTtsWatchdog()
        mainHandler.removeCallbacksAndMessages(null)
        _rmsLevel.value = 0f
        _voiceState.value = VoiceState.IDLE
        listeningPauseHeld = false
        speakingPauseHeld = false
        updateWakePause()
        audioFocusManager.release()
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
        private const val TTS_MIN_TIMEOUT_MS = 15_000L
        private const val TTS_MAX_TIMEOUT_MS = 60_000L
        private val WAKE_PHRASE_REGEX = Regex("\\b(?:hello|hey|hi)\\s+pda\\b", RegexOption.IGNORE_CASE)

        internal fun computeTtsTimeoutMillis(textLength: Int): Long {
            val estimatedMs = 10_000L + (textLength.coerceAtLeast(0) * 90L)
            return estimatedMs.coerceIn(TTS_MIN_TIMEOUT_MS, TTS_MAX_TIMEOUT_MS)
        }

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
