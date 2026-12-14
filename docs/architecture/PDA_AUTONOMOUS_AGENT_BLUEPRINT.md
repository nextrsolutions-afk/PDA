# PDA Autonomous Agent — Advanced Blueprint

Version: 1.0  
Prepared: 2026-12-11  
Repository: nextrsolutions-afk/PDA  
Target branch: migration/gemini-ai-studio-only  
Application ID: com.nextr.pda  
Target validation device: Samsung Galaxy A25, Android 16, 8 GB physical RAM  
Status: Architecture specification only. This document does not claim the complete workflow is already implemented or device-verified.

---

## 1. Product goal

PDA must support a user-delegated, persistent project agent. The user explains a project once, reviews the agent's understanding and capability assessment, approves execution, and may then leave the phone. PDA continues through bounded steps, records durable checkpoints, uses the best permitted tools, recovers from recoverable errors, and reports completion or a genuine blocker.

This is not merely a timer, repeating macro, or single API request. The intended lifecycle is:

**Understand → Confirm scope → Plan → Execute → Observe → Evaluate → Continue / Recover → Verify → Deliver**

The user can pause, resume, stop, cancel, change priorities, or require approval at any time.

## 2. Core operating principles

1. Local-first orchestration: the installed Local LLM is the default planner, coordinator, task decomposer, and evaluator when enabled and capable.
2. Hybrid tools: PDA may use configured cloud AI providers, browser/search tools, Android UI automation, and existing app integrations when the task and user policy permit.
3. No provider assumption: ChatGPT, Gemini, Perplexity, DeepSeek, or any other provider is usable only when its app/session/API is actually available and configured.
4. User-defined preferences win: provider preferences, task-specific instructions, browser choice, approved websites, time limits, API budgets, and network limits are saved per user/project.
5. No hidden spending: never invoke a paid API, upgrade, subscription, or billable search without explicit budget and permission. Free-tier availability and limits can change.
6. Persistent progress: every meaningful action, observation, decision, error, and checkpoint is stored locally before the next step.
7. Bounded autonomy: a task runs until completion, its time/resource budget expires, a safety gate requires approval, or a genuine blocker prevents progress. It must not run an infinite loop.
8. Honest capability reporting: distinguish implemented, permission-enabled, provider-configured, runtime-available, and physically device-tested capabilities.
9. No silent destructive action: no deleting user data, publishing, sending messages, making purchases, changing accounts, or other consequential actions without the relevant approval.
10. No security bypass: do not bypass CAPTCHA, MFA, access controls, paywalls, account protections, or human verification. Pause and request the user when needed.

## 3. User journey

### Stage A — Project intake and understanding

The user describes the desired outcome in natural language, including examples, constraints, and preferences. Local AI creates a structured project brief containing:
- Goal and definition of done.
- Required deliverables and expected formats.
- User-provided requirements and non-negotiable constraints.
- Optional improvements the agent may propose.
- Tools/providers likely to be needed.
- Estimated complexity, risks, dependencies, and likely blockers.
- Proposed time limit, API budget, network policy, and storage budget.

The agent asks only essential clarification questions. It presents a concise understanding summary and capability assessment: what can be done, what cannot be guaranteed, which accounts/apps/permissions are missing, and which actions may incur cost.

Execution does not begin until the user approves the brief and execution policy.

### Stage B — Plan and task graph

Create a dependency-aware task graph rather than a flat checklist. Each task has:
- Stable task ID and parent project ID.
- Description, inputs, expected output, and acceptance criteria.
- Dependencies and priority.
- Preferred provider/tool and permitted fallback list.
- Retry count and error classification.
- Time/resource budget.
- Required approval level.
- State, timestamps, output references, and checkpoint data.

Tasks must be small enough to verify independently. Long research and development tasks are divided into bounded research, implementation, review, and delivery cycles.

### Stage C — Autonomous execution

The project runner repeatedly:
1. Loads the next eligible task.
2. Checks user policy, permissions, network, provider availability, time budget, and safety gates.
3. Chooses a permitted tool/provider.
4. Executes one bounded action.
5. Captures the result and evidence.
6. Evaluates the result against acceptance criteria.
7. Saves a checkpoint and audit event.
8. Marks the task complete, retries, chooses a fallback, or requests user input.
9. Selects the next eligible task and continues.

The agent must not mark a task complete solely because a provider returned a confident-sounding answer. It verifies deliverables and, where possible, runs tests or cross-checks sources.

