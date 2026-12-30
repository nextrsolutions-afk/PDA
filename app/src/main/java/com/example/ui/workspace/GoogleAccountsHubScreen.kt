package com.example.ui.workspace

import android.text.format.Formatter
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.integrations.WorkspaceOAuthScopeSelection
import com.example.core.security.EncryptedBackupCrypto
import com.example.data.local.entity.BackupRecordEntity
import com.example.data.local.entity.GoogleAccountEntity
import com.example.data.preferences.CloudStoragePolicy
import com.example.data.repository.BackupCategory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import com.example.R
import com.example.ui.components.PdaCard
import com.example.ui.components.PdaDestructiveButton
import com.example.ui.components.PdaEmptyState
import com.example.ui.components.PdaPrimaryButton
import com.example.ui.components.PdaSecondaryButton
import com.example.ui.components.PdaSectionHeader
import com.example.ui.components.PdaStatusChip
import com.example.ui.components.PdaSwitchRow
import com.example.ui.navigation.PdaRoute
import com.example.ui.theme.LocalPdaColors
import com.example.ui.theme.PdaSpacing
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GoogleAccountsHubScreen(
    viewModel: WorkspaceViewModel,
    onNavigate: (PdaRoute) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    var showConnectDialog by remember { mutableStateOf(false) }
    var reconnectTarget by remember { mutableStateOf<GoogleAccountEntity?>(null) }
    var disconnectTarget by remember { mutableStateOf<GoogleAccountEntity?>(null) }
    var revokeRemoteOnDisconnect by remember { mutableStateOf(true) }

    var showManualBackupDialog by remember { mutableStateOf(false) }
    var showScheduleDialog by remember { mutableStateOf(false) }
    var restoreRecordTarget by remember { mutableStateOf<BackupRecordEntity?>(null) }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("google_accounts_hub_screen"),
        contentPadding = PaddingValues(PdaSpacing.md),
        verticalArrangement = Arrangement.spacedBy(PdaSpacing.md)
    ) {
        // Overview & Quick Navigation Header
        item(key = "ws_hub_header") {
            com.example.ui.components.PdaHeaderSummaryCard(
                title = "Google Workspace",
                subtitle = "Multiple Gmail & Drive accounts, cloud-first files, and encrypted backups.",
                icon = Icons.Rounded.CloudDone,
                badgeLabel = "${state.accounts.size} linked"
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PdaPrimaryButton(
                        label = "Add Account",
                        icon = Icons.Rounded.Add,
                        onClick = {
                            reconnectTarget = null
                            showConnectDialog = true
                        },
                        modifier = Modifier.testTag("ws_add_account_button")
                    )
                    PdaSecondaryButton(
                        label = "Gmail Reader",
                        icon = Icons.Rounded.Email,
                        onClick = { onNavigate(PdaRoute.GmailWorkspace(state.selectedAccountKey)) },
                        modifier = Modifier.testTag("ws_open_gmail_button")
                    )
                    PdaSecondaryButton(
                        label = "Drive Storage",
                        icon = Icons.Rounded.Folder,
                        onClick = { onNavigate(PdaRoute.DriveWorkspace(state.selectedAccountKey)) },
                        modifier = Modifier.testTag("ws_open_drive_button")
                    )
                }

                state.statusMessage?.let { msg ->
                    Spacer(modifier = Modifier.height(PdaSpacing.sm))
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = PdaSpacing.sm, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = viewModel::clearStatusMessage) {
                                Text("Dismiss")
                            }
                        }
                    }
                    if (msg.contains("Security Center", ignoreCase = true)) {
                        Spacer(modifier = Modifier.height(6.dp))
                        PdaSecondaryButton(
                            label = "Open Security Center",
                            icon = Icons.Rounded.Security,
                            onClick = { onNavigate(PdaRoute.SecurityCenter) },
                            modifier = Modifier.testTag("ws_open_security_button")
                        )
                    }
                }
                if (state.isBusy) {
                    Spacer(modifier = Modifier.height(PdaSpacing.xs))
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        }

        // Connected Accounts Section
        item(key = "ws_accounts_header") {
            PdaSectionHeader(
                title = "Connected Accounts (${state.accounts.size})",
                subtitle = "Each account keeps isolated OAuth credentials in Android Keystore"
            )
        }

        if (state.accounts.isEmpty()) {
            item(key = "ws_no_accounts") {
                PdaEmptyState(
                    icon = Icons.Rounded.AccountCircle,
                    title = "No Google Workspace accounts connected yet.",
                    description = "PDA works offline and locally by default. Connect one or more Gmail / Google Drive accounts using your Google Cloud OAuth 2.0 Client ID (redirect URI: com.nextr.pda:/oauth2redirect).",
                    actionLabel = "Connect Account",
                    onAction = {
                        reconnectTarget = null
                        showConnectDialog = true
                    }
                )
            }
        } else {
            items(items = state.accounts, key = { it.accountKey }) { acct ->
                GoogleAccountCard(
                    account = acct,
                    isSelected = acct.accountKey == state.selectedAccountKey,
                    onSelectGmail = {
                        viewModel.selectAccount(acct.accountKey)
                        onNavigate(PdaRoute.GmailWorkspace(acct.accountKey))
                    },
                    onSelectDrive = {
                        viewModel.selectAccount(acct.accountKey)
                        onNavigate(PdaRoute.DriveWorkspace(acct.accountKey))
                    },
                    onSetDefault = { viewModel.setDefaultAccount(acct.accountKey) },
                    onRefresh = { viewModel.refreshAccountQuota(acct.accountKey) },
                    onReconnect = {
                        reconnectTarget = acct
                        showConnectDialog = true
                    },
                    onDisconnect = {
                        revokeRemoteOnDisconnect = true
                        disconnectTarget = acct
                    }
                )
            }
        }

        // Cloud-First Storage Policy
        item(key = "ws_storage_policy") {
            PdaCard {
                PdaSectionHeader(
                    title = "Cloud-First Storage Policy",
                    subtitle = "Local files are never deleted automatically; local cache release always verifies the remote Drive copy first."
                )
                Spacer(modifier = Modifier.height(PdaSpacing.xs))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    CloudStoragePolicy.entries.forEach { policy ->
                        val selected = state.preferences.cloudStoragePolicy == policy
                        Surface(
                            onClick = { viewModel.updateStoragePolicy(policy) },
                            shape = MaterialTheme.shapes.small,
                            color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f) else MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(
                                1.dp,
                                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("storage_policy_${policy.name.lowercase()}")
                        ) {
                            Column(modifier = Modifier.padding(PdaSpacing.sm)) {
                                Text(policy.label, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = policy.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }

        // Encrypted Backup & Scheduled Sync
        item(key = "ws_encrypted_backup") {
            val sched = state.preferences.scheduledBackup
            PdaCard {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Rounded.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Column(modifier = Modifier.weight(1f)) {
                        Text("End-to-End Encrypted Cloud Backup", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "AES-256-GCM encrypted with PBKDF2-HMAC-SHA256 from your recovery passphrase. Passphrase never leaves your phone.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(modifier = Modifier.height(PdaSpacing.sm))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PdaPrimaryButton(
                        label = "Backup Now",
                        icon = Icons.Rounded.CloudUpload,
                        enabled = state.accounts.isNotEmpty() && !state.isBusy,
                        onClick = { showManualBackupDialog = true },
                        modifier = Modifier.testTag("ws_backup_now_button")
                    )
                    PdaSecondaryButton(
                        label = if (sched.enabled) "Schedule: Every ${sched.frequencyHours}h" else "Configure Schedule",
                        icon = Icons.Rounded.Schedule,
                        onClick = { showScheduleDialog = true },
                        modifier = Modifier.testTag("ws_schedule_backup_button")
                    )
                }
                Spacer(modifier = Modifier.height(PdaSpacing.xs))
                Text(
                    text = "Scheduler status: ${sched.lastStatus}" +
                        if (sched.lastSuccessMillis > 0L) {
                            " • Last verified: ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(sched.lastSuccessMillis))}"
                        } else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Backup History
        item(key = "ws_backup_history_header") {
            PdaSectionHeader(
                title = "Cloud Backup History (${state.backupRecords.size})",
                subtitle = "Verified encrypted backups stored in Google Drive"
            )
        }

        if (state.backupRecords.isEmpty()) {
            item(key = "ws_no_backups") {
                PdaCard {
                    Text(
                        text = "No Drive backup runs recorded yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            items(items = state.backupRecords.take(20), key = { it.id }) { rec ->
                PdaCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(PdaSpacing.sm)
                    ) {
                        com.example.ui.components.PdaIconBadge(
                            icon = Icons.Rounded.CloudDone,
                            containerColor = if (rec.status == "COMPLETED") {
                                LocalPdaColors.current.successContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            contentColor = if (rec.status == "COMPLETED") {
                                LocalPdaColors.current.success
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(rec.fileName, style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "${rec.status} • ${Formatter.formatShortFileSize(context, rec.sizeBytes)} • SHA ${rec.sha256Hex.take(10)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "Categories: ${rec.categoriesCsv}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (rec.driveFileId.isNotBlank() && rec.status == "COMPLETED") {
                            PdaSecondaryButton(
                                label = "Restore",
                                icon = Icons.Rounded.Restore,
                                onClick = { restoreRecordTarget = rec },
                                modifier = Modifier.testTag("ws_restore_backup_${rec.id}")
                            )
                        }
                    }
                }
            }
        }
    }

    if (showConnectDialog) {
        ConnectGoogleAccountDialog(
            initialClientId = state.preferences.workspaceOAuthClientId,
            reconnectAccount = reconnectTarget,
            onDismiss = { showConnectDialog = false },
            onStartOAuth = { clientId, scopes ->
                showConnectDialog = false
                viewModel.startAddOrReconnectAccount(
                    context = context,
                    clientId = clientId,
                    scopeSelection = scopes,
                    loginHintEmail = reconnectTarget?.email.orEmpty(),
                    targetAccountKey = reconnectTarget?.accountKey.orEmpty()
                )
            }
        )
    }

    disconnectTarget?.let { acct ->
        AlertDialog(
            onDismissRequest = { disconnectTarget = null },
            title = { Text("Disconnect ${acct.email}?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("This removes OAuth credentials for ${acct.email} from Android Keystore without affecting other connected Google accounts.")
                    PdaSwitchRow(
                        title = "Revoke OAuth token on Google servers too",
                        checked = revokeRemoteOnDisconnect,
                        onCheckedChange = { revokeRemoteOnDisconnect = it }
                    )
                }
            },
            confirmButton = {
                PdaDestructiveButton(
                    label = "Disconnect",
                    icon = Icons.Rounded.DeleteOutline,
                    onClick = {
                        viewModel.disconnectAccount(acct.accountKey, revokeRemoteOnDisconnect)
                        disconnectTarget = null
                    },
                    modifier = Modifier.testTag("confirm_disconnect_google_account")
                )
            },
            dismissButton = {
                TextButton(onClick = { disconnectTarget = null }) { Text("Cancel") }
            }
        )
    }

    if (showManualBackupDialog) {
        RunEncryptedBackupDialog(
            accounts = state.accounts,
            initialAccountKey = state.selectedAccountKey,
            onDismiss = { showManualBackupDialog = false },
            onConfirm = { acctKey, passphrase, cats, folderId ->
                showManualBackupDialog = false
                viewModel.runEncryptedBackupNow(acctKey, passphrase, cats, folderId)
            }
        )
    }

    if (showScheduleDialog) {
        ScheduleBackupDialog(
            accounts = state.accounts,
            current = state.preferences.scheduledBackup,
            defaultAccountKey = state.selectedAccountKey,
            onDismiss = { showScheduleDialog = false },
            onSave = { config, cachedPassphrase ->
                showScheduleDialog = false
                viewModel.configureScheduledBackup(context, config, cachedPassphrase)
            }
        )
    }

    restoreRecordTarget?.let { rec ->
        RestoreEncryptedBackupDialog(
            fileName = rec.fileName,
            onDismiss = { restoreRecordTarget = null },
            onRestore = { passphrase ->
                restoreRecordTarget = null
                viewModel.restoreEncryptedBackupFromDrive(rec.accountKey, rec.driveFileId, passphrase)
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GoogleAccountCard(
    account: GoogleAccountEntity,
    isSelected: Boolean,
    onSelectGmail: () -> Unit,
    onSelectDrive: () -> Unit,
    onSetDefault: () -> Unit,
    onRefresh: () -> Unit,
    onReconnect: () -> Unit,
    onDisconnect: () -> Unit
) {
    val context = LocalContext.current
    val pdaColors = LocalPdaColors.current
    val initial = account.displayName.ifBlank { account.email }.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "G"
    PdaCard(
        containerColor = if (isSelected) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainerLow,
        borderColor = if (isSelected) pdaColors.glassBorder else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.68f)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                MaterialTheme.colorScheme.primary,
                                MaterialTheme.colorScheme.tertiary
                            )
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = initial,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onPrimary
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = account.displayName.ifBlank { account.email },
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = account.email,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (account.isDefault) {
                PdaStatusChip(
                    label = "Default",
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
            } else {
                PdaStatusChip(
                    label = account.status,
                    containerColor = if (account.status == "CONNECTED") MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.errorContainer,
                    contentColor = if (account.status == "CONNECTED") MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onErrorContainer
                )
            }
            IconButton(
                onClick = onRefresh,
                modifier = Modifier.minimumInteractiveComponentSize()
            ) {
                Icon(Icons.Rounded.Refresh, contentDescription = "Refresh quota for ${account.email}")
            }
        }

        if (account.storageQuotaTotalBytes > 0L) {
            Spacer(modifier = Modifier.height(8.dp))
            val frac = (account.storageQuotaUsedBytes.toFloat() / account.storageQuotaTotalBytes.toFloat()).coerceIn(0f, 1f)
            LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Drive Quota: ${Formatter.formatShortFileSize(context, account.storageQuotaUsedBytes)} / ${Formatter.formatShortFileSize(context, account.storageQuotaTotalBytes)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        if (account.lastError.isNotBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = account.lastError,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error
            )
        }

        Spacer(modifier = Modifier.height(8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            PdaSecondaryButton(label = "Gmail", icon = Icons.Rounded.Email, onClick = onSelectGmail)
            PdaSecondaryButton(label = "Drive", icon = Icons.Rounded.Folder, onClick = onSelectDrive)
            if (!account.isDefault) {
                PdaSecondaryButton(label = "Set Default", icon = Icons.Rounded.CheckCircle, onClick = onSetDefault)
            }
            if (account.status != "CONNECTED") {
                PdaSecondaryButton(label = "Reconnect", icon = Icons.Rounded.Refresh, onClick = onReconnect)
            }
            PdaDestructiveButton(label = "Disconnect", icon = Icons.Rounded.DeleteOutline, onClick = onDisconnect)
        }
    }
}

@Composable
private fun ConnectGoogleAccountDialog(
    initialClientId: String,
    reconnectAccount: GoogleAccountEntity?,
    onDismiss: () -> Unit,
    onStartOAuth: (String, WorkspaceOAuthScopeSelection) -> Unit
) {
    var clientId by remember { mutableStateOf(reconnectAccount?.clientId?.ifBlank { initialClientId } ?: initialClientId) }
    var gmailRead by remember { mutableStateOf(true) }
    var driveRead by remember { mutableStateOf(true) }
    var driveWrite by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (reconnectAccount != null) "Reconnect ${reconnectAccount.email}" else "Connect Google Account (OAuth 2.0 PKCE)"
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Uses OAuth 2.0 PKCE with redirect URI com.nextr.pda:/oauth2redirect. Least-privilege scopes:",
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedTextField(
                    value = clientId,
                    onValueChange = { clientId = it },
                    label = { Text("Google OAuth 2.0 Client ID") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ws_oauth_client_id_input")
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = gmailRead, onCheckedChange = { gmailRead = it })
                    Text("Gmail Read-Only (gmail.readonly)", style = MaterialTheme.typography.bodySmall)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = driveRead, onCheckedChange = { driveRead = it })
                    Text("Drive Read-Only (drive.readonly)", style = MaterialTheme.typography.bodySmall)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = driveWrite, onCheckedChange = { driveWrite = it })
                    Text("Drive Uploads & Backups (drive.file)", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            PdaPrimaryButton(
                label = "Authorize",
                icon = Icons.Rounded.CloudDone,
                enabled = clientId.isNotBlank() && (gmailRead || driveRead || driveWrite),
                onClick = {
                    onStartOAuth(
                        clientId,
                        WorkspaceOAuthScopeSelection(
                            includeGmailRead = gmailRead,
                            includeDriveRead = driveRead,
                            includeDriveFileWrite = driveWrite
                        )
                    )
                },
                modifier = Modifier.testTag("ws_start_oauth_confirm")
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RunEncryptedBackupDialog(
    accounts: List<GoogleAccountEntity>,
    initialAccountKey: String,
    onDismiss: () -> Unit,
    onConfirm: (String, String, Set<BackupCategory>, String) -> Unit
) {
    var selectedAccount by remember { mutableStateOf(initialAccountKey.ifBlank { accounts.firstOrNull()?.accountKey.orEmpty() }) }
    var passphrase by remember { mutableStateOf("") }
    var folderId by remember { mutableStateOf("root") }
    var selectedCategories by remember { mutableStateOf(BackupCategory.allSet()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Encrypted Backup to Google Drive") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Select destination account & categories:", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    accounts.forEach { a ->
                        FilterChip(
                            selected = selectedAccount == a.accountKey,
                            onClick = { selectedAccount = a.accountKey },
                            label = { Text(a.email, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        )
                    }
                }
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    label = { Text("Recovery Passphrase (min ${EncryptedBackupCrypto.MIN_PASSPHRASE_LENGTH} chars)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = folderId,
                    onValueChange = { folderId = it },
                    label = { Text("Drive Folder ID (root or folder ID)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                HorizontalDivider()
                Text("Categories (${selectedCategories.size}/${BackupCategory.entries.size}):", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    BackupCategory.entries.forEach { cat ->
                        val active = cat in selectedCategories
                        FilterChip(
                            selected = active,
                            onClick = {
                                selectedCategories = if (active) selectedCategories - cat else selectedCategories + cat
                            },
                            label = { Text(cat.key, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            PdaPrimaryButton(
                label = "Encrypt & Upload",
                icon = Icons.Rounded.Backup,
                enabled = selectedAccount.isNotBlank() &&
                    passphrase.length >= EncryptedBackupCrypto.MIN_PASSPHRASE_LENGTH &&
                    selectedCategories.isNotEmpty(),
                onClick = { onConfirm(selectedAccount, passphrase, selectedCategories, folderId) }
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScheduleBackupDialog(
    accounts: List<GoogleAccountEntity>,
    current: com.example.data.preferences.ScheduledBackupConfig,
    defaultAccountKey: String,
    onDismiss: () -> Unit,
    onSave: (com.example.data.preferences.ScheduledBackupConfig, String) -> Unit
) {
    var enabled by remember { mutableStateOf(current.enabled) }
    var accountKey by remember { mutableStateOf(current.accountKey.ifBlank { defaultAccountKey }) }
    var freqHours by remember { mutableIntStateOf(current.frequencyHours) }
    var wifiOnly by remember { mutableStateOf(current.wifiOnly) }
    var retention by remember { mutableIntStateOf(current.retentionCount.coerceIn(1, 30)) }
    var passphrase by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Scheduled Encrypted Cloud Backup") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PdaSwitchRow("Enable Automatic WorkManager Backups", enabled, { enabled = it })
                PdaSwitchRow("Upload on Wi-Fi / Unmetered Only", wifiOnly, { wifiOnly = it })
                if (accounts.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        accounts.forEach { a ->
                            FilterChip(
                                selected = accountKey == a.accountKey,
                                onClick = { accountKey = a.accountKey },
                                label = { Text(a.email, maxLines = 1) }
                            )
                        }
                    }
                }
                Text("Frequency:", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(12 to "12h", 24 to "Daily", 72 to "3 Days", 168 to "Weekly").forEach { (h, label) ->
                        FilterChip(selected = freqHours == h, onClick = { freqHours = h }, label = { Text(label) })
                    }
                }
                Text("Keep latest verified backups: $retention", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(3, 5, 10, 20).forEach { r ->
                        FilterChip(selected = retention == r, onClick = { retention = r }, label = { Text("$r") })
                    }
                }
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    label = { Text("Scheduled Backup Passphrase (stored locally in Keystore)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            PdaPrimaryButton(
                label = "Save Schedule",
                icon = Icons.Rounded.Schedule,
                onClick = {
                    onSave(
                        current.copy(
                            enabled = enabled,
                            accountKey = accountKey,
                            frequencyHours = freqHours,
                            wifiOnly = wifiOnly,
                            retentionCount = retention
                        ),
                        passphrase
                    )
                }
            )
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun RestoreEncryptedBackupDialog(
    fileName: String,
    onDismiss: () -> Unit,
    onRestore: (String) -> Unit
) {
    var passphrase by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Decrypt & Restore Backup") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("File: $fileName", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium))
                Text(
                    "Enter your recovery passphrase. Existing records with different keys will be preserved via safe merge.",
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    label = { Text("Recovery Passphrase") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            PdaPrimaryButton(
                label = "Verify & Restore",
                icon = Icons.Rounded.Restore,
                enabled = passphrase.isNotBlank(),
                onClick = { onRestore(passphrase) }
            )
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
