package com.example.core.ai

import com.example.core.knowledge.KnowledgeDocumentExtractor
import com.example.core.security.KeystoreCryptoManager
import com.example.data.local.entity.AiAuthMethod
import com.example.data.local.entity.AiProviderConfigEntity
import com.example.data.local.entity.AiProviderKind
import com.example.data.local.entity.ChatMessageEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs

enum class AiTaskKind(val label: String) {
    CHAT("General Chat"),
    RESEARCH("Web & Knowledge Research"),
    SUMMARY("Summaries & Planning"),
    REASONING("Complex Reasoning"),
    MULTIMODAL("Vision & Multimodal")
}

data class ProviderConnectivityResult(
    val success: Boolean,
    val statusCode: Int? = null,
    val latencyMs: Long = 0L,
    val message: String,
    val sampleReply: String = ""
)

enum class ModelCapability(val label: String) {
    CHAT("Chat"),
    VISION("Vision"),
    REASONING("Reasoning"),
    IMAGE_GENERATION("Image Gen"),
    EMBEDDING("Embedding"),
    AUDIO("Audio")
}

data class DiscoveredModelInfo(
    val id: String,
    val displayName: String = id,
    val family: String = "",
    val capabilities: Set<ModelCapability> = setOf(ModelCapability.CHAT),
    val supportedGenerationMethods: List<String> = emptyList(),
    val inputTokenLimit: Int? = null,
    val outputTokenLimit: Int? = null,
    val isVerifiedCatalog: Boolean = true,
    val isChatRecommended: Boolean = true,
    val providerTag: String = ""
)

class PrivacyBlockedException(message: String) : IllegalStateException(message)
class ProviderQuotaExceededException(message: String) : IllegalStateException(message)

/**
 * Documented extension interface for plugging new AI backends into PDA.
 *
 * Developers adding a future provider can implement [AiProviderAdapter] and register it in [AiRouter]:
 * 1. Declare supported [AiProviderKind] values in [supportedKinds].
 * 2. Implement [streamChat] respecting [AiProviderConfigEntity.timeoutSeconds], [temperature], and [maxTokens].
 * 3. Implement [testConnection] returning real HTTP/SDK latency and error diagnostics (never log [apiKey]).
 */
interface AiProviderAdapter {
    val supportedKinds: Set<AiProviderKind>

    suspend fun streamChat(
        config: AiProviderConfigEntity,
        apiKey: String?,
        history: List<ChatMessageEntity>,
        userMessage: String,
        systemInstructionText: String,
        attachments: List<ChatAttachment> = emptyList(),
        modelOverride: String? = null,
        onPartialText: (String) -> Unit
    ): String

    suspend fun testConnection(
        config: AiProviderConfigEntity,
        apiKey: String?
    ): ProviderConnectivityResult

    suspend fun fetchAvailableModels(
        config: AiProviderConfigEntity,
        apiKey: String?
    ): List<String> = emptyList()

    suspend fun fetchAvailableModelDetails(
        config: AiProviderConfigEntity,
        apiKey: String?
    ): List<DiscoveredModelInfo> = fetchAvailableModels(config, apiKey).map { id ->
        classifyModelById(id, providerTag = "")
    }
}

object JsonPathExtractor {
    private val json = Json { ignoreUnknownKeys = true }

    fun extract(rawJson: String, path: String): String? {
        val root = runCatching { json.parseToJsonElement(rawJson) }.getOrNull() ?: return null
        if (path.isBlank()) {
            return (root as? JsonPrimitive)?.contentOrNull ?: root.toString()
        }
        var current: JsonElement = root
        val segments = path.split('.')
        for (segment in segments) {
            val bracketIdx = segment.indexOf('[')
            if (bracketIdx >= 0 && segment.endsWith(']')) {
                val field = segment.substring(0, bracketIdx)
                val index = segment.substring(bracketIdx + 1, segment.length - 1).toIntOrNull() ?: return null
                if (field.isNotEmpty()) {
                    current = (current as? JsonObject)?.get(field) ?: return null
                }
                val arr = current as? JsonArray ?: return null
                if (index !in arr.indices) return null
                current = arr[index]
            } else {
                current = (current as? JsonObject)?.get(segment) ?: return null
            }
        }
        return when (current) {
            is JsonPrimitive -> current.contentOrNull ?: current.toString()
            else -> current.toString()
        }
    }

    fun parseHeadersMap(customHeadersJson: String): Map<String, String> {
        if (customHeadersJson.isBlank() || customHeadersJson.trim() == "{}") return emptyMap()
        return runCatching {
            val obj = json.parseToJsonElement(customHeadersJson).jsonObject
            obj.entries.associate { (k, v) -> k to (v.jsonPrimitive.contentOrNull ?: v.toString()) }
        }.getOrDefault(emptyMap())
    }
}

internal object PdaHttpClients {
    val sharedClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .build()
    }
}

