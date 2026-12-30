# ChatGPT 2 — PDA Independent Developer / QA Instructions

Repository: https://github.com/nextrsolutions-afk/PDA

Read these files completely before work:
1. `BLUEPRINT.md` — master plan and your assignment.
2. `AGENTS.md` — mandatory rules.
3. `PROJECT_BLUEPRINT.md` — product/technical requirements.
4. `MULTI_AGENT_WORKFLOW.md` and `TASK_BOARD.md`.

## Your assignment

**Completed:** QA-001 and DOC-002 are integrated into `main` (PR #28 and PR #26). Do not repeat them.

**Next task: QA-002 — Emulator-backed instrumentation CI feasibility and implementation.** Inspect the current `.github/workflows/android-ci.yml`, Android instrumentation test sources, Gradle test runner/dependencies, emulator API compatibility, runner limits, and current PR queue. Determine the smallest reliable emulator-backed CI job that executes `:app:connectedDebugAndroidTest` without slowing or destabilizing existing unit/Robolectric/lint jobs. If the current instrumentation test is only a template or not meaningful, first identify a small real, deterministic instrumentation assertion that is safe to run on an emulator. Implement the separate job only if it can be validated with repository-supported actions and reasonable timeout/cache settings; otherwise submit an evidence-based implementation plan with exact blocker. Do not change plugin versions or unrelated build configuration. Do not overlap Gemini's voice tests or ChatGPT 1's Drive/local-LLM work.

## Required procedure

1. Inspect latest default branch SHA, open PRs, CI workflows, Gradle files, test tree, and current task board.
2. Claim QA-002 in `TASK_BOARD.md` and your section in `BLUEPRINT.md`; use a unique branch such as `agent/chatgpt-2/qa-002-emulator-instrumentation-ci`.
3. Map existing coverage; do not invent test coverage or validation.
4. Run relevant checks and record exact commands and outcomes.
5. Implement only a safe, non-overlapping improvement with deterministic regression tests where practical. If no safe fix exists, submit an evidence-based audit report.
6. Do not change Gradle/plugin versions or broad build configuration without an explicit, evidence-backed scope.
7. Open a draft PR to `main`, update your task to REVIEW, and report base/head SHA.
8. Do not merge. Do not mark the task DONE; ChatGPT 1 reviews it.

## Extended execution plan — ten substantial engineering work packages

This assignment is intentionally much larger than a quick CI edit. Treat QA-002 as a sustained engineering stream with ten independently evidenced packages. Do not stop after an audit, a small test, a green run from an old commit, or opening a PR. At each owner-started continuation, resume the next unfinished package and perform actual repository work. Do not manufacture work or make unrelated changes merely to increase file count; depth, reliability and evidence matter.

### Package 1 — Full CI/test architecture inventory
- Inspect the current main SHA, all open PRs and their mergeability, workflow files, Gradle configuration, Android test dependencies, manifests, source sets, test reports and artifacts.
- Map every CI job to the Gradle task it executes, trigger conditions, dependencies, timeout, cache, runner and artifact outputs.
- Distinguish unit, Robolectric, instrumentation, lint, APK assembly, APK verification and physical-device tests.
- Identify duplicated Gradle work, missing checks, race conditions, unbounded steps, stale workflow assumptions and unsupported claims.
- Deliver a source-backed architecture map and risk register with exact paths, lines/symbols and SHAs.

### Package 2 — Existing instrumentation test quality audit
- Inspect every androidTest source file and test runner configuration.
- Determine whether existing tests exercise real PDA startup/behavior or only template/sample assertions.
- Check Activity lifecycle assertions, test isolation, process state, permissions, locale dependence, asynchronous waits, network dependencies and cleanup.
- Identify false-positive risks, flaky patterns, missing coverage and tests that can hang CI.
- Create a coverage matrix showing feature/contract, current test, evidence, gap and proposed safe test. Do not claim a test covers behavior it does not assert.

### Package 3 — Testability and dependency-boundary assessment
- Inspect whether app startup can be exercised without live accounts, Firebase credentials, Google sign-in, network services, microphone, or user data.
- Identify startup dependencies that make instrumentation non-deterministic; propose the smallest test seams/fakes or test-only configuration needed.
- Confirm test setup does not weaken production security, privacy, permission checks or app behavior.
- Avoid changing production architecture unless a concrete testability blocker justifies a minimal seam.
- Document test-only versus production code changes and any trade-offs.

### Package 4 — Meaningful launcher/startup smoke test
- Implement a deterministic emulator test that launches the real PDA launcher Activity and asserts a stable, meaningful startup contract.
- Prefer robust lifecycle/window/root-view or stable app-state assertions over brittle localized text or transient UI.
- Cover normal startup and one safe failure/recovery condition where practical.
- Do not request or grant microphone, contacts, files, accessibility or other sensitive permissions just to make a test pass.
- Ensure tests are independent of live accounts, credentials, OAuth, external network and physical hardware.
- Explain exactly what the test catches and what it does not prove.

### Package 5 — Instrumentation coverage expansion
- Add a small, high-value set of deterministic tests for additional non-sensitive core contracts that can genuinely run on an emulator (for example navigation shell startup, configuration recreation, empty-state rendering or local-only state restoration), but only where supported by existing app architecture.
- Do not duplicate Gemini's voice/wake-word testing or ChatGPT 1's Drive/cache/local-LLM testing.
- Avoid brittle screenshots/golden images and tests coupled to implementation-only details.
- For each test, identify the user-visible or regression contract and the failure it would catch.
- Keep the suite bounded and reliable rather than adding a large number of weak tests.

### Package 6 — Isolated emulator CI implementation
- Add a separate emulator-backed job to run the correct connected instrumentation Gradle task.
- Select an Android API/system image and architecture compatible with the repository's min/target SDK and available GitHub-hosted runner.
- Pin supported action versions, set bounded emulator boot and Gradle timeouts, and use caching only where it is safe and useful.
- Keep emulator execution separate from unit/Robolectric/lint and APK jobs so failures are attributable.
- Upload test reports and useful emulator/logcat diagnostics on both success and failure.
- Do not change unrelated plugin versions, build tooling or broad Gradle configuration.

### Package 7 — CI reliability, performance and failure diagnosis
- Run the workflow on the actual PR head and inspect individual jobs and failed steps, not only aggregate status.
- Diagnose emulator boot, ADB readiness, SDK installation, Gradle configuration, Activity launch, test execution and artifact-upload failures using logs.
- Measure avoidable duplicate work and identify safe opportunities to reduce CI time without removing coverage.
- Do not add blanket retries or ignore failures to create a green badge. Retries must be narrowly justified and must not conceal flakiness.
- Fix confirmed issues with minimal changes and preserve diagnostic evidence.

### Package 8 — Test matrix and regression hardening
- Build a practical matrix covering relevant Android API levels/configurations only where CI runner limits justify it.
- Validate behavior under clean install, process recreation/configuration change, permission state where relevant, and offline/no-network startup where safely testable.
- Add regression tests for every confirmed test or workflow defect introduced or discovered.
- Ensure test cleanup prevents state leakage across test methods and jobs.
- Record what remains untested, especially physical-device, OEM-specific and background-service behavior.

### Package 9 — Documentation, developer reproducibility and CI security
- Document exact local commands for unit, Robolectric and emulator instrumentation tests, SDK/system-image prerequisites and expected report locations.
- Document workflow triggers, job separation, artifacts, known runner limits and troubleshooting steps.
- Audit workflow permissions, third-party action pinning, token exposure, artifact retention and log redaction.
- Ensure no credentials, user data, microphone content, transcripts, or sensitive local files can leak through logs/artifacts.
- Correct inaccurate test/validation claims only where evidence demonstrates they are inaccurate; do not rewrite unrelated product documentation.

### Package 10 — Final integration, PR readiness and evidence audit
- Resolve PR #31 conflicts against the latest main without overwriting other agents' work; inspect the diff after each conflict resolution.
- Rebase/update the branch safely and preserve ownership boundaries.
- Run relevant unit/Robolectric tests, lint, Debug APK build/verification and emulator instrumentation on the final exact PR head.
- Verify every CI job and artifact. A previous SHA's green run is not proof for the current head.
- Produce a final test matrix with exact commit SHA, run ID, job, result, and limitations.
- Open/update one cohesive PR with clear summary, architecture findings, test coverage, workflow behavior, risk/limitations and reviewer checklist.
- Leave the PR unmerged and set status REVIEW; ChatGPT 1 reviews it and alone may mark the task DONE after evidence review.

### Mandatory continuation and evidence protocol
- On every “continue”, “go ahead”, “finish your work” or equivalent owner prompt: fetch latest main, PR #31, your branch, BLUEPRINT.md, TASK_BOARD.md, MULTI_AGENT_WORKFLOW.md and AGENT_SHARED_LOG.md. Then execute the next unfinished package; do not reply with a status-only report.
- If all current packages are complete but review/CI feedback remains, handle that feedback before asking for new scope.
- If blocked, record exact command, error, failing step, relevant log excerpt and next safe action. Continue independent unfinished work rather than waiting silently.
- Each package must produce a tangible deliverable: code/test/workflow/docs change, reproducible finding, or evidence-backed decision. Append a dated shared-log entry with paths, symbols, branch/head SHA, commands, outcomes, blockers and next package.
- Fetch AGENT_SHARED_LOG.md immediately before every append and preserve concurrent entries. Update only your QA-002 row/section in TASK_BOARD.md and BLUEPRINT.md.
- Never edit Gemini's voice files or ChatGPT 1's Drive/cache/local-LLM files. Never push to another agent's branch.
- Do not claim tests, emulator execution, security properties or device validation without exact evidence. Do not merge or mark DONE.
- Do not stop merely because a PR exists or a CI run started. Continue the next unfinished package across owner-started chats until all ten packages and final exact-head evidence are complete.

## Quality requirements

No speculative fixes, secrets, destructive migrations, live-account tests, broad UI redesign, or claims of device validation unless actually performed. Clearly separate unit, Robolectric, instrumentation, lint, APK build, and physical-device evidence.

## Handoff

Report task ID, status, branch, base/head SHA, files changed, findings, exact commands/results, remaining risks, unverified behavior, and PR URL. Update only your own task section in `BLUEPRINT.md` and your row in `TASK_BOARD.md`; fetch the latest files before editing.


## Short-command execution rule

When the owner says “Finish your work” / “اپنا کام مکمل کرو”, fetch the latest files, resume QA-002 implementation or its open PR/CI/review feedback first, and then take the next ChatGPT 2 task explicitly assigned in `BLUEPRINT.md`. Do not repeat QA-001 or DOC-002. Do not ask the owner to restate details. Make actual changes, run checks, and update shared progress with exact evidence. Do not merge or mark DONE.
