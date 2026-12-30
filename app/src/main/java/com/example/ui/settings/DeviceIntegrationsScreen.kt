package com.example.ui.settings

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Launch
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.device.DeviceAppInfo
import com.example.core.device.DeviceContactInfo
import com.example.core.device.DeviceIntegrationManager
import com.example.core.integrations.DriveFileEntry
import com.example.core.integrations.ExternalConnectorService
import com.example.core.integrations.IntegrationPluginDescriptor
import com.example.core.integrations.OAuthCallbackBus
import com.example.core.integrations.UniversalPluginRegistry
import com.example.data.local.entity.ExternalIntegrationEntity
import com.example.data.local.entity.IntegrationKind
import com.example.ui.components.PdaCard
import com.example.ui.components.PdaConfirmDialog
import com.example.ui.components.PdaEmptyState
import com.example.ui.components.PdaPrimaryButton
import com.example.ui.components.PdaSecondaryButton
import com.example.ui.components.PdaSectionHeader
import com.example.ui.components.PdaStatusChip
import com.example.ui.components.PdaStatusDot
import com.example.ui.navigation.PdaRoute
import com.example.ui.theme.LocalPdaColors
import com.example.ui.theme.PdaSpacing

private enum class IntegrationCategoryFilter(val label: String) {
    ALL("All"),
    CLOUD("Cloud & APIs"),
    WORKSPACE("Workspace"),
    PERMISSIONS("Permissions"),
    DEVICE("Device Tools")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DeviceIntegrationsScreen(
    deviceManager: DeviceIntegrationManager,
    settingsViewModel: KnowledgeAndSettingsViewModel? = null,
    onNavigate: ((PdaRoute) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val settingsState = settingsViewModel?.uiState?.collectAsStateWithLifecycle()?.value
    val pendingOAuthRedirect by OAuthCallbackBus.pendingRedirectUri.collectAsStateWithLifecycle()
    LaunchedEffect(pendingOAuthRedirect, settingsViewModel) {
        val uri = pendingOAuthRedirect
        if (uri != null && settingsViewModel != null) {
            settingsViewModel.handleOAuthRedirectUri(uri)
        }
    }
    var categoryFilter by remember { mutableStateOf(IntegrationCategoryFilter.ALL) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var contactQuery by remember { mutableStateOf("") }
    var contactResults by remember { mutableStateOf<List<DeviceContactInfo>>(emptyList()) }
    var contactMessage by remember { mutableStateOf<String?>(null) }
    var locationText by remember { mutableStateOf<String?>(null) }
    var appFilter by remember { mutableStateOf("") }
    var confirmLaunchApp by remember { mutableStateOf<DeviceAppInfo?>(null) }
    var disconnectTarget by remember { mutableStateOf<ExternalIntegrationEntity?>(null) }
    var oauthPromptTarget by remember { mutableStateOf<ExternalIntegrationEntity?>(null) }

    var draftRecipient by remember { mutableStateOf("") }
    var draftSubject by remember { mutableStateOf("") }
    var draftBody by remember { mutableStateOf("") }
    var draftMessageStatus by remember { mutableStateOf<String?>(null) }

    var showAddConnector by remember { mutableStateOf(false) }
    var connectorSeed by remember { mutableStateOf<IntegrationPluginDescriptor?>(null) }
    var driveQuery by remember { mutableStateOf("") }
    var activeDriveIntegration by remember { mutableStateOf<ExternalIntegrationEntity?>(null) }
    var restoreDriveTarget by remember { mutableStateOf<Pair<ExternalIntegrationEntity, DriveFileEntry>?>(null) }

    val apps = remember(refreshTick, appFilter) {
        val all = deviceManager.getLaunchableApps()
        if (appFilter.isBlank()) all.take(12)
        else all.filter { it.label.contains(appFilter, ignoreCase = true) }.take(12)
    }

    val singlePermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ -> refreshTick++ }

    val permissionItems = remember(refreshTick) {
        buildList {
            add("Microphone (Voice Input)" to Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add("Notifications (Reminders)" to Manifest.permission.POST_NOTIFICATIONS)
            }
            add("SMS Dispatch (Queued Messages)" to Manifest.permission.SEND_SMS)
            add("Calendar Read" to Manifest.permission.READ_CALENDAR)
            add("Calendar Write" to Manifest.permission.WRITE_CALENDAR)
            add("Contacts Lookup" to Manifest.permission.READ_CONTACTS)
            add("Coarse Location" to Manifest.permission.ACCESS_COARSE_LOCATION)
        }
    }

    val connectedCount = settingsState?.integrations?.count { it.isConnected } ?: 0
    val grantedPermCount = permissionItems.count { deviceManager.hasPermission(it.second) }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("integrations_screen"),
        contentPadding = PaddingValues(PdaSpacing.md),
        verticalArrangement = Arrangement.spacedBy(PdaSpacing.md)
    ) {
        item(key = "int_summary") {
            Column(verticalArrangement = Arrangement.spacedBy(PdaSpacing.sm)) {
                com.example.ui.components.PdaHeaderSummaryCard(
                    title = "Integrations",
                    subtitle = "Connect cloud services, Google Workspace, and local Android capabilities.",
                    icon = Icons.Rounded.Hub,
                    badgeLabel = "$connectedCount active"
                ) {
                    if (onNavigate != null) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            PdaPrimaryButton(
                                label = "Google Workspace",
                                onClick = { onNavigate(PdaRoute.GoogleAccountsHub) },
                                modifier = Modifier.testTag("integrations_open_google_workspace")
                            )
                            PdaSecondaryButton(
                                label = "Gmail",
                                onClick = { onNavigate(PdaRoute.GmailWorkspace()) },
                                modifier = Modifier.testTag("integrations_open_gmail_workspace")
                            )
                            PdaSecondaryButton(
                                label = "Drive",
                                onClick = { onNavigate(PdaRoute.DriveWorkspace()) },
                                modifier = Modifier.testTag("integrations_open_drive_workspace")
                            )
                            PdaSecondaryButton(
                                label = "Message Queue",
                                onClick = { onNavigate(PdaRoute.OfflineMessageQueue) }
                            )
                            PdaSecondaryButton(
                                label = "Phone Control",
                                onClick = { onNavigate(PdaRoute.PhoneControl) }
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(PdaSpacing.xs)
                ) {
                    com.example.ui.components.PdaMetricTile(
                        label = "Connectors",
                        value = connectedCount.toString(),
                        modifier = Modifier.weight(1f)
                    )
                    com.example.ui.components.PdaMetricTile(
                        label = "Permissions",
                        value = "$grantedPermCount/${permissionItems.size}",
                        modifier = Modifier.weight(1f)
                    )
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(IntegrationCategoryFilter.entries) { filter ->
                        FilterChip(
                            selected = categoryFilter == filter,
                            onClick = { categoryFilter = filter },
                            shape = androidx.compose.foundation.shape.CircleShape,
                            label = { Text(filter.label) },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("integration_filter_${filter.name.lowercase()}")
                        )
                    }
                }
            }
        }

        if (categoryFilter == IntegrationCategoryFilter.ALL || categoryFilter == IntegrationCategoryFilter.CLOUD) {
            if (settingsViewModel != null && settingsState != null) {
                item(key = "connected_services_card") {
                    PdaCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            PdaSectionHeader(
                                title = "Connected Services (${settingsState.integrations.size})",
                                subtitle = "GitHub, Telegram, WhatsApp Cloud, YouTube, Webhooks & Workspace",
                                modifier = Modifier.weight(1f)
                            )
                            PdaPrimaryButton(
                                label = "Connect",
                                icon = Icons.Rounded.Add,
                                onClick = {
                                    connectorSeed = null
                                    showAddConnector = true
                                },
                                modifier = Modifier.testTag("add_integration_button")
                            )
                        }
                        settingsState.integrationMessage?.let { msg ->
                            val isLocked = msg.contains("Security Center", ignoreCase = true)
                            Spacer(modifier = Modifier.height(6.dp))
                            PdaStatusChip(
                                label = msg,
                                containerColor = if (isLocked) {
                                    MaterialTheme.colorScheme.errorContainer
                                } else {
                                    MaterialTheme.colorScheme.primaryContainer
                                },
                                contentColor = if (isLocked) {
                                    MaterialTheme.colorScheme.onErrorContainer
                                } else {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                }
                            )
                            if (isLocked && onNavigate != null) {
                                Spacer(modifier = Modifier.height(6.dp))
                                PdaSecondaryButton(
                                    label = "Open Security Center",
                                    icon = Icons.Rounded.Security,
                                    onClick = { onNavigate(PdaRoute.SecurityCenter) },
                                    modifier = Modifier.testTag("integrations_open_security_center_button")
                                )
                            }
                        }
                        if (settingsState.integrationPayloadPreview.isNotBlank()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            PdaCard(containerColor = MaterialTheme.colorScheme.surface) {
                                Text("Latest API Response Preview", style = MaterialTheme.typography.labelLarge)
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = settingsState.integrationPayloadPreview,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        if (settingsState.integrations.isEmpty()) {
                            Spacer(modifier = Modifier.height(PdaSpacing.xs))
                            PdaEmptyState(
                                icon = Icons.Rounded.Extension,
                                title = "No cloud services connected",
                                description = "Connect GitHub, Telegram, WhatsApp Cloud, YouTube, Google Workspace, or an HTTPS webhook.",
                                actionLabel = "Add Service",
                                onAction = { showAddConnector = true }
                            )
                        } else {
                            settingsState.integrations.forEach { integ ->
                                Spacer(modifier = Modifier.height(8.dp))
                                PdaCard(containerColor = MaterialTheme.colorScheme.surface) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            PdaStatusDot(active = integ.isConnected)
                                            Column {
                                                Text("${integ.name} (${integ.integrationType})", style = MaterialTheme.typography.titleSmall)
                                                Text(
                                                    text = integ.lastStatusMessage.ifBlank { integ.accountIdentifier.ifBlank { integ.baseUrl } },
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            if (integ.connectionStatus.isNotBlank()) {
                                                PdaStatusChip(
                                                    label = integ.connectionStatus,
                                                    containerColor = if (integ.isConnected) {
                                                        LocalPdaColors.current.successContainer
                                                    } else {
                                                        MaterialTheme.colorScheme.surfaceVariant
                                                    },
                                                    contentColor = if (integ.isConnected) {
                                                        LocalPdaColors.current.success
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurfaceVariant
                                                    }
                                                )
                                            }
                                            IconButton(
                                                onClick = { disconnectTarget = integ },
                                                modifier = Modifier.minimumInteractiveComponentSize()
                                            ) {
                                                Icon(
                                                    Icons.Rounded.DeleteOutline,
                                                    contentDescription = "Disconnect ${integ.name}",
                                                    tint = MaterialTheme.colorScheme.error
                                                )
                                            }
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(6.dp))
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        OutlinedButton(
                                            onClick = { settingsViewModel.testIntegration(integ) },
                                            modifier = Modifier.minimumInteractiveComponentSize()
                                        ) { Text("Test") }
                                        when (integ.integrationType) {
                                            IntegrationKind.GITHUB_REST.name -> {
                                                OutlinedButton(
                                                    onClick = { settingsViewModel.fetchGithubRepos(integ) },
                                                    modifier = Modifier.minimumInteractiveComponentSize()
                                                ) { Text("Fetch Repos") }
                                            }
                                            IntegrationKind.TELEGRAM_BOT.name -> {
                                                OutlinedButton(
                                                    onClick = { settingsViewModel.runConnectorAction(integ) },
                                                    modifier = Modifier.minimumInteractiveComponentSize()
                                                ) { Text("Get Updates") }
                                            }
                                            IntegrationKind.YOUTUBE_API.name -> {
                                                OutlinedButton(
                                                    onClick = { settingsViewModel.runConnectorAction(integ) },
                                                    modifier = Modifier.minimumInteractiveComponentSize()
                                                ) { Text("Search Videos") }
                                            }
                                            IntegrationKind.GMAIL_API.name,
                                            IntegrationKind.GOOGLE_CALENDAR.name,
                                            IntegrationKind.GOOGLE_DRIVE.name,
                                            IntegrationKind.GOOGLE_TASKS.name -> {
                                                OutlinedButton(
                                                    onClick = { oauthPromptTarget = integ },
                                                    modifier = Modifier.minimumInteractiveComponentSize()
                                                ) { Text("OAuth Sign-In") }
                                                OutlinedButton(
                                                    onClick = { settingsViewModel.runConnectorAction(integ) },
                                                    modifier = Modifier.minimumInteractiveComponentSize()
                                                ) { Text("Sync Data") }
                                                if (integ.isConnected || integ.secretSlot.isNotBlank()) {
                                                    OutlinedButton(
                                                        onClick = { settingsViewModel.revokeIntegration(integ) },
                                                        modifier = Modifier.minimumInteractiveComponentSize()
                                                    ) { Text("Revoke") }
                                                }
                                                if (integ.integrationType == IntegrationKind.GOOGLE_DRIVE.name) {
                                                    OutlinedButton(
                                                        onClick = {
                                                            activeDriveIntegration = integ
                                                            settingsViewModel.browseDriveFiles(integ, driveQuery)
                                                        },
                                                        modifier = Modifier.minimumInteractiveComponentSize()
                                                    ) { Text("Browse Files") }
                                                    OutlinedButton(
                                                        onClick = {
                                                            activeDriveIntegration = integ
                                                            settingsViewModel.uploadPdaBackupToDrive(integ)
                                                        },
                                                        modifier = Modifier.minimumInteractiveComponentSize()
                                                    ) { Text("Backup Now") }
                                                }
                                            }
                                            IntegrationKind.WHATSAPP_CLOUD.name -> {
                                                OutlinedButton(
                                                    onClick = { settingsViewModel.runConnectorAction(integ) },
                                                    modifier = Modifier.minimumInteractiveComponentSize()
                                                ) { Text("Verify Node") }
                                            }
                                            else -> {
                                                OutlinedButton(
                                                    onClick = { settingsViewModel.sendTestWebhook(integ) },
                                                    modifier = Modifier.minimumInteractiveComponentSize()
                                                ) { Text("Send Ping") }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        if (settingsState.githubRepos.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text("Recent GitHub Repositories", style = MaterialTheme.typography.labelLarge)
                            settingsState.githubRepos.take(5).forEach { repo ->
                                Text(
                                    text = "• ${repo.name} (${repo.language}, ★${repo.stars})",
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(top = 2.dp)
                                )
                            }
                        }
                        val resolvedDriveIntegration = activeDriveIntegration
                            ?: settingsState.integrations.firstOrNull { it.integrationType == IntegrationKind.GOOGLE_DRIVE.name }
                        if (resolvedDriveIntegration != null && (settingsState.driveLoading || settingsState.driveFiles.isNotEmpty() || settingsState.drivePreviewText.isNotBlank())) {
                            Spacer(modifier = Modifier.height(10.dp))
                            PdaCard(containerColor = MaterialTheme.colorScheme.surface) {
                                PdaSectionHeader(
                                    title = "Google Drive Files (Optional)",
                                    subtitle = if (settingsState.driveLoading) "Syncing with Google Drive..." else "${settingsState.driveFiles.size} file(s) • Import to Knowledge or restore backup"
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    OutlinedTextField(
                                        value = driveQuery,
                                        onValueChange = { driveQuery = it },
                                        label = { Text("Search Drive file name") },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f)
                                    )
                                    OutlinedButton(
                                        onClick = { settingsViewModel.browseDriveFiles(resolvedDriveIntegration, driveQuery) },
                                        modifier = Modifier.minimumInteractiveComponentSize()
                                    ) { Text("Search") }
                                }
                                settingsState.driveFiles.take(10).forEach { file ->
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(file.name, style = MaterialTheme.typography.titleSmall)
                                            val kb = if (file.sizeBytes > 0L) " • ${(file.sizeBytes / 1024L).coerceAtLeast(1L)} KB" else ""
                                            Text(
                                                text = "${file.mimeType}$kb",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            OutlinedButton(
                                                onClick = { settingsViewModel.importDriveFileToKnowledge(resolvedDriveIntegration, file) },
                                                modifier = Modifier.minimumInteractiveComponentSize()
                                            ) { Text("Import") }
                                            if (file.mimeType.contains("json", ignoreCase = true) || file.name.endsWith(".json", ignoreCase = true)) {
                                                OutlinedButton(
                                                    onClick = { restoreDriveTarget = resolvedDriveIntegration to file },
                                                    modifier = Modifier.minimumInteractiveComponentSize()
                                                ) { Text("Restore") }
                                            }
                                        }
                                    }
                                }
                                if (settingsState.drivePreviewText.isNotBlank()) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text("Preview: ${settingsState.drivePreviewTitle}", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                                        TextButton(onClick = { settingsViewModel.clearDrivePreview() }) { Text("Close") }
                                    }
                                    Text(
                                        text = settingsState.drivePreviewText,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (categoryFilter == IntegrationCategoryFilter.ALL || categoryFilter == IntegrationCategoryFilter.CLOUD) {
            item(key = "universal_plugin_catalog") {
                PdaCard {
                    PdaSectionHeader(
                        title = "Universal Integration Plugin Catalog",
                        subtitle = "Standardized adapters with real auth, scopes & docs"
                    )
                    Spacer(modifier = Modifier.height(PdaSpacing.xs))
                    UniversalPluginRegistry.catalog.forEach { plugin ->
                        PdaCard(
                            containerColor = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.padding(bottom = 8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("${plugin.displayName} (v${plugin.pluginVersion})", style = MaterialTheme.typography.titleSmall)
                                    Text("${plugin.category} • ${plugin.authMethodLabel}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                }
                                PdaStatusChip(
                                    label = if (plugin.supportsDirectApiKey) "API Key / Token" else "OAuth / Handoff",
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(plugin.setupNotes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(modifier = Modifier.height(6.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (settingsViewModel != null) {
                                    OutlinedButton(onClick = {
                                        connectorSeed = plugin
                                        showAddConnector = true
                                    }) { Text("Configure") }
                                }
                                OutlinedButton(onClick = {
                                    deviceManager.openExternalUrl(plugin.documentationUrl)
                                }) { Text("Docs") }
                            }
                        }
                    }
                }
            }
        }

        if (categoryFilter == IntegrationCategoryFilter.ALL || categoryFilter == IntegrationCategoryFilter.WORKSPACE) {
            item(key = "workspace_shortcuts") {
                PdaCard {
                    PdaSectionHeader(
                        title = "Available Workspace Apps",
                        subtitle = "Quick handoff to Google Workspace"
                    )
                    Spacer(modifier = Modifier.height(PdaSpacing.xs))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AssistChip(
                            onClick = { deviceManager.openGoogleAppShortcut("com.google.android.calendar", "https://calendar.google.com", "Google Calendar") },
                            label = { Text("Google Calendar") },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        )
                        AssistChip(
                            onClick = { deviceManager.openGoogleAppShortcut("com.google.android.gm", "https://mail.google.com", "Gmail") },
                            label = { Text("Gmail") },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        )
                        AssistChip(
                            onClick = { deviceManager.openGoogleAppShortcut("com.google.android.apps.docs", "https://drive.google.com", "Google Drive") },
                            label = { Text("Google Drive") },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        )
                    }
                }
            }

            item(key = "draft_composer_card") {
                PdaCard {
                    PdaSectionHeader(
                        title = "Email & SMS Draft Composer",
                        subtitle = "Prepares a draft in your chosen app — never auto-sends"
                    )
                    Spacer(modifier = Modifier.height(PdaSpacing.xs))
                    OutlinedTextField(
                        value = draftRecipient,
                        onValueChange = { draftRecipient = it },
                        label = { Text("Recipient email or phone") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = draftSubject,
                        onValueChange = { draftSubject = it },
                        label = { Text("Subject (Email)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = draftBody,
                        onValueChange = { draftBody = it },
                        label = { Text("Message body") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PdaPrimaryButton(
                            label = "Email Draft",
                            icon = Icons.Rounded.Email,
                            onClick = {
                                draftMessageStatus = deviceManager.prepareEmailDraft(draftRecipient, draftSubject, draftBody)
                                    .fold({ it }, { it.message })
                            },
                            enabled = draftRecipient.isNotBlank()
                        )
                        PdaSecondaryButton(
                            label = "SMS Draft",
                            icon = Icons.Rounded.Sms,
                            onClick = {
                                draftMessageStatus = deviceManager.prepareSmsDraft(draftRecipient, draftBody)
                                    .fold({ it }, { it.message })
                            },
                            enabled = draftRecipient.isNotBlank()
                        )
                    }
                    draftMessageStatus?.let {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }

        if (categoryFilter == IntegrationCategoryFilter.ALL || categoryFilter == IntegrationCategoryFilter.PERMISSIONS) {
            item(key = "perm_card") {
                PdaCard {
                    PdaSectionHeader(
                        title = "Manage Permissions",
                        actionLabel = "System Settings",
                        onActionClick = { deviceManager.openAppPermissionsSettings() }
                    )
                    Spacer(modifier = Modifier.height(PdaSpacing.xs))
                    permissionItems.forEach { (label, perm) ->
                        val granted = deviceManager.hasPermission(perm)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            if (granted) {
                                PdaStatusChip(
                                    label = "Granted",
                                    containerColor = LocalPdaColors.current.successContainer,
                                    contentColor = LocalPdaColors.current.success
                                )
                            } else {
                                OutlinedButton(
                                    onClick = { singlePermLauncher.launch(perm) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) { Text("Grant") }
                            }
                        }
                    }
                }
            }
        }

        if (categoryFilter == IntegrationCategoryFilter.ALL || categoryFilter == IntegrationCategoryFilter.DEVICE) {
            item(key = "contacts_card") {
                PdaCard {
                    PdaSectionHeader(title = "Contacts Lookup (Read-Only)")
                    Spacer(modifier = Modifier.height(PdaSpacing.xs))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PdaSpacing.xs)) {
                        OutlinedTextField(
                            value = contactQuery,
                            onValueChange = { contactQuery = it },
                            label = { Text("Search contact name") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        PdaPrimaryButton(
                            label = "Find",
                            icon = Icons.Rounded.Contacts,
                            onClick = {
                                if (!deviceManager.hasPermission(Manifest.permission.READ_CONTACTS)) {
                                    singlePermLauncher.launch(Manifest.permission.READ_CONTACTS)
                                } else {
                                    deviceManager.lookupContacts(contactQuery).fold(
                                        onSuccess = {
                                            contactResults = it
                                            contactMessage = if (it.isEmpty()) "No matching contacts." else null
                                        },
                                        onFailure = { contactMessage = it.message }
                                    )
                                }
                            }
                        )
                    }
                    contactMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    contactResults.forEach { c ->
                        Text("${c.name}: ${c.phone}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }

            item(key = "location_share_card") {
                PdaCard {
                    PdaSectionHeader(title = "Location & System Actions")
                    Spacer(modifier = Modifier.height(PdaSpacing.xs))
                    Row(horizontalArrangement = Arrangement.spacedBy(PdaSpacing.xs)) {
                        PdaSecondaryButton(
                            label = "Check Location",
                            icon = Icons.Rounded.LocationOn,
                            onClick = {
                                if (!deviceManager.hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)) {
                                    singlePermLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                                } else {
                                    locationText = deviceManager.getLastKnownCoarseLocation().fold(
                                        onSuccess = { (lat, lon) -> "Coarse Location: %.4f, %.4f".format(lat, lon) },
                                        onFailure = { it.message ?: "Location unavailable" }
                                    )
                                }
                            }
                        )
                        PdaSecondaryButton(
                            label = "Share Sheet",
                            icon = Icons.Rounded.Share,
                            onClick = {
                                deviceManager.shareText("PDA Summary", "Shared from PDA — Personal Digital Assistant")
                            }
                        )
                    }
                    locationText?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
                    Spacer(modifier = Modifier.height(PdaSpacing.xs))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("wifi" to "Wi-Fi", "bluetooth" to "Bluetooth", "notifications" to "Notifications", "location" to "Location", "date" to "Date & Time").forEach { (key, label) ->
                            AssistChip(
                                onClick = { deviceManager.openDeviceSettings(key) },
                                label = { Text(label) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            )
                        }
                    }
                }
            }

            item(key = "app_launcher_header") {
                PdaCard {
                    PdaSectionHeader(title = "App Launcher", subtitle = "Tap an app to confirm and launch")
                    Spacer(modifier = Modifier.height(PdaSpacing.xs))
                    OutlinedTextField(
                        value = appFilter,
                        onValueChange = { appFilter = it },
                        label = { Text("Filter installed apps...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            items(items = apps, key = { it.packageName }) { app ->
                PdaCard(onClick = { confirmLaunchApp = app }) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(app.label, style = MaterialTheme.typography.titleSmall)
                            Text(app.packageName, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Icon(Icons.AutoMirrored.Rounded.Launch, contentDescription = "Launch ${app.label}")
                    }
                }
            }
        }
    }

    if (showAddConnector && settingsViewModel != null) {
        var name by remember(connectorSeed) { mutableStateOf(connectorSeed?.displayName ?: "") }
        var kind by remember(connectorSeed) { mutableStateOf(connectorSeed?.kind ?: IntegrationKind.GITHUB_REST) }
        var identifier by remember(connectorSeed) { mutableStateOf("") }
        var endpointUrl by remember(connectorSeed) { mutableStateOf(connectorSeed?.defaultBaseUrl ?: "") }
        var token by remember(connectorSeed) { mutableStateOf("") }
        var refreshToken by remember(connectorSeed) { mutableStateOf("") }
        var clientId by remember(connectorSeed) { mutableStateOf("") }
        val activeDesc = remember(kind) { UniversalPluginRegistry.descriptorFor(kind) }
        val supportsOAuthRefresh = kind in setOf(
            IntegrationKind.GMAIL_API,
            IntegrationKind.GOOGLE_CALENDAR,
            IntegrationKind.GOOGLE_DRIVE,
            IntegrationKind.GOOGLE_TASKS,
            IntegrationKind.CUSTOM_REST
        )

        AlertDialog(
            onDismissRequest = { showAddConnector = false },
            title = { Text("Add Cloud Connector") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(PdaSpacing.xs)
                ) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        IntegrationKind.entries.forEach { k ->
                            FilterChip(
                                selected = kind == k,
                                onClick = {
                                    kind = k
                                    val d = UniversalPluginRegistry.descriptorFor(k)
                                    endpointUrl = d.defaultBaseUrl
                                },
                                label = { Text(k.label) }
                            )
                        }
                    }
                    Text(activeDesc.setupNotes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Connector Label") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = identifier, onValueChange = { identifier = it }, label = { Text(activeDesc.identifierLabel) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = endpointUrl, onValueChange = { endpointUrl = it }, label = { Text("HTTPS Base / Webhook URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(
                        value = token,
                        onValueChange = { token = it },
                        label = { Text(if (supportsOAuthRefresh) "Access Token / Bearer (Keystore)" else "API Key / Bot Token (Keystore)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (supportsOAuthRefresh) {
                        OutlinedTextField(
                            value = refreshToken,
                            onValueChange = { refreshToken = it },
                            label = { Text("OAuth Refresh Token (Optional, Keystore)") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = clientId,
                            onValueChange = { clientId = it },
                            label = { Text("OAuth Client ID (Optional for 401 refresh)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        settingsViewModel.saveExternalIntegration(
                            name = name,
                            kind = kind,
                            identifier = identifier,
                            endpointUrl = endpointUrl,
                            secretToken = token,
                            refreshToken = refreshToken,
                            clientId = clientId
                        )
                        showAddConnector = false
                        connectorSeed = null
                    },
                    enabled = name.isNotBlank() && (identifier.isNotBlank() || endpointUrl.isNotBlank())
                ) { Text("Connect") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showAddConnector = false
                    connectorSeed = null
                }) { Text("Cancel") }
            }
        )
    }

    oauthPromptTarget?.let { target ->
        if (settingsViewModel != null) {
            var clientIdInput by remember(target.id) {
                mutableStateOf(settingsViewModel.readStoredClientId(target))
            }
            AlertDialog(
                onDismissRequest = { oauthPromptTarget = null },
                title = { Text("OAuth 2.0 PKCE Sign-In") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(PdaSpacing.xs)) {
                        Text(
                            text = "Enter your Google OAuth 2.0 Installed/Android Client ID configured with redirect URI ${ExternalConnectorService.OAUTH_REDIRECT_URI}.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedTextField(
                            value = clientIdInput,
                            onValueChange = { clientIdInput = it },
                            label = { Text("OAuth 2.0 Client ID") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            settingsViewModel.startOAuthSignIn(context, target, clientIdInput)
                            oauthPromptTarget = null
                        },
                        enabled = clientIdInput.isNotBlank()
                    ) { Text("Authorize in Browser") }
                },
                dismissButton = {
                    TextButton(onClick = { oauthPromptTarget = null }) { Text("Cancel") }
                }
            )
        }
    }

    disconnectTarget?.let { target ->
        PdaConfirmDialog(
            title = "Disconnect Service",
            message = "Disconnect \"${target.name}\" and clear its stored access token?",
            confirmLabel = "Disconnect",
            onConfirm = {
                settingsViewModel?.deleteIntegration(target)
                disconnectTarget = null
            },
            onDismiss = { disconnectTarget = null }
        )
    }

    confirmLaunchApp?.let { app ->
        PdaConfirmDialog(
            title = "Launch External App",
            message = "Open ${app.label} (${app.packageName})?",
            confirmLabel = "Open",
            isDestructive = false,
            onConfirm = {
                deviceManager.launchAppByNameOrPackage(app.packageName)
                confirmLaunchApp = null
            },
            onDismiss = { confirmLaunchApp = null }
        )
    }

    restoreDriveTarget?.let { (integration, file) ->
        PdaConfirmDialog(
            title = "Restore Backup from Google Drive",
            message = "Merge/restore PDA records from \"${file.name}\"? Existing local items may be updated.",
            confirmLabel = "Restore",
            isDestructive = false,
            onConfirm = {
                settingsViewModel?.restorePdaBackupFromDrive(integration, file)
                restoreDriveTarget = null
            },
            onDismiss = { restoreDriveTarget = null }
        )
    }
}
