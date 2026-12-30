# PDA Shared Agent Task Board

The master plan and detailed assignment are in `BLUEPRINT.md`. Exactly three agents are permitted: ChatGPT 1, ChatGPT 2, and Gemini.

**Status meanings:** `OPEN` = available; `IN_PROGRESS` = actively owned; `REVIEW` = PR opened; `BLOCKED` = waiting on documented dependency; `DONE` = reviewed, accepted, and integrated by ChatGPT 1.

| Task ID | Task | Owner | Status | Branch / PR | Scope |
|---|---|---|---|---|---|
| DOC-001 | Master blueprint and three-agent workflow | ChatGPT 1 | DONE | `docs/multi-agent-project-blueprint` / PR #23 (merged) | Three-agent roles, short-command workflow, and shared instructions integrated; docs-only follow-up update included merged LLM evidence |
| LLM-LOCAL-001 | Local LLM cancellation and shutdown hardening | ChatGPT 1 | DONE | `chatgpt/local-llm-cancellation-hardening` / PR #22 (merged) | Local LLM manager and regression tests; current-head Unit/Robolectric, Lint, Debug APK, and APK verification passed |
| SEC-001 | Privacy/permission enforcement audit | ChatGPT 1 | DONE | `chatgpt/sec-001-privacy-enforcement-audit` / PR #25 (merged) | Audit credentials and free-text payloads redacted from durable tool audit records; current-head Unit/Robolectric, Lint, Debug APK, and APK verification passed |
| DRIVE-001 | Google Drive cache integrity | ChatGPT 1 | REVIEW | `chatgpt/drive-001-main-integration` / PR #38 | Latest head `54ee281845218ee1de9f79ec5504289cbe3c6005`; added managed-cache-root allowlist and regression coverage for unrelated private files. Exact-head run `52778416006` succeeded: Unit/Robolectric, Android Lint, Debug APK, APK verification and all report/artifact uploads. Final source review remains; no merge yet |
| QA-001 | Android test and lint coverage audit | ChatGPT 2 | DONE | PR #28 (merged) | QA-001 audit integrated after review; exact evidence recorded in PR #28 and merge history |
| DOC-002 | Verify README feature claims against source/tests | ChatGPT 2 | DONE | PR #26 (merged) | README feature claims corrected against source/tests; merged as `97aac0fe7e3d5c8cca02c93a459b62a12d9ec8ff` |
| QA-002 | Android instrumentation and emulator CI hardening | ChatGPT 2 | IN_PROGRESS | `agent/chatgpt-2/qa-002-emulator-instrumentation-ci` / PR #31 | Head `ae0bbdc6f01c6f07bcc0252232475cced1b2acdf`; PR currently reports non-mergeable and no exact-head workflow run was found. Resolve divergence, prove AVD boot and actual `:app:connectedDebugAndroidTest`, expand deterministic regression coverage and report exact CI evidence |
| VOICE-001 | Voice wake/device lifecycle verification | Gemini | IN_PROGRESS | Current source on `main` includes voice implementation; PR #32 is coordination/docs only | Verify provenance of source present in `main`, reconcile claimed tests against actual code, finish lifecycle regression matrix and offline-KWS evidence. Do not duplicate source or UI work; consolidate changes before any push. Physical-device behavior remains unverified |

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

Do not claim tests passed unless their actual run completed successfully on the exact commit.
