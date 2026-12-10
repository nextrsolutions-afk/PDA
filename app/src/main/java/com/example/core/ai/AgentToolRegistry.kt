package com.example.core.ai

import com.example.core.dev.ControlledDevAdvisor
import com.example.core.device.DeviceIntegrationManager
import com.example.core.device.PdaDeviceServiceBridge
import com.example.core.device.ScreenAwarenessHelper
import com.example.core.dynamic.DynamicPageSchemaDefinition
import com.example.core.dynamic.DynamicPageSchemaEngine
import com.example.core.focus.FocusModeManager
import com.example.core.integrations.ExternalConnectorService
import com.example.core.integrations.UniversalPluginRegistry
import com.example.core.messaging.OfflineMessageQueueManager
import com.example.core.notifications.ReminderScheduler
import com.example.core.offline.LocalLlmManager
import com.example.core.security.SecurityCenterManager
import com.example.core.security.SecurityScope
import com.example.data.local.entity.AgentActionStatus
import com.example.data.local.entity.DynamicPageEntity
import com.example.data.local.entity.FinanceTransactionEntity
import com.example.data.local.entity.GoalEntity
import com.example.data.local.entity.MemoryCategory
import com.example.data.local.entity.MemoryEntity
import com.example.data.local.entity.NoteEntity
import com.example.data.local.entity.PermissionTier
import com.example.data.local.entity.PlannerEventEntity
import com.example.data.local.entity.QueuedMessageChannel
import com.example.data.local.entity.RecurrenceType
import com.example.data.local.entity.ReminderEntity
import com.example.data.local.entity.ResearchItemEntity
import com.example.data.local.entity.TaskEntity
import com.example.data.local.entity.TaskPriority
import com.example.data.local.entity.TransactionType
import com.example.data.preferences.AssistantLanguage
import com.example.data.preferences.PrivacyMode
import com.example.data.preferences.SearchProviderType
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.AiAndMemoryRepository
import com.example.data.repository.LifeModulesRepository
import com.example.data.repository.ProductivityRepository
import com.example.ui.theme.AccentPalette
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit

enum class ToolRiskLevel(val label: String) {
    LOW("Low Risk"),
    MEDIUM("Medium Risk"),
    HIGH("High Risk")
}

enum class ToolCategory(val label: String) {
    PRODUCTIVITY("Productivity"),
    KNOWLEDGE("Knowledge & Search"),
    FINANCE("Finance (PKR)"),
    COMMUNICATION("Messaging & Connectors"),
    DEVICE("Device Controls"),
    WORKSPACE("Workspace & Dev")
}

data class ToolDescriptor(
    val name: String,
    val displayName: String,
    val description: String,
    val category: ToolCategory,
    val riskLevel: ToolRiskLevel,
    val scopeKey: String,
    val isReadOnly: Boolean = false
)

data class ToolExecutionResult(
    val success: Boolean,
    val message: String,
    val verified: Boolean = true,
    val requiresUiPrompt: String? = null,
    val promptParams: Map<String, String> = emptyMap()
)

/**
 * Validated autonomous agent tool registry with 4-tier PermissionPolicy governance,
 * privacy permission gates, explicit confirmation, post-execution verification, and audit logging.
 */
