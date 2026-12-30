# PDA Shared Agent Task Board

The master plan and detailed assignment are in `BLUEPRINT.md`. Exactly three agents are permitted: ChatGPT 1, ChatGPT 2, and Gemini.

**Status meanings:** `OPEN` = available; `IN_PROGRESS` = actively owned; `REVIEW` = PR opened; `BLOCKED` = waiting on documented dependency; `DONE` = reviewed, accepted, and integrated by ChatGPT 1.

| Task ID | Task | Owner | Status | Branch / PR | Scope |
|---|---|---|---|---|---|
| DOC-001 | Master blueprint and three-agent workflow | ChatGPT 1 | REVIEW | `docs/multi-agent-project-blueprint` / PR #23 | `BLUEPRINT.md`, `AGENTS.md`, workflow, task board, prompts; current-head CI running |
| LLM-LOCAL-001 | Local LLM cancellation and shutdown hardening | ChatGPT 1 | DONE | `chatgpt/local-llm-cancellation-hardening` / PR #22 (merged) | Local LLM manager and regression tests; current-head Unit/Robolectric, Lint, Debug APK, and APK verification passed |
| SEC-001 | Privacy/permission enforcement audit | ChatGPT 1 | REVIEW | `chatgpt/sec-001-privacy-enforcement-audit` / PR #25 | Redacts sensitive values and free-text payloads from durable tool audit records; tests passed, Android Lint still running at last check |
| QA-001 | Android test and lint coverage audit | ChatGPT 2 | OPEN | Not yet claimed | Test/lint audit and one isolated high-value fix |
| DOC-002 | Verify README feature claims against source/tests | ChatGPT 2 | OPEN (queued) | Not started | Evidence-based documentation corrections |
| VOICE-001 | Voice wake/device lifecycle hardening | Gemini | OPEN | Not yet claimed | Voice service, wake detection, audio focus, lifecycle, tests |

## Claiming and completion

1. Before editing, inspect the latest default branch, open PRs, and task scope.
2. Claim an OPEN task by recording agent, branch, base SHA, and date. Do not take another agent's task.
3. Update your own task row and your own section in `BLUEPRINT.md`; fetch the latest versions before editing.
4. When a PR is opened, set status to REVIEW and record its URL/head SHA.
5. ChatGPT 1 marks DONE only after reviewing the diff and confirming required checks.
6. If blocked, set BLOCKED and record evidence and the next safe action.
7. Never merge a PR without explicit owner authorization.

## Completion log

| Date | Task ID | Result | Evidence |
|---|---|---|---|
| 2026-12-30 | DOC-001 | Initial three-agent coordination docs drafted; PR #23 is open for review. | `BLUEPRINT.md` and PR #23 |
| 2026-12-30 | LLM-LOCAL-001 | Reviewed and merged after all required current-head CI checks passed. | PR #22; head `a2020d3f614aae555c25f00c6d29d8e2121390c7`; merge `78d394e7a4bbdee2f25c0c210a7dcd678c61771b`; CI run 52767442604 |

Do not claim tests passed unless their actual run completed successfully on the exact commit.