### Stage D — Completion

The project is complete only when all required tasks satisfy their acceptance criteria and required artifacts are saved. Produce:
- Final result and artifact locations.
- Completed task list.
- Verification/test results.
- Sources and research notes where applicable.
- Known limitations and unresolved items.
- Actual provider usage and any costs incurred.
- A resumable project record.

## 4. Hybrid intelligence and provider orchestration

### 4.1 Local AI responsibilities

The Local LLM is the default coordinator for:
- Understanding the user brief.
- Decomposing work and choosing next steps.
- Selecting tools based on saved preferences.
- Summarizing screen observations and provider responses.
- Maintaining task context and project memory.
- Evaluating progress and deciding whether to retry, fallback, or ask the user.

The model must be unloaded or switched safely according to the existing Local LLM manager's one-active-engine and live-RAM policies. Do not assume a small model can reliably perform every complex reasoning task.

### 4.2 Provider and tool categories

Treat these as distinct integration types:
- On-device model: LiteRT-LM Local LLM.
- Cloud AI API: configured API endpoints, such as Gemini REST or other explicitly configured providers.
- Native app UI: ChatGPT, Gemini, Perplexity, DeepSeek, or other apps controlled through Android Accessibility when permitted.
- Browser UI: the user's selected browser and explicitly supplied URLs/profiles.
- Search tools: web search APIs/connectors that are configured and permitted.
- App connectors: existing Google Workspace, GitHub, Telegram, webhooks, and future integrations.

A provider's mobile app subscription does not automatically grant API access. An app UI session and an API key are separate capabilities and must be represented separately in the capability registry.

### 4.3 User-configurable provider preferences

Support global defaults and per-task overrides. Example research preference supplied by the user:
1. Prefer Perplexity for research/deep research when its app/session or supported integration is available and enabled.
2. If the relevant free quota is exhausted or the provider is unavailable, try the next explicitly permitted provider.
3. DeepSeek may be used if its local model is installed and compatible; if not installed, follow the user's model-download policy.
4. If DeepSeek is not available, try configured Gemini.
5. If Gemini fails, try ChatGPT through the permitted app UI or configured integration.
6. If none are available, use browser/search tools directly where permitted, or pause with a clear blocker.

This is an example preference chain, not a hard-coded universal order. The user can reorder providers, disable any provider, set per-provider limits, or require confirmation before fallback.

Fallback rules:
- Classify failure first: quota exhausted, authentication required, network error, provider outage, unsupported task, timeout, or policy refusal.
- Retry transient errors only within a small configurable retry budget.
- Do not retry authentication, CAPTCHA, MFA, account restriction, or policy refusal as if they were transient network errors.
- After one or two failed attempts (configurable), move to the next permitted fallback.
- Never bypass usage limits by creating accounts, rotating identities, or evading rate limits.
- Never auto-download a model unless the user has pre-approved model downloads, source, maximum size, network type, free-storage reserve, and total model-storage cap.
- Do not silently send private project data to a cloud provider. Apply privacy mode, data minimization, and explicit provider consent.

### 4.4 Cost and quota controls

Each provider has:
- Enabled/disabled state.
- Free-only or paid-allowed mode.
- Per-task and daily spending cap (default: zero paid spend).
- Optional request/token cap where supported.
- Fallback permission.
- Data-sharing permission.
- Last known quota/error state.

If a provider does not expose reliable quota or cost information, label it unknown and do not claim it is free. Stop before paid use unless the user explicitly approved the relevant budget.

## 5. ChatGPT, Gemini, Perplexity and other app UI automation

### 5.1 Persistent conversation workflow

When the user specifically asks PDA to use the ChatGPT app or website:
1. Open the exact user-selected ChatGPT app/browser entry point.
2. Reuse the selected conversation or create one conversation for the project, according to the user's instruction.
3. Send compact, structured project context and one actionable task at a time.
4. Wait for the UI to settle; inspect the visible/accessibility tree.
5. Read the response and identify completion, questions, errors, tool requests, or refusal.
6. Save the response and evidence to the local project record.
7. If more work is required, formulate and send the next instruction in the same conversation.
8. Repeat until acceptance criteria are met or a blocker requires the user.

Keep the project conversation label, app/package, browser choice, and user-approved URL/session reference in project metadata where technically available. Do not store passwords, session cookies, or authentication tokens in project notes.

### 5.2 UI automation implementation