class AgentToolRegistry(
    private val productivityRepo: ProductivityRepository,
    private val lifeModulesRepo: LifeModulesRepository,
    private val aiMemoryRepo: AiAndMemoryRepository,
    private val searchProvider: SearchProvider,
    private val deviceManager: DeviceIntegrationManager,
    private val reminderScheduler: ReminderScheduler,
    private val preferencesRepo: UserPreferencesRepository? = null,
    private val queueManager: OfflineMessageQueueManager? = null,
    private val focusModeManager: FocusModeManager? = null,
    private val externalConnectorService: ExternalConnectorService? = null,
    private val securityCenterManager: SecurityCenterManager? = null,
    private val localLlmManager: LocalLlmManager? = null,
    private val workspaceToolExecutor: WorkspaceAgentToolExecutor? = null
) {

    fun riskLevelOf(toolName: String): ToolRiskLevel =
        toolCatalog.firstOrNull { it.name == toolName }?.riskLevel ?: ToolRiskLevel.HIGH

    fun permissionScopeFor(toolName: String): String =
        toolCatalog.firstOrNull { it.name == toolName }?.scopeKey ?: "high_impact_irreversible"

    fun isReadOnlyTool(toolName: String): Boolean =
        toolCatalog.firstOrNull { it.name == toolName }?.isReadOnly ?: false

    fun validateProposal(proposal: ToolProposal): Result<ToolProposal> {
        val supportedTools = toolCatalog.map { it.name }.toSet()
        if (proposal.tool !in supportedTools) {
            return Result.failure(IllegalArgumentException("Unsupported tool '${proposal.tool}' rejected."))
        }
        return Result.success(proposal)
    }

    suspend fun canAutoApprove(proposal: ToolProposal): Boolean {
        val prefs = preferencesRepo?.preferencesFlow?.first() ?: return false
        val scopeKey = permissionScopeFor(proposal.tool)
        val policy = aiMemoryRepo.getPermissionPolicy(scopeKey)
        if (policy != null) {
            val tier = runCatching { PermissionTier.valueOf(policy.tier) }.getOrDefault(PermissionTier.LEVEL_4_HIGH_IMPACT)
            if (tier == PermissionTier.LEVEL_3_SENSITIVE_EXTERNAL || tier == PermissionTier.LEVEL_4_HIGH_IMPACT) {
                return false
            }
            if (!policy.isGranted || !policy.allowAutonomous) {
                return false
            }
        }
        if (proposal.tool == "update_setting") {
            val setting = proposal.params["setting"].orEmpty()
            if (SecurityCenterManager.isRestrictedSecurityKey(setting) || isSensitiveSettingKey(setting)) {
                return false
            }
            if (securityCenterManager?.isOrdinarySettingsAuthorizedNow() == true && prefs.autoApproveMediumRiskTools) {
                return true
            }
            return false
        }
        return when (riskLevelOf(proposal.tool)) {
            ToolRiskLevel.LOW -> prefs.autoApproveLowRiskTools
            ToolRiskLevel.MEDIUM -> prefs.autoApproveMediumRiskTools
            ToolRiskLevel.HIGH -> false
        }
    }

    suspend fun recordPending(proposal: ToolProposal): Long {
        val paramsJson = JSONObject(proposal.params).toString()
        return aiMemoryRepo.recordAuditEntry(
            toolName = proposal.tool,
            plannedSummary = proposal.summary,
            parametersJson = paramsJson,
            status = AgentActionStatus.PENDING_APPROVAL
        )
    }

    suspend fun cancelProposal(proposal: ToolProposal, auditId: Long?) {
        val paramsJson = JSONObject(proposal.params).toString()
        if (auditId != null) {
            aiMemoryRepo.updateAuditStatus(
                auditId = auditId,
                toolName = proposal.tool,
                plannedSummary = proposal.summary,
                parametersJson = paramsJson,
                status = AgentActionStatus.CANCELLED,
                resultSummary = "Cancelled by user"
            )
        } else {
            aiMemoryRepo.recordAuditEntry(
                toolName = proposal.tool,
                plannedSummary = proposal.summary,
                parametersJson = paramsJson,
                status = AgentActionStatus.CANCELLED,
                resultSummary = "Cancelled by user"
            )
        }
    }

    suspend fun executeBatchProposals(
        proposals: List<ToolProposal>,
        searchProviderType: SearchProviderType,
        auditIds: List<Long?> = emptyList()
    ): List<Pair<ToolProposal, ToolExecutionResult>> {
        val outcomes = mutableListOf<Pair<ToolProposal, ToolExecutionResult>>()
        for ((index, proposal) in proposals.withIndex()) {
            val res = executeProposal(
                proposal = proposal,
                searchProviderType = searchProviderType,
                auditId = auditIds.getOrNull(index)
            )
            outcomes.add(proposal to res)
        }
        return outcomes
    }

    suspend fun executeProposal(
        proposal: ToolProposal,
        searchProviderType: SearchProviderType,
        auditId: Long? = null
    ): ToolExecutionResult {
        val validation = validateProposal(proposal)
        if (validation.isFailure) {
            val err = validation.exceptionOrNull()?.message ?: "Invalid parameters"
            return ToolExecutionResult(false, err, verified = false)
        }

        if (!aiMemoryRepo.isToolEnabled(proposal.tool)) {
            val disabledMsg = "Tool '${proposal.tool}' is disabled in Agent Tools Manager."
            val disabledRes = ToolExecutionResult(false, disabledMsg, verified = false)
            persistAudit(auditId, proposal, JSONObject(proposal.params).toString(), disabledRes)
            aiMemoryRepo.recordToolExecution(proposal.tool, "DISABLED", disabledMsg)
            return disabledRes
        }

        val permissionError = checkPrivacyPermission(proposal)
        val paramsJson = JSONObject(proposal.params).toString()
        if (permissionError != null) {
            val blocked = ToolExecutionResult(false, permissionError, verified = false)
            persistAudit(auditId, proposal, paramsJson, blocked)
            aiMemoryRepo.recordToolExecution(proposal.tool, "BLOCKED", permissionError)
            return blocked
        }

        val retryable = isReadOnlyTool(proposal.tool) || proposal.tool in setOf("web_search", "manage_integration")
        val maxAttempts = if (retryable) 2 else 1
        var result = ToolExecutionResult(false, "Not executed", verified = false)
        for (attempt in 1..maxAttempts) {
            result = try {
                executeToolInternal(proposal, searchProviderType)
            } catch (e: Exception) {
                val isTransient = e is IOException ||
                    e is SocketTimeoutException ||
                    (e.message?.let { m -> "timeout" in m.lowercase() || "503" in m || "429" in m } == true)
                if (attempt < maxAttempts && isTransient) {
                    continue
                }
                ToolExecutionResult(false, e.localizedMessage ?: "Tool execution error.", verified = false)
            }
            if (result.success) break
            val isTransientMsg = "timeout" in result.message.lowercase() || "503" in result.message || "429" in result.message
            if (attempt >= maxAttempts || !isTransientMsg) break
        }

        val verifiedResult = if (result.success) verifyOutcome(proposal, result) else result
        persistAudit(auditId, proposal, paramsJson, verifiedResult)
        aiMemoryRepo.recordToolExecution(
            toolName = proposal.tool,
            status = if (verifiedResult.success) "SUCCESS" else "FAILED",
            error = if (verifiedResult.success) "" else verifiedResult.message
        )
        return verifiedResult
    }

    private suspend fun executeToolInternal(
        proposal: ToolProposal,
        searchProviderType: SearchProviderType
    ): ToolExecutionResult = when (proposal.tool) {
        "list_tasks" -> execListTasks(proposal.params)
        "search_notes" -> execSearchNotes(proposal.params)
        "search_memories" -> execSearchMemories(proposal.params)
        "search_conversations" -> execSearchConversations(proposal.params)
        "list_calendar_events" -> execListCalendarEvents(proposal.params)
        "summarize_finance_month" -> execSummarizeFinanceMonth()
        "get_notifications_summary" -> execGetNotificationsSummary()
        "create_task" -> execCreateTask(proposal.params)
        "complete_task" -> execCompleteTask(proposal.params)
        "create_reminder" -> execCreateReminder(proposal.params)
        "create_note" -> execCreateNote(proposal.params)
        "create_goal" -> execCreateGoal(proposal.params)
        "schedule_event" -> execScheduleEvent(proposal.params)
        "log_expense_pkr" -> execLogFinance(proposal.params, TransactionType.EXPENSE)
        "log_income_pkr" -> execLogFinance(proposal.params, TransactionType.INCOME)
        "save_memory" -> execSaveMemory(proposal.params)
        "web_search" -> execWebSearch(proposal.params, searchProviderType)
        "launch_app" -> execLaunchApp(proposal.params)
        "lookup_contact" -> execLookupContact(proposal.params)
        "open_device_settings" -> execOpenSettings(proposal.params)
        "prepare_message" -> execPrepareMessage(proposal.params)
        "queue_message" -> execQueueMessage(proposal.params)
        "create_dynamic_page" -> execCreateDynamicPage(proposal.params)
        "start_focus_mode" -> execStartFocusMode(proposal.params)
        "stop_focus_mode" -> execStopFocusMode()
        "set_offline_mode" -> execSetOfflineMode(proposal.params)
        "update_setting" -> execUpdateSetting(proposal.params)
        "configure_provider_prompt" -> execConfigureProviderPrompt(proposal.params)
        "manage_integration" -> execManageIntegration(proposal.params)
        "launch_device_control" -> execLaunchDeviceControl(proposal.params)
        "dev_inspect_proposal" -> execDevInspectProposal(proposal.params)
        "ws_list_accounts",
        "ws_search_gmail",
        "ws_read_email",
        "ws_list_email_attachments",
        "ws_download_attachment",
        "ws_save_attachment_to_drive",
        "ws_search_drive",
        "ws_list_drive_folders",
        "ws_drive_file_meta",
        "ws_read_drive_doc",
        "ws_upload_file_to_drive",
        "ws_create_backup",
        "ws_list_backups",
        "ws_restore_backup" -> {
            workspaceToolExecutor?.execute(proposal.tool, proposal.params)
                ?: ToolExecutionResult(false, "Google Workspace plugin is not configured.", verified = false)
        }
        else -> ToolExecutionResult(false, "Unknown tool.", verified = false)
    }

    private suspend fun checkPrivacyPermission(proposal: ToolProposal): String? {
        val prefs = preferencesRepo?.preferencesFlow?.first() ?: return null
        return when (proposal.tool) {
            "web_search" -> {
                if (!prefs.isExternalSearchPermitted()) {
                    aiMemoryRepo.logPrivacyAccess(
                        category = "EXTERNAL_SEARCH",
                        actor = "Agent tool: web_search",
                        detail = "Blocked search '${proposal.params["query"].orEmpty()}'",
                        allowed = false
                    )
                    "External web search is blocked by Privacy Center or Offline Mode."
                } else null
            }
            "save_memory" -> {
                if (!prefs.memoryEnabled || !prefs.privacyCategories.shareMemoriesWithAi) {
                    aiMemoryRepo.logPrivacyAccess(
                        category = "MEMORY_WRITE",
                        actor = "Agent tool: save_memory",
                        detail = "Blocked saving memory while memory storage is disabled",
                        allowed = false
                    )
                    "Persistent AI memory is disabled in Privacy Center."
                } else null
            }
            "lookup_contact" -> {
                if (!prefs.privacyCategories.allowContactsTool) {
                    aiMemoryRepo.logPrivacyAccess(
                        category = "CONTACTS_TOOL",
                        actor = "Agent tool: lookup_contact",
                        detail = "Blocked contact lookup by Privacy Center",
                        allowed = false
                    )
                    "Contacts access by AI tools is disabled in Privacy Center."
                } else null
            }
            "summarize_finance_month" -> {
                if (!prefs.privacyCategories.shareFinanceSummary) {
                    aiMemoryRepo.logPrivacyAccess(
                        category = "FINANCE_SUMMARY",
                        actor = "Agent tool: summarize_finance_month",
                        detail = "Blocked finance summary while Finance sharing is disabled",
                        allowed = false
                    )
                    "Finance summary sharing with AI is disabled in Privacy Center."
                } else null
            }
            "search_memories" -> {
                if (!prefs.memoryEnabled || !prefs.privacyCategories.shareMemoriesWithAi) {
                    "Memory sharing with AI is disabled in Privacy Center."
                } else null
            }
            "search_conversations" -> {
                if (!prefs.privacyCategories.shareConversationsWithAi) {
                    "Conversation history sharing with AI is disabled in Privacy Center."
                } else null
            }
            "list_tasks", "list_calendar_events", "search_notes" -> {
                if (!prefs.privacyCategories.shareTasksAndSchedule) {
                    "Tasks, notes & schedule sharing is disabled in Privacy Center."
                } else null
            }
            "get_notifications_summary" -> {
                if (!prefs.notificationsEnabled || !prefs.privacyCategories.shareNotificationsWithAi) {
                    aiMemoryRepo.logPrivacyAccess(
                        category = "NOTIFICATIONS_FEED",
                        actor = "Agent tool: get_notifications_summary",
                        detail = "Blocked notification summary while notification sharing is disabled",
                        allowed = false
                    )
                    "Device notification sharing with AI is disabled in Privacy Center."
                } else null
            }
            "manage_integration" -> {
                val action = proposal.params["action"].orEmpty().lowercase()
                if (action !in setOf("", "list") &&
                    (prefs.masterExternalLockdown || prefs.offlineModeEnabled || prefs.privacyMode == PrivacyMode.LOCAL_PRIVATE)
                ) {
                    aiMemoryRepo.logPrivacyAccess(
                        category = "EXTERNAL_INTEGRATION",
                        actor = "Agent tool: manage_integration",
                        detail = "Blocked remote connector test during Lockdown/Offline mode",
                        allowed = false
                    )
                    "External integration tests are blocked while Master Lockdown, Offline Mode, or Local Private mode is active."
                } else null
            }
            "ws_list_accounts",
            "ws_search_gmail",
            "ws_read_email",
            "ws_list_email_attachments",
            "ws_download_attachment",
            "ws_save_attachment_to_drive",
            "ws_search_drive",
            "ws_list_drive_folders",
            "ws_drive_file_meta",
            "ws_read_drive_doc",
            "ws_upload_file_to_drive",
            "ws_create_backup",
            "ws_list_backups",
            "ws_restore_backup" -> workspaceToolExecutor?.checkWorkspaceToolPrivacy(proposal.tool)
            else -> null
        }
    }

    private suspend fun verifyOutcome(
        proposal: ToolProposal,
        initial: ToolExecutionResult
    ): ToolExecutionResult {
        val verified: Boolean? = when (proposal.tool) {
            "create_task" -> {
                val title = proposal.params["title"].orEmpty().trim()
                productivityRepo.tasks.first().any { it.title.equals(title, ignoreCase = true) }
            }
            "complete_task" -> {
                val query = proposal.params["taskTitleQuery"].orEmpty().trim()
                query.isNotEmpty() && productivityRepo.tasks.first().any {
                    it.isCompleted && it.title.contains(query, ignoreCase = true)
                }
            }
            "create_reminder" -> {
                val title = proposal.params["title"].orEmpty().trim()
                val notes = proposal.params["notes"].orEmpty()
                val minutes = (proposal.params["minutesFromNow"]?.toLongOrNull() ?: 30L).coerceIn(1L, 525600L)
                val expectedTrigger = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(minutes)
                title.isNotEmpty() && productivityRepo.reminders.first().any {
                    it.title == title &&
                        it.notes == notes &&
                        kotlin.math.abs(it.triggerAtMillis - expectedTrigger) < TimeUnit.MINUTES.toMillis(2)
                }
            }
            "schedule_event" -> {
                val title = proposal.params["title"].orEmpty().trim()
                val daysOffset = proposal.params["daysFromToday"]?.toLongOrNull()?.coerceIn(0L, 365L) ?: 0L
                val hour = proposal.params["startHour"]?.toIntOrNull()?.coerceIn(0, 23) ?: 9
                val minute = proposal.params["startMinute"]?.toIntOrNull()?.coerceIn(0, 59) ?: 0
                val duration = proposal.params["durationMinutes"]?.toIntOrNull()?.coerceIn(15, 480) ?: 60
                val expectedDate = LocalDate.now().plusDays(daysOffset).toEpochDay()
                title.isNotEmpty() && productivityRepo.plannerEvents.first().any {
                    it.title == title &&
                        it.dateEpochDay == expectedDate &&
                        it.startMinuteOfDay == hour * 60 + minute &&
                        it.durationMinutes == duration
                }
            }
            "log_expense_pkr", "log_income_pkr" -> {
                val type = if (proposal.tool == "log_income_pkr") TransactionType.INCOME.name else TransactionType.EXPENSE.name
                val title = proposal.params["title"].orEmpty().trim().ifBlank { type }
                val amount = proposal.params["amountPkr"]?.toDoubleOrNull() ?: 0.0
                val category = proposal.params["category"].orEmpty().ifBlank { "Other" }
                amount > 0.0 && lifeModulesRepo.transactions.first().any {
                    it.type == type &&
                        it.title == title &&
                        it.amountPkr == amount &&
                        it.category == category &&
                        it.dateEpochDay == LocalDate.now().toEpochDay()
                }
            }
            "queue_message" -> {
                val queueId = Regex("""\[queueId=(\d+)]""")
                    .find(initial.message)?.groupValues?.getOrNull(1)?.toLongOrNull()
                val channel = runCatching {
                    QueuedMessageChannel.valueOf(proposal.params["channel"].orEmpty().uppercase())
                }.getOrDefault(QueuedMessageChannel.SMS)
                val recipient = proposal.params["recipient"].orEmpty().trim()
                val subject = proposal.params["subject"].orEmpty()
                val body = proposal.params["body"].orEmpty().trim()
                val saved = queueId?.let { aiMemoryRepo.getQueuedMessageById(it) }
                saved != null &&
                    saved.channel == channel.name &&
                    saved.recipient == recipient &&
                    saved.subject == subject.trim() &&
                    saved.body == body
            }
            "create_note" -> {
                val title = proposal.params["title"].orEmpty().trim().ifBlank { "PDA Note" }
                productivityRepo.notes.first().any { it.title.equals(title, ignoreCase = true) }
            }
            "create_goal" -> {
                val title = proposal.params["title"].orEmpty().trim()
                productivityRepo.goals.first().any { it.title.equals(title, ignoreCase = true) }
            }
            "save_memory" -> {
                val title = proposal.params["title"].orEmpty().trim()
                aiMemoryRepo.memories.first().any { it.title.equals(title, ignoreCase = true) }
            }
            "create_dynamic_page" -> {
                val slug = DynamicPageSchemaEngine.generateSlug(proposal.params["title"].orEmpty())
                aiMemoryRepo.getDynamicPageBySlug(slug) != null
            }
            "start_focus_mode" -> {
                val repo = preferencesRepo ?: return ToolExecutionResult(
                    false,
                    "Focus Mode verification unavailable: preferences repository is not configured.",
                    verified = false
                )
                val title = proposal.params["title"].orEmpty().ifBlank { "Deep Focus" }
                val durationMinutes = proposal.params["durationMinutes"]?.toIntOrNull()?.coerceIn(5, 480) ?: 30
                val allowedActivities = proposal.params["allowedActivities"].orEmpty()
                    .ifBlank { "Tasks, Notes, Offline Assistant" }
                val prefs = repo.preferencesFlow.first()
                val expectedRemaining = TimeUnit.MINUTES.toMillis(durationMinutes.toLong())
                prefs.focusModeActive &&
                    prefs.focusModeTitle == title &&
                    prefs.focusModeAllowedActivities == allowedActivities &&
                    kotlin.math.abs(
                        (prefs.focusModeEndMillis - System.currentTimeMillis()) - expectedRemaining
                    ) < TimeUnit.MINUTES.toMillis(2)
            }
            "stop_focus_mode" -> {
                val repo = preferencesRepo ?: return ToolExecutionResult(
                    false,
                    "Focus Mode verification unavailable: preferences repository is not configured.",
                    verified = false
                )
                val prefs = repo.preferencesFlow.first()
                !prefs.focusModeActive && prefs.focusModeEndMillis == 0L
            }
            "set_offline_mode" -> {
                val repo = preferencesRepo ?: return ToolExecutionResult(
                    false,
                    "Offline Mode verification unavailable: preferences repository is not configured.",
                    verified = false
                )
                val expectedEnabled = proposal.params["enabled"]?.toBooleanStrictOrNull() ?: true
                repo.preferencesFlow.first().offlineModeEnabled == expectedEnabled
            }
            "update_setting" -> verifySettingReadback(proposal.params)
            else -> null
        }
        return when (verified) {
            true -> initial.copy(verified = true)
            false -> ToolExecutionResult(
                success = false,
                message = "Verification check did not find the expected saved state for ${proposal.tool}.",
                verified = false
            )
            null -> initial.copy(
                verified = false,
                message = "${initial.message} Execution completed, but PDA has no independent read-back verifier for this action."
            )
        }
    }

    private suspend fun persistAudit(
        auditId: Long?,
        proposal: ToolProposal,
        paramsJson: String,
        result: ToolExecutionResult
    ) {
        val finalStatus = if (result.success) AgentActionStatus.EXECUTED else AgentActionStatus.FAILED
        if (auditId != null) {
            aiMemoryRepo.updateAuditStatus(
                auditId = auditId,
                toolName = proposal.tool,
                plannedSummary = proposal.summary,
                parametersJson = paramsJson,
                status = finalStatus,
                resultSummary = result.message
            )
        } else {
            aiMemoryRepo.recordAuditEntry(
                toolName = proposal.tool,
                plannedSummary = proposal.summary,
                parametersJson = paramsJson,
                status = finalStatus,
                resultSummary = result.message
            )
        }
    }

    private suspend fun execCreateTask(params: Map<String, String>): ToolExecutionResult {
        val title = params["title"].orEmpty().trim()
        if (title.isEmpty()) return ToolExecutionResult(false, "Task title is required.")
        val priority = runCatching {
            TaskPriority.valueOf(params["priority"].orEmpty().uppercase())
        }.getOrDefault(TaskPriority.MEDIUM)
        val daysOffset = params["dueDaysFromToday"]?.toLongOrNull() ?: 0L
        val dueDate = LocalDate.now().plusDays(daysOffset.coerceIn(0, 365)).toEpochDay()
        val category = params["category"].orEmpty().ifBlank { "Personal" }
        val desc = params["description"].orEmpty()

        productivityRepo.saveTask(
            TaskEntity(
                title = title,
                description = desc,
                priority = priority.name,
                category = category,
                dueDateEpochDay = dueDate
            )
        )
        return ToolExecutionResult(true, "Created task \"$title\" (${priority.label}, $category).")
    }

    private suspend fun execCompleteTask(params: Map<String, String>): ToolExecutionResult {
        val query = params["taskTitleQuery"].orEmpty().trim().lowercase()
        if (query.isEmpty()) return ToolExecutionResult(false, "Task query is required.")
        val tasks = productivityRepo.tasks.first()
        val match = tasks.firstOrNull { !it.isCompleted && it.title.lowercase().contains(query) }
            ?: return ToolExecutionResult(false, "No open task matching \"$query\" found.")
        productivityRepo.toggleTaskComplete(match)
        return ToolExecutionResult(true, "Marked \"${match.title}\" as completed.")
    }

    private suspend fun execCreateReminder(params: Map<String, String>): ToolExecutionResult {
        val title = params["title"].orEmpty().trim()
        if (title.isEmpty()) return ToolExecutionResult(false, "Reminder title is required.")
        val minutes = (params["minutesFromNow"]?.toLongOrNull() ?: 30L).coerceIn(1L, 525600L)
        val recurrence = runCatching {
            RecurrenceType.valueOf(params["recurrence"].orEmpty().uppercase())
        }.getOrDefault(RecurrenceType.NONE)
        val triggerAt = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(minutes)
        val reminder = ReminderEntity(
            title = title,
            notes = params["notes"].orEmpty(),
            triggerAtMillis = triggerAt,
            recurrence = recurrence.name
        )
        val id = productivityRepo.saveReminder(reminder)
        reminderScheduler.scheduleReminder(reminder.copy(id = id))
        return ToolExecutionResult(true, "Scheduled reminder \"$title\" in $minutes min.")
    }

    private suspend fun execCreateNote(params: Map<String, String>): ToolExecutionResult {
        val title = params["title"].orEmpty().trim().ifBlank { "PDA Note" }
        val content = params["content"].orEmpty().trim()
        if (content.isEmpty()) return ToolExecutionResult(false, "Note content cannot be empty.")
        val category = params["category"].orEmpty().ifBlank { "General" }
        productivityRepo.saveNote(NoteEntity(title = title, content = content, category = category))
        return ToolExecutionResult(true, "Saved note \"$title\" in $category.")
    }

    private suspend fun execCreateGoal(params: Map<String, String>): ToolExecutionResult {
        val title = params["title"].orEmpty().trim()
        if (title.isEmpty()) return ToolExecutionResult(false, "Goal title is required.")
        val daysOffset = params["targetDaysFromToday"]?.toLongOrNull()?.coerceIn(1L, 3650L) ?: 30L
        val targetDate = LocalDate.now().plusDays(daysOffset).toEpochDay()
        val category = params["category"].orEmpty().ifBlank { "Personal" }
        productivityRepo.saveGoal(
            GoalEntity(title = title, category = category, targetDateEpochDay = targetDate)
        )
        return ToolExecutionResult(true, "Created goal \"$title\" ($category).")
    }

    private suspend fun execScheduleEvent(params: Map<String, String>): ToolExecutionResult {
        val title = params["title"].orEmpty().trim()
        if (title.isEmpty()) return ToolExecutionResult(false, "Event title is required.")
        val daysOffset = params["daysFromToday"]?.toLongOrNull()?.coerceIn(0L, 365L) ?: 0L
        val startHour = params["startHour"]?.toIntOrNull()?.coerceIn(0, 23) ?: 9
        val startMinute = params["startMinute"]?.toIntOrNull()?.coerceIn(0, 59) ?: 0
        val duration = params["durationMinutes"]?.toIntOrNull()?.coerceIn(15, 480) ?: 60
        val date = LocalDate.now().plusDays(daysOffset).toEpochDay()
        productivityRepo.savePlannerEvent(
            PlannerEventEntity(
                title = title,
                dateEpochDay = date,
                startMinuteOfDay = startHour * 60 + startMinute,
                durationMinutes = duration,
                category = params["category"].orEmpty().ifBlank { "Schedule" }
            )
        )
        return ToolExecutionResult(true, "Scheduled \"$title\" at %02d:%02d.".format(startHour, startMinute))
    }

    private suspend fun execLogFinance(
        params: Map<String, String>,
        type: TransactionType
    ): ToolExecutionResult {
        val title = params["title"].orEmpty().trim().ifBlank { type.name }
        val amount = params["amountPkr"]?.toDoubleOrNull() ?: 0.0
        if (amount <= 0.0) return ToolExecutionResult(false, "Amount in PKR must be greater than 0.")
        val category = params["category"].orEmpty().ifBlank { "Other" }
        lifeModulesRepo.addTransaction(
            FinanceTransactionEntity(
                type = type.name,
                amountPkr = amount,
                category = category,
                title = title,
                dateEpochDay = LocalDate.now().toEpochDay()
            )
        )
        return ToolExecutionResult(
            true,
            "Recorded ${type.name.lowercase()} PKR ${"%.0f".format(amount)} for \"$title\"."
        )
    }

    private suspend fun execSaveMemory(params: Map<String, String>): ToolExecutionResult {
        val sec = securityCenterManager
        if (sec == null || !sec.isScopeUnlockedInSession(SecurityScope.CODE_A)) {
            return ToolExecutionResult(
                false,
                when {
                    sec == null -> "Code A (Personal Identity & Memory) is locked: Security Center unavailable."
                    sec.isScopeConfigured(SecurityScope.CODE_A) ->
                        "Code A (Personal Identity & Memory) is locked. Unlock Code A in Security Center first."
                    else ->
                        "Code A (Personal Identity & Memory) is not configured yet. Configure Code A in Security Center first."
                },
                verified = false
            )
        }
        val title = params["title"].orEmpty().trim()
        val content = params["content"].orEmpty().trim()
        if (title.isEmpty() || content.isEmpty()) {
            return ToolExecutionResult(false, "Memory title and content are required.")
        }
        val category = runCatching {
            MemoryCategory.valueOf(params["category"].orEmpty().uppercase())
        }.getOrDefault(MemoryCategory.USER_FACT)
        val sensitive = params["isSensitive"]?.toBooleanStrictOrNull() ?: false
        aiMemoryRepo.saveMemory(
            MemoryEntity(
                category = category.name,
                title = title,
                content = content,
                userApproved = true,
                isSensitive = sensitive
            )
        )
        return ToolExecutionResult(true, "Saved memory \"$title\" under ${category.label}.")
    }

    private suspend fun execWebSearch(
        params: Map<String, String>,
        providerType: SearchProviderType
    ): ToolExecutionResult {
        val query = params["query"].orEmpty().trim()
        if (query.isEmpty()) return ToolExecutionResult(false, "Search query is empty.")
        return when (val outcome = searchProvider.search(query, providerType)) {
            is SearchOutcome.Success -> {
                aiMemoryRepo.logPrivacyAccess(
                    category = "EXTERNAL_SEARCH",
                    actor = outcome.providerLabel,
                    detail = "Query '$query' (${outcome.hits.size} hits)",
                    allowed = true
                )
                outcome.hits.forEach { hit ->
                    aiMemoryRepo.saveResearchItem(
                        ResearchItemEntity(
                            query = query,
                            title = hit.title,
                            url = hit.url,
                            summary = hit.summary,
                            providerName = hit.providerName,
                            isSaved = false
                        )
                    )
                }
                val top = outcome.hits.take(3).joinToString("\n") { "• ${it.title}: ${it.summary.take(90)} (${it.url})" }
                ToolExecutionResult(
                    true,
                    if (outcome.hits.isEmpty()) "No results found via ${outcome.providerLabel}."
                    else "Found ${outcome.hits.size} results via ${outcome.providerLabel} (saved to Research):\n$top"
                )
            }
            is SearchOutcome.Unavailable -> ToolExecutionResult(false, outcome.reason)
            is SearchOutcome.Error -> ToolExecutionResult(false, outcome.message)
        }
    }

    private fun execLaunchApp(params: Map<String, String>): ToolExecutionResult {
        val appName = params["appName"].orEmpty().trim()
        if (appName.isEmpty()) return ToolExecutionResult(false, "App name is required.")
        val res = deviceManager.launchAppByNameOrPackage(appName)
        return res.fold(
            onSuccess = { ToolExecutionResult(true, it) },
            onFailure = { ToolExecutionResult(false, it.message ?: "Unable to launch app.") }
        )
    }

    private suspend fun execLookupContact(params: Map<String, String>): ToolExecutionResult {
        val query = params["nameQuery"].orEmpty().trim()
        if (query.isEmpty()) return ToolExecutionResult(false, "Contact name is required.")
        val res = deviceManager.lookupContacts(query)
        return res.fold(
            onSuccess = { contacts ->
                aiMemoryRepo.logPrivacyAccess(
                    category = "CONTACTS_TOOL",
                    actor = "Device Contacts",
                    detail = "Lookup '$query' -> ${contacts.size} matches",
                    allowed = true
                )
                if (contacts.isEmpty()) {
                    ToolExecutionResult(true, "No contacts matching \"$query\" found.")
                } else {
                    val summary = contacts.take(4).joinToString("\n") { "${it.name}: ${it.phone}" }
                    ToolExecutionResult(true, "Contacts found:\n$summary")
                }
            },
            onFailure = { ToolExecutionResult(false, it.message ?: "Contacts lookup unavailable.") }
        )
    }

    private fun execOpenSettings(params: Map<String, String>): ToolExecutionResult {
        val type = params["settingType"].orEmpty().ifBlank { "system" }
        val res = deviceManager.openDeviceSettings(type)
        return res.fold(
            onSuccess = { ToolExecutionResult(true, it) },
            onFailure = { ToolExecutionResult(false, it.message ?: "Failed to open settings.") }
        )
    }

    private fun execPrepareMessage(params: Map<String, String>): ToolExecutionResult {
        val channel = params["channel"].orEmpty().lowercase()
        val recipient = params["recipient"].orEmpty().trim()
        val subject = params["subject"].orEmpty().trim()
        val body = params["body"].orEmpty().trim()
        if (recipient.isEmpty()) {
            return ToolExecutionResult(false, "Message recipient is required.")
        }
        val res = if (channel == "sms" || channel == "text") {
            deviceManager.prepareSmsDraft(recipient, body)
        } else {
            deviceManager.prepareEmailDraft(recipient, subject, body)
        }
        return res.fold(
            onSuccess = { ToolExecutionResult(true, it) },
            onFailure = { ToolExecutionResult(false, it.message ?: "Could not open draft composer.") }
        )
    }

    private suspend fun execQueueMessage(params: Map<String, String>): ToolExecutionResult {
        val mgr = queueManager ?: return ToolExecutionResult(false, "Offline Message Queue unavailable.")
        val channel = runCatching {
            QueuedMessageChannel.valueOf(params["channel"].orEmpty().uppercase())
        }.getOrDefault(QueuedMessageChannel.SMS)
        val recipient = params["recipient"].orEmpty().trim()
        val body = params["body"].orEmpty().trim()
        if (recipient.isBlank() || body.isBlank()) {
            return ToolExecutionResult(false, "Recipient and message body are required.")
        }
        val delayMin = params["delayMinutes"]?.toLongOrNull()?.coerceIn(0L, 10080L) ?: 0L
        val preApproved = params["preApproved"]?.toBooleanStrictOrNull() ?: false
        val saved = mgr.enqueueMessage(
            channel = channel,
            recipient = recipient,
            subject = params["subject"].orEmpty(),
            body = body,
            scheduledAtMillis = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(delayMin),
            preApproved = preApproved
        )
        return ToolExecutionResult(
            true,
            "Queued ${channel.label} to \"$recipient\" (status: ${saved.status}) [queueId=${saved.id}]."
        )
    }

    private suspend fun execCreateDynamicPage(params: Map<String, String>): ToolExecutionResult {
        val title = params["title"].orEmpty().trim()
        if (title.isEmpty()) return ToolExecutionResult(false, "Page title is required.")
        val fields = DynamicPageSchemaEngine.parseShorthandFields(params["fields"].orEmpty())
        val schema = DynamicPageSchemaDefinition(fields = fields)
        val valid = DynamicPageSchemaEngine.validateSchema(schema)
            .getOrElse { return ToolExecutionResult(false, it.message ?: "Invalid schema") }
        val slug = DynamicPageSchemaEngine.generateSlug(title)
        val schemaJson = DynamicPageSchemaEngine.encodeSchema(valid)
        aiMemoryRepo.saveDynamicPage(
            DynamicPageEntity(
                slug = slug,
                title = title,
                description = params["description"].orEmpty().ifBlank { "Created by PDA Assistant" },
                schemaJson = schemaJson
            )
        )
        return ToolExecutionResult(true, "Created Dynamic Page \"$title\" with ${fields.size} fields.")
    }

    private suspend fun execStartFocusMode(params: Map<String, String>): ToolExecutionResult {
        val mgr = focusModeManager ?: return ToolExecutionResult(false, "Focus Mode manager unavailable.")
        val title = params["title"].orEmpty().ifBlank { "Deep Focus" }
        val mins = params["durationMinutes"]?.toIntOrNull()?.coerceIn(5, 480) ?: 30
        val allowed = params["allowedActivities"].orEmpty().ifBlank { "Tasks, Notes, Offline Assistant" }
        val res = mgr.startFocusSession(title, mins, allowed, enableSystemDndIfGranted = true)
        return ToolExecutionResult(true, res.message)
    }

    private suspend fun execStopFocusMode(): ToolExecutionResult {
        val mgr = focusModeManager ?: return ToolExecutionResult(false, "Focus Mode manager unavailable.")
        val res = mgr.stopFocusSession()
        return ToolExecutionResult(true, res.message)
    }

    private suspend fun execSetOfflineMode(params: Map<String, String>): ToolExecutionResult {
        val sec = securityCenterManager
        if (sec == null || !sec.isScopeUnlockedInSession(SecurityScope.CODE_B)) {
            return ToolExecutionResult(
                false,
                when {
                    sec == null -> "Code B (Sensitive Operations Access) is locked: Security Center unavailable before toggling Offline Mode."
                    sec.isScopeConfigured(SecurityScope.CODE_B) ->
                        "Code B (Sensitive Operations Access) is locked. Unlock Code B in Security Center or API Management before toggling Offline Mode."
                    else ->
                        "Code B (Sensitive Operations Access) is not configured yet. Configure Code B in Security Center before toggling Offline Mode via AI."
                },
                verified = false
            )
        }
        val repo = preferencesRepo ?: return ToolExecutionResult(false, "Preferences unavailable.")
        val enabled = params["enabled"]?.toBooleanStrictOrNull() ?: true
        repo.updateOfflineModeEnabled(enabled)
        return ToolExecutionResult(
            true,
            if (enabled) "Offline Mode enabled. External AI & integrations paused." else "Offline Mode disabled."
        )
    }

    private fun isSensitiveSettingKey(setting: String): Boolean {
        val key = setting.trim().lowercase()
        return key in setOf("default_provider", "provider", "ai_provider", "privacy_mode", "offline_mode", "lockdown", "memory")
    }

    suspend fun previewSettingChange(settingRaw: String, valueRaw: String): ToolExecutionResult {
        val repo = preferencesRepo ?: return ToolExecutionResult(false, "Preferences unavailable.")
        val setting = normalizeSettingKey(settingRaw)
        val value = valueRaw.trim()
        if (SecurityCenterManager.isRestrictedSecurityKey(settingRaw) || SecurityCenterManager.isRestrictedSecurityKey(setting)) {
            return ToolExecutionResult(
                false,
                "Blocked: Security codes (Code A / Code B), recovery codes, and API keys cannot be inspected or modified via chat."
            )
        }
        val prefs = repo.preferencesFlow.first()
        val pair: Pair<String, String> = when (setting) {
            "language" -> prefs.language.label to parseLanguageValue(value).label
            "theme" -> prefs.themeMode.label to parseThemeValue(value).label
            "accent_palette" -> prefs.accentPalette.displayName to parseAccentPalette(value).displayName
            "tts" -> (if (prefs.ttsEnabled) "ON" else "OFF") to (if (parseBoolValue(value)) "ON" else "OFF")
            "notifications" -> (if (prefs.notificationsEnabled) "ON" else "OFF") to (if (parseBoolValue(value)) "ON" else "OFF")
            "memory" -> (if (prefs.memoryEnabled) "ON" else "OFF") to (if (parseBoolValue(value)) "ON" else "OFF")
            "wake_phrase" -> (if (prefs.inAppWakePhraseEnabled) "ON" else "OFF") to (if (parseBoolValue(value)) "ON" else "OFF")
            "voice_command_routing" -> (if (prefs.voiceCommandRoutingEnabled) "ON" else "OFF") to (if (parseBoolValue(value)) "ON" else "OFF")
            "offline_mode" -> (if (prefs.offlineModeEnabled) "ON" else "OFF") to (if (parseBoolValue(value)) "ON" else "OFF")
            "local_ai" -> (if (prefs.localAiEnabled) "ON" else "OFF") to (if (parseBoolValue(value)) "ON" else "OFF")
            "focus_blocking_feature" -> (if (prefs.focusBlockingFeatureEnabled) "ON" else "OFF") to (if (parseBoolValue(value)) "ON" else "OFF")
            "exam_planner" -> (if (prefs.examPlannerEnabled) "ON" else "OFF") to (if (parseBoolValue(value)) "ON" else "OFF")
            "default_provider" -> {
                val cur = aiMemoryRepo.getAiProvidersSync().firstOrNull { it.isDefault }?.name ?: "None"
                val target = resolveProviderByQuery(value)?.name ?: "Unmatched ($value)"
                cur to target
            }
            else -> return ToolExecutionResult(false, "Unknown setting '$settingRaw'.")
        }
        val (currentLabel, proposedLabel) = pair
        return ToolExecutionResult(
            success = true,
            message = "Setting: $setting\nCurrent: $currentLabel\nProposed: $proposedLabel"
        )
    }

    private suspend fun execUpdateSetting(params: Map<String, String>): ToolExecutionResult {
        val repo = preferencesRepo ?: return ToolExecutionResult(false, "Preferences unavailable.")
        val rawSetting = params["setting"].orEmpty()
        val setting = normalizeSettingKey(rawSetting)
        val value = params["value"].orEmpty().trim()

        if (SecurityCenterManager.isRestrictedSecurityKey(rawSetting) || SecurityCenterManager.isRestrictedSecurityKey(setting)) {
            return ToolExecutionResult(
                false,
                "Security restriction: Code A, Code B, recovery codes, and API keys can only be viewed or changed manually inside Security Center or API Management.",
                verified = false
            )
        }

        val sec = securityCenterManager
        if (isSensitiveSettingKey(setting) && (sec == null || !sec.isScopeUnlockedInSession(SecurityScope.CODE_B))) {
            return ToolExecutionResult(
                false,
                when {
                    sec == null -> "Code B (Sensitive Operations Access) is locked: Security Center unavailable before changing '$setting'."
                    sec.isScopeConfigured(SecurityScope.CODE_B) ->
                        "Code B (Sensitive Operations Access) is locked. Unlock Code B in Security Center or API Management before changing '$setting'."
                    else ->
                        "Code B is not configured yet. Configure Code B in Security Center before changing '$setting'."
                },
                verified = false
            )
        }

        val outcome = when (setting) {
            "language" -> {
                val lang = parseLanguageValue(value)
                repo.updateLanguage(lang)
                ToolExecutionResult(true, "Language updated to ${lang.label}.")
            }
            "theme" -> {
                val mode = parseThemeValue(value)
                repo.updateThemeMode(mode)
                ToolExecutionResult(true, "Theme set to ${mode.label}.")
            }
            "accent_palette" -> {
                val palette = parseAccentPalette(value)
                repo.updateAccentPalette(palette)
                ToolExecutionResult(true, "Accent palette set to ${palette.displayName}.")
            }
            "tts" -> {
                val enabled = parseBoolValue(value)
                val rate = repo.preferencesFlow.first().ttsSpeechRate
                repo.updateTtsSettings(enabled, rate)
                ToolExecutionResult(true, "Voice speech (TTS) ${if (enabled) "enabled" else "disabled"}.")
            }
            "notifications" -> {
                val enabled = parseBoolValue(value)
                repo.updateNotificationsEnabled(enabled)
                ToolExecutionResult(true, "Notifications ${if (enabled) "enabled" else "disabled"}.")
            }
            "memory" -> {
                val enabled = parseBoolValue(value)
                repo.updateMemoryEnabled(enabled)
                ToolExecutionResult(true, "Persistent Memory ${if (enabled) "enabled" else "disabled"}.")
            }
            "wake_phrase" -> {
                val enabled = parseBoolValue(value)
                repo.updateInAppWakePhrase(enabled)
                ToolExecutionResult(true, "Wake phrase detection ${if (enabled) "enabled" else "disabled"}.")
            }
            "voice_command_routing" -> {
                val enabled = parseBoolValue(value)
                repo.updateVoiceCommandRoutingEnabled(enabled)
                ToolExecutionResult(true, "Voice command routing ${if (enabled) "enabled" else "disabled"}.")
            }
            "offline_mode" -> {
                val enabled = parseBoolValue(value)
                repo.updateOfflineModeEnabled(enabled)
                ToolExecutionResult(true, "Dedicated Offline Mode ${if (enabled) "enabled" else "disabled"}.")
            }
            "local_ai" -> {
                val enabled = parseBoolValue(value)
                if (localLlmManager != null) {
                    localLlmManager.setLocalAiEnabled(enabled)
                } else {
                    repo.updateLocalAiEnabled(enabled)
                }
                ToolExecutionResult(true, "Local AI ${if (enabled) "enabled (on-demand)" else "disabled and RAM released"}.")
            }
            "focus_blocking_feature" -> {
                val enabled = parseBoolValue(value)
                repo.updateFocusBlockingFeatureEnabled(enabled)
                ToolExecutionResult(true, "Optional Focus Distraction Blocking ${if (enabled) "enabled" else "disabled"}.")
            }
            "exam_planner" -> {
                val enabled = parseBoolValue(value)
                repo.updateExamPlannerEnabled(enabled)
                ToolExecutionResult(true, "Exam & Study Planner ${if (enabled) "enabled" else "disabled"}.")
            }
            "default_provider" -> {
                val target = resolveProviderByQuery(value)
                    ?: return ToolExecutionResult(false, "No enabled AI provider matched \"$value\".", verified = false)
                aiMemoryRepo.setDefaultAiProvider(target.id)
                ToolExecutionResult(true, "Default AI provider switched to ${target.name} (${target.modelName}).")
            }
            else -> return ToolExecutionResult(false, "Unknown setting '$rawSetting'.", verified = false)
        }
        if (outcome.success && !isSensitiveSettingKey(setting)) {
            sec?.markOrdinarySettingsAuthorized()
        }
        return outcome
    }

    private suspend fun verifySettingReadback(params: Map<String, String>): Boolean {
        val repo = preferencesRepo ?: return false
        val setting = normalizeSettingKey(params["setting"].orEmpty())
        val value = params["value"].orEmpty().trim()
        val prefs = repo.preferencesFlow.first()
        return when (setting) {
            "language" -> prefs.language == parseLanguageValue(value)
            "theme" -> prefs.themeMode == parseThemeValue(value)
            "accent_palette" -> prefs.accentPalette == parseAccentPalette(value)
            "tts" -> prefs.ttsEnabled == parseBoolValue(value)
            "notifications" -> prefs.notificationsEnabled == parseBoolValue(value)
            "memory" -> prefs.memoryEnabled == parseBoolValue(value)
            "wake_phrase" -> prefs.inAppWakePhraseEnabled == parseBoolValue(value)
            "voice_command_routing" -> prefs.voiceCommandRoutingEnabled == parseBoolValue(value)
            "offline_mode" -> prefs.offlineModeEnabled == parseBoolValue(value)
            "local_ai" -> prefs.localAiEnabled == parseBoolValue(value)
            "focus_blocking_feature" -> prefs.focusBlockingFeatureEnabled == parseBoolValue(value)
            "exam_planner" -> prefs.examPlannerEnabled == parseBoolValue(value)
            "default_provider" -> {
                val expected = resolveProviderByQuery(value) ?: return false
                aiMemoryRepo.getAiProvidersSync().firstOrNull { it.isDefault }?.id == expected.id
            }
            else -> false
        }
    }

    private fun normalizeSettingKey(raw: String): String {
        val k = raw.trim().lowercase().replace('-', '_').replace(' ', '_')
        return when {
            k.contains("lang") -> "language"
            k.contains("theme") || k.contains("dark") || k.contains("light") -> "theme"
            k.contains("accent") || k.contains("palette") || k.contains("color") -> "accent_palette"
            k.contains("tts") || k.contains("speech") || k.contains("speak") -> "tts"
            k.contains("notif") -> "notifications"
            k == "memory" || k.contains("memory_enabled") -> "memory"
            k.contains("wake") -> "wake_phrase"
            k.contains("voice_command") || k.contains("voice_routing") -> "voice_command_routing"
            k.contains("offline") -> "offline_mode"
            k.contains("local_ai") || k.contains("local_llm") -> "local_ai"
            k.contains("provider") || k.contains("model") -> "default_provider"
            k.contains("focus_block") -> "focus_blocking_feature"
            k.contains("exam") -> "exam_planner"
            else -> k
        }
    }

    private fun parseBoolValue(v: String): Boolean {
        val lower = v.trim().lowercase()
        return lower == "true" || lower == "on" || lower == "enable" || lower == "enabled" || lower == "yes" || lower == "1"
    }

    private fun parseLanguageValue(v: String): AssistantLanguage = when {
        v.contains("roman", true) -> AssistantLanguage.ROMAN_URDU
        v.contains("urdu", true) -> AssistantLanguage.URDU
        else -> AssistantLanguage.ENGLISH
    }

    private fun parseThemeValue(v: String): ThemeMode = when {
        v.contains("dark", true) -> ThemeMode.DARK
        v.contains("light", true) -> ThemeMode.LIGHT
        else -> ThemeMode.SYSTEM
    }

    private fun parseAccentPalette(v: String): AccentPalette =
        AccentPalette.entries.firstOrNull {
            it.name.equals(v.trim(), true) || it.displayName.contains(v.trim(), true) || it.id.equals(v.trim(), true)
        } ?: AccentPalette.CYAN_FOCUS

    private suspend fun resolveProviderByQuery(query: String): com.example.data.local.entity.AiProviderConfigEntity? {
        val q = query.trim().lowercase()
        val enabled = aiMemoryRepo.getAiProvidersSync().filter { it.enabled }
        return enabled.firstOrNull {
            it.name.lowercase().contains(q) ||
                it.providerType.lowercase().contains(q) ||
                it.modelName.lowercase().contains(q) ||
                (q.contains("chatgpt") && it.providerType == com.example.data.local.entity.AiProviderKind.OPENAI_COMPATIBLE.name)
        }
    }

    private fun execConfigureProviderPrompt(params: Map<String, String>): ToolExecutionResult {
        val sec = securityCenterManager
        if (sec == null || !sec.isScopeUnlockedInSession(SecurityScope.CODE_B)) {
            return ToolExecutionResult(
                success = false,
                message = when {
                    sec == null -> "Code B (Sensitive Operations Access) is locked: Security Center unavailable before configuring AI provider credentials."
                    sec.isScopeConfigured(SecurityScope.CODE_B) ->
                        "Code B (Sensitive Operations Access) is locked. Unlock Code B in Security Center or API Management before configuring AI provider credentials."
                    else ->
                        "Code B (Sensitive Operations Access) is not configured yet. Create Code B in Security Center before configuring AI provider keys."
                },
                verified = false
            )
        }
        return ToolExecutionResult(
            success = true,
            message = "Opened secure AI Provider Keystore form for ${params["providerName"].orEmpty().ifBlank { "new provider" }}. API keys are never stored in chat logs.",
            requiresUiPrompt = "PROVIDER_KEY_SHEET",
            promptParams = params
        )
    }

    private suspend fun execManageIntegration(params: Map<String, String>): ToolExecutionResult {
        val action = params["action"].orEmpty().lowercase()
        val integrations = aiMemoryRepo.getExternalIntegrationsSync()
        if (action == "list" || action.isEmpty()) {
            val catalogSummary = UniversalPluginRegistry.catalog.joinToString("\n") { "• ${it.displayName} (${it.authMethodLabel})" }
            val configured = if (integrations.isEmpty()) "None configured yet." else integrations.joinToString("\n") {
                "• ${it.name} [${it.integrationType}]: ${it.lastStatusMessage}"
            }
            return ToolExecutionResult(true, "Configured Connectors:\n$configured\n\nAvailable Plugins:\n$catalogSummary")
        }
        val targetName = params["name"].orEmpty()
        val match = integrations.firstOrNull { it.name.contains(targetName, true) || it.integrationType.contains(targetName, true) }
            ?: return ToolExecutionResult(false, "No configured integration matching \"$targetName\".")
        val svc = externalConnectorService ?: return ToolExecutionResult(false, "External connector unavailable.")
        val res = svc.testConnection(match)
        return ToolExecutionResult(res.success, res.message)
    }

    private fun execLaunchDeviceControl(params: Map<String, String>): ToolExecutionResult {
        val action = params["action"].orEmpty().lowercase()
        val query = params["query"].orEmpty()
        return when (action) {
            "whatsapp" -> deviceManager.openWhatsAppChat(query, params["body"].orEmpty())
                .fold({ ToolExecutionResult(true, it) }, { ToolExecutionResult(false, it.message ?: "Failed") })
            "youtube" -> deviceManager.openYouTubeSearch(query)
                .fold({ ToolExecutionResult(true, it) }, { ToolExecutionResult(false, it.message ?: "Failed") })
            "dialer" -> deviceManager.openDialer(query)
                .fold({ ToolExecutionResult(true, it) }, { ToolExecutionResult(false, it.message ?: "Failed") })
            else -> ToolExecutionResult(
                true,
                "Accessibility enabled: ${deviceManager.isAccessibilityEnabled()}, Notification listener enabled: ${deviceManager.isNotificationListenerEnabled()}. Open Phone Control screen to adjust."
            )
        }
    }

    private fun execDevInspectProposal(params: Map<String, String>): ToolExecutionResult {
        val target = params["target"].orEmpty().ifBlank { "CustomSpecification" }
        val desc = params["ruleDescription"].orEmpty().ifBlank { "New controlled rule" }
        val proposal = ControlledDevAdvisor.createAndValidateProposal(
            targetComponent = target,
            objective = desc,
            originalSnippet = "// Existing specification: $target",
            proposedSnippet = "// Proposed specification for $target\n// Objective: $desc"
        )
        return ToolExecutionResult(
            proposal.status != com.example.core.dev.DevProposalStatus.REJECTED,
            "Level B Dev Proposal (${proposal.status.label}):\n${proposal.unifiedDiff}"
        )
    }

    private suspend fun execListTasks(params: Map<String, String>): ToolExecutionResult {
        val filter = params["filter"].orEmpty().lowercase().ifBlank { "open" }
        val today = LocalDate.now().toEpochDay()
        val tasks = productivityRepo.tasks.first()
        val filtered = when (filter) {
            "completed" -> tasks.filter { it.isCompleted }
            "today" -> tasks.filter { !it.isCompleted && it.dueDateEpochDay == today }
            "all" -> tasks
            else -> tasks.filter { !it.isCompleted }
        }
        if (filtered.isEmpty()) {
            return ToolExecutionResult(true, "No tasks found for filter '$filter'.")
        }
        val lines = filtered.take(15).joinToString("\n") { t ->
            val due = t.dueDateEpochDay?.let { "due ${LocalDate.ofEpochDay(it)}" } ?: "no due date"
            val status = if (t.isCompleted) "[Done]" else "[Open]"
            "• $status ${t.title} (${t.priority}, ${t.category}, $due)"
        }
        return ToolExecutionResult(true, "Tasks ($filter, showing ${minOf(filtered.size, 15)}/${filtered.size}):\n$lines")
    }

    private suspend fun execSearchNotes(params: Map<String, String>): ToolExecutionResult {
        val query = params["query"].orEmpty().trim().lowercase()
        val notes = productivityRepo.notes.first()
        val matched = if (query.isBlank()) {
            notes.take(8)
        } else {
            notes.filter {
                it.title.lowercase().contains(query) ||
                    it.content.lowercase().contains(query) ||
                    it.category.lowercase().contains(query)
            }
        }
        if (matched.isEmpty()) {
            return ToolExecutionResult(true, "No notes matching \"$query\" found.")
        }
        val summary = matched.take(10).joinToString("\n") { n ->
            "• [${n.category}] ${n.title}: ${n.content.take(140).replace('\n', ' ')}"
        }
        return ToolExecutionResult(true, "Notes (${matched.size} found):\n$summary")
    }

    private suspend fun execSearchMemories(params: Map<String, String>): ToolExecutionResult {
        val sec = securityCenterManager
        if (sec == null || !sec.isScopeUnlockedInSession(SecurityScope.CODE_A)) {
            return ToolExecutionResult(
                false,
                when {
                    sec == null -> "Code A (Personal Identity & Memory) is locked: Security Center unavailable."
                    sec.isScopeConfigured(SecurityScope.CODE_A) ->
                        "Code A (Personal Identity & Memory) is locked. Unlock Code A in Security Center first."
                    else ->
                        "Code A (Personal Identity & Memory) is not configured yet. Configure Code A in Security Center first."
                },
                verified = false
            )
        }
        val query = params["query"].orEmpty().trim().lowercase()
        val prefs = preferencesRepo?.preferencesFlow?.first()
        val allowSensitive = prefs?.privacyCategories?.shareSensitiveMemories == true
        val memories = aiMemoryRepo.getApprovedMemories()
            .filter { allowSensitive || !it.isSensitive }
        val matched = if (query.isBlank()) {
            memories.take(10)
        } else {
            memories.filter {
                it.title.lowercase().contains(query) ||
                    it.content.lowercase().contains(query) ||
                    it.category.lowercase().contains(query)
            }
        }
        if (matched.isEmpty()) {
            return ToolExecutionResult(true, "No approved memories matching \"$query\" found.")
        }
        val summary = matched.take(10).joinToString("\n") { m ->
            "• [${m.category}] ${m.title}: ${m.content.take(140)}"
        }
        return ToolExecutionResult(true, "Personal Memories (${matched.size} found):\n$summary")
    }

    private suspend fun execSearchConversations(params: Map<String, String>): ToolExecutionResult {
        val query = params["query"].orEmpty().trim()
        if (query.isBlank()) {
            return ToolExecutionResult(false, "Search query is required for conversation search.")
        }
        val messages = aiMemoryRepo.searchMessagesByContentSync(query)
        if (messages.isEmpty()) {
            return ToolExecutionResult(true, "No past conversation messages matched \"$query\".")
        }
        val summary = messages.take(10).joinToString("\n") { msg ->
            val date = Instant.ofEpochMilli(msg.timestampMillis).atZone(ZoneId.systemDefault()).toLocalDate()
            "• [$date • ${msg.role}] ${msg.content.take(140).replace('\n', ' ')}"
        }
        return ToolExecutionResult(true, "Matched ${messages.size} past messages:\n$summary")
    }

    private suspend fun execListCalendarEvents(params: Map<String, String>): ToolExecutionResult {
        val daysAhead = (params["daysAhead"]?.toLongOrNull() ?: 7L).coerceIn(1L, 60L)
        val today = LocalDate.now().toEpochDay()
        val endDay = today + daysAhead
        val events = productivityRepo.plannerEvents.first()
            .filter { it.dateEpochDay in today..endDay }
            .sortedWith(compareBy({ it.dateEpochDay }, { it.startMinuteOfDay }))
        if (events.isEmpty()) {
            return ToolExecutionResult(true, "No planner events scheduled in the next $daysAhead day(s).")
        }
        val lines = events.take(15).joinToString("\n") { ev ->
            val date = LocalDate.ofEpochDay(ev.dateEpochDay)
            val hr = ev.startMinuteOfDay / 60
            val min = ev.startMinuteOfDay % 60
            "• $date %02d:%02d — ${ev.title} (${ev.durationMinutes}m, ${ev.category})".format(hr, min)
        }
        return ToolExecutionResult(true, "Upcoming Events (next $daysAhead days):\n$lines")
    }

    private suspend fun execSummarizeFinanceMonth(): ToolExecutionResult {
        val now = LocalDate.now()
        val monthStart = now.withDayOfMonth(1).toEpochDay()
        val txs = lifeModulesRepo.transactions.first()
            .filter { it.dateEpochDay >= monthStart }
        val income = txs.filter { it.type == TransactionType.INCOME.name }.sumOf { it.amountPkr }
        val expense = txs.filter { it.type == TransactionType.EXPENSE.name }.sumOf { it.amountPkr }
        val net = income - expense
        val topExpenseCats = txs.filter { it.type == TransactionType.EXPENSE.name }
            .groupBy { it.category }
            .mapValues { (_, list) -> list.sumOf { it.amountPkr } }
            .entries.sortedByDescending { it.value }
            .take(5)
            .joinToString("\n") { "• ${it.key}: PKR ${"%.0f".format(it.value)}" }
        val budget = preferencesRepo?.preferencesFlow?.first()?.monthlyBudgetPkr ?: 0f
        val budgetLine = if (budget > 0f) {
            "\nMonthly Budget: PKR ${"%.0f".format(budget)} (${"%.0f".format((expense / budget) * 100)}% used)"
        } else ""
        return ToolExecutionResult(
            true,
            "Finance Summary (${now.month} ${now.year}):\n" +
                "Income: PKR ${"%.0f".format(income)} • Expense: PKR ${"%.0f".format(expense)} • Net: PKR ${"%.0f".format(net)}" +
                budgetLine +
                if (topExpenseCats.isNotBlank()) "\nTop Expenses:\n$topExpenseCats" else ""
        )
    }

    private suspend fun execGetNotificationsSummary(): ToolExecutionResult {
        if (!PdaDeviceServiceBridge.notificationListenerConnected.value &&
            PdaDeviceServiceBridge.recentNotifications.value.isEmpty()
        ) {
            return ToolExecutionResult(
                false,
                "Notification Listener is not enabled. Enable PDA Notification Listener in Phone Control or Android Settings."
            )
        }
        val items = PdaDeviceServiceBridge.recentNotifications.value
        val redactPii = preferencesRepo?.preferencesFlow?.first()?.privacyCategories?.redactPiiInPrompts != false
        aiMemoryRepo.logPrivacyAccess(
            category = "NOTIFICATIONS_FEED",
            actor = "Agent tool: get_notifications_summary",
            detail = "Read ${items.size} buffered notification(s)" + if (redactPii) " (PII redacted)" else "",
            allowed = true
        )
        if (items.isEmpty()) {
            return ToolExecutionResult(true, "Notification Listener is active, with no recent captured notifications.")
        }
        val summary = items.take(12).joinToString("\n") { n ->
            val app = n.packageName.substringAfterLast('.')
            val title = if (redactPii) PrivacyRedactor.redact(n.title) else n.title
            val text = if (redactPii) PrivacyRedactor.redact(n.text) else n.text
            "• [$app] $title: $text"
        }
        return ToolExecutionResult(true, "Recent Device Notifications (${items.size}):\n$summary")
    }

    companion object {
        val toolCatalog: List<ToolDescriptor> = listOf(
            // Read / Query Tools
            ToolDescriptor("list_tasks", "List Tasks", "Read open, today's, or completed tasks from Room.", ToolCategory.PRODUCTIVITY, ToolRiskLevel.LOW, "local_routine_ops", isReadOnly = true),
            ToolDescriptor("search_notes", "Search Notes", "Search personal notes by title, content, or category.", ToolCategory.KNOWLEDGE, ToolRiskLevel.LOW, "local_routine_ops", isReadOnly = true),
            ToolDescriptor("search_memories", "Search Personal Memory", "Query user-approved persistent facts and preferences.", ToolCategory.KNOWLEDGE, ToolRiskLevel.LOW, "local_routine_ops", isReadOnly = true),
            ToolDescriptor("search_conversations", "Search Chat History", "Search past conversation messages across local history.", ToolCategory.KNOWLEDGE, ToolRiskLevel.LOW, "local_routine_ops", isReadOnly = true),
            ToolDescriptor("list_calendar_events", "List Planner Events", "Read upcoming scheduled calendar blocks and durations.", ToolCategory.PRODUCTIVITY, ToolRiskLevel.LOW, "local_routine_ops", isReadOnly = true),
            ToolDescriptor("summarize_finance_month", "Summarize Monthly Finance", "Summarize monthly PKR income, expenses, categories, and budget.", ToolCategory.FINANCE, ToolRiskLevel.LOW, "local_routine_ops", isReadOnly = true),
            ToolDescriptor("get_notifications_summary", "Read Notification Feed", "Summarize recent device notifications if Notification Listener is enabled.", ToolCategory.DEVICE, ToolRiskLevel.LOW, "device_accessibility_control", isReadOnly = true),
            // Action Tools
            ToolDescriptor("create_task", "Create Task", "Create a new prioritized task with due date and category.", ToolCategory.PRODUCTIVITY, ToolRiskLevel.MEDIUM, "local_routine_ops"),
            ToolDescriptor("complete_task", "Complete Task", "Mark a matching open task as completed.", ToolCategory.PRODUCTIVITY, ToolRiskLevel.MEDIUM, "local_routine_ops"),
            ToolDescriptor("create_reminder", "Schedule Reminder", "Schedule a one-time or recurring notification reminder.", ToolCategory.PRODUCTIVITY, ToolRiskLevel.MEDIUM, "local_routine_ops"),
            ToolDescriptor("create_note", "Create Note", "Save a new structured personal note.", ToolCategory.KNOWLEDGE, ToolRiskLevel.LOW, "local_routine_ops"),
            ToolDescriptor("create_goal", "Create Goal", "Add a personal goal with target deadline.", ToolCategory.PRODUCTIVITY, ToolRiskLevel.MEDIUM, "local_routine_ops"),
            ToolDescriptor("schedule_event", "Schedule Planner Event", "Add a time-blocked event to the local planner.", ToolCategory.PRODUCTIVITY, ToolRiskLevel.MEDIUM, "local_routine_ops"),
            ToolDescriptor("log_expense_pkr", "Log Expense (PKR)", "Record an expense transaction in PKR.", ToolCategory.FINANCE, ToolRiskLevel.MEDIUM, "local_routine_ops"),
            ToolDescriptor("log_income_pkr", "Log Income (PKR)", "Record an income transaction in PKR.", ToolCategory.FINANCE, ToolRiskLevel.MEDIUM, "local_routine_ops"),
            ToolDescriptor("save_memory", "Save Memory Fact", "Save a user-approved preference or personal fact.", ToolCategory.KNOWLEDGE, ToolRiskLevel.HIGH, "high_impact_irreversible"),
            ToolDescriptor("web_search", "Web Search", "Search Wikipedia, Tavily, or Google CSE (respects Privacy Mode).", ToolCategory.KNOWLEDGE, ToolRiskLevel.LOW, "integration_read_sync"),
            ToolDescriptor("launch_app", "Launch Installed App", "Open an installed Android app via package/label match.", ToolCategory.DEVICE, ToolRiskLevel.HIGH, "device_accessibility_control"),
            ToolDescriptor("lookup_contact", "Lookup Contact", "Search Android Contacts when READ_CONTACTS permission is granted.", ToolCategory.COMMUNICATION, ToolRiskLevel.HIGH, "device_accessibility_control", isReadOnly = true),
            ToolDescriptor("open_device_settings", "Open Android Settings", "Launch Wi-Fi, Bluetooth, Notification, Location, or Date settings.", ToolCategory.DEVICE, ToolRiskLevel.HIGH, "device_accessibility_control"),
            ToolDescriptor("prepare_message", "Prepare SMS/Email Draft", "Open native SMS or Email composer pre-filled with draft.", ToolCategory.COMMUNICATION, ToolRiskLevel.HIGH, "external_messaging_send"),
            ToolDescriptor("queue_message", "Queue Offline/Live Message", "Queue SMS, Telegram, Email, WhatsApp, or Webhook message for delivery.", ToolCategory.COMMUNICATION, ToolRiskLevel.HIGH, "external_messaging_send"),
            ToolDescriptor("create_dynamic_page", "Create Dynamic Page", "Build a custom structured data tracker table.", ToolCategory.WORKSPACE, ToolRiskLevel.MEDIUM, "local_dynamic_pages"),
            ToolDescriptor("start_focus_mode", "Start Focus Mode", "Activate distraction-blocking Focus Mode and optional DND.", ToolCategory.DEVICE, ToolRiskLevel.LOW, "local_routine_ops"),
            ToolDescriptor("stop_focus_mode", "Stop Focus Mode", "End the active Focus Mode session.", ToolCategory.DEVICE, ToolRiskLevel.LOW, "local_routine_ops"),
            ToolDescriptor("set_offline_mode", "Toggle Offline Mode", "Pause or resume all external AI and network integrations.", ToolCategory.DEVICE, ToolRiskLevel.LOW, "local_routine_ops"),
            ToolDescriptor("update_setting", "Update App Setting", "Change language, theme, TTS, notifications, memory, or wake phrase.", ToolCategory.WORKSPACE, ToolRiskLevel.MEDIUM, "local_routine_ops"),
            ToolDescriptor("configure_provider_prompt", "Open API Key Setup Sheet", "Open the encrypted Keystore API provider setup dialog.", ToolCategory.WORKSPACE, ToolRiskLevel.HIGH, "integration_read_sync"),
            ToolDescriptor("manage_integration", "Check External Connectors", "List or test configured GitHub, Google Drive, Telegram, or Webhook connectors.", ToolCategory.COMMUNICATION, ToolRiskLevel.LOW, "integration_read_sync"),
            ToolDescriptor("launch_device_control", "Device Control Shortcut", "Open WhatsApp chat, YouTube search, Dialer, or Accessibility status.", ToolCategory.DEVICE, ToolRiskLevel.HIGH, "device_accessibility_control"),
            ToolDescriptor("dev_inspect_proposal", "Controlled Dev Proposal", "Create a validated specification/diff proposal in Controlled Dev.", ToolCategory.WORKSPACE, ToolRiskLevel.HIGH, "high_impact_irreversible"),
            // Multi-Account Google Workspace Tools
            ToolDescriptor("ws_list_accounts", "Workspace: List Google Accounts", "List connected Google Workspace accounts, statuses, and Drive quotas.", ToolCategory.COMMUNICATION, ToolRiskLevel.LOW, "integration_read_sync", isReadOnly = true),
            ToolDescriptor("ws_search_gmail", "Workspace: Search Gmail", "Search Inbox/Sent/Drafts in a specific Google account (read-only).", ToolCategory.COMMUNICATION, ToolRiskLevel.LOW, "integration_read_sync", isReadOnly = true),
            ToolDescriptor("ws_read_email", "Workspace: Read Email", "Read full sanitized Gmail message content and attachments for an account.", ToolCategory.COMMUNICATION, ToolRiskLevel.LOW, "integration_read_sync", isReadOnly = true),
            ToolDescriptor("ws_list_email_attachments", "Workspace: List Email Attachments", "Inspect attachment names, MIME types, and sizes on a Gmail message.", ToolCategory.COMMUNICATION, ToolRiskLevel.LOW, "integration_read_sync", isReadOnly = true),
            ToolDescriptor("ws_download_attachment", "Workspace: Download Attachment", "Download a specific Gmail attachment locally to inspect or open.", ToolCategory.COMMUNICATION, ToolRiskLevel.HIGH, "high_impact_irreversible"),
            ToolDescriptor("ws_save_attachment_to_drive", "Workspace: Save Attachment to Drive", "Save a Gmail attachment directly into a target Google Drive account/folder.", ToolCategory.COMMUNICATION, ToolRiskLevel.HIGH, "high_impact_irreversible"),
            ToolDescriptor("ws_search_drive", "Workspace: Search Google Drive", "Browse folders and search files in a specific Google Drive account.", ToolCategory.WORKSPACE, ToolRiskLevel.LOW, "integration_read_sync", isReadOnly = true),
            ToolDescriptor("ws_list_drive_folders", "Workspace: List Drive Folders", "List Google Drive folders in a chosen account/parent folder.", ToolCategory.WORKSPACE, ToolRiskLevel.LOW, "integration_read_sync", isReadOnly = true),
            ToolDescriptor("ws_drive_file_meta", "Workspace: Drive File Metadata", "Inspect Drive file MIME type, size, timestamps, and ID.", ToolCategory.WORKSPACE, ToolRiskLevel.LOW, "integration_read_sync", isReadOnly = true),
            ToolDescriptor("ws_read_drive_doc", "Workspace: Read Drive Document", "Read text/CSV export of a Google Doc, Sheet, or text file on Drive.", ToolCategory.WORKSPACE, ToolRiskLevel.LOW, "integration_read_sync", isReadOnly = true),
            ToolDescriptor("ws_upload_file_to_drive", "Workspace: Upload File to Drive", "Upload a local file to a selected Google Drive account and folder.", ToolCategory.WORKSPACE, ToolRiskLevel.HIGH, "high_impact_irreversible"),
            ToolDescriptor("ws_create_backup", "Workspace: Create Encrypted Backup", "Create and upload an encrypted PDA backup to Google Drive.", ToolCategory.WORKSPACE, ToolRiskLevel.HIGH, "high_impact_irreversible"),
            ToolDescriptor("ws_list_backups", "Workspace: List Cloud Backups", "List verified encrypted PDA backups recorded per account.", ToolCategory.WORKSPACE, ToolRiskLevel.LOW, "integration_read_sync", isReadOnly = true),
            ToolDescriptor("ws_restore_backup", "Workspace: Restore Encrypted Backup", "Decrypt and restore an encrypted PDA backup from Google Drive.", ToolCategory.WORKSPACE, ToolRiskLevel.HIGH, "high_impact_irreversible")
        )
    }
}

