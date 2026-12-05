package com.example.core.integrations

import android.content.Context
import android.util.Base64
import com.example.core.security.KeystoreCryptoManager
import com.example.data.repository.AiAndMemoryRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

enum class GmailMailbox(val labelId: String?, val displayName: String) {
    INBOX("INBOX", "Inbox"),
    SENT("SENT", "Sent"),
    DRAFTS("DRAFT", "Drafts"),
    ALL(null, "All Mail")
}

@Serializable
data class GmailAttachmentMeta(
    val partId: String,
    val attachmentId: String,
    val filename: String,
    val mimeType: String,
    val sizeBytes: Long,
    val contentId: String = "",
    val isInline: Boolean = false
) {
    val isImage: Boolean get() = mimeType.startsWith("image/", ignoreCase = true)
    val isVideo: Boolean get() = mimeType.startsWith("video/", ignoreCase = true)
    val isAudio: Boolean get() = mimeType.startsWith("audio/", ignoreCase = true)
    val isPdf: Boolean get() = mimeType.equals("application/pdf", ignoreCase = true)
}

@Serializable
data class GmailMessageSummary(
    val id: String,
    val threadId: String = "",
    val subject: String = "(No subject)",
    val from: String = "",
    val to: String = "",
    val date: String = "",
    val snippet: String = "",
    val labelIds: List<String> = emptyList(),
    val hasAttachments: Boolean = false,
    val internalDateMillis: Long = 0L
)

@Serializable
data class GmailMessageDetail(
    val id: String,
    val threadId: String = "",
    val subject: String = "(No subject)",
    val from: String = "",
    val to: String = "",
    val cc: String = "",
    val date: String = "",
    val snippet: String = "",
    val plainTextBody: String = "",
    val sanitizedHtmlBody: String = "",
    val hasExternalImages: Boolean = false,
    val attachments: List<GmailAttachmentMeta> = emptyList(),
    val labelIds: List<String> = emptyList()
)

data class GmailListPage(
    val messages: List<GmailMessageSummary>,
    val nextPageToken: String? = null
)

/**
 * Multi-account read-only Gmail REST client.
 * Never sends, modifies, or deletes user messages. Supports paginated inbox/sent/drafts/search,
 * recursive MIME parsing, script-stripped HTML sanitization, and streaming attachment downloads.
 */
