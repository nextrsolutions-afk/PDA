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
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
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

object HelloPdaBus {
    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _lastHeardPhrase = MutableStateFlow("")
    val lastHeardPhrase: StateFlow<String> = _lastHeardPhrase.asStateFlow()

    private val _statusText = MutableStateFlow("Inactive")
    val statusText: StateFlow<String> = _statusText.asStateFlow()

    private val _wakeCommands = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val wakeCommands: SharedFlow<String> = _wakeCommands.asSharedFlow()

    private val _pausedForInAppVoice = MutableStateFlow(false)
    val pausedForInAppVoice: StateFlow<Boolean> = _pausedForInAppVoice.asStateFlow()

    internal fun updateRunning(running: Boolean, status: String) {
        _isRunning.value = running
        _statusText.value = status
    }

    internal fun emitWakeCommand(transcript: String) {
        _lastHeardPhrase.value = transcript
        _wakeCommands.tryEmit(transcript)
    }

    internal fun updateHeard(text: String) {
        _lastHeardPhrase.value = text
    }

    fun setPausedForInAppVoice(paused: Boolean) {
        _pausedForInAppVoice.value = paused
    }
}

/**
 * Explicit opt-in Foreground Service (microphone type) that listens for "Hello PDA"
 * while displaying a persistent notification with a one-tap Stop action.
 * Pauses recognition automatically while the screen is off or in-app voice is active.
 */
class HelloPdaWakeService : Service() {

    private var speechRecognizer: SpeechRecognizer? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var prefsRepo: UserPreferencesRepository? = null
    private var prefsLoadJob: Job? = null
    private var pauseObserverJob: Job? = null
    private var pendingCycleRunnable: Runnable? = null

    @Volatile
    private var shouldKeepListening = false

    @Volatile
    private var isScreenInteractive = true

    @Volatile
    private var preferredLocaleTag: String = "en-US"

    @Volatile
    private var preferOfflineSpeech: Boolean = false

    private var screenReceiverRegistered = false
    private var foregroundStarted = false
    private var cycleGeneration = 0L
    private var consecutiveErrors = 0
    private var fallbackTriedForLocale = false

