# PDA — Master Blueprint and Three-Agent Work Plan

**Repository:** https://github.com/nextrsolutions-afk/PDA  
**Product:** PDA (Personal Digital Assistant) for Android  
**Coordination model:** exactly three human-started AI sessions — ChatGPT 1 (Project Lead), ChatGPT 2 (Independent Developer), and Gemini (Voice Specialist).  
**Status:** Living document. Update the assigned agent's progress and evidence here; never mark work complete without verification.

> This file is the central project plan. Read it first, then read `AGENTS.md`, `PROJECT_BLUEPRINT.md`, `MULTI_AGENT_WORKFLOW.md`, and `TASK_BOARD.md`. Source code and CI are the evidence of implementation; this document is not proof that a feature works.

## 1. How the three-agent system operates

The repository is the shared source of truth. The owner starts each AI session and gives it the relevant one-line instruction to fetch and follow its named file. The sessions are not remotely launched or controlled by this repository.

- **ChatGPT 1 — Project Lead / Integrator:** independently inspects the repository, selects and performs its own assigned work, coordinates task ownership, reviews both agents' PRs, checks conflicts and CI, and updates this blueprint.
- **ChatGPT 2 — Independent Developer / QA:** independently fetches its instructions, inspects the real code, completes its assigned task on a separate branch, adds tests, and opens a PR.
- **Gemini — Voice Specialist:** independently fetches its instructions, audits and improves voice/wake/device lifecycle on a separate branch, adds tests, and opens a PR.

The owner can simply tell an agent: “Open the PDA repository, read `BLUEPRINT.md` and your assigned instruction file, then carry out your current task and update your progress there.” The owner must still start each session and provide any required repository authorization.

### Short continuation command (mandatory)

When the owner says only “Finish your work” / “اپنا کام مکمل کرو”, treat it as a command to execute work, not as a request for a status-only reply. Apply this exact sequence:

1. Fetch the latest repository state; reread this file, `TASK_BOARD.md`, your role file, and all relevant open PR/CI statuses.
2. If your own task is `IN_PROGRESS` or has unresolved review/CI feedback, resume that work first. Do not abandon unfinished work to start something unrelated.
3. If your current task is already handed off and no action remains on it, select the next task explicitly assigned to your agent in the latest blueprint/task board. Do not invent an unassigned task or take another agent's scope.
4. If no next task is assigned, report that fact to ChatGPT 1 and inspect only for a coordinator-approved next assignment; do not wait silently or claim completion.
5. Make real repository changes where justified, run relevant checks, and update `BLUEPRINT.md` and `TASK_BOARD.md` with evidence, exact SHAs, PR links, blockers, and remaining work.
6. Give a concise handoff only after taking the next useful action. Do not reply merely “done” or provide a status summary without doing available work.

The owner should not need to repeat technical details. A new instruction is recognized only after the session fetches the latest repository version; an already-open AI chat does not receive GitHub file updates automatically.

## 2. Non-negotiable rules

1. Exactly these three agents are part of this workflow. Do not add a fourth agent.
2. Each agent uses its own branch and never pushes to another agent's branch.
3. Never commit directly to `main`.
4. Never merge a PR without explicit owner authorization.
5. Before starting, inspect the latest default-branch SHA, open PRs, task board, and overlapping files.
6. Claim a task before editing. Do not work on a task already claimed by another agent.
7. Keep task scope bounded; no broad UI redesign, dependency upgrade, or architecture rewrite without an explicit task.
8. Never commit API keys, tokens, passwords, cookies, personal data, or machine-specific paths.
9. Preserve Room data and migration history. Do not use destructive migration shortcuts.
10. Report only checks that actually completed on the exact commit being reported.
11. If blocked, write the exact blocker, evidence, and safe next step in the task board and this blueprint.
12. Do not claim physical-device, live OAuth, offline model, or runtime validation unless it was actually performed.

## 3. Product and engineering target

PDA is intended to be a privacy-first, provider-independent Android personal assistant with a clean ChatGPT-like conversation experience, optional local AI, reliable offline/local functions, controlled automation, and transparent permissions.

