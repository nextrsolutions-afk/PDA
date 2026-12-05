package com.example.core.offline

import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import com.example.core.ai.DiscoveredModelInfo
import com.example.core.ai.LocalInferenceGateway
import com.example.core.ai.ModelCapability
import com.example.core.ai.ProviderConnectivityResult
import com.example.data.local.entity.ChatMessageEntity
import com.example.data.local.entity.LocalModelEntity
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
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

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

data class LocalModelDownloadState(
    val activeModelId: String? = null,
    val progressPercent: Int = 0,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = 0L,
    val statusMessage: String = ""
)

data class LocalLlmSnapshot(
    val runtimeState: LocalLlmRuntimeState = LocalLlmRuntimeState.DISABLED,
    val localAiEnabled: Boolean = false,
    val activeModelName: String = "",
    val activeModelPath: String = "",
    val statusDetail: String = "Local AI is OFF. Enable to use an installed .litertlm model on demand.",
    val downloadState: LocalModelDownloadState = LocalModelDownloadState(),
    val lastError: String? = null
)

data class CuratedLiteRtModelSpec(
    val id: String,
    val displayName: String,
    val fileName: String,
    val approximateSizeMb: Long,
    val minRamMb: Int,
    val minStorageMb: Int,
    val downloadUrl: String,
    val expectedSha256: String,
    val description: String
)

/**
 * Real Android LiteRT-LM (.litertlm) Local LLM Manager implementing [LocalInferenceGateway].
 *
 * Strictly enforces:
 * - No automatic model downloads or silent model selection.
 * - Lazy on-demand model loading ONLY when Local AI is ON and generation is invoked.
 * - Immediate cancellation and native memory release when Local AI is turned OFF or unloaded.
 * - No continuous background LLM inference.
 * - Honest reporting for unsupported formats (such as .gguf) or unsupported hardware ABIs.
 */
