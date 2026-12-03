package com.example.core.ai

import com.example.core.knowledge.KnowledgeDocumentExtractor
import com.example.core.security.KeystoreCryptoManager
import com.example.data.local.entity.AiAuthMethod
import com.example.data.local.entity.AiProviderConfigEntity
import com.example.data.local.entity.AiProviderKind
import com.example.data.local.entity.ChatMessageEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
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

class OpenAiCompatibleAdapter(
    private val baseClient: OkHttpClient = OkHttpClient()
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
                throw IllegalStateException("API HTTP ${resp.code}: ${errBody.ifBlank { resp.message }}")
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
            ProviderConnectivityResult(
                success = false,
                latencyMs = System.currentTimeMillis() - start,
                message = e.message ?: "Connection failed"
            )
        }
    }

    override suspend fun fetchAvailableModels(
        config: AiProviderConfigEntity,
        apiKey: String?
    ): List<String> = withContext(Dispatchers.IO) {
        val validatedBase = KeystoreCryptoManager.validateHttpsEndpoint(config.baseUrl)
            .getOrElse { throw IllegalArgumentException(it.message ?: "Invalid HTTPS base URL") }
        val url = buildTargetUrl("$validatedBase/models", config.authMethod, apiKey)
        val reqBuilder = Request.Builder().url(url).get()
        applyAuthAndHeaders(reqBuilder, config, apiKey)
        executeCancellable(baseClient.newCall(reqBuilder.build())) { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("Model list HTTP ${resp.code}")
            }
            val raw = resp.body?.string().orEmpty()
            val arr = json.parseToJsonElement(raw).jsonObject["data"]?.jsonArray ?: return@executeCancellable emptyList()
            arr.mapNotNull { it.jsonObject["id"]?.jsonPrimitive?.contentOrNull }.sorted()
        }
    }
}

