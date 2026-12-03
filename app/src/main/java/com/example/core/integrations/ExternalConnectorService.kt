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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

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

class ExternalConnectorService(
    private val aiMemoryRepo: AiAndMemoryRepository,
    private val preferencesRepo: UserPreferencesRepository,
    private val keystoreCrypto: KeystoreCryptoManager
) {
    private val json = Json { ignoreUnknownKeys = true }

    private suspend fun enforcePermission(actor: String, detail: String) {
        val prefs = preferencesRepo.preferencesFlow.first()
        if (!prefs.isExternalIntegrationPermitted()) {
            val reason = when {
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

    private suspend fun updateStatus(
        integration: ExternalIntegrationEntity,
        connected: Boolean,
        message: String
    ) {
        if (integration.id > 0L) {
            aiMemoryRepo.saveExternalIntegration(
                integration.copy(
                    isConnected = connected,
                    lastTestedAtMillis = System.currentTimeMillis(),
                    lastStatusMessage = message.take(200)
                )
            )
        }
    }

    suspend fun testConnection(integration: ExternalIntegrationEntity): IntegrationResult =
        withContext(Dispatchers.IO) {
            try {
                enforcePermission(integration.name, "Connectivity test")
                val kind = runCatching { IntegrationKind.valueOf(integration.integrationType) }
                    .getOrDefault(IntegrationKind.CUSTOM_WEBHOOK)
                val secret = if (integration.secretSlot.isNotBlank()) {
                    keystoreCrypto.readSecret(integration.secretSlot)
                } else null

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
                            updateStatus(integration, true, "Connected (HTTP $code)")
                            IntegrationResult(true, "GitHub responded HTTP $code", body.take(240))
                        } else {
                            updateStatus(integration, false, "HTTP $code")
                            IntegrationResult(false, "GitHub error HTTP $code: ${body.take(140)}")
                        }
                    }

                    IntegrationKind.CUSTOM_WEBHOOK -> {
                        val validUrl = KeystoreCryptoManager.validateHttpsEndpoint(integration.baseUrl)
                            .getOrElse { return@withContext IntegrationResult(false, it.message ?: "Invalid HTTPS webhook URL") }
                        val payload = """{"source":"PDA","event":"connection_test","timestamp":${System.currentTimeMillis()}}"""
                        val (code, body) = executeHttpPost(validUrl, secret, payload)
                        if (code in 200..299) {
                            updateStatus(integration, true, "Webhook OK (HTTP $code)")
                            IntegrationResult(true, "Webhook accepted test event (HTTP $code)", body.take(200))
                        } else {
                            updateStatus(integration, false, "HTTP $code")
                            IntegrationResult(false, "Webhook failed HTTP $code: ${body.take(140)}")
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
                val secret = if (integration.secretSlot.isNotBlank()) {
                    keystoreCrypto.readSecret(integration.secretSlot)
                } else null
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
                updateStatus(integration, true, "Synced ${repos.size} repos")
                aiMemoryRepo.logPrivacyAccess(
                    category = "EXTERNAL_INTEGRATION",
                    actor = integration.name,
                    detail = "Fetched ${repos.size} GitHub repositories",
                    allowed = true
                )
                repos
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
            val secret = if (integration.secretSlot.isNotBlank()) {
                keystoreCrypto.readSecret(integration.secretSlot)
            } else null
            val safeTitle = JsonObject(mapOf(
                "source" to kotlinx.serialization.json.JsonPrimitive("PDA"),
                "event" to kotlinx.serialization.json.JsonPrimitive(eventTitle),
                "details" to kotlinx.serialization.json.JsonPrimitive(details),
                "timestamp" to kotlinx.serialization.json.JsonPrimitive(System.currentTimeMillis())
            )).toString()
            val (code, body) = executeHttpPost(validUrl, secret, safeTitle)
            aiMemoryRepo.logPrivacyAccess(
                category = "EXTERNAL_INTEGRATION",
                actor = integration.name,
                detail = "Webhook '$eventTitle' -> HTTP $code",
                allowed = true
            )
            if (code in 200..299) {
                updateStatus(integration, true, "Triggered HTTP $code")
                IntegrationResult(true, "Webhook sent (HTTP $code)", body.take(180))
            } else {
                updateStatus(integration, false, "HTTP $code")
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
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "PDA-Android-Assistant")
            if (!bearerToken.isNullOrBlank()) {
                setRequestProperty("Authorization", "Bearer $bearerToken")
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
                setRequestProperty("Authorization", "Bearer $bearerToken")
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
