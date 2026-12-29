package com.example.ui.modules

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Share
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.device.DeviceIntegrationManager
import com.example.data.local.entity.ProjectEntity
import com.example.data.local.entity.ProjectStatus
import com.example.ui.components.PdaCard
import com.example.ui.components.PdaEmptyState
import com.example.ui.components.PdaStatusChip
import com.example.ui.theme.PdaSpacing
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProjectsScreen(
    viewModel: LifeModulesViewModel,
    deviceManager: DeviceIntegrationManager? = null,
    onOpenProject: (Long) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var showCreate by remember { mutableStateOf(false) }
    var editingNotesProject by remember { mutableStateOf<ProjectEntity?>(null) }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showCreate = true },
                modifier = Modifier.testTag("add_project_fab")
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "Create project")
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
            item(key = "projects_header") {
                Column {
                    Text("Projects", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        text = "Manage personal projects, milestones, linked tasks, notes, and status reports",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (state.projects.isEmpty()) {
                item(key = "projects_empty") {
                    PdaEmptyState(
                        icon = Icons.Rounded.Folder,
                        title = "No personal projects yet",
                        description = "Create a project with status tracking, milestones, notes, and deadlines.",
                        actionLabel = "Create Project",
                        onAction = { showCreate = true }
                    )
                }
            } else {
                items(items = state.projects, key = { it.id }) { project ->
                    val milestones = state.projectMilestones.filter { it.projectId == project.id }
                    val doneCount = milestones.count { it.isCompleted }
                    val linkedTasks = state.projectTasks.filter { it.projectId == project.id }
                    val doneTasks = linkedTasks.count { it.isCompleted }
                    var milestoneInput by remember(project.id) { mutableStateOf("") }

                    PdaCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(project.title, style = MaterialTheme.typography.titleMedium)
                                val deadlineStr = project.deadlineEpochDay?.let {
                                    "Deadline: ${LocalDate.ofEpochDay(it).format(DateTimeFormatter.ofPattern("MMM d, yyyy"))}"
                                } ?: "No deadline"
                                Text(
                                    text = "$deadlineStr • $doneCount/${milestones.size} milestones • $doneTasks/${linkedTasks.size} tasks",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            PdaStatusChip(
                                label = project.status,
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            IconButton(
                                onClick = { editingNotesProject = project },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Rounded.Edit, contentDescription = "Edit project notes and status")
                            }
                            if (deviceManager != null) {
                                IconButton(
                                    onClick = { viewModel.shareProjectReport(project, deviceManager) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(Icons.Rounded.Share, contentDescription = "Share project report")
                                }
                            }
                            IconButton(
                                onClick = { viewModel.deleteProject(project.id) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Rounded.Delete, contentDescription = "Delete project")
                            }
                        }

                        if (project.description.isNotBlank()) {
                            Text(
                                text = project.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                        if (project.notes.isNotBlank()) {
                            Text(
                                text = "Notes: ${project.notes}",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }

                        TextButton(onClick = { onOpenProject(project.id) }, modifier = Modifier.testTag("open_project_${project.id}")) {
                            Text("Open full-screen workspace")
                        }
                        Spacer(modifier = Modifier.height(PdaSpacing.xs))
                        milestones.forEach { m ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { viewModel.toggleProjectMilestone(m) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(
                                        imageVector = if (m.isCompleted) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
                                        contentDescription = "Toggle project milestone",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Text(m.title, style = MaterialTheme.typography.bodySmall)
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
                                    viewModel.addProjectMilestone(project.id, milestoneInput)
                                    milestoneInput = ""
                                }
                            }) { Text("Add") }
                        }
                    }
                }
            }
        }
    }

    if (showCreate) {
        var title by remember { mutableStateOf("") }
        var description by remember { mutableStateOf("") }
        var notes by remember { mutableStateOf("") }
        var status by remember { mutableStateOf(ProjectStatus.ACTIVE) }
        var deadlineDays by remember { mutableStateOf("21") }
        AlertDialog(
            onDismissRequest = { showCreate = false },
            title = { Text("New Project") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(PdaSpacing.xs)
                ) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Project title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = description, onValueChange = { description = it }, label = { Text("Description") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Project notes") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = deadlineDays, onValueChange = { deadlineDays = it }, label = { Text("Deadline (days from today)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ProjectStatus.entries.forEach { st ->
                            FilterChip(selected = status == st, onClick = { status = st }, label = { Text(st.label) })
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val days = deadlineDays.toLongOrNull()
                        viewModel.saveProject(
                            title = title,
                            description = description,
                            status = status,
                            deadlineEpochDay = days?.let { LocalDate.now().plusDays(it).toEpochDay() },
                            notes = notes
                        )
                        showCreate = false
                    },
                    enabled = title.isNotBlank()
                ) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showCreate = false }) { Text("Cancel") } }
        )
    }

    editingNotesProject?.let { project ->
        var notes by remember(project.id) { mutableStateOf(project.notes) }
        var status by remember(project.id) {
            mutableStateOf(runCatching { ProjectStatus.valueOf(project.status) }.getOrDefault(ProjectStatus.ACTIVE))
        }
        AlertDialog(
            onDismissRequest = { editingNotesProject = null },
            title = { Text("Update ${project.title}") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(PdaSpacing.xs)
                ) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ProjectStatus.entries.forEach { st ->
                            FilterChip(selected = status == st, onClick = { status = st }, label = { Text(st.label) })
                        }
                    }
                    OutlinedTextField(
                        value = notes,
                        onValueChange = { notes = it },
                        label = { Text("Project notes & blockers") },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.updateProjectNotes(project, notes, status)
                    editingNotesProject = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editingNotesProject = null }) { Text("Cancel") } }
        )
    }
}
