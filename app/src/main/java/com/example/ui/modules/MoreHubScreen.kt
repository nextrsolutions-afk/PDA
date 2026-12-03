package com.example.ui.modules

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.AutoMode
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DashboardCustomize
import androidx.compose.material.icons.rounded.DoNotDisturbOn
import androidx.compose.material.icons.rounded.DynamicFeed
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.FactCheck
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Loop
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Outbox
import androidx.compose.material.icons.rounded.PermDeviceInformation
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Schema
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.ui.components.PdaCard
import com.example.ui.components.PdaSectionHeader
import com.example.ui.navigation.PdaRoute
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
    val workspaceShortcuts = listOf(
        MoreModuleItem("Edit Home Dashboard", "Reorder, resize & toggle home widgets", Icons.Rounded.DashboardCustomize, PdaRoute.EditDashboard, "more_edit_dashboard"),
        MoreModuleItem("Global Search", "Find tasks, notes, chats, events & docs", Icons.Rounded.Search, PdaRoute.GlobalSearch, "more_global_search"),
        MoreModuleItem("Library Hub", "Documents, web research, notes & study", Icons.AutoMirrored.Rounded.MenuBook, PdaRoute.Library, "more_library"),
        MoreModuleItem("Dynamic Pages (Level A)", "Create custom trackers & validated local tables", Icons.Rounded.DynamicFeed, PdaRoute.DynamicPages, "more_dynamic_pages"),
        MoreModuleItem("Focus Mode", "Block distractions & optional system DND", Icons.Rounded.DoNotDisturbOn, PdaRoute.FocusMode, "more_focus_mode")
    )

    val productivityModules = listOf(
        MoreModuleItem("Calendar & Planner", "Schedule blocks, AI plan & Android calendar sync", Icons.Rounded.CalendarMonth, PdaRoute.Planner, "more_planner"),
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
        MoreModuleItem("Multi-Agent Control Center", "10 specialized agents, A2A handoffs & tool scopes", Icons.Rounded.AccountTree, PdaRoute.Agents, "more_agents"),
        MoreModuleItem("Universal Workflow Engine", "Notification triggers, multi-step pipelines & retries", Icons.Rounded.Schema, PdaRoute.Workflows, "more_workflows"),
        MoreModuleItem("Digital Twin & Briefing", "Daily intelligence briefing, predictive insights & project scopes", Icons.Rounded.Person, PdaRoute.Personalization, "more_personalization"),
        MoreModuleItem("Voice Agent & History", "Two-button speech modes, wake disclosure & session log", Icons.Rounded.Mic, PdaRoute.Voice, "more_voice"),
        MoreModuleItem("Biometric & Owner Shield Lock", "Passphrase, Android BiometricPrompt, modes & security log", Icons.Rounded.Lock, PdaRoute.Security, "more_security"),
        MoreModuleItem("Self-Audit & Recovery", "Database, provider health checks & safe repair tools", Icons.Rounded.HealthAndSafety, PdaRoute.SelfAudit, "more_self_audit"),
        MoreModuleItem("Offline System & Local AI", "Offline capability matrix, command runner & device check", Icons.Rounded.CloudOff, PdaRoute.OfflineSystem, "more_offline_system"),
        MoreModuleItem("Offline Message Queue", "Queued SMS, Telegram, Email, Webhook & WhatsApp drafts", Icons.Rounded.Outbox, PdaRoute.OfflineMessageQueue, "more_message_queue"),
        MoreModuleItem("Phone Control Services", "Accessibility, Notification Reader, MediaProjection & Hello PDA", Icons.Rounded.AccessibilityNew, PdaRoute.PhoneControl, "more_phone_control"),
        MoreModuleItem("AI & API Management", "Providers, models, routing, limits & live tests", Icons.Rounded.Hub, PdaRoute.ApiManagement, "more_api_management"),
        MoreModuleItem("Agent Tools Manager", "Inspect, enable/disable & monitor 31 agent tools", Icons.Rounded.Build, PdaRoute.ToolManagement, "more_tool_management"),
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
            Text(
                text = "All PDA personal management, AI, privacy & system tools",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        item(key = "sec_workspace") { PdaSectionHeader(title = "Workspace Tools") }
        items(items = workspaceShortcuts, key = { it.tag }) { item ->
            ModuleHubRow(item = item, onClick = { onNavigate(item.route) })
        }

        item(key = "sec_prod") { PdaSectionHeader(title = "Productivity & Planning") }
        items(items = productivityModules, key = { it.tag }) { item ->
            ModuleHubRow(item = item, onClick = { onNavigate(item.route) })
        }

        item(key = "sec_life") { PdaSectionHeader(title = "Finance, Learning & Projects") }
        items(items = lifeModules, key = { it.tag }) { item ->
            ModuleHubRow(item = item, onClick = { onNavigate(item.route) })
        }

        item(key = "sec_intel") { PdaSectionHeader(title = "AI, Privacy, Research & System") }
        items(items = intelligenceModules, key = { it.tag }) { item ->
            ModuleHubRow(item = item, onClick = { onNavigate(item.route) })
        }
    }
}

@Composable
private fun ModuleHubRow(
    item: MoreModuleItem,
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
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
                modifier = Modifier.size(44.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = item.icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
            Spacer(modifier = Modifier.width(PdaSpacing.sm))
            Column(modifier = Modifier.weight(1f)) {
                Text(item.title, style = MaterialTheme.typography.titleMedium)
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
