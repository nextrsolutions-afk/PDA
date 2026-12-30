# PDA Shared Agent Knowledge Log

**Purpose:** One durable Markdown memory shared by ChatGPT 1, ChatGPT 2, and Gemini. Put important discoveries, decisions, verified facts, blockers, test evidence, and handoffs here so the next agent can continue without asking the owner to repeat technical context.

**This is a human-started collaboration:** agents do not receive live notifications. Every time an agent resumes work, it must fetch the latest version of this file from GitHub before acting.

## Mandatory read/write protocol

1. At the start of every work session and every continuation command, fetch the latest `BLUEPRINT.md`, `TASK_BOARD.md`, this file, and your own role prompt. Do not rely on cached copies.
2. Before editing code, search this log for the task ID, relevant files, previous findings, failed attempts, and unresolved decisions.
3. When you discover something important, record it here in the same session. Do not keep important findings only in chat.
4. Record facts with evidence: file path + symbol/line where possible, commit SHA, PR URL, CI run/job, exact command, and actual result. Mark assumptions clearly as **unverified**.
5. Before writing, fetch the latest log again. Add a new dated entry at the end; never replace or rewrite another agent's entry. If the update conflicts, preserve both entries and ask ChatGPT 1 to reconcile.
6. Do not record secrets, API keys, access tokens, passwords, personal data, or private user information.
7. Do not record unsupported claims such as “works perfectly.” State what was inspected and what was actually tested.
8. ChatGPT 1 is the integrator and may add corrections or a clearly labelled resolution entry. No agent may silently delete another agent's evidence.
9. This log is shared context, not implementation proof. Source code, tests, PR diffs, and exact-head CI remain authoritative.
10. Keep entries concise but sufficiently detailed for another agent to resume immediately.

## Required entry format

Append a new entry using this structure:

### YYYY-MM-DD — Agent — TASK-ID — short subject
- **Status:** DISCOVERY / IN_PROGRESS / REVIEW / BLOCKED / VERIFIED / SUPERSEDED
- **Branch / base SHA / head SHA:**
- **Finding or decision:**
- **Evidence:** paths, symbols, PRs, CI run/job, commands and results.
- **What was attempted:** include failed approaches and why they failed.
- **Remaining work / risks:**
- **Next action and owner:**

## Current verified project context

### Coordination
- Exactly three agents: ChatGPT 1 (coordinator/integrator), ChatGPT 2 (independent developer/QA), and Gemini (voice specialist).
- The repository is the shared source of truth, but an already-open AI session does not automatically receive repository changes. The owner starts sessions; agents must fetch current docs on resume.
- No agent commits directly to `main`; use separate branches and PRs. No PR is merged without explicit owner authorization.
- Each agent owns only its assigned task. ChatGPT 1 reviews all PRs and alone marks tasks DONE after evidence review.

### Completed integrations
- PR #22 — Local LLM lifecycle reliability; merged as `78d394e7a4bbdee2f25c0c210a7dcd678c61771b`; exact-head CI passed per project ledger.
- PR #23 — Three-agent workflow docs; merged as `5509061fb3f6e68f0e946e722d9c8dbe2bf365c8`.
- PR #25 — Privacy/audit redaction; merged as `13d73f87c1d95cba6d4ed322d88f1cb0d05c863f`; exact-head CI passed per project ledger.
- PR #26 — README accuracy; merged as `97aac0fe7e3d5c8cca02c93a459b62a12d9ec8ff`; exact-head CI passed per project ledger.
- PR #28 — QA-001 audit integration; merged.

### Active work snapshot — 2026-12-30
- **DRIVE-001 / ChatGPT 1:** PR #30 is closed/superseded. PR #33 (`fix/drive-cache-suspend-lock`) is open against main, head `a249d97b50dedbc7ae981f91a3225f6b1a9479e4`, mergeable true at last inspection. It carries same-file cache serialization plus compile corrections. No pull_request workflow run was found for that exact head at last check; do not claim CI passed. Review source and trigger/obtain exact-head CI before merge consideration.
- **QA-002 / ChatGPT 2:** PR #31 is open/draft against main, head `bc34d7168c9ce08e8b1a9adb63eb379ceaa7cc4d`, mergeable false at last inspection. Run `52770677656` was still in progress; build and unit/Robolectric/lint jobs had previously passed, emulator job was not yet complete. Recheck latest state. If conflict remains, transplant only the instrumentation test and workflow changes onto a fresh main-based branch.
- **VOICE-001 / Gemini:** assignment is active; implementation progress is not verified in the repository snapshot. Expanded six-phase assignment exists in PR #32 but PR #32 is open and mergeable false due conflicts. Preserve its substantive Gemini scope by applying it cleanly to current main; do not claim Gemini has implemented voice fixes unless a branch/PR or evidence confirms it.
- **PR #32:** documentation-only expansion of Gemini VOICE-001; open, not merged, mergeable false. Supersede through a clean docs PR after preserving its six-phase requirements.

## Append-only activity

### 2026-12-30 — ChatGPT 1 — COORDINATION — shared knowledge protocol created
- **Status:** IN_PROGRESS
- **Branch / base SHA / head SHA:** `docs/shared-agent-memory-protocol` / branched from `main` / pending first commit.
- **Finding or decision:** Existing BLUEPRINT and TASK_BOARD are not sufficient as a cross-agent technical notebook: important current PR states can become stale, and there is no single append-only place for discoveries, failed approaches, and handoffs. This file is the shared knowledge log; all three agents must read and append to it.
- **Evidence:** Current main BLUEPRINT and TASK_BOARD were fetched on 2026-12-30. PR #30 is closed; PR #33 is the active Drive follow-up; PR #31 and #32 remain unresolved as described above.
- **What was attempted:** Previous task evidence was distributed across PR descriptions, BLUEPRINT, TASK_BOARD, and separate chat sessions.
- **Remaining work / risks:** Integrate the protocol into all role instructions and master docs. Existing agent sessions will still need one initial refresh from GitHub.
- **Next action and owner:** ChatGPT 1 updates the master workflow and ChatGPT 1 role prompt; ChatGPT 2 and Gemini append their findings here after fetching the latest version.
