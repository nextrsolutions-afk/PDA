# QA-002 — CI/Test Architecture and Instrumentation Audit

**Date:** 2026-12-30  
**Owner:** ChatGPT 2  
**Task:** QA-002, packages 1–3  
**Repository baseline inspected:** `main` at `d71df996a00082bd5bf36da414cc12a61921c999`  
**QA branch:** `agent/chatgpt-2/qa-002-emulator-instrumentation-ci-clean` (based on latest observed `main` SHA `d71df996a00082bd5bf36da414cc12a61921c999`)

## 1. CI architecture map

Source: `.github/workflows/android-ci.yml`.

| Job | Runner / timeout | Gradle task or action | Outputs | Evidence boundary |
|---|---|---|---|---|
| `test` — Unit, Robolectric Tests & Lint | `ubuntu-latest`; no job-level timeout declared | `:app:testDebugUnitTest` with Robolectric offline cache properties, then `:app:lintDebug` | Unit/Robolectric HTML report and lint HTML report, each retained 14 days when generated | JVM and Robolectric only; not an emulator or physical-device run |
| `build-apk` — Build Debug APK | `ubuntu-latest`; no job-level timeout declared | `:app:assembleDebug`, then `unzip -tq` verification | Debug APK artifact, retained 30 days | Proves assembly and archive integrity, not app runtime behavior |
| `instrumentation` — Emulator Instrumentation Tests | `ubuntu-latest`; 40-minute job timeout | `reactivecircus/android-emulator-runner@v2`, API 35 / Google APIs / x86_64 / Pixel 2; 1,200-second emulator boot timeout; invokes `:app:connectedDebugAndroidTest` | Connected Android test reports/results plus best-effort ADB device inventory, last 5,000 logcat lines, API level and build fingerprint captured before emulator teardown; retained 14 days | Only this job can prove emulator instrumentation; a green unit or APK job cannot substitute. Diagnostics help distinguish boot, install, launch and test failures. |

Workflow triggers are `push` to `main`/`master`, pull requests targeting `main`/`master`, and `workflow_dispatch`. Workflow permissions are restricted to `contents: read`. The emulator job has a job-level `ANDROID_I_WANT_MY_TCG: "yes"` setting and a preflight assertion. Gradle setup is shared by all jobs but the jobs run independently, so APK/unit/lint success does not imply emulator success.

### Build/test configuration

- `app/build.gradle.kts`: Android namespace `com.example`, application ID `com.nextr.pda`, `minSdk = 24`, `targetSdk = 36`, compile SDK 36 minor API 1.
- Instrumentation runner: `androidx.test.runner.AndroidJUnitRunner`.
- Instrumentation dependencies: Compose UI test JUnit4, Espresso core, AndroidX JUnit and AndroidX test runner.
- Unit test options enable Android resources for Robolectric and forward supported Robolectric system properties.
- Workflow emulator image is API 35, while app compile/target SDK is 36. This is a compatibility choice to validate and not a claim of API 36 emulator coverage.
- The test and APK jobs currently have no explicit job-level timeout. This is a bounded reliability improvement candidate, but changing global limits is deferred until observed duration evidence is available.
- The emulator runner action calls `killEmulator()` as soon as its `script` input exits. Therefore diagnostics must run inside that script, not in a later workflow step. The script now installs an EXIT trap that captures `adb devices -l`, up to 5,000 logcat lines, Android API level, and build fingerprint while the emulator is still reachable, then preserves the Gradle script's original exit status. The following artifact upload runs with `if: always()` and `if-no-files-found: ignore`. The EXIT trap runs only after the emulator action has successfully booted the AVD and entered the `script` input. If boot fails before that point, the trap and diagnostics artifact cannot run; the emulator action's own step log is the evidence source. The action metadata confirms its default `emulator-boot-timeout` is 600 seconds. Run #384 on the exact PR head hit `Timeout waiting for emulator to boot` before the script began, so no Gradle instrumentation command or test report was produced. The workflow now sets `emulator-boot-timeout: 1200` and raises the instrumentation job limit from 30 to 40 minutes to allow the observed software-TCG boot delay without weakening test assertions. Once the script starts, individual ADB diagnostic failures are captured as text and do not mask the original Gradle test result.

