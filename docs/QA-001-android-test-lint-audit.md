# QA-001 — Android test and lint audit

**Agent:** ChatGPT 2 — Independent Developer / QA  
**Status:** REVIEW (audit-only; no safe implementation change selected)  
**Audit date:** 2026-12-30  
**Base branch:** `main`  
**Base SHA:** `04cd1539707d089ae3b3262acba5d68fddbab999`  
**Working branch:** `agent/chatgpt-2/qa-001-test-lint-audit`

## Scope inspected

- `.github/workflows/android-ci.yml`
- `app/build.gradle.kts`
- `gradle/libs.versions.toml`
- `settings.gradle.kts`
- `app/src/test/java/com/example/` test inventory and representative unit/Robolectric tests
- `app/src/androidTest/java/com/example/ExampleInstrumentedTest.kt`
- Latest default-branch CI run for the base SHA

## Findings

### 1. Instrumentation tests exist but are not executed by CI

The Android module configures `AndroidJUnitRunner` and declares AndroidX test runner, Espresso, and Compose UI test dependencies. An instrumentation test source file exists at `app/src/androidTest/java/com/example/ExampleInstrumentedTest.kt`.

However, `.github/workflows/android-ci.yml` runs only:

- `./gradlew :app:testDebugUnitTest ...`
- `./gradlew :app:lintDebug`
- `./gradlew :app:assembleDebug`

There is no emulator setup or `:app:connectedDebugAndroidTest` step. Therefore, the existing instrumentation test is not covered by the current CI workflow. APK assembly does not execute instrumentation tests.

**Recommendation:** add a separate emulator-backed instrumentation job after confirming runner/API compatibility and runtime stability. Keep it separate from the existing unit/Robolectric job so failures are attributable. This audit does not add an emulator job because its runtime/cost and stability need deliberate CI validation.

### 2. Unit and Robolectric tests are part of CI, but the plain unit example adds no product coverage

The CI test job executes `:app:testDebugUnitTest` with Robolectric offline properties. The test source tree contains domain, database/tool, upgrade, voice audit, Google Workspace, and UI/Robolectric tests. The simple `ExampleUnitTest.addition_isCorrect()` is only a template arithmetic assertion and does not validate PDA behavior.

**Recommendation:** remove the template test only as part of a cleanup with no behavior risk, or replace it with a focused pure-JVM regression test. No replacement was added because this audit did not identify a single production defect that this placeholder should test.

### 3. Lint and APK build are distinct CI jobs

The workflow runs `:app:lintDebug` and `:app:assembleDebug` in separate jobs. This gives lint and APK build independent outcomes. It does not include a release build, release signing verification, or physical-device installation/runtime check. Those are not implied by a successful debug APK job.

**Recommendation:** preserve the current distinction in reporting; do not describe CI success as release readiness or device validation.

## CI evidence

The latest observed main-branch run for the audited base SHA was:

- Workflow: Android CI
- Run: [#228](https://github.com/nextrsolutions-afk/PDA/actions/runs/52762476458)
- Head SHA: `04cd1539707d089ae3b3262acba5d68fddbab999`
- Conclusion: `success`

This is GitHub Actions evidence for that exact main SHA. The run summary indicates the workflow completed successfully; no new tests were executed locally in this audit session, and this does not validate the audit branch until its own PR workflow runs.

## Decision

No source/build configuration change was made. The clearest concrete gap is missing emulator-backed execution of the existing instrumentation test. Adding an emulator job is a cross-cutting CI change with runtime/cost implications, so this PR records the evidence and a scoped recommendation rather than making an unverified CI change.

## Handoff

- Changed files: `docs/QA-001-android-test-lint-audit.md`, `BLUEPRINT.md`, `TASK_BOARD.md`
- Behavior changed: none
- Checks run in this session: repository/CI configuration and GitHub Actions metadata inspection; no local Gradle command executed
- Unverified: emulator-backed instrumentation behavior, local Gradle execution, physical-device behavior, release build/signing
- Next action: ChatGPT 1 reviews the audit and decides whether to schedule a separate emulator-CI task.
