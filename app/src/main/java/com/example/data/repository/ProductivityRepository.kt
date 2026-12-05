package com.example.data.repository

import com.example.data.local.dao.ProductivityDao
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
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate

class ProductivityRepository(private val dao: ProductivityDao) {
    val tasks: Flow<List<TaskEntity>> = dao.observeTasks()
    val subtasks: Flow<List<SubtaskEntity>> = dao.observeAllSubtasks()
    val goals: Flow<List<GoalEntity>> = dao.observeGoals()
    val goalMilestones: Flow<List<GoalMilestoneEntity>> = dao.observeGoalMilestones()
    val habits: Flow<List<HabitEntity>> = dao.observeHabits()
    val habitLogs: Flow<List<HabitLogEntity>> = dao.observeHabitLogs()
    val plannerEvents: Flow<List<PlannerEventEntity>> = dao.observePlannerEvents()
    val notes: Flow<List<NoteEntity>> = dao.observeNotes()
    val reminders: Flow<List<ReminderEntity>> = dao.observeReminders()

    // Tasks
    suspend fun getTaskById(id: Long): TaskEntity? = dao.getTaskById(id)

    suspend fun saveTask(task: TaskEntity): Long =
        if (task.id > 0L && dao.getTaskById(task.id) != null) {
            dao.updateTask(task)
            task.id
        } else {
            dao.insertTask(task)
        }

    suspend fun toggleTaskComplete(task: TaskEntity) {
        val nowCompleted = !task.isCompleted
        dao.updateTask(
            task.copy(
                isCompleted = nowCompleted,
                updatedAtMillis = System.currentTimeMillis()
            )
        )
        // Spawn next occurrence if recurring task is completed
        if (nowCompleted && task.recurrence != RecurrenceType.NONE.name) {
            val baseDay = task.dueDateEpochDay ?: LocalDate.now().toEpochDay()
            val nextDate = when (runCatching { RecurrenceType.valueOf(task.recurrence) }.getOrNull()) {
                RecurrenceType.DAILY -> LocalDate.ofEpochDay(baseDay).plusDays(1).toEpochDay()
                RecurrenceType.WEEKLY -> LocalDate.ofEpochDay(baseDay).plusWeeks(1).toEpochDay()
                RecurrenceType.MONTHLY -> LocalDate.ofEpochDay(baseDay).plusMonths(1).toEpochDay()
                else -> null
            }
            if (nextDate != null) {
                dao.insertTask(
                    task.copy(
                        id = 0,
                        isCompleted = false,
                        dueDateEpochDay = nextDate,
                        createdAtMillis = System.currentTimeMillis(),
                        updatedAtMillis = System.currentTimeMillis()
                    )
                )
            }
        }
    }

    suspend fun deleteTask(taskId: Long) = dao.deleteTaskById(taskId)

    suspend fun addSubtask(taskId: Long, title: String) {
        if (title.isBlank()) return
        dao.insertSubtask(SubtaskEntity(taskId = taskId, title = title.trim()))
    }

    suspend fun toggleSubtask(subtask: SubtaskEntity) {
        dao.updateSubtask(subtask.copy(isCompleted = !subtask.isCompleted))
    }

    suspend fun deleteSubtask(subtaskId: Long) = dao.deleteSubtaskById(subtaskId)

    // Goals
    suspend fun getGoalById(id: Long): GoalEntity? = dao.getGoalById(id)

    suspend fun saveGoal(goal: GoalEntity): Long =
        if (goal.id > 0L && dao.getGoalById(goal.id) != null) {
            dao.updateGoal(goal)
            goal.id
        } else {
            dao.insertGoal(goal)
        }

    suspend fun updateGoalProgress(goal: GoalEntity, newPercent: Int, note: String = goal.progressNotes) {
        val clamped = newPercent.coerceIn(0, 100)
        dao.updateGoal(
            goal.copy(
                progressPercent = clamped,
                isCompleted = clamped >= 100,
                progressNotes = note
            )
        )
    }

    suspend fun deleteGoal(goalId: Long) = dao.deleteGoalById(goalId)

