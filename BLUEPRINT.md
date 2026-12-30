# PDA — Master Blueprint and Three-Agent Work Plan

**Repository:** https://github.com/nextrsolutions-afk/PDA  
**Product:** PDA (Personal Digital Assistant) for Android  
**Coordination model:** exactly three human-started AI sessions — ChatGPT 1 (Project Lead), ChatGPT 2 (Independent Developer), and Gemini (Voice Specialist).  
**Status:** Living document. Update the assigned agent's progress and evidence here; never mark work complete without verification.

> This file is the central project plan. Read it first, then read `AGENT_SHARED_LOG.md`, `AGENTS.md`, `PROJECT_BLUEPRINT.md`, `MULTI_AGENT_WORKFLOW.md`, `TASK_BOARD.md`, and your role file in `agent-prompts/`. Source code and CI are the evidence of implementation; this document is not proof that a feature works.

## 1. How the three-agent system operates

The repository is the shared source of truth. `AGENT_SHARED_LOG.md` is the mandatory append-only cross-agent notebook for discoveries, decisions, failed attempts, blockers, evidence, and handoffs. All three agents must fetch and read it at every start/resume and append important findings during the same session. The owner starts each AI session and gives it the relevant one-line instruction to fetch and follow its named file. The sessions are not remotely launched or controlled by this repository.

- **ChatGPT 1 — Project Lead / Integrator:** independently inspects the repository, selects and performs its own assigned work, coordinates task ownership, reviews both agents' PRs, checks conflicts and CI, and updates this blueprint.
- **ChatGPT 2 — Independent Developer / QA:** independently fetches its instructions, inspects the real code, completes its assigned task on a separate branch, adds tests, and opens a PR.
- **Gemini — Voice Specialist:** independently fetches its instructions, audits and improves voice/wake/device lifecycle on a separate branch, adds tests, and opens a PR.

The owner can simply tell an agent: “Open the PDA repository, read `BLUEPRINT.md` and your assigned instruction file, then carry out your current task and update your progress there.” The owner must still start each session and provide any required repository authorization.

### Short continuation command (mandatory)

When the owner says only “Finish your work” / “اپنا کام مکمل کرو”, treat it as a command to execute work, not as a request for a status-only reply. Apply this exact sequence:

1. Fetch the latest repository state; reread this file, `AGENT_SHARED_LOG.md`, `TASK_BOARD.md`, your role file, and all relevant open PR/CI statuses.
2. If your own task is `IN_PROGRESS` or has unresolved review/CI feedback, resume that work first. Do not abandon unfinished work to start something unrelated.
3. If your current task is already handed off and no action remains on it, select the next task explicitly assigned to your agent in the latest blueprint/task board. Do not invent an unassigned task or take another agent's scope.
4. If no next task is assigned, report that fact to ChatGPT 1 and inspect only for a coordinator-approved next assignment; do not wait silently or claim completion.
5. Make real repository changes where justified, run relevant checks, append discoveries and evidence to `AGENT_SHARED_LOG.md`, and update `BLUEPRINT.md` and `TASK_BOARD.md` with concise status, exact SHAs, PR links, blockers, and remaining work.
6. Give a concise handoff only after taking the next useful action. Do not reply merely “done” or provide a status summary without doing available work.

Before editing the shared log, fetch its latest version and append a new dated entry; never overwrite another agent's entry. The owner should not need to repeat technical details. A new instruction is recognized only after the session fetches the latest repository version; an already-open AI chat does not receive GitHub file updates automatically.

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

**Current task: DRIVE-001 — Google Drive cache integrity and PR #21 review (PR #33 follow-up)**
- Review the current open PR #21 (`fix/drive-cache-promotion`) against the latest `main`; do not push to or force-update its branch.
- Verify cancellation propagation, unique staging-file behavior, previous-cache preservation, remote-size validation, post-promotion checks, metadata consistency, and resumable upload boundary handling.
- Identify only concrete defects supported by source and tests. PR #30 is closed/superseded. PR #33 (`fix/drive-cache-suspend-lock`) is open against main; latest inspected head `20f92e57c639dc6832bf304c94452c3b30ae1cdc`. The cache lock registry is reference-counted and removes idle entries; cache rollback covers metadata persistence; streaming cancellation is preserved; failed post-refresh HTTP responses are rejected. PR #21 overlap review identified additional safeguards; remote/local size checks before cache release, tombstone-based release rollback, app-private cache path containment, and unknown-length exact-chunk resumable upload lookahead have been ported into PR #33. Account cache namespaces use hash-only identifiers, avoiding readable account IDs in filenames. Cache release shares the same account/file lock as downloads to prevent release/refresh races. Tests cover same-file serialization, different-file parallelism + lock cleanup, queued-waiter cancellation, failed refresh preservation, path safety, release-size mismatches, outside-cache path rejection, account namespace isolation, exact chunk boundary, and release-vs-refresh serialization. Exact-head run `52774878444` is running on `20f92e57c639dc6832bf304c94452c3b30ae1cdc`; do not claim success until all jobs finish. PR #33 remains open and unmerged.
- Run relevant unit/Robolectric tests and lint; report exact commit/CI evidence. Keep Drive OAuth/live-account and physical-device validation explicitly unverified unless performed.

