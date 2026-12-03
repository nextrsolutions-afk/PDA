package com.example.ui.productivity

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.entity.PlannerEventEntity
import com.example.ui.components.PdaCard
import com.example.ui.components.PdaEmptyState
import com.example.ui.components.PdaErrorBanner
import com.example.ui.components.PdaSectionHeader
import com.example.ui.components.PdaStatusChip
import com.example.ui.theme.PdaSpacing
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class PlannerRange(val label: String) {
    DAILY("Daily"),
    WEEKLY("Weekly"),
    MONTHLY("Monthly")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlannerScreen(
    viewModel: ProductivityViewModel,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var range by remember { mutableStateOf(PlannerRange.DAILY) }
    var selectedDate by remember { mutableStateOf(LocalDate.now()) }
    var showAddEventDialog by remember { mutableStateOf(false) }
    var showAiPlanDialog by remember { mutableStateOf(false) }

    val calendarPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val readOk = grants[Manifest.permission.READ_CALENDAR] == true
        if (readOk) {
            viewModel.refreshDeviceCalendarEvents()
        }
    }

    val visibleEvents = remember(state.plannerEvents, range, selectedDate) {
        val epoch = selectedDate.toEpochDay()
        when (range) {
            PlannerRange.DAILY -> state.plannerEvents.filter { it.dateEpochDay == epoch }
            PlannerRange.WEEKLY -> state.plannerEvents.filter { it.dateEpochDay in epoch..(epoch + 6) }
            PlannerRange.MONTHLY -> {
                val ym = YearMonth.from(selectedDate)
                state.plannerEvents.filter {
                    it.dateEpochDay in ym.atDay(1).toEpochDay()..ym.atEndOfMonth().toEpochDay()
                }
            }
        }
    }

    val unscheduledTasks = remember(state.tasks) {
        state.tasks.filter { !it.isCompleted }.take(5)
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showAddEventDialog = true },
                modifier = Modifier.testTag("add_planner_event_fab")
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "Schedule event")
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
            item(key = "planner_header") {
                Column(verticalArrangement = Arrangement.spacedBy(PdaSpacing.xs)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("Planner", style = MaterialTheme.typography.headlineMedium)
                            Text(
                                text = selectedDate.format(DateTimeFormatter.ofPattern("EEEE, MMM d, yyyy")),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(PdaSpacing.xs)) {
                            OutlinedButton(
                                onClick = {
                                    calendarPermissionLauncher.launch(
                                        arrayOf(
                                            Manifest.permission.READ_CALENDAR,
                                            Manifest.permission.WRITE_CALENDAR
                                        )
                                    )
                                }
                            ) {
                                Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Calendar")
                            }
                            Button(
                                onClick = { showAiPlanDialog = true },
                                modifier = Modifier.testTag("ai_plan_button")
                            ) {
                                Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("AI Plan")
                            }
                        }
                    }

                    FlowRow(horizontalArrangement = Arrangement.spacedBy(PdaSpacing.xs)) {
                        PlannerRange.entries.forEach { r ->
                            FilterChip(
                                selected = range == r,
                                onClick = { range = r },
                                label = { Text(r.label) }
                            )
                        }
                    }

                    // 7-day quick date strip
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        (0L..6L).forEach { offset ->
                            val d = LocalDate.now().plusDays(offset)
                            FilterChip(
                                selected = d == selectedDate,
                                onClick = { selectedDate = d },
                                label = {
                                    Text(
                                        if (offset == 0L) "Today"
                                        else d.format(DateTimeFormatter.ofPattern("EEE d"))
                                    )
                                }
                            )
                        }
                    }
                }
            }

            state.calendarError?.let { err ->
                item(key = "calendar_err") {
                    PdaErrorBanner(message = err)
                }
            }

            if (state.aiPlanLoading) {
                item(key = "ai_plan_loading") {
                    PdaCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(PdaSpacing.sm))
                            Text("PDA is generating your structured schedule...")
                        }
                    }
                }
            }

            state.aiPlanError?.let { err ->
                item(key = "ai_plan_err") {
                    PdaErrorBanner(
                        message = err,
                        onDismiss = viewModel::dismissAiPlan
                    )
                }
            }

            state.aiPlanSuggestion?.let { suggestion ->
                item(key = "ai_plan_card") {
                    PdaCard(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)) {
                        PdaSectionHeader(
                            title = "PDA Planning Suggestions",
                            subtitle = suggestion.summary,
                            actionLabel = "Dismiss",
                            onActionClick = viewModel::dismissAiPlan
                        )
                        Spacer(modifier = Modifier.height(PdaSpacing.xs))
                        suggestion.items.forEach { item ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(item.title, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        text = "Day +${item.dayOffset} • %02d:00 (%dm) • ${item.category}".format(
                                            item.startHour,
                                            item.durationMinutes
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                TextButton(onClick = { viewModel.applySuggestedPlanItem(item) }) {
                                    Text("Add")
                                }
                            }
                        }
                    }
                }
            }

            item(key = "events_section") {
                PdaSectionHeader(
                    title = "${range.label} Schedule",
                    subtitle = "${visibleEvents.size} planned blocks"
                )
            }

            if (visibleEvents.isEmpty()) {
                item(key = "planner_empty") {
                    PdaEmptyState(
                        icon = Icons.Rounded.CalendarMonth,
                        title = "No blocks scheduled",
                        description = "Add an event, schedule an existing task, or ask PDA to build a weekly plan.",
                        actionLabel = "Add Event",
                        onAction = { showAddEventDialog = true }
                    )
                }
            } else {
                items(items = visibleEvents, key = { it.id }) { event ->
                    PlannerEventCard(
                        event = event,
                        onDelete = { viewModel.deletePlannerEvent(event.id) }
                    )
                }
            }

            if (unscheduledTasks.isNotEmpty()) {
                item(key = "quick_schedule_tasks") {
                    PdaCard {
                        PdaSectionHeader(
                            title = "Schedule Open Tasks",
                            subtitle = "Tap to block 1 hour on ${selectedDate.format(DateTimeFormatter.ofPattern("MMM d"))}"
                        )
                        Spacer(modifier = Modifier.height(PdaSpacing.xs))
                        unscheduledTasks.forEach { task ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        viewModel.scheduleTaskOnPlanner(task, selectedDate.toEpochDay(), 10)
                                    }
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(task.title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                                Text("+ 10:00", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }

            if (state.deviceCalendarEvents.isNotEmpty()) {
                item(key = "device_cal_header") {
                    PdaSectionHeader(
                        title = "Device Calendar Events",
                        subtitle = "Synced from Android Calendar"
                    )
                }
                items(items = state.deviceCalendarEvents, key = { "dev_${it.id}" }) { cal ->
                    val timeLabel = Instant.ofEpochMilli(cal.startMillis)
                        .atZone(ZoneId.systemDefault())
                        .format(DateTimeFormatter.ofPattern("MMM d • HH:mm"))
                    PdaCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Event, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary)
                            Spacer(modifier = Modifier.width(PdaSpacing.xs))
                            Column {
                                Text(cal.title, style = MaterialTheme.typography.titleSmall)
                                Text(timeLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddEventDialog) {
        var title by remember { mutableStateOf("") }
        var description by remember { mutableStateOf("") }
        var category by remember { mutableStateOf("Schedule") }
        var startHour by remember { mutableIntStateOf(10) }
        var duration by remember { mutableIntStateOf(60) }
        var syncDeviceCal by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { showAddEventDialog = false },
            title = { Text("Schedule Event") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(PdaSpacing.xs)
                ) {
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("Title") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = description,
                        onValueChange = { description = it },
                        label = { Text("Notes") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = category,
                        onValueChange = { category = it },
                        label = { Text("Category") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(PdaSpacing.xs)) {
                        OutlinedTextField(
                            value = startHour.toString(),
                            onValueChange = { startHour = it.toIntOrNull()?.coerceIn(0, 23) ?: 0 },
                            label = { Text("Hour (0-23)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = duration.toString(),
                            onValueChange = { duration = it.toIntOrNull()?.coerceIn(15, 480) ?: 60 },
                            label = { Text("Minutes") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = syncDeviceCal, onCheckedChange = { syncDeviceCal = it })
                        Text("Also add to Android Calendar", style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.savePlannerEvent(
                            title = title,
                            description = description,
                            dateEpochDay = selectedDate.toEpochDay(),
                            startMinuteOfDay = startHour * 60,
                            durationMinutes = duration,
                            category = category,
                            syncToDeviceCalendar = syncDeviceCal
                        )
                        showAddEventDialog = false
                    },
                    enabled = title.isNotBlank()
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showAddEventDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showAiPlanDialog) {
        var focusPrompt by remember { mutableStateOf("Plan my week around deep work, study, and health.") }
        AlertDialog(
            onDismissRequest = { showAiPlanDialog = false },
            title = { Text("Generate PDA Plan") },
            text = {
                OutlinedTextField(
                    value = focusPrompt,
                    onValueChange = { focusPrompt = it },
                    label = { Text("What should PDA prioritize?") },
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.generateAiPlanningSuggestions(focusPrompt)
                    showAiPlanDialog = false
                }) { Text("Generate") }
            },
            dismissButton = {
                TextButton(onClick = { showAiPlanDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun PlannerEventCard(
    event: PlannerEventEntity,
    onDelete: () -> Unit
) {
    val dateLabel = LocalDate.ofEpochDay(event.dateEpochDay).format(DateTimeFormatter.ofPattern("EEE, MMM d"))
    val timeLabel = "%02d:%02d • %dm".format(
        event.startMinuteOfDay / 60,
        event.startMinuteOfDay % 60,
        event.durationMinutes
    )
    PdaCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.padding(end = PdaSpacing.sm)
            ) {
                Text(
                    text = "%02d:%02d".format(event.startMinuteOfDay / 60, event.startMinuteOfDay % 60),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(event.title, style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "$dateLabel • $timeLabel",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (event.description.isNotBlank()) {
                    Text(
                        text = event.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            PdaStatusChip(
                label = event.category,
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
            )
            IconButton(
                onClick = onDelete,
                modifier = Modifier.minimumInteractiveComponentSize()
            ) {
                Icon(Icons.Rounded.Delete, contentDescription = "Delete event")
            }
        }
    }
}
