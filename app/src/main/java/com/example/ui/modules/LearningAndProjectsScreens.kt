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
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.entity.LearningSubjectEntity
import com.example.ui.components.PdaCard
import com.example.ui.components.PdaConfirmDialog
import com.example.ui.components.PdaEmptyState
import com.example.ui.components.PdaSectionHeader
import com.example.ui.components.PdaStatusChip
import com.example.ui.theme.PdaSpacing
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LearningScreen(
    viewModel: LifeModulesViewModel,
    showTitle: Boolean = true,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var showAddSubject by remember { mutableStateOf(false) }
    var pendingDeleteDescription by remember { mutableStateOf("") }
    var pendingDeleteAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var sessionSubject by remember { mutableStateOf<LearningSubjectEntity?>(null) }
    var aiTargetSubject by remember { mutableStateOf<LearningSubjectEntity?>(null) }
    var flashcardSubject by remember { mutableStateOf<LearningSubjectEntity?>(null) }
    var revealedCards by remember { mutableStateOf(setOf<Long>()) }

    val totalMinutes = state.learningSessions.sumOf { it.durationMinutes }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showAddSubject = true },
                modifier = Modifier.testTag("add_subject_fab")
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "Add subject")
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
            item(key = "learning_header") {
                Column {
                    if (showTitle) {
                        Text("Learning & Knowledge", style = MaterialTheme.typography.headlineSmall)
                    }
                    Text(
                        text = "${state.subjects.size} subjects • ${state.learningChapters.size} chapters • $totalMinutes min studied",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (state.aiExplanationLoading || state.aiExplanationText.isNotBlank() || state.aiExplanationError != null) {
                item(key = "ai_explanation_card") {
                    PdaCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = state.aiExplanationTitle.ifBlank { "AI Study Explanation" },
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = { viewModel.clearAiExplanation() }) { Text("Dismiss") }
                        }
                        if (state.aiExplanationLoading) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
                        }
                        state.aiExplanationError?.let {
                            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                        if (state.aiExplanationText.isNotBlank()) {
                            Text(state.aiExplanationText, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }

            if (state.subjects.isEmpty()) {
                item(key = "learning_empty") {
                    PdaEmptyState(
                        icon = Icons.Rounded.School,
                        title = "No study subjects yet",
                        description = "Organize subjects, chapters, practice flashcards, and AI study explanations.",
                        actionLabel = "Add Subject",
                        onAction = { showAddSubject = true }
                    )
                }
            } else {
                items(items = state.subjects, key = { it.id }) { subject ->
                    var slider by remember(subject.id, subject.progressPercent) {
                        mutableFloatStateOf(subject.progressPercent.toFloat())
                    }
                    var chapterDraft by remember(subject.id) { mutableStateOf("") }
                    val subjectSessions = state.learningSessions.filter { it.subjectId == subject.id }
                    val chapters = state.learningChapters.filter { it.subjectId == subject.id }
                    val cards = state.practiceItems.filter { it.subjectId == subject.id }

                    PdaCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(subject.name, style = MaterialTheme.typography.titleMedium)
                                val revText = subject.revisionDueEpochDay?.let {
                                    "Revision: ${LocalDate.ofEpochDay(it).format(DateTimeFormatter.ofPattern("MMM d"))}"
                                } ?: "No revision set"
                                Text(
                                    text = "${subjectSessions.sumOf { it.durationMinutes }} min • ${chapters.count { it.isCompleted }}/${chapters.size} chapters • $revText",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            PdaStatusChip(
                                label = "${subject.progressPercent}%",
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            IconButton(
                                onClick = {
                                    pendingDeleteDescription = "Delete \"${subject.name}\" and its learning records?"
                                    pendingDeleteAction = { viewModel.deleteSubject(subject.id) }
                                },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Rounded.Delete, contentDescription = "Delete subject")
                            }
                        }
                        if (subject.goalDescription.isNotBlank()) {
                            Text(
                                text = subject.goalDescription,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Slider(
                            value = slider,
                            onValueChange = { slider = it },
                            valueRange = 0f..100f,
                            onValueChangeFinished = { viewModel.updateSubjectProgress(subject, slider.toInt()) }
                        )

                        // Chapters checklist
                        chapters.forEach { chapter ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(
                                    onClick = { viewModel.toggleLearningChapter(chapter) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(
                                        imageVector = if (chapter.isCompleted) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
                                        contentDescription = "Toggle chapter",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Text(
                                    text = chapter.title,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = {
                                        pendingDeleteDescription = "Delete chapter \"${chapter.title}\"?"
                                        pendingDeleteAction = { viewModel.deleteLearningChapter(chapter.id) }
                                    },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(Icons.Rounded.Delete, contentDescription = "Delete chapter", modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(PdaSpacing.xs)
                        ) {
                            OutlinedTextField(
                                value = chapterDraft,
                                onValueChange = { chapterDraft = it },
                                placeholder = { Text("Add chapter or syllabus item...") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = {
                                if (chapterDraft.isNotBlank()) {
                                    viewModel.addLearningChapter(subject.id, chapterDraft)
                                    chapterDraft = ""
                                }
                            }) { Text("Add") }
                        }

                        // Practice / Vocabulary items
                        if (cards.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(PdaSpacing.xs))
                            Text(
                                text = "Practice & Vocabulary (${cards.size})",
                                style = MaterialTheme.typography.labelLarge
                            )
                            cards.take(5).forEach { card ->
                                val shown = card.id in revealedCards
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(card.prompt, style = MaterialTheme.typography.bodySmall)
                                        if (shown) {
                                            Text(
                                                text = "Answer: ${card.answer}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    }
                                    TextButton(onClick = {
                                        revealedCards = if (shown) revealedCards - card.id else revealedCards + card.id
                                    }) { Text(if (shown) "Hide" else "Reveal") }
                                    TextButton(onClick = { viewModel.markPracticeReviewed(card) }) {
                                        Text(if (card.mastered) "Mastered ✓" else "Master")
                                    }
                                }
                            }
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(PdaSpacing.xs),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            OutlinedButton(onClick = { sessionSubject = subject }) {
                                Text("Log Session")
                            }
                            OutlinedButton(onClick = { flashcardSubject = subject }) {
                                Text("+ Flashcard")
                            }
                            OutlinedButton(onClick = { aiTargetSubject = subject }) {
                                Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                                Text(" AI Explain")
                            }
                        }
                    }
                }
            }

            if (state.learningSessions.isNotEmpty()) {
                item(key = "history_header") {
                    PdaSectionHeader(title = "Recent Study Sessions")
                }
                items(items = state.learningSessions.take(8), key = { "ses_${it.id}" }) { session ->
                    val subjectName = state.subjects.firstOrNull { it.id == session.subjectId }?.name ?: "Subject"
                    val dateStr = LocalDate.ofEpochDay(session.dateEpochDay).format(DateTimeFormatter.ofPattern("MMM d"))
                    PdaCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(session.topic, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = "$subjectName • $dateStr • ${session.durationMinutes} min",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(
                                onClick = {
                                    pendingDeleteDescription = "Delete the study session \"${session.topic}\"?"
                                    pendingDeleteAction = { viewModel.deleteStudySession(session.id) }
                                },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Rounded.Delete, contentDescription = "Delete session")
                            }
                        }
                    }
                }
            }
        }
    }

    pendingDeleteAction?.let { action ->
        PdaConfirmDialog(
            title = "Confirm deletion",
            message = pendingDeleteDescription,
            confirmLabel = "Delete",
            onConfirm = {
                action()
                pendingDeleteAction = null
                pendingDeleteDescription = ""
            },
            onDismiss = {
                pendingDeleteAction = null
                pendingDeleteDescription = ""
            }
        )
    }

    if (showAddSubject) {
        var name by remember { mutableStateOf("") }
        var goal by remember { mutableStateOf("") }
        var revisionDays by remember { mutableStateOf("7") }
        AlertDialog(
            onDismissRequest = { showAddSubject = false },
            title = { Text("New Study Subject") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(PdaSpacing.xs)
                ) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Subject name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = goal, onValueChange = { goal = it }, label = { Text("Learning goal") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = revisionDays, onValueChange = { revisionDays = it }, label = { Text("Revision due in (days)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val days = revisionDays.toLongOrNull()
                        viewModel.saveSubject(
                            name = name,
                            goalDescription = goal,
                            revisionDueEpochDay = days?.let { LocalDate.now().plusDays(it).toEpochDay() }
                        )
                        showAddSubject = false
                    },
                    enabled = name.isNotBlank()
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showAddSubject = false }) { Text("Cancel") } }
        )
    }

    sessionSubject?.let { subject ->
        var topic by remember { mutableStateOf("") }
        var duration by remember { mutableStateOf("45") }
        var notes by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { sessionSubject = null },
            title = { Text("Log Session • ${subject.name}") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(PdaSpacing.xs)
                ) {
                    OutlinedTextField(value = topic, onValueChange = { topic = it }, label = { Text("Topic studied") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = duration, onValueChange = { duration = it }, label = { Text("Duration (minutes)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notes") }, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                val mins = duration.toIntOrNull() ?: 0
                Button(
                    onClick = {
                        viewModel.logStudySession(subject.id, topic, mins, notes)
                        sessionSubject = null
                    },
                    enabled = topic.isNotBlank() && mins > 0
                ) { Text("Log") }
            },
            dismissButton = { TextButton(onClick = { sessionSubject = null }) { Text("Cancel") } }
        )
    }

    flashcardSubject?.let { subject ->
        var prompt by remember { mutableStateOf("") }
        var answer by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { flashcardSubject = null },
            title = { Text("Add Practice Card • ${subject.name}") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(PdaSpacing.xs)
                ) {
                    OutlinedTextField(value = prompt, onValueChange = { prompt = it }, label = { Text("Term / Question") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = answer, onValueChange = { answer = it }, label = { Text("Definition / Answer") }, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.addPracticeItem(subject.id, prompt, answer)
                        flashcardSubject = null
                    },
                    enabled = prompt.isNotBlank() && answer.isNotBlank()
                ) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = { flashcardSubject = null }) { Text("Cancel") } }
        )
    }

    aiTargetSubject?.let { subject ->
        var topic by remember { mutableStateOf(subject.goalDescription.ifBlank { subject.name }) }
        AlertDialog(
            onDismissRequest = { aiTargetSubject = null },
            title = { Text("AI Study Explanation") },
            text = {
                OutlinedTextField(
                    value = topic,
                    onValueChange = { topic = it },
                    label = { Text("Topic or question in ${subject.name}") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.explainTopicWithAi(subject.name, topic)
                        aiTargetSubject = null
                    },
                    enabled = topic.isNotBlank()
                ) { Text("Explain") }
            },
            dismissButton = { TextButton(onClick = { aiTargetSubject = null }) { Text("Cancel") } }
        )
    }
}
