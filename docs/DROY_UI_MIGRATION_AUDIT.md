# PDA vs Droy UI and Google Drive Audit (2026-12-30)

## Scope
Audit only. No production source files changed. This document records the current public repository state and a safe migration plan for a Droy-inspired PDA interface.

Repositories:
- PDA: https://github.com/nextrsolutions-afk/PDA
- Reference: https://github.com/moonoops/Droy

## PDA repository findings
- Native Android app written in Kotlin + Jetpack Compose / Material 3.
- Application ID documented as `com.nextr.pda`; README documents minSdk 24 and SDK 36.
- Existing navigation currently exposes Chat, Home, Tasks, Notes and More, with a large navigation drawer and many feature routes.
- UI files include AssistantScreen, HomeScreen, TasksScreen, LibraryScreen, MoreHubScreen, SettingsScreen, PdaDrawer and separate workspace screens.
- This is an existing broad personal-assistant app, not a blank starter. Preserve working features and route contracts while redesigning the shell.

## Google Drive audit (source-level, not live OAuth test)
Files inspected:
- `GoogleDriveWorkspaceClient.kt`
- `GoogleWorkspaceAuthManager.kt`
- `DriveWorkspaceScreen.kt`
- `GoogleAccountsHubScreen.kt`

Existing implementation includes:
- Google Drive API v3 client.
- Folder/file listing with pagination and search.
- Folder creation, metadata reads, Google Docs-family export/download, and resumable uploads.
- Multi-account OAuth 2.0 PKCE flow, refresh-token handling, per-account credential separation, Android Keystore protection and privacy-permission checks.
- UI surfaces for Drive workspace and Google accounts.

Important scope issue:
- Current default scope selection requests `drive.readonly` and `drive.file` (plus Gmail read-only by default).
- `drive.file` only covers files the user opens/shares with the app or that the app creates; it does not provide unrestricted browsing of all Drive files.
- `drive.readonly` permits reading/downloading all Drive files and is a restricted scope under Google's current documentation. A public app using it may require restricted-scope verification; transmitting/storing restricted-scope data on a server can trigger additional security assessment requirements.
- For a personal installation, OAuth consent-screen testing configuration and the exact Google Cloud OAuth client configuration still need a live test. Source inspection alone cannot confirm sign-in will succeed.
- Do not silently broaden scopes. Keep scope selection explicit and least-privilege. If full Drive browsing is essential, document the verification/testing implications.

Official scope reference: https://developers.google.com/workspace/drive/api/guides/api-specific-auth

## Droy reference findings
Droy is also a native Kotlin/Compose Android app. Its structure separates:
- Messages / companion conversations.
- Tasks / workbench for phone-operating agent jobs.
- A focused settings index with separate feature pages.
- A dedicated permissions center and pending permission approval sheet.
- Model/provider configuration and advanced model editor.
- Profile/companion settings, memory, voice, tools, plugins and appearance.

Relevant reference source paths:
- `WorkbenchScreen.kt`
- `NativeSettingsScreen.kt`
- `NativePermissionsScreen.kt`
- `NativeModelEditor.kt`
- `CompanionMessagesScreen.kt`
- `DroySettingsList.kt` and `DroyTheme.kt`

Droy's own code is AGPL-3.0-only. Do not copy its source files, assets, icons, companion artwork, text, or branding wholesale into PDA. Recreate the desired interaction patterns and visual hierarchy in PDA's own Compose implementation. If any Droy code is adapted, first perform a license-compliance review and meet AGPL obligations before distributing a derivative.

Droy's current build guide uses a newer toolchain and SDK 37. Do not blindly copy its Gradle/plugin/dependency versions into PDA; keep PDA's build stable and port UI concepts only unless a separately tested toolchain migration is approved.

## Recommended PDA redesign
1. Make the default landing screen a clean, full-screen assistant conversation, with a compact header and composer. Avoid a crowded dashboard on first launch.
2. Separate conversation/chat from task execution, following Droy's Messages vs Tasks distinction.
3. Put secondary destinations in a simple navigation drawer or compact navigation surface. Keep Home/Library/Projects accessible without exposing every feature at once.
4. Build a Settings index page with grouped entries (Account, AI & Models, Permissions, Privacy, Memory, Voice, Integrations, Appearance, Storage, About). Each entry opens a focused detail screen.
5. Keep one canonical Permissions Center. Do not duplicate permission prompts or file-picker/add-file controls across screens.
6. Make Google Accounts and Drive a single coherent integration area: account list, connection state, scope explanation, Drive browser, upload/download status, and disconnect/revoke.
7. Preserve existing ViewModels, repositories, route IDs, Room schema, OAuth/Keystore logic and working feature behavior. Refactor UI composition rather than replacing data/business layers.
8. Reuse PDA's own theme tokens, icons and assets; implement Droy-inspired spacing, typography, surfaces and navigation with original resources.
9. Add Compose UI tests for main navigation, settings entry/detail/back flows, permission center, and Drive account/browse/upload flows.
10. Keep the work on a feature branch; do not merge to main until CI/build and device smoke tests pass.

## Current repository coordination notes
- At the time of audit, PDA has an open draft PR #16 titled “Remove Firebase AI and migrate PDA cloud AI to Gemini REST”. Check its current status and branch before touching provider initialization or AI dependencies.
- PDA has an open PR #17 titled “Design complete on-device Local Model Manager”; its description says it is a design document only. Do not duplicate or overwrite that work.
- Coordinate parallel Gemini work on a separate branch. Do not have two agents edit the same branch/files concurrently.

## Not yet verified
- No live Google OAuth sign-in was performed.
- No Android build or tests were run in this audit.
- No screenshots were captured from the installed PDA or Droy apps on a physical device.
- No APK was generated.


## Follow-up backend correction (2026-12-30)

- Updated `GoogleDriveWorkspaceClient.kt` so its nine Result-wrapping Drive operations preserve coroutine cancellation instead of converting `CancellationException` into an ordinary failed `Result`.
- This matters for user-cancelled uploads/downloads and lifecycle cancellation: cancellation now propagates to the caller and prevents subsequent success-path work from running.
- The change is isolated to the ChatGPT branch and does not alter OAuth scopes, Drive API endpoints, database schema, or UI files.
- Validation limitation: source change committed; Android compilation, unit tests, and live Drive transfer tests have not yet been run in this environment.


### Follow-up Drive upload correction — 2026-12-30

- Fixed resumable uploads for streams whose size is unknown and whose byte length is an exact multiple of the 512 KiB chunk size. The previous loop could send the final full chunk with an unknown total, then stop at EOF without sending a request that marks the final chunk; the method could return HTTP 308 as though the upload had not completed.
- Added a one-byte lookahead for unknown-length streams so the final chunk can carry the known total length. The lookahead byte is retained for the next chunk when more data exists.
- CI for the preceding commit was still running when this correction was pushed. The new commit requires its own CI result; no successful build or test claim is made yet.
