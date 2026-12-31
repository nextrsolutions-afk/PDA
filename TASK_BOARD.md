# PDA Shared Agent Task Board

The master plan and detailed assignment are in `BLUEPRINT.md`. Exactly three agents are permitted: ChatGPT 1, ChatGPT 2, and Gemini.

**Status meanings:** `OPEN` = available; `IN_PROGRESS` = actively owned; `REVIEW` = PR opened; `BLOCKED` = waiting on documented dependency; `DONE` = reviewed, accepted, and integrated by ChatGPT 1.

| Task ID | Task | Owner | Status | Branch / PR | Scope |
|---|---|---|---|---|---|
| DOC-001 | Master blueprint and three-agent workflow | ChatGPT 1 | DONE | `docs/multi-agent-project-blueprint` / PR #23 (merged) | Three-agent roles, short-command workflow, and shared instructions integrated; docs-only follow-up update included merged LLM evidence |
| LLM-LOCAL-001 | Local LLM cancellation and shutdown hardening | ChatGPT 1 | DONE | `chatgpt/local-llm-cancellation-hardening` / PR #22 (merged) | Local LLM manager and regression tests; current-head Unit/Robolectric, Lint, Debug APK, and APK verification passed |
| SEC-001 | Privacy/permission enforcement audit | ChatGPT 1 | DONE | `chatgpt/sec-001-privacy-enforcement-audit` / PR #25 (merged) | Audit credentials and free-text payloads redacted from durable tool audit records; current-head Unit/Robolectric, Lint, Debug APK, and APK verification passed |
| QA-001 | Android test and lint coverage audit | ChatGPT 2 | OPEN | Not yet claimed | Test/lint audit and one isolated high-value fix |
| DOC-002 | Verify README feature claims against source/tests | ChatGPT 2 | OPEN (queued) | Not started | Evidence-based documentation corrections |
| VOICE-001 | Voice wake/device lifecycle hardening | Gemini | REVIEW | On `main` (`84d7795f`, `d71df996`, `94dab9b0`) | Full audit (`docs/VOICE-001-architecture-and-audit.md`), Sherpa-ONNX adapter (unbundled honest `Unavailable`), `VoiceDiagnostics`, FIFO wake queue, lockdown/routing guards, null-intent guard, `wakePhraseMode` error propagation, Defect #19 sync TTS fix; exact-head CI covered by `fc4be9e7` (`52806598129` `success`) |
| GEMINI-API-001 | Google AI Studio Gemini REST integration & reliability | Gemini | REVIEW | On `main` (`fc4be9e7`; CI run `52806598129` `success`) | Immediate OkHttp cancellation, `x-goog-api-key` default, no blind retries, secret redaction, SSE/JSON-array/model discovery/multimodal hardening, `docs/GEMINI-API-001-audit-and-reliability.md` (`GeminiApiReliabilityTest`: `7/7`); live API key calls unverified |
| VOICE-002 | Voice restart generation, terminal state, pre-ready focus & KWS cooldown/lock hardening | Gemini | REVIEW | Intended `agent/gemini/voice-002-lifecycle-hardening` (local only — no `.git` / GitHub push auth in sandbox) | Fixed Defects #20–#24 in `HelloPdaWakeService.kt`, `VoiceController.kt`, and `SherpaOnnxWakeWordDetector.kt`; deduplicated Defect #19 in `docs/VOICE-001-architecture-and-audit.md`; added 5 Robolectric regression tests; `155/155` unit/Robolectric tests (`VoiceLifecycleRegressionTest`: `11/11`, `VoiceWakeDeviceAuditTest`: `31/31`, `GeminiApiReliabilityTest`: `7/7`, `LocalLlmAndGeminiRepairTest`: `15/15`), `:app:lintDebug` exit 0, `80M` debug APK |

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
