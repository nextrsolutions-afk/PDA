package com.example.core.voice

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.preferences.UserPreferencesRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class WakeServiceState(
    val isRunning: Boolean = false,
    val isPaused: Boolean = false,
    val pauseReason: String? = null,
    val statusText: String = "Inactive",
    val detectorState: WakeWordDetectorState = WakeWordDetectorState.Uninitialized,
    val screenInteractive: Boolean = true,
    val notificationPermissionGranted: Boolean = true,
    val activeEngineName: String = "",
    val isPowerSaveMode: Boolean = false,
    val isDeviceIdleMode: Boolean = false,
    val lastLaunchError: String? = null
)

sealed class HelloPdaEvent {
    data class WakeDetected(val event: WakeWordDetectionEvent) : HelloPdaEvent()
    data class ServiceStateChanged(val state: WakeServiceState) : HelloPdaEvent()
    data class PauseStateChanged(val paused: Boolean, val reason: String?) : HelloPdaEvent()
}

/**
 * Shared wake-word event bus coordinating [HelloPdaWakeService], [VoiceController],
 * [MainActivity], and existing ViewModels with atomic state updates, sanitization, and deduplication.
 */
object HelloPdaBus {
    @Volatile
    private var detectorDeduplicator = WakeEventDeduplicator(windowMs = 2_500L)
    @Volatile
    private var intentDeduplicator = WakeEventDeduplicator(windowMs = 30_000L)

    private val _serviceState = MutableStateFlow(WakeServiceState())
    val serviceState: StateFlow<WakeServiceState> = _serviceState.asStateFlow()

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _lastHeardPhrase = MutableStateFlow("")
    val lastHeardPhrase: StateFlow<String> = _lastHeardPhrase.asStateFlow()

    private val _statusText = MutableStateFlow("Inactive")
    val statusText: StateFlow<String> = _statusText.asStateFlow()

    private val _wakeCommands = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val wakeCommands: SharedFlow<String> = _wakeCommands.asSharedFlow()

    private val _events = MutableSharedFlow<HelloPdaEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<HelloPdaEvent> = _events.asSharedFlow()

    private val _pausedForInAppVoice = MutableStateFlow(false)
    val pausedForInAppVoice: StateFlow<Boolean> = _pausedForInAppVoice.asStateFlow()

    internal fun updateRunning(running: Boolean, status: String) {
        val updated = _serviceState.updateAndGet { current ->
            current.copy(
                isRunning = running,
                isPaused = if (!running) false else current.isPaused,
                pauseReason = if (!running) null else current.pauseReason,
                statusText = status
            )
        }
        _isRunning.value = updated.isRunning
        _statusText.value = updated.statusText
        _events.tryEmit(HelloPdaEvent.ServiceStateChanged(updated))
    }

    internal fun updateServiceState(transform: (WakeServiceState) -> WakeServiceState) {
        val updated = _serviceState.updateAndGet(transform)
        _isRunning.value = updated.isRunning
        _statusText.value = updated.statusText
        _events.tryEmit(HelloPdaEvent.ServiceStateChanged(updated))
    }

    /**
     * Emits a typed [WakeWordDetectionEvent] after sanitizing and deduplicating by event ID,
     * staleness window, and sliding content window. Returns true if emitted, false if suppressed.
     */
    internal fun emitWakeDetection(event: WakeWordDetectionEvent): Boolean {
        val sanitizedEvent = event.copy(
            eventId = WakeCommandSanitizer.sanitizeEventId(event.eventId),
            trailingCommand = WakeCommandSanitizer.sanitizeCommand(event.trailingCommand)
        )
        if (!detectorDeduplicator.shouldAccept(sanitizedEvent)) {
            VoiceDiagnostics.record(
                VoiceComponent.WAKE_BUS,
                VoiceDiagnosticEvent.WAKE_DEDUP_DROPPED,
                state = _serviceState.value.detectorState.javaClass.simpleName,
                detailCode = sanitizedEvent.phrase.name
            )
            return false
        }
        val command = sanitizedEvent.dispatchCommand
        _lastHeardPhrase.value = if (sanitizedEvent.trailingCommand.isNotBlank()) {
            WakeCommandSanitizer.sanitizeCommand(
                "${sanitizedEvent.phrase.phraseText} ${sanitizedEvent.trailingCommand}"
            )
        } else {
            sanitizedEvent.phrase.phraseText
        }
        VoiceDiagnostics.record(
            VoiceComponent.WAKE_BUS,
            VoiceDiagnosticEvent.WAKE_ACCEPTED,
            state = _serviceState.value.detectorState.javaClass.simpleName,
            detailCode = sanitizedEvent.phrase.name
        )
        _events.tryEmit(HelloPdaEvent.WakeDetected(sanitizedEvent))
        _wakeCommands.tryEmit(command)
        return true
    }

    internal fun emitWakeCommand(transcript: String): Boolean {
        val clean = WakeCommandSanitizer.sanitizeCommand(transcript)
        if (!detectorDeduplicator.shouldAcceptCommand(clean)) return false
        _lastHeardPhrase.value = clean
        _wakeCommands.tryEmit(clean)
        return true
    }

    internal fun updateHeard(text: String) {
        _lastHeardPhrase.value = WakeCommandSanitizer.sanitizeCommand(text)
    }