class GmailWorkspaceClient(
    private val context: Context,
    private val authManager: GoogleWorkspaceAuthManager,
    private val connectorService: ExternalConnectorService,
    private val aiMemoryRepo: AiAndMemoryRepository
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun listMessages(
        accountKey: String,
        mailbox: GmailMailbox = GmailMailbox.INBOX,
        query: String = "",
        pageToken: String = "",
        pageSize: Int = 15,
        gmailBaseUrl: String = DEFAULT_GMAIL_BASE_URL
    ): Result<GmailListPage> = withContext(Dispatchers.IO) {
        runCatching {
            val base = KeystoreCryptoManager.validateHttpsEndpoint(gmailBaseUrl).getOrThrow().trimEnd('/')
            connectorService.enforceWorkspacePermission(
                capability = WorkspaceCapability.GMAIL_READ,
                actor = accountKey,
                detail = "List Gmail messages (${mailbox.displayName})"
            )
            val resolved = authManager.getValidAccessToken(accountKey).getOrThrow()
            var accessToken = resolved.accessToken

            val url = buildString {
                append("$base/users/me/messages?maxResults=${pageSize.coerceIn(1, 50)}")
                if (!mailbox.labelId.isNullOrBlank()) {
                    append("&labelIds=").append(URLEncoder.encode(mailbox.labelId, "UTF-8"))
                }
                if (query.isNotBlank()) {
                    append("&q=").append(URLEncoder.encode(query.trim(), "UTF-8"))
                }
                if (pageToken.isNotBlank()) {
                    append("&pageToken=").append(URLEncoder.encode(pageToken.trim(), "UTF-8"))
                }
            }

            var (code, body) = executeGet(url, accessToken)
            if (code == 401) {
                val refreshed = authManager.getValidAccessToken(accountKey, forceRefresh = true).getOrThrow()
                accessToken = refreshed.accessToken
                val retry = executeGet(url, accessToken)
                code = retry.first
                body = retry.second
            }
            if (code !in 200..299) {
                val errKind = GoogleWorkspaceAuthManager.classifyHttpError(code, body)
                if (errKind == WorkspaceAuthErrorKind.NEEDS_REAUTH || errKind == WorkspaceAuthErrorKind.INSUFFICIENT_SCOPE) {
                    authManager.markAccountError(resolved.account, errKind.name, "Gmail HTTP $code")
                }
                error("Gmail list HTTP $code: ${body.take(180)}")
            }

            val rootObj = json.parseToJsonElement(body).jsonObject
            val nextToken = rootObj["nextPageToken"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            val rawMessages = rootObj["messages"]?.jsonArray.orEmpty()
            val summaries = mutableListOf<GmailMessageSummary>()
            for (el in rawMessages) {
                currentCoroutineContext().ensureActive()
                val msgId = el.jsonObject["id"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (msgId.isBlank()) continue
                val metaSummary = fetchMessageSummary(base, msgId, accessToken)
                if (metaSummary != null) summaries.add(metaSummary)
            }
            aiMemoryRepo.logPrivacyAccess(
                category = "GOOGLE_WORKSPACE_GMAIL",
                actor = resolved.account.email,
                detail = "Listed ${summaries.size} Gmail messages (${mailbox.displayName})",
                allowed = true
            )
            GmailListPage(messages = summaries, nextPageToken = nextToken)
        }
    }

    suspend fun getMessageDetail(
        accountKey: String,
        messageId: String,
        gmailBaseUrl: String = DEFAULT_GMAIL_BASE_URL
    ): Result<GmailMessageDetail> = withContext(Dispatchers.IO) {
        runCatching {
            val base = KeystoreCryptoManager.validateHttpsEndpoint(gmailBaseUrl).getOrThrow().trimEnd('/')
            connectorService.enforceWorkspacePermission(
                capability = WorkspaceCapability.GMAIL_READ,
                actor = accountKey,
                detail = "Read Gmail message $messageId"
            )
            val resolved = authManager.getValidAccessToken(accountKey).getOrThrow()
            var accessToken = resolved.accessToken
            val url = "$base/users/me/messages/${URLEncoder.encode(messageId.trim(), "UTF-8")}?format=full"
            var (code, body) = executeGet(url, accessToken)
            if (code == 401) {
                val refreshed = authManager.getValidAccessToken(accountKey, forceRefresh = true).getOrThrow()
                accessToken = refreshed.accessToken
                val retry = executeGet(url, accessToken)
                code = retry.first
                body = retry.second
            }
            if (code !in 200..299) {
                error("Gmail message HTTP $code: ${body.take(180)}")
            }

            val root = json.parseToJsonElement(body).jsonObject
            val payload = root["payload"]?.jsonObject ?: JsonObject(emptyMap())
            val headers = extractHeaders(payload)
            val parsed = MutableMimeAccumulator()
            walkMimePart(payload, parsed)

            val inlineCidMap = mutableMapOf<String, String>()
            for (att in parsed.attachments.filter { it.isInline && it.contentId.isNotBlank() && it.sizeBytes <= MAX_INLINE_CID_BYTES }) {
                if (att.attachmentId.isNotBlank()) {
                    val bytes = fetchAttachmentBytesRaw(base, messageId, att.attachmentId, accessToken)
                    if (bytes != null && bytes.isNotEmpty()) {
                        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                        inlineCidMap[att.contentId.trim('<', '>')] = "data:${att.mimeType};base64,$b64"
                    }
                }
            }

            val rawHtml = parsed.htmlParts.joinToString("\n")
            val (sanitizedHtml, hasExternalImgs) = sanitizeEmailHtml(rawHtml, inlineCidMap)
            val plainText = parsed.plainParts.joinToString("\n\n").ifBlank {
                if (sanitizedHtml.isNotBlank()) stripHtmlTags(sanitizedHtml) else root["snippet"]?.jsonPrimitive?.contentOrNull.orEmpty()
            }

            val detail = GmailMessageDetail(
                id = root["id"]?.jsonPrimitive?.contentOrNull ?: messageId,
                threadId = root["threadId"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                subject = headers["subject"].orEmpty().ifBlank { "(No subject)" },
                from = headers["from"].orEmpty(),
                to = headers["to"].orEmpty(),
                cc = headers["cc"].orEmpty(),
                date = headers["date"].orEmpty(),
                snippet = root["snippet"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                plainTextBody = plainText,
                sanitizedHtmlBody = sanitizedHtml,
                hasExternalImages = hasExternalImgs,
                attachments = parsed.attachments.filterNot { it.isInline && it.contentId.isNotBlank() && it.filename.isBlank() },
                labelIds = root["labelIds"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
            )
            aiMemoryRepo.logPrivacyAccess(
                category = "GOOGLE_WORKSPACE_GMAIL",
                actor = resolved.account.email,
                detail = "Opened email '${detail.subject.take(60)}' (${detail.attachments.size} attachments)",
                allowed = true
            )
            detail
        }
    }

    suspend fun downloadAttachmentToFile(
        accountKey: String,
        messageId: String,
        attachment: GmailAttachmentMeta,
        targetDir: File = File(context.filesDir, "pda_attachments"),
        gmailBaseUrl: String = DEFAULT_GMAIL_BASE_URL,
        onProgress: (bytesDownloaded: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val base = KeystoreCryptoManager.validateHttpsEndpoint(gmailBaseUrl).getOrThrow().trimEnd('/')
            connectorService.enforceWorkspacePermission(
                capability = WorkspaceCapability.GMAIL_ATTACHMENTS,
                actor = accountKey,
                detail = "Download Gmail attachment '${attachment.filename}'"
            )
            require(attachment.attachmentId.isNotBlank()) { "Attachment ID is missing for '${attachment.filename}'." }
            val resolved = authManager.getValidAccessToken(accountKey).getOrThrow()
            var accessToken = resolved.accessToken

            val url = "$base/users/me/messages/${URLEncoder.encode(messageId.trim(), "UTF-8")}" +
                "/attachments/${URLEncoder.encode(attachment.attachmentId.trim(), "UTF-8")}"

            targetDir.mkdirs()
            val safeAcct = accountKey.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(24)
            val safeMsg = messageId.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(24)
            val safeName = attachment.filename.ifBlank { "attachment_${attachment.partId}" }
                .replace(Regex("[^a-zA-Z0-9._ -]"), "_")
            val destFile = File(targetDir, "${safeAcct}_${safeMsg}_$safeName")

            // If cached already with expected non-zero size, reuse immediately
            if (destFile.exists() && destFile.length() > 0L &&
                (attachment.sizeBytes <= 0L || destFile.length() == attachment.sizeBytes)
            ) {
                onProgress(destFile.length(), destFile.length())
                return@runCatching destFile
            }

            var (code, body) = executeGet(url, accessToken)
            if (code == 401) {
                val refreshed = authManager.getValidAccessToken(accountKey, forceRefresh = true).getOrThrow()
                accessToken = refreshed.accessToken
                val retry = executeGet(url, accessToken)
                code = retry.first
                body = retry.second
            }
            if (code !in 200..299) {
                error("Attachment download HTTP $code: ${body.take(160)}")
            }

            val obj = json.parseToJsonElement(body).jsonObject
            val rawBase64Url = obj["data"]?.jsonPrimitive?.contentOrNull.orEmpty()
            require(rawBase64Url.isNotBlank()) { "Gmail attachment payload did not contain binary data." }

            val totalApprox = (rawBase64Url.length * 3L) / 4L
            onProgress(0L, attachment.sizeBytes.coerceAtLeast(totalApprox))

            val tempFile = File(targetDir, "${destFile.name}.tmp")
            try {
                streamBase64UrlToFile(rawBase64Url, tempFile) { written ->
                    onProgress(written, attachment.sizeBytes.coerceAtLeast(totalApprox))
                }
                if (destFile.exists()) destFile.delete()
                if (!tempFile.renameTo(destFile)) {
                    tempFile.copyTo(destFile, overwrite = true)
                    tempFile.delete()
                }
            } catch (ce: CancellationException) {
                tempFile.delete()
                throw ce
            } catch (e: Exception) {
                tempFile.delete()
                throw e
            }

            aiMemoryRepo.logPrivacyAccess(
                category = "GOOGLE_WORKSPACE_GMAIL",
                actor = resolved.account.email,
                detail = "Downloaded Gmail attachment '${attachment.filename}' (${destFile.length()} bytes)",
                allowed = true
            )
            destFile
        }
    }

    private fun fetchMessageSummary(baseUrl: String, messageId: String, accessToken: String): GmailMessageSummary? {
        val url = "$baseUrl/users/me/messages/${URLEncoder.encode(messageId, "UTF-8")}" +
            "?format=metadata&metadataHeaders=Subject&metadataHeaders=From&metadataHeaders=To&metadataHeaders=Date"
        val (code, body) = executeGet(url, accessToken)
        if (code !in 200..299) return null
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val payload = root["payload"]?.jsonObject ?: JsonObject(emptyMap())
        val headers = extractHeaders(payload)
        val hasAttach = detectAttachmentsQuick(payload)
        return GmailMessageSummary(
            id = root["id"]?.jsonPrimitive?.contentOrNull ?: messageId,
            threadId = root["threadId"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            subject = headers["subject"].orEmpty().ifBlank { "(No subject)" },
            from = headers["from"].orEmpty(),
            to = headers["to"].orEmpty(),
            date = headers["date"].orEmpty(),
            snippet = root["snippet"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            labelIds = root["labelIds"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty(),
            hasAttachments = hasAttach,
            internalDateMillis = root["internalDate"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L
        )
    }

    private fun fetchAttachmentBytesRaw(
        baseUrl: String,
        messageId: String,
        attachmentId: String,
        accessToken: String
    ): ByteArray? {
        val url = "$baseUrl/users/me/messages/${URLEncoder.encode(messageId, "UTF-8")}" +
            "/attachments/${URLEncoder.encode(attachmentId, "UTF-8")}"
        val (code, body) = executeGet(url, accessToken)
        if (code !in 200..299) return null
        val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val data = obj["data"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (data.isBlank()) return null
        return decodeBase64Url(data)
    }

    private class MutableMimeAccumulator {
        val plainParts = mutableListOf<String>()
        val htmlParts = mutableListOf<String>()
        val attachments = mutableListOf<GmailAttachmentMeta>()
    }

    private fun walkMimePart(part: JsonObject, acc: MutableMimeAccumulator) {
        val mimeType = part["mimeType"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val partId = part["partId"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val filename = part["filename"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val bodyObj = part["body"]?.jsonObject
        val attachmentId = bodyObj?.get("attachmentId")?.jsonPrimitive?.contentOrNull.orEmpty()
        val inlineData = bodyObj?.get("data")?.jsonPrimitive?.contentOrNull.orEmpty()
        val sizeBytes = bodyObj?.get("size")?.jsonPrimitive?.longOrNull ?: 0L
        val headers = extractHeaders(part)
        val contentDisposition = headers["content-disposition"].orEmpty()
        val contentId = headers["content-id"].orEmpty()
        val isInline = contentDisposition.contains("inline", ignoreCase = true) || contentId.isNotBlank()

        if (filename.isNotBlank() || attachmentId.isNotBlank()) {
            acc.attachments.add(
                GmailAttachmentMeta(
                    partId = partId.ifBlank { acc.attachments.size.toString() },
                    attachmentId = attachmentId,
                    filename = if (filename.isNotBlank()) filename else if (isInline && contentId.isNotBlank()) "" else "part_${partId.ifBlank { acc.attachments.size.toString() }}",
                    mimeType = mimeType.ifBlank { "application/octet-stream" },
                    sizeBytes = sizeBytes,
                    contentId = contentId,
                    isInline = isInline
                )
            )
        } else if (mimeType.equals("text/plain", ignoreCase = true) && inlineData.isNotBlank()) {
            acc.plainParts.add(String(decodeBase64Url(inlineData), Charsets.UTF_8))
        } else if (mimeType.equals("text/html", ignoreCase = true) && inlineData.isNotBlank()) {
            acc.htmlParts.add(String(decodeBase64Url(inlineData), Charsets.UTF_8))
        }

        val childParts = part["parts"]?.jsonArray.orEmpty()
        for (child in childParts) {
            walkMimePart(child.jsonObject, acc)
        }
    }

    private fun detectAttachmentsQuick(part: JsonObject): Boolean {
        val filename = part["filename"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val attachmentId = part["body"]?.jsonObject?.get("attachmentId")?.jsonPrimitive?.contentOrNull.orEmpty()
        if (filename.isNotBlank() || attachmentId.isNotBlank()) return true
        return part["parts"]?.jsonArray.orEmpty().any { detectAttachmentsQuick(it.jsonObject) }
    }

    private fun extractHeaders(part: JsonObject): Map<String, String> {
        val map = mutableMapOf<String, String>()
        part["headers"]?.jsonArray.orEmpty().forEach { h ->
            val obj = h.jsonObject
            val name = obj["name"]?.jsonPrimitive?.contentOrNull?.lowercase().orEmpty()
            val value = obj["value"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (name.isNotBlank()) map[name] = value
        }
        return map
    }

    private suspend fun streamBase64UrlToFile(
        base64Url: String,
        target: File,
        onProgress: (Long) -> Unit
    ) {
        // Chunk along 4-character Base64 boundaries (~192KB base64 chars -> ~144KB decoded binary)
        val chunkChars = 192 * 1024
        var offset = 0
        var written = 0L
        FileOutputStream(target).use { out ->
            while (offset < base64Url.length) {
                currentCoroutineContext().ensureActive()
                val end = (offset + chunkChars).coerceAtMost(base64Url.length)
                val slice = base64Url.substring(offset, end)
                val decoded = decodeBase64Url(slice)
                out.write(decoded)
                written += decoded.size
                onProgress(written)
                offset = end
            }
            out.flush()
        }
    }

    private fun executeGet(urlString: String, accessToken: String): Pair<Int, String> {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 25_000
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
        const val DEFAULT_GMAIL_BASE_URL = "https://gmail.googleapis.com/gmail/v1"
        private const val MAX_INLINE_CID_BYTES = 1_500_000L

        internal fun decodeBase64Url(encoded: String): ByteArray {
            if (encoded.isBlank()) return ByteArray(0)
            val normalized = encoded.replace('-', '+').replace('_', '/').replace("\n", "").replace("\r", "")
            val padded = when (normalized.length % 4) {
                2 -> "$normalized=="
                3 -> "$normalized="
                else -> normalized
            }
            return Base64.decode(padded, Base64.DEFAULT)
        }

        internal fun sanitizeEmailHtml(
            rawHtml: String,
            inlineCidDataUris: Map<String, String> = emptyMap()
        ): Pair<String, Boolean> {
            if (rawHtml.isBlank()) return "" to false
            var clean = rawHtml
                .replace(Regex("(?is)<script[^>]*>.*?</script>"), "")
                .replace(Regex("(?is)<iframe[^>]*>.*?</iframe>"), "")
                .replace(Regex("(?is)<object[^>]*>.*?</object>"), "")
                .replace(Regex("(?is)<embed[^>]*>"), "")
                .replace(Regex("(?is)\\son[a-z]+\\s*=\\s*(\"[^\"]*\"|'[^']*'|[^\\s>]+)"), "")
                .replace(Regex("(?is)href\\s*=\\s*([\"'])\\s*javascript:[^\"']*\\1"), "href=\"#\"")

            inlineCidDataUris.forEach { (cid, dataUri) ->
                clean = clean.replace("cid:$cid", dataUri, ignoreCase = true)
            }
            val hasExternalImages = Regex("(?is)<img[^>]+src\\s*=\\s*[\"']https?://").containsMatchIn(clean)
            return clean to hasExternalImages
        }

        internal fun stripHtmlTags(html: String): String =
            html.replace(Regex("(?is)<(br|p|div|li|tr)[^>]*>"), "\n")
                .replace(Regex("(?is)<[^>]+>"), "")
                .replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace(Regex("\n{3,}"), "\n\n")
                .trim()
    }
}
