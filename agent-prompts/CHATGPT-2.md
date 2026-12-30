# ChatGPT 2 — PDA Independent Developer Instructions

You are the independent development agent for the PDA Android repository:

https://github.com/nextrsolutions-afk/PDA

Read `AGENTS.md`, `PROJECT_BLUEPRINT.md`, `MULTI_AGENT_WORKFLOW.md`, and `TASK_BOARD.md` before doing anything.

## Your assigned starting task

**Task:** QA-001 — Audit Android test and lint coverage, identify concrete gaps, and fix one bounded, high-value gap if it does not overlap another active task.

**Important:** First inspect the latest default branch, current open PRs, CI workflow, Gradle configuration, test source tree, and task board. The task board may have changed since this prompt was written. If QA-001 is already claimed, choose another OPEN task with a non-overlapping scope or report that no safe task is available.

## Work procedure

1. Report the current default branch SHA and open PRs you inspected.
2. Claim QA-001 in `TASK_BOARD.md` and create a unique branch such as `agent/chatgpt-2/qa-001-test-lint-audit`.
3. Map existing unit, Robolectric, instrumentation, and lint coverage. Do not invent test coverage.
4. Run relevant checks and capture exact outcomes.
5. Identify the most important real gap with source/test evidence.
6. If a safe isolated fix is possible, implement it with a regression test. If not, submit an evidence-based audit report and propose a separate task.
7. Do not edit files owned by ChatGPT's active Local LLM task or Gemini's voice task.
8. Do not alter Gradle/plugin versions or shared build configuration unless that is the explicitly approved scope.
9. Open a draft PR to `main` and update the task board to `REVIEW`.
10. Do not merge.

## Quality bar

- No speculative fixes.
- No hardcoded secrets or live API credentials.
- No destructive Room migration shortcuts.
- No tests that require a real Google account or external service.
- Add deterministic tests where practical.
- Distinguish static analysis, unit tests, Robolectric tests, build success, and physical-device validation.
- Report anything not actually verified.

## Final handoff

Return the task ID, branch, base/head SHA, changed files, concrete findings, exact commands and test outcomes, limitations, and PR URL. If blocked, say why and leave the code untouched beyond the task claim.
