package com.example.core.integrations

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.core.security.KeystoreCryptoManager
import com.example.data.local.entity.CloudFileMetadataEntity
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.AiAndMemoryRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

@Serializable
data class DriveWorkspaceFile(
    val id: String,
    val name: String,
    val mimeType: String,
    val modifiedTime: String = "",
    val sizeBytes: Long = 0L,
    val parents: List<String> = emptyList(),
    val webViewLink: String = ""
) {
    val isFolder: Boolean get() = mimeType == FOLDER_MIME_TYPE
    val isGoogleDocFamily: Boolean get() = mimeType.startsWith("application/vnd.google-apps.") && !isFolder

    companion object {
        const val FOLDER_MIME_TYPE = "application/vnd.google-apps.folder"
    }
}

data class DriveListPage(
    val files: List<DriveWorkspaceFile>,
    val nextPageToken: String? = null
)

/**
 * Multi-account Google Drive v3 Workspace client supporting:
 * - Folder navigation & paginated search (`nextPageToken`)
 * - Folder creation
 * - Google Docs/Sheets/Slides export & streaming binary download
 * - Multipart & chunked Resumable Upload (`uploadType=resumable`) with progress & cancellation
 * - Cloud-First storage tracking with verified-upload local copy release (never automatic)
 */
class GoogleDriveWorkspaceClient(
    private val context: Context,
    private val authManager: GoogleWorkspaceAuthManager,
    private val connectorService: ExternalConnectorService,
    private val aiMemoryRepo: AiAndMemoryRepository,
    private val preferencesRepo: UserPreferencesRepository
) {
    private val json = Json { ignoreUnknownKeys = true }
    /**
     * Reference-counted per-file locks. Waiters count as users before suspending, so an
     * entry is removed only after its owner and every queued caller have left.
     */
    private class CacheLockEntry {
        val mutex = Mutex()
        var users: Int = 0
    }

    private val cachePromotionLocks = mutableMapOf<String, CacheLockEntry>()

    private suspend fun <T> withCachePromotionLock(
        key: String,
        action: suspend () -> T
    ): T {
        val entry = synchronized(cachePromotionLocks) {
            cachePromotionLocks.getOrPut(key) { CacheLockEntry() }.also { it.users += 1 }
        }
        try {
            entry.mutex.lock()
            try {
                return action()
            } finally {
                entry.mutex.unlock()
            }
        } finally {
            synchronized(cachePromotionLocks) {
                entry.users -= 1
                if (entry.users == 0 && cachePromotionLocks[key] === entry) {
                    cachePromotionLocks.remove(key)
                }
            }
        }
    }

    /** Keep account cache namespaces distinct even when their readable prefixes truncate equally. */
    private fun safeCacheAccountKey(accountKey: String): String {
        require(accountKey.isNotBlank()) { "Drive account key cannot be blank." }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(accountKey.toByteArray(Charsets.UTF_8))
            .take(16)
            .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
        // Never persist a readable account identifier in the cache filename.
        return "acct_${digest}"
    }

    /** Convert untrusted remote IDs into a stable, path-safe cache filename segment. */
    private fun safeCacheFileId(fileId: String): String {
        require(fileId.isNotBlank()) { "Drive file ID cannot be blank." }
        val readable = fileId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
            .trim('_')
            .take(40)
            .ifBlank { "drive" }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(fileId.toByteArray(Charsets.UTF_8))
            .take(16)
            .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
        return "${readable}_${digest}"
    }

    /**
     * Cache release may delete only files inside PDA's private files/cache roots.
     * Canonical paths prevent a symlink or traversal-shaped metadata path escaping them.
     */
    private fun isManagedCacheFile(file: File): Boolean {
        val candidatePath = file.canonicalPath
        val filesRoot = context.filesDir.canonicalFile
        val driveCacheRoot = File(filesRoot, "pda_drive_cache")
        // Do not accept an arbitrary descendant of filesDir: metadata corruption must
        // never turn cache cleanup into deletion of databases or unrelated app files.
        val driveCacheRootPath = driveCacheRoot.path.trimEnd(File.separatorChar)
        val driveCacheRootIsNotRedirected = driveCacheRoot.canonicalPath == driveCacheRootPath
        val managedRoots = buildList {
            if (driveCacheRootIsNotRedirected) add(driveCacheRoot)
            add(context.cacheDir)
        }
        return managedRoots.any { root ->
            val rootPath = root.canonicalPath.trimEnd(File.separatorChar)
            candidatePath.startsWith(rootPath + File.separator)
        }
    }

    /** Preserve coroutine cancellation while converting ordinary failures to Result. */
    private inline fun <T> runCatchingCancellable(block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        Result.failure(failure)
    }

    suspend fun listFiles(
        accountKey: String,
        parentFolderId: String = "root",
        query: String = "",
        pageToken: String = "",
        pageSize: Int = 30,
        foldersOnly: Boolean = false,
        driveBaseUrl: String = DEFAULT_DRIVE_BASE_URL
    ): Result<DriveListPage> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            val base = KeystoreCryptoManager.validateHttpsEndpoint(driveBaseUrl).getOrThrow().trimEnd('/')
            connectorService.enforceWorkspacePermission(
                capability = WorkspaceCapability.DRIVE_BROWSE,
                actor = accountKey,
                detail = "Browse Google Drive folder=$parentFolderId"
            )
            val resolved = authManager.getValidAccessToken(accountKey).getOrThrow()
            var accessToken = resolved.accessToken

            val clauses = mutableListOf("trashed = false")
            if (foldersOnly) {
                clauses.add("mimeType = '${DriveWorkspaceFile.FOLDER_MIME_TYPE}'")
            }
            if (query.isNotBlank()) {
                val safeQ = query.trim().replace("'", "\\'")
                clauses.add("name contains '$safeQ'")
            } else if (parentFolderId.isNotBlank()) {
                val safeParent = parentFolderId.trim().replace("'", "\\'")
                clauses.add("'$safeParent' in parents")
            }

            val qParam = URLEncoder.encode(clauses.joinToString(" and "), "UTF-8")
            val fieldsParam = URLEncoder.encode(
                "nextPageToken,files(id,name,mimeType,modifiedTime,size,parents,webViewLink)",
                "UTF-8"
            )
            val orderParam = URLEncoder.encode("folder,modifiedTime desc", "UTF-8")
            val endpoint = buildString {
                append("$base/files?pageSize=${pageSize.coerceIn(1, 100)}")
                append("&orderBy=").append(orderParam)
                append("&fields=").append(fieldsParam)
                append("&q=").append(qParam)
                if (pageToken.isNotBlank()) {
                    append("&pageToken=").append(URLEncoder.encode(pageToken.trim(), "UTF-8"))
                }
            }

            var (code, body) = executeBearerGet(endpoint, accessToken)
            if (code == 401) {
                val refreshed = authManager.getValidAccessToken(accountKey, forceRefresh = true).getOrThrow()
                accessToken = refreshed.accessToken
                val retry = executeBearerGet(endpoint, accessToken)
                code = retry.first
                body = retry.second
            }
            if (code !in 200..299) {
                val errKind = GoogleWorkspaceAuthManager.classifyHttpError(code, body)
                if (errKind == WorkspaceAuthErrorKind.NEEDS_REAUTH || errKind == WorkspaceAuthErrorKind.INSUFFICIENT_SCOPE) {
                    authManager.markAccountError(resolved.account, errKind.name, "Drive HTTP $code")
                }
                error("Google Drive HTTP $code: ${body.take(180)}")
            }

            val obj = json.parseToJsonElement(body).jsonObject
            val nextTok = obj["nextPageToken"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            val files = obj["files"]?.jsonArray.orEmpty().mapNotNull { parseDriveFileObject(it.jsonObject) }
            aiMemoryRepo.logPrivacyAccess(
                category = "GOOGLE_WORKSPACE_DRIVE",
                actor = resolved.account.email,
                detail = "Listed ${files.size} Drive entries",
                allowed = true
            )
            DriveListPage(files = files, nextPageToken = nextTok)
        }
    }

    suspend fun getFileMetadata(
        accountKey: String,
        fileId: String,
        driveBaseUrl: String = DEFAULT_DRIVE_BASE_URL
    ): Result<DriveWorkspaceFile> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            val base = KeystoreCryptoManager.validateHttpsEndpoint(driveBaseUrl).getOrThrow().trimEnd('/')
            connectorService.enforceWorkspacePermission(
                capability = WorkspaceCapability.DRIVE_BROWSE,
                actor = accountKey,
                detail = "Get Drive metadata $fileId"
            )
            val resolved = authManager.getValidAccessToken(accountKey).getOrThrow()
            var accessToken = resolved.accessToken
            val fieldsParam = URLEncoder.encode("id,name,mimeType,modifiedTime,size,parents,webViewLink,trashed", "UTF-8")
            val endpoint = "$base/files/${URLEncoder.encode(fileId.trim(), "UTF-8")}?fields=$fieldsParam"
            var (code, body) = executeBearerGet(endpoint, accessToken)
            if (code == 401) {
                val refreshed = authManager.getValidAccessToken(accountKey, forceRefresh = true).getOrThrow()
                accessToken = refreshed.accessToken
                val retry = executeBearerGet(endpoint, accessToken)
                code = retry.first
                body = retry.second
            }
            if (code !in 200..299) {
                error("Drive metadata HTTP $code: ${body.take(160)}")
            }
            val parsed = parseDriveFileObject(json.parseToJsonElement(body).jsonObject)
                ?: error("Drive metadata response missing file ID.")
            parsed
        }
    }

    suspend fun createFolder(
        accountKey: String,
        folderName: String,
        parentFolderId: String = "root",
        driveBaseUrl: String = DEFAULT_DRIVE_BASE_URL
    ): Result<DriveWorkspaceFile> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            val cleanName = folderName.trim()
            require(cleanName.isNotEmpty()) { "Folder name cannot be empty." }
            val base = KeystoreCryptoManager.validateHttpsEndpoint(driveBaseUrl).getOrThrow().trimEnd('/')
            connectorService.enforceWorkspacePermission(
                capability = WorkspaceCapability.DRIVE_UPLOAD,
                actor = accountKey,
                detail = "Create Drive folder '$cleanName'"
            )
            val resolved = authManager.getValidAccessToken(accountKey).getOrThrow()
            var accessToken = resolved.accessToken
            val payload = JsonObject(
                buildMap {
                    put("name", JsonPrimitive(cleanName))
                    put("mimeType", JsonPrimitive(DriveWorkspaceFile.FOLDER_MIME_TYPE))
                    if (parentFolderId.isNotBlank() && parentFolderId != "root") {
                        put("parents", JsonArray(listOf(JsonPrimitive(parentFolderId))))
                    }
                }
            ).toString()

            val endpoint = "$base/files?fields=id,name,mimeType,modifiedTime,size,parents,webViewLink"
            var (code, body) = executeBearerPostJson(endpoint, accessToken, payload)
            if (code == 401) {
                val refreshed = authManager.getValidAccessToken(accountKey, forceRefresh = true).getOrThrow()
                accessToken = refreshed.accessToken
                val retry = executeBearerPostJson(endpoint, accessToken, payload)
                code = retry.first
                body = retry.second
            }
            if (code !in 200..299) {
                error("Create Drive folder HTTP $code: ${body.take(160)}")
            }
            val folder = parseDriveFileObject(json.parseToJsonElement(body).jsonObject)
                ?: error("Folder response missing id.")
            aiMemoryRepo.logPrivacyAccess(
                category = "GOOGLE_WORKSPACE_DRIVE",
                actor = resolved.account.email,
                detail = "Created Drive folder '$cleanName'",
                allowed = true
            )
            folder
        }
    }

    suspend fun downloadFileAsText(
        accountKey: String,
        file: DriveWorkspaceFile,
        driveBaseUrl: String = DEFAULT_DRIVE_BASE_URL
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            val out = ByteArrayOutputStream()
            streamDownloadToOutput(
                accountKey = accountKey,
                file = file,
                output = out,
                driveBaseUrl = driveBaseUrl
            ).getOrThrow()
            String(out.toByteArray(), Charsets.UTF_8)
        }
    }

    suspend fun downloadFileToLocalCache(
        accountKey: String,
        file: DriveWorkspaceFile,
        targetDir: File = File(context.filesDir, "pda_drive_cache"),
        driveBaseUrl: String = DEFAULT_DRIVE_BASE_URL,
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            if (!targetDir.exists() && !targetDir.mkdirs()) {
                error("Unable to create the Drive cache directory.")
            }
            if (!targetDir.isDirectory) {
                error("Drive cache path is not a directory.")
            }
            val safeAcct = safeCacheAccountKey(accountKey)
            val safeName = file.name.ifBlank { "drive_file" }
                .replace(Regex("[^a-zA-Z0-9._ -]"), "_")
                .take(120)
                .ifBlank { "drive_file" }
            val extSuffix = if (file.isGoogleDocFamily && !safeName.contains('.')) {
                when (file.mimeType) {
                    "application/vnd.google-apps.spreadsheet" -> ".csv"
                    "application/vnd.google-apps.drawing" -> ".png"
                    else -> ".txt"
                }
            } else ""
            val safeFileId = safeCacheFileId(file.id)
            val destFile = File(targetDir, "${safeAcct}_${safeFileId}_${safeName}${extSuffix}")
            val lockKey = "$safeAcct/${safeCacheFileId(file.id)}"

            withCachePromotionLock(lockKey) {
                // Unique staging files prevent simultaneous downloads from sharing partial data.
                val tempFile = File.createTempFile("${destFile.name}.", ".tmp", targetDir)
                var backupFile: File? = null
                var previousFileMoved = false
                var newFilePromoted = false
                var metadataCommitted = false
                try {
                    val downloadedBytes = FileOutputStream(tempFile).use { fos ->
                        val bytes = streamDownloadToOutput(
                            accountKey, file, fos, driveBaseUrl, onProgress
                        ).getOrThrow()
                        check(file.sizeBytes <= 0L || bytes == file.sizeBytes) {
                            "Downloaded Drive file size does not match remote metadata."
                        }
                        fos.flush()
                        fos.fd.sync()
                        bytes
                    }

                    if (destFile.exists()) {
                        backupFile = File.createTempFile("${destFile.name}.backup.", ".tmp", targetDir)
                        check(backupFile.delete()) { "Unable to prepare a Drive cache backup path." }
                        check(destFile.renameTo(backupFile)) {
                            "Unable to preserve the previous Drive cache file."
                        }
                        previousFileMoved = true
                    }

                    check(tempFile.renameTo(destFile)) {
                        "Unable to promote the downloaded Drive cache file."
                    }
                    newFilePromoted = true
                    check(destFile.isFile && destFile.length() == downloadedBytes) {
                        "Downloaded Drive cache file failed post-write verification."
                    }

                    val policy = preferencesRepo.preferencesFlow.first().cloudStoragePolicy
                    val existingMeta = aiMemoryRepo.getCloudFileByDriveId(accountKey, file.id)
                    // Keep the metadata commit marker with the Room write. If cancellation
                    // arrives immediately after the DAO commits, the promoted file must remain
                    // in place because the database now points to it.
                    withContext(NonCancellable) {
                        aiMemoryRepo.upsertCloudFile(
                            CloudFileMetadataEntity(
                                id = existingMeta?.id ?: 0L,
                                accountKey = accountKey,
                                driveFileId = file.id,
                                parentFolderId = file.parents.firstOrNull() ?: "root",
                                fileName = file.name,
                                mimeType = file.mimeType,
                                sizeBytes = destFile.length().coerceAtLeast(file.sizeBytes),
                                modifiedTime = file.modifiedTime,
                                localCachePath = destFile.absolutePath,
                                storagePolicy = policy.name,
                                syncStatus = "CACHED",
                                isEncrypted = file.name.endsWith(".pdaenc", ignoreCase = true) ||
                                    (existingMeta?.isEncrypted ?: false),
                                localOriginalDeleted = false
                            )
                        )
                        metadataCommitted = true
                        // The previous cache copy is no longer needed after metadata commits.
                        backupFile?.delete()
                    }
                    destFile
                } catch (failure: Exception) {
                    val backupToRestore = backupFile
                    if (metadataCommitted) {
                        // Cancellation may be delivered when leaving NonCancellable. Preserve
                        // the promoted file because committed metadata now references it.
                        backupToRestore?.takeIf { it.exists() }?.delete()
                    } else {
                        if (newFilePromoted && destFile.exists() && !destFile.delete()) {
                            failure.addSuppressed(IOException("Unable to remove the uncommitted Drive cache file."))
                        }
                        if (previousFileMoved && backupToRestore != null &&
                            backupToRestore.exists() && !backupToRestore.renameTo(destFile)
                        ) {
                            failure.addSuppressed(
                                IOException("Unable to restore the previous Drive cache file; backup retained at ${backupToRestore.absolutePath}.")
                            )
                        }
                    }
                    throw failure
                } finally {
                    if (tempFile.exists()) tempFile.delete()
                }
            }
        }
    }

    suspend fun streamDownloadToOutput(
        accountKey: String,
        file: DriveWorkspaceFile,
        output: OutputStream,
        driveBaseUrl: String = DEFAULT_DRIVE_BASE_URL,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): Result<Long> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            val base = KeystoreCryptoManager.validateHttpsEndpoint(driveBaseUrl).getOrThrow().trimEnd('/')
            connectorService.enforceWorkspacePermission(
                capability = WorkspaceCapability.DRIVE_DOWNLOAD,
                actor = accountKey,
                detail = "Download Drive file '${file.name}'"
            )
            val resolved = authManager.getValidAccessToken(accountKey).getOrThrow()
            var accessToken = resolved.accessToken
            val encodedId = URLEncoder.encode(file.id.trim(), "UTF-8")
            val endpoint = if (file.isGoogleDocFamily) {
                val exportMime = exportMimeForGoogleWorkspaceFile(file.mimeType)
                "$base/files/$encodedId/export?mimeType=${URLEncoder.encode(exportMime, "UTF-8")}"
            } else {
                "$base/files/$encodedId?alt=media"
            }

            suspend fun attemptStream(token: String): Pair<Int, Long> {
                val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 20_000
                    readTimeout = 30_000
                    setRequestProperty("Authorization", "Bearer ${token.trim()}")
                    setRequestProperty("User-Agent", "PDA-Android-Assistant")
                }
                return try {
                    val code = conn.responseCode
                    if (code !in 200..299) {
                        val errText = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                        if (code == 401) return 401 to 0L
                        error("Drive download HTTP $code: ${errText.take(180)}")
                    }
                    val total = conn.contentLengthLong.takeIf { it > 0L } ?: file.sizeBytes
                    var written = 0L
                    val buf = ByteArray(16 * 1024)
                    conn.inputStream.use { input ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                            written += n
                            onProgress(written, total)
                        }
                    }
                    code to written
                } finally {
                    conn.disconnect()
                }
            }

            var (code, bytes) = attemptStream(accessToken)
            if (code == 401) {
                val refreshed = authManager.getValidAccessToken(accountKey, forceRefresh = true).getOrThrow()
                accessToken = refreshed.accessToken
                val retry = attemptStream(accessToken)
                code = retry.first
                bytes = retry.second
                if (code !in 200..299) {
                    error("Google Drive download retry failed with HTTP $code.")
                }
            }
            aiMemoryRepo.logPrivacyAccess(
                category = "GOOGLE_WORKSPACE_DRIVE",
                actor = resolved.account.email,
                detail = "Downloaded Drive '${file.name}' ($bytes bytes)",
                allowed = true
            )
            bytes
        }
    }

    suspend fun uploadBytesToDrive(
        accountKey: String,
        fileName: String,
        bytes: ByteArray,
        mimeType: String = "application/octet-stream",
        parentFolderId: String = "root",
        isEncryptedBackup: Boolean = false,
        driveBaseUrl: String = DEFAULT_DRIVE_BASE_URL,
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ): Result<DriveWorkspaceFile> = withContext(Dispatchers.IO) {
        uploadStreamToDrive(
            accountKey = accountKey,
            fileName = fileName,
            totalBytes = bytes.size.toLong(),
            mimeType = mimeType,
            parentFolderId = parentFolderId,
            isEncryptedBackup = isEncryptedBackup,
            driveBaseUrl = driveBaseUrl,
            openStream = { bytes.inputStream() },
            onProgress = onProgress
        )
    }

    suspend fun uploadLocalFileToDrive(
        accountKey: String,
        localFile: File,
        mimeType: String = "application/octet-stream",
        targetName: String = localFile.name,
        parentFolderId: String = "root",
        isEncryptedBackup: Boolean = false,
        driveBaseUrl: String = DEFAULT_DRIVE_BASE_URL,
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ): Result<DriveWorkspaceFile> = withContext(Dispatchers.IO) {
        uploadStreamToDrive(
            accountKey = accountKey,
            fileName = targetName.ifBlank { localFile.name },
            totalBytes = localFile.length(),
            mimeType = mimeType,
            parentFolderId = parentFolderId,
            isEncryptedBackup = isEncryptedBackup,
            driveBaseUrl = driveBaseUrl,
            openStream = { FileInputStream(localFile) },
            onProgress = onProgress
        )
    }

    suspend fun uploadContentUriToDrive(
        accountKey: String,
        uri: Uri,
        parentFolderId: String = "root",
        driveBaseUrl: String = DEFAULT_DRIVE_BASE_URL,
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ): Result<DriveWorkspaceFile> = withContext(Dispatchers.IO) {
        val (displayName, sizeBytes) = resolveUriDisplayNameAndSize(uri)
        val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
        uploadStreamToDrive(
            accountKey = accountKey,
            fileName = displayName,
            totalBytes = sizeBytes,
            mimeType = mime,
            parentFolderId = parentFolderId,
            isEncryptedBackup = displayName.endsWith(".pdaenc", ignoreCase = true),
            driveBaseUrl = driveBaseUrl,
            openStream = {
                context.contentResolver.openInputStream(uri)
                    ?: error("Unable to open selected file URI for reading.")
            },
            onProgress = onProgress
        )
    }

    suspend fun uploadStreamToDrive(
        accountKey: String,
        fileName: String,
        totalBytes: Long,
        mimeType: String = "application/octet-stream",
        parentFolderId: String = "root",
        isEncryptedBackup: Boolean = false,
        driveBaseUrl: String = DEFAULT_DRIVE_BASE_URL,
        openStream: () -> InputStream,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
        resumableThresholdBytes: Long = RESUMABLE_THRESHOLD_BYTES
    ): Result<DriveWorkspaceFile> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            val base = KeystoreCryptoManager.validateHttpsEndpoint(driveBaseUrl).getOrThrow().trimEnd('/')
            connectorService.enforceWorkspacePermission(
                capability = WorkspaceCapability.DRIVE_UPLOAD,
                actor = accountKey,
                detail = "Upload '$fileName' to Google Drive"
            )
            val resolved = authManager.getValidAccessToken(accountKey).getOrThrow()
            var accessToken = resolved.accessToken
            val useResumable = totalBytes <= 0L || totalBytes >= resumableThresholdBytes

            var uploaded = if (useResumable) {
                performResumableUpload(
                    base = base,
                    accessToken = accessToken,
                    fileName = fileName,
                    mimeType = mimeType,
                    parentFolderId = parentFolderId,
                    totalBytes = totalBytes,
                    openStream = openStream,
                    onProgress = onProgress
                )
            } else {
                performMultipartUpload(
                    base = base,
                    accessToken = accessToken,
                    fileName = fileName,
                    mimeType = mimeType,
                    parentFolderId = parentFolderId,
                    totalBytes = totalBytes,
                    openStream = openStream,
                    onProgress = onProgress
                )
            }

            if (uploaded.first == 401) {
                val refreshed = authManager.getValidAccessToken(accountKey, forceRefresh = true).getOrThrow()
                accessToken = refreshed.accessToken
                uploaded = if (useResumable) {
                    performResumableUpload(base, accessToken, fileName, mimeType, parentFolderId, totalBytes, openStream, onProgress)
                } else {
                    performMultipartUpload(base, accessToken, fileName, mimeType, parentFolderId, totalBytes, openStream, onProgress)
                }
            }

            if (uploaded.first !in 200..299) {
                error("Drive upload HTTP ${uploaded.first}: ${uploaded.second.take(200)}")
            }

            val fileObj = parseDriveFileObject(json.parseToJsonElement(uploaded.second).jsonObject)
                ?: error("Drive upload response missing file metadata.")

            val policy = preferencesRepo.preferencesFlow.first().cloudStoragePolicy
            val existingMeta = aiMemoryRepo.getCloudFileByDriveId(accountKey, fileObj.id)
            aiMemoryRepo.upsertCloudFile(
                CloudFileMetadataEntity(
                    id = existingMeta?.id ?: 0L,
                    accountKey = accountKey,
                    driveFileId = fileObj.id,
                    parentFolderId = fileObj.parents.firstOrNull() ?: parentFolderId,
                    fileName = fileObj.name,
                    mimeType = fileObj.mimeType,
                    sizeBytes = fileObj.sizeBytes.coerceAtLeast(totalBytes),
                    modifiedTime = fileObj.modifiedTime,
                    localCachePath = existingMeta?.localCachePath.orEmpty(),
                    storagePolicy = policy.name,
                    syncStatus = "SYNCED",
                    isEncrypted = isEncryptedBackup,
                    localOriginalDeleted = existingMeta?.localOriginalDeleted ?: false
                )
            )
            aiMemoryRepo.logPrivacyAccess(
                category = "GOOGLE_WORKSPACE_DRIVE",
                actor = resolved.account.email,
                detail = "Uploaded '${fileObj.name}' (${fileObj.sizeBytes} bytes) to Drive",
                allowed = true
            )
            fileObj
        }
    }

    /**
     * Explicit, verified local-cache cleanup ONLY after verifying the file exists remotely on Drive.
     * Never deletes local originals automatically.
     */
    suspend fun releaseVerifiedLocalCacheCopy(
        accountKey: String,
        driveFileId: String,
        driveBaseUrl: String = DEFAULT_DRIVE_BASE_URL
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            val lockKey = "${safeCacheAccountKey(accountKey)}/${safeCacheFileId(driveFileId)}"
            withCachePromotionLock(lockKey) {
                val meta = aiMemoryRepo.getCloudFileByDriveId(accountKey, driveFileId)
                    ?: error("No tracked cloud record for Drive file $driveFileId.")
                val remote = getFileMetadata(accountKey, driveFileId, driveBaseUrl).getOrThrow()
                val remoteSizeVerified = remote.isGoogleDocFamily || remote.sizeBytes == meta.sizeBytes
                require(remote.id == driveFileId && remoteSizeVerified) {
                    "Remote Drive verification failed; local file was preserved."
                }

                val cachedFile = meta.localCachePath.takeIf { it.isNotBlank() }?.let(::File)
                var tombstoneFile: File? = null
                var cacheFileMoved = false
                var metadataUpdated = false
                try {
                    if (cachedFile?.exists() == true) {
                        require(isManagedCacheFile(cachedFile)) {
                            "Local cache path is outside PDA's private cache directories; the file was preserved."
                        }
                        require(cachedFile.isFile && cachedFile.length() == meta.sizeBytes) {
                            "Local cache verification failed; the file was preserved."
                        }
                        val parent = cachedFile.parentFile
                            ?: error("Local cache file has no parent directory; it was preserved.")
                        val stagedFile = File.createTempFile("${cachedFile.name}.release.", ".tmp", parent)
                        tombstoneFile = stagedFile
                        check(stagedFile.delete()) { "Unable to prepare a local-cache release path." }
                        check(cachedFile.renameTo(stagedFile)) {
                            "Unable to stage the verified local cache file for release."
                        }
                        cacheFileMoved = true
                    }

                    // Keep the DB commit and its rollback marker atomic with respect to
                    // coroutine cancellation. Otherwise cancellation after the Room commit but
                    // before the flag assignment can restore the file while leaving metadata cleared.
                    withContext(NonCancellable) {
                        aiMemoryRepo.upsertCloudFile(
                            meta.copy(
                                localCachePath = "",
                                syncStatus = "LOCAL_REMOVED",
                                localOriginalDeleted = meta.localOriginalDeleted
                            )
                        )
                        metadataUpdated = true
                    }

                    // Delete the staged file only after the metadata update succeeds.
                    val stagedCacheFile = tombstoneFile
                    if (cacheFileMoved && stagedCacheFile != null && stagedCacheFile.exists()) {
                        check(stagedCacheFile.delete() || !stagedCacheFile.exists()) {
                            "Unable to delete the staged local cache file."
                        }
                    }
                    true
                } catch (failure: Exception) {
                    val tombstone = tombstoneFile
                    if (cacheFileMoved && tombstone?.exists() == true && cachedFile != null) {
                        withContext(NonCancellable) {
                            if (metadataUpdated) {
                                try {
                                    aiMemoryRepo.upsertCloudFile(meta)
                                } catch (rollbackFailure: Exception) {
                                    failure.addSuppressed(rollbackFailure)
                                }
                            }
                            if (!tombstone.renameTo(cachedFile)) {
                                failure.addSuppressed(
                                    IOException("Unable to restore the local cache file; staged copy retained at ${tombstone.absolutePath}.")
                                )
                            }
                        }
                    } else {
                        tombstone?.takeIf { it.exists() }?.delete()
                    }
                    throw failure
                }
            }
        }
    }

    suspend fun deleteRemoteDriveFile(
        accountKey: String,
        fileId: String,
        driveBaseUrl: String = DEFAULT_DRIVE_BASE_URL
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            val base = KeystoreCryptoManager.validateHttpsEndpoint(driveBaseUrl).getOrThrow().trimEnd('/')
            connectorService.enforceWorkspacePermission(
                capability = WorkspaceCapability.DRIVE_UPLOAD,
                actor = accountKey,
                detail = "Delete Drive file $fileId"
            )
            val resolved = authManager.getValidAccessToken(accountKey).getOrThrow()
            var accessToken = resolved.accessToken
            val url = "$base/files/${URLEncoder.encode(fileId.trim(), "UTF-8")}"
            var code = executeBearerDelete(url, accessToken)
            if (code == 401) {
                val refreshed = authManager.getValidAccessToken(accountKey, forceRefresh = true).getOrThrow()
                accessToken = refreshed.accessToken
                code = executeBearerDelete(url, accessToken)
            }
            if (code !in 200..299 && code != 404) {
                error("Delete Drive file HTTP $code")
            }
            aiMemoryRepo.getCloudFileByDriveId(accountKey, fileId)?.let {
                aiMemoryRepo.deleteCloudFile(it.id)
            }
            true
        }
    }

    private suspend fun performMultipartUpload(
        base: String,
        accessToken: String,
        fileName: String,
        mimeType: String,
        parentFolderId: String,
        totalBytes: Long,
        openStream: () -> InputStream,
        onProgress: (Long, Long) -> Unit
    ): Pair<Int, String> {
        val uploadEndpoint = resolveUploadEndpoint(base) +
            "/files?uploadType=multipart&fields=id,name,mimeType,modifiedTime,size,parents,webViewLink"
        val boundary = "pda_drive_mp_${System.currentTimeMillis()}"
        val metadataJson = JsonObject(
            buildMap {
                put("name", JsonPrimitive(fileName))
                put("mimeType", JsonPrimitive(mimeType))
                if (parentFolderId.isNotBlank() && parentFolderId != "root") {
                    put("parents", JsonArray(listOf(JsonPrimitive(parentFolderId))))
                }
            }
        ).toString()

        val conn = (URL(uploadEndpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 20_000
            readTimeout = 35_000
            setRequestProperty("Authorization", "Bearer ${accessToken.trim()}")
            setRequestProperty("Content-Type", "multipart/related; boundary=$boundary")
            setRequestProperty("User-Agent", "PDA-Android-Assistant")
        }
        return try {
            conn.outputStream.use { out ->
                val headerPart = buildString {
                    append("--").append(boundary).append("\r\n")
                    append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
                    append(metadataJson).append("\r\n")
                    append("--").append(boundary).append("\r\n")
                    append("Content-Type: ").append(mimeType).append("\r\n\r\n")
                }.toByteArray(Charsets.UTF_8)
                out.write(headerPart)

                var sent = 0L
                val buf = ByteArray(16 * 1024)
                openStream().use { input ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        sent += n
                        onProgress(sent, totalBytes.coerceAtLeast(sent))
                    }
                }
                out.write("\r\n--$boundary--".toByteArray(Charsets.UTF_8))
                out.flush()
            }
            val rc = conn.responseCode
            val stream = if (rc in 200..299) conn.inputStream else conn.errorStream
            rc to stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        } finally {
            conn.disconnect()
        }
    }

    private suspend fun performResumableUpload(
        base: String,
        accessToken: String,
        fileName: String,
        mimeType: String,
        parentFolderId: String,
        totalBytes: Long,
        openStream: () -> InputStream,
        onProgress: (Long, Long) -> Unit
    ): Pair<Int, String> {
        val initEndpoint = resolveUploadEndpoint(base) +
            "/files?uploadType=resumable&fields=id,name,mimeType,modifiedTime,size,parents,webViewLink"
        val metadataJson = JsonObject(
            buildMap {
                put("name", JsonPrimitive(fileName))
                put("mimeType", JsonPrimitive(mimeType))
                if (parentFolderId.isNotBlank() && parentFolderId != "root") {
                    put("parents", JsonArray(listOf(JsonPrimitive(parentFolderId))))
                }
            }
        ).toString()

        val initConn = (URL(initEndpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 20_000
            readTimeout = 20_000
            setRequestProperty("Authorization", "Bearer ${accessToken.trim()}")
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("X-Upload-Content-Type", mimeType)
            if (totalBytes > 0L) {
                setRequestProperty("X-Upload-Content-Length", totalBytes.toString())
            }
            setRequestProperty("User-Agent", "PDA-Android-Assistant")
        }
        val (initCode, sessionUri, initErr) = try {
            OutputStreamWriter(initConn.outputStream, Charsets.UTF_8).use {
                it.write(metadataJson)
                it.flush()
            }
            val rc = initConn.responseCode
            val loc = initConn.getHeaderField("Location").orEmpty()
            val err = if (rc !in 200..299) initConn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty() else ""
            Triple(rc, loc, err)
        } finally {
            initConn.disconnect()
        }
        if (initCode == 401) return 401 to initErr
        if (initCode !in 200..299 || sessionUri.isBlank()) {
            return initCode to initErr.ifBlank { "Resumable upload initiation failed without Location header." }
        }

        val validSessionUri = KeystoreCryptoManager.validateHttpsEndpoint(sessionUri).getOrThrow()

        // Buffer chunks of RESUMABLE_CHUNK_BYTES (multiple of 256 KiB per Google Drive spec)
        val chunkBuffer = ByteArray(RESUMABLE_CHUNK_BYTES)
        var offset = 0L
        var lastCode = 500
        var lastBody = ""

        openStream().use { input ->
            // One-byte lookahead identifies the final chunk when an unknown-length stream
            // ends exactly on a full chunk boundary.
            var pendingByte: Int? = null
            while (true) {
                currentCoroutineContext().ensureActive()
                var filled = 0
                pendingByte?.let { first ->
                    chunkBuffer[filled++] = first.toByte()
                    pendingByte = null
                }
                while (filled < chunkBuffer.size) {
                    val read = input.read(chunkBuffer, filled, chunkBuffer.size - filled)
                    if (read <= 0) break
                    filled += read
                }

                var isLast = filled < chunkBuffer.size ||
                    (totalBytes > 0L && offset + filled >= totalBytes)
                if (totalBytes <= 0L && filled == chunkBuffer.size) {
                    val lookahead = input.read()
                    if (lookahead < 0) {
                        isLast = true
                    } else {
                        pendingByte = lookahead
                    }
                }

                val finalTotal = if (totalBytes > 0L) totalBytes else if (isLast) (offset + filled) else -1L
                val rangeTotalStr = if (finalTotal >= 0L) finalTotal.toString() else "*"
                val rangeHeader = if (filled == 0) {
                    "bytes */0"
                } else {
                    "bytes $offset-${offset + filled - 1}/$rangeTotalStr"
                }

                val chunkConn = (URL(validSessionUri).openConnection() as HttpURLConnection).apply {
                    requestMethod = "PUT"
                    doOutput = true
                    connectTimeout = 20_000
                    readTimeout = 45_000
                    setRequestProperty("Authorization", "Bearer ${accessToken.trim()}")
                    setRequestProperty("Content-Type", mimeType)
                    setRequestProperty("Content-Range", rangeHeader)
                    setRequestProperty("User-Agent", "PDA-Android-Assistant")
                }
                try {
                    chunkConn.outputStream.use { out ->
                        if (filled > 0) out.write(chunkBuffer, 0, filled)
                        out.flush()
                    }
                    lastCode = chunkConn.responseCode
                    val stream = if (lastCode in 200..299) chunkConn.inputStream else chunkConn.errorStream
                    lastBody = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                } finally {
                    chunkConn.disconnect()
                }

                offset += filled
                onProgress(offset, totalBytes.coerceAtLeast(offset))

                if (lastCode in 200..299) {
                    return lastCode to lastBody
                } else if (lastCode != 308) {
                    return lastCode to lastBody
                }
                if (filled == 0) break
            }
        }
        return lastCode to lastBody
    }

    private fun resolveUploadEndpoint(base: String): String =
        if (base.contains("googleapis.com/drive/v3")) {
            base.replace("googleapis.com/drive/v3", "googleapis.com/upload/drive/v3")
        } else {
            "$base/upload"
        }

    private fun parseDriveFileObject(obj: JsonObject): DriveWorkspaceFile? {
        val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: return null
        val name = obj["name"]?.jsonPrimitive?.contentOrNull ?: id
        return DriveWorkspaceFile(
            id = id,
            name = name,
            mimeType = obj["mimeType"]?.jsonPrimitive?.contentOrNull ?: "application/octet-stream",
            modifiedTime = obj["modifiedTime"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            sizeBytes = obj["size"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L,
            parents = obj["parents"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty(),
            webViewLink = obj["webViewLink"]?.jsonPrimitive?.contentOrNull.orEmpty()
        )
    }

    private fun resolveUriDisplayNameAndSize(uri: Uri): Pair<String, Long> {
        var name = "upload_${System.currentTimeMillis()}"
        var size = -1L
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nIdx >= 0) name = cursor.getString(nIdx) ?: name
                if (sIdx >= 0 && !cursor.isNull(sIdx)) size = cursor.getLong(sIdx)
            }
        }
        return name to size
    }

    private fun executeBearerGet(urlString: String, accessToken: String): Pair<Int, String> {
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

    private fun executeBearerPostJson(urlString: String, accessToken: String, payload: String): Pair<Int, String> {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15_000
            readTimeout = 25_000
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("Authorization", "Bearer ${accessToken.trim()}")
            setRequestProperty("User-Agent", "PDA-Android-Assistant")
        }
        return try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use {
                it.write(payload)
                it.flush()
            }
            val rc = conn.responseCode
            val stream = if (rc in 200..299) conn.inputStream else conn.errorStream
            rc to stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        } finally {
            conn.disconnect()
        }
    }

    private fun executeBearerDelete(urlString: String, accessToken: String): Int {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "DELETE"
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Authorization", "Bearer ${accessToken.trim()}")
            setRequestProperty("User-Agent", "PDA-Android-Assistant")
        }
        return try {
            conn.responseCode
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        const val DEFAULT_DRIVE_BASE_URL = "https://www.googleapis.com/drive/v3"
        private const val RESUMABLE_THRESHOLD_BYTES = 4L * 1024L * 1024L
        private const val RESUMABLE_CHUNK_BYTES = 512 * 1024

        fun exportMimeForGoogleWorkspaceFile(mimeType: String): String = when (mimeType) {
            "application/vnd.google-apps.document" -> "text/plain"
            "application/vnd.google-apps.spreadsheet" -> "text/csv"
            "application/vnd.google-apps.presentation" -> "text/plain"
            "application/vnd.google-apps.drawing" -> "image/png"
            else -> "text/plain"
        }
    }
}
