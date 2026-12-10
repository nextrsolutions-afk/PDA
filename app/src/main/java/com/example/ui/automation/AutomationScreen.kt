package com.example.ui.automation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoMode
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.entity.AutomationActionType
import com.example.data.local.entity.AutomationConditionType
import com.example.data.local.entity.AutomationRuleEntity
import com.example.data.local.entity.AutomationTriggerType
import com.example.ui.components.PdaCard
import com.example.ui.components.PdaConfirmDialog
import com.example.ui.components.PdaEmptyState
import com.example.ui.components.PdaPrimaryButton
import com.example.ui.components.PdaSectionHeader
import com.example.ui.components.PdaSegmentedControl
import com.example.ui.components.PdaStatusChip
import com.example.ui.theme.LocalPdaColors
import com.example.ui.theme.PdaSpacing
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private fun automationTriggerLabel(value: String): String =
    runCatching { AutomationTriggerType.valueOf(value).label }
        .getOrDefault(value.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() })

private fun automationConditionLabel(value: String): String =
    runCatching { AutomationConditionType.valueOf(value).label }
        .getOrDefault(value.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() })

private fun automationActionLabel(value: String): String =
    runCatching { AutomationActionType.valueOf(value).label }
        .getOrDefault(value.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() })

private fun automationStatusLabel(value: String): String =
    value.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }

private fun automationScheduleSummary(
    triggerValue: String,
    hour: Int,
    minute: Int,
    dayOfWeek: Int,
    dayOfMonth: Int
): String {
    val trigger = runCatching { AutomationTriggerType.valueOf(triggerValue) }.getOrNull()
    val time = "%02d:%02d".format(hour, minute)
    return when (trigger) {
        AutomationTriggerType.MANUAL -> "Manual only"
        AutomationTriggerType.APP_EVENT -> "On app check"
        AutomationTriggerType.WEEKLY -> {
            val day = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
                .getOrNull(dayOfWeek - 1) ?: "Selected weekday"
            "Weekly · $day · $time"
        }
        AutomationTriggerType.MONTHLY -> "Monthly · Day $dayOfMonth · $time"
        AutomationTriggerType.ONE_TIME -> "One-time · $time"
        AutomationTriggerType.DAILY -> "Daily · $time"
        null -> "$triggerValue · $time"
    }
}

private enum class AutomationSectionTab(val label: String) {
    RULES("Rules"),
    HISTORY("History")
}

private enum class RuleFilter(val label: String) {
    ALL("All"),
    ACTIVE("Active"),
    PAUSED("Paused"),
    FAILED("Failed")
}

private data class AutomationTemplate(
    val title: String,
    val trigger: AutomationTriggerType,
    val condition: AutomationConditionType,
    val action: AutomationActionType,
    val hour: Int,
    val payload: String
)