## 2. Test source inventory

At inspected main SHA `d71df996a00082bd5bf36da414cc12a61921c999`, the repository tree contains one instrumentation source and fourteen JVM/Robolectric test sources:

- Instrumentation: `app/src/androidTest/java/com/example/ExampleInstrumentedTest.kt`.
- JVM/Robolectric: `CloudSyncModelsAndUiTest.kt`, `ExampleRobolectricTest.kt`, `ExampleUnitTest.kt`, `GoogleWorkspaceSuiteTest.kt`, `LocalLlmAndGeminiRepairTest.kt`, `PdaAuditRegressionTest.kt`, `PdaCoreLogicTest.kt`, `PdaDatabaseAndToolTest.kt`, `PdaDomainAndMathTest.kt`, `PdaMasterUpgradeTest.kt`, `PdaUpgradeHardeningTest.kt`, `PdaUpgradePureJvmTest.kt`, `PdaUpgradeV2Test.kt`, and `VoiceWakeDeviceAuditTest.kt`.

This is a source-file inventory, not a claim that every file is exercised by the current CI command or that every named feature has complete coverage. The workflow invokes the aggregate `:app:testDebugUnitTest` task; no per-class selection or coverage instrumentation is configured in this workflow.

## 3. Instrumentation quality audit

The only `androidTest` source at the inspected baseline was a generated context/package-name assertion. The QA branch replaces that template with `launchesMainActivityAndAttachesItsWindow()`:

1. Uses the instrumentation target context to create an explicit intent for `MainActivity`.
2. Calls `startActivitySync` and waits for the main looper to become idle.
3. Asserts that the Activity has a window, the decor view is attached, and the Activity is not finishing.
4. Finishes the Activity in a `finally` block and waits for idle again.

**What it can catch:** failure to instantiate the real launcher Activity, failure to attach its window, or immediate Activity finishing during this test's launch path.

**What it does not prove:** successful user interaction, correct navigation destinations, stable state after process death, configuration recreation, offline AI behavior, Firebase/Google sign-in, permission flows, voice/wake behavior, Drive behavior, physical-device/OEM behavior, or API 36 runtime compatibility.

### Risk and gap matrix

| Area | Current evidence | Gap / risk | Safe next test or action |
|---|---|---|---|
| Launcher startup | One real Activity/window smoke test in `ExampleInstrumentedTest.kt` | Full startup may still depend on app initialization outside the assertion; no emulator result has passed yet | First obtain a booted emulator and inspect actual startup/logcat before expanding assertions |
| Test cleanup | Activity is finished in `finally` and instrumentation waits for idle | No explicit process reset or test rule; static/application state may persist between future tests | Keep the initial suite to one isolated startup test; add reset only if a reproducible leak is observed |
| Permissions | Test does not request or grant sensitive permissions | No permission-denial contract is currently covered by instrumentation | Add only a non-sensitive permission-state test if a stable production contract exists |
| Locale/UI text | Assertions use window attachment and Activity state, not localized labels | No semantic Compose node/root-content assertion | Add a stable semantics assertion only after identifying a locale-independent public UI contract |
| Async waits | Uses `startActivitySync` and `waitForIdleSync` | Startup may schedule work that outlives idle or waits on services | Inspect emulator logcat and app startup dependencies on first successful boot; avoid arbitrary sleeps |
| Network/live accounts | Test itself makes no explicit network/OAuth call | Application startup can initialize external SDKs/services | Package 3 startup dependencies have been audited in Section 5; no additional UI assertion is justified until the first emulator result is available |
| Emulator CI | Isolated API 35 job calls `:app:connectedDebugAndroidTest` | No successful AVD boot or Gradle instrumentation execution is evidenced | Fix/verify runner launch, then require exact-head run and uploaded result artifact |

## 4. CI failure evidence and current status

