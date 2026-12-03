package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import com.example.core.ai.AgentToolRegistry
import com.example.core.ai.AiRouter
import com.example.core.ai.AiTaskKind
import com.example.core.ai.FirebaseGeminiAiProvider
import com.example.core.ai.PrivacyBlockedException
import com.example.core.ai.SearchOutcome
import com.example.core.ai.SearchProvider
import com.example.core.ai.ToolProposal
import com.example.core.ai.ToolRiskLevel
import com.example.core.ai.configureAppCheck
import com.example.core.device.DeviceIntegrationManager
import com.example.core.notifications.ReminderScheduler
import com.example.core.security.KeystoreCryptoManager
import com.example.data.local.PdaDatabase
import com.example.data.local.entity.AiAuthMethod
import com.example.data.local.entity.AiProviderConfigEntity
import com.example.data.local.entity.AiProviderKind
import com.example.data.local.entity.AiRequestFormat
import com.example.data.local.entity.MemoryCategory
import com.example.data.local.entity.MemoryEntity
import com.example.data.local.entity.QueuedMessageChannel
import com.example.data.local.entity.QueuedMessageEntity
import com.example.data.local.entity.QueuedMessageStatus
import com.example.data.local.entity.RecurrenceType
import com.example.data.local.entity.TaskEntity
import com.example.data.preferences.ModelRoutingConfig
import com.example.data.preferences.PrivacyCategoryPermissions
import com.example.data.preferences.PrivacyMode
import com.example.data.preferences.SearchProviderType
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.AiAndMemoryRepository
import com.example.data.repository.BackupRepository
import com.example.data.repository.LifeModulesRepository
import android.app.Activity
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import org.robolectric.Shadows
import org.robolectric.shadows.ShadowNetworkCapabilities
import com.example.core.dev.ControlledDevAdvisor
import com.example.core.dynamic.DynamicFieldType
import com.example.core.dynamic.DynamicPageSchemaDefinition
import com.example.core.dynamic.DynamicPageSchemaEngine
import com.example.core.integrations.ExternalConnectorService
import com.example.core.integrations.OAuthCredentialBundle
import com.example.core.messaging.OfflineMessageQueueManager
import com.example.core.offline.OfflineCommandProcessor
import com.example.data.local.entity.DynamicPageEntity
import com.example.data.local.entity.DynamicPageRecordEntity
import com.example.data.local.entity.ExternalIntegrationEntity
import com.example.data.local.entity.IntegrationKind
import com.example.data.local.entity.PermissionTier
import com.example.data.repository.ProductivityRepository
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetSocketAddress
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PdaDatabaseAndToolTest {

    private lateinit var context: Context
    private lateinit var db: PdaDatabase
    private lateinit var prodRepo: ProductivityRepository
    private lateinit var lifeRepo: LifeModulesRepository
    private lateinit var aiRepo: AiAndMemoryRepository
    private lateinit var prefsRepo: UserPreferencesRepository
    private lateinit var keystore: KeystoreCryptoManager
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
        prefsRepo = UserPreferencesRepository(context)
        keystore = KeystoreCryptoManager(context)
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
            preferencesRepo = prefsRepo
        )
    }

    @After
    fun teardown() {
        db.close()
    }

    @Test
    fun recurringTaskCompletion_spawnsNextOccurrenceAndSeparatesMemoriesFromChat() = runTest {
        val taskId = prodRepo.saveTask(
            TaskEntity(
                title = "Daily Standup",
                dueDateEpochDay = 20000L,
                recurrence = RecurrenceType.DAILY.name
            )
        )
        val savedTask = prodRepo.tasks.first().first { it.id == taskId }
        prodRepo.toggleTaskComplete(savedTask)

        val allTasks = prodRepo.tasks.first()
        assertEquals(2, allTasks.size)
        assertTrue(allTasks.any { !it.isCompleted && it.dueDateEpochDay == 20001L })

        val convId = aiRepo.createConversation("Test Thread", "ENGLISH")
        assertTrue(convId > 0)
        assertTrue(aiRepo.getApprovedMemories().isEmpty())
    }

    @Test
    fun toolRegistry_validatesRiskLevelsPermissionsAndBatchVerification() = runTest {
        assertEquals(ToolRiskLevel.LOW, toolRegistry.riskLevelOf("create_note"))
        assertEquals(ToolRiskLevel.MEDIUM, toolRegistry.riskLevelOf("create_task"))
        assertEquals(ToolRiskLevel.HIGH, toolRegistry.riskLevelOf("prepare_message"))
        assertEquals(ToolRiskLevel.HIGH, toolRegistry.riskLevelOf("save_memory"))

        val invalid = ToolProposal(tool = "exec_shell", summary = "bad", params = emptyMap())
        assertTrue(toolRegistry.validateProposal(invalid).isFailure)
        val invalidRes = toolRegistry.executeProposal(invalid, SearchProviderType.WIKIPEDIA_OPEN)
        assertFalse(invalidRes.success)

        // Batch execution of task + note + memory
        val batch = listOf(
            ToolProposal(
                tool = "create_task",
                summary = "Create task 'Buy books'",
                params = mapOf("title" to "Buy books", "priority" to "HIGH", "category" to "Study")
            ),
            ToolProposal(
                tool = "save_memory",
                summary = "Remember PKR currency",
                params = mapOf("title" to "Currency", "content" to "Uses PKR", "category" to MemoryCategory.PREFERENCE.name)
            )
        )
        val outcomes = toolRegistry.executeBatchProposals(batch, SearchProviderType.WIKIPEDIA_OPEN)
        assertEquals(2, outcomes.size)
        assertTrue(outcomes.all { it.second.success && it.second.verified })
        assertEquals(1, prodRepo.tasks.first().size)
        assertEquals(1, aiRepo.getApprovedMemories().size)
        assertEquals(2, aiRepo.auditLogs.first().size)

        // Permission check blocks contacts lookup when disabled
        prefsRepo.updatePrivacyCategories(PrivacyCategoryPermissions(allowContactsTool = false))
        val blockedContact = toolRegistry.executeProposal(
            ToolProposal("lookup_contact", "Find Ali", params = mapOf("nameQuery" to "Ali")),
            SearchProviderType.WIKIPEDIA_OPEN
        )
        assertFalse(blockedContact.success)
        assertTrue(aiRepo.privacyAccessLogs.first().any { it.category == "CONTACTS_TOOL" && !it.allowed })
    }

    @Test
    fun backupRepository_exportsAndRestoresJsonRoundTrip() = runTest {
        prodRepo.saveTask(TaskEntity(title = "Backup Task"))
        val backupRepo = BackupRepository(db)
        val json = backupRepo.exportBackupJson()
        db.productivityDao().deleteTaskById(prodRepo.tasks.first().first().id)
        assertTrue(prodRepo.tasks.first().isEmpty())

        val restored = backupRepo.restoreFromJson(json)
        assertTrue(restored.isSuccess)
        assertEquals(1, prodRepo.tasks.first().size)
    }

    @Test
    fun aiRouter_enforcesPrivacyModeDailyLimitsAndFallbackRouting() = runTest {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        try {
            server.createContext("/fallback-ai") { exchange ->
                val resp = """{"reply":"Fallback AI succeeded"}""".toByteArray()
                exchange.sendResponseHeaders(200, resp.size.toLong())
                exchange.responseBody.use { it.write(resp) }
            }
            server.start()

            val today = LocalDate.now().toEpochDay()
            val primaryId = aiRepo.saveAiProvider(
                AiProviderConfigEntity(
                    name = "Quota-Full Primary",
                    providerType = AiProviderKind.CUSTOM_REST.name,
                    baseUrl = "http://127.0.0.1:$port",
                    endpointPath = "/fallback-ai",
                    authMethod = AiAuthMethod.NONE.name,
                    modelName = "p1",
                    requestFormat = AiRequestFormat.CUSTOM_JSON_TEMPLATE.name,
                    responseJsonPath = "reply",
                    dailyRequestLimit = 1,
                    requestsToday = 1,
                    lastResetEpochDay = today,
                    enabled = true,
                    isDefault = true
                )
            )
            val fallbackId = aiRepo.saveAiProvider(
                AiProviderConfigEntity(
                    name = "Healthy Fallback",
                    providerType = AiProviderKind.CUSTOM_REST.name,
                    baseUrl = "http://127.0.0.1:$port",
                    endpointPath = "/fallback-ai",
                    authMethod = AiAuthMethod.NONE.name,
                    modelName = "p2",
                    requestFormat = AiRequestFormat.CUSTOM_JSON_TEMPLATE.name,
                    responseJsonPath = "reply",
                    dailyRequestLimit = 10,
                    requestsToday = 0,
                    lastResetEpochDay = today,
                    enabled = true
                )
            )
            prefsRepo.updateModelRouting(
                ModelRoutingConfig(chatProviderId = primaryId, fallbackProviderId = fallbackId)
            )

            val router = AiRouter(aiRepo, prefsRepo, keystore)

            // 1. Local Private Mode must block external AI calls & log blocked audit entry
            prefsRepo.updatePrivacyMode(PrivacyMode.LOCAL_PRIVATE)
            var blocked = false
            try {
                router.streamForTask(AiTaskKind.CHAT, emptyList(), "Hello", "System") {}
            } catch (_: PrivacyBlockedException) {
                blocked = true
            }
            assertTrue(blocked)
            assertTrue(aiRepo.privacyAccessLogs.first().any { !it.allowed && it.category == "EXTERNAL_AI" })

            // 2. AI Processing Mode hits quota-full primary -> routes cleanly to fallback
            prefsRepo.updatePrivacyMode(PrivacyMode.AI_PROCESSING)
            val (reply, usedLabel) = router.streamForTask(AiTaskKind.CHAT, emptyList(), "Hello", "System") {}
            assertEquals("Fallback AI succeeded", reply)
            assertTrue(usedLabel.contains("Healthy Fallback"))
            val updatedFallback = aiRepo.getAiProvidersSync().first { it.id == fallbackId }
            assertEquals(1, updatedFallback.requestsToday)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun roomMigration1To2_preservesExistingUserDataAndAddsNewTables() = runTest {
        val dbFile = File(context.cacheDir, "migration_v1_to_v2_test.db")
        if (dbFile.exists()) dbFile.delete()

        // Create authentic v1 SQLite tables and seed records before migration
        val helper = object : SQLiteOpenHelper(context, dbFile.absolutePath, null, 1) {
            override fun onCreate(sqlDb: SQLiteDatabase) {
                sqlDb.execSQL("CREATE TABLE IF NOT EXISTS notes (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, title TEXT NOT NULL, content TEXT NOT NULL, category TEXT NOT NULL, isPinned INTEGER NOT NULL, isArchived INTEGER NOT NULL, updatedAtMillis INTEGER NOT NULL)")
                sqlDb.execSQL("CREATE TABLE IF NOT EXISTS personal_memories (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, category TEXT NOT NULL, title TEXT NOT NULL, content TEXT NOT NULL, userApproved INTEGER NOT NULL, updatedAtMillis INTEGER NOT NULL)")
                sqlDb.execSQL("CREATE TABLE IF NOT EXISTS tasks (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, title TEXT NOT NULL, description TEXT NOT NULL, priority TEXT NOT NULL, category TEXT NOT NULL, dueDateEpochDay INTEGER, recurrence TEXT NOT NULL, isCompleted INTEGER NOT NULL, projectId INTEGER, createdAtMillis INTEGER NOT NULL)")
                sqlDb.execSQL("INSERT INTO notes (title, content, category, isPinned, isArchived, updatedAtMillis) VALUES ('Existing Note', 'Preserved body', 'Work', 1, 0, 1000)")
                sqlDb.execSQL("INSERT INTO personal_memories (category, title, content, userApproved, updatedAtMillis) VALUES ('PREFERENCE', 'Theme', 'Prefers dark mode', 1, 1000)")
                sqlDb.execSQL("INSERT INTO tasks (title, description, priority, category, dueDateEpochDay, recurrence, isCompleted, projectId, createdAtMillis) VALUES ('Legacy Task', '', 'HIGH', 'Work', NULL, 'NONE', 0, NULL, 1000)")
            }

            override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }
        helper.writableDatabase.close()

        // Apply PdaDatabase.MIGRATION_1_2 via SupportSQLiteOpenHelper
        val openHelper = FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbFile.absolutePath)
                .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(2) {
                    override fun onCreate(db: SupportSQLiteDatabase) = Unit
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                        PdaDatabase.MIGRATION_1_2.migrate(db)
                    }
                })
                .build()
        )
        val migratedDb = openHelper.writableDatabase

        // Verify v1 rows survived intact & new columns defaulted safely
        migratedDb.query("SELECT title, isSensitive FROM personal_memories").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Theme", c.getString(0))
            assertEquals(0, c.getInt(1))
        }
        migratedDb.query("SELECT title, attachmentLabel FROM notes").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Existing Note", c.getString(0))
            assertEquals("", c.getString(1))
        }
        migratedDb.query("SELECT name FROM sqlite_master WHERE type='table' AND name='automation_rules'").use { c ->
            assertTrue(c.moveToFirst())
        }
        migratedDb.query("SELECT name FROM sqlite_master WHERE type='table' AND name='ai_provider_configs'").use { c ->
            assertTrue(c.moveToFirst())
        }
        openHelper.close()
        dbFile.delete()
    }

    @Test
    fun roomMigration2To3_preservesConversationsAndCreatesV3Tables() = runTest {
        val dbFile = File(context.cacheDir, "migration_v2_to_v3_test.db")
        if (dbFile.exists()) dbFile.delete()

        val helper = object : SQLiteOpenHelper(context, dbFile.absolutePath, null, 2) {
            override fun onCreate(sqlDb: SQLiteDatabase) {
                sqlDb.execSQL("CREATE TABLE IF NOT EXISTS conversations (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, title TEXT NOT NULL, languageCode TEXT NOT NULL, createdAtMillis INTEGER NOT NULL, updatedAtMillis INTEGER NOT NULL)")
                sqlDb.execSQL("CREATE TABLE IF NOT EXISTS external_integrations (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, integrationType TEXT NOT NULL, baseUrl TEXT NOT NULL, accountIdentifier TEXT NOT NULL, secretSlot TEXT NOT NULL, isConnected INTEGER NOT NULL, lastTestedAtMillis INTEGER, lastStatusMessage TEXT NOT NULL)")
                sqlDb.execSQL("INSERT INTO conversations (title, languageCode, createdAtMillis, updatedAtMillis) VALUES ('Legacy Chat', 'ENGLISH', 1000, 1000)")
                sqlDb.execSQL("INSERT INTO external_integrations (name, integrationType, baseUrl, accountIdentifier, secretSlot, isConnected, lastTestedAtMillis, lastStatusMessage) VALUES ('Webhook', 'WEBHOOK', 'https://example.com', 'acct', 'slot1', 1, 1000, 'OK')")
            }

            override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }
        helper.writableDatabase.close()

        val openHelper = FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbFile.absolutePath)
                .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(3) {
                    override fun onCreate(db: SupportSQLiteDatabase) = Unit
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                        PdaDatabase.MIGRATION_2_3.migrate(db)
                    }
                })
                .build()
        )
        val migratedDb = openHelper.writableDatabase
        migratedDb.query("SELECT title, isArchived FROM conversations").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Legacy Chat", c.getString(0))
            assertEquals(0, c.getInt(1))
        }
        listOf("queued_messages", "dynamic_pages", "dynamic_page_records", "permission_policies").forEach { table ->
            migratedDb.query("SELECT name FROM sqlite_master WHERE type='table' AND name='$table'").use { c ->
                assertTrue("Expected table $table to exist", c.moveToFirst())
            }
        }
        openHelper.close()
        dbFile.delete()
    }

    @Test
    fun conversationProviderIsolation_andQueuedMessageIdempotencyWork() = runTest {
        val convA = aiRepo.createConversation("Chat A", "ENGLISH", providerId = 10L, modelName = "model-a")
        val convB = aiRepo.createConversation("Chat B", "ENGLISH", providerId = 20L, modelName = "model-b")
        aiRepo.updateConversationProvider(convA, providerId = 99L, modelName = "model-override")
        assertEquals(99L, aiRepo.getConversationById(convA)?.providerId)
        assertEquals(20L, aiRepo.getConversationById(convB)?.providerId)

        aiRepo.setConversationArchived(convB, true)
        assertEquals(1, aiRepo.conversations.first().size)
        assertEquals(1, aiRepo.archivedConversations.first().size)

        val msg = QueuedMessageEntity(
            idempotencyKey = "unique-key-1",
            channel = QueuedMessageChannel.SMS.name,
            recipient = "03001234567",
            subject = "",
            body = "Reminder",
            scheduledAtMillis = 1000L,
            status = QueuedMessageStatus.PENDING.name,
            preApproved = true,
            requiresFinalConfirmation = false
        )
        val firstId = aiRepo.enqueueMessage(msg)
        val secondId = aiRepo.enqueueMessage(msg)
        assertEquals(firstId, secondId)
        assertEquals(1, aiRepo.getQueuedMessagesSync().size)
    }

    @Test
    fun atomicQueueClaim_andSmsSentDeliveredCallbacksTransitionStrictly() = runTest {
        val msg = QueuedMessageEntity(
            idempotencyKey = "sms-atomic-1",
            channel = QueuedMessageChannel.SMS.name,
            recipient = "03001234567",
            subject = "",
            body = "Test SMS",
            scheduledAtMillis = 1000L,
            status = QueuedMessageStatus.PENDING.name,
            preApproved = true,
            requiresFinalConfirmation = false
        )
        val id = aiRepo.enqueueMessage(msg)
        val claimStatuses = listOf(QueuedMessageStatus.PENDING.name, QueuedMessageStatus.SCHEDULED.name)
        assertTrue(aiRepo.claimQueuedMessageForProcessing(id, claimStatuses))
        // Second claim while PROCESSING must fail atomically to block duplicate send
        assertFalse(aiRepo.claimQueuedMessageForProcessing(id, claimStatuses))
        assertEquals(QueuedMessageStatus.PROCESSING.name, aiRepo.getQueuedMessageById(id)?.status)

        val queueMgr = OfflineMessageQueueManager(context, aiRepo, prefsRepo, keystore)
        queueMgr.handleSmsSentCallback(id, Activity.RESULT_OK)
        assertEquals(QueuedMessageStatus.SENT.name, aiRepo.getQueuedMessageById(id)?.status)

        queueMgr.handleSmsDeliveredCallback(id, Activity.RESULT_OK)
        assertEquals(QueuedMessageStatus.DELIVERED.name, aiRepo.getQueuedMessageById(id)?.status)
    }

    @Test
    fun offlineCommandProcessor_executesEnglishAndRomanUrduCommandsAgainstRoom() = runTest {
        val processor = OfflineCommandProcessor(prodRepo, aiRepo, prefsRepo)

        val taskRes = processor.process("Naya kaam kal ke liye: Pay electricity bill")
        assertTrue(taskRes.handled)
        assertEquals("TASKS", taskRes.category)
        assertTrue(prodRepo.tasks.first().any { it.title == "Pay electricity bill" })

        val noteRes = processor.process("Note likho: Backup completed safely")
        assertTrue(noteRes.handled)
        assertTrue(prodRepo.notes.first().any { it.content == "Backup completed safely" })

        val mathRes = processor.process("Hisab 250 * 4")
        assertTrue(mathRes.handled)
        assertTrue(mathRes.reply.contains("1000.0"))

        val searchRes = processor.process("Talash electricity")
        assertTrue(searchRes.handled)
        assertTrue(searchRes.reply.contains("Pay electricity bill"))
    }

    @Test
    fun dynamicPageUpdate_preservesExistingChildRecords() = runTest {
        val initialSchema = DynamicPageSchemaDefinition(
            fields = DynamicPageSchemaEngine.parseShorthandFields("Item:TEXT|Cost:NUMBER")
        )
        val pageId = aiRepo.saveDynamicPage(
            DynamicPageEntity(
                slug = "warranty_vault",
                title = "Warranty Vault",
                description = "Track receipts",
                schemaJson = DynamicPageSchemaEngine.encodeSchema(initialSchema)
            )
        )
        val recId = aiRepo.saveDynamicPageRecord(
            DynamicPageRecordEntity(pageId = pageId, dataJson = """{"item":"Router","cost":"12000"}""")
        )
        val loadedPage = aiRepo.getDynamicPageById(pageId)!!
        aiRepo.updateDynamicPage(loadedPage.copy(title = "Home Warranty Vault"))

        val recordsAfterEdit = aiRepo.observeDynamicPageRecords(pageId).first()
        assertEquals(1, recordsAfterEdit.size)
        assertEquals(recId, recordsAfterEdit.first().id)
        assertEquals("Home Warranty Vault", aiRepo.getDynamicPageById(pageId)?.title)

        // Level 4 policy must remain locked non-autonomous
        val policies = aiRepo.ensureDefaultPermissionPolicies()
        val level4 = policies.first { it.tier == PermissionTier.LEVEL_4_HIGH_IMPACT.name }
        assertFalse(level4.allowAutonomous)
    }

    @Test
    fun externalConnectorService_refreshesExpiredOAuthTokenAndRunsRealEndpoints() = runTest {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        try {
            server.createContext("/oauth/token") { ex ->
                val resp = """{"access_token":"fresh-access-token","token_type":"Bearer"}""".toByteArray()
                ex.sendResponseHeaders(200, resp.size.toLong())
                ex.responseBody.use { it.write(resp) }
            }
            server.createContext("/gmail/profile") { ex ->
                val auth = ex.requestHeaders.getFirst("Authorization").orEmpty()
                if (auth == "Bearer fresh-access-token") {
                    val resp = """{"emailAddress":"user@example.com"}""".toByteArray()
                    ex.sendResponseHeaders(200, resp.size.toLong())
                    ex.responseBody.use { it.write(resp) }
                } else {
                    val resp = """{"error":"expired"}""".toByteArray()
                    ex.sendResponseHeaders(401, resp.size.toLong())
                    ex.responseBody.use { it.write(resp) }
                }
            }
            server.createContext("/botsecret123/getMe") { ex ->
                val resp = """{"ok":true,"result":{"username":"pda_test_bot"}}""".toByteArray()
                ex.sendResponseHeaders(200, resp.size.toLong())
                ex.responseBody.use { it.write(resp) }
            }
            server.start()

            prefsRepo.updatePrivacyMode(PrivacyMode.CONTROLLED_CLOUD)
            val connector = ExternalConnectorService(aiRepo, prefsRepo, keystore)

            // 1. OAuth 401 -> refresh -> 200 retry flow
            val oauthSlot = KeystoreCryptoManager.integrationSlot(9001L)
            connector.saveCredentialBundle(
                oauthSlot,
                OAuthCredentialBundle(
                    accessToken = "stale-token",
                    refreshToken = "refresh-xyz",
                    clientId = "pda-client",
                    tokenEndpoint = "http://127.0.0.1:$port/oauth/token"
                )
            )
            val gmailId = aiRepo.saveExternalIntegration(
                ExternalIntegrationEntity(
                    name = "Gmail Test",
                    integrationType = IntegrationKind.GMAIL_API.name,
                    baseUrl = "http://127.0.0.1:$port/gmail/profile",
                    accountIdentifier = "user@example.com",
                    secretSlot = oauthSlot
                )
            )
            val gmailEntity = aiRepo.getExternalIntegrationsSync().first { it.id == gmailId }
            val gmailRes = connector.testConnection(gmailEntity)
            assertTrue(gmailRes.success)
            assertTrue(gmailRes.message.contains("refresh"))
            assertEquals("fresh-access-token", connector.readCredentialBundle(oauthSlot).accessToken)

            // 2. Telegram getMe real endpoint
            val tgSlot = KeystoreCryptoManager.integrationSlot(9002L)
            connector.saveCredentialBundle(tgSlot, OAuthCredentialBundle(accessToken = "secret123"))
            val tgId = aiRepo.saveExternalIntegration(
                ExternalIntegrationEntity(
                    name = "TG Test",
                    integrationType = IntegrationKind.TELEGRAM_BOT.name,
                    baseUrl = "http://127.0.0.1:$port",
                    accountIdentifier = "@pda_test_bot",
                    secretSlot = tgSlot
                )
            )
            val tgEntity = aiRepo.getExternalIntegrationsSync().first { it.id == tgId }
            val tgRes = connector.testConnection(tgEntity)
            assertTrue(tgRes.success)
            assertTrue(tgRes.payloadPreview.contains("pda_test_bot"))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun offlineMessageQueue_dispatchesGmailWithRefreshTelegramAndPreservesFutureScheduled() = runTest {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        try {
            server.createContext("/oauth/token") { ex ->
                val resp = """{"access_token":"fresh-gmail-token","token_type":"Bearer"}""".toByteArray()
                ex.sendResponseHeaders(200, resp.size.toLong())
                ex.responseBody.use { it.write(resp) }
            }
            server.createContext("/gmail/users/me/messages/send") { ex ->
                val auth = ex.requestHeaders.getFirst("Authorization").orEmpty()
                if (auth == "Bearer fresh-gmail-token") {
                    val resp = """{"id":"gmail-msg-42"}""".toByteArray()
                    ex.sendResponseHeaders(200, resp.size.toLong())
                    ex.responseBody.use { it.write(resp) }
                } else {
                    val resp = """{"error":"expired"}""".toByteArray()
                    ex.sendResponseHeaders(401, resp.size.toLong())
                    ex.responseBody.use { it.write(resp) }
                }
            }
            server.createContext("/botsecret123/sendMessage") { ex ->
                val resp = """{"ok":true,"result":{"message_id":777}}""".toByteArray()
                ex.sendResponseHeaders(200, resp.size.toLong())
                ex.responseBody.use { it.write(resp) }
            }
            server.start()

            prefsRepo.updatePrivacyMode(PrivacyMode.CONTROLLED_CLOUD)
            val connector = ExternalConnectorService(aiRepo, prefsRepo, keystore)

            val gmailSlot = KeystoreCryptoManager.integrationSlot(9101L)
            connector.saveCredentialBundle(
                gmailSlot,
                OAuthCredentialBundle(
                    accessToken = "stale-gmail-token",
                    refreshToken = "gmail-refresh-abc",
                    clientId = "pda-client",
                    tokenEndpoint = "http://127.0.0.1:$port/oauth/token"
                )
            )
            aiRepo.saveExternalIntegration(
                ExternalIntegrationEntity(
                    name = "Gmail Queue",
                    integrationType = IntegrationKind.GMAIL_API.name,
                    baseUrl = "http://127.0.0.1:$port/gmail",
                    accountIdentifier = "me@example.com",
                    secretSlot = gmailSlot,
                    enabled = true
                )
            )

            val tgSlot = KeystoreCryptoManager.integrationSlot(9102L)
            connector.saveCredentialBundle(tgSlot, OAuthCredentialBundle(accessToken = "secret123"))
            aiRepo.saveExternalIntegration(
                ExternalIntegrationEntity(
                    name = "Telegram Queue",
                    integrationType = IntegrationKind.TELEGRAM_BOT.name,
                    baseUrl = "http://127.0.0.1:$port",
                    accountIdentifier = "123456",
                    secretSlot = tgSlot,
                    enabled = true
                )
            )

            val now = System.currentTimeMillis()
            val emailId = aiRepo.enqueueMessage(
                QueuedMessageEntity(
                    idempotencyKey = "email-q-1",
                    channel = QueuedMessageChannel.EMAIL.name,
                    recipient = "friend@example.com",
                    subject = "PDA Update",
                    body = "Queued email test",
                    scheduledAtMillis = now - 1_000L,
                    status = QueuedMessageStatus.WAITING_FOR_INTERNET.name,
                    preApproved = true,
                    requiresFinalConfirmation = false
                )
            )
            val tgMsgId = aiRepo.enqueueMessage(
                QueuedMessageEntity(
                    idempotencyKey = "tg-q-1",
                    channel = QueuedMessageChannel.TELEGRAM.name,
                    recipient = "123456",
                    subject = "",
                    body = "Queued TG message",
                    scheduledAtMillis = now - 1_000L,
                    status = QueuedMessageStatus.WAITING_FOR_INTERNET.name,
                    preApproved = true,
                    requiresFinalConfirmation = false
                )
            )
            val futureId = aiRepo.enqueueMessage(
                QueuedMessageEntity(
                    idempotencyKey = "tg-q-future",
                    channel = QueuedMessageChannel.TELEGRAM.name,
                    recipient = "123456",
                    subject = "",
                    body = "Future scheduled",
                    scheduledAtMillis = now + 600_000L,
                    status = QueuedMessageStatus.WAITING_FOR_INTERNET.name,
                    preApproved = true,
                    requiresFinalConfirmation = false
                )
            )

            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val nc = ShadowNetworkCapabilities.newInstance()
            Shadows.shadowOf(nc).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            Shadows.shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, nc)

            val queueMgr = OfflineMessageQueueManager(context, aiRepo, prefsRepo, keystore)
            queueMgr.onConnectivityRestored()
            queueMgr.processSingleMessage(emailId)
            queueMgr.processSingleMessage(tgMsgId)

            val emailRow = aiRepo.getQueuedMessageById(emailId)!!
            assertEquals(QueuedMessageStatus.SENT.name, emailRow.status)
            assertEquals("gmail-msg-42", emailRow.externalMessageId)

            val tgRow = aiRepo.getQueuedMessageById(tgMsgId)!!
            assertEquals(QueuedMessageStatus.SENT.name, tgRow.status)
            assertEquals("777", tgRow.externalMessageId)

            val futureRow = aiRepo.getQueuedMessageById(futureId)!!
            assertEquals(QueuedMessageStatus.SCHEDULED.name, futureRow.status)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun externalConnectorService_pkceAuthUrlExchangeAndRevokeLifecycle() = runTest {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        var revokeCalled = false
        try {
            server.createContext("/oauth/token") { ex ->
                val resp = """{"access_token":"pkce-access-1","refresh_token":"pkce-refresh-1","token_type":"Bearer"}""".toByteArray()
                ex.sendResponseHeaders(200, resp.size.toLong())
                ex.responseBody.use { it.write(resp) }
            }
            server.createContext("/oauth/revoke") { ex ->
                revokeCalled = true
                val resp = """{}""".toByteArray()
                ex.sendResponseHeaders(200, resp.size.toLong())
                ex.responseBody.use { it.write(resp) }
            }
            server.start()

            prefsRepo.updatePrivacyMode(PrivacyMode.CONTROLLED_CLOUD)
            val connector = ExternalConnectorService(aiRepo, prefsRepo, keystore)
            val id = aiRepo.saveExternalIntegration(
                ExternalIntegrationEntity(
                    name = "Google Drive OAuth",
                    integrationType = IntegrationKind.GOOGLE_DRIVE.name,
                    baseUrl = "https://www.googleapis.com/drive/v3",
                    accountIdentifier = "owner@example.com"
                )
            )
            val entity = aiRepo.getExternalIntegrationsSync().first { it.id == id }
            val (authUrl, session) = connector.createOAuthPkceAuthorizationRequest(
                integration = entity,
                clientId = "demo-client-id",
                tokenEndpoint = "http://127.0.0.1:$port/oauth/token"
            ).getOrThrow()

            assertTrue(authUrl.contains("code_challenge_method=S256"))
            assertTrue(authUrl.contains("com.nextr.pda"))
            assertTrue(authUrl.contains("drive.readonly"))

            // Mismatched CSRF state must reject
            val badCallback = Uri.parse("${ExternalConnectorService.OAUTH_REDIRECT_URI}?code=abc&state=wrong")
            val badRes = connector.exchangeAuthorizationCode(entity, session, badCallback)
            assertFalse(badRes.success)

            // Valid callback exchanges code and stores tokens
            val okCallback = Uri.parse("${ExternalConnectorService.OAUTH_REDIRECT_URI}?code=authcode123&state=${session.state}")
            val okRes = connector.exchangeAuthorizationCode(entity, session, okCallback)
            assertTrue(okRes.success)

            val connected = aiRepo.getExternalIntegrationsSync().first { it.id == id }
            assertTrue(connected.isConnected)
            assertEquals("CONNECTED", connected.connectionStatus)
            val stored = connector.readCredentialBundle(connected.secretSlot)
            assertEquals("pkce-access-1", stored.accessToken)
            assertEquals("pkce-refresh-1", stored.refreshToken)

            // Revoke wipes Keystore and sends revoke request
            connector.saveCredentialBundle(
                connected.secretSlot,
                stored.copy(revokeEndpoint = "http://127.0.0.1:$port/oauth/revoke")
            )
            val revokeRes = connector.revokeCredentials(connected)
            assertTrue(revokeRes.success)
            assertTrue(revokeCalled)
            val revoked = aiRepo.getExternalIntegrationsSync().first { it.id == id }
            assertFalse(revoked.isConnected)
            assertEquals("REVOKED", revoked.connectionStatus)
            assertEquals("", connector.readCredentialBundle(revoked.secretSlot).accessToken)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun controlledDevAdvisor_loadsRealBundledKotlinSourceFromAssets() {
        val mod = ControlledDevAdvisor.inspectedModules.first()
        val loaded = ControlledDevAdvisor.loadRealModuleSource(context, mod)
        assertTrue(loaded.isSuccess)
        val source = loaded.getOrThrow()
        assertTrue(source.contains("class OfflineCommandProcessor"))
        assertTrue(source.lines().size > 50)
    }

    @Test
    fun aiRouter_blocksTestAndDiscoveryWhenPrivate_fallsBackOnEmptyReplyAndProtectsWeeklyPlan() = runTest {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        var hitNetworkDuringLockdown = false
        try {
            server.createContext("/empty-primary") { ex ->
                val resp = """{"reply":""}""".toByteArray()
                ex.sendResponseHeaders(200, resp.size.toLong())
                ex.responseBody.use { it.write(resp) }
            }
            server.createContext("/plan-fallback") { ex ->
                val body = ex.requestBody.bufferedReader().readText()
                assertFalse(body.contains("secret@example.com"))
                val resp = """{"reply":"{\"summary\":\"Safe plan\",\"items\":[{\"title\":\"Review\",\"dayOffset\":0,\"startHour\":9,\"durationMinutes\":45,\"category\":\"Study\"}]}"}""".toByteArray()
                ex.sendResponseHeaders(200, resp.size.toLong())
                ex.responseBody.use { it.write(resp) }
            }
            server.createContext("/v1/models") { ex ->
                hitNetworkDuringLockdown = true
                val resp = """{"data":[]}""".toByteArray()
                ex.sendResponseHeaders(200, resp.size.toLong())
                ex.responseBody.use { it.write(resp) }
            }
            server.start()

            val primaryId = aiRepo.saveAiProvider(
                AiProviderConfigEntity(
                    name = "Empty Primary",
                    providerType = AiProviderKind.CUSTOM_REST.name,
                    baseUrl = "http://127.0.0.1:$port",
                    endpointPath = "/empty-primary",
                    authMethod = AiAuthMethod.NONE.name,
                    modelName = "empty-m1",
                    requestFormat = AiRequestFormat.CUSTOM_JSON_TEMPLATE.name,
                    responseJsonPath = "reply",
                    enabled = true,
                    isDefault = true
                )
            )
            val fallbackId = aiRepo.saveAiProvider(
                AiProviderConfigEntity(
                    name = "Plan Fallback",
                    providerType = AiProviderKind.CUSTOM_REST.name,
                    baseUrl = "http://127.0.0.1:$port",
                    endpointPath = "/plan-fallback",
                    authMethod = AiAuthMethod.NONE.name,
                    modelName = "plan-m2",
                    requestFormat = AiRequestFormat.CUSTOM_JSON_TEMPLATE.name,
                    responseJsonPath = "reply",
                    enabled = true
                )
            )
            val convId = aiRepo.createConversation("Model Sync Chat", "ENGLISH", providerId = primaryId, modelName = "empty-m1")
            val primaryRow = aiRepo.getAiProviderById(primaryId)!!
            aiRepo.saveAiProvider(primaryRow.copy(modelName = "empty-m1-v2"))
            assertEquals("empty-m1-v2", aiRepo.getConversationById(convId)?.modelName)

            prefsRepo.updateModelRouting(
                ModelRoutingConfig(chatProviderId = primaryId, summaryProviderId = primaryId, fallbackProviderId = fallbackId)
            )
            val router = AiRouter(aiRepo, prefsRepo, keystore)

            // 1. Offline / Local Private mode must block testProviderConnection and fetchAvailableModels
            prefsRepo.updatePrivacyMode(PrivacyMode.LOCAL_PRIVATE)
            val openAiForModels = AiProviderConfigEntity(
                name = "Locked OpenAI",
                providerType = AiProviderKind.OPENAI_COMPATIBLE.name,
                baseUrl = "http://127.0.0.1:$port/v1",
                authMethod = AiAuthMethod.NONE.name,
                modelName = "gpt-4o-mini"
            )
            val testBlocked = router.testProviderConnection(openAiForModels)
            assertFalse(testBlocked.success)
            val discoveryBlocked = router.fetchAvailableModels(openAiForModels)
            assertTrue(discoveryBlocked.isFailure)
            assertFalse(hitNetworkDuringLockdown)

            // 2. AI mode: empty primary reply triggers fallback + weekly plan redacts PII and falls back
            prefsRepo.updatePrivacyMode(PrivacyMode.AI_PROCESSING)
            val plan = router.generateWeeklyPlan("Plan for secret@example.com", "System context")
            assertEquals("Safe plan", plan.summary)
            assertEquals(1, plan.items.size)
            assertEquals(1, aiRepo.getAiProviderById(fallbackId)?.requestsToday)
            assertEquals(0, aiRepo.getAiProviderById(primaryId)?.requestsToday)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun offlineCommandProcessor_enforcesMemoryEnabledAndSensitiveFlags() = runTest {
        aiRepo.saveMemory(
            MemoryEntity(
                category = MemoryCategory.USER_FACT.name,
                title = "Coffee Habit",
                content = "Drinks green tea in morning",
                userApproved = true,
                isSensitive = false
            )
        )
        aiRepo.saveMemory(
            MemoryEntity(
                category = MemoryCategory.IMPORTANT_INFO.name,
                title = "Bank Secret",
                content = "Private bank vault code",
                userApproved = true,
                isSensitive = true
            )
        )
        aiRepo.saveMemory(
            MemoryEntity(
                category = MemoryCategory.PREFERENCE.name,
                title = "Pending Note",
                content = "Unapproved morning preference",
                userApproved = false,
                isSensitive = false
            )
        )

        val processor = OfflineCommandProcessor(prodRepo, aiRepo, prefsRepo)

        // Memory disabled -> recall & search must exclude memories
        prefsRepo.updateMemoryEnabled(false)
        val disabledRecall = processor.process("What do you remember?")
        assertTrue(disabledRecall.reply.contains("disabled", ignoreCase = true))
        val disabledSearch = processor.process("Search vault")
        assertFalse(disabledSearch.reply.contains("Private bank vault code"))

        // Memory enabled, sensitive sharing disabled -> only non-sensitive approved returned
        prefsRepo.updateMemoryEnabled(true)
        prefsRepo.updatePrivacyCategories(PrivacyCategoryPermissions(shareSensitiveMemories = false))
        val safeRecall = processor.process("What do you remember?")
        assertTrue(safeRecall.reply.contains("Drinks green tea"))
        assertFalse(safeRecall.reply.contains("Private bank vault code"))
        assertFalse(safeRecall.reply.contains("Unapproved morning preference"))
    }

    @Test
    fun appCheckAndFirebaseProvider_handleMissingGoogleServicesGracefully() = runTest {
        configureAppCheck(context, null)
        val result = FirebaseGeminiAiProvider().testConnection(
            config = AiProviderConfigEntity(
                name = "Firebase Gemini",
                providerType = AiProviderKind.FIREBASE_GEMINI.name,
                modelName = "gemini-4-hydrogen"
            ),
            apiKey = null
        )
        assertFalse(result.success)
        assertTrue(result.message.contains("google-services.json", ignoreCase = true) || result.message.contains("Firebase", ignoreCase = true))
    }

    @Test
    fun migration_4_to_5_preservesMemoriesAndCreatesAllOsTables() = runTest {
        val dbFile = File(context.cacheDir, "pda_v4_mig_test.db").apply { delete() }
        val opener = FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbFile.absolutePath)
                .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(4) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS personal_memories (
                                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                category TEXT NOT NULL,
                                title TEXT NOT NULL,
                                content TEXT NOT NULL,
                                userApproved INTEGER NOT NULL,
                                isSensitive INTEGER NOT NULL,
                                createdAtMillis INTEGER NOT NULL,
                                updatedAtMillis INTEGER NOT NULL
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            """
                            INSERT INTO personal_memories (category, title, content, userApproved, isSensitive, createdAtMillis, updatedAtMillis)
                            VALUES ('USER_FACT', 'Legacy Fact', 'Stored before v5', 1, 0, 1000, 1000)
                            """.trimIndent()
                        )
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        opener.writableDatabase.use { v4Db ->
            PdaDatabase.MIGRATION_4_5.migrate(v4Db)
            v4Db.query("SELECT title, projectScope, confidenceScore FROM personal_memories WHERE title = 'Legacy Fact'").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("Legacy Fact", c.getString(0))
                assertEquals("", c.getString(1))
            }
            val expectedTables = listOf(
                "workflows", "workflow_run_logs", "agent_profiles", "agent_task_runs",
                "voice_sessions", "recovery_events", "security_events", "learning_quizzes",
                "project_context_profiles"
            )
            expectedTables.forEach { table ->
                v4Db.query("SELECT name FROM sqlite_master WHERE type='table' AND name='$table'").use { c ->
                    assertTrue("Missing table $table after MIGRATION_4_5", c.moveToFirst())
                }
            }
        }
        dbFile.delete()
    }
}
