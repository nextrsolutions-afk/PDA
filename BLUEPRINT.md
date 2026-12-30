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

**Current task: DRIVE-001 — Google Drive cache integrity (integration review)**
- Reviewed the agent implementation on PR #33: same-file download/release mutex, deterministic release-vs-refresh regression test, SHA-256 account namespace, cache rollback/path checks, cancellation handling, and resumable-upload boundary coverage.
- PR #33 diverged from current main by 2 commits. To preserve the latest merged Gemini voice work without touching the agent branch, copied only the two reviewed Drive files onto fresh branch `chatgpt/drive-001-main-integration` / PR #38.
- PR #38 head: `b01d0c8ec0a0539c565746c92f5e5009eebb162f`; base: `84d7795fa86264a1cc7f2534b52bba9ad5dff142`; diff limited to `GoogleDriveWorkspaceClient.kt` and `GoogleWorkspaceSuiteTest.kt`.
- Prior exact-source CI run `52774878444` passed on PR #33 head `20f92e57c639dc6832bf304c94452c3b30ae1cdc`. Fresh exact-head PR #38 run `52776533105` on `b01d0c8ec0a0539c565746c92f5e5009eebb162f`: Debug APK build, APK verification, and artifact upload passed; Unit/Robolectric test step also passed; Android Lint is currently in progress. PR #39 documentation exact-head run `52776842907` on `5e69c32b0360c73705da431af429b2ce2e32a127` completed successfully (Unit/Robolectric, Android Lint, Debug APK build, APK verification, and report/artifact uploads). No final DRIVE-001 result is claimed; keep it in REVIEW until every PR #38 job passes.
- No live OAuth or physical-device validation is claimed. No PR has been merged; owner authorization is required.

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

**Next queued task: DOC-002 — README feature-claim verification**
- After QA-001 is handed to review, compare README claims with source, tests, and CI.
- Classify each claim as verified, partial, missing, or unverified.
- Correct misleading claims or submit an evidence-based documentation PR.

### Gemini — Voice Specialist

**Primary task: VOICE-001 — Voice, wake-word, and device lifecycle hardening**
- Audit voice capture, SpeechRecognizer, TextToSpeech, microphone permission changes, audio focus, foreground service restrictions, wake event delivery, duplicate/stale events, screen-off, process death, service restart, and reboot behavior.
- Verify whether a real offline wake-word acoustic model and runtime are present. A placeholder or interface is not a working offline wake-word detector.
- Add deterministic tests for defects that can be tested without live credentials or a physical device.
- Report Android version/device checks actually performed.
- Do not edit Local LLM manager files, QA-owned test/lint configuration, or broad UI/navigation.

