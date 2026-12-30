package com.example.ui.productivity

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.ai.AiProvider
import com.example.core.ai.PlannedItemSuggestion
import com.example.core.ai.StructuredPlanSuggestion
import com.example.core.device.DeviceCalendarEvent
import com.example.core.device.DeviceIntegrationManager
import com.example.core.notifications.ReminderScheduler
import com.example.data.local.entity.GoalEntity
import com.example.data.local.entity.GoalMilestoneEntity
import com.example.data.local.entity.HabitEntity
import com.example.data.local.entity.HabitLogEntity
import com.example.data.local.entity.NoteEntity
import com.example.data.local.entity.PlannerEventEntity
import com.example.data.local.entity.RecurrenceType
import com.example.data.local.entity.ReminderEntity
import com.example.data.local.entity.ReminderStatus
import com.example.data.local.entity.SubtaskEntity
import com.example.data.local.entity.TaskEntity
import com.example.data.local.entity.TaskPriority
import com.example.data.repository.ProductivityRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit

enum class TaskFilter(val label: String) {
    ALL("All"),
    TODAY("Today"),
    HIGH_PRIORITY("High Priority"),
    COMPLETED("Completed")
}

data class ProductivityUiState(
    val tasks: List<TaskEntity> = emptyList(),
    val subtasks: List<SubtaskEntity> = emptyList(),
    val goals: List<GoalEntity> = emptyList(),
    val goalMilestones: List<GoalMilestoneEntity> = emptyList(),
    val habits: List<HabitEntity> = emptyList(),
    val habitLogs: List<HabitLogEntity> = emptyList(),
    val plannerEvents: List<PlannerEventEntity> = emptyList(),
    val notes: List<NoteEntity> = emptyList(),
    val reminders: List<ReminderEntity> = emptyList(),
    val deviceCalendarEvents: List<DeviceCalendarEvent> = emptyList(),
    val calendarError: String? = null,
    val aiPlanLoading: Boolean = false,
    val aiPlanSuggestion: StructuredPlanSuggestion? = null,
    val aiPlanError: String? = null
)