    private val screenStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    isScreenInteractive = false
                    if (shouldKeepListening) {
                        pauseRecognition("Paused while screen is off")
                    }
                }
                Intent.ACTION_SCREEN_ON -> {
                    isScreenInteractive = true
                    if (shouldKeepListening && !HelloPdaBus.pausedForInAppVoice.value) {
                        consecutiveErrors = 0
                        updateActiveStatusAndNotification(activeListeningMessage())
                        scheduleNextCycle(300L)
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
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopWakeService(statusMessage = "Stopped")
            return START_NOT_STICKY
        }

        if (!hasAudioPermission(this)) {
            HelloPdaBus.updateRunning(false, "Microphone permission required")
            stopWakeService(statusMessage = "Microphone permission required")
            return START_NOT_STICKY
        }

        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            HelloPdaBus.updateRunning(false, "SpeechRecognizer unavailable on this device")
            stopWakeService(statusMessage = "SpeechRecognizer unavailable on this device")
            return START_NOT_STICKY
        }

        if (!promoteToForegroundSafely()) {
            HelloPdaBus.updateRunning(false, "Could not start microphone foreground service in current app state")
            stopSelf()
            return START_NOT_STICKY
        }

        registerScreenReceiverIfNeeded()
        observeInAppVoicePauseIfNeeded()

        shouldKeepListening = true
        consecutiveErrors = 0
        fallbackTriedForLocale = false
        cancelPendingCycle()
        prefsLoadJob?.cancel()

        prefsLoadJob = serviceScope.launch {
            val prefs = runCatching {
                prefsRepo?.preferencesFlow?.first()
            }.getOrNull()
            preferredLocaleTag = prefs?.language?.localeTag ?: "en-US"
            preferOfflineSpeech = prefs?.offlineModeEnabled == true
            mainHandler.post {
                if (!shouldKeepListening) return@post
                if (!isScreenInteractive) {
                    pauseRecognition("Paused while screen is off")
                } else if (HelloPdaBus.pausedForInAppVoice.value) {
                    pauseRecognition("Paused for in-app voice input")
                } else {
                    updateActiveStatusAndNotification(activeListeningMessage())
                    startRecognitionCycle()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun promoteToForegroundSafely(): Boolean {
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else {
            0
        }
        return try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(activeListeningMessage()), fgsType)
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
            HelloPdaBus.pausedForInAppVoice
                .collect { paused ->
                    mainHandler.post {
                        if (!shouldKeepListening) return@post
                        if (paused) {
                            pauseRecognition("Paused for in-app voice input")
                        } else if (!isScreenInteractive) {
                            pauseRecognition("Paused while screen is off")
                        } else {
                            consecutiveErrors = 0
                            updateActiveStatusAndNotification(activeListeningMessage())
                            scheduleNextCycle(300L)
                        }
                    }
                }
        }
    }

    private fun activeListeningMessage(): String {
        val base = "Listening for \"Hey PDA\" / \"Hello PDA\" ($preferredLocaleTag)"
        return if (hasNotificationPermission(this)) {
            base
        } else {
            "$base • Enable notifications to keep indicator visible"
        }
    }

    private fun updateActiveStatusAndNotification(status: String) {
        HelloPdaBus.updateRunning(shouldKeepListening, status)
        if (!foregroundStarted) return
        runCatching {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.notify(NOTIFICATION_ID, buildNotification(status))
        }
    }

    private fun pauseRecognition(reason: String) {
        cycleGeneration++
        cancelPendingCycle()
        destroyRecognizerNow()
        updateActiveStatusAndNotification(reason)
    }

    private fun startRecognitionCycle() {
        if (!shouldKeepListening) return
        cancelPendingCycle()

        if (!hasAudioPermission(this)) {
            stopWakeService(statusMessage = "Microphone permission revoked; stopped.")
            return
        }
        if (!isScreenInteractive) {
            pauseRecognition("Paused while screen is off")
            return
        }
        if (HelloPdaBus.pausedForInAppVoice.value) {
            pauseRecognition("Paused for in-app voice input")
            return
        }

        val myGeneration = ++cycleGeneration
        destroyRecognizerNow()

        runCatching {
            val recognizer = SpeechRecognizer.createSpeechRecognizer(this)
            speechRecognizer = recognizer
            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit

                override fun onPartialResults(partialResults: Bundle?) {
                    if (myGeneration != cycleGeneration || !shouldKeepListening) return
                    val partial = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        .orEmpty()
                    if (partial.isNotBlank()) HelloPdaBus.updateHeard(partial)
                }

                override fun onResults(results: Bundle?) {
                    if (myGeneration != cycleGeneration || !shouldKeepListening) return
                    consecutiveErrors = 0
                    val spoken = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        .orEmpty()
                    destroyRecognizerNow()
                    handleSpokenPhrase(spoken)
                    scheduleNextCycle(350L)
                }

                override fun onError(error: Int) {
                    if (myGeneration != cycleGeneration || !shouldKeepListening) return
                    destroyRecognizerNow()

                    when (error) {
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                            stopWakeService(statusMessage = "Microphone permission revoked; stopped.")
                        }
                        SpeechRecognizer.ERROR_NO_MATCH,
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                            // Quiet environment is normal; do not escalate error backoff.
                            scheduleNextCycle(500L)
                        }
                        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> {
                            if (!fallbackTriedForLocale && !preferredLocaleTag.equals("en-US", ignoreCase = true)) {
                                fallbackTriedForLocale = true
                                val previous = preferredLocaleTag
                                preferredLocaleTag = "en-US"
                                updateActiveStatusAndNotification("Offline pack missing for $previous; using en-US")
                                scheduleNextCycle(800L)
                            } else {
                                consecutiveErrors = (consecutiveErrors + 1).coerceAtMost(6)
                                updateActiveStatusAndNotification("Speech language pack unavailable ($preferredLocaleTag)")
                                scheduleNextCycle(nextBackoffMillis(consecutiveErrors, minDelayMs = 10_000L))
                            }
                        }
                        SpeechRecognizer.ERROR_NETWORK,
                        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> {
                            consecutiveErrors = (consecutiveErrors + 1).coerceAtMost(6)
                            updateActiveStatusAndNotification(
                                "OS speech service needs network unless offline pack is downloaded"
                            )
                            scheduleNextCycle(nextBackoffMillis(consecutiveErrors, minDelayMs = 3_000L))
                        }
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                            consecutiveErrors = (consecutiveErrors + 1).coerceAtMost(6)
                            scheduleNextCycle(nextBackoffMillis(consecutiveErrors, minDelayMs = 1_500L))
                        }
                        SpeechRecognizer.ERROR_CLIENT,
                        SpeechRecognizer.ERROR_AUDIO -> {
                            consecutiveErrors = (consecutiveErrors + 1).coerceAtMost(6)
                            scheduleNextCycle(nextBackoffMillis(consecutiveErrors, minDelayMs = 2_000L))
                        }
                        else -> {
                            consecutiveErrors = (consecutiveErrors + 1).coerceAtMost(6)
                            scheduleNextCycle(nextBackoffMillis(consecutiveErrors, minDelayMs = 1_000L))
                        }
                    }
                }
            })

            val recIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, preferredLocaleTag)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, preferredLocaleTag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                if (preferOfflineSpeech) {
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                }
            }
            recognizer.startListening(recIntent)
        }.onFailure { err ->
            destroyRecognizerNow()
            stopWakeService(statusMessage = err.localizedMessage ?: "Voice listener error")
        }
    }

    private fun handleSpokenPhrase(spoken: String) {
        if (spoken.isBlank()) return
        HelloPdaBus.updateHeard(spoken)
        val command = extractWakeCommand(spoken) ?: return
        HelloPdaBus.emitWakeCommand(command)
        val launch = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_WAKE_COMMAND, command)
        }
        runCatching { startActivity(launch) }
    }

    private fun cancelPendingCycle() {
        pendingCycleRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingCycleRunnable = null
    }

    private fun scheduleNextCycle(delayMs: Long) {
        cancelPendingCycle()
        if (!shouldKeepListening || !isScreenInteractive || HelloPdaBus.pausedForInAppVoice.value) return
        val runnable = Runnable {
            pendingCycleRunnable = null
            startRecognitionCycle()
        }
        pendingCycleRunnable = runnable
        mainHandler.postDelayed(runnable, delayMs.coerceAtLeast(100L))
    }

    private fun destroyRecognizerNow() {
        val current = speechRecognizer ?: return
        speechRecognizer = null
        runCatching { current.cancel() }
        runCatching { current.destroy() }
    }

    private fun stopWakeService(statusMessage: String) {
        shouldKeepListening = false
        cycleGeneration++
        consecutiveErrors = 0
        cancelPendingCycle()
        prefsLoadJob?.cancel()
        prefsLoadJob = null
        pauseObserverJob?.cancel()
        pauseObserverJob = null
        unregisterScreenReceiver()
        mainHandler.removeCallbacksAndMessages(null)
        if (Looper.myLooper() == Looper.getMainLooper()) {
            destroyRecognizerNow()
        } else {
            mainHandler.post { destroyRecognizerNow() }
        }
        HelloPdaBus.updateRunning(false, statusMessage)
        if (foregroundStarted) {
            runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
            foregroundStarted = false
        }
        stopSelf()
    }

    override fun onDestroy() {
        val preserveStatus = if (HelloPdaBus.isRunning.value) "Stopped" else HelloPdaBus.statusText.value
        shouldKeepListening = false
        cycleGeneration++
        consecutiveErrors = 0
        cancelPendingCycle()
        prefsLoadJob?.cancel()
        pauseObserverJob?.cancel()
        unregisterScreenReceiver()
        mainHandler.removeCallbacksAndMessages(null)
        serviceScope.cancel()
        destroyRecognizerNow()
        if (foregroundStarted) {
            runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
            foregroundStarted = false
        }
        HelloPdaBus.updateRunning(false, preserveStatus)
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
        private const val MAX_BACKOFF_MS = 15_000L

        private val WAKE_PHRASE_REGEX = Regex("\\b(?:hello|hey|hi)\\s+pda\\b", RegexOption.IGNORE_CASE)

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
            if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                HelloPdaBus.updateRunning(false, "SpeechRecognizer unavailable on this device")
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
                HelloPdaBus.updateRunning(false, "Stopped")
            }
        }
    }
}