class GeminiRestAdapter(
    private val baseClient: OkHttpClient = OkHttpClient()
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

        val model = modelOverride?.takeIf { it.isNotBlank() } ?: config.modelName.ifBlank { "gemini-2.5-flash" }
        val rawEndpoint = config.endpointPath.ifBlank { "/models/$model:streamGenerateContent?alt=sse" }
            .replace("{{model}}", model)
        val endpoint = if (":streamGenerateContent" in rawEndpoint && "alt=" !in rawEndpoint) {
            val sep = if ('?' in rawEndpoint) '&' else '?'
            "$rawEndpoint${sep}alt=sse"
        } else {
            rawEndpoint
        }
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

        val client = baseClient.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(config.timeoutSeconds.coerceIn(5, 180).toLong(), TimeUnit.SECONDS)
            .build()

        val reqBuilder = Request.Builder()
            .url(finalUrl)
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
        applyAuthAndHeaders(reqBuilder, config, apiKey, defaultApiKeyHeader = "x-goog-api-key")

        val callContext = currentCoroutineContext()
        executeCancellable(client.newCall(reqBuilder.build())) { resp ->
            if (!resp.isSuccessful) {
                val errBody = resp.body?.string().orEmpty().take(240)
                throw IllegalStateException("Gemini REST HTTP ${resp.code}: ${errBody.ifBlank { resp.message }}")
            }
            val contentType = resp.header("Content-Type").orEmpty().lowercase()
            val body = resp.body ?: throw IllegalStateException("Empty response body from Gemini REST.")

            if ("text/event-stream" in contentType) {
                val acc = StringBuilder()
                var lastBlockDiagnostic: String? = null
                body.charStream().buffered().useLines { lines ->
                    for (line in lines) {
                        callContext.ensureActive()
                        val trimmed = line.trim()
                        if (!trimmed.startsWith("data:")) continue
                        val data = trimmed.removePrefix("data:").trim()
                        if (data == "[DONE]" || data.isEmpty()) continue
                        val obj = runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull()
                            ?: continue
                        extractGeminiErrorMessage(obj)?.let { err ->
                            throw IllegalStateException("Gemini REST error: $err")
                        }
                        extractGeminiBlockReason(obj)?.let { lastBlockDiagnostic = it }
                        val chunkText = extractGeminiCandidateText(obj)
                        if (chunkText.isNotEmpty()) {
                            acc.append(chunkText)
                            onPartialText(AssistantReplyParser.stripToolTagForDisplay(acc.toString()))
                        }
                    }
                }
                val resultText = acc.toString()
                if (resultText.isBlank() && lastBlockDiagnostic != null) {
                    throw IllegalStateException("Gemini REST blocked response: $lastBlockDiagnostic")
                }
                return@executeCancellable resultText
            } else {
                val raw = body.string()
                val parsedObj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
                if (parsedObj != null) {
                    extractGeminiErrorMessage(parsedObj)?.let { err ->
                        throw IllegalStateException("Gemini REST error: $err")
                    }
                }
                val customPath = config.responseJsonPath
                    .takeIf { it.isNotBlank() && it != "choices[0].message.content" && it != "candidates[0].content.parts[0].text" }
                val text = if (customPath != null) {
                    JsonPathExtractor.extract(raw, customPath).orEmpty()
                } else {
                    parsedObj?.let { extractGeminiCandidateText(it) }
                        ?: JsonPathExtractor.extract(raw, "candidates[0].content.parts[0].text").orEmpty()
                }
                if (text.isBlank() && parsedObj != null) {
                    extractGeminiBlockReason(parsedObj)?.let { blockReason ->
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

    private fun extractGeminiErrorMessage(obj: JsonObject): String? {
        val errObj = obj["error"]?.jsonObject ?: return null
        return errObj["message"]?.jsonPrimitive?.contentOrNull ?: errObj.toString()
    }

    private fun extractGeminiBlockReason(obj: JsonObject): String? {
        val promptBlock = obj["promptFeedback"]?.jsonObject
            ?.get("blockReason")?.jsonPrimitive?.contentOrNull
        if (!promptBlock.isNullOrBlank()) return "prompt blocked ($promptBlock)"

        val finishReason = obj["candidates"]?.jsonArray
            ?.firstOrNull()?.jsonObject
            ?.get("finishReason")?.jsonPrimitive?.contentOrNull
        if (finishReason in BLOCKED_FINISH_REASONS) return "finishReason=$finishReason"
        return null
    }

    private fun extractGeminiCandidateText(obj: JsonObject): String {
        val parts = obj["candidates"]?.jsonArray
            ?.firstOrNull()?.jsonObject
            ?.get("content")?.jsonObject
            ?.get("parts")?.jsonArray
            ?: return ""
        return buildString {
            parts.forEach { part ->
                val text = part.jsonObject["text"]?.jsonPrimitive?.contentOrNull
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
            ProviderConnectivityResult(
                success = false,
                latencyMs = System.currentTimeMillis() - start,
                message = e.message ?: "Gemini REST test failed"
            )
        }
    }

    override suspend fun fetchAvailableModels(
        config: AiProviderConfigEntity,
        apiKey: String?
    ): List<String> = withContext(Dispatchers.IO) {
        val validatedBase = KeystoreCryptoManager.validateHttpsEndpoint(
            config.baseUrl.ifBlank { "https://generativelanguage.googleapis.com/v1beta" }
        ).getOrElse { throw IllegalArgumentException(it.message ?: "Invalid HTTPS base URL") }
        val url = buildTargetUrl("$validatedBase/models", config.authMethod, apiKey)
        val reqBuilder = Request.Builder().url(url).get()
        applyAuthAndHeaders(reqBuilder, config, apiKey, defaultApiKeyHeader = "x-goog-api-key")
        executeCancellable(baseClient.newCall(reqBuilder.build())) { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("Gemini model list HTTP ${resp.code}")
            }
            val raw = resp.body?.string().orEmpty()
            val arr = json.parseToJsonElement(raw).jsonObject["models"]?.jsonArray ?: return@executeCancellable emptyList()
            arr.mapNotNull {
                it.jsonObject["name"]?.jsonPrimitive?.contentOrNull?.removePrefix("models/")
            }.sorted()
        }
    }

    companion object {
        private val BLOCKED_FINISH_REASONS = setOf(
            "SAFETY",
            "RECITATION",
            "BLOCKLIST",
            "PROHIBITED_CONTENT",
            "SPII"
        )
    }
}

class CustomRestAdapter(
    private val baseClient: OkHttpClient = OkHttpClient()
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
                throw IllegalStateException("Custom API HTTP ${resp.code}: ${errBody.ifBlank { resp.message }}")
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
            ProviderConnectivityResult(
                success = false,
                latencyMs = System.currentTimeMillis() - start,
                message = e.message ?: "Custom endpoint test failed"
            )
        }
    }

    private fun escapeJsonString(input: String): String = buildString {
        for (ch in input) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(ch)
            }
        }
    }
}

