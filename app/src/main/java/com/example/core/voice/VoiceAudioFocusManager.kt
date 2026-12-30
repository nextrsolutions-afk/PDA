package com.example.core.voice

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat

enum class VoiceFocusMode {
    LISTENING,
    SPEAKING
}

sealed class AudioInterruptionEvent {
    data object FocusLostPermanent : AudioInterruptionEvent()
    data object FocusLostTransient : AudioInterruptionEvent()
    data object FocusLostCanDuck : AudioInterruptionEvent()
    data object FocusGained : AudioInterruptionEvent()
    data object AudioBecomingNoisy : AudioInterruptionEvent()
    data class BluetoothRouteChanged(val connected: Boolean) : AudioInterruptionEvent()
    data class HeadsetRouteChanged(val connected: Boolean) : AudioInterruptionEvent()
}

/**
 * Manages Android audio focus, becoming-noisy broadcasts, and Bluetooth/headset route
 * changes for voice listening and TTS playback across API 24+.
 *
 * Open for deterministic unit-test subclassing without requiring a device audio daemon.
 */
open class VoiceAudioFocusManager(
    context: Context,
    private val onInterruption: (AudioInterruptionEvent) -> Unit
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val lock = Any()

    private var activeFocusRequest: AudioFocusRequest? = null
    @Volatile
    private var focusHeld = false
    private var noisyReceiverRegistered = false
    private var deviceCallbackRegistered = false
    @Volatile
    private var released = false

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        val shouldDispatch = synchronized(lock) {
            if (released) {
                false
            } else {
                when (focusChange) {
                    AudioManager.AUDIOFOCUS_LOSS -> {
                        focusHeld = false
                        activeFocusRequest = null
                        true
                    }
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                        if (focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                            focusHeld = false
                        }
                        true
                    }
                    AudioManager.AUDIOFOCUS_GAIN -> {
                        focusHeld = true
                        true
                    }
                    else -> false
                }
            }
        }
        if (!shouldDispatch) return@OnAudioFocusChangeListener
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> onInterruption(AudioInterruptionEvent.FocusLostPermanent)
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> onInterruption(AudioInterruptionEvent.FocusLostTransient)
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> onInterruption(AudioInterruptionEvent.FocusLostCanDuck)
            AudioManager.AUDIOFOCUS_GAIN -> onInterruption(AudioInterruptionEvent.FocusGained)
        }
    }

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (synchronized(lock) { released }) return
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                onInterruption(AudioInterruptionEvent.AudioBecomingNoisy)
            }
        }
    }

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            if (synchronized(lock) { released } || addedDevices.isNullOrEmpty()) return
            if (addedDevices.any { isBluetoothAudioType(it.type) }) {
                onInterruption(AudioInterruptionEvent.BluetoothRouteChanged(connected = true))
            }
            if (addedDevices.any { isWiredHeadsetType(it.type) }) {
                onInterruption(AudioInterruptionEvent.HeadsetRouteChanged(connected = true))
            }
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            if (synchronized(lock) { released } || removedDevices.isNullOrEmpty()) return
            if (removedDevices.any { isBluetoothAudioType(it.type) }) {
                onInterruption(AudioInterruptionEvent.BluetoothRouteChanged(connected = false))
            }
            if (removedDevices.any { isWiredHeadsetType(it.type) }) {
                onInterruption(AudioInterruptionEvent.HeadsetRouteChanged(connected = false))
            }
        }
    }

    /**
     * Registers becoming-noisy and Bluetooth/headset route monitors without stealing
     * continuous audio focus (appropriate for passive wake-word listening).
     */
    open fun startRouteMonitoring() {
        val am = audioManager ?: return
        synchronized(lock) {
            if (released) return
            registerRouteMonitorsIfNeededLocked(am)
        }
    }

    open fun requestFocus(mode: VoiceFocusMode): Boolean {
        val am = audioManager ?: return false
        val focusGain = when (mode) {
            VoiceFocusMode.LISTENING -> AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE
            VoiceFocusMode.SPEAKING -> AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
        }
        synchronized(lock) {
            if (released) return false
            registerRouteMonitorsIfNeededLocked(am)
            abandonFocusLocked(am)

            val requestResult = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val attrs = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                    val req = AudioFocusRequest.Builder(focusGain)
                        .setAudioAttributes(attrs)
                        .setAcceptsDelayedFocusGain(false)
                        .setOnAudioFocusChangeListener(focusChangeListener, mainHandler)
                        .build()
                    val code = am.requestAudioFocus(req)
                    if (code == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                        activeFocusRequest = req
                    } else {
                        activeFocusRequest = null
                    }
                    code
                } else {
                    @Suppress("DEPRECATION")
                    am.requestAudioFocus(
                        focusChangeListener,
                        AudioManager.STREAM_MUSIC,
                        focusGain
                    )
                }
            }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)

            val granted = requestResult == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            focusHeld = granted
            return granted
        }
    }

    open fun abandonFocus() {
        val am = audioManager ?: return
        synchronized(lock) {
            abandonFocusLocked(am)
        }
    }

    private fun abandonFocusLocked(am: AudioManager) {
        val existingReq = activeFocusRequest
        activeFocusRequest = null
        focusHeld = false
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (existingReq != null) {
                    am.abandonAudioFocusRequest(existingReq)
                }
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(focusChangeListener)
            }
        }
    }

    open fun isFocusHeld(): Boolean = focusHeld

    internal fun isReleasedForTesting(): Boolean = released

    internal fun dispatchFocusChangeForTesting(focusChange: Int) {
        focusChangeListener.onAudioFocusChange(focusChange)
    }

    private fun registerRouteMonitorsIfNeededLocked(am: AudioManager) {
        if (!noisyReceiverRegistered) {
            runCatching {
                ContextCompat.registerReceiver(
                    appContext,
                    noisyReceiver,
                    IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                    ContextCompat.RECEIVER_NOT_EXPORTED
                )
                noisyReceiverRegistered = true
            }
        }
        if (!deviceCallbackRegistered) {
            runCatching {
                am.registerAudioDeviceCallback(audioDeviceCallback, mainHandler)
                deviceCallbackRegistered = true
            }
        }
    }

    open fun release() {
        val unregisterNoisy: Boolean
        val unregisterDevices: Boolean
        synchronized(lock) {
            released = true
            audioManager?.let { abandonFocusLocked(it) }
            unregisterNoisy = noisyReceiverRegistered
            noisyReceiverRegistered = false
            unregisterDevices = deviceCallbackRegistered
            deviceCallbackRegistered = false
        }
        mainHandler.removeCallbacksAndMessages(null)
        if (unregisterNoisy) {
            runCatching { appContext.unregisterReceiver(noisyReceiver) }
        }
        if (unregisterDevices) {
            runCatching { audioManager?.unregisterAudioDeviceCallback(audioDeviceCallback) }
        }
    }

    companion object {
        internal fun isBluetoothAudioType(type: Int): Boolean =
            type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    (type == AudioDeviceInfo.TYPE_BLE_HEADSET || type == AudioDeviceInfo.TYPE_BLE_SPEAKER))

        internal fun isWiredHeadsetType(type: Int): Boolean =
            type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                    (type == AudioDeviceInfo.TYPE_USB_HEADSET || type == AudioDeviceInfo.TYPE_USB_DEVICE))
    }
}