Reuse and extend the existing PdaAccessibilityService; do not create a competing accessibility service. Build a dedicated UI automation adapter that:
- Launches an explicitly selected app or URL.
- Waits for window/content changes with bounded timeouts.
- Reads visible text and semantic accessibility nodes.
- Locates controls using accessibility node properties, not guessed coordinates as the primary method.
- Performs click, focus, text-entry, scroll, Back, and navigation actions only within the approved task.
- Verifies each action's postcondition before proceeding.
- Handles UI variants and stale nodes by re-observing the screen.
- Captures minimal diagnostic evidence, respecting privacy settings.
- Stops after the configured retry budget and records a recoverable blocker.

Do not assume all app content is exposed to Accessibility. Some Compose/custom-rendered, WebView, image-only, secure, or protected content may be unavailable. OCR/screen capture can be an optional user-consented fallback, not a guaranteed replacement.

### 5.3 Login and browser profile

The user may manually sign in beforehand and supply the exact URL and browser to use. PDA should:
- Use the selected installed browser and its existing user-managed session.
- Navigate only to the user-provided or task-approved domain/URL.
- Detect login/session expiry and pause for the user.
- Never extract or export passwords, cookies, or session secrets.
- Never bypass CAPTCHA, MFA, device confirmation, or account-security prompts.
- Resume after the user completes sign-in and explicitly returns control.

### 5.4 Human verification and failure policy

For ordinary UI action failures, re-observe and retry at most one or two times (configurable). If the same failure persists:
- Capture the error category and safe diagnostic context.
- Try a permitted alternate provider or alternate approved route if appropriate.
- Otherwise pause and ask the user.

For CAPTCHA, MFA, login approval, payment confirmation, account recovery, or other human-only security prompts, do not repeatedly retry. Pause immediately.

## 6. Android background execution and display management

### 6.1 Separate execution from screen visibility

A Local LLM inference, network request, or database operation may run without the screen being on. Operating another app's UI requires an interactive, unlocked, visible device session and an enabled Accessibility service. Screen timeout does not remove the lock-screen boundary.

### 6.2 Screen timeout policy

The user wants PDA to estimate task duration and keep the display awake long enough for UI-driven work, then restore the previous setting. Implement this only as a best-effort policy:
- Read and remember the previous Settings.System.SCREEN_OFF_TIMEOUT value.
- Explain that changing this setting normally requires the special Android WRITE_SETTINGS permission granted by the user in system settings; Accessibility permission alone is not sufficient.
- Check whether the device/OEM accepts the requested timeout value. Do not promise a 30-minute option; supported values vary and Samsung's settings UI may cap the selectable duration.
- Prefer a visible foreground task screen/window keep-awake mechanism while PDA itself is foregrounded.
- When another app is foregrounded, use the system timeout setting only if the user granted permission and the device accepts it.
- Never silently change the user's timeout without opt-in.
- Restore the exact previous value on task completion, cancellation, error, and next app startup after crash recovery.
- If restoration fails, show a persistent warning and provide a one-tap route to display settings.
- Do not repeatedly toggle the timeout to fight Android policy.

### 6.3 Foreground and background task execution

Use the existing WorkManager/AlarmManager foundation, extending it with a durable task runner:
- WorkManager for deferrable, constraint-aware and resumable work.
- A user-visible foreground service only for work that meets Android foreground-service requirements and has a valid ongoing notification.
- Room as the source of truth for task state and checkpoints.
- Boot/package-replaced recovery to reconcile interrupted tasks and reschedule eligible work.
- Network, charging, battery, thermal, and storage constraints.
- Explicit pause/resume/cancel controls and notification actions.
- Bounded execution slices; save checkpoint before yielding or stopping.
- Use partial wake locks only where justified, time-bounded, and released in finally; a partial wake lock keeps CPU running but does not unlock the screen or grant UI control.
- Handle Android 16 and future OS foreground-service quotas/types and background-start restrictions. Do not promise unlimited runtime or guaranteed execution after force-stop, reboot before unlock, OEM battery killing, or OS quota exhaustion.

### 6.4 Locked-screen behavior

If the phone locks, the agent may continue eligible local/network/background work, but must pause UI automation that requires an unlocked interactive screen. Do not try to defeat the lock screen. Queue the UI step and notify the user to unlock the phone when necessary.

## 7. Long-running project task engine

### 7.1 Task states

