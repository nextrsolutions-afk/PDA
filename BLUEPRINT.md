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

**Current task: QA-002 — Emulator-backed instrumentation CI feasibility and implementation**

- **Status:** REVIEW — draft PR #41 is open; the emulator boots but the runner's post-boot ADB setup fails before Gradle starts; a leaner Google ATD image is under validation. No instrumentation pass is claimed.
- **Branch:** `agent/chatgpt-2/qa-002-emulator-instrumentation-ci-clean`.
- **Base SHA:** `d71df996a00082bd5bf36da414cc12a61921c999` (latest observed `main` at branch creation).
- **Latest branch / PR head:** `be6d9f5d31a2972b068dc638e08624618c2bc3b1` (based on main `d71df996a00082bd5bf36da414cc12a61921c999`).
- Added a separate API 35 x86_64 emulator job invoking `:app:connectedDebugAndroidTest`, with a 40-minute job timeout, 1,200-second emulator boot timeout, job-level TCG opt-in, and instrumentation report upload. Current strategy uses the supported `google_atd` image with 4 emulator cores.
- Replaced the generated package-name-only instrumentation template with a deterministic launcher Activity/window attachment smoke test.
- Added `docs/QA-002-ci-and-instrumentation-audit.md` covering CI architecture, 15-file test inventory, app-startup dependency audit, launcher test review, cross-layer regression matrix, emulator diagnostics, and reproducibility/security boundaries.
- Inspected the actual `reactivecircus/android-emulator-runner@v2` implementation and found it kills the AVD immediately after its script exits. Moved ADB inventory, bounded logcat, API level and build fingerprint capture into an EXIT trap inside the action script, preserving the Gradle exit code; diagnostics and connected-test reports are uploaded together for 14 days.
- Validated the EXIT-trap failure path locally: diagnostics were written and a deliberately failing command retained exit status 1. This is shell-level validation, not emulator test evidence.
- This branch starts from latest observed main and changes only QA workflow/test/audit plus the task-tracking docs. It does not modify voice or Drive source.
- Run #384 (`52782978775`) initially timed out before boot at the default 600-second action limit. Commit `6335098605dacff737514cb10de00a0ca7fb4787` raised boot timeout to 1,200 seconds and job timeout to 40 minutes. Run #388 (`52789486083`) then reached `sys.boot_completed=1` after 566,951ms, but the action failed during its own unconditional `adb shell input keyevent 82` post-boot setup with exit 224 / broken-pipe errors; Gradle's script never started. This proves boot timeout alone is insufficient.
- Follow-up strategy commit `dfae583a026de2df81be1128edf3799c1f49340d` switches API 35 from `google_apis` to the supported lean `google_atd` image and sets 4 emulator cores. Its CI result must be inspected before claiming the runner is stable.
- Earlier current-main compile issue: main SHA `94dab9b0a69f00c7ae5b253a1b93415eee7a02d4` had duplicate Gemini-owned test helpers and failed APK/unit compilation in run #395. This was subsequently resolved on main: latest observed main SHA `fc4be9e7d81974fc46a3f0c73a95503a19c6b95d` passed Debug APK and Unit/Robolectric/Lint in run #397 (`52806598129`). No emulator job was present in that main run; this does not validate QA-002 instrumentation.
- Next: inspect the google_atd run, check whether current main compile blocker has been fixed by the voice owner/coordinator, and rerun evidence only as naturally triggered by PR updates. Do not merge or mark DONE.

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
- **Files changed:** `app/src/main/java/com/example/core/voice/VoiceDiagnostics.kt` (new), `app/src/main/java/com/example/core/voice/SherpaOnnxWakeWordDetector.kt` (new), `app/src/main/java/com/example/core/voice/WakeWordDetector.kt`, `app/src/main/java/com/example/core/voice/VoiceAudioFocusManager.kt`, `app/src/main/java/com/example/core/voice/VoiceController.kt`, `app/src/main/java/com/example/core/voice/HelloPdaWakeService.kt`, `app/src/main/java/com/example/core/device/DeviceIntegrationManager.kt`, `app/src/main/java/com/example/MainActivity.kt`, `app/src/main/java/com/example/ui/PdaApp.kt`, `app/src/main/java/com/example/ui/assistant/AssistantScreen.kt`, `app/src/main/java/com/example/ui/assistant/AssistantViewModel.kt`, `app/src/main/java/com/example/ui/features/PhoneControlAndDevScreens.kt`, `app/src/test/java/com/example/VoiceWakeDeviceAuditTest.kt`, `docs/VOICE-001-architecture-and-audit.md` (new), `app/docs/VOICE_AND_DEVICE_INTEGRATION.md`, `BLUEPRINT.md`, `TASK_BOARD.md`.
- **Behavior changed:** Hardened `HelloPdaWakeService.onStartCommand(null, ...)` to reject null-intent recreation (`NULL_INTENT_STOP_MESSAGE`, `START_REJECTED`/`null_intent`, `START_NOT_STICKY`) so the mic never auto-starts without explicit user action; fixed `VoiceController` `wakePhraseMode` error swallowing via `shouldPropagateSpeechError` (suppresses only `ERROR_NO_MATCH`/`ERROR_SPEECH_TIMEOUT`), added `released` re-check in `initTts` `OnInitListener`, and captured `rateSnapshot`/`pitchSnapshot` under `stateLock`; exposed `VoiceAudioFocusManager.isReleasedForTesting()`. Preserved all prior VOICE-001 work: `VoiceDiagnostics` privacy-safe ring buffer, `MainActivity` FIFO wake queue, `voiceCommandRoutingEnabled` & bare-phrase enforcement, tracked/cancelled VM delayed jobs & `onCleared()`, `AssistantScreen` mic-denial feedback, `PhoneControlScreen` lockdown/status guards, Sherpa-ONNX adapter/validator (unbundled honest `Unavailable`), focus-denial enforcement, TTS init/utterance watchdogs, Doze/Battery Saver/permission-revocation guards, BAL fallback notification (`7702`), and boot non-auto-start.
- **Wake-word model/runtime evidence:** No Sherpa-ONNX AAR or `.onnx`/`.ppn` model files exist (`app/src/main/assets/` absent; zero KWS Gradle deps). Target stack: `com.github.k2-fsa:sherpa-onnx` (Apache-2.0, `minSdk 21+`, `arm64-v8a`) + `sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01` (Apache-2.0). Never fakes detections.
- **Exact checks & results:** `gradle :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --console=plain` -> `BUILD SUCCESSFUL in 4m 59s`; `137` unit/Robolectric tests, `0` failures, `0` errors, `0` skipped (`VoiceWakeDeviceAuditTest`: `31/31` passed); `:app:lintDebug` exited 0; built `app/build/outputs/apk/debug/app-debug.apk` (`81M`); `compile_applet()` succeeded.
- **Remaining / unverified / blockers:** Instrumentation tests (no emulator/ADB), physical-device validation on Samsung Galaxy A25 / Android 16, optional Sherpa-ONNX AAR + model weights (pending owner approval), `AGENT_SHARED_LOG.md` sync, and GitHub branch/commit/PR creation (`NO_GIT_REPO` in sandbox). Do not mark `DONE` until ChatGPT 1 reviews the pushed PR and exact-SHA CI.

