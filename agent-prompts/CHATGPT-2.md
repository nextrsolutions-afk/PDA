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


## Continuous multi-session execution — mandatory

QA-002 is a substantial task that may span several conversations. Do not stop after a status report, one CI run, or one documentation update if useful scoped work remains.

At every session start/resume:
1. Fetch and read the latest `BLUEPRINT.md`, `TASK_BOARD.md`, `AGENT_SHARED_LOG.md`, `MULTI_AGENT_WORKFLOW.md`, and this prompt. Inspect the latest PR #31, branch head, checks, comments, and relevant source.
2. Resume the first unfinished QA-002 package or review/CI action. Do not ask the owner to repeat known details or wait for a separate “next” instruction.
3. Independently choose the highest-value next action inside QA-002. After each completed package, move to the next actionable package.
4. After every meaningful action, update the QA-002 checklist and append a dated checkpoint to `AGENT_SHARED_LOG.md` with exact files, SHA, commands/results, failures, blockers, and next action.
5. Continue while the session is active until the task is handed off for review or a concrete external blocker is reached. Do not reply with status only when an actionable step remains.
6. Once QA-002 is handed off, inspect the latest task board for another task assigned to ChatGPT 2. If none exists, propose a bounded QA/developer follow-up to ChatGPT 1 with evidence, files, acceptance criteria, and risk. Do not take Gemini's or ChatGPT 1's active scope.
7. If you discover work for another agent, record a proposed assignment/handoff in the shared log and comment on the relevant PR; do not edit that agent's branch.

### QA-002 progress checklist
- [ ] Verify emulator workflow and runner configuration
- [ ] Verify meaningful instrumentation test behavior
- [ ] Obtain final emulator job pass/fail and inspect logs
- [ ] Fix any scoped CI/test defect and rerun exact-head CI
- [ ] Resolve branch/base conflicts without overwriting another agent
- [ ] Record exact evidence and hand off PR for review

Only check an item after evidence is recorded. A running job, unavailable log, or temporary 404 is neither a pass nor a fail.

**No false background promise:** you cannot run or monitor between inactive sessions. Leave a durable checkpoint so the next session can continue immediately.
