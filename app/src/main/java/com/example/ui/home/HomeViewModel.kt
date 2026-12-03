package com.example.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.intelligence.DailyBriefingPacket
import com.example.core.intelligence.PredictiveAndDailyEngine
import com.example.core.intelligence.PredictiveInsight
import com.example.core.security.BiometricAppLockManager
import com.example.core.security.LockSessionState
import com.example.data.local.entity.ActionAuditEntity
import com.example.data.local.entity.AiProviderConfigEntity
import com.example.data.local.entity.AutomationRuleEntity
import com.example.data.local.entity.AutomationRunLogEntity
import com.example.data.local.entity.ConversationEntity
import com.example.data.local.entity.GoalEntity
import com.example.data.local.entity.HabitEntity
import com.example.data.local.entity.NoteEntity
import com.example.data.local.entity.PlannerEventEntity
import com.example.data.local.entity.ProjectEntity
import com.example.data.local.entity.ProjectStatus
import com.example.data.local.entity.ReminderEntity
import com.example.data.local.entity.ReminderStatus
import com.example.data.local.entity.TaskEntity
import com.example.data.local.entity.WorkflowEntity
import com.example.data.preferences.DashboardWidgetConfig
import com.example.data.preferences.DashboardWidgetId
import com.example.data.preferences.UserPreferences
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.preferences.WidgetSize
import com.example.data.repository.AiAndMemoryRepository
import com.example.data.repository.FinanceSummary
import com.example.data.repository.LifeModulesRepository
import com.example.data.repository.PdaOsRepository
import com.example.data.repository.ProductivityRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate

data class HomeDashboardUiState(
    val preferences: UserPreferences = UserPreferences(),
    val todayTasks: List<TaskEntity> = emptyList(),
    val openTasksCount: Int = 0,
    val upcomingReminders: List<ReminderEntity> = emptyList(),
    val todayEvents: List<PlannerEventEntity> = emptyList(),
    val activeGoals: List<GoalEntity> = emptyList(),
    val habits: List<HabitEntity> = emptyList(),
    val completedHabitsToday: Int = 0,
    val completedHabitIdsToday: Set<Long> = emptySet(),
    val activeProjects: List<ProjectEntity> = emptyList(),
    val recentNotes: List<NoteEntity> = emptyList(),
    val financeSummary: FinanceSummary = FinanceSummary(0.0, 0.0, 0.0, 0.0, 0.0, emptyMap()),
    val subjectCount: Int = 0,
    val studyMinutesThisWeek: Int = 0,
    val recentConversation: ConversationEntity? = null,
    val automationRules: List<AutomationRuleEntity> = emptyList(),
    val recentAutomationLogs: List<AutomationRunLogEntity> = emptyList(),
    val activeProviderLabel: String = "Gemini (Firebase AI Logic)",
    val predictiveInsights: List<PredictiveInsight> = emptyList(),
    val dailyBriefing: DailyBriefingPacket? = null
)