**Coordinator duties**
- Review ChatGPT 2 and Gemini branches/PRs when they appear.
- Check changed files, behavior, tests, privacy, lifecycle, migration safety, and exact-SHA CI.
- Identify conflicts and assign sequential fixes; never overwrite another agent's work.
- Update this file and `TASK_BOARD.md` with verified progress.
- Maintain a clear list of completed, remaining, blocked, and unverified work.

### ChatGPT 2 — Independent Developer / QA

**Completed task: QA-001 — Android test and lint quality audit**
- Inspect CI workflows, Gradle test configuration, unit tests, Robolectric tests, instrumentation tests, and lint configuration.
- Identify concrete coverage gaps with source/test evidence.
- Fix one bounded high-value gap only if it does not overlap ChatGPT 1 or Gemini.
- Add deterministic regression tests where practical.
- Do not change Gradle/plugin versions or shared build configuration unless evidence shows that is the only safe solution and the scope is explicitly approved.
- Submitted the evidence-based audit in PR #24; the report is preserved in `docs/QA-001-android-test-lint-audit.md` through integration PR #28.
- Confirmed the existing instrumentation test source is not executed by CI because there is no emulator setup or `connectedDebugAndroidTest` step. Recommended a separate emulator-backed CI task rather than adding a potentially costly and unverified job in this documentation audit.
- Confirmed the plain example unit test is template arithmetic rather than PDA-specific coverage. No production defect was identified that justified replacing it during this audit.
- No source/build behavior changed; no local Gradle or physical-device test was run. Main CI run #228 succeeded on its exact audited base SHA.

**Completed task: DOC-002 — README feature-claim verification**
- Reviewed and merged PR #26 after its exact-head Android CI passed: Unit/Robolectric Tests, Android Lint, Debug APK build, and APK verification.
- Corrected unsupported `.gguf` claims to `.litertlm`, documented Room schema v7 and migrations 1→2 through 6→7, switched build commands to `./gradlew`, and clarified that SDK 36/Robolectric CI is not physical-device certification.
- Evidence report: `docs/DOC-002-readme-feature-claim-audit.md`. Merge commit: `97aac0fe7e3d5c8cca02c93a459b62a12d9ec8ff`.

**Current task: QA-002 — Emulator-backed instrumentation CI feasibility and implementation**
- ChatGPT 2 owns ten substantial engineering work packages across multiple sessions, detailed in `agent-prompts/CHATGPT-2.md`: (1) full CI/test architecture inventory; (2) instrumentation quality audit; (3) testability/dependency-boundary assessment; (4) launcher/startup smoke test; (5) additional core instrumentation coverage; (6) isolated emulator CI implementation; (7) CI reliability/performance/failure diagnosis; (8) test matrix and regression hardening; (9) documentation/developer reproducibility/CI security; (10) final integration, PR readiness and exact-head evidence audit.
- Every continuation prompt means execute the next unfinished package, not merely provide a status report. Do not stop after an audit, small change, PR creation or a CI run starting. Each package must leave tangible deliverables and exact evidence in `AGENT_SHARED_LOG.md`.
- Resolve PR #31 conflicts against current main without touching other agents' branches. Keep emulator instrumentation separate from unit/Robolectric/lint/APK jobs, upload reports, and verify the final exact PR head.
- Do not overlap Gemini voice tests or ChatGPT 1 Drive/cache/local-LLM work.

### Gemini — Voice Specialist

**Primary task: VOICE-001 — Deep voice, wake-word, and device lifecycle reliability audit + implementation**

Gemini must complete four substantial milestones across multiple work sessions: (A) full architecture and capability inventory, including proof of whether an offline acoustic model/runtime is actually bundled and runnable; (B) lifecycle/failure-mode audit covering permissions, audio focus, recognizer/TTS concurrency, stale events, cancellation, screen-off, process death, restart, reboot, and Android restrictions; (C) verified isolated fixes plus deterministic regression tests; (D) privacy-safe diagnostics, documentation, focused/full checks, and exact-head CI. Each milestone requires source evidence and an append-only shared-log entry. Do not rush or claim offline capability without model/runtime proof.
- Audit voice capture, SpeechRecognizer, TextToSpeech, microphone permission changes, audio focus, foreground service restrictions, wake event delivery, duplicate/stale events, screen-off, process death, service restart, and reboot behavior.
- Verify whether a real offline wake-word acoustic model and runtime are present. A placeholder or interface is not a working offline wake-word detector.
- Add deterministic tests for defects that can be tested without live credentials or a physical device.
- Report Android version/device checks actually performed.
- Do not edit Local LLM manager files, QA-owned test/lint configuration, or broad UI/navigation.

## 5. Task status and progress ledger

