package com.example.ui.workspace

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.PdaAppContainer
import com.example.core.integrations.BackupSyncCoordinator
import com.example.core.integrations.DriveWorkspaceFile
import com.example.core.integrations.GmailAttachmentMeta
import com.example.core.integrations.GmailMailbox
import com.example.core.integrations.GmailMessageDetail
import com.example.core.integrations.GmailMessageSummary
import com.example.core.integrations.OAuthCallbackBus
import com.example.core.integrations.WorkspaceOAuthScopeSelection
import com.example.core.security.KeystoreCryptoManager
import com.example.core.security.SecurityScope
import com.example.data.local.entity.BackupRecordEntity
import com.example.data.local.entity.CloudFileMetadataEntity
import com.example.data.local.entity.GoogleAccountEntity
import com.example.data.preferences.CloudStoragePolicy
import com.example.data.preferences.ScheduledBackupConfig
import com.example.data.preferences.UserPreferences
import com.example.data.repository.BackupCategory
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

data class DriveBreadcrumb(
    val folderId: String,
    val label: String
)

data class WorkspaceUiState(
    val preferences: UserPreferences = UserPreferences(),
    val accounts: List<GoogleAccountEntity> = emptyList(),
    val cloudFiles: List<CloudFileMetadataEntity> = emptyList(),
    val backupRecords: List<BackupRecordEntity> = emptyList(),
    val selectedAccountKey: String = "",
    val statusMessage: String? = null,
    val isBusy: Boolean = false,
    // Gmail state
    val gmailMailbox: GmailMailbox = GmailMailbox.INBOX,
    val gmailQuery: String = "",
    val gmailMessages: List<GmailMessageSummary> = emptyList(),
    val gmailNextPageToken: String? = null,
    val gmailLoading: Boolean = false,
    val selectedEmailDetail: GmailMessageDetail? = null,
    val showExternalEmailImages: Boolean = false,
    val cachedAttachments: Map<String, File> = emptyMap(),
    val attachmentProgress: Map<String, Float> = emptyMap(),
    // Drive state
    val driveBreadcrumbs: List<DriveBreadcrumb> = listOf(DriveBreadcrumb("root", "My Drive")),
    val driveQuery: String = "",
    val driveFiles: List<DriveWorkspaceFile> = emptyList(),
    val driveNextPageToken: String? = null,
    val driveLoading: Boolean = false,
    val driveTransferLabel: String? = null,
    val driveTransferProgress: Float? = null,
    val drivePreviewText: Pair<DriveWorkspaceFile, String>? = null
)

