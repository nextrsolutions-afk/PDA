package com.example.ui.productivity

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.TaskAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.entity.RecurrenceType
import com.example.data.local.entity.SubtaskEntity
import com.example.data.local.entity.TaskEntity
import com.example.data.local.entity.TaskPriority
import com.example.ui.components.PdaCard
import com.example.ui.components.PdaConfirmDialog
import com.example.ui.components.PdaEmptyState
import com.example.ui.components.PdaSearchField
import com.example.ui.components.PdaStatusChip
import com.example.ui.theme.LocalPdaColors
import com.example.ui.theme.PdaSpacing
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TasksScreen(
    viewModel: ProductivityViewModel,
    openCreateOnStart: Boolean = false,
    onConsumeCreateTrigger: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf(TaskFilter.ALL) }
    var selectedCategory by remember { mutableStateOf("All") }
    var expandedTaskId by remember { mutableStateOf<Long?>(null) }
    var editingTask by remember { mutableStateOf<TaskEntity?>(null) }
    var showCreateDialog by remember { mutableStateOf(openCreateOnStart) }
    var deleteTarget by remember { mutableStateOf<TaskEntity?>(null) }

    LaunchedEffect(openCreateOnStart) {
        if (openCreateOnStart) {
            showCreateDialog = true
            onConsumeCreateTrigger()
        }
    }

    val todayEpoch = remember { LocalDate.now().toEpochDay() }
    val categories = remember(state.tasks) {
        listOf("All") + state.tasks.map { it.category }.distinct().sorted()
    }

    val filteredTasks = remember(state.tasks, searchQuery, selectedFilter, selectedCategory) {
        state.tasks.filter { task ->
            val matchesQuery = searchQuery.isBlank() ||
                task.title.contains(searchQuery, ignoreCase = true) ||
                task.description.contains(searchQuery, ignoreCase = true)
            val matchesCat = selectedCategory == "All" || task.category == selectedCategory
            val matchesFilter = when (selectedFilter) {
                TaskFilter.ALL -> !task.isCompleted
                TaskFilter.TODAY -> !task.isCompleted && (task.dueDateEpochDay == null || task.dueDateEpochDay <= todayEpoch)
                TaskFilter.HIGH_PRIORITY -> !task.isCompleted &&
                    (task.priority == TaskPriority.HIGH.name || task.priority == TaskPriority.URGENT.name)
                TaskFilter.COMPLETED -> task.isCompleted
            }
            matchesQuery && matchesCat && matchesFilter
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showCreateDialog = true },
                modifier = Modifier.testTag("add_task_fab")
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "Create task")
            }
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(PdaSpacing.md),
            verticalArrangement = Arrangement.spacedBy(PdaSpacing.sm)
        ) {
            item(key = "tasks_header") {
                val activeCount = state.tasks.count { !it.isCompleted }
                val dueTodayCount = state.tasks.count {
                    !it.isCompleted && (it.dueDateEpochDay == null || it.dueDateEpochDay <= todayEpoch)
                }
                val doneCount = state.tasks.count { it.isCompleted }
                Column(verticalArrangement = Arrangement.spacedBy(PdaSpacing.sm)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(PdaSpacing.xs)
                    ) {
                        com.example.ui.components.PdaMetricTile(
                            label = "Open",
                            value = activeCount.toString(),
                            icon = Icons.Rounded.RadioButtonUnchecked,
                            accentColor = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f)
                        )
                        com.example.ui.components.PdaMetricTile(
                            label = "Today",
                            value = dueTodayCount.toString(),
                            icon = Icons.Rounded.TaskAlt,
                            accentColor = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.weight(1f)
                        )
                        com.example.ui.components.PdaMetricTile(
                            label = "Done",
                            value = doneCount.toString(),
                            icon = Icons.Rounded.CheckCircle,
                            accentColor = LocalPdaColors.current.success,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    PdaSearchField(
                        query = searchQuery,
                        onQueryChange = { searchQuery = it },
                        placeholder = "Search tasks...",
                        testTag = "tasks_search_input"
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(PdaSpacing.xs),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        TaskFilter.entries.forEach { filter ->
                            FilterChip(
                                selected = selectedFilter == filter,
                                onClick = { selectedFilter = filter },
                                shape = androidx.compose.foundation.shape.CircleShape,
                                label = { Text(filter.label) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            )
                        }
                    }
                    if (categories.size > 1) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(PdaSpacing.xs),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            categories.forEach { cat ->
                                FilterChip(
                                    selected = selectedCategory == cat,
                                    onClick = { selectedCategory = cat },
                                    shape = androidx.compose.foundation.shape.CircleShape,
                                    label = { Text(cat) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                )
                            }
                        }
                    }
                }
            }

            if (filteredTasks.isEmpty()) {
                item(key = "tasks_empty") {
                    PdaEmptyState(
                        icon = Icons.Rounded.TaskAlt,
                        title = "No matching tasks",
                        description = "Tap + to add a task with priority, due date, recurrence, and subtasks.",
                        actionLabel = "Create Task",
                        onAction = { showCreateDialog = true }
                    )
                }
            } else {
                items(items = filteredTasks, key = { it.id }) { task ->
                    val subtasks = state.subtasks.filter { it.taskId == task.id }
                    TaskItemCard(
                        task = task,
                        subtasks = subtasks,
                        isExpanded = expandedTaskId == task.id,
                        onToggleExpand = {
                            expandedTaskId = if (expandedTaskId == task.id) null else task.id
                        },
                        onToggleComplete = { viewModel.toggleTaskComplete(task) },
                        onEdit = { editingTask = task },
                        onDelete = { deleteTarget = task },
                        onAddSubtask = { title -> viewModel.addSubtask(task.id, title) },
                        onToggleSubtask = viewModel::toggleSubtask,
                        onDeleteSubtask = viewModel::deleteSubtask
                    )
                }
            }
        }
    }

    if (showCreateDialog || editingTask != null) {
        TaskEditorDialog(
            initial = editingTask,
            onDismiss = {
                showCreateDialog = false
                editingTask = null
            },
            onSave = { title, desc, priority, category, dueDay, recurrence ->
                viewModel.saveTask(
                    id = editingTask?.id ?: 0L,
                    title = title,
                    description = desc,
                    priority = priority,
                    category = category,
                    dueDateEpochDay = dueDay,
                    recurrence = recurrence,
                    projectId = editingTask?.projectId
                )
                showCreateDialog = false
                editingTask = null
            }
        )
    }

    deleteTarget?.let { target ->
        PdaConfirmDialog(
            title = "Delete Task",
            message = "Delete \"${target.title}\" and all its subtasks?",
            confirmLabel = "Delete",
            onConfirm = {
                viewModel.deleteTask(target.id)
                deleteTarget = null
            },
            onDismiss = { deleteTarget = null }
        )
    }
}

