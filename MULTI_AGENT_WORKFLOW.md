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
- Completed LLM-LOCAL-001 and SEC-001; now owns DRIVE-001 — review Drive cache integrity and existing PR #21, implementing only verified gaps on a separate branch.
- Independently investigates and fixes real issues within its task scope.
- Coordinates priorities, checks task collisions, reviews ChatGPT 2 and Gemini PRs, and verifies exact-SHA CI.
- Maintains the master blueprint and task board.
- Does not merge without explicit owner authorization.

### ChatGPT 2 — Independent Developer / QA
- Completed QA-001 and DOC-002; now owns QA-002 — evaluate and, if reliable, implement a separate emulator-backed instrumentation CI job.
- Independently inspects code and tests, claims its task, implements only non-overlapping scoped work, adds tests, and opens a PR.
- Does not edit ChatGPT 1's Local LLM files or Gemini's voice files.

### Gemini — Voice Specialist
- Owns VOICE-001 — the current active voice/wake/device lifecycle task.
- Audits and hardens voice capture, speech recognition/TTS, wake detection, audio focus, service lifecycle, and voice tests.
- Must verify actual wake-word model/runtime availability; a placeholder is not a working offline detector.
- Does not edit Local LLM manager files or ChatGPT 2's active QA/lint scope.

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


## 8. Short continuation command

The owner may use only this instruction: “Finish your PDA work. If any work remains, continue it; otherwise read the latest blueprint and do the next task assigned to you.”

Treat this as an execution command, not a request for a progress-only message. On every such instruction, fetch the latest repository state and reread `BLUEPRINT.md`, `TASK_BOARD.md`, `AGENT_SHARED_LOG.md`, and your role-specific prompt. Resume your own unfinished task or unresolved PR/CI feedback first. Only after it is handed off should you take the next task assigned to your agent. Never take another agent's scope, invent a task, or wait for the owner to restate details. Append discoveries and handoffs to `AGENT_SHARED_LOG.md`, and update the shared progress files with actual changes, exact commit SHAs, test results, PR links, blockers, and remaining work. If no next task is assigned, tell ChatGPT 1 so the coordinator can assign one.

**Refresh limitation:** a repository update does not notify or refresh an already-open AI session. The next time the owner gives the short command, the agent must fetch the latest files before acting. The owner starts each session; the repository cannot autonomously wake an agent.