**Progress update (2026-12-30 — Gemini — Milestones A–D):**
- **Status:** `REVIEW` (voice implementation is present in main commit `84d7795fa86264a1cc7f2534b52bba9ad5dff142`. Comparing it with `2bae49f...` proves the commit changes 15 files, including voice source, `VoiceWakeDeviceAuditTest.kt`, and voice audit docs. The commit subject is docs-only and no corresponding implementation PR/merge was found. Source provenance is narrowed to this direct-main commit; author/authorization explanation and exact-SHA CI/test verification remain outstanding).
- **Branch / Base / Head SHA:** Source changes are in direct-main commit `84d7795fa86264a1cc7f2534b52bba9ad5dff142` (single commit after `2bae49f83b3e81c3c6a4f38234c7b0e98862c630`); no dedicated implementation PR or merged PR was found. Commit subject says docs-only although the diff includes 15 source/test/docs paths. Commit author/authorization explanation is pending. Shared log is on `docs/shared-agent-memory-protocol`.
- **Files changed:** `app/src/main/java/com/example/core/voice/VoiceDiagnostics.kt` (new), `app/src/main/java/com/example/core/voice/SherpaOnnxWakeWordDetector.kt` (new), `app/src/main/java/com/example/core/voice/WakeWordDetector.kt`, `app/src/main/java/com/example/core/voice/VoiceAudioFocusManager.kt`, `app/src/main/java/com/example/core/voice/VoiceController.kt`, `app/src/main/java/com/example/core/voice/HelloPdaWakeService.kt`, `app/src/main/java/com/example/core/device/DeviceIntegrationManager.kt`, `app/src/main/java/com/example/MainActivity.kt`, `app/src/main/java/com/example/ui/PdaApp.kt`, `app/src/main/java/com/example/ui/assistant/AssistantScreen.kt`, `app/src/main/java/com/example/ui/assistant/AssistantViewModel.kt`, `app/src/main/java/com/example/ui/features/PhoneControlAndDevScreens.kt`, `app/src/test/java/com/example/VoiceWakeDeviceAuditTest.kt`, `docs/VOICE-001-architecture-and-audit.md` (new), `app/docs/VOICE_AND_DEVICE_INTEGRATION.md`, `BLUEPRINT.md`, `TASK_BOARD.md`.
- **Behavior changed:** Completed Milestones A–D: mapped all voice entry points/FGS/permissions/offline KWS proof and logged 15 audit findings in `docs/VOICE-001-architecture-and-audit.md`; added bounded privacy-safe `VoiceDiagnostics` ring buffer (max 100 entries, zero raw audio/transcripts/spoken text/PII, strict token redaction) wired into `HelloPdaWakeService`, `HelloPdaBus`, `VoiceController`, `SherpaOnnxWakeWordDetector`, `MainActivity`, and `AssistantViewModel`; replaced `MainActivity` single-slot wake overwrite with bounded FIFO queue (`MAX_PENDING_WAKE_COMMANDS = 8`); unified bare wake-phrase helpers (`Hello PDA`, `Hey PDA`, `Hi PDA`, `PDA`, `PD`) and enforced persisted `voiceCommandRoutingEnabled` in `PdaApp` and `AssistantViewModel`; tracked/cancelled delayed direct-send and continuous-voice jobs, re-checked `masterExternalLockdown`/continuous prefs before auto-restarting mic, and added `AssistantViewModel.onCleared()` cleanup; surfaced `RECORD_AUDIO` denial in `AssistantScreen` via `reportPermissionDenied()`; guarded `PhoneControlScreen` Start Listener against `masterExternalLockdown` with honest post-`start()` feedback. Preserved earlier Sherpa-ONNX adapter/validator (API 24-safe, zero DCL, honest `Unavailable`), focus denial enforcement, TTS init/utterance watchdogs, Doze/Battery Saver/permission revocation guards, BAL fallback notification (`7702`), and boot non-auto-start.
- **Wake-word model/runtime evidence:** No Sherpa-ONNX AAR or `.onnx`/`.ppn` model files exist (`app/src/main/assets/` absent; zero KWS Gradle deps). Target stack: `com.github.k2-fsa:sherpa-onnx` (Apache-2.0, `minSdk 21+`, `arm64-v8a`) + `sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01` (Apache-2.0). Never fakes detections.
- **Exact checks & results:** `gradle :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --console=plain` -> `BUILD SUCCESSFUL in 5m 48s`; `133` unit/Robolectric tests, `0` failures, `0` errors, `0` skipped (`VoiceWakeDeviceAuditTest`: `27/27` passed); `:app:lintDebug` passed with `0` errors; built `app/build/outputs/apk/debug/app-debug.apk` (`81M`); `compile_applet()` succeeded.
- **Remaining / unverified / blockers:** Trace source provenance into `main`; reconcile task-board/PR history; independently verify reported test counts and run exact-main CI; complete remaining lifecycle regression coverage. Physical-device checks on Samsung Galaxy A25 / Android 16 (`AudioRecord`, BT SCO/BLE, OEM speech packs, Doze, BAL fallback tap) remain unverified. Sherpa-ONNX AAR + model weights remain intentionally unbundled pending owner approval. Any further changes must be on a reviewable branch/PR; no direct commits to `main`. Do not mark `DONE` until ChatGPT 1 reviews exact source and CI evidence.

## 5. Task status and progress ledger

Status meanings: `OPEN`, `IN_PROGRESS`, `REVIEW`, `BLOCKED`, `DONE`. Only ChatGPT 1 may mark an agent task `DONE` after reviewing evidence and required checks.