Status meanings: `OPEN`, `IN_PROGRESS`, `REVIEW`, `BLOCKED`, `DONE`. Only ChatGPT 1 may mark an agent task `DONE` after reviewing evidence and required checks.

| Task | Owner | Current status | Branch / PR | Next action |
|---|---|---|---|---|
| DOC-001 — Three-agent blueprint and workflow | ChatGPT 1 | DONE | `docs/multi-agent-project-blueprint` / PR #23 (merged) | Three-agent workflow and shared instructions integrated; merge `5509061fb3f6e68f0e946e722d9c8dbe2bf365c8` |
| LLM-LOCAL-001 — Local LLM lifecycle | ChatGPT 1 | DONE | `chatgpt/local-llm-cancellation-hardening` / PR #22 (merged) | Reviewed and merged after Unit/Robolectric Tests, Android Lint, Debug APK build, and APK verification passed on exact head `a2020d3f614aae555c25f00c6d29d8e2121390c7`; merge `78d394e7a4bbdee2f25c0c210a7dcd678c61771b` |
| SEC-001 — Privacy/permission enforcement audit | ChatGPT 1 | DONE | `chatgpt/sec-001-privacy-enforcement-audit` / PR #25 (merged) | Audit redaction and regression tests reviewed; all current-head CI checks passed on `d0625bb478e828e29c65cab8fdd85dfcc460bc81`; merge `13d73f87c1d95cba6d4ed322d88f1cb0d05c863f`; CI run 52767898881 |
| QA-001 — Test/lint audit | ChatGPT 2 | DONE | `docs/qa-001-audit-integration` / PR #28 | Audit report reviewed and integrated; emulator-backed instrumentation CI is a separate follow-up, not an unverified change in QA-001 |
| DOC-002 — README feature verification | ChatGPT 2 | DONE | `agent/chatgpt-2/doc-002-readme-audit` / PR #26 (merged) | README corrections and evidence report integrated; exact-head CI passed; merge `97aac0fe7e3d5c8cca02c93a459b62a12d9ec8ff` |
| VOICE-001 — Voice/device lifecycle | Gemini | IN_PROGRESS | PR #32 is documentation-only; implementation branch not discoverable | Coordinator comment 8224934355 requests a source branch/PR, model/runtime inference proof, six-phase implementation, deterministic tests, and exact-head evidence. No implementation verified. |
| QA-002 — Emulator-backed instrumentation CI | ChatGPT 2 | REVIEW | PR #31; branch 25 commits ahead / 2 behind main; current head refresh required | Coordinator comment 8224935409 requires safe divergence resolution, proof of TCG env/preflight, actual emulator boot and connected instrumentation execution, completion of ten packages, and final exact-head CI. Candidate heads `ae0bbdc...` and `d93ab9f...` have no returned pull_request runs. |
| DRIVE-001 — Drive cache integrity / PR #21 review | ChatGPT 1 | REVIEW | PR #33 open; branch 28 commits ahead / 2 behind main; candidate head `20f92e57c639dc6832bf304c94452c3b30ae1cdc` | Source review confirms shared account/file lock, hashed cache identifiers, managed-path validation, staged release rollback, and regression coverage. Run `52774878444` completed successfully: Unit/Robolectric/Lint and Debug APK build/verification passed on candidate SHA. Resolve divergence and rerun CI on the final exact PR head. |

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
- [x] ChatGPT 2: QA-001 evidence audit reviewed and integrated in PR #28; no source/config change made because the emulator job needs separate runtime/cost validation.
- [ ] Gemini: VOICE-001.
- [ ] ChatGPT 2: QA-002 emulator-backed instrumentation CI.
- [ ] ChatGPT 1: DRIVE-001 — PR #33 supersedes closed PR #30; inspect source and obtain exact-head Android CI.

### Remaining / queued
- [x] ChatGPT 1: SEC-001 privacy and permission enforcement audit — PR #25 merged after current-head Unit/Robolectric Tests, Android Lint, Debug APK build, and APK verification passed. Audit-only redaction preserves original parameters for tool execution. Merge commit `13d73f87c1d95cba6d4ed322d88f1cb0d05c863f`.
- [x] ChatGPT 2: DOC-002 README feature-claim verification — PR #26 merged after exact-head CI success; `.litertlm`, Room v7, wrapper build commands, and device-validation wording corrected.
- [ ] Review and integrate agent PRs only after owner authorization.
- [ ] ChatGPT 2: QA-002 — evaluate and, if reliable, implement a separate emulator-backed instrumentation CI job.
- [ ] Run final regression checks on the integrated default branch.
- [ ] Review PR #33 exact-head CI and resolve any failing tests before merge.
- [ ] Keep feature-status claims aligned with source and CI evidence.

### Blocked / unverified
- No task is marked blocked at the time this blueprint revision was prepared.
- Agent work not yet performed in a session remains unverified.
- Physical-device validation, live OAuth, and real offline wake-word inference remain unverified; no such claims are made.
