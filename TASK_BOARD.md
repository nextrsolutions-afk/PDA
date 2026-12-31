# PDA Shared Agent Task Board

The master plan and detailed assignment are in `BLUEPRINT.md`. Exactly three agents are permitted: ChatGPT 1, ChatGPT 2, and Gemini.

**Status meanings:** `OPEN` = available; `IN_PROGRESS` = actively owned; `REVIEW` = PR opened; `BLOCKED` = waiting on documented dependency; `DONE` = reviewed, accepted, and integrated by ChatGPT 1.

| Task ID | Task | Owner | Status | Branch / PR | Scope |
|---|---|---|---|---|---|
| DOC-001 | Master blueprint and three-agent workflow | ChatGPT 1 | DONE | `docs/multi-agent-project-blueprint` / PR #23 (merged) | Three-agent roles, short-command workflow, and shared instructions integrated; docs-only follow-up update included merged LLM evidence |
| LLM-LOCAL-001 | Local LLM cancellation and shutdown hardening | ChatGPT 1 | DONE | `chatgpt/local-llm-cancellation-hardening` / PR #22 (merged) | Local LLM manager and regression tests; current-head Unit/Robolectric, Lint, Debug APK, and APK verification passed |
| SEC-001 | Privacy/permission enforcement audit | ChatGPT 1 | DONE | `chatgpt/sec-001-privacy-enforcement-audit` / PR #25 (merged) | Audit credentials and free-text payloads redacted from durable tool audit records; current-head Unit/Robolectric, Lint, Debug APK, and APK verification passed |
| QA-001 | Android test and lint coverage audit | ChatGPT 2 | DONE | PR #28 (merged) | Test/lint audit and isolated fix reviewed and integrated by ChatGPT 1 |
| DOC-002 | Verify README feature claims against source/tests | ChatGPT 2 | DONE | PR #26 (merged) | README claims checked against source/tests and corrected |
| QA-002 | Emulator-backed instrumentation CI | ChatGPT 2 | REVIEW | `agent/chatgpt-2/qa-002-emulator-instrumentation-ci-clean` / [PR #41](https://github.com/nextrsolutions-afk/PDA/pull/41) | API 35 emulator job and launcher smoke test; follow-up run #52905201181 pending after ActivityMonitor test-harness fix |
| DROY-UI-001 | Owner-directed eight-screen UI reference implementation | ChatGPT 2 | IN_PROGRESS | `agent/chatgpt-2/droy-ui-001-eight-screen-reference` (base `fc4be9e7d81974fc46a3f0c73a95503a19c6b95d`) | Match owner-supplied eight-screen reference; mic beside Send; remove duplicate navigation/permission/control entries; extend existing persisted widget customization; preserve app behavior, permissions and data |
| VOICE-001 | Voice wake/device lifecycle hardening | Gemini | REVIEW | `agent/gemini/voice-001-implementation` (local only — no `.git` / GitHub push in sandbox) | Full audit (`docs/VOICE-001-architecture-and-audit.md`), Sherpa-ONNX adapter (unbundled honest `Unavailable`), `VoiceDiagnostics` privacy-safe ring buffer, `MainActivity` FIFO wake queue, routing/lockdown/VM cleanup, null-intent recreation guard, `wakePhraseMode` error propagation, TTS post-release/rate-snapshot guards & sync `OnInitListener` race fix (Defect #19), `31/31` `VoiceWakeDeviceAuditTest` + `6/6` `VoiceLifecycleRegressionTest` (`143/143` total), `:app:lintDebug` exit 0, `81M` debug APK, `compile_applet()` succeeded; `AGENT_SHARED_LOG.md` & GitHub push/PR blocked by missing `.git` |
| GEMINI-API-001 | Google AI Studio Gemini REST integration & reliability | Gemini | REVIEW | Local only — no `.git` / GitHub push in sandbox | Fixed immediate OkHttp cancellation (`suspendCancellableCoroutine` + `enqueue`), blank `GEMINI_REST` `authHeaderName` default (`x-goog-api-key`), removed blind retries & secret-bearing `.cause`, bounded body reads & `callTimeout`, SSE multi-line/back-to-back/thoughts/JSON-array fallback, `400/401/403/404/429/5xx` hints, paginated model discovery, `AssistantViewModel` job cancellation & duplicate-method fix, `ImageStudioService` cancellable Gemini calls, multimodal MIME/size/OOM guards, `AIza...`/header redaction; `docs/GEMINI-API-001-audit-and-reliability.md`; `150/150` tests (`GeminiApiReliabilityTest`: `7/7`, `LocalLlmAndGeminiRepairTest`: `15/15`, `VoiceWakeDeviceAuditTest`: `31/31`, `VoiceLifecycleRegressionTest`: `6/6`), `:app:lintDebug` exit 0, `80M` debug APK |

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
