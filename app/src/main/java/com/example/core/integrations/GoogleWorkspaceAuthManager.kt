package com.example.core.integrations

import android.net.Uri
import android.util.Base64
import com.example.core.ai.PrivacyBlockedException
import com.example.core.security.KeystoreCryptoManager
import com.example.data.local.entity.GoogleAccountEntity
import com.example.data.local.entity.IntegrationKind
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.AiAndMemoryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.IOException
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

enum class WorkspaceAuthErrorKind {
    NONE,
    PRIVACY_BLOCKED,
    NEEDS_REAUTH,
    INSUFFICIENT_SCOPE,
    QUOTA_EXCEEDED,
    NETWORK_UNAVAILABLE,
    API_ERROR
}

data class WorkspaceAuthResult(
    val success: Boolean,
    val message: String,
    val account: GoogleAccountEntity? = null,
    val errorKind: WorkspaceAuthErrorKind = WorkspaceAuthErrorKind.NONE
)

data class WorkspaceOAuthScopeSelection(
    val includeGmailRead: Boolean = true,
    val includeDriveRead: Boolean = true,
    val includeDriveFileWrite: Boolean = true
) {
    fun toScopeString(): String = buildList {
        add("openid")
        add("email")
        add("profile")
        if (includeGmailRead) add(SCOPE_GMAIL_READONLY)
        if (includeDriveRead) add(SCOPE_DRIVE_READONLY)
        if (includeDriveFileWrite) add(SCOPE_DRIVE_FILE)
    }.joinToString(" ")

    companion object {
        const val SCOPE_GMAIL_READONLY = "https://www.googleapis.com/auth/gmail.readonly"
        const val SCOPE_DRIVE_READONLY = "https://www.googleapis.com/auth/drive.readonly"
        const val SCOPE_DRIVE_FILE = "https://www.googleapis.com/auth/drive.file"
    }
}

data class WorkspaceOAuthSession(
    val clientId: String,
    val codeVerifier: String,
    val state: String,
    val requestedScopes: String,
    val redirectUri: String = ExternalConnectorService.OAUTH_REDIRECT_URI,
    val authEndpoint: String = "https://accounts.google.com/o/oauth2/v2/auth",
    val tokenEndpoint: String = "https://oauth2.googleapis.com/token",
    val userInfoEndpoint: String = "https://www.googleapis.com/oauth2/v3/userinfo",
    val driveBaseUrl: String = "https://www.googleapis.com/drive/v3",
    val revokeEndpoint: String = "https://oauth2.googleapis.com/revoke",
    val targetAccountKey: String = ""
)

data class WorkspaceTokenResolution(
    val account: GoogleAccountEntity,
    val accessToken: String,
    val refreshed: Boolean = false
)

/**
 * Multi-Account Google Workspace OAuth 2.0 PKCE & credential isolation manager.
 * Each connected Google account keeps an independent Keystore secret slot keyed by canonical accountKey.
 */