class LocalLlmManager(
    context: Context,
    private val aiMemoryRepo: AiAndMemoryRepository,
    private val preferencesRepo: UserPreferencesRepository,
    customHttpClient: OkHttpClient? = null
) : LocalInferenceGateway {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inferenceExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "pda-litertlm-worker").apply { isDaemon = true }
    }
    private val inferenceDispatcher = inferenceExecutor.asCoroutineDispatcher()
    private val runtimeMutex = Mutex()
    private val stateMutex = Mutex()
    private val httpClient = customHttpClient ?: OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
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

    private val _snapshot = MutableStateFlow(LocalLlmSnapshot())
    val snapshot: StateFlow<LocalLlmSnapshot> = _snapshot.asStateFlow()

    val curatedModels: List<CuratedLiteRtModelSpec> = listOf(
        CuratedLiteRtModelSpec(
            id = "gemma3_1b_it_litertlm",
            displayName = "Gemma 3 1B IT (int4 .litertlm)",
            fileName = "gemma3-1b-it-int4.litertlm",
            approximateSizeMb = 550L,
            minRamMb = 4096,
            minStorageMb = 1400,
            downloadUrl = "https://huggingface.co/litert-community/Gemma3-1B-IT/resolve/main/gemma3-1b-it-int4.litertlm",
            expectedSha256 = "",
            description = "Compact instruction model formatted for Android LiteRT-LM CPU/GPU execution."
        ),
        CuratedLiteRtModelSpec(
            id = "qwen2_5_1_5b_litertlm",
            displayName = "Qwen 2.5 1.5B Instruct (int8 .litertlm)",
            fileName = "qwen2.5-1.5b-instruct-q8.litertlm",
            approximateSizeMb = 1550L,
            minRamMb = 4096,
            minStorageMb = 2500,
            downloadUrl = "https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct/resolve/main/qwen2.5-1.5b-instruct_multi-prefill-seq_q8_ekv1280.litertlm",
            expectedSha256 = "",
            description = "General reasoning & coding LiteRT-LM bundle; requires ~2.5 GB free storage."
        )
    )

    init {
        scope.launch {
            refreshStateFromDisk()
        }
    }

    fun shutdown() {
        runCatching { activeConversation?.cancelProcess() }
        runCatching { activeConversation?.close() }
        runCatching { activeEngine?.close() }
        activeConversation = null
        activeEngine = null
        loadedModelPath = null
        loadedMaxTokens = 0
        @Suppress("OPT_IN_USAGE")
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        runCatching { inferenceExecutor.shutdownNow() }
    }

    private suspend fun getSelectedModelOrFirst(): LocalModelEntity? {
        val all = aiMemoryRepo.getLocalModelsSync()
        return all.firstOrNull { it.isSelected } ?: all.firstOrNull()
    }

    suspend fun refreshStateFromDisk() {
        stateMutex.withLock {
            refreshStateFromDiskLocked()
        }
    }

    private suspend fun refreshStateFromDiskLocked() {
        val prefs = preferencesRepo.preferencesFlow.first()
        val deviceReport = OfflineCapabilityInspector.inspectDeviceAiCompatibility(appContext)
        val selected = getSelectedModelOrFirst()
        val fileValid = selected != null && selected.localFilePath.isNotBlank() &&
            File(selected.localFilePath).exists() &&
            selected.localFilePath.lowercase().endsWith(".litertlm")

        val nextState = when {
            !deviceReport.isArm64 -> LocalLlmRuntimeState.UNSUPPORTED
            !prefs.localAiEnabled -> LocalLlmRuntimeState.DISABLED
            selected == null || !fileValid -> LocalLlmRuntimeState.NOT_INSTALLED
            activeEngine != null && loadedModelPath == selected.localFilePath -> LocalLlmRuntimeState.LOADED_IDLE
            else -> LocalLlmRuntimeState.INSTALLED_UNLOADED
        }
        val detail = when (nextState) {
            LocalLlmRuntimeState.UNSUPPORTED ->
                "Unsupported CPU ABI (${deviceReport.primaryAbi}). LiteRT-LM requires 64-bit arm64-v8a or x86_64."
            LocalLlmRuntimeState.DISABLED ->
                if (selected != null && fileValid) {
                    "Local AI is OFF. ${selected.displayName} is installed on disk (unloaded, 0 MB LLM RAM used)."
                } else {
                    "Local AI is OFF. No model loaded in memory."
                }
            LocalLlmRuntimeState.NOT_INSTALLED ->
                "Local AI is ON, but no .litertlm model is selected or installed yet."
            LocalLlmRuntimeState.INSTALLED_UNLOADED ->
                "Ready (unloaded). ${selected?.displayName} will load lazily into RAM only when invoked."
            LocalLlmRuntimeState.LOADED_IDLE ->
                "Loaded in memory (${selected?.displayName}) and ready for local inference."
            else -> _snapshot.value.statusDetail
        }
        _snapshot.update {
            it.copy(
                runtimeState = nextState,
                localAiEnabled = prefs.localAiEnabled,
                activeModelName = selected?.displayName.orEmpty(),
                activeModelPath = if (fileValid) selected.localFilePath else "",
                statusDetail = detail
            )
        }
    }

    suspend fun setLocalAiEnabled(enabled: Boolean) {
        preferencesRepo.updateLocalAiEnabled(enabled)
        if (!enabled) {
            unloadModelInternal("Local AI turned OFF — generation stopped and model RAM released.")
        } else {
            refreshStateFromDisk()
        }
    }

    suspend fun setAllowUnverifiedLocalAi(allowed: Boolean) {
        preferencesRepo.updateAllowUnverifiedLocalAi(allowed)
        refreshStateFromDisk()
    }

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
        val prefs = preferencesRepo.preferencesFlow.first()
        if (!prefs.localAiEnabled) {
            return ProviderConnectivityResult(false, message = "Local AI is OFF.")
        }
        val device = OfflineCapabilityInspector.inspectDeviceAiCompatibility(appContext)
        if (!device.isArm64) {
            return ProviderConnectivityResult(false, message = "Unsupported ABI (${device.primaryAbi}).")
        }
        val selected = getSelectedModelOrFirst()
            ?: return ProviderConnectivityResult(false, message = "No .litertlm model installed.")
        val f = File(selected.localFilePath)
        if (!f.exists() || !f.name.lowercase().endsWith(".litertlm")) {
            return ProviderConnectivityResult(false, message = "Model file missing or unsupported format (${selected.fileName}).")
        }
        if (!isModelTrusted(selected, prefs.allowUnverifiedLocalAi)) {
            return ProviderConnectivityResult(
                false,
                message = if (selected.status == "FAILED_CHECKSUM") {
                    "Model failed SHA-256 verification and is blocked."
                } else {
                    "Model source is unverified (no publisher SHA-256). Supply expected SHA-256 or allow unverified local models first."
                }
            )
        }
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
                    message = err.localizedMessage ?: "LiteRT-LM test failed."
                )
            }
        )
    }

    suspend fun generateText(
        systemPrompt: String,
        userPrompt: String
    ): Result<String> = runCatching {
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
        val prefs = preferencesRepo.preferencesFlow.first()
        if (!prefs.localAiEnabled) {
            throw IllegalStateException("Local AI is OFF. Enable Local AI in Offline System first.")
        }
        val device = OfflineCapabilityInspector.inspectDeviceAiCompatibility(appContext)
        if (!device.isArm64) {
            _snapshot.update {
                it.copy(
                    runtimeState = LocalLlmRuntimeState.UNSUPPORTED,
                    statusDetail = "Unsupported ABI ${device.primaryAbi}; LiteRT-LM requires 64-bit ARM64/x86_64."
                )
            }
            throw UnsupportedOperationException("Device ABI ${device.primaryAbi} is unsupported by LiteRT-LM.")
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
            _snapshot.update { it.copy(runtimeState = LocalLlmRuntimeState.NOT_INSTALLED) }
            throw IllegalStateException("No local .litertlm model selected or installed.")
        }

        val modelFile = File(selected.localFilePath)
        if (!modelFile.exists() || modelFile.length() <= 0L || !modelFile.name.lowercase().endsWith(".litertlm")) {
            throw IllegalStateException("Model file missing or not a .litertlm package (${selected.localFilePath}).")
        }
        if (!isModelTrusted(selected, prefs.allowUnverifiedLocalAi)) {
            throw SecurityException(
                if (selected.status == "FAILED_CHECKSUM") {
                    "Selected local model failed SHA-256 verification and cannot be loaded."
                } else {
                    "Selected local model is unverified (status=${selected.status}). Supply expected SHA-256 or enable unverified local models in Offline System."
                }
            )
        }

        val promptText = buildConversationPrompt(history, userMessage)
        val totalReply = StringBuilder()
        try {
            runtimeMutex.withLock {
                var conversation: Conversation? = null
                try {
                    if (!preferencesRepo.preferencesFlow.first().localAiEnabled) {
                        throw CancellationException("Local AI was disabled before inference started.")
                    }
                    val engine = ensureEngineLoadedLocked(modelFile, selected.displayName, maxTokens)
                    _snapshot.update {
                        it.copy(
                            runtimeState = LocalLlmRuntimeState.GENERATING,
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

                    val conv = conversation ?: throw IllegalStateException("Failed to create LiteRT-LM conversation.")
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
            val detail = "LiteRT-LM error: ${t.localizedMessage ?: t::class.java.simpleName}"
            _snapshot.update {
                it.copy(
                    runtimeState = LocalLlmRuntimeState.ERROR,
                    statusDetail = detail,
                    lastError = detail
                )
            }
            throw IllegalStateException(detail, t)
        }
    }

    suspend fun unloadModel(reason: String = "Model unloaded from RAM.") {
        unloadModelInternal(reason)
    }

    private suspend fun unloadModelInternal(reason: String) {
        runCatching { activeConversation?.cancelProcess() }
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
        stateMutex.withLock {
            val prefs = preferencesRepo.preferencesFlow.first()
            val deviceReport = OfflineCapabilityInspector.inspectDeviceAiCompatibility(appContext)
            val selected = getSelectedModelOrFirst()
            val fileValid = selected != null && selected.localFilePath.isNotBlank() &&
                File(selected.localFilePath).exists() &&
                selected.localFilePath.lowercase().endsWith(".litertlm")
            val nextState = when {
                !deviceReport.isArm64 -> LocalLlmRuntimeState.UNSUPPORTED
                !prefs.localAiEnabled -> LocalLlmRuntimeState.DISABLED
                selected != null && fileValid -> LocalLlmRuntimeState.INSTALLED_UNLOADED
                else -> LocalLlmRuntimeState.NOT_INSTALLED
            }
            _snapshot.update {
                it.copy(
                    runtimeState = nextState,
                    localAiEnabled = prefs.localAiEnabled,
                    activeModelName = selected?.displayName.orEmpty(),
                    activeModelPath = if (fileValid) selected.localFilePath else "",
                    statusDetail = reason
                )
            }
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

    fun cancelActiveDownload() {
        downloadCancelRequested = true
        runCatching { activeDownloadCall?.cancel() }
        activeDownloadCall = null
        _snapshot.update {
            it.copy(
                downloadState = it.downloadState.copy(
                    statusMessage = "Download paused — partial file kept for resume."
                )
            )
        }
        scope.launch { refreshStateFromDisk() }
    }

    /**
     * Explicit user-initiated download of a .litertlm model file with HTTP Range resume,
     * cancellation support, and full-file SHA-256 verification.
     */
    suspend fun downloadModelManually(
        modelId: String,
        displayName: String,
        url: String,
        expectedSha256: String = "",
        minRamGb: Int = 4
    ): Result<LocalModelEntity> = withContext(Dispatchers.IO) {
        val trimmedUrl = url.trim()
        if (!trimmedUrl.startsWith("https://", ignoreCase = true) &&
            !trimmedUrl.startsWith("http://127.0.0.1") &&
            !trimmedUrl.startsWith("http://localhost")
        ) {
            return@withContext Result.failure(IllegalArgumentException("Model downloads require an HTTPS URL."))
        }
        val lowerPath = trimmedUrl.substringBefore('?').lowercase()
        if (lowerPath.endsWith(".gguf")) {
            return@withContext Result.failure(
                UnsupportedOperationException("GGUF models are not supported by Android LiteRT-LM runtime. Please use a .litertlm package.")
            )
        }
        val safeFileName = resolveSafeModelFileName(modelId, trimmedUrl)
        val targetFile = File(modelsDir, safeFileName)
        val partFile = File(modelsDir, "$safeFileName.part")
        val existingBytes = if (partFile.exists() && partFile.length() > 0L) partFile.length() else 0L
        downloadCancelRequested = false

        _snapshot.update {
            it.copy(
                runtimeState = LocalLlmRuntimeState.DOWNLOADING,
                downloadState = LocalModelDownloadState(
                    activeModelId = modelId,
                    progressPercent = 0,
                    bytesDownloaded = existingBytes,
                    statusMessage = if (existingBytes > 0L) {
                        "Resuming $displayName from ${existingBytes / 1024} KB..."
                    } else {
                        "Connecting to download $displayName..."
                    }
                )
            )
        }

        try {
            val reqBuilder = Request.Builder().url(trimmedUrl).get()
            if (existingBytes > 0L) {
                reqBuilder.header("Range", "bytes=$existingBytes-")
            }
            val call = httpClient.newCall(reqBuilder.build())
            activeDownloadCall = call
            call.execute().use { response ->
                if (response.code == 416) {
                    partFile.delete()
                    throw IllegalStateException("Partial file range rejected (HTTP 416); retry download from start.")
                }
                if (!response.isSuccessful) {
                    throw IllegalStateException(formatHttpErrorMessage(response.code))
                }
                val contentType = response.header("Content-Type").orEmpty().lowercase()
                if ("text/html" in contentType || "application/xhtml" in contentType) {
                    partFile.delete()
                    throw IllegalStateException("Server returned HTML ($contentType) instead of a .litertlm binary model.")
                }
                val isResumed = response.code == 206 && existingBytes > 0L
                var contentRangeTotal = -1L
                if (isResumed) {
                    val contentRange = response.header("Content-Range").orEmpty()
                    val match = Regex("bytes\\s+(\\d+)-(\\d+)/(\\d+|\\*)", RegexOption.IGNORE_CASE)
                        .find(contentRange)
                    val rangeStart = match?.groupValues?.getOrNull(1)?.toLongOrNull()
                    if (rangeStart == null || rangeStart != existingBytes) {
                        partFile.delete()
                        throw IllegalStateException("Server returned mismatched Content-Range ('$contentRange') for offset $existingBytes.")
                    }
                    contentRangeTotal = match.groupValues.getOrNull(3)?.toLongOrNull() ?: -1L
                }
                val body = response.body ?: throw IllegalStateException("Empty download response.")
                val contentLength = body.contentLength()
                val totalBytes = when {
                    contentRangeTotal > 0L -> contentRangeTotal
                    isResumed && contentLength > 0L -> existingBytes + contentLength
                    else -> contentLength
                }
                val remainingBytesToWrite = when {
                    totalBytes > 0L -> (totalBytes - if (isResumed) existingBytes else 0L).coerceAtLeast(0L)
                    contentLength > 0L -> contentLength
                    else -> -1L
                }
                checkAvailableStorage(remainingBytesToWrite, queryAvailableBytes(modelsDir)).getOrThrow()
                var downloaded = if (isResumed) existingBytes else 0L

                body.byteStream().use { input ->
                    FileOutputStream(partFile, isResumed).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            if (downloadCancelRequested) {
                                throw CancellationException("Download cancelled by user.")
                            }
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            val pct = if (totalBytes > 0L) ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100) else 0
                            _snapshot.update {
                                it.copy(
                                    downloadState = LocalModelDownloadState(
                                        activeModelId = modelId,
                                        progressPercent = pct,
                                        bytesDownloaded = downloaded,
                                        totalBytes = totalBytes,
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
                stateMutex.withLock {
                    val shouldSelect = aiMemoryRepo.getLocalModelsSync().none {
                        it.isSelected && it.localFilePath.isNotBlank() &&
                            File(it.localFilePath).exists() &&
                            it.localFilePath.lowercase().endsWith(".litertlm")
                    }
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
                    _snapshot.update {
                        it.copy(
                            downloadState = LocalModelDownloadState(
                                statusMessage = if (verifiedStatus == "VERIFIED") {
                                    "SHA-256 verified ($computedSha)."
                                } else {
                                    "Installed — local SHA-256 recorded ($computedSha)."
                                }
                            )
                        )
                    }
                    refreshStateFromDiskLocked()
                    Result.success(entity)
                }
            }
        } catch (ce: CancellationException) {
            activeDownloadCall = null
            _snapshot.update {
                it.copy(
                    downloadState = LocalModelDownloadState(
                        activeModelId = modelId,
                        bytesDownloaded = if (partFile.exists()) partFile.length() else 0L,
                        statusMessage = "Download paused — partial file kept for resume."
                    )
                )
            }
            refreshStateFromDisk()
            Result.failure(ce)
        } catch (t: Throwable) {
            activeDownloadCall = null
            if (t is SecurityException) {
                partFile.delete()
            }
            val err = t.localizedMessage ?: "Download error"
            _snapshot.update {
                it.copy(
                    runtimeState = LocalLlmRuntimeState.ERROR,
                    downloadState = LocalModelDownloadState(statusMessage = err),
                    lastError = err
                )
            }
            Result.failure(t)
        }
    }

    /**
     * Explicit user-initiated import of a local file picked via Android Storage Access Framework.
     */
    suspend fun importModelFromUri(
        uri: Uri,
        expectedSha256: String = ""
    ): Result<LocalModelEntity> = withContext(Dispatchers.IO) {
        val originalName = resolveDisplayName(uri) ?: "imported_model.litertlm"
        validateModelFormat(originalName).onFailure { err ->
            return@withContext Result.failure(err)
        }

        val declaredSize = resolveDeclaredFileSize(uri)
        checkAvailableStorage(declaredSize, queryAvailableBytes(modelsDir)).onFailure { err ->
            return@withContext Result.failure(err)
        }

        val safeName = originalName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val destFile = File(modelsDir, safeName)
        return@withContext try {
            val digest = MessageDigest.getInstance("SHA-256")
            appContext.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(destFile).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                    }
                }
            } ?: return@withContext Result.failure(IllegalStateException("Could not open selected file."))

            val sha = digest.digest().joinToString("") { "%02x".format(it) }
            val cleanExpected = expectedSha256.trim()
            val status = classifyChecksumStatus(cleanExpected, sha)
            if (status == "FAILED_CHECKSUM") {
                destFile.delete()
                return@withContext Result.failure(SecurityException("SHA-256 mismatch: expected $cleanExpected, got $sha"))
            }
            val modelId = "imported_${safeName.substringBeforeLast('.')}"
            stateMutex.withLock {
                val shouldSelect = aiMemoryRepo.getLocalModelsSync().none {
                    it.isSelected && it.localFilePath.isNotBlank() &&
                        File(it.localFilePath).exists() &&
                        it.localFilePath.lowercase().endsWith(".litertlm")
                }
                val entity = LocalModelEntity(
                    id = modelId,
                    displayName = originalName.substringBeforeLast('.'),
                    fileName = safeName,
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
                if (shouldSelect) {
                    aiMemoryRepo.selectLocalModelExclusive(modelId)
                    preferencesRepo.updateSelectedLocalAiModelId(modelId)
                }
                refreshStateFromDiskLocked()
                Result.success(entity)
            }
        } catch (t: Throwable) {
            destFile.delete()
            Result.failure(t)
        }
    }

    suspend fun verifyInstalledModel(model: LocalModelEntity, expectedSha256: String = ""): Result<String> =
        withContext(Dispatchers.IO) {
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
        if (loadedModelPath != null && loadedModelPath != model.localFilePath) {
            unloadModelInternal("Switched model selection — unloaded previous model from RAM.")
        }
        stateMutex.withLock {
            aiMemoryRepo.selectLocalModelExclusive(model.id)
            preferencesRepo.updateSelectedLocalAiModelId(model.id)
            refreshStateFromDiskLocked()
        }
    }

    suspend fun deleteInstalledModel(model: LocalModelEntity) {
        if (loadedModelPath == model.localFilePath) {
            unloadModelInternal("Deleted active model and released RAM.")
        }
        stateMutex.withLock {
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

        fun formatHttpErrorMessage(statusCode: Int): String = when (statusCode) {
            401, 403 -> "Download denied (HTTP $statusCode): this model URL requires authentication or gated repository license acceptance. Download manually in browser or provide an authorized direct URL."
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