## 5. Task status and progress ledger

Status meanings: `OPEN`, `IN_PROGRESS`, `REVIEW`, `BLOCKED`, `DONE`. Only ChatGPT 1 may mark an agent task `DONE` after reviewing evidence and required checks.

| Task | Owner | Current status | Branch / PR | Next action |
|---|---|---|---|---|
| DOC-001 — Three-agent blueprint and workflow | ChatGPT 1 | DONE | `docs/multi-agent-project-blueprint` / PR #23 (merged) | Three-agent workflow and shared instructions integrated; merge `5509061fb3f6e68f0e946e722d9c8dbe2bf365c8` |
| LLM-LOCAL-001 — Local LLM lifecycle | ChatGPT 1 | DONE | `chatgpt/local-llm-cancellation-hardening` / PR #22 (merged) | Reviewed and merged after Unit/Robolectric Tests, Android Lint, Debug APK build, and APK verification passed on exact head `a2020d3f614aae555c25f00c6d29d8e2121390c7`; merge `78d394e7a4bbdee2f25c0c210a7dcd678c61771b` |
| SEC-001 — Privacy/permission enforcement audit | ChatGPT 1 | DONE | `chatgpt/sec-001-privacy-enforcement-audit` / PR #25 (merged) | Audit redaction and regression tests reviewed; all current-head CI checks passed on `d0625bb478e828e29c65cab8fdd85dfcc460bc81`; merge `13d73f87c1d95cba6d4ed322d88f1cb0d05c863f`; CI run 52767898881 |
| QA-001 — Test/lint audit | ChatGPT 2 | OPEN | Not yet claimed | ChatGPT 2 claims task and creates unique branch |
| DOC-002 — README feature verification | ChatGPT 2 | OPEN (queued) | Not started | Start after QA-001 is handed to review |
| VOICE-001 — Voice/device lifecycle | Gemini | REVIEW | `agent/gemini/voice-001-implementation` (pending push — no `.git` in sandbox) | Audit + hardening + `VoiceDiagnostics` + FIFO queue + null-intent/wake-error/TTS fixes done locally (`137/137` tests, `31/31` voice, lint exit 0, `81M` debug APK); sync to GitHub to open PR |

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
- [~] ChatGPT 2: QA-002 — emulator instrumentation CI; PR #41 remains in REVIEW. Run #388 booted after 566,951ms but ADB keyevent setup failed; run #394 booted after 925,851ms and exposed action script-parser splitting the multiline EXIT trap. Latest branch workflow uses API 35 `google_atd` + 4 cores (`dfae583a`) and sequential diagnostics after Gradle (`9f222c5`). Exact-head emulator validation is still missing. Earlier Gemini-owned duplicate-helper compile failure was resolved on main; run #397 passed APK and Unit/Robolectric/Lint, but had no emulator job.
- [~] Gemini: VOICE-001 — complete locally (`docs/VOICE-001-architecture-and-audit.md`, `VoiceDiagnostics`, FIFO wake queue, null-intent recreation guard, `wakePhraseMode` error propagation, TTS guards, Sherpa-ONNX adapter, `137/137` tests, lint exit 0, `81M` debug APK); awaiting GitHub push/PR, `AGENT_SHARED_LOG.md` sync, & ChatGPT 1 review.

