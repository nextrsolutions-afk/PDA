# PDA Voice Assistant & Device Integration

This document records the **actual verified status** of PDA's voice, offline wake-word, audio focus, wake-event delivery, and Android device integration subsystem.

## Status Summary

### 1. Implemented and Tested (JVM + Robolectric SDK 36)

- **Shared Command & Event-ID Sanitization (`WakeCommandSanitizer`)**:
  - Strips ASCII control characters, collapses repeated whitespace, and bounds command text to `500` chars and event IDs to `128` chars across `WakeWordDetectionEvent`, `HelloPdaBus`, and `MainActivity`.
- **Bounded, Timestamp-Aware Deduplication (`WakeEventDeduplicator` & `HelloPdaBus`)**:
  - Rejects duplicate event IDs, repeated normalized phrase/command payloads inside the sliding window, stale events older than `maxEventAgeMs` (`10s` default), and excessively future-skewed timestamps (`>2s`).
  - `markEventIdIfNew("")` no longer bypasses deduplication; blank event IDs fall back to content-window deduplication inside `HelloPdaBus.markWakeEventHandled(eventId, command)`.
  - `HelloPdaBus.updateServiceState(...)`, `updateRunning(...)`, and `setPausedForInAppVoice(...)` use atomic CAS updates (`updateAndGet` / `compareAndSet`) to eliminate concurrent lost-update races.
- **Non-Leaking Availability Probe (`WakeWordDetectorProvider.probeAvailability()`)**:
  - `HelloPdaWakeService.start(context)` checks detector availability without leaking stateful detector instances.
- **Sherpa-ONNX Offline KWS Adapter & Model Validator (`SherpaOnnxWakeWordDetector.kt`)**:
  - Validates local model directories (`encoder.onnx`, `decoder.onnx`, `joiner.onnx`, `tokens.txt`, `keywords.txt`, optional `bpe.model`), enforces canonical path containment (blocks `..` traversal), rejects empty/truncated files, and verifies optional SHA-256 checksums.
  - Classpath-only reflective bridge (`ReflectiveSherpaOnnxKwsBridge`) checks `com.k2fsa.sherpa.onnx.KeywordSpotter` inside the APK classpath only (zero network downloads, zero dynamic `.so`/`.jar`/`.dex` loading).
  - Real local `AudioRecord` capture interface (`WakeWordAudioSource` / `AndroidAudioRecordSource`) converts 16 kHz mono PCM16 frames to normalized `FloatArray` samples, enforces cooldown gating, maps `@hello_pda`/`@hey_pda`/`@hi_pda`/`@pda`/`@pd`, handles `pause`/`resume`/`stop`/`release`, and surfaces `SecurityException` as non-recoverable error and read errors as recoverable errors.
  - Reports honest `WakeWordDetectorState.Unavailable` whenever either the Sherpa-ONNX AAR or validated model files are absent. **Never fakes detections.**
- **Hardened `HelloPdaWakeService`**:
  - Explicit opt-in foreground service (`foregroundServiceType="microphone"`), never started on boot.
  - Single-instance `AtomicBoolean` guard and `AtomicLong` generation tokens prevent stale `startJob`, state/event collectors, or delayed retry callbacks from corrupting newer sessions after rapid stop/start cycles.
  - Idempotent `ACTION_START` guard prevents needlessly restarting an already-listening detector.
  - Monitors `ACTION_SCREEN_OFF`, `ACTION_SCREEN_ON`, `ACTION_POWER_SAVE_MODE_CHANGED`, and `ACTION_DEVICE_IDLE_MODE_CHANGED` (Doze) via `RECEIVER_NOT_EXPORTED`.
  - Uses `VoiceAudioFocusManager.startRouteMonitoring()` to watch `ACTION_AUDIO_BECOMING_NOISY` and Bluetooth/headset route changes without stealing continuous music/video audio focus during passive listening.
  - Mid-session `RECORD_AUDIO` revocation stops the service cleanly before resume or event delivery.
  - **Master External Lockdown enforcement**: checks `UserPreferences.masterExternalLockdown` on start and continuously observes `preferencesFlow` via `privacyObserverJob`, stopping the foreground microphone listener cleanly with an explicit lockdown status if lockdown is enabled.
  - **No silent command loss on Activity launch failure**: if `startActivity(launch)` throws (e.g., background activity launch restrictions), `WakeServiceState.lastLaunchError` is updated and a high-priority fallback notification (`FALLBACK_WAKE_NOTIFICATION_ID = 7702`, channel `pda_wake_alert_channel`) is posted carrying a `PendingIntent` with the sanitized command and event ID.
  - `stopWakeService()` and `onDestroy()` track local `lastStatusMessage` (instead of trusting shared bus state) and release detectors, jobs, receivers, handlers, and route monitors cleanly.
