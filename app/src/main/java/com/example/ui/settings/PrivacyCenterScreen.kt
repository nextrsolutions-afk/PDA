package com.example.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.security.SecurityCenterManager
import com.example.core.security.SecurityScope
import com.example.data.preferences.PrivacyMode
import com.example.ui.components.PdaCard
import com.example.ui.components.PdaConfirmDialog
import com.example.ui.components.PdaDestructiveButton
import com.example.ui.components.PdaPrimaryButton
import com.example.ui.components.PdaSecondaryButton
import com.example.ui.components.PdaSectionHeader
import com.example.ui.components.PdaStatusChip
import com.example.ui.components.PdaSwitchRow
import com.example.ui.navigation.PdaRoute
import com.example.ui.theme.LocalPdaColors
import com.example.ui.theme.PdaSpacing
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun PrivacyCenterScreen(
    viewModel: PrivacyAndApiViewModel,
    securityCenterManager: SecurityCenterManager? = null,
    onNavigate: ((PdaRoute) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val prefs = state.preferences
    val cats = prefs.privacyCategories
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirmClearMemories by remember { mutableStateOf(false) }

    val exportMemLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    val json = viewModel.exportMemoriesJson()
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(json.toByteArray(Charsets.UTF_8))
                    }
                    viewModel.setStatusMessage("Exported memories JSON.")
                }.onFailure { e ->
                    viewModel.setStatusMessage("Memory export failed: ${e.localizedMessage}")
                }
            }
        }
    }

    val enabledPerms = listOf(
        cats.shareConversationsWithAi, cats.shareMemoriesWithAi, cats.shareTasksAndSchedule,
        cats.shareFinanceSummary, cats.shareDocumentsContext, cats.allowExternalAi,
        cats.allowExternalSearch, cats.allowExternalIntegrations
    ).count { it }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("privacy_center_screen"),
        contentPadding = PaddingValues(PdaSpacing.md),
        verticalArrangement = Arrangement.spacedBy(PdaSpacing.md)
    ) {
        // Posture Summary
        item(key = "privacy_summary") {
            Column(verticalArrangement = Arrangement.spacedBy(PdaSpacing.sm)) {
                com.example.ui.components.PdaHeaderSummaryCard(
                    title = if (prefs.masterExternalLockdown) "External Lockdown" else prefs.privacyMode.label,
                    subtitle = "Review data sharing, permissions, and the privacy controls protecting your PDA workspace.",
                    icon = Icons.Rounded.Shield,
                    badgeLabel = if (prefs.masterExternalLockdown) "Locked" else "Active",
                    badgeContainerColor = if (prefs.masterExternalLockdown) {
                        MaterialTheme.colorScheme.errorContainer
                    } else {
                        LocalPdaColors.current.successContainer
                    },
                    badgeContentColor = if (prefs.masterExternalLockdown) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        LocalPdaColors.current.success
                    }
                ) {
                    state.statusMessage?.let { msg ->
                        val isLocked = msg.contains("Security Center", ignoreCase = true)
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
                            PdaSecondaryButton(
                                label = "Open Security Center",
                                icon = Icons.Rounded.Security,
                                onClick = { onNavigate(PdaRoute.SecurityCenter) },
                                modifier = Modifier.testTag("privacy_open_security_center_button")
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(PdaSpacing.xs)
                ) {
                    com.example.ui.components.PdaMetricTile(
                        label = "Scopes",
                        value = "$enabledPerms/8",
                        modifier = Modifier.weight(1f)
                    )
                    com.example.ui.components.PdaMetricTile(
                        label = "Memories",
                        value = state.memoriesCount.toString(),
                        modifier = Modifier.weight(1f)
                    )
                    com.example.ui.components.PdaMetricTile(
                        label = "Audits",
                        value = state.privacyLogs.size.toString(),
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Master Lockdown Switch
        item(key = "lockdown_card") {
            PdaCard(
                containerColor = if (prefs.masterExternalLockdown) {
                    MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.36f)
                } else MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(PdaSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    com.example.ui.components.PdaIconBadge(
                        icon = Icons.Rounded.Lock,
                        containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                        contentColor = MaterialTheme.colorScheme.error
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Master External Lockdown",
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold
                            ),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Blocks external AI, web search, and cloud integrations immediately.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = prefs.masterExternalLockdown,
                        onCheckedChange = viewModel::setMasterLockdown,
                        modifier = Modifier.testTag("master_lockdown_switch")
                    )
                }
            }
        }

        // Mode Selection Cards
        item(key = "mode_card") {
            PdaCard {
                PdaSectionHeader(
                    title = "Privacy Operating Mode",
                    subtitle = "Choose your preferred balance of local isolation and AI assistance"
                )
                Spacer(modifier = Modifier.height(PdaSpacing.xs))
                Column(verticalArrangement = Arrangement.spacedBy(PdaSpacing.xs)) {
                    PrivacyMode.entries.forEach { mode ->
                        val selected = prefs.privacyMode == mode
                        Surface(
                            onClick = { viewModel.setPrivacyMode(mode) },
                            shape = MaterialTheme.shapes.small,
                            color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f) else MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(
                                1.dp,
                                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("privacy_mode_${mode.name.lowercase()}")
                        ) {
                            Row(
                                modifier = Modifier.padding(PdaSpacing.sm),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(PdaSpacing.sm)
                            ) {
                                Icon(
                                    imageVector = if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                                    contentDescription = null,
                                    tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(mode.label, style = MaterialTheme.typography.titleSmall)
                                    Text(mode.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Categorized Sharing & Redaction
        item(key = "categories_card") {
            PdaCard {
                PdaSectionHeader(
                    title = "Data Sharing & PII Redaction",
                    subtitle = "Control which local records may enter AI context"
                )
                Spacer(modifier = Modifier.height(PdaSpacing.xs))
                PdaSwitchRow("Redact PII (email, phone, CNIC, card)", cats.redactPiiInPrompts, {
                    viewModel.updatePrivacyCategories(cats.copy(redactPiiInPrompts = it))
                })
                PdaSwitchRow("Allow External AI Requests", cats.allowExternalAi, {
                    viewModel.updatePrivacyCategories(cats.copy(allowExternalAi = it))
                })
                PdaSwitchRow("Allow External Web Search", cats.allowExternalSearch, {
                    viewModel.updatePrivacyCategories(cats.copy(allowExternalSearch = it))
                })
                PdaSwitchRow("Allow External Integrations", cats.allowExternalIntegrations, {
                    viewModel.updatePrivacyCategories(cats.copy(allowExternalIntegrations = it))
                })
                PdaSwitchRow("Share Conversation Context", cats.shareConversationsWithAi, {
                    viewModel.updatePrivacyCategories(cats.copy(shareConversationsWithAi = it))
                })
                PdaSwitchRow("Share Tasks & Schedule", cats.shareTasksAndSchedule, {
                    viewModel.updatePrivacyCategories(cats.copy(shareTasksAndSchedule = it))
                })
                PdaSwitchRow("Share Non-Sensitive Memories", cats.shareMemoriesWithAi, {
                    viewModel.updatePrivacyCategories(cats.copy(shareMemoriesWithAi = it))
                })
                PdaSwitchRow("Share Sensitive Memories", cats.shareSensitiveMemories, {
                    viewModel.updatePrivacyCategories(cats.copy(shareSensitiveMemories = it))
                })
                PdaSwitchRow("Share Financial Summary (PKR)", cats.shareFinanceSummary, {
                    viewModel.updatePrivacyCategories(cats.copy(shareFinanceSummary = it))
                })
                PdaSwitchRow("Share Knowledge Documents in Q&A", cats.shareDocumentsContext, {
                    viewModel.updatePrivacyCategories(cats.copy(shareDocumentsContext = it))
                })
                PdaSwitchRow("Allow Contacts Tool", cats.allowContactsTool, {
                    viewModel.updatePrivacyCategories(cats.copy(allowContactsTool = it))
                })
                PdaSwitchRow("Allow Calendar Sync Tool", cats.allowCalendarTool, {
                    viewModel.updatePrivacyCategories(cats.copy(allowCalendarTool = it))
                })
                PdaSwitchRow("Share Device Notifications with AI", cats.shareNotificationsWithAi, {
                    viewModel.updatePrivacyCategories(cats.copy(shareNotificationsWithAi = it))
                })
            }
        }

        // Google Workspace & Cloud Backup Firewall
        item(key = "workspace_privacy_card") {
            val ws = prefs.workspacePrivacy
            PdaCard {
                PdaSectionHeader(
                    title = "Google Workspace & AI Firewall",
                    subtitle = "Control Gmail, Drive, attachments, AI access, and scheduled backup independently"
                )
                Spacer(modifier = Modifier.height(PdaSpacing.xs))
                PdaSwitchRow("Allow Reading Gmail Accounts", ws.allowGmailRead, {
                    viewModel.updateWorkspacePrivacy(ws.copy(allowGmailRead = it))
                })
                PdaSwitchRow("Allow Viewing & Downloading Attachments", ws.allowGmailAttachments, {
                    viewModel.updateWorkspacePrivacy(ws.copy(allowGmailAttachments = it))
                })
                PdaSwitchRow("Allow Browsing Google Drive", ws.allowDriveBrowse, {
                    viewModel.updateWorkspacePrivacy(ws.copy(allowDriveBrowse = it))
                })
                PdaSwitchRow("Allow Downloading Drive Files", ws.allowDriveDownload, {
                    viewModel.updateWorkspacePrivacy(ws.copy(allowDriveDownload = it))
                })
                PdaSwitchRow("Allow Uploading to Google Drive", ws.allowDriveUpload, {
                    viewModel.updateWorkspacePrivacy(ws.copy(allowDriveUpload = it))
                })
                PdaSwitchRow("Allow AI Assistant to Read Gmail (Read-Only)", ws.allowAiGmailAccess, {
                    viewModel.updateWorkspacePrivacy(ws.copy(allowAiGmailAccess = it))
                })
                PdaSwitchRow("Allow AI Assistant to Access Drive", ws.allowAiDriveAccess, {
                    viewModel.updateWorkspacePrivacy(ws.copy(allowAiDriveAccess = it))
                })
                PdaSwitchRow("Allow Scheduled Encrypted Cloud Backup", ws.allowScheduledCloudBackup, {
                    viewModel.updateWorkspacePrivacy(ws.copy(allowScheduledCloudBackup = it))
                })
                PdaSwitchRow("Load External Images in HTML Emails", ws.allowHtmlRemoteImages, {
                    viewModel.updateWorkspacePrivacy(ws.copy(allowHtmlRemoteImages = it))
                })
            }
        }

        // Agent & Memory Governance
        item(key = "agent_memory_card") {
            PdaCard {
                PdaSectionHeader(
                    title = "Agent Risk & Memory Governance",
                    subtitle = "High-risk actions always ask for confirmation"
                )
                Spacer(modifier = Modifier.height(PdaSpacing.xs))
                PdaSwitchRow("Persistent AI Memory", prefs.memoryEnabled, viewModel::setMemoryEnabled)
                PdaSwitchRow("Auto-approve Low-Risk Tools", prefs.autoApproveLowRiskTools, {
                    viewModel.setToolApprovalPolicy(it, prefs.autoApproveMediumRiskTools)
                })
                PdaSwitchRow("Auto-approve Medium-Risk Tools", prefs.autoApproveMediumRiskTools, {
                    viewModel.setToolApprovalPolicy(prefs.autoApproveLowRiskTools, it)
                })
                Spacer(modifier = Modifier.height(PdaSpacing.xs))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val codeALocked = securityCenterManager?.isScopeUnlockedInSession(SecurityScope.CODE_A) != true
                    PdaSecondaryButton(
                        label = "Export Memories",
                        onClick = {
                            if (codeALocked) {
                                viewModel.setStatusMessage("Code A is locked. Unlock in Owner Security Center first.")
                            } else {
                                exportMemLauncher.launch("pda_memories.json")
                            }
                        }
                    )
                    PdaDestructiveButton(
                        label = "Clear Memories",
                        onClick = {
                            if (codeALocked) {
                                viewModel.setStatusMessage("Code A is locked. Unlock in Owner Security Center first.")
                            } else {
                                confirmClearMemories = true
                            }
                        }
                    )
                }
                if (onNavigate != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PdaPrimaryButton(
                            label = "Owner Security Center (Code A / B)",
                            onClick = { onNavigate(PdaRoute.SecurityCenter) },
                            modifier = Modifier.testTag("open_security_center_from_privacy")
                        )
                        PdaSecondaryButton(
                            label = "Permissions (${state.permissionPolicies.size})",
                            onClick = { onNavigate(PdaRoute.PermissionsCenter) }
                        )
                    }
                }
            }
        }

        // Logs
        item(key = "logs_header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                PdaSectionHeader(
                    title = "External Access Log (${state.privacyLogs.size})",
                    subtitle = "Recent allowed and blocked network/tool events",
                    modifier = Modifier.weight(1f)
                )
                if (state.privacyLogs.isNotEmpty()) {
                    PdaSecondaryButton(label = "Clear", onClick = viewModel::clearPrivacyLogs)
                }
            }
        }

        items(items = state.privacyLogs.take(30), key = { it.id }) { log ->
            val timeStr = Instant.ofEpochMilli(log.timestampMillis)
                .atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("MMM d, HH:mm"))
            PdaCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("${log.category} • ${log.actor}", style = MaterialTheme.typography.titleSmall)
                        Text(log.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(timeStr, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    PdaStatusChip(
                        label = if (log.allowed) "ALLOWED" else "BLOCKED",
                        containerColor = if (log.allowed) LocalPdaColors.current.successContainer else MaterialTheme.colorScheme.errorContainer,
                        contentColor = if (log.allowed) LocalPdaColors.current.success else MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }

    if (confirmClearMemories) {
        PdaConfirmDialog(
            title = "Clear All AI Memories",
            message = "Permanently delete all ${state.memoriesCount} stored AI memories?",
            confirmLabel = "Delete All",
            onConfirm = {
                viewModel.clearAllMemories()
                confirmClearMemories = false
            },
            onDismiss = { confirmClearMemories = false }
        )
    }
}
