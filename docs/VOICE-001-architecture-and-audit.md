# VOICE-001 — Complete Voice Architecture Investigation & Lifecycle Audit

**Task ID:** `VOICE-001`  
**Owner:** Gemini (Voice Specialist)  
**Target device profile:** Samsung Galaxy A25, Android 16 (`compileSdk 36`, `targetSdk 36`, `minSdk 24`)  
**Scope:** Exclusive to voice capture, TTS, offline wake-word runtime/model investigation, audio focus, foreground wake service, boot/restart behavior, privacy-safe diagnostics, and focused regression tests.

---

## Milestone A — Complete Voice Architecture Map

### 1. Entry Points, UI, ViewModels, Services, Receivers & Repositories

| Layer | Exact Source Path | Key Symbols | Role |
|---|---|---|---|
| Manifest | `app/src/main/AndroidManifest.xml` | `RECORD_AUDIO`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`, `POST_NOTIFICATIONS`, `<queries>` (`RecognitionService`, `TTS_SERVICE`), `HelloPdaWakeService` (`foregroundServiceType="microphone"`, `exported="false"`), `BootCompletedReceiver` (`exported="false"`) | Declares least-privilege microphone permissions, package visibility queries, FGS type, and boot recovery receiver |
| App Container | `app/src/main/java/com/example/PdaApplication.kt` | `PdaAppContainer.voiceController` | Lazily creates one app-scoped `VoiceController`; never auto-starts microphone on launch |
| Activity Intent Gate | `app/src/main/java/com/example/MainActivity.kt` | `handleIncomingIntent`, `enqueueWakeCommand`, `consumeWakeCommand`, `pendingWakeCommands` | Sanitizes `EXTRA_WAKE_COMMAND` / `EXTRA_WAKE_EVENT_ID`, deduplicates via `HelloPdaBus.markWakeEventHandled`, queues up to 8 pending commands FIFO |
| App Shell Routing | `app/src/main/java/com/example/ui/PdaApp.kt` | `LaunchedEffect(externalWakeCommand)` | Opens voice input on bare wake phrases (`Hello PDA`, `Hey PDA`, `Hi PDA`, `PDA`, `PD`); routes spoken commands only when `prefs.voiceCommandRoutingEnabled == true` |
| Assistant UI | `app/src/main/java/com/example/ui/assistant/AssistantScreen.kt` | `audioPermissionLauncher`, `runWithAudioPermission` | Requests `RECORD_AUDIO` at runtime; surfaces denial via `VoiceController.reportPermissionDenied()` in the existing voice bar |
| Assistant Voice Settings Sheet | `app/src/main/java/com/example/ui/assistant/AssistantSheets.kt` | `voiceAutoSpeakReplies`, `voiceContinuousConversation` switches | User controls for auto-speak and continuous voice conversation |
| Assistant VM | `app/src/main/java/com/example/ui/assistant/AssistantViewModel.kt` | `handleWakeCommand`, `startVoiceForReviewEdit`, `startVoiceDirectSend`, `startLiveDictation`, `startVoiceConversation`, `listenNextVoiceConversationTurn`, `stopVoiceConversation`, `speakWithVoiceConversationContinuation`, `shouldPreferOfflineVoice`, `shouldRequireOnDeviceVoice`, `onCleared` | Collects `HelloPdaBus.wakeCommands`, routes through `sendMessage` -> `AiRouter` / `OfflineCommandProcessor`, enforces `masterExternalLockdown`/`LOCAL_PRIVATE` on-device gating, tracks/cancels delayed jobs |
| Phone Control UI | `app/src/main/java/com/example/ui/features/PhoneControlAndDevScreens.kt` | `PhoneControlScreen`, `wakePermLauncher`, `start_hello_pda_service_button`, `stop_hello_pda_service_button` | Opt-in foreground wake service toggle, `voiceCommandRoutingEnabled` switch, battery optimization link; blocks start during `masterExternalLockdown` and reports real post-start status |
| Settings UI & VM | `app/src/main/java/com/example/ui/settings/SettingsScreen.kt`, `KnowledgeAndSettingsViewModel.kt` | `updateTtsSettings`, `updateInAppWakePhrase`, `updateVoiceCommandRoutingEnabled` | TTS rate/enable, in-app wake phrase, and command routing preferences |
| Offline System UI | `app/src/main/java/com/example/ui/features/OfflineSystemScreen.kt` | `SpeechRecognizer.isRecognitionAvailable(context)` | Read-only status display for Android speech recognizer availability |
| Core Voice Engine | `app/src/main/java/com/example/core/voice/VoiceController.kt` | `VoiceController`, `VoiceState` | Single controller for `SpeechRecognizer` (main-thread confined), `TextToSpeech` (8s init watchdog + utterance watchdog), focus enforcement, `requireOnDevice` lockdown gate |
| Audio Focus & Route Monitor | `app/src/main/java/com/example/core/voice/VoiceAudioFocusManager.kt` | `VoiceAudioFocusManager`, `VoiceFocusMode`, `AudioInterruptionEvent` | Manages `AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE` (listening) / `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` (speaking), `ACTION_AUDIO_BECOMING_NOISY`, Bluetooth, and wired headset broadcasts |
| Wake Service & Bus | `app/src/main/java/com/example/core/voice/HelloPdaWakeService.kt` | `HelloPdaBus`, `HelloPdaWakeService`, `WakeServiceState`, `HelloPdaEvent` | Atomic shared bus + opt-in microphone FGS with persistent Stop notification (`7701`), BAL fallback notification (`7702`), Battery Saver/Doze/Screen receivers, `masterExternalLockdown` live observer |
| Wake Contract & Dedup | `app/src/main/java/com/example/core/voice/WakeWordDetector.kt` | `WakeWordDetector`, `WakeCommandSanitizer`, `WakeEventDeduplicator`, `WakeWordDetectorProvider`, `UnconfiguredLocalWakeWordDetector` | Phrase definitions, sanitization, bare-wake helpers, staleness + ID/content dedup, non-leaking availability probe |
| Offline KWS Adapter | `app/src/main/java/com/example/core/voice/SherpaOnnxWakeWordDetector.kt` | `SherpaOnnxWakeWordDetector`, `WakeWordModelValidator`, `LocalKwsEngineBridge`, `ReflectiveSherpaOnnxKwsBridge`, `AndroidAudioRecordSource` | Production-ready classpath-only adapter for Sherpa-ONNX (zero DCL, zero network); validates model directory, captures 16 kHz mono PCM16 locally |
| Privacy-Safe Diagnostics | `app/src/main/java/com/example/core/voice/VoiceDiagnostics.kt` | `VoiceDiagnostics`, `VoiceComponent`, `VoiceDiagnosticEvent`, `VoiceDiagnosticEntry` | Bounded in-memory ring buffer (max 100 entries) storing only timestamps, component/event enums, normalized state labels, and short sanitized codes |
| Boot Recovery Receiver | `app/src/main/java/com/example/core/messaging/QueueReceivers.kt` | `BootCompletedReceiver` | Restores reminders/automations/focus/queue/backup only; explicitly resets `HelloPdaBus.updateRunning(false, ...)` and never auto-starts the microphone |
| Preferences Repository | `app/src/main/java/com/example/data/preferences/UserPreferencesRepository.kt` | `voiceAutoSpeakReplies`, `voiceContinuousConversation`, `voiceCommandRoutingEnabled`, `inAppWakePhraseEnabled`, `helloPdaBackgroundEnabled`, `masterExternalLockdown`, `privacyMode` | DataStore-backed voice and privacy settings |
| AI / Offline Routing | `AiRouter`, `OfflineCommandProcessor` (invoked from `AssistantViewModel.sendMessage`) | Not modified under `VOICE-001` | Downstream transcript execution only |

### 2. Offline Wake-Word Runtime & Model Proof

Verification executed against the local workspace:
- `ls -la app/src/main/assets/` → directory does not exist (no `.onnx`, `.ppn`, `.bin`, or keyword model files bundled).
- `grep -rnIE 'sherpa|porcupine|picovoice|vosk|snowboy|openwakeword|kws|\.onnx|\.ppn' app/build.gradle.kts gradle/libs.versions.toml settings.gradle.kts` → **zero matches**.
- **Conclusion:** Real offline acoustic wake-word inference is **NOT bundled** in this build. `WakeWordDetectorProvider.factory` defaults to `UnconfiguredLocalWakeWordDetector`, which honestly reports `WakeWordDetectorState.Unavailable` and never fakes detections or runs a continuous `SpeechRecognizer` polling loop.
- **Target integration path (already implemented as adapter + validator, waiting on owner approval for binary/model size):**
  - Runtime: `k2-fsa/sherpa-onnx` (`Apache-2.0`, keyless, `minSdk 21+`, `arm64-v8a` ~15–20 MB native libs; multi-ABI AAR ~45–48 MB).
  - Model: `sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01` (`Apache-2.0`, ~3.3M params, English GigaSpeech XL 10k hrs; multi-MB download — not bundled without explicit approval).
  - Phrase caveat: `"Hello PDA"`, `"Hey PDA"`, `"Hi PDA"` are viable with tuned thresholds; standalone short acronyms `"PDA"` and `"PD"` carry elevated false-positive risk and require physical-device tuning.

---

## Milestone B — Deep Lifecycle & Failure Audit Table

| # | Area | Confirmed Defect | Source Evidence | Severity | Status |
|---|---|---|---|---|---|
| 1 | Audio Focus | `VoiceController` proceeded to create `SpeechRecognizer` / call `tts.speak()` even when audio focus was denied | `VoiceController.kt` | High | **Fixed** (enforces real focus denial for both `LISTENING` & `SPEAKING` + logs `FOCUS_DENIED`) |
| 2 | TTS Concurrency & Init | `TextToSpeech` init could hang callers indefinitely; superseded `speak()` dropped previous `onComplete` | `VoiceController.kt` | High | **Fixed** (8s init timeout, `AtomicBoolean` exact-once callbacks, superseded callback invoked) |
| 3 | Privacy / Lockdown Gate | Voice recognition did not enforce on-device-only mode under `masterExternalLockdown` / `LOCAL_PRIVATE`; `HelloPdaWakeService` did not check or observe `masterExternalLockdown` | `VoiceController.kt`, `AssistantViewModel.kt`, `HelloPdaWakeService.kt` | High | **Fixed** (`requireOnDevice` gate on all 4 call sites + wake service startup/runtime lockdown stop) |
| 4 | Wake Bus & Dedup | Non-atomic `StateFlow` updates, missing event staleness check, blank `eventId` bypassed dedup, unsanitized command strings | `HelloPdaWakeService.kt`, `WakeWordDetector.kt`, `MainActivity.kt` | High | **Fixed** (`updateAndGet`/CAS, `WakeCommandSanitizer`, staleness + content-dedup fallback) |
| 5 | Wake Service Lifecycle | Missing generation tokens, duplicate instance thrashing, no Battery Saver/Doze observers, BAL `startActivity()` failure swallowed silently, leaky `probeAvailability()` | `HelloPdaWakeService.kt`, `WakeWordDetector.kt` | High | **Fixed** (`startGeneration`, idempotent start, Doze/Power Save receivers, fallback notification `7702`, non-leaking probe) |
| 6 | Permission Revocation | Mid-session `RECORD_AUDIO` revocation left service running on resume | `HelloPdaWakeService.kt` | High | **Fixed** (permission re-check on init/detection/resume stops service and releases detector) |
| 7 | Wake Command Routing Gate | `AssistantViewModel.handleWakeCommand` and `PdaApp` ignored `voiceCommandRoutingEnabled == false`; bare `"Hi PDA"` / `"PDA"` / `"PD"` were only partially handled | `AssistantViewModel.kt`, `PdaApp.kt`, `WakeWordDetector.kt` | High | **Fixed** (shared `WakeCommandSanitizer.isBareWakePhrase` / `stripLeadingWakePhrase`; reads persisted `voiceCommandRoutingEnabled` before routing) |
| 8 | Stale Voice Jobs & VM Leak | Untracked `delay(180L)` / `delay(350L)` coroutines in `startVoiceDirectSend` & `speakWithVoiceConversationContinuation` could fire after cancel/stop or lockdown; `AssistantViewModel` had no `onCleared()` cleanup | `AssistantViewModel.kt` | High | **Fixed** (`pendingDirectSendJob`, `pendingVoiceContinuationJob`, lockdown/continuous re-check, `onCleared()`) |
| 9 | Lost Wake Events | `MainActivity.wakeCommandState` overwrote an unconsumed wake command if a second intent arrived before Compose consumed the first | `MainActivity.kt` | Medium | **Fixed** (synchronized bounded FIFO `ArrayDeque`, max 8 pending) |
| 10 | Misleading Start Feedback | `PhoneControlScreen` allowed clicking Start under `masterExternalLockdown` and unconditionally showed `"Started Hello PDA Foreground Wake Listener."` even when `Unavailable` | `PhoneControlAndDevScreens.kt` | Medium | **Fixed** (lockdown guard + honest post-`start()` feedback and pref update) |
| 11 | Silent Mic Permission Denial | `AssistantScreen` did nothing when the user denied `RECORD_AUDIO` | `AssistantScreen.kt`, `VoiceController.kt` | Low-Med | **Fixed** (`reportPermissionDenied()` surfaces error in existing voice bar + logs diagnostic) |
| 12 | API 24 Compatibility | `SherpaOnnxWakeWordDetector` reflection used API-26 `parameterCount` (`minSdk = 24`) | `SherpaOnnxWakeWordDetector.kt` | Medium | **Fixed** (`.parameterTypes.size`, lint `NewApi` = 0 errors) |
| 13 | Diagnostics Visibility | No structured privacy-safe diagnostic history existed for troubleshooting wake/focus/TTS/permission failures | `core/voice/` | Medium | **Fixed** (`VoiceDiagnostics` bounded ring buffer, zero audio/transcripts/PII) |
| 14 | Offline Wake-Word Engine | No Sherpa-ONNX AAR or trained ONNX KWS model bundled | `app/build.gradle.kts`, `app/src/main/assets/` | Platform / Scope | **Remaining (intentional)** — awaiting owner approval for binary/model licensing & APK size |
| 15 | Physical-Device Validation | Real Samsung Galaxy A25 / Android 16 One UI mic policies, BT SCO/BLE, Doze, and BAL tap behavior cannot be tested in headless sandbox | N/A | Platform | **Unverified** — requires physical-device test pass |
| 16 | Null-Intent Service Recreation | `HelloPdaWakeService.onStartCommand(null, ...)` fell through to start foreground microphone listening without an explicit user intent | `HelloPdaWakeService.kt` | High | **Fixed** (rejects `null` intent with `NULL_INTENT_STOP_MESSAGE`, logs `START_REJECTED` / `null_intent`, returns `START_NOT_STICKY`) |
| 17 | Wake-Phrase Error Swallowing | In `wakePhraseMode`, `RecognitionListener.onError` swallowed non-silence failures (`ERROR_INSUFFICIENT_PERMISSIONS`, `ERROR_AUDIO`, `ERROR_RECOGNIZER_BUSY`, `ERROR_NETWORK`), leaving callers stuck in recording state | `VoiceController.kt` | High | **Fixed** (`shouldPropagateSpeechError` suppresses only `ERROR_NO_MATCH` / `ERROR_SPEECH_TIMEOUT` in wake mode and propagates real failures) |
| 18 | TTS Post-Release / Unsynchronized Rate | `initTts` `OnInitListener` could write `_ttsAvailable` after concurrent `release()`; `speak()` read `lastSpeechRate`/`lastSpeechPitch` outside `stateLock` | `VoiceController.kt` | Medium | **Fixed** (added `released` re-check in `OnInitListener` and local `rateSnapshot`/`pitchSnapshot` capture under `stateLock`) |
| 19 | Synchronous TTS `OnInitListener` Race | When a TTS engine invoked `onInit(SUCCESS)` synchronously inside its constructor before returning the instance, `targetEngine` was `null`, so `setOnUtteranceProgressListener` was skipped and `_ttsAvailable` stayed `false` | `VoiceController.kt` | High | **Fixed** (added `ttsListenerAttached` flag & post-return `attachUtteranceListener(instance)` + `_ttsAvailable = true` completion path; caught by `VoiceLifecycleRegressionTest`) |
| 19 | Synchronous TTS `OnInitListener` Race | When a TTS engine invoked `onInit(SUCCESS)` synchronously inside its constructor before returning the instance, `targetEngine` was `null`, so `setOnUtteranceProgressListener` was skipped and `_ttsAvailable` stayed `false` | `VoiceController.kt` | High | **Fixed** (added `ttsListenerAttached` flag & post-return `attachUtteranceListener(instance)` + `_ttsAvailable = true` completion path; caught by `VoiceLifecycleRegressionTest`) |

---

## Milestone D — Privacy-Safe Diagnostics Design

`com.example.core.voice.VoiceDiagnostics`:
- **Storage:** In-memory only (cleared on process death or `VoiceDiagnostics.clear()`); never written to disk, logs, analytics, or network.
- **Bound:** Fixed ring buffer (`MAX_ENTRIES = 100`), evicting oldest entries deterministically.
- **Fields:** `timestampMillis`, `component` (`VoiceComponent` enum), `event` (`VoiceDiagnosticEvent` enum), `state` (`<= 32` safe token chars), `detailCode` (`<= 48` safe token chars).
- **Redaction guard:** `sanitizeToken()` replaces any whitespace/multiline/prose input with `"REDACTED"` and masks non-token characters (`[^A-Za-z0-9_.:/-]`), preventing raw audio, transcripts, spoken replies, email addresses, or secrets from ever entering the buffer even on caller misuse.
- **Wired into:** `HelloPdaWakeService`, `HelloPdaBus`, `VoiceController`, `SherpaOnnxWakeWordDetector`, `MainActivity`, and `AssistantViewModel`.

---

## Known Blockers & Honest Separation of Results

- **Unmerged PR #34 (`docs/shared-agent-memory-protocol` / `AGENT_SHARED_LOG.md`):** Not present on local disk and `/app/applet` contains no `.git` repository or GitHub credentials. Cannot fetch PR #34, create/push `agent/gemini/voice-001-device-lifecycle`, or open a draft PR from this sandbox.
- **Automated checks vs. physical device:** Unit/Robolectric tests, Android Lint, and Debug APK assembly run strictly on JVM/Robolectric SDK 36. Real hardware microphone capture, Samsung One UI battery killing, OEM speech packs, Bluetooth audio routing, and lockscreen wake behavior remain unverified until tested on the target Samsung Galaxy A25 (Android 16).
