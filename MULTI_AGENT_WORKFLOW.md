# PDA Multi-Agent Collaboration Workflow

## 1. Goal

Allow multiple independently operated AI sessions to contribute to PDA in parallel without overwriting work, duplicating tasks, leaking secrets, or merging unreviewed changes.

This is a human-coordinated workflow. A repository document cannot automatically start ChatGPT, ChatGPT 2, Gemini, or another AI. The owner opens each session, gives it the repository URL and the relevant agent instructions, and reviews the resulting pull requests.

## 2. Shared source of truth

All agents must use:
- `PROJECT_BLUEPRINT.md` for product and architecture intent.
- `AGENTS.md` for mandatory repository rules.
- `TASK_BOARD.md` for task ownership and status.
- Source code, tests, Gradle configuration, and CI for actual implementation truth.
- GitHub pull requests for review and integration.

Never coordinate only through chat messages. Put task scope and handoff evidence in the task board/PR.

## 3. Agent roles

### ChatGPT — Project Lead and Integrator
- Maintain the high-level plan and task board.
- Inspect the repository and identify the highest-value unblocked work.
- Assign/claim one task at a time.
- Own architecture consistency, cross-module review, test strategy, and integration checks.
- Review other agents' diffs for overlap, security, privacy, lifecycle, migration, and test quality.
- Avoid editing files owned by another active task unless the owner has released the task or a coordinated handoff is recorded.
- Do not merge PRs without explicit owner approval.

### ChatGPT 2 — Independent Development Agent
- Read all repository instruction documents first.
- Choose only tasks marked `OPEN` or accept a task explicitly assigned by the owner.
- Claim the task in `TASK_BOARD.md`, including a unique branch and precise file/module scope.
- Independently inspect source and tests; do not assume the lead's diagnosis is correct.
- Implement one bounded improvement, add tests, and open a draft PR.
- Do not edit the same files as another active agent.
- Report exact validation and limitations. Do not make broad UI or architecture changes without a scoped task.

### Gemini — Voice and Google AI Integration Specialist
- Primary scope: voice capture, speech recognition/TTS, wake service, wake-word detection, audio focus, lifecycle, and voice integration tests/docs.
- For non-voice work, take a task only when explicitly assigned and no scope collision exists.
- Verify actual offline wake-word model/runtime availability. A placeholder detector is not a working wake-word feature.
- Test cancellation, duplicate events, service restarts, screen-off behavior, microphone permission denial, audio-focus denial, and Android version constraints as applicable.
- Keep Google AI Studio provider work separate from Android voice lifecycle work unless the task requires both.

### Additional AI agents
- Take bounded tasks such as documentation accuracy, test gaps, accessibility audit, security review, performance profiling, or a specific isolated module.
- Do not independently refactor shared architecture or change build versions.
- Each agent needs a unique identity, task ID, branch, and handoff report.

## 4. Branch and ownership rules

Branch naming:
- `agent/chatgpt/<task-id>-short-name`
- `agent/chatgpt-2/<task-id>-short-name`
- `agent/gemini/<task-id>-short-name`
- `agent/other/<agent-id>/<task-id>-short-name`

Rules:
1. Every task has one primary owner.
2. One active task per agent by default; ask the owner before taking another.
3. One task per branch. Never have two agents push to the same branch.
4. Avoid overlapping files. If unavoidable, split the task into sequential handoffs.
5. Branch from the latest intended base and record the base SHA.
6. Do not force-push over another agent's work.
7. Do not commit directly to `main`.
8. Open a PR into `main`; keep it draft until implementation and checks are ready.
9. Do not merge without explicit owner approval.
10. Before starting, inspect open PRs and recent commits for collisions.

## 5. Task claiming protocol

Before editing:
1. Find an `OPEN` task in `TASK_BOARD.md`.
2. Check that no open PR or active task overlaps its files or behavior.
3. Change the task to `IN_PROGRESS`.
4. Record agent, branch, expected files/modules, and date.
5. Commit the claim before or with the first implementation change.
6. If the task is already claimed, do not edit its scope.

When work is complete, change status to `REVIEW` and add the PR URL and commit SHA. The project lead updates it to `DONE` only after reviewing the PR and confirming required checks. If blocked, set `BLOCKED` and record evidence.

## 6. Parallel work matrix

Safe parallel examples:
- Gemini: voice service lifecycle; ChatGPT 2: isolated Room query/test issue; ChatGPT: documentation or a separate local model manager defect.
- One agent: UI accessibility audit; another: independent unit tests in unrelated packages.
- One agent: docs; another: isolated bug fix, provided neither edits the same files.

Unsafe parallel examples:
- Two agents editing the same Kotlin class.
- Two agents changing Gradle/plugin versions.
- Two agents modifying Room entities/migrations concurrently.
- One agent refactoring AiRouter while another changes provider implementations without a contract.
- Two agents editing `TASK_BOARD.md` simultaneously without coordinating. Keep claims brief and sequential.

## 7. Gmail and account separation

A Gmail account is not a development agent and does not create additional coding capacity. Multiple Google accounts can be used to sign in to separate AI sessions only if the relevant service permits it, but each session still needs its own explicit repository access and task assignment.

Do not store Gmail passwords, OAuth tokens, API keys, session cookies, or account recovery information in this repository. Do not share credentials between agents. Do not assume that connecting multiple Gmail accounts gives GitHub write access. GitHub repository access is controlled separately by GitHub permissions.

Use the NEXTR GitHub identity already connected for this repository's authorized repository operations. Do not switch to another linked GitHub identity for writes unless the owner explicitly identifies that identity and it has the required repository permission.

## 8. Integration and review

The project lead reviews:
- task scope and changed files,
- API and architecture compatibility,
- concurrency/cancellation/resource lifecycle,
- privacy and permission enforcement,
- database migration safety,
- error and offline behavior,
- regression tests,
- CI results for the exact PR head SHA,
- accidental secrets and generated artifacts.

If PRs conflict, the lead assigns one agent to resolve the conflict or performs a documented sequential handoff. Never solve a conflict by blindly overwriting another agent's changes.

## 9. Status reporting

Use this compact format:

```text
Agent:
Task ID:
Status: OPEN / IN_PROGRESS / REVIEW / BLOCKED / DONE
Branch:
Base SHA:
Head SHA:
Files changed:
Behavior changed:
Tests run:
Results:
Unverified / risks:
PR:
Next action:
```

## 10. Owner control

The repository owner decides priorities, approves sensitive scope changes, and authorizes merges. Agents may recommend a next task, but must not merge, publish, revoke credentials, or perform irreversible actions without explicit authorization.
