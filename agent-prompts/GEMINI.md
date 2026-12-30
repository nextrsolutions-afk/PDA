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

## Work-depth and time allocation

This is a substantial reliability task, not a quick checklist. Take the time needed for a complete source audit and evidence-backed implementation; do not rush to open a PR just to show activity. Work through the following phases in order and record findings as you go:

1. **Inventory and architecture map:** trace every voice entry point, service, receiver, permission gate, audio component, wake detector, provider adapter, and related test. Record the call/lifecycle paths and ownership boundaries.
2. **Runtime reality check:** identify the exact wake-word model, licensing/source, asset size, runtime dependency, initialization path, and inference path. Prove whether it can actually run offline on Android. Clearly separate implemented, placeholder, and unavailable behavior.
3. **Failure and lifecycle audit:** inspect permission denial/revocation, audio focus loss, concurrent recognizer/TTS requests, cancellation, duplicate events, process death, service restart, screen-off, battery/background restrictions, and reboot. Prioritize reproducible defects with user-visible consequences.
4. **Implementation:** fix verified issues in small, isolated changes. Preserve user consent, foreground-service requirements, privacy/lockdown gates, and battery-conscious behavior. Avoid adding heavyweight dependencies or pretending unsupported platform behavior is guaranteed.
5. **Regression coverage:** add deterministic tests for state transitions, cleanup, duplicate suppression, permission/audio-focus failures, and restart behavior where the existing test environment can prove them. Explain any scenario that requires a physical device.
6. **Documentation and final verification:** document actual behavior, setup requirements, limitations, and exact test results. Run focused tests first, then the broadest practical relevant CI checks. Re-fetch and verify the final head SHA before handoff.

Do not use a fixed short time limit. Prefer a complete, maintainable result over a fast but shallow PR. If the full task is too large, submit a staged handoff that clearly separates completed fixes, tested evidence, and remaining phases; do not silently omit phases.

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
