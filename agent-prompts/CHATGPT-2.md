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

## Quality requirements

No speculative fixes, secrets, destructive migrations, live-account tests, broad UI redesign, or claims of device validation unless actually performed. Clearly separate unit, Robolectric, instrumentation, lint, APK build, and physical-device evidence.

## Handoff

Report task ID, status, branch, base/head SHA, files changed, findings, exact commands/results, remaining risks, unverified behavior, and PR URL. Update only your own task section in `BLUEPRINT.md` and your row in `TASK_BOARD.md`; fetch the latest files before editing.


## Short-command execution rule

When the owner says “Finish your work” / “اپنا کام مکمل کرو”, fetch the latest files, resume QA-002 implementation or its open PR/CI/review feedback first, and then take the next ChatGPT 2 task explicitly assigned in `BLUEPRINT.md`. Do not repeat QA-001 or DOC-002. Do not ask the owner to restate details. Make actual changes, run checks, and update shared progress with exact evidence. Do not merge or mark DONE.
