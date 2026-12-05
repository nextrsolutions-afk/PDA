package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.AgentToolRegistry
import com.example.core.ai.AiRouter
import com.example.core.ai.AnthropicClaudeAdapter
import com.example.core.ai.GeminiRestAdapter
import com.example.core.ai.ImageStudioService
import com.example.core.ai.ModelCapability
import com.example.core.ai.OpenAiCompatibleAdapter
import com.example.core.ai.SearchOutcome
import com.example.core.ai.SearchProvider
import com.example.core.ai.ToolProposal
import com.example.core.automation.AutomationEngine
import com.example.core.device.DeviceIntegrationManager
import com.example.core.device.PdaScreenCaptureService
import com.example.core.notifications.ReminderScheduler
import com.example.core.offline.LocalLlmManager
import com.example.core.security.KeystoreCryptoManager
import com.example.core.security.SecurityCenterManager
import com.example.core.security.SecurityScope
import com.example.core.security.SecurityVerifyOutcome
import com.example.data.local.PdaDatabase
import com.example.data.local.entity.AiAuthMethod
import com.example.data.local.entity.AiProviderConfigEntity
import com.example.data.local.entity.AiProviderKind
import com.example.data.local.entity.AutomationActionType
import com.example.data.local.entity.AutomationConditionType
import com.example.data.local.entity.AutomationRuleEntity
import com.example.data.local.entity.AutomationTriggerType
import com.example.data.local.entity.DynamicPageEntity
import com.example.data.local.entity.DynamicPageRecordEntity
import com.example.data.local.entity.GoalEntity
import com.example.data.local.entity.GoalMilestoneEntity
import com.example.data.local.entity.IntegrationKind
import com.example.data.local.entity.MemoryCategory
import com.example.data.local.entity.MemoryEntity
import com.example.data.local.entity.ProjectEntity
import com.example.data.local.entity.ProjectMilestoneEntity
import com.example.data.local.entity.RecurrenceType
import com.example.data.local.entity.SubtaskEntity
import com.example.data.local.entity.TaskEntity
import com.example.data.preferences.PrivacyMode
import com.example.data.preferences.SearchProviderType
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.AiAndMemoryRepository
import com.example.data.repository.BackupRepository
import com.example.data.repository.LifeModulesRepository
import com.example.data.repository.ProductivityRepository
import com.example.ui.settings.KnowledgeAndSettingsViewModel
import com.example.ui.settings.KnowledgeSettingsUiState
import com.example.ui.settings.PrivacyAndApiUiState
import com.example.ui.settings.PrivacyAndApiViewModel
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import android.provider.OpenableColumns
import com.example.core.ai.AttachmentType
import com.example.core.knowledge.KnowledgeDocumentExtractor
import com.example.core.offline.OfflineCommandProcessor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PdaUpgradeHardeningTest {

    private lateinit var context: Context
    private lateinit var db: PdaDatabase
    private lateinit var prodRepo: ProductivityRepository
    private lateinit var lifeRepo: LifeModulesRepository
    private lateinit var aiRepo: AiAndMemoryRepository
    private lateinit var prefsRepo: UserPreferencesRepository
    private lateinit var keystore: KeystoreCryptoManager

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, PdaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        prodRepo = ProductivityRepository(db.productivityDao())
        lifeRepo = LifeModulesRepository(db.lifeModulesDao())
        aiRepo = AiAndMemoryRepository(db.aiAndMemoryDao())
        prefsRepo = UserPreferencesRepository(context)
        keystore = KeystoreCryptoManager(context)
        listOf(
            "pda_sec_code_a_pbkdf2",
            "pda_sec_code_b_pbkdf2",
            "pda_sec_recovery_pbkdf2",
            "pda_sec_biometric_enabled",
            "pda_sec_code_a_fails",
            "pda_sec_code_b_fails",
            "pda_sec_recovery_fails",
            "pda_sec_code_a_lock_until",
            "pda_sec_code_b_lock_until",
            "pda_sec_recovery_lock_until",
            "pda_sec_ordinary_auth_until",
            "pda_sec_audit_log_json"
        ).forEach { keystore.clearSecret(it) }
    }

    @After
    fun teardown() {
        db.close()
    }

    @Test
    fun modelDiscovery_paginatesAndClassifiesCapabilitiesAcrossProviders() = runTest {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        try {
            server.createContext("/v1beta/models") { ex ->
                val query = ex.requestURI.query.orEmpty()
                val resp = if ("pageToken=page2" in query) {
                    """
                    {
                      "models": [
                        {"name": "models/gemini-2.5-flash", "displayName": "Gemini 2.5 Flash", "supportedGenerationMethods": ["generateContent"]},
                        {"name": "models/text-embedding-004", "displayName": "Text Embedding 004", "supportedGenerationMethods": ["embedContent"]},
                        {"name": "models/imagen-3.0-generate-002", "displayName": "Imagen 3", "supportedGenerationMethods": ["predict"]},
                        {"name": "models/gemini-2.0-flash-lite", "displayName": "Gemini 2.0 Flash Lite", "supportedGenerationMethods": ["generateContent"]}
                      ]
                    }
                    """.trimIndent()
                } else {
                    val items = (1..10).joinToString(",") { idx ->
                        """{"name":"models/gemini-custom-$idx","displayName":"Gemini Custom $idx","supportedGenerationMethods":["generateContent"]}"""
                    }
                    """{"models":[$items],"nextPageToken":"page2"}"""
                }
                val bytes = resp.toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            }

            server.createContext("/anthropic/v1/models") { ex ->
                val query = ex.requestURI.query.orEmpty()
                val resp = if ("after_id=claude-p1" in query) {
                    """
                    {
                      "data": [
                        {"id": "claude-3-5-haiku-20241022", "display_name": "Claude 3.5 Haiku"}
                      ],
                      "has_more": false
                    }
                    """.trimIndent()
                } else {
                    """
                    {
                      "data": [
                        {"id": "claude-sonnet-4-20250514", "display_name": "Claude Sonnet 4"},
                        {"id": "claude-p1", "display_name": "Claude Page Marker"}
                      ],
                      "has_more": true,
                      "last_id": "claude-p1"
                    }
                    """.trimIndent()
                }
                val bytes = resp.toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            }

            server.createContext("/openai/v1/models") { ex ->
                val resp = """
                {
                  "data": [
                    {"id": "gpt-4o"},
                    {"id": "o3-mini"},
                    {"id": "dall-e-3"},
                    {"id": "text-embedding-3-large"},
                    {"id": "tts-1"}
                  ]
                }
                """.trimIndent()
                val bytes = resp.toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            }
            server.start()

            val geminiCfg = AiProviderConfigEntity(
                name = "Gemini REST",
                providerType = AiProviderKind.GEMINI_REST.name,
                baseUrl = "http://127.0.0.1:$port/v1beta",
                authMethod = AiAuthMethod.NONE.name
            )
            val geminiDetails = GeminiRestAdapter().fetchAvailableModelDetails(geminiCfg, null)
            assertEquals(14, geminiDetails.size)
            assertTrue(geminiDetails.any { it.id == "gemini-2.5-flash" && it.isChatRecommended })
            val embedModel = geminiDetails.first { it.id == "text-embedding-004" }
            assertFalse(embedModel.isChatRecommended)
            assertTrue(ModelCapability.EMBEDDING in embedModel.capabilities)
            val imagenModel = geminiDetails.first { it.id == "imagen-3.0-generate-002" }
            assertFalse(imagenModel.isChatRecommended)
            assertTrue(ModelCapability.IMAGE_GENERATION in imagenModel.capabilities)

            val claudeCfg = AiProviderConfigEntity(
                name = "Claude",
                providerType = AiProviderKind.ANTHROPIC_CLAUDE.name,
                baseUrl = "http://127.0.0.1:$port/anthropic",
                authMethod = AiAuthMethod.NONE.name
            )
            val claudeDetails = AnthropicClaudeAdapter().fetchAvailableModelDetails(claudeCfg, null)
            assertEquals(3, claudeDetails.size)
            assertTrue(claudeDetails.any { it.id == "claude-sonnet-4-20250514" && ModelCapability.REASONING in it.capabilities })
            assertTrue(claudeDetails.any { it.id == "claude-3-5-haiku-20241022" })

            val openAiCfg = AiProviderConfigEntity(
                name = "OpenAI",
                providerType = AiProviderKind.OPENAI_COMPATIBLE.name,
                baseUrl = "http://127.0.0.1:$port/openai/v1",
                authMethod = AiAuthMethod.NONE.name
            )
            val openAiDetails = OpenAiCompatibleAdapter().fetchAvailableModelDetails(openAiCfg, null)
            assertEquals(5, openAiDetails.size)
            assertTrue(openAiDetails.first { it.id == "gpt-4o" }.isChatRecommended)
            assertTrue(ModelCapability.REASONING in openAiDetails.first { it.id == "o3-mini" }.capabilities)
            assertFalse(openAiDetails.first { it.id == "dall-e-3" }.isChatRecommended)
            assertFalse(openAiDetails.first { it.id == "text-embedding-3-large" }.isChatRecommended)
            assertFalse(openAiDetails.first { it.id == "tts-1" }.isChatRecommended)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun ownerSecurity_isFailClosed_expiresSession_locksOnBackground_andBlocksBypasses() = runTest {
        val sec = SecurityCenterManager(context, keystore)
        assertFalse(sec.isScopeConfigured(SecurityScope.CODE_B))
        assertFalse(sec.isScopeUnlockedInSession(SecurityScope.CODE_B))
        val unconfiguredVerify = sec.verifyCode(SecurityScope.CODE_B, "any123")
        assertTrue(unconfiguredVerify is SecurityVerifyOutcome.Error)
        assertFalse(sec.isScopeUnlockedInSession(SecurityScope.CODE_B))

        val setupA = sec.setOrChangeCode(SecurityScope.CODE_A, "alpha99")
        assertTrue(setupA.success)
        assertFalse(setupA.generatedRecoveryCodeOnce.isNullOrBlank())

        val sameCodeRejected = sec.setOrChangeCode(SecurityScope.CODE_B, "alpha99")
        assertFalse(sameCodeRejected.success)

        val setupB = sec.setOrChangeCode(SecurityScope.CODE_B, "bravo88")
        assertTrue(setupB.success)

        sec.lockAllSessions()
        assertFalse(sec.isScopeUnlockedInSession(SecurityScope.CODE_B))

        val t0 = 1_750_000_000_000L
        val verified = sec.verifyCode(SecurityScope.CODE_B, "bravo88", nowMillis = t0)
        assertTrue(verified is SecurityVerifyOutcome.Verified)
        assertTrue(sec.isScopeUnlockedInSession(SecurityScope.CODE_B, nowMillis = t0 + 1_000L))
        // Session TTL expiry
        assertFalse(
            sec.isScopeUnlockedInSession(
                SecurityScope.CODE_B,
                nowMillis = t0 + SecurityCenterManager.DEFAULT_SESSION_TTL_MS + 1_000L
            )
        )

        // Background lock closes active session when no BiometricPrompt is open
        assertTrue(sec.verifyCode(SecurityScope.CODE_B, "bravo88", nowMillis = t0) is SecurityVerifyOutcome.Verified)
        sec.onAppBackgrounded(nowMillis = t0 + 2_000L)
        assertFalse(sec.isScopeUnlockedInSession(SecurityScope.CODE_B, nowMillis = t0 + 2_001L))

        // Audit log never contains raw secrets or hashes
        val events = sec.snapshot.value.auditEvents
        assertTrue(events.isNotEmpty())
        events.forEach { entry ->
            assertFalse(entry.detail.contains("alpha99"))
            assertFalse(entry.detail.contains("bravo88"))
            assertFalse(SecurityCenterManager.containsSensitiveSecurityMaterial(entry.detail))
        }

        // Agent tools block security/provider mutations when Code B is locked
        val registry = AgentToolRegistry(
            productivityRepo = prodRepo,
            lifeModulesRepo = lifeRepo,
            aiMemoryRepo = aiRepo,
            searchProvider = object : SearchProvider {
                override suspend fun search(query: String, providerType: SearchProviderType): SearchOutcome =
                    SearchOutcome.Unavailable("Disabled")
            },
            deviceManager = DeviceIntegrationManager(context),
            reminderScheduler = ReminderScheduler(context),
            preferencesRepo = prefsRepo,
            securityCenterManager = sec
        )
        val blockedOffline = registry.executeProposal(
            ToolProposal(tool = "set_offline_mode", summary = "Toggle offline", params = mapOf("enabled" to "true")),
            SearchProviderType.WIKIPEDIA_OPEN
        )
        assertFalse(blockedOffline.success)
        assertTrue(blockedOffline.message.contains("Security Center", ignoreCase = true))

        val blockedProviderPrompt = registry.executeProposal(
            ToolProposal(tool = "configure_provider_prompt", summary = "Open API settings", params = emptyMap()),
            SearchProviderType.WIKIPEDIA_OPEN
        )
        assertFalse(blockedProviderPrompt.success)
    }

    @Test
    fun schedulingAndCaptureBuffer_clampMonthsSkipDisabledRulesAndStripRowStride() = runTest {
        val zone = ZoneId.systemDefault()
        val jan31 = LocalDateTime.of(2026, 1, 31, 9, 15).atZone(zone).toInstant().toEpochMilli()
        val nextRemMillis = ReminderScheduler.computeNextRecurrenceMillis(jan31, RecurrenceType.MONTHLY)!!
        val nextRemDate = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(nextRemMillis), zone).toLocalDate()
        assertEquals(2, nextRemDate.monthValue)
        assertEquals(28, nextRemDate.dayOfMonth)

        val febRule = AutomationRuleEntity(
            id = 5L,
            name = "Month End",
            triggerType = AutomationTriggerType.MONTHLY.name,
            hourOfDay = 8,
            minuteOfDay = 0,
            dayOfMonth = 31,
            conditionType = AutomationConditionType.ALWAYS.name,
            actionType = AutomationActionType.CREATE_NOTE.name,
            isEnabled = false
        )
        val febNow = LocalDateTime.of(2026, 2, 10, 7, 0).atZone(zone).toInstant().toEpochMilli()
        val nextRuleMillis = AutomationEngine.computeNextTriggerMillis(febRule, febNow)
        val nextRuleDate = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(nextRuleMillis), zone).toLocalDate()
        assertEquals(2, nextRuleDate.monthValue)
        assertEquals(28, nextRuleDate.dayOfMonth)

        val engine = AutomationEngine(
            context = context,
            productivityRepo = prodRepo,
            lifeModulesRepo = lifeRepo,
            aiMemoryRepo = aiRepo,
            preferencesRepo = prefsRepo,
            reminderScheduler = ReminderScheduler(context),
            aiProvider = object : com.example.core.ai.AiProvider {
                override val providerName: String = "TestStub"
                override suspend fun streamConversation(
                    history: List<com.example.data.local.entity.ChatMessageEntity>,
                    userMessage: String,
                    systemInstructionText: String,
                    onPartialText: (String) -> Unit
                ): String = ""
                override suspend fun generateWeeklyPlan(
                    userPrompt: String,
                    systemContext: String
                ): com.example.core.ai.StructuredPlanSuggestion =
                    com.example.core.ai.StructuredPlanSuggestion("", emptyList())
            }
        )
        val skipped = engine.executeRule(febRule)
        assertEquals("SKIPPED", skipped.status)
        assertTrue(db.productivityDao().getAllNotesSync().isEmpty())

        // RGBA_8888 stride trimming: width=2, height=2, pixelStride=4, rowStride=12 (4 padding bytes per row)
        val rgba = ByteArray(2 * 12)
        // Row 0: (10,20,30,255), (40,50,60,255) + 4 junk padding bytes
        rgba[0] = 10; rgba[1] = 20; rgba[2] = 30; rgba[3] = 0xFF.toByte()
        rgba[4] = 40; rgba[5] = 50; rgba[6] = 60; rgba[7] = 0xFF.toByte()
        rgba[8] = 0x7F; rgba[9] = 0x7F; rgba[10] = 0x7F; rgba[11] = 0x7F
        // Row 1: (70,80,90,255), (100,110,120,255)
        rgba[12] = 70; rgba[13] = 80; rgba[14] = 90; rgba[15] = 0xFF.toByte()
        rgba[16] = 100; rgba[17] = 110; rgba[18] = 120; rgba[19] = 0xFF.toByte()
        val argb = PdaScreenCaptureService.computeRowTrimmedArgbPixels(
            rgbaBytes = rgba,
            width = 2,
            height = 2,
            pixelStride = 4,
            rowStride = 12
        )
        assertEquals(4, argb.size)
        assertEquals((0xFF shl 24) or (10 shl 16) or (20 shl 8) or 30, argb[0])
        assertEquals((0xFF shl 24) or (70 shl 16) or (80 shl 8) or 90, argb[2])
        val bmp = PdaScreenCaptureService.copyRgbaPlaneBufferToBitmap(
            buffer = ByteBuffer.wrap(rgba),
            width = 2,
            height = 2,
            pixelStride = 4,
            rowStride = 12
        )
        assertEquals(2, bmp.width)
        assertEquals(2, bmp.height)
        bmp.recycle()
    }

    @Test
    fun localLlmDownload_supportsHttpRangeResumeAndHonestHashStatus() = runTest {
        val fullPayload = ("LITERTLM-HEADER-" + "ABCD".repeat(400)).toByteArray()
        val expectedSha = MessageDigest.getInstance("SHA-256").digest(fullPayload)
            .joinToString("") { "%02x".format(it) }
        var seenRangeHeader = ""

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        try {
            server.createContext("/models/resume_test.litertlm") { ex ->
                seenRangeHeader = ex.requestHeaders.getFirst("Range").orEmpty()
                if (seenRangeHeader.startsWith("bytes=")) {
                    val start = seenRangeHeader.removePrefix("bytes=").substringBefore('-').toInt()
                    val slice = fullPayload.copyOfRange(start, fullPayload.size)
                    ex.responseHeaders.add("Content-Range", "bytes $start-${fullPayload.size - 1}/${fullPayload.size}")
                    ex.sendResponseHeaders(206, slice.size.toLong())
                    ex.responseBody.use { it.write(slice) }
                } else {
                    ex.sendResponseHeaders(200, fullPayload.size.toLong())
                    ex.responseBody.use { it.write(fullPayload) }
                }
            }
            server.createContext("/models/unpinned_test.litertlm") { ex ->
                ex.sendResponseHeaders(200, fullPayload.size.toLong())
                ex.responseBody.use { it.write(fullPayload) }
            }
            server.createContext("/models/bad_sha_test.litertlm") { ex ->
                ex.sendResponseHeaders(200, fullPayload.size.toLong())
                ex.responseBody.use { it.write(fullPayload) }
            }
            server.start()

            val modelsDir = File(context.filesDir, "local_llm_models").apply { mkdirs() }
            File(modelsDir, "resume_test.litertlm").delete()
            File(modelsDir, "resume_test.litertlm.part").writeBytes(fullPayload.copyOfRange(0, 128))
            File(modelsDir, "unpinned_test.litertlm").delete()
            File(modelsDir, "unpinned_test.litertlm.part").delete()
            File(modelsDir, "bad_sha_test.litertlm").delete()
            File(modelsDir, "bad_sha_test.litertlm.part").delete()

            val mgr = LocalLlmManager(
                context = context,
                aiMemoryRepo = aiRepo,
                preferencesRepo = prefsRepo,
                customHttpClient = OkHttpClient.Builder().readTimeout(10, TimeUnit.SECONDS).build()
            )
            assertEquals(128L, mgr.partialDownloadedBytes("resume_test", "http://127.0.0.1:$port/models/resume_test.litertlm"))

            val verifiedRes = mgr.downloadModelManually(
                modelId = "resume_test",
                displayName = "Resume Test Model",
                url = "http://127.0.0.1:$port/models/resume_test.litertlm",
                expectedSha256 = expectedSha
            ).getOrThrow()
            assertEquals("bytes=128-", seenRangeHeader)
            assertEquals("VERIFIED", verifiedRes.status)
            assertEquals(expectedSha, verifiedRes.sha256Actual)
            assertEquals(fullPayload.size.toLong(), verifiedRes.sizeBytes)

            val localHashOnly = mgr.downloadModelManually(
                modelId = "unpinned_test",
                displayName = "Unpinned Model",
                url = "http://127.0.0.1:$port/models/unpinned_test.litertlm",
                expectedSha256 = ""
            ).getOrThrow()
            assertEquals("LOCAL_HASH_ONLY", localHashOnly.status)

            val mismatch = mgr.downloadModelManually(
                modelId = "bad_sha_test",
                displayName = "Bad SHA Model",
                url = "http://127.0.0.1:$port/models/bad_sha_test.litertlm",
                expectedSha256 = "0".repeat(64)
            )
            assertTrue(mismatch.isFailure)
            assertTrue(mismatch.exceptionOrNull() is SecurityException)
            mgr.shutdown()
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun backupRestore_validatesJsonDeduplicatesAndRemapsChildForeignKeys() = runTest {
        val repo = BackupRepository(db)
        assertTrue(repo.restoreFromJson("{broken json").isFailure)
        assertTrue(repo.restoreFromJson("""{"schemaVersion":0,"exportedAtMillis":1}""").isFailure)

        val projId = lifeRepo.saveProject(ProjectEntity(title = "Launch App", createdAtMillis = 1001L))
        lifeRepo.addProjectMilestone(projId, "Alpha Build")
        val taskId = prodRepo.saveTask(TaskEntity(title = "Write Tests", projectId = projId, createdAtMillis = 1002L))
        prodRepo.addSubtask(taskId, "Add backup test")
        val goalId = prodRepo.saveGoal(GoalEntity(title = "Fitness Goal", createdAtMillis = 1003L))
        prodRepo.addGoalMilestone(goalId, "5km run")
        val pageId = aiRepo.saveDynamicPage(DynamicPageEntity(slug = "habits_grid", title = "Habits Grid", schemaJson = "{}"))
        aiRepo.saveDynamicPageRecord(DynamicPageRecordEntity(pageId = pageId, dataJson = """{"name":"Hydrate"}"""))

        val exportedJson = repo.exportBackupJson()

        // Wipe and add an unrelated existing record with a low ID to force FK remapping on restore
        db.clearAllTables()
        val unrelatedTaskId = prodRepo.saveTask(TaskEntity(title = "Existing Unrelated Task", createdAtMillis = 9999L))
        val preExistingPageId = aiRepo.saveDynamicPage(DynamicPageEntity(slug = "habits_grid", title = "Existing Grid", schemaJson = "{}"))

        val restoredCount = repo.restoreFromJson(exportedJson).getOrThrow()
        assertTrue(restoredCount > 0)

        val allTasks = db.productivityDao().getAllTasksSync()
        assertTrue(allTasks.any { it.id == unrelatedTaskId && it.title == "Existing Unrelated Task" })
        val restoredTask = allTasks.first { it.title == "Write Tests" }
        assertNotEquals(unrelatedTaskId, restoredTask.id)
        val subtasks = db.productivityDao().getAllSubtasksSync()
        assertTrue(subtasks.any { it.taskId == restoredTask.id && it.title == "Add backup test" })

        val milestones = db.lifeModulesDao().getAllProjectMilestonesSync()
        val restoredProj = db.lifeModulesDao().getAllProjectsSync().first { it.title == "Launch App" }
        assertTrue(milestones.any { it.projectId == restoredProj.id && it.title == "Alpha Build" })

        val goalMilestones = db.productivityDao().getAllGoalMilestonesSync()
        val restoredGoal = db.productivityDao().getAllGoalsSync().first { it.title == "Fitness Goal" }
        assertTrue(goalMilestones.any { it.goalId == restoredGoal.id && it.title == "5km run" })

        val pageRecords = db.aiAndMemoryDao().getAllDynamicPageRecordsSync()
        assertTrue(pageRecords.any { it.pageId == preExistingPageId && it.dataJson.contains("Hydrate") })
    }

    @Test
    fun imageStudioService_verifiesKeystoreWriteReadbackAndClear() {
        keystore.clearSecret(ImageStudioService.SLOT_IMAGE_STUDIO_API_KEY)
        val service = ImageStudioService(context, aiRepo, prefsRepo, keystore)
        assertFalse(service.hasIsolatedApiKey())

        assertTrue(service.saveIsolatedApiKey("  img-secret-9876  "))
        assertTrue(service.hasIsolatedApiKey())
        assertEquals(
            "img-secret-9876",
            keystore.readSecret(ImageStudioService.SLOT_IMAGE_STUDIO_API_KEY)
        )

        assertTrue(service.saveIsolatedApiKey("   "))
        assertFalse(service.hasIsolatedApiKey())
    }

    @Test
    fun settingsViewModel_failClosedCodeBGatesSearchKeysOfflineModeAndClearActions() = runBlocking {
        keystore.clearSecret(KeystoreCryptoManager.SLOT_TAVILY_API_KEY)
        keystore.clearSecret(KeystoreCryptoManager.SLOT_GOOGLE_CSE_KEY)
        keystore.clearSecret(KeystoreCryptoManager.SLOT_GOOGLE_CSE_CX)

        val convId = aiRepo.createConversation("Protected Thread", languageCode = "en")
        assertTrue(convId > 0L)

        val sec = SecurityCenterManager(context, keystore)
        sec.lockAllSessions()
        val vm = KnowledgeAndSettingsViewModel(
            preferencesRepo = prefsRepo,
            aiMemoryRepo = aiRepo,
            searchProvider = object : SearchProvider {
                override suspend fun search(query: String, providerType: SearchProviderType): SearchOutcome =
                    SearchOutcome.Unavailable("Disabled")
            },
            keystoreCrypto = keystore,
            backupRepo = BackupRepository(db),
            securityCenterManager = sec
        )

        // Fail-closed while Code B is unconfigured/locked
        vm.saveTavilyKey("tvly-blocked-key")
        assertEquals(null, keystore.readSecret(KeystoreCryptoManager.SLOT_TAVILY_API_KEY))
        vm.saveGoogleCseCredentials("cse-blocked-key", "cse-blocked-cx")
        assertEquals(null, keystore.readSecret(KeystoreCryptoManager.SLOT_GOOGLE_CSE_KEY))
        vm.clearAllConversations()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue(aiRepo.conversations.first().any { it.id == convId })

        var lockedState: KnowledgeSettingsUiState? = null
        val stateJob = launch(Dispatchers.Default) {
            lockedState = vm.uiState.first { it.backupMessage.orEmpty().contains("Owner Code B in Security Center") }
        }
        var waitSteps = 0
        while (stateJob.isActive && waitSteps < 100) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(25)
            waitSteps++
        }
        stateJob.cancel()
        val resolvedLockedState = requireNotNull(lockedState)
        assertFalse(resolvedLockedState.hasTavilyKey)
        assertFalse(resolvedLockedState.hasGoogleCseCredentials)

        // Integration secret save is also blocked while Code B is locked
        sec.lockAllSessions()
        vm.saveExternalIntegration(
            name = "Blocked GitHub",
            kind = IntegrationKind.GITHUB_REST,
            identifier = "octocat",
            endpointUrl = "",
            secretToken = "ghp-blocked-secret"
        )
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue(aiRepo.externalIntegrations.first().isEmpty())

        // Configure and unlock Code B -> saves with readback verification and clearAllConversations succeeds
        assertTrue(sec.setOrChangeCode(SecurityScope.CODE_B, "2468").success)
        assertTrue(sec.verifyCode(SecurityScope.CODE_B, "2468") is SecurityVerifyOutcome.Verified)

        vm.saveTavilyKey("  tvly-verified-999  ")
        assertEquals("tvly-verified-999", keystore.readSecret(KeystoreCryptoManager.SLOT_TAVILY_API_KEY))

        vm.saveGoogleCseCredentials("  cse-key-ok  ", "  cse-cx-ok  ")
        assertEquals("cse-key-ok", keystore.readSecret(KeystoreCryptoManager.SLOT_GOOGLE_CSE_KEY))
        assertEquals("cse-cx-ok", keystore.readSecret(KeystoreCryptoManager.SLOT_GOOGLE_CSE_CX))

        vm.saveExternalIntegration(
            name = "Verified GitHub",
            kind = IntegrationKind.GITHUB_REST,
            identifier = "octocat",
            endpointUrl = "",
            secretToken = "ghp-verified-secret"
        )
        var integAttempts = 0
        while (aiRepo.externalIntegrations.first().isEmpty() && integAttempts < 40) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            withContext(Dispatchers.IO) { Thread.sleep(25) }
            integAttempts++
        }
        val savedInteg = aiRepo.externalIntegrations.first().single()
        assertEquals("Verified GitHub", savedInteg.name)
        assertEquals("ghp-verified-secret", keystore.readSecret(savedInteg.secretSlot))

        vm.clearAllConversations()
        var attempts = 0
        while (aiRepo.conversations.first().isNotEmpty() && attempts < 40) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            withContext(Dispatchers.IO) { Thread.sleep(25) }
            attempts++
        }
        assertTrue(aiRepo.conversations.first().isEmpty())
    }

    @Test
    fun privacyAndApiViewModel_enforcesCodeABGatesAndKeystoreReadback() = runBlocking {
        aiRepo.saveMemory(
            MemoryEntity(
                title = "Home City",
                content = "Lahore",
                category = MemoryCategory.USER_FACT.name,
                userApproved = true
            )
        )
        val sec = SecurityCenterManager(context, keystore)
        sec.lockAllSessions()

        val vm = PrivacyAndApiViewModel(
            preferencesRepo = prefsRepo,
            aiMemoryRepo = aiRepo,
            aiRouter = AiRouter(aiRepo, prefsRepo, keystore),
            keystoreCrypto = keystore,
            backupRepo = BackupRepository(db),
            securityCenterManager = sec
        )

        // Locked Code B blocks lockdown, privacy mode, and provider mutations
        vm.setMasterLockdown(true)
        vm.setPrivacyMode(PrivacyMode.LOCAL_PRIVATE)
        vm.saveProvider(
            name = "Blocked OpenAI",
            kind = AiProviderKind.OPENAI_COMPATIBLE,
            baseUrl = "https://api.openai.com/v1",
            endpointPath = "",
            modelName = "gpt-4o",
            authMethod = AiAuthMethod.BEARER_TOKEN,
            authHeaderName = "Authorization",
            customHeadersJson = "{}",
            requestTemplate = "",
            responseJsonPath = "",
            timeoutSeconds = 30,
            temperature = 0.4f,
            maxTokens = 2048,
            dailyRequestLimit = 0,
            enabled = true,
            isDefault = false,
            secretInput = "sk-should-not-save"
        )
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertFalse(prefsRepo.preferencesFlow.first().masterExternalLockdown)
        assertTrue(aiRepo.aiProviders.first().isEmpty())

        // Locked Code A blocks clearAllMemories
        vm.clearAllMemories()
        var lockedMemState: PrivacyAndApiUiState? = null
        val memJob = launch(Dispatchers.Default) {
            lockedMemState = vm.uiState.first { it.statusMessage.orEmpty().contains("Owner Code A in Security Center") }
        }
        var w = 0
        while (memJob.isActive && w < 100) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(25)
            w++
        }
        memJob.cancel()
        requireNotNull(lockedMemState)
        assertTrue(aiRepo.memories.first().isNotEmpty())

        // Unlock Code B -> saveProvider succeeds with Keystore readback verification
        assertTrue(sec.setOrChangeCode(SecurityScope.CODE_B, "9753").success)
        assertTrue(sec.verifyCode(SecurityScope.CODE_B, "9753") is SecurityVerifyOutcome.Verified)
        vm.saveProvider(
            name = "Verified OpenAI",
            kind = AiProviderKind.OPENAI_COMPATIBLE,
            baseUrl = "https://api.openai.com/v1",
            endpointPath = "",
            modelName = "gpt-4o",
            authMethod = AiAuthMethod.BEARER_TOKEN,
            authHeaderName = "Authorization",
            customHeadersJson = "{}",
            requestTemplate = "",
            responseJsonPath = "",
            timeoutSeconds = 30,
            temperature = 0.4f,
            maxTokens = 2048,
            dailyRequestLimit = 0,
            enabled = true,
            isDefault = true,
            secretInput = "  sk-privacy-test-123  "
        )
        var provWait = 0
        while (aiRepo.aiProviders.first().isEmpty() && provWait < 40) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            withContext(Dispatchers.IO) { Thread.sleep(25) }
            provWait++
        }
        val savedProvider = aiRepo.aiProviders.first().single()
        assertEquals("Verified OpenAI", savedProvider.name)
        assertEquals("sk-privacy-test-123", keystore.readSecret(savedProvider.apiKeySlot))

        // Unlock Code A -> clearAllMemories and exportMemoriesJson succeed
        assertTrue(sec.setOrChangeCode(SecurityScope.CODE_A, "8642").success)
        assertTrue(sec.verifyCode(SecurityScope.CODE_A, "8642") is SecurityVerifyOutcome.Verified)
        val exportedMemories = vm.exportMemoriesJson()
        assertTrue(exportedMemories.contains("Lahore"))

        vm.clearAllMemories()
        var clearWait = 0
        while (aiRepo.memories.first().isNotEmpty() && clearWait < 40) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            withContext(Dispatchers.IO) { Thread.sleep(25) }
            clearWait++
        }
        assertTrue(aiRepo.memories.first().isEmpty())

        // Re-lock Code A -> exportMemoriesJson throws SecurityException
        sec.lockAllSessions()
        var memExportBlocked = false
        try {
            vm.exportMemoriesJson()
        } catch (_: SecurityException) {
            memExportBlocked = true
        }
        assertTrue(memExportBlocked)

        // Newly gated Code B provider/policy controls must reject mutations when Code B is locked
        vm.selectProviderModel(savedProvider, "gpt-4.1-mini")
        vm.toggleProviderEnabled(savedProvider, false)
        vm.toggleFallbackChainMember(savedProvider.id)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        val unchangedProvider = aiRepo.getAiProviderById(savedProvider.id)!!
        assertEquals("gpt-4o", unchangedProvider.modelName)
        assertTrue(unchangedProvider.enabled)
        assertTrue(prefsRepo.preferencesFlow.first().modelRouting.fallbackProviderIds.isEmpty())

        // Null SecurityCenterManager must fail closed rather than allowing access
        val nullSecVm = PrivacyAndApiViewModel(
            preferencesRepo = prefsRepo,
            aiMemoryRepo = aiRepo,
            aiRouter = AiRouter(aiRepo, prefsRepo, keystore),
            keystoreCrypto = keystore,
            backupRepo = BackupRepository(db),
            securityCenterManager = null
        )
        nullSecVm.setMasterLockdown(true)
        nullSecVm.toggleProviderEnabled(savedProvider, false)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertFalse(prefsRepo.preferencesFlow.first().masterExternalLockdown)
        assertTrue(aiRepo.getAiProviderById(savedProvider.id)!!.enabled)
        var nullMemExportBlocked = false
        try {
            nullSecVm.exportMemoriesJson()
        } catch (_: SecurityException) {
            nullMemExportBlocked = true
        }
        assertTrue(nullMemExportBlocked)
    }

    @Test
    fun hardenedSecurityGates_protectMemoryCrudFullBackupToolsOfflineAndSlidingTtl() = runBlocking {
        val sec = SecurityCenterManager(context, keystore)
        sec.lockAllSessions()

        val vm = KnowledgeAndSettingsViewModel(
            preferencesRepo = prefsRepo,
            aiMemoryRepo = aiRepo,
            searchProvider = object : SearchProvider {
                override suspend fun search(query: String, providerType: SearchProviderType): SearchOutcome =
                    SearchOutcome.Unavailable("Disabled")
            },
            keystoreCrypto = keystore,
            backupRepo = BackupRepository(db),
            securityCenterManager = sec
        )

        // Memory CRUD & full backup export are fail-closed before Code A / Code B setup & unlock
        vm.saveMemory(title = "Blocked Fact", content = "Should not persist", category = MemoryCategory.USER_FACT)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue(aiRepo.memories.first().isEmpty())

        var fullExportBlocked = false
        try {
            vm.exportBackupJson()
        } catch (_: SecurityException) {
            fullExportBlocked = true
        }
        assertTrue(fullExportBlocked)
        assertFalse(vm.canExportFullBackup())

        // Unlock only Code A -> saveMemory succeeds, full backup export still blocked without Code B
        assertTrue(sec.setOrChangeCode(SecurityScope.CODE_A, "1357").success)
        vm.saveMemory(title = "City", content = "Islamabad", category = MemoryCategory.USER_FACT)
        var memWait = 0
        while (aiRepo.memories.first().isEmpty() && memWait < 40) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            withContext(Dispatchers.IO) { Thread.sleep(25) }
            memWait++
        }
        assertTrue(aiRepo.memories.first().any { it.content == "Islamabad" })

        var stillBlockedWithoutB = false
        try {
            vm.exportBackupJson()
        } catch (_: SecurityException) {
            stillBlockedWithoutB = true
        }
        assertTrue(stillBlockedWithoutB)

        // Unlock Code B as well -> full backup export succeeds
        assertTrue(sec.setOrChangeCode(SecurityScope.CODE_B, "2468").success)
        assertTrue(vm.canExportFullBackup())
        assertTrue(vm.exportBackupJson().contains("Islamabad"))

        // Lock sessions -> AgentToolRegistry & OfflineCommandProcessor block memory access while Code A is configured & locked
        sec.lockAllSessions()
        val registry = AgentToolRegistry(
            productivityRepo = prodRepo,
            lifeModulesRepo = lifeRepo,
            aiMemoryRepo = aiRepo,
            searchProvider = object : SearchProvider {
                override suspend fun search(query: String, providerType: SearchProviderType): SearchOutcome =
                    SearchOutcome.Unavailable("Offline")
            },
            deviceManager = DeviceIntegrationManager(context),
            reminderScheduler = ReminderScheduler(context),
            preferencesRepo = prefsRepo,
            securityCenterManager = sec
        )
        val offline = OfflineCommandProcessor(
            productivityRepo = prodRepo,
            aiMemoryRepo = aiRepo,
            preferencesRepo = prefsRepo,
            securityCenterManager = sec
        )

        val toolReadLocked = registry.executeProposal(
            ToolProposal("search_memories", "Search memories", params = mapOf("query" to "Islamabad")),
            SearchProviderType.WIKIPEDIA_OPEN
        )
        assertFalse(toolReadLocked.success)
        assertTrue(toolReadLocked.message.contains("Code A"))

        val toolWriteLocked = registry.executeProposal(
            ToolProposal("save_memory", "Save memory", params = mapOf("title" to "Secret", "content" to "Blocked")),
            SearchProviderType.WIKIPEDIA_OPEN
        )
        assertFalse(toolWriteLocked.success)
        assertTrue(toolWriteLocked.message.contains("Code A"))

        val offlineReadLocked = offline.process("what do you remember?")
        assertTrue(offlineReadLocked.handled)
        assertFalse(offlineReadLocked.reply.contains("Islamabad"))
        assertTrue(offlineReadLocked.reply.contains("Code A"))

        val offlineModeLocked = offline.process("enable offline mode")
        assertTrue(offlineModeLocked.handled)
        assertTrue(offlineModeLocked.reply.contains("Code B"))
        assertFalse(prefsRepo.preferencesFlow.first().offlineModeEnabled)

        val offlineSearchLocked = offline.searchLocalRecords("Islamabad")
        assertFalse(offlineSearchLocked.contains("Islamabad"))

        // Unlock Code B only -> clearAllMemories must STILL be blocked because Code A is locked
        assertTrue(sec.verifyCode(SecurityScope.CODE_B, "2468") is SecurityVerifyOutcome.Verified)
        val memId = aiRepo.memories.first().first { it.content == "Islamabad" }.id
        vm.deleteMemory(memId)
        vm.clearAllMemories()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue(aiRepo.memories.first().any { it.content == "Islamabad" })

        // Verify Code A sliding inactivity TTL: interaction extends TTL, true idle beyond TTL locks session
        val t0 = 2_000_000_000_000L
        assertTrue(sec.verifyCode(SecurityScope.CODE_A, "1357", nowMillis = t0) is SecurityVerifyOutcome.Verified)
        val midTime = t0 + (SecurityCenterManager.DEFAULT_SESSION_TTL_MS - 30_000L)
        sec.touchActiveSessions(nowMillis = midTime)
        val afterMidWindow = t0 + SecurityCenterManager.DEFAULT_SESSION_TTL_MS + 10_000L
        assertTrue(sec.isScopeUnlockedInSession(SecurityScope.CODE_A, nowMillis = afterMidWindow))

        val beyondNewTtl = midTime + SecurityCenterManager.DEFAULT_SESSION_TTL_MS + 1_000L
        assertFalse(sec.isScopeUnlockedInSession(SecurityScope.CODE_A, nowMillis = beyondNewTtl))
    }

    @Test
    fun attachmentExtractor_handlesRealImagePdfCorruptAndOversizeInputs() = runBlocking {
        // 1. Valid synthetic PNG image
        val pngFile = File(context.cacheDir, "test_photo.png")
        val bmp = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        FileOutputStream(pngFile).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        bmp.recycle()
        val imgRes = KnowledgeDocumentExtractor.extractAttachmentFromUri(context, Uri.fromFile(pngFile))
        assertTrue(imgRes.isSuccess)
        val imgAttachment = imgRes.getOrThrow()
        assertEquals(AttachmentType.IMAGE, imgAttachment.type)
        assertTrue(imgAttachment.imageBase64.isNotBlank())

        // 2. Valid synthetic PDF containing text operators
        val pdfFile = File(context.cacheDir, "budget_note.pdf")
        val pdfPayload = """
            %PDF-1.4
            1 0 obj << /Type /Catalog /Pages 2 0 R >> endobj
            2 0 obj << /Type /Pages /Kids [3 0 R] /Count 1 >> endobj
            3 0 obj << /Type /Page /Parent 2 0 R /Contents 4 0 R >> endobj
            4 0 obj << /Length 44 >>
            stream
            BT (Quarterly Budget Review 2026) Tj ET
            endstream
            endobj
            trailer << /Root 1 0 R >>
            %%EOF
        """.trimIndent()
        pdfFile.writeText(pdfPayload)
        val pdfRes = KnowledgeDocumentExtractor.extractAttachmentFromUri(context, Uri.fromFile(pdfFile))
        assertTrue(pdfRes.isSuccess)
        val pdfAttachment = pdfRes.getOrThrow()
        assertEquals(AttachmentType.DOCUMENT, pdfAttachment.type)
        assertEquals("application/pdf", pdfAttachment.mimeType)
        assertTrue(pdfAttachment.extractedText.contains("Quarterly Budget Review 2026"))

        // 3. Corrupted image fails gracefully
        val corruptFile = File(context.cacheDir, "corrupt_image.png").apply {
            writeBytes(byteArrayOf(1, 2, 3, 4, 5))
        }
        val corruptRes = KnowledgeDocumentExtractor.extractAttachmentFromUri(context, Uri.fromFile(corruptFile))
        assertTrue(corruptRes.isFailure)

        // 4. Oversized (> 20 MB) content URI fails before loading full stream
        val oversizeAuthority = "com.nextr.pda.oversize.test"
        val oversizeProvider = object : android.content.ContentProvider() {
            override fun onCreate(): Boolean = true
            override fun query(
                uri: Uri,
                projection: Array<out String>?,
                selection: String?,
                selectionArgs: Array<out String>?,
                sortOrder: String?
            ) = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
                addRow(arrayOf<Any>("huge_archive.pdf", 25L * 1024L * 1024L))
            }
            override fun getType(uri: Uri): String = "application/pdf"
            override fun insert(uri: Uri, values: android.content.ContentValues?): Uri? = null
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
            override fun update(uri: Uri, values: android.content.ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
        }
        Robolectric.setupContentProvider(oversizeProvider::class.java, oversizeAuthority)
        val bigUri = Uri.parse("content://$oversizeAuthority/huge_archive.pdf")
        // Use shadow ContentResolver directly for exact metadata check
        val cr = org.robolectric.Shadows.shadowOf(context.contentResolver)
        cr.registerInputStream(bigUri, ByteArray(16).inputStream())
        val bigRes = KnowledgeDocumentExtractor.extractAttachmentFromUri(context, bigUri)
        assertTrue(bigRes.isFailure)
        assertTrue(bigRes.exceptionOrNull()?.message.orEmpty().contains("20 MB"))
    }

    @Test
    fun finalHardening_notificationGateHistoryRedactionScheduledDedupAndBootRecovery() = runTest {
        // 1. Notification feed is gated by Privacy Center and redacts PII when enabled
        com.example.core.device.PdaDeviceServiceBridge.clearCapturedNotifications()
        com.example.core.device.PdaDeviceServiceBridge.recordNotification(
            com.example.core.device.CapturedDeviceNotification(
                key = "n1",
                packageName = "com.bank.alert",
                title = "Bank Alert",
                text = "User email john.doe@example.com phone +923001234567",
                postedAtMillis = 1_750_000_000_000L
            )
        )
        val registry = AgentToolRegistry(
            productivityRepo = prodRepo,
            lifeModulesRepo = lifeRepo,
            aiMemoryRepo = aiRepo,
            searchProvider = object : SearchProvider {
                override suspend fun search(query: String, providerType: SearchProviderType): SearchOutcome =
                    SearchOutcome.Unavailable("Disabled")
            },
            deviceManager = DeviceIntegrationManager(context),
            reminderScheduler = ReminderScheduler(context),
            preferencesRepo = prefsRepo
        )
        prefsRepo.updatePrivacyCategories(
            com.example.data.preferences.PrivacyCategoryPermissions(
                shareNotificationsWithAi = false,
                redactPiiInPrompts = true
            )
        )
        val blockedNotif = registry.executeProposal(
            ToolProposal("get_notifications_summary", "Read notifications", params = emptyMap()),
            SearchProviderType.WIKIPEDIA_OPEN
        )
        assertFalse(blockedNotif.success)
        assertTrue(blockedNotif.message.contains("Privacy Center", ignoreCase = true))

        prefsRepo.updatePrivacyCategories(
            com.example.data.preferences.PrivacyCategoryPermissions(
                shareNotificationsWithAi = true,
                redactPiiInPrompts = true
            )
        )
        val allowedNotif = registry.executeProposal(
            ToolProposal("get_notifications_summary", "Read notifications", params = emptyMap()),
            SearchProviderType.WIKIPEDIA_OPEN
        )
        assertTrue(allowedNotif.success)
        assertFalse(allowedNotif.message.contains("john.doe@example.com"))
        assertFalse(allowedNotif.message.contains("+923001234567"))
        com.example.core.device.PdaDeviceServiceBridge.clearCapturedNotifications()

        // 2. AiRouter redacts PII inside conversation history as well as prompt & system text
        var capturedHistoryText = ""
        val inspectingAdapter = object : com.example.core.ai.AiProviderAdapter {
            override val supportedKinds = setOf(AiProviderKind.OPENAI_COMPATIBLE)
            override suspend fun testConnection(
                config: AiProviderConfigEntity,
                apiKey: String?
            ): com.example.core.ai.ProviderConnectivityResult =
                com.example.core.ai.ProviderConnectivityResult(true, 200, 1L, "OK")
            override suspend fun streamChat(
                config: AiProviderConfigEntity,
                apiKey: String?,
                history: List<com.example.data.local.entity.ChatMessageEntity>,
                userMessage: String,
                systemInstructionText: String,
                attachments: List<com.example.core.ai.ChatAttachment>,
                modelOverride: String?,
                onPartialText: (String) -> Unit
            ): String {
                capturedHistoryText = history.joinToString("\n") { it.content }
                return "Ack"
            }
        }
        val routerProvId = aiRepo.saveAiProvider(
            AiProviderConfigEntity(
                name = "RedactProbe",
                providerType = AiProviderKind.OPENAI_COMPATIBLE.name,
                baseUrl = "https://api.example.com/v1",
                modelName = "gpt-4o",
                enabled = true,
                isDefault = true
            )
        )
        val router = AiRouter(
            aiMemoryRepo = aiRepo,
            preferencesRepo = prefsRepo,
            keystoreCrypto = keystore,
            adapters = listOf(inspectingAdapter),
            appContext = null
        )
        router.streamForTask(
            taskKind = com.example.core.ai.AiTaskKind.CHAT,
            history = listOf(
                com.example.data.local.entity.ChatMessageEntity(
                    conversationId = 1L,
                    role = "USER",
                    content = "My secret email is alice@corp.io",
                    timestampMillis = 100L
                )
            ),
            userMessage = "Hello",
            systemInstructionText = "Sys",
            preferredProviderId = routerProvId,
            onPartialText = {}
        )
        assertFalse(capturedHistoryText.contains("alice@corp.io"))

        // 3. AutomationEngine deduplicates back-to-back scheduled triggers within 60s
        val ruleId = aiRepo.saveAutomationRule(
            AutomationRuleEntity(
                name = "Morning Note",
                triggerType = AutomationTriggerType.DAILY.name,
                conditionType = AutomationConditionType.ALWAYS.name,
                actionType = AutomationActionType.CREATE_NOTE.name,
                actionTitle = "Dedup Test Note",
                actionPayload = "Body",
                isEnabled = true
            )
        )
        val engine = AutomationEngine(
            context = context,
            productivityRepo = prodRepo,
            lifeModulesRepo = lifeRepo,
            aiMemoryRepo = aiRepo,
            preferencesRepo = prefsRepo,
            reminderScheduler = ReminderScheduler(context),
            aiProvider = router
        )
        val notesBefore = db.productivityDao().getAllNotesSync().size
        val firstScheduled = engine.runRuleById(ruleId, bypassApproval = false, isScheduledTrigger = true)
        assertEquals("SUCCESS", firstScheduled.status)
        val secondScheduled = engine.runRuleById(ruleId, bypassApproval = false, isScheduledTrigger = true)
        assertEquals("SKIPPED", secondScheduled.status)
        assertEquals(notesBefore + 1, db.productivityDao().getAllNotesSync().size)

        // Manual run remains allowed
        val manualRun = engine.runRuleById(ruleId, bypassApproval = false, isScheduledTrigger = false)
        assertEquals("SUCCESS", manualRun.status)
        assertEquals(notesBefore + 2, db.productivityDao().getAllNotesSync().size)

        // 4. Boot & Package-Replacement recovery actions
        assertTrue(com.example.core.messaging.BootCompletedReceiver.isRecoveryAction(android.content.Intent.ACTION_BOOT_COMPLETED))
        assertTrue(com.example.core.messaging.BootCompletedReceiver.isRecoveryAction(android.content.Intent.ACTION_MY_PACKAGE_REPLACED))
        assertTrue(com.example.core.messaging.BootCompletedReceiver.isRecoveryAction("android.intent.action.QUICKBOOT_POWERON"))
        assertFalse(com.example.core.messaging.BootCompletedReceiver.isRecoveryAction(android.content.Intent.ACTION_AIRPLANE_MODE_CHANGED))
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }
}