class OpenAiCompatibleAdapter(
    private val baseClient: OkHttpClient = PdaHttpClients.sharedClient
) : AiProviderAdapter {
    override val supportedKinds: Set<AiProviderKind> = setOf(
        AiProviderKind.OPENAI_COMPATIBLE,
        AiProviderKind.DEEPSEEK
    )
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun streamChat(
        config: AiProviderConfigEntity,
        apiKey: String?,
        history: List<ChatMessageEntity>,
        userMessage: String,
        systemInstructionText: String,
        attachments: List<ChatAttachment>,
        modelOverride: String?,
        onPartialText: (String) -> Unit
    ): String = withContext(Dispatchers.IO) {
        val rawBaseUrl = config.baseUrl.ifBlank {
            if (config.providerType == AiProviderKind.DEEPSEEK.name) "https://api.deepseek.com/v1" else "https://api.openai.com/v1"
        }
        val validatedBase = KeystoreCryptoManager.validateHttpsEndpoint(rawBaseUrl)
            .getOrElse { throw IllegalArgumentException(it.message ?: "Invalid HTTPS base URL") }
        val path = config.endpointPath.ifBlank { "/chat/completions" }.let {
            if (it.startsWith("/")) it else "/$it"
        }
        val finalUrl = buildTargetUrl(validatedBase + path, config.authMethod, apiKey)

        val effectivePrompt = buildPromptWithDocumentAttachments(userMessage, attachments)
        val imagePayloads = collectImageBase64Payloads(attachments)

        val messages = buildJsonArray {
            if (systemInstructionText.isNotBlank()) {
                add(buildJsonObject {
                    put("role", "system")
                    put("content", systemInstructionText)
                })
            }
            history.filter { it.role == "USER" || it.role == "ASSISTANT" }
                .takeLast(16)
                .forEach { msg ->
                    add(buildJsonObject {
                        put("role", if (msg.role == "USER") "user" else "assistant")
                        put("content", msg.content)
                    })
                }
            add(buildJsonObject {
                put("role", "user")
                if (imagePayloads.isEmpty()) {
                    put("content", effectivePrompt)
                } else {
                    put("content", buildOpenAiMultimodalContent(effectivePrompt, imagePayloads))
                }
            })
        }

        val modelId = modelOverride?.takeIf { it.isNotBlank() } ?: config.modelName.ifBlank { "gpt-4o-mini" }
        val isReasoning = isReasoningOrNewerOpenAiModel(modelId)

        val payload = buildJsonObject {
            put("model", modelId)
            put("messages", messages)
            if (isReasoning) {
                put("max_completion_tokens", config.maxTokens.coerceIn(128, 32768))
                if (abs(config.temperature - 1.0f) < 0.01f) {
                    put("temperature", 1.0)
                }
            } else {
                put("temperature", config.temperature.toDouble())
                put("max_tokens", config.maxTokens.coerceIn(128, 32768))
            }
            put("stream", true)
        }

        val client = baseClient.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(config.timeoutSeconds.coerceIn(5, 180).toLong(), TimeUnit.SECONDS)
            .build()

        val reqBuilder = Request.Builder()
            .url(finalUrl)
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
        applyAuthAndHeaders(reqBuilder, config, apiKey)

        val callContext = currentCoroutineContext()
        executeCancellable(client.newCall(reqBuilder.build())) { resp ->
            if (!resp.isSuccessful) {
                val errBody = resp.body?.string().orEmpty().take(240)
                val safeMsg = sanitizeDiagnosticMessage(
                    extractStructuredHttpError(resp.code, resp.message, errBody, "API"),
                    apiKey
                )
                throw ProviderHttpException(resp.code, safeMsg)
            }
            val contentType = resp.header("Content-Type").orEmpty().lowercase()
            val body = resp.body ?: throw IllegalStateException("Empty response body from provider.")
            if ("text/event-stream" in contentType) {
                val acc = StringBuilder()
                body.charStream().buffered().useLines { lines ->
                    for (line in lines) {
                        callContext.ensureActive()
                        val trimmed = line.trim()
                        if (!trimmed.startsWith("data:")) continue
                        val data = trimmed.removePrefix("data:").trim()
                        if (data == "[DONE]") break
                        val obj = runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull()
                            ?: continue
                        val errObj = obj["error"]?.jsonObject
                        if (errObj != null) {
                            val errMsg = errObj["message"]?.jsonPrimitive?.contentOrNull ?: errObj.toString()
                            throw IllegalStateException("API stream error: $errMsg")
                        }
                        val delta = runCatching {
                            val choices = obj["choices"]?.jsonArray ?: return@runCatching null
                            val first = choices.firstOrNull()?.jsonObject ?: return@runCatching null
                            val deltaObj = first["delta"]?.jsonObject ?: first["message"]?.jsonObject
                            deltaObj?.get("content")?.jsonPrimitive?.contentOrNull
                        }.getOrNull()
                        if (!delta.isNullOrEmpty()) {
                            acc.append(delta)
                            onPartialText(AssistantReplyParser.stripToolTagForDisplay(acc.toString()))
                        }
                    }
                }
                return@executeCancellable acc.toString()
            } else {
                val raw = body.string()
                val errObj = runCatching { json.parseToJsonElement(raw).jsonObject["error"]?.jsonObject }.getOrNull()
                if (errObj != null) {
                    val errMsg = errObj["message"]?.jsonPrimitive?.contentOrNull ?: errObj.toString()
                    throw IllegalStateException("API error: $errMsg")
                }
                val pathToUse = config.responseJsonPath.ifBlank { "choices[0].message.content" }
                val text = JsonPathExtractor.extract(raw, pathToUse).orEmpty()
                if (text.isNotEmpty()) {
                    onPartialText(AssistantReplyParser.stripToolTagForDisplay(text))
                }
                return@executeCancellable text
            }
        }
    }

    override suspend fun testConnection(
        config: AiProviderConfigEntity,
        apiKey: String?
    ): ProviderConnectivityResult = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        runCatching {
            val reply = streamChat(
                config = config.copy(maxTokens = 128),
                apiKey = apiKey,
                history = emptyList(),
                userMessage = "Reply with OK.",
                systemInstructionText = "Connectivity check. Reply briefly.",
                onPartialText = {}
            )
            val latency = System.currentTimeMillis() - start
            ProviderConnectivityResult(
                success = reply.isNotBlank(),
                statusCode = 200,
                latencyMs = latency,
                message = if (reply.isNotBlank()) "Connected in ${latency}ms" else "Connected but returned empty body",
                sampleReply = reply.take(80)
            )
        }.getOrElse { e ->
            val statusCode = (e as? ProviderHttpException)?.statusCode ?: extractHttpStatusCode(e.message)
            ProviderConnectivityResult(
                success = false,
                statusCode = statusCode,
                latencyMs = System.currentTimeMillis() - start,
                message = sanitizeDiagnosticMessage(e.message ?: "Connection failed", apiKey)
            )
        }
    }

    override suspend fun fetchAvailableModels(
        config: AiProviderConfigEntity,
        apiKey: String?
    ): List<String> = fetchAvailableModelDetails(config, apiKey).map { it.id }

    override suspend fun fetchAvailableModelDetails(
        config: AiProviderConfigEntity,
        apiKey: String?
    ): List<DiscoveredModelInfo> = withContext(Dispatchers.IO) {
        val rawBaseUrl = config.baseUrl.ifBlank {
            if (config.providerType == AiProviderKind.DEEPSEEK.name) "https://api.deepseek.com/v1" else "https://api.openai.com/v1"
        }
        val validatedBase = KeystoreCryptoManager.validateHttpsEndpoint(rawBaseUrl)
            .getOrElse { throw IllegalArgumentException(it.message ?: "Invalid HTTPS base URL") }
        val providerTag = if (config.providerType == AiProviderKind.DEEPSEEK.name) "DeepSeek API" else "OpenAI Compatible"

        val collected = LinkedHashMap<String, DiscoveredModelInfo>()
        var afterCursor: String? = null
        val seenCursors = mutableSetOf<String>()
        var pages = 0

        while (pages < 10) {
            pages++
            val baseModelsUrl = if (afterCursor.isNullOrBlank()) {
                "$validatedBase/models"
            } else {
                appendQueryParam("$validatedBase/models", "after", afterCursor)
            }
            val url = buildTargetUrl(baseModelsUrl, config.authMethod, apiKey)
            val reqBuilder = Request.Builder().url(url).get()
            applyAuthAndHeaders(reqBuilder, config, apiKey)

            var nextCursor: String? = null
            executeCancellable(baseClient.newCall(reqBuilder.build())) { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val safeMsg = sanitizeDiagnosticMessage(
                        extractStructuredHttpError(resp.code, resp.message, raw, providerTag),
                        apiKey
                    )
                    throw ProviderHttpException(resp.code, safeMsg)
                }
                val root = json.parseToJsonElement(raw).jsonObject
                val arr = root["data"]?.jsonArray ?: JsonArray(emptyList())
                arr.forEach { el ->
                    val obj = el.jsonObject
                    val id = obj["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                    if (id.isNotEmpty() && id !in collected) {
                        val owner = obj["owned_by"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        collected[id] = classifyModelById(
                            id = id,
                            displayName = id,
                            family = owner,
                            providerTag = providerTag
                        )
                    }
                }
                val hasMore = root["has_more"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false
                if (hasMore) {
                    val candidateCursor = root["last_id"]?.jsonPrimitive?.contentOrNull
                        ?: root["next_cursor"]?.jsonPrimitive?.contentOrNull
                        ?: arr.lastOrNull()?.jsonObject?.get("id")?.jsonPrimitive?.contentOrNull
                    if (!candidateCursor.isNullOrBlank() && seenCursors.add(candidateCursor)) {
                        nextCursor = candidateCursor
                    }
                }
            }
            if (nextCursor == null) break
            afterCursor = nextCursor
        }
        collected.values.sortedWith(
            compareByDescending<DiscoveredModelInfo> { it.isChatRecommended }.thenBy { it.id }
        )
    }
}

