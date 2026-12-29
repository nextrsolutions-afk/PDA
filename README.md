# PDA — Personal Digital Assistant

**PDA** is a native Android personal management, privacy-first automation, offline-capable command assistant, and provider-independent AI application built with **Kotlin**, **Jetpack Compose**, **Material 3**, **Room** (non-destructive v1→v2→v3 migrations), **DataStore**, **WorkManager**, **AlarmManager**, **Android Keystore**, a **Local LLM** runtime, and the **Google Gemini REST API** (optional cloud provider).

- **App Name:** PDA (Personal Digital Assistant)
- **Application ID:** `com.nextr.pda`
- **Target Device:** Modern Android (compiled/tested against Android SDK 36, `minSdk 24`)
- **Distribution:** Personal APK build (`app-debug.apk`), not configured for Google Play publishing
- **Architecture:** MVVM + Repository Pattern + Multi-AI Provider Router (`AiRouter`) + Unidirectional Data Flow (`StateFlow` / `collectAsStateWithLifecycle`)

---

## Core Modules & Feature Status

The table below describes code-level implementation. It does **not** mean every permission-gated integration or device-specific workflow has been physically tested on the target phone.

| Module | Status | Implementation Notes |
| :--- | :--- | :--- |
| **PDA AI Assistant (Default Launch)** | Implemented | Opens to a clean blank chat thread with bottom navigation (`Chat`, `Home`, `Tasks`, `Notes`, `More`). Provider-independent streaming chat via `AiRouter`, quick provider switcher, English / Urdu / Roman Urdu support, **Temporary Incognito Mode** (RAM-only), conversation CRUD + archive + search, copy, retry, and stop generation. |
| **Home Dashboard** | Implemented | Greeting, live clock, AI quick input & voice trigger, Today's overview, Quick actions, Productivity/Finance/Learning snapshots, Automation & Privacy status widget, and persistent widget customization. |
| **Voice Input & Wake Service** | Implemented with OS dependency | Uses Android `SpeechRecognizer` and Text-to-Speech. Recognition availability, language support, and offline behavior depend on the Android speech provider and downloaded language packs; this is not a separate fully offline speech model. |
| **Dedicated Offline System** | Implemented | Live `NetworkCallback` connectivity detection, dedicated **Offline Mode** toggle, deterministic `OfflineCommandProcessor` supporting **English, Urdu, and Roman Urdu** (tasks, notes, reminders, memories, focus mode, queued messages, local search, safe math evaluator), capability matrix, and honest device RAM/storage compatibility inspection for optional external `.gguf` models. |
| **Offline Message Queue** | Implemented | Persistent Room + WorkManager outbox with idempotency keys, atomic DB `PROCESSING` claims, crash-recovery reconciliation, exponential backoff retries, boot & connectivity restoration, and Android `SmsManager` `sentIntent` / `deliveryIntent` callbacks (`SENT` vs `DELIVERED`), plus Gmail API / Telegram Bot API / WhatsApp & Email draft handoffs. |
| **Phone Control & Screen Awareness** | Implemented with user handoffs | User-enabled `PdaAccessibilityService` (Back, Home, Recents, click assist, and visible window UI tree inspection), `PdaNotificationListenerService` (recent notification previews, not the full SMS inbox), and consent-gated `PdaScreenCaptureService` (single user-approved frame capture, not covert continuous monitoring). Calls open the Android dialer for the user to confirm; WhatsApp opens a chat and the user must start any call manually. |
| **Dynamic Personal Pages (Level A)** | Implemented | Create, **edit schema/title** (preserving child records), delete, search, and **add/edit/delete** records in typed Compose pages (`TEXT`, `NUMBER`, `DATE`, `CHECKBOX`, `SELECT`, `NOTE`) backed by Room v3 (`dynamic_pages`, `dynamic_page_records`) with zero dynamic code execution. |
| **Controlled Development (Level B)** | Implemented | Bundles real compiled PDA Kotlin source files into `dev_sources/` assets for inspection, runs security/policy + Kotlin brace-balance checks (blocks `DexClassLoader`, shell `exec`, hardcoded secrets, broad storage), generates real line-based LCS unified diffs (`@@` hunks), logs approvals to the Agent Audit Log, and exports `.patch` files via Storage Access Framework (`CreateDocument`). APK bytecode is never modified at runtime. |
| **4-Tier Permissions & Privacy Center** | Implemented | 4 permission levels (`Level 1` local routine through `Level 4` high-impact locked off from autonomous execution), **Master External Lockdown**, 3 privacy modes, PII redaction, and local `PrivacyAccessLogEntity` + `ActionAuditEntity` logs. |
| **External API & OAuth Connectors** | Implemented | Keystore-encrypted credentials (`OAuthCredentialBundle`) with full browser **OAuth 2.0 PKCE (`S256`)** authorization flow (`com.nextr.pda:/oauth2redirect`), automatic HTTP 401 refresh-token retry, remote + local credential revocation, and real HTTPS endpoints for Google Workspace (`Gmail`, `Calendar`, `Drive`, `Tasks`), GitHub REST, Telegram Bot (`getMe`/`getUpdates`), WhatsApp Cloud, YouTube Data API, and Custom Webhooks. |
| **Focus Mode** | Implemented | Configurable focus sessions with WorkManager auto-stop, startup expiry recovery, optional Android Priority DND integration, and automatic restoration of the prior interruption filter. |
| **Automation Engine** | Preserved | Existing WorkManager + AlarmManager scheduled/manual rules, rule condition checks, execution logs, and Emergency Automation Shutdown. |

