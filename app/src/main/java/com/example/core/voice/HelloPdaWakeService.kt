package com.example.core.voice

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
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
 */
class HelloPdaWakeService : Service() {

    private var speechRecognizer: SpeechRecognizer? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var shouldKeepListening = false
    @Volatile
    private var preferredLocaleTag: String = "en-US"
    @Volatile
    private var preferOfflineSpeech: Boolean = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopWakeService()
            return START_NOT_STICKY
        }

        val hasAudio = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasAudio) {
            HelloPdaBus.updateRunning(false, "Microphone permission required")
            stopSelf()
            return START_NOT_STICKY
        }

        if (!SpeechRecognizer.isRecognitionAvailable(this) &&
            !(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && SpeechRecognizer.isOnDeviceRecognitionAvailable(this))) {
            HelloPdaBus.updateRunning(false, "SpeechRecognizer unavailable on this device")
            stopSelf()
            return START_NOT_STICKY
        }

        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), fgsType)
        shouldKeepListening = true
        serviceScope.launch {
            val prefs = runCatching {
                UserPreferencesRepository(applicationContext).preferencesFlow.first()
            }.getOrNull()
            preferredLocaleTag = prefs?.language?.localeTag ?: "en-US"
            preferOfflineSpeech = prefs?.offlineModeEnabled == true
            mainHandler.post {
                if (!shouldKeepListening) return@post
                HelloPdaBus.updateRunning(true, "Listening for Hey PDA / Hey PD / PDA / PD ($preferredLocaleTag; on-device preferred)")
                startRecognitionCycle()
            }
        }
        return START_NOT_STICKY
    }

    private var consecutiveErrors = 0

    private fun startRecognitionCycle() {
        if (!shouldKeepListening) return
        if (HelloPdaBus.pausedForInAppVoice.value) {
            runCatching { speechRecognizer?.destroy() }
            speechRecognizer = null
            scheduleNextCycle(900L)
            return
        }
        runCatching {
            speechRecognizer?.destroy()
            val recognizer = if (
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                SpeechRecognizer.isOnDeviceRecognitionAvailable(this)
            ) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(this)
            } else {
                SpeechRecognizer.createSpeechRecognizer(this)
            }
            speechRecognizer = recognizer
            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit

                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull { it.isNotBlank() }?.trim().orEmpty()
                    if (partial.isNotBlank()) HelloPdaBus.updateHeard(partial)
                }

                override fun onResults(results: Bundle?) {
                    consecutiveErrors = 0
                    val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull { it.isNotBlank() }?.trim().orEmpty()
                    handleSpokenPhrase(spoken)
                    scheduleNextCycle(350L)
                }

                override fun onError(error: Int) {
                    consecutiveErrors = (consecutiveErrors + 1).coerceAtMost(5)
                    val backoffMs = (500L * (1 shl (consecutiveErrors - 1))).coerceAtMost(4000L)
                    when (error) {
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                            HelloPdaBus.updateRunning(false, "Microphone permission revoked; stopped.")
                            stopWakeService()
                        }
                        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> {
                            HelloPdaBus.updateRunning(true, "Offline pack missing for $preferredLocaleTag; using en-US")
                            preferredLocaleTag = "en-US"
                            scheduleNextCycle(700L)
                        }
                        SpeechRecognizer.ERROR_NETWORK,
                        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> {
                            HelloPdaBus.updateRunning(
                                true,
                                "OS speech service needs network unless offline pack is downloaded"
                            )
                            scheduleNextCycle(maxOf(2500L, backoffMs))
                        }
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> scheduleNextCycle(maxOf(1200L, backoffMs))
                        else -> scheduleNextCycle(backoffMs)
                    }
                }
            })

            val recIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, preferredLocaleTag)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, preferredLocaleTag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    putStringArrayListExtra(
                        RecognizerIntent.EXTRA_BIASING_STRINGS,
                        arrayListOf(
                            "Hey PDA", "Hello PDA", "Hey PD", "Hello PD",
                            "PDA", "PD", "pee dee", "pee dee ay",
                            "open ChatGPT", "open settings", "battery settings"
                        )
                    )
                }
                // Wake detection should prefer the Android on-device speech provider.
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }
            recognizer.startListening(recIntent)
        }.onFailure {
            HelloPdaBus.updateRunning(false, it.localizedMessage ?: "Voice listener error")
            stopWakeService()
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

    private fun scheduleNextCycle(delayMs: Long) {
        if (!shouldKeepListening) return
        mainHandler.postDelayed({ startRecognitionCycle() }, delayMs)
    }

    private fun stopWakeService() {
        shouldKeepListening = false
        mainHandler.removeCallbacksAndMessages(null)
        mainHandler.post {
            runCatching { speechRecognizer?.cancel() }
            runCatching { speechRecognizer?.destroy() }
            speechRecognizer = null
        }
        HelloPdaBus.updateRunning(false, "Stopped")
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        shouldKeepListening = false
        mainHandler.removeCallbacksAndMessages(null)
        serviceScope.cancel()
        runCatching { speechRecognizer?.cancel() }
        runCatching { speechRecognizer?.destroy() }
        speechRecognizer = null
        HelloPdaBus.updateRunning(false, "Stopped")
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

    private fun buildNotification(): Notification {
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
            .setContentText("Listening for Hey PDA / Hey PD / PDA / PD. Tap Stop to disable.")
            .setContentIntent(openIntent)
            .addAction(0, "Stop", stopIntent)
            .setOngoing(true)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "pda_wake_service_channel"
        const val NOTIFICATION_ID = 7701
        const val ACTION_STOP = "com.example.action.STOP_HELLO_PDA"
        const val EXTRA_WAKE_COMMAND = "extra_wake_command"

        /**
         * Accepts common spoken forms without matching unrelated words such as "PDF".
         * A bare "PD" or "PDA" wakes the assistant and lets it listen for the command next.
         */
        fun extractWakeCommand(spoken: String): String? {
            val trimmed = spoken.trim()
            if (trimmed.isEmpty()) return null
            val pattern = Regex(
                """(?i)(?<![a-z0-9])(?:(?:hey|hello|hi)\\s+)?(?:p\\s*\\.?\\s*d\\s*\\.?\\s*a|pda|pee\\s+dee(?:\\s+ay)?|p\\s*\\.?\\s*d|pd)(?![a-z0-9])"""
            )
            val match = pattern.find(trimmed) ?: return null
            val remainder = trimmed.substring(match.range.last + 1)
                .trim()
                .trimStart(',', ':', ';', '-', '.', '!')
                .trim()
            return remainder.ifBlank { "Hello PDA" }
        }

        fun start(context: Context) {
            val intent = Intent(context, HelloPdaWakeService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, HelloPdaWakeService::class.java).apply { action = ACTION_STOP }
            context.startService(intent)
        }
    }
}