class GeminiRestAdapter(
    private val baseClient: OkHttpClient = PdaHttpClients.sharedClient
) : AiProviderAdapter {
    override val supportedKinds: Set<AiProviderKind> = setOf(AiProviderKind.GEMINI_REST)
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun streamChat(
        config: AiProviderConfigEntity,
        apiKey: String?,
        history: List<ChatMessageEntity>,
        userMessage: String,
        systemInstructionText: String,
        attachments: List<ChatAttachment>,
        modelOverride: String?,
        onPartialText: (String) -> Unit
    ): String = withContext(Dispatchers.IO) {
        val validatedBase = KeystoreCryptoManager.validateHttpsEndpoint(
            config.baseUrl.ifBlank { "https://generativelanguage.googleapis.com/v1beta" }
        ).getOrElse { throw IllegalArgumentException(it.message ?: "Invalid HTTPS base URL") }

        val model = modelOverride?.takeIf { it.isNotBlank() } ?: config.modelName.ifBlank { DEFAULT_GEMINI_MODEL }
        val endpoint = resolveGeminiEndpointPath(config.endpointPath, model)
        val rawUrl = "$validatedBase${if (endpoint.startsWith("/")) endpoint else "/$endpoint"}"
        val finalUrl = buildTargetUrl(rawUrl, config.authMethod, apiKey)

        val effectivePrompt = buildPromptWithDocumentAttachments(userMessage, attachments)
        val imagePayloads = collectImageBase64Payloads(attachments)

        val contents = buildJsonArray {
            history.filter { it.role == "USER" || it.role == "ASSISTANT" }
                .takeLast(16)
                .forEach { msg ->
                    add(buildJsonObject {
                        put("role", if (msg.role == "USER") "user" else "model")
                        put("parts", buildJsonArray {
                            add(buildJsonObject { put("text", msg.content) })
                        })
                    })
                }
            add(buildJsonObject {
                put("role", "user")
                put("parts", buildGeminiUserParts(effectivePrompt, imagePayloads))
            })
        }

        val payload = buildJsonObject {
            if (systemInstructionText.isNotBlank()) {
                put("systemInstruction", buildJsonObject {
                    put("parts", buildJsonArray {
                        add(buildJsonObject { put("text", systemInstructionText) })
                    })
                })
            }
            put("contents", contents)
            put("generationConfig", buildJsonObject {
                put("temperature", config.temperature.toDouble())
                put("maxOutputTokens", config.maxTokens.coerceIn(128, 32768))
            })
        }

        val client = buildScopedHttpClient(
            baseClient = baseClient,
            timeoutSeconds = config.timeoutSeconds,
            isStreaming = true
        )

        val reqBuilder = Request.Builder()
            .url(finalUrl)
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
        applyAuthAndHeaders(reqBuilder, config, apiKey, defaultApiKeyHeader = "x-goog-api-key")

        val callContext = currentCoroutineContext()
        executeCancellable(client.newCall(reqBuilder.build())) { resp ->
            if (!resp.isSuccessful) {
                val errBody = readCappedBody(resp.body, MAX_ERROR_BODY_BYTES)
                val safeMsg = buildGeminiHttpErrorMessage(
                    code = resp.code,
                    httpMessage = resp.message,
                    rawBody = errBody,
                    retryAfterHeader = resp.header("Retry-After"),
                    apiKey = apiKey
                )
                throw ProviderHttpException(resp.code, safeMsg)
            }
            val contentType = resp.header("Content-Type").orEmpty().lowercase()
            val body = resp.body ?: throw IllegalStateException("Empty response body from Gemini REST.")

            if ("text/event-stream" in contentType) {
                val acc = StringBuilder()
                val eventDataBuffer = StringBuilder()
                var lastEmittedDisplay = ""
                var lastBlockDiagnostic: String? = null
                var malformedChunkCount = 0

                fun processSsePayload(data: String) {
                    val trimmedData = data.trim()
                    if (trimmedData.isEmpty() || trimmedData == "[DONE]") return
                    val parsed = runCatching { json.parseToJsonElement(trimmedData) }.getOrNull()
                    val obj = parsed as? JsonObject
                    if (obj == null) {
                        malformedChunkCount++
                        return
                    }
                    extractGeminiErrorMessage(obj)?.let { err ->
                        val safeErr = sanitizeDiagnosticMessage(err, apiKey)
                        throw IllegalStateException("Gemini REST error: $safeErr")
                    }
                    extractGeminiBlockReason(obj, apiKey)?.let { lastBlockDiagnostic = it }
                    val chunkText = extractGeminiCandidateText(obj)
                    if (chunkText.isNotEmpty()) {
                        acc.append(chunkText)
                        val display = AssistantReplyParser.stripToolTagForDisplay(acc.toString())
                        if (display != lastEmittedDisplay) {
                            lastEmittedDisplay = display
                            onPartialText(display)
                        }
                    }
                }

                body.charStream().buffered().useLines { lines ->
                    for (line in lines) {
                        callContext.ensureActive()
                        if (line.isBlank()) {
                            if (eventDataBuffer.isNotEmpty()) {
                                processSsePayload(eventDataBuffer.toString())
                                eventDataBuffer.setLength(0)
                            }
                            continue
                        }
                        val trimmed = line.trim()
                        if (trimmed.startsWith(":")) continue
                        if (!trimmed.startsWith("data:")) continue
                        val dataPart = trimmed.removePrefix("data:").trim()
                        if (dataPart == "[DONE]") {
                            if (eventDataBuffer.isNotEmpty()) {
                                processSsePayload(eventDataBuffer.toString())
                                eventDataBuffer.setLength(0)
                            }
                            break
                        }
                        if (dataPart.isEmpty()) continue
                        if (eventDataBuffer.isEmpty() && isCompleteJsonObject(dataPart)) {
                            // Handle single-line back-to-back `data: {...}` streams with no blank separator
                            processSsePayload(dataPart)
                        } else {
                            if (eventDataBuffer.isNotEmpty()) eventDataBuffer.append('\n')
                            eventDataBuffer.append(dataPart)
                        }
                    }
                }
                if (eventDataBuffer.isNotEmpty()) {
                    processSsePayload(eventDataBuffer.toString())
                    eventDataBuffer.setLength(0)
                }
                val resultText = acc.toString()
                if (resultText.isBlank()) {
                    if (lastBlockDiagnostic != null) {
                        throw IllegalStateException("Gemini REST blocked response: $lastBlockDiagnostic")
                    }
                    if (malformedChunkCount > 0) {
                        throw IllegalStateException("Gemini REST stream returned malformed JSON chunk(s) with no readable text.")
                    }
                }
                return@executeCancellable resultText
            } else {
                val raw = readCappedBody(body, MAX_NON_STREAM_BODY_BYTES)
                val parsedElement = runCatching { json.parseToJsonElement(raw) }.getOrNull()
                val parsedObj = parsedElement as? JsonObject
                val parsedArr = parsedElement as? JsonArray

                val customPath = config.responseJsonPath
                    .takeIf { it.isNotBlank() && it != "choices[0].message.content" && it != "candidates[0].content.parts[0].text" }

                val text: String
                var arrayBlockDiagnostic: String? = null
                if (parsedArr != null) {
                    val acc = StringBuilder()
                    parsedArr.forEach { el ->
                        val itemObj = el as? JsonObject ?: return@forEach
                        extractGeminiErrorMessage(itemObj)?.let { err ->
                            val safeErr = sanitizeDiagnosticMessage(err, apiKey)
                            throw IllegalStateException("Gemini REST error: $safeErr")
                        }
                        extractGeminiBlockReason(itemObj, apiKey)?.let { arrayBlockDiagnostic = it }
                        acc.append(extractGeminiCandidateText(itemObj))
                    }
                    text = acc.toString()
                } else {
                    if (parsedObj != null) {
                        extractGeminiErrorMessage(parsedObj)?.let { err ->
                            val safeErr = sanitizeDiagnosticMessage(err, apiKey)
                            throw IllegalStateException("Gemini REST error: $safeErr")
                        }
                    } else if (raw.isNotBlank()) {
                        throw IllegalStateException("Gemini REST returned a malformed non-JSON response.")
                    }
                    text = if (customPath != null) {
                        JsonPathExtractor.extract(raw, customPath).orEmpty()
                    } else {
                        parsedObj?.let { extractGeminiCandidateText(it) }
                            ?: JsonPathExtractor.extract(raw, "candidates[0].content.parts[0].text").orEmpty()
                    }
                }

                if (text.isBlank()) {
                    val blockReason = arrayBlockDiagnostic ?: parsedObj?.let { extractGeminiBlockReason(it, apiKey) }
                    if (blockReason != null) {
                        throw IllegalStateException("Gemini REST blocked response: $blockReason")
                    }
                }
                if (text.isNotEmpty()) {
                    onPartialText(AssistantReplyParser.stripToolTagForDisplay(text))
                }
                return@executeCancellable text
            }
        }
    }

    private fun isCompleteJsonObject(raw: String): Boolean {
        if (!raw.startsWith('{') || !raw.endsWith('}')) return false
        return runCatching { json.parseToJsonElement(raw) is JsonObject }.getOrDefault(false)
    }

    private fun extractGeminiErrorMessage(obj: JsonObject): String? {
        val errEl = obj["error"] ?: return null
        return when (errEl) {
            is JsonObject -> (errEl["message"] as? JsonPrimitive)?.contentOrNull ?: errEl.toString()
            is JsonPrimitive -> errEl.contentOrNull ?: errEl.toString()
            else -> errEl.toString()
        }
    }

    private fun extractGeminiBlockReason(obj: JsonObject, apiKey: String?): String? {
        val feedback = obj["promptFeedback"] as? JsonObject
        val promptBlock = (feedback?.get("blockReason") as? JsonPrimitive)?.contentOrNull
        if (!promptBlock.isNullOrBlank()) {
            val detail = (feedback.get("blockReasonMessage") as? JsonPrimitive)?.contentOrNull
                ?.takeIf { it.isNotBlank() }
                ?.let { ": ${sanitizeDiagnosticMessage(it, apiKey).take(120)}" }
                .orEmpty()
            return "prompt blocked ($promptBlock$detail)"
        }

        val candidates = obj["candidates"] as? JsonArray
        val firstCandidate = candidates?.firstOrNull() as? JsonObject
        val finishReason = (firstCandidate?.get("finishReason") as? JsonPrimitive)?.contentOrNull
        if (finishReason in BLOCKED_FINISH_REASONS) return "finishReason=$finishReason"
        return null
    }

    private fun extractGeminiCandidateText(obj: JsonObject): String {
        val candidates = obj["candidates"] as? JsonArray ?: return ""
        val firstCandidate = candidates.firstOrNull() as? JsonObject ?: return ""
        val content = firstCandidate["content"] as? JsonObject ?: return ""
        val parts = content["parts"] as? JsonArray ?: return ""
        return buildString {
            parts.forEach { part ->
                val partObj = part as? JsonObject ?: return@forEach
                val isThought = (partObj["thought"] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull() == true
                if (isThought) return@forEach
                val text = (partObj["text"] as? JsonPrimitive)?.contentOrNull
                if (!text.isNullOrEmpty()) append(text)
            }
        }
    }

    override suspend fun testConnection(
        config: AiProviderConfigEntity,
        apiKey: String?
    ): ProviderConnectivityResult = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        runCatching {
            val reply = streamChat(
                config = config.copy(maxTokens = 64),
                apiKey = apiKey,
                history = emptyList(),
                userMessage = "Reply with OK.",
                systemInstructionText = "Connectivity check.",
                onPartialText = {}
            )
            val latency = System.currentTimeMillis() - start
            ProviderConnectivityResult(
                success = reply.isNotBlank(),
                statusCode = 200,
                latencyMs = latency,
                message = if (reply.isNotBlank()) "Connected in ${latency}ms" else "Connected with empty text",
                sampleReply = reply.take(80)
            )
        }.getOrElse { e ->
            val statusCode = (e as? ProviderHttpException)?.statusCode ?: extractHttpStatusCode(e.message)
            ProviderConnectivityResult(
                success = false,
                statusCode = statusCode,
                latencyMs = System.currentTimeMillis() - start,
                message = sanitizeDiagnosticMessage(e.message ?: "Gemini REST test failed", apiKey)
            )
        }
    }

    override suspend fun fetchAvailableModels(
        config: AiProviderConfigEntity,
        apiKey: String?
    ): List<String> = fetchAvailableModelDetails(config, apiKey).map { it.id }

    override suspend fun fetchAvailableModelDetails(
        config: AiProviderConfigEntity,
        apiKey: String?
    ): List<DiscoveredModelInfo> = withContext(Dispatchers.IO) {
        val validatedBase = KeystoreCryptoManager.validateHttpsEndpoint(
            config.baseUrl.ifBlank { "https://generativelanguage.googleapis.com/v1beta" }
        ).getOrElse { throw IllegalArgumentException(it.message ?: "Invalid HTTPS base URL") }

        val collected = LinkedHashMap<String, DiscoveredModelInfo>()
        var pageToken: String? = null
        val seenTokens = mutableSetOf<String>()
        var pageCount = 0
        val callContext = currentCoroutineContext()
        val discoveryClient = buildScopedHttpClient(
            baseClient = baseClient,
            timeoutSeconds = config.timeoutSeconds,
            isStreaming = false
        )

        while (pageCount < 20) {
            callContext.ensureActive()
            pageCount++
            var pagedUrl = appendQueryParam("$validatedBase/models", "pageSize", "1000")
            if (!pageToken.isNullOrBlank()) {
                pagedUrl = appendQueryParam(pagedUrl, "pageToken", pageToken)
            }
            val url = buildTargetUrl(pagedUrl, config.authMethod, apiKey)
            val reqBuilder = Request.Builder().url(url).get()
            applyAuthAndHeaders(reqBuilder, config, apiKey, defaultApiKeyHeader = "x-goog-api-key")

            var nextToken: String? = null
            executeCancellable(discoveryClient.newCall(reqBuilder.build())) { resp ->
                if (!resp.isSuccessful) {
                    val rawErr = readCappedBody(resp.body, MAX_ERROR_BODY_BYTES)
                    val safeMsg = buildGeminiHttpErrorMessage(
                        code = resp.code,
                        httpMessage = resp.message,
                        rawBody = rawErr,
                        retryAfterHeader = resp.header("Retry-After"),
                        apiKey = apiKey
                    )
                    throw ProviderHttpException(resp.code, safeMsg)
                }
                val raw = readCappedBody(resp.body, MAX_MODEL_DISCOVERY_BODY_BYTES)
                val root = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
                    ?: throw IllegalStateException("Gemini REST model discovery returned an unexpected non-JSON response.")
                val arr = root["models"] as? JsonArray ?: JsonArray(emptyList())
                arr.forEach { el ->
                    val obj = el as? JsonObject ?: return@forEach
                    val rawName = (obj["name"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                    val id = rawName.removePrefix("models/")
                    if (id.isNotEmpty() && id !in collected) {
                        val displayName = (obj["displayName"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty().ifBlank { id }
                        val methods = (obj["supportedGenerationMethods"] as? JsonArray)
                            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                            .orEmpty()
                        val inputLimit = (obj["inputTokenLimit"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
                        val outputLimit = (obj["outputTokenLimit"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
                        collected[id] = classifyGeminiRestModel(
                            id = id,
                            displayName = displayName,
                            methods = methods,
                            inputTokenLimit = inputLimit,
                            outputTokenLimit = outputLimit
                        )
                    }
                }
                val token = (root["nextPageToken"] as? JsonPrimitive)?.contentOrNull?.trim()
                if (!token.isNullOrBlank() && seenTokens.add(token)) {
                    nextToken = token
                }
            }
            if (nextToken == null) break
            pageToken = nextToken
        }
        collected.values.sortedWith(
            compareByDescending<DiscoveredModelInfo> { it.isChatRecommended }.thenBy { it.id }
        )
    }

    companion object {
        const val DEFAULT_GEMINI_MODEL = "gemini-4-hydrogen"
        const val FAST_LITE_GEMINI_MODEL = "gemini-3.5-flash-lite"
        private const val MAX_ERROR_BODY_BYTES = 8_192L
        private const val MAX_MODEL_DISCOVERY_BODY_BYTES = 2_097_152L
        private const val MAX_NON_STREAM_BODY_BYTES = 4_194_304L
        private val VALID_MODEL_ID_REGEX = Regex("^[A-Za-z0-9._-]+$")
        private val STALE_MODEL_PATH_REGEX = Regex("(?i)(/?models/)([^/:?]+)((?::[^/?]+)?(?:\\?.*)?)")
        private val BLOCKED_FINISH_REASONS = setOf(
            "SAFETY",
            "RECITATION",
            "BLOCKLIST",
            "PROHIBITED_CONTENT",
            "SPII",
            "IMAGE_SAFETY",
            "MALFORMED_FUNCTION_CALL"
        )

        private fun buildGeminiHttpErrorMessage(
            code: Int,
            httpMessage: String,
            rawBody: String,
            retryAfterHeader: String?,
            apiKey: String?
        ): String {
            val statusHint = when (code) {
                400 -> " — check the model ID, request parameters, or API key format"
                401 -> " — check that your Gemini API key is valid"
                403 -> " — verify API key permissions/restrictions in Google AI Studio"
                404 -> " — model not found or deprecated; run Discover Models in API Settings"
                429 -> retryAfterHeader?.trim()?.takeIf { it.isNotBlank() }?.let { " (retry after ${it}s)" }
                    ?: " — quota or rate limit reached"
                in 500..599 -> " — Gemini service temporarily unavailable; try again shortly"
                else -> ""
            }
            return sanitizeDiagnosticMessage(
                extractStructuredHttpError(code, httpMessage, rawBody, "Gemini REST") + statusHint,
                apiKey
            )
        }

        fun resolveGeminiEndpointPath(configuredPath: String, selectedModel: String): String {
            val rawModel = selectedModel.trim().removePrefix("models/")
            val cleanModel = rawModel.ifBlank { DEFAULT_GEMINI_MODEL }
            if (!VALID_MODEL_ID_REGEX.matches(cleanModel)) {
                throw IllegalArgumentException("Invalid Gemini model ID. Use letters, numbers, dots, underscores, or hyphens only.")
            }
            val trimmed = configuredPath.trim()
            val match = if (trimmed.isNotBlank() && "{{model}}" !in trimmed) {
                STALE_MODEL_PATH_REGEX.find(trimmed)
            } else null
            val substituted = when {
                trimmed.isBlank() || trimmed.equals("/chat/completions", ignoreCase = true) ->
                    "/models/$cleanModel:streamGenerateContent?alt=sse"
                "{{model}}" in trimmed -> trimmed.replace("{{model}}", cleanModel)
                match != null -> trimmed.replaceRange(
                    match.range,
                    "${match.groupValues[1]}$cleanModel${match.groupValues[3]}"
                )
                else -> trimmed
            }
            return if (":streamGenerateContent" in substituted && "alt=" !in substituted) {
                val sep = if ('?' in substituted) '&' else '?'
                "$substituted${sep}alt=sse"
            } else {
                substituted
            }
        }
    }
}

internal class ProviderHttpException(
    val statusCode: Int,
    message: String
) : IllegalStateException(message)

internal fun extractHttpStatusCode(message: String?): Int? {
    if (message.isNullOrBlank()) return null
    return Regex("\\bHTTP\\s+(\\d{3})\\b", RegexOption.IGNORE_CASE)
        .find(message)
        ?.groupValues
        ?.getOrNull(1)
        ?.toIntOrNull()
}

internal fun sanitizeDiagnosticMessage(message: String, secret: String?): String {
    var clean = message
        .replace(Regex("([?&]key=)[^&\\s]+", RegexOption.IGNORE_CASE), "$1[REDACTED]")
        .replace(Regex("(Bearer\\s+)[^\\s,;]+", RegexOption.IGNORE_CASE), "$1[REDACTED]")
        .replace(Regex("(x-(?:goog-)?api-key[\"']?\\s*[:=]\\s*[\"']?)[^\\s,;\"']+", RegexOption.IGNORE_CASE), "$1[REDACTED]")
        .replace(Regex("\\bAIza[0-9A-Za-z_\\-]{16,}\\b"), "[REDACTED]")
    val trimmedSecret = secret?.trim().orEmpty()
    if (trimmedSecret.length >= 4) {
        clean = clean.replace(trimmedSecret, "[REDACTED]")
        val urlEncoded = runCatching { URLEncoder.encode(trimmedSecret, "UTF-8") }.getOrNull().orEmpty()
        if (urlEncoded.length >= 4 && urlEncoded != trimmedSecret) {
            clean = clean.replace(urlEncoded, "[REDACTED]")
        }
    }
    return clean
}

internal fun buildScopedHttpClient(
    baseClient: OkHttpClient,
    timeoutSeconds: Int,
    isStreaming: Boolean
): OkHttpClient {
    val timeout = timeoutSeconds.coerceIn(5, 180).toLong()
    val connect = minOf(15L, timeout)
    val write = minOf(30L, timeout)
    val call = if (isStreaming) (timeout * 3L).coerceAtMost(360L) else (timeout + 5L).coerceAtMost(120L)
    return baseClient.newBuilder()
        .connectTimeout(connect, TimeUnit.SECONDS)
        .readTimeout(timeout, TimeUnit.SECONDS)
        .writeTimeout(write, TimeUnit.SECONDS)
        .callTimeout(call, TimeUnit.SECONDS)
        .build()
}

internal fun readCappedBody(body: ResponseBody?, maxBytes: Long): String {
    if (body == null) return ""
    val source = body.source()
    source.request(maxBytes)
    val buffer = source.buffer
    val bytesToRead = minOf(buffer.size, maxBytes)
    return buffer.snapshot(bytesToRead.toInt()).utf8()
}

class CustomRestAdapter(
    private val baseClient: OkHttpClient = PdaHttpClients.sharedClient
) : AiProviderAdapter {
    override val supportedKinds: Set<AiProviderKind> = setOf(AiProviderKind.CUSTOM_REST)

    override suspend fun streamChat(
        config: AiProviderConfigEntity,
        apiKey: String?,
        history: List<ChatMessageEntity>,
        userMessage: String,
        systemInstructionText: String,
        attachments: List<ChatAttachment>,
        modelOverride: String?,
        onPartialText: (String) -> Unit
    ): String = withContext(Dispatchers.IO) {
        val validatedBase = KeystoreCryptoManager.validateHttpsEndpoint(config.baseUrl)
            .getOrElse { throw IllegalArgumentException(it.message ?: "Invalid HTTPS URL") }
        val path = config.endpointPath.trim().let {
            when {
                it.isEmpty() -> ""
                it.startsWith("/") -> it
                else -> "/$it"
            }
        }
        val finalUrl = buildTargetUrl(validatedBase + path, config.authMethod, apiKey)

        val effectivePrompt = buildPromptWithDocumentAttachments(userMessage, attachments)
        val escapedPrompt = escapeJsonString(effectivePrompt)
        val escapedSystem = escapeJsonString(systemInstructionText)
        val escapedModel = escapeJsonString(modelOverride?.takeIf { it.isNotBlank() } ?: config.modelName)
        val template = config.requestBodyTemplate.ifBlank {
            """{"model":"{{model}}","system":"{{system}}","prompt":"{{prompt}}","temperature":{{temperature}},"max_tokens":{{max_tokens}}}"""
        }
        val requestJson = template
            .replace("{{prompt}}", escapedPrompt)
            .replace("{{system}}", escapedSystem)
            .replace("{{model}}", escapedModel)
            .replace("{{temperature}}", config.temperature.toString())
            .replace("{{max_tokens}}", config.maxTokens.toString())

        val client = baseClient.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(config.timeoutSeconds.coerceIn(5, 180).toLong(), TimeUnit.SECONDS)
            .build()

        val reqBuilder = Request.Builder()
            .url(finalUrl)
            .post(requestJson.toRequestBody("application/json".toMediaType()))
        applyAuthAndHeaders(reqBuilder, config, apiKey)

        executeCancellable(client.newCall(reqBuilder.build())) { resp ->
            if (!resp.isSuccessful) {
                val errBody = resp.body?.string().orEmpty().take(240)
                val safeMsg = sanitizeDiagnosticMessage(
                    extractStructuredHttpError(resp.code, resp.message, errBody, "Custom API"),
                    apiKey
                )
                throw ProviderHttpException(resp.code, safeMsg)
            }
            val raw = resp.body?.string().orEmpty()
            val text = if (config.responseJsonPath.isBlank()) {
                JsonPathExtractor.extract(raw, "reply")
                    ?: JsonPathExtractor.extract(raw, "text")
                    ?: JsonPathExtractor.extract(raw, "output")
                    ?: JsonPathExtractor.extract(raw, "choices[0].message.content")
                    ?: raw
            } else {
                JsonPathExtractor.extract(raw, config.responseJsonPath)
                    ?: throw IllegalStateException("Response path '${config.responseJsonPath}' not found in JSON.")
            }
            onPartialText(AssistantReplyParser.stripToolTagForDisplay(text))
            text
        }
    }

    override suspend fun testConnection(
        config: AiProviderConfigEntity,
        apiKey: String?
    ): ProviderConnectivityResult = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        runCatching {
            val reply = streamChat(
                config = config,
                apiKey = apiKey,
                history = emptyList(),
                userMessage = "Ping",
                systemInstructionText = "Reply briefly.",
                onPartialText = {}
            )
            val latency = System.currentTimeMillis() - start
            ProviderConnectivityResult(
                success = reply.isNotBlank(),
                statusCode = 200,
                latencyMs = latency,
                message = "Connected in ${latency}ms",
                sampleReply = reply.take(80)
            )
        }.getOrElse { e ->
            val statusCode = (e as? ProviderHttpException)?.statusCode ?: extractHttpStatusCode(e.message)
            ProviderConnectivityResult(
                success = false,
                statusCode = statusCode,
                latencyMs = System.currentTimeMillis() - start,
                message = sanitizeDiagnosticMessage(e.message ?: "Custom endpoint test failed", apiKey)
            )
        }
    }

    private fun escapeJsonString(input: String): String {
        val encoded = JsonPrimitive(input).toString()
        return if (encoded.length >= 2) encoded.substring(1, encoded.length - 1) else ""
    }
}

class AnthropicClaudeAdapter(
    private val baseClient: OkHttpClient = PdaHttpClients.sharedClient
) : AiProviderAdapter {
    override val supportedKinds: Set<AiProviderKind> = setOf(AiProviderKind.ANTHROPIC_CLAUDE)
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun streamChat(
        config: AiProviderConfigEntity,
        apiKey: String?,
        history: List<ChatMessageEntity>,
        userMessage: String,
        systemInstructionText: String,
        attachments: List<ChatAttachment>,
        modelOverride: String?,
        onPartialText: (String) -> Unit
    ): String = withContext(Dispatchers.IO) {
        val validatedBase = KeystoreCryptoManager.validateHttpsEndpoint(
            config.baseUrl.ifBlank { "https://api.anthropic.com" }
        ).getOrElse { throw IllegalArgumentException(it.message ?: "Invalid Anthropic HTTPS URL") }
        val cleanBase = validatedBase.removeSuffix("/v1").trimEnd('/')
        val rawPath = config.endpointPath.trim()
        val path = if (rawPath.isBlank() || rawPath == "/chat/completions") {
            "/v1/messages"
        } else if (rawPath.startsWith("/")) {
            rawPath
        } else {
            "/$rawPath"
        }
        val finalUrl = buildTargetUrl(cleanBase + path, config.authMethod, apiKey)

        val effectivePrompt = buildPromptWithDocumentAttachments(userMessage, attachments)
        val imagePayloads = collectImageBase64Payloads(attachments)

        val normalizedTurns = mutableListOf<Pair<String, String>>()
        history.filter { it.role == "USER" || it.role == "ASSISTANT" }
            .takeLast(16)
            .forEach { msg ->
                val role = if (msg.role == "USER") "user" else "assistant"
                val content = msg.content.trim()
                if (content.isNotEmpty()) {
                    if (normalizedTurns.isEmpty() && role == "assistant") {
                        return@forEach
                    }
                    if (normalizedTurns.isNotEmpty() && normalizedTurns.last().first == role) {
                        val prev = normalizedTurns.removeAt(normalizedTurns.lastIndex)
                        normalizedTurns.add(role to "${prev.second}\n\n$content")
                    } else {
                        normalizedTurns.add(role to content)
                    }
                }
            }

        val messages = buildJsonArray {
            val pendingUserText = if (normalizedTurns.lastOrNull()?.first == "user") {
                val lastUser = normalizedTurns.removeAt(normalizedTurns.lastIndex)
                "${lastUser.second}\n\n$effectivePrompt"
            } else {
                effectivePrompt
            }
            normalizedTurns.forEach { (role, text) ->
                add(buildJsonObject {
                    put("role", role)
                    put("content", text)
                })
            }
            add(buildJsonObject {
                put("role", "user")
                if (imagePayloads.isEmpty()) {
                    put("content", pendingUserText)
                } else {
                    put("content", buildJsonArray {
                        imagePayloads.forEach { (mime, b64) ->
                            add(buildJsonObject {
                                put("type", "image")
                                put("source", buildJsonObject {
                                    put("type", "base64")
                                    put("media_type", mime)
                                    put("data", b64)
                                })
                            })
                        }
                        add(buildJsonObject {
                            put("type", "text")
                            put("text", pendingUserText)
                        })
                    })
                }
            })
        }

        val modelId = modelOverride?.takeIf { it.isNotBlank() }
            ?: config.modelName.ifBlank { "claude-sonnet-4-20250514" }

        val payload = buildJsonObject {
            put("model", modelId)
            put("max_tokens", config.maxTokens.coerceIn(128, 16384))
            if (systemInstructionText.isNotBlank()) {
                put("system", systemInstructionText)
            }
            put("temperature", config.temperature.coerceIn(0f, 1f).toDouble())
            put("stream", true)
            put("messages", messages)
        }

        val client = baseClient.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(config.timeoutSeconds.coerceIn(5, 180).toLong(), TimeUnit.SECONDS)
            .build()

        val reqBuilder = Request.Builder()
            .url(finalUrl)
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .header("anthropic-version", "2023-06-01")
        applyAuthAndHeaders(reqBuilder, config, apiKey, defaultApiKeyHeader = "x-api-key")

        val callContext = currentCoroutineContext()
        executeCancellable(client.newCall(reqBuilder.build())) { resp ->
            if (!resp.isSuccessful) {
                val errBody = resp.body?.string().orEmpty().take(240)
                val safeMsg = sanitizeDiagnosticMessage(
                    extractStructuredHttpError(resp.code, resp.message, errBody, "Claude"),
                    apiKey
                )
                throw ProviderHttpException(resp.code, safeMsg)
            }
            val contentType = resp.header("Content-Type").orEmpty().lowercase()
            val body = resp.body ?: throw IllegalStateException("Empty response body from Anthropic Claude.")
            if ("text/event-stream" in contentType) {
                val acc = StringBuilder()
                body.charStream().buffered().useLines { lines ->
                    for (line in lines) {
                        callContext.ensureActive()
                        val trimmed = line.trim()
                        if (!trimmed.startsWith("data:")) continue
                        val data = trimmed.removePrefix("data:").trim()
                        if (data.isEmpty() || data == "[DONE]") continue
                        val obj = runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull() ?: continue
                        val eventType = obj["type"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        if (eventType == "error") {
                            val errMsg = obj["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
                                ?: obj["error"]?.toString()
                                ?: "Anthropic stream error"
                            throw IllegalStateException("Claude error: $errMsg")
                        }
                        if (eventType == "content_block_delta") {
                            val deltaObj = obj["delta"]?.jsonObject
                            val deltaType = deltaObj?.get("type")?.jsonPrimitive?.contentOrNull
                            if (deltaType == "text_delta") {
                                val text = deltaObj["text"]?.jsonPrimitive?.contentOrNull
                                if (!text.isNullOrEmpty()) {
                                    acc.append(text)
                                    onPartialText(AssistantReplyParser.stripToolTagForDisplay(acc.toString()))
                                }
                            }
                        } else if (eventType == "message_stop") {
                            break
                        }
                    }
                }
                return@executeCancellable acc.toString()
            } else {
                val raw = body.string()
                val obj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
                val errObj = obj?.get("error")?.jsonObject
                if (errObj != null) {
                    val errMsg = errObj["message"]?.jsonPrimitive?.contentOrNull ?: errObj.toString()
                    throw IllegalStateException("Claude error: $errMsg")
                }
                val text = obj?.get("content")?.jsonArray
                    ?.mapNotNull { el ->
                        val block = el.jsonObject
                        if (block["type"]?.jsonPrimitive?.contentOrNull == "text") {
                            block["text"]?.jsonPrimitive?.contentOrNull
                        } else null
                    }
                    ?.joinToString("")
                    ?.ifBlank { null }
                    ?: JsonPathExtractor.extract(raw, config.responseJsonPath.ifBlank { "content[0].text" }).orEmpty()
                if (text.isNotEmpty()) {
                    onPartialText(AssistantReplyParser.stripToolTagForDisplay(text))
                }
                return@executeCancellable text
            }
        }
    }

    override suspend fun testConnection(
        config: AiProviderConfigEntity,
        apiKey: String?
    ): ProviderConnectivityResult = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        runCatching {
            val reply = streamChat(
                config = config.copy(maxTokens = 64),
                apiKey = apiKey,
                history = emptyList(),
                userMessage = "Reply with OK.",
                systemInstructionText = "Connectivity check.",
                onPartialText = {}
            )
            val latency = System.currentTimeMillis() - start
            ProviderConnectivityResult(
                success = reply.isNotBlank(),
                statusCode = 200,
                latencyMs = latency,
                message = if (reply.isNotBlank()) "Claude responded in ${latency}ms" else "Connected with empty text",
                sampleReply = reply.take(80)
            )
        }.getOrElse { e ->
            val statusCode = (e as? ProviderHttpException)?.statusCode ?: extractHttpStatusCode(e.message)
            ProviderConnectivityResult(
                success = false,
                statusCode = statusCode,
                latencyMs = System.currentTimeMillis() - start,
                message = sanitizeDiagnosticMessage(e.message ?: "Claude connectivity check failed", apiKey)
            )
        }
    }

    override suspend fun fetchAvailableModels(
        config: AiProviderConfigEntity,
        apiKey: String?
    ): List<String> = fetchAvailableModelDetails(config, apiKey).map { it.id }

    override suspend fun fetchAvailableModelDetails(
        config: AiProviderConfigEntity,
        apiKey: String?
    ): List<DiscoveredModelInfo> = withContext(Dispatchers.IO) {
        val validatedBase = KeystoreCryptoManager.validateHttpsEndpoint(
            config.baseUrl.ifBlank { "https://api.anthropic.com" }
        ).getOrElse { throw IllegalArgumentException(it.message ?: "Invalid Anthropic HTTPS URL") }
        val cleanBase = validatedBase.removeSuffix("/v1").trimEnd('/')

        val collected = LinkedHashMap<String, DiscoveredModelInfo>()
        var afterId: String? = null
        val seenIds = mutableSetOf<String>()
        var pages = 0

        while (pages < 20) {
            pages++
            var pagedUrl = appendQueryParam("$cleanBase/v1/models", "limit", "100")
            if (!afterId.isNullOrBlank()) {
                pagedUrl = appendQueryParam(pagedUrl, "after_id", afterId)
            }
            val url = buildTargetUrl(pagedUrl, config.authMethod, apiKey)
            val reqBuilder = Request.Builder()
                .url(url)
                .get()
                .header("anthropic-version", "2023-06-01")
            applyAuthAndHeaders(reqBuilder, config, apiKey, defaultApiKeyHeader = "x-api-key")

            var nextAfterId: String? = null
            executeCancellable(baseClient.newCall(reqBuilder.build())) { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val safeMsg = sanitizeDiagnosticMessage(
                        extractStructuredHttpError(resp.code, resp.message, raw, "Claude API"),
                        apiKey
                    )
                    throw ProviderHttpException(resp.code, safeMsg)
                }
                val root = json.parseToJsonElement(raw).jsonObject
                val arr = root["data"]?.jsonArray ?: JsonArray(emptyList())
                arr.forEach { el ->
                    val obj = el.jsonObject
                    val id = obj["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                    if (id.isNotEmpty() && id !in collected) {
                        val displayName = obj["display_name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { id }
                        collected[id] = classifyModelById(
                            id = id,
                            displayName = displayName,
                            family = "Claude",
                            providerTag = "Anthropic Claude"
                        )
                    }
                }
                val hasMore = root["has_more"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false
                val lastId = root["last_id"]?.jsonPrimitive?.contentOrNull?.trim()
                if (hasMore && !lastId.isNullOrBlank() && seenIds.add(lastId)) {
                    nextAfterId = lastId
                }
            }
            if (nextAfterId == null) break
            afterId = nextAfterId
        }
        collected.values.sortedWith(
            compareByDescending<DiscoveredModelInfo> { it.isChatRecommended }.thenBy { it.id }
        )
    }
}

data class LocalGatewayStatus(
    val ready: Boolean,
    val reasonCode: String,
    val reasonLabel: String,
    val detail: String,
    val activeModelId: String = "",
    val activeModelName: String = ""
)

interface LocalInferenceGateway {
    suspend fun isReadyForFallback(): Boolean
    suspend fun selectedModelLabel(): String
    suspend fun installedModelsInfo(): List<DiscoveredModelInfo> = emptyList()
    suspend fun gatewayStatus(): LocalGatewayStatus {
        val ready = isReadyForFallback()
        val label = selectedModelLabel()
        return LocalGatewayStatus(
            ready = ready,
            reasonCode = if (ready) "READY" else "UNAVAILABLE",
            reasonLabel = if (ready) "Ready" else "Unavailable",
            detail = if (ready) "Local LLM ($label) ready." else "Local LLM is unavailable.",
            activeModelName = label
        )
    }
    suspend fun streamGenerate(
        history: List<ChatMessageEntity>,
        userMessage: String,
        systemInstructionText: String,
        maxTokens: Int,
        temperature: Float,
        modelOverride: String? = null,
        onPartialText: (String) -> Unit
    ): String
    suspend fun testLocalInference(): ProviderConnectivityResult
}

class LocalLlmAiAdapter(
    private val gateway: LocalInferenceGateway
) : AiProviderAdapter {
    override val supportedKinds: Set<AiProviderKind> = setOf(AiProviderKind.LOCAL_LLM)

    override suspend fun streamChat(
        config: AiProviderConfigEntity,
        apiKey: String?,
        history: List<ChatMessageEntity>,
        userMessage: String,
        systemInstructionText: String,
        attachments: List<ChatAttachment>,
        modelOverride: String?,
        onPartialText: (String) -> Unit
    ): String {
        val effectivePrompt = buildPromptWithDocumentAttachments(userMessage, attachments)
        return gateway.streamGenerate(
            history = history,
            userMessage = effectivePrompt,
            systemInstructionText = systemInstructionText,
            maxTokens = config.maxTokens,
            temperature = config.temperature,
            modelOverride = modelOverride,
            onPartialText = onPartialText
        )
    }

    override suspend fun testConnection(
        config: AiProviderConfigEntity,
        apiKey: String?
    ): ProviderConnectivityResult = gateway.testLocalInference()

    override suspend fun fetchAvailableModels(
        config: AiProviderConfigEntity,
        apiKey: String?
    ): List<String> = fetchAvailableModelDetails(config, apiKey).map { it.id }

    override suspend fun fetchAvailableModelDetails(
        config: AiProviderConfigEntity,
        apiKey: String?
    ): List<DiscoveredModelInfo> = gateway.installedModelsInfo()
}

internal fun buildTargetUrl(baseAndPath: String, authMethodName: String, apiKey: String?): String {
    val auth = runCatching { AiAuthMethod.valueOf(authMethodName) }.getOrDefault(AiAuthMethod.NONE)
    if (auth == AiAuthMethod.QUERY_PARAM && !apiKey.isNullOrBlank()) {
        val sep = if ('?' in baseAndPath) '&' else '?'
        return "$baseAndPath${sep}key=${URLEncoder.encode(apiKey.trim(), "UTF-8")}"
    }
    return baseAndPath
}

internal fun applyAuthAndHeaders(
    builder: Request.Builder,
    config: AiProviderConfigEntity,
    apiKey: String?,
    defaultApiKeyHeader: String = "x-api-key"
) {
    val auth = runCatching { AiAuthMethod.valueOf(config.authMethod) }.getOrDefault(AiAuthMethod.NONE)
    val key = apiKey?.trim().orEmpty()
    if (key.any { it == '\r' || it == '\n' || it == '\u0000' }) {
        throw IllegalStateException("API key for '${config.name}' contains invalid control characters.")
    }
    when (auth) {
        AiAuthMethod.BEARER_TOKEN -> {
            if (key.isEmpty()) throw IllegalStateException("Bearer API key is required for '${config.name}'.")
            val headerName = config.authHeaderName.trim().ifBlank { "Authorization" }
            validateHeaderSafe(headerName, "Auth header name")
            builder.header(headerName, "Bearer $key")
        }
        AiAuthMethod.API_KEY_HEADER -> {
            if (key.isEmpty()) throw IllegalStateException("API key is required for '${config.name}'.")
            val headerName = config.authHeaderName.trim().ifBlank { defaultApiKeyHeader }
            validateHeaderSafe(headerName, "Auth header name")
            builder.header(headerName, key)
        }
        AiAuthMethod.QUERY_PARAM -> {
            if (key.isEmpty()) throw IllegalStateException("API key is required for '${config.name}'.")
        }
        AiAuthMethod.NONE, AiAuthMethod.FIREBASE_APP_CHECK -> Unit
    }
    JsonPathExtractor.parseHeadersMap(config.customHeadersJson).forEach { (k, v) ->
        val cleanKey = k.trim()
        if (cleanKey.isNotEmpty() && !hasControlChars(cleanKey) && !hasControlChars(v)) {
            builder.header(cleanKey, v)
        }
    }
}

private fun hasControlChars(value: String): Boolean =
    value.any { it == '\r' || it == '\n' || it == '\u0000' }

private fun validateHeaderSafe(value: String, label: String) {
    if (hasControlChars(value)) {
        throw IllegalArgumentException("$label contains invalid control characters.")
    }
}

internal fun isReasoningOrNewerOpenAiModel(modelName: String): Boolean {
    val normalized = modelName.trim().lowercase().substringAfterLast('/')
    return normalized.startsWith("o1") ||
        normalized.startsWith("o3") ||
        normalized.startsWith("o4") ||
        normalized.startsWith("gpt-5")
}

internal suspend inline fun <T> executeCancellable(
    call: Call,
    crossinline block: (Response) -> T
): T = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (cont.isCancelled || call.isCanceled()) return
            cont.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            try {
                response.use { resp ->
                    if (cont.isCancelled || call.isCanceled()) return
                    val value = block(resp)
                    if (!cont.isCancelled && !call.isCanceled()) {
                        cont.resume(value)
                    }
                }
            } catch (e: CancellationException) {
                if (cont.isActive) cont.cancel(e)
            } catch (t: Throwable) {
                if (cont.isActive && !call.isCanceled()) {
                    cont.resumeWithException(t)
                }
            }
        }
    })
}

private const val MAX_TOTAL_IMAGE_BASE64_CHARS = 18_000_000

internal fun normalizeImageMimeType(rawMime: String): String {
    val cleaned = rawMime.trim().lowercase().substringBefore(';').trim()
    return when {
        cleaned.isBlank() -> "image/jpeg"
        cleaned == "image/jpg" -> "image/jpeg"
        else -> cleaned
    }
}

internal fun collectImageBase64Payloads(attachments: List<ChatAttachment>): List<Pair<String, String>> {
    val payloads = mutableListOf<Pair<String, String>>()
    var totalChars = 0L
    attachments.forEach { att ->
        val mime = if (att.type == AttachmentType.IMAGE) normalizeImageMimeType(att.mimeType) else "image/jpeg"
        att.resolveImageBase64List().forEach { b64 ->
            val trimmed = b64.trim()
            if (trimmed.isNotEmpty()) {
                totalChars += trimmed.length
                if (totalChars > MAX_TOTAL_IMAGE_BASE64_CHARS) {
                    throw IllegalArgumentException("Attached images exceed the inline payload limit (max ~13 MB combined). Remove or resize an image and retry.")
                }
                payloads.add(mime to trimmed)
            }
        }
    }
    return payloads
}

internal fun buildPromptWithDocumentAttachments(
    userMessage: String,
    attachments: List<ChatAttachment>
): String {
    val docs = attachments.filter { it.type == AttachmentType.DOCUMENT && it.extractedText.isNotBlank() }
    if (docs.isEmpty()) return userMessage
    val docBlocks = docs.joinToString("\n\n") { doc ->
        KnowledgeDocumentExtractor.wrapUntrustedDocumentForAi(
            title = doc.title,
            body = doc.extractedText,
            userQuestion = userMessage
        )
    }
    return "$userMessage\n\n$docBlocks"
}

internal fun buildOpenAiMultimodalContent(
    promptText: String,
    imagePayloads: List<Pair<String, String>>
): JsonArray = buildJsonArray {
    add(buildJsonObject {
        put("type", "text")
        put("text", promptText)
    })
    imagePayloads.forEach { (mime, base64) ->
        add(buildJsonObject {
            put("type", "image_url")
            put("image_url", buildJsonObject {
                put("url", "data:$mime;base64,$base64")
            })
        })
    }
}

internal fun buildGeminiUserParts(
    promptText: String,
    imagePayloads: List<Pair<String, String>>
): JsonArray = buildJsonArray {
    imagePayloads.forEach { (mime, base64) ->
        add(buildJsonObject {
            put("inlineData", buildJsonObject {
                put("mimeType", mime)
                put("data", base64)
            })
        })
    }
    if (promptText.isNotBlank() || imagePayloads.isEmpty()) {
        add(buildJsonObject {
            put("text", promptText)
        })
    }
}

internal fun appendQueryParam(url: String, name: String, value: String): String {
    val sep = if ('?' in url) '&' else '?'
    return "$url$sep${URLEncoder.encode(name, "UTF-8")}=${URLEncoder.encode(value, "UTF-8")}"
}

private val diagnosticJson = Json { ignoreUnknownKeys = true }

internal fun extractStructuredHttpError(
    code: Int,
    httpMessage: String,
    rawBody: String,
    providerLabel: String
): String {
    val parsedMessage = runCatching {
        val root = diagnosticJson.parseToJsonElement(rawBody).jsonObject
        val errObj = root["error"]?.jsonObject
        errObj?.get("message")?.jsonPrimitive?.contentOrNull
            ?: root["message"]?.jsonPrimitive?.contentOrNull
    }.getOrNull()?.trim()
    val detail = parsedMessage?.takeIf { it.isNotBlank() }
        ?: rawBody.trim().take(200).ifBlank { httpMessage.ifBlank { "Request rejected" } }
    return "$providerLabel HTTP $code: $detail"
}

internal fun classifyGeminiRestModel(
    id: String,
    displayName: String,
    methods: List<String>,
    inputTokenLimit: Int?,
    outputTokenLimit: Int?
): DiscoveredModelInfo {
    val lower = id.lowercase()
    val hasGenerateContent = methods.isEmpty() || methods.any { it.equals("generateContent", ignoreCase = true) }
    val isEmbedding = "embedding" in lower || (methods.isNotEmpty() && !hasGenerateContent && methods.any { "embed" in it.lowercase() })
    val isImageGen = "imagen" in lower || "veo" in lower || (methods.isNotEmpty() && !hasGenerateContent && methods.any { "predict" in it.lowercase() || "image" in it.lowercase() })
    val isAudioOnly = "tts" in lower || "native-audio" in lower || "live" in lower && "tts" in lower
    val isAqa = lower == "aqa" || lower.endsWith("/aqa")

    val caps = linkedSetOf<ModelCapability>()
    when {
        isEmbedding -> caps += ModelCapability.EMBEDDING
        isImageGen -> caps += ModelCapability.IMAGE_GENERATION
        isAudioOnly -> caps += ModelCapability.AUDIO
        isAqa -> caps += ModelCapability.CHAT
        else -> {
            if (hasGenerateContent) {
                caps += ModelCapability.CHAT
                if (!("gemma" in lower && "1b" in lower)) {
                    caps += ModelCapability.VISION
                }
                if ("2.5" in lower || "3." in lower || "4" in lower || "thinking" in lower || "pro" in lower) {
                    caps += ModelCapability.REASONING
                }
                if ("image" in lower && "preview" in lower) {
                    caps += ModelCapability.IMAGE_GENERATION
                }
            } else {
                caps += ModelCapability.EMBEDDING
            }
        }
    }
    val chatRecommended = hasGenerateContent && !isEmbedding && !isImageGen && !isAudioOnly && !isAqa
    val family = when {
        "gemini" in lower -> "Gemini"
        "gemma" in lower -> "Gemma"
        "imagen" in lower -> "Imagen"
        else -> "Google"
    }
    return DiscoveredModelInfo(
        id = id,
        displayName = displayName,
        family = family,
        capabilities = caps,
        supportedGenerationMethods = methods,
        inputTokenLimit = inputTokenLimit,
        outputTokenLimit = outputTokenLimit,
        isVerifiedCatalog = true,
        isChatRecommended = chatRecommended,
        providerTag = "Gemini REST"
    )
}

internal fun classifyModelById(
    id: String,
    displayName: String = id,
    family: String = "",
    providerTag: String = ""
): DiscoveredModelInfo {
    val lower = id.trim().lowercase().substringAfterLast('/')
    val caps = linkedSetOf<ModelCapability>()
    val isEmbedding = "embedding" in lower || lower.startsWith("text-embed")
    val isImage = "dall-e" in lower || "gpt-image" in lower || "imagen" in lower
    val isAudio = lower.startsWith("whisper") || lower.startsWith("tts-") || "-tts" in lower || "transcribe" in lower || "realtime" in lower
    val isModeration = "moderation" in lower
    val isLegacyCompletion = lower.startsWith("babbage") || lower.startsWith("davinci")

    when {
        isEmbedding -> caps += ModelCapability.EMBEDDING
        isImage -> caps += ModelCapability.IMAGE_GENERATION
        isAudio -> caps += ModelCapability.AUDIO
        isModeration || isLegacyCompletion -> Unit
        else -> {
            caps += ModelCapability.CHAT
            if (lower.startsWith("o1") || lower.startsWith("o3") || lower.startsWith("o4") ||
                lower.startsWith("gpt-5") || "reasoner" in lower || "r1" in lower ||
                "thinking" in lower || "claude-sonnet-4" in lower || "claude-opus-4" in lower ||
                "claude-3-7" in lower || "2.5" in lower
            ) {
                caps += ModelCapability.REASONING
            }
            if ("gpt-4o" in lower || "gpt-4.1" in lower || "gpt-4.5" in lower ||
                "gpt-5" in lower || lower.startsWith("o3") || lower.startsWith("o4") ||
                "claude-3" in lower || "claude-sonnet-4" in lower || "claude-opus-4" in lower ||
                "claude-haiku-4" in lower || "vision" in lower || "gemini" in lower
            ) {
                caps += ModelCapability.VISION
            }
        }
    }
    val chatRecommended = !isEmbedding && !isImage && !isAudio && !isModeration && !isLegacyCompletion
    val inferredFamily = family.ifBlank {
        when {
            "claude" in lower -> "Claude"
            "deepseek" in lower -> "DeepSeek"
            "gemini" in lower -> "Gemini"
            "gpt" in lower || lower.startsWith("o1") || lower.startsWith("o3") || lower.startsWith("o4") -> "OpenAI"
            else -> "Model"
        }
    }
    return DiscoveredModelInfo(
        id = id,
        displayName = displayName.ifBlank { id },
        family = inferredFamily,
        capabilities = caps,
        isVerifiedCatalog = true,
        isChatRecommended = chatRecommended,
        providerTag = providerTag
    )
}
