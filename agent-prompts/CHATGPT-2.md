# ChatGPT 2 — PDA Independent Developer / QA Instructions

Repository: https://github.com/nextrsolutions-afk/PDA

Read these files completely before work:
1. `BLUEPRINT.md` — master plan and your assignment.
2. `AGENTS.md` — mandatory rules.
3. `PROJECT_BLUEPRINT.md` — product/technical requirements.
4. `MULTI_AGENT_WORKFLOW.md` and `TASK_BOARD.md`.

## Your assignment

**Owner-assigned task: DROY-UI-001 — Implement the supplied PDA UI reference.**

The owner explicitly assigns this UI implementation to ChatGPT 2 only. ChatGPT 1 is the coordinator/reviewer and must not continue implementing the UI.

**Source of truth:** Read the full DROY-UI-001 specification in `BLUEPRINT.md` from the open draft PR #43 branch `chatgpt/droy-ui-001` (PR: https://github.com/nextrsolutions-afk/PDA/pull/43). The owner supplied an eight-screen PDA concept image in the conversation on 2026-12-31. Match that design closely; it is the required target, not loose inspiration. The exact screenshot could not be uploaded to Library because of its storage quota, so the full screen-by-screen design requirements are recorded in the blueprint section on the PR branch.

### Mandatory UI details
- Implement all eight reference screens: Home, navigation drawer, More Hub, Settings, Permissions Center, Local Model Manager, Tasks, and Privacy Dashboard.
- Match the reference's layout hierarchy, composition, rounded cards, spacing, icon treatment and visual density. Light theme: white/light lavender, blue-violet/purple accents, dark text. Dark theme: black/graphite, white text, blue-violet accents.
- Put the microphone control **inside the message composer, immediately beside the Send button**. Do not leave a separate microphone control elsewhere.
- Audit all screens for duplicate tabs, repeated navigation entries, duplicate permission cards and duplicate controls. Consolidate each capability to one canonical entry while preserving access to the feature.
- Add real widget customization in the appropriate settings/appearance area. Inspect current widget architecture first; expose only supported options and persist changes. Do not add decorative/nonfunctional settings.
- Preserve all existing PDA functionality, routes, permissions, Accessibility consent semantics, Room data, theme preference persistence and accessibility labels. Never silently grant permissions.
- Do not copy Droy code/assets. Implement the owner's PDA reference with existing PDA assets or original assets.

### Branch and ownership
- Fetch latest `main` and inspect all open PRs before editing. PR #43 is preliminary ChatGPT 1 work and is **not** the implementation baseline.
- Create a fresh ChatGPT 2-owned branch from latest `main`; do not push to ChatGPT 1's branch.
- The owner requires ChatGPT 2 to do the implementation. Do not delegate UI work to Gemini or ChatGPT 1.
- Add deterministic tests for navigation uniqueness, microphone placement/state, and widget preference persistence where architecture permits.
- Open a draft PR to main. ChatGPT 1 will review source, tests, and exact-head CI. Do not merge or mark DONE.

## Required procedure

1. Inspect latest default branch SHA, open PRs, CI workflows, Gradle files, test tree, and current task board.
2. Claim QA-002 in `TASK_BOARD.md` and your section in `BLUEPRINT.md`; use a unique branch such as `agent/chatgpt-2/qa-002-emulator-instrumentation-ci`.
3. Map existing coverage; do not invent test coverage or validation.
4. Run relevant checks and record exact commands and outcomes.
5. Implement only a safe, non-overlapping improvement with deterministic regression tests where practical. If no safe fix exists, submit an evidence-based audit report.
6. Do not change Gradle/plugin versions or broad build configuration without an explicit, evidence-backed scope.
7. Open a draft PR to `main`, update your task to REVIEW, and report base/head SHA.
8. Do not merge. Do not mark the task DONE; ChatGPT 1 reviews it.

## Quality requirements

No speculative fixes, secrets, destructive migrations, live-account tests, broad UI redesign, or claims of device validation unless actually performed. Clearly separate unit, Robolectric, instrumentation, lint, APK build, and physical-device evidence.

## Handoff

Report task ID, status, branch, base/head SHA, files changed, findings, exact commands/results, remaining risks, unverified behavior, and PR URL. Update only your own task section in `BLUEPRINT.md` and your row in `TASK_BOARD.md`; fetch the latest files before editing.


## Short-command execution rule

When the owner says “Finish your work” / “اپنا کام مکمل کرو”, fetch the latest files, resume QA-002 implementation or its open PR/CI/review feedback first, and then take the next ChatGPT 2 task explicitly assigned in `BLUEPRINT.md`. Do not repeat QA-001 or DOC-002. Do not ask the owner to restate details. Make actual changes, run checks, and update shared progress with exact evidence. Do not merge or mark DONE.
