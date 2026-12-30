package com.example.ui.productivity

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Loop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.entity.GoalEntity
import com.example.data.repository.ProductivityRepository
import com.example.ui.components.PdaCard
import com.example.ui.components.PdaConfirmDialog
import com.example.ui.components.PdaEmptyState
import com.example.ui.components.PdaStatusChip
import com.example.ui.theme.LocalPdaColors
import com.example.ui.theme.PdaSpacing
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@Composable
fun GoalsScreen(
    viewModel: ProductivityViewModel,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var showCompleted by remember { mutableStateOf(false) }
    var showCreate by remember { mutableStateOf(false) }
    var deleteGoalTarget by remember { mutableStateOf<GoalEntity?>(null) }

    val filtered = remember(state.goals, showCompleted) {
        state.goals.filter { it.isCompleted == showCompleted }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            FloatingActionButton(onClick = { showCreate = true }) {
                Icon(Icons.Rounded.Add, contentDescription = "Create goal")
            }
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(PdaSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(PdaSpacing.sm)
        ) {
            item(key = "goals_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Goals", style = MaterialTheme.typography.headlineSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        FilterChip(
                            selected = !showCompleted,
                            onClick = { showCompleted = false },
                            label = { Text("Active") }
                        )
                        FilterChip(
                            selected = showCompleted,
                            onClick = { showCompleted = true },
                            label = { Text("Completed") }
                        )
                    }
                }
            }

            if (filtered.isEmpty()) {
                item(key = "goals_empty") {
                    PdaEmptyState(
                        icon = Icons.Rounded.Flag,
                        title = if (showCompleted) "No completed goals yet" else "No active goals",
                        description = "Set long-term goals with target dates, milestones, and progress tracking.",
                        actionLabel = if (!showCompleted) "Create Goal" else null,
                        onAction = if (!showCompleted) {
                            { showCreate = true }
                        } else null
                    )
                }
            } else {
                items(items = filtered, key = { it.id }) { goal ->
                    GoalCard(
                        goal = goal,
                        milestones = state.goalMilestones.filter { it.goalId == goal.id },
                        onProgressChange = { pct, note -> viewModel.updateGoalProgress(goal, pct, note) },
                        onAddMilestone = { title -> viewModel.addGoalMilestone(goal.id, title) },
                        onToggleMilestone = viewModel::toggleGoalMilestone,
                        onDelete = { deleteGoalTarget = goal }
                    )
                }
            }
        }
    }

    deleteGoalTarget?.let { target ->
        PdaConfirmDialog(
            title = "Delete Goal?",
            message = "Permanently delete \"${target.title}\" and its progress history?",
            confirmLabel = "Delete",
            onConfirm = {
                viewModel.deleteGoal(target.id)
                deleteGoalTarget = null
            },
            onDismiss = { deleteGoalTarget = null }
        )
    }

    if (showCreate) {
        var title by remember { mutableStateOf("") }
        var description by remember { mutableStateOf("") }
        var category by remember { mutableStateOf("Personal") }
        var daysToTarget by remember { mutableStateOf("30") }
        val parsedDays = daysToTarget.toLongOrNull()
        val validDays = parsedDays != null && parsedDays in 1L..3650L

        AlertDialog(
            onDismissRequest = { showCreate = false },
            title = { Text("New Goal") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(PdaSpacing.xs)
                ) {
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("Goal title") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = description,
                        onValueChange = { description = it },
                        label = { Text("Why it matters") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = category,
                        onValueChange = { category = it },
                        label = { Text("Category") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = daysToTarget,
                        onValueChange = { daysToTarget = it.filter(Char::isDigit).take(4) },
                        label = { Text("Target days from today") },
                        supportingText = {
                            if (!validDays) {
                                Text("Enter a value from 1 to 3650 days.")
                            }
                        },
                        isError = !validDays,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        parsedDays?.takeIf { it in 1L..3650L }?.let { days ->
                            viewModel.saveGoal(
                                title = title,
                                description = description,
                                category = category,
                                targetDateEpochDay = LocalDate.now().plusDays(days).toEpochDay()
                            )
                            showCreate = false
                        }
                    },
                    enabled = title.isNotBlank() && validDays
                ) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showCreate = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun GoalCard(
    goal: GoalEntity,
    milestones: List<com.example.data.local.entity.GoalMilestoneEntity>,
    onProgressChange: (Int, String) -> Unit,
    onAddMilestone: (String) -> Unit,
    onToggleMilestone: (com.example.data.local.entity.GoalMilestoneEntity) -> Unit,
    onDelete: () -> Unit
) {
    var sliderValue by remember(goal.id, goal.progressPercent) { mutableFloatStateOf(goal.progressPercent.toFloat()) }
    var milestoneInput by remember { mutableStateOf("") }

    PdaCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = goal.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                val targetText = goal.targetDateEpochDay?.let {
                    "Target: ${LocalDate.ofEpochDay(it).format(DateTimeFormatter.ofPattern("MMM d, yyyy"))}"
                } ?: "No target date"
                Text(
                    text = "${goal.category} • $targetText",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            PdaStatusChip(
                label = "${goal.progressPercent}%",
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
            )
            IconButton(
                onClick = onDelete,
                modifier = Modifier.minimumInteractiveComponentSize()
            ) {
                Icon(Icons.Rounded.Delete, contentDescription = "Delete goal")
            }
        }
        if (goal.description.isNotBlank()) {
            Text(
                text = goal.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Slider(
            value = sliderValue,
            onValueChange = { sliderValue = it },
            valueRange = 0f..100f,
            onValueChangeFinished = {
                onProgressChange(sliderValue.toInt(), goal.progressNotes)
            }
        )

        milestones.forEach { m ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { onToggleMilestone(m) }, modifier = Modifier.minimumInteractiveComponentSize()) {
                    Icon(
                        imageVector = if (m.isCompleted) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
                        contentDescription = "Toggle milestone",
                        modifier = Modifier.size(18.dp)
                    )
                }
                Text(
                    text = m.title,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(PdaSpacing.xs)
        ) {
            OutlinedTextField(
                value = milestoneInput,
                onValueChange = { milestoneInput = it },
                placeholder = { Text("Add milestone...") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = {
                if (milestoneInput.isNotBlank()) {
                    onAddMilestone(milestoneInput)
                    milestoneInput = ""
                }
            }) { Text("Add") }
        }
    }
}

@Composable
fun HabitsScreen(
    viewModel: ProductivityViewModel,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var showCreate by remember { mutableStateOf(false) }
    var deleteHabitTitle by remember { mutableStateOf("") }
    var deleteHabitAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val today = remember { LocalDate.now().toEpochDay() }
    val last7Days = remember(today) { (6L downTo 0L).map { today - it } }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            FloatingActionButton(onClick = { showCreate = true }) {
                Icon(Icons.Rounded.Add, contentDescription = "Create habit")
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
            item(key = "habits_header") {
                Column {
                    Text("Habits", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        text = "Daily & weekly consistency tracking",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (state.habits.isEmpty()) {
                item(key = "habits_empty") {
                    PdaEmptyState(
                        icon = Icons.Rounded.Loop,
                        title = "No habits tracked yet",
                        description = "Build daily and weekly habits with streak and completion history.",
                        actionLabel = "Add Habit",
                        onAction = { showCreate = true }
                    )
                }
            } else {
                items(items = state.habits, key = { it.id }) { habit ->
                    val completedDays = state.habitLogs
                        .filter { it.habitId == habit.id && it.completed }
                        .map { it.epochDay }
                        .toSet()
                    val streak = ProductivityRepository.calculateHabitStreak(completedDays, today)
                    val weekCompletions = last7Days.count { it in completedDays }

                    PdaCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = habit.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${habit.category} • Streak: $streak d • This week: $weekCompletions/${habit.targetPerWeek}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(
                                onClick = {
                                    deleteHabitTitle = habit.title
                                    deleteHabitAction = { viewModel.deleteHabit(habit) }
                                },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Rounded.Delete, contentDescription = "Delete habit")
                            }
                        }
                        Spacer(modifier = Modifier.height(PdaSpacing.xs))
                        LinearProgressIndicator(
                            progress = { (weekCompletions.toFloat() / habit.targetPerWeek.coerceAtLeast(1)).coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(4.dp))
                        )
                        Spacer(modifier = Modifier.height(PdaSpacing.sm))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            last7Days.forEach { dayEpoch ->
                                val isDone = dayEpoch in completedDays
                                val dayChar = LocalDate.ofEpochDay(dayEpoch)
                                    .format(DateTimeFormatter.ofPattern("E"))
                                    .take(2)
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier
                                        .clip(MaterialTheme.shapes.small)
                                        .clickable { viewModel.toggleHabitForDay(habit.id, dayEpoch, isDone) }
                                        .padding(4.dp)
                                ) {
                                    Text(
                                        text = dayChar,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Box(
                                        modifier = Modifier
                                            .size(28.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (isDone) LocalPdaColors.current.success
                                                else MaterialTheme.colorScheme.surfaceContainerHigh
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = if (isDone) "✓" else "",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onPrimary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreate) {
        var title by remember { mutableStateOf("") }
        var category by remember { mutableStateOf("Health") }
        var targetPerWeek by remember { mutableIntStateOf(5) }
        AlertDialog(
            onDismissRequest = { showCreate = false },
            title = { Text("New Habit") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(PdaSpacing.xs)
                ) {
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("Habit name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = category,
                        onValueChange = { category = it },
                        label = { Text("Category") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = targetPerWeek.toString(),
                        onValueChange = { targetPerWeek = it.toIntOrNull()?.coerceIn(1, 7) ?: 5 },
                        label = { Text("Target days per week (1-7)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.createHabit(title, category, targetPerWeek)
                        showCreate = false
                    },
                    enabled = title.isNotBlank()
                ) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showCreate = false }) { Text("Cancel") }
            }
        )
    }

    deleteHabitAction?.let { action ->
        PdaConfirmDialog(
            title = "Delete Habit?",
            message = "Permanently delete \"${deleteHabitTitle}\" and its completion history?",
            confirmLabel = "Delete",
            onConfirm = {
                action()
                deleteHabitAction = null
                deleteHabitTitle = ""
            },
            onDismiss = {
                deleteHabitAction = null
                deleteHabitTitle = ""
            }
        )
    }
}