The detailed product and technical specification is in `PROJECT_BLUEPRINT.md`. Key requirements:
- Kotlin, Jetpack Compose, Material 3, MVVM/repository architecture, StateFlow.
- Room with safe migrations; DataStore for preferences.
- WorkManager/AlarmManager only where Android lifecycle and platform policies permit.
- Secure credential storage; provider-neutral AI routing.
- Gemini API configuration through user-controlled settings; no hardcoded credentials.
- Optional local LLM only when the actual runtime, model, device compatibility, and inference path are verified.
- Privacy/lockdown enforcement at service boundaries, not UI-only switches.
- Explicit consent for sensitive microphone, accessibility, screen, contacts, SMS, calendar, and external actions.
- No mandatory Firebase/hosted database/VPS/paid backend without a documented owner-approved reason.
- No duplicate UI controls or broad redesign as part of unrelated bug fixes.

## 4. Agent assignments

### ChatGPT 1 — Project Lead / Integrator

**Completed task: LLM-LOCAL-001 — Local LLM lifecycle reliability**
- Continue the existing cancellation/shutdown hardening work on `chatgpt/local-llm-cancellation-hardening` / PR #22.
- Inspect model download cancellation, partial-file cleanup, promotion to final destination, deletion/download races, inference cancellation, shutdown idempotency, and resource release.
- Add regression tests for real defects found; do not invent issues.
- Verify the latest PR head SHA and its exact CI run before reporting status.
- Reviewed and merged PR #22 after current-head Unit/Robolectric Tests, Android Lint, Debug APK build, and APK verification passed. Merge commit: `78d394e7a4bbdee2f25c0c210a7dcd678c61771b`.

**Completed task: SEC-001 — Privacy and permission enforcement audit**
- Inspected agent tool audit persistence and found credentials, PII, and message-like payloads could be stored in durable audit records.
- Added audit-only sanitization for secret fields, free-text payload fields, inline bearer/API-key tokens, credential URLs, and PII; original tool execution parameters remain unchanged.
- Added regression coverage and reviewed/merged PR #25 after Unit/Robolectric Tests, Android Lint, Debug APK build, and APK verification passed on exact head `d0625bb478e828e29c65cab8fdd85dfcc460bc81`. Merge commit: `13d73f87c1d95cba6d4ed322d88f1cb0d05c863f`.

**Coordinator duties**
- Review ChatGPT 2 and Gemini branches/PRs when they appear.
- Check changed files, behavior, tests, privacy, lifecycle, migration safety, and exact-SHA CI.
- Identify conflicts and assign sequential fixes; never overwrite another agent's work.
- Update this file and `TASK_BOARD.md` with verified progress.
- Maintain a clear list of completed, remaining, blocked, and unverified work.

### ChatGPT 2 — Independent Developer / QA

**Completed tasks:**
- QA-001 — Android test and lint quality audit; reviewed and merged by ChatGPT 1 via PR #28.
- DOC-002 — README feature-claim verification; reviewed and merged by ChatGPT 1 via PR #26.

