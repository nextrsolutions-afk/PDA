package com.example

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import com.example.core.ai.AiRouter
import com.example.core.ai.AiTaskKind
import com.example.core.ai.AnthropicClaudeAdapter
import com.example.core.ai.CustomRestAdapter
import com.example.core.ai.FirebaseGeminiAiProvider
import com.example.core.ai.GeminiRestAdapter
import com.example.core.ai.LocalGatewayStatus
import com.example.core.ai.LocalInferenceGateway
import com.example.core.ai.OpenAiCompatibleAdapter
import com.example.core.ai.ProviderConnectivityResult
import com.example.core.firebase.resolveWebClientId
import com.example.core.offline.LocalLlmAvailabilityReason
import com.example.core.offline.LocalLlmManager
import com.example.core.offline.LocalLlmRuntimeState
import com.example.core.offline.WifiRequiredDownloadException
import com.example.core.offline.runCatchingCancellable
import com.example.core.offline.downloadCancellationFor
import com.example.core.security.KeystoreCryptoManager
import com.example.data.local.PdaDatabase
import com.example.data.local.entity.AiAuthMethod
import com.example.data.local.entity.AiProviderConfigEntity
import com.example.data.local.entity.AiProviderKind
import com.example.data.local.entity.AiRequestFormat
import com.example.data.local.entity.ChatMessageEntity
import com.example.data.local.entity.LocalModelEntity
import com.example.data.preferences.ModelRoutingConfig
import com.example.data.preferences.PrivacyMode
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.AiAndMemoryRepository
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CancellationException
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.net.InetSocketAddress
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LocalLlmAndGeminiRepairTest {

    private lateinit var context: Context
    private lateinit var db: PdaDatabase
    private lateinit var aiRepo: AiAndMemoryRepository
    private lateinit var dataStoreScope: CoroutineScope
    private lateinit var prefsFile: File
    private lateinit var prefsRepo: UserPreferencesRepository
    private lateinit var keystore: KeystoreCryptoManager

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        if (!WorkManager.isInitialized()) {
            runCatching {
                WorkManager.initialize(context, Configuration.Builder().build())
            }
        }
        db = Room.inMemoryDatabaseBuilder(context, PdaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        aiRepo = AiAndMemoryRepository(db.aiAndMemoryDao())
        dataStoreScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        prefsFile = File(context.cacheDir, "repair_test_prefs_${System.nanoTime()}.preferences_pb")
        prefsRepo = UserPreferencesRepository(
            context = context,
            dataStore = PreferenceDataStoreFactory.create(scope = dataStoreScope) { prefsFile }
        )
        keystore = KeystoreCryptoManager(context)
    }

    @After
    fun teardown() {
        db.close()
        dataStoreScope.cancel()
        prefsFile.delete()
        File(context.filesDir, "local_llm_models").deleteRecursively()
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }

    @Test
    fun curatedModelCatalog_usesVerifiedPublicApache2Qwen25LitertLm() {
        val models = LocalLlmManager.DEFAULT_CURATED_MODELS
        assertTrue(models.isNotEmpty())
        val qwen = models.first { it.id == "qwen2_5_1_5b_litertlm" }
        assertEquals("Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.litertlm", qwen.fileName)
        assertTrue(qwen.downloadUrl.startsWith("https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct/resolve/main/"))
        assertEquals(1598603264L, qwen.exactSizeBytes)
        assertEquals("2ac49902133f729199bbd23ad6714df32b20585c786f2546d2293cc371f35278", qwen.expectedSha256)
        assertFalse(qwen.requiresAuth)
    }

    @Test
    fun htmlSniffing_detectsHtmlXmlWithBomAndAllowsBinaryHeaders() {
        assertTrue(LocalLlmManager.isHtmlOrXmlPrefix("<!DOCTYPE html><html></html>".toByteArray(), 28))
        assertTrue(LocalLlmManager.isHtmlOrXmlPrefix("  \n<html><body>403</body></html>".toByteArray(), 32))
        val bomHtml = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "<?xml version='1.0'?><Error/>".toByteArray()
        assertTrue(LocalLlmManager.isHtmlOrXmlPrefix(bomHtml, bomHtml.size))
        val binary = "LITERTLM\u0000\u0001\u0002binary_payload".toByteArray()
        assertFalse(LocalLlmManager.isHtmlOrXmlPrefix(binary, binary.size))
    }

    @Test
    fun downloadPipeline_supportsMultiHopRedirectPartialResumeHttp200RestartHtmlRejectionAndPreservesValidModelOnChecksumFailure() = runTest {
        val originalAbis = Build.SUPPORTED_ABIS
        ReflectionHelpers.setStaticField(Build::class.java, "SUPPORTED_ABIS", arrayOf("arm64-v8a", "armeabi-v7a"))

        val payload = ByteArray(4096) { idx -> ((idx * 17 + 5) and 0xFF).toByte() }
        val payloadSha = sha256Hex(payload)
        val rangeHeadersSeen = mutableListOf<String?>()

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port

        // Multi-hop redirect -> 302 hop1 -> 302 hop2 -> binary payload (supports Range 206)
        server.createContext("/hop1.litertlm") { ex ->
            ex.responseHeaders.add("Location", "http://127.0.0.1:$port/hop2.litertlm")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        server.createContext("/hop2.litertlm") { ex ->
            ex.responseHeaders.add("Location", "http://127.0.0.1:$port/cdn/qwen.litertlm")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        server.createContext("/cdn/qwen.litertlm") { ex ->
            val range = ex.requestHeaders.getFirst("Range")
            rangeHeadersSeen.add(range)
            if (range != null && range.startsWith("bytes=")) {
                val start = range.removePrefix("bytes=").substringBefore("-").toIntOrNull() ?: 0
                val slice = payload.copyOfRange(start, payload.size)
                ex.responseHeaders.add("Content-Type", "application/octet-stream")
                ex.responseHeaders.add("Content-Range", "bytes $start-${payload.size - 1}/${payload.size}")
                ex.sendResponseHeaders(206, slice.size.toLong())
                ex.responseBody.use { it.write(slice) }
            } else {
                ex.responseHeaders.add("Content-Type", "application/octet-stream")
                ex.sendResponseHeaders(200, payload.size.toLong())
                ex.responseBody.use { it.write(payload) }
            }
        }
        // Server that ignores Range header and returns full 200 OK (must reset .part cleanly!)
        server.createContext("/no_range.litertlm") { ex ->
            ex.responseHeaders.add("Content-Type", "application/octet-stream")
            ex.sendResponseHeaders(200, payload.size.toLong())
            ex.responseBody.use { it.write(payload) }
        }
        // HTML error page disguised as .litertlm URL
        server.createContext("/html_trap.litertlm") { ex ->
            val html = "<!DOCTYPE html><html><body>Sign in required</body></html>".toByteArray()
            ex.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            ex.sendResponseHeaders(200, html.size.toLong())
            ex.responseBody.use { it.write(html) }
        }
        server.createContext("/forbidden.litertlm") { ex ->
            ex.sendResponseHeaders(403, -1)
            ex.close()
        }
        server.start()

        val llm = LocalLlmManager(context, aiRepo, prefsRepo, keystoreCrypto = keystore)
        try {
            // 1. Seed a partial .part file and resume across 2 redirects via HTTP 206
            val modelsDir = File(context.filesDir, "local_llm_models").apply { mkdirs() }
            File(modelsDir, "hop1.litertlm.part").writeBytes(payload.copyOfRange(0, 1024))

            val resumed = llm.downloadModelManually(
                modelId = "hop_qwen",
                displayName = "Hop Qwen",
                url = "http://127.0.0.1:$port/hop1.litertlm",
                expectedSha256 = payloadSha,
                expectedSizeBytes = payload.size.toLong()
            )
            assertTrue("Expected resumed download to succeed: ${resumed.exceptionOrNull()}", resumed.isSuccess)
            val installedEntity = resumed.getOrThrow()
            assertEquals("VERIFIED", installedEntity.status)
            assertEquals(payloadSha, installedEntity.sha256Actual)
            assertTrue(installedEntity.isSelected)
            assertEquals("bytes=1024-", rangeHeadersSeen.firstOrNull())
            assertTrue(prefsRepo.preferencesFlow.first().localAiEnabled)
            assertTrue(prefsRepo.preferencesFlow.first().pendingLocalDownloadJson.isBlank())

            // 2. Existing valid model must NOT be deleted when a subsequent download fails SHA-256 or gets HTML
            val existingFile = File(installedEntity.localFilePath)
            assertTrue(existingFile.exists())

            val badShaResult = llm.downloadModelManually(
                modelId = "hop_qwen",
                displayName = "Hop Qwen Corrupt Retry",
                url = "http://127.0.0.1:$port/cdn/qwen.litertlm",
                expectedSha256 = "0000111122223333444455556666777788889999aaaabbbbccccddddeeeeffff"
            )
            assertTrue(badShaResult.isFailure)
            assertTrue("Existing verified model file must survive failed retry", existingFile.exists())
            assertEquals(payloadSha, sha256Hex(existingFile.readBytes()))

            val htmlTrapResult = llm.downloadModelManually(
                modelId = "html_model",
                displayName = "HTML Trap",
                url = "http://127.0.0.1:$port/html_trap.litertlm",
                expectedSha256 = payloadSha
            )
            assertTrue(htmlTrapResult.isFailure)
            assertTrue(htmlTrapResult.exceptionOrNull()?.message?.contains("HTML", ignoreCase = true) == true)

            // 3. Server returning HTTP 403 surfaces auth/gated explanation
            val forbiddenResult = llm.downloadModelManually(
                modelId = "gated_model",
                displayName = "Gated Model",
                url = "http://127.0.0.1:$port/forbidden.litertlm"
            )
            assertTrue(forbiddenResult.isFailure)
            assertTrue(forbiddenResult.exceptionOrNull()?.message?.contains("403") == true)

            // 4. Server returning HTTP 200 on non-Range request resets stale .part so file is NOT corrupted
            File(modelsDir, "no_range.litertlm.part").writeBytes(ByteArray(777) { 0x7F })
            val noRangeRes = llm.downloadModelManually(
                modelId = "norange_qwen",
                displayName = "No Range Qwen",
                url = "http://127.0.0.1:$port/no_range.litertlm",
                expectedSha256 = payloadSha,
                expectedSizeBytes = payload.size.toLong()
            )
            assertTrue("HTTP 200 non-Range reset failed: ${noRangeRes.exceptionOrNull()}", noRangeRes.isSuccess)
            assertEquals(payload.size.toLong(), File(noRangeRes.getOrThrow().localFilePath).length())
        } finally {
            llm.shutdown()
            server.stop(0)
            ReflectionHelpers.setStaticField(Build::class.java, "SUPPORTED_ABIS", originalAbis)
        }
    }

    @Test
    fun wifiOnlyGating_andCancelDelete_workCleanly() = runTest {
        val isMetered = AtomicBoolean(true)
        val llm = LocalLlmManager(
            context = context,
            aiMemoryRepo = aiRepo,
            preferencesRepo = prefsRepo,
            keystoreCrypto = keystore,
            meteredConnectionChecker = { isMetered.get() }
        )
        try {
            llm.setLocalAiWifiOnlyDownload(true)
            val blocked = llm.downloadModelManually(
                modelId = "qwen2_5_1_5b_litertlm",
                displayName = "Qwen 2.5 1.5B",
                url = "https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct/resolve/main/Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.litertlm",
                expectedSha256 = "2ac49902133f729199bbd23ad6714df32b20585c786f2546d2293cc371f35278",
                expectedSizeBytes = 1598603264L,
                allowMeteredOverride = false
            )
            assertTrue(blocked.isFailure)
            assertTrue(blocked.exceptionOrNull() is WifiRequiredDownloadException)
            assertTrue(prefsRepo.preferencesFlow.first().pendingLocalDownloadJson.isNotBlank())

            // Cancel & Delete wipes both pending JSON and any partial file
            val modelsDir = File(context.filesDir, "local_llm_models").apply { mkdirs() }
            val stalePart = File(modelsDir, "qwen2_5_1_5b_litertlm.litertlm.part").apply { writeBytes(byteArrayOf(1, 2, 3)) }
            llm.cancelAndDeleteDownload()
            assertFalse(stalePart.exists())
            assertTrue(prefsRepo.preferencesFlow.first().pendingLocalDownloadJson.isBlank())
        } finally {
            llm.shutdown()
        }
    }

    @Test
    fun availabilityDiagnostics_coverDisabledMissingUnverifiedAbiStorageAndReady() = runTest {
        val originalAbis = Build.SUPPORTED_ABIS
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        org.robolectric.Shadows.shadowOf(am).setMemoryInfo(
            ActivityManager.MemoryInfo().apply {
                totalMem = 6L * 1024L * 1024L * 1024L
                availMem = 3L * 1024L * 1024L * 1024L
            }
        )
        val llm = LocalLlmManager(context, aiRepo, prefsRepo, keystoreCrypto = keystore)
        try {
            ReflectionHelpers.setStaticField(Build::class.java, "SUPPORTED_ABIS", arrayOf("arm64-v8a"))

            // 1. LOCAL_AI_DISABLED
            llm.setLocalAiEnabled(false)
            assertEquals(LocalLlmAvailabilityReason.LOCAL_AI_DISABLED, llm.evaluateAvailability())

            // 2. MODEL_NOT_DOWNLOADED
            llm.setLocalAiEnabled(true)
            assertEquals(LocalLlmAvailabilityReason.MODEL_NOT_DOWNLOADED, llm.evaluateAvailability())
            assertTrue(llm.snapshot.value.needsFirstUseSetup)

            // 3. UNSUPPORTED_CPU_ARCHITECTURE
            ReflectionHelpers.setStaticField(Build::class.java, "SUPPORTED_ABIS", arrayOf("armeabi-v7a"))
            assertEquals(LocalLlmAvailabilityReason.UNSUPPORTED_CPU_ARCHITECTURE, llm.evaluateAvailability())
            ReflectionHelpers.setStaticField(Build::class.java, "SUPPORTED_ABIS", arrayOf("arm64-v8a"))

            // 4. MODEL_CHECKSUM_NOT_VERIFIED when installed without verified checksum
            val modelsDir = File(context.filesDir, "local_llm_models").apply { mkdirs() }
            val modelFile = File(modelsDir, "diag.litertlm").apply { writeBytes("LITERTLM_TEST".toByteArray()) }
            aiRepo.upsertLocalModel(
                LocalModelEntity(
                    id = "diag_model",
                    displayName = "Diag Model",
                    fileName = modelFile.name,
                    format = "LITERTLM",
                    localFilePath = modelFile.absolutePath,
                    status = "LOCAL_HASH_ONLY",
                    isSelected = true
                )
            )
            prefsRepo.updateAllowUnverifiedLocalAi(false)
            assertEquals(LocalLlmAvailabilityReason.MODEL_CHECKSUM_NOT_VERIFIED, llm.evaluateAvailability())

            // 5. READY once verified
            aiRepo.upsertLocalModel(
                LocalModelEntity(
                    id = "diag_model",
                    displayName = "Diag Model",
                    fileName = modelFile.name,
                    format = "LITERTLM",
                    localFilePath = modelFile.absolutePath,
                    status = "VERIFIED",
                    minRamGb = 4,
                    isSelected = true
                )
            )
            assertEquals(LocalLlmAvailabilityReason.READY, llm.evaluateAvailability())

            // 6. INSUFFICIENT_DEVICE_RESOURCES when device RAM < minRamGb and via storage helper
            org.robolectric.Shadows.shadowOf(am).setMemoryInfo(
                ActivityManager.MemoryInfo().apply {
                    totalMem = 1L * 1024L * 1024L * 1024L
                    availMem = 512L * 1024L * 1024L
                }
            )
            assertEquals(LocalLlmAvailabilityReason.INSUFFICIENT_DEVICE_RESOURCES, llm.evaluateAvailability())
            val storageRes = LocalLlmManager.checkAvailableStorage(
                requiredBytes = 2_000_000_000L,
                availableBytes = 500_000_000L
            )
            assertTrue(storageRes.isFailure)
        } finally {
            llm.shutdown()
            ReflectionHelpers.setStaticField(Build::class.java, "SUPPORTED_ABIS", originalAbis)
        }
    }

    @Test
    fun aiRouter_usesLocalPrimaryForChatRoutesResearchToGeminiAndNeverSilentlyHopsToUnrelatedProviders() = runTest {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        val geminiHitCount = AtomicInteger(0)
        val openAiHitCount = AtomicInteger(0)

        server.createContext("/v1beta/models/${GeminiRestAdapter.DEFAULT_GEMINI_MODEL}:streamGenerateContent") { ex ->
            geminiHitCount.incrementAndGet()
            val body = """{"candidates":[{"content":{"parts":[{"text":"Gemini response"}]}}]}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/v1/chat/completions") { ex ->
            openAiHitCount.incrementAndGet()
            val body = """{"choices":[{"message":{"content":"OpenAI response"}}]}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()

        try {
            prefsRepo.updatePrivacyMode(PrivacyMode.CONTROLLED_CLOUD)
            prefsRepo.updateOfflineModeEnabled(false)
            prefsRepo.updateLocalAiEnabled(true)

            val geminiSlot = "test_gemini_rest_slot"
            keystore.saveSecret(geminiSlot, "test-gemini-key")
            val geminiId = aiRepo.saveAiProvider(
                AiProviderConfigEntity(
                    name = "Gemini REST",
                    providerType = AiProviderKind.GEMINI_REST.name,
                    baseUrl = "http://127.0.0.1:$port/v1beta",
                    endpointPath = "/models/gemini-2.5-flash:streamGenerateContent",
                    authMethod = AiAuthMethod.QUERY_PARAM.name,
                    apiKeySlot = geminiSlot,
                    modelName = GeminiRestAdapter.DEFAULT_GEMINI_MODEL,
                    requestFormat = AiRequestFormat.GEMINI_GENERATE_CONTENT.name,
                    enabled = true,
                    isDefault = true,
                    priorityOrder = 10
                )
            )
            // Unrelated 3rd-party OpenAI provider NOT selected for chat or fallback
            aiRepo.saveAiProvider(
                AiProviderConfigEntity(
                    name = "Unrelated OpenAI",
                    providerType = AiProviderKind.OPENAI_COMPATIBLE.name,
                    baseUrl = "http://127.0.0.1:$port/v1",
                    endpointPath = "/chat/completions",
                    authMethod = AiAuthMethod.NONE.name,
                    modelName = "gpt-4o-mini",
                    requestFormat = AiRequestFormat.OPENAI_CHAT.name,
                    enabled = true,
                    isDefault = false,
                    priorityOrder = 20
                )
            )
            prefsRepo.updateModelRouting(ModelRoutingConfig())

            val shouldFailLocal = AtomicBoolean(false)
            val localCalls = AtomicInteger(0)
            val gateway = object : LocalInferenceGateway {
                override suspend fun isReadyForFallback(): Boolean = true
                override suspend fun selectedModelLabel(): String = "Qwen2.5-1.5B"
                override suspend fun gatewayStatus(): LocalGatewayStatus =
                    LocalGatewayStatus(ready = true, reasonCode = "READY", reasonLabel = "Ready", detail = "OK")

                override suspend fun streamGenerate(
                    history: List<ChatMessageEntity>,
                    userMessage: String,
                    systemInstructionText: String,
                    maxTokens: Int,
                    temperature: Float,
                    modelOverride: String?,
                    onPartialText: (String) -> Unit
                ): String {
                    localCalls.incrementAndGet()
                    if (shouldFailLocal.get()) {
                        throw IllegalStateException("Local model runtime failure")
                    }
                    return "Local Qwen answer"
                }

                override suspend fun testLocalInference(): ProviderConnectivityResult =
                    ProviderConnectivityResult(true, message = "OK")
            }

            val router = AiRouter(aiRepo, prefsRepo, keystore, localInferenceGateway = gateway)

            // 1. Ordinary CHAT goes to Local On-Device LLM first
            val (chatReply, chatMeta) = router.streamForTask(
                taskKind = AiTaskKind.CHAT,
                history = emptyList(),
                userMessage = "Summarize my tasks",
                systemInstructionText = "System",
                onPartialText = {}
            )
            assertEquals("Local Qwen answer", chatReply)
            assertTrue(chatMeta.contains("Local On-Device LLM"))
            assertEquals(1, localCalls.get())
            assertEquals(0, geminiHitCount.get())
            assertEquals(0, openAiHitCount.get())

            // 2. RESEARCH goes to Gemini (even while Local LLM is ready)
            val (researchReply, researchMeta) = router.streamForTask(
                taskKind = AiTaskKind.RESEARCH,
                history = emptyList(),
                userMessage = "Search the web for latest Kotlin release",
                systemInstructionText = "System",
                onPartialText = {}
            )
            assertEquals("Gemini response", researchReply)
            assertTrue(researchMeta.contains("Gemini"))
            assertEquals(1, geminiHitCount.get())
            assertEquals(0, openAiHitCount.get())

            // 3. When Local LLM fails during CHAT while online, falls back explicitly to Gemini, NEVER OpenAI
            shouldFailLocal.set(true)
            val (fallbackReply, fallbackMeta) = router.streamForTask(
                taskKind = AiTaskKind.CHAT,
                history = emptyList(),
                userMessage = "Hello",
                systemInstructionText = "System",
                onPartialText = {}
            )
            assertEquals("Gemini response", fallbackReply)
            assertTrue(fallbackMeta.contains("[Fallback]"))
            assertTrue(fallbackMeta.contains("Gemini"))
            assertEquals(2, geminiHitCount.get())
            assertEquals(0, openAiHitCount.get())
            assertTrue(geminiId > 0L)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun geminiRestAndFirebase_enforceDefaultsDynamicEndpointRewriteSafeErrorsAndMigrationRepair() = runTest {
        assertEquals("gemini-4-hydrogen", GeminiRestAdapter.DEFAULT_GEMINI_MODEL)
        assertEquals("gemini-3.5-flash-lite", GeminiRestAdapter.FAST_LITE_GEMINI_MODEL)

        assertEquals(
            "/models/gemini-4-hydrogen:streamGenerateContent?alt=sse",
            GeminiRestAdapter.resolveGeminiEndpointPath(
                "/models/gemini-2.5-flash:streamGenerateContent",
                "gemini-4-hydrogen"
            )
        )
        assertEquals(
            "/models/gemini-3.5-flash-lite:generateContent",
            GeminiRestAdapter.resolveGeminiEndpointPath(
                "/models/gemini-2.5-flash:generateContent",
                "gemini-3.5-flash-lite"
            )
        )

        val firebaseModels = FirebaseGeminiAiProvider().fetchAvailableModelDetails(
            config = AiProviderConfigEntity(
                name = "Firebase",
                providerType = AiProviderKind.FIREBASE_GEMINI.name,
                modelName = "gemini-4-hydrogen"
            ),
            apiKey = null
        )
        assertTrue(firebaseModels.any { it.id == "gemini-4-hydrogen" })
        assertTrue(firebaseModels.any { it.id == "gemini-3.5-flash-lite" })
        assertFalse(firebaseModels.any { it.id.startsWith("gemini-2.5") })

        // Verify repairUntouchedLegacyDefaults updates untouched defaults while preserving custom user model
        aiRepo.saveAiProvider(
            AiProviderConfigEntity(
                name = "Built-in Firebase",
                providerType = AiProviderKind.FIREBASE_GEMINI.name,
                modelName = "gemini-2.5-flash",
                enabled = true,
                isDefault = true
            )
        )
        aiRepo.saveAiProvider(
            AiProviderConfigEntity(
                name = "User Custom Gemini",
                providerType = AiProviderKind.GEMINI_REST.name,
                modelName = "gemini-custom-tuned",
                endpointPath = "/models/gemini-custom-tuned:streamGenerateContent",
                enabled = true
            )
        )
        aiRepo.repairUntouchedLegacyDefaults()
        val allProviders = aiRepo.getAiProvidersSync()
        assertEquals("gemini-4-hydrogen", allProviders.first { it.name == "Built-in Firebase" }.modelName)
        assertEquals("gemini-custom-tuned", allProviders.first { it.name == "User Custom Gemini" }.modelName)

        // Verify GeminiRestAdapter testConnection surfaces HTTP status without leaking secret API key
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        val capturedRequestPath = AtomicReference("")
        server.createContext("/v1beta/models/") { ex ->
            capturedRequestPath.set(ex.requestURI.path)
            val err = """{"error":{"code":403,"message":"API key not valid"}}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(403, err.size.toLong())
            ex.responseBody.use { it.write(err) }
        }
        server.start()
        try {
            val secretKey = "AIzaSySecretKeyNeverLeak12345"
            val result = GeminiRestAdapter().testConnection(
                config = AiProviderConfigEntity(
                    name = "Gemini REST Test",
                    providerType = AiProviderKind.GEMINI_REST.name,
                    baseUrl = "http://127.0.0.1:$port/v1beta",
                    endpointPath = "/models/gemini-2.5-flash:streamGenerateContent",
                    authMethod = AiAuthMethod.QUERY_PARAM.name,
                    modelName = "gemini-3.5-flash-lite",
                    requestFormat = AiRequestFormat.GEMINI_GENERATE_CONTENT.name
                ),
                apiKey = secretKey
            )
            assertFalse(result.success)
            assertEquals(403, result.statusCode)
            assertTrue(result.message.contains("403"))
            assertFalse(result.message.contains(secretKey))
            assertTrue(capturedRequestPath.get().contains("gemini-3.5-flash-lite"))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun geminiRestMigration_defaultsAndRateLimitAndClientIdLookupWorkSafely() = runTest {
        // 1. Fresh DB seeds GEMINI_REST as default instead of FIREBASE_GEMINI
        val defaults = aiRepo.ensureDefaultAiProvider()
        assertEquals(1, defaults.size)
        val defaultProvider = defaults.first()
        assertEquals(AiProviderKind.GEMINI_REST.name, defaultProvider.providerType)
        assertEquals("https://generativelanguage.googleapis.com/v1beta", defaultProvider.baseUrl)
        assertEquals(AiAuthMethod.API_KEY_HEADER.name, defaultProvider.authMethod)
        assertEquals("x-goog-api-key", defaultProvider.authHeaderName)
        assertEquals(AiRequestFormat.GEMINI_GENERATE_CONTENT.name, defaultProvider.requestFormat)

        // 2. Legacy FIREBASE_GEMINI shim clearly instructs migration when no key is provided
        val legacyNoKey = FirebaseGeminiAiProvider().testConnection(
            config = AiProviderConfigEntity(
                name = "Legacy Firebase",
                providerType = AiProviderKind.FIREBASE_GEMINI.name,
                modelName = GeminiRestAdapter.DEFAULT_GEMINI_MODEL
            ),
            apiKey = null
        )
        assertFalse(legacyNoKey.success)
        assertTrue(legacyNoKey.message.contains("Gemini REST", ignoreCase = true))

        // 3. GeminiRestAdapter surfaces HTTP 429 Retry-After without leaking secret API key
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        server.createContext("/v1beta/models/") { ex ->
            val err = """{"error":{"code":429,"message":"Rate limit exceeded"}}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.responseHeaders.add("Retry-After", "12")
            ex.sendResponseHeaders(429, err.size.toLong())
            ex.responseBody.use { it.write(err) }
        }
        server.start()
        try {
            val secretKey = "AIzaSyRateLimitSecretKey99999"
            val result = GeminiRestAdapter().testConnection(
                config = AiProviderConfigEntity(
                    name = "Gemini 429 Test",
                    providerType = AiProviderKind.GEMINI_REST.name,
                    baseUrl = "http://127.0.0.1:$port/v1beta",
                    authMethod = AiAuthMethod.API_KEY_HEADER.name,
                    authHeaderName = "x-goog-api-key",
                    modelName = GeminiRestAdapter.DEFAULT_GEMINI_MODEL,
                    requestFormat = AiRequestFormat.GEMINI_GENERATE_CONTENT.name
                ),
                apiKey = secretKey
            )
            assertFalse(result.success)
            assertEquals(429, result.statusCode)
            assertTrue(result.message.contains("retry after 12s", ignoreCase = true))
            assertFalse(result.message.contains(secretKey))
        } finally {
            server.stop(0)
        }

        // 4. resolveWebClientId returns real generated resource or null (never a hardcoded fake)
        val resolved = resolveWebClientId(context)
        if (resolved != null) {
            assertFalse(resolved.startsWith("YOUR_", ignoreCase = true))
            assertTrue(resolved.endsWith(".apps.googleusercontent.com"))
        }
    }

    @Test
    fun reliabilityAndSecurity_regressionsAreFixed() = runTest {
        // 1. Concurrent ensureDefaultAiProvider() calls must never insert duplicate defaults
        val results = (1..6).map {
            async(Dispatchers.Default) { aiRepo.ensureDefaultAiProvider() }
        }.awaitAll()
        assertTrue(results.all { it.size == 1 })
        assertEquals(1, aiRepo.getAiProvidersSync().size)

        // 2. Weekly plan error path redacts raw keys, URL-encoded keys, and Bearer tokens
        val secretKey = "AIzaSyPlan+Leak/Test=12345"
        val encodedSecret = URLEncoder.encode(secretKey, "UTF-8")
        val slot = KeystoreCryptoManager.providerSlot(777L)
        assertTrue(keystore.saveSecret(slot, secretKey))

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        var responseCode = 401
        server.createContext("/v1beta/models/") { ex ->
            val msg = when (responseCode) {
                401 -> """{"error":{"code":401,"message":"Bad token Bearer $secretKey and key=$encodedSecret"}}"""
                403 -> """{"error":{"code":403,"message":"Forbidden key=$secretKey"}}"""
                else -> """{"error":{"code":429,"message":"RESOURCE_EXHAUSTED"}}"""
            }.toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(responseCode, msg.size.toLong())
            ex.responseBody.use { it.write(msg) }
        }
        server.start()
        try {
            val savedId = aiRepo.saveAiProvider(
                AiProviderConfigEntity(
                    name = "Plan Gemini Leak Check",
                    providerType = AiProviderKind.GEMINI_REST.name,
                    baseUrl = "http://127.0.0.1:$port/v1beta",
                    endpointPath = "",
                    authMethod = AiAuthMethod.API_KEY_HEADER.name,
                    authHeaderName = "x-goog-api-key",
                    modelName = GeminiRestAdapter.DEFAULT_GEMINI_MODEL,
                    requestFormat = AiRequestFormat.GEMINI_GENERATE_CONTENT.name,
                    apiKeySlot = slot,
                    enabled = true,
                    isDefault = true
                )
            )
            // Disable the auto-seeded default so only our test provider runs
            aiRepo.getAiProvidersSync().filter { it.id != savedId }.forEach {
                aiRepo.saveAiProvider(it.copy(enabled = false, isDefault = false))
            }

            val router = AiRouter(
                aiMemoryRepo = aiRepo,
                preferencesRepo = prefsRepo,
                keystoreCrypto = keystore
            )
            prefsRepo.updatePrivacyMode(PrivacyMode.CONTROLLED_CLOUD)
            prefsRepo.updateOfflineModeEnabled(false)

            // HTTP 401 via generateWeeklyPlan
            responseCode = 401
            val planErr = runCatching {
                router.generateWeeklyPlan("Plan my week", "Context")
            }.exceptionOrNull()
            assertNotNull(planErr)
            val errMsg = planErr?.message.orEmpty()
            assertTrue("Expected HTTP 401 in '$errMsg'", errMsg.contains("401"))
            assertTrue("Expected key guidance in '$errMsg'", errMsg.contains("API key is valid", ignoreCase = true))
            assertFalse("Raw key leaked in '$errMsg'", errMsg.contains(secretKey))
            assertFalse("Encoded key leaked in '$errMsg'", errMsg.contains(encodedSecret))

            val storedProvider = aiRepo.getAiProviderById(savedId)!!
            assertFalse(storedProvider.lastErrorMessage.contains(secretKey))
            assertFalse(storedProvider.lastErrorMessage.contains(encodedSecret))
            val logs = aiRepo.privacyAccessLogs.first()
            assertTrue(logs.none { it.detail.contains(secretKey) || it.detail.contains(encodedSecret) })

            // HTTP 403 actionable hint without key leak
            responseCode = 403
            val res403 = GeminiRestAdapter().testConnection(storedProvider, secretKey)
            assertEquals(403, res403.statusCode)
            assertTrue(res403.message.contains("Google AI Studio", ignoreCase = true))
            assertFalse(res403.message.contains(secretKey))

            // HTTP 429 without Retry-After gives clear quota message
            responseCode = 429
            val res429 = GeminiRestAdapter().testConnection(storedProvider, secretKey)
            assertEquals(429, res429.statusCode)
            assertTrue(res429.message.contains("quota", ignoreCase = true))
        } finally {
            server.stop(0)
        }

        // 3. LocalLlmManager unloadModel clears prior error state cleanly
        val manager = LocalLlmManager(context, aiRepo, prefsRepo, keystoreCrypto = keystore)
        try {
            manager.unloadModel("Manual memory cleanup.")
            val snap = manager.snapshot.value
            assertNull(snap.lastError)
            assertEquals("Manual memory cleanup.", snap.statusDetail)
        } finally {
            manager.shutdown()
        }
    }

    @Test
    fun conversationTransactions_preserveOrderEditTrimClearAndDefaultProvider() = runTest {
        val convId = aiRepo.createConversation("Tx Test", "en")
        val initialUpdatedAt = aiRepo.getConversationById(convId)!!.updatedAtMillis
        val sameTs = initialUpdatedAt + 1_000L

        val m1 = aiRepo.addMessage(
            ChatMessageEntity(
                conversationId = convId,
                role = "USER",
                content = "First prompt",
                timestampMillis = sameTs
            )
        )
        aiRepo.addMessage(
            ChatMessageEntity(
                conversationId = convId,
                role = "ASSISTANT",
                content = "First reply",
                timestampMillis = sameTs
            )
        )
        aiRepo.addMessage(
            ChatMessageEntity(
                conversationId = convId,
                role = "USER",
                content = "Second prompt",
                timestampMillis = sameTs + 500L
            )
        )
        val afterInsertUpdatedAt = aiRepo.getConversationById(convId)!!.updatedAtMillis
        assertTrue(afterInsertUpdatedAt >= initialUpdatedAt)
        assertEquals(3, aiRepo.getMessages(convId).size)

        // Wrong conversation ID must not mutate messages
        val otherConvId = aiRepo.createConversation("Other Tx Test", "en")
        val wrongEdit = aiRepo.editUserMessageAndTrimFollowing(otherConvId, m1, "Should fail")
        assertNull(wrongEdit)
        assertEquals(3, aiRepo.getMessages(convId).size)

        // Editing m1 trims both same-timestamp higher-id m2 and later m3 atomically
        val edited = aiRepo.editUserMessageAndTrimFollowing(convId, m1, "  Edited first prompt  ")
        assertNotNull(edited)
        assertEquals("Edited first prompt", edited!!.content)
        val afterEdit = aiRepo.getMessages(convId)
        assertEquals(1, afterEdit.size)
        assertEquals(m1, afterEdit.single().id)
        assertEquals("Edited first prompt", afterEdit.single().content)
        assertTrue(aiRepo.getConversationById(convId)!!.updatedAtMillis >= afterInsertUpdatedAt)

        // Clearing conversation messages leaves it empty and updates timestamp
        aiRepo.clearConversationMessages(convId)
        assertTrue(aiRepo.getMessages(convId).isEmpty())

        // Atomic default AI provider switching keeps strictly one default and ignores missing IDs
        val p1 = aiRepo.saveAiProvider(
            AiProviderConfigEntity(
                name = "Provider 1",
                providerType = AiProviderKind.OPENAI_COMPATIBLE.name,
                baseUrl = "https://example.invalid/v1",
                modelName = "gpt-test",
                enabled = true,
                isDefault = true
            )
        )
        val p2 = aiRepo.saveAiProvider(
            AiProviderConfigEntity(
                name = "Provider 2",
                providerType = AiProviderKind.ANTHROPIC_CLAUDE.name,
                baseUrl = "https://example.invalid/v1",
                modelName = "claude-test",
                enabled = false,
                isDefault = false
            )
        )
        aiRepo.setDefaultAiProvider(p2)
        var providers = aiRepo.getAiProvidersSync()
        assertEquals(listOf(p2), providers.filter { it.isDefault }.map { it.id })
        assertTrue(aiRepo.getAiProviderById(p2)!!.enabled)
        assertFalse(aiRepo.getAiProviderById(p1)!!.isDefault)

        // Missing ID must leave the existing default intact
        aiRepo.setDefaultAiProvider(999_999L)
        providers = aiRepo.getAiProvidersSync()
        assertEquals(listOf(p2), providers.filter { it.isDefault }.map { it.id })
    }

    @Test
    fun allHttpAdapters_returnStatusCodeAndRedactSecretsOnErrors() = runTest {
        val secretKey = "sk-Redaction+Check/Secret=42"
        val encodedSecret = URLEncoder.encode(secretKey, "UTF-8")
        val statusRef = AtomicInteger(401)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        server.createContext("/") { ex ->
            val code = statusRef.get()
            val body = """{"error":{"code":$code,"message":"Auth failed Bearer $secretKey key=$encodedSecret raw=$secretKey"}}"""
                .toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(code, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            // OpenAI-compatible adapter: HTTP 401
            statusRef.set(401)
            val openAiRes = OpenAiCompatibleAdapter().testConnection(
                config = AiProviderConfigEntity(
                    name = "OpenAI Err",
                    providerType = AiProviderKind.OPENAI_COMPATIBLE.name,
                    baseUrl = "http://127.0.0.1:$port/v1",
                    endpointPath = "/chat/completions",
                    modelName = "test-model"
                ),
                apiKey = secretKey
            )
            assertFalse(openAiRes.success)
            assertEquals(401, openAiRes.statusCode)
            assertFalse(openAiRes.message.contains(secretKey))
            assertFalse(openAiRes.message.contains(encodedSecret))

            // Custom REST adapter: HTTP 500
            statusRef.set(500)
            val customRes = CustomRestAdapter().testConnection(
                config = AiProviderConfigEntity(
                    name = "Custom Err",
                    providerType = AiProviderKind.CUSTOM_REST.name,
                    baseUrl = "http://127.0.0.1:$port",
                    endpointPath = "/custom",
                    modelName = "custom-model"
                ),
                apiKey = secretKey
            )
            assertFalse(customRes.success)
            assertEquals(500, customRes.statusCode)
            assertFalse(customRes.message.contains(secretKey))
            assertFalse(customRes.message.contains(encodedSecret))

            // Anthropic Claude adapter: HTTP 403
            statusRef.set(403)
            val claudeRes = AnthropicClaudeAdapter().testConnection(
                config = AiProviderConfigEntity(
                    name = "Claude Err",
                    providerType = AiProviderKind.ANTHROPIC_CLAUDE.name,
                    baseUrl = "http://127.0.0.1:$port",
                    endpointPath = "/v1/messages",
                    modelName = "claude-test"
                ),
                apiKey = secretKey
            )
            assertFalse(claudeRes.success)
            assertEquals(403, claudeRes.statusCode)
            assertFalse(claudeRes.message.contains(secretKey))
            assertFalse(claudeRes.message.contains(encodedSecret))

            // Gemini REST model discovery: HTTP 401
            statusRef.set(401)
            val geminiErr = runCatching {
                GeminiRestAdapter().fetchAvailableModelDetails(
                    config = AiProviderConfigEntity(
                        name = "Gemini Discovery Err",
                        providerType = AiProviderKind.GEMINI_REST.name,
                        baseUrl = "http://127.0.0.1:$port/v1beta",
                        authMethod = AiAuthMethod.API_KEY_HEADER.name,
                        authHeaderName = "x-goog-api-key",
                        modelName = GeminiRestAdapter.DEFAULT_GEMINI_MODEL,
                        requestFormat = AiRequestFormat.GEMINI_GENERATE_CONTENT.name
                    ),
                    apiKey = secretKey
                )
            }.exceptionOrNull()
            assertNotNull(geminiErr)
            val geminiMsg = geminiErr!!.message.orEmpty()
            assertTrue("Expected 401 in '$geminiMsg'", geminiMsg.contains("401"))
            assertFalse(geminiMsg.contains(secretKey))
            assertFalse(geminiMsg.contains(encodedSecret))
        } finally {
            server.stop(0)
        }
    }
    @Test
    fun localInferenceResultWrapper_propagatesCancellationAndCapturesOrdinaryFailures() = runTest {
        val cancelled = try {
            runCatchingCancellable<Int> {
                throw CancellationException("cancel local inference")
            }
            null
        } catch (expected: CancellationException) {
            expected
        }
        assertNotNull(cancelled)
        assertEquals("cancel local inference", cancelled?.message)

        val ordinaryFailure = runCatchingCancellable<Int> {
            throw IllegalStateException("model unavailable")
        }
        assertTrue(ordinaryFailure.isFailure)
        assertEquals("model unavailable", ordinaryFailure.exceptionOrNull()?.message)

        val successful = runCatchingCancellable { 42 }
        assertTrue(successful.isSuccess)
        assertEquals(42, successful.getOrNull())
    }

    @Test
    fun localLlmShutdown_isIdempotentAndRejectsNewInference() = runTest {
        val manager = LocalLlmManager(context, aiRepo, prefsRepo, keystoreCrypto = keystore)
        manager.shutdown()
        manager.shutdown()

        val failure = runCatching {
            manager.streamGenerate(
                history = emptyList(),
                userMessage = "Ping",
                systemInstructionText = "Reply OK.",
                maxTokens = 64,
                temperature = 0.2f,
                modelOverride = null,
                onPartialText = {}
            )
        }.exceptionOrNull()

        assertTrue(
            "A shut down manager must reject inference before touching model/runtime state.",
            failure is CancellationException
        )

        val download = manager.downloadModelManually(
            modelId = "shutdown-test",
            displayName = "Shutdown test",
            url = "https://example.com/model.litertlm",
            expectedSha256 = "",
            expectedSizeBytes = 1L
        )
        assertTrue(
            "A shut down manager must reject new model downloads.",
            download.isFailure
        )
        assertTrue(download.exceptionOrNull()?.message.orEmpty().contains("shut down", ignoreCase = true))

        // All other public lifecycle controls must also become inert after shutdown.
        manager.pauseActiveDownload()
        manager.cancelActiveDownload()
        manager.cancelAndDeleteDownload()
        manager.refreshStateFromDisk()
        manager.setLocalAiEnabled(false)
        manager.setAllowUnverifiedLocalAi(true)
        manager.setLocalAiWifiOnlyDownload(false)
        manager.unloadModel()
        assertFalse(manager.saveHuggingFaceToken("test-token"))

        val resume = manager.resumePendingDownload()
        assertTrue(resume.isFailure)
        assertTrue(resume.exceptionOrNull()?.message.orEmpty().contains("shut down", ignoreCase = true))

        val verify = manager.verifyInstalledModel(
            LocalModelEntity(
                id = "shutdown-model",
                displayName = "Shutdown model",
                fileName = "shutdown-model.litertlm",
                format = "LITERTLM",
                sha256Expected = "",
                sha256Actual = "",
                sizeBytes = 1L,
                minRamGb = 4,
                localFilePath = File(context.filesDir, "missing-shutdown-model.litertlm").absolutePath,
                status = "LOCAL_HASH_ONLY",
                isSelected = false,
                installedAtMillis = 1L
            )
        )
        assertTrue(verify.isFailure)
        assertTrue(verify.exceptionOrNull()?.message.orEmpty().contains("shut down", ignoreCase = true))
    }

    @Test
    fun importedModelFilename_neverOverwritesAnExistingModel() {
        val original = "sample.litertlm"
        val hash = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

        assertEquals(
            original,
            LocalLlmManager.resolveUniqueImportFileName(original, hash, emptySet())
        )
        assertEquals(
            "sample-0123456789ab.litertlm",
            LocalLlmManager.resolveUniqueImportFileName(original, hash, setOf(original))
        )
        assertEquals(
            "sample-0123456789ab-2.litertlm",
            LocalLlmManager.resolveUniqueImportFileName(
                original,
                hash,
                setOf(original, "sample-0123456789ab.litertlm")
            )
        )
    }

    @Test
    fun localDownloadShutdown_mapsSocketCancellationToPauseOrDelete() {
        val ioFailure = IOException("Canceled")

        assertEquals(null, downloadCancellationFor(ioFailure, cancelRequested = false, deleteRequested = false))

        val paused = downloadCancellationFor(ioFailure, cancelRequested = true, deleteRequested = false)
        assertNotNull(paused)
        assertEquals("Download paused by user.", paused?.message)
        assertEquals(ioFailure, paused?.cause)

        val deleted = downloadCancellationFor(ioFailure, cancelRequested = true, deleteRequested = true)
        assertNotNull(deleted)
        assertEquals("Download cancelled and deleted by user.", deleted?.message)
        assertEquals(ioFailure, deleted?.cause)
    }

}

