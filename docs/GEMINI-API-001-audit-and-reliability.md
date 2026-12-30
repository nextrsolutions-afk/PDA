# GEMINI-API-001 — Google AI Studio Gemini REST Audit & Reliability Report

**Date:** 2026-12-30  
**Agent:** Gemini  
**Status:** `REVIEW` (local only — `/app/applet` has no `.git` repository or GitHub credentials)  
**Target:** Official Google AI Studio Gemini REST API (`https://generativelanguage.googleapis.com/v1beta`), Android mobile-only (`compileSdk 36`, `targetSdk 36`, `minSdk 24`).

## 1. Phase 0 — VOICE-001 Preservation
- Preserved existing `VOICE-001` implementation without rewriting `core/voice/`.
- Fixed one typo in `VoiceLifecycleRegressionTest.kt` (`setDeviceIdleMode` -> `setIsDeviceIdleMode`, matching line 436).
- Fixed duplicate `clearForTesting()` / `isVoiceConversationActiveForTesting()` declarations in `AssistantViewModel.kt` left by a prior snapshot sync.
- Exact commit `94dab9b0a69f00c7ae5b253a1b93415eee7a02d4` and PR branch state cannot be verified locally because `/app/applet` has no `.git` directory.

## 2. Official API Compatibility Check (`ai.google.dev`)
- Streaming endpoint: `POST /v1beta/models/{model}:streamGenerateContent?alt=sse`
- Auth header: `x-goog-api-key: <key>` (preferred over `?key=` query parameter)
- Model discovery: `GET /v1beta/models?pageSize=1000` (with optional `pageToken`)
- Current reference models verified: `gemini-4-hydrogen` (1M context), `gemini-3.5-flash-lite` (lightweight). No deprecated models added.

## 3. Defects Found & Fixed

