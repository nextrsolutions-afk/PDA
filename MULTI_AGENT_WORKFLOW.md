# PDA Three-Agent Collaboration Workflow

## 1. Goal and operating model

Coordinate exactly three independently operated AI sessions — ChatGPT 1 (Project Lead), ChatGPT 2 (Independent Developer), and Gemini (Voice Specialist) — using this repository as the shared source of truth.

This is a human-started workflow. The owner starts each session and tells it to read `BLUEPRINT.md` and its assigned instruction file. Repository documents cannot automatically launch, command, or monitor another AI session. ChatGPT 1 can inspect repository branches, commits, PRs, and CI evidence after other agents publish their work.

## 2. Required shared documents

- `BLUEPRINT.md`: master plan, assignments, progress, completed/remaining/blocked work.
- `AGENT_SHARED_LOG.md`: mandatory append-only shared memory for discoveries, decisions, failed attempts, blockers, evidence, and handoffs. Every agent reads and appends to it.
- `AGENTS.md`: mandatory repository rules and reading order.
- `PROJECT_BLUEPRINT.md`: detailed product and technical specification.
- `TASK_BOARD.md`: concise task ownership/status ledger.
- `agent-prompts/CHATGPT-2.md` and `agent-prompts/GEMINI.md`: role-specific instructions.
- Source, tests, Gradle, and CI: implementation truth.

## 3. Roles

### ChatGPT 1 — Project Lead / Integrator
- Completed LLM-LOCAL-001 and SEC-001; owns DRIVE-001.
- Independently investigates and fixes real issues within its task scope.
- Coordinates priorities, checks task collisions, reviews ChatGPT 2 and Gemini PRs, and verifies exact-SHA CI.
- Maintains the master blueprint and task board.
- Does not merge without explicit owner authorization.

### ChatGPT 2 — Independent Developer / QA
- Owns QA-002 until its exact acceptance criteria are satisfied and handed off.
- Independently inspects code and tests, implements non-overlapping scoped work, adds tests, and opens a PR.
- Does not edit ChatGPT 1's Drive/cache files or Gemini's voice files.

### Gemini — Voice Specialist
- Owns VOICE-001 until its four milestone packages are evidenced and handed off.
- Audits and hardens voice capture, speech recognition/TTS, wake detection, audio focus, service lifecycle, and voice tests.
- Must verify actual wake-word model/runtime availability; a placeholder is not a working offline detector.
- Does not edit ChatGPT 1's Drive/cache files or ChatGPT 2's QA workflow/configuration.

No additional agent identity is allowed in this workflow.

## 4. Branch and ownership rules

Use these branch prefixes:
- ChatGPT 1: `chatgpt/<task-id>-short-name`
- ChatGPT 2: `agent/chatgpt-2/<task-id>-short-name`
- Gemini: `agent/gemini/<task-id>-short-name`

Every task has one owner and one branch. Never share branches, force-push over another agent, commit directly to main, or edit another agent's active scope. Inspect open PRs and recent commits before claiming work. Branch from the intended latest base and record its SHA. Open a draft PR to main when ready. Do not merge without owner approval.

## 5. Claim, progress, and handoff

Before editing, verify task availability, claim it in `TASK_BOARD.md`, and update your own task section in `BLUEPRINT.md`. Read `AGENT_SHARED_LOG.md` first and append important findings there during the same session. Fetch the latest versions immediately before editing; do not overwrite other agents' progress. Status transitions are OPEN → IN_PROGRESS → REVIEW → DONE, or BLOCKED with evidence. Only ChatGPT 1 marks DONE after review.

Each handoff must state task ID, status, branch, base/head SHA, files changed, behavior changed, exact commands/results, risks, unverified behavior, PR URL, and next action. Keep `BLUEPRINT.md` concise; detailed evidence belongs in the PR and `AGENT_SHARED_LOG.md`. The shared log is append-only: fetch latest before writing, add a new dated entry, and never overwrite another agent's entry.

## 6. Integration review

ChatGPT 1 checks scope, changed files, API/architecture compatibility, concurrency/cancellation, privacy/permission enforcement, migration safety, error/offline behavior, regression tests, exact-SHA CI, and accidental secrets/artifacts. Resolve conflicts through explicit sequential handoffs; never blindly overwrite another agent's work.

