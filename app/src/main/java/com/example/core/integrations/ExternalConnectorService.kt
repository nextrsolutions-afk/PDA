package com.example.core.integrations

import com.example.core.ai.PrivacyBlockedException
import com.example.core.security.KeystoreCryptoManager
import com.example.data.local.entity.ExternalIntegrationEntity
import com.example.data.local.entity.IntegrationKind
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.AiAndMemoryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

data class IntegrationResult(
    val success: Boolean,
    val message: String,
    val payloadPreview: String = ""
)

data class GithubRepoSummary(
    val name: String,
    val description: String,
    val stars: Int,
    val language: String,
    val htmlUrl: String
)

data class DriveFileEntry(
    val id: String,
    val name: String,
    val mimeType: String,
    val modifiedTime: String = "",
    val sizeBytes: Long = 0L
)

@Serializable
data class OAuthCredentialBundle(
    val accessToken: String = "",
    val refreshToken: String = "",
    val clientId: String = "",
    val tokenEndpoint: String = "https://oauth2.googleapis.com/token",
    val revokeEndpoint: String = "https://oauth2.googleapis.com/revoke"
)

data class OAuthPkceSession(
    val integrationId: Long,
    val clientId: String,
    val codeVerifier: String,
    val state: String,
    val redirectUri: String = ExternalConnectorService.OAUTH_REDIRECT_URI,
    val tokenEndpoint: String = "https://oauth2.googleapis.com/token"
)

enum class WorkspaceCapability(val label: String) {
    GMAIL_READ("Gmail Read"),
    GMAIL_ATTACHMENTS("Gmail Attachment Access"),
    DRIVE_BROWSE("Google Drive Browse"),
    DRIVE_DOWNLOAD("Google Drive Download"),
    DRIVE_UPLOAD("Google Drive Upload"),
    AI_GMAIL_ACCESS("AI Gmail Access"),
    AI_DRIVE_ACCESS("AI Google Drive Access"),
    SCHEDULED_BACKUP("Scheduled Cloud Backup")
}

object OAuthCallbackBus {
    private val _pendingRedirectUri = MutableStateFlow<Uri?>(null)
    val pendingRedirectUri: StateFlow<Uri?> = _pendingRedirectUri.asStateFlow()

    private val _redirectEvents = MutableSharedFlow<Uri>(replay = 2, extraBufferCapacity = 8)
    val redirectEvents: SharedFlow<Uri> = _redirectEvents.asSharedFlow()

    private val stateRedirectMap = ConcurrentHashMap<String, Uri>()

    fun postRedirectUri(uri: Uri?) {
        if (uri != null) {
            val state = uri.getQueryParameter("state").orEmpty()
            if (state.isNotBlank()) {
                stateRedirectMap[state] = uri
            }
            _pendingRedirectUri.value = uri
            _redirectEvents.tryEmit(uri)
        }
    }

    fun consumeRedirectForState(state: String): Uri? =
        if (state.isBlank()) null else stateRedirectMap.remove(state)

    fun hasPendingState(state: String): Boolean =
        state.isNotBlank() && stateRedirectMap.containsKey(state)

    fun consumeRedirectUri() {
        _pendingRedirectUri.value = null
    }
}