- Earlier workflow run `52770677656` (run #278) completed with the Debug APK job successful and Unit/Robolectric/Lint job successful; the emulator job failed.
- Emulator job ID: `163334345677`. Its log reports: `Software CPU emulation (-accel off) is not supported ... set ANDROID_I_WANT_MY_TCG=yes`, followed by repeated `adb: device 'emulator-5554' not found` and `Timeout waiting for emulator to boot.`
- The failing run's head was `bc34d7168c9ce08e8b1a9adb63eb379ceaa7cc4d`, before the later job-level TCG environment change. Therefore that run does not test the current job-level fix.
- Exact-head pull-request workflow lookup for prior head `ae0bbdc6f01c6f07bcc0252232475cced1b2acdf` returned no runs.
- PR #31's historical 18-file PR view is based on an old base SHA `2bae49f83b3e81c3c6a4f38234c7b0e98862c630`. A live compare of current `main` `d71df996a00082bd5bf36da414cc12a61921c999` against PR #31 head `59b005ee4c03130a3dcdc4c05581061e78dc5049` reports 30 commits ahead, 1 behind, and only the five QA-owned paths in the effective diff; the earlier claim that voice source remained in the current-main diff was corrected in PR #31 comment `8225827547`. This clean QA branch was separately created directly from current main and contains only the QA workflow, instrumentation test, audit documentation, and ChatGPT 2 task-tracking docs.
- No successful emulator boot, Gradle `:app:connectedDebugAndroidTest` execution, test count, or instrumentation report artifact is claimed. On 2026-12-30, PR #41 run #372 (`52781249335`, head `7d5948a32c593c489d527309651e9d385cf27ee8`) had a successful Debug APK job while Unit/Robolectric/Lint and Emulator Instrumentation remained in progress. Run #373 (`52781441735`, head `cf096aa5128eb202d7d9be78e0a1cf2ee24c8293`) also remained in progress. Run #374 (`52781589220`, head `5154f2a727ea59c9de40390c416a592d7b766edb`) is exercising the newly added always-run emulator diagnostics and combined artifact upload; all three jobs were in progress at last check. The current branch head is newer than #374 because the audit document was updated afterward, so another exact-head run is required before final evidence.

## 5. Package 3 — app startup and external dependency audit

Inspected `MainActivity.kt`, `PdaApplication.kt`, `PdaAppContainer` (in `PdaApplication.kt`), `AppCheckInitializer.kt`, `AndroidManifest.xml`, and `app/build.gradle.kts` at baseline `main` SHA `d71df996a00082bd5bf36da414cc12a61921c999`.

### Verified startup sequence

1. `PdaApplication.onCreate()` creates `PdaAppContainer`, ensures the reminder notification channel, and launches an IO coroutine under `SupervisorJob`.
2. That coroutine accesses the AI/memory repository to ensure default provider and permission policies, repairs legacy defaults, migrates legacy Google Workspace integrations, recovers expired focus state, and recovers stale offline-message queue work.
3. `PdaApplication` registers a default-network callback. On connectivity restoration it asks the offline message queue manager to process queued work.
4. `MainActivity.onCreate()` calls `configureAppCheck(this, intent)` before Compose content. `AppCheckInitializer` attempts to obtain or initialize the default Firebase app and installs the App Check provider; missing Firebase configuration is logged and skipped, and exceptions are caught/logged.
5. `MainActivity` then handles incoming intents, enables edge-to-edge, obtains the application container, and renders `PdaApp`.

### Test-safety boundaries

- The launcher test does not intentionally request runtime permissions, start OAuth, send messages, or call Drive/Gmail APIs.
- App startup does initialize/inspect Firebase App Check and starts local repository/recovery work. A successful Activity launch therefore tests more than a bare Activity constructor, but does not prove Firebase network attestation or external account access.
- `PdaAppContainer` services are predominantly Kotlin `by lazy`; their construction is demand-driven. The startup coroutine nevertheless eagerly touches several repositories/managers listed above.
- The manifest declares a non-exported microphone foreground service and other device services/receivers, but `PdaApplication.onCreate()` explicitly states opt-in voice listening must only start manually from UI. No automatic microphone start was found in the inspected startup path.
- The test should remain a minimal startup smoke test. Do not grant microphone, SMS, contacts, calendar, accessibility, notification-listener, or screen-capture permissions merely to make the launcher assertion pass.

### Scope and recommendation

No production startup code change is justified by this read-only audit. Keep the existing deterministic Activity/window assertion as the first emulator gate. If it fails, use exact-head instrumentation output and emulator logcat to identify the concrete startup failure before adding test hooks or changing app initialization. Do not add network mocks or disable Firebase/App Check in production startup solely to make CI green.

## 6. Package 4 — launcher smoke test review

Reviewed the replacement test against the AndroidX instrumentation lifecycle:

- `InstrumentationRegistry.getInstrumentation()` and `targetContext` refer to the target application under test, while the explicit intent avoids relying on launcher resolution or exported-activity discovery.
- `startActivitySync()` returns the launched Activity after the instrumentation synchronizes with the main thread. `waitForIdleSync()` then allows pending main-thread work to settle before assertions.
- `window` is checked for non-null, `decorView.isAttachedToWindow` checks a real view lifecycle condition, and `isFinishing` catches immediate Activity teardown.
- The `finally` block finishes the Activity on its UI thread and waits for idle, avoiding leaving the launcher Activity running after the test.

No additional assertions were added: asserting Compose text or navigation now would couple this infrastructure smoke test to product UI details and increase flakiness without improving the CI feasibility signal. No permission grants, network stubs, or production test hooks are introduced.

## 7. Next packages

1. Packages 6–7: obtain exact-head emulator CI, inspect preflight/AVD/ADB/Gradle logs and test report artifacts, and make a root-cause fix if evidence supports one. Do not use retries or skipped tests to conceal boot failure.
2. Continue packages 5, 8, 9 and 10 with separate evidence and exact-head checks.

## 8. Cross-layer regression matrix

The inventory below distinguishes existing JVM/Robolectric coverage from real OS/emulator evidence. Test names are grounded in the test tree at baseline `d71df996a00082bd5bf36da414cc12a61921c999`.

| Risk area | Existing regression coverage | Evidence layer | Remaining gap / next safe validation |
|---|---|---|---|
| Permission and privacy gates | `ownerSecurity_isFailClosed_expiresSession_locksOnBackground_andBlocksBypasses`, `hardenedSecurityGates_protectMemoryCrudFullBackupToolsOfflineAndSlidingTtl`, `wakeServiceStartAndStop_failSafelyWithoutPermissionOrWhenInactive` | JVM/Robolectric | No Android instrumentation test verifies OS runtime/special permission denial or revocation. Add one only for a non-sensitive, deterministic permission contract; never grant microphone/SMS/contacts/calendar/accessibility for CI. |
| Process and Activity recreation | `mainActivity_deduplicatesByEventIdStripsExtrasAndSkipsRecreationReplay`, `wakeService_nullIntentRecreationNeverAutoStartsMicrophone` | JVM/Robolectric | No true OS process-death or Activity recreation instrumentation test. A future test needs an explicit state contract and deterministic local state source; do not infer process-death coverage from Robolectric lifecycle simulation. |
| Background restrictions and boot | `wakeService_probeDoesNotLeakPowerSaveDozeAndDeviceIdleCapabilities`, `bootCompletedReceiver_recognizesRecoveryActionsAndNeverAutoStartsMicrophone` | JVM/Robolectric | No physical-device validation of Doze, app standby, boot restrictions, or OEM battery management. Keep those as device/manual acceptance checks; emulator coverage cannot represent OEM behavior. |
| Service lifecycle and audio focus | `wakeService_withFakeDetector_handlesInitFailureScreenOffPauseAndCleanup`, `wakeService_stopDestroyAndRecreateCycleReleasesAndRestartsCleanly`, `voiceController_repeatedStartStopCyclesReleaseFocusAndStateCleanly`, `voiceController_deniesListeningAndSpeakingWhenAudioFocusDenied` | JVM/Robolectric with fakes | No emulator test currently validates actual foreground-service policy, notification behavior, or platform audio focus. Gemini owns voice implementation; QA will not change voice source. |
| Persistence and migration | Room migration tests across `PdaAuditRegressionTest`, `PdaDatabaseAndToolTest`, `PdaMasterUpgradeTest`, and `PdaUpgradeV2Test`; repository edit/backup round-trip tests | JVM/Robolectric | No instrumentation test covers persistence across actual OS process death or app upgrade install. Add later only with an isolated test database/app-data contract and safe cleanup. |
| Startup and external SDK failure | `appCheckAndFirebaseProvider_handleMissingGoogleServicesGracefully`, `geminiRestAndFirebase_enforceDefaultsDynamicEndpointRewriteSafeErrorsAndMigrationRepair` | JVM/Robolectric | The emulator launcher smoke test exercises startup but does not prove live Firebase, OAuth, Google APIs, or network access. Keep live-account flows out of CI. |
| Offline queue and crash recovery | `offlineQueue_hardeningGuardsCrashRecoveryMultipartSmsSanitizationAndRedaction`, `offlineMessageQueueRecovery_handlesCrashedProcessingAndBackoff`, `atomicQueueClaim_andSmsSentDeliveredCallbacksTransitionStrictly` | JVM/Robolectric | No actual OS process kill/restart test validates scheduler/worker recovery. A future instrumentation test should use a fake local worker boundary and never dispatch a real SMS/email. |
| Emulator launcher baseline | `launchesMainActivityAndAttachesItsWindow` | Android instrumentation (pending exact-head result) | First prove API 35 AVD boot and connected test execution. Do not add more UI assertions until the first emulator run gives a stable baseline. |

### Regression strategy

- Keep business rules, Room migrations, queue recovery, permission policy, and fake-service lifecycle tests in the fast JVM/Robolectric job.
- Use emulator instrumentation only for contracts that require Android framework behavior: Activity/window lifecycle, permission dialogs, service/notification OS integration, or process recreation.
- Reserve Doze/OEM restrictions, physical hardware, microphone acoustics, and real account/OAuth validation for explicitly controlled device/manual checks.
- Do not add a live provider key, grant sensitive permissions, or make CI send external messages to increase coverage.

## 9. Emulator diagnostics and artifact retention improvement

The emulator runner action terminates the AVD immediately after its `script` input exits. An initial post-action diagnostics step would therefore have run too late to capture live ADB/logcat state. The workflow was corrected to use an EXIT trap inside the emulator action's script, before runner teardown. It records:

- `adb devices -l` output,
- the most recent 5,000 logcat lines (threadtime format),
- Android API level,
- emulator build fingerprint.

The existing 14-day instrumentation artifact now includes both Gradle connected-test reports and this diagnostics directory. The diagnostic commands are best-effort (`|| true`) so a missing ADB device after script entry does not mask the original emulator/test failure. The trap saves and restores the Gradle script's exit status. A failure before the action enters the script (for example, an AVD boot timeout) remains visible in the emulator action's workflow log and will not produce this artifact. This improves post-boot failure evidence but does not itself prove that an emulator booted. The correction requires exact-head CI validation.

No task is marked DONE. PR #31 remains open for coordinator disposition.


### 2026-12-30 follow-up: emulator boot and post-boot ADB failure

- Exact latest-head run #384 (`52782978775`) on PR head `be6d9f5d31a2972b068dc638e08624618c2bc3b1` completed: Debug APK and Unit/Robolectric/Lint passed; emulator job failed before the `script` input with `Timeout waiting for emulator to boot`.
- The `reactivecircus/android-emulator-runner@v2` `action.yml` was inspected directly: `emulator-boot-timeout` defaults to 600 seconds and accepts seconds. The AVD was created and launched with software TCG (`-accel off`).
- Follow-up run #388 (`52789486083`) proved the 1,200-second timeout lets this AVD reach `sys.boot_completed=1`: emulator reported `Boot completed in 566951 ms` and `Emulator booted.` The action then failed in its own post-boot setup at its unconditional `adb shell input keyevent 82` command with ADB exit 224 / broken-pipe errors (Android `settings` and `input` services). The custom Gradle script never began, so `:app:connectedDebugAndroidTest` did not execute and the EXIT-trap artifact was not produced. This is an emulator startup/ADB stability failure, not an instrumentation assertion failure.
- Follow-up workflow strategy: use the supported, leaner API 35 `google_atd` Android Test Device image and allocate 4 emulator cores, retaining x86_64, software TCG, 1,200-second boot timeout, 40-minute job timeout, the real Gradle connected-test command, and all assertions. No retry/skip or pass override was added.
- Run #394 (`52789731923`) on the prior PR head provides additional evidence: emulator boot completed in 925,851ms; the action's ADB keyevent and all three animation settings commands succeeded. It then failed with `/usr/bin/sh: 1: Syntax error: Unterminated quoted string` before Gradle ran. Inspection of `lib/script-parser.js` in the pinned action showed it splits the supplied `script` input into individual non-empty lines and executes each line as a separate `sh -c` command. The multi-line `trap '...` was therefore split across commands. Corrected the EXIT trap to a single shell line so it survives the action's parser and preserves the original Gradle status.
- New workflow strategy commit: `dfae583a026de2df81be1128edf3799c1f49340d`; single-line trap correction commit: `1dd7fa4170c7508406fdd39ab1d7aaba14323b8f`. The combined latest workflow has not yet received a check run; inspect CI before claiming the fixes work.
- Historical main-branch blocker: run #395 (`52791816997`) at main SHA `94dab9b0a69f00c7ae5b253a1b93415eee7a02d4` failed Debug APK and Unit/Robolectric compilation due to duplicate Gemini-owned test helpers in `AssistantViewModel.kt`. This was later resolved on main: run #397 (`52806598129`) at `fc4be9e7d81974fc46a3f0c73a95503a19c6b95d` passed Debug APK and Unit/Robolectric/Lint. Run #397 had no emulator instrumentation job and does not validate QA-002.


### Latest CI follow-up (2026-12-30)

Run #394 (workflow run `52789731923`, instrumentation job `163399534328`) confirms the API 35 emulator did boot: ADB reported `sys.boot_completed=1`, and the runner logged `Emulator booted` after 925,851 ms. The job then failed before Gradle instrumentation began because the nested single-quoted EXIT trap was passed to `/usr/bin/sh` as an unterminated quoted string. Thus `:app:connectedDebugAndroidTest` did not execute and there is no instrumentation test result from this run.

Corrected `.github/workflows/android-ci.yml` in commit `9f222c5802c426a02ce415cabe7c15d3fd02bf84`: diagnostics are now collected sequentially after Gradle exits and before the emulator action tears down the device. The Gradle exit status is saved and returned unchanged; diagnostic commands are best-effort. The 1200-second boot timeout is retained because the observed emulator boot took about 926 seconds. At the time of this update, the PR head is `9f222c5802c426a02ce415cabe7c15d3fd02bf84` and no CI run/check has yet appeared for that exact SHA. QA-002 remains REVIEW / blocked on a real emulator-backed `connectedDebugAndroidTest` result. Do not claim a pass or mark DONE.


### QA-002 evidence refresh (2026-12-31)

The latest inspected PR #41 head is `1be60436a992cb0d84119780d7876649e1121346`. GitHub reports no check-runs and no workflow run for that exact head. The branch workflow includes `workflow_dispatch`, but the connected GitHub actions tool set available in this session has no dispatch operation; rerunning run #394 would run its older SHA and cannot validate the current workflow. The most recent main push run #397 (`52806598129`, SHA `fc4be9e7d81974fc46a3f0c73a95503a19c6b95d`) passed Debug APK and Unit/Robolectric/Lint only; its job list contains no emulator instrumentation job. Therefore current-main compilation is no longer blocked by the earlier duplicate-helper issue, but emulator-backed `:app:connectedDebugAndroidTest` remains unverified. PR #41 is still draft/open, reports dirty mergeability, and has exactly five changed paths. Do not merge or mark QA-002 DONE without exact-head emulator evidence and review of the main-branch overlap.
