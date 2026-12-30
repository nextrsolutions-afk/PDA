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