Recommended states:
- DRAFT
- AWAITING_USER_CONFIRMATION
- READY
- RUNNING
- WAITING_FOR_NETWORK
- WAITING_FOR_PROVIDER
- WAITING_FOR_USER
- PAUSED
- RETRY_PENDING
- VERIFYING
- COMPLETED
- FAILED
- CANCELLED
- EXPIRED

Transitions must be explicit and validated. Persist state before notifying the UI.

### 7.2 Execution loop

Pseudo-flow:

    while project is active:
        recover and validate project checkpoint
        if cancelled or user-paused: stop safely
        if time/resource budget exhausted: finalize partial report
        select next dependency-ready task
        validate permissions, privacy, provider, network and approval policy
        if human approval required: persist WAITING_FOR_USER and notify
        choose provider/tool from user preference and capability registry
        execute one bounded step
        capture output, source/evidence, duration and usage
        evaluate acceptance criteria
        persist checkpoint and audit record
        if success: mark task complete
        else if recoverable and retry budget remains: schedule retry
        else if permitted fallback exists: switch route and continue
        else: pause with a clear blocker
    finalize only after required tasks are verified

### 7.3 Time and resource budgets

Per project, allow:
- Maximum wall-clock duration (for example 60 minutes, several hours, or user-defined).
- Maximum active execution time if different from elapsed time.
- API spend cap and provider-specific caps.
- Maximum number of provider calls and UI actions.
- Maximum retries per task.
- Network policy (Wi-Fi only / any network).
- Charging and battery threshold.
- Free storage reserve and model storage cap.

A one-hour request is a target budget, not a guarantee that Android or a provider will allow uninterrupted execution. When the time expires, save state and produce a partial report rather than silently continuing.

### 7.4 Repetitive vs autonomous work

Support both within one engine:
- Repetitive workflow: deterministic sequence, schedule, trigger, and bounded repetition count or end condition.
- Autonomous project workflow: model selects the next task based on project goal, observed results, dependencies, and acceptance criteria.

Do not represent autonomous thinking as an unbounded loop. Every iteration must have a measurable objective, stop condition, and checkpoint.

## 8. Persistence and data model

Use Room migrations; never destructively replace the existing database. Proposed entities (conceptual names to align with actual schema before implementation):
- AgentProjectEntity: project brief, owner instructions, status, time/cost/network policy, selected browser, provider preferences, created/updated timestamps.
- AgentTaskEntity: task graph node, dependency IDs, acceptance criteria, state, retry count, budget, tool/provider choice.
- AgentExecutionEntity: one execution attempt, start/end, outcome, provider, error category, usage metrics.
- AgentCheckpointEntity: resumable cursor, current task, compact state, references to outputs, schema version.
- AgentArtifactEntity: output type, local URI/path, checksum, source task, verification status.
- AgentProviderPolicyEntity: enabled providers, preference order, free/paid policy, caps, privacy consent.
- AgentApprovalEntity: requested action, risk level, decision, timestamp, expiry.
- AgentAuditEventEntity: append-only action/evidence summary, permission decision, retries, provider changes, and user intervention.
- AgentSessionEntity: app package, browser selection, conversation/session label and non-secret reference metadata.

Large content and attachments should be stored as files with metadata in Room; avoid storing huge web pages or model outputs directly in a single database row. Encrypt sensitive project data at rest where appropriate using the existing Keystore-backed security layer. Never persist raw passwords, cookies, API keys, or session tokens in project records.

## 9. Permissions, approvals, privacy and safety

Integrate with existing 4-tier permission levels, Master External Lockdown, privacy modes, AgentToolRegistry, and audit logs. Avoid duplicate permission centers.

Suggested action classes:
- Read-only / low risk: read visible public page content, search approved public sources, summarize local project files. May run automatically if the user enabled the relevant tool.
- Routine reversible actions: navigate, open an app, draft content, create a local checkpoint. May run under explicit project authorization.
- External side effects: send/publish/post, submit forms, share files, send email/message, change account settings, create cloud resources. Require appropriate explicit approval unless the user has separately configured narrowly scoped pre-approval.
- High impact / sensitive: purchases, financial transfers, deletion, account security changes, permissions escalation, access to sensitive data. Always pause for explicit confirmation; never auto-approve as part of a broad project instruction.

The agent must honor Dedicated Offline Mode, Local Private Mode, and Master External Lockdown at the router/tool boundary. No cloud provider or external connector may receive data when blocked. Redact secrets and minimize context sent to external providers.

