# PDA — Personal Digital Assistant

**PDA** is a native Android personal management, privacy-first automation, offline-capable command assistant, and provider-independent AI application built with **Kotlin**, **Jetpack Compose**, **Material 3**, **Room** (schema version 7 with explicit v1→v2→v3→v4→v5→v6→v7 migrations), **DataStore**, **WorkManager**, **AlarmManager**, **Android Keystore**, and **Google AI Studio Gemini REST**.

- **App Name:** PDA (Personal Digital Assistant)
- **Application ID:** `com.nextr.pda`
- **Target Device:** Modern Android (compiled with Android SDK 36, `minSdk 24`; CI includes Robolectric SDK 36 tests, not a physical-device certification)
- **Distribution:** Personal APK build (`app-debug.apk`), not configured for Google Play publishing
- **Architecture:** MVVM + Repository Pattern + Multi-AI Provider Router (`AiRouter`) + Unidirectional Data Flow (`StateFlow` / `collectAsStateWithLifecycle`)

---

## Core Modules & Feature Status

| Module | Status | Implementation Notes |
| :--- | :--- | :--- |
| **PDA AI Assistant (Default Launch)** | Implemented | Opens to a clean blank chat thread with bottom navigation (`Chat`, `Home`, `Tasks`, `Notes`, `More`). Provider-independent streaming chat via `AiRouter`, quick provider switcher, English / Urdu / Roman Urdu support, **Temporary Incognito Mode** (RAM-only), conversation CRUD + archive + search, copy, retry, and stop generation. |
| **Home Dashboard** | Implemented | Greeting, live clock, AI quick input & voice trigger, Today's overview, Quick actions, Productivity/Finance/Learning snapshots, Automation & Privacy status widget, and persistent widget customization. |
| **Dedicated Offline System** | Implemented | Live `NetworkCallback` connectivity detection, dedicated **Offline Mode** toggle, deterministic `OfflineCommandProcessor` supporting **English, Urdu, and Roman Urdu** (tasks, notes, reminders, memories, focus mode, queued messages, local search, safe math evaluator), capability matrix, and honest device RAM/storage compatibility inspection for optional external `.litertlm` models. GGUF models are not supported. |
| **Offline Message Queue** | Implemented | Persistent Room + WorkManager outbox with idempotency keys, atomic DB `PROCESSING` claims, crash-recovery reconciliation, exponential backoff retries, boot & connectivity restoration, and Android `SmsManager` `sentIntent` / `deliveryIntent` callbacks (`SENT` vs `DELIVERED`), plus Gmail API / Telegram Bot API / WhatsApp & Email draft handoffs. Live provider delivery still requires account/device validation. |
| **Phone Control & Screen Awareness** | Implemented | User-enabled `PdaAccessibilityService` (Back, Home, Recents, click assist, and on-demand visible window UI tree inspection), `PdaNotificationListenerService` (recent alert feed + clear), Foreground `HelloPdaWakeService` (`microphone` type via `ServiceCompat`, Android 15+ boot-restriction safe, language-aware, honest offline OS speech pack notice), and consent-gated `PdaScreenCaptureService` (`mediaProjection` foreground service with non-reentrant teardown, captured frame metadata, and persistent Stop control). OS permission and physical-device behavior must be validated on-device. |
| **Dynamic Personal Pages (Level A)** | Implemented | Create, **edit schema/title** (preserving child records), delete, search, and **add/edit/delete** records in typed Compose pages (`TEXT`, `NUMBER`, `DATE`, `CHECKBOX`, `SELECT`, `NOTE`) backed by Room v7 (`dynamic_pages`, `dynamic_page_records`) with zero dynamic code execution. |
| **Controlled Development (Level B)** | Implemented | Bundles real compiled PDA Kotlin source files into `dev_sources/` assets for inspection, runs security/policy + Kotlin brace-balance checks (blocks `DexClassLoader`, shell `exec`, hardcoded secrets, broad storage), generates real line-based LCS unified diffs (`@@` hunks), logs approvals to the Agent Audit Log, and exports `.patch` files via Storage Access Framework (`CreateDocument`). APK bytecode is never modified at runtime. |
| **4-Tier Permissions & Privacy Center** | Implemented | 4 permission levels (`Level 1` local routine through `Level 4` high-impact locked off from autonomous execution), **Master External Lockdown**, 3 privacy modes, PII redaction, and local `PrivacyAccessLogEntity` + `ActionAuditEntity` logs. |
| **External API & OAuth Connectors** | Implemented | Keystore-encrypted credentials (`OAuthCredentialBundle`) with full browser **OAuth 2.0 PKCE (`S256`)** authorization flow (`com.nextr.pda:/oauth2redirect`), automatic HTTP 401 refresh-token retry, remote + local credential revocation, and real HTTPS endpoints for Google Workspace (`Gmail`, `Calendar`, `Drive`, `Tasks`), GitHub REST, Telegram Bot (`getMe`/`getUpdates`), WhatsApp Cloud, YouTube Data API, and Custom Webhooks. Live account authorization and provider operations are not certified by source inspection. |
| **Focus Mode** | Implemented | Configurable focus sessions with WorkManager auto-stop, startup expiry recovery, optional Android Priority DND integration, and automatic restoration of the prior interruption filter. DND/usage-access behavior depends on user-granted OS access. |
| **Automation Engine** | Preserved | Existing WorkManager + AlarmManager scheduled/manual rules, rule condition checks, execution logs, and Emergency Automation Shutdown. Exact alarms and background execution remain subject to Android permissions and OS policy. |


