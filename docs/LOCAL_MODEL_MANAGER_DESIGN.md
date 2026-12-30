# PDA Local Model Manager — Implementation Design

Status: Design proposal; not an implementation or runtime compatibility claim.

## Goals

Add an in-app local-model lifecycle manager to PDA so a user can discover compatible models, download them, import files, verify them, install/register them, load and unload them, select a default model, inspect resource use, and delete models. Local inference must work without an API key or network after the model and runtime are installed.

Preserve the existing MVVM + Repository architecture, Room, DataStore, WorkManager, AiRouter, offline/privacy controls, and current cloud providers. Do not replace existing provider behavior.

## Existing repository facts

The current README documents:
- Kotlin, Jetpack Compose Material 3, Room, DataStore, WorkManager and an AiRouter.
- An offline compatibility inspection for optional external .gguf files.
- A LiteRT-LM Android dependency in app/build.gradle.kts / gradle/libs.versions.toml.
- Existing local/offline privacy enforcement.

Before implementation, inspect the current AiRouter, offline compatibility inspector, database entities/DAO, navigation and dependency versions. Reuse them rather than introducing duplicate services or settings.

## User experience

Add Settings → AI Models (also reachable from the provider selector). Four tabs:

1. Discover: curated model catalogue with task tags, language support, runtime/format, parameter count, quantization, file size, licence, source, checksum, recommended RAM, context limit and compatibility status.
2. Installed: downloaded/imported models with Ready / Not verified / Incompatible / Missing / Error states; actions Load, Unload, Set default, Details and Delete.
3. Downloads: queued, active, paused, verifying, failed and completed transfers with progress, speed, remaining bytes, pause/resume/cancel/retry.
4. Runtime: runtime availability/version, active model, estimated memory, available storage, CPU/GPU backend status and diagnostics.

Model details must show provenance, model card, licence, exact artifact filename, expected SHA-256, size, runtime requirements and a clear warning before large downloads. Never label a model "compatible" based only on its extension or parameter count.

## Runtime strategy

Introduce a runtime abstraction, not a UI dependency on a specific inference SDK:

- LocalModelRuntime: runtimeId, supportedFormats, inspectArtifact(), load(), generate(), cancel(), unload(), runtimeInfo().
- RuntimeRegistry: selects a runtime only after artifact metadata and runtime validation.
- LiteRtLmRuntimeAdapter: use the existing LiteRT-LM dependency only for model artifacts and APIs confirmed supported by the pinned library version.
- GgufRuntimeAdapter: optional follow-up adapter for a separately integrated Android llama.cpp-compatible runtime. Do not claim GGUF runs through LiteRT-LM. Add only after ABI, licensing, model compatibility and APK-size impact are verified.
- Unsupported formats remain importable as files only if desired, but must be marked Not runnable; do not silently route them to another runtime.

The runtime must be loaded lazily. Only one large model should be loaded by default. Unload on explicit request, memory pressure, app background policy or provider switch where safe. Never kill an active generation without cancellation and state reconciliation.

## Data model

Persist metadata and lifecycle state in Room; persist small user preferences in DataStore.

LocalModelEntity:
- id (stable UUID)
- displayName, publisher, modelId, revision
- artifactUri or app-private relative path (never persist an ephemeral SAF grant as the only copy)
- artifactFileName, format, runtimeId, quantization, parameterCount
- fileSizeBytes, sha256, licenceId, sourceUrl, modelCardUrl
- status, downloadId, verifiedAt, installedAt, lastUsedAt
- userSelectedDefault, compatibilityJson, failureCode, failureMessage

ModelDownloadEntity:
- id, modelId, sourceUrl, destinationPath
- expectedBytes, downloadedBytes, expectedSha256
- state, etag, lastModified, retryCount, createdAt, updatedAt
- unique work ID and error details

Keep large artifacts outside Room. Use app-private storage for managed downloads/import copies. Use SAF for user-selected source files and optional export; handle revocable URI grants correctly.

## Download and install pipeline

State machine:
QUEUED → DOWNLOADING ↔ PAUSED → VERIFYING → INSPECTING → READY
Any stage may transition to FAILED or CANCELLED. A failed checksum must never transition to READY.

Implementation:
1. User selects Download and confirms storage/network requirements.
2. WorkManager runs a foreground-capable download worker when required by Android policy; user sees a persistent notification for long transfers.
3. Use HTTPS, bounded redirects, timeouts, streaming writes and temporary .part files.
4. Support HTTP Range resume only when server advertises byte-range support and validators (ETag / Last-Modified) match. Otherwise restart safely.
5. Enforce expected size and a configurable maximum download size; check free space before starting and reserve headroom for temporary + final files.
6. On completion, fsync/close, verify exact byte count and SHA-256 from trusted catalogue metadata.
7. Atomically rename the verified temporary file into the managed model directory.
8. Inspect format, metadata and runtime support; run a safe load probe if appropriate.
9. Register as READY only after all checks succeed.
10. Never execute model files as code. Do not accept arbitrary runtime libraries or shell commands from a catalogue.

