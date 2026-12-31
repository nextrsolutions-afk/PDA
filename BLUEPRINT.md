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

**DROY-UI-001 — Owner-directed UI reference implementation (HANDOFF TO CHATGPT 2)**
- **Assigned owner:** ChatGPT 2 — Independent Developer / QA. ChatGPT 1 must not implement the UI feature; ChatGPT 1 reviews the resulting PR and CI.
- **Reference:** The owner's eight-screen PDA UI concept image supplied in the conversation on 2026-12-31. This is the required visual target, not merely loose inspiration. The image itself could not be uploaded to Library because its storage limit was reached; the detailed screen-by-screen specification is retained in this blueprint and memory.
- **Required screens:** (1) Home assistant screen with illustrated assistant, greeting, quick prompt chips, large composer and bottom navigation; (2) left drawer with Home, Library, Tasks, Notes, Reminders, Planner, More Hub, Settings, Permissions and About plus Light Mode toggle; (3) More Hub with hero banner and two-column feature grid; (4) Settings list with app/version, Permissions Center, Local Model Manager, AI Providers, Google Drive, Multiple Accounts, Appearance and Privacy Dashboard; (5) Permissions Center with grouped permission states and Manage Permissions; (6) Local Model Manager with installed-model readiness and download action; (7) Tasks with All/Pending/Completed filters, add action and progress card; (8) Privacy Dashboard with protection state, storage/private metrics and data management.
- **Visual target:** Match the reference's overall composition, hierarchy, rounded cards, spacing, icon treatment and polished Android-native feel. Light mode uses white/light-lavender surfaces, vivid blue-violet/purple accents and dark text. Dark mode uses black/graphite surfaces, white text and blue-violet accents. Keep contrast and touch targets accessible.
- **Exact interaction adjustments:** Put the microphone control inside the message composer, immediately beside the Send button; do not place it elsewhere on the screen. Audit the whole app for duplicate actions, duplicate permission entries, duplicate navigation destinations and repeated settings/widgets; consolidate each function to one canonical entry/tab without removing functionality. Keep one clear tab per destination.
- **Widget customization:** Add a user-facing widget customization entry in the appropriate settings/appearance area so the user can adjust supported widget presentation later. First inspect existing widget architecture and preferences; expose only real supported settings and persist choices. Do not invent controls that have no implementation.
- **Preservation:** Keep PDA's existing feature implementations, routes, permission/Accessibility consent semantics, data and theme persistence. Do not add or silently grant Accessibility access. No copied Droy code, screenshots, characters or proprietary assets; implement the owner's supplied PDA concept using original assets or existing PDA assets.
- **Implementation branch:** ChatGPT 2 must create and use its own branch from the latest `main`; do not use ChatGPT 1's branch. Record exact base/head SHAs and PR link in the task board.
- **Acceptance:** Full source review, deterministic tests for navigation/duplicate-entry behavior and widget preference persistence, Android lint, unit/Robolectric tests and debug APK CI on the exact PR head. No physical-device claim without an actual device test. No merge without explicit owner authorization.

**Coordinator duties**
- Review ChatGPT 2 and Gemini branches/PRs when they appear.
- Check changed files, behavior, tests, privacy, lifecycle, migration safety, and exact-SHA CI.
- Identify conflicts and assign sequential fixes; never overwrite another agent's work.
- Update this file and `TASK_BOARD.md` with verified progress.
- Maintain a clear list of completed, remaining, blocked, and unverified work.

### ChatGPT 2 — Independent Developer / QA

**Primary task: QA-001 — Android test and lint quality audit**
- Inspect CI workflows, Gradle test configuration, unit tests, Robolectric tests, instrumentation tests, and lint configuration.
- Identify concrete coverage gaps with source/test evidence.
- Fix one bounded high-value gap only if it does not overlap ChatGPT 1 or Gemini.
- Add deterministic regression tests where practical.
- Do not change Gradle/plugin versions or shared build configuration unless evidence shows that is the only safe solution and the scope is explicitly approved.
- Open a draft PR and report exact commands/results.