class AnthropicClaudeAdapter(
    private val baseClient: OkHttpClient = OkHttpClient()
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
                throw IllegalStateException("Claude HTTP ${resp.code}: ${errBody.ifBlank { resp.message }}")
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
            ProviderConnectivityResult(
                success = false,
                latencyMs = System.currentTimeMillis() - start,
                message = e.message ?: "Claude connectivity check failed"
            )
        }
    }

    override suspend fun fetchAvailableModels(
        config: AiProviderConfigEntity,
        apiKey: String?
    ): List<String> = withContext(Dispatchers.IO) {
        val validatedBase = KeystoreCryptoManager.validateHttpsEndpoint(
            config.baseUrl.ifBlank { "https://api.anthropic.com" }
        ).getOrElse { throw IllegalArgumentException(it.message ?: "Invalid Anthropic HTTPS URL") }
        val cleanBase = validatedBase.removeSuffix("/v1").trimEnd('/')
        val reqBuilder = Request.Builder()
            .url("$cleanBase/v1/models")
            .get()
            .header("anthropic-version", "2023-06-01")
        applyAuthAndHeaders(reqBuilder, config, apiKey, defaultApiKeyHeader = "x-api-key")
        executeCancellable(baseClient.newCall(reqBuilder.build())) { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("Claude models HTTP ${resp.code}")
            }
            val raw = resp.body?.string().orEmpty()
            val arr = json.parseToJsonElement(raw).jsonObject["data"]?.jsonArray ?: return@executeCancellable emptyList()
            arr.mapNotNull { it.jsonObject["id"]?.jsonPrimitive?.contentOrNull }.sorted()
        }
    }
}

interface LocalInferenceGateway {
    suspend fun isReadyForFallback(): Boolean
    suspend fun selectedModelLabel(): String
    suspend fun streamGenerate(
        history: List<ChatMessageEntity>,
        userMessage: String,
        systemInstructionText: String,
        maxTokens: Int,
        temperature: Float,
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
            onPartialText = onPartialText
        )
    }

    override suspend fun testConnection(
        config: AiProviderConfigEntity,
        apiKey: String?
    ): ProviderConnectivityResult = gateway.testLocalInference()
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
    when (auth) {
        AiAuthMethod.BEARER_TOKEN -> {
            if (key.isEmpty()) throw IllegalStateException("Bearer API key is required for '${config.name}'.")
            val headerName = config.authHeaderName.ifBlank { "Authorization" }
            builder.header(headerName, "Bearer $key")
        }
        AiAuthMethod.API_KEY_HEADER -> {
            if (key.isEmpty()) throw IllegalStateException("API key header is required for '${config.name}'.")
            val headerName = config.authHeaderName.ifBlank { defaultApiKeyHeader }
            builder.header(headerName, key)
        }
        AiAuthMethod.QUERY_PARAM -> {
            if (key.isEmpty()) throw IllegalStateException("API key is required for '${config.name}'.")
        }
        AiAuthMethod.NONE, AiAuthMethod.FIREBASE_APP_CHECK -> Unit
    }
    JsonPathExtractor.parseHeadersMap(config.customHeadersJson).forEach { (k, v) ->
        if (k.isNotBlank()) builder.header(k, v)
    }
}

internal fun isReasoningOrNewerOpenAiModel(modelName: String): Boolean {
    val normalized = modelName.trim().lowercase().substringAfterLast('/')
    return normalized.startsWith("o1") ||
        normalized.startsWith("o3") ||
        normalized.startsWith("o4") ||
        normalized.startsWith("gpt-5")
}

internal suspend inline fun <T> executeCancellable(call: Call, block: (Response) -> T): T {
    val ctx = currentCoroutineContext()
    ctx.ensureActive()
    val handle = ctx[Job]?.invokeOnCompletion { call.cancel() }
    return try {
        call.execute().use(block)
    } finally {
        handle?.dispose()
    }
}

internal fun collectImageBase64Payloads(attachments: List<ChatAttachment>): List<Pair<String, String>> {
    val payloads = mutableListOf<Pair<String, String>>()
    attachments.forEach { att ->
        val mime = if (att.type == AttachmentType.IMAGE) att.mimeType.ifBlank { "image/jpeg" } else "image/jpeg"
        att.resolveImageBase64List().forEach { b64 ->
            if (b64.isNotBlank()) payloads.add(mime to b64)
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
    add(buildJsonObject {
        put("text", promptText)
    })
}
