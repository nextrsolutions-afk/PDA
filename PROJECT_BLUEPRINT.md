# PDA — Product and Technical Blueprint

**Status:** Living project blueprint  
**Repository:** https://github.com/nextrsolutions-afk/PDA  
**Application:** PDA — Personal Digital Assistant  
**Android application ID:** `com.nextr.pda`

This document describes the intended product, technical direction, constraints, and acceptance principles. It is not proof that every listed feature is currently complete. Verify implementation in source code and CI before making status claims.

## 1. Product vision

PDA is a privacy-first, provider-independent personal assistant for Android. It should combine conversational AI, useful personal productivity tools, optional on-device AI, controlled automation, and transparent permission management in one coherent application.

The product should feel like a dependable assistant rather than a collection of disconnected demos. It must be useful when online and retain clearly defined local/offline capabilities when disconnected. It must explain what it can and cannot do, ask for permission before sensitive actions, and preserve user control.

## 2. Product principles

1. **User control first:** no sensitive action without the required consent and permission tier.
2. **Privacy by architecture:** enforce privacy restrictions in services and routing layers, not only in screens.
3. **Honest capability reporting:** distinguish implemented, partially implemented, unavailable, experimental, and unverified features.
4. **Provider independence:** avoid coupling the UI or business logic to one AI vendor.
5. **Offline resilience:** local features must work without an external AI or network where their design allows.
6. **Data safety:** preserve user data through upgrades, migrations, cancellation, crashes, and recovery.
7. **Maintainability:** prefer clear modules, testable interfaces, and small changes over unnecessary complexity.
8. **Accessible and understandable UX:** clear labels, predictable navigation, responsive layouts, and meaningful error states.

## 3. Platform and technology baseline

The current repository documentation describes this baseline. Agents must verify actual Gradle files before changing versions or dependencies.

- Native Android application.
- Kotlin.
- Jetpack Compose and Material 3.
- MVVM with repository pattern.
- Unidirectional UI state using StateFlow and lifecycle-aware collection.
- Room for structured local persistence and explicit, non-destructive migrations.
- DataStore for preferences.
- WorkManager and AlarmManager for scheduled/background work where Android policy permits.
- Android Keystore-backed encryption for credentials and sensitive local secrets.
- OkHttp/HTTPS for network integrations where already used.
- Google AI Studio Gemini REST integration and a provider router abstraction.
- Optional external local model files (for example GGUF) only through an explicitly supported runtime and verified device compatibility.
- GitHub Actions for repeatable tests and APK builds.

Do not add Firebase, a hosted database, a VPS, a paid backend, or a new provider SDK merely for convenience. First demonstrate why an existing Android/local-first approach cannot satisfy the requirement and document cost, privacy, maintenance, and device impact.

## 4. Application experience

The app should retain a clean, ChatGPT-like assistant experience with a blank new conversation as the normal starting point. Keep navigation understandable and avoid duplicate controls.

Main areas documented in the current product direction:
- **Chat:** conversations, streaming responses, provider selection, attachments where supported, retry/stop, and language-aware interaction.
- **Home:** useful overview and shortcuts, not a crowded analytics dashboard.
- **Tasks:** personal tasks and reminders.
- **Notes:** quick notes and searchable personal content.
- **More / Settings:** secondary tools, account/provider configuration, permissions, privacy, integrations, and diagnostics.

UX requirements:
- Consistent visual system, readable contrast, restrained color use, and responsive spacing.
- No duplicate permission or file-import controls.
- Show loading, empty, success, failure, offline, and permission-denied states.
- Do not imply an operation succeeded until its actual result is known.
- Keep advanced settings out of the primary chat workflow.
- Test on smaller screens and the repository's supported Android versions.

## 5. AI provider system

### Expected behavior

- A provider-neutral router should select the configured provider without leaking provider-specific logic into UI screens.
- Provider configuration must be explicit and user-controlled.
- Credentials must never be hardcoded or written to logs, plaintext backups, or committed files.
- Streaming, cancellation, timeouts, error mapping, and retry behavior must be consistent.
- Privacy/offline/lockdown settings must prevent disallowed external requests at the service boundary.
- Model/provider capability differences must be visible and handled honestly.
- A local model must not be advertised as ready until the runtime, model file, device compatibility, and inference path have been verified.

### Provider extensibility

