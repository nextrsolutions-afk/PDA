package com.example.ui.modules

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FactCheck
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DoNotDisturbOn
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.DynamicFeed
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Loop
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Outbox
import androidx.compose.material.icons.rounded.PermDeviceInformation
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.components.PdaSectionHeader
import com.example.ui.navigation.PdaRoute
import com.example.ui.theme.LocalPdaColors
import com.example.ui.theme.PdaSpacing

private data class MoreModuleItem(
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val route: PdaRoute,
    val tag: String
)

@Composable
fun MoreHubScreen(
    onNavigate: (PdaRoute) -> Unit,
    modifier: Modifier = Modifier
) {
    val pdaColors = LocalPdaColors.current

    val productivityModules = listOf(
        MoreModuleItem("Calendar & Planner", "Schedule blocks & calendar sync", Icons.Rounded.CalendarMonth, PdaRoute.Planner, "more_planner"),
        MoreModuleItem("Notes", "Rich notes, pins & file links", Icons.Rounded.EditNote, PdaRoute.Notes, "more_notes"),
        MoreModuleItem("Reminders", "Scheduled alerts & snooze", Icons.Rounded.Alarm, PdaRoute.Reminders, "more_reminders"),
        MoreModuleItem("Personal Finance (PKR)", "Budgets, expenses & savings", Icons.Rounded.AccountBalanceWallet, PdaRoute.Finance, "more_finance"),
        MoreModuleItem("Projects", "Milestones, tasks & progress", Icons.Rounded.Folder, PdaRoute.Projects, "more_projects"),
        MoreModuleItem("Goals", "Targets & completion tracking", Icons.Rounded.Flag, PdaRoute.Goals, "more_goals"),
        MoreModuleItem("Habits", "Daily streaks & consistency", Icons.Rounded.Loop, PdaRoute.Habits, "more_habits"),
        MoreModuleItem("Learning & Study", "Flashcards & study sessions", Icons.Rounded.School, PdaRoute.Learning, "more_learning"),
        MoreModuleItem("Exam & Study Planner", "Exam dates & study timetables", Icons.Rounded.School, PdaRoute.ExamPlanner, "more_exam_planner")
    )

    val workspaceAndAiModules = listOf(
        MoreModuleItem("Google Workspace", "Unified Gmail & Drive hub", Icons.Rounded.CloudQueue, PdaRoute.GoogleAccountsHub, "more_google_workspace"),
        MoreModuleItem("Firebase Cloud Sync", "Optional Notes & Tasks sync", Icons.Rounded.CloudSync, PdaRoute.CloudSync, "more_cloud_sync"),
        MoreModuleItem("AI Image Studio", "Generate & browse isolated art", Icons.Rounded.Image, PdaRoute.ImageStudio, "more_image_studio"),
        MoreModuleItem("Offline & Local AI", "LiteRT-LM on-device models", Icons.Rounded.CloudOff, PdaRoute.OfflineSystem, "more_offline_system"),
        MoreModuleItem("Personal Memory", "Approved facts & memory log", Icons.Rounded.Memory, PdaRoute.Memory, "more_memory"),
        MoreModuleItem("Dynamic Pages", "Custom trackers & local tables", Icons.Rounded.DynamicFeed, PdaRoute.DynamicPages, "more_dynamic_pages"),
        MoreModuleItem("Focus Mode", "Distraction guard & DND timer", Icons.Rounded.DoNotDisturbOn, PdaRoute.FocusMode, "more_focus_mode"),
        MoreModuleItem("Message Queue", "Queued SMS & webhook drafts", Icons.Rounded.Outbox, PdaRoute.OfflineMessageQueue, "more_message_queue"),
        MoreModuleItem("Controlled Dev", "Verified patches & diff export", Icons.Rounded.Code, PdaRoute.ControlledDev, "more_controlled_dev")
    )

    val controlAndSystemModules = listOf(
        MoreModuleItem("AI & API Management", "Providers, models & fallbacks", Icons.Rounded.Hub, PdaRoute.ApiManagement, "more_api_management"),
        MoreModuleItem("Privacy & Security Center", "Private mode, PII & lockdown", Icons.Rounded.Lock, PdaRoute.PrivacyCenter, "more_privacy_center"),
        MoreModuleItem("Owner Security Center", "Code A / Code B & biometrics", Icons.Rounded.VerifiedUser, PdaRoute.SecurityCenter, "more_security_center"),
        MoreModuleItem("Permissions Center", "4-tier agent action governance", Icons.Rounded.Shield, PdaRoute.PermissionsCenter, "more_permissions_center"),
        MoreModuleItem("Phone Control", "Accessibility & wake listener", Icons.Rounded.AccessibilityNew, PdaRoute.PhoneControl, "more_phone_control"),
        MoreModuleItem("Agent Tools Manager", "Toggle & inspect local tools", Icons.Rounded.Build, PdaRoute.ToolManagement, "more_tool_management"),
        MoreModuleItem("Integrations & Device", "GitHub, Telegram & webhooks", Icons.Rounded.PermDeviceInformation, PdaRoute.Integrations, "more_integrations"),
        MoreModuleItem("Agent Action Log", "Approval & tool audit history", Icons.AutoMirrored.Rounded.FactCheck, PdaRoute.AuditLog, "more_audit"),
        MoreModuleItem("Help & About PDA", "Voice guide & release details", Icons.AutoMirrored.Rounded.HelpOutline, PdaRoute.HelpAbout, "more_help_about")
    )

    val prodRows = productivityModules.chunked(2)
    val workspaceRows = workspaceAndAiModules.chunked(2)
    val controlRows = controlAndSystemModules.chunked(2)

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("more_hub_screen"),
        contentPadding = PaddingValues(PdaSpacing.md),
        verticalArrangement = Arrangement.spacedBy(PdaSpacing.sm)
    ) {
        item(key = "more_header") {
            com.example.ui.components.PdaHeaderSummaryCard(
                title = "More Hub",
                subtitle = "Explore your workspace, productivity tools, AI features, and privacy controls in one place.",
                icon = Icons.Rounded.AutoAwesome,
                badgeLabel = "${productivityModules.size + workspaceAndAiModules.size + controlAndSystemModules.size} modules"
            )
        }

        item(key = "more_home_hero") {
            Surface(
                onClick = { onNavigate(PdaRoute.Home) },
                shape = RoundedCornerShape(26.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                border = BorderStroke(
                    PdaSpacing.cardBorderWidth,
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 92.dp)
                    .testTag("more_home_dashboard_hero")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = PdaSpacing.md, vertical = PdaSpacing.md),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(PdaSpacing.md)
                ) {
                    com.example.ui.components.PdaIconBadge(
                        icon = Icons.Rounded.Dashboard,
                        containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                        contentColor = MaterialTheme.colorScheme.primary,
                        size = 48.dp,
                        iconSize = 24.dp
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Home Dashboard",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = "Your widgets, daily overview, and quick actions",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.82f)
                        )
                    }
                    Icon(
                        imageVector = Icons.Rounded.Dashboard,
                        contentDescription = "Open Home Dashboard",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }

        item(key = "sec_prod") {
            Spacer(modifier = Modifier.height(4.dp))
            PdaSectionHeader(
                title = "Productivity & Daily Life",
                subtitle = "Planning, tasks, finance, notes, and learning"
            )
        }
        items(items = prodRows, key = { row -> row.joinToString("_") { it.tag } }) { pair ->
            ModuleBentoRow(
                items = pair,
                accentTint = MaterialTheme.colorScheme.primary,
                onNavigate = onNavigate
            )
        }

        item(key = "sec_workspace") {
            Spacer(modifier = Modifier.height(4.dp))
            PdaSectionHeader(
                title = "Workspace, AI & Creation",
                subtitle = "Google Workspace, offline models, focus, and studios"
            )
        }
        items(items = workspaceRows, key = { row -> row.joinToString("_") { it.tag } }) { pair ->
            ModuleBentoRow(
                items = pair,
                accentTint = pdaColors.success,
                onNavigate = onNavigate
            )
        }

        item(key = "sec_control") {
            Spacer(modifier = Modifier.height(4.dp))
            PdaSectionHeader(
                title = "Control, Privacy & System",
                subtitle = "API routing, owner codes, permissions, and backups"
            )
        }
        items(items = controlRows, key = { row -> row.joinToString("_") { it.tag } }) { pair ->
            ModuleBentoRow(
                items = pair,
                accentTint = MaterialTheme.colorScheme.tertiary,
                onNavigate = onNavigate
            )
        }

        item(key = "more_bottom_spacer") {
            Spacer(modifier = Modifier.height(PdaSpacing.md))
        }
    }
}

@Composable
private fun ModuleBentoRow(
    items: List<MoreModuleItem>,
    accentTint: Color,
    onNavigate: (PdaRoute) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(PdaSpacing.xs)
    ) {
        items.forEach { item ->
            ModuleBentoTile(
                item = item,
                accentTint = accentTint,
                onClick = { onNavigate(item.route) },
                modifier = Modifier.weight(1f)
            )
        }
        if (items.size == 1) {
            Spacer(modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun ModuleBentoTile(
    item: MoreModuleItem,
    accentTint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(com.example.ui.theme.PdaRadii.card),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            PdaSpacing.cardBorderWidth,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.62f)
        ),
        tonalElevation = 0.dp,
        modifier = modifier
            .heightIn(min = 104.dp)
            .minimumInteractiveComponentSize()
            .testTag(item.tag)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(PdaSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            com.example.ui.components.PdaIconBadge(
                icon = item.icon,
                containerColor = accentTint.copy(alpha = 0.13f),
                contentColor = accentTint,
                size = 38.dp,
                iconSize = 19.dp
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = item.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

