package com.example.ui.modules

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.ai.AiProvider
import com.example.core.ai.AiTaskKind
import com.example.core.device.DeviceIntegrationManager
import com.example.core.finance.FinanceInputRules
import com.example.data.local.entity.FinanceBudgetEntity
import com.example.data.local.entity.FinanceTransactionEntity
import com.example.data.local.entity.LearningChapterEntity
import com.example.data.local.entity.LearningPracticeItemEntity
import com.example.data.local.entity.LearningSessionEntity
import com.example.data.local.entity.LearningSubjectEntity
import com.example.data.local.entity.ProjectEntity
import com.example.data.local.entity.ProjectMilestoneEntity
import com.example.data.local.entity.ProjectStatus
import com.example.data.local.entity.SavingsGoalEntity
import com.example.data.local.entity.TaskEntity
import com.example.data.local.entity.TransactionType
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.FinanceSummary
import com.example.data.repository.LifeModulesRepository
import com.example.data.repository.ProductivityRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate

data class LifeModulesUiState(
    val transactions: List<FinanceTransactionEntity> = emptyList(),
    val financeSummary: FinanceSummary = FinanceSummary(0.0, 0.0, 0.0, 0.0, 0.0, emptyMap()),
    val budgets: List<FinanceBudgetEntity> = emptyList(),
    val monthlyBudgetPkr: Double = 50000.0,
    val savingsGoals: List<SavingsGoalEntity> = emptyList(),
    val subjects: List<LearningSubjectEntity> = emptyList(),
    val learningSessions: List<LearningSessionEntity> = emptyList(),
    val learningChapters: List<LearningChapterEntity> = emptyList(),
    val practiceItems: List<LearningPracticeItemEntity> = emptyList(),
    val projects: List<ProjectEntity> = emptyList(),
    val projectMilestones: List<ProjectMilestoneEntity> = emptyList(),
    val projectTasks: List<TaskEntity> = emptyList(),
    val aiExplanationLoading: Boolean = false,
    val aiExplanationTitle: String = "",
    val aiExplanationText: String = "",
    val aiExplanationError: String? = null
)