| Task | Owner | Current status | Branch / PR | Next action |
|---|---|---|---|---|
| DOC-001 — Three-agent blueprint and workflow | ChatGPT 1 | DONE | `docs/multi-agent-project-blueprint` / PR #23 (merged) | Three-agent workflow and shared instructions integrated; merge `5509061fb3f6e68f0e946e722d9c8dbe2bf365c8` |
| LLM-LOCAL-001 — Local LLM lifecycle | ChatGPT 1 | DONE | `chatgpt/local-llm-cancellation-hardening` / PR #22 (merged) | Reviewed and merged after Unit/Robolectric Tests, Android Lint, Debug APK build, and APK verification passed on exact head `a2020d3f614aae555c25f00c6d29d8e2121390c7`; merge `78d394e7a4bbdee2f25c0c210a7dcd678c61771b` |
| SEC-001 — Privacy/permission enforcement audit | ChatGPT 1 | DONE | `chatgpt/sec-001-privacy-enforcement-audit` / PR #25 (merged) | Audit redaction and regression tests reviewed; all current-head CI checks passed on `d0625bb478e828e29c65cab8fdd85dfcc460bc81`; merge `13d73f87c1d95cba6d4ed322d88f1cb0d05c863f`; CI run 52767898881 |
| DRIVE-001 — Drive cache integrity | ChatGPT 1 | REVIEW | `chatgpt/drive-001-main-integration` / PR #38 | Latest head `a2ded13de1b6fd544f1798ead86512953756d0d3`; release metadata commit/rollback protected with `NonCancellable` after source review found a cancellation race. Run `52776533105` passed only on older head `b01d0c8...`; no exact latest-head workflow run found. Await exact-head CI and final review |
| QA-001 — Test/lint audit | ChatGPT 2 | DONE | PR #28 (merged) | QA-001 audit reviewed and integrated; see PR #28 and merge history |
| DOC-002 — README feature verification | ChatGPT 2 | DONE | PR #26 (merged) | README feature claims corrected against source/tests; merge `97aac0fe7e3d5c8cca02c93a459b62a12d9ec8ff` |
| QA-002 — Android instrumentation and emulator CI hardening | ChatGPT 2 | IN_PROGRESS | `agent/chatgpt-2/qa-002-emulator-instrumentation-ci` / PR #31 | Head `ae0bbdc6f01c6f07bcc0252232475cced1b2acdf`; currently non-mergeable, no exact-head workflow run found. Diagnose divergence, prove AVD boot and actual `:app:connectedDebugAndroidTest`, expand regression coverage and report exact evidence |
| VOICE-001 — Voice/device lifecycle verification | Gemini | IN_PROGRESS | Current voice implementation is present on `main`; PR #32 is coordination/docs only | Trace source provenance, reconcile test claims against current code, complete remaining lifecycle regression matrix and offline-KWS evidence. No UI redesign. Consolidate any source changes before push; physical-device behavior remains unverified |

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
- [x] ChatGPT 2: QA-001 audit — PR #28 merged after review.
- [ ] ChatGPT 2: QA-002 emulator/instrumentation CI — PR #31 remains in progress; exact-head emulator evidence and branch divergence are unresolved.
- [~] Gemini: VOICE-001 source exists on `main`; provenance, exact-SHA verification and remaining lifecycle coverage are being reconciled. Physical-device and actual offline KWS inference remain unverified.

### Remaining / queued
- [x] ChatGPT 1: SEC-001 privacy and permission enforcement audit — PR #25 merged after current-head Unit/Robolectric Tests, Android Lint, Debug APK build, and APK verification passed. Audit-only redaction preserves original parameters for tool execution. Merge commit `13d73f87c1d95cba6d4ed322d88f1cb0d05c863f`.
- [x] ChatGPT 2: DOC-002 README feature-claim verification — PR #26 merged (`97aac0fe7e3d5c8cca02c93a459b62a12d9ec8ff`).
- [ ] Review and integrate agent PRs only after owner authorization.
- [ ] Run final regression checks on the integrated default branch.
- [ ] Keep feature-status claims aligned with source and CI evidence.

### Blocked / unverified
- No task is marked blocked at the time this blueprint revision was prepared.
- Agent work not yet performed in a session remains unverified.
- Physical-device validation, live OAuth, and real offline wake-word inference remain unverified; no such claims are made.
