# DOC-002 — README feature-claim verification

**Agent:** ChatGPT 2 — Independent Developer / QA  
**Status:** REVIEW  
**Audit date:** 2026-12-30  
**Base branch:** `main`  
**Base SHA:** `d4dbc9c810bf0812341eb995f351ba14253e1a31`  
**Branch:** `agent/chatgpt-2/doc-002-readme-audit`

## Scope and method

Compared material README statements with the current `main` source tree, Android Gradle configuration, Room database setup, CI workflow, and available test inventory. This is a source/documentation audit, not a runtime or device certification.

## Confirmed corrections

1. **Local model format — corrected.** README said optional external `.gguf` models. `LocalLlmManager.validateModelFormat()` explicitly rejects `.gguf` and accepts `.litertlm`; model-file validation and import also require the `.litertlm` extension. The README now names `.litertlm`.
2. **Room migration version — corrected.** README described only v1→v2→v3. `PdaDatabase` declares schema version 7 and registers `MIGRATION_1_2` through `MIGRATION_6_7`. The README now states the actual version and chain. This source inspection does not certify real-user-data upgrade behavior.
3. **Build commands — corrected.** README used system `gradle`; it now uses the checked-in `./gradlew` wrapper, matching CI.
4. **Device validation wording — clarified.** README now distinguishes SDK 36 compilation/Robolectric coverage from physical-device validation. CI does not prove a real-device install/runtime pass.

## Claim classification

| README area | Classification | Source evidence / limitation |
|---|---|---|
| Kotlin/Compose app identity and Android configuration | Verified in source/config | `app/build.gradle.kts`, `MainActivity.kt`; no device claim implied |
| Room schema and migrations | Verified in source/config; runtime migration unverified | `PdaDatabase.kt`: schema version 7 and migrations 1→2 through 6→7 |
| Deterministic offline commands | Partial | `OfflineCommandProcessor.kt` implements local command handling; full language/intent coverage not independently exercised here |
| Optional on-device LLM | Partial | `LocalLlmManager.kt` implements LiteRT-LM model lifecycle; only `.litertlm` is supported, not GGUF; actual device inference not run in this audit |
| Offline message queue | Partial | `OfflineMessageQueueManager.kt` contains Room/WorkManager scheduling and dispatch paths; live SMS/provider delivery was not tested |
| Dynamic pages | Partial | `DynamicPageSchema.kt` supplies declarative schema validation/serialization and UI/source paths exist; end-to-end persistence/UI coverage not certified here |
| Focus mode and automation | Partial | `FocusModeManager.kt` and `AutomationEngine.kt` contain session/scheduling logic; OS special-access and real background timing were not device-tested |
| Privacy/security and connectors | Partial | Security and connector implementations exist; this audit does not certify every service boundary or live OAuth/provider behavior |
| SDK/device compatibility | Partial | Gradle targets SDK 36 and CI uses Robolectric SDK 36; no physical-device test is evidenced by that CI workflow |

## Validation limits

- Inspected source/configuration and CI definitions on base SHA `d4dbc9c810bf0812341eb995f351ba14253e1a31`.
- No local Gradle build, test, lint, live OAuth, live messaging, or physical-device run was performed in this audit session.
- The current CI workflow executes `:app:testDebugUnitTest`, `:app:lintDebug`, and `:app:assembleDebug`; it does not execute `:app:connectedDebugAndroidTest`.
- Do not interpret source presence or a debug APK build as proof of end-to-end feature behavior.

## Handoff

- Changed files: `README.md`, `docs/DOC-002-readme-feature-claim-audit.md`
- Behavior changed: none; documentation accuracy only.
- QA-001 remains in REVIEW in PR #24; this DOC-002 audit is a separate queued task and separate branch.
- Next action: ChatGPT 1 reviews the evidence and the focused README corrections. No merge or DONE status is claimed.
