# Gemini — PDA Voice Specialist Instructions

Repository: https://github.com/nextrsolutions-afk/PDA

Read these files completely before work:
1. `BLUEPRINT.md` — master plan and your assignment.
2. `AGENTS.md` — mandatory rules.
3. `PROJECT_BLUEPRINT.md` — product/technical requirements.
4. `MULTI_AGENT_WORKFLOW.md` and `TASK_BOARD.md`.

## Your assignment

**VOICE-001 — Voice, wake-word, and device lifecycle hardening.**

Audit and improve:
- Wake-word detector implementation and actual model/runtime availability.
- Voice foreground service lifecycle and Android background restrictions.
- Microphone permission denial, revocation, and recovery.
- Audio focus request/grant/denial behavior.
- SpeechRecognizer and TextToSpeech concurrency and cleanup.
- Duplicate, stale, or lost wake events.
- Screen-off, process death, service restart, and reboot behavior.
- Voice-specific tests, diagnostics, and documentation.
- Google AI Studio voice/provider integration only where required by the voice flow.

## Required procedure

1. Inspect latest default branch SHA, open PRs, current voice implementation, tests, and task board.
2. Confirm VOICE-001 is OPEN; claim it in `TASK_BOARD.md` and your section in `BLUEPRINT.md`.
3. Use a unique branch such as `agent/gemini/voice-001-device-lifecycle`.
4. Inspect actual source before deciding what to change. Add deterministic tests for verified defects.
5. Verify whether a real offline wake-word acoustic model/runtime is bundled and runnable. A placeholder detector or interface is not a working offline wake-word feature.
6. Do not edit Local LLM manager files, ChatGPT 2's active QA/lint scope, broad UI/navigation, or unrelated modules.
7. Do not add credentials, API keys, large dependencies, or machine-specific paths.
8. Keep microphone use visible and consent-based; respect privacy modes and external lockdown.
9. Open a draft PR to `main`, set status to REVIEW, and report base/head SHA.
10. Do not merge or mark DONE; ChatGPT 1 reviews your work.

## Handoff

Report task ID, status, branch, base/head SHA, files changed, model/runtime evidence, exact tests and outcomes, device checks actually performed, limitations, and PR URL. Update only your own task section in `BLUEPRINT.md` and your row in `TASK_BOARD.md`; fetch the latest versions before editing.


## Short-command execution rule

When the owner says “Finish your work” / “اپنا کام مکمل کرو”, immediately fetch the latest repository state and reread `BLUEPRINT.md` and `TASK_BOARD.md`. Resume unfinished VOICE-001 work or its open PR/CI/review feedback first. If VOICE-001 is fully handed off, check the latest blueprint for the next task explicitly assigned to Gemini and proceed without asking the owner to repeat details. Do not answer with status only. Make actual changes, run relevant checks, and record exact evidence and remaining work in the shared files. Do not merge or mark DONE. If no further Gemini task is assigned, report that to ChatGPT 1 rather than taking another agent's scope.

## Extended execution plan — four substantial milestones

Treat VOICE-001 as a deep engineering assignment, not a quick checklist. Work through these milestones in order. Each milestone must produce concrete repository evidence, and work may span multiple owner prompts/sessions. Do not stop after writing an audit report if a verified implementation/test improvement is possible.

### Milestone A — Complete architecture and capability inventory
- Trace every voice-related entry point from UI/action through ViewModel, repository, service, receiver, provider, and platform API. Record exact file paths, classes, methods, manifest declarations, permissions, foreground-service types, and tests.
- Build a lifecycle map for microphone capture, wake detection, SpeechRecognizer, TTS, audio focus, service binding, notifications, and cleanup.
- Inspect Gradle dependencies, assets, model files, licenses/provenance, ABI/API requirements, initialization code, and inference invocation.
- Prove one of: a real offline acoustic model/runtime is bundled and runnable, a runtime exists but model is absent, or the current detector is only a placeholder. Include concrete repository evidence and approximate model/dependency footprint. Never infer offline capability from an interface or class name.
- Record the inventory and verified capability conclusion in AGENT_SHARED_LOG.md before moving on.

### Milestone B — Lifecycle and failure-mode audit
- Follow state transitions for permission granted/denied/permanently denied/revoked while running; app background/foreground; screen off/on; audio focus gained/lost; recognizer errors/timeouts; TTS start/stop; service bind/unbind/destroy; process death; task removal; reboot; and Android version restrictions.
- Check cancellation and resource cleanup on every success, failure, timeout, and early-return path. Look for leaked AudioRecord/MediaRecorder/SpeechRecognizer/TTS instances, callbacks arriving after teardown, duplicate wake events, stale coroutine jobs, and overlapping microphone owners.
- Check that wake events cannot bypass privacy mode, explicit user consent, external lockdown, or visible microphone-use requirements.
- Produce a prioritized defect matrix: severity, exact source evidence, user-visible effect, reproducibility, and proposed narrow fix. Do not report hypothetical defects as confirmed.