    /**
     * Tracks Activity intent wake events so configuration changes, recreated intents, or missing
     * event IDs never dispatch the same wake command twice within the intent dedup window.
     */
    @JvmOverloads
    fun markWakeEventHandled(eventId: String?, command: String? = null): Boolean {
        val cleanId = WakeCommandSanitizer.sanitizeEventId(eventId)
        if (cleanId.isNotEmpty()) {
            return intentDeduplicator.markEventIdIfNew(cleanId)
        }
        val cleanCmd = WakeCommandSanitizer.sanitizeCommand(command)
        return if (cleanCmd.isNotEmpty()) {
            intentDeduplicator.shouldAcceptCommand(cleanCmd)
        } else {
            false
        }
    }

    @JvmOverloads
    fun setPausedForInAppVoice(paused: Boolean, reason: String? = null) {
        var changed = false
        while (true) {
            val current = _pausedForInAppVoice.value
            if (_pausedForInAppVoice.compareAndSet(current, paused)) {
                changed = current != paused
                break
            }
        }
        if (changed) {
            _events.tryEmit(
                HelloPdaEvent.PauseStateChanged(
                    paused,
                    if (paused) WakeCommandSanitizer.sanitizeCommand(reason).ifBlank { "In-app voice active" } else null
                )
            )
        }
    }

    internal fun resetDeduplicatorsForTesting(
        clock: () -> Long = { System.currentTimeMillis() },
        maxEventAgeMs: Long = WakeEventDeduplicator.DEFAULT_MAX_EVENT_AGE_MS
    ) {
        detectorDeduplicator = WakeEventDeduplicator(
            windowMs = 2_500L,
            maxEventAgeMs = maxEventAgeMs,
            clock = clock
        )
        intentDeduplicator = WakeEventDeduplicator(
            windowMs = 30_000L,
            maxEventAgeMs = maxEventAgeMs,
            clock = clock
        )
    }

    internal fun resetStateForTesting() {
        _serviceState.value = WakeServiceState()
        _isRunning.value = false
        _statusText.value = "Inactive"
        _lastHeardPhrase.value = ""
        _pausedForInAppVoice.value = false
    }
}

/**
 * Explicit opt-in Foreground Service (microphone type) that hosts a local [WakeWordDetector]
 * while displaying a persistent notification with a one-tap Stop action.
 *
 * IMPORTANT: This service intentionally does NOT run Android's SpeechRecognizer in an endless
 * loop. When no local acoustic wake-word engine/model is bundled (see
 * [UnconfiguredLocalWakeWordDetector] and [SherpaOnnxWakeWordDetector]), the service reports
 * `Unavailable` honestly and stops cleanly rather than wasting battery or faking detection.
 */