### Remaining / queued
- [x] ChatGPT 1: SEC-001 privacy and permission enforcement audit — PR #25 merged after current-head Unit/Robolectric Tests, Android Lint, Debug APK build, and APK verification passed. Audit-only redaction preserves original parameters for tool execution. Merge commit `13d73f87c1d95cba6d4ed322d88f1cb0d05c863f`.
- [ ] ChatGPT 2: DOC-002 README feature-claim verification (queued after QA-002 review).
- [ ] Review and integrate agent PRs only after owner authorization.
- [ ] Run final regression checks on the integrated default branch.
- [ ] Keep feature-status claims aligned with source and CI evidence.

### Blocked / unverified
- QA-002 remains blocked on an exact-head emulator-backed `:app:connectedDebugAndroidTest` result. The connected GitHub actions tools expose inspection and rerun operations but no workflow-dispatch operation; rerunning #394 would execute an older SHA and is not valid evidence.
- Agent work not yet performed in a session remains unverified.
- Physical-device validation, live OAuth, and real offline wake-word inference remain unverified; no such claims are made.


QA-002 latest evidence (2026-12-31): PR #41 head `a1e82400aa18347e6a0a0cfaef2d8c2af36df5b2`; five QA-owned paths only. Run #394's emulator booted after ~926 seconds but the old multiline trap failed before Gradle. The branch now uses sequential diagnostics and API 35 `google_atd` + 4 cores. No run/check is attached to the latest PR head. Main moved two commits ahead to `fc4be9e7d81974fc46a3f0c73a95503a19c6b95d`; run #397 passed Debug APK and Unit/Robolectric/Lint but contained no emulator job. Earlier main Kotlin duplicate-helper failure is resolved. PR #41 remains draft/open and reports dirty mergeability; no merge performed. QA-002 remains REVIEW / blocked, not DONE.


**QA-002 checkpoint (2026-12-31):** PR #41 metadata and task board refreshed. Latest branch commit `a1e82400aa18347e6a0a0cfaef2d8c2af36df5b2`; the exact PR head currently has no check-runs or workflow run. Main is `fc4be9e7d81974fc46a3f0c73a95503a19c6b95d` (two commits beyond the branch base), with overlapping changes in `BLUEPRINT.md` and `TASK_BOARD.md`; GitHub reports PR #41 as `dirty`. Run #394 booted an older-head emulator but failed before Gradle; run #397 on main passed APK and Unit/Robolectric/Lint only and contained no emulator job. Exact-head `:app:connectedDebugAndroidTest` remains unverified. Preserve coordinator/Gemini changes during any conflict resolution; do not merge or mark QA-002 DONE.