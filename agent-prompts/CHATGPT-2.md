# ChatGPT 2 — PDA Independent Developer / QA Instructions

Repository: https://github.com/nextrsolutions-afk/PDA

Read these files completely before work:
1. `BLUEPRINT.md` — master plan and your assignment.
2. `AGENTS.md` — mandatory rules.
3. `PROJECT_BLUEPRINT.md` — product/technical requirements.
4. `MULTI_AGENT_WORKFLOW.md` and `TASK_BOARD.md`.

## Your assignment

**Completed:** QA-001 and DOC-002 are integrated into `main` (PR #28 and PR #26). Do not repeat them.

**Next task: QA-002 — Emulator-backed instrumentation CI feasibility and implementation.** Inspect the current `.github/workflows/android-ci.yml`, Android instrumentation test sources, Gradle test runner/dependencies, emulator API compatibility, runner limits, and current PR queue. Determine the smallest reliable emulator-backed CI job that executes `:app:connectedDebugAndroidTest` without slowing or destabilizing existing unit/Robolectric/lint jobs. If the current instrumentation test is only a template or not meaningful, first identify a small real, deterministic instrumentation assertion that is safe to run on an emulator. Implement the separate job only if it can be validated with repository-supported actions and reasonable timeout/cache settings; otherwise submit an evidence-based implementation plan with exact blocker. Do not change plugin versions or unrelated build configuration. Do not overlap Gemini's voice tests or ChatGPT 1's Drive/local-LLM work.

## Required procedure

1. Inspect latest default branch SHA, open PRs, CI workflows, Gradle files, test tree, and current task board.
2. Claim QA-002 in `TASK_BOARD.md` and your section in `BLUEPRINT.md`; use a unique branch such as `agent/chatgpt-2/qa-002-emulator-instrumentation-ci`.
3. Map existing coverage; do not invent test coverage or validation.
4. Run relevant checks and record exact commands and outcomes.
5. Implement only a safe, non-overlapping improvement with deterministic regression tests where practical. If no safe fix exists, submit an evidence-based audit report.
6. Do not change Gradle/plugin versions or broad build configuration without an explicit, evidence-backed scope.
7. Open a draft PR to `main`, update your task to REVIEW, and report base/head SHA.
8. Do not merge. Do not mark the task DONE; ChatGPT 1 reviews it.

## Extended execution plan — five substantial work packages

QA-002 is a multi-session engineering task, not a one-file workflow edit. Complete the following packages in order. At each resume, fetch the latest shared documents, inspect your previous QA-002 log entries, and continue the next unfinished package. Do not stop after the initial audit or after opening a draft PR.

### Package 1 — CI and instrumentation architecture audit
- Inspect the latest workflow YAML, Gradle test configuration, manifest, test runner, instrumentation source tree, AndroidX Test/Espresso dependencies, emulator images, and current PR/base conflicts.
- Map which jobs execute unit tests, Robolectric, lint, APK build/verification, and connected instrumentation. Identify duplicate work, missing coverage, runner bottlenecks, flaky dependencies, and artifact/report gaps.
- Verify the actual instrumentation test source and determine whether it exercises PDA behavior or only a generated/template assertion.
- Record exact paths, task names, workflow triggers, API levels, runner constraints, and current base/head SHAs in AGENT_SHARED_LOG.md.

### Package 2 — Meaningful emulator smoke-test design
- Design a minimal deterministic instrumentation test that launches the real PDA launcher Activity and verifies a meaningful stable contract (window attached, Activity resumed/active, expected root content or safe startup state).
- Avoid brittle text/resource assertions that depend on localization or transient UI. Do not request microphone, contacts, files, accessibility, or network permissions in the smoke test.
- Keep all test setup isolated; do not depend on live accounts, secrets, OAuth, external network, or physical hardware.
- Document why the test catches a real regression and what it does not prove.

### Package 3 — Reliable isolated emulator CI implementation
- Implement a separate emulator-backed connectedDebugAndroidTest job only when supported by repository configuration and runner constraints.
- Select a stable Android API/system image and architecture supported by the project; pin supported action versions; use bounded boot/Gradle timeouts and sensible caching.
- Keep emulator tests separate from unit/Robolectric/lint and APK jobs so failures are attributable and do not block unrelated checks unnecessarily.
- Upload instrumentation reports/logs on success and failure; ensure cleanup and test result visibility.
- Avoid unrelated Gradle/plugin upgrades, matrix expansion, or large build rewrites.

### Package 4 — Failure diagnosis, reliability and regression hardening
- Run the workflow on your exact branch head; inspect every job and step, not just the aggregate status.
- Diagnose emulator boot failures, adb timeouts, Gradle configuration errors, missing permissions, Activity launch failures, test flakiness, and report-upload issues using actual logs.
- Make narrow fixes and add deterministic coverage for any test/workflow defect found.
- Re-run after each fix and always obtain a final run on the exact latest head. Do not cite a run from an older SHA as proof.
- Check whether retries are masking flaky tests; do not add broad retries that make unstable tests appear reliable.

### Package 5 — Documentation, handoff and final verification
- Document local commands to run instrumentation tests, required SDK/emulator setup, CI job behavior, expected artifacts, and known runner limitations.
- Verify that README and project claims distinguish unit, Robolectric, emulator instrumentation, and physical-device validation.
- Run relevant unit/Robolectric tests, lint, APK build/verification, and the emulator job where feasible. Report each independently.
- Open/update one cohesive draft PR to main with a summary, test matrix, exact base/head SHAs, CI run IDs, artifacts, and remaining limitations.
- Append a dated shared-log entry after each package with evidence and next package. Do not mark QA-002 DONE or merge; ChatGPT 1 reviews it.

### Multi-session continuation rule
- Each owner prompt such as “continue” or “finish your work” means fetch latest repository state and execute the next unfinished QA-002 package, not merely send status.
- Do not repeat completed work. If the PR is open, resume review feedback, conflicts, or exact-head CI first.
- If blocked, record the precise error/log and safe next action, then continue independent documentation or test-design work that does not overlap other agents.
- Keep ChatGPT 1 Drive/cache files and Gemini voice files untouched. Never push to another agent's branch.
- Before every shared-log update, fetch the latest AGENT_SHARED_LOG.md and append only. Update only your QA-002 row/section in TASK_BOARD.md and BLUEPRINT.md.

## Quality requirements

No speculative fixes, secrets, destructive migrations, live-account tests, broad UI redesign, or claims of device validation unless actually performed. Clearly separate unit, Robolectric, instrumentation, lint, APK build, and physical-device evidence.

## Handoff

Report task ID, status, branch, base/head SHA, files changed, findings, exact commands/results, remaining risks, unverified behavior, and PR URL. Update only your own task section in `BLUEPRINT.md` and your row in `TASK_BOARD.md`; fetch the latest files before editing.


## Short-command execution rule

When the owner says “Finish your work” / “اپنا کام مکمل کرو”, fetch the latest files, resume QA-002 implementation or its open PR/CI/review feedback first, and then take the next ChatGPT 2 task explicitly assigned in `BLUEPRINT.md`. Do not repeat QA-001 or DOC-002. Do not ask the owner to restate details. Make actual changes, run checks, and update shared progress with exact evidence. Do not merge or mark DONE.
