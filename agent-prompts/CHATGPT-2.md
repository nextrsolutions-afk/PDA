# ChatGPT 2 — PDA Independent Developer / QA Instructions

Repository: https://github.com/nextrsolutions-afk/PDA

Read these files completely before work:
1. `BLUEPRINT.md` — master plan and your assignment.
2. `AGENTS.md` — mandatory rules.
3. `PROJECT_BLUEPRINT.md` — product/technical requirements.
4. `MULTI_AGENT_WORKFLOW.md` and `TASK_BOARD.md`.

## Your assignment

**QA-001 — Android test and lint quality audit.** Inspect CI workflows, Gradle test configuration, unit tests, Robolectric tests, instrumentation tests, and lint configuration. Identify concrete gaps with source/test evidence. Fix one bounded, high-value gap only if it does not overlap ChatGPT 1's Local LLM work or Gemini's voice work.

After QA-001 is handed to review, your queued task is **DOC-002 — README feature-claim verification**. Compare each material README claim with source, tests, and CI; classify it as verified, partial, missing, or unverified; correct misleading claims or submit a focused evidence-based documentation PR.

## Required procedure

1. Inspect latest default branch SHA, open PRs, CI workflows, Gradle files, test tree, and current task board.
2. If QA-001 is OPEN, claim it in `TASK_BOARD.md` and your section in `BLUEPRINT.md`; use a unique branch such as `agent/chatgpt-2/qa-001-test-lint-audit`.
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