## 10. Research workflow and source quality

For research tasks:
- Prefer the user's configured research provider (example: Perplexity) when available and permitted.
- Use Google Search/browser as an additional discovery route.
- Store source URL, title, retrieval time, relevant excerpt, and a short reason for relevance.
- Distinguish primary sources, official documentation, reputable reporting, and community discussion.
- Cross-check important claims using independent sources.
- Record disagreements and uncertainty rather than inventing certainty.
- Respect site terms, rate limits, login restrictions, and access controls.
- Do not claim deep research if only a few search results were inspected.

## 11. Model download and memory management

- Preserve the existing Local LLM manager and its one-active-engine design.
- Keep small models as the default on the Galaxy A25; select larger models only when installed and live RAM gates pass.
- Distinguish model file size from runtime peak RAM and from free RAM required before loading.
- Never auto-download a model without the user-approved download policy.
- Enforce a real total model storage quota and free-storage reserve before downloads.
- Serialize downloads, verify SHA-256, support safe resume, and never delete existing user models automatically to make room.
- Unload the active model before loading another and recheck live available RAM.
- Add thermal/battery-aware throttling and graceful fallback to a smaller model.
- Benchmark actual target-device behavior before claiming compatibility.

## 12. Observability and user controls

Provide one unified Project/Agent screen, not duplicate settings pages:
- Project goal, current phase, current task, progress and elapsed time.
- Current tool/provider and reason selected.
- Last action and next planned action.
- Time remaining, API budget/usage, network and battery state.
- Waiting reason and required user action.
- Pause, resume, stop, cancel, and approval controls.
- Expandable execution timeline and audit evidence.
- Final deliverables and verification status.

Send concise notifications for meaningful milestones, required approvals, provider fallback, blockers, and completion. Avoid notification spam.

## 13. Failure recovery

Recoverable examples: temporary network loss, provider timeout, app process death, worker interruption, stale UI node, transient server error, or device restart. Recovery procedure:
1. Load the last durable checkpoint.
2. Reconcile any RUNNING task whose process disappeared.
3. Determine whether the previous action may have succeeded before retrying (idempotency).
4. Re-observe external state before repeating a UI action.
5. Resume only when permissions, provider and budget remain valid.
6. Record recovery as a new execution attempt.

Non-recoverable or user-gated examples: revoked login, CAPTCHA, MFA, permission denied, provider policy refusal, exhausted approved budget, or user cancellation. Pause and explain the exact blocker.

## 14. Integration map to the current PDA repository

The current README describes existing building blocks: AiRouter, LocalLlmManager, WorkManager/AlarmManager automation, Room, PdaAccessibilityService, PdaNotificationListenerService, ExternalConnectorService, AgentToolRegistry, privacy modes, and audit logs. This is a proposed integration map, not a claim that these classes already implement the complete agent:

| Existing area | Planned responsibility |
| --- | --- |
| LocalLlmManager / LocalInferenceGateway | Local planning, summarization, evaluation, RAM-aware model switching |
| AiRouter | Explicit provider routing, policy enforcement, no silent fallback |
| ExternalConnectorService | Configured API/search integrations and provider capability checks |
| PdaAccessibilityService | Reusable screen observation and bounded UI actions |
| PdaNotificationListenerService | User-authorized notification event signals, not unrestricted inbox access |
| AgentToolRegistry | Tool schemas, risk classification, permission and approval decisions |
| Room database | Project/task/execution/checkpoint/artifact/policy persistence |
| WorkManager / AlarmManager | Durable scheduling, retries, constraints, boot recovery |
| Existing privacy/permission center | One authoritative place for consent, lockdown, and approval policies |
| Compose UI | Project intake, capability review, execution timeline, controls and final report |

Before coding, inspect exact source paths, constructors, database version, migration chain, service lifecycle, and existing tool approval behavior. Do not guess package paths or create duplicate managers/services.

## 15. Implementation phases

### Phase 0 — Repository audit and design validation
- Map current Room schema/migrations and automation architecture.
- Inspect existing accessibility actions, event lifecycle, notification permissions, and tool approvals.
- Inspect provider registry and existing API credential storage.
- Verify target SDK/Android 16 service restrictions and foreground-service declarations.
- Produce a gap report and tests plan.

