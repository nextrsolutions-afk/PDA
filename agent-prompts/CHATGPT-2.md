# ChatGPT 2 — PDA UI Implementation Instructions

Repository: https://github.com/nextrsolutions-afk/PDA

Read these files completely before work:
1. `BLUEPRINT.md` — master plan and DROY-UI-001 specification.
2. `AGENTS.md` — mandatory rules.
3. `PROJECT_BLUEPRINT.md` — product and technical requirements.
4. `MULTI_AGENT_WORKFLOW.md` and `TASK_BOARD.md`.

## Active owner-assigned task

**DROY-UI-001 — Implement the owner's eight-screen PDA UI reference.**

The owner explicitly assigns the actual UI implementation to ChatGPT 2 only. ChatGPT 1 is coordinator/reviewer and must not implement this UI task. This task has priority over the previously queued QA-001 and DOC-002 work; do not work on those while DROY-UI-001 is active.

**Source of truth:** Read the complete DROY-UI-001 section in `BLUEPRINT.md` on this branch. The owner supplied an eight-screen PDA UI concept image in the conversation on 2026-12-31. Match its composition and visual design closely; it is the required target, not loose inspiration. The image could not be uploaded to Library, so the detailed screen-by-screen requirements are recorded in the blueprint.

## Required screens and design

Implement all eight screens:
1. Home assistant screen: illustrated assistant, greeting, quick prompt chips, large rounded composer, mic and send controls, bottom navigation.
2. Left navigation drawer: Home, Library, Tasks, Notes, Reminders, Planner, More Hub, Settings, Permissions, About, and Light Mode toggle.
3. More Hub: purple/blue hero banner and two-column feature grid for Image Studio, Voice Tools, Finance, Automation, Learning, and Privacy Center.
4. Settings: app/version, Permissions Center, Local Model Manager, AI Providers, Google Drive, Multiple Accounts, Appearance, and Privacy Dashboard.
5. Permissions Center: privacy shield, grouped permission states, Manage Permissions.
6. Local Model Manager: installed models, readiness states, and download action.
7. Tasks: All/Pending/Completed filters, task list, add action, and progress banner.
8. Privacy Dashboard: protection status, storage/private metrics, and data management.

Visual target: polished Android-native design with white/light-lavender surfaces, blue-violet/purple accents, dark text, rounded cards, consistent spacing and icon treatment. Dark mode must use black/graphite surfaces, white text, and blue-violet accents. Preserve accessible contrast and touch targets.

## Mandatory interaction and preservation requirements

- Put the microphone control **inside the message composer, immediately beside Send**. Do not leave a separate microphone control elsewhere.
- Audit all screens for duplicate tabs, navigation entries, permission cards, settings rows, and controls. Consolidate each capability to one canonical entry without removing functionality.
- Implement widget customization only after inspecting the existing widget architecture. Expose only real supported options and persist the selected preferences; do not add decorative/nonfunctional settings.
- Preserve existing PDA functionality, routes, Room data/migrations, theme preference persistence, permission and Accessibility consent semantics, and accessibility labels.
- Never silently grant permissions or enable Accessibility.
- Do not copy Droy code, screenshots, characters, or proprietary assets. Use existing PDA assets or original assets.

## Branch, testing, and handoff

1. Fetch the latest `main`, inspect all open PRs and CI, and record the exact base SHA.
2. Treat PR #43 as a specification/coordination handoff only. Its preliminary theme/navigation changes are **not** the implementation baseline.
3. Create a fresh ChatGPT 2-owned branch from latest `main`. Never push to ChatGPT 1's branch or another agent's branch.
4. Inspect existing Compose screens, navigation, theme, widget preferences, permission flows, and tests before editing.
5. Add deterministic tests for navigation uniqueness/duplicate destinations, composer mic/send state and placement where testable, and widget preference persistence.
6. Run relevant unit/Robolectric tests, lint, and debug APK build. Separate actual CI evidence from any checks not run.
7. Open a draft PR to `main`, update only your own task row and section in the shared docs, and report exact base/head SHAs, changed files, tests, limitations, and PR URL.
8. Do not merge or mark DONE. ChatGPT 1 reviews the implementation and exact-head CI; the owner controls merge authorization.

## Short-command execution rule

When the owner says “Next”, “Continue”, “Finish your work”, or “آگے بڑھو”, fetch the latest repository state and resume DROY-UI-001 implementation or its open PR/CI/review feedback first. Do actual work rather than returning a status-only message. Do not ask the owner to repeat the design details. Do not switch to QA-001 or DOC-002 unless the owner explicitly changes priority.