class WorkspaceViewModel(
    private val container: PdaAppContainer
) : ViewModel() {

    private val _selectedAccountKey = MutableStateFlow("")
    private val _statusMessage = MutableStateFlow<String?>(null)
    private val _isBusy = MutableStateFlow(false)

    private val _gmailMailbox = MutableStateFlow(GmailMailbox.INBOX)
    private val _gmailQuery = MutableStateFlow("")
    private val _gmailMessages = MutableStateFlow<List<GmailMessageSummary>>(emptyList())
    private val _gmailNextPageToken = MutableStateFlow<String?>(null)
    private val _gmailLoading = MutableStateFlow(false)
    private val _selectedEmailDetail = MutableStateFlow<GmailMessageDetail?>(null)
    private val _showExternalEmailImages = MutableStateFlow(false)
    private val _cachedAttachments = MutableStateFlow<Map<String, File>>(emptyMap())
    private val _attachmentProgress = MutableStateFlow<Map<String, Float>>(emptyMap())

    private val _driveBreadcrumbs = MutableStateFlow(listOf(DriveBreadcrumb("root", "My Drive")))
    private val _driveQuery = MutableStateFlow("")
    private val _driveFiles = MutableStateFlow<List<DriveWorkspaceFile>>(emptyList())
    private val _driveNextPageToken = MutableStateFlow<String?>(null)
    private val _driveLoading = MutableStateFlow(false)
    private val _driveTransferLabel = MutableStateFlow<String?>(null)
    private val _driveTransferProgress = MutableStateFlow<Float?>(null)
    private val _drivePreviewText = MutableStateFlow<Pair<DriveWorkspaceFile, String>?>(null)

    private val attachmentJobs = mutableMapOf<String, Job>()
    private var driveUploadJob: Job? = null

    private val coreDataFlow = combine(
        container.preferencesRepository.preferencesFlow,
        container.aiAndMemoryRepository.googleAccounts,
        container.aiAndMemoryRepository.cloudFiles,
        container.aiAndMemoryRepository.backupRecords,
        _selectedAccountKey
    ) { prefs, accounts, cloudFiles, backups, selectedKey ->
        CoreSnap(prefs, accounts, cloudFiles, backups, selectedKey)
    }

    private val gmailStateFlow = combine(
        _gmailMailbox,
        _gmailQuery,
        _gmailMessages,
        _gmailNextPageToken,
        _gmailLoading,
        _selectedEmailDetail,
        _showExternalEmailImages,
        _cachedAttachments,
        _attachmentProgress
    ) { arr ->
        @Suppress("UNCHECKED_CAST")
        GmailSnap(
            mailbox = arr[0] as GmailMailbox,
            query = arr[1] as String,
            messages = arr[2] as List<GmailMessageSummary>,
            nextPageToken = arr[3] as String?,
            loading = arr[4] as Boolean,
            detail = arr[5] as GmailMessageDetail?,
            showExternalImages = arr[6] as Boolean,
            cachedAttachments = arr[7] as Map<String, File>,
            attachmentProgress = arr[8] as Map<String, Float>
        )
    }

    private val driveStateFlow = combine(
        _driveBreadcrumbs,
        _driveQuery,
        _driveFiles,
        _driveNextPageToken,
        _driveLoading,
        _driveTransferLabel,
        _driveTransferProgress,
        _drivePreviewText
    ) { arr ->
        @Suppress("UNCHECKED_CAST")
        DriveSnap(
            breadcrumbs = arr[0] as List<DriveBreadcrumb>,
            query = arr[1] as String,
            files = arr[2] as List<DriveWorkspaceFile>,
            nextPageToken = arr[3] as String?,
            loading = arr[4] as Boolean,
            transferLabel = arr[5] as String?,
            transferProgress = arr[6] as Float?,
            previewText = arr[7] as Pair<DriveWorkspaceFile, String>?
        )
    }

    val uiState: StateFlow<WorkspaceUiState> = combine(
        coreDataFlow,
        gmailStateFlow,
        driveStateFlow,
        _statusMessage,
        _isBusy
    ) { core, gmail, drive, statusMsg, busy ->
        val resolvedKey = core.selectedKey.takeIf { key -> core.accounts.any { it.accountKey == key } }
            ?: core.accounts.firstOrNull { it.isDefault }?.accountKey
            ?: core.accounts.firstOrNull()?.accountKey.orEmpty()

        WorkspaceUiState(
            preferences = core.prefs,
            accounts = core.accounts,
            cloudFiles = core.cloudFiles,
            backupRecords = core.backups,
            selectedAccountKey = resolvedKey,
            statusMessage = statusMsg,
            isBusy = busy,
            gmailMailbox = gmail.mailbox,
            gmailQuery = gmail.query,
            gmailMessages = gmail.messages,
            gmailNextPageToken = gmail.nextPageToken,
            gmailLoading = gmail.loading,
            selectedEmailDetail = gmail.detail,
            showExternalEmailImages = gmail.showExternalImages,
            cachedAttachments = gmail.cachedAttachments,
            attachmentProgress = gmail.attachmentProgress,
            driveBreadcrumbs = drive.breadcrumbs,
            driveQuery = drive.query,
            driveFiles = drive.files,
            driveNextPageToken = drive.nextPageToken,
            driveLoading = drive.loading,
            driveTransferLabel = drive.transferLabel,
            driveTransferProgress = drive.transferProgress,
            drivePreviewText = drive.previewText
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = WorkspaceUiState()
    )

    init {
        viewModelScope.launch {
            OAuthCallbackBus.redirectEvents.collect { uri ->
                val state = uri.getQueryParameter("state").orEmpty()
                if (container.googleWorkspaceAuthManager.hasSessionForState(state)) {
                    completeOAuthRedirect(uri)
                }
            }
        }
    }

    private fun requireCodeBUnlocked(actionLabel: String): Boolean {
        val scm = container.securityCenterManager
        if (!scm.isScopeUnlockedInSession(SecurityScope.CODE_B)) {
            _statusMessage.value = "Locked: Unlock Owner Code B in Security Center before $actionLabel."
            return false
        }
        return true
    }

    fun selectAccount(accountKey: String) {
        _selectedAccountKey.value = accountKey
        _selectedEmailDetail.value = null
        _gmailMessages.value = emptyList()
        _gmailNextPageToken.value = null
        _driveFiles.value = emptyList()
        _driveNextPageToken.value = null
        _driveBreadcrumbs.value = listOf(DriveBreadcrumb("root", "My Drive"))
    }

    fun setDefaultAccount(accountKey: String) {
        if (!requireCodeBUnlocked("changing default Google account")) return
        viewModelScope.launch {
            container.aiAndMemoryRepository.setDefaultGoogleAccount(accountKey)
            _selectedAccountKey.value = accountKey
            _statusMessage.value = "Updated default Google Workspace account."
        }
    }

    fun startAddOrReconnectAccount(
        context: Context,
        clientId: String,
        scopeSelection: WorkspaceOAuthScopeSelection,
        loginHintEmail: String = "",
        targetAccountKey: String = ""
    ) {
        if (!requireCodeBUnlocked("connecting a Google account")) return
        val effectiveClientId = clientId.trim().ifBlank { uiState.value.preferences.workspaceOAuthClientId }
        viewModelScope.launch {
            if (effectiveClientId.isNotBlank()) {
                container.preferencesRepository.updateWorkspaceOAuthClientId(effectiveClientId)
            }
            container.googleWorkspaceAuthManager.startAuthorization(
                clientId = effectiveClientId,
                scopeSelection = scopeSelection,
                loginHintEmail = loginHintEmail,
                targetAccountKey = targetAccountKey
            ).fold(
                onSuccess = { (authUrl, session) ->
                    val launched = runCatching {
                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(authUrl)).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        context.startActivity(intent)
                    }
                    if (launched.isSuccess) {
                        _statusMessage.value = "Opened Google authorization in browser. Complete sign-in to add account."
                    } else {
                        container.googleWorkspaceAuthManager.cancelPendingSession(session.state)
                        _statusMessage.value = "No browser app found to launch Google sign-in."
                    }
                },
                onFailure = { e ->
                    _statusMessage.value = e.message ?: "Unable to start Google OAuth 2.0 sign-in."
                }
            )
        }
    }

    fun completeOAuthRedirect(uri: Uri) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = container.googleWorkspaceAuthManager.completeAuthorization(uri)
            _isBusy.value = false
            _statusMessage.value = res.message
            res.account?.let { _selectedAccountKey.value = it.accountKey }
        }
    }

    fun refreshAccountQuota(accountKey: String) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = container.googleWorkspaceAuthManager.refreshAccountQuota(accountKey)
            _isBusy.value = false
            _statusMessage.value = res.message
        }
    }

    fun disconnectAccount(accountKey: String, revokeRemotely: Boolean) {
        if (!requireCodeBUnlocked("disconnecting a Google account")) return
        viewModelScope.launch {
            _isBusy.value = true
            val res = container.googleWorkspaceAuthManager.disconnectAccount(
                accountKey = accountKey,
                revokeRemotely = revokeRemotely,
                removeRecord = true
            )
            _isBusy.value = false
            _statusMessage.value = res.message
            if (_selectedAccountKey.value == accountKey) {
                _selectedAccountKey.value = ""
            }
        }
    }

    fun updateStoragePolicy(policy: CloudStoragePolicy) {
        viewModelScope.launch {
            container.preferencesRepository.updateCloudStoragePolicy(policy)
            _statusMessage.value = "Storage policy set to ${policy.label}."
        }
    }

    // Gmail Operations
    fun loadGmailMessages(accountKey: String = uiState.value.selectedAccountKey, resetPagination: Boolean = true) {
        if (accountKey.isBlank()) {
            _statusMessage.value = "Connect a Google account first to browse Gmail."
            return
        }
        viewModelScope.launch {
            _gmailLoading.value = true
            val pageToken = if (resetPagination) "" else _gmailNextPageToken.value.orEmpty()
            container.gmailWorkspaceClient.listMessages(
                accountKey = accountKey,
                mailbox = _gmailMailbox.value,
                query = _gmailQuery.value,
                pageToken = pageToken
            ).fold(
                onSuccess = { page ->
                    _gmailMessages.value = if (resetPagination) page.messages else (_gmailMessages.value + page.messages)
                    _gmailNextPageToken.value = page.nextPageToken
                },
                onFailure = { e ->
                    _statusMessage.value = e.message ?: "Failed to load Gmail messages."
                }
            )
            _gmailLoading.value = false
        }
    }

    fun selectMailbox(mailbox: GmailMailbox, accountKey: String = uiState.value.selectedAccountKey) {
        _gmailMailbox.value = mailbox
        _selectedEmailDetail.value = null
        loadGmailMessages(accountKey, resetPagination = true)
    }

    fun updateGmailQuery(query: String) {
        _gmailQuery.value = query
    }

    fun openEmailDetail(accountKey: String, messageId: String) {
        viewModelScope.launch {
            _gmailLoading.value = true
            _showExternalEmailImages.value = uiState.value.preferences.workspacePrivacy.allowHtmlRemoteImages
            container.gmailWorkspaceClient.getMessageDetail(accountKey, messageId).fold(
                onSuccess = { detail ->
                    _selectedEmailDetail.value = detail
                },
                onFailure = { e ->
                    _statusMessage.value = e.message ?: "Failed to open email."
                }
            )
            _gmailLoading.value = false
        }
    }

    fun closeEmailDetail() {
        _selectedEmailDetail.value = null
    }

    fun toggleExternalEmailImages(show: Boolean) {
        _showExternalEmailImages.value = show
    }

    fun downloadAttachment(accountKey: String, messageId: String, attachment: GmailAttachmentMeta) {
        val key = attachmentProgressKey(messageId, attachment)
        attachmentJobs[key]?.cancel()
        attachmentJobs[key] = viewModelScope.launch {
            _attachmentProgress.value = _attachmentProgress.value + (key to 0.05f)
            container.gmailWorkspaceClient.downloadAttachmentToFile(
                accountKey = accountKey,
                messageId = messageId,
                attachment = attachment,
                onProgress = { written, total ->
                    val frac = if (total > 0L) (written.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0.5f
                    _attachmentProgress.value = _attachmentProgress.value + (key to frac)
                }
            ).fold(
                onSuccess = { file ->
                    _cachedAttachments.value = _cachedAttachments.value + (key to file)
                    _statusMessage.value = "Attachment ready: ${attachment.filename}"
                },
                onFailure = { e ->
                    _statusMessage.value = e.message ?: "Attachment download cancelled or failed."
                }
            )
            _attachmentProgress.value = _attachmentProgress.value - key
        }
    }

    fun cancelAttachmentDownload(messageId: String, attachment: GmailAttachmentMeta) {
        val key = attachmentProgressKey(messageId, attachment)
        attachmentJobs.remove(key)?.cancel()
        _attachmentProgress.value = _attachmentProgress.value - key
        _statusMessage.value = "Cancelled download for ${attachment.filename}."
    }

    fun saveAttachmentToDriveAccount(
        sourceAccountKey: String,
        targetDriveAccountKey: String,
        messageId: String,
        attachment: GmailAttachmentMeta,
        folderId: String = "root"
    ) {
        viewModelScope.launch {
            val key = attachmentProgressKey(messageId, attachment)
            _attachmentProgress.value = _attachmentProgress.value + (key to 0.1f)
            val localFile = _cachedAttachments.value[key]?.takeIf { it.exists() }
                ?: container.gmailWorkspaceClient.downloadAttachmentToFile(sourceAccountKey, messageId, attachment)
                    .getOrElse { e ->
                        _attachmentProgress.value = _attachmentProgress.value - key
                        _statusMessage.value = e.message ?: "Attachment download failed."
                        return@launch
                    }
            _cachedAttachments.value = _cachedAttachments.value + (key to localFile)
            container.googleDriveWorkspaceClient.uploadLocalFileToDrive(
                accountKey = targetDriveAccountKey,
                localFile = localFile,
                mimeType = attachment.mimeType,
                targetName = attachment.filename,
                parentFolderId = folderId,
                onProgress = { sent, total ->
                    val frac = if (total > 0L) (sent.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0.7f
                    _attachmentProgress.value = _attachmentProgress.value + (key to frac)
                }
            ).fold(
                onSuccess = { uploaded ->
                    _statusMessage.value = "Saved '${uploaded.name}' to Google Drive."
                },
                onFailure = { e ->
                    _statusMessage.value = e.message ?: "Failed to save attachment to Drive."
                }
            )
            _attachmentProgress.value = _attachmentProgress.value - key
        }
    }

    fun exportFileToSafUri(context: Context, sourceFile: File, targetUri: Uri) {
        viewModelScope.launch {
            runCatching {
                context.contentResolver.openOutputStream(targetUri)?.use { out ->
                    sourceFile.inputStream().use { input -> input.copyTo(out) }
                } ?: error("Cannot open output destination.")
            }.fold(
                onSuccess = { _statusMessage.value = "Saved ${sourceFile.name} to device storage." },
                onFailure = { e -> _statusMessage.value = e.localizedMessage ?: "Export failed." }
            )
        }
    }

    fun openFileWithExternalApp(context: Context, file: File, mimeType: String) {
        runCatching {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mimeType.ifBlank { "*/*" })
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(Intent.createChooser(intent, "Open ${file.name}"))
        }.onFailure { e ->
            _statusMessage.value = "No installed app can open '${file.name}': ${e.localizedMessage}"
        }
    }

    // Drive Operations
    fun loadDriveFiles(accountKey: String = uiState.value.selectedAccountKey, resetPagination: Boolean = true) {
        if (accountKey.isBlank()) {
            _statusMessage.value = "Connect a Google account first to browse Google Drive."
            return
        }
        val currentFolder = _driveBreadcrumbs.value.lastOrNull()?.folderId ?: "root"
        viewModelScope.launch {
            _driveLoading.value = true
            val pageToken = if (resetPagination) "" else _driveNextPageToken.value.orEmpty()
            container.googleDriveWorkspaceClient.listFiles(
                accountKey = accountKey,
                parentFolderId = currentFolder,
                query = _driveQuery.value,
                pageToken = pageToken
            ).fold(
                onSuccess = { page ->
                    _driveFiles.value = if (resetPagination) page.files else (_driveFiles.value + page.files)
                    _driveNextPageToken.value = page.nextPageToken
                },
                onFailure = { e ->
                    _statusMessage.value = e.message ?: "Failed to load Google Drive files."
                }
            )
            _driveLoading.value = false
        }
    }

    fun openDriveFolder(folder: DriveWorkspaceFile, accountKey: String = uiState.value.selectedAccountKey) {
        _driveQuery.value = ""
        _driveBreadcrumbs.value = _driveBreadcrumbs.value + DriveBreadcrumb(folder.id, folder.name)
        loadDriveFiles(accountKey, resetPagination = true)
    }

    fun navigateDriveBreadcrumb(index: Int, accountKey: String = uiState.value.selectedAccountKey) {
        val current = _driveBreadcrumbs.value
        if (index in current.indices) {
            _driveBreadcrumbs.value = current.subList(0, index + 1)
            loadDriveFiles(accountKey, resetPagination = true)
        }
    }

    fun updateDriveQuery(q: String) {
        _driveQuery.value = q
    }

    fun createDriveFolder(accountKey: String, folderName: String) {
        val parent = _driveBreadcrumbs.value.lastOrNull()?.folderId ?: "root"
        viewModelScope.launch {
            _isBusy.value = true
            container.googleDriveWorkspaceClient.createFolder(accountKey, folderName, parent).fold(
                onSuccess = {
                    _statusMessage.value = "Created folder '${it.name}'."
                    loadDriveFiles(accountKey, resetPagination = true)
                },
                onFailure = { e ->
                    _statusMessage.value = e.message ?: "Failed to create folder."
                }
            )
            _isBusy.value = false
        }
    }

    fun uploadUriToDrive(accountKey: String, uri: Uri) {
        val parent = _driveBreadcrumbs.value.lastOrNull()?.folderId ?: "root"
        driveUploadJob?.cancel()
        driveUploadJob = viewModelScope.launch {
            _driveTransferLabel.value = "Uploading selected file to Google Drive..."
            _driveTransferProgress.value = 0.05f
            container.googleDriveWorkspaceClient.uploadContentUriToDrive(
                accountKey = accountKey,
                uri = uri,
                parentFolderId = parent,
                onProgress = { sent, total ->
                    _driveTransferProgress.value =
                        if (total > 0L) (sent.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0.5f
                }
            ).fold(
                onSuccess = { uploaded ->
                    _statusMessage.value = "Uploaded '${uploaded.name}' to Drive."
                    loadDriveFiles(accountKey, resetPagination = true)
                },
                onFailure = { e ->
                    _statusMessage.value = e.message ?: "Drive upload cancelled or failed."
                }
            )
            _driveTransferLabel.value = null
            _driveTransferProgress.value = null
        }
    }

    fun cancelDriveTransfer() {
        driveUploadJob?.cancel()
        _driveTransferLabel.value = null
        _driveTransferProgress.value = null
        _statusMessage.value = "Upload cancelled."
    }

    fun previewOrDownloadDriveFile(context: Context, accountKey: String, file: DriveWorkspaceFile, openExternally: Boolean) {
        viewModelScope.launch {
            _driveTransferLabel.value = "Fetching ${file.name}..."
            _driveTransferProgress.value = 0.1f
            if (!openExternally && (file.isGoogleDocFamily || file.mimeType.startsWith("text/") || file.mimeType == "application/json")) {
                container.googleDriveWorkspaceClient.downloadFileAsText(accountKey, file).fold(
                    onSuccess = { text -> _drivePreviewText.value = file to text },
                    onFailure = { e -> _statusMessage.value = e.message ?: "Failed to preview file." }
                )
            } else {
                container.googleDriveWorkspaceClient.downloadFileToLocalCache(
                    accountKey = accountKey,
                    file = file,
                    onProgress = { read, total ->
                        _driveTransferProgress.value =
                            if (total > 0L) (read.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0.5f
                    }
                ).fold(
                    onSuccess = { cached ->
                        _statusMessage.value = "Cached ${file.name} locally."
                        if (openExternally) {
                            openFileWithExternalApp(context, cached, file.mimeType)
                        }
                    },
                    onFailure = { e -> _statusMessage.value = e.message ?: "Download failed." }
                )
            }
            _driveTransferLabel.value = null
            _driveTransferProgress.value = null
        }
    }

    fun dismissDrivePreview() {
        _drivePreviewText.value = null
    }

    fun releaseVerifiedLocalCache(accountKey: String, driveFileId: String) {
        viewModelScope.launch {
            container.googleDriveWorkspaceClient.releaseVerifiedLocalCacheCopy(accountKey, driveFileId).fold(
                onSuccess = { _statusMessage.value = "Local cached copy released; remote Drive copy verified intact." },
                onFailure = { e -> _statusMessage.value = e.message ?: "Unable to release local copy." }
            )
        }
    }

    // Encrypted Backups & Scheduled Sync
    fun runEncryptedBackupNow(
        accountKey: String,
        passphrase: String,
        categories: Set<BackupCategory>,
        folderId: String = "root",
        retentionCount: Int = 5
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            container.backupSyncCoordinator.runEncryptedCloudBackupNow(
                accountKey = accountKey,
                passphrase = passphrase,
                categories = categories,
                folderId = folderId,
                retentionCount = retentionCount
            ).fold(
                onSuccess = { rec ->
                    _statusMessage.value = "Verified encrypted backup '${rec.fileName}' uploaded to Drive."
                },
                onFailure = { e ->
                    _statusMessage.value = e.message ?: "Encrypted backup failed."
                }
            )
            _isBusy.value = false
        }
    }

    fun restoreEncryptedBackupFromDrive(accountKey: String, driveFileId: String, passphrase: String) {
        viewModelScope.launch {
            _isBusy.value = true
            val meta = container.googleDriveWorkspaceClient.getFileMetadata(accountKey, driveFileId).getOrElse { e ->
                _isBusy.value = false
                _statusMessage.value = e.message ?: "Unable to access backup file metadata."
                return@launch
            }
            val raw = container.googleDriveWorkspaceClient.downloadFileAsText(accountKey, meta).getOrElse { e ->
                _isBusy.value = false
                _statusMessage.value = e.message ?: "Failed to download backup from Drive."
                return@launch
            }
            container.backupRepository.restoreEncryptedBackup(raw, passphrase).fold(
                onSuccess = { (count, env) ->
                    _statusMessage.value = "Restored $count item(s) from verified backup (schema v${env.schemaVersion})."
                },
                onFailure = { e ->
                    _statusMessage.value = e.message ?: "Backup decryption/restore failed."
                }
            )
            _isBusy.value = false
        }
    }

    fun configureScheduledBackup(
        context: Context,
        config: ScheduledBackupConfig,
        optionalPassphraseToCache: String = ""
    ) {
        if (!requireCodeBUnlocked("configuring scheduled cloud backup")) return
        viewModelScope.launch {
            if (optionalPassphraseToCache.isNotBlank()) {
                container.keystoreCryptoManager.saveSecret(
                    KeystoreCryptoManager.backupPassphraseSlot(),
                    optionalPassphraseToCache
                )
            }
            val now = System.currentTimeMillis()
            val updated = config.copy(
                lastStatus = if (config.enabled) "Scheduled every ${config.frequencyHours}h" else "Disabled",
                nextScheduledMillis = if (config.enabled) now + config.frequencyHours * 3_600_000L else 0L
            )
            container.preferencesRepository.updateScheduledBackupConfig(updated)
            BackupSyncCoordinator.schedule(context, updated)
            _statusMessage.value = updated.lastStatus
        }
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    fun attachmentProgressKey(messageId: String, attachment: GmailAttachmentMeta): String =
        "${messageId}_${attachment.partId}_${attachment.filename}"

    private data class CoreSnap(
        val prefs: UserPreferences,
        val accounts: List<GoogleAccountEntity>,
        val cloudFiles: List<CloudFileMetadataEntity>,
        val backups: List<BackupRecordEntity>,
        val selectedKey: String
    )

    private data class GmailSnap(
        val mailbox: GmailMailbox,
        val query: String,
        val messages: List<GmailMessageSummary>,
        val nextPageToken: String?,
        val loading: Boolean,
        val detail: GmailMessageDetail?,
        val showExternalImages: Boolean,
        val cachedAttachments: Map<String, File>,
        val attachmentProgress: Map<String, Float>
    )

    private data class DriveSnap(
        val breadcrumbs: List<DriveBreadcrumb>,
        val query: String,
        val files: List<DriveWorkspaceFile>,
        val nextPageToken: String?,
        val loading: Boolean,
        val transferLabel: String?,
        val transferProgress: Float?,
        val previewText: Pair<DriveWorkspaceFile, String>?
    )

    class Factory(private val container: PdaAppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            WorkspaceViewModel(container) as T
    }
}
