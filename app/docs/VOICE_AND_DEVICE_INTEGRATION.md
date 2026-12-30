# PDA Voice Assistant & Device Integration

This document describes the **actual implemented behavior**, boundaries, permissions, limitations, and testing procedure for PDA's voice and Android device integration subsystem.

## Architecture Overview

Voice dictation, spoken output, background wake-word detection, audio interruptions, and device capabilities are intentionally separated:

```text
WakeWordDetector (local KWS interface)
        │  (default: UnconfiguredLocalWakeWordDetector → honest Unavailable state)
        ▼
HelloPdaWakeService (microphone FGS, single-instance guard, screen ON/OFF, backoff)
        │  deduplicated typed events (HelloPdaEvent / WakeServiceState)
        ▼
HelloPdaBus ◄────► VoiceController (single-utterance SpeechRecognizer + TTS + watchdogs)
        │                   │
        │                   ▼
        │          VoiceAudioFocusManager (AudioFocus + noisy + BT/headset route changes)
        ▼
MainActivity Intent Gate (EXTRA_WAKE_EVENT_ID dedup + extra stripping + recreation guard)
        │
        ▼
DeviceIntegrationManager (real mic/speech/TTS/audio-route/power/permission capability checks)
```

## Wake-Word Engine & Current Limitation

- **No continuous `SpeechRecognizer` loop**: `HelloPdaWakeService` no longer runs Android's `SpeechRecognizer` in a repeating restart loop to simulate wake-word detection.
- **Supported phrase model**: `WakeWordPhrase` models `HELLO_PDA`, `HEY_PDA`, `HI_PDA`, `PDA`, and `PD`. Standalone short triggers (`PDA`, `PD`) require a dedicated local acoustic keyword-spotting (KWS) model to avoid false positives.
- **Missing dependency / honest status**: No local KWS native library or trained `.onnx`/`.ppn` acoustic model for `"PDA"`/`"PD"`/`"Hello PDA"` is bundled in this repository (and no paid/proprietary SDK key is included). Therefore, the default `UnconfiguredLocalWakeWordDetector` reports `WakeWordDetectorState.Unavailable` with the exact missing dependency summary, and `HelloPdaWakeService.start(context)` refuses to spin up a hidden microphone loop.
- **Integration seam**: Register a real offline engine (e.g., Sherpa-ONNX KWS, openWakeWord ONNX, or licensed Picovoice Porcupine) by setting `WakeWordDetectorProvider.factory` before starting the service.

## Service Lifecycle & Foreground Compliance

- **Opt-in only**: `HelloPdaWakeService` is never started on boot (`BootCompletedReceiver` keeps it stopped).
- **Foreground type**: Declared with `android:foregroundServiceType="microphone"` and `FOREGROUND_SERVICE_MICROPHONE` permission.
- **Android 14+ restrictions**: `ServiceCompat.startForeground` catches `SecurityException` / `IllegalStateException` / `RuntimeException` when OS policies prohibit microphone foreground promotion from background contexts.
- **Single-instance guard**: An `AtomicBoolean` prevents duplicate competing service instances.
- **Screen ON/OFF**: Registers a `RECEIVER_NOT_EXPORTED` receiver for `ACTION_SCREEN_OFF` / `ACTION_SCREEN_ON`. Screen-off pauses the detector immediately; screen-on resumes only if still running, permitted, not paused for in-app voice, and not paused for audio interruption.
- **In-app voice & TTS pause**: `VoiceController` holds independent `listeningPauseHeld` and `speakingPauseHeld` flags mapped into `HelloPdaBus.setPausedForInAppVoice(...)` so neither dictation nor PDA's own TTS output triggers wake detection.
- **Controlled backoff**: Only `WakeWordDetectorState.Error(recoverable = true)` retries, using capped exponential backoff (`1s` to `15s`). `Unavailable` and unrecoverable errors stop cleanly.

## Speech Recognition, TTS & Audio Focus

- **Speech recognition (`VoiceController`)**:
  - Reserved for explicit user-initiated or single-utterance command recognition.
  - Monotonic session IDs prevent callbacks from cancelled/previous sessions from overwriting newer sessions.
  - `stopListening()` preserves captured partial transcript; `cancelListening()` discards it.
  - A 10-second `PROCESSING` watchdog resets stuck OEM recognizers back to `IDLE`.
- **Text-to-Speech (`VoiceController`)**:
  - Exposes `ttsAvailable` and `ttsStatusMessage` honestly.
  - Unique utterance IDs prevent interrupted utterances from firing newer callbacks or clearing active `SPEAKING` state.
  - A scaled TTS watchdog (`15s`–`60s`) prevents silent/hung engines from leaving `SPEAKING` active forever.
  - `stopSpeaking()` and `cancelSpeaking()` clear state, stop playback, release pause, and abandon focus.
- **Audio focus & route changes (`VoiceAudioFocusManager`)**:
  - Uses `AudioFocusRequest` on API 26+ and legacy `requestAudioFocus` on API 24–25.
  - Monitors `ACTION_AUDIO_BECOMING_NOISY` and `AudioDeviceCallback` for Bluetooth (SCO, A2DP, BLE) and wired/USB headset connect/disconnect events.
  - Focus loss stops active TTS and cancels active recognition cleanly; `AUDIO_BECOMING_NOISY` / Bluetooth disconnect stops TTS playback and surfaces status.

## MainActivity Intent Gate

- Processes launch intents only when `savedInstanceState == null` in `onCreate` and on `onNewIntent`.
- Deduplicates wake intents across recreations using `EXTRA_WAKE_EVENT_ID` via `HelloPdaBus.markWakeEventHandled(...)` (bounded LRU window).
- Trims, caps (`1000` chars command / `128` chars event ID), and removes both `EXTRA_WAKE_COMMAND` and `EXTRA_WAKE_EVENT_ID` after consumption.

## Permissions & Device Capabilities

`DeviceIntegrationManager.getVoiceCapabilities()` reports real device/OS state:
- `androidSdkInt`, `hasMicrophoneHardware` (`FEATURE_MICROPHONE`)
- `hasRecordAudioPermission`, `hasNotificationPermission` (Android 13+)
- `isSpeechRecognitionAvailable`, installed `speechRecognitionServices`, installed `ttsEnginePackages`
- `isBluetoothAudioConnected`, `isWiredHeadsetConnected`
- `isScreenInteractive`, `isPowerSaveMode`, `isIgnoringBatteryOptimizations`

External URL helpers (`openExternalUrl` and `openGoogleAppShortcut` browser fallback) accept `http` and `https` URLs with a non-empty host only. Note: `ProductivityViewModel.openAttachment` (outside voice scope) currently calls `openExternalUrl`, so non-web `content://` attachments require a dedicated content-URI viewer in a separate task.

## Testing Procedure

Run the full JVM + Robolectric test suite (pinned to SDK 36):

```bash
./gradlew :app:testDebugUnitTest
```

`VoiceWakeDeviceAuditTest` uses fake `WakeWordDetector` implementations, `WakeEventDeduplicator` with a controllable clock, Robolectric service/activity controllers, and permission shadows—no real microphone or external speech service is required.

## Known Limitations

- Real offline wake-word detection for `"PDA"`, `"PD"`, and `"Hello PDA"` requires bundling a compatible KWS library and acoustic model.
- Background microphone FGS start is blocked by Android 14+ when initiated without eligible user interaction or permission state.
- Real Bluetooth SCO/BLE latency, OEM speech-pack availability, battery Doze behavior, and physical microphone indicator transitions must be validated on physical Android hardware.
