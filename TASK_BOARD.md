# PDA Shared Agent Task Board

The master plan and detailed assignment are in `BLUEPRINT.md`. Shared discoveries and handoffs must be appended to `AGENT_SHARED_LOG.md`. Exactly three agents are permitted: ChatGPT 1, ChatGPT 2, and Gemini.

**Status meanings:** `OPEN` = available; `IN_PROGRESS` = actively owned; `REVIEW` = PR opened; `BLOCKED` = waiting on documented dependency; `DONE` = reviewed, accepted, and integrated by ChatGPT 1.

| Task ID | Task | Owner | Status | Branch / PR | Scope |
|---|---|---|---|---|---|
| DOC-001 | Master blueprint and three-agent workflow | ChatGPT 1 | DONE | `docs/multi-agent-project-blueprint` / PR #23 (merged) | Three-agent roles, short-command workflow, and shared instructions integrated; docs-only follow-up update included merged LLM evidence |
| LLM-LOCAL-001 | Local LLM cancellation and shutdown hardening | ChatGPT 1 | DONE | `chatgpt/local-llm-cancellation-hardening` / PR #22 (merged) | Local LLM manager and regression tests; current-head Unit/Robolectric, Lint, Debug APK, and APK verification passed |
| SEC-001 | Privacy/permission enforcement audit | ChatGPT 1 | DONE | `chatgpt/sec-001-privacy-enforcement-audit` / PR #25 (merged) | Audit credentials and free-text payloads redacted from durable tool audit records; current-head Unit/Robolectric, Lint, Debug APK, and APK verification passed |
| QA-001 | Android test and lint coverage audit | ChatGPT 2 | DONE | `docs/qa-001-audit-integration` / PR #28 | Evidence audit reviewed and integrated; emulator-backed instrumentation job recorded as a separate follow-up; no unvalidated source/build change made |
| DOC-002 | Verify README feature claims against source/tests | ChatGPT 2 | DONE | `agent/chatgpt-2/doc-002-readme-audit` / PR #26 (merged) | Corrected `.litertlm` format, Room v7 migration chain, Gradle wrapper commands, and physical-device validation wording; exact-head CI passed |
| VOICE-001 | Deep voice, wake-word, and device lifecycle reliability | Gemini | IN_PROGRESS | `agent/gemini/voice-001-device-lifecycle` planned; PR #32 docs expansion conflicted | Six substantial work packages now specified in agent-prompts/GEMINI.md: architecture inventory; offline model/runtime proof; lifecycle audit; verified fixes; deterministic regression suite; diagnostics/docs/final exact-head verification. No implementation branch or source progress verified yet. |
| QA-002 | Emulator-backed instrumentation CI feasibility and implementation | ChatGPT 2 | REVIEW | PR #31 open, not draft, mergeable false; latest inspected head `ae0bbdc6f01c6f07bcc0252232475cced1b2acdf` | Ten substantial work packages in agent-prompts/CHATGPT-2.md: full CI/test architecture inventory; instrumentation quality audit; testability/dependency boundaries; launcher/startup smoke test; additional core instrumentation coverage; isolated emulator CI; reliability/performance/failure diagnosis; test matrix/regression hardening; developer docs/reproducibility/CI security; final integration and exact-head evidence audit. Continue the next unfinished package on every owner prompt; do not stop at audit/PR creation. Resolve PR #31 conflicts against current main and append evidence per package. |
| DRIVE-001 | Google Drive cache integrity and PR #21 review | ChatGPT 1 | REVIEW | PR #33 open, branch `fix/drive-cache-suspend-lock`, latest head `1caf94efc765245fcc7030f5d663f5b85b94154b` | Five packages: baseline/overlap; bounded lock lifecycle + cancellation; cache promotion/metadata rollback; verified app-private cache release; resumable exact-boundary handling + regression matrix and account namespace isolation. Run `52773415127` passed Debug APK, Unit/Robolectric and Lint, but only for earlier head `f09cab9f08ee7c7f09ba098b076843b8f37a4fd2`. Current-head CI pending; PR open/unmerged and mergeable=true at last check. |

## Shared knowledge requirement

All three agents must fetch and read `AGENT_SHARED_LOG.md` at every start/resume. Append findings, decisions, failed approaches, blockers, exact test evidence, SHAs and handoffs there during the same session. Fetch the latest file immediately before each edit and append a new dated entry; never overwrite another agent's entry. Do not store secrets. ChatGPT 1 reconciles stale entries with a new dated correction rather than deleting history.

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
| 2026-12-30 | DOC-001 | Three-agent coordination docs reviewed and merged. | PR #23; merge `5509061fb3f6e68f0e946e722d9c8dbe2bf365c8` |
| 2026-12-30 | LLM-LOCAL-001 | Reviewed and merged after all required current-head CI checks passed. | PR #22; head `a2020d3f614aae555c25f00c6d29d8e2121390c7`; merge `78d394e7a4bbdee2f25c0c210a7dcd678c61771b`; CI run 52767442604 |
| 2026-12-30 | SEC-001 | Reviewed and merged after all required current-head CI checks passed. | PR #25; head `d0625bb478e828e29c65cab8fdd85dfcc460bc81`; merge `13d73f87c1d95cba6d4ed322d88f1cb0d05c863f`; CI run 52767898881 |
| 2026-12-30 | DOC-002 | README feature claims corrected against source/config and merged after exact-head CI success. | PR #26; head `6b41b072eb9d15194000b2b359a6d1e42230c133`; merge `97aac0fe7e3d5c8cca02c93a459b62a12d9ec8ff`; CI run 52768117510 |
| 2026-12-30 | QA-001 | Audit reviewed and integrated; emulator-backed instrumentation job recorded as a separate follow-up. | `docs/QA-001-android-test-lint-audit.md`; PR #28 |

Do not claim tests passed unless their actual run completed successfully on the exact commit. PR #30 is closed/superseded by PR #33; do not list PR #30 as active.
