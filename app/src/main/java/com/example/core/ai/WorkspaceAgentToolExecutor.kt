package com.example.core.ai

import com.example.core.integrations.BackupSyncCoordinator
import com.example.core.integrations.ExternalConnectorService
import com.example.core.integrations.GmailMailbox
import com.example.core.integrations.GmailWorkspaceClient
import com.example.core.integrations.GoogleDriveWorkspaceClient
import com.example.core.integrations.GoogleWorkspaceAuthManager
import com.example.core.integrations.WorkspaceCapability
import com.example.data.local.entity.AiProviderKind
import com.example.data.local.entity.GoogleAccountEntity
import com.example.data.preferences.PrivacyMode
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.AiAndMemoryRepository
import com.example.data.repository.BackupCategory
import com.example.data.repository.BackupRepository
import kotlinx.coroutines.flow.first
import java.io.File
import java.util.Locale

/**
 * Controlled Google Workspace AI tool executor with:
 * - Granular Privacy Center firewall enforcement (Gmail & Drive AI toggles)
 * - Local-only AI safeguard (never transmits Gmail/Drive content in LOCAL_PRIVATE or LOCAL_LLM mode)
 * - Mandatory multi-account disambiguation when >1 Google accounts exist and account param is omitted
 * - Audit logging of every allowed or blocked operation
 */