class LifeModulesViewModel(
    private val lifeRepo: LifeModulesRepository,
    private val productivityRepo: ProductivityRepository,
    private val preferencesRepo: UserPreferencesRepository,
    private val aiProvider: AiProvider? = null
) : ViewModel() {

    private val _aiLoading = MutableStateFlow(false)
    private val _aiTitle = MutableStateFlow("")
    private val _aiText = MutableStateFlow("")
    private val _aiError = MutableStateFlow<String?>(null)

    private val financeBundle = combine(
        lifeRepo.transactions,
        lifeRepo.budgets,
        lifeRepo.savingsGoals,
        preferencesRepo.preferencesFlow
    ) { tx, budgets, savings, prefs ->
        FinanceBundle(tx, budgets, savings, prefs.monthlyBudgetPkr.toDouble())
    }

    private val learningExtrasBundle = combine(
        lifeRepo.learningChapters,
        lifeRepo.learningPracticeItems,
        _aiLoading,
        _aiTitle,
        _aiText,
        _aiError
    ) { array ->
        @Suppress("UNCHECKED_CAST")
        LearningExtrasBundle(
            chapters = array[0] as List<LearningChapterEntity>,
            practiceItems = array[1] as List<LearningPracticeItemEntity>,
            aiLoading = array[2] as Boolean,
            aiTitle = array[3] as String,
            aiText = array[4] as String,
            aiError = array[5] as String?
        )
    }

    private val workBundle = combine(
        lifeRepo.subjects,
        lifeRepo.learningSessions,
        lifeRepo.projects,
        lifeRepo.projectMilestones,
        productivityRepo.tasks
    ) { subjects, sessions, projects, milestones, tasks ->
        WorkBundle(subjects, sessions, projects, milestones, tasks)
    }

    val uiState: StateFlow<LifeModulesUiState> = combine(
        financeBundle,
        workBundle,
        learningExtrasBundle
    ) { f, w, l ->
        LifeModulesUiState(
            transactions = f.tx,
            financeSummary = LifeModulesRepository.computeFinanceSummary(f.tx),
            budgets = f.budgets,
            monthlyBudgetPkr = f.monthlyBudgetPkr,
            savingsGoals = f.savings,
            subjects = w.subjects,
            learningSessions = w.sessions,
            learningChapters = l.chapters,
            practiceItems = l.practiceItems,
            projects = w.projects,
            projectMilestones = w.milestones,
            projectTasks = w.tasks,
            aiExplanationLoading = l.aiLoading,
            aiExplanationTitle = l.aiTitle,
            aiExplanationText = l.aiText,
            aiExplanationError = l.aiError
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = LifeModulesUiState()
    )

    // Finance
    fun addTransaction(
        type: TransactionType,
        title: String,
        amountPkr: Double,
        category: String,
        note: String,
        epochDay: Long = LocalDate.now().toEpochDay()
    ) {
        if (!FinanceInputRules.isValidTransaction(title, amountPkr)) return
        viewModelScope.launch {
            lifeRepo.addTransaction(
                FinanceTransactionEntity(
                    type = type.name,
                    title = title.trim(),
                    amountPkr = amountPkr,
                    category = category.ifBlank { "Other" },
                    note = note.trim(),
                    dateEpochDay = epochDay
                )
            )
        }
    }

    fun deleteTransaction(id: Long) {
        viewModelScope.launch { lifeRepo.deleteTransaction(id) }
    }

    fun setOverallMonthlyBudget(limitPkr: Double) {
        if (!FinanceInputRules.isValidMonthlyBudget(limitPkr)) return
        viewModelScope.launch { preferencesRepo.updateMonthlyBudget(limitPkr.toFloat()) }
    }

    fun upsertCategoryBudget(category: String, limitPkr: Double) {
        if (!FinanceInputRules.isValidCategoryBudget(category, limitPkr)) return
        viewModelScope.launch { lifeRepo.upsertBudget(category.trim(), limitPkr) }
    }

    fun createSavingsGoal(title: String, targetAmountPkr: Double, initialSavedPkr: Double) {
        if (!FinanceInputRules.isValidSavingsGoal(title, targetAmountPkr, initialSavedPkr)) return
        viewModelScope.launch {
            lifeRepo.saveSavingsGoal(
                SavingsGoalEntity(
                    title = title.trim(),
                    targetAmountPkr = targetAmountPkr,
                    savedAmountPkr = initialSavedPkr.coerceAtLeast(0.0)
                )
            )
        }
    }

    fun contributeToSavingsGoal(goal: SavingsGoalEntity, amountPkr: Double) {
        if (!FinanceInputRules.isValidContribution(amountPkr)) return
        val remaining = (goal.targetAmountPkr - goal.savedAmountPkr).coerceAtLeast(0.0)
        val contribution = minOf(amountPkr, remaining)
        if (!FinanceInputRules.isValidContribution(contribution)) return
        viewModelScope.launch { lifeRepo.addToSavingsGoal(goal, contribution) }
    }

    fun deleteSavingsGoal(id: Long) {
        viewModelScope.launch { lifeRepo.deleteSavingsGoal(id) }
    }

    // Learning
    fun saveSubject(
        id: Long = 0,
        name: String,
        goalDescription: String,
        progressPercent: Int = 0,
        revisionDueEpochDay: Long? = null,
        notes: String = ""
    ) {
        if (name.isBlank()) return
        viewModelScope.launch {
            lifeRepo.saveSubject(
                LearningSubjectEntity(
                    id = id,
                    name = name.trim(),
                    goalDescription = goalDescription.trim(),
                    progressPercent = progressPercent.coerceIn(0, 100),
                    revisionDueEpochDay = revisionDueEpochDay,
                    notes = notes.trim()
                )
            )
        }
    }

    fun updateSubjectProgress(subject: LearningSubjectEntity, percent: Int) {
        viewModelScope.launch {
            lifeRepo.saveSubject(subject.copy(progressPercent = percent.coerceIn(0, 100)))
        }
    }

    fun deleteSubject(id: Long) {
        viewModelScope.launch { lifeRepo.deleteSubject(id) }
    }

    fun logStudySession(subjectId: Long, topic: String, durationMinutes: Int, notes: String) {
        if (topic.isBlank() || durationMinutes <= 0) return
        viewModelScope.launch {
            lifeRepo.addLearningSession(
                LearningSessionEntity(
                    subjectId = subjectId,
                    topic = topic.trim(),
                    durationMinutes = durationMinutes,
                    dateEpochDay = LocalDate.now().toEpochDay(),
                    notes = notes.trim()
                )
            )
        }
    }

    fun deleteStudySession(id: Long) {
        viewModelScope.launch { lifeRepo.deleteLearningSession(id) }
    }

    fun addLearningChapter(subjectId: Long, title: String) {
        if (title.isBlank()) return
        viewModelScope.launch {
            lifeRepo.saveChapter(LearningChapterEntity(subjectId = subjectId, title = title.trim()))
        }
    }

    fun toggleLearningChapter(chapter: LearningChapterEntity) {
        viewModelScope.launch { lifeRepo.toggleChapterCompleted(chapter) }
    }

    fun deleteLearningChapter(id: Long) {
        viewModelScope.launch { lifeRepo.deleteChapter(id) }
    }

    fun addPracticeItem(subjectId: Long, prompt: String, answer: String) {
        if (prompt.isBlank() || answer.isBlank()) return
        viewModelScope.launch {
            lifeRepo.savePracticeItem(
                LearningPracticeItemEntity(
                    subjectId = subjectId,
                    prompt = prompt.trim(),
                    answer = answer.trim()
                )
            )
        }
    }

    fun markPracticeReviewed(item: LearningPracticeItemEntity) {
        viewModelScope.launch { lifeRepo.togglePracticeMastered(item) }
    }

    fun deletePracticeItem(id: Long) {
        viewModelScope.launch { lifeRepo.deletePracticeItem(id) }
    }

    fun explainTopicWithAi(subjectName: String, topic: String) {
        val ai = aiProvider ?: run {
            _aiError.value = "AI service is not attached."
            return
        }
        if (topic.isBlank() || _aiLoading.value) return
        viewModelScope.launch {
            _aiLoading.value = true
            _aiTitle.value = "$subjectName: $topic"
            _aiText.value = ""
            _aiError.value = null
            try {
                val (reply, _) = ai.streamForTask(
                    taskKind = AiTaskKind.SUMMARY,
                    history = emptyList(),
                    userMessage = "Explain '$topic' clearly for the subject '$subjectName'. Include core concept, 2 concise examples, and 2 quick self-test practice questions.",
                    systemInstructionText = "You are PDA Study Tutor. Provide clear, structured educational explanations without fabricating sources.",
                    onPartialText = { _aiText.value = it }
                )
                _aiText.value = reply
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _aiError.value = e.localizedMessage ?: "Unable to generate AI explanation."
            } finally {
                _aiLoading.value = false
            }
        }
    }

    fun clearAiExplanation() {
        _aiTitle.value = ""
        _aiText.value = ""
        _aiError.value = null
    }

    // Projects
    fun saveProject(
        id: Long = 0,
        title: String,
        description: String,
        status: ProjectStatus,
        deadlineEpochDay: Long?,
        notes: String
    ) {
        if (title.isBlank()) return
        viewModelScope.launch {
            val existing = if (id > 0L) lifeRepo.getProjectById(id) else null
            lifeRepo.saveProject(
                ProjectEntity(
                    id = id,
                    title = title.trim(),
                    description = description.trim(),
                    status = status.name,
                    deadlineEpochDay = deadlineEpochDay,
                    notes = notes.trim(),
                    createdAtMillis = existing?.createdAtMillis ?: System.currentTimeMillis()
                )
            )
        }
    }

    fun updateProjectNotes(project: ProjectEntity, notes: String, status: ProjectStatus? = null) {
        viewModelScope.launch {
            lifeRepo.updateProject(
                project.copy(
                    notes = notes.trim(),
                    status = status?.name ?: project.status
                )
            )
        }
    }

    fun shareProjectReport(project: ProjectEntity, deviceManager: DeviceIntegrationManager) {
        val milestones = uiState.value.projectMilestones.filter { it.projectId == project.id }
        val linkedTasks = uiState.value.projectTasks.filter { it.projectId == project.id }
        val report = buildString {
            appendLine("Project Report: ${project.title}")
            appendLine("Status: ${project.status}")
            project.deadlineEpochDay?.let {
                appendLine("Deadline: ${LocalDate.ofEpochDay(it)}")
            }
            if (project.description.isNotBlank()) {
                appendLine("\nOverview:\n${project.description}")
            }
            appendLine("\nMilestones (${milestones.count { it.isCompleted }}/${milestones.size}):")
            milestones.forEach { appendLine("- [${if (it.isCompleted) "x" else " "}] ${it.title}") }
            if (linkedTasks.isNotEmpty()) {
                appendLine("\nLinked Tasks (${linkedTasks.count { it.isCompleted }}/${linkedTasks.size}):")
                linkedTasks.forEach { appendLine("- [${if (it.isCompleted) "x" else " "}] ${it.title}") }
            }
            if (project.notes.isNotBlank()) {
                appendLine("\nProject Notes:\n${project.notes}")
            }
        }
        deviceManager.shareText("Project Report: ${project.title}", report)
    }

    fun deleteProject(id: Long) {
        viewModelScope.launch { lifeRepo.deleteProject(id) }
    }

    fun addProjectMilestone(projectId: Long, title: String) {
        viewModelScope.launch { lifeRepo.addProjectMilestone(projectId, title) }
    }

    fun toggleProjectMilestone(milestone: ProjectMilestoneEntity) {
        viewModelScope.launch { lifeRepo.toggleProjectMilestone(milestone) }
    }

    fun deleteProjectMilestone(id: Long) {
        viewModelScope.launch { lifeRepo.deleteProjectMilestone(id) }
    }

    private data class FinanceBundle(
        val tx: List<FinanceTransactionEntity>,
        val budgets: List<FinanceBudgetEntity>,
        val savings: List<SavingsGoalEntity>,
        val monthlyBudgetPkr: Double
    )

    private data class LearningExtrasBundle(
        val chapters: List<LearningChapterEntity>,
        val practiceItems: List<LearningPracticeItemEntity>,
        val aiLoading: Boolean,
        val aiTitle: String,
        val aiText: String,
        val aiError: String?
    )

    private data class WorkBundle(
        val subjects: List<LearningSubjectEntity>,
        val sessions: List<LearningSessionEntity>,
        val projects: List<ProjectEntity>,
        val milestones: List<ProjectMilestoneEntity>,
        val tasks: List<TaskEntity>
    )

    class Factory(
        private val lifeRepo: LifeModulesRepository,
        private val productivityRepo: ProductivityRepository,
        private val preferencesRepo: UserPreferencesRepository,
        private val aiProvider: AiProvider? = null
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            LifeModulesViewModel(lifeRepo, productivityRepo, preferencesRepo, aiProvider) as T
    }
}