### Phase 1 — Persistent project/task foundation
- Add non-destructive Room entities and migrations.
- Add task state machine, task graph, execution records and checkpoints.
- Add project intake and capability confirmation UI.
- Add deterministic unit tests for transitions, dependencies, cancellation and recovery.

### Phase 2 — Agent loop with local model
- Add bounded planner/executor/evaluator loop.
- Integrate local model through existing gateway.
- Add progress notifications, pause/resume/cancel, time and iteration budgets.
- Test process death, reboot reconciliation and model unavailable states.

### Phase 3 — Provider/tool orchestration
- Add capability registry separating native app UI from API access.
- Add user-configurable provider preferences and explicit fallback rules.
- Add per-provider cost/quota/data policies and usage ledger.
- Test quota exhaustion, auth failure, transient outage, policy refusal and no-paid-spend mode.

### Phase 4 — Android UI automation
- Extend existing accessibility service with semantic action adapter and postcondition verification.
- Add persistent ChatGPT project conversation workflow and browser selection.
- Add user-supplied URL and session-expiry handling.
- Add bounded retry and human-verification pause.
- Test screen changes, app switching, stale nodes, lock/unlock, and OEM behavior on A25.

### Phase 5 — Display/background lifecycle
- Add opt-in timeout management with WRITE_SETTINGS check and exact restoration.
- Add visible foreground execution notification and WorkManager recovery.
- Add battery/thermal/network constraints and locked-screen UI pause.
- Test display timeout, lock, process kill, force-stop, reboot and permission revocation.

### Phase 6 — Research, verification and delivery
- Add source capture, independent cross-checks and research report.
- Add artifact registry and completion criteria.
- Add end-to-end project scenarios and target-device validation.
- Update README, privacy disclosures, settings descriptions and release notes.

### Phase 7 — Hardening and release
- Run unit tests, Robolectric tests, Android Lint and CI APK build.
- Run manual Galaxy A25 tests with actual user-enabled permissions and configured providers.
- Verify battery drain, thermal behavior, memory, storage, network usage and recovery.
- Do not merge to main or publish a release without the user's approval.

## 16. Acceptance criteria

The feature is not complete until all applicable tests pass:
1. User can create a project, review the brief, and explicitly approve execution.
2. Project tasks and checkpoints survive process death and device restart where Android permits.
3. Local model can plan, choose a next task, evaluate a result, and stop on a defined condition.
4. A single project conversation can be reused for successive ChatGPT UI turns when the app exposes accessible controls.
5. UI automation verifies postconditions and does not blindly repeat non-idempotent actions.
6. Provider preference order is user-configurable; fallback is recorded and obeys quota/privacy policy.
7. Free-only mode cannot trigger a paid API call.
8. Missing provider/login/permission/CAPTCHA/MFA produces a clear wait state, not a retry loop.
9. User can pause, resume, stop and cancel; stop prevents new actions and safely checkpoints current work.
10. Screen timeout changes only after opt-in and permission check, and the previous setting is restored after completion/cancel/recovery.
11. Locking the phone pauses UI automation while eligible background tasks can continue.
12. Offline/private/lockdown modes block external network/provider use at the enforcement layer.
13. External side effects require the correct approval.
14. Completion requires acceptance checks and a final artifact/report.
15. Galaxy A25 manual validation is documented separately from CI results.

## 17. Known constraints and non-goals

- No guarantee of uninterrupted hour-long execution: Android, OEM battery management, foreground-service quotas, network, app lifecycle, and provider limits apply.
- Screen timeout is not an unlock mechanism. Accessibility does not bypass the lock screen.
- WRITE_SETTINGS is a special permission; Accessibility alone does not authorize changing system timeout.
- Android UI automation is inherently brittle when apps change layouts or hide content from accessibility.
- ChatGPT mobile app access and UI behavior may change; UI automation is not an official ChatGPT API contract.
- ChatGPT subscription access does not include free API usage.
- API and app free quotas can change and may be region/account dependent.
- Local AI quality and speed depend on model, RAM, thermal state and device load.
- This design does not enable self-training or modify model weights. Learning means saving project context, instructions, decisions and results for later use.
- No CAPTCHA/MFA bypass, stealth operation, credential extraction, unlimited background service, or automatic paid spending.

## 18. Decision log

