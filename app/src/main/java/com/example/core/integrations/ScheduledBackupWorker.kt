package com.example.core.integrations

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.PdaApplication
import com.example.core.security.EncryptedBackupCrypto
import com.example.core.security.KeystoreCryptoManager
import com.example.data.local.entity.BackupRecordEntity
import com.example.data.preferences.ScheduledBackupConfig
import com.example.data.repository.BackupCategory
import kotlinx.coroutines.flow.first
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Orchestrates encrypted manual & scheduled WorkManager backups to Google Drive with:
 * - Privacy Center firewall enforcement
 * - Wi-Fi constraint check
 * - Remote upload verification before logging success or pruning old backups
 * - Safe failure handling that never deletes previous valid backups
 */
class BackupSyncCoordinator(
    private val context: Context,
    private val container: com.example.PdaAppContainer
) {
    suspend fun runEncryptedCloudBackupNow(
        accountKey: String,
        passphrase: String,
        categories: Set<BackupCategory>,
        folderId: String = "root",
        retentionCount: Int = 5,
        driveBaseUrl: String = GoogleDriveWorkspaceClient.DEFAULT_DRIVE_BASE_URL
    ): Result<BackupRecordEntity> = runCatching {
        container.externalConnectorService.enforceWorkspacePermission(
            capability = WorkspaceCapability.DRIVE_UPLOAD,
            actor = accountKey,
            detail = "Encrypted cloud backup to Drive"
        )
        val account = container.googleWorkspaceAuthManager.resolveAccount(accountKey).getOrThrow()
        val cats = if (categories.isEmpty()) BackupCategory.allSet() else categories
        val prefsJson = container.preferencesRepository.exportPreferencesJson()
        val encryptedPayload = container.backupRepository.exportEncryptedBackup(
            passphrase = passphrase,
            selection = cats,
            preferencesJson = prefsJson
        ).getOrThrow()

        val env = EncryptedBackupCrypto.inspectEnvelope(encryptedPayload).getOrThrow()
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "pda_backup_${timestamp}.pdaenc"
        val payloadBytes = encryptedPayload.toByteArray(Charsets.UTF_8)

        val uploaded = container.googleDriveWorkspaceClient.uploadBytesToDrive(
            accountKey = account.accountKey,
            fileName = fileName,
            bytes = payloadBytes,
            mimeType = "application/json",
            parentFolderId = folderId.ifBlank { "root" },
            isEncryptedBackup = true,
            driveBaseUrl = driveBaseUrl
        ).getOrThrow()

        // Verify remote upload actually exists and has non-zero bytes before recording success or pruning!
        val verifiedMeta = container.googleDriveWorkspaceClient.getFileMetadata(
            accountKey = account.accountKey,
            fileId = uploaded.id,
            driveBaseUrl = driveBaseUrl
        ).getOrThrow()
        require(verifiedMeta.id == uploaded.id && verifiedMeta.sizeBytes > 0L) {
            "Uploaded backup verification failed on Google Drive; previous backups preserved."
        }

        val record = BackupRecordEntity(
            accountKey = account.accountKey,
            driveFileId = verifiedMeta.id,
            folderId = folderId.ifBlank { "root" },
            fileName = verifiedMeta.name,
            createdAtMillis = System.currentTimeMillis(),
            sizeBytes = verifiedMeta.sizeBytes,
            sha256Hex = env.payloadSha256Hex,
            isEncrypted = true,
            categoriesCsv = BackupCategory.toCsv(cats),
            schemaVersion = env.schemaVersion,
            verified = true,
            status = "COMPLETED"
        )
        val savedId = container.aiAndMemoryRepository.saveBackupRecord(record)
        val savedRecord = record.copy(id = savedId)

        // Safe retention pruning: keep the newest retentionCount verified backups
        if (retentionCount > 0) {
            val completed = container.aiAndMemoryRepository.getCompletedBackupsForAccount(account.accountKey)
            if (completed.size > retentionCount) {
                completed.drop(retentionCount).forEach { old ->
                    if (old.driveFileId.isNotBlank() && old.driveFileId != verifiedMeta.id) {
                        runCatching {
                            container.googleDriveWorkspaceClient.deleteRemoteDriveFile(
                                accountKey = account.accountKey,
                                fileId = old.driveFileId,
                                driveBaseUrl = driveBaseUrl
                            )
                        }
                    }
                    container.aiAndMemoryRepository.saveBackupRecord(old.copy(status = "PRUNED"))
                }
            }
        }
        savedRecord
    }

    suspend fun runScheduledCycle(
        driveBaseUrl: String = GoogleDriveWorkspaceClient.DEFAULT_DRIVE_BASE_URL
    ): String {
        val prefs = container.preferencesRepository.preferencesFlow.first()
        val cfg = prefs.scheduledBackup
        if (!cfg.enabled || !prefs.workspacePrivacy.allowScheduledCloudBackup) {
            return "Scheduled backup disabled"
        }
        val now = System.currentTimeMillis()
        if (!prefs.isExternalIntegrationPermitted()) {
            val status = "Paused by Privacy Center or Offline Mode"
            updateScheduledStatus(cfg, now, status, isSuccess = false)
            return status
        }
        if (cfg.wifiOnly && !isWifiConnected(context)) {
            val status = "Waiting for Wi-Fi"
            updateScheduledStatus(cfg, now, status, isSuccess = false)
            return status
        }
        val passphrase = container.keystoreCryptoManager.readSecret(KeystoreCryptoManager.backupPassphraseSlot()).orEmpty()
        if (passphrase.length < EncryptedBackupCrypto.MIN_PASSPHRASE_LENGTH) {
            val status = "Missing scheduled backup recovery passphrase"
            updateScheduledStatus(cfg, now, status, isSuccess = false)
            return status
        }
        val targetAcct = cfg.accountKey.ifBlank {
            container.aiAndMemoryRepository.getGoogleAccountsSync().firstOrNull { it.isDefault }?.accountKey
                ?: container.aiAndMemoryRepository.getGoogleAccountsSync().firstOrNull()?.accountKey.orEmpty()
        }
        if (targetAcct.isBlank()) {
            val status = "No Google account connected"
            updateScheduledStatus(cfg, now, status, isSuccess = false)
            return status
        }

        val cats = BackupCategory.fromCsv(cfg.categoriesCsv)
        val result = runEncryptedCloudBackupNow(
            accountKey = targetAcct,
            passphrase = passphrase,
            categories = cats,
            folderId = cfg.folderId.ifBlank { "root" },
            retentionCount = cfg.retentionCount,
            driveBaseUrl = driveBaseUrl
        )
        return result.fold(
            onSuccess = { rec ->
                val status = "Verified upload (${rec.fileName})"
                updateScheduledStatus(cfg, now, status, isSuccess = true)
                status
            },
            onFailure = { err ->
                val status = "Failed: ${(err.message ?: "unknown error").take(100)}"
                updateScheduledStatus(cfg, now, status, isSuccess = false)
                status
            }
        )
    }

    private suspend fun updateScheduledStatus(
        cfg: ScheduledBackupConfig,
        attemptMillis: Long,
        status: String,
        isSuccess: Boolean
    ) {
        val nextAt = if (cfg.enabled) attemptMillis + cfg.frequencyHours.coerceAtLeast(1) * 3_600_000L else 0L
        container.preferencesRepository.updateScheduledBackupConfig(
            cfg.copy(
                lastAttemptMillis = attemptMillis,
                lastSuccessMillis = if (isSuccess) attemptMillis else cfg.lastSuccessMillis,
                lastStatus = status,
                nextScheduledMillis = nextAt
            )
        )
    }

    companion object {
        const val WORK_NAME = "pda_scheduled_encrypted_backup"

        fun schedule(context: Context, config: ScheduledBackupConfig) {
            val wm = WorkManager.getInstance(context.applicationContext)
            if (!config.enabled) {
                wm.cancelUniqueWork(WORK_NAME)
                return
            }
            val netType = if (config.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(netType)
                .build()
            val hours = config.frequencyHours.coerceIn(6, 720).toLong()
            val request = PeriodicWorkRequestBuilder<ScheduledBackupWorker>(hours, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()
            wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork(WORK_NAME)
        }

        internal fun isWifiConnected(context: Context): Boolean {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
            val net = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(net) ?: return false
            return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        }
    }
}

class ScheduledBackupWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as? PdaApplication ?: return Result.failure()
        val coordinator = BackupSyncCoordinator(applicationContext, app.container)
        val status = coordinator.runScheduledCycle()
        return if (status.startsWith("Failed:") || status.startsWith("Waiting")) {
            Result.retry()
        } else {
            Result.success()
        }
    }
}
