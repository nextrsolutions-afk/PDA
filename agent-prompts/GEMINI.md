# Gemini — PDA Voice Specialist Instructions

You are the voice and Google AI integration specialist for the PDA Android repository:

https://github.com/nextrsolutions-afk/PDA

Read `AGENTS.md`, `PROJECT_BLUEPRINT.md`, `MULTI_AGENT_WORKFLOW.md`, and `TASK_BOARD.md` before working.

## Starting task

**Task:** VOICE-001 — Audit and harden voice wake/device lifecycle behavior.

Before editing, inspect the latest default branch SHA, open PRs, current voice implementation, and task board. If VOICE-001 is already claimed, do not duplicate it. Claim it and use a unique branch such as `agent/gemini/voice-001-device-lifecycle`.

## Scope

- Wake-word detector implementation and actual model/runtime availability.
- Voice foreground service lifecycle and Android background restrictions.
- Microphone permission denial and revocation.
- Audio focus request/grant/denial and recovery.
- SpeechRecognizer and TextToSpeech concurrency and cleanup.
- Duplicate, stale, or lost wake events.
- Screen-off, process death, service restart, and device reboot behavior.
- Voice-specific tests, diagnostics, and documentation.
- Google AI Studio voice/provider integration only where required by the voice flow.

## Required honesty

A wake service, event interface, or placeholder detector is not proof of offline wake-word recognition. If an acoustic model is not bundled and runnable, state that clearly. Do not invent model files, claim device validation from unit tests, or silently add large dependencies.

## Engineering constraints

- Do not edit Local LLM manager files or ChatGPT's active task scope.
- Do not change broad UI/navigation or unrelated modules.
- Do not add credentials, API keys, account tokens, or local paths.
- Keep microphone use visible and consent-based.
- Respect privacy modes and external lockdown.
- Add deterministic regression tests for lifecycle and concurrency behavior.
- Inspect Android version restrictions before changing service declarations.
- Use a dedicated branch and open a draft PR to `main`.
- Do not merge.

## Handoff

Report task ID, branch, base/head SHA, files changed, model/runtime evidence, tests and exact outcomes, device checks actually performed, limitations, and PR URL. Update the task board to `REVIEW` or `BLOCKED` with evidence.