class ExternalConnectorService(
    private val aiMemoryRepo: AiAndMemoryRepository,
    private val preferencesRepo: UserPreferencesRepository,
    private val keystoreCrypto: KeystoreCryptoManager
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private suspend fun enforcePermission(actor: String, detail: String) {
        val prefs = preferencesRepo.preferencesFlow.first()
        if (!prefs.isExternalIntegrationPermitted()) {
            val reason = when {
                prefs.offlineModeEnabled -> "Offline Mode blocks external integrations."
                prefs.masterExternalLockdown -> "Master External Lockdown is active."
                prefs.privacyMode.name == "LOCAL_PRIVATE" -> "Local Private Mode blocks external integrations."
                else -> "External integrations are disabled in Privacy Center."
            }
            aiMemoryRepo.logPrivacyAccess(
                category = "EXTERNAL_INTEGRATION",
                actor = actor,
                detail = "$detail ($reason)",
                allowed = false
            )
            throw PrivacyBlockedException(reason)
        }
    }

    suspend fun enforceWorkspacePermission(
        capability: WorkspaceCapability,
        actor: String,
        detail: String
    ) {
        enforcePermission(actor, detail)
        val prefs = preferencesRepo.preferencesFlow.first()
        val ws = prefs.workspacePrivacy
        val allowed = when (capability) {
            WorkspaceCapability.GMAIL_READ -> ws.allowGmailRead
            WorkspaceCapability.GMAIL_ATTACHMENTS -> ws.allowGmailRead && ws.allowGmailAttachments
            WorkspaceCapability.DRIVE_BROWSE -> ws.allowDriveBrowse
            WorkspaceCapability.DRIVE_DOWNLOAD -> ws.allowDriveBrowse && ws.allowDriveDownload
            WorkspaceCapability.DRIVE_UPLOAD -> ws.allowDriveUpload
            WorkspaceCapability.AI_GMAIL_ACCESS -> ws.allowGmailRead && ws.allowAiGmailAccess
            WorkspaceCapability.AI_DRIVE_ACCESS -> ws.allowDriveBrowse && ws.allowAiDriveAccess
            WorkspaceCapability.SCHEDULED_BACKUP -> ws.allowDriveUpload && ws.allowScheduledCloudBackup
        }
        if (!allowed) {
            val reason = "Workspace permission '${capability.label}' is disabled in Privacy Center."
            aiMemoryRepo.logPrivacyAccess(
                category = "GOOGLE_WORKSPACE_FIREWALL",
                actor = actor,
                detail = "$detail ($reason)",
                allowed = false
            )
            throw PrivacyBlockedException(reason)
        }
    }

    private suspend fun updateStatus(
        integration: ExternalIntegrationEntity,
        connected: Boolean,
        connectionStatus: String,
        message: String
    ) {
        if (integration.id > 0L) {
            aiMemoryRepo.saveExternalIntegration(
                integration.copy(
                    isConnected = connected,
                    connectionStatus = connectionStatus,
                    lastTestedAtMillis = System.currentTimeMillis(),
                    lastStatusMessage = message.take(200)
                )
            )
        }
    }

    fun readCredentialBundle(secretSlot: String): OAuthCredentialBundle {
        if (secretSlot.isBlank()) return OAuthCredentialBundle()
        val raw = keystoreCrypto.readSecret(secretSlot)?.trim().orEmpty()
        if (raw.isEmpty()) return OAuthCredentialBundle()
        if (raw.startsWith("{")) {
            return runCatching { json.decodeFromString<OAuthCredentialBundle>(raw) }
                .getOrDefault(OAuthCredentialBundle(accessToken = raw))
        }
        return OAuthCredentialBundle(accessToken = raw)
    }

    fun saveCredentialBundle(secretSlot: String, bundle: OAuthCredentialBundle): Boolean {
        if (secretSlot.isBlank()) return false
        val payload = if (bundle.refreshToken.isBlank() && bundle.clientId.isBlank()) {
            bundle.accessToken.trim()
        } else {
            json.encodeToString(bundle)
        }
        val saved = keystoreCrypto.saveSecret(secretSlot, payload)
        if (!saved) return false
        if (payload.isBlank()) return !keystoreCrypto.hasSecret(secretSlot)
        return keystoreCrypto.readSecret(secretSlot) == payload
    }

    /**
     * Executes an authenticated GET and refreshes OAuth 2.0 access tokens once if HTTP 401 occurs
     * and refreshToken + clientId are stored in Android Keystore.
     */
    private fun executeAuthenticatedGetWithRefresh(
        urlString: String,
        secretSlot: String
    ): Triple<Int, String, Boolean> {
        val bundle = readCredentialBundle(secretSlot)
        val first = executeHttpGet(urlString, bundle.accessToken.ifBlank { null })
        if (first.first != 401 || bundle.refreshToken.isBlank() || bundle.clientId.isBlank()) {
            return Triple(first.first, first.second, false)
        }
        val refreshed = refreshOAuthAccessToken(bundle) ?: return Triple(first.first, first.second, false)
        saveCredentialBundle(secretSlot, refreshed)
        val retry = executeHttpGet(urlString, refreshed.accessToken)
        return Triple(retry.first, retry.second, true)
    }

    private fun refreshOAuthAccessToken(bundle: OAuthCredentialBundle): OAuthCredentialBundle? {
        val validEndpoint = KeystoreCryptoManager.validateHttpsEndpoint(
            bundle.tokenEndpoint.ifBlank { "https://oauth2.googleapis.com/token" }
        ).getOrNull() ?: return null
        val formBody = buildString {
            append("client_id=").append(URLEncoder.encode(bundle.clientId.trim(), "UTF-8"))
            append("&refresh_token=").append(URLEncoder.encode(bundle.refreshToken.trim(), "UTF-8"))
            append("&grant_type=refresh_token")
        }
        val conn = (URL(validEndpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15_000
            readTimeout = 15_000
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            setRequestProperty("User-Agent", "PDA-Android-Assistant")
        }
        return try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use {
                it.write(formBody)
                it.flush()
            }
            if (conn.responseCode !in 200..299) return null
            val text = conn.inputStream?.bufferedReader()?.use { it.readText() }.orEmpty()
            val obj = json.parseToJsonElement(text).jsonObject
            val newAccess = obj["access_token"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (newAccess.isBlank()) return null
            val nextRefresh = obj["refresh_token"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { bundle.refreshToken }
            bundle.copy(accessToken = newAccess, refreshToken = nextRefresh)
        } catch (_: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

    fun createOAuthPkceAuthorizationRequest(
        integration: ExternalIntegrationEntity,
        clientId: String,
        authEndpoint: String = "https://accounts.google.com/o/oauth2/v2/auth",
        tokenEndpoint: String = "https://oauth2.googleapis.com/token"
    ): Result<Pair<String, OAuthPkceSession>> {
        val cleanClientId = clientId.trim()
        if (cleanClientId.isBlank()) {
            return Result.failure(IllegalArgumentException("OAuth 2.0 Client ID is required to start sign-in."))
        }
        val validAuth = KeystoreCryptoManager.validateHttpsEndpoint(authEndpoint).getOrElse {
            return Result.failure(it)
        }
        val validToken = KeystoreCryptoManager.validateHttpsEndpoint(tokenEndpoint).getOrElse {
            return Result.failure(it)
        }
        val verifierBytes = ByteArray(48)
        SecureRandom().nextBytes(verifierBytes)
        val codeVerifier = Base64.encodeToString(verifierBytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val digest = MessageDigest.getInstance("SHA-256").digest(codeVerifier.toByteArray(Charsets.US_ASCII))
        val codeChallenge = Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val stateBytes = ByteArray(24)
        SecureRandom().nextBytes(stateBytes)
        val state = Base64.encodeToString(stateBytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

        val scopeList = resolveOAuthScopes(integration)
        val url = buildString {
            append(validAuth)
            append(if (validAuth.contains("?")) "&" else "?")
            append("response_type=code")
            append("&client_id=").append(URLEncoder.encode(cleanClientId, "UTF-8"))
            append("&redirect_uri=").append(URLEncoder.encode(OAUTH_REDIRECT_URI, "UTF-8"))
            append("&scope=").append(URLEncoder.encode(scopeList, "UTF-8"))
            append("&state=").append(URLEncoder.encode(state, "UTF-8"))
            append("&code_challenge=").append(URLEncoder.encode(codeChallenge, "UTF-8"))
            append("&code_challenge_method=S256")
            append("&access_type=offline")
            append("&prompt=consent")
        }
        return Result.success(
            url to OAuthPkceSession(
                integrationId = integration.id,
                clientId = cleanClientId,
                codeVerifier = codeVerifier,
                state = state,
                redirectUri = OAUTH_REDIRECT_URI,
                tokenEndpoint = validToken
            )
        )
    }

    suspend fun exchangeAuthorizationCode(
        integration: ExternalIntegrationEntity,
        session: OAuthPkceSession,
        callbackUri: Uri
    ): IntegrationResult = withContext(Dispatchers.IO) {
        try {
            enforcePermission(integration.name, "OAuth authorization code exchange")
            val errorParam = callbackUri.getQueryParameter("error")
            if (!errorParam.isNullOrBlank()) {
                val desc = callbackUri.getQueryParameter("error_description").orEmpty()
                updateStatus(integration, false, "WAITING_AUTH", "OAuth denied: $errorParam")
                return@withContext IntegrationResult(false, "OAuth sign-in rejected: $errorParam $desc".trim())
            }
            val returnedState = callbackUri.getQueryParameter("state").orEmpty()
            if (returnedState != session.state) {
                return@withContext IntegrationResult(false, "OAuth state mismatch; aborted to prevent CSRF.")
            }
            val code = callbackUri.getQueryParameter("code").orEmpty()
            if (code.isBlank()) {
                return@withContext IntegrationResult(false, "OAuth callback missing authorization code.")
            }
            val validTokenUrl = KeystoreCryptoManager.validateHttpsEndpoint(session.tokenEndpoint)
                .getOrElse { return@withContext IntegrationResult(false, it.message ?: "Invalid token endpoint") }

            val formBody = buildString {
                append("grant_type=authorization_code")
                append("&code=").append(URLEncoder.encode(code, "UTF-8"))
                append("&client_id=").append(URLEncoder.encode(session.clientId, "UTF-8"))
                append("&code_verifier=").append(URLEncoder.encode(session.codeVerifier, "UTF-8"))
                append("&redirect_uri=").append(URLEncoder.encode(session.redirectUri, "UTF-8"))
            }
            val conn = (URL(validTokenUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 15_000
                readTimeout = 15_000
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                setRequestProperty("User-Agent", "PDA-Android-Assistant")
            }
            val (httpCode, respBody) = try {
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use {
                    it.write(formBody)
                    it.flush()
                }
                val rc = conn.responseCode
                val stream = if (rc in 200..299) conn.inputStream else conn.errorStream
                rc to stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            } finally {
                conn.disconnect()
            }
            if (httpCode !in 200..299) {
                updateStatus(integration, false, "ERROR", "OAuth exchange HTTP $httpCode")
                return@withContext IntegrationResult(false, "Token exchange failed HTTP $httpCode: ${respBody.take(140)}")
            }
            val obj = json.parseToJsonElement(respBody).jsonObject
            val accessToken = obj["access_token"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (accessToken.isBlank()) {
                return@withContext IntegrationResult(false, "Token response missing access_token.")
            }
            val refreshToken = obj["refresh_token"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val slot = integration.secretSlot.ifBlank { KeystoreCryptoManager.integrationSlot(System.currentTimeMillis()) }
            val previous = readCredentialBundle(slot)
            saveCredentialBundle(
                slot,
                OAuthCredentialBundle(
                    accessToken = accessToken,
                    refreshToken = refreshToken.ifBlank { previous.refreshToken },
                    clientId = session.clientId,
                    tokenEndpoint = session.tokenEndpoint
                )
            )
            if (integration.id > 0L) {
                aiMemoryRepo.saveExternalIntegration(
                    integration.copy(
                        secretSlot = slot,
                        isConnected = true,
                        connectionStatus = "CONNECTED",
                        lastTestedAtMillis = System.currentTimeMillis(),
                        lastStatusMessage = "OAuth 2.0 PKCE connected"
                    )
                )
            }
            aiMemoryRepo.logPrivacyAccess("EXTERNAL_INTEGRATION", integration.name, "OAuth 2.0 PKCE token stored", true)
            IntegrationResult(true, "${integration.name} authorized via OAuth 2.0 PKCE.")
        } catch (e: PrivacyBlockedException) {
            IntegrationResult(false, e.message ?: "Blocked by Privacy Center.")
        } catch (e: Exception) {
            IntegrationResult(false, e.localizedMessage ?: "OAuth token exchange failed.")
        }
    }

    suspend fun revokeCredentials(integration: ExternalIntegrationEntity): IntegrationResult = withContext(Dispatchers.IO) {
        try {
            val bundle = readCredentialBundle(integration.secretSlot)
            val tokenToRevoke = bundle.refreshToken.ifBlank { bundle.accessToken }
            var remoteNote = "Local credentials wiped from Keystore"
            if (tokenToRevoke.isNotBlank() && bundle.revokeEndpoint.isNotBlank()) {
                val validRevoke = KeystoreCryptoManager.validateHttpsEndpoint(bundle.revokeEndpoint).getOrNull()
                val kind = runCatching { IntegrationKind.valueOf(integration.integrationType) }.getOrNull()
                val supportsGoogleRevoke = kind in setOf(
                    IntegrationKind.GMAIL_API,
                    IntegrationKind.GOOGLE_CALENDAR,
                    IntegrationKind.GOOGLE_DRIVE,
                    IntegrationKind.GOOGLE_TASKS
                ) || bundle.revokeEndpoint.contains("127.0.0.1") || bundle.revokeEndpoint.contains("localhost")
                if (validRevoke != null && supportsGoogleRevoke) {
                    val conn = (URL(validRevoke).openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        doOutput = true
                        connectTimeout = 10_000
                        readTimeout = 10_000
                        setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                    }
                    runCatching {
                        OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use {
                            it.write("token=" + URLEncoder.encode(tokenToRevoke, "UTF-8"))
                            it.flush()
                        }
                        val rc = conn.responseCode
                        remoteNote = if (rc in 200..299) {
                            "OAuth token revoked remotely (HTTP $rc) and wiped from Keystore"
                        } else {
                            "Keystore cleared (remote revoke HTTP $rc)"
                        }
                    }.also { conn.disconnect() }
                }
            }
            if (integration.secretSlot.isNotBlank()) {
                keystoreCrypto.saveSecret(integration.secretSlot, "")
            }
            if (integration.id > 0L) {
                aiMemoryRepo.saveExternalIntegration(
                    integration.copy(
                        isConnected = false,
                        connectionStatus = "REVOKED",
                        lastTestedAtMillis = System.currentTimeMillis(),
                        lastStatusMessage = remoteNote
                    )
                )
            }
            aiMemoryRepo.logPrivacyAccess("EXTERNAL_INTEGRATION", integration.name, remoteNote, true)
            IntegrationResult(true, remoteNote)
        } catch (e: Exception) {
            IntegrationResult(false, e.localizedMessage ?: "Credential revocation failed.")
        }
    }

    private fun resolveOAuthScopes(integration: ExternalIntegrationEntity): String {
        val kind = runCatching { IntegrationKind.valueOf(integration.integrationType) }.getOrNull()
        return when (kind) {
            IntegrationKind.GMAIL_API -> "openid email profile https://www.googleapis.com/auth/gmail.readonly"
            IntegrationKind.GOOGLE_CALENDAR -> "openid email profile https://www.googleapis.com/auth/calendar.events"
            IntegrationKind.GOOGLE_DRIVE -> "openid email profile https://www.googleapis.com/auth/drive.readonly https://www.googleapis.com/auth/drive.file"
            IntegrationKind.GOOGLE_TASKS -> "openid email profile https://www.googleapis.com/auth/tasks"
            else -> integration.scopes.ifBlank { "openid email profile" }
        }
    }

    companion object {
        const val OAUTH_REDIRECT_URI = "com.nextr.pda:/oauth2redirect"
    }

    suspend fun testConnection(integration: ExternalIntegrationEntity): IntegrationResult =
        withContext(Dispatchers.IO) {
            try {
                enforcePermission(integration.name, "Connectivity test")
                val kind = runCatching { IntegrationKind.valueOf(integration.integrationType) }
                    .getOrDefault(IntegrationKind.CUSTOM_WEBHOOK)
                val bundle = readCredentialBundle(integration.secretSlot)
                val secret = bundle.accessToken.ifBlank { null }

                val result = when (kind) {
                    IntegrationKind.GITHUB_REST -> {
                        val handle = integration.accountIdentifier.trim()
                        val endpoint = if (integration.baseUrl.isNotBlank() && integration.baseUrl != "https://api.github.com") {
                            integration.baseUrl
                        } else if (handle.isNotBlank()) {
                            "https://api.github.com/users/$handle/repos?sort=updated&per_page=5"
                        } else {
                            "https://api.github.com/rate_limit"
                        }
                        val validUrl = KeystoreCryptoManager.validateHttpsEndpoint(endpoint)
                            .getOrElse { return@withContext IntegrationResult(false, it.message ?: "Invalid URL") }
                        val (code, body) = executeHttpGet(validUrl, secret)
                        if (code in 200..299) {
                            updateStatus(integration, true, "CONNECTED", "Connected (HTTP $code)")
                            IntegrationResult(true, "GitHub responded HTTP $code", body.take(280))
                        } else {
                            updateStatus(integration, false, "ERROR", "HTTP $code")
                            IntegrationResult(false, "GitHub error HTTP $code: ${body.take(140)}")
                        }
                    }

                    IntegrationKind.TELEGRAM_BOT -> {
                        if (secret.isNullOrBlank()) {
                            updateStatus(integration, false, "WAITING_AUTH", "Waiting for Bot Token")
                            IntegrationResult(false, "Telegram Bot token is missing in Keystore.")
                        } else {
                            val base = KeystoreCryptoManager.validateHttpsEndpoint(
                                integration.baseUrl.ifBlank { "https://api.telegram.org" }
                            ).getOrElse { return@withContext IntegrationResult(false, it.message ?: "Invalid URL") }
                            val endpoint = "$base/bot${secret.trim()}/getMe"
                            val (code, body) = executeHttpGet(endpoint, null)
                            if (code in 200..299) {
                                val ok = runCatching { json.parseToJsonElement(body).jsonObject["ok"]?.jsonPrimitive?.booleanOrNull == true }.getOrDefault(true)
                                if (ok) {
                                    updateStatus(integration, true, "CONNECTED", "Telegram Bot verified (getMe OK)")
                                    IntegrationResult(true, "Telegram Bot connected (getMe OK)", body.take(260))
                                } else {
                                    updateStatus(integration, false, "ERROR", "Telegram getMe returned ok=false")
                                    IntegrationResult(false, "Telegram getMe failed: ${body.take(140)}")
                                }
                            } else {
                                updateStatus(integration, false, "ERROR", "Telegram HTTP $code")
                                IntegrationResult(false, "Telegram API error HTTP $code: ${body.take(140)}")
                            }
                        }
                    }

                    IntegrationKind.WHATSAPP_CLOUD -> {
                        val phoneNumberId = integration.accountIdentifier.trim()
                        if (secret.isNullOrBlank() || phoneNumberId.isEmpty()) {
                            updateStatus(integration, false, "WAITING_AUTH", "Waiting for Phone Number ID & Token")
                            IntegrationResult(false, "WhatsApp Cloud requires Meta Bearer token and Phone Number ID.")
                        } else {
                            val base = KeystoreCryptoManager.validateHttpsEndpoint(
                                integration.baseUrl.ifBlank { "https://graph.facebook.com/v20.0" }
                            ).getOrElse { return@withContext IntegrationResult(false, it.message ?: "Invalid URL") }
                            val endpoint = "$base/$phoneNumberId"
                            val (code, body) = executeHttpGet(endpoint, secret)
                            if (code in 200..299) {
                                updateStatus(integration, true, "CONNECTED", "WhatsApp Cloud verified (HTTP $code)")
                                IntegrationResult(true, "WhatsApp Business Cloud connected", body.take(260))
                            } else {
                                updateStatus(integration, false, "ERROR", "WhatsApp HTTP $code")
                                IntegrationResult(false, "WhatsApp Cloud HTTP $code: ${body.take(140)}")
                            }
                        }
                    }

                    IntegrationKind.YOUTUBE_API -> {
                        if (secret.isNullOrBlank()) {
                            updateStatus(integration, false, "WAITING_AUTH", "Waiting for YouTube API Key")
                            IntegrationResult(false, "YouTube Data API v3 key is missing in Keystore.")
                        } else {
                            val base = KeystoreCryptoManager.validateHttpsEndpoint(
                                integration.baseUrl.ifBlank { "https://www.googleapis.com/youtube/v3" }
                            ).getOrElse { return@withContext IntegrationResult(false, it.message ?: "Invalid URL") }
                            val q = integration.accountIdentifier.trim().ifBlank { "Android" }
                            val endpoint = "$base/search?part=snippet&maxResults=3&type=video&q=${URLEncoder.encode(q, "UTF-8")}&key=${URLEncoder.encode(secret.trim(), "UTF-8")}"
                            val (code, body) = executeHttpGet(endpoint, null)
                            if (code in 200..299) {
                                updateStatus(integration, true, "CONNECTED", "YouTube API verified (HTTP $code)")
                                IntegrationResult(true, "YouTube Data API connected", body.take(280))
                            } else {
                                updateStatus(integration, false, "ERROR", "YouTube HTTP $code")
                                IntegrationResult(false, "YouTube API HTTP $code: ${body.take(140)}")
                            }
                        }
                    }

                    IntegrationKind.GMAIL_API,
                    IntegrationKind.GOOGLE_CALENDAR,
                    IntegrationKind.GOOGLE_DRIVE,
                    IntegrationKind.GOOGLE_TASKS -> testGoogleWorkspaceEndpoint(integration, kind, secret)

                    IntegrationKind.CUSTOM_WEBHOOK,
                    IntegrationKind.CUSTOM_REST -> {
                        val validUrl = KeystoreCryptoManager.validateHttpsEndpoint(integration.baseUrl)
                            .getOrElse { return@withContext IntegrationResult(false, it.message ?: "Invalid HTTPS webhook URL") }
                        val payload = """{"source":"PDA","event":"connection_test","timestamp":${System.currentTimeMillis()}}"""
                        val (code, body) = executeHttpPost(validUrl, secret, payload)
                        if (code in 200..299) {
                            updateStatus(integration, true, "CONNECTED", "Endpoint OK (HTTP $code)")
                            IntegrationResult(true, "Endpoint accepted test event (HTTP $code)", body.take(260))
                        } else {
                            updateStatus(integration, false, "ERROR", "HTTP $code")
                            IntegrationResult(false, "Endpoint failed HTTP $code: ${body.take(140)}")
                        }
                    }
                }
                aiMemoryRepo.logPrivacyAccess(
                    category = "EXTERNAL_INTEGRATION",
                    actor = integration.name,
                    detail = "Connectivity test -> ${result.message}",
                    allowed = true
                )
                result
            } catch (e: PrivacyBlockedException) {
                IntegrationResult(false, e.message ?: "Blocked by Privacy Center.")
            } catch (e: Exception) {
                IntegrationResult(false, e.localizedMessage ?: "Integration check failed.")
            }
        }

    private suspend fun testGoogleWorkspaceEndpoint(
        integration: ExternalIntegrationEntity,
        kind: IntegrationKind,
        secret: String?
    ): IntegrationResult {
        if (secret.isNullOrBlank()) {
            updateStatus(integration, false, "WAITING_AUTH", "Awaiting OAuth 2.0 Bearer Token")
            return IntegrationResult(
                false,
                "${kind.label} requires OAuth 2.0 Bearer token (and optional Refresh Token + Client ID). Local Calendar/Document/Draft handoff remains available without OAuth."
            )
        }
        val base = KeystoreCryptoManager.validateHttpsEndpoint(integration.baseUrl)
            .getOrElse { return IntegrationResult(false, it.message ?: "Invalid HTTPS URL") }
        val testEndpoint = when {
            base != UniversalPluginRegistry.descriptorFor(kind).defaultBaseUrl -> base
            kind == IntegrationKind.GMAIL_API -> "$base/users/me/profile"
            kind == IntegrationKind.GOOGLE_CALENDAR -> "$base/users/me/calendarList?maxResults=5"
            kind == IntegrationKind.GOOGLE_DRIVE -> "$base/about?fields=user"
            kind == IntegrationKind.GOOGLE_TASKS -> "$base/users/@me/lists?maxResults=5"
            else -> base
        }
        val (code, body, refreshed) = executeAuthenticatedGetWithRefresh(testEndpoint, integration.secretSlot)
        return if (code in 200..299) {
            val suffix = if (refreshed) " after OAuth token refresh" else ""
            updateStatus(integration, true, "CONNECTED", "Verified (HTTP $code$suffix)")
            IntegrationResult(true, "${kind.label} connected$suffix (HTTP $code)", body.take(320))
        } else {
            val statusCode = if (code == 401) "WAITING_AUTH" else "ERROR"
            updateStatus(integration, false, statusCode, "HTTP $code")
            IntegrationResult(false, "${kind.label} HTTP $code: ${body.take(140)}")
        }
    }

    suspend fun runServiceAction(integration: ExternalIntegrationEntity): IntegrationResult =
        withContext(Dispatchers.IO) {
            try {
                enforcePermission(integration.name, "Run service action")
                val kind = runCatching { IntegrationKind.valueOf(integration.integrationType) }
                    .getOrDefault(IntegrationKind.CUSTOM_WEBHOOK)
                val bundle = readCredentialBundle(integration.secretSlot)
                val token = bundle.accessToken.ifBlank { null }

                when (kind) {
                    IntegrationKind.TELEGRAM_BOT -> {
                        if (token.isNullOrBlank()) return@withContext IntegrationResult(false, "Telegram Bot token required.")
                        val base = KeystoreCryptoManager.validateHttpsEndpoint(integration.baseUrl.ifBlank { "https://api.telegram.org" })
                            .getOrElse { return@withContext IntegrationResult(false, it.message ?: "Invalid URL") }
                        val (code, body) = executeHttpGet("$base/bot$token/getUpdates?limit=5", null)
                        if (code in 200..299) IntegrationResult(true, "Fetched Telegram bot updates", body.take(400))
                        else IntegrationResult(false, "Telegram getUpdates HTTP $code: ${body.take(140)}")
                    }
                    IntegrationKind.YOUTUBE_API -> {
                        if (token.isNullOrBlank()) return@withContext IntegrationResult(false, "YouTube Data API v3 key required.")
                        val base = KeystoreCryptoManager.validateHttpsEndpoint(integration.baseUrl.ifBlank { "https://www.googleapis.com/youtube/v3" })
                            .getOrElse { return@withContext IntegrationResult(false, it.message ?: "Invalid URL") }
                        val q = integration.accountIdentifier.trim().ifBlank { "Kotlin Jetpack Compose" }
                        val (code, body) = executeHttpGet("$base/search?part=snippet&maxResults=5&type=video&q=${URLEncoder.encode(q, "UTF-8")}&key=${URLEncoder.encode(token, "UTF-8")}", null)
                        if (code in 200..299) {
                            val titles = runCatching {
                                json.parseToJsonElement(body).jsonObject["items"]?.jsonArray?.mapNotNull { item ->
                                    item.jsonObject["snippet"]?.jsonObject?.get("title")?.jsonPrimitive?.contentOrNull
                                }.orEmpty()
                            }.getOrDefault(emptyList())
                            val preview = if (titles.isEmpty()) body.take(300) else titles.joinToString("\n") { "• $it" }
                            IntegrationResult(true, "Found ${titles.size} YouTube videos for \"$q\"", preview)
                        } else {
                            IntegrationResult(false, "YouTube HTTP $code: ${body.take(140)}")
                        }
                    }
                    IntegrationKind.GMAIL_API,
                    IntegrationKind.GOOGLE_CALENDAR,
                    IntegrationKind.GOOGLE_DRIVE,
                    IntegrationKind.GOOGLE_TASKS -> {
                        if (token.isNullOrBlank()) return@withContext IntegrationResult(false, "OAuth 2.0 Bearer token required.")
                        val base = KeystoreCryptoManager.validateHttpsEndpoint(integration.baseUrl)
                            .getOrElse { return@withContext IntegrationResult(false, it.message ?: "Invalid URL") }
                        val url = when (kind) {
                            IntegrationKind.GMAIL_API -> "$base/users/me/messages?maxResults=5"
                            IntegrationKind.GOOGLE_CALENDAR -> "$base/calendars/primary/events?maxResults=5"
                            IntegrationKind.GOOGLE_DRIVE -> "$base/files?pageSize=5&fields=files(id,name,mimeType)"
                            IntegrationKind.GOOGLE_TASKS -> "$base/users/@me/lists?maxResults=5"
                        }
                        val (code, body, _) = executeAuthenticatedGetWithRefresh(url, integration.secretSlot)
                        if (code in 200..299) IntegrationResult(true, "${kind.label} sync OK", body.take(400))
                        else IntegrationResult(false, "${kind.label} HTTP $code: ${body.take(140)}")
                    }
                    IntegrationKind.WHATSAPP_CLOUD -> testConnection(integration)
                    else -> sendWebhookEvent(integration, "pda_manual_ping", "Triggered from PDA Integrations")
                }
            } catch (e: PrivacyBlockedException) {
                IntegrationResult(false, e.message ?: "Blocked by Privacy Center.")
            } catch (e: Exception) {
                IntegrationResult(false, e.localizedMessage ?: "Service action failed.")
            }
        }

    suspend fun fetchGithubRepos(integration: ExternalIntegrationEntity): Result<List<GithubRepoSummary>> =
        withContext(Dispatchers.IO) {
            runCatching {
                enforcePermission(integration.name, "Fetch GitHub repositories")
                val handle = integration.accountIdentifier.trim()
                val endpoint = if (integration.baseUrl.isNotBlank() && integration.baseUrl != "https://api.github.com") {
                    integration.baseUrl
                } else {
                    require(handle.isNotBlank()) { "GitHub username is required." }
                    "https://api.github.com/users/$handle/repos?sort=updated&per_page=8"
                }
                val validUrl = KeystoreCryptoManager.validateHttpsEndpoint(endpoint).getOrThrow()
                val secret = readCredentialBundle(integration.secretSlot).accessToken.ifBlank { null }
                val (code, body) = executeHttpGet(validUrl, secret)
                if (code !in 200..299) {
                    error("GitHub API error HTTP $code: ${body.take(160)}")
                }
                val arr = json.parseToJsonElement(body).jsonArray
                val repos = arr.mapNotNull { el ->
                    val obj = el.jsonObject
                    GithubRepoSummary(
                        name = obj["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null,
                        description = obj["description"]?.jsonPrimitive?.contentOrNull ?: "",
                        stars = obj["stargazers_count"]?.jsonPrimitive?.intOrNull ?: 0,
                        language = obj["language"]?.jsonPrimitive?.contentOrNull ?: "Unknown",
                        htmlUrl = obj["html_url"]?.jsonPrimitive?.contentOrNull ?: ""
                    )
                }
                updateStatus(integration, true, "CONNECTED", "Synced ${repos.size} repos")
                aiMemoryRepo.logPrivacyAccess(
                    category = "EXTERNAL_INTEGRATION",
                    actor = integration.name,
                    detail = "Fetched ${repos.size} GitHub repositories",
                    allowed = true
                )
                repos
            }
        }

    suspend fun listDriveFiles(
        integration: ExternalIntegrationEntity,
        query: String = ""
    ): Result<List<DriveFileEntry>> = withContext(Dispatchers.IO) {
        runCatching {
            enforcePermission(integration.name, "List Google Drive files")
            val bundle = readCredentialBundle(integration.secretSlot)
            require(bundle.accessToken.isNotBlank()) {
                "Google Drive requires OAuth 2.0 sign-in. Local storage & backup work without Google Drive."
            }
            val base = KeystoreCryptoManager.validateHttpsEndpoint(
                integration.baseUrl.ifBlank { "https://www.googleapis.com/drive/v3" }
            ).getOrThrow().trimEnd('/')
            val filterClause = if (query.isBlank()) {
                "trashed = false"
            } else {
                val safeQ = query.trim().replace("'", "\\'")
                "trashed = false and name contains '$safeQ'"
            }
            val endpoint = "$base/files?pageSize=25&orderBy=modifiedTime%20desc&fields=files(id,name,mimeType,modifiedTime,size)&q=${
                URLEncoder.encode(filterClause, "UTF-8")
            }"
            val (code, body, _) = executeAuthenticatedGetWithRefresh(endpoint, integration.secretSlot)
            if (code !in 200..299) {
                error("Google Drive HTTP $code: ${body.take(180)}")
            }
            val files = parseDriveFilesResponse(body)
            updateStatus(integration, true, "CONNECTED", "Listed ${files.size} Drive file(s)")
            aiMemoryRepo.logPrivacyAccess(
                category = "EXTERNAL_INTEGRATION",
                actor = integration.name,
                detail = "Listed ${files.size} Google Drive files",
                allowed = true
            )
            files
        }
    }

    suspend fun downloadDriveFileText(
        integration: ExternalIntegrationEntity,
        fileId: String,
        mimeType: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            enforcePermission(integration.name, "Download Google Drive file $fileId")
            val base = KeystoreCryptoManager.validateHttpsEndpoint(
                integration.baseUrl.ifBlank { "https://www.googleapis.com/drive/v3" }
            ).getOrThrow().trimEnd('/')
            val encodedId = URLEncoder.encode(fileId.trim(), "UTF-8")
            val endpoint = if (mimeType.startsWith("application/vnd.google-apps.")) {
                "$base/files/$encodedId/export?mimeType=text%2Fplain"
            } else {
                "$base/files/$encodedId?alt=media"
            }
            val (code, body, _) = executeAuthenticatedGetWithRefresh(endpoint, integration.secretSlot)
            if (code !in 200..299) {
                error("Drive download HTTP $code: ${body.take(160)}")
            }
            aiMemoryRepo.logPrivacyAccess(
                category = "EXTERNAL_INTEGRATION",
                actor = integration.name,
                detail = "Downloaded Drive file $fileId (${body.length} chars)",
                allowed = true
            )
            body
        }
    }

    suspend fun uploadFileToDrive(
        integration: ExternalIntegrationEntity,
        fileName: String,
        contentText: String,
        mimeType: String = "application/json"
    ): Result<DriveFileEntry> = withContext(Dispatchers.IO) {
        runCatching {
            enforcePermission(integration.name, "Upload '$fileName' to Google Drive")
            var bundle = readCredentialBundle(integration.secretSlot)
            require(bundle.accessToken.isNotBlank()) {
                "Google Drive OAuth token is required to upload backups."
            }
            val base = KeystoreCryptoManager.validateHttpsEndpoint(
                integration.baseUrl.ifBlank { "https://www.googleapis.com/drive/v3" }
            ).getOrThrow().trimEnd('/')
            val uploadEndpoint = if (base.contains("googleapis.com/drive/v3")) {
                base.replace("googleapis.com/drive/v3", "googleapis.com/upload/drive/v3") + "/files?uploadType=multipart&fields=id,name,mimeType,modifiedTime,size"
            } else {
                "$base/upload/files?uploadType=multipart&fields=id,name,mimeType,modifiedTime,size"
            }

            fun performUpload(token: String): Pair<Int, String> {
                val boundary = "pda_drive_boundary_${System.currentTimeMillis()}"
                val metadataJson = JsonObject(
                    mapOf(
                        "name" to JsonPrimitive(fileName),
                        "mimeType" to JsonPrimitive(mimeType)
                    )
                ).toString()
                val multipartBody = buildString {
                    append("--").append(boundary).append("\r\n")
                    append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
                    append(metadataJson).append("\r\n")
                    append("--").append(boundary).append("\r\n")
                    append("Content-Type: ").append(mimeType).append("; charset=UTF-8\r\n\r\n")
                    append(contentText).append("\r\n")
                    append("--").append(boundary).append("--")
                }
                val conn = (URL(uploadEndpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 20_000
                    readTimeout = 25_000
                    setRequestProperty("Authorization", "Bearer ${token.trim()}")
                    setRequestProperty("Content-Type", "multipart/related; boundary=$boundary")
                    setRequestProperty("User-Agent", "PDA-Android-Assistant")
                }
                return try {
                    OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use {
                        it.write(multipartBody)
                        it.flush()
                    }
                    val rc = conn.responseCode
                    val stream = if (rc in 200..299) conn.inputStream else conn.errorStream
                    rc to stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                } finally {
                    conn.disconnect()
                }
            }

            var (code, body) = performUpload(bundle.accessToken)
            if (code == 401 && bundle.refreshToken.isNotBlank() && bundle.clientId.isNotBlank()) {
                val refreshed = refreshOAuthAccessToken(bundle)
                if (refreshed != null) {
                    saveCredentialBundle(integration.secretSlot, refreshed)
                    bundle = refreshed
                    val retry = performUpload(bundle.accessToken)
                    code = retry.first
                    body = retry.second
                }
            }
            if (code !in 200..299) {
                error("Drive upload HTTP $code: ${body.take(180)}")
            }
            val obj = json.parseToJsonElement(body).jsonObject
            val uploaded = DriveFileEntry(
                id = obj["id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                name = obj["name"]?.jsonPrimitive?.contentOrNull ?: fileName,
                mimeType = obj["mimeType"]?.jsonPrimitive?.contentOrNull ?: mimeType,
                modifiedTime = obj["modifiedTime"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                sizeBytes = obj["size"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: contentText.length.toLong()
            )
            updateStatus(integration, true, "CONNECTED", "Uploaded ${uploaded.name}")
            aiMemoryRepo.logPrivacyAccess(
                category = "EXTERNAL_INTEGRATION",
                actor = integration.name,
                detail = "Uploaded '${uploaded.name}' to Google Drive",
                allowed = true
            )
            uploaded
        }
    }

    internal fun parseDriveFilesResponse(rawJson: String): List<DriveFileEntry> {
        val obj = json.parseToJsonElement(rawJson).jsonObject
        val arr = obj["files"]?.jsonArray ?: return emptyList()
        return arr.mapNotNull { el ->
            val item = el.jsonObject
            val id = item["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val name = item["name"]?.jsonPrimitive?.contentOrNull ?: id
            DriveFileEntry(
                id = id,
                name = name,
                mimeType = item["mimeType"]?.jsonPrimitive?.contentOrNull ?: "application/octet-stream",
                modifiedTime = item["modifiedTime"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                sizeBytes = item["size"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L
            )
        }
    }

    suspend fun sendWebhookEvent(
        integration: ExternalIntegrationEntity,
        eventTitle: String,
        details: String
    ): IntegrationResult = withContext(Dispatchers.IO) {
        try {
            enforcePermission(integration.name, "Trigger webhook: $eventTitle")
            val validUrl = KeystoreCryptoManager.validateHttpsEndpoint(integration.baseUrl)
                .getOrElse { return@withContext IntegrationResult(false, it.message ?: "Invalid URL") }
            val secret = readCredentialBundle(integration.secretSlot).accessToken.ifBlank { null }
            val safePayload = JsonObject(
                mapOf(
                    "source" to JsonPrimitive("PDA"),
                    "event" to JsonPrimitive(eventTitle),
                    "details" to JsonPrimitive(details),
                    "timestamp" to JsonPrimitive(System.currentTimeMillis())
                )
            ).toString()
            val (code, body) = executeHttpPost(validUrl, secret, safePayload)
            aiMemoryRepo.logPrivacyAccess(
                category = "EXTERNAL_INTEGRATION",
                actor = integration.name,
                detail = "Webhook '$eventTitle' -> HTTP $code",
                allowed = true
            )
            if (code in 200..299) {
                updateStatus(integration, true, "CONNECTED", "Triggered HTTP $code")
                IntegrationResult(true, "Webhook sent (HTTP $code)", body.take(220))
            } else {
                updateStatus(integration, false, "ERROR", "HTTP $code")
                IntegrationResult(false, "Webhook rejected HTTP $code")
            }
        } catch (e: PrivacyBlockedException) {
            IntegrationResult(false, e.message ?: "Blocked by Privacy Center.")
        } catch (e: Exception) {
            IntegrationResult(false, e.localizedMessage ?: "Webhook delivery failed.")
        }
    }

    private fun executeHttpGet(urlString: String, bearerToken: String?): Pair<Int, String> {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 15_000
            setRequestProperty("Accept", "application/json, application/vnd.github+json")
            setRequestProperty("User-Agent", "PDA-Android-Assistant")
            if (!bearerToken.isNullOrBlank()) {
                setRequestProperty("Authorization", "Bearer ${bearerToken.trim()}")
            }
        }
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            code to text
        } finally {
            conn.disconnect()
        }
    }

    private fun executeHttpPost(urlString: String, bearerToken: String?, payload: String): Pair<Int, String> {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15_000
            readTimeout = 15_000
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("User-Agent", "PDA-Android-Assistant")
            if (!bearerToken.isNullOrBlank()) {
                setRequestProperty("Authorization", "Bearer ${bearerToken.trim()}")
            }
        }
        return try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use {
                it.write(payload)
                it.flush()
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            code to text
        } finally {
            conn.disconnect()
        }
    }
}