private val automationTemplates = listOf(
    AutomationTemplate(
        title = "Morning Task Briefing",
        trigger = AutomationTriggerType.DAILY,
        condition = AutomationConditionType.IF_OPEN_TASKS_GT_ZERO,
        action = AutomationActionType.POST_DIGEST_NOTIFICATION,
        hour = 8,
        payload = "Review your open tasks for today"
    ),
    AutomationTemplate(
        title = "Overdue Tasks Check",
        trigger = AutomationTriggerType.DAILY,
        condition = AutomationConditionType.IF_OVERDUE_TASKS,
        action = AutomationActionType.GENERATE_DAILY_REPORT_NOTE,
        hour = 18,
        payload = "Overdue Task Summary"
    ),
    AutomationTemplate(
        title = "Habit Streak Reminder",
        trigger = AutomationTriggerType.DAILY,
        condition = AutomationConditionType.IF_HABIT_PENDING_TODAY,
        action = AutomationActionType.CREATE_REMINDER,
        hour = 20,
        payload = "Complete pending daily habits"
    ),
    AutomationTemplate(
        title = "Budget Alert (PKR)",
        trigger = AutomationTriggerType.WEEKLY,
        condition = AutomationConditionType.IF_BUDGET_EXCEEDED_PKR,
        action = AutomationActionType.POST_DIGEST_NOTIFICATION,
        hour = 10,
        payload = "Monthly PKR budget exceeded"
    )
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AutomationScreen(
    viewModel: AutomationViewModel,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var activeTab by remember { mutableStateOf(AutomationSectionTab.RULES) }
    var ruleFilter by remember { mutableStateOf(RuleFilter.ALL) }
    var nlpInput by remember { mutableStateOf("") }
    var showEditor by remember { mutableStateOf(false) }
    var editingRule by remember { mutableStateOf<AutomationRuleEntity?>(null) }
    var deleteTarget by remember { mutableStateOf<AutomationRuleEntity?>(null) }
    var runTarget by remember { mutableStateOf<AutomationRuleEntity?>(null) }

    val filteredRules = remember(state.rules, ruleFilter, state.emergencyShutdown) {
        when (ruleFilter) {
            RuleFilter.ALL -> state.rules
            RuleFilter.ACTIVE -> state.rules.filter { it.isEnabled && !state.emergencyShutdown }
            RuleFilter.PAUSED -> state.rules.filter { !it.isEnabled || state.emergencyShutdown }
            RuleFilter.FAILED -> state.rules.filter { it.lastRunStatus == "FAILED" }
        }
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .testTag("automation_screen"),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    editingRule = null
                    showEditor = true
                },
                modifier = Modifier.testTag("add_automation_fab")
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "Create automation rule")
            }
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(PdaSpacing.md),
            verticalArrangement = Arrangement.spacedBy(PdaSpacing.md)
        ) {
            // Emergency Shutdown Switch
            item(key = "emergency_card") {
                PdaCard(
                    containerColor = if (state.emergencyShutdown) {
                        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
                    } else MaterialTheme.colorScheme.surfaceContainerLow
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = PdaSpacing.sm)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(Icons.Rounded.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                                Text("Emergency Shutdown", style = MaterialTheme.typography.titleMedium)
                            }
                            Text(
                                text = if (state.emergencyShutdown) "All background rules paused." else "Halt all scheduled automations immediately.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = state.emergencyShutdown,
                            onCheckedChange = viewModel::setEmergencyShutdown,
                            modifier = Modifier.testTag("emergency_automation_switch")
                        )
                    }
                    state.statusMessage?.let { msg ->
                        Spacer(modifier = Modifier.height(6.dp))
                        PdaStatusChip(
                            label = msg,
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }

            // Natural Language & Templates
            item(key = "nlp_creator") {
                PdaCard {
                    PdaSectionHeader(
                        title = "Natural Language & Templates",
                        subtitle = "Describe a rule or tap a template to prefill"
                    )
                    Spacer(modifier = Modifier.height(PdaSpacing.xs))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(PdaSpacing.xs)
                    ) {
                        OutlinedTextField(
                            value = nlpInput,
                            onValueChange = { nlpInput = it },
                            label = { Text("e.g., Every morning at 8 AM check tasks") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        PdaPrimaryButton(
                            label = "Draft",
                            onClick = { viewModel.draftFromNaturalLanguage(nlpInput) },
                            enabled = nlpInput.isNotBlank()
                        )
                    }
                    Spacer(modifier = Modifier.height(PdaSpacing.xs))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(automationTemplates) { tpl ->
                            AssistChip(
                                onClick = {
                                    editingRule = AutomationRuleEntity(
                                        name = tpl.title,
                                        triggerType = tpl.trigger.name,
                                        conditionType = tpl.condition.name,
                                        actionType = tpl.action.name,
                                        hourOfDay = tpl.hour,
                                        minuteOfDay = 0,
                                        actionPayload = tpl.payload
                                    )
                                    showEditor = true
                                },
                                leadingIcon = { Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                label = { Text(tpl.title) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            )
                        }
                    }

                    state.draftPreview?.let { draft ->
                        Spacer(modifier = Modifier.height(PdaSpacing.sm))
                        PdaCard(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)) {
                            Text("Draft: ${draft.name}", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "${automationScheduleSummary(draft.triggerType, draft.hourOfDay, draft.minuteOfDay, draft.dayOfWeek, draft.dayOfMonth)} → ${automationConditionLabel(draft.conditionType)} → ${automationActionLabel(draft.actionType)}",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = {
                                    viewModel.saveRule(
                                        name = draft.name,
                                        description = draft.description,
                                        triggerType = AutomationTriggerType.valueOf(draft.triggerType),
                                        conditionType = AutomationConditionType.valueOf(draft.conditionType),
                                        actionType = AutomationActionType.valueOf(draft.actionType),
                                        actionPayload = draft.actionPayload,
                                        hourOfDay = draft.hourOfDay,
                                        minuteOfDay = draft.minuteOfDay,
                                        dayOfWeek = draft.dayOfWeek,
                                        dayOfMonth = draft.dayOfMonth,
                                        useExactAlarmIfPermitted = draft.useExactAlarmIfPermitted,
                                        requiresApproval = draft.requiresApproval,
                                        isEnabled = true
                                    )
                                    nlpInput = ""
                                }) { Text("Save & Enable") }
                                OutlinedButton(onClick = {
                                    editingRule = draft
                                    showEditor = true
                                }) { Text("Customize") }
                                TextButton(onClick = viewModel::clearDraftPreview) { Text("Discard") }
                            }
                        }
                    }
                }
            }

            item(key = "auto_tabs") {
                Column(verticalArrangement = Arrangement.spacedBy(PdaSpacing.xs)) {
                    PdaSegmentedControl(
                        options = AutomationSectionTab.entries,
                        selectedOption = activeTab,
                        labelProvider = { tab ->
                            when (tab) {
                                AutomationSectionTab.RULES -> "Rules (${state.rules.size})"
                                AutomationSectionTab.HISTORY -> "History (${state.runLogs.size})"
                            }
                        },
                        onOptionSelected = { activeTab = it }
                    )
                    if (activeTab == AutomationSectionTab.RULES) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            RuleFilter.entries.forEach { f ->
                                FilterChip(
                                    selected = ruleFilter == f,
                                    onClick = { ruleFilter = f },
                                    label = { Text(f.label) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                )
                            }
                        }
                    }
                }
            }

            if (activeTab == AutomationSectionTab.RULES) {
                if (filteredRules.isEmpty()) {
                    item(key = "rules_empty") {
                        PdaEmptyState(
                            icon = Icons.Rounded.AutoMode,
                            title = if (state.rules.isEmpty()) "No automation rules yet" else "No ${ruleFilter.label.lowercase()} rules",
                            description = "Pick a template above, describe a workflow in plain English, or tap + to build a rule.",
                            actionLabel = "Create Rule",
                            onAction = {
                                editingRule = null
                                showEditor = true
                            }
                        )
                    }
                } else {
                    items(items = filteredRules, key = { it.id }) { rule ->
                        PdaCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(rule.name, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        text = automationScheduleSummary(rule.triggerType, rule.hourOfDay, rule.minuteOfDay, rule.dayOfWeek, rule.dayOfMonth),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = rule.isEnabled && !state.emergencyShutdown,
                                    onCheckedChange = { viewModel.toggleRuleEnabled(rule, it) },
                                    enabled = !state.emergencyShutdown
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            // Visual Trigger -> Condition -> Action -> Status pipeline
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                PdaStatusChip(
                                    label = automationConditionLabel(rule.conditionType),
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                PdaStatusChip(
                                    label = automationActionLabel(rule.actionType),
                                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                if (rule.lastRunStatus != "NEVER") {
                                    PdaStatusChip(
                                        label = automationStatusLabel(rule.lastRunStatus),
                                        containerColor = when (rule.lastRunStatus) {
                                            "SUCCESS" -> LocalPdaColors.current.successContainer
                                            "FAILED" -> MaterialTheme.colorScheme.errorContainer
                                            else -> MaterialTheme.colorScheme.surfaceVariant
                                        },
                                        contentColor = when (rule.lastRunStatus) {
                                            "SUCCESS" -> LocalPdaColors.current.success
                                            "FAILED" -> MaterialTheme.colorScheme.error
                                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(PdaSpacing.xs))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { runTarget = rule },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Text(" Run")
                                }
                                IconButton(
                                    onClick = {
                                        editingRule = rule
                                        showEditor = true
                                    },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) { Icon(Icons.Rounded.Edit, contentDescription = "Edit rule") }
                                IconButton(
                                    onClick = { viewModel.duplicateRule(rule) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(Icons.Rounded.ContentCopy, contentDescription = "Duplicate rule")
                                }
                                IconButton(
                                    onClick = { deleteTarget = rule },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(
                                        Icons.Rounded.DeleteOutline,
                                        contentDescription = "Delete rule",
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                item(key = "history_actions") {
                    if (state.runLogs.isNotEmpty()) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            OutlinedButton(
                                onClick = viewModel::clearHistory,
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) { Text("Clear History") }
                        }
                    }
                }
                if (state.runLogs.isEmpty()) {
                    item(key = "logs_empty") {
                        PdaEmptyState(
                            icon = Icons.Rounded.AutoMode,
                            title = "No execution history yet",
                            description = "Triggered or manually run automation outcomes appear here."
                        )
                    }
                } else {
                    items(items = state.runLogs, key = { "run_${it.id}" }) { log ->
                        val ts = Instant.ofEpochMilli(log.startedAtMillis)
                            .atZone(ZoneId.systemDefault())
                            .format(DateTimeFormatter.ofPattern("MMM d, HH:mm"))
                        PdaCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(log.ruleName, style = MaterialTheme.typography.titleSmall)
                                    Text("$ts • ${log.message}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                PdaStatusChip(
                                    label = automationStatusLabel(log.status),
                                    containerColor = when (log.status) {
                                        "SUCCESS" -> LocalPdaColors.current.successContainer
                                        "FAILED" -> MaterialTheme.colorScheme.errorContainer
                                        else -> MaterialTheme.colorScheme.surfaceVariant
                                    },
                                    contentColor = when (log.status) {
                                        "SUCCESS" -> LocalPdaColors.current.success
                                        "FAILED" -> MaterialTheme.colorScheme.error
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                                if (log.status == "FAILED") {
                                    IconButton(
                                        onClick = { viewModel.retryFailedRun(log) },
                                        modifier = Modifier.minimumInteractiveComponentSize()
                                    ) {
                                        Icon(Icons.Rounded.Refresh, contentDescription = "Retry failed run")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showEditor) {
        AutomationRuleEditorDialog(
            initial = editingRule,
            exactAlarmPermitted = state.exactAlarmPermitted,
            onDismiss = { showEditor = false },
            onSave = { rule ->
                viewModel.saveRule(
                    id = editingRule?.id ?: 0L,
                    name = rule.name,
                    description = rule.description,
                    triggerType = AutomationTriggerType.valueOf(rule.triggerType),
                    conditionType = AutomationConditionType.valueOf(rule.conditionType),
                    actionType = AutomationActionType.valueOf(rule.actionType),
                    actionPayload = rule.actionPayload,
                    hourOfDay = rule.hourOfDay,
                    minuteOfDay = rule.minuteOfDay,
                    dayOfWeek = rule.dayOfWeek,
                    dayOfMonth = rule.dayOfMonth,
                    useExactAlarmIfPermitted = rule.useExactAlarmIfPermitted,
                    requiresApproval = rule.requiresApproval,
                    isEnabled = true
                )
                showEditor = false
            }
        )
    }

    runTarget?.let { target ->
        PdaConfirmDialog(
            title = "Run Automation Now?",
            message = "Run \"${target.name}\" immediately? This will execute its configured action now.\n\nAction: ${target.actionType}\nDetails: ${target.actionPayload.ifBlank { "No additional details" }}",
            confirmLabel = "Run Now",
            isDestructive = false,
            onConfirm = {
                viewModel.runNow(target)
                runTarget = null
            },
            onDismiss = { runTarget = null }
        )
    }

    deleteTarget?.let { target ->
        PdaConfirmDialog(
            title = "Delete Automation Rule",
            message = "Delete \"${target.name}\"? Scheduled executions for this rule will stop.",
            confirmLabel = "Delete",
            onConfirm = {
                viewModel.deleteRule(target.id)
                deleteTarget = null
            },
            onDismiss = { deleteTarget = null }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AutomationRuleEditorDialog(
    initial: AutomationRuleEntity?,
    exactAlarmPermitted: Boolean,
    onDismiss: () -> Unit,
    onSave: (AutomationRuleEntity) -> Unit
) {
    var title by remember(initial) { mutableStateOf(initial?.name ?: "") }
    var description by remember(initial) { mutableStateOf(initial?.description ?: "") }
    var triggerType by remember(initial) {
        mutableStateOf(runCatching { AutomationTriggerType.valueOf(initial?.triggerType ?: "DAILY") }.getOrDefault(AutomationTriggerType.DAILY))
    }
    var conditionType by remember(initial) {
        mutableStateOf(runCatching { AutomationConditionType.valueOf(initial?.conditionType ?: "ALWAYS") }.getOrDefault(AutomationConditionType.ALWAYS))
    }
    var actionType by remember(initial) {
        mutableStateOf(runCatching { AutomationActionType.valueOf(initial?.actionType ?: AutomationActionType.POST_DIGEST_NOTIFICATION.name) }.getOrDefault(AutomationActionType.POST_DIGEST_NOTIFICATION))
    }
    var actionPayload by remember(initial) { mutableStateOf(initial?.actionPayload ?: "") }
    var hour by remember(initial) { mutableStateOf((initial?.hourOfDay ?: 8).toString()) }
    var minute by remember(initial) { mutableStateOf((initial?.minuteOfDay ?: 0).toString()) }
    var dayOfWeek by remember(initial) { mutableStateOf((initial?.dayOfWeek ?: 1).toString()) }
    var dayOfMonth by remember(initial) { mutableStateOf((initial?.dayOfMonth ?: 1).toString()) }
    var useExact by remember(initial) { mutableStateOf(initial?.useExactAlarmIfPermitted ?: false) }
    val showTimeFields = triggerType != AutomationTriggerType.MANUAL &&
        triggerType != AutomationTriggerType.APP_EVENT
    val hourValue = hour.toIntOrNull()
    val minuteValue = minute.toIntOrNull()
    val isHourValid = hourValue != null && hourValue in 0..23
    val isMinuteValid = minuteValue != null && minuteValue in 0..59
    val dayOfWeekValue = dayOfWeek.toIntOrNull()
    val dayOfMonthValue = dayOfMonth.toIntOrNull()
    val isDayOfWeekValid = dayOfWeekValue != null && dayOfWeekValue in 1..7
    val isDayOfMonthValid = dayOfMonthValue != null && dayOfMonthValue in 1..28
    val isScheduleValid = (!showTimeFields || (isHourValid && isMinuteValid)) &&
        (triggerType != AutomationTriggerType.WEEKLY || isDayOfWeekValid) &&
        (triggerType != AutomationTriggerType.MONTHLY || isDayOfMonthValid)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null || initial.id == 0L) "New Automation Rule" else "Edit Rule") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(PdaSpacing.xs)
            ) {
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Rule Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = description, onValueChange = { description = it }, label = { Text("Description") }, modifier = Modifier.fillMaxWidth())
                Text("Trigger", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AutomationTriggerType.entries.forEach { t ->
                        FilterChip(selected = triggerType == t, onClick = { triggerType = t }, label = { Text(t.label) })
                    }
                }
                if (triggerType == AutomationTriggerType.WEEKLY) {
                    OutlinedTextField(
                        value = dayOfWeek,
                        onValueChange = { dayOfWeek = it.filter(Char::isDigit).take(1) },
                        label = { Text("Day of week (1=Mon, 7=Sun)") },
                        supportingText = { if (!isDayOfWeekValid) Text("Enter 1–7") },
                        isError = !isDayOfWeekValid,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (triggerType == AutomationTriggerType.MONTHLY) {
                    OutlinedTextField(
                        value = dayOfMonth,
                        onValueChange = { dayOfMonth = it.filter(Char::isDigit).take(2) },
                        label = { Text("Day of month (1–28)") },
                        supportingText = { if (!isDayOfMonthValid) Text("Enter 1–28") },
                        isError = !isDayOfMonthValid,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (showTimeFields) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            value = hour,
                            onValueChange = { hour = it.filter(Char::isDigit).take(2) },
                            label = { Text("Hour (0-23)") },
                            supportingText = { if (!isHourValid) Text("Enter 0–23") },
                            isError = !isHourValid,
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = minute,
                            onValueChange = { minute = it.filter(Char::isDigit).take(2) },
                            label = { Text("Minute (0-59)") },
                            supportingText = { if (!isMinuteValid) Text("Enter 0–59") },
                            isError = !isMinuteValid,
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Text("Condition", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AutomationConditionType.entries.forEach { c ->
                        FilterChip(selected = conditionType == c, onClick = { conditionType = c }, label = { Text(c.label) })
                    }
                }
                Text("Action", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AutomationActionType.entries.forEach { a ->
                        FilterChip(selected = actionType == a, onClick = { actionType = a }, label = { Text(a.label) })
                    }
                }
                OutlinedTextField(value = actionPayload, onValueChange = { actionPayload = it }, label = { Text("Action note / task title / message") }, modifier = Modifier.fillMaxWidth())
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Prefer Exact AlarmManager", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = if (exactAlarmPermitted) "Exact alarm permission granted." else "Falls back safely to OS inexact alarm / WorkManager.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = useExact, onCheckedChange = { useExact = it })
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        AutomationRuleEntity(
                            id = initial?.id ?: 0L,
                            name = title,
                            description = description,
                            triggerType = triggerType.name,
                            hourOfDay = hourValue ?: 8,
                            minuteOfDay = minuteValue ?: 0,
                            dayOfWeek = dayOfWeekValue ?: 1,
                            dayOfMonth = dayOfMonthValue ?: 1,
                            conditionType = conditionType.name,
                            actionType = actionType.name,
                            actionPayload = actionPayload,
                            useExactAlarmIfPermitted = useExact,
                            isEnabled = true
                        )
                    )
                },
                enabled = title.isNotBlank() && isScheduleValid
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
