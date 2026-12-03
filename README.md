# PDA — Personal Digital Assistant

**PDA** is a native Android personal management, privacy-first automation, and provider-independent AI assistant application built with **Kotlin**, **Jetpack Compose**, **Material 3**, **Room** (non-destructive v1→v2 migration), **DataStore**, **WorkManager**, **AlarmManager**, **Android Keystore**, and **Firebase AI Logic**.

- **App Name:** PDA (Personal Digital Assistant)
- **Package / Application ID:** `com.nextr.pda`
- **Architecture:** MVVM + Repository Pattern + Multi-AI Provider Router (`AiRouter` / `AiProviderAdapter`) + Unidirectional Data Flow (`StateFlow` / `collectAsStateWithLifecycle`)

---

## Core Modules & Feature Status

| Module | Status | Implementation Notes |
| :--- | :--- | :--- |
| **Home Dashboard** | Implemented | Greeting, live clock, AI quick input & voice trigger, Today's overview, Quick actions, Productivity/Finance/Learning snapshots, Automation & Privacy status widget, and persistent widget customization (show/hide, reorder, resize, subtitle toggle, restore default). |
| **PDA AI Assistant** | Implemented | Provider-independent streaming chat via `AiRouter` (Built-in Firebase Gemini, Google Gemini REST, OpenAI-Compatible, Custom HTTPS REST), quick provider switcher in toolbar, English / Urdu / Roman Urdu support, **Temporary Incognito Mode** (RAM-only, unpersisted), conversation history CRUD + search, copy, retry, and stop generation. |
| **AI & API Management Center** | Implemented | Add/edit/enable/disable/delete AI providers, Android Keystore AES-256-GCM secret encryption with masked previews, HTTPS validation, timeouts, daily quota limits, real connectivity tests (`OK` / `ERROR` / latency), and per-task routing (Chat, Research, Summaries, Reasoning, Fallback). |
| **Privacy & Security Center** | Implemented | **Master External Lockdown** kill switch, 3 operating modes (`Local Private Mode`, `AI Processing Mode`, `Controlled Cloud Mode`), PII redaction (email, phone, CNIC, card), granular per-category sharing switches, tool approval risk policies, memory wipe/export, and external access audit logs (`PrivacyAccessLogEntity`). |
| **Automation Engine** | Implemented | Persistent WorkManager + optional AlarmManager (`setExactAndAllowWhileIdle` when permitted, safe OS fallback otherwise) scheduled & manual rules (`Manual`, `One-Time`, `Daily`, `Weekly`, `Monthly`, `App Event`), rule condition evaluator, NLP rule drafting preview, duplicate/pause/resume/delete, **Emergency Automation Shutdown**, and execution history with retry. |
| **Hello PDA Voice** | Implemented (Foreground) | Push-to-talk `SpeechRecognizer` + `TextToSpeech` with listening/processing/speaking states and optional in-app "Hello PDA" wake-phrase mode when mic is active. *Limitation:* Always-on background hotword DSP is restricted by Android OS to privileged system/OEM apps. |
| **Autonomous Agent Tools** | Implemented | Validated `AgentToolRegistry` supporting single `<tool_call>` and multi-step `<tool_calls>` workflows with risk badges (`LOW`, `MEDIUM`, `HIGH`), privacy permission checks, explicit user approval (High risk always prompts), Room post-execution verification, and persistent audit log (`ActionAuditEntity`). |
| **Knowledge Base & Research** | Implemented | Storage Access Framework (`OpenDocument`) PDF/Markdown/CSV/Text import & local text extraction (`KnowledgeDocumentExtractor`), search, AI summaries & Q&A with `<untrusted_external_document>` prompt-injection isolation, plus real Open Knowledge (Wikipedia) / Tavily / Google CSE web search with timestamps. |
| **Productivity, Notes, Finance (PKR), Learning & Projects** | Implemented | Tasks (subtasks, priorities, recurrence), Goals & Milestones, Habits & Streaks, Planner + Gemini structured schedule suggestions + Device Calendar sync, Notes with formatting chips & SAF attachments, Reminders, Finance PKR ledger + Canvas chart + budgets + savings goals, Learning chapters + flashcards + AI Study Tutor, and Projects with linked tasks, notes, and shareable reports. |
| **Integrations & Messaging** | Implemented | Runtime-permission-gated Contacts lookup, Calendar sync, Coarse Location, App Launcher (with confirm dialog), Share Sheet, standard `ACTION_SENDTO` (`mailto:` / `smsto:`) Email & SMS Draft Composer (never auto-sends), Google Workspace app shortcuts, and real GitHub REST API + Custom HTTPS Webhook connectors. |

---

## AI, Privacy & Security Architecture

1. **Multi-Provider AI & Keystore Protection:**
   - Default built-in AI uses **Firebase AI Logic** (`Firebase.ai`) + **Firebase App Check** (no embedded Gemini API key).
   - Optional external provider keys (OpenAI-compatible, Gemini REST, Custom REST, Tavily, Google CSE, GitHub PAT, Webhook tokens) are encrypted using **Android Keystore AES-256-GCM** (`KeystoreCryptoManager`) and never included in backups, UI in plaintext, or error logs.
   - *Security disclosure:* Keystore encryption protects secrets at rest from casual extraction; however, no client-side secret is completely immune on a rooted or OS-compromised device.
2. **Privacy Enforcement (`AiRouter`, `ExternalConnectorService`, `AgentToolRegistry`):**
   - When **Local Private Mode** or **Master External Lockdown** is active, external AI calls, web searches, and external webhooks are blocked at the router/service layer and logged as `BLOCKED` in the local Privacy Access Log.

---

## Android Permissions (Least-Privilege & Play Policy Compliant)

- `INTERNET`, `ACCESS_NETWORK_STATE`, `VIBRATE`, `RECEIVE_BOOT_COMPLETED` (install-time)
- `RECORD_AUDIO`, `POST_NOTIFICATIONS`, `READ_CALENDAR`, `WRITE_CALENDAR`, `READ_CONTACTS`, `ACCESS_COARSE_LOCATION` (requested on-demand when invoked)
- Zero broad storage permissions (`READ_EXTERNAL_STORAGE`, `READ_MEDIA_*`) and zero prohibited Accessibility Service / silent SMS permissions. Document/note attachments and JSON backups use Android Storage Access Framework (`OpenDocument` / `CreateDocument`).

---

## Build, Verification & CI

```bash
# Run unit, Room MIGRATION_1_2, HTTP adapter, privacy gate, tool registry, and Robolectric Compose UI tests
gradle :app:testDebugUnitTest

# Build debug APK
gradle :app:assembleDebug
```