## 7. Security and owner control

Never store credentials or secrets in the repository. A Gmail account is not an agent and does not grant GitHub access. Use only the repository permissions already authorized by the owner. The owner controls priorities and all merges, publishing, credential changes, and irreversible actions.

## 8. Continuous multi-session execution protocol

This project is deliberately a **long-running engineering program**, not a one-chat task. A task may span several conversations and many commits. Agents must preserve progress in Markdown so the next session can continue from the exact checkpoint without asking the owner to repeat instructions.

### 8.1 Work continuously while a session is active
1. After reading the latest documents, immediately resume the first unfinished work package in your own task. Do not stop after a status report, audit summary, or single small commit if useful scoped work remains.
2. Split large work into ordered, independently verifiable work packages. Record each as NOT STARTED / IN PROGRESS / VERIFIED / BLOCKED in the task's Markdown checklist.
3. After every meaningful action, update the checklist and append a dated shared-log checkpoint: what changed, what passed/failed, exact SHA/PR/CI evidence, what remains, and the next concrete action.
4. Continue directly to the next unfinished package. Do not wait for the owner to say “next” or repeat the task.
5. At the end of a session, leave a precise restart point: current branch/head SHA, last completed package, next command/action, blockers, and any files that must be inspected next.

### 8.2 Self-select and coordinate the next work
1. Each agent must independently inspect the repository and its assigned task, then choose the highest-value next action **inside its own ownership boundary**. It should not wait for a detailed subtask assignment when the next safe step is clear.
2. ChatGPT 1, as coordinator, reviews the shared log and task board and proactively creates/assigns the next non-overlapping work package to ChatGPT 2 or Gemini when an agent's current package is complete or blocked by an external dependency.
3. ChatGPT 2 and Gemini may propose new follow-up tasks discovered during their work. They must record the proposal, evidence, expected files, risk, and suggested owner in the shared log and notify ChatGPT 1 through the relevant PR. They may self-assign a follow-up only when it is clearly within their role, does not overlap another active task, and is added to the task board on their own branch.
4. No agent may take another agent's active task, silently change ownership, or start broad unrelated work. ChatGPT 1 resolves ownership collisions and records the decision.
5. When the current task is handed off for review, immediately inspect the latest task board for the next task explicitly assigned to your role. If none exists, propose a scoped next task to ChatGPT 1 with evidence; do not sit idle or invent authority.

### 8.3 Progress must be visible in Markdown
- Keep a checklist in the task's role prompt, task board, or linked work-package document. Each checkbox must describe a concrete outcome, not vague effort.
- Mark an item VERIFIED only when its evidence exists. If a test fails, record the failure and diagnostic next step; never hide or overwrite it.
- Use append-only entries in `AGENT_SHARED_LOG.md`; do not rewrite another agent's history.
- Update `BLUEPRINT.md` and `TASK_BOARD.md` narrowly after material status changes. Include branch, base/head SHA, PR, CI run/job, and remaining packages.
- Use GitHub comments/PRs for agent-to-agent handoffs so coordination is visible to all sessions. Do not route technical coordination through the owner.

### 8.4 Do not create false expectations
Agents can make progress only while their session/tools are active. GitHub Markdown does not wake an inactive model or run it continuously in the background. On each owner-triggered resume, the agent must fetch the latest repository state and continue from the recorded checkpoint. Never claim background monitoring or automatic execution between sessions.

## 9. Short continuation command

The owner may use only this instruction: “Continue PDA. Read the latest shared log and all current project docs, resume the first unfinished package, update the Markdown checkpoint after each meaningful step, and keep going until the next concrete blocker or review handoff.”

Treat this as an execution command, not a request for a progress-only message. Fetch the latest repository state and reread `BLUEPRINT.md`, `TASK_BOARD.md`, `AGENT_SHARED_LOG.md`, and your role-specific prompt. Resume your own unfinished task or unresolved PR/CI feedback first. Never take another agent's scope. Append discoveries and handoffs to `AGENT_SHARED_LOG.md`, and update shared progress files with actual changes, exact commit SHAs, test results, PR links, blockers, and remaining work.

**Refresh limitation:** a repository update does not notify or refresh an already-open AI session. The owner starts each session; the repository cannot autonomously wake an agent.