- Primary controller: Local LLM when available; deterministic task engine remains authoritative for state, policy, budgets and recovery.
- Execution mode: Hybrid. Local model + permitted cloud APIs + Android UI automation + browser/search tools.
- Research preference example: Perplexity first when user-enabled; then user-configured fallbacks such as local DeepSeek, Gemini and ChatGPT; direct browser/search as another route. Actual order is user-configurable and capability-checked.
- ChatGPT use: Prefer one persistent project conversation when the user explicitly requests app UI use; API and app UI are separate integrations.
- Background behavior: Continue eligible background work; pause UI control when locked or when OS/user interaction is required.
- Screen timeout: Opt-in, permission-gated, best-effort adjustment and restoration; never assume 30 minutes is supported.
- Safety: No hidden costs, no security bypass, no unapproved consequential side effects.
- Release discipline: Work on the existing migration branch; do not merge into main without explicit user approval.

---

End of blueprint. This specification must be checked against exact repository source before implementation. Any mismatch between this document and current code must be recorded as a gap, not silently assumed to be implemented.


## 19. Project records and Dropbox synchronization

The canonical architecture source lives in this GitHub repository at docs/architecture/PDA_AUTONOMOUS_AGENT_BLUEPRINT.md on the migration/gemini-ai-studio-only branch. A readable Dropbox Paper copy is maintained alongside it. The two copies should be updated together whenever an architectural decision or implementation phase changes the design.

Dropbox project folder:
- /PDA-Autonomous-Agent/Blueprints — current and superseded blueprint versions, with version/date in each title.
- /PDA-Autonomous-Agent/Progress-Logs — dated progress entries describing completed work, current state, blockers, and next verified action.
- /PDA-Autonomous-Agent/Research-Notes — technical research, official documentation references, provider capability checks, and device findings.
- /PDA-Autonomous-Agent/Decisions — user-approved decisions, changed preferences, and rationale.
- /PDA-Autonomous-Agent/Build-Reports — CI run IDs/links, test outcomes, lint results, APK build details, and device test reports.
- /PDA-Autonomous-Agent/Artifacts — approved project deliverables and generated non-secret files.

Synchronization rules:
1. Update the progress log after each meaningful implementation batch, not after every trivial edit.
2. Record exact branch, commit SHA, file paths, test/CI run IDs, and whether the result is verified or still pending.
3. Update the blueprint and decision log when scope, provider preference, timeout policy, permissions, safety rules, or architecture changes.
4. Record failed attempts and unresolved blockers so work can resume without repeating investigation.
5. Keep credentials, API keys, OAuth tokens, passwords, cookies, private session data, and sensitive personal data out of GitHub documentation and Dropbox notes.
6. Do not overwrite or delete earlier progress records; use dated/versioned entries so project history remains auditable.
7. Before claiming a phase complete, verify the repository state and CI/device evidence, then write the verified result to Progress-Logs and Build-Reports.
8. If GitHub and Dropbox copies disagree, treat the latest reviewed GitHub commit as the technical source of truth, reconcile the Paper copy, and record the synchronization.

The Dropbox folder structure is for durable project documentation and deliverables. Runtime task state, checkpoints, credentials, and private conversation context remain in the PDA app's local database/secure storage unless the user explicitly enables an approved backup policy.


## 20. Single-project focus workspace

When a user opens a project, PDA should switch into a dedicated full-screen workspace for that project. The global project list, drawer gestures, bottom navigation, navigation rail, global search, profile menu, and unrelated app actions are hidden while the workspace is active. The visible shell keeps only a clear Back control and the project workspace title; the selected project's content occupies the available width and height.

Back returns to the project list without deleting, stopping, or resetting the project. It must not cancel an active background task. Re-entering the project restores its latest persisted state.

The workspace should consolidate:
- Project name, status, description, deadline, and progress.
- Project instructions, approved scope, and current context.
- Milestones and linked tasks.
- Autonomous agent current phase, current action, execution timeline, and checkpoint.
- Provider/tool currently in use, fallback reason, and quota/cost state.
- User approvals and blockers requiring intervention.
- Pause, resume, stop, and cancel controls for an actual running agent task.

The first UI implementation may display existing project records, milestones, and linked tasks. It must not imply that the autonomous task runner, provider orchestration, execution timeline, or pause/resume controls are already implemented. These appear only when backed by real persisted execution state.

The project workspace must use the full available app content width rather than the standard centered content constraint. Hardware/system Back and the visible Back button should navigate to the prior project list. Global navigation must not be accessible by drawer swipe while focus mode is active. The project itself remains active after leaving the workspace unless the user explicitly pauses or stops its execution.