class ProductivityViewModel(
    private val repo: ProductivityRepository,
    private val reminderScheduler: ReminderScheduler,
    private val deviceManager: DeviceIntegrationManager,
    private val aiProvider: AiProvider
) : ViewModel() {

    private val _deviceEvents = MutableStateFlow<List<DeviceCalendarEvent>>(emptyList())
    private val _calendarError = MutableStateFlow<String?>(null)
    private val _aiPlanLoading = MutableStateFlow(false)
    private val _aiPlanSuggestion = MutableStateFlow<StructuredPlanSuggestion?>(null)
    private val _aiPlanError = MutableStateFlow<String?>(null)

    private val coreProdA = combine(
        repo.tasks,
        repo.subtasks,
        repo.goals,
        repo.goalMilestones,
        repo.habits
    ) { tasks, subs, goals, milestones, habits ->
        ProdBundleA(tasks, subs, goals, milestones, habits)
    }

    private val coreProdB = combine(
        repo.habitLogs,
        repo.plannerEvents,
        repo.notes,
        repo.reminders
    ) { logs, events, notes, reminders ->
        ProdBundleB(logs, events, notes, reminders)
    }

    private val extrasFlow = combine(
        _deviceEvents,
        _calendarError,
        _aiPlanLoading,
        _aiPlanSuggestion,
        _aiPlanError
    ) { devEvents, calErr, loading, suggestion, planErr ->
        ExtraBundle(devEvents, calErr, loading, suggestion, planErr)
    }

    val uiState: StateFlow<ProductivityUiState> = combine(
        coreProdA,
        coreProdB,
        extrasFlow
    ) { a, b, ex ->
        ProductivityUiState(
            tasks = a.tasks,
            subtasks = a.subtasks,
            goals = a.goals,
            goalMilestones = a.milestones,
            habits = a.habits,
            habitLogs = b.logs,
            plannerEvents = b.events,
            notes = b.notes,
            reminders = b.reminders,
            deviceCalendarEvents = ex.devEvents,
            calendarError = ex.calErr,
            aiPlanLoading = ex.loading,
            aiPlanSuggestion = ex.suggestion,
            aiPlanError = ex.planErr
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = ProductivityUiState()
    )

    // Tasks
    fun saveTask(
        id: Long = 0,
        title: String,
        description: String,
        priority: TaskPriority,
        category: String,
        dueDateEpochDay: Long?,
        recurrence: RecurrenceType,
        projectId: Long? = null
    ) {
        if (title.isBlank()) return
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val existing = if (id > 0L) repo.getTaskById(id) else null
            repo.saveTask(
                TaskEntity(
                    id = id,
                    title = title.trim(),
                    description = description.trim(),
                    priority = priority.name,
                    category = category.ifBlank { "Personal" },
                    dueDateEpochDay = dueDateEpochDay,
                    dueMinuteOfDay = existing?.dueMinuteOfDay,
                    recurrence = recurrence.name,
                    isCompleted = existing?.isCompleted ?: false,
                    projectId = projectId ?: existing?.projectId,
                    createdAtMillis = existing?.createdAtMillis ?: now,
                    updatedAtMillis = now
                )
            )
        }
    }

    fun toggleTaskComplete(task: TaskEntity) {
        viewModelScope.launch { repo.toggleTaskComplete(task) }
    }

    fun deleteTask(taskId: Long) {
        viewModelScope.launch { repo.deleteTask(taskId) }
    }

    fun addSubtask(taskId: Long, title: String) {
        viewModelScope.launch { repo.addSubtask(taskId, title) }
    }

    fun toggleSubtask(subtask: SubtaskEntity) {
        viewModelScope.launch { repo.toggleSubtask(subtask) }
    }

    fun deleteSubtask(id: Long) {
        viewModelScope.launch { repo.deleteSubtask(id) }
    }

    // Goals
    fun saveGoal(
        id: Long = 0,
        title: String,
        description: String,
        category: String,
        targetDateEpochDay: Long?,
        progressPercent: Int = 0
    ) {
        if (title.isBlank()) return
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val existing = if (id > 0L) repo.getGoalById(id) else null
            val clamped = progressPercent.coerceIn(0, 100)
            repo.saveGoal(
                GoalEntity(
                    id = id,
                    title = title.trim(),
                    description = description.trim(),
                    category = category.ifBlank { "Personal" },
                    targetDateEpochDay = targetDateEpochDay,
                    progressPercent = clamped,
                    isCompleted = clamped >= 100,
                    progressNotes = existing?.progressNotes.orEmpty(),
                    createdAtMillis = existing?.createdAtMillis ?: now
                )
            )
        }
    }

    fun updateGoalProgress(goal: GoalEntity, percent: Int, note: String) {
        viewModelScope.launch { repo.updateGoalProgress(goal, percent, note) }
    }

    fun deleteGoal(id: Long) {
        viewModelScope.launch { repo.deleteGoal(id) }
    }

    fun addGoalMilestone(goalId: Long, title: String) {
        viewModelScope.launch { repo.addGoalMilestone(goalId, title) }
    }

    fun toggleGoalMilestone(milestone: GoalMilestoneEntity) {
        viewModelScope.launch { repo.toggleGoalMilestone(milestone) }
    }

    fun deleteGoalMilestone(id: Long) {
        viewModelScope.launch { repo.deleteGoalMilestone(id) }
    }

    // Habits
    fun createHabit(title: String, category: String, targetPerWeek: Int) {
        if (title.isBlank()) return
        viewModelScope.launch {
            repo.saveHabit(
                HabitEntity(
                    title = title.trim(),
                    category = category.ifBlank { "Health" },
                    targetPerWeek = targetPerWeek.coerceIn(1, 7)
                )
            )
        }
    }

    fun deleteHabit(habit: HabitEntity) {
        viewModelScope.launch { repo.deleteHabit(habit) }
    }

    fun toggleHabitForDay(habitId: Long, epochDay: Long, currentlyDone: Boolean) {
        viewModelScope.launch { repo.toggleHabitCompletion(habitId, epochDay, currentlyDone) }
    }

    // Planner & Calendar
    fun savePlannerEvent(
        title: String,
        description: String,
        dateEpochDay: Long,
        startMinuteOfDay: Int,
        durationMinutes: Int,
        category: String,
        syncToDeviceCalendar: Boolean = false
    ) {
        if (title.isBlank()) return
        viewModelScope.launch {
            var deviceEventId: Long? = null
            if (syncToDeviceCalendar) {
                val startMillis = LocalDate.ofEpochDay(dateEpochDay)
                    .atStartOfDay(ZoneId.systemDefault())
                    .toInstant()
                    .toEpochMilli() + TimeUnit.MINUTES.toMillis(startMinuteOfDay.toLong())
                val endMillis = startMillis + TimeUnit.MINUTES.toMillis(durationMinutes.toLong())
                val calRes = deviceManager.insertDeviceCalendarEvent(title, description, startMillis, endMillis)
                deviceEventId = calRes.getOrNull()
                if (calRes.isFailure) {
                    _calendarError.value = calRes.exceptionOrNull()?.message
                }
            }
            repo.savePlannerEvent(
                PlannerEventEntity(
                    title = title.trim(),
                    description = description.trim(),
                    dateEpochDay = dateEpochDay,
                    startMinuteOfDay = startMinuteOfDay,
                    durationMinutes = durationMinutes.coerceIn(15, 720),
                    category = category.ifBlank { "Schedule" },
                    deviceCalendarEventId = deviceEventId
                )
            )
        }
    }

    fun deletePlannerEvent(id: Long) {
        viewModelScope.launch { repo.deletePlannerEvent(id) }
    }

    fun scheduleTaskOnPlanner(task: TaskEntity, dateEpochDay: Long, startHour: Int) {
        savePlannerEvent(
            title = task.title,
            description = task.description,
            dateEpochDay = dateEpochDay,
            startMinuteOfDay = startHour.coerceIn(0, 23) * 60,
            durationMinutes = 60,
            category = task.category
        )
    }

    fun refreshDeviceCalendarEvents() {
        val result = deviceManager.readUpcomingCalendarEvents()
        result.onSuccess {
            _deviceEvents.value = it
            _calendarError.value = null
        }.onFailure {
            _calendarError.value = it.message ?: "Unable to read calendar."
        }
    }

    fun generateAiPlanningSuggestions(focusPrompt: String) {
        if (_aiPlanLoading.value) return
        viewModelScope.launch {
            _aiPlanLoading.value = true
            _aiPlanError.value = null
            try {
                val openTasks = uiState.value.tasks.filter { !it.isCompleted }.take(10)
                    .joinToString { "${it.title} (${it.priority})" }
                val context = "Today is ${LocalDate.now()}. Open tasks: $openTasks."
                val prompt = focusPrompt.ifBlank {
                    "Create a balanced weekly planner schedule for my top priorities and focus blocks."
                }
                val suggestion = aiProvider.generateWeeklyPlan(prompt, context)
                _aiPlanSuggestion.value = suggestion
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _aiPlanError.value = e.localizedMessage ?: "Failed to generate planning suggestions."
            } finally {
                _aiPlanLoading.value = false
            }
        }
    }

    fun applySuggestedPlanItem(item: PlannedItemSuggestion) {
        val targetDate = LocalDate.now().plusDays(item.dayOffset.toLong()).toEpochDay()
        savePlannerEvent(
            title = item.title,
            description = "Planned with PDA Assistant",
            dateEpochDay = targetDate,
            startMinuteOfDay = item.startHour * 60,
            durationMinutes = item.durationMinutes,
            category = item.category
        )
    }

    fun dismissAiPlan() {
        _aiPlanSuggestion.value = null
        _aiPlanError.value = null
    }

    // Notes
    fun saveNote(
        id: Long = 0,
        title: String,
        content: String,
        category: String,
        isPinned: Boolean = false,
        attachmentUri: String? = null,
        attachmentLabel: String = ""
    ) {
        if (title.isBlank() && content.isBlank()) return
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val existing = if (id > 0L) repo.getNoteById(id) else null
            repo.saveNote(
                NoteEntity(
                    id = id,
                    title = title.trim().ifBlank { "Untitled Note" },
                    content = content.trim(),
                    category = category.ifBlank { "General" },
                    isPinned = isPinned,
                    isArchived = existing?.isArchived ?: false,
                    attachmentUri = attachmentUri.orEmpty(),
                    attachmentLabel = attachmentLabel,
                    createdAtMillis = existing?.createdAtMillis ?: now,
                    updatedAtMillis = now
                )
            )
        }
    }

    fun takeAttachmentPermission(uri: android.net.Uri) {
        deviceManager.takePersistableUriPermission(uri)
    }

    fun openAttachment(uriString: String) {
        deviceManager.openExternalUrl(uriString)
    }

    fun toggleNotePin(note: NoteEntity) {
        viewModelScope.launch { repo.toggleNotePin(note) }
    }

    fun toggleNoteArchive(note: NoteEntity) {
        viewModelScope.launch { repo.toggleNoteArchive(note) }
    }

    fun deleteNote(id: Long) {
        viewModelScope.launch { repo.deleteNote(id) }
    }

    // Reminders
    fun saveReminder(
        title: String,
        notes: String,
        triggerAtMillis: Long,
        recurrence: RecurrenceType
    ) {
        if (title.isBlank()) return
        viewModelScope.launch {
            val entity = ReminderEntity(
                title = title.trim(),
                notes = notes.trim(),
                triggerAtMillis = triggerAtMillis,
                recurrence = recurrence.name,
                status = ReminderStatus.SCHEDULED.name
            )
            val id = repo.saveReminder(entity)
            reminderScheduler.scheduleReminder(entity.copy(id = id))
        }
    }

    fun snoozeReminder15Min(reminder: ReminderEntity) {
        viewModelScope.launch {
            val next = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(15)
            repo.updateReminderStatus(reminder.id, ReminderStatus.SNOOZED, next)
            reminderScheduler.scheduleReminder(
                reminder.copy(triggerAtMillis = next, status = ReminderStatus.SNOOZED.name)
            )
        }
    }

    fun dismissReminder(id: Long) {
        viewModelScope.launch {
            repo.updateReminderStatus(id, ReminderStatus.DISMISSED)
            reminderScheduler.cancelReminder(id)
        }
    }

    fun deleteReminder(id: Long) {
        viewModelScope.launch {
            reminderScheduler.cancelReminder(id)
            repo.deleteReminder(id)
        }
    }

    private data class ProdBundleA(
        val tasks: List<TaskEntity>,
        val subtasks: List<SubtaskEntity>,
        val goals: List<GoalEntity>,
        val milestones: List<GoalMilestoneEntity>,
        val habits: List<HabitEntity>
    )

    private data class ProdBundleB(
        val logs: List<HabitLogEntity>,
        val events: List<PlannerEventEntity>,
        val notes: List<NoteEntity>,
        val reminders: List<ReminderEntity>
    )

    private data class ExtraBundle(
        val devEvents: List<DeviceCalendarEvent>,
        val calErr: String?,
        val loading: Boolean,
        val suggestion: StructuredPlanSuggestion?,
        val planErr: String?
    )

    class Factory(
        private val repo: ProductivityRepository,
        private val reminderScheduler: ReminderScheduler,
        private val deviceManager: DeviceIntegrationManager,
        private val aiProvider: AiProvider
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            ProductivityViewModel(repo, reminderScheduler, deviceManager, aiProvider) as T
    }
}
