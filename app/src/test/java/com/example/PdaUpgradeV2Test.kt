package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import com.example.core.ai.AgentToolRegistry
import com.example.core.ai.AiRouter
import com.example.core.ai.AiTaskKind
import com.example.core.ai.AnthropicClaudeAdapter
import com.example.core.ai.ImageStudioService
import com.example.core.ai.LocalInferenceGateway
import com.example.core.ai.OpenAiCompatibleAdapter
import com.example.core.ai.ProviderConnectivityResult
import com.example.core.ai.SearchOutcome
import com.example.core.ai.SearchProvider
import com.example.core.ai.ToolProposal
import com.example.core.device.DeviceIntegrationManager
import com.example.core.focus.FocusModeManager
import com.example.core.notifications.ReminderScheduler
import com.example.core.offline.LocalLlmManager
import com.example.core.offline.LocalLlmRuntimeState
import com.example.core.security.KeystoreCryptoManager
import com.example.core.security.SecurityCenterManager
import com.example.core.security.SecurityScope
import com.example.core.security.SecurityVerifyOutcome
import com.example.core.voice.HelloPdaWakeService
import com.example.data.local.PdaDatabase
import com.example.data.local.entity.AiAuthMethod
import com.example.data.local.entity.AiProviderConfigEntity
import com.example.data.local.entity.AiProviderKind
import com.example.data.local.entity.AiRequestFormat
import com.example.data.local.entity.ChatMessageEntity
import com.example.data.local.entity.ExamPlanEntity
import com.example.data.local.entity.FocusAttemptLogEntity
import com.example.data.local.entity.GeneratedImageEntity
import com.example.data.preferences.ModelRoutingConfig
import com.example.data.preferences.PrivacyMode
import com.example.data.preferences.SearchProviderType
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.AiAndMemoryRepository
import com.example.data.repository.LifeModulesRepository
import com.example.data.repository.ProductivityRepository
import com.example.ui.theme.ThemeMode
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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
import java.io.File
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PdaUpgradeV2Test {

    private lateinit var context: Context
    private lateinit var db: PdaDatabase
    private lateinit var prodRepo: ProductivityRepository
    private lateinit var lifeRepo: LifeModulesRepository
    private lateinit var aiRepo: AiAndMemoryRepository
    private lateinit var dataStoreScope: CoroutineScope
    private lateinit var prefsFile: File
    private lateinit var prefsRepo: UserPreferencesRepository
    private lateinit var keystore: KeystoreCryptoManager
    private lateinit var securityCenter: SecurityCenterManager
    private lateinit var localLlmManager: LocalLlmManager
    private lateinit var imageStudioService: ImageStudioService
    private lateinit var toolRegistry: AgentToolRegistry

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
        prodRepo = ProductivityRepository(db.productivityDao())
        lifeRepo = LifeModulesRepository(db.lifeModulesDao())
        aiRepo = AiAndMemoryRepository(db.aiAndMemoryDao())
        dataStoreScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        prefsFile = File(context.cacheDir, "v2_test_prefs_${System.nanoTime()}.preferences_pb")
        prefsRepo = UserPreferencesRepository(
            context = context,
            dataStore = PreferenceDataStoreFactory.create(scope = dataStoreScope) { prefsFile }
        )
        keystore = KeystoreCryptoManager(context)
        securityCenter = SecurityCenterManager(context, keystore)
        localLlmManager = LocalLlmManager(context, aiRepo, prefsRepo)
        imageStudioService = ImageStudioService(context, aiRepo, prefsRepo, keystore)

        val fakeSearch = object : SearchProvider {
            override suspend fun search(query: String, providerType: SearchProviderType): SearchOutcome =
                SearchOutcome.Unavailable("Disabled in unit test")
        }
        toolRegistry = AgentToolRegistry(
            productivityRepo = prodRepo,
            lifeModulesRepo = lifeRepo,
            aiMemoryRepo = aiRepo,
            searchProvider = fakeSearch,
            deviceManager = DeviceIntegrationManager(context),
            reminderScheduler = ReminderScheduler(context),
            preferencesRepo = prefsRepo,
            focusModeManager = FocusModeManager(context, prefsRepo, aiRepo),
            securityCenterManager = securityCenter,
            localLlmManager = localLlmManager
        )
    }

    @After
    fun teardown() {
        if (::localLlmManager.isInitialized) {
            localLlmManager.shutdown()
        }
        db.close()
        dataStoreScope.cancel()
        prefsFile.delete()
    }

    @Test
    fun roomMigration4To5_preservesExistingDataAndCreatesNewTables() {
        val dbFile = File(context.cacheDir, "test_pda_v4_to_v5_${System.currentTimeMillis()}.db")
        if (dbFile.exists()) dbFile.delete()

        // Seed full Room schema then downgrade to exact v4 layout so Room's full 38-table validator runs on MIGRATION_4_5
        val seedDb = Room.databaseBuilder(context, PdaDatabase::class.java, dbFile.absolutePath)
            .allowMainThreadQueries()
            .build()
        seedDb.openHelper.writableDatabase
        seedDb.close()

        val v4Db = SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READWRITE)
        try {
            v4Db.execSQL("DROP TABLE IF EXISTS `local_llm_models`")
            v4Db.execSQL("DROP TABLE IF EXISTS `generated_images`")
            v4Db.execSQL("DROP TABLE IF EXISTS `focus_attempt_logs`")
            v4Db.execSQL("DROP TABLE IF EXISTS `exam_plans`")
            v4Db.execSQL("DROP TABLE IF EXISTS `reminders`")
            v4Db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `reminders` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `title` TEXT NOT NULL,
                    `notes` TEXT NOT NULL,
                    `triggerAtMillis` INTEGER NOT NULL,
                    `recurrence` TEXT NOT NULL,
                    `status` TEXT NOT NULL,
                    `snoozedUntilMillis` INTEGER,
                    `createdAtMillis` INTEGER NOT NULL
                )
                """.trimIndent()
            )
            v4Db.execSQL("DROP TABLE IF EXISTS `ai_provider_configs`")
            v4Db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `ai_provider_configs` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `name` TEXT NOT NULL,
                    `providerType` TEXT NOT NULL,
                    `baseUrl` TEXT NOT NULL,
                    `endpointPath` TEXT NOT NULL,
                    `authMethod` TEXT NOT NULL,
                    `authHeaderName` TEXT NOT NULL,
                    `modelName` TEXT NOT NULL,
                    `requestFormat` TEXT NOT NULL,
                    `requestBodyTemplate` TEXT NOT NULL,
                    `responseJsonPath` TEXT NOT NULL,
                    `customHeadersJson` TEXT NOT NULL,
                    `timeoutSeconds` INTEGER NOT NULL,
                    `temperature` REAL NOT NULL,
                    `maxTokens` INTEGER NOT NULL,
                    `dailyRequestLimit` INTEGER NOT NULL,
                    `requestsToday` INTEGER NOT NULL,
                    `lastResetEpochDay` INTEGER NOT NULL,
                    `lastTestStatus` TEXT NOT NULL,
                    `lastTestMessage` TEXT NOT NULL,
                    `lastTestedAtMillis` INTEGER,
                    `enabled` INTEGER NOT NULL,
                    `isDefault` INTEGER NOT NULL,
                    `apiKeySlot` TEXT NOT NULL,
                    `createdAtMillis` INTEGER NOT NULL
                )
                """.trimIndent()
            )
            v4Db.execSQL(
                """
                INSERT INTO `ai_provider_configs` (
                    `name`, `providerType`, `baseUrl`, `endpointPath`, `authMethod`,
                    `authHeaderName`, `modelName`, `requestFormat`, `requestBodyTemplate`,
                    `responseJsonPath`, `customHeadersJson`, `timeoutSeconds`, `temperature`,
                    `maxTokens`, `dailyRequestLimit`, `requestsToday`, `lastResetEpochDay`,
                    `lastTestStatus`, `lastTestMessage`, `lastTestedAtMillis`, `enabled`,
                    `isDefault`, `apiKeySlot`, `createdAtMillis`
                ) VALUES (
                    'OpenAI Primary', 'OPENAI_COMPATIBLE', 'https://api.openai.com/v1', '',
                    'BEARER_TOKEN', 'Authorization', 'gpt-4o-mini', 'OPENAI_CHAT', '', '', '{}',
                    30, 0.7, 4096, 100, 3, 20000, 'OK', 'Ready', 1700000000000, 1, 1,
                    'ai_provider_secret_1', 1700000000000
                )
                """.trimIndent()
            )
            v4Db.version = 4
        } finally {
            v4Db.close()
        }

        val migrated = Room.databaseBuilder(context, PdaDatabase::class.java, dbFile.absolutePath)
            .addMigrations(PdaDatabase.MIGRATION_4_5, PdaDatabase.MIGRATION_5_6, PdaDatabase.MIGRATION_6_7)
            .allowMainThreadQueries()
            .build()
        try {
            val supportDb = migrated.openHelper.writableDatabase
            val cursor = supportDb.query(
                "SELECT name, modelName, priorityOrder, errorCount, lastLatencyMs FROM ai_provider_configs"
            )
            assertTrue(cursor.moveToFirst())
            assertEquals("OpenAI Primary", cursor.getString(0))
            assertEquals("gpt-4o-mini", cursor.getString(1))
            assertEquals(100, cursor.getInt(2))
            assertEquals(0, cursor.getInt(3))
            assertEquals(0L, cursor.getLong(4))
            cursor.close()

            val expectedNewTables = listOf(
                "local_llm_models",
                "generated_images",
                "focus_attempt_logs",
                "exam_plans"
            )
            expectedNewTables.forEach { table ->
                val c = supportDb.query("SELECT name FROM sqlite_master WHERE type='table' AND name='$table'")
                assertTrue("Expected table $table after migration", c.moveToFirst())
                c.close()
            }
        } finally {
            migrated.close()
            dbFile.delete()
        }
    }

    @Test
    fun anthropicClaudeAndDeepSeekAdapters_sendNativeHeadersAndParseStreamingAndJson() = runTest {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        var capturedClaudeApiKey = ""
        var capturedClaudeVersion = ""
        var capturedClaudeBody = ""
        var capturedDeepSeekAuth = ""
        var capturedDeepSeekBody = ""

        try {
            server.createContext("/v1/messages") { ex ->
                capturedClaudeApiKey = ex.requestHeaders.getFirst("x-api-key").orEmpty()
                capturedClaudeVersion = ex.requestHeaders.getFirst("anthropic-version").orEmpty()
                capturedClaudeBody = ex.requestBody.bufferedReader().readText()
                val sse = buildString {
                    append("event: content_block_delta\n")
                    append("data: {\"type\":\"content_block_delta\",\"delta\":{\"type\":\"text_delta\",\"text\":\"Claude \"}}\n\n")
                    append("event: content_block_delta\n")
                    append("data: {\"type\":\"content_block_delta\",\"delta\":{\"type\":\"text_delta\",\"text\":\"native OK\"}}\n\n")
                    append("event: message_stop\n")
                    append("data: {\"type\":\"message_stop\"}\n\n")
                }.toByteArray()
                ex.responseHeaders.add("Content-Type", "text/event-stream; charset=utf-8")
                ex.sendResponseHeaders(200, sse.size.toLong())
                ex.responseBody.use { it.write(sse) }
            }
            server.createContext("/v1/chat/completions") { ex ->
                capturedDeepSeekAuth = ex.requestHeaders.getFirst("Authorization").orEmpty()
                capturedDeepSeekBody = ex.requestBody.bufferedReader().readText()
                val jsonResp = """{"choices":[{"message":{"content":"DeepSeek reasoning OK"}}]}""".toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, jsonResp.size.toLong())
                ex.responseBody.use { it.write(jsonResp) }
            }
            server.start()

            val claudeConfig = AiProviderConfigEntity(
                name = "Anthropic Claude",
                providerType = AiProviderKind.ANTHROPIC_CLAUDE.name,
                baseUrl = "http://127.0.0.1:$port",
                authMethod = AiAuthMethod.API_KEY_HEADER.name,
                authHeaderName = "x-api-key",
                modelName = "claude-sonnet-4-20250514",
                requestFormat = AiRequestFormat.ANTHROPIC_MESSAGES.name
            )
            val history = listOf(
                ChatMessageEntity(conversationId = 1L, role = "USER", content = "Hi"),
                ChatMessageEntity(conversationId = 1L, role = "USER", content = "Double user msg")
            )
            val partials = mutableListOf<String>()
            val claudeReply = AnthropicClaudeAdapter().streamChat(
                config = claudeConfig,
                apiKey = "sk-ant-test-key",
                history = history,
                userMessage = "Verify spec",
                systemInstructionText = "Top-level system prompt",
                onPartialText = { partials.add(it) }
            )
            assertEquals("Claude native OK", claudeReply)
            assertEquals("sk-ant-test-key", capturedClaudeApiKey)
            assertEquals("2023-06-01", capturedClaudeVersion)
            assertTrue(capturedClaudeBody.contains("\"system\":\"Top-level system prompt\""))
            assertTrue(capturedClaudeBody.contains("\"stream\":true"))
            assertTrue(partials.isNotEmpty())

            val deepSeekConfig = AiProviderConfigEntity(
                name = "DeepSeek",
                providerType = AiProviderKind.DEEPSEEK.name,
                baseUrl = "http://127.0.0.1:$port/v1",
                authMethod = AiAuthMethod.BEARER_TOKEN.name,
                authHeaderName = "Authorization",
                modelName = "deepseek-reasoner",
                requestFormat = AiRequestFormat.OPENAI_CHAT.name
            )
            val deepSeekReply = OpenAiCompatibleAdapter().streamChat(
                config = deepSeekConfig,
                apiKey = "ds-key-123",
                history = emptyList(),
                userMessage = "Analyze",
                systemInstructionText = "Be concise",
                onPartialText = {}
            )
            assertEquals("DeepSeek reasoning OK", deepSeekReply)
            assertEquals("Bearer ds-key-123", capturedDeepSeekAuth)
            assertTrue(capturedDeepSeekBody.contains("\"model\":\"deepseek-reasoner\""))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun aiRouter_executesOrderedFallbackChainTracksTelemetryAndFallsBackToLocalLast() = runTest {
        prefsRepo.updatePrivacyMode(PrivacyMode.CONTROLLED_CLOUD)
        prefsRepo.updateOfflineModeEnabled(false)
        prefsRepo.updateMasterExternalLockdown(false)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        val callOrder = mutableListOf<String>()
        try {
            server.createContext("/primary/chat/completions") { ex ->
                callOrder.add("primary")
                val err = """{"error":{"message":"Primary outage"}}""".toByteArray()
                ex.sendResponseHeaders(500, err.size.toLong())
                ex.responseBody.use { it.write(err) }
            }
            server.createContext("/fallback1/chat/completions") { ex ->
                callOrder.add("fallback1")
                val err = """{"error":{"message":"Fallback 1 overloaded"}}""".toByteArray()
                ex.sendResponseHeaders(503, err.size.toLong())
                ex.responseBody.use { it.write(err) }
            }
            server.createContext("/fallback2/messages") { ex ->
                callOrder.add("fallback2")
                val jsonResp = """{"content":[{"type":"text","text":"Recovered from fallback 2"}]}""".toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, jsonResp.size.toLong())
                ex.responseBody.use { it.write(jsonResp) }
            }
            server.start()

            val primaryId = aiRepo.saveAiProvider(
                AiProviderConfigEntity(
                    name = "OpenAI Primary",
                    providerType = AiProviderKind.OPENAI_COMPATIBLE.name,
                    baseUrl = "http://127.0.0.1:$port/primary",
                    authMethod = AiAuthMethod.NONE.name,
                    modelName = "gpt-4o-mini",
                    requestFormat = AiRequestFormat.OPENAI_CHAT.name,
                    enabled = true,
                    isDefault = true,
                    priorityOrder = 10
                )
            )
            val fb1Id = aiRepo.saveAiProvider(
                AiProviderConfigEntity(
                    name = "DeepSeek FB1",
                    providerType = AiProviderKind.DEEPSEEK.name,
                    baseUrl = "http://127.0.0.1:$port/fallback1",
                    authMethod = AiAuthMethod.NONE.name,
                    modelName = "deepseek-chat",
                    requestFormat = AiRequestFormat.OPENAI_CHAT.name,
                    enabled = true,
                    isDefault = false,
                    priorityOrder = 20
                )
            )
            val fb2Id = aiRepo.saveAiProvider(
                AiProviderConfigEntity(
                    name = "Claude FB2",
                    providerType = AiProviderKind.ANTHROPIC_CLAUDE.name,
                    baseUrl = "http://127.0.0.1:$port/fallback2",
                    endpointPath = "/messages",
                    authMethod = AiAuthMethod.NONE.name,
                    modelName = "claude-sonnet-4-20250514",
                    requestFormat = AiRequestFormat.ANTHROPIC_MESSAGES.name,
                    enabled = true,
                    isDefault = false,
                    priorityOrder = 30
                )
            )

            prefsRepo.updateModelRouting(
                ModelRoutingConfig(
                    reasoningProviderId = primaryId,
                    fallbackProviderIds = listOf(fb1Id, fb2Id)
                )
            )

            var localCalls = 0
            val fakeLocalGateway = object : LocalInferenceGateway {
                override suspend fun isReadyForFallback(): Boolean = true
                override suspend fun selectedModelLabel(): String = "Gemma-LiteRT"
                override suspend fun streamGenerate(
                    history: List<ChatMessageEntity>,
                    userMessage: String,
                    systemInstructionText: String,
                    maxTokens: Int,
                    temperature: Float,
                    modelOverride: String?,
                    onPartialText: (String) -> Unit
                ): String {
                    localCalls++
                    callOrder.add("local")
                    return "Local fallback reply"
                }

                override suspend fun testLocalInference(): ProviderConnectivityResult =
                    ProviderConnectivityResult(true, message = "OK")
            }

            prefsRepo.updateLocalAiEnabled(true)
            val router = AiRouter(aiRepo, prefsRepo, keystore, localInferenceGateway = fakeLocalGateway)

            val (reply, label) = router.streamForTask(
                taskKind = AiTaskKind.REASONING,
                history = emptyList(),
                userMessage = "Plan architecture",
                systemInstructionText = "System",
                onPartialText = {}
            )

            assertEquals("Recovered from fallback 2", reply)
            assertTrue("Expected [Fallback] marker on non-primary reply: $label", label.contains("[Fallback]"))
            assertTrue(label.contains("Claude FB2"))
            assertEquals(listOf("primary", "fallback1", "fallback2"), callOrder)
            assertEquals(0, localCalls)

            val updatedPrimary = aiRepo.getAiProviderById(primaryId)!!
            val updatedFb1 = aiRepo.getAiProviderById(fb1Id)!!
            val updatedFb2 = aiRepo.getAiProviderById(fb2Id)!!
            assertTrue(updatedPrimary.errorCount >= 1)
            assertTrue(updatedFb1.errorCount >= 1)
            assertEquals(1, updatedFb2.requestsToday)
            assertEquals(0, updatedFb2.errorCount)

            // Verify Offline Mode routes strictly to Local LLM when Local AI is ON and ready
            prefsRepo.updateOfflineModeEnabled(true)
            val (offlineReply, offlineLabel) = router.streamForTask(
                taskKind = AiTaskKind.CHAT,
                history = emptyList(),
                userMessage = "Hello offline",
                systemInstructionText = "System",
                onPartialText = {}
            )
            assertEquals("Local fallback reply", offlineReply)
            assertEquals(1, localCalls)
            assertTrue(offlineLabel.contains("Local On-Device LLM"))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun localLlmManager_enforcesLiteRtFormatChecksumSelectionAndDisableReset() = runTest {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        org.robolectric.Shadows.shadowOf(activityManager).setMemoryInfo(
            android.app.ActivityManager.MemoryInfo().apply {
                totalMem = 6L * 1024L * 1024L * 1024L
                availMem = 5L * 1024L * 1024L * 1024L
            }
        )
        val originalAbis = android.os.Build.SUPPORTED_ABIS
        org.robolectric.util.ReflectionHelpers.setStaticField(
            android.os.Build::class.java,
            "SUPPORTED_ABIS",
            arrayOf("arm64-v8a", "armeabi-v7a")
        )
        try {
            assertFalse(prefsRepo.preferencesFlow.first().localAiEnabled)
            localLlmManager.refreshStateFromDisk()
            assertEquals(LocalLlmRuntimeState.DISABLED, localLlmManager.snapshot.value.runtimeState)
            assertFalse(localLlmManager.isReadyForFallback())

            // Reject GGUF format honestly
            val ggufFile = File(context.cacheDir, "unsupported_model.gguf").apply { writeText("gguf") }
            val ggufImport = localLlmManager.importModelFromUri(Uri.fromFile(ggufFile))
            assertTrue(ggufImport.isFailure)
            assertTrue(ggufImport.exceptionOrNull()?.message?.contains("GGUF", ignoreCase = true) == true)
            ggufFile.delete()

            val ggufDl = localLlmManager.downloadModelManually(
                modelId = "gguf_bad",
                displayName = "Bad GGUF",
                url = "https://example.com/model.gguf"
            )
            assertTrue(ggufDl.isFailure)

            // Import valid .litertlm package + verify SHA-256 checksum mismatch vs match
            val litertFile = File(context.cacheDir, "gemma3_test.litertlm").apply {
                writeBytes("LITERTLM_BUNDLE_BYTES_12345".toByteArray())
            }
            val expectedSha = MessageDigest.getInstance("SHA-256")
                .digest(litertFile.readBytes())
                .joinToString("") { "%02x".format(it) }

            val badShaRes = localLlmManager.importModelFromUri(
                Uri.fromFile(litertFile),
                expectedSha256 = "0000deadbeef"
            )
            assertTrue(badShaRes.isFailure)

            val goodImport = localLlmManager.importModelFromUri(
                Uri.fromFile(litertFile),
                expectedSha256 = expectedSha
            )
            assertTrue("Verified model import failed: ${goodImport.exceptionOrNull()}", goodImport.isSuccess)
            val model = goodImport.getOrThrow()
            assertEquals("VERIFIED", model.status)
            assertEquals(expectedSha, model.sha256Actual)
            assertTrue(model.isSelected)

            // Turning Local AI ON makes fallback ready (on-demand)
            localLlmManager.setLocalAiEnabled(true)
            assertTrue(localLlmManager.isReadyForFallback())
            assertEquals(LocalLlmRuntimeState.INSTALLED_UNLOADED, localLlmManager.snapshot.value.runtimeState)

            // Turning Local AI OFF stops/unloads and clears fallback readiness
            localLlmManager.setLocalAiEnabled(false)
            assertFalse(localLlmManager.isReadyForFallback())
            assertEquals(LocalLlmRuntimeState.DISABLED, localLlmManager.snapshot.value.runtimeState)

            // Clean deletion removes DB row & disk file
            localLlmManager.deleteInstalledModel(model)
            assertTrue(aiRepo.getLocalModelsSync().isEmpty())
            assertFalse(File(model.localFilePath).exists())
            litertFile.delete()
        } finally {
            org.robolectric.util.ReflectionHelpers.setStaticField(
                android.os.Build::class.java,
                "SUPPORTED_ABIS",
                originalAbis
            )
        }
    }

    @Test
    fun securityCenterManager_enforcesPbkdf2DistinctCodesLockoutAndOneTimeRecovery() {
        val setupA = securityCenter.setOrChangeCode(SecurityScope.CODE_A, "123456")
        assertTrue(setupA.success)
        val recoveryCode = setupA.generatedRecoveryCodeOnce
        assertNotNull(recoveryCode)
        assertTrue(recoveryCode!!.startsWith("PDA-"))

        // Code B cannot match Code A
        val sameAsAResult = securityCenter.setOrChangeCode(SecurityScope.CODE_B, "123456")
        assertFalse(sameAsAResult.success)

        val setupB = securityCenter.setOrChangeCode(SecurityScope.CODE_B, "654321")
        assertTrue(setupB.success)

        // Hashes stored via PBKDF2 v1:120000:..., never plaintext codes
        val storedHashA = keystore.readSecret("pda_sec_code_a_pbkdf2").orEmpty()
        assertTrue(storedHashA.startsWith("v1:120000:"))
        assertFalse(storedHashA.contains("123456"))

        securityCenter.lockAllSessions()
        assertFalse(securityCenter.isScopeUnlockedInSession(SecurityScope.CODE_B))

        // Wrong Code B 5 times triggers lockout
        val now = 1_700_000_000_000L
        repeat(4) { idx ->
            val outcome = securityCenter.verifyCode(SecurityScope.CODE_B, "000000", nowMillis = now + idx)
            assertTrue(outcome is SecurityVerifyOutcome.InvalidCode)
        }
        val fifth = securityCenter.verifyCode(SecurityScope.CODE_B, "000000", nowMillis = now + 5)
        assertTrue(fifth is SecurityVerifyOutcome.LockedOut)

        // Offline recovery resets Code B and invalidates consumed recovery code immediately
        val recResult = securityCenter.recoverAndResetCode(
            recoveryCodeInput = recoveryCode,
            scope = SecurityScope.CODE_B,
            newCode = "998877"
        )
        assertTrue(recResult.success)
        assertNotNull(recResult.generatedRecoveryCodeOnce)
        assertFalse(recResult.generatedRecoveryCodeOnce == recoveryCode)

        val reuseOldRecovery = securityCenter.recoverAndResetCode(
            recoveryCodeInput = recoveryCode,
            scope = SecurityScope.CODE_B,
            newCode = "112233"
        )
        assertFalse(reuseOldRecovery.success)

        assertTrue(securityCenter.verifyCode(SecurityScope.CODE_B, "998877", nowMillis = now + 1000) is SecurityVerifyOutcome.Verified)
        assertTrue(SecurityCenterManager.isRestrictedSecurityKey("code_a"))
        assertTrue(SecurityCenterManager.isRestrictedSecurityKey("recovery_code"))
        assertTrue(SecurityCenterManager.containsSensitiveSecurityMaterial("dump v1:120000:abc"))
    }

    @Test
    fun conversationalSettingsVoiceWakeAndDefaultOffFlags_behaveSafely() = runTest {
        val defaults = prefsRepo.preferencesFlow.first()
        assertFalse(defaults.helloPdaBackgroundEnabled)
        assertFalse(defaults.focusBlockingFeatureEnabled)
        assertFalse(defaults.examPlannerEnabled)
        assertFalse(defaults.localAiEnabled)

        // Wake phrase parser
        assertEquals("Check my tasks", HelloPdaWakeService.extractWakeCommand("Hey PDA check my tasks".replaceFirst("check", "Check")))
        assertEquals("Remind me at 6 PM", HelloPdaWakeService.extractWakeCommand("Hello PDA, Remind me at 6 PM"))
        assertNull(HelloPdaWakeService.extractWakeCommand("Just a normal sentence"))

        // Conversational setting preview + Code B lock check + blocked security keys
        val previewTheme = toolRegistry.previewSettingChange("theme", "dark")
        assertTrue(previewTheme.success)
        assertTrue(previewTheme.message.contains("Proposed: Dark"))

        val blockedCodeQuery = toolRegistry.previewSettingChange("code_a", "9999")
        assertFalse(blockedCodeQuery.success)

        securityCenter.setOrChangeCode(SecurityScope.CODE_B, "777888")
        securityCenter.lockAllSessions()

        val sensitiveLocked = toolRegistry.executeProposal(
            ToolProposal(
                tool = "update_setting",
                summary = "Enable offline mode",
                params = mapOf("setting" to "offline_mode", "value" to "true")
            ),
            searchProviderType = SearchProviderType.WIKIPEDIA_OPEN
        )
        assertFalse(sensitiveLocked.success)
        assertTrue(sensitiveLocked.message.contains("Code B", ignoreCase = true))

        val ordinarySetting = toolRegistry.executeProposal(
            ToolProposal(
                tool = "update_setting",
                summary = "Switch theme to dark",
                params = mapOf("setting" to "theme", "value" to "dark")
            ),
            searchProviderType = SearchProviderType.WIKIPEDIA_OPEN
        )
        assertTrue(ordinarySetting.success)
        assertTrue(ordinarySetting.verified)
        assertEquals(ThemeMode.DARK, prefsRepo.preferencesFlow.first().themeMode)

        // Unlock Code B allows sensitive setting mutation
        assertTrue(securityCenter.verifyCode(SecurityScope.CODE_B, "777888") is SecurityVerifyOutcome.Verified)
        val sensitiveUnlocked = toolRegistry.executeProposal(
            ToolProposal(
                tool = "update_setting",
                summary = "Enable offline mode",
                params = mapOf("setting" to "offline_mode", "value" to "true")
            ),
            searchProviderType = SearchProviderType.WIKIPEDIA_OPEN
        )
        assertTrue(sensitiveUnlocked.success)
        assertTrue(prefsRepo.preferencesFlow.first().offlineModeEnabled)
    }

    @Test
    fun isolatedImageStudioFocusMonitoringAndExamPersistence_workCorrectly() = runTest {
        // Image Studio isolation from chat secrets
        keystore.saveSecret("ai_provider_secret_99", "chat-key-should-not-be-used")
        assertFalse(imageStudioService.hasIsolatedApiKey())
        assertTrue(imageStudioService.saveIsolatedApiKey("img-only-key-abc"))
        assertTrue(imageStudioService.hasIsolatedApiKey())

        val fakeImageFile = File(context.filesDir, "generated_images/test_sample.png").apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(1, 2, 3, 4))
        }
        val fakeEntity = GeneratedImageEntity(
            prompt = "Test desk",
            providerKind = "OPENAI_IMAGES",
            modelName = "gpt-image-1",
            localFilePath = fakeImageFile.absolutePath
        )
        // Vision upload blocked without explicit consent
        val noConsentRes = imageStudioService.analyzeImageWithConsent(fakeEntity, userConsentedUpload = false)
        assertTrue(noConsentRes.isFailure)
        fakeImageFile.delete()

        // Focus package parsing and distraction filtering
        val blocked = FocusModeManager.parseBlockedPackages("com.instagram.android, com.google.android.youtube; badtoken")
        assertEquals(setOf("com.instagram.android", "com.google.android.youtube"), blocked)
        assertTrue(FocusModeManager.shouldTriggerDistractionAlert("com.instagram.android", blocked, "com.nextr.pda"))
        assertFalse(FocusModeManager.shouldTriggerDistractionAlert("com.nextr.pda", blocked, "com.nextr.pda"))
        assertFalse(FocusModeManager.shouldTriggerDistractionAlert("com.android.settings", blocked, "com.nextr.pda"))

        // Room persistence for focus attempt logs & exam plans
        aiRepo.recordFocusAttempt(
            FocusAttemptLogEntity(
                sessionTitle = "Deep Study",
                packageName = "com.instagram.android",
                appLabel = "Instagram",
                actionTaken = "PROMPT_ALERT"
            )
        )
        assertEquals(1, aiRepo.getFocusAttemptLogsSync().size)

        val examId = aiRepo.saveExamPlan(
            ExamPlanEntity(
                title = "Operating Systems Midterm",
                examEpochDay = LocalDate.now().plusDays(10).toEpochDay(),
                totalChapters = 8,
                preparedChapters = 3,
                dailyStudyMinutes = 120
            )
        )
        val savedExam = aiRepo.getExamPlanById(examId)
        assertNotNull(savedExam)
        assertEquals(8, savedExam!!.totalChapters)
        assertEquals(3, savedExam.preparedChapters)
    }
    @Test
    fun routerDoesNotSilentlyFallbackToUnselectedCloudProviders() = runTest {
        aiRepo.saveAiProvider(
            AiProviderConfigEntity(
                name = "Unselected OpenAI",
                providerType = AiProviderKind.OPENAI_COMPATIBLE.name,
                baseUrl = "https://api.openai.com/v1",
                endpointPath = "/chat/completions",
                authMethod = AiAuthMethod.BEARER_TOKEN.name,
                modelName = "gpt-4o-mini",
                requestFormat = AiRequestFormat.OPENAI_CHAT.name,
                enabled = true,
                isDefault = false
            )
        )
        prefsRepo.updateLocalAiEnabled(false)

        val router = AiRouter(aiRepo, prefsRepo, keystore)
        val chain = router.resolveProviderChain(AiTaskKind.REASONING)

        assertTrue("An enabled but unselected provider must not be called automatically", chain.isEmpty())
    }
}
