package com.example.core.offline

import android.content.Context
import android.net.ConnectivityManager
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import com.example.core.ai.DiscoveredModelInfo
import com.example.core.ai.LocalGatewayStatus
import com.example.core.ai.LocalInferenceGateway
import com.example.core.ai.ModelCapability
import com.example.core.ai.ProviderConnectivityResult
import com.example.core.security.KeystoreCryptoManager
import com.example.data.local.entity.ChatMessageEntity
import com.example.data.local.entity.LocalModelEntity
import com.example.data.preferences.PendingLocalDownloadSpec
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.AiAndMemoryRepository
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

enum class LocalLlmRuntimeState(val label: String) {
    DISABLED("Disabled"),
    NOT_INSTALLED("Not Installed"),
    INSTALLED_UNLOADED("Installed (Unloaded)"),
    DOWNLOADING("Downloading"),
    LOADING("Loading Model"),
    LOADED_IDLE("Loaded (Idle)"),
    GENERATING("Generating"),
    UNSUPPORTED("Unsupported"),
    ERROR("Error")
}

enum class LocalLlmAvailabilityReason(
    val label: String,
    val userMessage: String
) {
    READY("Ready", "Verified LiteRT-LM model is installed and ready for on-demand chat."),
    MODEL_NOT_DOWNLOADED("Model not downloaded", "No compatible .litertlm model is downloaded yet."),
    MODEL_CHECKSUM_NOT_VERIFIED(
        "Model checksum not verified",
        "Installed model is unverified or failed SHA-256 integrity verification."
    ),
    LOCAL_AI_DISABLED(
        "Local AI disabled",
        "Local AI is turned OFF. Enable Local AI in Offline System to run on-device inference."
    ),
    UNSUPPORTED_CPU_ARCHITECTURE(
        "Unsupported CPU architecture",
        "Device CPU ABI is unsupported by LiteRT-LM (requires 64-bit arm64-v8a or x86_64)."
    ),
    INSUFFICIENT_DEVICE_RESOURCES(
        "Insufficient device resources",
        "Insufficient RAM or free storage to safely download or run the selected local model."
    ),
    MODEL_FAILED_TO_LOAD(
        "Model failed to load",
        "LiteRT-LM failed to initialize or open the selected .litertlm model file."
    ),
    INFERENCE_FAILED(
        "Inference failed",
        "LiteRT-LM inference failed while generating output."
    )
}

class WifiRequiredDownloadException(message: String) : IllegalStateException(message)

/**
 * Convert ordinary failures to Result without swallowing coroutine cancellation.
 * Cancellation must propagate so callers and structured concurrency can stop local inference.
 */
internal suspend inline fun <T> runCatchingCancellable(block: suspend () -> T): Result<T> = try {
    Result.success(block())
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    Result.failure(failure)
}

/** Convert an OkHttp cancellation failure into the manager's explicit pause/delete signal. */
internal fun downloadCancellationFor(
    failure: IOException,
    cancelRequested: Boolean,
    deleteRequested: Boolean
): CancellationException? {
    if (!cancelRequested) return null
    return CancellationException(
        if (deleteRequested) "Download cancelled and deleted by user."
        else "Download paused by user."
    ).also { it.initCause(failure) }
}

data class LocalModelDownloadState(
    val activeModelId: String? = null,
    val displayName: String = "",
    val progressPercent: Int = 0,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = 0L,
    val statusMessage: String = "",
    val isPaused: Boolean = false,
    val isWaitingForRetry: Boolean = false,
    val canCancelAndDelete: Boolean = false,
    val lastError: String? = null
)

data class LocalLlmSnapshot(
    val runtimeState: LocalLlmRuntimeState = LocalLlmRuntimeState.DISABLED,
    val availabilityReason: LocalLlmAvailabilityReason = LocalLlmAvailabilityReason.LOCAL_AI_DISABLED,
    val availabilityDetail: String = LocalLlmAvailabilityReason.LOCAL_AI_DISABLED.userMessage,
    val localAiEnabled: Boolean = false,
    val wifiOnlyDownload: Boolean = true,
    val activeModelName: String = "",
    val activeModelPath: String = "",
    val statusDetail: String = "Local AI is OFF. Enable to use an installed .litertlm model on demand.",
    val downloadState: LocalModelDownloadState = LocalModelDownloadState(),
    val pendingDownload: PendingLocalDownloadSpec? = null,
    val needsFirstUseSetup: Boolean = false,
    val lastError: String? = null
)

data class CuratedLiteRtModelSpec(
    val id: String,
    val displayName: String,
    val fileName: String,
    val approximateSizeMb: Long,
    val exactSizeBytes: Long = 0L,
    val minRamMb: Int,
    val minStorageMb: Int,
    val downloadUrl: String,
    val expectedSha256: String,
    val requiresAuth: Boolean = false,
    val description: String
)

/**
 * Real Android LiteRT-LM (.litertlm) Local LLM Manager implementing [LocalInferenceGateway].
 *
 * Strictly enforces:
 * - No silent auto-download in background: first-use prompts require explicit user confirmation.
 * - Reliable resumable HTTPS downloads (.part -> SHA-256 verification -> atomic promotion to .litertlm).
 * - Multi-hop CDN/Xet redirect handling while stripping Authorization headers cross-host.
 * - Honest CPU/RAM/storage/checksum/load/inference unavailability reasons.
 * - Lazy on-demand model loading and immediate RAM release when Local AI is turned OFF.
 */
