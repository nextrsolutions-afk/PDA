package com.example.ui.modules

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.components.PdaCard
import com.example.ui.components.PdaStatusChip
import com.example.ui.theme.PdaSpacing
import java.time.LocalDate

/** Full-screen workspace for one selected project. */
@Composable
fun ProjectWorkspaceScreen(
    projectId: Long,
    viewModel: LifeModulesViewModel,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val project = state.projects.firstOrNull { it.id == projectId }

    if (project == null) {
        Column(
            modifier = modifier.fillMaxSize().padding(PdaSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(PdaSpacing.sm)
        ) {
            Text("Project not found", style = MaterialTheme.typography.headlineSmall)
            Text("This project may have been deleted. Go back to the projects list.")
        }
        return
    }

    val milestones = state.projectMilestones.filter { it.projectId == projectId }
    val tasks = state.projectTasks.filter { it.projectId == projectId }
    val total = milestones.size + tasks.size
    val completed = milestones.count { it.isCompleted } + tasks.count { it.isCompleted }
    val progress = if (total == 0) 0 else completed * 100 / total

    LazyColumn(
        modifier = modifier.fillMaxSize().testTag("project_workspace_screen"),
        contentPadding = PaddingValues(horizontal = PdaSpacing.lg, vertical = PdaSpacing.md),
        verticalArrangement = Arrangement.spacedBy(PdaSpacing.md)
    ) {
        item(key = "project_overview") {
            Column(verticalArrangement = Arrangement.spacedBy(PdaSpacing.sm)) {
                Text(project.title, style = MaterialTheme.typography.headlineMedium)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    PdaStatusChip(
                        label = project.status,
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Text("$progress% tracked", color = MaterialTheme.colorScheme.primary)
                }
                if (project.description.isNotBlank()) {
                    Text(project.description, style = MaterialTheme.typography.bodyLarge)
                }
                project.deadlineEpochDay?.let {
                    Text("Deadline: ${LocalDate.ofEpochDay(it)}", style = MaterialTheme.typography.bodySmall)
                }
                Text(
                    "${tasks.count { it.isCompleted }}/${tasks.size} tasks • ${milestones.count { it.isCompleted }}/${milestones.size} milestones completed",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (project.notes.isNotBlank()) {
            item(key = "project_notes") {
                PdaCard {
                    Text("Project notes & context", style = MaterialTheme.typography.titleMedium)
                    Text(project.notes)
                }
            }
        }

        item(key = "milestones_heading") {
            Text("Milestones", style = MaterialTheme.typography.titleLarge)
        }
        if (milestones.isEmpty()) {
            item(key = "milestones_empty") { Text("No milestones added yet.") }
        } else {
            items(milestones, key = { "milestone_${it.id}" }) { milestone ->
                PdaCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (milestone.isCompleted) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(milestone.title, modifier = Modifier.weight(1f).padding(start = 10.dp))
                        TextButton(onClick = { viewModel.toggleProjectMilestone(milestone) }) {
                            Text(if (milestone.isCompleted) "Reopen" else "Complete")
                        }
                    }
                }
            }
        }

        item(key = "tasks_heading") {
            Text("Linked tasks", style = MaterialTheme.typography.titleLarge)
        }
        if (tasks.isEmpty()) {
            item(key = "tasks_empty") { Text("No tasks are linked to this project yet.") }
        } else {
            items(tasks, key = { "task_${it.id}" }) { task ->
                PdaCard {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(task.title, style = MaterialTheme.typography.titleMedium)
                        if (task.description.isNotBlank()) Text(task.description, style = MaterialTheme.typography.bodySmall)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                if (task.isCompleted) "Completed" else "Open • ${task.priority} priority",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            TextButton(
                                onClick = { viewModel.toggleProjectTask(task) },
                                modifier = Modifier.testTag("project_task_toggle_${task.id}")
                            ) {
                                Text(if (task.isCompleted) "Reopen" else "Complete")
                            }
                        }
                    }
                }
            }
        }
    }
}
