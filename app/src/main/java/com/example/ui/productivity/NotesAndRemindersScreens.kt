package com.example.ui.productivity

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Snooze
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Unarchive
import androidx.compose.material3.AssistChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.entity.NoteEntity
import com.example.data.local.entity.RecurrenceType
import com.example.data.local.entity.ReminderEntity
import com.example.data.local.entity.ReminderStatus
import com.example.ui.components.PdaCard
import com.example.ui.components.PdaConfirmDialog
import com.example.ui.components.PdaEmptyState
import com.example.ui.components.PdaSearchField
import com.example.ui.components.PdaStatusChip
import com.example.ui.theme.PdaSpacing
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NotesScreen(
    viewModel: ProductivityViewModel,
    openCreateOnStart: Boolean = false,
    onConsumeCreateTrigger: () -> Unit = {},
    showTitle: Boolean = true,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var showArchived by remember { mutableStateOf(false) }
    var selectedCategory by remember { mutableStateOf("All") }
    var editingNote by remember { mutableStateOf<NoteEntity?>(null) }
    var showCreate by remember { mutableStateOf(openCreateOnStart) }
    var deleteTarget by remember { mutableStateOf<NoteEntity?>(null) }

    LaunchedEffect(openCreateOnStart) {
        if (openCreateOnStart) {
            showCreate = true
            onConsumeCreateTrigger()
        }
    }

    val categories = remember(state.notes) {
        listOf("All") + state.notes.map { it.category }.distinct().sorted()
    }
    val filteredNotes = remember(state.notes, query, showArchived, selectedCategory) {
        state.notes.filter { note ->
            val archiveMatch = note.isArchived == showArchived
            val catMatch = selectedCategory == "All" || note.category == selectedCategory
            val qMatch = query.isBlank() ||
                note.title.contains(query, ignoreCase = true) ||
                note.content.contains(query, ignoreCase = true)
            archiveMatch && catMatch && qMatch
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showCreate = true },
                modifier = Modifier.testTag("add_note_fab")
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "Create note")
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
            item(key = "notes_header") {
                Column(verticalArrangement = Arrangement.spacedBy(PdaSpacing.xs)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (showTitle) {
                            Text("Notes", style = MaterialTheme.typography.headlineSmall)
                        } else {
                            Text(
                                text = if (showArchived) "Archived Notes" else "Active Notes",
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                        FilterChip(
                            selected = showArchived,
                            onClick = { showArchived = !showArchived },
                            label = { Text(if (showArchived) "Archived" else "Active") }
                        )
                    }
                    PdaSearchField(
                        query = query,
                        onQueryChange = { query = it },
                        placeholder = "Search notes..."
                    )
                    if (categories.size > 1) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            categories.forEach { cat ->
                                FilterChip(
                                    selected = selectedCategory == cat,
                                    onClick = { selectedCategory = cat },
                                    label = { Text(cat) }
                                )
                            }
                        }
                    }
                }
            }

            if (filteredNotes.isEmpty()) {
                item(key = "notes_empty") {
                    PdaEmptyState(
                        icon = Icons.Rounded.EditNote,
                        title = when {
                            query.isNotBlank() -> "No matching notes"
                            selectedCategory != "All" -> "No notes in this category"
                            showArchived -> "No archived notes"
                            else -> "No notes yet"
                        },
                        description = when {
                            query.isNotBlank() -> "Try a different search phrase or clear the search field."
                            selectedCategory != "All" -> "Choose All or another category to see more notes."
                            else -> "Capture quick thoughts, meeting summaries, or study notes."
                        },
                        actionLabel = if (!showArchived && query.isBlank() && selectedCategory == "All") "Create Note" else null,
                        onAction = if (!showArchived && query.isBlank() && selectedCategory == "All") {
                            { showCreate = true }
                        } else null
                    )
                }
            } else {
                items(items = filteredNotes, key = { it.id }) { note ->
                    var showActions by remember(note.id) { mutableStateOf(false) }
                    PdaCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = note.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (note.isPinned) {
                                        PdaStatusChip(
                                            label = "Pinned",
                                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                    }
                                }
                                Text(
                                    text = note.category,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Box {
                                IconButton(
                                    onClick = { showActions = true },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("note_actions_${note.id}")
                                ) {
                                    Icon(Icons.Rounded.MoreVert, contentDescription = "Note actions")
                                }
                                DropdownMenu(
                                    expanded = showActions,
                                    onDismissRequest = { showActions = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text(if (note.isPinned) "Unpin note" else "Pin note") },
                                        leadingIcon = { Icon(Icons.Rounded.PushPin, contentDescription = null) },
                                        onClick = {
                                            showActions = false
                                            viewModel.toggleNotePin(note)
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Edit note") },
                                        leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                                        onClick = {
                                            showActions = false
                                            editingNote = note
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text(if (note.isArchived) "Restore note" else "Archive note") },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = if (note.isArchived) Icons.Rounded.Unarchive else Icons.Rounded.Archive,
                                                contentDescription = null
                                            )
                                        },
                                        onClick = {
                                            showActions = false
                                            viewModel.toggleNoteArchive(note)
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Delete note") },
                                        leadingIcon = { Icon(Icons.Rounded.Delete, contentDescription = null) },
                                        onClick = {
                                            showActions = false
                                            deleteTarget = note
                                        }
                                    )
                                }
                            }
                        }
                        if (note.content.isNotBlank()) {
                            Text(
                                text = note.content,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = PdaSpacing.xs)
                            )
                        }
                        if (!note.attachmentUri.isNullOrBlank()) {
                            AssistChip(
                                onClick = { viewModel.openAttachment(note.attachmentUri) },
                                leadingIcon = {
                                    Icon(Icons.Rounded.AttachFile, contentDescription = null, modifier = Modifier.size(16.dp))
                                },
                                label = { Text(note.attachmentLabel.ifBlank { "Attached file" }) },
                                modifier = Modifier.padding(top = PdaSpacing.xs)
                            )
                        }
                    }
                }
            }
        }
    }

    if (showCreate || editingNote != null) {
        var title by remember(editingNote) { mutableStateOf(editingNote?.title.orEmpty()) }
        var content by remember(editingNote) { mutableStateOf(editingNote?.content.orEmpty()) }
        var category by remember(editingNote) { mutableStateOf(editingNote?.category ?: "General") }
        var attachmentUri by remember(editingNote) { mutableStateOf(editingNote?.attachmentUri) }
        var attachmentLabel by remember(editingNote) { mutableStateOf(editingNote?.attachmentLabel.orEmpty()) }

        val attachLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.OpenDocument()
        ) { uri ->
            if (uri != null) {
                viewModel.takeAttachmentPermission(uri)
                attachmentUri = uri.toString()
                attachmentLabel = uri.lastPathSegment?.substringAfterLast('/') ?: "Attachment"
            }
        }

        AlertDialog(
            onDismissRequest = {
                showCreate = false
                editingNote = null
            },
            title = { Text(if (editingNote == null) "New Note" else "Edit Note") },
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
                        value = category,
                        onValueChange = { category = it },
                        label = { Text("Category") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(
                            "• " to "Bullet",
                            "[ ] " to "Check",
                            "## " to "Heading",
                            "\n---\n" to "Divider"
                        ).forEach { (snippet, label) ->
                            FilterChip(
                                selected = false,
                                onClick = {
                                    content = if (content.isBlank()) snippet else "$content\n$snippet"
                                },
                                label = { Text(label) }
                            )
                        }
                    }
                    OutlinedTextField(
                        value = content,
                        onValueChange = { content = it },
                        label = { Text("Content") },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(PdaSpacing.xs)
                    ) {
                        OutlinedButton(onClick = { attachLauncher.launch(arrayOf("*/*")) }) {
                            Icon(Icons.Rounded.AttachFile, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text(if (attachmentUri == null) " Attach File" else " Replace File")
                        }
                        if (attachmentLabel.isNotBlank()) {
                            Text(
                                text = attachmentLabel,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.saveNote(
                            id = editingNote?.id ?: 0L,
                            title = title,
                            content = content,
                            category = category,
                            isPinned = editingNote?.isPinned ?: false,
                            attachmentUri = attachmentUri,
                            attachmentLabel = attachmentLabel
                        )
                        showCreate = false
                        editingNote = null
                    },
                    enabled = title.isNotBlank() || content.isNotBlank()
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showCreate = false
                    editingNote = null
                }) { Text("Cancel") }
            }
        )
    }

    deleteTarget?.let { target ->
        PdaConfirmDialog(
            title = "Delete Note",
            message = "Permanently delete \"${target.title}\"?",
            confirmLabel = "Delete",
            onConfirm = {
                viewModel.deleteNote(target.id)
                deleteTarget = null
            },
            onDismiss = { deleteTarget = null }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RemindersScreen(
    viewModel: ProductivityViewModel,
    openCreateOnStart: Boolean = false,
    onConsumeCreateTrigger: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var showCreate by remember { mutableStateOf(openCreateOnStart) }
    var deleteReminderTarget by remember { mutableStateOf<ReminderEntity?>(null) }
    LaunchedEffect(openCreateOnStart) {
        if (openCreateOnStart) {
            showCreate = true
            onConsumeCreateTrigger()
        }
    }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ -> }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    showCreate = true
                },
                modifier = Modifier.testTag("add_reminder_fab")
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "Create reminder")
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
            item(key = "reminders_header") {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Reminders", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        text = "Scheduled reliably with WorkManager (approximate timing under OS battery rules).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (state.reminders.isEmpty()) {
                item(key = "reminders_empty") {
                    PdaEmptyState(
                        icon = Icons.Rounded.NotificationsActive,
                        title = "No active reminders",
                        description = "Create a reminder with recurrence, snooze, and notification support.",
                        actionLabel = "New Reminder",
                        onAction = { showCreate = true }
                    )
                }
            } else {
                items(items = state.reminders, key = { it.id }) { rem ->
                    val timeLabel = Instant.ofEpochMilli(rem.triggerAtMillis)
                        .atZone(ZoneId.systemDefault())
                        .format(DateTimeFormatter.ofPattern("MMM d • HH:mm"))
                    PdaCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Alarm,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(PdaSpacing.sm))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(rem.title, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = "$timeLabel • ${rem.recurrence} • ${rem.status}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (rem.notes.isNotBlank()) {
                                    Text(
                                        text = rem.notes,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            if (rem.status != ReminderStatus.DISMISSED.name) {
                                IconButton(
                                    onClick = { viewModel.snoozeReminder15Min(rem) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(Icons.Rounded.Snooze, contentDescription = "Snooze 15 minutes")
                                }
                                TextButton(
                                    onClick = { viewModel.dismissReminder(rem.id) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Text("Dismiss")
                                }
                            }
                            IconButton(
                                onClick = { deleteReminderTarget = rem },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Rounded.Delete, contentDescription = "Delete reminder")
                            }
                        }
                    }
                }
            }
        }
    }

    deleteReminderTarget?.let { target ->
        PdaConfirmDialog(
            title = "Delete Reminder?",
            message = "Permanently delete \"${target.title}\"? This cannot be undone.",
            confirmLabel = "Delete",
            onConfirm = {
                viewModel.deleteReminder(target.id)
                deleteReminderTarget = null
            },
            onDismiss = { deleteReminderTarget = null }
        )
    }

    if (showCreate) {
        var title by remember { mutableStateOf("") }
        var notes by remember { mutableStateOf("") }
        var delayMinutes by remember { mutableLongStateOf(30L) }
        var recurrence by remember { mutableStateOf(RecurrenceType.NONE) }

        AlertDialog(
            onDismissRequest = { showCreate = false },
            title = { Text("Schedule Reminder") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(PdaSpacing.xs)
                ) {
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("Reminder title") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = notes,
                        onValueChange = { notes = it },
                        label = { Text("Notes (optional)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("Trigger After", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(5L to "5m", 15L to "15m", 30L to "30m", 60L to "1h", 1440L to "Tomorrow").forEach { (mins, label) ->
                            FilterChip(
                                selected = delayMinutes == mins,
                                onClick = { delayMinutes = mins },
                                label = { Text(label) }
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
                    onClick = {
                        viewModel.saveReminder(
                            title = title,
                            notes = notes,
                            triggerAtMillis = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(delayMinutes),
                            recurrence = recurrence
                        )
                        showCreate = false
                    },
                    enabled = title.isNotBlank()
                ) { Text("Schedule") }
            },
            dismissButton = {
                TextButton(onClick = { showCreate = false }) { Text("Cancel") }
            }
        )
    }
}
