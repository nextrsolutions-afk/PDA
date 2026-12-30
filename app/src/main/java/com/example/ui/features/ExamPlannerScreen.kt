package com.example.ui.features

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.School
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.PdaAppContainer
import com.example.core.ai.PlannedItemSuggestion
import com.example.data.local.entity.ExamPlanEntity
import com.example.data.local.entity.LearningSubjectEntity
import com.example.data.local.entity.PlannerEventEntity
import com.example.data.preferences.UserPreferences
import com.example.ui.components.PdaCard
import com.example.ui.components.PdaConfirmDialog
import com.example.ui.components.PdaEmptyState
import com.example.ui.components.PdaPrimaryButton
import com.example.ui.components.PdaSecondaryButton
import com.example.ui.components.PdaSectionHeader
import com.example.ui.components.PdaStatusChip
import com.example.ui.theme.LocalPdaColors
import com.example.ui.theme.PdaSpacing
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.LocalDate

@Serializable
data class ExamStudyBlockDraft(
    val title: String,
    val dayOffset: Int = 0,
    val startHour: Int = 18,
    val durationMinutes: Int = 60,
    val included: Boolean = true
)

private val examJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExamPlannerScreen(
    container: PdaAppContainer,
    onOpenSettings: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val prefs by container.preferencesRepository.preferencesFlow.collectAsStateWithLifecycle(UserPreferences())
    val exams by container.aiAndMemoryRepository.examPlans.collectAsStateWithLifecycle(emptyList())
    val subjects by container.lifeModulesRepository.subjects.collectAsStateWithLifecycle(emptyList())
    val chapters by container.lifeModulesRepository.learningChapters.collectAsStateWithLifecycle(emptyList())

    var showAddDialog by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<ExamPlanEntity?>(null) }
    var previewPlanTarget by remember { mutableStateOf<ExamPlanEntity?>(null) }
    val draftBlocks = remember { mutableStateListOf<ExamStudyBlockDraft>() }
    var draftSummary by remember { mutableStateOf("") }
    var isGeneratingForId by remember { mutableStateOf<Long?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    if (!prefs.examPlannerEnabled) {
        LazyColumn(
            modifier = modifier
                .fillMaxSize()
                .testTag("exam_planner_disabled_screen"),
            contentPadding = PaddingValues(PdaSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(PdaSpacing.sm)
        ) {
            item(key = "exam_off_card") {
                PdaCard {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            Icons.Rounded.School,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        PdaSectionHeader(
                            title = "Exam & Study Planner (Optional)",
                            subtitle = "Currently OFF by default in Settings",
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Turn on Exam & Study Planner to track upcoming exam dates, prepared vs. remaining chapters, and generate AI-assisted study timetables that you approve before saving to your Planner.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PdaPrimaryButton(
                            label = "Enable Exam Planner",
                            onClick = {
                                scope.launch {
                                    container.preferencesRepository.updateExamPlannerEnabled(true)
                                }
                            },
                            modifier = Modifier.testTag("enable_exam_planner_button")
                        )
                        if (onOpenSettings != null) {
                            OutlinedButton(onClick = onOpenSettings) {
                                Text("Open Settings")
                            }
                        }
                    }
                }
            }
        }
        return
    }

    val today = LocalDate.now().toEpochDay()

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .testTag("exam_planner_screen"),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showAddDialog = true },
                modifier = Modifier.testTag("add_exam_plan_fab")
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "Add exam plan")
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
            item(key = "exam_header") {
                PdaCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        PdaSectionHeader(
                            title = "Exam & Study Planner",
                            subtitle = "Track exam deadlines, chapter preparation, and approval-gated AI study blocks",
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    container.preferencesRepository.updateExamPlannerEnabled(false)
                                }
                            }
                        ) {
                            Text("Disable")
                        }
                    }
                    statusMessage?.let { msg ->
                        Spacer(modifier = Modifier.height(8.dp))
                        PdaStatusChip(
                            label = msg,
                            containerColor = LocalPdaColors.current.successContainer,
                            contentColor = LocalPdaColors.current.success
                        )
                    }
                    errorMessage?.let { err ->
                        Spacer(modifier = Modifier.height(8.dp))
                        PdaStatusChip(
                            label = err,
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }

            if (exams.isEmpty()) {
                item(key = "exam_empty") {
                    PdaEmptyState(
                        icon = Icons.Rounded.School,
                        title = "No exams scheduled",
                        description = "Add an exam with chapters and target date, or link a Learning subject to build a study timetable.",
                        actionLabel = "Add Exam",
                        onAction = { showAddDialog = true }
                    )
                }
            } else {
                items(items = exams, key = { it.id }) { exam ->
                    val daysLeft = exam.examEpochDay - today
                    val remainingChapters = (exam.totalChapters - exam.preparedChapters).coerceAtLeast(0)
                    val progressFraction = if (exam.totalChapters > 0) {
                        (exam.preparedChapters.toFloat() / exam.totalChapters.toFloat()).coerceIn(0f, 1f)
                    } else 0f
                    val savedBlocks = remember(exam.aiTimetableJson) {
                        runCatching { examJson.decodeFromString<List<ExamStudyBlockDraft>>(exam.aiTimetableJson) }
                            .getOrDefault(emptyList())
                    }

                    PdaCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(exam.title, style = MaterialTheme.typography.titleMedium)
                                val dateStr = LocalDate.ofEpochDay(exam.examEpochDay).toString()
                                val countdownLabel = when {
                                    daysLeft > 1 -> "$daysLeft days left ($dateStr)"
                                    daysLeft == 1L -> "Tomorrow ($dateStr)"
                                    daysLeft == 0L -> "Exam Today ($dateStr)"
                                    else -> "Completed/Past (${-daysLeft}d ago)"
                                }
                                Text(
                                    text = "$countdownLabel • ${exam.dailyStudyMinutes} min/day target",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (daysLeft in 0..3) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                                )
                            }
                            IconButton(
                                onClick = { deleteTarget = exam },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(
                                    Icons.Rounded.DeleteOutline,
                                    contentDescription = "Delete ${exam.title}",
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                        if (exam.totalChapters > 0) {
                            Spacer(modifier = Modifier.height(6.dp))
                            LinearProgressIndicator(
                                progress = { progressFraction },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Prepared ${exam.preparedChapters}/${exam.totalChapters} chapters ($remainingChapters remaining)",
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                        if (exam.notes.isNotBlank()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = exam.notes,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (savedBlocks.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Approved timetable: ${savedBlocks.size} block(s) scheduled",
                                style = MaterialTheme.typography.labelSmall,
                                color = LocalPdaColors.current.success
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (exam.totalChapters > 0 && exam.preparedChapters < exam.totalChapters) {
                                PdaSecondaryButton(
                                    label = "+1 Chapter Prepared",
                                    icon = Icons.Rounded.CheckCircle,
                                    onClick = {
                                        scope.launch {
                                            container.aiAndMemoryRepository.saveExamPlan(
                                                exam.copy(preparedChapters = exam.preparedChapters + 1)
                                            )
                                        }
                                    }
                                )
                            }
                            Button(
                                enabled = isGeneratingForId == null,
                                onClick = {
                                    isGeneratingForId = exam.id
                                    errorMessage = null
                                    statusMessage = null
                                    scope.launch {
                                        try {
                                            val linkedSubject = subjects.firstOrNull { it.id == exam.subjectId }
                                            val pendingChapters = chapters
                                                .filter { it.subjectId == exam.subjectId && !it.isCompleted }
                                                .joinToString(", ") { it.title }
                                                .ifBlank { "$remainingChapters remaining chapters/topics" }
                                            val daysWindow = daysLeft.coerceIn(1L, 7L)
                                            val prompt = buildString {
                                                append("Create a focused study timetable for exam '${exam.title}'. ")
                                                if (linkedSubject != null) append("Subject: ${linkedSubject.name}. ")
                                                append("Exam in $daysLeft days (schedule across next $daysWindow day(s), dayOffset 0..${daysWindow - 1}). ")
                                                append("Pending chapters/topics: $pendingChapters. ")
                                                append("Daily budget: ${exam.dailyStudyMinutes} minutes. ")
                                                if (exam.notes.isNotBlank()) append("Notes: ${exam.notes}.")
                                            }
                                            val suggestion = container.aiProvider.generateWeeklyPlan(
                                                userPrompt = prompt,
                                                systemContext = "You are PDA Study Planner. Return realistic study blocks inside dayOffset 0..${(daysWindow - 1).coerceAtLeast(0)}."
                                            )
                                            draftBlocks.clear()
                                            suggestion.items.forEach { item: PlannedItemSuggestion ->
                                                draftBlocks.add(
                                                    ExamStudyBlockDraft(
                                                        title = item.title,
                                                        dayOffset = item.dayOffset.coerceIn(0, 6),
                                                        startHour = item.startHour.coerceIn(6, 22),
                                                        durationMinutes = item.durationMinutes.coerceIn(20, 180),
                                                        included = true
                                                    )
                                                )
                                            }
                                            if (draftBlocks.isEmpty()) {
                                                errorMessage = "AI returned an empty timetable. Try editing notes and regenerating."
                                            } else {
                                                draftSummary = suggestion.summary
                                                previewPlanTarget = exam
                                            }
                                        } catch (e: Exception) {
                                            errorMessage = e.localizedMessage ?: "Unable to generate AI study timetable."
                                        } finally {
                                            isGeneratingForId = null
                                        }
                                    }
                                },
                                modifier = Modifier.testTag("generate_exam_plan_${exam.id}")
                            ) {
                                if (isGeneratingForId == exam.id) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.height(16.dp),
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null)
                                    Spacer(modifier = Modifier.padding(horizontal = 4.dp))
                                    Text("Generate Study Plan")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        var title by remember { mutableStateOf("") }
        var daysUntilExam by remember { mutableStateOf("14") }
        var totalChapters by remember { mutableStateOf("10") }
        var preparedChapters by remember { mutableStateOf("0") }
        var dailyMinutes by remember { mutableStateOf("90") }
        var notes by remember { mutableStateOf("") }
        var selectedSubject by remember { mutableStateOf<LearningSubjectEntity?>(null) }
        val daysValue = daysUntilExam.toLongOrNull()
        val totalValue = totalChapters.toIntOrNull()
        val preparedValue = preparedChapters.toIntOrNull()
        val dailyValue = dailyMinutes.toIntOrNull()
        val isExamFormValid = title.isNotBlank() &&
            daysValue in 0L..365L &&
            totalValue != null && totalValue in 0..500 &&
            preparedValue != null && totalValue != null && preparedValue in 0..totalValue &&
            dailyValue != null && dailyValue in 15..720

        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            title = { Text("Add Exam Plan") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (subjects.isNotEmpty()) {
                        Text("Optional: Link Learning Subject", style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            subjects.forEach { subj ->
                                val picked = selectedSubject?.id == subj.id
                                FilterChip(
                                    selected = picked,
                                    onClick = {
                                        if (picked) {
                                            selectedSubject = null
                                        } else {
                                            selectedSubject = subj
                                            if (title.isBlank()) title = "${subj.name} Exam"
                                            val subjChaps = chapters.filter { it.subjectId == subj.id }
                                            if (subjChaps.isNotEmpty()) {
                                                totalChapters = subjChaps.size.toString()
                                                preparedChapters = subjChaps.count { it.isCompleted }.toString()
                                            }
                                        }
                                    },
                                    label = { Text(subj.name) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("Exam Title") },
                        placeholder = { Text("e.g. Algorithms Midterm") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("exam_title_input")
                    )
                    OutlinedTextField(
                        value = daysUntilExam,
                        onValueChange = { daysUntilExam = it.filter { c -> c.isDigit() } },
                        label = { Text("Days Until Exam") },
                        isError = daysUntilExam.isBlank() || daysValue == null || daysValue !in 0L..365L,
                        supportingText = {
                            if (daysUntilExam.isBlank() || daysValue == null || daysValue !in 0L..365L) {
                                Text("Enter a value from 0 to 365.")
                            }
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = totalChapters,
                            onValueChange = { totalChapters = it.filter { c -> c.isDigit() } },
                            label = { Text("Total Chapters") },
                            isError = totalChapters.isBlank() || totalValue == null || totalValue !in 0..500,
                            supportingText = {
                                if (totalChapters.isBlank() || totalValue == null || totalValue !in 0..500) {
                                    Text("Enter 0–500.")
                                }
                            },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = preparedChapters,
                            onValueChange = { preparedChapters = it.filter { c -> c.isDigit() } },
                            label = { Text("Prepared") },
                            isError = preparedChapters.isBlank() || preparedValue == null ||
                                totalValue == null || preparedValue !in 0..totalValue,
                            supportingText = {
                                if (preparedChapters.isBlank() || preparedValue == null ||
                                    totalValue == null || preparedValue !in 0..totalValue) {
                                    Text("Must not exceed total.")
                                }
                            },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    OutlinedTextField(
                        value = dailyMinutes,
                        onValueChange = { dailyMinutes = it.filter { c -> c.isDigit() } },
                        label = { Text("Daily Study Target (minutes)") },
                        isError = dailyMinutes.isBlank() || dailyValue == null || dailyValue !in 15..720,
                        supportingText = {
                            if (dailyMinutes.isBlank() || dailyValue == null || dailyValue !in 15..720) {
                                Text("Enter 15–720 minutes.")
                            }
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = notes,
                        onValueChange = { notes = it },
                        label = { Text("Topics / Weak Areas (optional)") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = isExamFormValid,
                    onClick = {
                        val days = requireNotNull(daysValue)
                        val total = requireNotNull(totalValue)
                        val prep = requireNotNull(preparedValue)
                        val daily = requireNotNull(dailyValue)
                        scope.launch {
                            container.aiAndMemoryRepository.saveExamPlan(
                                ExamPlanEntity(
                                    title = title.trim(),
                                    subjectId = selectedSubject?.id,
                                    examEpochDay = LocalDate.now().plusDays(days).toEpochDay(),
                                    totalChapters = total,
                                    preparedChapters = prep,
                                    dailyStudyMinutes = daily,
                                    notes = notes.trim()
                                )
                            )
                            statusMessage = "Saved exam \"${title.trim()}\"."
                            showAddDialog = false
                        }
                    },
                    modifier = Modifier.testTag("save_exam_plan_button")
                ) { Text("Save Exam") }
            },
            dismissButton = {
                TextButton(onClick = { showAddDialog = false }) { Text("Cancel") }
            }
        )
    }

    previewPlanTarget?.let { exam ->
        AlertDialog(
            onDismissRequest = { previewPlanTarget = null },
            title = { Text("Review & Approve Timetable") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (draftSummary.isNotBlank()) {
                        Text(draftSummary, style = MaterialTheme.typography.bodySmall)
                    }
                    Text(
                        "Only checked blocks will be added to your PDA Planner when you tap Approve:",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    draftBlocks.forEachIndexed { idx, block ->
                        PdaCard {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Checkbox(
                                    checked = block.included,
                                    onCheckedChange = { checked ->
                                        draftBlocks[idx] = block.copy(included = checked)
                                    }
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    OutlinedTextField(
                                        value = block.title,
                                        onValueChange = { draftBlocks[idx] = block.copy(title = it) },
                                        label = { Text("Session Title") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    Text(
                                        text = "${LocalDate.now().plusDays(block.dayOffset.toLong())} at ${block.startHour}:00 • ${block.durationMinutes} min",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = draftBlocks.any { it.included && it.title.isNotBlank() },
                    onClick = {
                        scope.launch {
                            val approved = draftBlocks.filter { it.included && it.title.isNotBlank() }
                            approved.forEach { block ->
                                container.productivityRepository.savePlannerEvent(
                                    PlannerEventEntity(
                                        title = block.title.trim(),
                                        description = "Study block for ${exam.title}",
                                        dateEpochDay = LocalDate.now().plusDays(block.dayOffset.toLong()).toEpochDay(),
                                        startMinuteOfDay = block.startHour.coerceIn(0, 23) * 60,
                                        durationMinutes = block.durationMinutes.coerceIn(15, 240),
                                        category = "Study"
                                    )
                                )
                            }
                            container.aiAndMemoryRepository.saveExamPlan(
                                exam.copy(aiTimetableJson = examJson.encodeToString(approved))
                            )
                            statusMessage = "Approved & added ${approved.size} study block(s) to Planner."
                            previewPlanTarget = null
                        }
                    },
                    modifier = Modifier.testTag("approve_exam_timetable_button")
                ) {
                    Icon(Icons.Rounded.CalendarMonth, contentDescription = null)
                    Spacer(modifier = Modifier.padding(horizontal = 4.dp))
                    Text("Approve & Save to Planner")
                }
            },
            dismissButton = {
                TextButton(onClick = { previewPlanTarget = null }) { Text("Cancel") }
            }
        )
    }

    deleteTarget?.let { target ->
        PdaConfirmDialog(
            title = "Delete Exam Plan",
            message = "Remove \"${target.title}\" from Exam & Study Planner?",
            confirmLabel = "Delete",
            onConfirm = {
                scope.launch { container.aiAndMemoryRepository.deleteExamPlan(target.id) }
                deleteTarget = null
            },
            onDismiss = { deleteTarget = null }
        )
    }
}