@Composable
private fun TaskItemCard(
    task: TaskEntity,
    subtasks: List<SubtaskEntity>,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    onToggleComplete: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onAddSubtask: (String) -> Unit,
    onToggleSubtask: (SubtaskEntity) -> Unit,
    onDeleteSubtask: (Long) -> Unit
) {
    val pdaColors = LocalPdaColors.current
    var newSubtaskText by remember { mutableStateOf("") }

    PdaCard(onClick = onToggleExpand) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onToggleComplete,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("toggle_task_${task.id}")
            ) {
                Icon(
                    imageVector = if (task.isCompleted) {
                        Icons.Rounded.CheckCircle
                    } else {
                        Icons.Rounded.RadioButtonUnchecked
                    },
                    contentDescription = "Mark task complete",
                    tint = if (task.isCompleted) pdaColors.success else MaterialTheme.colorScheme.primary
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = task.title,
                    style = MaterialTheme.typography.titleMedium,
                    textDecoration = if (task.isCompleted) TextDecoration.LineThrough else TextDecoration.None,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(top = 4.dp)
                ) {
                    PdaStatusChip(
                        label = task.priority,
                        containerColor = when (task.priority) {
                            TaskPriority.URGENT.name, TaskPriority.HIGH.name ->
                                MaterialTheme.colorScheme.errorContainer
                            else -> MaterialTheme.colorScheme.surfaceVariant
                        },
                        contentColor = when (task.priority) {
                            TaskPriority.URGENT.name, TaskPriority.HIGH.name ->
                                MaterialTheme.colorScheme.error
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                    PdaStatusChip(
                        label = task.category,
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    task.dueDateEpochDay?.let { epoch ->
                        val dateText = LocalDate.ofEpochDay(epoch)
                            .format(DateTimeFormatter.ofPattern("MMM d"))
                        Text(
                            text = dateText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            IconButton(
                onClick = onToggleExpand,
                modifier = Modifier.minimumInteractiveComponentSize()
            ) {
                Icon(
                    imageVector = if (isExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = "Task details"
                )
            }
        }

        AnimatedVisibility(visible = isExpanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = PdaSpacing.xs),
                verticalArrangement = Arrangement.spacedBy(PdaSpacing.xs)
            ) {
                if (task.description.isNotBlank()) {
                    Text(
                        text = task.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (task.recurrence != RecurrenceType.NONE.name) {
                    Text(
                        text = "Repeats: ${task.recurrence}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Text(
                    text = "Subtasks (${subtasks.count { it.isCompleted }}/${subtasks.size})",
                    style = MaterialTheme.typography.labelLarge
                )
                subtasks.forEach { sub ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { onToggleSubtask(sub) }, modifier = Modifier.minimumInteractiveComponentSize()) {
                            Icon(
                                imageVector = if (sub.isCompleted) {
                                    Icons.Rounded.CheckBox
                                } else {
                                    Icons.Rounded.CheckBoxOutlineBlank
                                },
                                contentDescription = "Toggle subtask",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Text(
                            text = sub.title,
                            style = MaterialTheme.typography.bodySmall,
                            textDecoration = if (sub.isCompleted) TextDecoration.LineThrough else TextDecoration.None,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { onDeleteSubtask(sub.id) }, modifier = Modifier.minimumInteractiveComponentSize()) {
                            Icon(Icons.Rounded.Delete, contentDescription = "Delete subtask", modifier = Modifier.size(16.dp))
                        }
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(PdaSpacing.xs)
                ) {
                    OutlinedTextField(
                        value = newSubtaskText,
                        onValueChange = { newSubtaskText = it },
                        placeholder = { Text("Add subtask...") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = {
                            if (newSubtaskText.isNotBlank()) {
                                onAddSubtask(newSubtaskText)
                                newSubtaskText = ""
                            }
                        }
                    ) { Text("Add") }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onEdit) {
                        Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Edit")
                    }
                    TextButton(onClick = onDelete) {
                        Icon(
                            Icons.Rounded.Delete,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Delete", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TaskEditorDialog(
    initial: TaskEntity?,
    onDismiss: () -> Unit,
    onSave: (String, String, TaskPriority, String, Long?, RecurrenceType) -> Unit
) {
    val todayEpoch = remember { LocalDate.now().toEpochDay() }
    var title by remember(initial) { mutableStateOf(initial?.title.orEmpty()) }
    var description by remember(initial) { mutableStateOf(initial?.description.orEmpty()) }
    var category by remember(initial) { mutableStateOf(initial?.category ?: "Personal") }
    var priority by remember(initial) {
        mutableStateOf(
            runCatching { TaskPriority.valueOf(initial?.priority ?: TaskPriority.MEDIUM.name) }
                .getOrDefault(TaskPriority.MEDIUM)
        )
    }
    var dueEpochDay by remember(initial) {
        mutableStateOf(if (initial != null) initial.dueDateEpochDay else todayEpoch)
    }
    var recurrence by remember(initial) {
        mutableStateOf(
            runCatching { RecurrenceType.valueOf(initial?.recurrence ?: RecurrenceType.NONE.name) }
                .getOrDefault(RecurrenceType.NONE)
        )
    }
    val presetDueDays = remember(todayEpoch) {
        listOf(
            todayEpoch to "Today",
            (todayEpoch + 1L) to "Tomorrow",
            (todayEpoch + 7L) to "Next Week",
            null to "No Date"
        )
    }
    val initialCustomDue = initial?.dueDateEpochDay?.takeIf { d ->
        presetDueDays.none { it.first == d }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "New Task" else "Edit Task") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(PdaSpacing.xs)
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Task title") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("task_title_input")
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Details (optional)") },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = category,
                    onValueChange = { category = it },
                    label = { Text("Category") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Priority", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TaskPriority.entries.forEach { p ->
                        FilterChip(
                            selected = priority == p,
                            onClick = { priority = p },
                            label = { Text(p.label) }
                        )
                    }
                }
                Text("Due Date", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (initialCustomDue != null) {
                        val customLabel = LocalDate.ofEpochDay(initialCustomDue)
                            .format(DateTimeFormatter.ofPattern("MMM d"))
                        FilterChip(
                            selected = dueEpochDay == initialCustomDue,
                            onClick = { dueEpochDay = initialCustomDue },
                            label = { Text("Keep ($customLabel)") }
                        )
                    }
                    presetDueDays.forEach { (epoch, lbl) ->
                        FilterChip(
                            selected = dueEpochDay == epoch,
                            onClick = { dueEpochDay = epoch },
                            label = { Text(lbl) }
                        )
                    }
                }
                Text("Recurrence", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    RecurrenceType.entries.forEach { rec ->
                        FilterChip(
                            selected = recurrence == rec,
                            onClick = { recurrence = rec },
                            label = { Text(rec.label) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(title, description, priority, category, dueEpochDay, recurrence) },
                enabled = title.isNotBlank(),
                modifier = Modifier.testTag("save_task_button")
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
