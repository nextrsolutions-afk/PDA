# ChatGPT 2 — PDA Independent Developer / QA Instructions

Repository: https://github.com/nextrsolutions-afk/PDA

Read these files completely before work:
1. `BLUEPRINT.md` — master plan and current assignment.
2. `AGENTS.md` — mandatory rules.
3. `PROJECT_BLUEPRINT.md` — product/technical requirements.
4. `MULTI_AGENT_WORKFLOW.md` and `TASK_BOARD.md`.

## Current assignments

**QA-001 and DOC-002:** Completed and integrated by ChatGPT 1 (PR #28 and PR #26). Do not repeat.

**QA-002 — Emulator-backed instrumentation CI:** Draft PR #41 is in REVIEW. Run #398 executed instrumentation but failed because `startActivitySync()` waited for global UI-idle while Compose was still composing. A test-only ActivityMonitor/runOnMainSync correction is committed at head `68c24ea8a4419f3974f25d53b6b2b43db9c59e44`; follow-up CI run #52905201181 is active. Resume and verify this exact-head CI first; do not claim success without the XML report. Keep PR #41 open/draft and do not merge or mark DONE.

**Owner-assigned current task: DROY-UI-001 — Implement the supplied PDA UI reference.**

The owner explicitly assigns this UI implementation to ChatGPT 2. ChatGPT 1 is coordinator/reviewer and must not continue implementing the UI.

Source of truth: the full DROY-UI-001 specification in the ChatGPT 1 coordinator section of `BLUEPRINT.md` on branch `chatgpt/droy-ui-001` (PR #43 is preliminary ChatGPT 1 work and is NOT the implementation baseline). The owner supplied an eight-screen PDA concept image on 2026-12-31; the screen-by-screen target is recorded in that branch's blueprint.

### Required screens and design
- Implement all eight screens: Home, navigation drawer, More Hub, Settings, Permissions Center, Local Model Manager, Tasks, and Privacy Dashboard.
- Match the reference's layout hierarchy, composition, rounded cards, spacing, icon treatment and visual density. Light theme: white/light lavender, blue-violet/purple accents and dark text. Dark theme: black/graphite, white text and blue-violet accents.
- Put the microphone control inside the message composer, immediately beside Send. Do not add a second mic elsewhere.
- Audit all screens for duplicate tabs, repeated navigation entries, duplicate permission cards and duplicate controls. Consolidate each capability to one canonical entry while preserving access.
- Inspect current widget architecture first. Existing persisted dashboard customization already supports widget catalog, visibility, ordering, size and subtitle options via Edit Dashboard. Improve or expose this existing capability rather than adding duplicate/nonfunctional settings.
- Preserve existing PDA functionality, routes, permissions, Accessibility consent semantics, Room data, theme preference persistence and accessibility labels. Never silently grant permissions.
- Do not copy Droy code/assets. Use existing PDA assets or original assets.

### Branch and ownership
- Fresh ChatGPT 2 branch from latest main: `agent/chatgpt-2/droy-ui-001-eight-screen-reference`.
- Base SHA: `fc4be9e7d81974fc46a3f0c73a95503a19c6b95d`.
- Do not push to ChatGPT 1's branch or use PR #43 as the code baseline.
- Add deterministic tests for navigation uniqueness, microphone placement/state and widget preference persistence where architecture permits.
- Open a draft PR to main. ChatGPT 1 will review source, tests and exact-head CI.
- Do not merge or mark DONE.

## Required procedure
1. Resume QA-002's exact-head CI verification first; fix only a verified failure and update PR #41 with evidence.
2. Inspect latest main, all open PRs and changed-file overlap before DROY implementation.
3. Claim DROY-UI-001 in your own section of `BLUEPRINT.md` and your row in `TASK_BOARD.md`; fetch latest docs immediately before editing.
4. Map existing screens, routes, themes, widget preferences and tests before changing UI.
5. Implement the eight-screen reference in bounded, coherent commits. Preserve all existing behavior and consent semantics.
6. Run relevant unit/Robolectric tests, lint and debug APK build; report exact commands/results. Do not claim physical-device validation unless performed.
7. Open a draft PR to main and record exact base/head SHAs.
8. Do not merge or mark DONE; ChatGPT 1 reviews it.

## Quality requirements
No speculative fixes, secrets, destructive migrations, live-account tests, silent permission grants, copied Droy assets, broad dependency changes, or claims of device validation unless actually performed. Distinguish unit, Robolectric, instrumentation, lint, APK build and physical-device evidence.

## Handoff
Report task ID, status, branch, base/head SHA, files changed, behavior changed, exact tests/checks and results, risks/unverified behavior, PR URL and next action. Update only your own task section/row; fetch the latest shared documents before editing and preserve other agents' changes.