---

## AI, Privacy & Security Architecture

1. **Local-first AI:** The Local LLM is intended for ordinary private/offline tasks. Actual speed and memory use depend on the selected model and the phone; device benchmarking is still required.
2. **Gemini REST:** Google Gemini is an optional cloud provider configured with a Google AI Studio API key. The fresh-install preset is disabled until the owner adds a key and enables/tests it. No Firebase AI Logic or Firebase App Check runtime is used.
3. **Credential protection:** API keys, OAuth access/refresh tokens, and connector secrets use the existing Android Keystore AES-256-GCM flow (`KeystoreCryptoManager`). Keys must never be committed to source control or included in a shared APK.
4. **Routing safety:** An enabled provider is not automatically selected just because it exists. The user must configure the intended default/task/fallback route; an unselected cloud provider must not silently receive requests.
5. **Privacy enforcement (`AiRouter`, `ExternalConnectorService`, `AgentToolRegistry`):** Local Private Mode, Dedicated Offline Mode, and Master External Lockdown are intended to block external AI calls, web searches, and external connectors at the service/router layer and record access in the Privacy Access Log.

## Personal APK Permissions Disclosure

Designed for personal installation; the Samsung Galaxy A25 / Android 16 is the intended device for the owner's hands-on validation. The current CI build is not a substitute for testing on that phone:

- Install-time: `INTERNET`, `ACCESS_NETWORK_STATE`, `VIBRATE`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`, `FOREGROUND_SERVICE_MEDIA_PROJECTION`, `RECEIVE_BOOT_COMPLETED`.
- Runtime (contextual): `RECORD_AUDIO`, `POST_NOTIFICATIONS`, `READ_CALENDAR`, `WRITE_CALENDAR`, `READ_CONTACTS`, `ACCESS_COARSE_LOCATION`, `SEND_SMS`.
- Special user-enabled OS toggles: `PdaAccessibilityService`, `PdaNotificationListenerService`, Notification Policy Access (DND), and one-time `MediaProjection` screen capture consent.

---

## Build, Verification & GitHub Actions CI

`.github/workflows/android-ci.yml` runs the validation job first. The Debug APK job has `needs: test`, so it starts only after unit/Robolectric tests and Android Lint pass. The workflow verifies the APK ZIP and uploads `PDA-debug-apk`; test and lint reports are uploaded separately. The latest verified run is [Run #69](https://github.com/nextrsolutions-afk/PDA/actions/runs/48727108149). The APK is approximately **74 MB** before GitHub's artifact ZIP compression. GitHub Actions artifacts expire according to the retention date shown on the run page; they are not permanent releases.

## Remaining Validation Before Final Sign-off

These checks cannot be truthfully marked complete from CI alone:

## Current Feature Boundaries

- **Phone calls:** PDA opens the Android dialer with the requested number. The user reviews and places the call; the app does not silently place calls.
- **WhatsApp:** PDA can open a WhatsApp chat. Starting a WhatsApp voice/video call remains a manual action inside WhatsApp; a dependable public call-intent integration is not part of this build.
- **Messages:** SMS can be sent through the permission-gated queue with its approval flow and carrier callbacks. The notification listener reads recent notification previews, not the complete SMS inbox.
- **Voice recognition:** Spoken commands use Android's speech service. Offline recognition works only if the device's provider has the relevant offline language pack; background operation is subject to Android microphone and battery restrictions.
- **Screen awareness:** Screen capture requires Android's explicit MediaProjection consent and is designed around user-started capture, not hidden monitoring.

- Install the APK on the actual Samsung Galaxy A25 and verify first launch, navigation, and app upgrade/data preservation.
- Add the owner's Gemini API key in the app, enable the Gemini REST provider, and test a real request. The key must remain inside the app's secure settings and must not be sent in chat or committed to GitHub.
- Download/select the intended Local LLM model and benchmark startup, response speed, RAM use, storage use, and thermal/battery impact on the phone.
- Grant each Android permission only when testing its feature: microphone, notifications, accessibility, notification listener, screen capture, SMS, calendar/contacts, and DND.
- Complete real OAuth authorization and test Gmail, Drive, Calendar, and other connectors with the owner's own accounts. CI cannot validate the owner's account permissions or external provider quotas.
- Check background scheduling, reboot recovery, and battery-optimization behavior on the phone. Android may delay background work; continuous execution is not guaranteed.

No claim of device-tested, production-ready, unlimited background operation, or self-training is made by a successful CI build.

```bash
# Run unit & Robolectric tests
gradle :app:testDebugUnitTest

# Build personal debug APK
gradle :app:assembleDebug
```
