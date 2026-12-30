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
import android.speech.SpeechRecognizer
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
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

data class WakeServiceState(
    val isRunning: Boolean = false,
    val isPaused: Boolean = false,
    val pauseReason: String? = null,
    val statusText: String = "Inactive",
    val detectorState: WakeWordDetectorState = WakeWordDetectorState.Uninitialized,
    val screenInteractive: Boolean = true,
    val notificationPermissionGranted: Boolean = true,
    val activeEngineName: String = ""
)

sealed class HelloPdaEvent {
    data class WakeDetected(val event: WakeWordDetectionEvent) : HelloPdaEvent()
    data class ServiceStateChanged(val state: WakeServiceState) : HelloPdaEvent()
    data class PauseStateChanged(val paused: Boolean, val reason: String?) : HelloPdaEvent()
}

/**
 * Shared wake-word event bus coordinating [HelloPdaWakeService], [VoiceController],
 * [MainActivity], and existing ViewModels with typed immutable state and deduplication.
 */
object HelloPdaBus {
    private val detectorDeduplicator = WakeEventDeduplicator(windowMs = 2_500L)
    private val intentDeduplicator = WakeEventDeduplicator(windowMs = 30_000L)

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
        _isRunning.value = running
        _statusText.value = status
        val updated = _serviceState.value.copy(
            isRunning = running,
            isPaused = if (!running) false else _serviceState.value.isPaused,
            pauseReason = if (!running) null else _serviceState.value.pauseReason,
            statusText = status
        )
        _serviceState.value = updated
        _events.tryEmit(HelloPdaEvent.ServiceStateChanged(updated))
    }

    internal fun updateServiceState(transform: (WakeServiceState) -> WakeServiceState) {
        val updated = transform(_serviceState.value)
        _serviceState.value = updated
        _isRunning.value = updated.isRunning
        _statusText.value = updated.statusText
        _events.tryEmit(HelloPdaEvent.ServiceStateChanged(updated))
    }

    /**
     * Emits a typed [WakeWordDetectionEvent] after deduplicating by event ID and
     * sliding content window. Returns true if emitted, false if suppressed as duplicate.
     */
    internal fun emitWakeDetection(event: WakeWordDetectionEvent): Boolean {
        if (!detectorDeduplicator.shouldAccept(event)) return false
        val command = event.dispatchCommand
        _lastHeardPhrase.value = if (event.trailingCommand.isNotBlank()) {
            "${event.phrase.phraseText} ${event.trailingCommand.trim()}"
        } else {
            event.phrase.phraseText
        }
        _events.tryEmit(HelloPdaEvent.WakeDetected(event))
        _wakeCommands.tryEmit(command)
        return true
    }

    internal fun emitWakeCommand(transcript: String): Boolean {
        val clean = transcript.trim()
        if (!detectorDeduplicator.shouldAcceptCommand(clean)) return false
        _lastHeardPhrase.value = clean
        _wakeCommands.tryEmit(clean)
        return true
    }

    internal fun updateHeard(text: String) {
        _lastHeardPhrase.value = text
    }

    /**
     * Tracks Activity intent wake event IDs so configuration changes or relaunched intents
     * never dispatch the same wake event twice.
     */
    fun markWakeEventHandled(eventId: String?): Boolean {
        val clean = eventId?.trim().orEmpty()
        if (clean.isEmpty()) return true
        return intentDeduplicator.markEventIdIfNew(clean)
    }

    @JvmOverloads
    fun setPausedForInAppVoice(paused: Boolean, reason: String? = null) {
        val changed = _pausedForInAppVoice.value != paused
        _pausedForInAppVoice.value = paused
        if (changed) {
            _events.tryEmit(HelloPdaEvent.PauseStateChanged(paused, if (paused) reason ?: "In-app voice active" else null))
        }
    }

    internal fun resetDeduplicatorsForTesting() {
        detectorDeduplicator.clear()
        intentDeduplicator.clear()
    }
}

/**
 * Explicit opt-in Foreground Service (microphone type) that hosts a local [WakeWordDetector]
 * while displaying a persistent notification with a one-tap Stop action.
 *
 * IMPORTANT: This service intentionally does NOT run Android's SpeechRecognizer in an endless
 * loop. When no local acoustic wake-word engine/model is bundled (see
 * [UnconfiguredLocalWakeWordDetector]), the service reports `Unavailable` honestly and stops
 * cleanly rather than wasting battery or misrepresenting wake-word capability.
 */
