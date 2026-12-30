package com.example.core.ai

import android.content.Context
import android.util.Base64
import com.example.core.security.KeystoreCryptoManager
import com.example.data.local.entity.GeneratedImageEntity
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.AiAndMemoryRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

enum class ImageStudioProviderKind(
    val label: String,
    val defaultBaseUrl: String,
    val defaultModel: String
) {
    OPENAI_IMAGES(
        label = "OpenAI Images",
        defaultBaseUrl = "https://api.openai.com/v1",
        defaultModel = "gpt-image-1"
    ),
    GEMINI_IMAGES(
        label = "Google Gemini Images",
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta",
        defaultModel = "imagen-3.0-generate-002"
    )
}

/**
 * Extensible adapter interface for future inpainting / image-to-image editing.
 */
interface ImageEditAdapter {
    val providerKind: ImageStudioProviderKind
    suspend fun editImage(
        sourceFile: File,
        editPrompt: String,
        maskFile: File? = null
    ): Result<File>
}

data class ImageGenerationRequest(
    val prompt: String,
    val size: String = "1024x1024",
    val aspectRatio: String = "1:1"
)

/**
 * Completely isolated AI Image Studio service.
 *
 * Isolation guarantee:
 * - Reads its own Keystore slot ([SLOT_IMAGE_STUDIO_API_KEY]) and dedicated preferences
 *   (`imageProviderKind`, `imageBaseUrl`, `imageModelName`), completely separate from Chat/Reasoning AI providers.
 * - Persists generated assets locally inside `filesDir/generated_images/` + Room `generated_images`.
 * - Respects Privacy Mode, Offline Mode, and Master External Lockdown.
 * - Requires explicit per-request consent before uploading a generated image to Vision analysis.
 */