class HelloPdaWakeService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val startGeneration = AtomicLong(0L)

    private var prefsRepo: UserPreferencesRepository? = null
    private var detector: WakeWordDetector? = null
    private var audioFocusManager: VoiceAudioFocusManager? = null

    private var startJob: Job? = null
    private var detectorStateJob: Job? = null
    private var detectorEventsJob: Job? = null
    private var pauseObserverJob: Job? = null
    private var privacyObserverJob: Job? = null
    private var pendingRetryRunnable: Runnable? = null

    @Volatile
    private var shouldKeepListening = false

    @Volatile
    private var isScreenInteractive = true

    @Volatile
    private var isPowerSaveMode = false

    @Volatile
    private var isDeviceIdleMode = false

    @Volatile
    private var pausedForAudioInterruption = false

    @Volatile
    private var preferredLocaleTag: String = "en-US"

    @Volatile
    private var lastStatusMessage: String = "Inactive"

    private var systemReceiverRegistered = false
    private var foregroundStarted = false
    private var instanceClaimed = false
    private var consecutiveErrors = 0
    private var observedDetectorGeneration = -1L
    private var lastTerminalDetectorState: WakeWordDetectorState? = null
    private var lastActiveEngineName: String = ""

    private val systemStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    isScreenInteractive = false
                    if (shouldKeepListening) {
                        pauseDetector("Paused while screen is off")
                    }
                }
                Intent.ACTION_SCREEN_ON -> {
                    isScreenInteractive = true
                    if (shouldKeepListening) {
                        resumeDetectorIfEligible()
                    }
                }
                PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> {
                    isPowerSaveMode = readPowerSaveMode(this@HelloPdaWakeService)
                    if (shouldKeepListening) {
                        HelloPdaBus.updateServiceState {
                            it.copy(isPowerSaveMode = isPowerSaveMode)
                        }
                        if (isPowerSaveMode) {
                            updateServiceStateAndNotification(
                                isPaused = HelloPdaBus.serviceState.value.isPaused,
                                pauseReason = HelloPdaBus.serviceState.value.pauseReason,
                                status = if (HelloPdaBus.serviceState.value.isPaused) {
                                    HelloPdaBus.serviceState.value.statusText
                                } else {
                                    "${activeListeningMessage(detector?.engineName.orEmpty())} • Battery Saver active"
                                },
                                detectorState = detector?.state?.value ?: WakeWordDetectorState.Uninitialized,
                                engineName = detector?.engineName.orEmpty()
                            )
                        } else {
                            resumeDetectorIfEligible()
                        }
                    }
                }
                PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED -> {
                    isDeviceIdleMode = readDeviceIdleMode(this@HelloPdaWakeService)
                    if (shouldKeepListening) {
                        if (isDeviceIdleMode) {
                            pauseDetector("Paused during device idle (Doze)")
                        } else {
                            resumeDetectorIfEligible()
                        }
                    }
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannels()
        prefsRepo = UserPreferencesRepository(applicationContext)
        refreshPowerState()
        audioFocusManager = VoiceAudioFocusManager(this) { event ->
            mainHandler.post { handleAudioInterruption(event) }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            VoiceDiagnostics.record(
                VoiceComponent.WAKE_SERVICE,
                VoiceDiagnosticEvent.START_REJECTED,
                state = "STOPPED",
                detailCode = "null_intent"
            )
            stopWakeService(statusMessage = NULL_INTENT_STOP_MESSAGE)
            return START_NOT_STICKY
        }

        if (intent.action == ACTION_STOP) {
            stopWakeService(statusMessage = "Stopped")
            return START_NOT_STICKY
        }

        if (!hasAudioPermission(this)) {
            VoiceDiagnostics.record(
                VoiceComponent.WAKE_SERVICE,
                VoiceDiagnosticEvent.PERMISSION_DENIED,
                state = "STOPPED",
                detailCode = "RECORD_AUDIO"
            )
            stopWakeService(statusMessage = "Microphone permission required")
            return START_NOT_STICKY
        }

        // Prevent duplicate competing service instances from launching concurrently.
        if (!instanceClaimed) {
            if (!activeInstanceRunning.compareAndSet(false, true)) {
                HelloPdaBus.updateServiceState {
                    it.copy(statusText = "Wake service is already active")
                }
                stopSelf(startId)
                return START_NOT_STICKY
            }
            instanceClaimed = true
        }

        if (!promoteToForegroundSafely()) {
            stopWakeService(statusMessage = "Could not start microphone foreground service in current app state")
            return START_NOT_STICKY
        }

        refreshPowerState()
        registerSystemReceiverIfNeeded()
        observeInAppVoicePauseIfNeeded()
        observePrivacyLockdownIfNeeded()
        audioFocusManager?.startRouteMonitoring()

        // Idempotent guard: repeated start requests while already listening do not thrash the detector.
        val existingDetector = detector
        if (shouldKeepListening && existingDetector != null &&
            existingDetector.state.value is WakeWordDetectorState.Listening
        ) {
            return START_NOT_STICKY
        }

        val generation = startGeneration.incrementAndGet()
        shouldKeepListening = true
        pausedForAudioInterruption = false
        consecutiveErrors = 0
        lastTerminalDetectorState = null
        lastActiveEngineName = ""
        cancelPendingRetry()
        startJob?.cancel()

        startJob = serviceScope.launch {
            val prefs = runCatching {
                prefsRepo?.preferencesFlow?.first()
            }.getOrNull()
            if (generation != startGeneration.get() || !shouldKeepListening) return@launch
            if (prefs?.masterExternalLockdown == true) {
                mainHandler.post {
                    if (generation != startGeneration.get()) return@post
                    VoiceDiagnostics.record(
                        VoiceComponent.WAKE_SERVICE,
                        VoiceDiagnosticEvent.LOCKDOWN_STOP,
                        state = "STOPPED",
                        detailCode = "on_start"
                    )
                    stopWakeService(statusMessage = LOCKDOWN_STOP_MESSAGE)
                }
                return@launch
            }
            preferredLocaleTag = prefs?.language?.localeTag ?: "en-US"

            val engine = ensureDetectorCreated(generation)
            if (generation != startGeneration.get() || !shouldKeepListening) return@launch
            val config = WakeWordDetectorConfig(localeTag = preferredLocaleTag)
            val initResult = engine.initialize(config)

            mainHandler.post {
                if (generation != startGeneration.get() || !shouldKeepListening) return@post
                if (initResult.isFailure) {
                    val engineState = engine.state.value
                    val reason = when (engineState) {
                        is WakeWordDetectorState.Unavailable -> engineState.reason
                        is WakeWordDetectorState.Error -> engineState.message
                        else -> initResult.exceptionOrNull()?.message ?: "Wake-word engine failed to initialize"
                    }
                    lastStatusMessage = reason
                    HelloPdaBus.updateServiceState {
                        it.copy(
                            isRunning = false,
                            isPaused = false,
                            pauseReason = null,
                            statusText = reason,
                            detectorState = engineState,
                            screenInteractive = isScreenInteractive,
                            notificationPermissionGranted = hasNotificationPermission(this@HelloPdaWakeService),
                            activeEngineName = engine.engineName,
                            isPowerSaveMode = isPowerSaveMode,
                            isDeviceIdleMode = isDeviceIdleMode
                        )
                    }
                    stopWakeService(statusMessage = reason, preserveDetectorState = true)
                    return@post
                }

                if (!hasAudioPermission(this@HelloPdaWakeService)) {
                    VoiceDiagnostics.record(
                        VoiceComponent.WAKE_SERVICE,
                        VoiceDiagnosticEvent.PERMISSION_REVOKED,
                        state = "STOPPED",
                        detailCode = "post_init"
                    )
                    stopWakeService(statusMessage = "Microphone permission revoked; stopped.")
                    return@post
                }
                when {
                    !isScreenInteractive -> pauseDetector("Paused while screen is off")
                    isDeviceIdleMode -> pauseDetector("Paused during device idle (Doze)")
                    HelloPdaBus.pausedForInAppVoice.value -> pauseDetector("Paused for in-app voice input")
                    else -> startDetectorSafely(engine, generation)
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (!shouldKeepListening) {
            stopSelf()
        }
    }

    private fun ensureDetectorCreated(generation: Long): WakeWordDetector {
        detector?.let { existing ->
            if (observedDetectorGeneration != generation) {
                observeDetector(existing, generation)
            }
            return existing
        }
        val created = WakeWordDetectorProvider.create()
        if (generation != startGeneration.get() || !shouldKeepListening) {
            runCatching { created.release() }
            return created
        }
        detector = created
        observeDetector(created, generation)
        return created
    }

    private fun observeDetector(engine: WakeWordDetector, generation: Long) {
        detectorStateJob?.cancel()
        detectorEventsJob?.cancel()
        observedDetectorGeneration = generation

        detectorStateJob = serviceScope.launch {
            engine.state.collect { state ->
                mainHandler.post {
                    if (generation != startGeneration.get() || detector !== engine) return@post
                    handleDetectorStateChanged(engine, state, generation)
                }
            }
        }

        detectorEventsJob = serviceScope.launch {
            engine.detections.collect { event ->
                mainHandler.post {
                    if (generation != startGeneration.get() || detector !== engine) return@post
                    if (!shouldKeepListening || !isScreenInteractive || isDeviceIdleMode ||
                        HelloPdaBus.pausedForInAppVoice.value
                    ) {
                        return@post
                    }
                    if (!hasAudioPermission(this@HelloPdaWakeService)) {
                        stopWakeService("Microphone permission revoked; stopped.")
                        return@post
                    }
                    handleWakeDetection(event)
                }
            }
        }
    }

    private fun handleDetectorStateChanged(
        engine: WakeWordDetector,
        state: WakeWordDetectorState,
        generation: Long
    ) {
        when (state) {
            is WakeWordDetectorState.Listening -> {
                consecutiveErrors = 0
                val status = activeListeningMessage(engine.engineName)
                updateServiceStateAndNotification(
                    isPaused = false,
                    pauseReason = null,
                    status = status,
                    detectorState = state,
                    engineName = engine.engineName
                )
            }
            is WakeWordDetectorState.Paused -> {
                updateServiceStateAndNotification(
                    isPaused = true,
                    pauseReason = state.reason,
                    status = state.reason,
                    detectorState = state,
                    engineName = engine.engineName
                )
            }
            is WakeWordDetectorState.Unavailable -> {
                if (shouldKeepListening) {
                    stopWakeService(statusMessage = state.reason, preserveDetectorState = true)
                }
            }
            is WakeWordDetectorState.Error -> {
                if (!shouldKeepListening) return
                if (state.recoverable) {
                    consecutiveErrors = (consecutiveErrors + 1).coerceAtMost(6)
                    val delayMs = nextBackoffMillis(consecutiveErrors, minDelayMs = 1_000L)
                    updateServiceStateAndNotification(
                        isPaused = true,
                        pauseReason = "Retrying after error",
                        status = "${state.message} (retrying in ${delayMs / 1000L}s)",
                        detectorState = state,
                        engineName = engine.engineName
                    )
                    scheduleRetry(delayMs, generation)
                } else {
                    stopWakeService(statusMessage = state.message, preserveDetectorState = true)
                }
            }
            is WakeWordDetectorState.Uninitialized,
            is WakeWordDetectorState.Initializing,
            is WakeWordDetectorState.Stopped -> {
                HelloPdaBus.updateServiceState {
                    it.copy(detectorState = state, activeEngineName = engine.engineName)
                }
            }
        }
    }

    private fun handleWakeDetection(event: WakeWordDetectionEvent) {
        val sanitizedCommand = WakeCommandSanitizer.sanitizeCommand(event.dispatchCommand)
            .ifBlank { "Hello PDA" }
        val sanitizedEventId = WakeCommandSanitizer.sanitizeEventId(event.eventId)
        val normalizedEvent = event.copy(
            eventId = sanitizedEventId,
            trailingCommand = WakeCommandSanitizer.sanitizeCommand(event.trailingCommand)
        )
        if (!HelloPdaBus.emitWakeDetection(normalizedEvent)) return

        val launch = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_WAKE_COMMAND, sanitizedCommand)
            if (sanitizedEventId.isNotEmpty()) {
                putExtra(EXTRA_WAKE_EVENT_ID, sanitizedEventId)
            }
        }
        val launchResult = runCatching { startActivity(launch) }
        if (launchResult.isFailure) {
            val errorMsg = launchResult.exceptionOrNull()?.localizedMessage
                ?: "Background activity launch blocked by Android; tap notification to open."
            HelloPdaBus.updateServiceState {
                it.copy(lastLaunchError = errorMsg)
            }
            VoiceDiagnostics.record(
                VoiceComponent.WAKE_SERVICE,
                VoiceDiagnosticEvent.BAL_FALLBACK_NOTIFIED,
                state = "RUNNING",
                detailCode = launchResult.exceptionOrNull()?.javaClass?.simpleName ?: "bal_blocked"
            )
            postWakeFallbackNotification(sanitizedCommand, sanitizedEventId)
        } else {
            HelloPdaBus.updateServiceState {
                it.copy(lastLaunchError = null)
            }
        }
    }

    private fun postWakeFallbackNotification(command: String, eventId: String) {
        val openIntent = PendingIntent.getActivity(
            this,
            503,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(EXTRA_WAKE_COMMAND, command)
                if (eventId.isNotEmpty()) {
                    putExtra(EXTRA_WAKE_EVENT_ID, eventId)
                }
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, WAKE_ALERT_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("PDA wake command ready")
            .setContentText(command)
            .setContentIntent(openIntent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_EVENT)
            .setAutoCancel(true)
            .build()
        runCatching {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.notify(FALLBACK_WAKE_NOTIFICATION_ID, notification)
        }
    }

    private fun handleAudioInterruption(event: AudioInterruptionEvent) {
        if (!shouldKeepListening) return
        when (event) {
            AudioInterruptionEvent.FocusLostPermanent,
            AudioInterruptionEvent.FocusLostTransient -> {
                pausedForAudioInterruption = true
                pauseDetector("Paused due to audio interruption")
            }
            AudioInterruptionEvent.FocusGained -> {
                if (pausedForAudioInterruption) {
                    pausedForAudioInterruption = false
                    resumeDetectorIfEligible()
                }
            }
            AudioInterruptionEvent.AudioBecomingNoisy -> {
                updateServiceStateAndNotification(
                    isPaused = HelloPdaBus.serviceState.value.isPaused,
                    pauseReason = HelloPdaBus.serviceState.value.pauseReason,
                    status = "Audio output disconnected; listening route updated",
                    detectorState = detector?.state?.value ?: WakeWordDetectorState.Uninitialized,
                    engineName = detector?.engineName.orEmpty()
                )
            }
            is AudioInterruptionEvent.BluetoothRouteChanged -> {
                val routeText = if (event.connected) {
                    "Bluetooth audio connected; wake listener active"
                } else {
                    "Bluetooth audio disconnected; using available microphone"
                }
                updateServiceStateAndNotification(
                    isPaused = HelloPdaBus.serviceState.value.isPaused,
                    pauseReason = HelloPdaBus.serviceState.value.pauseReason,
                    status = routeText,
                    detectorState = detector?.state?.value ?: WakeWordDetectorState.Uninitialized,
                    engineName = detector?.engineName.orEmpty()
                )
            }
            is AudioInterruptionEvent.HeadsetRouteChanged -> {
                val routeText = if (event.connected) {
                    "Wired headset connected; wake listener active"
                } else {
                    "Wired headset disconnected; using available microphone"
                }
                updateServiceStateAndNotification(
                    isPaused = HelloPdaBus.serviceState.value.isPaused,
                    pauseReason = HelloPdaBus.serviceState.value.pauseReason,
                    status = routeText,
                    detectorState = detector?.state?.value ?: WakeWordDetectorState.Uninitialized,
                    engineName = detector?.engineName.orEmpty()
                )
            }
            AudioInterruptionEvent.FocusLostCanDuck -> Unit
        }
    }

    private fun startDetectorSafely(engine: WakeWordDetector, generation: Long) {
        if (generation != startGeneration.get() || !shouldKeepListening) return
        val result = engine.start()
        if (result.isFailure) {
            val state = engine.state.value
            val msg = result.exceptionOrNull()?.message ?: "Failed to start wake-word detector"
            if (state is WakeWordDetectorState.Error && state.recoverable) {
                consecutiveErrors = (consecutiveErrors + 1).coerceAtMost(6)
                val delayMs = nextBackoffMillis(consecutiveErrors, minDelayMs = 1_000L)
                updateServiceStateAndNotification(
                    isPaused = true,
                    pauseReason = "Retrying after error",
                    status = "$msg (retrying in ${delayMs / 1000L}s)",
                    detectorState = state,
                    engineName = engine.engineName
                )
                scheduleRetry(delayMs, generation)
            } else {
                stopWakeService(statusMessage = msg, preserveDetectorState = true)
            }
        } else {
            consecutiveErrors = 0
            updateServiceStateAndNotification(
                isPaused = false,
                pauseReason = null,
                status = activeListeningMessage(engine.engineName),
                detectorState = engine.state.value,
                engineName = engine.engineName
            )
        }
    }

    private fun pauseDetector(reason: String) {
        cancelPendingRetry()
        runCatching { detector?.pause(reason) }
        updateServiceStateAndNotification(
            isPaused = true,
            pauseReason = reason,
            status = reason,
            detectorState = detector?.state?.value ?: WakeWordDetectorState.Paused(reason),
            engineName = detector?.engineName.orEmpty()
        )
    }

    private fun resumeDetectorIfEligible() {
        if (!shouldKeepListening) return
        if (!hasAudioPermission(this)) {
            stopWakeService("Microphone permission revoked; stopped.")
            return
        }
        if (!isScreenInteractive) {
            pauseDetector("Paused while screen is off")
            return
        }
        if (isDeviceIdleMode) {
            pauseDetector("Paused during device idle (Doze)")
            return
        }
        if (HelloPdaBus.pausedForInAppVoice.value) {
            pauseDetector("Paused for in-app voice input")
            return
        }
        if (pausedForAudioInterruption) {
            pauseDetector("Paused due to audio interruption")
            return
        }
        val engine = detector ?: return
        val res = engine.resume()
        if (res.isFailure) {
            val state = engine.state.value
            val msg = res.exceptionOrNull()?.message ?: "Failed to resume wake-word detector"
            if (state is WakeWordDetectorState.Error && state.recoverable) {
                consecutiveErrors = (consecutiveErrors + 1).coerceAtMost(6)
                scheduleRetry(nextBackoffMillis(consecutiveErrors, minDelayMs = 1_000L), startGeneration.get())
            } else {
                stopWakeService(statusMessage = msg, preserveDetectorState = true)
            }
        } else {
            consecutiveErrors = 0
            updateServiceStateAndNotification(
                isPaused = false,
                pauseReason = null,
                status = activeListeningMessage(engine.engineName),
                detectorState = engine.state.value,
                engineName = engine.engineName
            )
        }
    }

    private fun scheduleRetry(delayMs: Long, generation: Long) {
        cancelPendingRetry()
        if (generation != startGeneration.get() ||
            !shouldKeepListening ||
            !isScreenInteractive ||
            isDeviceIdleMode ||
            HelloPdaBus.pausedForInAppVoice.value
        ) {
            return
        }
        val runnable = Runnable {
            pendingRetryRunnable = null
            if (generation != startGeneration.get()) return@Runnable
            resumeDetectorIfEligible()
        }
        pendingRetryRunnable = runnable
        mainHandler.postDelayed(runnable, delayMs.coerceAtLeast(250L))
    }

    private fun cancelPendingRetry() {
        pendingRetryRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingRetryRunnable = null
    }

    private fun promoteToForegroundSafely(): Boolean {
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else {
            0
        }
        return try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                buildNotification("Starting local wake-word listener..."),
                fgsType
            )
            foregroundStarted = true
            true
        } catch (_: SecurityException) {
            foregroundStarted = false
            false
        } catch (_: IllegalStateException) {
            foregroundStarted = false
            false
        } catch (_: RuntimeException) {
            foregroundStarted = false
            false
        }
    }

    private fun refreshPowerState() {
        isScreenInteractive = readScreenInteractive(this)
        isPowerSaveMode = readPowerSaveMode(this)
        isDeviceIdleMode = readDeviceIdleMode(this)
    }

    private fun registerSystemReceiverIfNeeded() {
        if (systemReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED)
        }
        runCatching {
            ContextCompat.registerReceiver(
                this,
                systemStateReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            systemReceiverRegistered = true
        }
    }

    private fun unregisterSystemReceiver() {
        if (!systemReceiverRegistered) return
        runCatching { unregisterReceiver(systemStateReceiver) }
        systemReceiverRegistered = false
    }

    private fun observeInAppVoicePauseIfNeeded() {
        if (pauseObserverJob?.isActive == true) return
        pauseObserverJob = serviceScope.launch {
            HelloPdaBus.pausedForInAppVoice.collect { paused ->
                mainHandler.post {
                    if (!shouldKeepListening) return@post
                    if (paused) {
                        pauseDetector("Paused for in-app voice input")
                    } else {
                        resumeDetectorIfEligible()
                    }
                }
            }
        }
    }

    private fun observePrivacyLockdownIfNeeded() {
        if (privacyObserverJob?.isActive == true) return
        val repo = prefsRepo ?: return
        privacyObserverJob = serviceScope.launch {
            repo.preferencesFlow.collect { prefs ->
                if (prefs.masterExternalLockdown) {
                    mainHandler.post {
                        if (shouldKeepListening) {
                            VoiceDiagnostics.record(
                                VoiceComponent.WAKE_SERVICE,
                                VoiceDiagnosticEvent.LOCKDOWN_STOP,
                                state = "STOPPED",
                                detailCode = "runtime_observer"
                            )
                            stopWakeService(statusMessage = LOCKDOWN_STOP_MESSAGE)
                        }
                    }
                }
            }
        }
    }

    private fun activeListeningMessage(engineName: String): String {
        val label = if (engineName.isNotBlank()) "[$engineName]" else ""
        val base = "Listening locally for wake phrase ($preferredLocaleTag) $label".trim()
        return if (hasNotificationPermission(this)) {
            base
        } else {
            "$base • Enable notifications to keep indicator visible"
        }
    }

    private fun updateServiceStateAndNotification(
        isPaused: Boolean,
        pauseReason: String?,
        status: String,
        detectorState: WakeWordDetectorState,
        engineName: String
    ) {
        lastStatusMessage = status
        val notifGranted = hasNotificationPermission(this)
        HelloPdaBus.updateServiceState {
            it.copy(
                isRunning = shouldKeepListening,
                isPaused = isPaused,
                pauseReason = pauseReason,
                statusText = status,
                detectorState = detectorState,
                screenInteractive = isScreenInteractive,
                notificationPermissionGranted = notifGranted,
                activeEngineName = engineName,
                isPowerSaveMode = isPowerSaveMode,
                isDeviceIdleMode = isDeviceIdleMode
            )
        }
        if (!foregroundStarted) return
        runCatching {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.notify(NOTIFICATION_ID, buildNotification(status))
        }
    }

    private fun releaseDetector() {
        detectorStateJob?.cancel()
        detectorStateJob = null
        detectorEventsJob?.cancel()
        detectorEventsJob = null
        observedDetectorGeneration = -1L
        val current = detector
        detector = null
        runCatching { current?.stop() }
        runCatching { current?.release() }
    }

    private fun stopWakeService(statusMessage: String, preserveDetectorState: Boolean = false) {
        startGeneration.incrementAndGet()
        shouldKeepListening = false
        pausedForAudioInterruption = false
        consecutiveErrors = 0
        lastStatusMessage = statusMessage
        cancelPendingRetry()
        startJob?.cancel()
        startJob = null
        pauseObserverJob?.cancel()
        pauseObserverJob = null
        privacyObserverJob?.cancel()
        privacyObserverJob = null
        unregisterSystemReceiver()
        mainHandler.removeCallbacksAndMessages(null)
        val lastDetectorState = detector?.state?.value ?: WakeWordDetectorState.Stopped
        val engineName = detector?.engineName.orEmpty().ifBlank { lastActiveEngineName }
        val terminalDetectorState = if (preserveDetectorState) lastDetectorState else WakeWordDetectorState.Stopped
        lastTerminalDetectorState = terminalDetectorState
        lastActiveEngineName = engineName
        releaseDetector()
        runCatching { audioFocusManager?.release() }
        if (instanceClaimed) {
            instanceClaimed = false
            activeInstanceRunning.set(false)
        }
        HelloPdaBus.updateServiceState {
            it.copy(
                isRunning = false,
                isPaused = false,
                pauseReason = null,
                statusText = statusMessage,
                detectorState = terminalDetectorState,
                screenInteractive = isScreenInteractive,
                notificationPermissionGranted = hasNotificationPermission(this),
                activeEngineName = engineName,
                isPowerSaveMode = isPowerSaveMode,
                isDeviceIdleMode = isDeviceIdleMode
            )
        }
        if (foregroundStarted) {
            runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
            foregroundStarted = false
        }
        stopSelf()
    }

    override fun onDestroy() {
        val preserveStatus = if (shouldKeepListening) "Stopped" else lastStatusMessage
        val preserveDetectorState = detector?.state?.value
            ?: lastTerminalDetectorState
            ?: WakeWordDetectorState.Stopped
        val engineName = detector?.engineName.orEmpty().ifBlank { lastActiveEngineName }
        startGeneration.incrementAndGet()
        shouldKeepListening = false
        pausedForAudioInterruption = false
        consecutiveErrors = 0
        cancelPendingRetry()
        startJob?.cancel()
        pauseObserverJob?.cancel()
        privacyObserverJob?.cancel()
        unregisterSystemReceiver()
        mainHandler.removeCallbacksAndMessages(null)
        releaseDetector()
        runCatching { audioFocusManager?.release() }
        serviceScope.cancel()
        if (instanceClaimed) {
            instanceClaimed = false
            activeInstanceRunning.set(false)
        }
        if (foregroundStarted) {
            runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
            foregroundStarted = false
        }
        HelloPdaBus.updateServiceState {
            it.copy(
                isRunning = false,
                isPaused = false,
                pauseReason = null,
                statusText = preserveStatus,
                detectorState = preserveDetectorState,
                screenInteractive = isScreenInteractive,
                isPowerSaveMode = isPowerSaveMode,
                isDeviceIdleMode = isDeviceIdleMode,
                activeEngineName = engineName
            )
        }
        VoiceDiagnostics.record(
            VoiceComponent.WAKE_SERVICE,
            VoiceDiagnosticEvent.DESTROYED,
            state = "STOPPED",
            detailCode = preserveDetectorState.javaClass.simpleName
        )
        super.onDestroy()
    }

    private fun ensureChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val serviceChannel = NotificationChannel(
                CHANNEL_ID,
                "PDA Wake Listener",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Persistent notification shown while Hello PDA background microphone listener is active."
            }
            val alertChannel = NotificationChannel(
                WAKE_ALERT_CHANNEL_ID,
                "PDA Wake Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Fallback notification shown when Android blocks opening PDA after a wake event."
            }
            nm.createNotificationChannel(serviceChannel)
            nm.createNotificationChannel(alertChannel)
        }
    }

    private fun buildNotification(contentText: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            501,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            502,
            Intent(this, HelloPdaWakeService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("PDA Opt-In Voice Listener Active")
            .setContentText(contentText)
            .setContentIntent(openIntent)
            .addAction(0, "Stop", stopIntent)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "pda_wake_service_channel"
        const val WAKE_ALERT_CHANNEL_ID = "pda_wake_alert_channel"
        const val NOTIFICATION_ID = 7701
        const val FALLBACK_WAKE_NOTIFICATION_ID = 7702
        const val ACTION_STOP = "com.example.action.STOP_HELLO_PDA"
        const val EXTRA_WAKE_COMMAND = "extra_wake_command"
        const val EXTRA_WAKE_EVENT_ID = "extra_wake_event_id"
        internal const val LOCKDOWN_STOP_MESSAGE = "Stopped: Master External Lockdown is active."
        internal const val NULL_INTENT_STOP_MESSAGE =
            "Stopped: opt-in microphone listener does not auto-restart after process recreation."
        private const val MAX_BACKOFF_MS = 15_000L

        private val activeInstanceRunning = AtomicBoolean(false)
        private val WAKE_PHRASE_REGEX = Regex("\\b(?:hello|hey|hi)\\s+pda\\b", RegexOption.IGNORE_CASE)

        internal fun isSingleInstanceClaimed(): Boolean = activeInstanceRunning.get()

        internal fun resetInstanceGuardForTesting() {
            activeInstanceRunning.set(false)
        }

        internal fun nextBackoffMillis(consecutiveErrors: Int, minDelayMs: Long = 500L): Long {
            val clampedErrors = consecutiveErrors.coerceIn(1, 6)
            val expDelay = 500L * (1L shl (clampedErrors - 1))
            return maxOf(minDelayMs, expDelay).coerceAtMost(MAX_BACKOFF_MS)
        }

        internal fun hasAudioPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED

        internal fun hasNotificationPermission(context: Context): Boolean =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED

        private fun readScreenInteractive(context: Context): Boolean {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
            return pm.isInteractive
        }

        private fun readPowerSaveMode(context: Context): Boolean {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
            return pm.isPowerSaveMode
        }

        private fun readDeviceIdleMode(context: Context): Boolean {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
            return pm.isDeviceIdleMode
        }

        /**
         * Parses conversational wake phrases ("Hello PDA", "Hey PDA", "Hi PDA") using word
         * boundaries so ordinary mentions like "this pda" or "shahi pda" do not false-trigger.
         * Dedicated local acoustic detection for standalone "PDA"/"PD" runs via [WakeWordDetector].
         */
        fun extractWakeCommand(spoken: String): String? {
            val trimmed = WakeCommandSanitizer.sanitizeCommand(spoken)
            if (trimmed.isEmpty()) return null
            val match = WAKE_PHRASE_REGEX.find(trimmed) ?: return null
            val remainder = trimmed.substring(match.range.last + 1)
                .trim()
                .trimStart(',', ':', ';', '-', '.', '!')
                .trim()
            return remainder.ifBlank { "Hello PDA" }
        }

        fun start(context: Context) {
            VoiceDiagnostics.record(
                VoiceComponent.WAKE_SERVICE,
                VoiceDiagnosticEvent.START_REQUESTED,
                state = if (HelloPdaBus.isRunning.value) "RUNNING" else "STOPPED"
            )
            if (!hasAudioPermission(context)) {
                VoiceDiagnostics.record(
                    VoiceComponent.WAKE_SERVICE,
                    VoiceDiagnosticEvent.PERMISSION_DENIED,
                    state = "STOPPED",
                    detailCode = "RECORD_AUDIO"
                )
                HelloPdaBus.updateRunning(false, "Microphone permission required")
                return
            }
            val availability = WakeWordDetectorProvider.probeAvailability()
            if (!availability.available) {
                val reason = availability.reason ?: UnconfiguredLocalWakeWordDetector.UNAVAILABLE_REASON
                val missing = availability.missingDependency ?: UnconfiguredLocalWakeWordDetector.MISSING_DEPENDENCY_SUMMARY
                VoiceDiagnostics.record(
                    VoiceComponent.WAKE_SERVICE,
                    VoiceDiagnosticEvent.ENGINE_UNAVAILABLE,
                    state = "STOPPED",
                    detailCode = availability.engineName
                )
                HelloPdaBus.updateServiceState {
                    it.copy(
                        isRunning = false,
                        isPaused = false,
                        pauseReason = null,
                        statusText = reason,
                        detectorState = WakeWordDetectorState.Unavailable(
                            reason = reason,
                            missingDependency = missing
                        ),
                        activeEngineName = availability.engineName
                    )
                }
                return
            }
            val intent = Intent(context, HelloPdaWakeService::class.java)
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }.onFailure { err ->
                VoiceDiagnostics.record(
                    VoiceComponent.WAKE_SERVICE,
                    VoiceDiagnosticEvent.START_REJECTED,
                    state = "STOPPED",
                    detailCode = err.javaClass.simpleName
                )
                HelloPdaBus.updateRunning(false, err.localizedMessage ?: "Unable to start wake service")
            }
        }

        fun stop(context: Context) {
            val serviceIntent = Intent(context, HelloPdaWakeService::class.java)
            val stopIntent = Intent(context, HelloPdaWakeService::class.java).apply { action = ACTION_STOP }
            val sent = if (HelloPdaBus.isRunning.value || activeInstanceRunning.get()) {
                runCatching { context.startService(stopIntent) }.isSuccess
            } else {
                false
            }
            if (!sent) {
                val stopped = runCatching { context.stopService(serviceIntent) }.getOrDefault(false)
                if (!stopped && !activeInstanceRunning.get()) {
                    HelloPdaBus.updateRunning(false, "Stopped")
                }
            }
        }
    }
}
