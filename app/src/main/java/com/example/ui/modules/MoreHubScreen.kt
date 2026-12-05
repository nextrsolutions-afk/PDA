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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoMode
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DashboardCustomize
import androidx.compose.material.icons.rounded.DoNotDisturbOn
import androidx.compose.material.icons.rounded.DynamicFeed
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.FactCheck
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
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.components.PdaCard
import com.example.ui.components.PdaHeroBannerCard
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

    val workspaceShortcuts = listOf(
        MoreModuleItem("Edit Home Dashboard", "Reorder, resize & toggle home widgets", Icons.Rounded.DashboardCustomize, PdaRoute.EditDashboard, "more_edit_dashboard"),
        MoreModuleItem("Global Search", "Find tasks, notes, chats, events & docs", Icons.Rounded.Search, PdaRoute.GlobalSearch, "more_global_search"),
        MoreModuleItem("Library Hub", "Documents, web research, notes & study", Icons.AutoMirrored.Rounded.MenuBook, PdaRoute.Library, "more_library"),
        MoreModuleItem("AI Image Studio", "Isolated API image generation gallery & opt-in vision", Icons.Rounded.Image, PdaRoute.ImageStudio, "more_image_studio"),
        MoreModuleItem("Dynamic Pages (Level A)", "Create custom trackers & validated local tables", Icons.Rounded.DynamicFeed, PdaRoute.DynamicPages, "more_dynamic_pages"),
        MoreModuleItem("Focus Mode", "Block distractions, optional UsageStats & system DND", Icons.Rounded.DoNotDisturbOn, PdaRoute.FocusMode, "more_focus_mode")
    )

    val productivityModules = listOf(
        MoreModuleItem("Calendar & Planner", "Schedule blocks, AI plan & Android calendar sync", Icons.Rounded.CalendarMonth, PdaRoute.Planner, "more_planner"),
        MoreModuleItem("Exam & Study Planner (Optional)", "Exam dates, chapters & approval-gated AI study plan", Icons.Rounded.School, PdaRoute.ExamPlanner, "more_exam_planner"),
        MoreModuleItem("Tasks", "Priorities, subtasks, recurrence & categories", Icons.Rounded.CheckCircle, PdaRoute.Tasks, "more_tasks"),
        MoreModuleItem("Goals", "Milestones, deadlines & progress history", Icons.Rounded.Flag, PdaRoute.Goals, "more_goals"),
        MoreModuleItem("Habits", "Daily streaks & weekly consistency", Icons.Rounded.Loop, PdaRoute.Habits, "more_habits"),
        MoreModuleItem("Notes", "Rich formatting, pinned notes & file attachments", Icons.Rounded.EditNote, PdaRoute.Notes, "more_notes"),
        MoreModuleItem("Reminders", "WorkManager alerts, snooze & recurrence", Icons.Rounded.Alarm, PdaRoute.Reminders, "more_reminders"),
        MoreModuleItem("Automation Engine", "Scheduled rules, conditions & execution history", Icons.Rounded.AutoMode, PdaRoute.Automations, "more_automations")
    )

    val lifeModules = listOf(
        MoreModuleItem("Personal Finance (PKR)", "Income, expenses, budgets, charts & savings", Icons.Rounded.AccountBalanceWallet, PdaRoute.Finance, "more_finance"),
        MoreModuleItem("Learning & Knowledge", "Chapters, flashcards, sessions & AI tutor", Icons.Rounded.School, PdaRoute.Learning, "more_learning"),
        MoreModuleItem("Projects", "Linked tasks, milestones, notes & reports", Icons.Rounded.Folder, PdaRoute.Projects, "more_projects")
    )

    val intelligenceModules = listOf(
        MoreModuleItem("Google Workspace Hub", "Multi-account Gmail/Drive, cloud policy & encrypted backups", Icons.Rounded.CloudQueue, PdaRoute.GoogleAccountsHub, "more_google_workspace"),
        MoreModuleItem("Gmail Workspace", "Read multi-account Inbox, Sent, Drafts & media attachments", Icons.Rounded.Email, PdaRoute.GmailWorkspace(), "more_gmail_workspace"),
        MoreModuleItem("Drive Cloud Storage", "Cloud-first Drive browser, upload, cache release & backups", Icons.Rounded.Folder, PdaRoute.DriveWorkspace(), "more_drive_workspace"),
        MoreModuleItem("Offline System & Local AI", "LiteRT-LM on-device LLM manager, RAM & offline commands", Icons.Rounded.CloudOff, PdaRoute.OfflineSystem, "more_offline_system"),
        MoreModuleItem("Offline Message Queue", "Queued SMS, Telegram, Email, Webhook & WhatsApp drafts", Icons.Rounded.Outbox, PdaRoute.OfflineMessageQueue, "more_message_queue"),
        MoreModuleItem("Phone Control Services", "Accessibility, Notification Reader, MediaProjection & Hey/Hello PDA", Icons.Rounded.AccessibilityNew, PdaRoute.PhoneControl, "more_phone_control"),
        MoreModuleItem("AI & API Management", "Providers, priority order, fallback chain & telemetry", Icons.Rounded.Hub, PdaRoute.ApiManagement, "more_api_management"),
        MoreModuleItem("Owner Security Center", "Code A, Code B, biometrics & offline recovery code", Icons.Rounded.VerifiedUser, PdaRoute.SecurityCenter, "more_security_center"),
        MoreModuleItem("Agent Tools Manager", "Inspect, enable/disable & monitor agent tools", Icons.Rounded.Build, PdaRoute.ToolManagement, "more_tool_management"),
        MoreModuleItem("Permissions Center", "4-tier execution governance & autonomy rules", Icons.Rounded.Shield, PdaRoute.PermissionsCenter, "more_permissions_center"),
        MoreModuleItem("Controlled Dev (Level B)", "Rule-checked patch proposals & unified diff export", Icons.Rounded.Code, PdaRoute.ControlledDev, "more_controlled_dev"),
        MoreModuleItem("Privacy & Security Center", "Private mode, PII redaction, lockdown & logs", Icons.Rounded.Lock, PdaRoute.PrivacyCenter, "more_privacy_center"),
        MoreModuleItem("Personal Memory", "User-approved facts, conflicts, revision log & 11 categories", Icons.Rounded.Memory, PdaRoute.Memory, "more_memory"),
        MoreModuleItem("Knowledge Base & Research", "PDF/text document Q&A & source-verified web search", Icons.Rounded.Search, PdaRoute.Research, "more_research"),
        MoreModuleItem("Agent Action Log", "Approval history & autonomous tool audit", Icons.Rounded.FactCheck, PdaRoute.AuditLog, "more_audit"),
        MoreModuleItem("Integrations & Device Tools", "Plugin catalog, GitHub, Telegram, webhooks & intents", Icons.Rounded.PermDeviceInformation, PdaRoute.Integrations, "more_integrations"),
        MoreModuleItem("Settings & Backup", "Themes, accent, Keystore keys & JSON backup", Icons.Rounded.Settings, PdaRoute.Settings, "more_settings"),
        MoreModuleItem("Help & About PDA", "Voice guide, privacy overview & version info", Icons.AutoMirrored.Rounded.HelpOutline, PdaRoute.HelpAbout, "more_help_about")
    )

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("more_hub_screen"),
        contentPadding = PaddingValues(PdaSpacing.md),
        verticalArrangement = Arrangement.spacedBy(PdaSpacing.sm)
    ) {
        item(key = "more_header") {
            PdaHeroBannerCard(
                bannerDrawableRes = R.drawable.img_workspace_banner_1796478202368,
                title = "PDA Command Hub",
                subtitle = "Google Workspace, local AI engines, productivity tools, and hardware security.",
                badgeLabel = "All Modules",
                badgeIcon = Icons.Rounded.AutoAwesome,
                bannerHeightDp = 114
            ) {
                Text(
                    text = "${workspaceShortcuts.size + productivityModules.size + lifeModules.size + intelligenceModules.size} specialized modules ready on-device",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }

        item(key = "sec_workspace") { PdaSectionHeader(title = "Workspace Tools") }
        items(items = workspaceShortcuts, key = { it.tag }) { item ->
            ModuleHubRow(item = item, accentTint = MaterialTheme.colorScheme.primary, onClick = { onNavigate(item.route) })
        }

        item(key = "sec_prod") { PdaSectionHeader(title = "Productivity & Planning") }
        items(items = productivityModules, key = { it.tag }) { item ->
            ModuleHubRow(item = item, accentTint = MaterialTheme.colorScheme.tertiary, onClick = { onNavigate(item.route) })
        }

        item(key = "sec_life") { PdaSectionHeader(title = "Finance, Learning & Projects") }
        items(items = lifeModules, key = { it.tag }) { item ->
            ModuleHubRow(item = item, accentTint = pdaColors.success, onClick = { onNavigate(item.route) })
        }

        item(key = "sec_intel") { PdaSectionHeader(title = "AI, Workspace, Privacy & System") }
        items(items = intelligenceModules, key = { it.tag }) { item ->
            ModuleHubRow(item = item, accentTint = pdaColors.warning, onClick = { onNavigate(item.route) })
        }
    }
}

@Composable
private fun ModuleHubRow(
    item: MoreModuleItem,
    accentTint: Color,
    onClick: () -> Unit
) {
    PdaCard(
        modifier = Modifier.testTag(item.tag),
        onClick = onClick
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = accentTint.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, accentTint.copy(alpha = 0.28f)),
                modifier = Modifier.size(46.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = item.icon,
                        contentDescription = null,
                        tint = accentTint,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.width(PdaSpacing.sm))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = item.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                contentDescription = "Open ${item.title}",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
