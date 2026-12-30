# PDA Shared Agent Task Board

The master plan and detailed assignment are in `BLUEPRINT.md`. Exactly three agents are permitted: ChatGPT 1, ChatGPT 2, and Gemini.

**Status meanings:** `OPEN` = available; `IN_PROGRESS` = actively owned; `REVIEW` = PR opened; `BLOCKED` = waiting on documented dependency; `DONE` = reviewed and accepted by ChatGPT 1.

| Task ID | Task | Owner | Status | Branch / PR | Scope |
|---|---|---|---|---|---|
| DOC-001 | Master blueprint and three-agent workflow | ChatGPT 1 | REVIEW | `docs/multi-agent-project-blueprint` / PR #23 | `BLUEPRINT.md`, `AGENTS.md`, workflow, task board, prompts |
| LLM-LOCAL-001 | Local LLM cancellation and shutdown hardening | ChatGPT 1 | IN_PROGRESS | `chatgpt/local-llm-cancellation-hardening` / PR #22 | Local LLM manager and regression tests |
| SEC-001 | Privacy/permission enforcement audit | ChatGPT 1 | OPEN (queued) | Not started | Permission tiers, external lockdown, provider routing, sensitive-action approvals |
| QA-001 | Android test and lint coverage audit | ChatGPT 2 | REVIEW | `agent/chatgpt-2/qa-001-test-lint-audit` / PR #24 | Audit report submitted; no safe implementation change selected |
| DOC-002 | Verify README feature claims against source/tests | ChatGPT 2 | REVIEW | `agent/chatgpt-2/doc-002-readme-audit` / PR #26 | README corrections and evidence audit submitted; exact-head CI pending |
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
| 2026-12-30 | DOC-001 | Initial three-agent coordination docs drafted; PR #23 open for review. | `BLUEPRINT.md` and PR #23 |
| 2026-12-30 | QA-001 | Test/lint audit submitted for review; instrumentation test execution is absent from CI. | `docs/QA-001-android-test-lint-audit.md`; PR #24 |
| 2026-12-30 | DOC-002 | README model format, Room schema, build command, and verification claims corrected; evidence report submitted. | `docs/DOC-002-readme-feature-claim-audit.md`; PR #26 |

Do not claim tests passed unless their actual run completed successfully on the exact commit.