    suspend fun addGoalMilestone(goalId: Long, title: String) {
        if (title.isBlank()) return
        dao.insertGoalMilestone(GoalMilestoneEntity(goalId = goalId, title = title.trim()))
    }

    suspend fun toggleGoalMilestone(milestone: GoalMilestoneEntity) {
        dao.updateGoalMilestone(milestone.copy(isCompleted = !milestone.isCompleted))
    }

    suspend fun deleteGoalMilestone(id: Long) = dao.deleteGoalMilestoneById(id)

    // Habits
    suspend fun saveHabit(habit: HabitEntity): Long =
        if (habit.id > 0L && dao.getHabitById(habit.id) != null) {
            dao.updateHabit(habit)
            habit.id
        } else {
            dao.insertHabit(habit)
        }

    suspend fun deleteHabit(habit: HabitEntity) = dao.deleteHabit(habit)

    suspend fun toggleHabitCompletion(habitId: Long, epochDay: Long, currentlyCompleted: Boolean) {
        if (currentlyCompleted) {
            dao.deleteHabitLog(habitId, epochDay)
        } else {
            dao.insertHabitLog(HabitLogEntity(habitId = habitId, epochDay = epochDay, completed = true))
        }
    }

    // Planner Events
    suspend fun savePlannerEvent(event: PlannerEventEntity): Long = dao.insertPlannerEvent(event)

    suspend fun deletePlannerEvent(eventId: Long) = dao.deletePlannerEventById(eventId)

    // Notes
    suspend fun getNoteById(id: Long): NoteEntity? = dao.getNoteById(id)

    suspend fun saveNote(note: NoteEntity): Long {
        val updated = note.copy(updatedAtMillis = System.currentTimeMillis())
        return if (note.id > 0L && dao.getNoteById(note.id) != null) {
            dao.updateNote(updated)
            note.id
        } else {
            dao.insertNote(updated)
        }
    }

    suspend fun toggleNotePin(note: NoteEntity) =
        dao.updateNote(note.copy(isPinned = !note.isPinned, updatedAtMillis = System.currentTimeMillis()))

    suspend fun toggleNoteArchive(note: NoteEntity) =
        dao.updateNote(note.copy(isArchived = !note.isArchived, updatedAtMillis = System.currentTimeMillis()))

    suspend fun deleteNote(noteId: Long) = dao.deleteNoteById(noteId)

    // Reminders
    suspend fun saveReminder(reminder: ReminderEntity): Long {
        val normalized = if (reminder.anchorTriggerAtMillis <= 0L) {
            reminder.copy(anchorTriggerAtMillis = reminder.triggerAtMillis)
        } else {
            reminder
        }
        return if (normalized.id > 0L && dao.getReminderById(normalized.id) != null) {
            dao.updateReminder(normalized)
            normalized.id
        } else {
            dao.insertReminder(normalized)
        }
    }

    suspend fun getReminderById(id: Long): ReminderEntity? = dao.getReminderById(id)

    suspend fun updateReminderStatus(id: Long, status: ReminderStatus, snoozedUntilMillis: Long? = null) {
        val current = dao.getReminderById(id) ?: return
        val anchor = current.anchorTriggerAtMillis.takeIf { it > 0L } ?: current.triggerAtMillis
        dao.updateReminder(
            current.copy(
                status = status.name,
                triggerAtMillis = snoozedUntilMillis ?: current.triggerAtMillis,
                snoozedUntilMillis = snoozedUntilMillis,
                anchorTriggerAtMillis = anchor
            )
        )
    }

    suspend fun deleteReminder(id: Long) = dao.deleteReminderById(id)

    companion object {
        fun calculateHabitStreak(completedDays: Set<Long>, todayEpochDay: Long): Int {
            if (completedDays.isEmpty()) return 0
            var cursor = if (completedDays.contains(todayEpochDay)) todayEpochDay else todayEpochDay - 1
            var streak = 0
            while (completedDays.contains(cursor)) {
                streak++
                cursor--
            }
            return streak
        }
    }
}