class GoogleWorkspaceAuthManager(
    private val aiMemoryRepo: AiAndMemoryRepository,
    private val preferencesRepo: UserPreferencesRepository,
    private val keystoreCrypto: KeystoreCryptoManager,
    private val connectorService: ExternalConnectorService
) {
    private val pendingSessions = ConcurrentHashMap<String, WorkspaceOAuthSession>()

    fun hasPendingSessions(): Boolean = pendingSessions.isNotEmpty()

    fun hasSessionForState(state: String): Boolean =
        state.isNotBlank() && pendingSessions.containsKey(state)

    fun startAuthorization(
        clientId: String,
        scopeSelection: WorkspaceOAuthScopeSelection = WorkspaceOAuthScopeSelection(),
        loginHintEmail: String = "",
        targetAccountKey: String = "",
        authEndpoint: String = "https://accounts.google.com/o/oauth2/v2/auth",
        tokenEndpoint: String = "https://oauth2.googleapis.com/token",
        userInfoEndpoint: String = "https://www.googleapis.com/oauth2/v3/userinfo",
        driveBaseUrl: String = "https://www.googleapis.com/drive/v3",
        revokeEndpoint: String = "https://oauth2.googleapis.com/revoke"
    ): Result<Pair<String, WorkspaceOAuthSession>> {
        val cleanClientId = clientId.trim()
        if (cleanClientId.isBlank()) {
            return Result.failure(IllegalArgumentException("Google OAuth 2.0 Client ID is required."))
        }
        val validAuth = KeystoreCryptoManager.validateHttpsEndpoint(authEndpoint).getOrElse {
            return Result.failure(it)
        }
        val validToken = KeystoreCryptoManager.validateHttpsEndpoint(tokenEndpoint).getOrElse {
            return Result.failure(it)
        }
        val validUserInfo = KeystoreCryptoManager.validateHttpsEndpoint(userInfoEndpoint).getOrElse {
            return Result.failure(it)
        }
        val validDrive = KeystoreCryptoManager.validateHttpsEndpoint(driveBaseUrl).getOrElse {
            return Result.failure(it)
        }
        val validRevoke = KeystoreCryptoManager.validateHttpsEndpoint(revokeEndpoint).getOrElse {
            return Result.failure(it)
        }

        val verifierBytes = ByteArray(48).also { SecureRandom().nextBytes(it) }
        val codeVerifier = Base64.encodeToString(verifierBytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val challengeDigest = MessageDigest.getInstance("SHA-256").digest(codeVerifier.toByteArray(Charsets.US_ASCII))
        val codeChallenge = Base64.encodeToString(challengeDigest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val stateBytes = ByteArray(24).also { SecureRandom().nextBytes(it) }
        val state = Base64.encodeToString(stateBytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

        val scopeString = scopeSelection.toScopeString()
        val authUrl = buildString {
            append(validAuth)
            append(if (validAuth.contains("?")) "&" else "?")
            append("response_type=code")
            append("&client_id=").append(URLEncoder.encode(cleanClientId, "UTF-8"))
            append("&redirect_uri=").append(URLEncoder.encode(ExternalConnectorService.OAUTH_REDIRECT_URI, "UTF-8"))
            append("&scope=").append(URLEncoder.encode(scopeString, "UTF-8"))
            append("&state=").append(URLEncoder.encode(state, "UTF-8"))
            append("&code_challenge=").append(URLEncoder.encode(codeChallenge, "UTF-8"))
            append("&code_challenge_method=S256")
            append("&access_type=offline")
            append("&include_granted_scopes=true")
            append("&prompt=").append(if (loginHintEmail.isBlank()) "select_account%20consent" else "consent")
            if (loginHintEmail.isNotBlank()) {
                append("&login_hint=").append(URLEncoder.encode(loginHintEmail.trim(), "UTF-8"))
            }
        }
        val session = WorkspaceOAuthSession(
            clientId = cleanClientId,
            codeVerifier = codeVerifier,
            state = state,
            requestedScopes = scopeString,
            authEndpoint = validAuth,
            tokenEndpoint = validToken,
            userInfoEndpoint = validUserInfo,
            driveBaseUrl = validDrive,
            revokeEndpoint = validRevoke,
            targetAccountKey = targetAccountKey.trim()
        )
        pendingSessions[state] = session
        return Result.success(authUrl to session)
    }

    fun cancelPendingSession(state: String) {
        if (state.isNotBlank()) pendingSessions.remove(state)
    }

    suspend fun completeAuthorization(callbackUri: Uri): WorkspaceAuthResult = withContext(Dispatchers.IO) {
        val state = callbackUri.getQueryParameter("state").orEmpty()
        if (state.isBlank()) {
            return@withContext WorkspaceAuthResult(false, "OAuth callback missing state parameter.")
        }
        val session = pendingSessions.remove(state)
            ?: return@withContext WorkspaceAuthResult(false, "No active Google Workspace OAuth session matches this callback.")
        OAuthCallbackBus.consumeRedirectForState(state)
        OAuthCallbackBus.consumeRedirectUri()

        try {
            val prefs = preferencesRepo.preferencesFlow.first()
            if (!prefs.isExternalIntegrationPermitted()) {
                val reason = "External integrations blocked by Privacy Center or Offline Mode."
                aiMemoryRepo.logPrivacyAccess("GOOGLE_WORKSPACE", "OAuth", reason, false)
                return@withContext WorkspaceAuthResult(false, reason, errorKind = WorkspaceAuthErrorKind.PRIVACY_BLOCKED)
            }

            val err = callbackUri.getQueryParameter("error")
            if (!err.isNullOrBlank()) {
                val desc = callbackUri.getQueryParameter("error_description").orEmpty()
                return@withContext WorkspaceAuthResult(
                    false,
                    "Google authorization declined: $err $desc".trim(),
                    errorKind = WorkspaceAuthErrorKind.NEEDS_REAUTH
                )
            }

            val code = callbackUri.getQueryParameter("code").orEmpty()
            if (code.isBlank()) {
                return@withContext WorkspaceAuthResult(false, "OAuth callback missing authorization code.")
            }

            val formBody = buildString {
                append("grant_type=authorization_code")
                append("&code=").append(URLEncoder.encode(code, "UTF-8"))
                append("&client_id=").append(URLEncoder.encode(session.clientId, "UTF-8"))
                append("&code_verifier=").append(URLEncoder.encode(session.codeVerifier, "UTF-8"))
                append("&redirect_uri=").append(URLEncoder.encode(session.redirectUri, "UTF-8"))
            }

            val (tokenCode, tokenBody) = httpPostForm(session.tokenEndpoint, formBody)
            if (tokenCode !in 200..299) {
                return@withContext WorkspaceAuthResult(
                    false,
                    "OAuth token exchange failed HTTP $tokenCode: ${tokenBody.take(160)}",
                    errorKind = classifyHttpError(tokenCode, tokenBody)
                )
            }

            val tokenObj = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
                .parseToJsonElement(tokenBody).jsonObject
            val accessToken = tokenObj["access_token"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (accessToken.isBlank()) {
                return@withContext WorkspaceAuthResult(false, "OAuth response missing access_token.")
            }
            val refreshToken = tokenObj["refresh_token"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val grantedScopes = tokenObj["scope"]?.jsonPrimitive?.contentOrNull.orEmpty()
                .ifBlank { session.requestedScopes }

            val userInfo = fetchUserProfile(session.userInfoEndpoint, accessToken)
            val resolvedEmail = userInfo.email.trim().ifBlank {
                "google-user-${System.currentTimeMillis()}@unknown.local"
            }
            val accountKey = session.targetAccountKey.ifBlank {
                userInfo.sub.trim().ifBlank { resolvedEmail.lowercase() }
            }

            val existing = aiMemoryRepo.getGoogleAccountByKey(accountKey)
                ?: aiMemoryRepo.getGoogleAccountByEmail(resolvedEmail)
            val effectiveKey = existing?.accountKey ?: accountKey
            val slot = existing?.secretSlot?.ifBlank { KeystoreCryptoManager.googleAccountSlot(effectiveKey) }
                ?: KeystoreCryptoManager.googleAccountSlot(effectiveKey)

            val previousBundle = connectorService.readCredentialBundle(slot)
            val saved = connectorService.saveCredentialBundle(
                slot,
                OAuthCredentialBundle(
                    accessToken = accessToken,
                    refreshToken = refreshToken.ifBlank { previousBundle.refreshToken },
                    clientId = session.clientId,
                    tokenEndpoint = session.tokenEndpoint,
                    revokeEndpoint = session.revokeEndpoint
                )
            )
            if (!saved) {
                return@withContext WorkspaceAuthResult(false, "Failed to persist encrypted OAuth tokens in Android Keystore.")
            }

            val quota = fetchDriveStorageQuota(session.driveBaseUrl, accessToken)
            val allExisting = aiMemoryRepo.getGoogleAccountsSync()
            val now = System.currentTimeMillis()
            val accountEntity = GoogleAccountEntity(
                accountKey = effectiveKey,
                email = resolvedEmail,
                displayName = userInfo.name.ifBlank { existing?.displayName ?: resolvedEmail.substringBefore("@") },
                avatarUrl = userInfo.picture.ifBlank { existing?.avatarUrl.orEmpty() },
                secretSlot = slot,
                clientId = session.clientId,
                grantedScopes = grantedScopes,
                status = "CONNECTED",
                lastError = "",
                lastSyncAtMillis = now,
                storageQuotaUsedBytes = quota.first,
                storageQuotaTotalBytes = quota.second,
                isDefault = existing?.isDefault ?: allExisting.isEmpty(),
                createdAtMillis = existing?.createdAtMillis ?: now,
                updatedAtMillis = now
            )
            aiMemoryRepo.upsertGoogleAccount(accountEntity)
            aiMemoryRepo.logPrivacyAccess(
                category = "GOOGLE_WORKSPACE",
                actor = resolvedEmail,
                detail = "Connected Google Workspace account ($grantedScopes)",
                allowed = true
            )
            WorkspaceAuthResult(true, "Connected Google account $resolvedEmail", account = accountEntity)
        } catch (e: IOException) {
            WorkspaceAuthResult(
                false,
                "Network unavailable during Google sign-in: ${e.localizedMessage ?: "offline"}",
                errorKind = WorkspaceAuthErrorKind.NETWORK_UNAVAILABLE
            )
        } catch (e: Exception) {
            WorkspaceAuthResult(
                false,
                e.localizedMessage ?: "Google Workspace sign-in failed.",
                errorKind = WorkspaceAuthErrorKind.API_ERROR
            )
        }
    }

    suspend fun getValidAccessToken(
        accountKey: String,
        forceRefresh: Boolean = false
    ): Result<WorkspaceTokenResolution> = withContext(Dispatchers.IO) {
        val account = aiMemoryRepo.getGoogleAccountByKey(accountKey)
            ?: return@withContext Result.failure(IllegalStateException("Google account '$accountKey' not found."))
        val bundle = connectorService.readCredentialBundle(account.secretSlot)
        if (bundle.accessToken.isBlank() && bundle.refreshToken.isBlank()) {
            markAccountError(account, "NEEDS_REAUTH", "Credentials missing; reconnect account.")
            return@withContext Result.failure(IllegalStateException("Account ${account.email} needs reconnection."))
        }
        if (!forceRefresh && bundle.accessToken.isNotBlank()) {
            return@withContext Result.success(WorkspaceTokenResolution(account, bundle.accessToken, refreshed = false))
        }
        if (bundle.refreshToken.isBlank() || bundle.clientId.isBlank()) {
            markAccountError(account, "NEEDS_REAUTH", "Access token expired and no refresh token available.")
            return@withContext Result.failure(IllegalStateException("Session expired for ${account.email}. Re-sign in required."))
        }
        val refreshedBundle = refreshBundle(bundle)
        if (refreshedBundle == null) {
            markAccountError(account, "NEEDS_REAUTH", "OAuth refresh token rejected or revoked.")
            return@withContext Result.failure(IllegalStateException("Unable to refresh token for ${account.email}; reconnect required."))
        }
        connectorService.saveCredentialBundle(account.secretSlot, refreshedBundle)
        val updated = account.copy(status = "CONNECTED", lastError = "", lastSyncAtMillis = System.currentTimeMillis())
        aiMemoryRepo.upsertGoogleAccount(updated)
        Result.success(WorkspaceTokenResolution(updated, refreshedBundle.accessToken, refreshed = true))
    }

    suspend fun markAccountError(account: GoogleAccountEntity, status: String, errorMessage: String) {
        aiMemoryRepo.upsertGoogleAccount(
            account.copy(
                status = status,
                lastError = errorMessage.take(240),
                updatedAtMillis = System.currentTimeMillis()
            )
        )
    }

    suspend fun refreshAccountQuota(accountKey: String, driveBaseUrl: String = "https://www.googleapis.com/drive/v3"): WorkspaceAuthResult =
        withContext(Dispatchers.IO) {
            val tokenRes = getValidAccessToken(accountKey).getOrElse { err ->
                return@withContext WorkspaceAuthResult(
                    false,
                    err.message ?: "Account unavailable.",
                    errorKind = WorkspaceAuthErrorKind.NEEDS_REAUTH
                )
            }
            return@withContext try {
                val quota = fetchDriveStorageQuota(driveBaseUrl, tokenRes.accessToken)
                val updated = tokenRes.account.copy(
                    status = "CONNECTED",
                    lastError = "",
                    lastSyncAtMillis = System.currentTimeMillis(),
                    storageQuotaUsedBytes = if (quota.second > 0L || quota.first > 0L) quota.first else tokenRes.account.storageQuotaUsedBytes,
                    storageQuotaTotalBytes = if (quota.second > 0L) quota.second else tokenRes.account.storageQuotaTotalBytes
                )
                aiMemoryRepo.upsertGoogleAccount(updated)
                WorkspaceAuthResult(true, "Synced ${updated.email}", account = updated)
            } catch (e: IOException) {
                WorkspaceAuthResult(
                    false,
                    "Network error syncing ${tokenRes.account.email}",
                    account = tokenRes.account,
                    errorKind = WorkspaceAuthErrorKind.NETWORK_UNAVAILABLE
                )
            } catch (e: Exception) {
                WorkspaceAuthResult(
                    false,
                    e.localizedMessage ?: "Failed to refresh account quota.",
                    account = tokenRes.account,
                    errorKind = WorkspaceAuthErrorKind.API_ERROR
                )
            }
        }

    suspend fun disconnectAccount(
        accountKey: String,
        revokeRemotely: Boolean = true,
        removeRecord: Boolean = true
    ): WorkspaceAuthResult = withContext(Dispatchers.IO) {
        val account = aiMemoryRepo.getGoogleAccountByKey(accountKey)
            ?: return@withContext WorkspaceAuthResult(false, "Google account not found.")
        val bundle = connectorService.readCredentialBundle(account.secretSlot)
        val tokenToRevoke = bundle.refreshToken.ifBlank { bundle.accessToken }
        var revokeNote = "Credentials wiped from Keystore for ${account.email}."
        if (revokeRemotely && tokenToRevoke.isNotBlank() && bundle.revokeEndpoint.isNotBlank()) {
            val validRevoke = KeystoreCryptoManager.validateHttpsEndpoint(bundle.revokeEndpoint).getOrNull()
            if (validRevoke != null) {
                runCatching {
                    val (rc, _) = httpPostForm(validRevoke, "token=" + URLEncoder.encode(tokenToRevoke, "UTF-8"))
                    revokeNote = if (rc in 200..299) {
                        "Revoked remote OAuth token (HTTP $rc) and wiped local Keystore for ${account.email}."
                    } else {
                        "Cleared local Keystore for ${account.email} (remote revoke HTTP $rc)."
                    }
                }
            }
        }
        keystoreCrypto.clearSecret(account.secretSlot)
        if (removeRecord) {
            val wasDefault = account.isDefault
            aiMemoryRepo.deleteGoogleAccount(accountKey)
            if (wasDefault) {
                val remaining = aiMemoryRepo.getGoogleAccountsSync().firstOrNull()
                if (remaining != null) {
                    aiMemoryRepo.setDefaultGoogleAccount(remaining.accountKey)
                }
            }
        } else {
            aiMemoryRepo.upsertGoogleAccount(
                account.copy(
                    status = if (revokeRemotely) "REVOKED" else "DISCONNECTED",
                    lastError = "",
                    isDefault = false
                )
            )
        }
        aiMemoryRepo.logPrivacyAccess("GOOGLE_WORKSPACE", account.email, revokeNote, true)
        WorkspaceAuthResult(true, revokeNote)
    }

    /**
     * Non-destructively mirrors any legacy Google ExternalIntegrationEntity token into GoogleAccountEntity
     * if no matching GoogleAccountEntity exists yet, keeping legacy integrations & tests intact.
     */
    suspend fun migrateLegacyIntegrationsIfNeeded() = withContext(Dispatchers.IO) {
        val legacyGoogle = aiMemoryRepo.getExternalIntegrationsSync().filter { integ ->
            val kind = runCatching { IntegrationKind.valueOf(integ.integrationType) }.getOrNull()
            kind in setOf(IntegrationKind.GMAIL_API, IntegrationKind.GOOGLE_DRIVE) &&
                integ.isConnected &&
                integ.secretSlot.isNotBlank()
        }
        if (legacyGoogle.isEmpty()) return@withContext
        val existingAccounts = aiMemoryRepo.getGoogleAccountsSync().toMutableList()
        legacyGoogle.forEach { integ ->
            val bundle = connectorService.readCredentialBundle(integ.secretSlot)
            if (bundle.accessToken.isBlank()) return@forEach
            val emailGuess = integ.accountIdentifier.trim().ifBlank { "workspace_${integ.id}@google.local" }
            val key = emailGuess.lowercase()
            if (existingAccounts.any { it.accountKey == key || it.email.equals(emailGuess, ignoreCase = true) }) {
                return@forEach
            }
            val newSlot = KeystoreCryptoManager.googleAccountSlot(key)
            connectorService.saveCredentialBundle(newSlot, bundle)
            val entity = GoogleAccountEntity(
                accountKey = key,
                email = emailGuess,
                displayName = integ.name.ifBlank { emailGuess.substringBefore("@") },
                secretSlot = newSlot,
                clientId = bundle.clientId,
                grantedScopes = integ.scopes.ifBlank { WorkspaceOAuthScopeSelection().toScopeString() },
                status = "CONNECTED",
                lastSyncAtMillis = integ.lastTestedAtMillis,
                isDefault = existingAccounts.isEmpty()
            )
            aiMemoryRepo.upsertGoogleAccount(entity)
            existingAccounts.add(entity)
        }
    }

    suspend fun resolveAccount(accountIdentifierOrKey: String?): Result<GoogleAccountEntity> {
        val accounts = aiMemoryRepo.getGoogleAccountsSync()
        if (accounts.isEmpty()) {
            return Result.failure(IllegalStateException("No Google Workspace accounts connected."))
        }
        val clean = accountIdentifierOrKey?.trim().orEmpty()
        if (clean.isNotBlank()) {
            val match = accounts.firstOrNull {
                it.accountKey.equals(clean, ignoreCase = true) ||
                    it.email.equals(clean, ignoreCase = true) ||
                    it.displayName.equals(clean, ignoreCase = true)
            }
            return if (match != null) {
                Result.success(match)
            } else {
                Result.failure(
                    IllegalArgumentException(
                        "Account '$clean' not found. Connected accounts: ${accounts.joinToString { it.email }}"
                    )
                )
            }
        }
        if (accounts.size == 1) {
            return Result.success(accounts.first())
        }
        val listSummary = accounts.joinToString { "${it.email} (${it.accountKey})" }
        return Result.failure(
            IllegalStateException("Multiple Google accounts are connected. Please specify which account: $listSummary")
        )
    }

    private fun refreshBundle(bundle: OAuthCredentialBundle): OAuthCredentialBundle? {
        val validToken = KeystoreCryptoManager.validateHttpsEndpoint(
            bundle.tokenEndpoint.ifBlank { "https://oauth2.googleapis.com/token" }
        ).getOrNull() ?: return null
        val formBody = buildString {
            append("client_id=").append(URLEncoder.encode(bundle.clientId.trim(), "UTF-8"))
            append("&refresh_token=").append(URLEncoder.encode(bundle.refreshToken.trim(), "UTF-8"))
            append("&grant_type=refresh_token")
        }
        val (code, text) = httpPostForm(validToken, formBody)
        if (code !in 200..299) return null
        val obj = runCatching {
            kotlinx.serialization.json.Json { ignoreUnknownKeys = true }.parseToJsonElement(text).jsonObject
        }.getOrNull() ?: return null
        val newAccess = obj["access_token"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (newAccess.isBlank()) return null
        val nextRefresh = obj["refresh_token"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { bundle.refreshToken }
        return bundle.copy(accessToken = newAccess, refreshToken = nextRefresh)
    }

    private data class UserProfilePayload(val sub: String, val email: String, val name: String, val picture: String)

    private fun fetchUserProfile(userInfoEndpoint: String, accessToken: String): UserProfilePayload {
        val validUrl = KeystoreCryptoManager.validateHttpsEndpoint(userInfoEndpoint).getOrNull()
            ?: return UserProfilePayload("", "", "", "")
        val (code, body) = executeBearerGet(validUrl, accessToken)
        if (code !in 200..299) return UserProfilePayload("", "", "", "")
        val obj = runCatching {
            kotlinx.serialization.json.Json { ignoreUnknownKeys = true }.parseToJsonElement(body).jsonObject
        }.getOrNull() ?: return UserProfilePayload("", "", "", "")
        return UserProfilePayload(
            sub = obj["sub"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            email = obj["email"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            name = obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            picture = obj["picture"]?.jsonPrimitive?.contentOrNull.orEmpty()
        )
    }

    private fun fetchDriveStorageQuota(driveBaseUrl: String, accessToken: String): Pair<Long, Long> {
        val base = KeystoreCryptoManager.validateHttpsEndpoint(driveBaseUrl).getOrNull()?.trimEnd('/')
            ?: return 0L to 0L
        val (code, body) = executeBearerGet("$base/about?fields=user,storageQuota", accessToken)
        if (code !in 200..299) return 0L to 0L
        val obj = runCatching {
            kotlinx.serialization.json.Json { ignoreUnknownKeys = true }.parseToJsonElement(body).jsonObject
        }.getOrNull() ?: return 0L to 0L
        val quotaObj = obj["storageQuota"]?.jsonObject ?: return 0L to 0L
        val used = quotaObj["usage"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L
        val total = quotaObj["limit"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L
        return used to total
    }

    private fun httpPostForm(urlString: String, formBody: String): Pair<Int, String> {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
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
            val rc = conn.responseCode
            val stream = if (rc in 200..299) conn.inputStream else conn.errorStream
            rc to stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        } finally {
            conn.disconnect()
        }
    }

    private fun executeBearerGet(urlString: String, accessToken: String): Pair<Int, String> {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 15_000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Authorization", "Bearer ${accessToken.trim()}")
            setRequestProperty("User-Agent", "PDA-Android-Assistant")
        }
        return try {
            val rc = conn.responseCode
            val stream = if (rc in 200..299) conn.inputStream else conn.errorStream
            rc to stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        fun classifyHttpError(httpCode: Int, body: String): WorkspaceAuthErrorKind {
            val lower = body.lowercase()
            return when {
                httpCode == 401 -> WorkspaceAuthErrorKind.NEEDS_REAUTH
                httpCode == 403 && (lower.contains("insufficient") || lower.contains("scope")) ->
                    WorkspaceAuthErrorKind.INSUFFICIENT_SCOPE
                httpCode == 403 || httpCode == 429 || lower.contains("quota") || lower.contains("ratelimit") ->
                    WorkspaceAuthErrorKind.QUOTA_EXCEEDED
                else -> WorkspaceAuthErrorKind.API_ERROR
            }
        }
    }
}
