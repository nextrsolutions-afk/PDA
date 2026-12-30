package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.util.Base64
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import com.example.core.ai.AgentToolRegistry
import com.example.core.ai.SearchOutcome
import com.example.core.ai.SearchProvider
import com.example.core.ai.ToolProposal
import com.example.core.ai.WorkspaceAgentToolExecutor
import com.example.core.device.DeviceIntegrationManager
import com.example.core.integrations.BackupSyncCoordinator
import com.example.core.integrations.ExternalConnectorService
import com.example.core.integrations.GmailMailbox
import com.example.core.integrations.GmailWorkspaceClient
import com.example.core.integrations.GoogleDriveWorkspaceClient
import com.example.core.integrations.GoogleWorkspaceAuthManager
import com.example.core.integrations.OAuthCredentialBundle
import com.example.core.integrations.UniversalPluginRegistry
import com.example.core.integrations.WorkspaceOAuthScopeSelection
import com.example.core.notifications.ReminderScheduler
import com.example.core.security.EncryptedBackupCrypto
import com.example.core.security.KeystoreCryptoManager
import com.example.core.security.SecurityCenterManager
import com.example.data.local.PdaDatabase
import com.example.data.local.entity.AiAuthMethod
import com.example.data.local.entity.AiProviderConfigEntity
import com.example.data.local.entity.AiProviderKind
import com.example.data.local.entity.ExternalIntegrationEntity
import com.example.data.local.entity.GoogleAccountEntity
import com.example.data.local.entity.IntegrationKind
import com.example.data.local.entity.NoteEntity
import com.example.data.local.entity.TaskEntity
import com.example.data.preferences.PrivacyMode
import com.example.data.preferences.SearchProviderType
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.preferences.WorkspacePrivacySettings
import com.example.data.repository.AiAndMemoryRepository
import com.example.data.repository.BackupCategory
import com.example.data.repository.BackupRepository
import com.example.data.repository.LifeModulesRepository
import com.example.data.repository.ProductivityRepository
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GoogleWorkspaceSuiteTest {

    private lateinit var context: Context
    private lateinit var db: PdaDatabase
    private lateinit var prodRepo: ProductivityRepository
    private lateinit var lifeRepo: LifeModulesRepository
    private lateinit var aiRepo: AiAndMemoryRepository
    private lateinit var prefsRepo: UserPreferencesRepository
    private lateinit var keystore: KeystoreCryptoManager
    private lateinit var connectorService: ExternalConnectorService
    private lateinit var authManager: GoogleWorkspaceAuthManager
    private lateinit var gmailClient: GmailWorkspaceClient
    private lateinit var driveClient: GoogleDriveWorkspaceClient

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
        connectorService = ExternalConnectorService(aiRepo, prefsRepo, keystore)
        authManager = GoogleWorkspaceAuthManager(aiRepo, prefsRepo, keystore, connectorService)
        gmailClient = GmailWorkspaceClient(context, authManager, connectorService, aiRepo)
        driveClient = GoogleDriveWorkspaceClient(context, authManager, connectorService, aiRepo, prefsRepo)

        keystore.clearSecret(KeystoreCryptoManager.googleAccountSlot("sub_alice"))
        keystore.clearSecret(KeystoreCryptoManager.googleAccountSlot("sub_bob"))
        keystore.clearSecret(KeystoreCryptoManager.googleAccountSlot("legacy@example.com"))
    }

    @After
    fun teardown() {
        db.close()
    }

    @Test
    fun roomMigration6To7_preservesExistingRecordsAndCreatesWorkspaceTables() = runTest {
        val dbFile = File(context.cacheDir, "migration_v6_to_v7_test.db")
        if (dbFile.exists()) dbFile.delete()

        val helper = object : SQLiteOpenHelper(context, dbFile.absolutePath, null, 6) {
            override fun onCreate(sqlDb: SQLiteDatabase) {
                sqlDb.execSQL("CREATE TABLE IF NOT EXISTS notes (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, title TEXT NOT NULL, content TEXT NOT NULL, category TEXT NOT NULL, attachmentLabel TEXT NOT NULL, isPinned INTEGER NOT NULL, isArchived INTEGER NOT NULL, updatedAtMillis INTEGER NOT NULL)")
                sqlDb.execSQL("CREATE TABLE IF NOT EXISTS external_integrations (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, integrationType TEXT NOT NULL, baseUrl TEXT NOT NULL, accountIdentifier TEXT NOT NULL, secretSlot TEXT NOT NULL, isConnected INTEGER NOT NULL, lastTestedAtMillis INTEGER, lastStatusMessage TEXT NOT NULL, scopes TEXT NOT NULL, authType TEXT NOT NULL, pluginVersion TEXT NOT NULL, connectionStatus TEXT NOT NULL, enabled INTEGER NOT NULL)")
                sqlDb.execSQL("INSERT INTO notes (title, content, category, attachmentLabel, isPinned, isArchived, updatedAtMillis) VALUES ('V6 Note', 'Preserved across migration', 'Work', '', 1, 0, 5000)")
                sqlDb.execSQL("INSERT INTO external_integrations (name, integrationType, baseUrl, accountIdentifier, secretSlot, isConnected, lastTestedAtMillis, lastStatusMessage, scopes, authType, pluginVersion, connectionStatus, enabled) VALUES ('Legacy Gmail', 'GMAIL_API', 'https://gmail.googleapis.com/gmail/v1', 'legacy@example.com', 'slot_legacy', 1, 5000, 'Connected', 'gmail.readonly', 'OAUTH2_PKCE', '1.0', 'CONNECTED', 1)")
            }

            override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }
        helper.writableDatabase.close()

        val openHelper = FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbFile.absolutePath)
                .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(7) {
                    override fun onCreate(db: SupportSQLiteDatabase) = Unit
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                        PdaDatabase.MIGRATION_6_7.migrate(db)
                    }
                })
                .build()
        )
        val migratedDb = openHelper.writableDatabase
        migratedDb.query("SELECT title, content FROM notes").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("V6 Note", c.getString(0))
            assertEquals("Preserved across migration", c.getString(1))
        }
        migratedDb.query("SELECT accountIdentifier, isConnected FROM external_integrations").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("legacy@example.com", c.getString(0))
            assertEquals(1, c.getInt(1))
        }
        listOf("google_accounts", "cloud_file_metadata", "backup_records").forEach { table ->
            migratedDb.query("SELECT name FROM sqlite_master WHERE type='table' AND name='$table'").use { c ->
                assertTrue("Expected table $table to exist", c.moveToFirst())
            }
        }
        openHelper.close()
        dbFile.delete()
    }

    @Test
    fun multiAccountOAuth_isolatesCredentialsRefreshes401RevokesIndependentlyAndDropsGmailCompose() = runTest {
        // Least-privilege scope check: gmail.compose must not appear in plugin catalog or workspace scopes
        val gmailPlugin = UniversalPluginRegistry.descriptorFor(IntegrationKind.GMAIL_API)
        assertFalse(gmailPlugin.scopes.contains("gmail.compose"))
        assertTrue(gmailPlugin.scopes.contains("gmail.readonly"))
        assertFalse(WorkspaceOAuthScopeSelection().toScopeString().contains("gmail.compose"))

        val revokedTokens = mutableListOf<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        try {
            server.createContext("/oauth/token") { ex ->
                val req = ex.requestBody.bufferedReader().readText()
                val resp = when {
                    req.contains("code=code_alice") -> """{"access_token":"alice_tok_1","refresh_token":"alice_ref_1","scope":"openid email profile https://www.googleapis.com/auth/gmail.readonly https://www.googleapis.com/auth/drive.readonly https://www.googleapis.com/auth/drive.file"}"""
                    req.contains("code=code_bob") -> """{"access_token":"bob_tok_1","refresh_token":"bob_ref_1","scope":"openid email profile https://www.googleapis.com/auth/gmail.readonly https://www.googleapis.com/auth/drive.readonly"}"""
                    req.contains("refresh_token=alice_ref_1") -> """{"access_token":"alice_tok_refreshed","token_type":"Bearer"}"""
                    else -> """{"error":"invalid_grant"}"""
                }.toByteArray()
                ex.sendResponseHeaders(200, resp.size.toLong())
                ex.responseBody.use { it.write(resp) }
            }
            server.createContext("/userinfo") { ex ->
                val auth = ex.requestHeaders.getFirst("Authorization").orEmpty()
                val resp = if (auth.contains("alice")) {
                    """{"sub":"sub_alice","email":"alice@work.com","name":"Alice Work","picture":"https://example.com/a.png"}"""
                } else {
                    """{"sub":"sub_bob","email":"bob@personal.com","name":"Bob Personal","picture":"https://example.com/b.png"}"""
                }.toByteArray()
                ex.sendResponseHeaders(200, resp.size.toLong())
                ex.responseBody.use { it.write(resp) }
            }
            server.createContext("/drive/v3/about") { ex ->
                val auth = ex.requestHeaders.getFirst("Authorization").orEmpty()
                val resp = if (auth.contains("alice")) {
                    """{"storageQuota":{"usage":"1048576","limit":"16106127360"}}"""
                } else {
                    """{"storageQuota":{"usage":"524288","limit":"16106127360"}}"""
                }.toByteArray()
                ex.sendResponseHeaders(200, resp.size.toLong())
                ex.responseBody.use { it.write(resp) }
            }
            server.createContext("/oauth/revoke") { ex ->
                val body = ex.requestBody.bufferedReader().readText()
                revokedTokens.add(body)
                val resp = "{}".toByteArray()
                ex.sendResponseHeaders(200, resp.size.toLong())
                ex.responseBody.use { it.write(resp) }
            }
            server.start()

            prefsRepo.updatePrivacyMode(PrivacyMode.CONTROLLED_CLOUD)
            val baseUrl = "http://127.0.0.1:$port"

            // Connect Alice
            val (aliceUrl, aliceSession) = authManager.startAuthorization(
                clientId = "pda-oauth-client",
                authEndpoint = "$baseUrl/oauth/auth",
                tokenEndpoint = "$baseUrl/oauth/token",
                userInfoEndpoint = "$baseUrl/userinfo",
                driveBaseUrl = "$baseUrl/drive/v3",
                revokeEndpoint = "$baseUrl/oauth/revoke"
            ).getOrThrow()
            assertFalse(aliceUrl.contains("gmail.compose"))
            val aliceRes = authManager.completeAuthorization(
                Uri.parse("${ExternalConnectorService.OAUTH_REDIRECT_URI}?code=code_alice&state=${aliceSession.state}")
            )
            assertTrue(aliceRes.success)
            assertEquals("alice@work.com", aliceRes.account?.email)

            // Connect Bob concurrently without overwriting Alice
            val (_, bobSession) = authManager.startAuthorization(
                clientId = "pda-oauth-client",
                authEndpoint = "$baseUrl/oauth/auth",
                tokenEndpoint = "$baseUrl/oauth/token",
                userInfoEndpoint = "$baseUrl/userinfo",
                driveBaseUrl = "$baseUrl/drive/v3",
                revokeEndpoint = "$baseUrl/oauth/revoke"
            ).getOrThrow()
            val bobRes = authManager.completeAuthorization(
                Uri.parse("${ExternalConnectorService.OAUTH_REDIRECT_URI}?code=code_bob&state=${bobSession.state}")
            )
            assertTrue(bobRes.success)
            assertEquals("bob@personal.com", bobRes.account?.email)

            val allAccounts = aiRepo.getGoogleAccountsSync()
            assertEquals(2, allAccounts.size)
            val aliceAcct = allAccounts.first { it.email == "alice@work.com" }
            val bobAcct = allAccounts.first { it.email == "bob@personal.com" }
            assertNotEquals(aliceAcct.accountKey, bobAcct.accountKey)
            assertNotEquals(aliceAcct.secretSlot, bobAcct.secretSlot)
            assertTrue(aliceAcct.isDefault)
            assertFalse(bobAcct.isDefault)

            // Refresh Alice only -> Bob's token must stay completely untouched
            val refreshedAlice = authManager.getValidAccessToken(aliceAcct.accountKey, forceRefresh = true).getOrThrow()
            assertEquals("alice_tok_refreshed", refreshedAlice.accessToken)
            assertEquals("bob_tok_1", connectorService.readCredentialBundle(bobAcct.secretSlot).accessToken)

            // Disconnect & revoke Alice -> Bob stays connected and becomes default
            val discRes = authManager.disconnectAccount(aliceAcct.accountKey, revokeRemotely = true, removeRecord = true)
            assertTrue(discRes.success)
            assertTrue(revokedTokens.any { it.contains("alice_ref_1") })
            assertEquals("", connectorService.readCredentialBundle(aliceAcct.secretSlot).accessToken)

            val remaining = aiRepo.getGoogleAccountsSync()
            assertEquals(1, remaining.size)
            assertEquals("bob@personal.com", remaining.first().email)
            assertTrue(remaining.first().isDefault)
            assertEquals("bob_tok_1", connectorService.readCredentialBundle(bobAcct.secretSlot).accessToken)

            // Legacy migration test (non-destructive)
            val legacySlot = KeystoreCryptoManager.integrationSlot(777L)
            connectorService.saveCredentialBundle(legacySlot, OAuthCredentialBundle(accessToken = "legacy_tok"))
            aiRepo.saveExternalIntegration(
                ExternalIntegrationEntity(
                    name = "Legacy Gmail",
                    integrationType = IntegrationKind.GMAIL_API.name,
                    baseUrl = "https://gmail.googleapis.com/gmail/v1",
                    accountIdentifier = "legacy@example.com",
                    secretSlot = legacySlot,
                    isConnected = true
                )
            )
            authManager.migrateLegacyIntegrationsIfNeeded()
            assertTrue(aiRepo.getGoogleAccountsSync().any { it.email == "legacy@example.com" })
            assertEquals("legacy_tok", connectorService.readCredentialBundle(legacySlot).accessToken)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun gmailWorkspaceClient_parsesMultipartHtmlStripsScriptsResolvesCidAndStreamsVideoAttachment() = runTest {
        val videoBytes = ByteArray(1024) { idx -> (idx % 251).toByte() }
        val videoB64Url = Base64.encodeToString(videoBytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val inlinePngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3, 4)
        val inlinePngB64Url = Base64.encodeToString(inlinePngBytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

        val plainB64 = Base64.encodeToString("Plain body hello".toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val rawHtml = """
            <html><body>
            <script>alert('xss')</script>
            <p onclick="steal()">Quarterly video update</p>
            <img src="cid:inline_logo_1" />
            <img src="https://tracking.example.com/pixel.png" />
            </body></html>
        """.trimIndent()
        val htmlB64 = Base64.encodeToString(rawHtml.toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        try {
            server.createContext("/gmail/v1/users/me/messages") { ex ->
                val path = ex.requestURI.path
                val query = ex.requestURI.query.orEmpty()
                val resp = when {
                    path.endsWith("/messages") -> {
                        """{"messages":[{"id":"msg-101"}],"nextPageToken":"page-2"}"""
                    }
                    path.endsWith("/messages/msg-101") && query.contains("format=metadata") -> {
                        """
                        {
                          "id":"msg-101",
                          "threadId":"th-1",
                          "snippet":"Quarterly video update",
                          "labelIds":["INBOX"],
                          "payload":{
                            "headers":[
                              {"name":"Subject","value":"Video Demo"},
                              {"name":"From","value":"team@example.com"},
                              {"name":"Date","value":"Thu, 4 Dec 2026 10:00:00 +0000"}
                            ],
                            "parts":[{"filename":"demo_clip.mp4","body":{"attachmentId":"vid-att-1","size":1024}}]
                          }
                        }
                        """.trimIndent()
                    }
                    path.endsWith("/messages/msg-101") && query.contains("format=full") -> {
                        """
                        {
                          "id":"msg-101",
                          "threadId":"th-1",
                          "snippet":"Quarterly video update",
                          "payload":{
                            "headers":[
                              {"name":"Subject","value":"Video Demo"},
                              {"name":"From","value":"team@example.com"},
                              {"name":"To","value":"me@example.com"}
                            ],
                            "mimeType":"multipart/mixed",
                            "parts":[
                              {
                                "mimeType":"multipart/alternative",
                                "parts":[
                                  {"partId":"0.0","mimeType":"text/plain","body":{"data":"$plainB64"}},
                                  {"partId":"0.1","mimeType":"text/html","body":{"data":"$htmlB64"}}
                                ]
                              },
                              {
                                "partId":"1",
                                "filename":"",
                                "mimeType":"image/png",
                                "headers":[{"name":"Content-ID","value":"<inline_logo_1>"},{"name":"Content-Disposition","value":"inline"}],
                                "body":{"attachmentId":"cid-att-1","size":${inlinePngBytes.size}}
                              },
                              {
                                "partId":"2",
                                "filename":"demo_clip.mp4",
                                "mimeType":"video/mp4",
                                "body":{"attachmentId":"vid-att-1","size":${videoBytes.size}}
                              }
                            ]
                          }
                        }
                        """.trimIndent()
                    }
                    path.endsWith("/attachments/cid-att-1") -> """{"data":"$inlinePngB64Url"}"""
                    path.endsWith("/attachments/vid-att-1") -> """{"data":"$videoB64Url"}"""
                    else -> """{}"""
                }.toByteArray()
                ex.sendResponseHeaders(200, resp.size.toLong())
                ex.responseBody.use { it.write(resp) }
            }
            server.start()

            prefsRepo.updatePrivacyMode(PrivacyMode.CONTROLLED_CLOUD)
            val slot = KeystoreCryptoManager.googleAccountSlot("sub_alice")
            connectorService.saveCredentialBundle(slot, OAuthCredentialBundle(accessToken = "alice-gmail-tok"))
            aiRepo.upsertGoogleAccount(
                GoogleAccountEntity(
                    accountKey = "sub_alice",
                    email = "alice@work.com",
                    secretSlot = slot,
                    isDefault = true
                )
            )

            val gmailBase = "http://127.0.0.1:$port/gmail/v1"
            val page = gmailClient.listMessages("sub_alice", GmailMailbox.INBOX, gmailBaseUrl = gmailBase).getOrThrow()
            assertEquals("page-2", page.nextPageToken)
            assertEquals(1, page.messages.size)
            assertTrue(page.messages.first().hasAttachments)

            val detail = gmailClient.getMessageDetail("sub_alice", "msg-101", gmailBaseUrl = gmailBase).getOrThrow()
            assertEquals("Video Demo", detail.subject)
            assertFalse(detail.sanitizedHtmlBody.contains("<script", ignoreCase = true))
            assertFalse(detail.sanitizedHtmlBody.contains("onclick=", ignoreCase = true))
            assertTrue(detail.sanitizedHtmlBody.contains("data:image/png;base64,"))
            assertTrue(detail.hasExternalImages)
            assertEquals(1, detail.attachments.size)
            val videoAtt = detail.attachments.first()
            assertTrue(videoAtt.isVideo)

            val destDir = File(context.cacheDir, "test_gmail_att").apply { deleteRecursively(); mkdirs() }
            val downloaded = gmailClient.downloadAttachmentToFile(
                accountKey = "sub_alice",
                messageId = "msg-101",
                attachment = videoAtt,
                targetDir = destDir,
                gmailBaseUrl = gmailBase
            ).getOrThrow()
            assertArrayEquals(videoBytes, downloaded.readBytes())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun driveWorkspaceClient_paginatesMultipartAndChunkedResumableUploadAndSafeCacheRelease() = runTest {
        val largeBytes = ByteArray(600 * 1024) { idx -> (idx % 199).toByte() }
        val uploadedChunkRanges = mutableListOf<String>()
        var remoteFileExists = true

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        try {
            server.createContext("/drive/v3/files") { ex ->
                val method = ex.requestMethod
                val path = ex.requestURI.path
                when {
                    method == "POST" && path.endsWith("/files") -> {
                        val resp = """{"id":"folder-99","name":"PDA Cloud","mimeType":"application/vnd.google-apps.folder","size":"0"}""".toByteArray()
                        ex.sendResponseHeaders(200, resp.size.toLong())
                        ex.responseBody.use { it.write(resp) }
                    }
                    method == "GET" && path.endsWith("/files") -> {
                        val resp = """{"nextPageToken":"drv-p2","files":[{"id":"doc-1","name":"Meeting Notes","mimeType":"application/vnd.google-apps.document","size":"0"},{"id":"bin-1","name":"report.bin","mimeType":"application/octet-stream","size":"${largeBytes.size}"}]}""".toByteArray()
                        ex.sendResponseHeaders(200, resp.size.toLong())
                        ex.responseBody.use { it.write(resp) }
                    }
                    method == "GET" && path.endsWith("/doc-1/export") -> {
                        val resp = "Exported Google Doc text content".toByteArray()
                        ex.sendResponseHeaders(200, resp.size.toLong())
                        ex.responseBody.use { it.write(resp) }
                    }
                    method == "GET" && path.endsWith("/bin-1") -> {
                        if (ex.requestURI.query.orEmpty().contains("alt=media")) {
                            ex.sendResponseHeaders(200, largeBytes.size.toLong())
                            ex.responseBody.use { it.write(largeBytes) }
                        } else if (!remoteFileExists) {
                            val err = """{"error":"not_found"}""".toByteArray()
                            ex.sendResponseHeaders(404, err.size.toLong())
                            ex.responseBody.use { it.write(err) }
                        } else {
                            val resp = """{"id":"bin-1","name":"report.bin","mimeType":"application/octet-stream","size":"${largeBytes.size}"}""".toByteArray()
                            ex.sendResponseHeaders(200, resp.size.toLong())
                            ex.responseBody.use { it.write(resp) }
                        }
                    }
                    else -> {
                        ex.sendResponseHeaders(404, 0)
                        ex.responseBody.close()
                    }
                }
            }
            server.createContext("/drive/v3/upload/files") { ex ->
                val query = ex.requestURI.query.orEmpty()
                ex.requestBody.readBytes()
                if (query.contains("uploadType=resumable")) {
                    ex.responseHeaders.add("Location", "http://127.0.0.1:$port/resumable-session-1")
                    ex.sendResponseHeaders(200, 0)
                    ex.responseBody.close()
                } else {
                    val resp = """{"id":"mp-1","name":"small.txt","mimeType":"text/plain","size":"12"}""".toByteArray()
                    ex.sendResponseHeaders(200, resp.size.toLong())
                    ex.responseBody.use { it.write(resp) }
                }
            }
            server.createContext("/resumable-session-1") { ex ->
                val range = ex.requestHeaders.getFirst("Content-Range").orEmpty()
                uploadedChunkRanges.add(range)
                ex.requestBody.readBytes()
                if (range.startsWith("bytes 0-524287/")) {
                    ex.sendResponseHeaders(308, -1)
                    ex.responseBody.close()
                } else {
                    val resp = """{"id":"bin-1","name":"report.bin","mimeType":"application/octet-stream","size":"${largeBytes.size}"}""".toByteArray()
                    ex.sendResponseHeaders(200, resp.size.toLong())
                    ex.responseBody.use { it.write(resp) }
                }
            }
            server.start()

            prefsRepo.updatePrivacyMode(PrivacyMode.CONTROLLED_CLOUD)
            val slot = KeystoreCryptoManager.googleAccountSlot("sub_alice")
            connectorService.saveCredentialBundle(slot, OAuthCredentialBundle(accessToken = "drive-tok"))
            aiRepo.upsertGoogleAccount(
                GoogleAccountEntity(accountKey = "sub_alice", email = "alice@work.com", secretSlot = slot, isDefault = true)
            )
            val driveBase = "http://127.0.0.1:$port/drive/v3"

            val page = driveClient.listFiles("sub_alice", driveBaseUrl = driveBase).getOrThrow()
            assertEquals("drv-p2", page.nextPageToken)
            assertEquals(2, page.files.size)

            val createdFolder = driveClient.createFolder("sub_alice", "PDA Cloud", driveBaseUrl = driveBase).getOrThrow()
            assertEquals("folder-99", createdFolder.id)

            val docText = driveClient.downloadFileAsText("sub_alice", page.files[0], driveBaseUrl = driveBase).getOrThrow()
            assertEquals("Exported Google Doc text content", docText)

            val mpFile = driveClient.uploadBytesToDrive(
                accountKey = "sub_alice",
                fileName = "small.txt",
                bytes = "hello drive!".toByteArray(),
                mimeType = "text/plain",
                driveBaseUrl = driveBase
            ).getOrThrow()
            assertEquals("mp-1", mpFile.id)

            // Force Resumable Upload threshold so 600 KB executes 2 Content-Range PUT chunks (308 -> 200)
            val resFile = driveClient.uploadStreamToDrive(
                accountKey = "sub_alice",
                fileName = "report.bin",
                totalBytes = largeBytes.size.toLong(),
                mimeType = "application/octet-stream",
                driveBaseUrl = driveBase,
                openStream = { largeBytes.inputStream() },
                resumableThresholdBytes = 1024L
            ).getOrThrow()
            assertEquals("bin-1", resFile.id)
            assertEquals(2, uploadedChunkRanges.size)
            assertTrue(uploadedChunkRanges[0].startsWith("bytes 0-524287/"))
            assertTrue(uploadedChunkRanges[1].startsWith("bytes 524288-"))

            // Download binary to local cache, then enforce verified remote check before deleting local cache
            val cacheDir = File(context.cacheDir, "test_drive_cache").apply { deleteRecursively(); mkdirs() }
            val cached = driveClient.downloadFileToLocalCache("sub_alice", resFile, targetDir = cacheDir, driveBaseUrl = driveBase).getOrThrow()
            assertTrue(cached.exists())
            assertArrayEquals(largeBytes, cached.readBytes())

            // When remote verification fails -> local file MUST stay intact!
            remoteFileExists = false
            val failedRelease = driveClient.releaseVerifiedLocalCacheCopy("sub_alice", resFile.id, driveBaseUrl = driveBase)
            assertTrue(failedRelease.isFailure)
            assertTrue(cached.exists())

            // When remote verification succeeds -> local cache removed & CloudFileMetadataEntity updated
            remoteFileExists = true
            val okRelease = driveClient.releaseVerifiedLocalCacheCopy("sub_alice", resFile.id, driveBaseUrl = driveBase)
            assertTrue(okRelease.isSuccess)
            assertFalse(cached.exists())
            assertEquals("LOCAL_REMOVED", aiRepo.getCloudFileByDriveId("sub_alice", resFile.id)?.syncStatus)
            assertFalse(aiRepo.getCloudFileByDriveId("sub_alice", resFile.id)?.localOriginalDeleted ?: true)
        } finally {
            server.stop(0)
        }
    }


    @Test
    fun driveCacheDownload_untrustedFileIdCannotEscapeTargetDirectory() = runTest {
        val payload = "safe-cache-payload".toByteArray()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        try {
            server.createContext("/drive/v3/files") { exchange ->
                exchange.sendResponseHeaders(200, payload.size.toLong())
                exchange.responseBody.use { it.write(payload) }
            }
            server.start()

            prefsRepo.updatePrivacyMode(PrivacyMode.CONTROLLED_CLOUD)
            val slot = KeystoreCryptoManager.googleAccountSlot("sub_alice")
            connectorService.saveCredentialBundle(slot, OAuthCredentialBundle(accessToken = "drive-path-token"))
            aiRepo.upsertGoogleAccount(
                GoogleAccountEntity(accountKey = "sub_alice", email = "alice@work.com", secretSlot = slot, isDefault = true)
            )
            val file = com.example.core.integrations.DriveWorkspaceFile(
                id = "../../outside/../../escape",
                name = "untrusted.bin",
                mimeType = "application/octet-stream",
                sizeBytes = payload.size.toLong()
            )
            val cacheDir = File(context.cacheDir, "drive_path_safety").apply {
                deleteRecursively()
                mkdirs()
            }

            val cached = driveClient.downloadFileToLocalCache(
                accountKey = "sub_alice",
                file = file,
                targetDir = cacheDir,
                driveBaseUrl = "http://127.0.0.1:$port/drive/v3"
            ).getOrThrow()

            assertTrue(cached.isFile)
            assertEquals(cacheDir.canonicalFile, cached.canonicalFile.parentFile)
            assertArrayEquals(payload, cached.readBytes())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun concurrentDriveCacheDownloadsForSameFile_areSerializedAndRemainValid() = runTest {
        val payload = ByteArray(128 * 1024) { index -> (index % 251).toByte() }
        val activeDownloads = AtomicInteger(0)
        val maximumConcurrentDownloads = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val executor = Executors.newCachedThreadPool()
        server.executor = executor
        val port = server.address.port
        try {
            server.createContext("/drive/v3/files/bin-lock") { exchange ->
                val active = activeDownloads.incrementAndGet()
                maximumConcurrentDownloads.updateAndGet { current -> maxOf(current, active) }
                try {
                    Thread.sleep(120)
                    exchange.sendResponseHeaders(200, payload.size.toLong())
                    exchange.responseBody.use { it.write(payload) }
                } finally {
                    activeDownloads.decrementAndGet()
                    exchange.close()
                }
            }
            server.start()

            prefsRepo.updatePrivacyMode(PrivacyMode.CONTROLLED_CLOUD)
            val slot = KeystoreCryptoManager.googleAccountSlot("sub_alice")
            connectorService.saveCredentialBundle(slot, OAuthCredentialBundle(accessToken = "drive-lock-token"))
            aiRepo.upsertGoogleAccount(
                GoogleAccountEntity(accountKey = "sub_alice", email = "alice@work.com", secretSlot = slot, isDefault = true)
            )
            val file = com.example.core.integrations.DriveWorkspaceFile(
                id = "bin-lock",
                name = "concurrent.bin",
                mimeType = "application/octet-stream",
                sizeBytes = payload.size.toLong()
            )
            val cacheDir = File(context.cacheDir, "drive_concurrent_cache").apply {
                deleteRecursively()
                mkdirs()
            }
            val base = "http://127.0.0.1:$port/drive/v3"

            val results = listOf(
                async(Dispatchers.IO) { driveClient.downloadFileToLocalCache("sub_alice", file, cacheDir, base) },
                async(Dispatchers.IO) { driveClient.downloadFileToLocalCache("sub_alice", file, cacheDir, base) }
            ).awaitAll()

            assertTrue(results.all { it.isSuccess })
            assertEquals(1, maximumConcurrentDownloads.get())
            assertTrue(results.all { it.getOrThrow().isFile })
            assertArrayEquals(payload, results.last().getOrThrow().readBytes())
            assertEquals(1, cacheDir.listFiles()?.size ?: 0)
        } finally {
            server.stop(0)
            executor.shutdownNow()
        }
    }

    @Test
    fun concurrentDriveCacheDownloadsForDifferentFiles_canProceedInParallelAndReleaseLocks() = runTest {
        val payloadA = ByteArray(64 * 1024) { index -> (index % 239).toByte() }
        val payloadB = ByteArray(64 * 1024) { index -> (index % 233).toByte() }
        val bothRequestsStarted = CountDownLatch(2)
        val bothRequestsOverlapped = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val executor = Executors.newCachedThreadPool()
        server.executor = executor
        val port = server.address.port
        try {
            fun register(path: String, payload: ByteArray) {
                server.createContext(path) { exchange ->
                    bothRequestsStarted.countDown()
                    try {
                        if (bothRequestsStarted.await(2, TimeUnit.SECONDS)) {
                            bothRequestsOverlapped.set(1)
                        }
                        exchange.sendResponseHeaders(200, payload.size.toLong())
                        exchange.responseBody.use { it.write(payload) }
                    } finally {
                        exchange.close()
                    }
                }
            }
            register("/drive/v3/files/bin-a", payloadA)
            register("/drive/v3/files/bin-b", payloadB)
            server.start()

            prefsRepo.updatePrivacyMode(PrivacyMode.CONTROLLED_CLOUD)
            val slot = KeystoreCryptoManager.googleAccountSlot("sub_alice")
            connectorService.saveCredentialBundle(slot, OAuthCredentialBundle(accessToken = "drive-parallel-token"))
            aiRepo.upsertGoogleAccount(
                GoogleAccountEntity(accountKey = "sub_alice", email = "alice@work.com", secretSlot = slot, isDefault = true)
            )
            val fileA = com.example.core.integrations.DriveWorkspaceFile(
                id = "bin-a",
                name = "parallel-a.bin",
                mimeType = "application/octet-stream",
                sizeBytes = payloadA.size.toLong()
            )
            val fileB = com.example.core.integrations.DriveWorkspaceFile(
                id = "bin-b",
                name = "parallel-b.bin",
                mimeType = "application/octet-stream",
                sizeBytes = payloadB.size.toLong()
            )
            val cacheDir = File(context.cacheDir, "drive_different_file_cache").apply {
                deleteRecursively()
                mkdirs()
            }
            val base = "http://127.0.0.1:$port/drive/v3"

            val results = listOf(
                async(Dispatchers.IO) { driveClient.downloadFileToLocalCache("sub_alice", fileA, cacheDir, base) },
                async(Dispatchers.IO) { driveClient.downloadFileToLocalCache("sub_alice", fileB, cacheDir, base) }
            ).awaitAll()

            assertTrue(results.all { it.isSuccess })
            assertEquals(1, bothRequestsOverlapped.get())
            assertArrayEquals(payloadA, results[0].getOrThrow().readBytes())
            assertArrayEquals(payloadB, results[1].getOrThrow().readBytes())

            val lockField = GoogleDriveWorkspaceClient::class.java
                .getDeclaredField("cachePromotionLocks")
                .apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST")
            val remainingLocks = lockField.get(driveClient) as Map<String, *>
            assertTrue("Per-file lock entries should be removed after all callers finish", remainingLocks.isEmpty())
        } finally {
            server.stop(0)
            executor.shutdownNow()
        }
    }

    @Test
    fun cancelledSameFileWaiter_releasesLockReferenceAndDoesNotCancelOwner() = runTest {
        val payload = "owner-download-remains-valid".toByteArray()
        val requestStarted = CountDownLatch(1)
        val allowResponse = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val executor = Executors.newCachedThreadPool()
        server.executor = executor
        val port = server.address.port
        try {
            server.createContext("/drive/v3/files/bin-cancel-lock") { exchange ->
                requestStarted.countDown()
                try {
                    allowResponse.await(5, TimeUnit.SECONDS)
                    exchange.sendResponseHeaders(200, payload.size.toLong())
                    exchange.responseBody.use { it.write(payload) }
                } finally {
                    exchange.close()
                }
            }
            server.start()

            prefsRepo.updatePrivacyMode(PrivacyMode.CONTROLLED_CLOUD)
            val slot = KeystoreCryptoManager.googleAccountSlot("sub_alice")
            connectorService.saveCredentialBundle(slot, OAuthCredentialBundle(accessToken = "drive-cancel-token"))
            aiRepo.upsertGoogleAccount(
                GoogleAccountEntity(accountKey = "sub_alice", email = "alice@work.com", secretSlot = slot, isDefault = true)
            )
            val file = com.example.core.integrations.DriveWorkspaceFile(
                id = "bin-cancel-lock",
                name = "cancel-lock.bin",
                mimeType = "application/octet-stream",
                sizeBytes = payload.size.toLong()
            )
            val cacheDir = File(context.cacheDir, "drive_cancel_lock_cache").apply {
                deleteRecursively()
                mkdirs()
            }
            val base = "http://127.0.0.1:$port/drive/v3"

            val owner = async(Dispatchers.IO) {
                driveClient.downloadFileToLocalCache("sub_alice", file, cacheDir, base)
            }
            assertTrue(requestStarted.await(5, TimeUnit.SECONDS))

            val waiter = async(Dispatchers.IO) {
                driveClient.downloadFileToLocalCache("sub_alice", file, cacheDir, base)
            }
            val lockField = GoogleDriveWorkspaceClient::class.java
                .getDeclaredField("cachePromotionLocks")
                .apply { isAccessible = true }
            fun registeredUsers(): Int {
                @Suppress("UNCHECKED_CAST")
                val registry = lockField.get(driveClient) as Map<String, Any>
                val entry = registry.values.firstOrNull() ?: return 0
                val usersField = entry.javaClass.getDeclaredField("users").apply { isAccessible = true }
                return usersField.getInt(entry)
            }

            withContext(Dispatchers.IO) {
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                while (registeredUsers() < 2 && System.nanoTime() < deadline) {
                    Thread.sleep(10)
                }
            }
            assertEquals(2, registeredUsers())

            waiter.cancel()
            waiter.join()
            assertTrue(waiter.isCancelled)
            assertEquals(1, registeredUsers())

            allowResponse.countDown()
            val cached = owner.await().getOrThrow()
            assertArrayEquals(payload, cached.readBytes())
            assertTrue(registeredUsers() == 0)
        } finally {
            allowResponse.countDown()
            server.stop(0)
            executor.shutdownNow()
        }
    }

    @Test
    fun failedDriveCacheRefresh_preservesPreviousVerifiedCopyAndMetadata() = runTest {
        val originalPayload = "previous-verified-cache".toByteArray()
        val requestCount = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        try {
            server.createContext("/drive/v3/files/bin-preserve") { exchange ->
                try {
                    if (requestCount.incrementAndGet() == 1) {
                        exchange.sendResponseHeaders(200, originalPayload.size.toLong())
                        exchange.responseBody.use { it.write(originalPayload) }
                    } else {
                        val errorBody = """{"error":{"message":"temporary failure"}}""".toByteArray()
                        exchange.sendResponseHeaders(503, errorBody.size.toLong())
                        exchange.responseBody.use { it.write(errorBody) }
                    }
                } finally {
                    exchange.close()
                }
            }
            server.start()

            prefsRepo.updatePrivacyMode(PrivacyMode.CONTROLLED_CLOUD)
            val slot = KeystoreCryptoManager.googleAccountSlot("sub_alice")
            connectorService.saveCredentialBundle(slot, OAuthCredentialBundle(accessToken = "drive-preserve-token"))
            aiRepo.upsertGoogleAccount(
                GoogleAccountEntity(accountKey = "sub_alice", email = "alice@work.com", secretSlot = slot, isDefault = true)
            )
            val file = com.example.core.integrations.DriveWorkspaceFile(
                id = "bin-preserve",
                name = "preserve.bin",
                mimeType = "application/octet-stream",
                sizeBytes = originalPayload.size.toLong()
            )
            val cacheDir = File(context.cacheDir, "drive_preserve_cache").apply {
                deleteRecursively()
                mkdirs()
            }
            val base = "http://127.0.0.1:$port/drive/v3"

            val initial = driveClient.downloadFileToLocalCache("sub_alice", file, cacheDir, base).getOrThrow()
            val metadataBefore = aiRepo.getCloudFileByDriveId("sub_alice", file.id)
            assertArrayEquals(originalPayload, initial.readBytes())

            val refresh = driveClient.downloadFileToLocalCache("sub_alice", file, cacheDir, base)
            assertTrue(refresh.isFailure)
            assertTrue(initial.exists())
            assertArrayEquals(originalPayload, initial.readBytes())
            assertEquals(metadataBefore?.localCachePath, aiRepo.getCloudFileByDriveId("sub_alice", file.id)?.localCachePath)
            assertEquals("CACHED", aiRepo.getCloudFileByDriveId("sub_alice", file.id)?.syncStatus)
            assertEquals(1, cacheDir.listFiles()?.size ?: 0)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun releaseVerifiedCacheCopy_requiresMatchingRemoteAndLocalSize() = runTest {
        val payload = ByteArray(32 * 1024) { index -> (index % 197).toByte() }
        val remoteSize = AtomicInteger(payload.size)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        try {
            server.createContext("/drive/v3/files/bin-release") { exchange ->
                try {
                    if (exchange.requestURI.query.orEmpty().contains("alt=media")) {
                        exchange.sendResponseHeaders(200, payload.size.toLong())
                        exchange.responseBody.use { it.write(payload) }
                    } else {
                        val metadata = """{"id":"bin-release","name":"release.bin","mimeType":"application/octet-stream","size":"${remoteSize.get()}"}"""
                            .toByteArray()
                        exchange.sendResponseHeaders(200, metadata.size.toLong())
                        exchange.responseBody.use { it.write(metadata) }
                    }
                } finally {
                    exchange.close()
                }
            }
            server.start()

            prefsRepo.updatePrivacyMode(PrivacyMode.CONTROLLED_CLOUD)
            val slot = KeystoreCryptoManager.googleAccountSlot("sub_alice")
            connectorService.saveCredentialBundle(slot, OAuthCredentialBundle(accessToken = "drive-release-token"))
            aiRepo.upsertGoogleAccount(
                GoogleAccountEntity(accountKey = "sub_alice", email = "alice@work.com", secretSlot = slot, isDefault = true)
            )
            val file = com.example.core.integrations.DriveWorkspaceFile(
                id = "bin-release",
                name = "release.bin",
                mimeType = "application/octet-stream",
                sizeBytes = payload.size.toLong()
            )
            val cacheDir = File(context.cacheDir, "drive_release_verification").apply {
                deleteRecursively()
                mkdirs()
            }
            val base = "http://127.0.0.1:$port/drive/v3"
            val cached = driveClient.downloadFileToLocalCache("sub_alice", file, cacheDir, base).getOrThrow()

            remoteSize.set(payload.size - 1)
            val remoteMismatch = driveClient.releaseVerifiedLocalCacheCopy("sub_alice", file.id, base)
            assertTrue(remoteMismatch.isFailure)
            assertTrue(cached.exists())
            assertArrayEquals(payload, cached.readBytes())

            remoteSize.set(payload.size)
            cached.writeBytes(payload.copyOf(payload.size - 1))
            val localMismatch = driveClient.releaseVerifiedLocalCacheCopy("sub_alice", file.id, base)
            assertTrue(localMismatch.isFailure)
            assertTrue(cached.exists())

            cached.writeBytes(payload)
            val released = driveClient.releaseVerifiedLocalCacheCopy("sub_alice", file.id, base)
            assertTrue(released.isSuccess)
            assertFalse(cached.exists())
            assertEquals("LOCAL_REMOVED", aiRepo.getCloudFileByDriveId("sub_alice", file.id)?.syncStatus)
            assertEquals(false, aiRepo.getCloudFileByDriveId("sub_alice", file.id)?.localOriginalDeleted)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun driveResumableUpload_unknownLengthExactChunkBoundaryCompletesWithoutEmptyFollowUp() = runTest {
        val payload = ByteArray(512 * 1024) { index -> (index % 173).toByte() }
        val receivedRanges = mutableListOf<String>()
        val receivedSizes = mutableListOf<Int>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        try {
            server.createContext("/drive/v3/upload/files") { exchange ->
                exchange.requestBody.use { it.readBytes() }
                exchange.responseHeaders.add("Location", "http://127.0.0.1:$port/resumable-exact-boundary")
                exchange.sendResponseHeaders(200, -1)
                exchange.close()
            }
            server.createContext("/resumable-exact-boundary") { exchange ->
                receivedRanges += exchange.requestHeaders.getFirst("Content-Range").orEmpty()
                receivedSizes += exchange.requestBody.use { it.readBytes().size }
                val response = """{"id":"exact-boundary-1","name":"exact.bin","mimeType":"application/octet-stream","size":"${payload.size}"}"""
                    .toByteArray()
                exchange.sendResponseHeaders(200, response.size.toLong())
                exchange.responseBody.use { it.write(response) }
            }
            server.start()

            prefsRepo.updatePrivacyMode(PrivacyMode.CONTROLLED_CLOUD)
            val slot = KeystoreCryptoManager.googleAccountSlot("sub_alice")
            connectorService.saveCredentialBundle(slot, OAuthCredentialBundle(accessToken = "drive-exact-token"))
            aiRepo.upsertGoogleAccount(
                GoogleAccountEntity(accountKey = "sub_alice", email = "alice@work.com", secretSlot = slot, isDefault = true)
            )

            val uploaded = driveClient.uploadStreamToDrive(
                accountKey = "sub_alice",
                fileName = "exact.bin",
                totalBytes = 0L,
                mimeType = "application/octet-stream",
                driveBaseUrl = "http://127.0.0.1:$port/drive/v3",
                openStream = { payload.inputStream() },
                resumableThresholdBytes = 1L
            ).getOrThrow()

            assertEquals("exact-boundary-1", uploaded.id)
            assertEquals(listOf("bytes 0-${payload.lastIndex}/${payload.size}"), receivedRanges)
            assertEquals(listOf(payload.size), receivedSizes)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun releaseVerifiedCacheCopy_rejectsPathOutsideManagedCacheRoots() = runTest {
        val payload = "do-not-delete-outside-cache".toByteArray()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        try {
            server.createContext("/drive/v3/files/bin-outside") { exchange ->
                try {
                    if (exchange.requestURI.query.orEmpty().contains("alt=media")) {
                        exchange.sendResponseHeaders(200, payload.size.toLong())
                        exchange.responseBody.use { it.write(payload) }
                    } else {
                        val metadata = """{"id":"bin-outside","name":"outside.bin","mimeType":"application/octet-stream","size":"${payload.size}"}"""
                            .toByteArray()
                        exchange.sendResponseHeaders(200, metadata.size.toLong())
                        exchange.responseBody.use { it.write(metadata) }
                    }
                } finally {
                    exchange.close()
                }
            }
            server.start()

            prefsRepo.updatePrivacyMode(PrivacyMode.CONTROLLED_CLOUD)
            val slot = KeystoreCryptoManager.googleAccountSlot("sub_alice")
            connectorService.saveCredentialBundle(slot, OAuthCredentialBundle(accessToken = "drive-outside-token"))
            aiRepo.upsertGoogleAccount(
                GoogleAccountEntity(accountKey = "sub_alice", email = "alice@work.com", secretSlot = slot, isDefault = true)
            )
            val file = com.example.core.integrations.DriveWorkspaceFile(
                id = "bin-outside",
                name = "outside.bin",
                mimeType = "application/octet-stream",
                sizeBytes = payload.size.toLong()
            )
            val cacheDir = File(context.cacheDir, "drive_outside_cache").apply {
                deleteRecursively()
                mkdirs()
            }
            val base = "http://127.0.0.1:$port/drive/v3"
            val cached = driveClient.downloadFileToLocalCache("sub_alice", file, cacheDir, base).getOrThrow()
            val metadata = aiRepo.getCloudFileByDriveId("sub_alice", file.id)!!

            val privateDataRoot = context.cacheDir.parentFile ?: context.filesDir.parentFile ?: context.filesDir
            val outsideCache = File(privateDataRoot, "pda_outside_cache_test.bin").apply {
                writeBytes(payload)
            }
            aiRepo.upsertCloudFile(metadata.copy(localCachePath = outsideCache.absolutePath))

            val release = driveClient.releaseVerifiedLocalCacheCopy("sub_alice", file.id, base)
            assertTrue(release.isFailure)
            assertTrue(outsideCache.exists())
            assertArrayEquals(payload, outsideCache.readBytes())
            assertTrue(cached.exists())
            assertEquals(
                outsideCache.absolutePath,
                aiRepo.getCloudFileByDriveId("sub_alice", file.id)?.localCachePath
            )

            // A file elsewhere under filesDir is private, but it is not a managed Drive cache.
            // Cache metadata must not be able to turn release into deletion of unrelated app data.
            val unmanagedPrivateFile = File(context.filesDir, "pda_unmanaged_private_test.bin").apply {
                writeBytes(payload)
            }
            aiRepo.upsertCloudFile(metadata.copy(localCachePath = unmanagedPrivateFile.absolutePath))
            val rejectedPrivatePath = driveClient.releaseVerifiedLocalCacheCopy("sub_alice", file.id, base)
            assertTrue(rejectedPrivatePath.isFailure)
            assertTrue(unmanagedPrivateFile.exists())
            assertArrayEquals(payload, unmanagedPrivateFile.readBytes())
            assertEquals(
                unmanagedPrivateFile.absolutePath,
                aiRepo.getCloudFileByDriveId("sub_alice", file.id)?.localCachePath
            )
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun driveCacheNamespaces_doNotCollideForAccountsWithSameTruncatedPrefix() = runTest {
        val payloadA = "account-a-cache-data".toByteArray()
        val payloadB = "account-b-cache-data-is-different".toByteArray()
        val accountA = "123456789012345678901234-A"
        val accountB = "123456789012345678901234-B"
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        try {
            server.createContext("/drive/v3/files/shared-cache-id") { exchange ->
                try {
                    val authorization = exchange.requestHeaders.getFirst("Authorization").orEmpty()
                    val payload = when {
                        authorization.contains("account-a-token") -> payloadA
                        authorization.contains("account-b-token") -> payloadB
                        else -> error("Unexpected test authorization header.")
                    }
                    exchange.sendResponseHeaders(200, payload.size.toLong())
                    exchange.responseBody.use { it.write(payload) }
                } finally {
                    exchange.close()
                }
            }
            server.start()

            prefsRepo.updatePrivacyMode(PrivacyMode.CONTROLLED_CLOUD)
            val slotA = KeystoreCryptoManager.googleAccountSlot(accountA)
            val slotB = KeystoreCryptoManager.googleAccountSlot(accountB)
            connectorService.saveCredentialBundle(slotA, OAuthCredentialBundle(accessToken = "account-a-token"))
            connectorService.saveCredentialBundle(slotB, OAuthCredentialBundle(accessToken = "account-b-token"))
            aiRepo.upsertGoogleAccount(
                GoogleAccountEntity(
                    accountKey = accountA,
                    email = "account-a@work.com",
                    secretSlot = slotA,
                    isDefault = true
                )
            )
            aiRepo.upsertGoogleAccount(
                GoogleAccountEntity(
                    accountKey = accountB,
                    email = "account-b@work.com",
                    secretSlot = slotB,
                    isDefault = false
                )
            )

            val fileA = com.example.core.integrations.DriveWorkspaceFile(
                id = "shared-cache-id",
                name = "shared.bin",
                mimeType = "application/octet-stream",
                sizeBytes = payloadA.size.toLong()
            )
            val fileB = fileA.copy(sizeBytes = payloadB.size.toLong())
            val cacheDir = File(context.cacheDir, "drive_account_isolation").apply {
                deleteRecursively()
                mkdirs()
            }
            val base = "http://127.0.0.1:$port/drive/v3"

            val cachedA = driveClient.downloadFileToLocalCache(accountA, fileA, cacheDir, base).getOrThrow()
            val cachedB = driveClient.downloadFileToLocalCache(accountB, fileB, cacheDir, base).getOrThrow()

            assertNotEquals(cachedA.absolutePath, cachedB.absolutePath)
            assertTrue(cachedA.name.contains(Regex("shared-cache-id_[0-9a-f]{32}_shared\\.bin$")))
            assertTrue(cachedB.name.contains(Regex("shared-cache-id_[0-9a-f]{32}_shared\\.bin$")))
            assertFalse(cachedA.name.contains("123456789012345678901234"))
            assertFalse(cachedB.name.contains("123456789012345678901234"))
            assertArrayEquals(payloadA, cachedA.readBytes())
            assertArrayEquals(payloadB, cachedB.readBytes())
            assertEquals(cachedA.absolutePath, aiRepo.getCloudFileByDriveId(accountA, fileA.id)?.localCachePath)
            assertEquals(cachedB.absolutePath, aiRepo.getCloudFileByDriveId(accountB, fileB.id)?.localCachePath)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun cacheRelease_waitsForInFlightRefreshOfSameAccountAndFile() = runTest {
        val payload = "same-sized-cache-payload".toByteArray()
        val downloadCount = AtomicInteger(0)
        val refreshStarted = CountDownLatch(1)
        val allowRefresh = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val executor = Executors.newCachedThreadPool()
        server.executor = executor
        val port = server.address.port
        try {
            server.createContext("/drive/v3/files/bin-release-race") { exchange ->
                try {
                    if (exchange.requestURI.query.orEmpty().contains("alt=media")) {
                        if (downloadCount.incrementAndGet() == 2) {
                            refreshStarted.countDown()
                            allowRefresh.await(5, TimeUnit.SECONDS)
                        }
                        exchange.sendResponseHeaders(200, payload.size.toLong())
                        exchange.responseBody.use { it.write(payload) }
                    } else {
                        val metadata = """{"id":"bin-release-race","name":"race.bin","mimeType":"application/octet-stream","size":"${payload.size}"}"""
                            .toByteArray()
                        exchange.sendResponseHeaders(200, metadata.size.toLong())
                        exchange.responseBody.use { it.write(metadata) }
                    }
                } finally {
                    exchange.close()
                }
            }
            server.start()

            prefsRepo.updatePrivacyMode(PrivacyMode.CONTROLLED_CLOUD)
            val accountKey = "sub_alice"
            val slot = KeystoreCryptoManager.googleAccountSlot(accountKey)
            connectorService.saveCredentialBundle(slot, OAuthCredentialBundle(accessToken = "drive-release-race-token"))
            aiRepo.upsertGoogleAccount(
                GoogleAccountEntity(accountKey = accountKey, email = "alice@work.com", secretSlot = slot, isDefault = true)
            )
            val file = com.example.core.integrations.DriveWorkspaceFile(
                id = "bin-release-race",
                name = "race.bin",
                mimeType = "application/octet-stream",
                sizeBytes = payload.size.toLong()
            )
            val cacheDir = File(context.cacheDir, "drive_release_race").apply {
                deleteRecursively()
                mkdirs()
            }
            val base = "http://127.0.0.1:$port/drive/v3"
            driveClient.downloadFileToLocalCache(accountKey, file, cacheDir, base).getOrThrow()

            val refresh = async(Dispatchers.IO) {
                driveClient.downloadFileToLocalCache(accountKey, file, cacheDir, base)
            }
            assertTrue(refreshStarted.await(5, TimeUnit.SECONDS))

            val release = async(Dispatchers.IO) {
                driveClient.releaseVerifiedLocalCacheCopy(accountKey, file.id, base)
            }
            val lockField = GoogleDriveWorkspaceClient::class.java
                .getDeclaredField("cachePromotionLocks")
                .apply { isAccessible = true }
            fun registeredUsers(): Int {
                @Suppress("UNCHECKED_CAST")
                val registry = lockField.get(driveClient) as Map<String, Any>
                val entry = registry.values.firstOrNull() ?: return 0
                val usersField = entry.javaClass.getDeclaredField("users").apply { isAccessible = true }
                return usersField.getInt(entry)
            }
            withContext(Dispatchers.IO) {
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                while (registeredUsers() < 2 && System.nanoTime() < deadline) {
                    Thread.sleep(10)
                }
            }
            assertEquals(2, registeredUsers())

            allowRefresh.countDown()
            val refreshedFile = refresh.await().getOrThrow()
            assertTrue(release.await().getOrThrow())
            assertFalse("Release must run after refresh and remove the refreshed cache copy", refreshedFile.exists())
            assertEquals("LOCAL_REMOVED", aiRepo.getCloudFileByDriveId(accountKey, file.id)?.syncStatus)
            assertEquals(0, registeredUsers())
        } finally {
            allowRefresh.countDown()
            server.stop(0)
            executor.shutdownNow()
        }
    }

    @Test
    fun encryptedBackup_roundTripSelectiveRestoreRejectsWrongPassphraseAndTamper() = runTest {
        prodRepo.saveTask(TaskEntity(title = "Encrypted Task", priority = "HIGH"))
        prodRepo.saveNote(NoteEntity(title = "Encrypted Note", content = "Secret note content"))
        val backupRepo = BackupRepository(db)

        val passphrase = "Strong-Recovery-Pass-2026!"
        val selection = setOf(BackupCategory.TASKS, BackupCategory.NOTES, BackupCategory.SETTINGS)
        val encryptedJson = backupRepo.exportEncryptedBackup(
            passphrase = passphrase,
            selection = selection,
            preferencesJson = """{"cloudStoragePolicy":"CLOUD_FIRST"}"""
        ).getOrThrow()

        assertFalse(encryptedJson.contains(passphrase))
        assertFalse(encryptedJson.contains("Secret note content"))
        val envelope = EncryptedBackupCrypto.inspectEnvelope(encryptedJson).getOrThrow()
        assertEquals("PDA_E2EE_BACKUP", envelope.format)
        assertTrue(envelope.categoriesCsv.contains("tasks"))

        // Wrong passphrase must fail
        val wrongRes = backupRepo.restoreEncryptedBackup(encryptedJson, "Wrong-Passphrase-123")
        assertTrue(wrongRes.isFailure)

        // Tampered envelope checksum / ciphertext must fail
        val tampered = encryptedJson.replace(envelope.payloadSha256Hex, "f".repeat(64))
        assertTrue(backupRepo.restoreEncryptedBackup(tampered, passphrase).isFailure)

        // Clear and restore cleanly
        db.productivityDao().deleteTaskById(prodRepo.tasks.first().first().id)
        db.productivityDao().deleteNoteById(prodRepo.notes.first().first().id)
        assertTrue(prodRepo.tasks.first().isEmpty())

        val (restoredCount, restoredEnv) = backupRepo.restoreEncryptedBackup(encryptedJson, passphrase).getOrThrow()
        assertTrue(restoredCount >= 2)
        assertEquals(BackupRepository.CURRENT_SUPPORTED_SCHEMA_VERSION, restoredEnv.schemaVersion)
        assertTrue(prodRepo.tasks.first().any { it.title == "Encrypted Task" })
        assertTrue(prodRepo.notes.first().any { it.title == "Encrypted Note" })
    }

    @Test
    fun workspaceAiPlugin_enforcesFirewallLocalOnlyBlockMultiAccountDisambiguationAndHighRiskApproval() = runTest {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        try {
            server.createContext("/drive/v3/files") { ex ->
                val resp = """{"files":[{"id":"d1","name":"Tax2026.pdf","mimeType":"application/pdf","size":"2048"}]}""".toByteArray()
                ex.sendResponseHeaders(200, resp.size.toLong())
                ex.responseBody.use { it.write(resp) }
            }
            server.start()

            val slotA = KeystoreCryptoManager.googleAccountSlot("sub_alice")
            val slotB = KeystoreCryptoManager.googleAccountSlot("sub_bob")
            connectorService.saveCredentialBundle(slotA, OAuthCredentialBundle(accessToken = "tok-a"))
            connectorService.saveCredentialBundle(slotB, OAuthCredentialBundle(accessToken = "tok-b"))
            aiRepo.upsertGoogleAccount(GoogleAccountEntity(accountKey = "sub_alice", email = "alice@work.com", secretSlot = slotA, isDefault = true))
            aiRepo.upsertGoogleAccount(GoogleAccountEntity(accountKey = "sub_bob", email = "bob@personal.com", secretSlot = slotB, isDefault = false))

            val backupRepo = BackupRepository(db)
            val app = ApplicationProvider.getApplicationContext<PdaApplication>()
            val syncCoordinator = BackupSyncCoordinator(context, app.container)
            val workspaceExecutor = WorkspaceAgentToolExecutor(
                authManager = authManager,
                gmailClient = gmailClient,
                driveClient = driveClient,
                backupSyncCoordinator = syncCoordinator,
                backupRepository = backupRepo,
                connectorService = connectorService,
                aiMemoryRepo = aiRepo,
                preferencesRepo = prefsRepo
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
                preferencesRepo = prefsRepo,
                securityCenterManager = SecurityCenterManager(context, keystore),
                workspaceToolExecutor = workspaceExecutor
            )

            // 1. LOCAL_PRIVATE blocks Workspace AI tools
            prefsRepo.updatePrivacyMode(PrivacyMode.LOCAL_PRIVATE)
            val blockedPrivate = registry.executeProposal(
                ToolProposal("ws_search_gmail", "Search Gmail", params = mapOf("query" to "invoice", "account" to "alice@work.com")),
                SearchProviderType.WIKIPEDIA_OPEN
            )
            assertFalse(blockedPrivate.success)
            assertTrue(aiRepo.privacyAccessLogs.first().any { !it.allowed && it.category == "GOOGLE_WORKSPACE_FIREWALL" })

            // 2. LOCAL_LLM default provider blocks external Workspace AI transmission
            prefsRepo.updatePrivacyMode(PrivacyMode.AI_PROCESSING)
            aiRepo.saveAiProvider(
                AiProviderConfigEntity(
                    name = "Offline Gemma",
                    providerType = AiProviderKind.LOCAL_LLM.name,
                    modelName = "gemma.litertlm",
                    enabled = true,
                    isDefault = true
                )
            )
            val blockedLocalLlm = registry.executeProposal(
                ToolProposal("ws_search_drive", "Search Drive", params = mapOf("query" to "Tax", "account" to "alice@work.com")),
                SearchProviderType.WIKIPEDIA_OPEN
            )
            assertFalse(blockedLocalLlm.success)
            assertTrue(blockedLocalLlm.message.contains("Local-only AI", ignoreCase = true))

            // 3. Switch to Cloud AI provider & test granular WorkspacePrivacySettings firewall
            aiRepo.saveAiProvider(
                AiProviderConfigEntity(
                    name = "Cloud Gemini",
                    providerType = AiProviderKind.FIREBASE_GEMINI.name,
                    modelName = "gemini-2.5-flash",
                    enabled = true,
                    isDefault = true
                )
            )
            prefsRepo.updateWorkspacePrivacy(WorkspacePrivacySettings(allowAiGmailAccess = false, allowAiDriveAccess = true))
            val blockedGmailToggle = registry.executeProposal(
                ToolProposal("ws_search_gmail", "Search Gmail", params = mapOf("query" to "invoice", "account" to "alice@work.com")),
                SearchProviderType.WIKIPEDIA_OPEN
            )
            assertFalse(blockedGmailToggle.success)

            // 4. Multi-account disambiguation requires explicit account when >1 accounts exist
            prefsRepo.updateWorkspacePrivacy(WorkspacePrivacySettings(allowAiGmailAccess = true, allowAiDriveAccess = true))
            val ambiguousRes = registry.executeProposal(
                ToolProposal("ws_search_gmail", "Search Gmail", params = mapOf("query" to "invoice")),
                SearchProviderType.WIKIPEDIA_OPEN
            )
            assertFalse(ambiguousRes.success)
            assertTrue(ambiguousRes.message.contains("Multiple Google accounts", ignoreCase = true))
            assertTrue(ambiguousRes.message.contains("alice@work.com"))
            assertTrue(ambiguousRes.message.contains("bob@personal.com"))

            // 5. High-risk Workspace tools NEVER auto-approve
            prefsRepo.updateToolApprovalPolicy(autoLow = true, autoMedium = true)
            assertFalse(registry.canAutoApprove(ToolProposal("ws_create_backup", "Backup", params = emptyMap())))
            assertFalse(registry.canAutoApprove(ToolProposal("ws_restore_backup", "Restore", params = mapOf("driveFileId" to "f1"))))
            assertFalse(registry.canAutoApprove(ToolProposal("ws_upload_file_to_drive", "Upload", params = mapOf("localPath" to "/tmp/a"))))
        } finally {
            server.stop(0)
        }
    }
}