| # | Severity | Location | Defect | Fix |
|---|---|---|---|---|
| 1 | Critical | `AiProviderAdapter.kt` (`executeCancellable`) | `Job.invokeOnCompletion { call.cancel() }` used default `onCancelling = false`, so cancelling an in-flight chat/SSE request never called `call.cancel()` until the blocking call had already returned (caught by `requestCancellation_andReadTimeout_terminateCleanly`). | Replaced with `suspendCancellableCoroutine` + `call.enqueue` + `cont.invokeOnCancellation { call.cancel() }`, guaranteeing immediate socket abort, `response.use {}` cleanup, and clean `CancellationException` propagation. |
| 2 | High | `PrivacyAndApiViewModel.kt` (`saveProvider`) | Blank `authHeaderName` defaulted incorrectly for `GEMINI_REST` (sent `Authorization` instead of `x-goog-api-key`). | Defaulted blank `authHeaderName` by provider kind (`GEMINI_REST` -> `x-goog-api-key`, `ANTHROPIC_CLAUDE` -> `x-api-key`, `LOCAL_LLM` -> `""`, else `Authorization`). |
| 3 | High | `AiProvider.kt` (`AiRouter`) | Blind retry loop retried 429/5xx/timeouts; wrapped error kept unsanitized `.cause` (could leak secrets via stack traces). | Removed blind retries (1 clean attempt per provider, honest errors/configured fallback); dropped unsanitized `.cause` when message is redacted; preserved `ProviderHttpException.statusCode`. |
| 4 | High | `AiProviderAdapter.kt` (`sanitizeDiagnosticMessage`, `applyAuthAndHeaders`) | Keys like `AIza...` or `x-goog-api-key:` could leak when `secret == null`; no CRLF/control-char check on auth headers/keys or model IDs. | Redacts `x-goog-api-key`, `x-api-key`, `AIza...`, `?key=`, `Bearer `, raw and URL-encoded secrets even when `secret == null`. Rejects `\r`/`\n`/`\u0000` in keys/headers and validates model IDs against `^[A-Za-z0-9._-]+$`. |
| 5 | High | `AiProviderAdapter.kt` (`buildScopedHttpClient`, `readCappedBody`) | Missing `callTimeout` and unbounded `body.string()` reads on oversized HTML 5xx responses risked hangs and OOM on mobile. | Added `buildScopedHttpClient` (caps connect to `minOf(15, timeout)`, write to `minOf(30, timeout)`, adds `callTimeout`) and `readCappedBody` (`8 KB` errors, `2 MB` model discovery, `4 MB` non-SSE replies). |
| 6 | Medium | `AiProviderAdapter.kt` (`GeminiRestAdapter.streamChat`) | Incomplete SSE handling (multi-line `data:`, back-to-back single-line `data:`, SSE comments, `thought: true` reasoning parts, `:streamGenerateContent` JSON array fallback, inline SSE errors, malformed-chunk count, `400/404/5xx` hints, `blockReasonMessage`). | Upgraded SSE and non-SSE parsing with safe JSON casts, `thought: true` filtering, duplicate emission suppression, actionable sanitized HTTP `400/401/403/404/429/5xx` hints (`Retry-After` aware), and explicit block/malformed diagnostics. |
| 7 | Medium | `AiProviderAdapter.kt` (`fetchAvailableModelDetails`) | Rebuilt OkHttp client on every pagination page; unsafe JSON casts; no cancellation check between pages; non-JSON body crash. | Moved scoped client outside loop, added `ensureActive()` per page, capped reads, safe JSON casts, and explicit non-JSON error handling. |
| 8 | Medium | `AssistantViewModel.kt` | `activeGenerationJob` was not cancelled on `selectConversation()`, `startNewConversation()`, `toggleTemporaryMode()`, or `onCleared()`; displayed error wasn't sanitized. | Cancelled and cleared `activeGenerationJob` on all chat transitions and `onCleared()`; sanitized error messages before displaying. |
| 9 | Medium | `ImageStudioService.kt` | Gemini Imagen/image/vision calls were non-cancellable, read uncapped error bodies, and swallowed `CancellationException` via `runCatching`. | Marked `callGeminiImages` and `callGeminiVision` `suspend`, switched to `executeCancellable`, capped error reads at `8 KB`, sanitized error messages, and rethrew `CancellationException`. |
| 10 | Medium | `AiProviderAdapter.kt`, `ChatAttachment.kt` | Unnormalized MIME types (`image/jpg`), unbounded combined inline image payloads, empty text part on image-only prompts, uncaught `OutOfMemoryError` when base64-encoding attachments. | Added `normalizeImageMimeType`, `MAX_TOTAL_IMAGE_BASE64_CHARS = 18_000_000`, omitted blank text part when image-only, and caught `OutOfMemoryError` explicitly in `resolveImageBase64List()`. |

## 4. Verification Results
- **Unit & Robolectric tests (`./gradlew :app:testDebugUnitTest --console=plain`):** `150` tests, `0` failures, `0` errors, `0` skipped
  - `GeminiApiReliabilityTest`: `7/7` (missing/malformed credentials, SSE multi-line/back-to-back/thoughts/JSON-array fallback, HTTP 400/401/403/404/429/500/503 hints + no blind retry + no leaks, malformed streams & blocked responses, cancellation & real 5s read timeout, paginated model discovery & malformed/non-JSON handling, multimodal MIME/limit & secret redaction)
  - `LocalLlmAndGeminiRepairTest`: `15/15`
  - `VoiceWakeDeviceAuditTest`: `31/31`
  - `VoiceLifecycleRegressionTest`: `6/6`
- **Android Lint (`./gradlew :app:lintDebug --console=plain`):** `BUILD SUCCESSFUL`
- **Debug APK (`./gradlew :app:assembleDebug --console=plain`):** `app/build/outputs/apk/debug/app-debug.apk` (`80M`)

## 5. Remaining Limitations & Unverified Items
- Live Google AI Studio API key calls (streaming, multimodal, model discovery) are unverified (no live API key in sandbox).
- Physical-device validation (Samsung Galaxy A25 / Android 16) and instrumented/emulator tests are unverified.
- Git branch creation, exact SHA verification (including `94dab9b0a69f00c7ae5b253a1b93415eee7a02d4`), and GitHub PR submission cannot run in this sandbox (`NO_GIT_REPO`).
- Firebase Auth / Firestore / App Check and ChatGPT 1 / ChatGPT 2 task areas were left untouched.
