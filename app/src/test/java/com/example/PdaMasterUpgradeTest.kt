package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.AgentToolRegistry
import com.example.core.ai.AttachmentType
import com.example.core.ai.ChatAttachment
import com.example.core.ai.ChatAttachmentCodec
import com.example.core.ai.GeminiRestAdapter
import com.example.core.ai.OpenAiCompatibleAdapter
import com.example.core.ai.SearchOutcome
import com.example.core.ai.SearchProvider
import com.example.core.ai.ToolProposal
import com.example.core.device.DeviceIntegrationManager
import com.example.core.integrations.ExternalConnectorService
import com.example.core.integrations.OAuthCredentialBundle
import com.example.core.knowledge.KnowledgeDocumentExtractor
import com.example.core.notifications.ReminderScheduler
import com.example.core.offline.OfflineCommandProcessor
import com.example.core.security.KeystoreCryptoManager
import com.example.core.security.SecurityCenterManager
import com.example.core.security.SecurityScope
import com.example.core.sharing.ConversationExporter
import com.example.core.sharing.ExportFormat
import com.example.core.voice.VoiceController
import com.example.data.local.PdaDatabase
import com.example.data.local.entity.AiAuthMethod
import com.example.data.local.entity.AiProviderConfigEntity
import com.example.data.local.entity.AiProviderKind
import com.example.data.local.entity.ChatMessageEntity
import com.example.data.local.entity.ExternalIntegrationEntity
import com.example.data.local.entity.FinanceTransactionEntity
import com.example.data.local.entity.IntegrationKind
import com.example.data.local.entity.MemoryCategory
import com.example.data.local.entity.MemoryEntity
import com.example.data.local.entity.NoteEntity
import com.example.data.local.entity.PlannerEventEntity
import com.example.data.local.entity.TaskEntity
import com.example.data.local.entity.TransactionType
import com.example.data.preferences.PrivacyCategoryPermissions
import com.example.data.preferences.PrivacyMode
import com.example.data.preferences.SearchProviderType
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.AiAndMemoryRepository
import com.example.data.repository.BackupRepository
import com.example.data.repository.LifeModulesRepository
import com.example.data.repository.ProductivityRepository
import com.example.ui.assistant.AssistantViewModel
import com.example.ui.assistant.VoiceCaptureMode
import com.example.ui.components.MarkdownBlock
import com.example.ui.components.parseMarkdownBlocks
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PdaMasterUpgradeTest {

    private lateinit var context: Context
    private lateinit var db: PdaDatabase
    private lateinit var prodRepo: ProductivityRepository
    private lateinit var lifeRepo: LifeModulesRepository
    private lateinit var aiRepo: AiAndMemoryRepository
    private lateinit var prefsRepo: UserPreferencesRepository
    private lateinit var keystore: KeystoreCryptoManager
    private lateinit var securityCenter: SecurityCenterManager
    private lateinit var toolRegistry: AgentToolRegistry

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
            "pda_sec_code_a_lock_until",
            "pda_sec_code_b_lock_until",
            "pda_sec_code_a_fails",
            "pda_sec_code_b_fails"
        ).forEach { keystore.clearSecret(it) }
        securityCenter = SecurityCenterManager(context, keystore)
        securityCenter.setOrChangeCode(SecurityScope.CODE_A, "1122")
        val fakeSearch = object : SearchProvider {
            override suspend fun search(query: String, providerType: SearchProviderType): SearchOutcome =
                SearchOutcome.Unavailable("Disabled in test")
        }
        toolRegistry = AgentToolRegistry(
            productivityRepo = prodRepo,
            lifeModulesRepo = lifeRepo,
            aiMemoryRepo = aiRepo,
            searchProvider = fakeSearch,
            deviceManager = DeviceIntegrationManager(context),
            reminderScheduler = ReminderScheduler(context),
            preferencesRepo = prefsRepo,
            securityCenterManager = securityCenter
        )
    }

    @After
    fun teardown() {
        db.close()
    }

    @Test
    fun roomMigration3To4_preservesChatsAndCreatesToolConfigs() = runTest {
        val dbFile = File(context.cacheDir, "migration_v3_to_v4_test.db")
        if (dbFile.exists()) dbFile.delete()

        val helper = object : SQLiteOpenHelper(context, dbFile.absolutePath, null, 3) {
            override fun onCreate(sqlDb: SQLiteDatabase) {
                sqlDb.execSQL(
                    "CREATE TABLE IF NOT EXISTS conversations (" +
                        "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "title TEXT NOT NULL, languageCode TEXT NOT NULL, providerId INTEGER, " +
                        "modelName TEXT NOT NULL, isArchived INTEGER NOT NULL, " +
                        "createdAtMillis INTEGER NOT NULL, updatedAtMillis INTEGER NOT NULL)"
                )
                sqlDb.execSQL(
                    "CREATE TABLE IF NOT EXISTS chat_messages (" +
                        "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "conversationId INTEGER NOT NULL, role TEXT NOT NULL, content TEXT NOT NULL, " +
                        "toolProposalJson TEXT, timestampMillis INTEGER NOT NULL)"
                )
                sqlDb.execSQL(
                    "INSERT INTO conversations (id, title, languageCode, providerId, modelName, isArchived, createdAtMillis, updatedAtMillis) " +
                        "VALUES (7, 'Legacy v3 Chat', 'ENGLISH', NULL, '', 0, 1000, 2000)"
                )
                sqlDb.execSQL(
                    "INSERT INTO chat_messages (id, conversationId, role, content, toolProposalJson, timestampMillis) " +
                        "VALUES (11, 7, 'USER', 'Hello v3', NULL, 1500)"
                )
            }

            override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }
        helper.writableDatabase.close()

        val openHelper = FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbFile.absolutePath)
                .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(4) {
                    override fun onCreate(db: SupportSQLiteDatabase) = Unit
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                        PdaDatabase.MIGRATION_3_4.migrate(db)
                    }
                })
                .build()
        )
        val migrated = openHelper.writableDatabase
        migrated.query("SELECT title, isPinned FROM conversations WHERE id = 7").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Legacy v3 Chat", c.getString(0))
            assertEquals(0, c.getInt(1))
        }
        migrated.query("SELECT content, attachmentsJson, agentTraceJson, providerMeta FROM chat_messages WHERE id = 11").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Hello v3", c.getString(0))
            assertEquals("[]", c.getString(1))
            assertEquals("", c.getString(2))
            assertEquals("", c.getString(3))
        }
        migrated.query("SELECT name FROM sqlite_master WHERE type='table' AND name='tool_configs'").use { c ->
            assertTrue(c.moveToFirst())
        }
        openHelper.close()
        dbFile.delete()
    }

    @Test
    fun conversationPinSearchEditClearAndBackupV4_workEndToEnd() = runTest {
        val c1 = aiRepo.createConversation("Alpha Older", "ENGLISH")
        val c2 = aiRepo.createConversation("Beta Newer", "ENGLISH")
        aiRepo.setConversationPinned(c1, true)

        val ordered = aiRepo.conversations.first()
        assertEquals(c1, ordered.first().id)
        assertTrue(ordered.first().isPinned)

        val u1 = aiRepo.addMessage(
            ChatMessageEntity(
                conversationId = c1,
                role = "USER",
                content = "Check my Galaxy A25 battery checklist",
                timestampMillis = 100L
            )
        )
        aiRepo.addMessage(
            ChatMessageEntity(
                conversationId = c1,
                role = "ASSISTANT",
                content = "Battery checklist ready",
                timestampMillis = 200L
            )
        )
        aiRepo.addMessage(
            ChatMessageEntity(
                conversationId = c1,
                role = "USER",
                content = "Follow up question",
                timestampMillis = 300L
            )
        )

        val matches = aiRepo.searchMessagesByContentSync("Galaxy A25")
        assertTrue(matches.any { it.conversationId == c1 })
        assertFalse(matches.any { it.conversationId == c2 })

        // Backup v4 export + clear + restore
        aiRepo.setToolEnabled("web_search", false)
        val backupJson = BackupRepository(db).exportBackupJson()
        assertTrue(backupJson.contains("Galaxy A25"))

        val updated = aiRepo.editUserMessageAndTrimFollowing(c1, u1, "Updated battery prompt")
        assertEquals("Updated battery prompt", updated?.content)
        assertEquals(1, aiRepo.observeMessages(c1).first().size)

        aiRepo.clearConversationMessages(c1)
        assertTrue(aiRepo.observeMessages(c1).first().isEmpty())

        val restored = BackupRepository(db).restoreFromJson(backupJson)
        assertTrue(restored.isSuccess)
        assertEquals(3, aiRepo.observeMessages(c1).first().size)
        assertFalse(aiRepo.isToolEnabled("web_search"))
    }

    @Test
    fun markdownParser_parsesPipeTablesHeadingsListsQuotesAndCodeBlocks() {
        val md = """
            # Release Summary

            | Feature | Status | Notes |
            | :--- | :---: | ---: |
            | Tables | Ready | Fast |
            | Export | PDF | Local |

            - First bullet
            1. Step one
            > Quoted note
            ---
            ```kotlin
            println("PDA")
            ```
        """.trimIndent()

        val blocks = parseMarkdownBlocks(md)
        assertTrue(blocks.any { it is MarkdownBlock.Heading && it.level == 1 && it.text == "Release Summary" })
        val table = blocks.filterIsInstance<MarkdownBlock.TableBlock>().first()
        assertEquals(listOf("Feature", "Status", "Notes"), table.headers)
        assertEquals(2, table.rows.size)
        assertEquals(listOf("Tables", "Ready", "Fast"), table.rows[0])
        assertTrue(blocks.any { it is MarkdownBlock.BulletItem && it.text == "First bullet" })
        assertTrue(blocks.any { it is MarkdownBlock.NumberedItem && it.number == "1" })
        assertTrue(blocks.any { it is MarkdownBlock.QuoteBlock && it.text == "Quoted note" })
        assertTrue(blocks.contains(MarkdownBlock.DividerBlock))
        assertTrue(blocks.any { it is MarkdownBlock.CodeBlock && it.language == "kotlin" && it.code.contains("PDA") })
    }

    @Test
    fun documentExtractorAndAttachmentCodec_extractDocxXlsxAndRoundTrip() {
        // Synthetic .docx zip
        val docxBytes = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zos ->
                zos.putNextEntry(ZipEntry("word/document.xml"))
                zos.write(
                    """
                    <w:document><w:body>
                      <w:p><w:r><w:t>Hello PDA DOCX</w:t></w:r></w:p>
                      <w:p><w:r><w:t>Second line</w:t></w:r></w:p>
                    </w:body></w:document>
                    """.trimIndent().toByteArray()
                )
                zos.closeEntry()
            }
        }.toByteArray()
        val docxText = KnowledgeDocumentExtractor.extractDocxText(docxBytes)
        assertTrue(docxText.contains("Hello PDA DOCX"))
        assertTrue(docxText.contains("Second line"))

        // Synthetic .xlsx zip with sharedStrings
        val xlsxBytes = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zos ->
                zos.putNextEntry(ZipEntry("xl/sharedStrings.xml"))
                zos.write(
                    """
                    <sst><si><t>Budget</t></si><si><t>Fuel</t></si></sst>
                    """.trimIndent().toByteArray()
                )
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
                zos.write(
                    """
                    <worksheet><sheetData>
                      <row><c t="s"><v>0</v></c><c><v>5000</v></c></row>
                      <row><c t="s"><v>1</v></c><c><v>1200</v></c></row>
                    </sheetData></worksheet>
                    """.trimIndent().toByteArray()
                )
                zos.closeEntry()
            }
        }.toByteArray()
        val xlsxText = KnowledgeDocumentExtractor.extractXlsxText(xlsxBytes)
        assertTrue(xlsxText.contains("Budget | 5000"))
        assertTrue(xlsxText.contains("Fuel | 1200"))

        val longAttachment = ChatAttachment(
            id = "att1",
            title = "report.docx",
            type = AttachmentType.DOCUMENT,
            mimeType = "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            extractedText = "X".repeat(2000),
            imageBase64 = "SHOULD_NOT_BE_SERIALIZED"
        )
        val decoded = ChatAttachmentCodec.decode(ChatAttachmentCodec.encode(listOf(longAttachment)))
        assertEquals(1, decoded.size)
        assertEquals(600, decoded.first().extractedText.length)
        assertEquals("", decoded.first().imageBase64)
    }

    @Test
    fun multimodalAdapters_sendVisionPayloadsAndModelOverride() = runTest {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        var capturedOpenAiBody = ""
        var capturedGeminiBody = ""
        var capturedGeminiPath = ""
        try {
            server.createContext("/v1/chat/completions") { ex ->
                capturedOpenAiBody = ex.requestBody.bufferedReader().readText()
                val resp = """{"choices":[{"message":{"content":"OpenAI vision ok"}}]}""".toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, resp.size.toLong())
                ex.responseBody.use { it.write(resp) }
            }
            server.createContext("/v1beta/") { ex ->
                capturedGeminiPath = ex.requestURI.toString()
                capturedGeminiBody = ex.requestBody.bufferedReader().readText()
                val resp = """{"candidates":[{"content":{"parts":[{"text":"Gemini vision ok"}]}}]}""".toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, resp.size.toLong())
                ex.responseBody.use { it.write(resp) }
            }
            server.start()

            val attachments = listOf(
                ChatAttachment(
                    id = "img1",
                    title = "receipt.jpg",
                    type = AttachmentType.IMAGE,
                    mimeType = "image/jpeg",
                    imageBase64 = "AQID"
                ),
                ChatAttachment(
                    id = "doc1",
                    title = "notes.txt",
                    type = AttachmentType.DOCUMENT,
                    mimeType = "text/plain",
                    extractedText = "Invoice #992 total 450 PKR"
                )
            )

            val openAiConfig = AiProviderConfigEntity(
                name = "Test OpenAI",
                providerType = AiProviderKind.OPENAI_COMPATIBLE.name,
                baseUrl = "http://127.0.0.1:$port/v1",
                authMethod = AiAuthMethod.NONE.name,
                modelName = "gpt-4o-mini"
            )
            val openAiReply = OpenAiCompatibleAdapter().streamChat(
                config = openAiConfig,
                apiKey = null,
                history = emptyList(),
                userMessage = "Summarize this",
                systemInstructionText = "System",
                attachments = attachments,
                modelOverride = "gpt-4o",
                onPartialText = {}
            )
            assertEquals("OpenAI vision ok", openAiReply)
            assertTrue(capturedOpenAiBody.contains("\"model\":\"gpt-4o\""))
            assertTrue(capturedOpenAiBody.contains("data:image/jpeg;base64,AQID"))
            assertTrue(capturedOpenAiBody.contains("Invoice #992 total 450 PKR"))

            val geminiConfig = AiProviderConfigEntity(
                name = "Test Gemini REST",
                providerType = AiProviderKind.GEMINI_REST.name,
                baseUrl = "http://127.0.0.1:$port/v1beta",
                endpointPath = "",
                authMethod = AiAuthMethod.NONE.name,
                modelName = "gemini-2.5-flash"
            )
            val geminiReply = GeminiRestAdapter().streamChat(
                config = geminiConfig,
                apiKey = null,
                history = emptyList(),
                userMessage = "Read receipt",
                systemInstructionText = "System",
                attachments = attachments,
                modelOverride = "gemini-2.5-pro",
                onPartialText = {}
            )
            assertEquals("Gemini vision ok", geminiReply)
            assertTrue(capturedGeminiPath.contains("gemini-2.5-pro"))
            assertTrue(capturedGeminiBody.contains("\"inlineData\""))
            assertTrue(capturedGeminiBody.contains("\"data\":\"AQID\""))
            assertTrue(capturedGeminiBody.contains("Invoice #992 total 450 PKR"))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun toolRegistry_executesReadToolsAndBlocksDisabledTools() = runTest {
        assertTrue(AgentToolRegistry.toolCatalog.size >= 25)
        prodRepo.saveTask(TaskEntity(title = "Prepare Tax Return", priority = "HIGH"))
        prodRepo.saveNote(NoteEntity(title = "Fiber Account", content = "ID 88421", category = "Home"))
        aiRepo.saveMemory(
            MemoryEntity(
                category = MemoryCategory.USER_FACT.name,
                title = "Home City",
                content = "Lives in Lahore",
                userApproved = true
            )
        )
        lifeRepo.addTransaction(
            FinanceTransactionEntity(
                type = TransactionType.EXPENSE.name,
                amountPkr = 3500.0,
                category = "Utilities",
                title = "Internet Bill",
                dateEpochDay = LocalDate.now().toEpochDay()
            )
        )

        val taskRead = toolRegistry.executeProposal(
            ToolProposal(tool = "list_tasks", summary = "List tasks", params = mapOf("query" to "Tax")),
            SearchProviderType.WIKIPEDIA_OPEN
        )
        assertTrue(taskRead.success)
        assertTrue(taskRead.message.contains("Prepare Tax Return"))

        val noteRead = toolRegistry.executeProposal(
            ToolProposal(tool = "search_notes", summary = "Search notes", params = mapOf("query" to "Fiber")),
            SearchProviderType.WIKIPEDIA_OPEN
        )
        assertTrue(noteRead.success)
        assertTrue(noteRead.message.contains("88421"))

        val memRead = toolRegistry.executeProposal(
            ToolProposal(tool = "search_memories", summary = "Search memories", params = mapOf("query" to "Lahore")),
            SearchProviderType.WIKIPEDIA_OPEN
        )
        assertTrue(memRead.success)
        assertTrue(memRead.message.contains("Lahore"))

        val finBlocked = toolRegistry.executeProposal(
            ToolProposal(tool = "summarize_finance_month", summary = "Finance summary", params = emptyMap()),
            SearchProviderType.WIKIPEDIA_OPEN
        )
        assertFalse(finBlocked.success)
        assertTrue(finBlocked.message.contains("Privacy Center", ignoreCase = true))

        prefsRepo.updatePrivacyCategories(PrivacyCategoryPermissions(shareFinanceSummary = true))
        val finRead = toolRegistry.executeProposal(
            ToolProposal(tool = "summarize_finance_month", summary = "Finance summary", params = emptyMap()),
            SearchProviderType.WIKIPEDIA_OPEN
        )
        assertTrue(finRead.success)
        assertTrue(finRead.message.contains("3500"))

        // Disabling a tool blocks its execution via governance
        aiRepo.setToolEnabled("create_note", false)
        val blocked = toolRegistry.executeProposal(
            ToolProposal(tool = "create_note", summary = "Create note", params = mapOf("title" to "Blocked", "content" to "Body")),
            SearchProviderType.WIKIPEDIA_OPEN
        )
        assertFalse(blocked.success)
        assertTrue(blocked.message.contains("disabled", ignoreCase = true))
    }

    @Test
    fun voiceTwoButtonEvaluationAndSpeechCleaner_behaveStrictlyAsDesigned() {
        // Button 1: Record -> Transcribe & Edit -> must stop at PENDING_REVIEW, never WAITING_SEND
        val editRes = AssistantViewModel.evaluateVoiceTranscript(
            VoiceCaptureMode.RECORDING_FOR_EDIT,
            "  Draft my weekly report  "
        )
        assertEquals(VoiceCaptureMode.PENDING_REVIEW, editRes.first)
        assertEquals("Draft my weekly report", editRes.second)

        // Button 2: Speak & Send -> WAITING_SEND -> triggers auto-send
        val sendRes = AssistantViewModel.evaluateVoiceTranscript(
            VoiceCaptureMode.RECORDING_FOR_DIRECT_SEND,
            "Show today's tasks"
        )
        assertEquals(VoiceCaptureMode.WAITING_SEND, sendRes.first)
        assertEquals("Show today's tasks", sendRes.second)

        // Empty transcript -> recoverable ERROR state
        val emptyRes = AssistantViewModel.evaluateVoiceTranscript(
            VoiceCaptureMode.RECORDING_FOR_DIRECT_SEND,
            "   "
        )
        assertEquals(VoiceCaptureMode.ERROR, emptyRes.first)
        assertEquals("", emptyRes.second)

        val cleaned = VoiceController.cleanMarkdownForSpeech(
            "## Summary\n- **Done** `code`\n```kotlin\nval x = 1\n```"
        )
        assertFalse(cleaned.contains("##"))
        assertFalse(cleaned.contains("**"))
        assertTrue(cleaned.contains("code block omitted"))
    }

    @Test
    fun conversationExporter_createsTxtMarkdownAndValidPdfWithProviderUri() {
        val messages = listOf(
            ChatMessageEntity(
                conversationId = 1L,
                role = "USER",
                content = "Compare mobile options in a table",
                timestampMillis = 1_700_000_000_000L
            ),
            ChatMessageEntity(
                conversationId = 1L,
                role = "ASSISTANT",
                content = "Here is the comparison:\n| Model | RAM |\n|---|---|\n| A25 | 8GB |",
                providerMeta = "Gemini 2.5 Flash",
                timestampMillis = 1_700_000_010_000L
            )
        )

        val txtRes = ConversationExporter.exportToCacheFile(context, "Phone Chat", messages, ExportFormat.TXT)
        assertTrue(txtRes.isSuccess)
        val (txtFile, txtUri) = txtRes.getOrThrow()
        assertTrue(txtFile.exists() && txtFile.readText().contains("Compare mobile options"))
        assertTrue(txtUri.toString().contains("fileprovider"))

        val mdRes = ConversationExporter.exportToCacheFile(context, "Phone Chat", messages, ExportFormat.MARKDOWN)
        assertTrue(mdRes.isSuccess)
        assertTrue(mdRes.getOrThrow().first.readText().contains("# Phone Chat"))

        val pdfRes = ConversationExporter.exportToCacheFile(context, "Phone Chat", messages, ExportFormat.PDF)
        assertTrue(pdfRes.isSuccess)
        val (pdfFile, pdfUri) = pdfRes.getOrThrow()
        assertTrue(pdfFile.exists() && pdfFile.length() > 100L)
        assertTrue(String(pdfFile.readBytes().copyOfRange(0, 4), Charsets.US_ASCII) == "%PDF")
        assertTrue(pdfUri.toString().endsWith(".pdf"))
    }

    @Test
    fun driveConnectorAndOfflineMemorySchedule_workEndToEnd() = runTest {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        try {
            server.createContext("/drive/v3/files") { ex ->
                val resp = """{"files":[{"id":"f1","name":"pda_backup.json","mimeType":"application/json","size":"2048"}]}""".toByteArray()
                ex.sendResponseHeaders(200, resp.size.toLong())
                ex.responseBody.use { it.write(resp) }
            }
            server.createContext("/drive/v3/upload/files") { ex ->
                val resp = """{"id":"f2","name":"pda_backup_new.json","mimeType":"application/json","size":"512"}""".toByteArray()
                ex.sendResponseHeaders(200, resp.size.toLong())
                ex.responseBody.use { it.write(resp) }
            }
            server.start()

            prefsRepo.updatePrivacyMode(PrivacyMode.CONTROLLED_CLOUD)
            val connector = ExternalConnectorService(aiRepo, prefsRepo, keystore)
            val slot = KeystoreCryptoManager.integrationSlot(777L)
            connector.saveCredentialBundle(slot, OAuthCredentialBundle(accessToken = "drive-token"))
            val driveEntity = ExternalIntegrationEntity(
                id = 77L,
                name = "Google Drive",
                integrationType = IntegrationKind.GOOGLE_DRIVE.name,
                baseUrl = "http://127.0.0.1:$port/drive/v3",
                secretSlot = slot
            )

            val listed = connector.listDriveFiles(driveEntity, "backup").getOrThrow()
            assertEquals(1, listed.size)
            assertEquals("pda_backup.json", listed.first().name)
            assertEquals(2048L, listed.first().sizeBytes)

            val uploaded = connector.uploadFileToDrive(driveEntity, "pda_backup_new.json", """{"ok":true}""").getOrThrow()
            assertEquals("f2", uploaded.id)

            // Offline command processor: remember + sensitive block + schedule query
            val processor = OfflineCommandProcessor(
                productivityRepo = prodRepo,
                aiMemoryRepo = aiRepo,
                preferencesRepo = prefsRepo,
                securityCenterManager = securityCenter
            )
            val memOk = processor.process("Remember that my dentist is Dr. Ahmed")
            assertTrue(memOk.handled)
            assertTrue(aiRepo.getApprovedMemories().any { it.content.contains("Dr. Ahmed") })

            val memSensitiveBlocked = processor.process("Remember that my bank password is 1234")
            assertTrue(memSensitiveBlocked.handled)
            assertTrue(memSensitiveBlocked.title.contains("Sensitive"))

            val today = LocalDate.now().toEpochDay()
            prodRepo.savePlannerEvent(PlannerEventEntity(title = "Team Sync", dateEpochDay = today, startMinuteOfDay = 600))
            val scheduleRes = processor.process("Today's schedule")
            assertTrue(scheduleRes.handled)
            assertTrue(scheduleRes.reply.contains("Team Sync"))
        } finally {
            server.stop(0)
        }
    }
}