Use a stable internal contract (for example request, response/stream, cancellation, capability description, and provider status). Add a new provider only with:
- secure credential/configuration storage,
- input/output and error mapping,
- cancellation and timeout support,
- unit tests with fake transports,
- no requirement for live API keys in CI,
- privacy-gate coverage,
- setup and troubleshooting documentation.

## 6. Offline and local capabilities

Offline mode must be explicit and predictable. It should distinguish:
- deterministic local commands that do not need an LLM,
- locally stored personal data and search,
- queued actions that may be delivered later,
- optional on-device LLM inference,
- features that require an internet connection or external service.

The app must not silently send local content to a remote provider while a private/offline/lockdown mode forbids it. Downloads must support cancellation and safe cleanup; partial files must not be treated as installed models. Model management must accurately show compatibility, storage requirements, download/verification state, and runtime availability.

## 7. Personal data, automation, and integrations

- Use Room repositories for durable structured data and safe migrations.
- Use DataStore for appropriate user preferences.
- Background work must respect Android lifecycle, battery, network, foreground-service, and notification requirements.
- Scheduled actions must be observable and recover safely after process death/reboot where supported.
- External connectors must use secure token handling, scoped permissions, revocation, and clear connection status.
- Draft or preview high-impact external actions before execution where practical.
- Keep an audit trail for permission-sensitive actions without storing unnecessary personal content.
- Treat SMS, contacts, calendar, screen capture, accessibility, notifications, and microphone capabilities as sensitive. Request them only when the user invokes a feature that requires them.

## 8. Privacy and permission model

The repository documents a four-tier permission approach, privacy modes, and a master external lockdown. Agents must inspect the actual enforcement paths before modifying them.

Required principles:
- Least privilege and contextual permission requests.
- Explicit user consent for OS special access.
- High-impact actions must not be autonomously executed.
- External lockdown must block outbound AI/API/connector activity at the relevant service boundaries.
- Sensitive values must be redacted from logs and exports.
- Provide a visible way to inspect and revoke integrations/permissions.
- Record meaningful security events while avoiding excessive data collection.

## 9. Development and quality requirements

For every change:
1. Inspect call sites and existing tests before editing.
2. Keep the diff focused and explain behavior changes.
3. Add regression tests for bug fixes.
4. Preserve Room migration history and existing user data.
5. Verify coroutine cancellation and resource lifecycle behavior for asynchronous work.
6. Check Android version-specific permission and foreground-service requirements.
7. Run relevant unit/Robolectric tests, lint, and debug APK build.
8. Review the final diff for secrets, accidental broad permissions, generated files, and unrelated changes.
9. Open a PR with evidence; do not merge without owner approval.

### Definition of done

A task is complete only when:
- its acceptance criteria are met in code,
- relevant automated tests pass,
- required build/lint checks pass or are explicitly marked blocked,
- privacy and failure paths are considered,
- documentation is updated where behavior or setup changed,
- no known critical regression is left unexplained,
- the PR identifies what remains unverified.

## 10. Current feature-status baseline

The root README currently labels a number of modules as implemented, including chat, dashboard, deterministic offline commands, offline message queue, phone-control services, dynamic pages, controlled development, privacy center, integrations, focus mode, and automation. Treat these as repository documentation claims to verify, not independent test evidence.

In particular:
- A wake service or voice UI does not prove that a real offline wake-word acoustic model is bundled and working.
- OAuth flow code does not prove that a real user account completed a live end-to-end authorization.
- A CI APK build does not prove successful installation or runtime behavior on a physical device.
- A unit test does not replace permission, lifecycle, or device testing where the Android OS is involved.

## 11. Out of scope unless explicitly approved

- Publishing to Google Play.
- Paid hosting, VPS, or mandatory cloud database.
- Silent background recording or screen capture.
- Autonomous high-impact actions.
- Runtime APK/bytecode modification.
- Collecting or exporting personal data without a clear user action.
- Replacing existing architecture or UI wholesale without a documented reason and approval.

## 12. Decision log

Record important architecture/product decisions here or link a dated decision record. Each decision should include context, selected approach, alternatives considered, privacy/cost implications, and migration impact.

| Date | Decision | Owner | Status |
|---|---|---|---|
| 2026-12-30 | Introduce repository-level multi-agent coordination, isolated branches, task ownership, and PR-based integration. | Project owner / ChatGPT | Proposed in documentation PR |
