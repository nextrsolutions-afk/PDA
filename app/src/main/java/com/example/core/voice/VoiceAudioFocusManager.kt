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
 */
class VoiceAudioFocusManager(
    context: Context,
    private val onInterruption: (AudioInterruptionEvent) -> Unit
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var activeFocusRequest: AudioFocusRequest? = null
    private var focusHeld = false
    private var noisyReceiverRegistered = false
    private var deviceCallbackRegistered = false
    private var released = false

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        if (released) return@OnAudioFocusChangeListener
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                focusHeld = false
                onInterruption(AudioInterruptionEvent.FocusLostPermanent)
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                onInterruption(AudioInterruptionEvent.FocusLostTransient)
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                onInterruption(AudioInterruptionEvent.FocusLostCanDuck)
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                focusHeld = true
                onInterruption(AudioInterruptionEvent.FocusGained)
            }
        }
    }

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (released) return
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                onInterruption(AudioInterruptionEvent.AudioBecomingNoisy)
            }
        }
    }

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            if (released || addedDevices.isNullOrEmpty()) return
            if (addedDevices.any { isBluetoothAudioType(it.type) }) {
                onInterruption(AudioInterruptionEvent.BluetoothRouteChanged(connected = true))
            }
            if (addedDevices.any { isWiredHeadsetType(it.type) }) {
                onInterruption(AudioInterruptionEvent.HeadsetRouteChanged(connected = true))
            }
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            if (released || removedDevices.isNullOrEmpty()) return
            if (removedDevices.any { isBluetoothAudioType(it.type) }) {
                onInterruption(AudioInterruptionEvent.BluetoothRouteChanged(connected = false))
            }
            if (removedDevices.any { isWiredHeadsetType(it.type) }) {
                onInterruption(AudioInterruptionEvent.HeadsetRouteChanged(connected = false))
            }
        }
    }

    fun requestFocus(mode: VoiceFocusMode): Boolean {
        if (released) return false
        val am = audioManager ?: return false
        registerRouteMonitorsIfNeeded(am)
        abandonFocus()

        val focusGain = when (mode) {
            VoiceFocusMode.LISTENING -> AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE
            VoiceFocusMode.SPEAKING -> AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
        }

        val granted = runCatching {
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
                activeFocusRequest = req
                am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(
                    focusChangeListener,
                    AudioManager.STREAM_MUSIC,
                    focusGain
                ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            }
        }.getOrDefault(false)

        focusHeld = granted
        return granted
    }

    fun abandonFocus() {
        val am = audioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                activeFocusRequest?.let { am.abandonAudioFocusRequest(it) }
                activeFocusRequest = null
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(focusChangeListener)
            }
        }
        focusHeld = false
    }

    fun isFocusHeld(): Boolean = focusHeld

    private fun registerRouteMonitorsIfNeeded(am: AudioManager) {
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

    fun release() {
        released = true
        abandonFocus()
        if (noisyReceiverRegistered) {
            runCatching { appContext.unregisterReceiver(noisyReceiver) }
            noisyReceiverRegistered = false
        }
        if (deviceCallbackRegistered) {
            runCatching { audioManager?.unregisterAudioDeviceCallback(audioDeviceCallback) }
            deviceCallbackRegistered = false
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