class HelloPdaWakeService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var prefsRepo: UserPreferencesRepository? = null
    private var detector: WakeWordDetector? = null
    private var audioFocusManager: VoiceAudioFocusManager? = null

    private var startJob: Job? = null
    private var detectorStateJob: Job? = null
    private var detectorEventsJob: Job? = null
    private var pauseObserverJob: Job? = null
    private var pendingRetryRunnable: Runnable? = null

    @Volatile
    private var shouldKeepListening = false

    @Volatile
    private var isScreenInteractive = true

    @Volatile
    private var pausedForAudioInterruption = false

    @Volatile
    private var preferredLocaleTag: String = "en-US"

    private var screenReceiverRegistered = false
    private var foregroundStarted = false
    private var instanceClaimed = false
    private var consecutiveErrors = 0

    private val screenStateReceiver = object : BroadcastReceiver() {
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
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        prefsRepo = UserPreferencesRepository(applicationContext)
        isScreenInteractive = readScreenInteractive(this)
        audioFocusManager = VoiceAudioFocusManager(this) { event ->
            mainHandler.post { handleAudioInterruption(event) }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopWakeService(statusMessage = "Stopped")
            return START_NOT_STICKY
        }

        if (!hasAudioPermission(this)) {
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

        registerScreenReceiverIfNeeded()
        observeInAppVoicePauseIfNeeded()

        shouldKeepListening = true
        pausedForAudioInterruption = false
        consecutiveErrors = 0
        cancelPendingRetry()
        startJob?.cancel()

        startJob = serviceScope.launch {
            val prefs = runCatching {
                prefsRepo?.preferencesFlow?.first()
            }.getOrNull()
            preferredLocaleTag = prefs?.language?.localeTag ?: "en-US"

            val engine = ensureDetectorCreated()
            val config = WakeWordDetectorConfig(localeTag = preferredLocaleTag)
            val initResult = engine.initialize(config)

            mainHandler.post {
                if (!shouldKeepListening) return@post
                if (initResult.isFailure) {
                    val engineState = engine.state.value
                    val reason = when (engineState) {
                        is WakeWordDetectorState.Unavailable -> engineState.reason
                        is WakeWordDetectorState.Error -> engineState.message
                        else -> initResult.exceptionOrNull()?.message ?: "Wake-word engine failed to initialize"
                    }
                    HelloPdaBus.updateServiceState {
                        it.copy(
                            isRunning = false,
                            isPaused = false,
                            pauseReason = null,
                            statusText = reason,
                            detectorState = engineState,
                            screenInteractive = isScreenInteractive,
                            notificationPermissionGranted = hasNotificationPermission(this@HelloPdaWakeService),
                            activeEngineName = engine.engineName
                        )
                    }
                    stopWakeService(statusMessage = reason, preserveDetectorState = true)
                    return@post
                }

                if (!hasAudioPermission(this@HelloPdaWakeService)) {
                    stopWakeService(statusMessage = "Microphone permission revoked; stopped.")
                    return@post
                }
                if (!isScreenInteractive) {
                    pauseDetector("Paused while screen is off")
                } else if (HelloPdaBus.pausedForInAppVoice.value) {
                    pauseDetector("Paused for in-app voice input")
                } else {
                    startDetectorSafely(engine)
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun ensureDetectorCreated(): WakeWordDetector {
        detector?.let { return it }
        val created = WakeWordDetectorProvider.create()
        detector = created
        observeDetector(created)
        return created
    }

    private fun observeDetector(engine: WakeWordDetector) {
        detectorStateJob?.cancel()
        detectorEventsJob?.cancel()

        detectorStateJob = serviceScope.launch {
            engine.state.collect { state ->
                mainHandler.post {
                    handleDetectorStateChanged(engine, state)
                }
            }
        }

        detectorEventsJob = serviceScope.launch {
            engine.detections.collect { event ->
                mainHandler.post {
                    if (!shouldKeepListening || !isScreenInteractive || HelloPdaBus.pausedForInAppVoice.value) {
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

    private fun handleDetectorStateChanged(engine: WakeWordDetector, state: WakeWordDetectorState) {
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
                    scheduleRetry(delayMs)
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
        if (!HelloPdaBus.emitWakeDetection(event)) return
        val launch = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_WAKE_COMMAND, event.dispatchCommand)
            putExtra(EXTRA_WAKE_EVENT_ID, event.eventId)
        }
        runCatching { startActivity(launch) }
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
            is AudioInterruptionEvent.BluetoothRouteChanged,
            is AudioInterruptionEvent.HeadsetRouteChanged,
            AudioInterruptionEvent.FocusLostCanDuck -> Unit
        }
    }

    private fun startDetectorSafely(engine: WakeWordDetector) {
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
                scheduleRetry(delayMs)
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
        detector?.pause(reason)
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
                scheduleRetry(nextBackoffMillis(consecutiveErrors, minDelayMs = 1_000L))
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

    private fun scheduleRetry(delayMs: Long) {
        cancelPendingRetry()
        if (!shouldKeepListening || !isScreenInteractive || HelloPdaBus.pausedForInAppVoice.value) return
        val runnable = Runnable {
            pendingRetryRunnable = null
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

    private fun registerScreenReceiverIfNeeded() {
        if (screenReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        runCatching {
            ContextCompat.registerReceiver(
                this,
                screenStateReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            screenReceiverRegistered = true
        }
    }

    private fun unregisterScreenReceiver() {
        if (!screenReceiverRegistered) return
        runCatching { unregisterReceiver(screenStateReceiver) }
        screenReceiverRegistered = false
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
                activeEngineName = engineName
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
        val current = detector
        detector = null
        runCatching { current?.stop() }
        runCatching { current?.release() }
    }

    private fun stopWakeService(statusMessage: String, preserveDetectorState: Boolean = false) {
        shouldKeepListening = false
        pausedForAudioInterruption = false
        consecutiveErrors = 0
        cancelPendingRetry()
        startJob?.cancel()
        startJob = null
        pauseObserverJob?.cancel()
        pauseObserverJob = null
        unregisterScreenReceiver()
        mainHandler.removeCallbacksAndMessages(null)
        val lastDetectorState = detector?.state?.value ?: WakeWordDetectorState.Stopped
        val engineName = detector?.engineName.orEmpty()
        releaseDetector()
        audioFocusManager?.release()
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
                detectorState = if (preserveDetectorState) lastDetectorState else WakeWordDetectorState.Stopped,
                screenInteractive = isScreenInteractive,
                notificationPermissionGranted = hasNotificationPermission(this),
                activeEngineName = engineName
            )
        }
        if (foregroundStarted) {
            runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
            foregroundStarted = false
        }
        stopSelf()
    }

    override fun onDestroy() {
        val preserveStatus = if (HelloPdaBus.isRunning.value) "Stopped" else HelloPdaBus.statusText.value
        val preserveDetectorState = detector?.state?.value ?: WakeWordDetectorState.Stopped
        val engineName = detector?.engineName.orEmpty()
        shouldKeepListening = false
        pausedForAudioInterruption = false
        consecutiveErrors = 0
        cancelPendingRetry()
        startJob?.cancel()
        pauseObserverJob?.cancel()
        unregisterScreenReceiver()
        mainHandler.removeCallbacksAndMessages(null)
        releaseDetector()
        audioFocusManager?.release()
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
                activeEngineName = engineName
            )
        }
        super.onDestroy()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "PDA Wake Listener",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Persistent notification shown while Hello PDA background microphone listener is active."
            }
            nm.createNotificationChannel(channel)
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
        const val NOTIFICATION_ID = 7701
        const val ACTION_STOP = "com.example.action.STOP_HELLO_PDA"
        const val EXTRA_WAKE_COMMAND = "extra_wake_command"
        const val EXTRA_WAKE_EVENT_ID = "extra_wake_event_id"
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

        /**
         * Parses conversational wake phrases ("Hello PDA", "Hey PDA", "Hi PDA") using word
         * boundaries so ordinary mentions like "this pda" or "shahi pda" do not false-trigger.
         * Dedicated local acoustic detection for standalone "PDA"/"PD" runs via [WakeWordDetector].
         */
        fun extractWakeCommand(spoken: String): String? {
            val trimmed = spoken.trim()
            if (trimmed.isEmpty()) return null
            val match = WAKE_PHRASE_REGEX.find(trimmed) ?: return null
            val remainder = trimmed.substring(match.range.last + 1)
                .trim()
                .trimStart(',', ':', ';', '-', '.', '!')
                .trim()
            return remainder.ifBlank { "Hello PDA" }
        }

        fun start(context: Context) {
            if (!hasAudioPermission(context)) {
                HelloPdaBus.updateRunning(false, "Microphone permission required")
                return
            }
            val probe = WakeWordDetectorProvider.create()
            if (probe is UnconfiguredLocalWakeWordDetector) {
                HelloPdaBus.updateServiceState {
                    it.copy(
                        isRunning = false,
                        isPaused = false,
                        pauseReason = null,
                        statusText = UnconfiguredLocalWakeWordDetector.UNAVAILABLE_REASON,
                        detectorState = WakeWordDetectorState.Unavailable(
                            reason = UnconfiguredLocalWakeWordDetector.UNAVAILABLE_REASON,
                            missingDependency = UnconfiguredLocalWakeWordDetector.MISSING_DEPENDENCY_SUMMARY
                        ),
                        activeEngineName = probe.engineName
                    )
                }
                return
            }
            val intent = Intent(context, HelloPdaWakeService::class.java)
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }.onFailure { err ->
                HelloPdaBus.updateRunning(false, err.localizedMessage ?: "Unable to start wake service")
            }
        }

        fun stop(context: Context) {
            val serviceIntent = Intent(context, HelloPdaWakeService::class.java)
            val stopIntent = Intent(context, HelloPdaWakeService::class.java).apply { action = ACTION_STOP }
            val sent = if (HelloPdaBus.isRunning.value) {
                runCatching { context.startService(stopIntent) }.isSuccess
            } else {
                false
            }
            if (!sent) {
                runCatching { context.stopService(serviceIntent) }
                activeInstanceRunning.set(false)
                HelloPdaBus.updateRunning(false, "Stopped")
            }
        }
    }
}