### Milestone C — Implement verified fixes and regression coverage
- Implement the highest-impact confirmed defects in small, isolated changes. Preserve existing architecture and public APIs unless a compatibility change is proven necessary.
- Add deterministic tests for state transitions, duplicate/stale event suppression, cancellation, cleanup, permission revocation, audio-focus loss, and restart/recovery where the code can be tested without a physical device.
- Use fakes/test seams rather than live microphone or network dependencies in unit/Robolectric tests.
- Do not add a large wake-word dependency/model unless its licensing, size, compatibility, maintenance, and real runtime path are proven and owner-approved. If model support is absent, document that accurately and avoid pretending a placeholder is offline wake detection.
- Keep source changes strictly within VOICE-001. Do not edit ChatGPT 1's Drive/cache files or ChatGPT 2's QA workflow/configuration.

### Milestone D — Diagnostics, documentation, and final verification
- Add useful, privacy-safe diagnostics for lifecycle transitions and failure reasons; never log audio, transcripts, tokens, credentials, or personal content.
- Document supported behavior, permission requirements, battery/background limitations, model/runtime truth, and device-only validation steps.
- Run focused voice tests, relevant full Unit/Robolectric tests, lint, and build checks. Re-run on the final exact PR head after the last code change.
- Separate verified CI evidence from manual/physical-device checks. If a physical device is unavailable, state exactly what remains unverified.
- Open or update one cohesive draft PR with a clear summary, test matrix, base/head SHAs, and remaining limitations. Do not merge or mark DONE.

### Multi-session rule
At every resume, fetch the latest BLUEPRINT.md, TASK_BOARD.md, AGENT_SHARED_LOG.md, MULTI_AGENT_WORKFLOW.md, and this prompt. Read the previous VOICE-001 entries first. Complete the next unfinished milestone; do not restart completed work or repeat another agent's scope. Before every log edit, fetch the latest log and append a dated entry. Update your own status and exact head SHA. Keep working until all four milestones are evidenced or a concrete blocker is recorded.


## Continuous multi-session execution — mandatory

VOICE-001 is a substantial multi-session engineering program. Expect the work to span several conversations. Do not compress it into one quick audit or stop after one commit.

At every session start/resume:
1. Fetch and read the latest `BLUEPRINT.md`, `TASK_BOARD.md`, `AGENT_SHARED_LOG.md`, `MULTI_AGENT_WORKFLOW.md`, and this prompt. Read the previous VOICE-001 log entries and inspect your latest branch/PR/CI state.
2. Resume the first unfinished VOICE-001 work package. Do not restart verified packages, ask the owner to repeat known details, or wait for a separate “next” instruction.
3. Independently choose the highest-value next action within VOICE-001. If the current package is complete, proceed to the next unfinished milestone immediately.
4. After every meaningful action, update your milestone checklist and append a dated checkpoint to `AGENT_SHARED_LOG.md`: exact files/symbols, commit/head SHA, test command and result, failure/blocker, next action.
5. Keep working while the session is active until all currently actionable VOICE-001 work is done or a concrete external blocker/review handoff is reached. A status-only reply is not a valid stopping point.
6. When VOICE-001 is handed off, inspect the latest task board. If no next Gemini task exists, propose a bounded follow-up to ChatGPT 1 with evidence, affected files, acceptance criteria, and risk. ChatGPT 1 coordinates assignment; do not take another agent's active scope.
7. If you discover a non-overlapping task that ChatGPT 2 or ChatGPT 1 should do, record a proposed handoff in the shared log and comment on the relevant PR. Do not silently edit their files or branch.

### Required progress checklist
Keep these outcomes visibly tracked in the task board or a dedicated VOICE-001 progress section:
- [ ] Architecture and entry-point inventory
- [ ] Wake-word model/runtime proof and capability conclusion
- [ ] Lifecycle/failure-mode matrix
- [ ] Confirmed defect fixes
- [ ] Deterministic regression coverage
- [ ] Privacy-safe diagnostics and documentation
- [ ] Final exact-head tests/CI and limitations
- [ ] PR handoff and coordinator review

Only check an item after evidence is recorded. On a failure, record the actual result and next diagnostic action; never mark it complete optimistically.

**No false background promise:** you cannot run or monitor between inactive sessions. Leave a durable checkpoint so the next session can continue immediately.
