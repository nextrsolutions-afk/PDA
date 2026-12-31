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
import java.util.concurrent.atomic.AtomicBoolean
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
    audioFocusFactory: ((Context, (AudioInterruptionEvent) -> Unit) -> VoiceAudioFocusManager)? = null,
    private val recognizerFactory: ((Context) -> SpeechRecognizer)? = null,
    private val ttsFactory: ((Context, TextToSpeech.OnInitListener) -> TextToSpeech)? = null,
    private val isRecognitionAvailableProvider: ((Context) -> Boolean)? = null,
    private val isOnDeviceRecognitionAvailableProvider: ((Context) -> Boolean)? = null,
    private val ttsInitTimeoutMs: Long = TTS_INIT_TIMEOUT_MS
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

    private val mainHandler = Handler(Looper.getMainLooper())
    private val sessionCounter = AtomicLong(0L)
    private val utteranceCounter = AtomicLong(0L)
    private val stateLock = Any()
    private val ttsLock = Any()

    // Protected by stateLock (SpeechRecognizer itself is strictly main-thread confined).
    private var speechRecognizer: SpeechRecognizer? = null
    private var activeCallback: ((String) -> Unit)? = null
    private var activeErrorCallback: ((String) -> Unit)? = null
    private var activeSessionTerminalFlag: AtomicBoolean? = null
    private var processingWatchdog: Runnable? = null
    private var wakePhraseMode = false
    private var currentPreferOffline = false
    private var currentRequireOnDevice = false
    private var listeningPauseHeld = false
    private var speakingPauseHeld = false
    private var manuallyStopped = false

    // Protected by ttsLock.
    private var textToSpeech: TextToSpeech? = null
    private var ttsInitCompleted = false
    private var ttsListenerAttached = false
    private var ttsInitWatchdog: Runnable? = null
    private var activeUtteranceId: String? = null
    private var onSpeechFinishedCallback: (() -> Unit)? = null
    private var ttsWatchdog: Runnable? = null
    @Volatile
    private var ttsReady = false

    @Volatile
    private var released = false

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
        val shouldPause = synchronized(stateLock) { listeningPauseHeld || speakingPauseHeld }
        HelloPdaBus.setPausedForInAppVoice(shouldPause, reason)
    }

    private fun setListeningPause(held: Boolean, reason: String? = null) {
        synchronized(stateLock) { listeningPauseHeld = held }
        updateWakePause(reason)
    }

    private fun setSpeakingPause(held: Boolean, reason: String? = null) {
        synchronized(stateLock) { speakingPauseHeld = held }
        updateWakePause(reason)
    }

    private fun abandonFocusIfIdle() {
        val stillActive = synchronized(stateLock) { listeningPauseHeld || speakingPauseHeld }
        if (!stillActive) {
            audioFocusManager.abandonFocus()
        }
    }

    internal fun handleAudioInterruption(event: AudioInterruptionEvent) {
        if (released) return
        when (event) {
            AudioInterruptionEvent.FocusLostPermanent,
            AudioInterruptionEvent.FocusLostTransient -> {
                val msg = "Audio focus interrupted by another app."
                _lastInterruption.value = msg
                VoiceDiagnostics.record(
                    VoiceComponent.AUDIO_FOCUS,
                    VoiceDiagnosticEvent.FOCUS_INTERRUPTED,
                    state = _voiceState.value.name,
                    detailCode = event.javaClass.simpleName
                )
                if (_voiceState.value == VoiceState.SPEAKING) {
                    stopSpeaking()
                }
                val currentState = _voiceState.value
                val listeningActive = synchronized(stateLock) {
                    listeningPauseHeld || speechRecognizer != null
                }
                if (listeningActive ||
                    currentState == VoiceState.LISTENING_COMMAND ||
                    currentState == VoiceState.LISTENING_WAKE_PHRASE ||
                    currentState == VoiceState.PROCESSING
                ) {
                    _voiceError.value = msg
                    cancelListening()
                }
            }
            AudioInterruptionEvent.AudioBecomingNoisy -> {
                _lastInterruption.value = "Audio output disconnected; playback stopped."
                if (_voiceState.value == VoiceState.SPEAKING) {
                    stopSpeaking()
                }
            }
            is AudioInterruptionEvent.BluetoothRouteChanged -> {
                if (!event.connected) {
                    _lastInterruption.value = "Bluetooth audio disconnected."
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

    private fun attachUtteranceListener(targetEngine: TextToSpeech) {
        runCatching {
            targetEngine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    if (released || !isActiveUtterance(utteranceId)) return
                    _voiceState.value = VoiceState.SPEAKING
                }

                override fun onDone(utteranceId: String?) {
                    completeUtteranceIfActive(utteranceId)?.invoke()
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
    }

    private fun initTts() {
        var createdInstance: TextToSpeech? = null
        val listener = TextToSpeech.OnInitListener { status ->
            val engineToShutdown: TextToSpeech?
            val shouldConfigureListener: Boolean
            val targetEngine: TextToSpeech?
            val initSuccess = status == TextToSpeech.SUCCESS
            synchronized(ttsLock) {
                ttsInitCompleted = true
                clearTtsInitWatchdogLocked()
                if (released) {
                    ttsReady = false
                    engineToShutdown = textToSpeech ?: createdInstance
                    textToSpeech = null
                    shouldConfigureListener = false
                    targetEngine = null
                } else {
                    ttsReady = initSuccess
                    targetEngine = textToSpeech ?: createdInstance
                    if (textToSpeech == null && createdInstance != null) {
                        textToSpeech = createdInstance
                    }
                    shouldConfigureListener = initSuccess && targetEngine != null && !ttsListenerAttached
                    if (shouldConfigureListener) {
                        ttsListenerAttached = true
                    }
                    engineToShutdown = null
                }
            }
            if (engineToShutdown != null) {
                _ttsAvailable.value = false
                runCatching { engineToShutdown.shutdown() }
                return@OnInitListener
            }
            if (released) {
                _ttsAvailable.value = false
                return@OnInitListener
            }
            if (initSuccess && targetEngine == null) {
                // Synchronous OnInitListener fired inside constructor; constructor completion block
                // below will attach the listener and flip _ttsAvailable once the instance returns.
                return@OnInitListener
            }
            _ttsAvailable.value = initSuccess
            _ttsStatusMessage.value = if (initSuccess) {
                null
            } else {
                "Text-to-Speech engine unavailable (status $status)."
            }
            VoiceDiagnostics.record(
                VoiceComponent.VOICE_CONTROLLER,
                if (initSuccess) VoiceDiagnosticEvent.TTS_READY else VoiceDiagnosticEvent.TTS_UNAVAILABLE,
                state = _voiceState.value.name,
                detailCode = "status_$status"
            )
            if (shouldConfigureListener && targetEngine != null) {
                attachUtteranceListener(targetEngine)
            }
        }

        scheduleTtsInitWatchdog()
        runCatching {
            val instance = (ttsFactory ?: { ctx, initListener -> TextToSpeech(ctx, initListener) })(
                appContext,
                listener
            )
            createdInstance = instance
            var shouldAttachAfterReturn = false
            val shutdownImmediately = synchronized(ttsLock) {
                if (released) {
                    true
                } else {
                    if (textToSpeech == null) {
                        textToSpeech = instance
                    }
                    if (ttsReady && ttsInitCompleted && !ttsListenerAttached) {
                        ttsListenerAttached = true
                        shouldAttachAfterReturn = true
                    }
                    false
                }
            }
            if (shutdownImmediately) {
                runCatching { instance.shutdown() }
            } else if (shouldAttachAfterReturn) {
                attachUtteranceListener(instance)
                _ttsAvailable.value = true
                _ttsStatusMessage.value = null
                VoiceDiagnostics.record(
                    VoiceComponent.VOICE_CONTROLLER,
                    VoiceDiagnosticEvent.TTS_READY,
                    state = _voiceState.value.name,
                    detailCode = "sync_init"
                )
            }
        }.onFailure { err ->
            synchronized(ttsLock) {
                ttsInitCompleted = true
                clearTtsInitWatchdogLocked()
                ttsReady = false
                textToSpeech = null
            }
            _ttsAvailable.value = false
            _ttsStatusMessage.value = err.localizedMessage ?: "Text-to-Speech initialization failed."
        }
    }

    private fun scheduleTtsInitWatchdog() {
        val timeout = ttsInitTimeoutMs.coerceAtLeast(100L)
        val runnable = Runnable {
            val timedOut = synchronized(ttsLock) {
                ttsInitWatchdog = null
                if (released || ttsInitCompleted) {
                    false
                } else {
                    ttsInitCompleted = true
                    ttsReady = false
                    true
                }
            }
            if (timedOut) {
                _ttsAvailable.value = false
                _ttsStatusMessage.value = "Text-to-Speech engine timed out during initialization."
                VoiceDiagnostics.record(
                    VoiceComponent.VOICE_CONTROLLER,
                    VoiceDiagnosticEvent.TTS_INIT_TIMEOUT,
                    state = _voiceState.value.name,
                    detailCode = "init_timeout"
                )
            }
        }
        synchronized(ttsLock) {
            clearTtsInitWatchdogLocked()
            ttsInitWatchdog = runnable
        }
        mainHandler.postDelayed(runnable, timeout)
    }

    private fun clearTtsInitWatchdogLocked() {
        ttsInitWatchdog?.let { mainHandler.removeCallbacks(it) }
        ttsInitWatchdog = null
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
        val toRemove = synchronized(ttsLock) {
            val pending = ttsWatchdog
            ttsWatchdog = null
            pending
        }
        if (toRemove != null) {
            mainHandler.removeCallbacks(toRemove)
        }
    }

    private fun scheduleTtsWatchdog(utteranceId: String, textLength: Int) {
        clearTtsWatchdog()
        val timeoutMs = computeTtsTimeoutMillis(textLength)
        val runnable = Runnable {
            synchronized(ttsLock) { ttsWatchdog = null }
            if (released || !isActiveUtterance(utteranceId)) return@Runnable
            val engine = synchronized(ttsLock) { textToSpeech }
            runCatching { engine?.stop() }
            _ttsStatusMessage.value = "Text-to-Speech timed out."
            VoiceDiagnostics.record(
                VoiceComponent.VOICE_CONTROLLER,
                VoiceDiagnosticEvent.TTS_TIMEOUT,
                state = _voiceState.value.name,
                detailCode = "utterance_timeout"
            )
            completeUtteranceIfActive(utteranceId)?.invoke()
        }
        synchronized(ttsLock) { ttsWatchdog = runnable }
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
        setSpeakingPause(false)
        abandonFocusIfIdle()
        if (_voiceState.value == VoiceState.SPEAKING) {
            _voiceState.value = VoiceState.IDLE
        }
        return cb
    }

    private fun clearProcessingWatchdog() {
        val pending = synchronized(stateLock) {
            val runnable = processingWatchdog
            processingWatchdog = null
            runnable
        }
        if (pending != null) {
            mainHandler.removeCallbacks(pending)
        }
    }

    private fun scheduleProcessingWatchdog(sessionId: Long) {
        clearProcessingWatchdog()
        val runnable = Runnable {
            synchronized(stateLock) { processingWatchdog = null }
            if (released || sessionId != sessionCounter.get()) return@Runnable
            if (_voiceState.value != VoiceState.PROCESSING) return@Runnable
            val errCb = consumeErrorCallbackIfActive(sessionId)
            releaseListeningResourcesOnMain()
            _rmsLevel.value = 0f
            _voiceState.value = VoiceState.IDLE
            val msg = "Speech processing timed out. Please try again."
            _voiceError.value = msg
            errCb?.invoke(msg)
        }
        synchronized(stateLock) { processingWatchdog = runnable }
        mainHandler.postDelayed(runnable, PROCESSING_TIMEOUT_MS)
    }

    private fun consumeSuccessCallbackIfActive(sessionId: Long): ((String) -> Unit)? {
        if (sessionId != sessionCounter.get()) return null
        return synchronized(stateLock) {
            if (sessionId != sessionCounter.get()) return null
            val flag = activeSessionTerminalFlag ?: return null
            if (!flag.compareAndSet(false, true)) return null
            val cb = activeCallback
            activeCallback = null
            activeErrorCallback = null
            activeSessionTerminalFlag = null
            cb
        }
    }

    private fun consumeErrorCallbackIfActive(sessionId: Long): ((String) -> Unit)? {
        if (sessionId != sessionCounter.get()) return null
        return synchronized(stateLock) {
            if (sessionId != sessionCounter.get()) return null
            val flag = activeSessionTerminalFlag ?: return null
            if (!flag.compareAndSet(false, true)) return null
            val cb = activeErrorCallback
            activeCallback = null
            activeErrorCallback = null
            activeSessionTerminalFlag = null
            cb
        }
    }

    private fun clearCallbacksIfActive(sessionId: Long) {
        synchronized(stateLock) {
            if (sessionId == sessionCounter.get()) {
                activeSessionTerminalFlag?.set(true)
                activeCallback = null
                activeErrorCallback = null
                activeSessionTerminalFlag = null
            }
        }
    }

    private fun destroyRecognizerNowOnMain() {
        clearProcessingWatchdog()
        val current = synchronized(stateLock) {
            val existing = speechRecognizer
            speechRecognizer = null
            existing
        } ?: return
        runCatching { current.cancel() }
        runCatching { current.destroy() }
    }

    private fun releaseListeningResourcesOnMain() {
        destroyRecognizerNowOnMain()
        setListeningPause(false)
        abandonFocusIfIdle()
    }

    fun isSpeechRecognitionAvailable(): Boolean = runCatching {
        (isRecognitionAvailableProvider ?: { ctx -> SpeechRecognizer.isRecognitionAvailable(ctx) })(appContext)
    }.getOrDefault(false)

    fun hasAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

    /**
     * Checks local TTS language pack availability for [language].
     * Returns [TextToSpeech.LANG_AVAILABLE] / `LANG_COUNTRY_AVAILABLE` / `LANG_MISSING_DATA` /
     * `LANG_NOT_SUPPORTED`, or [TextToSpeech.ERROR] when TTS is not ready.
     */
    fun checkTtsLanguageAvailability(language: AssistantLanguage): Int {
        val engine = synchronized(ttsLock) { if (ttsReady && !released) textToSpeech else null }
            ?: return TextToSpeech.ERROR
        return runCatching {
            engine.isLanguageAvailable(toLocale(language))
        }.getOrDefault(TextToSpeech.ERROR)
    }

    /**
     * Reports whether on-device speech recognition is supported on the current Android version.
     * Note: on API < 31 offline availability is determined by the active recognition provider.
     */
    fun isOnDeviceRecognitionAvailable(): Boolean {
        isOnDeviceRecognitionAvailableProvider?.let { provider ->
            return runCatching { provider(appContext) }.getOrDefault(false)
        }
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S) {
            return false
        }
        return runCatching {
            SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext)
        }.getOrDefault(false)
    }

    fun startListening(
        language: AssistantLanguage,
        wakePhraseOnly: Boolean = false,
        preferOffline: Boolean = false,
        requireOnDevice: Boolean = false,
        onError: ((String) -> Unit)? = null,
        onFinalTranscript: (String) -> Unit
    ) {
        if (released) return
        val calledOnce = AtomicBoolean(false)
        val safeOnError: (String) -> Unit = { msg ->
            if (calledOnce.compareAndSet(false, true)) {
                onError?.invoke(msg)
            }
        }
        val safeOnFinal: (String) -> Unit = { text ->
            if (calledOnce.compareAndSet(false, true)) {
                onFinalTranscript(text)
            }
        }

        _voiceError.value = null
        _lastInterruption.value = null
        if (!hasAudioPermission()) {
            val msg = "Microphone permission is required for voice input."
            _voiceError.value = msg
            VoiceDiagnostics.record(
                VoiceComponent.VOICE_CONTROLLER,
                VoiceDiagnosticEvent.PERMISSION_DENIED,
                state = _voiceState.value.name,
                detailCode = "RECORD_AUDIO"
            )
            safeOnError(msg)
            return
        }
        if (requireOnDevice && !isOnDeviceRecognitionAvailable()) {
            val msg = "External lockdown or Local Private Mode blocks cloud speech recognition, " +
                "and on-device recognition is unavailable on this device."
            _voiceError.value = msg
            VoiceDiagnostics.record(
                VoiceComponent.VOICE_CONTROLLER,
                VoiceDiagnosticEvent.ON_DEVICE_REQUIRED_BLOCKED,
                state = _voiceState.value.name,
                detailCode = "on_device_unavailable"
            )
            safeOnError(msg)
            return
        }
        if (!isSpeechRecognitionAvailable()) {
            val msg = "Speech recognition service is not available on this device."
            _voiceError.value = msg
            VoiceDiagnostics.record(
                VoiceComponent.VOICE_CONTROLLER,
                VoiceDiagnosticEvent.ENGINE_UNAVAILABLE,
                state = _voiceState.value.name,
                detailCode = "speech_service_missing"
            )
            safeOnError(msg)
            return
        }

        val sessionId = sessionCounter.incrementAndGet()
        synchronized(stateLock) {
            manuallyStopped = false
            activeSessionTerminalFlag?.set(true)
            activeCallback = null
            activeErrorCallback = null
            activeSessionTerminalFlag = null
        }

        runOnMain {
            if (released || sessionId != sessionCounter.get()) return@runOnMain
            interruptSpeech()
            destroyRecognizerNowOnMain()

            val focusGranted = audioFocusManager.requestFocus(VoiceFocusMode.LISTENING)
            if (!focusGranted) {
                setListeningPause(false)
                _rmsLevel.value = 0f
                _voiceState.value = VoiceState.IDLE
                val msg = "Audio focus denied by system (another call or media app may be active)."
                _voiceError.value = msg
                _lastInterruption.value = msg
                VoiceDiagnostics.record(
                    VoiceComponent.AUDIO_FOCUS,
                    VoiceDiagnosticEvent.FOCUS_DENIED,
                    state = VoiceState.IDLE.name,
                    detailCode = "LISTENING"
                )
                safeOnError(msg)
                return@runOnMain
            }
            VoiceDiagnostics.record(
                VoiceComponent.VOICE_CONTROLLER,
                VoiceDiagnosticEvent.LISTEN_STARTED,
                state = if (wakePhraseOnly) VoiceState.LISTENING_WAKE_PHRASE.name else VoiceState.LISTENING_COMMAND.name,
                detailCode = if (requireOnDevice) "on_device" else if (preferOffline) "prefer_offline" else "default"
            )

            if (released || sessionId != sessionCounter.get()) {
                abandonFocusIfIdle()
                return@runOnMain
            }

            setListeningPause(true, "In-app speech recognition active")
            synchronized(stateLock) {
                wakePhraseMode = wakePhraseOnly
                currentPreferOffline = preferOffline
                currentRequireOnDevice = requireOnDevice
                currentLanguage = language
                activeCallback = safeOnFinal
                activeErrorCallback = safeOnError
                activeSessionTerminalFlag = calledOnce
            }
            _partialTranscript.value = ""
            _lastFinalTranscript.value = ""
            _rmsLevel.value = 0f

            runCatching {
                val recognizer = (recognizerFactory ?: { ctx -> SpeechRecognizer.createSpeechRecognizer(ctx) })(appContext)
                synchronized(stateLock) {
                    if (released || sessionId != sessionCounter.get()) {
                        runCatching { recognizer.cancel() }
                        runCatching { recognizer.destroy() }
                        return@runCatching
                    }
                    speechRecognizer = recognizer
                }
                recognizer.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        if (released || sessionId != sessionCounter.get()) return
                        val isWake = synchronized(stateLock) { wakePhraseMode }
                        _voiceState.value = if (isWake) {
                            VoiceState.LISTENING_WAKE_PHRASE
                        } else {
                            VoiceState.LISTENING_COMMAND
                        }
                    }

                    override fun onBeginningOfSpeech() = Unit

                    override fun onRmsChanged(rmsdB: Float) {
                        if (released || sessionId != sessionCounter.get()) return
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
                        val (stopped, wasWakePhrase) = synchronized(stateLock) {
                            manuallyStopped to wakePhraseMode
                        }
                        releaseListeningResourcesOnMain()
                        _rmsLevel.value = 0f
                        _voiceState.value = VoiceState.IDLE
                        if (stopped) {
                            clearCallbacksIfActive(sessionId)
                            return
                        }
                        val errCb = consumeErrorCallbackIfActive(sessionId)
                        val msg = mapSpeechError(error, language.label)
                        VoiceDiagnostics.record(
                            VoiceComponent.VOICE_CONTROLLER,
                            VoiceDiagnosticEvent.LISTEN_ERROR,
                            state = VoiceState.IDLE.name,
                            detailCode = "sr_err_$error"
                        )
                        if (shouldPropagateSpeechError(wasWakePhrase, error)) {
                            _voiceError.value = msg
                            errCb?.invoke(msg)
                        }
                    }

                    override fun onResults(results: Bundle?) {
                        if (released || sessionId != sessionCounter.get()) return
                        val snapshot = synchronized(stateLock) {
                            WakeResultSnapshot(
                                manuallyStopped,
                                wakePhraseMode,
                                currentLanguage,
                                currentPreferOffline,
                                currentRequireOnDevice
                            )
                        }
                        val stopped = snapshot.manuallyStopped
                        val wasWakePhrase = snapshot.wasWakePhrase
                        val langSnapshot = snapshot.language
                        val offlineSnapshot = snapshot.preferOffline
                        val requireOnDeviceSnapshot = snapshot.requireOnDevice
                        releaseListeningResourcesOnMain()
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val text = matches?.firstOrNull().orEmpty().trim()
                        _rmsLevel.value = 0f
                        _voiceState.value = VoiceState.IDLE
                        _partialTranscript.value = ""

                        if (stopped) {
                            if (text.isNotEmpty()) {
                                _lastFinalTranscript.value = text
                            }
                            clearCallbacksIfActive(sessionId)
                            return
                        }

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
                                        consumeSuccessCallbackIfActive(sessionId)?.invoke(stripped)
                                    } else {
                                        val followupSessionId = sessionCounter.get()
                                        clearCallbacksIfActive(sessionId)
                                        mainHandler.post {
                                            if (released ||
                                                synchronized(stateLock) { manuallyStopped } ||
                                                followupSessionId != sessionCounter.get()
                                            ) {
                                                return@post
                                            }
                                            startListening(
                                                language = langSnapshot,
                                                wakePhraseOnly = false,
                                                preferOffline = offlineSnapshot,
                                                requireOnDevice = requireOnDeviceSnapshot,
                                                onError = onError,
                                                onFinalTranscript = onFinalTranscript
                                            )
                                        }
                                    }
                                } else {
                                    val errCb = consumeErrorCallbackIfActive(sessionId)
                                    val msg = "Say \"Hey PDA\" or \"Hello PDA\" followed by your request."
                                    _voiceError.value = msg
                                    errCb?.invoke(msg)
                                }
                            } else {
                                consumeSuccessCallbackIfActive(sessionId)?.invoke(text)
                            }
                        } else {
                            val errCb = consumeErrorCallbackIfActive(sessionId)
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
                if (released || sessionId != sessionCounter.get()) {
                    releaseListeningResourcesOnMain()
                    return@runCatching
                }
                recognizer.startListening(intent)
            }.onFailure { e ->
                val errCb = consumeErrorCallbackIfActive(sessionId)
                releaseListeningResourcesOnMain()
                _rmsLevel.value = 0f
                _voiceState.value = VoiceState.IDLE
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
        sessionCounter.incrementAndGet()
        val pendingPartial = _partialTranscript.value.trim()
        if (_lastFinalTranscript.value.isBlank() && pendingPartial.isNotEmpty()) {
            _lastFinalTranscript.value = pendingPartial
        }
        synchronized(stateLock) {
            manuallyStopped = true
            activeSessionTerminalFlag?.set(true)
            activeCallback = null
            activeErrorCallback = null
            activeSessionTerminalFlag = null
            wakePhraseMode = false
            listeningPauseHeld = false
        }
        updateWakePause()
        _rmsLevel.value = 0f
        if (_voiceState.value == VoiceState.LISTENING_COMMAND ||
            _voiceState.value == VoiceState.LISTENING_WAKE_PHRASE ||
            _voiceState.value == VoiceState.PROCESSING
        ) {
            _voiceState.value = VoiceState.IDLE
        }
        VoiceDiagnostics.record(
            VoiceComponent.VOICE_CONTROLLER,
            VoiceDiagnosticEvent.LISTEN_STOPPED,
            state = VoiceState.IDLE.name
        )
        runOnMain {
            val current = synchronized(stateLock) { speechRecognizer }
            runCatching { current?.stopListening() }
            releaseListeningResourcesOnMain()
        }
    }

    /**
     * Explicitly cancels active listening and discards any partial transcript.
     */
    fun cancelListening() {
        sessionCounter.incrementAndGet()
        synchronized(stateLock) {
            manuallyStopped = true
            activeSessionTerminalFlag?.set(true)
            activeCallback = null
            activeErrorCallback = null
            activeSessionTerminalFlag = null
            wakePhraseMode = false
            listeningPauseHeld = false
        }
        updateWakePause()
        _partialTranscript.value = ""
        _rmsLevel.value = 0f
        if (_voiceState.value == VoiceState.LISTENING_COMMAND ||
            _voiceState.value == VoiceState.LISTENING_WAKE_PHRASE ||
            _voiceState.value == VoiceState.PROCESSING
        ) {
            _voiceState.value = VoiceState.IDLE
        }
        VoiceDiagnostics.record(
            VoiceComponent.VOICE_CONTROLLER,
            VoiceDiagnosticEvent.LISTEN_CANCELLED,
            state = VoiceState.IDLE.name
        )
        runOnMain {
            releaseListeningResourcesOnMain()
        }
    }

    fun speak(
        text: String,
        language: AssistantLanguage,
        speechRate: Float,
        pitch: Float = 1.0f,
        onComplete: (() -> Unit)? = null
    ) {
        val completedFlag = AtomicBoolean(false)
        val safeComplete: () -> Unit = {
            if (completedFlag.compareAndSet(false, true)) {
                onComplete?.invoke()
            }
        }
        if (released || !ttsReady || text.isBlank()) {
            if (!ttsReady && !released && text.isNotBlank()) {
                _ttsStatusMessage.value = _ttsStatusMessage.value ?: "Text-to-Speech is not ready."
            }
            safeComplete()
            return
        }
        val cleanText = cleanMarkdownForSpeech(text).take(3500)
        if (cleanText.isBlank()) {
            safeComplete()
            return
        }

        // Never leave SpeechRecognizer capturing PDA's own spoken output when switching to TTS.
        val listeningActive = synchronized(stateLock) {
            listeningPauseHeld || speechRecognizer != null
        }
        if (listeningActive) {
            cancelListening()
        }

        // Request audio focus BEFORE superseding any active utterance or claiming TTS ownership.
        val focusGranted = audioFocusManager.requestFocus(VoiceFocusMode.SPEAKING)
        if (!focusGranted) {
            val msg = "Audio focus denied; speech playback skipped."
            _ttsStatusMessage.value = msg
            _lastInterruption.value = msg
            VoiceDiagnostics.record(
                VoiceComponent.AUDIO_FOCUS,
                VoiceDiagnosticEvent.FOCUS_DENIED,
                state = _voiceState.value.name,
                detailCode = "SPEAKING"
            )
            safeComplete()
            return
        }

        val supersededCallback: (() -> Unit)?
        val utteranceId = "pda_tts_${utteranceCounter.incrementAndGet()}"
        val ttsSnapshot: TextToSpeech?
        synchronized(ttsLock) {
            if (released || !ttsReady || textToSpeech == null) {
                supersededCallback = null
                ttsSnapshot = null
            } else {
                supersededCallback = onSpeechFinishedCallback
                activeUtteranceId = utteranceId
                onSpeechFinishedCallback = safeComplete
                ttsSnapshot = textToSpeech
            }
        }

        // Notify any caller whose utterance was interrupted so it never hangs.
        if (supersededCallback != null) {
            VoiceDiagnostics.record(
                VoiceComponent.VOICE_CONTROLLER,
                VoiceDiagnosticEvent.TTS_SUPERSEDED,
                state = VoiceState.SPEAKING.name
            )
            supersededCallback.invoke()
        }

        if (ttsSnapshot == null) {
            abandonFocusIfIdle()
            safeComplete()
            return
        }

        val (rateSnapshot, pitchSnapshot) = synchronized(stateLock) {
            currentLanguage = language
            val clampedRate = speechRate.coerceIn(0.6f, 1.6f)
            val clampedPitch = pitch.coerceIn(0.7f, 1.4f)
            lastSpeechRate = clampedRate
            lastSpeechPitch = clampedPitch
            speakingPauseHeld = true
            clampedRate to clampedPitch
        }
        updateWakePause("Assistant speaking (TTS)")
        _lastSpokenText.value = cleanText
        _ttsStatusMessage.value = null
        scheduleTtsWatchdog(utteranceId, cleanText.length)

        val locale = toLocale(language)
        runCatching {
            val langStatus = ttsSnapshot.setLanguage(locale)
            if (langStatus == TextToSpeech.LANG_MISSING_DATA ||
                langStatus == TextToSpeech.LANG_NOT_SUPPORTED
            ) {
                ttsSnapshot.setLanguage(Locale.US)
                _ttsStatusMessage.value = "${language.label} TTS voice unavailable; using English fallback."
            }
            ttsSnapshot.setSpeechRate(rateSnapshot)
            ttsSnapshot.setPitch(pitchSnapshot)
            if (!isActiveUtterance(utteranceId)) return@runCatching
            _voiceState.value = VoiceState.SPEAKING
            val result = ttsSnapshot.speak(
                cleanText,
                TextToSpeech.QUEUE_FLUSH,
                null,
                utteranceId
            )
            if (result == TextToSpeech.ERROR) {
                _ttsStatusMessage.value = "Text-to-Speech engine refused utterance."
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

    /** Stops TTS cleanly and invokes any pending completion callback exactly once. */
    fun stopSpeaking() {
        val (ttsSnapshot, pendingCb) = synchronized(ttsLock) {
            val cb = onSpeechFinishedCallback
            activeUtteranceId = null
            onSpeechFinishedCallback = null
            textToSpeech to cb
        }
        clearTtsWatchdog()
        runCatching { ttsSnapshot?.stop() }
        setSpeakingPause(false)
        abandonFocusIfIdle()
        if (_voiceState.value == VoiceState.SPEAKING) {
            _voiceState.value = VoiceState.IDLE
        }
        pendingCb?.invoke()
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

    /** Surfaces a microphone permission denial in UI state and privacy-safe diagnostics. */
    fun reportPermissionDenied(
        message: String = "Microphone permission denied. Allow Microphone in App Settings to use voice input."
    ) {
        _voiceError.value = message
        VoiceDiagnostics.record(
            VoiceComponent.VOICE_CONTROLLER,
            VoiceDiagnosticEvent.PERMISSION_DENIED,
            state = _voiceState.value.name,
            detailCode = "RECORD_AUDIO_PROMPT"
        )
    }

    fun clearTranscripts() {
        _partialTranscript.value = ""
        _lastFinalTranscript.value = ""
    }

    fun release() {
        released = true
        sessionCounter.incrementAndGet()
        synchronized(stateLock) {
            manuallyStopped = true
            activeSessionTerminalFlag?.set(true)
            activeCallback = null
            activeErrorCallback = null
            activeSessionTerminalFlag = null
            listeningPauseHeld = false
            speakingPauseHeld = false
        }
        val (ttsSnapshot, pendingSpeechCb) = synchronized(ttsLock) {
            ttsReady = false
            ttsInitCompleted = true
            clearTtsInitWatchdogLocked()
            val cb = onSpeechFinishedCallback
            activeUtteranceId = null
            onSpeechFinishedCallback = null
            val existing = textToSpeech
            textToSpeech = null
            existing to cb
        }
        _ttsAvailable.value = false
        clearProcessingWatchdog()
        clearTtsWatchdog()
        mainHandler.removeCallbacksAndMessages(null)
        _rmsLevel.value = 0f
        _voiceState.value = VoiceState.IDLE
        updateWakePause()
        audioFocusManager.release()
        runOnMain {
            destroyRecognizerNowOnMain()
        }
        runCatching { ttsSnapshot?.stop() }
        runCatching { ttsSnapshot?.shutdown() }
        VoiceDiagnostics.record(
            VoiceComponent.VOICE_CONTROLLER,
            VoiceDiagnosticEvent.RELEASED,
            state = VoiceState.IDLE.name
        )
        pendingSpeechCb?.invoke()
    }

    private data class WakeResultSnapshot(
        val manuallyStopped: Boolean,
        val wasWakePhrase: Boolean,
        val language: AssistantLanguage,
        val preferOffline: Boolean,
        val requireOnDevice: Boolean
    )

    companion object {
        private const val PROCESSING_TIMEOUT_MS = 10_000L
        const val TTS_INIT_TIMEOUT_MS = 8_000L
        private const val TTS_MIN_TIMEOUT_MS = 15_000L
        private const val TTS_MAX_TIMEOUT_MS = 60_000L
        private val WAKE_PHRASE_REGEX = Regex("\\b(?:hello|hey|hi)\\s+pda\\b", RegexOption.IGNORE_CASE)

        internal fun toLocale(language: AssistantLanguage): Locale = when (language) {
            AssistantLanguage.URDU -> Locale.forLanguageTag("ur-PK")
            AssistantLanguage.ROMAN_URDU -> Locale.forLanguageTag("en-PK")
            AssistantLanguage.ENGLISH -> Locale.US
        }

        internal fun computeTtsTimeoutMillis(textLength: Int): Long {
            val estimatedMs = 10_000L + (textLength.coerceAtLeast(0) * 90L)
            return estimatedMs.coerceIn(TTS_MIN_TIMEOUT_MS, TTS_MAX_TIMEOUT_MS)
        }

        internal fun shouldPropagateSpeechError(wakePhraseMode: Boolean, error: Int): Boolean {
            if (!wakePhraseMode) return true
            return error != SpeechRecognizer.ERROR_NO_MATCH &&
                error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT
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