For catalogue entries, use a curated manifest controlled by PDA with pinned revisions and SHA-256. If using Hugging Face, resolve a pinned revision and exact artifact file; do not scrape arbitrary search results into a trusted catalogue. Display the model's original licence and source.

## Import pipeline

Use Android Storage Access Framework ACTION_OPEN_DOCUMENT with an explicit supported file filter. Copy the chosen artifact into managed app-private storage using streaming I/O, show progress, check available storage, calculate SHA-256, inspect format and runtime support, then register it. Do not request broad storage permission. Preserve original file and report errors without deleting it.

## Compatibility and device safeguards

Build DeviceCapabilityInspector using ActivityManager.MemoryInfo, StatFs, ABI list, Android version and runtime capabilities. Distinguish:
- physical RAM (device property where available),
- currently available RAM,
- app memory class / largeHeap limit,
- free internal storage,
- model file size,
- estimated runtime memory (weights + KV cache + runtime overhead).

Never infer RAM fit from file size alone. Show estimates as estimates. Use conservative thresholds and reject or warn when insufficient. On the user's Galaxy A25 configuration (6 GB RAM), start with small quantized models and benchmark; do not promise that a particular model will run until tested on-device. Do not download multi-GB models automatically.

Provide settings for maximum context length and generation token budget. Prefer CPU as a reliable baseline; expose GPU/NPU only when the selected runtime reports support and a successful capability check. Handle thermal throttling and low-memory callbacks.

## AiRouter integration

Add a Local provider implementation behind the existing AiRouter contract. The router should:
- expose Local as a provider without API credentials;
- check that a READY model and compatible runtime exist;
- load lazily before generation;
- stream tokens into the existing UI contract;
- propagate cancellation and errors;
- respect Local Private Mode, Dedicated Offline Mode and Master External Lockdown;
- never fall back to cloud silently.

If no local model is ready, show an actionable empty state: Download a model / Import model / Choose cloud provider. Cloud providers remain opt-in and unchanged.

## Security and privacy

- Keep model files in app-private storage by default.
- Use HTTPS only; verify SHA-256 against trusted manifest metadata.
- Do not store API keys for local models.
- Do not send prompts, files or telemetry to model publishers.
- Make any catalogue refresh network-only and separate from local inference.
- Sanitize filenames and reject path traversal.
- Avoid arbitrary code loading and untrusted plugin execution.
- Explain that imported model weights are data, but model output is untrusted.
- Respect Android scoped storage and SAF; no broad file permission.
- Record local model lifecycle actions in the existing audit system where appropriate, without logging prompt contents.

## Error handling

Provide distinct, actionable errors: no space, network unavailable, HTTP failure, server does not support resume, checksum mismatch, unsupported format, runtime missing, ABI mismatch, insufficient memory, load failure, cancelled, file permission revoked, model missing/corrupt and licence/source unavailable.

A corrupt or checksum-failed artifact must be quarantined or deleted only after user confirmation; never mark it READY.

## Testing and acceptance criteria

Unit tests:
- download state transitions and idempotency;
- range-resume validator handling;
- checksum success/failure;
- size and storage checks;
- filename/path validation;
- format/runtime selection;
- model default selection and deletion constraints;
- router no-silent-cloud-fallback behavior;
- cancellation propagation.

Robolectric/instrumented tests:
- SAF import flow and revoked URI grant;
- WorkManager pause/resume/retry/reboot recovery;
- low-storage and low-memory behavior;
- app process death during download;
- runtime load/unload and generation cancellation.

Device acceptance on Galaxy A25:
- import a known compatible small model;
- download and resume a known compatible model over HTTPS;
- verify checksum and reject a deliberately wrong checksum;
- load, generate, cancel, unload and reload;
- demonstrate offline generation after download;
- confirm no API key is requested;
- record actual RAM, latency, thermal and battery observations;
- confirm existing cloud provider and offline command paths remain functional.

## Suggested implementation phases

Phase 0 — Audit existing AiRouter, offline model inspector, Room schema, WorkManager and LiteRT-LM API. Confirm supported model artifact format from the exact pinned dependency.
Phase 1 — Add Room entities/DAO, repository, manifest schema, device capability inspector and runtime interfaces.
Phase 2 — Add download worker, pause/resume, checksum verification, import and installed-model management.
Phase 3 — Add LiteRT-LM adapter for a verified supported artifact and connect it to AiRouter.
Phase 4 — Add Compose screens, empty/error states, accessibility and progress notifications.
Phase 5 — Add GGUF runtime adapter only after choosing and validating an Android-compatible runtime.
Phase 6 — Run tests, build APK and validate on the actual Galaxy A25.

## Definition of done

A user can open PDA → Settings → AI Models, discover a verified catalogue item or import a local model file, download/import it with progress, verify it, see truthful compatibility information, load it, select it as the local default, chat offline without an API key, unload it, and delete it. Existing PDA features and provider behavior remain intact.