class ImageStudioService(
    context: Context,
    private val aiMemoryRepo: AiAndMemoryRepository,
    private val preferencesRepo: UserPreferencesRepository,
    private val keystoreCrypto: KeystoreCryptoManager
) {
    private val appContext = context.applicationContext
    private val httpClient = PdaHttpClients.sharedClient.newBuilder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    private val imagesDir: File by lazy {
        File(appContext.filesDir, "generated_images").apply { mkdirs() }
    }

    fun hasIsolatedApiKey(): Boolean = keystoreCrypto.hasSecret(SLOT_IMAGE_STUDIO_API_KEY)

    fun maskedIsolatedApiKey(): String = keystoreCrypto.getMaskedPreview(SLOT_IMAGE_STUDIO_API_KEY)

    fun saveIsolatedApiKey(rawKey: String): Boolean {
        val clean = rawKey.trim()
        if (clean.isEmpty()) {
            keystoreCrypto.clearSecret(SLOT_IMAGE_STUDIO_API_KEY)
            return !keystoreCrypto.hasSecret(SLOT_IMAGE_STUDIO_API_KEY)
        }
        val saved = keystoreCrypto.saveSecret(SLOT_IMAGE_STUDIO_API_KEY, clean)
        return saved && keystoreCrypto.readSecret(SLOT_IMAGE_STUDIO_API_KEY) == clean
    }

    suspend fun saveConfig(
        kind: ImageStudioProviderKind,
        baseUrl: String,
        modelName: String
    ): Result<Unit> {
        val cleanUrl = baseUrl.trim().ifBlank { kind.defaultBaseUrl }
        val validated = KeystoreCryptoManager.validateHttpsEndpoint(cleanUrl)
        if (validated.isFailure) return Result.failure(validated.exceptionOrNull()!!)
        preferencesRepo.updateImageStudioConfig(
            providerKind = kind.name,
            baseUrl = validated.getOrThrow(),
            modelName = modelName.trim().ifBlank { kind.defaultModel }
        )
        return Result.success(Unit)
    }

    suspend fun generateImage(request: ImageGenerationRequest): Result<GeneratedImageEntity> =
        withContext(Dispatchers.IO) {
            val prompt = request.prompt.trim()
            if (prompt.isEmpty()) {
                return@withContext Result.failure(IllegalArgumentException("Enter an image prompt."))
            }
            val prefs = preferencesRepo.preferencesFlow.first()
            if (prefs.offlineModeEnabled || prefs.masterExternalLockdown || !prefs.isExternalAiPermitted()) {
                return@withContext Result.failure(
                    IllegalStateException("Image generation blocked: Offline Mode, External Lockdown, or Privacy Mode disallows external AI requests.")
                )
            }
            val apiKey = keystoreCrypto.readSecret(SLOT_IMAGE_STUDIO_API_KEY).orEmpty().trim()
            if (apiKey.isEmpty()) {
                return@withContext Result.failure(
                    IllegalStateException("Image Studio API key is not set. Configure it inside Image Studio (isolated from chat keys).")
                )
            }

            val kind = runCatching { ImageStudioProviderKind.valueOf(prefs.imageProviderKind) }
                .getOrDefault(ImageStudioProviderKind.OPENAI_IMAGES)
            val baseUrl = prefs.imageBaseUrl.trim().ifBlank { kind.defaultBaseUrl }.trimEnd('/')
            val model = prefs.imageModelName.trim().ifBlank { kind.defaultModel }

            val bytesResult = when (kind) {
                ImageStudioProviderKind.OPENAI_IMAGES -> callOpenAiImages(baseUrl, apiKey, model, prompt, request.size)
                ImageStudioProviderKind.GEMINI_IMAGES -> callGeminiImages(baseUrl, apiKey, model, prompt, request.aspectRatio)
            }

            bytesResult.mapCatching { imageBytes ->
                val fileName = "pda_img_${System.currentTimeMillis()}.png"
                val outFile = File(imagesDir, fileName)
                outFile.writeBytes(imageBytes)
                val entity = GeneratedImageEntity(
                    prompt = prompt,
                    providerKind = kind.name,
                    modelName = model,
                    localFilePath = outFile.absolutePath,
                    width = request.size.substringBefore('x').toIntOrNull() ?: 1024,
                    height = request.size.substringAfter('x').toIntOrNull() ?: 1024
                )
                val id = aiMemoryRepo.saveGeneratedImage(entity)
                entity.copy(id = id)
            }
        }

    /**
     * Explicit user-consented OpenAI Vision / Chat multimodal image inspection.
     */
    suspend fun analyzeImageWithConsent(
        image: GeneratedImageEntity,
        userConsentedUpload: Boolean,
        question: String = "Describe this image concisely and suggest refinement tags."
    ): Result<String> = withContext(Dispatchers.IO) {
        if (!userConsentedUpload) {
            return@withContext Result.failure(IllegalStateException("Explicit user consent is required before uploading an image for Vision analysis."))
        }
        val prefs = preferencesRepo.preferencesFlow.first()
        if (prefs.offlineModeEnabled || prefs.masterExternalLockdown || !prefs.isExternalAiPermitted()) {
            return@withContext Result.failure(IllegalStateException("Vision upload blocked by Offline Mode or Privacy Center."))
        }
        val file = File(image.localFilePath)
        if (!file.exists()) {
            return@withContext Result.failure(IllegalStateException("Local image file no longer exists."))
        }
        val apiKey = keystoreCrypto.readSecret(SLOT_IMAGE_STUDIO_API_KEY).orEmpty().trim()
        if (apiKey.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Configure an Image Studio API key first."))
        }

        val kind = runCatching { ImageStudioProviderKind.valueOf(prefs.imageProviderKind) }
            .getOrDefault(ImageStudioProviderKind.OPENAI_IMAGES)
        val mimeType = if (file.extension.equals("jpg", ignoreCase = true) ||
            file.extension.equals("jpeg", ignoreCase = true)
        ) {
            "image/jpeg"
        } else {
            "image/png"
        }
        val b64 = Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)

        val analysisRes = when (kind) {
            ImageStudioProviderKind.OPENAI_IMAGES -> {
                val baseUrl = prefs.imageBaseUrl.trim().ifBlank { kind.defaultBaseUrl }.trimEnd('/')
                callOpenAiVision(baseUrl, apiKey, b64, question, mimeType)
            }
            ImageStudioProviderKind.GEMINI_IMAGES -> {
                val baseUrl = prefs.imageBaseUrl.trim().ifBlank { kind.defaultBaseUrl }.trimEnd('/')
                callGeminiVision(baseUrl, apiKey, b64, question, mimeType)
            }
        }

        analysisRes.onSuccess { text ->
            aiMemoryRepo.saveGeneratedImage(image.copy(visionAnalysis = text))
        }
    }

    suspend fun deleteImage(image: GeneratedImageEntity) = withContext(Dispatchers.IO) {
        runCatching { File(image.localFilePath).delete() }
        aiMemoryRepo.deleteGeneratedImage(image.id)
    }

    private fun callOpenAiImages(
        baseUrl: String,
        apiKey: String,
        model: String,
        prompt: String,
        size: String
    ): Result<ByteArray> = runCatching {
        val payload = JSONObject().apply {
            put("model", model)
            put("prompt", prompt)
            put("n", 1)
            put("size", size)
            if (model.startsWith("dall-e", ignoreCase = true)) {
                put("response_format", "b64_json")
            }
        }
        val req = Request.Builder()
            .url("$baseUrl/images/generations")
            .addHeader("Authorization", "Bearer $apiKey")
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .build()

        httpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val msg = extractErrorMessage(raw).ifBlank { "HTTP ${resp.code}" }
                throw IllegalStateException("OpenAI Images error (${resp.code}) for model '$model': $msg")
            }
            val root = JSONObject(raw)
            val dataArr = root.optJSONArray("data")
                ?: throw IllegalStateException("Provider returned no image data array.")
            val first = dataArr.optJSONObject(0)
                ?: throw IllegalStateException("Provider returned empty image payload.")
            val b64 = first.optString("b64_json")
            if (b64.isNotBlank()) {
                return@runCatching Base64.decode(b64, Base64.DEFAULT)
            }
            val url = first.optString("url")
            if (url.startsWith("https://", ignoreCase = true)) {
                val dlReq = Request.Builder().url(url).get().build()
                httpClient.newCall(dlReq).execute().use { dlResp ->
                    if (!dlResp.isSuccessful) throw IllegalStateException("Failed to fetch generated image URL (${dlResp.code}).")
                    return@runCatching dlResp.body?.bytes()
                        ?: throw IllegalStateException("Empty image download body.")
                }
            }
            throw IllegalStateException("Selected model '$model' did not return base64 or image URL.")
        }
    }

    private suspend fun callGeminiImages(
        baseUrl: String,
        apiKey: String,
        model: String,
        prompt: String,
        aspectRatio: String
    ): Result<ByteArray> = try {
        val result = run {
        val isImagen = model.contains("imagen", ignoreCase = true)
        if (isImagen) {
            val payload = JSONObject().apply {
                put("instances", JSONArray().put(JSONObject().put("prompt", prompt)))
                put("parameters", JSONObject().apply {
                    put("sampleCount", 1)
                    put("aspectRatio", aspectRatio)
                })
            }
            val req = Request.Builder()
                .url("$baseUrl/models/$model:predict")
                .addHeader("x-goog-api-key", apiKey)
                .post(payload.toString().toRequestBody(JSON_MEDIA))
                .build()
            executeCancellable(httpClient.newCall(req)) { resp ->
                if (!resp.isSuccessful) {
                    val raw = readCappedBody(resp.body, 8_192L)
                    val msg = sanitizeDiagnosticMessage(extractErrorMessage(raw).ifBlank { "HTTP ${resp.code}" }, apiKey)
                    throw IllegalStateException("Gemini Imagen error (${resp.code}) for model '$model': $msg")
                }
                val raw = resp.body?.string().orEmpty()
                val preds = JSONObject(raw).optJSONArray("predictions")
                    ?: throw IllegalStateException("Model '$model' returned no predictions.")
                val b64 = preds.optJSONObject(0)?.optString("bytesBase64Encoded").orEmpty()
                if (b64.isBlank()) throw IllegalStateException("Model '$model' returned no image bytes.")
                Base64.decode(b64, Base64.DEFAULT)
            }
        } else {
            val payload = JSONObject().apply {
                put("contents", JSONArray().put(
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))
                ))
                put("generationConfig", JSONObject().apply {
                    put("responseModalities", JSONArray().put("TEXT").put("IMAGE"))
                })
            }
            val req = Request.Builder()
                .url("$baseUrl/models/$model:generateContent")
                .addHeader("x-goog-api-key", apiKey)
                .post(payload.toString().toRequestBody(JSON_MEDIA))
                .build()
            executeCancellable(httpClient.newCall(req)) { resp ->
                if (!resp.isSuccessful) {
                    val raw = readCappedBody(resp.body, 8_192L)
                    val msg = sanitizeDiagnosticMessage(extractErrorMessage(raw).ifBlank { "HTTP ${resp.code}" }, apiKey)
                    throw IllegalStateException("Gemini image model '$model' error (${resp.code}): $msg")
                }
                val raw = resp.body?.string().orEmpty()
                val parts = JSONObject(raw)
                    .optJSONArray("candidates")?.optJSONObject(0)
                    ?.optJSONObject("content")?.optJSONArray("parts")
                var foundB64 = ""
                if (parts != null) {
                    for (i in 0 until parts.length()) {
                        val inline = parts.optJSONObject(i)?.optJSONObject("inlineData")
                        val data = inline?.optString("data").orEmpty()
                        if (data.isNotBlank()) {
                            foundB64 = data
                            break
                        }
                    }
                }
                if (foundB64.isBlank()) {
                    throw IllegalStateException("Selected Gemini model '$model' does not support image output or returned text only.")
                }
                Base64.decode(foundB64, Base64.DEFAULT)
            }
        }
        }
        Result.success(result)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }

    private fun callOpenAiVision(
        baseUrl: String,
        apiKey: String,
        base64Image: String,
        question: String,
        mimeType: String = "image/png"
    ): Result<String> = runCatching {
        val contentArr = JSONArray().apply {
            put(JSONObject().apply {
                put("type", "text")
                put("text", question)
            })
            put(JSONObject().apply {
                put("type", "image_url")
                put("image_url", JSONObject().put("url", "data:$mimeType;base64,$base64Image"))
            })
        }
        val payload = JSONObject().apply {
            put("model", "gpt-4o-mini")
            put("max_tokens", 350)
            put("messages", JSONArray().put(
                JSONObject().put("role", "user").put("content", contentArr)
            ))
        }
        val req = Request.Builder()
            .url("$baseUrl/chat/completions")
            .addHeader("Authorization", "Bearer $apiKey")
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .build()
        httpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("Vision error (${resp.code}): ${extractErrorMessage(raw)}")
            }
            JSONObject(raw)
                .optJSONArray("choices")?.optJSONObject(0)
                ?.optJSONObject("message")?.optString("content").orEmpty()
                .ifBlank { "No analysis returned." }
        }
    }

    private suspend fun callGeminiVision(
        baseUrl: String,
        apiKey: String,
        base64Image: String,
        question: String,
        mimeType: String = "image/png"
    ): Result<String> = try {
        val result = run {
        val parts = JSONArray().apply {
            put(JSONObject().put("text", question))
            put(JSONObject().put("inlineData", JSONObject().apply {
                put("mimeType", mimeType)
                put("data", base64Image)
            }))
        }
        val payload = JSONObject().apply {
            put("contents", JSONArray().put(JSONObject().put("parts", parts)))
        }
        val req = Request.Builder()
            .url("$baseUrl/models/${GeminiRestAdapter.DEFAULT_GEMINI_MODEL}:generateContent")
            .addHeader("x-goog-api-key", apiKey)
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .build()
        executeCancellable(httpClient.newCall(req)) { resp ->
            if (!resp.isSuccessful) {
                val raw = readCappedBody(resp.body, 8_192L)
                val msg = sanitizeDiagnosticMessage(extractErrorMessage(raw).ifBlank { "HTTP ${resp.code}" }, apiKey)
                throw IllegalStateException("Gemini Vision error (${resp.code}): $msg")
            }
            val raw = resp.body?.string().orEmpty()
            JSONObject(raw)
                .optJSONArray("candidates")?.optJSONObject(0)
                ?.optJSONObject("content")?.optJSONArray("parts")
                ?.optJSONObject(0)?.optString("text").orEmpty()
                .ifBlank { "No analysis returned." }
        }
        }
        Result.success(result)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }

    private fun extractErrorMessage(raw: String): String = runCatching {
        val obj = JSONObject(raw)
        obj.optJSONObject("error")?.optString("message")
            ?: obj.optString("message")
    }.getOrDefault(raw.take(180))

    companion object {
        const val SLOT_IMAGE_STUDIO_API_KEY = "image_studio_api_key"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }
}