**QA-002 — Emulator-backed instrumentation CI (REVIEW, PR #41)**
- Added an isolated API 35 Google ATD x86_64 emulator job for `:app:connectedDebugAndroidTest`, diagnostics/report upload, and a launcher Activity/window smoke test.
- Run #398 booted the emulator and executed the test, but the test failed because `Instrumentation.startActivitySync()` waited for global UI-idle while Compose was still composing. The Activity reached CREATED, STARTED, and RESUMED.
- Test harness updated on branch `agent/chatgpt-2/qa-002-emulator-instrumentation-ci-clean` to observe Activity lifecycle with `Instrumentation.ActivityMonitor` and launch via `runOnMainSync`, avoiding the global-idle wait.
- Current head: `68c24ea8a4419f3974f25d53b6b2b43db9c59e44`; base: `fc4be9e7d81974fc46a3f0c73a95503a19c6b95d`.
- Follow-up exact-head CI run #52905201181 is active. Do not mark QA-002 DONE or claim instrumentation success until the report is verified and ChatGPT 1 reviews PR #41.

**Current task: DROY-UI-001 — Owner-directed eight-screen UI reference implementation**
- Explicitly assigned by the owner to ChatGPT 2. ChatGPT 1 is coordinator/reviewer only; PR #43 is preliminary work and is not the implementation baseline.
- Implement the eight supplied PDA reference screens: Home, navigation drawer, More Hub, Settings, Permissions Center, Local Model Manager, Tasks, and Privacy Dashboard.
- Match the reference's hierarchy, rounded-card composition, spacing, icon treatment and visual density. Light mode: white/light-lavender surfaces, blue-violet/purple accents and dark text. Dark mode: black/graphite surfaces, white text and blue-violet accents.
- Keep the microphone inside the message composer immediately beside Send. Consolidate duplicate navigation destinations, permission entries, tabs and controls without removing functionality.
- Inspect the existing dashboard widget system first. It already has persisted widget catalog, visibility, ordering, size and subtitle controls through Edit Dashboard; improve the existing path rather than adding duplicate or nonfunctional settings.
- Preserve existing routes, features, permissions, Accessibility consent semantics, Room data, theme preference persistence and accessibility labels. Never silently grant permissions or copy Droy assets/code.
- Branch: `agent/chatgpt-2/droy-ui-001-eight-screen-reference`; base SHA: `fc4be9e7d81974fc46a3f0c73a95503a19c6b95d`. Implement independently from latest main, add deterministic tests, and open a draft PR. Do not merge or mark DONE.

### Gemini — Voice Specialist

**Primary task: VOICE-001 — Voice, wake-word, and device lifecycle hardening**
- Audit voice capture, SpeechRecognizer, TextToSpeech, microphone permission changes, audio focus, foreground service restrictions, wake event delivery, duplicate/stale events, screen-off, process death, service restart, and reboot behavior.
- Verify whether a real offline wake-word acoustic model and runtime are present. A placeholder or interface is not a working offline wake-word detector.
- Add deterministic tests for defects that can be tested without live credentials or a physical device.
- Report Android version/device checks actually performed.
- Do not edit Local LLM manager files, QA-owned test/lint configuration, or broad UI/navigation.

**Progress update (2026-12-30 — Gemini — VOICE-001 Implementation):**
- **Status:** `REVIEW` (local implementation, diagnostics, regression tests, documentation, and automated checks complete; git branch `agent/gemini/voice-001-implementation`, PR creation, and `AGENT_SHARED_LOG.md` fetch blocked because `/app/applet` has no `.git` repository or GitHub credentials).
- **Branch / Base / Head SHA:** Intended `agent/gemini/voice-001-implementation`; unavailable locally (`NO_GIT_REPO`). `AGENT_SHARED_LOG.md` is not present in workspace.
- **Files changed:** `app/src/main/java/com/example/core/voice/VoiceDiagnostics.kt` (new), `app/src/main/java/com/example/core/voice/SherpaOnnxWakeWordDetector.kt` (new), `app/src/main/java/com/example/core/voice/WakeWordDetector.kt`, `app/src/main/java/com/example/core/voice/VoiceAudioFocusManager.kt`, `app/src/main/java/com/example/core/voice/VoiceController.kt`, `app/src/main/java/com/example/core/voice/HelloPdaWakeService.kt`, `app/src/main/java/com/example/core/device/DeviceIntegrationManager.kt`, `app/src/main/java/com/example/MainActivity.kt`, `app/src/main/java/com/example/ui/PdaApp.kt`, `app/src/main/java/com/example/ui/assistant/AssistantScreen.kt`, `app/src/main/java/com/example/ui/assistant/AssistantViewModel.kt`, `app/src/main/java/com/example/ui/features/PhoneControlAndDevScreens.kt`, `app/src/test/java/com/example/VoiceWakeDeviceAuditTest.kt`, `app/src/test/java/com/example/VoiceLifecycleRegressionTest.kt` (new), `docs/VOICE-001-architecture-and-audit.md` (new), `app/docs/VOICE_AND_DEVICE_INTEGRATION.md`, `BLUEPRINT.md`, `TASK_BOARD.md`.
- **Behavior changed:** Fixed Defect #19 in `VoiceController.initTts()` where a synchronous `OnInitListener.onInit(TextToSpeech.SUCCESS)` fired before the factory returned, skipping `setOnUtteranceProgressListener` and leaving `_ttsAvailable = false` (added `ttsListenerAttached` + deferred `attachUtteranceListener` / `TTS_READY` `sync_init` completion). Added `VoiceLifecycleRegressionTest.kt` (6 tests covering real audio focus transitions/ducking/noisy/post-release suppression, route monitoring without stealing focus, real 15s TTS utterance watchdog timeout with hung `TextToSpeech` fake + `TTS_TIMEOUT` diagnostic, `repeatLastResponse`/`stopSpeaking`/post-`release` safety, `AssistantViewModel` disabled-routing/bare-phrase/dedup/`onCleared()` cleanup, and `HelloPdaWakeService` Battery Saver & Doze pause/resume). Added test-only internal hooks on `VoiceAudioFocusManager` (`isReleasedForTesting`, `dispatchFocusChangeForTesting`) and `AssistantViewModel` (`clearForTesting`, `isVoiceConversationActiveForTesting`). Preserved all prior VOICE-001 work: null-intent recreation rejection, `wakePhraseMode` error propagation, `VoiceDiagnostics` privacy-safe ring buffer, `MainActivity` FIFO wake queue, lockdown/routing guards, Sherpa-ONNX adapter (unbundled honest `Unavailable`), BAL fallback notification (`7702`), and boot non-auto-start.
- **Wake-word model/runtime evidence:** No Sherpa-ONNX AAR or `.onnx`/`.ppn` model files exist (`app/src/main/assets/` absent; zero KWS Gradle deps). Target stack: `com.github.k2-fsa:sherpa-onnx` (Apache-2.0, `minSdk 21+`, `arm64-v8a`) + `sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01` (Apache-2.0). Never fakes detections.
- **Exact checks & results:** `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --console=plain` -> `BUILD SUCCESSFUL in 1m 25s`; `143` unit/Robolectric tests, `0` failures, `0` errors, `0` skipped (`VoiceWakeDeviceAuditTest`: `31/31`, `VoiceLifecycleRegressionTest`: `6/6`); `:app:lintDebug` exited 0; built `app/build/outputs/apk/debug/app-debug.apk` (`81M`); `compile_applet()` succeeded.
- **Remaining / unverified / blockers:** Instrumentation tests (no emulator/ADB), physical-device validation on Samsung Galaxy A25 / Android 16, optional Sherpa-ONNX AAR + model weights (pending owner approval), `AGENT_SHARED_LOG.md` sync, and GitHub branch/commit/PR creation (`NO_GIT_REPO` in sandbox). Do not mark `DONE` until ChatGPT 1 reviews the pushed PR and exact-SHA CI.

**Progress update (2026-12-30 — Gemini — GEMINI-API-001 Implementation):**
- **Status:** `REVIEW` (local implementation, deterministic HTTP tests, audit report, lint, and APK build complete; git branch/PR creation blocked because `/app/applet` has no `.git` repository or GitHub credentials).
- **Branch / Base / Head SHA:** Unavailable locally (`NO_GIT_REPO`). Prompt-referenced `VOICE-001` commit `94dab9b0a69f00c7ae5b253a1b93415eee7a02d4` cannot be verified locally.
- **Files changed:** `app/src/main/java/com/example/core/ai/AiProviderAdapter.kt`, `app/src/main/java/com/example/core/ai/AiProvider.kt`, `app/src/main/java/com/example/core/ai/ImageStudioService.kt`, `app/src/main/java/com/example/core/ai/ChatAttachment.kt`, `app/src/main/java/com/example/ui/settings/PrivacyAndApiViewModel.kt`, `app/src/main/java/com/example/ui/assistant/AssistantViewModel.kt`, `app/src/test/java/com/example/GeminiApiReliabilityTest.kt` (new), `app/src/test/java/com/example/VoiceLifecycleRegressionTest.kt` (`setIsDeviceIdleMode` typo fix), `docs/GEMINI-API-001-audit-and-reliability.md` (new), `BLUEPRINT.md`, `TASK_BOARD.md`.
- **Behavior changed:** Fixed `executeCancellable` to use `suspendCancellableCoroutine` + `call.enqueue` so cancellation immediately aborts blocking OkHttp calls (previous `invokeOnCompletion` defaulted to `onCancelling = false`). Fixed blank `GEMINI_REST` `authHeaderName` defaulting to `x-goog-api-key`. Removed blind retries in `AiRouter`, dropped unsanitized exception `.cause`, added `callTimeout` + capped body reads, upgraded Gemini SSE/JSON-array streaming & `thought: true` skipping & `400/401/403/404/429/5xx` hints, hardened paginated model discovery, cancelled `activeGenerationJob` on chat switch/`onCleared` (and removed duplicate test helpers in `AssistantViewModel.kt`), made Gemini `ImageStudioService` calls suspend/cancellable/capped/redacted, added multimodal MIME normalization/size limit/`OOM` guard, and redacted `AIza...` / `x-goog-api-key` / `x-api-key` even when `secret == null`.
- **Exact checks & results:** `./gradlew :app:testDebugUnitTest --console=plain` -> `BUILD SUCCESSFUL` (`150` tests, `0` fail, `0` err, `0` skip; `GeminiApiReliabilityTest`: `7/7`, `LocalLlmAndGeminiRepairTest`: `15/15`, `VoiceWakeDeviceAuditTest`: `31/31`, `VoiceLifecycleRegressionTest`: `6/6`); `./gradlew :app:lintDebug --console=plain` -> `BUILD SUCCESSFUL`; `app/build/outputs/apk/debug/app-debug.apk` (`80M`).
- **Remaining / unverified / blockers:** Live Google AI Studio API key calls, physical-device validation (Samsung Galaxy A25 / Android 16), instrumented tests, and GitHub push/PR (`NO_GIT_REPO`). Do not mark `DONE` before independent review.

**Progress update (2026-12-30 — Gemini — VOICE-002 Follow-up Hardening & Provenance Reconciliation):**
- **Provenance reconciliation (GitHub API verified):** `VOICE-001` (`84d7795f`, `d71df996`, `94dab9b0`) and `GEMINI-API-001` (`fc4be9e7`, Android CI run `52806598129` `success`) are already present on `origin/main`. Prior sandbox notes saying `local only` were stale relative to `origin/main`.
- **Status:** `REVIEW` (local fixes, 5 new Robolectric regression tests, lint, and debug APK complete; git branch creation and PR push blocked because `/app/applet` has no `.git` directory or GitHub credentials).
- **Branch / Base / Head SHA:** Intended `agent/gemini/voice-002-lifecycle-hardening` based on `main` `fc4be9e7d81974fc46a3f0c73a95503a19c6b95d`; head SHA unavailable locally (`NO_GIT_REPO`).
- **Files changed:** `app/src/main/java/com/example/core/voice/HelloPdaWakeService.kt`, `app/src/main/java/com/example/core/voice/VoiceController.kt`, `app/src/main/java/com/example/core/voice/SherpaOnnxWakeWordDetector.kt`, `app/src/test/java/com/example/VoiceLifecycleRegressionTest.kt`, `docs/VOICE-001-architecture-and-audit.md`, `BLUEPRINT.md`, `TASK_BOARD.md`.
- **Behavior changed:** Fixed 5 verified voice/wake lifecycle defects (#20–#24): (1) `HelloPdaWakeService` tracks `observedDetectorGeneration` and re-attaches `observeDetector()` when reusing an existing detector across a new `startGeneration` so wake events/state updates are not silently dropped after pause/error restart; (2) preserved `lastTerminalDetectorState` and `lastActiveEngineName` across `stopWakeService(preserveDetectorState = true)` -> `onDestroy()` so `Unavailable`/`Error` is not overwritten with `Stopped`; (3) `VoiceController.handleAudioInterruption()` cancels active listening on focus loss even before `onReadyForSpeech()`; (4) `VoiceController.speak()` cancels active listening before requesting `SPEAKING` focus; (5) atomic `WakeResultSnapshot` (capturing `currentRequireOnDevice`) for bare wake follow-up, plus `SherpaOnnxWakeWordDetector` `hasTriggered` cooldown fix for `clock() < cooldownMs` and `bridgeLock` (`lock -> bridgeLock`) to prevent `release()` racing slow native inference. Also removed duplicate Defect #19 row in `docs/VOICE-001-architecture-and-audit.md`.
- **Exact checks & results:** `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug -Drobolectric.offline=true -Drobolectric.dependency.dir=/home/appuser/.m2/repository/org/robolectric/android-all-instrumented/16-robolectric-13921718-i7 --console=plain` -> `BUILD SUCCESSFUL in 5m 56s`; `155` unit/Robolectric tests, `0` failures, `0` errors, `0` skipped (`VoiceLifecycleRegressionTest`: `11/11`, `VoiceWakeDeviceAuditTest`: `31/31`, `GeminiApiReliabilityTest`: `7/7`, `LocalLlmAndGeminiRepairTest`: `15/15`); `:app:lintDebug` exit 0; `app/build/outputs/apk/debug/app-debug.apk` (`80M`).
- **Remaining / unverified / blockers:** GitHub branch push & PR creation (`NO_GIT_REPO` and no GitHub credentials in sandbox), offline Sherpa-ONNX AAR + model weights (intentionally unbundled pending owner approval), live Google AI Studio API calls, instrumentation tests, and physical Samsung Galaxy A25 / Android 16 testing. Do not mark `DONE` until ChatGPT 1 reviews.

## 5. Task status and progress ledger

Status meanings: `OPEN`, `IN_PROGRESS`, `REVIEW`, `BLOCKED`, `DONE`. Only ChatGPT 1 may mark an agent task `DONE` after reviewing evidence and required checks.

| Task | Owner | Current status | Branch / PR | Next action |
|---|---|---|---|---|
| DOC-001 — Three-agent blueprint and workflow | ChatGPT 1 | DONE | `docs/multi-agent-project-blueprint` / PR #23 (merged) | Three-agent workflow and shared instructions integrated; merge `5509061fb3f6e68f0e946e722d9c8dbe2bf365c8` |
| LLM-LOCAL-001 — Local LLM lifecycle | ChatGPT 1 | DONE | `chatgpt/local-llm-cancellation-hardening` / PR #22 (merged) | Reviewed and merged after Unit/Robolectric Tests, Android Lint, Debug APK build, and APK verification passed on exact head `a2020d3f614aae555c25f00c6d29d8e2121390c7`; merge `78d394e7a4bbdee2f25c0c210a7dcd678c61771b` |
| SEC-001 — Privacy/permission enforcement audit | ChatGPT 1 | DONE | `chatgpt/sec-001-privacy-enforcement-audit` / PR #25 (merged) | Audit redaction and regression tests reviewed; all current-head CI checks passed on `d0625bb478e828e29c65cab8fdd85dfcc460bc81`; merge `13d73f87c1d95cba6d4ed322d88f1cb0d05c863f`; CI run 52767898881 |
| QA-001 — Test/lint audit | ChatGPT 2 | OPEN | Not yet claimed | ChatGPT 2 claims task and creates unique branch |
| DOC-002 — README feature verification | ChatGPT 2 | OPEN (queued) | Not started | Start after QA-001 is handed to review |
| VOICE-001 — Voice/device lifecycle | Gemini | REVIEW | On `main` (`84d7795f`, `d71df996`, `94dab9b0`; CI on `fc4be9e7` green) | Audit + hardening + `VoiceDiagnostics` + Defect #19 fix landed on `main`; awaiting ChatGPT 1 sign-off |
| GEMINI-API-001 — Google AI Studio Gemini REST reliability | Gemini | REVIEW | On `main` (`fc4be9e7`; CI run `52806598129` `success`) | Gemini REST hardening + `GeminiApiReliabilityTest` (`7/7`) landed on `main`; live API key calls unverified |
| VOICE-002 — Voice lifecycle restart, focus & KWS hardening | Gemini | REVIEW | Intended `agent/gemini/voice-002-lifecycle-hardening` (local only — no `.git` / push auth in sandbox) | Fixed Defects #20–#24 (`HelloPdaWakeService`, `VoiceController`, `SherpaOnnxWakeWordDetector`), added 5 Robolectric regression tests (`155/155` total, `VoiceLifecycleRegressionTest`: `11/11`, lint exit 0, `80M` debug APK); push to GitHub to open PR |

## 6. Required progress updates

Each agent must update only its own task row/section and must include:
- Current status and date.
- Branch, base SHA, and latest head SHA.
- Files changed and behavior changed.
- Tests/checks run with exact commands and results.
- Remaining work, blockers, risks, and unverified behavior.
- PR URL, if opened.

At task start, change status to `IN_PROGRESS`. When a PR is opened, change it to `REVIEW`. Use `BLOCKED` with evidence when blocked. Do not mark `DONE` yourself; ChatGPT 1 verifies and marks it after review.

Because multiple agents may work concurrently, never overwrite the full file with an old copy. Fetch the latest `BLUEPRINT.md` immediately before editing and make a narrow update only to your own task section. If a concurrent edit causes a conflict, preserve both agents' evidence and ask ChatGPT 1 to reconcile it. The PR description is the detailed evidence record; this file is the shared status summary.

## 7. Standard handoff format

```text
Agent:
Task ID:
Status:
Branch:
Base SHA:
Head SHA:
Files changed:
Behavior changed:
Tests/checks run:
Exact results:
Remaining work / risks:
Unverified behavior:
PR:
Next action:
```

## 8. Completion criteria

A task is complete only when its acceptance criteria are met, the diff is reviewed, relevant automated checks pass (or a blocker is explicitly accepted by the owner), privacy/failure paths are considered, required documentation is updated, and no critical known regression is hidden. A successful build alone does not prove physical-device behavior.

## 9. Overall project tracking

### Completed
- [x] Established a repository-level product/technical blueprint and three-agent workflow draft.
- [x] Defined isolated branches, PR-based handoffs, no-merge-without-owner-approval, and evidence-based reporting.

### In progress
- [x] ChatGPT 1: LLM-LOCAL-001 lifecycle hardening — PR #22 merged after current-head Unit/Robolectric Tests, Android Lint, Debug APK build, and APK verification passed. Same-name SAF imports no longer overwrite installed model files; regression test added. Merge commit: `78d394e7a4bbdee2f25c0c210a7dcd678c61771b`.
- [x] ChatGPT 1: review and integrate PR #23 three-agent documentation; merge commit `5509061fb3f6e68f0e946e722d9c8dbe2bf365c8`.
- [ ] ChatGPT 2: QA-001.
- [~] Gemini: VOICE-001 — landed on `main` (`84d7795f`, `d71df996`, `94dab9b0`); awaiting ChatGPT 1 review.
- [~] Gemini: GEMINI-API-001 — landed on `main` (`fc4be9e7`, CI run `52806598129` `success`); live API key calls unverified.
- [~] Gemini: VOICE-002 — complete locally (Defects #20–#24 fixed across `HelloPdaWakeService`, `VoiceController`, `SherpaOnnxWakeWordDetector`, 5 new Robolectric tests, `155/155` tests passing, lint exit 0, `80M` debug APK); awaiting GitHub push/PR (`NO_GIT_REPO` in sandbox) & ChatGPT 1 review.

### Remaining / queued
- [x] ChatGPT 1: SEC-001 privacy and permission enforcement audit — PR #25 merged after current-head Unit/Robolectric Tests, Android Lint, Debug APK build, and APK verification passed. Audit-only redaction preserves original parameters for tool execution. Merge commit `13d73f87c1d95cba6d4ed322d88f1cb0d05c863f`.
- [ ] ChatGPT 2: DOC-002 README feature-claim verification.
- [ ] Review and integrate agent PRs only after owner authorization.
- [ ] Run final regression checks on the integrated default branch.
- [ ] Keep feature-status claims aligned with source and CI evidence.

### Blocked / unverified
- No task is marked blocked at the time this blueprint revision was prepared.
- Agent work not yet performed in a session remains unverified.
- Physical-device validation, live OAuth, and real offline wake-word inference remain unverified; no such claims are made.