**Next task: DROY-UI-001 — Owner-directed UI reference implementation**
- This task is explicitly assigned by the owner to ChatGPT 2. Follow the full DROY-UI-001 specification under ChatGPT 1's coordination section.
- Before coding, inspect latest `main`, current open PR #43, all relevant Compose screens, theme and widget preference architecture, and existing tests.
- Create a fresh ChatGPT 2-owned branch from latest `main`; do not use or push to ChatGPT 1's branch.
- Implement the supplied eight-screen reference faithfully, including the microphone beside Send, duplicate-control consolidation and supported widget customization.
- Add tests and open a draft PR. ChatGPT 1 will independently review the diff and exact-head CI.
- DOC-002 remains queued until DROY-UI-001 is handed to review.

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

## 5. Task status and progress ledger

Status meanings: `OPEN`, `IN_PROGRESS`, `REVIEW`, `BLOCKED`, `DONE`. Only ChatGPT 1 may mark an agent task `DONE` after reviewing evidence and required checks.

| Task | Owner | Current status | Branch / PR | Next action |
|---|---|---|---|---|
| DOC-001 — Three-agent blueprint and workflow | ChatGPT 1 | DONE | `docs/multi-agent-project-blueprint` / PR #23 (merged) | Three-agent workflow and shared instructions integrated; merge `5509061fb3f6e68f0e946e722d9c8dbe2bf365c8` |
| LLM-LOCAL-001 — Local LLM lifecycle | ChatGPT 1 | DONE | `chatgpt/local-llm-cancellation-hardening` / PR #22 (merged) | Reviewed and merged after Unit/Robolectric Tests, Android Lint, Debug APK build, and APK verification passed on exact head `a2020d3f614aae555c25f00c6d29d8e2121390c7`; merge `78d394e7a4bbdee2f25c0c210a7dcd678c61771b` |
| SEC-001 — Privacy/permission enforcement audit | ChatGPT 1 | DONE | `chatgpt/sec-001-privacy-enforcement-audit` / PR #25 (merged) | Audit redaction and regression tests reviewed; all current-head CI checks passed on `d0625bb478e828e29c65cab8fdd85dfcc460bc81`; merge `13d73f87c1d95cba6d4ed322d88f1cb0d05c863f`; CI run 52767898881 |
| QA-001 — Test/lint audit | ChatGPT 2 | OPEN | Not yet claimed | ChatGPT 2 claims task and creates unique branch |
| DOC-002 — README feature verification | ChatGPT 2 | OPEN (queued) | Not started | Start after QA-001 is handed to review |
| VOICE-001 — Voice/device lifecycle | Gemini | REVIEW | `agent/gemini/voice-001-implementation` (pending push — no `.git` in sandbox) | Audit + hardening + `VoiceDiagnostics` + FIFO queue + Defect #19 sync TTS fix + `VoiceLifecycleRegressionTest` done locally (`143/143` tests, `31/31` audit + `6/6` lifecycle, lint exit 0, `81M` debug APK); sync to GitHub to open PR |
| GEMINI-API-001 — Google AI Studio Gemini REST reliability | Gemini | REVIEW | Local only — no `.git` in sandbox | Immediate OkHttp cancellation, `x-goog-api-key` default, no blind retries, secret redaction, SSE/JSON-array/model discovery/multimodal hardening, `docs/GEMINI-API-001-audit-and-reliability.md` (`150/150` tests, `GeminiApiReliabilityTest`: `7/7`, lint exit 0, `80M` debug APK); sync to GitHub to open PR |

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
- [~] Gemini: VOICE-001 — complete locally (`docs/VOICE-001-architecture-and-audit.md`, `VoiceDiagnostics`, FIFO wake queue, null-intent recreation guard, `wakePhraseMode` error propagation, Defect #19 sync TTS `OnInitListener` fix, Sherpa-ONNX adapter, `VoiceLifecycleRegressionTest`, `143/143` tests, lint exit 0, `81M` debug APK); awaiting GitHub push/PR, `AGENT_SHARED_LOG.md` sync, & ChatGPT 1 review.
- [~] Gemini: GEMINI-API-001 — complete locally (`docs/GEMINI-API-001-audit-and-reliability.md`, immediate OkHttp cancellation, `x-goog-api-key` default, no blind retries, secret redaction, SSE/JSON-array/discovery/multimodal hardening, `GeminiApiReliabilityTest`: `7/7`, `150/150` tests, lint exit 0, `80M` debug APK); awaiting GitHub push/PR & ChatGPT 1 review.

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