class HomeViewModel(
    private val preferencesRepo: UserPreferencesRepository,
    private val productivityRepo: ProductivityRepository,
    private val lifeModulesRepo: LifeModulesRepository,
    private val aiMemoryRepo: AiAndMemoryRepository,
    private val osRepo: PdaOsRepository? = null,
    private val lockManager: BiometricAppLockManager? = null
) : ViewModel() {

    private val coreProdFlow = combine(
        productivityRepo.tasks,
        productivityRepo.reminders,
        productivityRepo.plannerEvents,
        productivityRepo.goals,
        productivityRepo.habits
    ) { tasks, reminders, events, goals, habits ->
        CoreProdBundle(tasks, reminders, events, goals, habits)
    }

    private val extraDataFlow = combine(
        productivityRepo.habitLogs,
        lifeModulesRepo.projects,
        lifeModulesRepo.transactions,
        lifeModulesRepo.subjects,
        lifeModulesRepo.learningSessions
    ) { habitLogs, projects, transactions, subjects, sessions ->
        ExtraDataBundle(habitLogs, projects, transactions, subjects, sessions)
    }

    private val intelligenceFlow = combine(
        aiMemoryRepo.conversations,
        aiMemoryRepo.automationRules,
        aiMemoryRepo.aiProviders,
        aiMemoryRepo.automationRunLogs,
        productivityRepo.notes
    ) { convs, rules, providers, runLogs, notes ->
        IntelligenceBundle(convs, rules, providers, runLogs, notes)
    }

    private val osIntelligenceFlow = combine(
        osRepo?.workflows ?: flowOf(emptyList()),
        aiMemoryRepo.auditLogs,
        lifeModulesRepo.budgets,
        lockManager?.sessionState ?: flowOf(LockSessionState())
    ) { workflows: List<WorkflowEntity>,
        audits: List<ActionAuditEntity>,
        budgets: List<com.example.data.local.entity.FinanceBudgetEntity>,
        lockState: LockSessionState ->
        OsIntelligenceBundle(workflows, audits, budgets, lockState)
    }

    val uiState: StateFlow<HomeDashboardUiState> = combine(
        preferencesRepo.preferencesFlow,
        coreProdFlow,
        extraDataFlow,
        intelligenceFlow,
        osIntelligenceFlow
    ) { prefs: UserPreferences,
        prod: CoreProdBundle,
        extra: ExtraDataBundle,
        intel: IntelligenceBundle,
        osIntel: OsIntelligenceBundle ->
        val todayEpoch = LocalDate.now().toEpochDay()
        val weekStart = todayEpoch - 6
        val todayTasks = prod.tasks.filter {
            !it.isCompleted && (it.dueDateEpochDay == null || it.dueDateEpochDay <= todayEpoch)
        }.take(5)
        val upcomingReminders = prod.reminders.filter {
            it.status == ReminderStatus.SCHEDULED.name || it.status == ReminderStatus.SNOOZED.name
        }.take(4)
        val todayEvents = prod.events.filter { it.dateEpochDay == todayEpoch }
        val activeGoals = prod.goals.filter { !it.isCompleted }
        val completedTodaySet = extra.habitLogs.filter { it.epochDay == todayEpoch }.map { it.habitId }.toSet()
        val activeProjects = extra.projects.filter { it.status == ProjectStatus.ACTIVE.name }
        val financeSummary = LifeModulesRepository.computeFinanceSummary(extra.transactions)
        val studyMinsWeek = extra.sessions.filter { it.dateEpochDay >= weekStart }.sumOf { it.durationMinutes }

        val activeProviderLabel = if (!prefs.isExternalAiPermitted()) {
            "Local Private Mode (AI Off)"
        } else {
            val enabled = intel.providers.filter { it.enabled }
            val chosen = enabled.firstOrNull { it.id == prefs.modelRouting.chatProviderId }
                ?: enabled.firstOrNull { it.isDefault }
                ?: enabled.firstOrNull()
            chosen?.let { "${it.name} (${it.modelName})" } ?: "Gemini (Firebase AI Logic)"
        }

        val insights = PredictiveAndDailyEngine.analyzeLocalWorkspace(
            tasks = prod.tasks,
            events = prod.events,
            goals = prod.goals,
            projects = extra.projects,
            automations = intel.automationRules,
            workflows = osIntel.workflows,
            pendingAudits = osIntel.audits,
            transactions = extra.transactions,
            budgets = osIntel.budgets,
            todayEpochDay = todayEpoch
        )
        val briefing = PredictiveAndDailyEngine.buildDailyBriefing(
            prefs = prefs,
            lockSession = osIntel.lockState,
            tasks = prod.tasks,
            events = prod.events,
            reminders = prod.reminders,
            insights = insights,
            todayEpochDay = todayEpoch
        )

        HomeDashboardUiState(
            preferences = prefs,
            todayTasks = todayTasks,
            openTasksCount = prod.tasks.count { !it.isCompleted },
            upcomingReminders = upcomingReminders,
            todayEvents = todayEvents,
            activeGoals = activeGoals,
            habits = prod.habits,
            completedHabitsToday = completedTodaySet.size,
            completedHabitIdsToday = completedTodaySet,
            activeProjects = activeProjects,
            recentNotes = intel.notes.filter { !it.isArchived }.take(4),
            financeSummary = financeSummary,
            subjectCount = extra.subjects.size,
            studyMinutesThisWeek = studyMinsWeek,
            recentConversation = intel.conversations.firstOrNull(),
            automationRules = intel.automationRules,
            recentAutomationLogs = intel.runLogs.take(5),
            activeProviderLabel = activeProviderLabel,
            predictiveInsights = insights,
            dailyBriefing = briefing
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = HomeDashboardUiState()
    )

    fun toggleWidgetVisibility(widgetId: String) {
        viewModelScope.launch {
            val current = uiState.value.preferences.dashboardWidgets.toMutableList()
            val idx = current.indexOfFirst { it.id == widgetId }
            if (idx >= 0) {
                current[idx] = current[idx].copy(visible = !current[idx].visible)
            } else {
                current.add(DashboardWidgetConfig(id = widgetId, visible = true))
            }
            preferencesRepo.saveDashboardWidgets(current)
        }
    }

    fun moveWidget(widgetId: String, delta: Int) {
        viewModelScope.launch {
            val current = uiState.value.preferences.dashboardWidgets.toMutableList()
            val idx = current.indexOfFirst { it.id == widgetId }
            val targetIdx = idx + delta
            if (idx >= 0 && targetIdx in current.indices) {
                val item = current.removeAt(idx)
                current.add(targetIdx, item)
                preferencesRepo.saveDashboardWidgets(current)
            }
        }
    }

    fun reorderWidget(fromIndex: Int, toIndex: Int) {
        viewModelScope.launch {
            val current = uiState.value.preferences.dashboardWidgets.toMutableList()
            if (fromIndex in current.indices && toIndex in current.indices && fromIndex != toIndex) {
                val item = current.removeAt(fromIndex)
                current.add(toIndex, item)
                preferencesRepo.saveDashboardWidgets(current)
            }
        }
    }

    fun toggleWidgetSize(widgetId: String) {
        viewModelScope.launch {
            val current = uiState.value.preferences.dashboardWidgets.toMutableList()
            val idx = current.indexOfFirst { it.id == widgetId }
            if (idx >= 0) {
                val nextSize = if (current[idx].size == WidgetSize.EXPANDED.name) {
                    WidgetSize.COMPACT.name
                } else {
                    WidgetSize.EXPANDED.name
                }
                current[idx] = current[idx].copy(size = nextSize)
                preferencesRepo.saveDashboardWidgets(current)
            }
        }
    }

    fun toggleWidgetSubtitle(widgetId: String) {
        viewModelScope.launch {
            val current = uiState.value.preferences.dashboardWidgets.toMutableList()
            val idx = current.indexOfFirst { it.id == widgetId }
            if (idx >= 0) {
                current[idx] = current[idx].copy(showSubtitle = !current[idx].showSubtitle)
                preferencesRepo.saveDashboardWidgets(current)
            }
        }
    }

    fun addMissingWidget(id: DashboardWidgetId) {
        viewModelScope.launch {
            val current = uiState.value.preferences.dashboardWidgets.toMutableList()
            val idx = current.indexOfFirst { it.id == id.name }
            if (idx >= 0) {
                current[idx] = current[idx].copy(visible = true)
            } else {
                current.add(DashboardWidgetConfig(id = id.name, visible = true))
            }
            preferencesRepo.saveDashboardWidgets(current)
        }
    }

    fun setWidgetVisibility(widgetId: String, visible: Boolean) {
        viewModelScope.launch {
            val current = uiState.value.preferences.dashboardWidgets.toMutableList()
            val idx = current.indexOfFirst { it.id == widgetId }
            if (idx >= 0) {
                current[idx] = current[idx].copy(visible = visible)
                preferencesRepo.saveDashboardWidgets(current)
            }
        }
    }

    fun removeWidget(widgetId: String) {
        viewModelScope.launch {
            val current = uiState.value.preferences.dashboardWidgets.filterNot { it.id == widgetId }
            preferencesRepo.saveDashboardWidgets(current)
        }
    }

    fun restoreDefaultDashboard() {
        viewModelScope.launch {
            preferencesRepo.restoreDefaultDashboard()
        }
    }

    fun toggleTaskComplete(task: TaskEntity) {
        viewModelScope.launch {
            productivityRepo.toggleTaskComplete(task)
        }
    }

    fun toggleHabitToday(habitId: Long, currentlyCompleted: Boolean) {
        viewModelScope.launch {
            productivityRepo.toggleHabitCompletion(
                habitId = habitId,
                epochDay = LocalDate.now().toEpochDay(),
                currentlyCompleted = currentlyCompleted
            )
        }
    }

    private data class CoreProdBundle(
        val tasks: List<TaskEntity>,
        val reminders: List<ReminderEntity>,
        val events: List<PlannerEventEntity>,
        val goals: List<GoalEntity>,
        val habits: List<HabitEntity>
    )

    private data class ExtraDataBundle(
        val habitLogs: List<com.example.data.local.entity.HabitLogEntity>,
        val projects: List<ProjectEntity>,
        val transactions: List<com.example.data.local.entity.FinanceTransactionEntity>,
        val subjects: List<com.example.data.local.entity.LearningSubjectEntity>,
        val sessions: List<com.example.data.local.entity.LearningSessionEntity>
    )

    private data class IntelligenceBundle(
        val conversations: List<ConversationEntity>,
        val automationRules: List<AutomationRuleEntity>,
        val providers: List<AiProviderConfigEntity>,
        val runLogs: List<AutomationRunLogEntity>,
        val notes: List<NoteEntity>
    )

    private data class OsIntelligenceBundle(
        val workflows: List<WorkflowEntity>,
        val audits: List<ActionAuditEntity>,
        val budgets: List<com.example.data.local.entity.FinanceBudgetEntity>,
        val lockState: LockSessionState
    )

    class Factory(
        private val preferencesRepo: UserPreferencesRepository,
        private val productivityRepo: ProductivityRepository,
        private val lifeModulesRepo: LifeModulesRepository,
        private val aiMemoryRepo: AiAndMemoryRepository,
        private val osRepo: PdaOsRepository? = null,
        private val lockManager: BiometricAppLockManager? = null
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            HomeViewModel(preferencesRepo, productivityRepo, lifeModulesRepo, aiMemoryRepo, osRepo, lockManager) as T
    }
}
