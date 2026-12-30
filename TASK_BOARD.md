# PDA Shared Agent Task Board

This file is the shared coordination ledger. Check it before starting work and update it when claiming or handing off a task. Do not claim a task already owned by another agent.

**Status meanings:** `OPEN` = available; `IN_PROGRESS` = actively owned; `REVIEW` = PR opened; `BLOCKED` = waiting on a documented dependency; `DONE` = reviewed and accepted.

## Active coordination

| Task ID | Task | Owner | Status | Branch / PR | Scope |
|---|---|---|---|---|---|
| DOC-001 | Establish product blueprint and multi-agent workflow | ChatGPT | REVIEW | `docs/multi-agent-project-blueprint` | `AGENTS.md`, `PROJECT_BLUEPRINT.md`, `MULTI_AGENT_WORKFLOW.md`, `TASK_BOARD.md` |
| LLM-LOCAL-001 | Local LLM cancellation and shutdown hardening | ChatGPT | IN_PROGRESS | `chatgpt/local-llm-cancellation-hardening` / PR #22 | Local LLM manager and regression tests |
| VOICE-001 | Voice wake/device lifecycle hardening | Gemini | OPEN | Awaiting Gemini session claim | Voice service, wake detection, audio focus, device tests |
| QA-001 | Audit Android test/lint coverage and report concrete gaps | ChatGPT 2 | OPEN | To be claimed | Test and lint configuration; report first, then scoped PR |
| SEC-001 | Review sensitive permission and external-lockdown enforcement | Additional agent | OPEN | To be claimed | Read-only audit first; no broad code changes without follow-up task |
| DOC-002 | Verify README feature-status claims against source and tests | Additional agent | OPEN | To be claimed | Documentation and evidence only |

## Claiming a task

Copy one available row's ID, change its owner/status, and add the branch before editing. If two agents want the same task, the first recorded claim owns it; the other agent must select another task.

## Completion log

| Date | Task ID | Result | Evidence |
|---|---|---|---|
| 2026-12-30 | DOC-001 | Blueprint and coordination documents drafted on an isolated branch; awaiting CI/review. | See PR linked from the branch once opened. |

## Rules

- Do not mark a task `DONE` just because code was written.
- Do not claim tests passed unless their actual run completed successfully.
- Do not assign overlapping file scopes to concurrent agents.
- Keep this board concise; detailed implementation evidence belongs in the PR.
- Update the task board sequentially to avoid lost updates.
