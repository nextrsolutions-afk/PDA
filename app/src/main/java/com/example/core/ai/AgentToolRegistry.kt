package com.example.core.ai

import com.example.core.device.DeviceIntegrationManager
import com.example.core.notifications.ReminderScheduler
import com.example.data.local.entity.AgentActionStatus
import com.example.data.local.entity.FinanceTransactionEntity
import com.example.data.local.entity.GoalEntity
import com.example.data.local.entity.MemoryCategory
import com.example.data.local.entity.MemoryEntity
import com.example.data.local.entity.NoteEntity
import com.example.data.local.entity.PlannerEventEntity
import com.example.data.local.entity.RecurrenceType
import com.example.data.local.entity.ReminderEntity
import com.example.data.local.entity.ResearchItemEntity
import com.example.data.local.entity.TaskEntity
import com.example.data.local.entity.TaskPriority
import com.example.data.local.entity.TransactionType
import com.example.data.preferences.SearchProviderType
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.AiAndMemoryRepository
import com.example.data.repository.LifeModulesRepository
import com.example.data.repository.ProductivityRepository
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import java.time.LocalDate
import java.util.concurrent.TimeUnit

enum class ToolRiskLevel(val label: String) {
    LOW("Low Risk"),
    MEDIUM("Medium Risk"),
    HIGH("High Risk")
}

data class ToolExecutionResult(
    val success: Boolean,
    val message: String,
    val verified: Boolean = true
)

/**
 * Validated autonomous agent tool registry with risk levels, privacy permission gates,
 * explicit confirmation, post-execution verification, and audit logging.
 */
class AgentToolRegistry(
    private val productivityRepo: ProductivityRepository,
    private val lifeModulesRepo: LifeModulesRepository,
    private val aiMemoryRepo: AiAndMemoryRepository,
    private val searchProvider: SearchProvider,
    private val deviceManager: DeviceIntegrationManager,
    private val reminderScheduler: ReminderScheduler,
    private val preferencesRepo: UserPreferencesRepository? = null
) {

    fun riskLevelOf(toolName: String): ToolRiskLevel = when (toolName) {
        "web_search", "create_note" -> ToolRiskLevel.LOW
        "create_task", "complete_task", "create_reminder", "create_goal",
        "schedule_event", "log_expense_pkr", "log_income_pkr" -> ToolRiskLevel.MEDIUM
        else -> ToolRiskLevel.HIGH // save_memory, launch_app, lookup_contact, open_device_settings, prepare_message
    }

    fun validateProposal(proposal: ToolProposal): Result<ToolProposal> {
        val supportedTools = setOf(
            "create_task", "complete_task", "create_reminder", "create_note",
            "create_goal", "schedule_event", "log_expense_pkr", "log_income_pkr",
            "save_memory", "web_search", "launch_app", "lookup_contact",
            "open_device_settings", "prepare_message"
        )
        if (proposal.tool !in supportedTools) {
            return Result.failure(IllegalArgumentException("Unsupported tool '${proposal.tool}' rejected."))
        }
        return Result.success(proposal)
    }

    suspend fun canAutoApprove(proposal: ToolProposal): Boolean {
        val prefs = preferencesRepo?.preferencesFlow?.first() ?: return false
        return when (riskLevelOf(proposal.tool)) {
            ToolRiskLevel.LOW -> prefs.autoApproveLowRiskTools
            ToolRiskLevel.MEDIUM -> prefs.autoApproveMediumRiskTools
            ToolRiskLevel.HIGH -> false // High-risk tools always require explicit confirmation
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

        val permissionError = checkPrivacyPermission(proposal)
        val paramsJson = JSONObject(proposal.params).toString()
        if (permissionError != null) {
            val blocked = ToolExecutionResult(false, permissionError, verified = false)
            persistAudit(auditId, proposal, paramsJson, blocked)
            return blocked
        }

        val result = runCatching {
            when (proposal.tool) {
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
                else -> ToolExecutionResult(false, "Unknown tool.", verified = false)
            }
        }.getOrElse { e ->
            ToolExecutionResult(false, e.localizedMessage ?: "Tool execution error.", verified = false)
        }

        val verifiedResult = if (result.success) verifyOutcome(proposal, result) else result
        persistAudit(auditId, proposal, paramsJson, verifiedResult)
        return verifiedResult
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
                    "External web search is blocked by Privacy Center settings."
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
            else -> null
        }
    }

    private suspend fun verifyOutcome(
        proposal: ToolProposal,
        initial: ToolExecutionResult
    ): ToolExecutionResult {
        val verified = when (proposal.tool) {
            "create_task" -> {
                val title = proposal.params["title"].orEmpty().trim()
                productivityRepo.tasks.first().any { it.title.equals(title, ignoreCase = true) }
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
            else -> true
        }
        return if (verified) {
            initial.copy(verified = true)
        } else {
            ToolExecutionResult(
                success = false,
                message = "Verification check did not find saved record for ${proposal.tool}.",
                verified = false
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
}