- **Hardened `VoiceAudioFocusManager`**:
  - Thread-safe (`lock` + `@Volatile` `released`/`focusHeld`) management of `AudioFocusRequest` (API 26+), legacy `requestAudioFocus` (API 24–25), `ACTION_AUDIO_BECOMING_NOISY`, and `AudioDeviceCallback`.
  - Rejects queued receiver/device/focus callbacks after `release()` and clears pending main-thread callbacks.
  - Clears `activeFocusRequest` cleanly on `AUDIOFOCUS_LOSS`.
- **Hardened `VoiceController`**:
  - **Privacy / External Lockdown speech gate**: optional `requireOnDevice` flag (enabled by `AssistantViewModel` whenever `masterExternalLockdown` or `PrivacyMode.LOCAL_PRIVATE` is active, and preserved across wake-phrase follow-up turns) refuses to invoke potentially cloud-backed `SpeechRecognizer` when `isOnDeviceRecognitionAvailable()` is `false`.
  - **Enforces real audio focus denial**: when `requestFocus(LISTENING)` returns `false`, `SpeechRecognizer` is NOT created/started, pause hold is cleared, state returns to `IDLE`, and `onError` fires exactly once. When `requestFocus(SPEAKING)` returns `false`, `tts.speak()` is NOT called, `_ttsStatusMessage` is updated, and `onComplete` fires exactly once.
  - **Exactly-once callbacks**: `AtomicBoolean`-guarded wrappers for recognition (`onFinalTranscript`/`onError`) and TTS (`onComplete`).
  - **Superseded utterances never hang**: a new `speak()` call completes the interrupted caller's `onComplete` callback cleanly.
  - **TTS initialization timeout watchdog** (`8s` default) prevents hung OEM TTS engines from staying stuck uninitialized forever.
  - **Synchronous `OnInitListener` & thread-safety**: `ttsLock` protects TTS engine/utterance/watchdog state; `stateLock` protects recognition callbacks/pause flags/manual stop flag; `SpeechRecognizer` creation/use/destroy stays strictly on the main thread.
  - Exposes `checkTtsLanguageAvailability(language)` and `isOnDeviceRecognitionAvailable()`.
- **`MainActivity` Intent Gate & FIFO Wake Queue**:
  - Sanitizes and bounds `EXTRA_WAKE_COMMAND` and `EXTRA_WAKE_EVENT_ID` with `WakeCommandSanitizer`, passes both to `HelloPdaBus.markWakeEventHandled(eventId, cmd)`, strips consumed extras, queues up to `8` pending wake commands FIFO (`enqueueWakeCommand` / `consumeWakeCommand`) so rapid intents never overwrite an unconsumed command, and processes launch intents only when `savedInstanceState == null` in `onCreate` and on `onNewIntent`.
