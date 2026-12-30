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

## Extended execution plan — six substantial work packages

This is a deep engineering assignment intended to span multiple owner-started sessions. Do not finish after a shallow audit or a single small code change. Work through all six packages in order, with tangible code/test/documentation evidence. If a package is already completed in the latest repository state, verify its evidence and move to the next unfinished package instead of repeating it.

### Package 1 — Repository and voice architecture inventory
- Fetch the latest BLUEPRINT.md, TASK_BOARD.md, AGENT_SHARED_LOG.md, MULTI_AGENT_WORKFLOW.md, AGENTS.md, PROJECT_BLUEPRINT.md, and this prompt.
- Inspect latest main, all open PRs, voice-related branches, current voice source and tests.
- Trace every voice entry point through UI, ViewModel, repository, provider, service, receiver, and Android API.
- Record exact files, classes, methods, manifest declarations, permissions, service types, callbacks, and test locations.
- Deliver a compact architecture map and a list of unverified assumptions. Append evidence to the shared log.

### Package 2 — Wake-word and offline capability proof
- Inspect Gradle dependencies, bundled assets, model files, native libraries, licenses/provenance, ABI/API constraints, initialization and inference code.
- Establish whether a real offline acoustic model/runtime is bundled and runnable, whether only a runtime or model is present, or whether the current detector is a placeholder.
- Trace the complete path from microphone frames to model inference to wake event. Identify model loading, resource footprint, threading, battery, and failure behavior.
- Do not infer offline capability from class names, interfaces, comments, or a settings toggle.
- Do not add large dependencies/models without proving compatibility, license, size, maintenance and obtaining owner approval.
- Deliver a source-backed capability verdict and limitations. If offline wake detection is absent, state that accurately.

### Package 3 — Full lifecycle and failure-mode audit
- Follow permission granted/denied/permanently denied/revoked while active; foreground/background transitions; screen off/on; audio focus gained/lost; recognizer errors/timeouts; TTS start/stop; service bind/unbind/destroy; task removal; process death; restart; reboot; and Android background restrictions.
- Inspect every cancellation, timeout, early return, callback, exception and teardown path.
- Look for leaked audio/recognizer/TTS resources, callbacks after teardown, stale coroutine jobs, duplicate/lost wake events, competing microphone owners, and state races.
- Verify wake events cannot bypass user consent, visible microphone-use rules, privacy mode, or external lockdown.
- Deliver a severity-ranked defect matrix with exact source evidence, reproducibility, user impact, and narrow fix proposal. Clearly label unconfirmed risks.

### Package 4 — Implement verified high-priority fixes
- Implement the highest-impact confirmed defects in small isolated commits on your own Gemini branch.
- Preserve existing architecture and public APIs unless a compatibility change is necessary and justified.
- Cover permission revocation/recovery, lifecycle cleanup, audio focus, cancellation, duplicate/stale event suppression and restart state where confirmed.
- Do not edit ChatGPT 1 Drive/cache files, ChatGPT 2 QA workflow/build configuration, Local LLM manager, or broad UI/navigation.
- Keep microphone access visible and consent-based. Never log audio, transcripts, credentials, tokens, or personal content.
- After each meaningful fix, record files, symbols, commit SHA, rationale and remaining risks in the shared log.

### Package 5 — Deterministic regression suite
- Add deterministic tests for each implemented defect using fakes/test seams; avoid live microphone, network, or credentials in unit/Robolectric tests.
- Cover state transitions, permission changes, cancellation, cleanup, audio-focus loss, recognizer/TTS concurrency, duplicate/stale events and service restart/recovery where testable.
- Include negative tests proving privacy/lockdown and user-consent gates cannot be bypassed.
- Ensure tests fail against the defective behavior where practical, then pass with the fix.
- Run focused tests after each change and record exact commands and results. Do not claim physical-device coverage from Robolectric tests.

### Package 6 — Diagnostics, documentation, and final verification
- Add privacy-safe diagnostics for lifecycle transitions and failure reasons without storing audio, transcripts, tokens, credentials or personal content.
- Document actual behavior, required permissions, Android background/battery limits, offline model/runtime truth, and physical-device test steps.
- Run focused voice tests, relevant full Unit/Robolectric tests, lint, and Debug APK build. Re-run checks on the final exact PR head after the last source change.
- Separate automated CI evidence from manual and physical-device checks. If no physical device is available, list those checks as unverified.
- Open/update one cohesive draft PR to main with summary, files, test matrix, exact base/head SHAs, limitations and next actions. Do not merge or mark DONE.

### Multi-session continuation and deliverables
- At every resume, fetch the latest shared files and inspect your previous VOICE-001 log entries before doing anything.
- Complete the next unfinished package; do not restart completed packages, repeat another agent's work, or stop after sending an audit summary.
- Each package must leave a dated shared-log entry with exact branch/head SHA, evidence, changes, tests, blockers, and next package.
- Before every shared-log edit, fetch the latest file and append only. Update only your own task row and voice section in the blueprint.
- Continue until all six packages are evidenced and the final PR is ready for ChatGPT 1 review. If blocked, record the exact blocker and continue any independent part of the assignment rather than waiting silently.
- Never claim implementation, offline inference, device validation, or CI success without evidence.
