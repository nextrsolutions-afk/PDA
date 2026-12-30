package com.example.ui.workspace

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.PermMedia
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ui.components.PdaEmptyState
import com.example.ui.theme.LocalPdaColors
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.integrations.DriveWorkspaceFile
import com.example.ui.components.PdaCard
import com.example.ui.components.PdaPrimaryButton
import com.example.ui.components.PdaSecondaryButton
import com.example.ui.components.PdaStatusChip
import com.example.ui.navigation.PdaRoute
import com.example.ui.theme.PdaSpacing

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DriveWorkspaceScreen(
    viewModel: WorkspaceViewModel,
    initialAccountKey: String = "",
    onNavigate: (PdaRoute) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(initialAccountKey, state.accounts) {
        val target = initialAccountKey.ifBlank { state.selectedAccountKey }
        if (target.isNotBlank() && state.selectedAccountKey != target) {
            viewModel.selectAccount(target)
        }
        if (target.isNotBlank() && state.driveFiles.isEmpty() && !state.driveLoading) {
            viewModel.loadDriveFiles(target, resetPagination = true)
        }
    }

    val pickDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null && state.selectedAccountKey.isNotBlank()) {
            viewModel.uploadUriToDrive(state.selectedAccountKey, uri)
        }
    }

    val pickMediaLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null && state.selectedAccountKey.isNotBlank()) {
            viewModel.uploadUriToDrive(state.selectedAccountKey, uri)
        }
    }

    var showNewFolderDialog by remember { mutableStateOf(false) }
    var restoreDriveFile by remember { mutableStateOf<DriveWorkspaceFile?>(null) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("drive_workspace_screen")
    ) {
        PdaCard(modifier = Modifier.padding(horizontal = PdaSpacing.md, vertical = PdaSpacing.xs)) {
            if (state.accounts.isEmpty()) {
                Text("No Google account connected.", style = MaterialTheme.typography.titleSmall)
                Spacer(modifier = Modifier.height(6.dp))
                PdaPrimaryButton(
                    label = "Connect Google Account",
                    icon = Icons.Rounded.Folder,
                    onClick = { onNavigate(PdaRoute.GoogleAccountsHub) }
                )
            } else {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    state.accounts.forEach { acct ->
                        FilterChip(
                            selected = state.selectedAccountKey == acct.accountKey,
                            onClick = {
                                viewModel.selectAccount(acct.accountKey)
                                viewModel.loadDriveFiles(acct.accountKey, resetPagination = true)
                            },
                            shape = androidx.compose.foundation.shape.CircleShape,
                            label = { Text(acct.email, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        )
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                // Breadcrumbs
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    state.driveBreadcrumbs.forEachIndexed { idx, crumb ->
                        FilterChip(
                            selected = idx == state.driveBreadcrumbs.lastIndex,
                            onClick = { viewModel.navigateDriveBreadcrumb(idx, state.selectedAccountKey) },
                            shape = androidx.compose.foundation.shape.CircleShape,
                            label = { Text(crumb.label, maxLines = 1) },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = state.driveQuery,
                        onValueChange = viewModel::updateDriveQuery,
                        placeholder = { Text("Search Drive files...") },
                        singleLine = true,
                        shape = RoundedCornerShape(24.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("drive_search_input")
                    )
                    IconButton(
                        onClick = { viewModel.loadDriveFiles(state.selectedAccountKey, resetPagination = true) },
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Icon(Icons.Rounded.Search, contentDescription = "Search Drive")
                    }
                    IconButton(
                        onClick = { viewModel.loadDriveFiles(state.selectedAccountKey, resetPagination = true) },
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh Drive")
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PdaPrimaryButton(
                        label = "Upload File",
                        icon = Icons.Rounded.CloudUpload,
                        onClick = { pickDocumentLauncher.launch(arrayOf("*/*")) },
                        modifier = Modifier.testTag("drive_upload_file_button")
                    )
                    PdaSecondaryButton(
                        label = "Upload Media",
                        icon = Icons.Rounded.PermMedia,
                        onClick = {
                            pickMediaLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                        },
                        modifier = Modifier.testTag("drive_upload_media_button")
                    )
                    PdaSecondaryButton(
                        label = "New Folder",
                        icon = Icons.Rounded.CreateNewFolder,
                        onClick = { showNewFolderDialog = true },
                        modifier = Modifier.testTag("drive_new_folder_button")
                    )
                }
            }

            state.driveTransferLabel?.let { label ->
                Spacer(modifier = Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = viewModel::cancelDriveTransfer) {
                        Icon(Icons.Rounded.Cancel, contentDescription = "Cancel transfer")
                    }
                }
                state.driveTransferProgress?.let { p ->
                    LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                }
            }

            state.statusMessage?.let { msg ->
                Spacer(modifier = Modifier.height(6.dp))
                Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
            if (state.driveLoading) {
                Spacer(modifier = Modifier.height(6.dp))
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }

        val cloudMetaMap = remember(state.cloudFiles, state.selectedAccountKey) {
            state.cloudFiles.filter { it.accountKey == state.selectedAccountKey }.associateBy { it.driveFileId }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(PdaSpacing.md),
            verticalArrangement = Arrangement.spacedBy(PdaSpacing.sm)
        ) {
            if (state.accounts.isNotEmpty() && state.driveFiles.isEmpty() && !state.driveLoading) {
                item(key = "drive_empty") {
                    PdaEmptyState(
                        icon = Icons.Rounded.Folder,
                        title = "No Drive files in this folder",
                        description = "Tap Refresh or upload a file or media item directly to your Google Drive.",
                        actionLabel = "Refresh Drive",
                        onAction = { viewModel.loadDriveFiles(state.selectedAccountKey, resetPagination = true) }
                    )
                }
            }
            items(items = state.driveFiles, key = { it.id }) { file ->
                val meta = cloudMetaMap[file.id]
                val hasLocalCache = !meta?.localCachePath.isNullOrBlank()
                val pdaColors = LocalPdaColors.current
                val badgeTint = when {
                    file.isFolder -> MaterialTheme.colorScheme.primary
                    file.mimeType.startsWith("image/") || file.mimeType.startsWith("video/") -> pdaColors.success
                    else -> MaterialTheme.colorScheme.tertiary
                }
                PdaCard(
                    onClick = {
                        if (file.isFolder) {
                            viewModel.openDriveFolder(file, state.selectedAccountKey)
                        }
                    },
                    modifier = Modifier.testTag("drive_file_${file.id}")
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = badgeTint.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, badgeTint.copy(alpha = 0.28f)),
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = when {
                                        file.isFolder -> Icons.Rounded.Folder
                                        file.mimeType.startsWith("image/") || file.mimeType.startsWith("video/") -> Icons.Rounded.PermMedia
                                        else -> Icons.Rounded.Description
                                    },
                                    contentDescription = null,
                                    tint = badgeTint,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = file.name,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (file.isFolder) {
                                    "Folder • ${file.modifiedTime.take(10)}"
                                } else {
                                    "${Formatter.formatShortFileSize(context, file.sizeBytes)} • ${file.mimeType}"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (hasLocalCache) {
                            PdaStatusChip(
                                label = "Cached",
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }

                    if (!file.isFolder) {
                        Spacer(modifier = Modifier.height(8.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            PdaSecondaryButton(
                                label = if (file.isGoogleDocFamily || file.mimeType.startsWith("text/")) "Preview" else "Cache",
                                icon = Icons.Rounded.Download,
                                onClick = {
                                    viewModel.previewOrDownloadDriveFile(context, state.selectedAccountKey, file, openExternally = false)
                                }
                            )
                            PdaSecondaryButton(
                                label = "Open With",
                                icon = Icons.AutoMirrored.Rounded.OpenInNew,
                                onClick = {
                                    viewModel.previewOrDownloadDriveFile(context, state.selectedAccountKey, file, openExternally = true)
                                }
                            )
                            if (file.name.endsWith(".pdaenc", ignoreCase = true) || file.name.startsWith("pda_backup_")) {
                                PdaPrimaryButton(
                                    label = "Restore Backup",
                                    icon = Icons.Rounded.Restore,
                                    onClick = { restoreDriveFile = file }
                                )
                            }
                            if (hasLocalCache) {
                                PdaSecondaryButton(
                                    label = "Release Local Copy",
                                    icon = Icons.Rounded.CleaningServices,
                                    onClick = {
                                        viewModel.releaseVerifiedLocalCache(state.selectedAccountKey, file.id)
                                    }
                                )
                            }
                        }
                    }
                }
            }
            if (state.driveNextPageToken != null) {
                item(key = "drive_load_more") {
                    PdaSecondaryButton(
                        label = "Load More Files",
                        icon = Icons.Rounded.Refresh,
                        onClick = { viewModel.loadDriveFiles(state.selectedAccountKey, resetPagination = false) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }

    if (showNewFolderDialog) {
        var folderName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
            title = { Text("Create Drive Folder") },
            text = {
                OutlinedTextField(
                    value = folderName,
                    onValueChange = { folderName = it },
                    label = { Text("Folder Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                PdaPrimaryButton(
                    label = "Create",
                    icon = Icons.Rounded.CreateNewFolder,
                    enabled = folderName.isNotBlank(),
                    onClick = {
                        showNewFolderDialog = false
                        viewModel.createDriveFolder(state.selectedAccountKey, folderName)
                    }
                )
            },
            dismissButton = { TextButton(onClick = { showNewFolderDialog = false }) { Text("Cancel") } }
        )
    }

    state.drivePreviewText?.let { (file, content) ->
        AlertDialog(
            onDismissRequest = viewModel::dismissDrivePreview,
            title = { Text(file.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(content, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = viewModel::dismissDrivePreview) { Text("Close") }
            }
        )
    }

    restoreDriveFile?.let { file ->
        RestoreEncryptedBackupDialog(
            fileName = file.name,
            onDismiss = { restoreDriveFile = null },
            onRestore = { passphrase ->
                restoreDriveFile = null
                viewModel.restoreEncryptedBackupFromDrive(state.selectedAccountKey, file.id, passphrase)
            }
        )
    }
}
