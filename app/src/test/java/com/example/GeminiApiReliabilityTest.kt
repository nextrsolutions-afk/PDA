package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.AiRouter
import com.example.core.ai.AttachmentType
import com.example.core.ai.ChatAttachment
import com.example.core.ai.GeminiRestAdapter
import com.example.core.ai.ProviderHttpException
import com.example.core.ai.buildGeminiUserParts
import com.example.core.ai.collectImageBase64Payloads
import com.example.core.ai.normalizeImageMimeType
import com.example.core.ai.sanitizeDiagnosticMessage
import com.example.core.security.KeystoreCryptoManager
import com.example.data.local.PdaDatabase
import com.example.data.local.entity.AiAuthMethod
import com.example.data.local.entity.AiProviderConfigEntity
import com.example.data.local.entity.AiProviderKind
import com.example.data.local.entity.AiRequestFormat
import com.example.data.preferences.PrivacyMode
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.AiAndMemoryRepository
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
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
import java.net.InetSocketAddress
import java.net.URLEncoder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GeminiApiReliabilityTest {

    private lateinit var context: Context
    private lateinit var db: PdaDatabase
    private lateinit var aiRepo: AiAndMemoryRepository
    private lateinit var prefsRepo: UserPreferencesRepository
    private lateinit var keystore: KeystoreCryptoManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, PdaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        aiRepo = AiAndMemoryRepository(db.aiAndMemoryDao())
        prefsRepo = UserPreferencesRepository(context)
        keystore = KeystoreCryptoManager(context)
    }

    @After
    fun tearDown() {
        keystore.clearSecret(KeystoreCryptoManager.providerSlot(8801L))
        db.close()
    }

    private fun geminiConfig(
        port: Int,
        authMethod: AiAuthMethod = AiAuthMethod.API_KEY_HEADER,
        authHeaderName: String = "x-goog-api-key",
        modelName: String = GeminiRestAdapter.DEFAULT_GEMINI_MODEL,
        endpointPath: String = "",
        timeoutSeconds: Int = 15,
        apiKeySlot: String = ""
    ) = AiProviderConfigEntity(
        name = "Gemini Test",
        providerType = AiProviderKind.GEMINI_REST.name,
        baseUrl = "http://127.0.0.1:$port/v1beta",
        endpointPath = endpointPath,
        authMethod = authMethod.name,
        authHeaderName = authHeaderName,
        modelName = modelName,
        requestFormat = AiRequestFormat.GEMINI_GENERATE_CONTENT.name,
        timeoutSeconds = timeoutSeconds,
        apiKeySlot = apiKeySlot,
        enabled = true,
        isDefault = true
    )

    @Test
    fun missingAndMalformedCredentials_failBeforeNetworkCall() = runTest {
        val hits = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        server.createContext("/") { ex ->
            hits.incrementAndGet()
            ex.sendResponseHeaders(500, -1)
            ex.close()
        }
        server.start()
        try {
            val adapter = GeminiRestAdapter()

            val headerMissing = adapter.testConnection(geminiConfig(port), apiKey = "   ")
            assertFalse(headerMissing.success)
            assertTrue(headerMissing.message.contains("API key is required", ignoreCase = true))

            val queryMissing = adapter.testConnection(
                geminiConfig(port, authMethod = AiAuthMethod.QUERY_PARAM),
                apiKey = null
            )
            assertFalse(queryMissing.success)
            assertTrue(queryMissing.message.contains("API key is required", ignoreCase = true))

            val crlfKey = "AIzaSyBadKey1234567890\r\nInjected: evil"
            val crlfErr = runCatching {
                adapter.streamChat(
                    config = geminiConfig(port),
                    apiKey = crlfKey,
                    history = emptyList(),
                    userMessage = "Hello",
                    systemInstructionText = "",
                    onPartialText = {}
                )
            }.exceptionOrNull()
            assertNotNull(crlfErr)
            assertTrue(crlfErr!!.message.orEmpty().contains("control characters", ignoreCase = true))
            assertFalse(crlfErr.message.orEmpty().contains("AIzaSyBadKey"))

            val badModelErr = runCatching {
                GeminiRestAdapter.resolveGeminiEndpointPath("", "gemini-4?alt=json")
            }.exceptionOrNull()
            assertNotNull(badModelErr)
            assertTrue(badModelErr!!.message.orEmpty().contains("Invalid Gemini model ID", ignoreCase = true))

            assertEquals(0, hits.get())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun streamChat_handlesSseMultiLineBackToBackThoughtsAndJsonArrayFallback() = runTest {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        val capturedHeaderKey = AtomicReference("")
        val capturedQuery = AtomicReference("")
        val mode = AtomicReference("sse")

        server.createContext("/v1beta/models/") { ex ->
            capturedHeaderKey.set(ex.requestHeaders.getFirst("x-goog-api-key").orEmpty())
            capturedQuery.set(ex.requestURI.rawQuery.orEmpty())
            when (mode.get()) {
                "sse" -> {
                    val body = buildString {
                        append(": keep-alive comment\n\n")
                        // Thought part must be skipped; text part emitted.
                        append("data: {\"candidates\":[{\"content\":{\"parts\":[{\"thought\":true,\"text\":\"internal reasoning\"},{\"text\":\"Hello \"}]}}]}\n\n")
                        // Multi-line split SSE JSON object across two data: lines.
                        append("data: {\"candidates\":[{\"content\":\n")
                        append("data: {\"parts\":[{\"text\":\"world\"}]}}]}\n\n")
                        // Back-to-back single-line data: chunk without blank separator.
                        append("data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"!\"}]}}]}\n")
                        append("data: [DONE]\n")
                    }.toByteArray()
                    ex.responseHeaders.add("Content-Type", "text/event-stream; charset=utf-8")
                    ex.sendResponseHeaders(200, body.size.toLong())
                    ex.responseBody.use { it.write(body) }
                }
                "json_array" -> {
                    val body = """[
                        {"candidates":[{"content":{"parts":[{"text":"Part A "}]}}]},
                        {"candidates":[{"content":{"parts":[{"text":"Part B"}]}}]}
                    ]""".toByteArray()
                    ex.responseHeaders.add("Content-Type", "application/json")
                    ex.sendResponseHeaders(200, body.size.toLong())
                    ex.responseBody.use { it.write(body) }
                }
            }
        }
        server.start()
        try {
            val partials = mutableListOf<String>()
            val sseReply = GeminiRestAdapter().streamChat(
                config = geminiConfig(port),
                apiKey = "test-header-key-1234",
                history = emptyList(),
                userMessage = "Say hi",
                systemInstructionText = "Be concise",
                onPartialText = { partials.add(it) }
            )
            assertEquals("Hello world!", sseReply)
            assertFalse(sseReply.contains("internal reasoning"))
            assertEquals(listOf("Hello ", "Hello world", "Hello world!"), partials)
            assertEquals("test-header-key-1234", capturedHeaderKey.get())
            assertTrue(capturedQuery.get().contains("alt=sse"))

            mode.set("json_array")
            val arrayReply = GeminiRestAdapter().streamChat(
                config = geminiConfig(port),
                apiKey = "test-header-key-1234",
                history = emptyList(),
                userMessage = "Say hi",
                systemInstructionText = "",
                onPartialText = {}
            )
            assertEquals("Part A Part B", arrayReply)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun httpErrors_400_401_403_404_429_500_503_surfaceActionableHintsWithoutBlindRetryOrLeaks() = runTest {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        val currentCode = AtomicInteger(400)
        val hitCount = AtomicInteger(0)
        val secretKey = "AIzaSyTestSecretKeyNeverLeak987654"
        val encodedSecret = URLEncoder.encode(secretKey, "UTF-8")

        server.createContext("/v1beta/models/") { ex ->
            hitCount.incrementAndGet()
            val code = currentCode.get()
            val body = if (code == 503) {
                // Oversized HTML proxy error page verifying capped read safety.
                ("<html>503 Service Unavailable x-goog-api-key: $secretKey " + "A".repeat(40_000) + "</html>").toByteArray()
            } else {
                """{"error":{"code":$code,"message":"Rejected key=$encodedSecret Bearer $secretKey"}}""".toByteArray()
            }
            ex.responseHeaders.add("Content-Type", if (code == 503) "text/html" else "application/json")
            if (code == 429) {
                ex.responseHeaders.add("Retry-After", "9")
            }
            ex.sendResponseHeaders(code, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val adapter = GeminiRestAdapter()
            val cases = listOf(
                400 to "model ID",
                401 to "API key is valid",
                403 to "Google AI Studio",
                404 to "Discover Models",
                429 to "retry after 9s",
                500 to "temporarily unavailable",
                503 to "temporarily unavailable"
            )
            cases.forEach { (code, expectedHint) ->
                currentCode.set(code)
                hitCount.set(0)
                val res = adapter.testConnection(geminiConfig(port), apiKey = secretKey)
                assertFalse("HTTP $code must fail", res.success)
                assertEquals(code, res.statusCode)
                assertTrue("HTTP $code missing hint '$expectedHint' in '${res.message}'", res.message.contains(expectedHint, ignoreCase = true))
                assertFalse("Secret leaked for HTTP $code: ${res.message}", res.message.contains(secretKey))
                assertFalse("Encoded secret leaked for HTTP $code: ${res.message}", res.message.contains(encodedSecret))
                assertEquals("HTTP $code must not trigger blind retries", 1, hitCount.get())
            }

            // Verify AiRouter does NOT blindly retry 429/503 and drops secret-bearing exception cause.
            val slot = KeystoreCryptoManager.providerSlot(8801L)
            assertTrue(keystore.saveSecret(slot, secretKey))
            val savedId = aiRepo.saveAiProvider(geminiConfig(port, apiKeySlot = slot))
            aiRepo.getAiProvidersSync().filter { it.id != savedId }.forEach {
                aiRepo.saveAiProvider(it.copy(enabled = false, isDefault = false))
            }
            prefsRepo.updatePrivacyMode(PrivacyMode.CONTROLLED_CLOUD)
            prefsRepo.updateOfflineModeEnabled(false)
            val router = AiRouter(aiRepo, prefsRepo, keystore)

            currentCode.set(429)
            hitCount.set(0)
            val routerErr = runCatching {
                router.streamConversation(emptyList(), "Hello", "System") {}
            }.exceptionOrNull()
            assertNotNull(routerErr)
            assertEquals("AiRouter must not blindly retry HTTP 429", 1, hitCount.get())
            assertTrue(routerErr is ProviderHttpException)
            assertEquals(429, (routerErr as ProviderHttpException).statusCode)
            assertNull("Sanitized error must not retain unsanitized cause", routerErr.cause)
            assertFalse(routerErr.message.orEmpty().contains(secretKey))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun malformedStreamsAndBlockedResponses_reportClearDiagnostics() = runTest {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        val mode = AtomicReference("malformed_sse")

        server.createContext("/v1beta/models/") { ex ->
            when (mode.get()) {
                "malformed_sse" -> {
                    val body = "data: {not-valid-json\n\n".toByteArray()
                    ex.responseHeaders.add("Content-Type", "text/event-stream")
                    ex.sendResponseHeaders(200, body.size.toLong())
                    ex.responseBody.use { it.write(body) }
                }
                "mixed_sse" -> {
                    val body = (
                        "data: {broken\n\n" +
                            "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Recovered\"}]}}]}\n\n"
                        ).toByteArray()
                    ex.responseHeaders.add("Content-Type", "text/event-stream")
                    ex.sendResponseHeaders(200, body.size.toLong())
                    ex.responseBody.use { it.write(body) }
                }
                "sse_error" -> {
                    val body = "data: {\"error\":{\"message\":\"Stream failed AIzaSyInlineLeak1234567890\"}}\n\n".toByteArray()
                    ex.responseHeaders.add("Content-Type", "text/event-stream")
                    ex.sendResponseHeaders(200, body.size.toLong())
                    ex.responseBody.use { it.write(body) }
                }
                "prompt_block" -> {
                    val body = """{"promptFeedback":{"blockReason":"SAFETY","blockReasonMessage":"Policy trigger AIzaSyBlockLeak1234567890"}}""".toByteArray()
                    ex.responseHeaders.add("Content-Type", "application/json")
                    ex.sendResponseHeaders(200, body.size.toLong())
                    ex.responseBody.use { it.write(body) }
                }
                "finish_block" -> {
                    val body = """{"candidates":[{"finishReason":"PROHIBITED_CONTENT"}]}""".toByteArray()
                    ex.responseHeaders.add("Content-Type", "application/json")
                    ex.sendResponseHeaders(200, body.size.toLong())
                    ex.responseBody.use { it.write(body) }
                }
                "malformed_json" -> {
                    val body = "<html>not json</html>".toByteArray()
                    ex.responseHeaders.add("Content-Type", "application/json")
                    ex.sendResponseHeaders(200, body.size.toLong())
                    ex.responseBody.use { it.write(body) }
                }
            }
        }
        server.start()
        try {
            val adapter = GeminiRestAdapter()

            val malformedErr = runCatching {
                adapter.streamChat(geminiConfig(port), "test-key-1234", emptyList(), "Hi", "") {}
            }.exceptionOrNull()
            assertTrue(malformedErr?.message.orEmpty().contains("malformed JSON chunk", ignoreCase = true))

            mode.set("mixed_sse")
            val mixedReply = adapter.streamChat(geminiConfig(port), "test-key-1234", emptyList(), "Hi", "") {}
            assertEquals("Recovered", mixedReply)

            mode.set("sse_error")
            val sseErr = runCatching {
                adapter.streamChat(geminiConfig(port), "test-key-1234", emptyList(), "Hi", "") {}
            }.exceptionOrNull()
            assertTrue(sseErr?.message.orEmpty().contains("Stream failed", ignoreCase = true))
            assertFalse(sseErr?.message.orEmpty().contains("AIzaSyInlineLeak"))

            mode.set("prompt_block")
            val promptBlockErr = runCatching {
                adapter.streamChat(geminiConfig(port), "test-key-1234", emptyList(), "Hi", "") {}
            }.exceptionOrNull()
            assertTrue(promptBlockErr?.message.orEmpty().contains("SAFETY", ignoreCase = true))
            assertTrue(promptBlockErr?.message.orEmpty().contains("Policy trigger", ignoreCase = true))
            assertFalse(promptBlockErr?.message.orEmpty().contains("AIzaSyBlockLeak"))

            mode.set("finish_block")
            val finishBlockErr = runCatching {
                adapter.streamChat(geminiConfig(port), "test-key-1234", emptyList(), "Hi", "") {}
            }.exceptionOrNull()
            assertTrue(finishBlockErr?.message.orEmpty().contains("PROHIBITED_CONTENT", ignoreCase = true))

            mode.set("malformed_json")
            val nonJsonErr = runCatching {
                adapter.streamChat(geminiConfig(port), "test-key-1234", emptyList(), "Hi", "") {}
            }.exceptionOrNull()
            assertTrue(nonJsonErr?.message.orEmpty().contains("malformed non-JSON", ignoreCase = true))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun requestCancellation_andReadTimeout_terminateCleanly() = runTest {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        val requestStarted = CountDownLatch(1)
        val releaseServer = CountDownLatch(1)

        server.createContext("/v1beta/models/") { ex ->
            requestStarted.countDown()
            releaseServer.await(10, TimeUnit.SECONDS)
            runCatching { ex.close() }
        }
        server.start()
        try {
            // 1. Cancellation aborts in-flight HTTP call quickly.
            val cancelOutcome = AtomicReference<Throwable?>(null)
            withContext(Dispatchers.IO) {
                val job = launch {
                    try {
                        GeminiRestAdapter().streamChat(
                            config = geminiConfig(port, timeoutSeconds = 30),
                            apiKey = "test-cancel-key",
                            history = emptyList(),
                            userMessage = "Hold open",
                            systemInstructionText = "",
                            onPartialText = {}
                        )
                    } catch (t: Throwable) {
                        cancelOutcome.set(t)
                        throw t
                    }
                }
                assertTrue(requestStarted.await(3, TimeUnit.SECONDS))
                job.cancel()
                withTimeout(3_000L) { job.join() }
            }
            assertTrue(cancelOutcome.get() is CancellationException || cancelOutcome.get() is java.io.IOException)

            // 2. Real read timeout fires at configured minimum timeoutSeconds (5s).
            releaseServer.countDown()
            val timeoutLatch = CountDownLatch(1)
            val timeoutServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            val timeoutPort = timeoutServer.address.port
            timeoutServer.createContext("/v1beta/models/") { ex ->
                timeoutLatch.await(8, TimeUnit.SECONDS)
                runCatching { ex.close() }
            }
            timeoutServer.start()
            try {
                val timeoutErr = withContext(Dispatchers.IO) {
                    runCatching {
                        GeminiRestAdapter().streamChat(
                            config = geminiConfig(timeoutPort, timeoutSeconds = 5),
                            apiKey = "test-timeout-key",
                            history = emptyList(),
                            userMessage = "Slow response",
                            systemInstructionText = "",
                            onPartialText = {}
                        )
                    }.exceptionOrNull()
                }
                assertNotNull(timeoutErr)
                assertTrue(
                    "Expected timeout error, got: $timeoutErr",
                    timeoutErr is java.net.SocketTimeoutException ||
                        timeoutErr is java.io.InterruptedIOException ||
                        timeoutErr?.message.orEmpty().contains("timeout", ignoreCase = true)
                )
            } finally {
                timeoutLatch.countDown()
                timeoutServer.stop(0)
            }
        } finally {
            releaseServer.countDown()
            server.stop(0)
        }
    }

    @Test
    fun modelDiscovery_paginatesSkipsMalformedEntriesAndHandlesNonJson() = runTest {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        val mode = AtomicReference("paged")
        val seenQueries = mutableListOf<String>()
        val seenKeys = mutableListOf<String>()

        server.createContext("/v1beta/models") { ex ->
            val q = ex.requestURI.rawQuery.orEmpty()
            seenQueries.add(q)
            seenKeys.add(ex.requestHeaders.getFirst("x-goog-api-key").orEmpty())
            val body = when (mode.get()) {
                "paged" -> if ("pageToken=p2" in q) {
                    """{"models":[
                        {"name":"models/gemini-3.5-flash-lite","displayName":"Gemini 3.5 Flash Lite","supportedGenerationMethods":["generateContent"]},
                        "malformed-entry"
                    ]}"""
                } else {
                    """{"models":[
                        {"name":"models/gemini-4-hydrogen","displayName":"Gemini 4 Hydrogen","supportedGenerationMethods":["generateContent"],"inputTokenLimit":1048576,"outputTokenLimit":65536}
                    ],"nextPageToken":"p2"}"""
                }
                else -> "<html>bad gateway</html>"
            }.toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val adapter = GeminiRestAdapter()
            val models = adapter.fetchAvailableModelDetails(geminiConfig(port), "discovery-key-1234")
            assertEquals(2, models.size)
            assertTrue(models.any { it.id == "gemini-4-hydrogen" && it.isChatRecommended })
            assertTrue(models.any { it.id == "gemini-3.5-flash-lite" && it.isChatRecommended })
            assertTrue(seenQueries.any { "pageSize=1000" in it })
            assertTrue(seenQueries.any { "pageToken=p2" in it })
            assertTrue(seenKeys.all { it == "discovery-key-1234" })

            mode.set("non_json")
            val nonJsonErr = runCatching {
                adapter.fetchAvailableModelDetails(geminiConfig(port), "discovery-key-1234")
            }.exceptionOrNull()
            assertTrue(nonJsonErr?.message.orEmpty().contains("non-JSON", ignoreCase = true))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun multimodalPayloadAndSecretRedaction_normalizeMimeEnforceLimitAndRedactKeys() {
        assertEquals("image/jpeg", normalizeImageMimeType("image/jpg"))
        assertEquals("image/png", normalizeImageMimeType("IMAGE/PNG; charset=binary"))
        assertEquals("image/jpeg", normalizeImageMimeType("   "))

        val img = ChatAttachment(
            id = "img1",
            title = "photo.jpg",
            type = AttachmentType.IMAGE,
            mimeType = "image/jpg",
            imageBase64 = "AQID"
        )
        val payloads = collectImageBase64Payloads(listOf(img))
        assertEquals(listOf("image/jpeg" to "AQID"), payloads)

        val partsImageOnly = buildGeminiUserParts("", payloads)
        assertEquals(1, partsImageOnly.size)

        val oversized = ChatAttachment(
            id = "big",
            title = "huge.jpg",
            type = AttachmentType.IMAGE,
            mimeType = "image/jpeg",
            imageBase64 = "A".repeat(18_000_001)
        )
        val sizeErr = runCatching { collectImageBase64Payloads(listOf(oversized)) }.exceptionOrNull()
        assertTrue(sizeErr is IllegalArgumentException)
        assertTrue(sizeErr!!.message.orEmpty().contains("payload limit", ignoreCase = true))

        val rawLeak = "Failed with x-goog-api-key: AIzaSyExposedKey1234567890123 and ?key=secret_q&foo=1 and Bearer tok_xyz"
        val cleaned = sanitizeDiagnosticMessage(rawLeak, secret = null)
        assertFalse(cleaned.contains("AIzaSyExposedKey1234567890123"))
        assertFalse(cleaned.contains("secret_q"))
        assertFalse(cleaned.contains("tok_xyz"))
        assertTrue(cleaned.contains("[REDACTED]"))
    }
}