- **`PdaApp`, `AssistantViewModel`, `AssistantScreen`, & `PhoneControlScreen` Voice Guards**:
  - Shared `WakeCommandSanitizer.isBareWakePhrase` / `stripLeadingWakePhrase` handles `"Hello PDA"`, `"Hey PDA"`, `"Hi PDA"`, `"PDA"`, and `"PD"` uniformly.
  - `PdaApp` and `AssistantViewModel.handleWakeCommand` strictly honor `voiceCommandRoutingEnabled` (persisted in DataStore) before routing spoken commands into `sendMessage`.
  - `AssistantViewModel` tracks/cancels `pendingDirectSendJob` and `pendingVoiceContinuationJob`, re-checks `voiceContinuousConversation` and `masterExternalLockdown` before auto-restarting the microphone, guards wake dedup with `wakeDispatchLock`, and stops active listening/speaking in `onCleared()`.
  - `AssistantScreen` surfaces `RECORD_AUDIO` denials via `VoiceController.reportPermissionDenied()` in the existing voice bar.
  - `PhoneControlScreen` blocks `Start Listener` when `masterExternalLockdown` is active and reports honest post-`start()` status instead of unconditionally claiming success.
- **Privacy-Safe Lifecycle Diagnostics (`VoiceDiagnostics.kt`)**:
  - Thread-safe, bounded in-memory ring buffer (`MAX_ENTRIES = 100`) recording only timestamp, `VoiceComponent`, `VoiceDiagnosticEvent`, short sanitized state, and short sanitized detail code. Never stores raw audio, transcripts, spoken replies, email addresses, or credentials (`sanitizeToken()` redacts free-form prose).
  - See `docs/VOICE-001-architecture-and-audit.md` for the complete architecture map, offline model proof, and defect audit table.
- **`DeviceIntegrationManager`**:
  - Reports real `androidSdkInt`, `hasMicrophoneHardware`, `hasRecordAudioPermission`, `hasNotificationPermission`, `isSpeechRecognitionAvailable`, `speechRecognitionServices`, `ttsEnginePackages`, `isBluetoothAudioConnected`, `isWiredHeadsetConnected`, `isScreenInteractive`, `isPowerSaveMode`, `isDeviceIdleMode`, and `isIgnoringBatteryOptimizations`.
  - Validates safe `http`/`https` URLs, phone numbers, calendar ranges, and runtime permissions.

### 2. Implemented but Not Device-Verified

The sandbox environment has no physical Android device or emulator/ADB access. The following must be verified on real hardware (e.g., Samsung Galaxy A25, Android 16):

- Real `AudioRecord` PCM16 capture stability, acoustic echo/noise behavior, and mic indicator LED transitions.
- Real Bluetooth SCO/BLE/wired headset disconnect and reconnection latency during both active dictation and TTS playback.
- OEM Samsung/Google `SpeechRecognizer` offline voice-pack availability and `EXTRA_PREFER_OFFLINE` behavior.
- OEM `TextToSpeech` voice availability (`ur-PK`, `en-PK`, `en-US`) and real utterance timing vs watchdog duration.
- Real Doze/Battery Saver wake-service transitions and Android 14–16 foreground service microphone behavior.
- Real background activity launch (BAL) denial + fallback notification tap flow on Android 12–16.

*(Recommended instrumentation tests on device/emulator: `AudioRecord` permission grant/revoke cycle, BAL fallback notification delivery, real `SpeechRecognizer` cancellation under rapid tap-to-talk toggling, and BT headset disconnect during active TTS.)*

### 3. Requires a Model or External Dependency

Real offline wake-word detection for `"Hello PDA"`, `"Hey PDA"`, `"Hi PDA"`, `"PDA"`, and `"PD"` is **not active out of the box** because no native KWS runtime AAR or trained acoustic model weights are bundled in this repository.

#### Recommended Open-Source Stack: Sherpa-ONNX (Apache-2.0)