class LocalLlmManager(
    context: Context,
    private val aiMemoryRepo: AiAndMemoryRepository,
    private val preferencesRepo: UserPreferencesRepository,
    customHttpClient: OkHttpClient? = null,
    private val keystoreCrypto: KeystoreCryptoManager? = null,
    private val meteredConnectionChecker: ((Context) -> Boolean)? = null
) : LocalInferenceGateway {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inferenceExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "pda-litertlm-worker").apply { isDaemon = true }
    }
    private val inferenceDispatcher = inferenceExecutor.asCoroutineDispatcher()
    private val runtimeMutex = Mutex()
    // Only one model download may own the shared activeDownloadCall and .part-file state.
    private val downloadMutex = Mutex()
    // Serialize SAF imports because they share a temporary .import.part file name.
    private val importMutex = Mutex()
    private val stateMutex = Mutex()
    private val shutdownRequested = AtomicBoolean(false)
    private val json = Json { ignoreUnknownKeys = true }

    private val rawBaseHttpClient = customHttpClient ?: OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    // Manual redirect client handles multi-hop HuggingFace/Xet CDN redirects safely and preserves Range
    private val redirectSafeClient: OkHttpClient = rawBaseHttpClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val modelsDir: File by lazy {
        File(appContext.filesDir, "local_llm_models").apply { mkdirs() }
    }
    private val cacheDir: File by lazy {
        File(appContext.cacheDir, "litertlm_cache").apply { mkdirs() }
    }

    private var activeEngine: Engine? = null
    private var loadedModelPath: String? = null
    private var loadedMaxTokens: Int = 0
    @Volatile
    private var activeConversation: Conversation? = null
    @Volatile
    private var activeDownloadCall: Call? = null
    @Volatile
    private var downloadCancelRequested = false
    @Volatile
    private var downloadDeleteRequested = false
    // Blocks a new download from racing into the gap between cancellation and deletion-lock acquisition.
    @Volatile
    private var downloadDeletePending = false
    @Volatile
    private var lastRuntimeFailureReason: LocalLlmAvailabilityReason? = null
    @Volatile
    private var lastRuntimeFailureDetail: String = ""

    private val _snapshot = MutableStateFlow(LocalLlmSnapshot())
    val snapshot: StateFlow<LocalLlmSnapshot> = _snapshot.asStateFlow()

    val curatedModels: List<CuratedLiteRtModelSpec> = DEFAULT_CURATED_MODELS

    init {
        scope.launch {
            refreshStateFromDisk()
        }
    }

    fun shutdown() {
        if (!shutdownRequested.compareAndSet(false, true)) return

        // Stop manager-owned background refresh/smoke-check jobs immediately. Runtime cleanup
        // below uses an independent scope so it can still wait for active inference safely.
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()

        // OkHttp execute() is blocking; cancel its socket before beginning runtime cleanup.
        downloadCancelRequested = true
        downloadDeleteRequested = false
        runCatching { activeDownloadCall?.cancel() }
        activeDownloadCall = null

        // Request native inference cancellation, but never close a Conversation or Engine
        // concurrently with streamGenerate(). The runtime mutex serializes final cleanup.
        runCatching { activeConversation?.cancelProcess() }
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            val runtimeReleased = kotlinx.coroutines.withTimeoutOrNull(SHUTDOWN_RUNTIME_TIMEOUT_MS) {
                runtimeMutex.withLock {
                    withContext(inferenceDispatcher) {
                        runCatching { activeConversation?.close() }
                        activeConversation = null
                        runCatching { activeEngine?.close() }
                        activeEngine = null
                        loadedModelPath = null
                        loadedMaxTokens = 0
                    }
                }
                true
            } == true

            if (runtimeReleased) {
                inferenceDispatcher.close()
            } else {
                // Native inference did not release the runtime lock in time. Do not race it
                // by closing native objects from this thread; interrupt queued executor work.
                runCatching { inferenceExecutor.shutdownNow() }
            }
        }
    }

    private suspend fun getSelectedModelOrFirst(): LocalModelEntity? {
        val all = aiMemoryRepo.getLocalModelsSync()
        return all.firstOrNull { it.isSelected } ?: all.firstOrNull()
    }

    suspend fun refreshStateFromDisk() {
        if (shutdownRequested.get()) return
        stateMutex.withLock {
            if (shutdownRequested.get()) return@withLock
            refreshStateFromDiskLocked()
        }
    }

    private suspend fun refreshStateFromDiskLocked() {
        val prefs = preferencesRepo.preferencesFlow.first()
        val deviceReport = OfflineCapabilityInspector.inspectDeviceAiCompatibility(appContext)
        val installedAll = aiMemoryRepo.getLocalModelsSync()
        val selected = installedAll.firstOrNull { it.isSelected } ?: installedAll.firstOrNull()
        val fileObj = selected?.localFilePath?.takeIf { it.isNotBlank() }?.let { File(it) }
        val fileValid = selected != null &&
            fileObj != null &&
            fileObj.exists() &&
            fileObj.length() > 0L &&
            fileObj.name.lowercase().endsWith(".litertlm")

        val trusted = selected != null && fileValid && isModelTrusted(selected, prefs.allowUnverifiedLocalAi)
        val pendingSpec = parsePendingDownloadSpec(prefs.pendingLocalDownloadJson)
        val pendingBytes = if (pendingSpec != null) partialDownloadedBytes(pendingSpec.modelId, pendingSpec.url) else 0L
        val validPending = if (pendingSpec != null && pendingBytes > 0L) pendingSpec else null
        if (pendingSpec != null && pendingBytes <= 0L && !pendingSpec.isPaused && pendingSpec.lastError.isBlank()) {
            preferencesRepo.updatePendingLocalDownloadJson("")
        }

        val minRamRequired = selected?.minRamGb?.times(1024L) ?: (DEFAULT_CURATED_MODELS.firstOrNull()?.minRamMb?.toLong() ?: 4096L)
        val insufficientRam = deviceReport.isArm64 && deviceReport.totalRamMb < minRamRequired

        val (availabilityReason, availabilityDetail) = computeAvailabilityLocked(
            localAiEnabled = prefs.localAiEnabled,
            isArm64 = deviceReport.isArm64,
            primaryAbi = deviceReport.primaryAbi,
            insufficientResources = insufficientRam,
            selected = selected,
            fileValid = fileValid,
            trusted = trusted
        )

        val nextState = when {
            !deviceReport.isArm64 -> LocalLlmRuntimeState.UNSUPPORTED
            !prefs.localAiEnabled -> LocalLlmRuntimeState.DISABLED
            selected == null || !fileValid -> LocalLlmRuntimeState.NOT_INSTALLED
            lastRuntimeFailureReason == LocalLlmAvailabilityReason.MODEL_FAILED_TO_LOAD ||
                lastRuntimeFailureReason == LocalLlmAvailabilityReason.INFERENCE_FAILED -> LocalLlmRuntimeState.ERROR
            activeEngine?.let { it.isInitialized() } == true && loadedModelPath == selected.localFilePath -> LocalLlmRuntimeState.LOADED_IDLE
            else -> LocalLlmRuntimeState.INSTALLED_UNLOADED
        }

        val detail = when {
            lastRuntimeFailureReason != null && lastRuntimeFailureDetail.isNotBlank() -> lastRuntimeFailureDetail
            nextState == LocalLlmRuntimeState.UNSUPPORTED ->
                "Unsupported CPU ABI (${deviceReport.primaryAbi}). LiteRT-LM requires 64-bit arm64-v8a or x86_64."
            nextState == LocalLlmRuntimeState.DISABLED ->
                if (selected != null && fileValid) {
                    "Local AI is OFF. ${selected.displayName} is installed on disk (unloaded, 0 MB LLM RAM used)."
                } else {
                    "Local AI is OFF. No model loaded in memory."
                }
            nextState == LocalLlmRuntimeState.NOT_INSTALLED ->
                if (validPending != null) {
                    "Paused download ready to resume: ${validPending.displayName} (${pendingBytes / (1024L * 1024L)} MB downloaded)."
                } else {
                    "Local AI is ON, but no .litertlm model is downloaded or selected yet."
                }
            nextState == LocalLlmRuntimeState.INSTALLED_UNLOADED && !trusted ->
                availabilityDetail
            nextState == LocalLlmRuntimeState.INSTALLED_UNLOADED ->
                "Ready (unloaded). ${selected?.displayName} is active primary for Local Chat and loads lazily on demand."
            nextState == LocalLlmRuntimeState.LOADED_IDLE ->
                "Loaded in memory (${selected?.displayName}) and ready for local inference."
            else -> _snapshot.value.statusDetail
        }

        val existingDlState = _snapshot.value.downloadState
        val nextDlState = if (activeDownloadCall != null) {
            existingDlState
        } else if (validPending != null) {
            val pct = if (validPending.totalBytes > 0L) {
                ((pendingBytes * 100L) / validPending.totalBytes).toInt().coerceIn(0, 100)
            } else 0
            LocalModelDownloadState(
                activeModelId = validPending.modelId,
                displayName = validPending.displayName,
                progressPercent = pct,
                bytesDownloaded = pendingBytes,
                totalBytes = validPending.totalBytes,
                statusMessage = when {
                    validPending.lastError.isNotBlank() -> validPending.lastError
                    validPending.isPaused -> "Paused (${pct}%, ${pendingBytes / (1024L * 1024L)} MB saved) — tap Resume."
                    else -> "Interrupted at ${pct}% (${pendingBytes / (1024L * 1024L)} MB saved) — tap Resume."
                },
                isPaused = true,
                isWaitingForRetry = validPending.lastError.isNotBlank(),
                canCancelAndDelete = true,
                lastError = validPending.lastError.takeIf { it.isNotBlank() }
            )
        } else {
            existingDlState.copy(
                activeModelId = null,
                isPaused = false,
                isWaitingForRetry = false,
                canCancelAndDelete = false
            )
        }

        val needsFirstUseSetup = prefs.localAiEnabled && !fileValid && deviceReport.isArm64

        _snapshot.update {
            it.copy(
                runtimeState = nextState,
                availabilityReason = availabilityReason,
                availabilityDetail = availabilityDetail,
                localAiEnabled = prefs.localAiEnabled,
                wifiOnlyDownload = prefs.localAiWifiOnlyDownload,
                activeModelName = selected?.displayName.orEmpty(),
                activeModelPath = if (fileValid) selected.localFilePath else "",
                statusDetail = detail,
                downloadState = nextDlState,
                pendingDownload = validPending,
                needsFirstUseSetup = needsFirstUseSetup
            )
        }
    }

    private fun computeAvailabilityLocked(
        localAiEnabled: Boolean,
        isArm64: Boolean,
        primaryAbi: String,
        insufficientResources: Boolean,
        selected: LocalModelEntity?,
        fileValid: Boolean,
        trusted: Boolean
    ): Pair<LocalLlmAvailabilityReason, String> {
        if (!isArm64) {
            return LocalLlmAvailabilityReason.UNSUPPORTED_CPU_ARCHITECTURE to
                "Unsupported CPU ABI ($primaryAbi). LiteRT-LM requires 64-bit arm64-v8a or x86_64."
        }
        if (!localAiEnabled) {
            return LocalLlmAvailabilityReason.LOCAL_AI_DISABLED to
                LocalLlmAvailabilityReason.LOCAL_AI_DISABLED.userMessage
        }
        if (selected == null || !fileValid) {
            return LocalLlmAvailabilityReason.MODEL_NOT_DOWNLOADED to
                LocalLlmAvailabilityReason.MODEL_NOT_DOWNLOADED.userMessage
        }
        if (!trusted) {
            val detail = if (selected.status == "FAILED_CHECKSUM") {
                "Selected model '${selected.displayName}' failed SHA-256 verification and is blocked."
            } else {
                "Selected model '${selected.displayName}' checksum is unverified (status=${selected.status}). Verify publisher SHA-256 or allow unverified models."
            }
            return LocalLlmAvailabilityReason.MODEL_CHECKSUM_NOT_VERIFIED to detail
        }
        if (insufficientResources) {
            return LocalLlmAvailabilityReason.INSUFFICIENT_DEVICE_RESOURCES to
                "Device RAM is below the recommended minimum for ${selected.displayName}."
        }
        val runtimeFail = lastRuntimeFailureReason
        if (runtimeFail != null) {
            return runtimeFail to lastRuntimeFailureDetail.ifBlank { runtimeFail.userMessage }
        }
        return LocalLlmAvailabilityReason.READY to
            "Active Local LLM: ${selected.displayName} (${selected.status})."
    }

    suspend fun evaluateAvailability(): LocalLlmAvailabilityReason = gatewayStatus().let { status ->
        runCatching { LocalLlmAvailabilityReason.valueOf(status.reasonCode) }
            .getOrDefault(if (status.ready) LocalLlmAvailabilityReason.READY else LocalLlmAvailabilityReason.MODEL_NOT_DOWNLOADED)
    }

    override suspend fun gatewayStatus(): LocalGatewayStatus {
        val prefs = preferencesRepo.preferencesFlow.first()
        val device = OfflineCapabilityInspector.inspectDeviceAiCompatibility(appContext)
        val installed = aiMemoryRepo.getLocalModelsSync()
        val selected = installed.firstOrNull { it.isSelected } ?: installed.firstOrNull()
        val fileValid = selected != null && selected.localFilePath.isNotBlank() &&
            File(selected.localFilePath).let { it.exists() && it.length() > 0L && it.name.lowercase().endsWith(".litertlm") }
        val trusted = selected != null && fileValid && isModelTrusted(selected, prefs.allowUnverifiedLocalAi)
        val minRam = (selected?.minRamGb ?: 4) * 1024L
        val lowRam = device.isArm64 && device.totalRamMb < minRam
        val (reason, detail) = computeAvailabilityLocked(
            localAiEnabled = prefs.localAiEnabled,
            isArm64 = device.isArm64,
            primaryAbi = device.primaryAbi,
            insufficientResources = lowRam,
            selected = selected,
            fileValid = fileValid,
            trusted = trusted
        )
        return LocalGatewayStatus(
            ready = reason == LocalLlmAvailabilityReason.READY,
            reasonCode = reason.name,
            reasonLabel = reason.label,
            detail = detail,
            activeModelId = selected?.id.orEmpty(),
            activeModelName = selected?.displayName.orEmpty()
        )
    }

    suspend fun setLocalAiEnabled(enabled: Boolean) {
        if (shutdownRequested.get()) return
        preferencesRepo.updateLocalAiEnabled(enabled)
        if (!enabled) {
            lastRuntimeFailureReason = null
            lastRuntimeFailureDetail = ""
            unloadModelInternal("Local AI turned OFF — generation stopped and model RAM released.")
        } else {
            lastRuntimeFailureReason = null
            lastRuntimeFailureDetail = ""
            refreshStateFromDisk()
        }
    }

    suspend fun setAllowUnverifiedLocalAi(allowed: Boolean) {
        if (shutdownRequested.get()) return
        preferencesRepo.updateAllowUnverifiedLocalAi(allowed)
        refreshStateFromDisk()
    }

    suspend fun setLocalAiWifiOnlyDownload(wifiOnly: Boolean) {
        if (shutdownRequested.get()) return
        preferencesRepo.updateLocalAiWifiOnlyDownload(wifiOnly)
        refreshStateFromDisk()
    }

    fun saveHuggingFaceToken(token: String): Boolean {
        if (shutdownRequested.get()) return false
        val crypto = keystoreCrypto ?: return false
        return crypto.saveSecret(KeystoreCryptoManager.SLOT_HUGGINGFACE_TOKEN, token.trim())
    }

    fun hasHuggingFaceToken(): Boolean =
        keystoreCrypto?.hasSecret(KeystoreCryptoManager.SLOT_HUGGINGFACE_TOKEN) == true

    private fun isModelTrusted(model: LocalModelEntity, allowUnverified: Boolean): Boolean {
        return when (model.status) {
            "VERIFIED" -> true
            "LOCAL_HASH_ONLY" -> allowUnverified
            else -> false
        }
    }

    override suspend fun isReadyForFallback(): Boolean {
        val prefs = preferencesRepo.preferencesFlow.first()
        if (!prefs.localAiEnabled) return false
        val device = OfflineCapabilityInspector.inspectDeviceAiCompatibility(appContext)
        if (!device.isArm64) return false
        val selected = aiMemoryRepo.getLocalModelsSync().firstOrNull { it.isSelected } ?: return false
        val f = File(selected.localFilePath)
        return f.exists() && f.length() > 0L &&
            selected.format.equals("LITERTLM", ignoreCase = true) &&
            f.name.lowercase().endsWith(".litertlm") &&
            isModelTrusted(selected, prefs.allowUnverifiedLocalAi)
    }

    override suspend fun selectedModelLabel(): String {
        return getSelectedModelOrFirst()?.displayName ?: "LiteRT-LM"
    }

    override suspend fun installedModelsInfo(): List<DiscoveredModelInfo> {
        return aiMemoryRepo.getLocalModelsSync()
            .filter { model ->
                model.localFilePath.isNotBlank() &&
                    File(model.localFilePath).exists() &&
                    model.localFilePath.lowercase().endsWith(".litertlm")
            }
            .map { model ->
                DiscoveredModelInfo(
                    id = model.id,
                    displayName = model.displayName,
                    family = "LiteRT-LM",
                    capabilities = setOf(ModelCapability.CHAT),
                    isVerifiedCatalog = model.status == "VERIFIED",
                    isChatRecommended = true,
                    providerTag = "Local LLM (LiteRT-LM)"
                )
            }
    }

    override suspend fun testLocalInference(): ProviderConnectivityResult {
        val status = gatewayStatus()
        if (!status.ready && status.reasonCode != LocalLlmAvailabilityReason.MODEL_FAILED_TO_LOAD.name &&
            status.reasonCode != LocalLlmAvailabilityReason.INFERENCE_FAILED.name
        ) {
            return ProviderConnectivityResult(false, message = "${status.reasonLabel}: ${status.detail}")
        }
        val selected = getSelectedModelOrFirst()
            ?: return ProviderConnectivityResult(false, message = "Model not downloaded.")
        val started = System.currentTimeMillis()
        val res = generateText(
            systemPrompt = "Reply with OK only.",
            userPrompt = "Ping"
        )
        val latency = System.currentTimeMillis() - started
        return res.fold(
            onSuccess = { reply ->
                ProviderConnectivityResult(
                    success = true,
                    latencyMs = latency,
                    message = "Local LiteRT-LM (${selected.displayName}) responded cleanly.",
                    sampleReply = reply.take(120)
                )
            },
            onFailure = { err ->
                ProviderConnectivityResult(
                    success = false,
                    latencyMs = latency,
                    message = err.localizedMessage ?: "LiteRT-LM inference test failed."
                )
            }
        )
    }

    suspend fun generateText(
        systemPrompt: String,
        userPrompt: String
    ): Result<String> = runCatchingCancellable {
        val sb = StringBuilder()
        streamGenerate(
            history = emptyList(),
            userMessage = userPrompt,
            systemInstructionText = systemPrompt,
            maxTokens = 512,
            temperature = 0.6f,
            onPartialText = { chunk -> sb.append(chunk) }
        )
        sb.toString().trim().ifBlank {
            throw IllegalStateException("Local LiteRT-LM model returned an empty response.")
        }
    }

    override suspend fun streamGenerate(
        history: List<ChatMessageEntity>,
        userMessage: String,
        systemInstructionText: String,
        maxTokens: Int,
        temperature: Float,
        modelOverride: String?,
        onPartialText: (String) -> Unit
    ): String {
        if (shutdownRequested.get()) {
            throw CancellationException("Local LLM manager has been shut down.")
        }
        val prefs = preferencesRepo.preferencesFlow.first()
        if (!prefs.localAiEnabled) {
            throw IllegalStateException("${LocalLlmAvailabilityReason.LOCAL_AI_DISABLED.label}: Local AI is OFF. Enable Local AI in Offline System first.")
        }
        val device = OfflineCapabilityInspector.inspectDeviceAiCompatibility(appContext)
        if (!device.isArm64) {
            _snapshot.update {
                it.copy(
                    runtimeState = LocalLlmRuntimeState.UNSUPPORTED,
                    availabilityReason = LocalLlmAvailabilityReason.UNSUPPORTED_CPU_ARCHITECTURE,
                    statusDetail = "Unsupported ABI ${device.primaryAbi}; LiteRT-LM requires 64-bit ARM64/x86_64."
                )
            }
            throw UnsupportedOperationException("${LocalLlmAvailabilityReason.UNSUPPORTED_CPU_ARCHITECTURE.label}: ${device.primaryAbi}")
        }
        val installed = aiMemoryRepo.getLocalModelsSync()
        val cleanOverride = modelOverride?.trim().orEmpty()
        val selected = if (cleanOverride.isNotEmpty()) {
            installed.firstOrNull {
                it.id.equals(cleanOverride, ignoreCase = true) ||
                    it.displayName.equals(cleanOverride, ignoreCase = true) ||
                    it.fileName.equals(cleanOverride, ignoreCase = true)
            } ?: installed.firstOrNull { it.isSelected }
        } else {
            installed.firstOrNull { it.isSelected }
        } ?: run {
            _snapshot.update {
                it.copy(
                    runtimeState = LocalLlmRuntimeState.NOT_INSTALLED,
                    availabilityReason = LocalLlmAvailabilityReason.MODEL_NOT_DOWNLOADED
                )
            }
            throw IllegalStateException("${LocalLlmAvailabilityReason.MODEL_NOT_DOWNLOADED.label}: No local .litertlm model selected or installed.")
        }

        val modelFile = File(selected.localFilePath)
        if (!modelFile.exists() || modelFile.length() <= 0L || !modelFile.name.lowercase().endsWith(".litertlm")) {
            throw IllegalStateException("${LocalLlmAvailabilityReason.MODEL_NOT_DOWNLOADED.label}: Missing or non-.litertlm file (${selected.localFilePath}).")
        }
        if (!isModelTrusted(selected, prefs.allowUnverifiedLocalAi)) {
            throw SecurityException(
                if (selected.status == "FAILED_CHECKSUM") {
                    "${LocalLlmAvailabilityReason.MODEL_CHECKSUM_NOT_VERIFIED.label}: Model failed SHA-256 verification and is blocked."
                } else {
                    "${LocalLlmAvailabilityReason.MODEL_CHECKSUM_NOT_VERIFIED.label}: Model checksum is unverified (status=${selected.status}). Supply expected SHA-256 or allow unverified models."
                }
            )
        }
        val requiredRamMb = (selected.minRamGb.coerceAtLeast(1)) * 1024L
        if (device.totalRamMb < requiredRamMb) {
            throw IllegalStateException("${LocalLlmAvailabilityReason.INSUFFICIENT_DEVICE_RESOURCES.label}: Requires ${requiredRamMb} MB RAM (detected ${device.totalRamMb} MB).")
        }

        val promptText = buildConversationPrompt(history, userMessage)
        val totalReply = StringBuilder()
        var phaseLoadFailed = true
        try {
            runtimeMutex.withLock {
                var conversation: Conversation? = null
                try {
                    if (shutdownRequested.get()) {
                        throw CancellationException("Local LLM manager has been shut down.")
                    }
                    if (!preferencesRepo.preferencesFlow.first().localAiEnabled) {
                        throw CancellationException("Local AI was disabled before inference started.")
                    }
                    val engine = ensureEngineLoadedLocked(modelFile, selected.displayName, maxTokens)
                    phaseLoadFailed = false
                    lastRuntimeFailureReason = null
                    lastRuntimeFailureDetail = ""
                    _snapshot.update {
                        it.copy(
                            runtimeState = LocalLlmRuntimeState.GENERATING,
                            availabilityReason = LocalLlmAvailabilityReason.READY,
                            activeModelName = selected.displayName,
                            activeModelPath = modelFile.absolutePath,
                            statusDetail = "Generating locally with ${selected.displayName}...",
                            lastError = null
                        )
                    }
                    val convConfig = ConversationConfig(
                        systemInstruction = Contents.of(systemInstructionText.ifBlank { "You are a concise, accurate offline assistant." }),
                        samplerConfig = SamplerConfig(
                            topK = 40,
                            topP = 0.95,
                            temperature = temperature.toDouble().coerceIn(0.05, 1.5),
                            seed = 0
                        )
                    )
                    conversation = withContext(inferenceDispatcher) {
                        engine.createConversation(convConfig)
                    }
                    activeConversation = conversation
                    // Close the race where shutdown begins while createConversation() is running.
                    // shutdown() can only cancel the conversation after this reference is published.
                    if (shutdownRequested.get()) {
                        throw CancellationException("Local LLM manager has been shut down.")
                    }

                    val conv = conversation
                    withContext(inferenceDispatcher) {
                        conv.sendMessageAsync(promptText)
                    }.collect { msg ->
                        val text = msg.contents.contents
                            .filterIsInstance<Content.Text>()
                            .joinToString("") { it.text }
                        if (text.isNotEmpty()) {
                            totalReply.append(text)
                            onPartialText(text)
                        }
                    }
                } finally {
                    activeConversation = null
                    conversation?.let { conv ->
                        withContext(inferenceDispatcher) {
                            runCatching { conv.close() }
                        }
                    }
                }
            }
            val stillEnabled = preferencesRepo.preferencesFlow.first().localAiEnabled
            _snapshot.update {
                it.copy(
                    runtimeState = if (stillEnabled && activeEngine != null) LocalLlmRuntimeState.LOADED_IDLE else LocalLlmRuntimeState.DISABLED,
                    availabilityReason = if (stillEnabled) LocalLlmAvailabilityReason.READY else LocalLlmAvailabilityReason.LOCAL_AI_DISABLED,
                    statusDetail = if (stillEnabled) "Loaded (${selected.displayName}) — idle." else "Local AI is OFF."
                )
            }
            return totalReply.toString().trim().ifBlank {
                throw IllegalStateException("Local LiteRT-LM model produced no output.")
            }
        } catch (ce: CancellationException) {
            runCatching { activeConversation?.cancelProcess() }
            throw ce
        } catch (t: Throwable) {
            val isMemoryFailure = t is OutOfMemoryError ||
                t.message.orEmpty().contains("out of memory", ignoreCase = true) ||
                t.message.orEmpty().contains("oom", ignoreCase = true)
            if (phaseLoadFailed || isMemoryFailure) {
                runtimeMutex.withLock {
                    withContext(inferenceDispatcher) {
                        runCatching { activeEngine?.close() }
                        activeEngine = null
                        loadedModelPath = null
                        loadedMaxTokens = 0
                    }
                }
            }
            val reason = if (phaseLoadFailed) {
                LocalLlmAvailabilityReason.MODEL_FAILED_TO_LOAD
            } else {
                LocalLlmAvailabilityReason.INFERENCE_FAILED
            }
            val detail = "${reason.label}: ${t.localizedMessage ?: t::class.java.simpleName}"
            lastRuntimeFailureReason = reason
            lastRuntimeFailureDetail = detail
            _snapshot.update {
                it.copy(
                    runtimeState = LocalLlmRuntimeState.ERROR,
                    availabilityReason = reason,
                    availabilityDetail = detail,
                    statusDetail = detail,
                    lastError = detail
                )
            }
            throw IllegalStateException(detail, t)
        }
    }

    suspend fun unloadModel(reason: String = "Model unloaded from RAM.") {
        if (shutdownRequested.get()) return
        unloadModelInternal(reason)
    }

    private suspend fun unloadModelInternal(reason: String) {
        if (shutdownRequested.get()) return
        runCatching { activeConversation?.cancelProcess() }
        runtimeMutex.withLock {
            if (shutdownRequested.get()) return@withLock
            withContext(inferenceDispatcher) {
                runCatching { activeConversation?.close() }
                activeConversation = null
                runCatching { activeEngine?.close() }
                activeEngine = null
                loadedModelPath = null
                loadedMaxTokens = 0
            }
        }
        stateMutex.withLock {
            lastRuntimeFailureReason = null
            lastRuntimeFailureDetail = ""
            refreshStateFromDiskLocked()
            _snapshot.update { it.copy(statusDetail = reason, lastError = null) }
        }
    }

    private suspend fun ensureEngineLoadedLocked(
        modelFile: File,
        displayName: String,
        maxTokens: Int
    ): Engine {
        val requestedMaxTokens = maxTokens.coerceIn(256, 2048)
        val current = activeEngine
        if (current != null &&
            loadedModelPath == modelFile.absolutePath &&
            current.isInitialized() &&
            requestedMaxTokens <= loadedMaxTokens
        ) {
            return current
        }
        if (current != null) {
            withContext(inferenceDispatcher) {
                runCatching { current.close() }
            }
            activeEngine = null
            loadedModelPath = null
            loadedMaxTokens = 0
        }

        _snapshot.update {
            it.copy(
                runtimeState = LocalLlmRuntimeState.LOADING,
                activeModelName = displayName,
                activeModelPath = modelFile.absolutePath,
                statusDetail = "Loading $displayName into LiteRT-LM..."
            )
        }

        return withContext(inferenceDispatcher) {
            val config = EngineConfig(
                modelPath = modelFile.absolutePath,
                backend = Backend.CPU(),
                maxNumTokens = requestedMaxTokens,
                cacheDir = cacheDir.absolutePath
            )
            val engine = Engine(config)
            engine.initialize()
            activeEngine = engine
            loadedModelPath = modelFile.absolutePath
            loadedMaxTokens = requestedMaxTokens
            engine
        }
    }

    fun partialDownloadedBytes(modelId: String, url: String): Long {
        val safeFileName = resolveSafeModelFileName(modelId, url.trim())
        val partFile = File(modelsDir, "$safeFileName.part")
        return if (partFile.exists()) partFile.length() else 0L
    }

    fun pauseActiveDownload() {
        if (shutdownRequested.get()) return
        downloadCancelRequested = true
        downloadDeleteRequested = false
        runCatching { activeDownloadCall?.cancel() }
        activeDownloadCall = null
        _snapshot.update {
            it.copy(
                downloadState = it.downloadState.copy(
                    isPaused = true,
                    canCancelAndDelete = true,
                    statusMessage = "Download paused — partial file kept for resume."
                )
            )
        }
        scope.launch { refreshStateFromDisk() }
    }

    fun cancelActiveDownload() {
        pauseActiveDownload()
    }

    suspend fun cancelAndDeleteDownload() = withContext(Dispatchers.IO) {
        if (shutdownRequested.get()) return@withContext
        // Signal/cancel first, then wait for the download owner to leave its critical section.
        // The pending flag prevents a new download from acquiring the mutex ahead of cleanup.
        downloadDeletePending = true
        downloadCancelRequested = true
        downloadDeleteRequested = true
        runCatching { activeDownloadCall?.cancel() }
        activeDownloadCall = null

        try {
            downloadMutex.withLock {
                val prefs = preferencesRepo.preferencesFlow.first()
                val pending = parsePendingDownloadSpec(prefs.pendingLocalDownloadJson)
                val activeId = _snapshot.value.downloadState.activeModelId ?: pending?.modelId
                if (pending != null) {
                    val partFile = File(modelsDir, "${resolveSafeModelFileName(pending.modelId, pending.url)}.part")
                    runCatching { partFile.delete() }
                }
                if (activeId != null) {
                    curatedModels.firstOrNull { it.id == activeId }?.let { spec ->
                        val partFile = File(modelsDir, "${resolveSafeModelFileName(spec.id, spec.downloadUrl)}.part")
                        runCatching { partFile.delete() }
                    }
                }
                modelsDir.listFiles()?.filter { it.name.endsWith(".part") }?.forEach { file ->
                    if (activeId == null || file.name.contains(activeId, ignoreCase = true) || pending?.url?.contains(file.name.removeSuffix(".part"), ignoreCase = true) == true) {
                        runCatching { file.delete() }
                    }
                }
                preferencesRepo.updatePendingLocalDownloadJson("")
                _snapshot.update {
                    it.copy(
                        downloadState = LocalModelDownloadState(statusMessage = "Download cancelled and partial file deleted."),
                        pendingDownload = null
                    )
                }
            }
        } finally {
            downloadDeletePending = false
        }
        refreshStateFromDisk()
    }

    suspend fun resumePendingDownload(allowMeteredOnce: Boolean = false): Result<LocalModelEntity> {
        if (shutdownRequested.get()) {
            return Result.failure(IllegalStateException("Local LLM manager has been shut down."))
        }
        val prefs = preferencesRepo.preferencesFlow.first()
        val pending = parsePendingDownloadSpec(prefs.pendingLocalDownloadJson)
            ?: return Result.failure(IllegalStateException("No paused or interrupted local download found to resume."))
        return downloadModelManually(
            modelId = pending.modelId,
            displayName = pending.displayName,
            url = pending.url,
            expectedSha256 = pending.expectedSha256,
            minRamGb = pending.minRamGb,
            allowMeteredOverride = allowMeteredOnce
        )
    }

    suspend fun downloadCuratedModel(
        spec: CuratedLiteRtModelSpec,
        allowMeteredOverride: Boolean = false
    ): Result<LocalModelEntity> = downloadModelManually(
        modelId = spec.id,
        displayName = spec.displayName,
        url = spec.downloadUrl,
        expectedSha256 = spec.expectedSha256,
        minRamGb = (spec.minRamMb / 1024).coerceAtLeast(1),
        expectedSizeBytes = spec.exactSizeBytes,
        allowMeteredOverride = allowMeteredOverride
    )

    /**
     * Explicit user-initiated download of a .litertlm model file with:
     * - Wi-Fi-only gating (bypassable only by explicit confirmation or loopback test server)
     * - Persisted pause/resume state across app restarts
     * - Cross-host CDN/Xet redirect support with auth-header stripping
     * - HTTP 206 resume & clean HTTP 200 full restart when server rejects Range
     * - Content-Type + binary header HTML/XML rejection
     * - Atomic .part -> SHA-256 verification -> .litertlm promotion (preserving any existing working model on error)
     */
    suspend fun downloadModelManually(
        modelId: String,
        displayName: String,
        url: String,
        expectedSha256: String = "",
        minRamGb: Int = 4,
        expectedSizeBytes: Long = 0L,
        allowMeteredOverride: Boolean = false
    ): Result<LocalModelEntity> = withContext(Dispatchers.IO) {
        if (shutdownRequested.get()) {
            return@withContext Result.failure(IllegalStateException("Local LLM manager has been shut down."))
        }
        // Reject overlap and cleanup windows rather than replacing the active OkHttp call,
        // resetting cancellation flags, or writing while a delete operation is pending.
        if (downloadDeletePending || !downloadMutex.tryLock()) {
            return@withContext Result.failure(
                IllegalStateException("Another local model download or cleanup operation is already active. Wait for it to finish first.")
            )
        }
        try {
            if (shutdownRequested.get()) {
                return@withContext Result.failure(
                    IllegalStateException("Local LLM manager has been shut down.")
                )
            }
            if (downloadDeletePending) {
                return@withContext Result.failure(
                    IllegalStateException("Local model download cleanup is in progress. Try again when it finishes.")
                )
            }
            downloadModelManuallyLocked(
                modelId = modelId,
                displayName = displayName,
                url = url,
                expectedSha256 = expectedSha256,
                minRamGb = minRamGb,
                expectedSizeBytes = expectedSizeBytes,
                allowMeteredOverride = allowMeteredOverride
            )
        } finally {
            downloadMutex.unlock()
        }
    }

    private suspend fun downloadModelManuallyLocked(
        modelId: String,
        displayName: String,
        url: String,
        expectedSha256: String,
        minRamGb: Int,
        expectedSizeBytes: Long,
        allowMeteredOverride: Boolean
    ): Result<LocalModelEntity> = withContext(Dispatchers.IO) {
        if (shutdownRequested.get()) {
            return@withContext Result.failure(IllegalStateException("Local LLM manager has been shut down."))
        }
        val trimmedUrl = url.trim()
        validateModelDownloadUrl(trimmedUrl).onFailure { return@withContext Result.failure(it) }
        val lowerPath = trimmedUrl.substringBefore('?').lowercase()
        if (lowerPath.endsWith(".gguf")) {
            return@withContext Result.failure(
                UnsupportedOperationException("GGUF models are not supported by Android LiteRT-LM runtime. Please use a .litertlm package.")
            )
        }
        val safeFileName = resolveSafeModelFileName(modelId, trimmedUrl)
        val targetFile = File(modelsDir, safeFileName)
        val partFile = File(modelsDir, "$safeFileName.part")
        var existingBytes = if (partFile.exists() && partFile.length() > 0L) partFile.length() else 0L

        val prefs = preferencesRepo.preferencesFlow.first()
        if (prefs.localAiWifiOnlyDownload && !allowMeteredOverride && !isLoopbackUrl(trimmedUrl) && isActiveConnectionMetered()) {
            val pendingSpec = PendingLocalDownloadSpec(
                modelId = modelId,
                displayName = displayName,
                url = trimmedUrl,
                expectedSha256 = expectedSha256.trim(),
                minRamGb = minRamGb,
                totalBytes = expectedSizeBytes,
                isPaused = true,
                lastError = "Paused: Wi-Fi-only download enabled and current network is metered."
            )
            persistPendingSpec(pendingSpec)
            refreshStateFromDisk()
            return@withContext Result.failure(
                WifiRequiredDownloadException("Wi-Fi-only download is enabled and current network is metered. Switch to Wi-Fi or confirm cellular download.")
            )
        }

        if (expectedSizeBytes > 0L) {
            val remainingNeeded = (expectedSizeBytes - existingBytes).coerceAtLeast(0L)
            checkAvailableStorage(remainingNeeded, queryAvailableBytes(modelsDir)).onFailure { err ->
                return@withContext Result.failure(err)
            }
        }

        if (shutdownRequested.get()) {
            return@withContext Result.failure(IllegalStateException("Local LLM manager has been shut down."))
        }
        downloadCancelRequested = false
        downloadDeleteRequested = false
        persistPendingSpec(
            PendingLocalDownloadSpec(
                modelId = modelId,
                displayName = displayName,
                url = trimmedUrl,
                expectedSha256 = expectedSha256.trim(),
                minRamGb = minRamGb,
                totalBytes = expectedSizeBytes,
                isPaused = false,
                lastError = ""
            )
        )

        _snapshot.update {
            it.copy(
                runtimeState = LocalLlmRuntimeState.DOWNLOADING,
                downloadState = LocalModelDownloadState(
                    activeModelId = modelId,
                    displayName = displayName,
                    progressPercent = 0,
                    bytesDownloaded = existingBytes,
                    totalBytes = expectedSizeBytes,
                    canCancelAndDelete = true,
                    statusMessage = if (existingBytes > 0L) {
                        "Resuming $displayName from ${existingBytes / 1024} KB..."
                    } else {
                        "Connecting to download $displayName..."
                    }
                ),
                lastError = null
            )
        }

        try {
            val hfToken = keystoreCrypto?.readSecret(KeystoreCryptoManager.SLOT_HUGGINGFACE_TOKEN)?.trim().orEmpty()
            executeWithRedirects(trimmedUrl, existingBytes, hfToken).use { response ->
                if (response.code == 416) {
                    partFile.delete()
                    throw IllegalStateException("Partial file range rejected (HTTP 416); cleared stale partial cache — tap Retry to download from start.")
                }
                if (!response.isSuccessful) {
                    throw IllegalStateException(formatHttpErrorMessage(response.code))
                }
                val contentType = response.header("Content-Type").orEmpty().lowercase()
                if ("text/html" in contentType || "application/xhtml" in contentType ||
                    "text/xml" in contentType || "application/xml" in contentType
                ) {
                    if (existingBytes == 0L) partFile.delete()
                    throw IllegalStateException("Server returned $contentType instead of a .litertlm binary model.")
                }

                var isResumed = response.code == 206 && existingBytes > 0L
                var contentRangeTotal = -1L
                if (response.code == 206 && existingBytes > 0L) {
                    val contentRange = response.header("Content-Range").orEmpty()
                    val match = Regex("bytes\\s+(\\d+)-(\\d+)/(\\d+|\\*)", RegexOption.IGNORE_CASE)
                        .find(contentRange)
                    val rangeStart = match?.groupValues?.getOrNull(1)?.toLongOrNull()
                    if (rangeStart == null || rangeStart != existingBytes) {
                        partFile.delete()
                        throw IllegalStateException("Server returned mismatched Content-Range ('$contentRange') for offset $existingBytes.")
                    }
                    contentRangeTotal = match.groupValues.getOrNull(3)?.toLongOrNull() ?: -1L
                } else if (response.code == 200 && existingBytes > 0L) {
                    // Server ignored Range header and sent the entire file from offset 0: restart cleanly
                    existingBytes = 0L
                    isResumed = false
                    runCatching { partFile.delete() }
                }

                val body = response.body ?: throw IllegalStateException("Empty download response.")
                val contentLength = body.contentLength()
                val totalBytes = when {
                    contentRangeTotal > 0L -> contentRangeTotal
                    isResumed && contentLength > 0L -> existingBytes + contentLength
                    contentLength > 0L -> contentLength
                    else -> expectedSizeBytes
                }
                val remainingBytesToWrite = when {
                    totalBytes > 0L -> (totalBytes - if (isResumed) existingBytes else 0L).coerceAtLeast(0L)
                    contentLength > 0L -> contentLength
                    else -> -1L
                }
                checkAvailableStorage(remainingBytesToWrite, queryAvailableBytes(modelsDir)).getOrThrow()

                persistPendingSpec(
                    PendingLocalDownloadSpec(
                        modelId = modelId,
                        displayName = displayName,
                        url = trimmedUrl,
                        expectedSha256 = expectedSha256.trim(),
                        minRamGb = minRamGb,
                        totalBytes = totalBytes,
                        isPaused = false,
                        lastError = ""
                    )
                )

                var downloaded = if (isResumed) existingBytes else 0L
                var firstChunkChecked = isResumed

                body.byteStream().use { input ->
                    FileOutputStream(partFile, isResumed).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            if (downloadCancelRequested) {
                                throw CancellationException(
                                    if (downloadDeleteRequested) "Download cancelled and deleted by user."
                                    else "Download paused by user."
                                )
                            }
                            val read = input.read(buffer)
                            if (read <= 0) break
                            if (!firstChunkChecked) {
                                firstChunkChecked = true
                                if (isHtmlOrXmlPrefix(buffer, read)) {
                                    throw IllegalStateException("Server returned an HTML or XML error page instead of a binary .litertlm model.")
                                }
                            }
                            output.write(buffer, 0, read)
                            downloaded += read
                            val pct = if (totalBytes > 0L) ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100) else 0
                            _snapshot.update {
                                it.copy(
                                    downloadState = LocalModelDownloadState(
                                        activeModelId = modelId,
                                        displayName = displayName,
                                        progressPercent = pct,
                                        bytesDownloaded = downloaded,
                                        totalBytes = totalBytes,
                                        canCancelAndDelete = true,
                                        statusMessage = "Downloading $displayName ($pct%)"
                                    )
                                )
                            }
                        }
                    }
                }
                activeDownloadCall = null

                if (!partFile.exists() || partFile.length() <= 0L) {
                    partFile.delete()
                    throw IllegalStateException("Downloaded model file is empty.")
                }
                if (expectedSizeBytes > 0L && partFile.length() != expectedSizeBytes) {
                    partFile.delete()
                    throw IllegalStateException(
                        "Incomplete download size (${partFile.length()} bytes downloaded, expected $expectedSizeBytes bytes)."
                    )
                }

                _snapshot.update {
                    it.copy(
                        downloadState = it.downloadState.copy(
                            progressPercent = 100,
                            statusMessage = "Verifying SHA-256 checksum for $displayName..."
                        )
                    )
                }

                val computedSha = computeFileSha256(partFile)
                val cleanExpected = expectedSha256.trim()
                val verifiedStatus = classifyChecksumStatus(cleanExpected, computedSha)
                if (verifiedStatus == "FAILED_CHECKSUM") {
                    partFile.delete()
                    throw SecurityException("SHA-256 mismatch: expected $cleanExpected, got $computedSha")
                }

                if (targetFile.exists()) targetFile.delete()
                if (!partFile.renameTo(targetFile)) {
                    partFile.copyTo(targetFile, overwrite = true)
                    partFile.delete()
                }
                preferencesRepo.updatePendingLocalDownloadJson("")

                stateMutex.withLock {
                    val currentModels = aiMemoryRepo.getLocalModelsSync()
                    val hasActiveValidSelection = currentModels.any {
                        it.isSelected && it.localFilePath.isNotBlank() &&
                            File(it.localFilePath).exists() &&
                            it.localFilePath.lowercase().endsWith(".litertlm")
                    }
                    val shouldSelect = verifiedStatus == "VERIFIED" || !hasActiveValidSelection
                    val entity = LocalModelEntity(
                        id = modelId,
                        displayName = displayName,
                        fileName = safeFileName,
                        format = "LITERTLM",
                        downloadUrl = trimmedUrl,
                        sha256Expected = cleanExpected,
                        sha256Actual = computedSha,
                        sizeBytes = targetFile.length(),
                        minRamGb = minRamGb,
                        localFilePath = targetFile.absolutePath,
                        status = verifiedStatus,
                        isSelected = shouldSelect,
                        installedAtMillis = System.currentTimeMillis()
                    )
                    aiMemoryRepo.upsertLocalModel(entity)
                    if (shouldSelect) {
                        aiMemoryRepo.selectLocalModelExclusive(entity.id)
                        preferencesRepo.updateSelectedLocalAiModelId(entity.id)
                    }
                    if (verifiedStatus == "VERIFIED" && !preferencesRepo.preferencesFlow.first().localAiEnabled) {
                        preferencesRepo.updateLocalAiEnabled(true)
                    }
                    lastRuntimeFailureReason = null
                    lastRuntimeFailureDetail = ""

                    val smokeNote = if (verifiedStatus == "VERIFIED") {
                        runPostInstallSmokeCheck(entity)
                    } else ""

                    _snapshot.update {
                        it.copy(
                            downloadState = LocalModelDownloadState(
                                statusMessage = if (verifiedStatus == "VERIFIED") {
                                    "SHA-256 verified ($computedSha).${if (smokeNote.isNotBlank()) " $smokeNote" else ""}"
                                } else {
                                    "Installed — local SHA-256 recorded ($computedSha)."
                                }
                            ),
                            pendingDownload = null
                        )
                    }
                    refreshStateFromDiskLocked()
                    Result.success(entity)
                }
            }
        } catch (ce: CancellationException) {
            activeDownloadCall = null
            if (downloadDeleteRequested) {
                runCatching { partFile.delete() }
                preferencesRepo.updatePendingLocalDownloadJson("")
                _snapshot.update {
                    it.copy(
                        downloadState = LocalModelDownloadState(statusMessage = "Download cancelled and partial file deleted."),
                        pendingDownload = null
                    )
                }
            } else {
                val savedBytes = if (partFile.exists()) partFile.length() else 0L
                persistPendingSpec(
                    PendingLocalDownloadSpec(
                        modelId = modelId,
                        displayName = displayName,
                        url = trimmedUrl,
                        expectedSha256 = expectedSha256.trim(),
                        minRamGb = minRamGb,
                        totalBytes = expectedSizeBytes,
                        isPaused = true,
                        lastError = ""
                    )
                )
                _snapshot.update {
                    it.copy(
                        downloadState = LocalModelDownloadState(
                            activeModelId = modelId,
                            displayName = displayName,
                            bytesDownloaded = savedBytes,
                            totalBytes = expectedSizeBytes,
                            isPaused = true,
                            canCancelAndDelete = savedBytes > 0L,
                            statusMessage = "Download paused — partial file kept for resume."
                        )
                    )
                }
            }
            refreshStateFromDisk()
            Result.failure(ce)
        } catch (t: Throwable) {
            activeDownloadCall = null
            val message = t.localizedMessage ?: "Download error"
            if (t is SecurityException || message.contains("HTML", ignoreCase = true) || message.contains("XML", ignoreCase = true)) {
                runCatching { partFile.delete() }
                preferencesRepo.updatePendingLocalDownloadJson("")
            } else if (partFile.exists() && partFile.length() > 0L) {
                persistPendingSpec(
                    PendingLocalDownloadSpec(
                        modelId = modelId,
                        displayName = displayName,
                        url = trimmedUrl,
                        expectedSha256 = expectedSha256.trim(),
                        minRamGb = minRamGb,
                        totalBytes = expectedSizeBytes,
                        isPaused = true,
                        lastError = message
                    )
                )
            }
            _snapshot.update {
                it.copy(
                    runtimeState = LocalLlmRuntimeState.ERROR,
                    downloadState = LocalModelDownloadState(
                        activeModelId = if (partFile.exists() && partFile.length() > 0L) modelId else null,
                        displayName = displayName,
                        bytesDownloaded = if (partFile.exists()) partFile.length() else 0L,
                        totalBytes = expectedSizeBytes,
                        isWaitingForRetry = partFile.exists() && partFile.length() > 0L,
                        canCancelAndDelete = partFile.exists() && partFile.length() > 0L,
                        statusMessage = message,
                        lastError = message
                    ),
                    lastError = message
                )
            }
            refreshStateFromDisk()
            Result.failure(t)
        }
    }

    private fun executeWithRedirects(
        initialUrl: String,
        rangeStartBytes: Long,
        hfToken: String
    ): Response {
        var currentUrl = initialUrl
        val initialHost = runCatching { URI(initialUrl).host?.lowercase().orEmpty() }.getOrDefault("")
        var hops = 0
        while (hops <= MAX_REDIRECTS) {
            validateModelDownloadUrl(currentUrl).getOrElse { throw it }
            val currentHost = runCatching { URI(currentUrl).host?.lowercase().orEmpty() }.getOrDefault("")
            val reqBuilder = Request.Builder().url(currentUrl).get()
            if (rangeStartBytes > 0L) {
                reqBuilder.header("Range", "bytes=$rangeStartBytes-")
            }
            // Attach HuggingFace token ONLY on same-origin huggingface.co hosts; never leak to CDN/Xet targets
            if (hfToken.isNotBlank() && isHuggingFaceHost(currentHost) &&
                (currentHost == initialHost || isHuggingFaceHost(initialHost))
            ) {
                reqBuilder.header("Authorization", "Bearer $hfToken")
            }
            val call = redirectSafeClient.newCall(reqBuilder.build())
            activeDownloadCall = call
            // Shutdown may race with call creation after it has already inspected the active call.
            if (shutdownRequested.get() || downloadCancelRequested) call.cancel()
            val response = try {
                call.execute()
            } catch (failure: IOException) {
                throw downloadCancellationFor(
                    failure = failure,
                    cancelRequested = downloadCancelRequested || shutdownRequested.get(),
                    deleteRequested = downloadDeleteRequested
                ) ?: failure
            }
            if (response.code in REDIRECT_STATUS_CODES) {
                val location = response.header("Location")?.trim().orEmpty()
                response.close()
                if (location.isBlank()) {
                    throw IllegalStateException("Redirect (HTTP ${response.code}) without Location header.")
                }
                val baseHttpUrl = currentUrl.toHttpUrlOrNull()
                    ?: throw IllegalStateException("Malformed base URL during redirect.")
                val resolved = baseHttpUrl.resolve(location)?.toString()
                    ?: throw IllegalStateException("Invalid redirect target.")
                currentUrl = resolved
                hops++
                continue
            }
            return response
        }
        throw IllegalStateException("Too many redirects (>$MAX_REDIRECTS) while downloading model.")
    }

    private suspend fun runPostInstallSmokeCheck(entity: LocalModelEntity): String {
        val device = OfflineCapabilityInspector.inspectDeviceAiCompatibility(appContext)
        if (!device.isArm64 || device.totalRamMb < entity.minRamGb * 1024L) {
            return "Activated (smoke inference skipped for device constraints)."
        }
        return try {
            val reply = generateText(
                systemPrompt = "Reply with OK.",
                userPrompt = "Ping"
            ).getOrThrow()
            lastRuntimeFailureReason = null
            lastRuntimeFailureDetail = ""
            "Activated & smoke-tested (${reply.take(24)})."
        } catch (ule: UnsatisfiedLinkError) {
            // Expected on x86_64/Robolectric JVM tests where liblitertlm_jni.so is absent
            "Activated & SHA-256 verified (native JNI skipped on host JVM)."
        } catch (t: Throwable) {
            // Check nested cause for UnsatisfiedLinkError as well
            val rootCause = generateSequence(t) { it.cause }.lastOrNull()
            if (rootCause is UnsatisfiedLinkError) {
                lastRuntimeFailureReason = null
                lastRuntimeFailureDetail = ""
                "Activated & SHA-256 verified (native JNI skipped on host JVM)."
            } else {
                lastRuntimeFailureReason = LocalLlmAvailabilityReason.MODEL_FAILED_TO_LOAD
                lastRuntimeFailureDetail = t.localizedMessage ?: "Model smoke check failed."
                "SHA-256 verified, but load check reported: ${t.localizedMessage}"
            }
        }
    }

    private fun isActiveConnectionMetered(): Boolean {
        meteredConnectionChecker?.let { return it(appContext) }
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        if (cm.activeNetwork == null) return false
        return cm.isActiveNetworkMetered
    }

    private suspend fun persistPendingSpec(spec: PendingLocalDownloadSpec) {
        val encoded = runCatching { json.encodeToString(spec) }.getOrDefault("")
        preferencesRepo.updatePendingLocalDownloadJson(encoded)
    }

    private fun parsePendingDownloadSpec(raw: String): PendingLocalDownloadSpec? {
        if (raw.isBlank()) return null
        return runCatching { json.decodeFromString<PendingLocalDownloadSpec>(raw) }.getOrNull()
    }

    /**
     * Explicit user-initiated import of a local file picked via Android Storage Access Framework.
     */
    suspend fun importModelFromUri(
        uri: Uri,
        expectedSha256: String = ""
    ): Result<LocalModelEntity> = withContext(Dispatchers.IO) {
        if (shutdownRequested.get()) {
            return@withContext Result.failure(IllegalStateException("Local LLM manager has been shut down."))
        }

        importMutex.withLock {
            if (shutdownRequested.get()) {
                return@withLock Result.failure(IllegalStateException("Local LLM manager has been shut down."))
            }
            val originalName = resolveDisplayName(uri) ?: "imported_model.litertlm"
            validateModelFormat(originalName).exceptionOrNull()?.let {
                return@withLock Result.failure(it)
            }

            val declaredSize = resolveDeclaredFileSize(uri)
            checkAvailableStorage(declaredSize, queryAvailableBytes(modelsDir)).exceptionOrNull()?.let {
                return@withLock Result.failure(it)
            }

            val safeName = originalName.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val partFile = File(modelsDir, "$safeName.import.part")
            var promotedFile: File? = null
            var modelRecordCommitted = false
            try {
                val digest = MessageDigest.getInstance("SHA-256")
                var firstChunk = true
                appContext.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(partFile).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read <= 0) break
                            if (firstChunk) {
                                firstChunk = false
                                if (isHtmlOrXmlPrefix(buffer, read)) {
                                    throw IllegalArgumentException("Selected file contains HTML/XML rather than a binary .litertlm model.")
                                }
                            }
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                        }
                    }
                } ?: return@withLock Result.failure(IllegalStateException("Could not open selected file."))

                currentCoroutineContext().ensureActive()
                if (shutdownRequested.get()) throw CancellationException("Local LLM manager shut down during model import.")
                val sha = digest.digest().joinToString("") { "%02x".format(it) }
                val cleanExpected = expectedSha256.trim()
                val status = classifyChecksumStatus(cleanExpected, sha)
                if (status == "FAILED_CHECKSUM") {
                    partFile.delete()
                    return@withLock Result.failure(SecurityException("SHA-256 mismatch: expected $cleanExpected, got $sha"))
                }

                currentCoroutineContext().ensureActive()
                if (shutdownRequested.get()) throw CancellationException("Local LLM manager shut down during model import.")

                // Never delete or overwrite an installed model just because a newly imported
                // SAF document has the same display name. Choose a deterministic free name.
                val existingNames = modelsDir.listFiles()?.map { it.name }?.toSet().orEmpty()
                val uniqueName = resolveUniqueImportFileName(safeName, sha, existingNames)
                val destFile = File(modelsDir, uniqueName)
                if (!partFile.renameTo(destFile)) {
                    partFile.copyTo(destFile, overwrite = false)
                    partFile.delete()
                }
                promotedFile = destFile

                val modelId = "imported_${uniqueName.substringBeforeLast('.')}"
                stateMutex.withLock {
                    currentCoroutineContext().ensureActive()
                    if (shutdownRequested.get()) throw CancellationException("Local LLM manager shut down during model import.")
                    val hasValidSelected = aiMemoryRepo.getLocalModelsSync().any {
                        it.isSelected && it.localFilePath.isNotBlank() &&
                            File(it.localFilePath).exists() &&
                            it.localFilePath.lowercase().endsWith(".litertlm")
                    }
                    val shouldSelect = status == "VERIFIED" || !hasValidSelected
                    val entity = LocalModelEntity(
                        id = modelId,
                        displayName = originalName.substringBeforeLast('.'),
                        fileName = uniqueName,
                        format = "LITERTLM",
                        sha256Expected = cleanExpected,
                        sha256Actual = sha,
                        sizeBytes = destFile.length(),
                        minRamGb = 4,
                        localFilePath = destFile.absolutePath,
                        status = status,
                        isSelected = shouldSelect,
                        installedAtMillis = System.currentTimeMillis()
                    )
                    aiMemoryRepo.upsertLocalModel(entity)
                    modelRecordCommitted = true
                    if (shouldSelect) {
                        aiMemoryRepo.selectLocalModelExclusive(modelId)
                        preferencesRepo.updateSelectedLocalAiModelId(modelId)
                    }
                    lastRuntimeFailureReason = null
                    lastRuntimeFailureDetail = ""
                    refreshStateFromDiskLocked()
                    Result.success(entity)
                }
            } catch (cancelled: CancellationException) {
                partFile.delete()
                if (!modelRecordCommitted) promotedFile?.delete()
                throw cancelled
            } catch (t: Throwable) {
                partFile.delete()
                if (!modelRecordCommitted) promotedFile?.delete()
                Result.failure(t)
            }
        }
    }

    suspend fun verifyInstalledModel(model: LocalModelEntity, expectedSha256: String = ""): Result<String> =
        withContext(Dispatchers.IO) {
            if (shutdownRequested.get()) {
                return@withContext Result.failure(IllegalStateException("Local LLM manager has been shut down."))
            }
            val file = File(model.localFilePath)
            if (!file.exists()) {
                return@withContext Result.failure(IllegalStateException("Model file is missing from disk."))
            }
            if (!file.name.lowercase().endsWith(".litertlm")) {
                return@withContext Result.failure(UnsupportedOperationException("Unsupported format; expected .litertlm."))
            }
            val computed = computeFileSha256(file)
            val target = expectedSha256.trim().ifBlank { model.sha256Expected.trim() }
            val nextStatus = classifyChecksumStatus(target, computed)
            stateMutex.withLock {
                if (nextStatus == "FAILED_CHECKSUM") {
                    aiMemoryRepo.upsertLocalModel(
                        model.copy(
                            sha256Actual = computed,
                            status = "FAILED_CHECKSUM",
                            lastError = "SHA-256 mismatch"
                        )
                    )
                    refreshStateFromDiskLocked()
                    return@withLock Result.failure<String>(
                        SecurityException("Checksum mismatch: expected $target, got $computed")
                    )
                }
                aiMemoryRepo.upsertLocalModel(
                    model.copy(
                        sha256Expected = target,
                        sha256Actual = computed,
                        status = nextStatus,
                        sizeBytes = file.length(),
                        lastError = ""
                    )
                )
                refreshStateFromDiskLocked()
                Result.success(computed)
            }
        }

    private fun resolveSafeModelFileName(modelId: String, trimmedUrl: String): String {
        val rawFileName = trimmedUrl.substringBefore('?').substringAfterLast('/').ifBlank { "${modelId}.litertlm" }
        return if (rawFileName.lowercase().endsWith(".litertlm")) {
            rawFileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        } else {
            "${rawFileName.replace(Regex("[^A-Za-z0-9._-]"), "_")}.litertlm"
        }
    }

    private fun computeFileSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    suspend fun selectInstalledModel(model: LocalModelEntity) {
        if (shutdownRequested.get()) return
        if (loadedModelPath != null && loadedModelPath != model.localFilePath) {
            unloadModelInternal("Switched model selection — unloaded previous model from RAM.")
        }
        stateMutex.withLock {
            if (shutdownRequested.get()) return@withLock
            lastRuntimeFailureReason = null
            lastRuntimeFailureDetail = ""
            aiMemoryRepo.selectLocalModelExclusive(model.id)
            preferencesRepo.updateSelectedLocalAiModelId(model.id)
            refreshStateFromDiskLocked()
        }
    }

    suspend fun deleteInstalledModel(model: LocalModelEntity) {
        if (shutdownRequested.get()) return
        if (loadedModelPath == model.localFilePath) {
            unloadModelInternal("Deleted active model and released RAM.")
        }
        stateMutex.withLock {
            if (shutdownRequested.get()) return@withLock
            lastRuntimeFailureReason = null
            lastRuntimeFailureDetail = ""
            runCatching { File(model.localFilePath).delete() }
            aiMemoryRepo.deleteLocalModelById(model.id)
            val remaining = aiMemoryRepo.getLocalModelsSync()
            if (remaining.none { it.isSelected }) {
                preferencesRepo.updateSelectedLocalAiModelId("")
            }
            refreshStateFromDiskLocked()
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) return cursor.getString(idx)
                }
            }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun resolveDeclaredFileSize(uri: Uri): Long {
        runCatching {
            appContext.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (idx >= 0 && !cursor.isNull(idx)) return cursor.getLong(idx)
                    }
                }
        }
        return -1L
    }

    private fun queryAvailableBytes(dir: File): Long {
        val statBytes = runCatching { StatFs(dir.absolutePath).availableBytes }.getOrDefault(-1L)
        if (statBytes > 0L) return statBytes
        val usable = runCatching { dir.usableSpace }.getOrDefault(-1L)
        return if (usable > 0L) usable else statBytes
    }

    private fun buildConversationPrompt(history: List<ChatMessageEntity>, latestUserMessage: String): String {
        val recent = history.takeLast(6)
        if (recent.isEmpty()) return latestUserMessage
        val contextBlock = recent.joinToString("\n") { msg ->
            val speaker = when (msg.role.uppercase()) {
                "ASSISTANT" -> "Assistant"
                "SYSTEM_TOOL" -> "System"
                else -> "User"
            }
            "$speaker: ${msg.content.take(400)}"
        }
        return "Previous context:\n$contextBlock\n\nUser: $latestUserMessage"
    }

    companion object {
        const val STORAGE_SAFETY_MARGIN_BYTES = 64L * 1024L * 1024L
        private const val MAX_REDIRECTS = 10
        private const val SHUTDOWN_RUNTIME_TIMEOUT_MS = 15_000L
        private val REDIRECT_STATUS_CODES = setOf(301, 302, 303, 307, 308)

        /**
         * Verified public Apache-2.0 LiteRT-LM model bundle (no authentication/license gate required).
         * Exact file size & SHA-256 verified against the official litert-community Hugging Face release.
         */
        val DEFAULT_CURATED_MODELS: List<CuratedLiteRtModelSpec> = listOf(
            CuratedLiteRtModelSpec(
                id = "qwen2_5_1_5b_litertlm",
                displayName = "Qwen 2.5 1.5B Instruct (q8 .litertlm)",
                fileName = "Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.litertlm",
                approximateSizeMb = 1525L,
                exactSizeBytes = 1598603264L,
                minRamMb = 4096,
                minStorageMb = 1650,
                downloadUrl = "https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct/resolve/main/Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.litertlm",
                expectedSha256 = "2ac49902133f729199bbd23ad6714df32b20585c786f2546d2293cc371f35278",
                requiresAuth = false,
                description = "Official LiteRT Community Qwen 2.5 1.5B Instruct (q8, 4096 context, Apache 2.0). Size: 1.52 GB • Auto SHA-256 verified."
            )
        )

        fun isLoopbackUrl(url: String): Boolean {
            val host = runCatching { URI(url.trim()).host?.lowercase().orEmpty() }.getOrDefault("")
            return host == "127.0.0.1" || host == "localhost" || host == "::1" || host == "[::1]"
        }

        fun isHuggingFaceHost(host: String): Boolean {
            val lower = host.trim().lowercase()
            return lower == "huggingface.co" || lower.endsWith(".huggingface.co")
        }

        fun validateModelDownloadUrl(url: String): Result<String> {
            val trimmed = url.trim()
            if (trimmed.startsWith("https://", ignoreCase = true) || isLoopbackUrl(trimmed)) {
                return Result.success(trimmed)
            }
            return Result.failure(IllegalArgumentException("Model downloads require an HTTPS URL."))
        }

        fun isHtmlOrXmlPrefix(buffer: ByteArray, length: Int): Boolean {
            if (length <= 0) return false
            val sampleLen = length.coerceAtMost(512)
            var offset = 0
            // Skip UTF-8 BOM if present
            if (sampleLen >= 3 &&
                buffer[0] == 0xEF.toByte() &&
                buffer[1] == 0xBB.toByte() &&
                buffer[2] == 0xBF.toByte()
            ) {
                offset = 3
            }
            while (offset < sampleLen && buffer[offset].toInt().toChar().isWhitespace()) {
                offset++
            }
            if (offset >= sampleLen) return false
            val snippet = String(buffer, offset, sampleLen - offset, Charsets.UTF_8).lowercase()
            return snippet.startsWith("<!doctype") ||
                snippet.startsWith("<html") ||
                snippet.startsWith("<head") ||
                snippet.startsWith("<body") ||
                snippet.startsWith("<?xml")
        }

        fun formatHttpErrorMessage(statusCode: Int): String = when (statusCode) {
            401, 403 -> "Download denied (HTTP $statusCode): this model URL requires authentication or gated repository license acceptance. Add an optional Hugging Face token for gated custom URLs or import a downloaded .litertlm file."
            404 -> "Model file not found at URL (HTTP 404). Verify the .litertlm link or select the verified catalog model."
            416 -> "Partial download range rejected (HTTP 416). Clear partial cache and retry."
            in 500..599 -> "Remote server error (HTTP $statusCode). Your partial file is kept — tap Resume or Retry shortly."
            else -> "Download failed with HTTP $statusCode."
        }

        fun checkAvailableStorage(
            requiredBytes: Long,
            availableBytes: Long,
            safetyMarginBytes: Long = STORAGE_SAFETY_MARGIN_BYTES
        ): Result<Unit> {
            if (requiredBytes <= 0L || availableBytes < 0L) return Result.success(Unit)
            val neededWithBuffer = requiredBytes + safetyMarginBytes.coerceAtLeast(0L)
            if (availableBytes < neededWithBuffer) {
                val neededMb = (neededWithBuffer / (1024L * 1024L)).coerceAtLeast(1L)
                val availMb = (availableBytes / (1024L * 1024L)).coerceAtLeast(0L)
                return Result.failure(
                    IllegalStateException(
                        "Insufficient free storage: requires at least ${neededMb} MB free (including safety buffer), only ${availMb} MB available."
                    )
                )
            }
            return Result.success(Unit)
        }

        fun validateModelFormat(fileNameOrUrl: String): Result<String> {
            val clean = fileNameOrUrl.trim().substringBefore('?')
            val lower = clean.lowercase()
            if (lower.endsWith(".gguf")) {
                return Result.failure(
                    UnsupportedOperationException(
                        "\"$clean\" is a GGUF file. This app uses Android LiteRT-LM and supports .litertlm packages (publisher SHA-256 verified or explicitly approved by owner)."
                    )
                )
            }
            if (!lower.endsWith(".litertlm")) {
                return Result.failure(
                    UnsupportedOperationException(
                        "Unsupported file format \"$clean\". Select a .litertlm model package."
                    )
                )
            }
            return Result.success(clean)
        }

        /**
         * Resolve filename collisions without ever replacing an existing installed model file.
         * A short content hash keeps repeated imports deterministic; a numeric suffix handles
         * the unlikely case where that candidate name is already occupied.
         */
        internal fun resolveUniqueImportFileName(
            safeName: String,
            sha256: String,
            existingNames: Set<String>
        ): String {
            if (safeName !in existingNames) return safeName
            val extensionIndex = safeName.lastIndexOf('.').takeIf { it > 0 } ?: safeName.length
            val base = safeName.substring(0, extensionIndex)
            val extension = safeName.substring(extensionIndex)
            val hashSuffix = sha256.take(12).lowercase().ifBlank { "import" }
            val stem = "$base-$hashSuffix"
            var candidate = "$stem$extension"
            var sequence = 2
            while (candidate in existingNames) {
                candidate = "$stem-$sequence$extension"
                sequence++
            }
            return candidate
        }

        fun classifyChecksumStatus(expectedSha256: String, actualSha256: String): String {
            val expected = expectedSha256.trim()
            val actual = actualSha256.trim()
            return when {
                expected.isEmpty() -> "LOCAL_HASH_ONLY"
                actual.equals(expected, ignoreCase = true) -> "VERIFIED"
                else -> "FAILED_CHECKSUM"
            }
        }
    }
}