> Feature-status labels above mean implementation is present in the repository source. They are not a blanket certification of every permission-gated, provider-backed, scheduled, or device-dependent path on physical hardware.

---

## AI, Privacy & Security Architecture

1. **Multi-Provider AI & Keystore Protection:**
   - Default Gemini integration uses **Google AI Studio Gemini REST** (`generativelanguage.googleapis.com/v1beta` with `x-goog-api-key`) encrypted on-device in Android Keystore (no embedded Gemini API key).
   - Optional external provider keys, OAuth access/refresh tokens, and connector secrets are encrypted using **Android Keystore AES-256-GCM** (`KeystoreCryptoManager`) and excluded from plaintext UI and JSON backups.
2. **Privacy Enforcement (`AiRouter`, `ExternalConnectorService`, `AgentToolRegistry`):**
   - When **Local Private Mode**, **Dedicated Offline Mode**, or **Master External Lockdown** is active, external AI calls, web searches, and external connectors are blocked at the service/router layer and recorded in the Privacy Access Log.

---

## Personal APK Permissions Disclosure

Built strictly for personal installation on the owner's device (e.g., Samsung Galaxy A25, Android 16):

- Install-time: `INTERNET`, `ACCESS_NETWORK_STATE`, `VIBRATE`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`, `FOREGROUND_SERVICE_MEDIA_PROJECTION`, `RECEIVE_BOOT_COMPLETED`.
- Runtime (contextual): `RECORD_AUDIO`, `POST_NOTIFICATIONS`, `READ_CALENDAR`, `WRITE_CALENDAR`, `READ_CONTACTS`, `ACCESS_COARSE_LOCATION`, `SEND_SMS`.
- Special user-enabled OS toggles: `PdaAccessibilityService`, `PdaNotificationListenerService`, Notification Policy Access (DND), and one-time `MediaProjection` screen capture consent.

---

## Build, Verification & GitHub Actions CI

`.github/workflows/android-ci.yml` runs **two independent jobs** (`test` and `build-apk`), generating a temporary CI `debug.keystore` when absent so signing matches `app/build.gradle.kts` (`debugConfig`):
- **`test` job:** Pre-caches and verifies `org.robolectric:android-all-instrumented:16-robolectric-13921718-i7` in `.robolectric-cache` and executes `./gradlew :app:testDebugUnitTest -Drobolectric.offline=true ...`, then runs `./gradlew :app:lintDebug`, uploading `PDA-test-reports`.
- **`build-apk` job:** Runs `./gradlew :app:assembleDebug` independently of test outcomes, verifies `app/build/outputs/apk/debug/app-debug.apk`, and uploads `PDA-debug-apk`.

The current workflow does not run emulator-backed `:app:connectedDebugAndroidTest`; the existing instrumentation test under `app/src/androidTest` is therefore not covered by this CI workflow. CI success is not a physical-device runtime or release-signing certification.

```bash
# Run unit & Robolectric tests
./gradlew :app:testDebugUnitTest

# Run Android lint
./gradlew :app:lintDebug

# Build personal debug APK
./gradlew :app:assembleDebug
```