class WorkspaceAgentToolExecutor(
    private val authManager: GoogleWorkspaceAuthManager,
    private val gmailClient: GmailWorkspaceClient,
    private val driveClient: GoogleDriveWorkspaceClient,
    private val backupSyncCoordinator: BackupSyncCoordinator,
    private val backupRepository: BackupRepository,
    private val connectorService: ExternalConnectorService,
    private val aiMemoryRepo: AiAndMemoryRepository,
    private val preferencesRepo: UserPreferencesRepository
) {
    suspend fun checkWorkspaceToolPrivacy(toolName: String): String? {
        val prefs = preferencesRepo.preferencesFlow.first()
        if (prefs.offlineModeEnabled) {
            return logBlocked(toolName, "Offline Mode is active; Google Workspace AI tools are paused.")
        }
        if (prefs.masterExternalLockdown || prefs.privacyMode == PrivacyMode.LOCAL_PRIVATE) {
            return logBlocked(toolName, "Local Private / Master Lockdown blocks external Workspace AI access.")
        }
        val activeDefaultProvider = aiMemoryRepo.getAiProvidersSync().firstOrNull { it.isDefault && it.enabled }
        if (activeDefaultProvider?.providerType == AiProviderKind.LOCAL_LLM.name) {
            return logBlocked(
                toolName,
                "Local-only AI model (${activeDefaultProvider.name}) is active. Google Workspace data will not be transmitted."
            )
        }
        val capability = when (toolName) {
            "ws_list_accounts" -> null
            "ws_search_gmail", "ws_read_email", "ws_list_email_attachments" -> WorkspaceCapability.AI_GMAIL_ACCESS
            "ws_download_attachment" -> WorkspaceCapability.GMAIL_ATTACHMENTS
            "ws_save_attachment_to_drive" -> WorkspaceCapability.DRIVE_UPLOAD
            "ws_search_drive", "ws_list_drive_folders", "ws_drive_file_meta", "ws_read_drive_doc", "ws_list_backups" ->
                WorkspaceCapability.AI_DRIVE_ACCESS
            "ws_upload_file_to_drive", "ws_create_backup" -> WorkspaceCapability.DRIVE_UPLOAD
            "ws_restore_backup" -> WorkspaceCapability.DRIVE_DOWNLOAD
            else -> WorkspaceCapability.AI_DRIVE_ACCESS
        }
        if (capability != null) {
            try {
                connectorService.enforceWorkspacePermission(
                    capability = capability,
                    actor = "Agent tool: $toolName",
                    detail = "Workspace AI invocation"
                )
            } catch (e: PrivacyBlockedException) {
                return e.message ?: "Blocked by Privacy Center."
            }
        }
        if (toolName == "ws_save_attachment_to_drive") {
            if (!prefs.workspacePrivacy.allowAiGmailAccess || !prefs.workspacePrivacy.allowGmailAttachments) {
                return logBlocked(toolName, "AI Gmail Attachment access is disabled in Privacy Center.")
            }
        }
        return null
    }

    private suspend fun logBlocked(toolName: String, reason: String): String {
        aiMemoryRepo.logPrivacyAccess(
            category = "GOOGLE_WORKSPACE_FIREWALL",
            actor = "Agent tool: $toolName",
            detail = reason,
            allowed = false
        )
        return reason
    }

    suspend fun execute(toolName: String, params: Map<String, String>): ToolExecutionResult = when (toolName) {
        "ws_list_accounts" -> execListAccounts()
        "ws_search_gmail" -> execSearchGmail(params)
        "ws_read_email" -> execReadEmail(params)
        "ws_list_email_attachments" -> execListEmailAttachments(params)
        "ws_download_attachment" -> execDownloadAttachment(params)
        "ws_save_attachment_to_drive" -> execSaveAttachmentToDrive(params)
        "ws_search_drive" -> execSearchDrive(params)
        "ws_list_drive_folders" -> execListDriveFolders(params)
        "ws_drive_file_meta" -> execDriveFileMeta(params)
        "ws_read_drive_doc" -> execReadDriveDoc(params)
        "ws_upload_file_to_drive" -> execUploadLocalFileToDrive(params)
        "ws_create_backup" -> execCreateBackup(params)
        "ws_list_backups" -> execListBackups(params)
        "ws_restore_backup" -> execRestoreBackup(params)
        else -> ToolExecutionResult(false, "Unknown Workspace tool '$toolName'.", verified = false)
    }

    private suspend fun resolveTargetAccount(params: Map<String, String>): Result<GoogleAccountEntity> {
        val raw = params["account"].orEmpty().ifBlank { params["email"].orEmpty() }.ifBlank { params["accountKey"].orEmpty() }
        return authManager.resolveAccount(raw)
    }

    private suspend fun execListAccounts(): ToolExecutionResult {
        val accounts = aiMemoryRepo.getGoogleAccountsSync()
        if (accounts.isEmpty()) {
            return ToolExecutionResult(true, "No Google Workspace accounts connected yet. Open Google Workspace Hub to sign in.")
        }
        val lines = accounts.joinToString("\n") { a ->
            val defTag = if (a.isDefault) " [Default]" else ""
            val quota = if (a.storageQuotaTotalBytes > 0L) {
                " • Drive ${formatBytes(a.storageQuotaUsedBytes)}/${formatBytes(a.storageQuotaTotalBytes)}"
            } else ""
            "• ${a.email}$defTag (${a.status}) [key=${a.accountKey}]$quota"
        }
        return ToolExecutionResult(true, "Connected Google Workspace Accounts (${accounts.size}):\n$lines")
    }

    private suspend fun execSearchGmail(params: Map<String, String>): ToolExecutionResult {
        val acct = resolveTargetAccount(params).getOrElse { return ToolExecutionResult(false, it.message ?: "Specify account.", verified = false) }
        val query = params["query"].orEmpty().trim()
        val mailbox = runCatching {
            GmailMailbox.valueOf(params["mailbox"].orEmpty().uppercase())
        }.getOrDefault(if (query.isBlank()) GmailMailbox.INBOX else GmailMailbox.ALL)
        val limit = (params["limit"]?.toIntOrNull() ?: 8).coerceIn(1, 20)
        val page = gmailClient.listMessages(acct.accountKey, mailbox, query, pageSize = limit).getOrElse {
            return ToolExecutionResult(false, it.message ?: "Gmail search failed.", verified = false)
        }
        if (page.messages.isEmpty()) {
            return ToolExecutionResult(true, "No emails found in ${acct.email} (${mailbox.displayName}) for '$query'.")
        }
        val lines = page.messages.joinToString("\n") { m ->
            val att = if (m.hasAttachments) " [Attachments]" else ""
            "• [${m.id}] ${m.subject} — ${m.from}$att (${m.date.take(22)})"
        }
        return ToolExecutionResult(true, "Gmail (${acct.email}, ${page.messages.size} results):\n$lines")
    }

    private suspend fun execReadEmail(params: Map<String, String>): ToolExecutionResult {
        val acct = resolveTargetAccount(params).getOrElse { return ToolExecutionResult(false, it.message ?: "Specify account.", verified = false) }
        val messageId = params["messageId"].orEmpty().trim()
        if (messageId.isBlank()) return ToolExecutionResult(false, "Parameter 'messageId' is required.", verified = false)
        val detail = gmailClient.getMessageDetail(acct.accountKey, messageId).getOrElse {
            return ToolExecutionResult(false, it.message ?: "Unable to read message $messageId.", verified = false)
        }
        val attLine = if (detail.attachments.isEmpty()) "None" else detail.attachments.joinToString { "${it.filename} (${it.mimeType}, ${formatBytes(it.sizeBytes)})" }
        val bodyText = detail.plainTextBody.take(3000)
        return ToolExecutionResult(
            true,
            "Account: ${acct.email}\nFrom: ${detail.from}\nTo: ${detail.to}\nDate: ${detail.date}\nSubject: ${detail.subject}\nAttachments: $attLine\n\n$bodyText"
        )
    }

    private suspend fun execListEmailAttachments(params: Map<String, String>): ToolExecutionResult {
        val acct = resolveTargetAccount(params).getOrElse { return ToolExecutionResult(false, it.message ?: "Specify account.", verified = false) }
        val messageId = params["messageId"].orEmpty().trim()
        if (messageId.isBlank()) return ToolExecutionResult(false, "Parameter 'messageId' is required.", verified = false)
        val detail = gmailClient.getMessageDetail(acct.accountKey, messageId).getOrElse {
            return ToolExecutionResult(false, it.message ?: "Unable to inspect attachments.", verified = false)
        }
        if (detail.attachments.isEmpty()) {
            return ToolExecutionResult(true, "Email '${detail.subject}' has no attachments.")
        }
        val lines = detail.attachments.joinToString("\n") { a ->
            "• ${a.filename} [mime=${a.mimeType}, size=${formatBytes(a.sizeBytes)}, attachmentId=${a.attachmentId}]"
        }
        return ToolExecutionResult(true, "Attachments for '${detail.subject}':\n$lines")
    }

    private suspend fun execDownloadAttachment(params: Map<String, String>): ToolExecutionResult {
        val acct = resolveTargetAccount(params).getOrElse { return ToolExecutionResult(false, it.message ?: "Specify account.", verified = false) }
        val messageId = params["messageId"].orEmpty().trim()
        val filenameQuery = params["filename"].orEmpty().trim()
        if (messageId.isBlank()) return ToolExecutionResult(false, "Parameter 'messageId' is required.", verified = false)
        val detail = gmailClient.getMessageDetail(acct.accountKey, messageId).getOrElse {
            return ToolExecutionResult(false, it.message ?: "Failed to load email metadata.", verified = false)
        }
        val target = if (filenameQuery.isBlank()) detail.attachments.firstOrNull()
        else detail.attachments.firstOrNull { it.filename.contains(filenameQuery, ignoreCase = true) || it.attachmentId == filenameQuery }
        if (target == null) {
            return ToolExecutionResult(false, "No matching attachment found in message $messageId.", verified = false)
        }
        val file = gmailClient.downloadAttachmentToFile(acct.accountKey, messageId, target).getOrElse {
            return ToolExecutionResult(false, it.message ?: "Attachment download failed.", verified = false)
        }
        return ToolExecutionResult(true, "Downloaded attachment '${target.filename}' (${formatBytes(file.length())}) to ${file.name}.")
    }

    private suspend fun execSaveAttachmentToDrive(params: Map<String, String>): ToolExecutionResult {
        val gmailAcct = resolveTargetAccount(params).getOrElse { return ToolExecutionResult(false, it.message ?: "Specify account.", verified = false) }
        val driveAccountParam = params["driveAccount"].orEmpty().ifBlank { gmailAcct.accountKey }
        val driveAcct = authManager.resolveAccount(driveAccountParam).getOrElse {
            return ToolExecutionResult(false, it.message ?: "Specify target Drive account.", verified = false)
        }
        val messageId = params["messageId"].orEmpty().trim()
        val filenameQuery = params["filename"].orEmpty().trim()
        val folderId = params["folderId"].orEmpty().ifBlank { "root" }
        if (messageId.isBlank()) return ToolExecutionResult(false, "Parameter 'messageId' is required.", verified = false)
        val detail = gmailClient.getMessageDetail(gmailAcct.accountKey, messageId).getOrElse {
            return ToolExecutionResult(false, it.message ?: "Failed to fetch message.", verified = false)
        }
        val target = if (filenameQuery.isBlank()) detail.attachments.firstOrNull()
        else detail.attachments.firstOrNull { it.filename.contains(filenameQuery, ignoreCase = true) || it.attachmentId == filenameQuery }
        if (target == null) {
            return ToolExecutionResult(false, "No matching attachment found on message $messageId.", verified = false)
        }
        val localFile = gmailClient.downloadAttachmentToFile(gmailAcct.accountKey, messageId, target).getOrElse {
            return ToolExecutionResult(false, it.message ?: "Failed to download attachment.", verified = false)
        }
        val uploaded = driveClient.uploadLocalFileToDrive(
            accountKey = driveAcct.accountKey,
            localFile = localFile,
            mimeType = target.mimeType,
            targetName = target.filename,
            parentFolderId = folderId
        ).getOrElse {
            return ToolExecutionResult(false, it.message ?: "Failed to upload attachment to Drive.", verified = false)
        }
        return ToolExecutionResult(
            true,
            "Saved '${uploaded.name}' to Google Drive (${driveAcct.email}, driveFileId=${uploaded.id})."
        )
    }

    private suspend fun execSearchDrive(params: Map<String, String>): ToolExecutionResult {
        val acct = resolveTargetAccount(params).getOrElse { return ToolExecutionResult(false, it.message ?: "Specify account.", verified = false) }
        val query = params["query"].orEmpty().trim()
        val folderId = params["folderId"].orEmpty().ifBlank { "root" }
        val page = driveClient.listFiles(
            accountKey = acct.accountKey,
            parentFolderId = folderId,
            query = query,
            pageSize = 20
        ).getOrElse { return ToolExecutionResult(false, it.message ?: "Drive search failed.", verified = false) }
        if (page.files.isEmpty()) {
            return ToolExecutionResult(true, "No Drive files matched in ${acct.email}.")
        }
        val lines = page.files.joinToString("\n") { f ->
            val tag = if (f.isFolder) "[Folder]" else formatBytes(f.sizeBytes)
            "• [${f.id}] ${f.name} ($tag, ${f.mimeType})"
        }
        return ToolExecutionResult(true, "Google Drive (${acct.email}, ${page.files.size} items):\n$lines")
    }

    private suspend fun execListDriveFolders(params: Map<String, String>): ToolExecutionResult {
        val acct = resolveTargetAccount(params).getOrElse { return ToolExecutionResult(false, it.message ?: "Specify account.", verified = false) }
        val parent = params["folderId"].orEmpty().ifBlank { "root" }
        val page = driveClient.listFiles(
            accountKey = acct.accountKey,
            parentFolderId = parent,
            foldersOnly = true,
            pageSize = 30
        ).getOrElse { return ToolExecutionResult(false, it.message ?: "Failed to list folders.", verified = false) }
        if (page.files.isEmpty()) {
            return ToolExecutionResult(true, "No subfolders found in ${acct.email} (parent=$parent).")
        }
        val lines = page.files.joinToString("\n") { "• [${it.id}] ${it.name}" }
        return ToolExecutionResult(true, "Drive Folders (${acct.email}):\n$lines")
    }

    private suspend fun execDriveFileMeta(params: Map<String, String>): ToolExecutionResult {
        val acct = resolveTargetAccount(params).getOrElse { return ToolExecutionResult(false, it.message ?: "Specify account.", verified = false) }
        val fileId = params["fileId"].orEmpty().trim()
        if (fileId.isBlank()) return ToolExecutionResult(false, "Parameter 'fileId' is required.", verified = false)
        val meta = driveClient.getFileMetadata(acct.accountKey, fileId).getOrElse {
            return ToolExecutionResult(false, it.message ?: "Metadata fetch failed.", verified = false)
        }
        return ToolExecutionResult(
            true,
            "Drive File (${acct.email}): ${meta.name}\nID: ${meta.id}\nType: ${meta.mimeType}\nSize: ${formatBytes(meta.sizeBytes)}\nModified: ${meta.modifiedTime}"
        )
    }

    private suspend fun execReadDriveDoc(params: Map<String, String>): ToolExecutionResult {
        val acct = resolveTargetAccount(params).getOrElse { return ToolExecutionResult(false, it.message ?: "Specify account.", verified = false) }
        val fileId = params["fileId"].orEmpty().trim()
        if (fileId.isBlank()) return ToolExecutionResult(false, "Parameter 'fileId' is required.", verified = false)
        val meta = driveClient.getFileMetadata(acct.accountKey, fileId).getOrElse {
            return ToolExecutionResult(false, it.message ?: "Unable to fetch metadata for $fileId.", verified = false)
        }
        val text = driveClient.downloadFileAsText(acct.accountKey, meta).getOrElse {
            return ToolExecutionResult(false, it.message ?: "Unable to read Drive document.", verified = false)
        }
        return ToolExecutionResult(true, "Drive Document '${meta.name}' (${acct.email}):\n${text.take(3500)}")
    }

    private suspend fun execUploadLocalFileToDrive(params: Map<String, String>): ToolExecutionResult {
        val acct = resolveTargetAccount(params).getOrElse { return ToolExecutionResult(false, it.message ?: "Specify account.", verified = false) }
        val path = params["localPath"].orEmpty().trim()
        if (path.isBlank()) return ToolExecutionResult(false, "Parameter 'localPath' is required.", verified = false)
        val file = File(path)
        if (!file.exists() || !file.isFile) {
            return ToolExecutionResult(false, "Local file does not exist at '$path'.", verified = false)
        }
        val folderId = params["folderId"].orEmpty().ifBlank { "root" }
        val mime = params["mimeType"].orEmpty().ifBlank { "application/octet-stream" }
        val uploaded = driveClient.uploadLocalFileToDrive(acct.accountKey, file, mime, file.name, folderId).getOrElse {
            return ToolExecutionResult(false, it.message ?: "Drive upload failed.", verified = false)
        }
        return ToolExecutionResult(true, "Uploaded '${uploaded.name}' to ${acct.email} Drive (id=${uploaded.id}).")
    }

    private suspend fun execCreateBackup(params: Map<String, String>): ToolExecutionResult {
        val acct = resolveTargetAccount(params).getOrElse { return ToolExecutionResult(false, it.message ?: "Specify account.", verified = false) }
        val passphrase = params["passphrase"].orEmpty()
        if (passphrase.isBlank()) {
            return ToolExecutionResult(
                false,
                "Recovery passphrase required. Open Google Workspace Hub -> Encrypted Backup to enter your passphrase securely without exposing it in chat logs.",
                verified = false
            )
        }
        val cats = BackupCategory.fromCsv(params["categories"].orEmpty())
        val folderId = params["folderId"].orEmpty().ifBlank { "root" }
        val rec = backupSyncCoordinator.runEncryptedCloudBackupNow(
            accountKey = acct.accountKey,
            passphrase = passphrase,
            categories = cats,
            folderId = folderId
        ).getOrElse {
            return ToolExecutionResult(false, it.message ?: "Encrypted backup failed.", verified = false)
        }
        return ToolExecutionResult(
            true,
            "Verified encrypted backup uploaded to ${acct.email}: ${rec.fileName} (${formatBytes(rec.sizeBytes)}, SHA-256 ${rec.sha256Hex.take(12)}...)."
        )
    }

    private suspend fun execListBackups(params: Map<String, String>): ToolExecutionResult {
        val filterAcct = params["account"].orEmpty().trim()
        val records = if (filterAcct.isBlank()) {
            aiMemoryRepo.getBackupRecordsSync()
        } else {
            val acct = authManager.resolveAccount(filterAcct).getOrElse {
                return ToolExecutionResult(false, it.message ?: "Account not found.", verified = false)
            }
            aiMemoryRepo.getCompletedBackupsForAccount(acct.accountKey)
        }
        if (records.isEmpty()) {
            return ToolExecutionResult(true, "No encrypted Drive backups recorded yet.")
        }
        val lines = records.take(15).joinToString("\n") { r ->
            "• ${r.fileName} [${r.status}, verified=${r.verified}, ${formatBytes(r.sizeBytes)}] acct=${r.accountKey} driveId=${r.driveFileId}"
        }
        return ToolExecutionResult(true, "Encrypted Backup History (${records.size}):\n$lines")
    }

    private suspend fun execRestoreBackup(params: Map<String, String>): ToolExecutionResult {
        val acct = resolveTargetAccount(params).getOrElse { return ToolExecutionResult(false, it.message ?: "Specify account.", verified = false) }
        val driveFileId = params["driveFileId"].orEmpty().trim()
        val passphrase = params["passphrase"].orEmpty()
        if (driveFileId.isBlank()) {
            return ToolExecutionResult(false, "Parameter 'driveFileId' is required.", verified = false)
        }
        if (passphrase.isBlank()) {
            return ToolExecutionResult(
                false,
                "Recovery passphrase required. Use the Restore dialog in Google Workspace Hub or Drive Viewer.",
                verified = false
            )
        }
        val meta = driveClient.getFileMetadata(acct.accountKey, driveFileId).getOrElse {
            return ToolExecutionResult(false, it.message ?: "Unable to locate backup file on Drive.", verified = false)
        }
        val rawEnvelope = driveClient.downloadFileAsText(acct.accountKey, meta).getOrElse {
            return ToolExecutionResult(false, it.message ?: "Failed to download backup file.", verified = false)
        }
        val (restoredCount, env) = backupRepository.restoreEncryptedBackup(rawEnvelope, passphrase).getOrElse {
            return ToolExecutionResult(false, it.message ?: "Backup decryption/restore failed.", verified = false)
        }
        return ToolExecutionResult(
            true,
            "Restored $restoredCount record(s) from verified encrypted backup '${meta.name}' (schema v${env.schemaVersion})."
        )
    }

    private fun formatBytes(bytes: Long): String = when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
        bytes < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        else -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    }
}