| Item | Details |
| :--- | :--- |
| Framework | `k2-fsa/sherpa-onnx` (**Apache-2.0**, keyless, fully offline) |
| Gradle / AAR | `com.github.k2-fsa:sherpa-onnx` via JitPack or official GitHub Releases AAR |
| Android Compatibility | `minSdk = 21+` (PDA uses `minSdk = 24`), ABIs: `arm64-v8a` (~15–20 MB native libs), `armeabi-v7a`, `x86_64`, `x86` |
| Multi-ABI AAR Size | ~45–48 MB (strip unused ABIs if targeting `arm64-v8a` only) |
| Recommended KWS Model | `sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01` (**Apache-2.0**, ~3.3M params, English, trained on GigaSpeech XL 10k hrs) |
| Required Files in `filesDir/sherpa_onnx_kws/` | `encoder.onnx`, `decoder.onnx`, `joiner.onnx`, `tokens.txt`, `keywords.txt` (optional `bpe.model`) |

#### Custom Keywords Configuration (`keywords_raw.txt`)

Convert raw phrases using `sherpa-onnx-cli text2token --tokens tokens.txt --tokens-type bpe --bpe-model bpe.model keywords_raw.txt keywords.txt`:

```text
@hello_pda :1.0 #0.25
@hey_pda :1.0 #0.25
@hi_pda :1.0 #0.25
@pda :1.5 #0.40
@pd :1.8 #0.50
```

> **Note on `"PDA"` and `"PD"`**: Very short 1–2 syllable acronyms trigger significantly more false positives in general speech than `"Hello PDA"` / `"Hey PDA"`. Tune per-keyword boost (`:score`) and threshold (`#value`) carefully on target hardware.

#### Alternative Engines Evaluated

- **openWakeWord (Apache-2.0)**: Free and fully offline (`.onnx` embedding + custom wake-word head), but requires training custom `.onnx` classifier heads in Python for `"Hello PDA"` / `"PDA"` / `"PD"`.
- **Picovoice Porcupine (Proprietary)**: Low-power `.ppn` models generated in Picovoice Console, but requires a mandatory `AccessKey` and commercial license fees (free tier is evaluation/limited).

### 4. Unavailable Due to Android Platform Restrictions

- **Silent background microphone activation without user opt-in / visible indicator**: Prohibited on Android 12–16 (requires `FOREGROUND_SERVICE_MICROPHONE`, runtime `RECORD_AUDIO`, persistent notification, and eligible foreground/while-in-use start context).
- **Unrestricted background Activity launch from a Service**: Android 12–16 blocks silent `startActivity()` calls from background services in many states; PDA handles this honestly by recording `lastLaunchError` and posting a high-priority fallback notification.
- **Unlicensed / dynamic runtime `.so`/`.jar`/`.dex` downloading**: Prohibited by Google Play Developer Program policy; native KWS libraries must be bundled at build time inside the APK/AAB.
- **On-device wake-word listening during active cellular calls / exclusive audio capture**: Blocked by Android audio focus / concurrent capture policies; `HelloPdaWakeService` pauses cleanly on audio interruption.
- **Continuous background wake-word simulation via `SpeechRecognizer`**: Intentionally avoided because OEM speech services drain battery, require network or large voice packs, play system chimes, and violate reliable KWS design.

## Architecture Diagram

```text
SherpaOnnxWakeWordDetector (Apache-2.0 adapter + model validator + AudioRecord loop)
   └─ default: UnconfiguredLocalWakeWordDetector → honest Unavailable
        │
        ▼
HelloPdaWakeService (microphone FGS, generation tokens, power/Doze/screen, BAL fallback notification)
        │  sanitized, timestamp-checked, deduplicated events
        ▼
HelloPdaBus (atomic CAS StateFlow) ◄────► VoiceController (strict focus denial, TTS init/utterance watchdogs, exact-once callbacks)
        │                                       │
        │                                       ▼
        │                               VoiceAudioFocusManager (thread-safe focus + route monitoring)
        ▼
MainActivity Intent Gate (sanitized extras, dedup w/ content fallback, savedInstanceState guard)
        │
        ▼
DeviceIntegrationManager (real mic/speech/TTS/audio-route/power/idle/permission capabilities)
```

## Verification Command

```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug
./gradlew :app:assembleDebug
```
