package com.example.data.repository

import com.example.data.local.dao.LifeModulesDao
import com.example.data.local.entity.FinanceBudgetEntity
import com.example.data.local.entity.FinanceTransactionEntity
import com.example.data.local.entity.LearningChapterEntity
import com.example.data.local.entity.LearningPracticeItemEntity
import com.example.data.local.entity.LearningSessionEntity
import com.example.data.local.entity.LearningSubjectEntity
import com.example.data.local.entity.ProjectEntity
import com.example.data.local.entity.ProjectMilestoneEntity
import com.example.data.local.entity.SavingsGoalEntity
import com.example.data.local.entity.TransactionType
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate
import java.time.YearMonth

data class FinanceSummary(
    val totalIncomePkr: Double,
    val totalExpensePkr: Double,
    val netBalancePkr: Double,
    val monthlyIncomePkr: Double,
    val monthlyExpensePkr: Double,
    val categoryExpensesPkr: Map<String, Double>
)

class LifeModulesRepository(private val dao: LifeModulesDao) {
    val transactions: Flow<List<FinanceTransactionEntity>> = dao.observeTransactions()
    val budgets: Flow<List<FinanceBudgetEntity>> = dao.observeBudgets()
    val savingsGoals: Flow<List<SavingsGoalEntity>> = dao.observeSavingsGoals()
    val subjects: Flow<List<LearningSubjectEntity>> = dao.observeSubjects()
    val learningSessions: Flow<List<LearningSessionEntity>> = dao.observeSessions()
    val learningChapters: Flow<List<LearningChapterEntity>> = dao.observeChapters()
    val learningPracticeItems: Flow<List<LearningPracticeItemEntity>> = dao.observePracticeItems()
    val projects: Flow<List<ProjectEntity>> = dao.observeProjects()
    val projectMilestones: Flow<List<ProjectMilestoneEntity>> = dao.observeProjectMilestones()

    // Finance
    suspend fun addTransaction(tx: FinanceTransactionEntity): Long = dao.insertTransaction(tx)
    suspend fun deleteTransaction(id: Long) = dao.deleteTransactionById(id)
    suspend fun upsertBudget(category: String, limitPkr: Double) =
        dao.upsertBudget(FinanceBudgetEntity(category.trim(), limitPkr.coerceAtLeast(0.0)))
    suspend fun deleteBudget(category: String) = dao.deleteBudget(category)
    suspend fun saveSavingsGoal(goal: SavingsGoalEntity): Long = dao.insertSavingsGoal(goal)
    suspend fun addToSavingsGoal(goal: SavingsGoalEntity, deltaPkr: Double) {
        dao.updateSavingsGoal(
            goal.copy(savedAmountPkr = (goal.savedAmountPkr + deltaPkr).coerceAtLeast(0.0))
        )
    }
    suspend fun deleteSavingsGoal(id: Long) = dao.deleteSavingsGoalById(id)

    // Learning
    suspend fun saveSubject(subject: LearningSubjectEntity): Long =
        if (subject.id > 0L && dao.getSubjectById(subject.id) != null) {
            dao.updateSubject(subject)
            subject.id
        } else {
            dao.insertSubject(subject)
        }
    suspend fun deleteSubject(id: Long) = dao.deleteSubjectById(id)
    suspend fun addLearningSession(session: LearningSessionEntity): Long = dao.insertSession(session)
    suspend fun deleteLearningSession(id: Long) = dao.deleteSessionById(id)
    suspend fun saveChapter(chapter: LearningChapterEntity): Long = dao.insertChapter(chapter)
    suspend fun toggleChapterCompleted(chapter: LearningChapterEntity) =
        dao.updateChapter(chapter.copy(isCompleted = !chapter.isCompleted))
    suspend fun deleteChapter(id: Long) = dao.deleteChapterById(id)
    suspend fun savePracticeItem(item: LearningPracticeItemEntity): Long = dao.insertPracticeItem(item)
    suspend fun togglePracticeMastered(item: LearningPracticeItemEntity) =
        dao.updatePracticeItem(item.copy(mastered = !item.mastered))
    suspend fun deletePracticeItem(id: Long) = dao.deletePracticeItemById(id)

    // Projects
    suspend fun getProjectById(id: Long): ProjectEntity? = dao.getProjectById(id)

    suspend fun saveProject(project: ProjectEntity): Long =
        if (project.id > 0L && dao.getProjectById(project.id) != null) {
            dao.updateProject(project)
            project.id
        } else {
            dao.insertProject(project)
        }
    suspend fun updateProject(project: ProjectEntity) = dao.updateProject(project)
    suspend fun deleteProject(id: Long) = dao.deleteProjectById(id)
    suspend fun addProjectMilestone(projectId: Long, title: String) {
        if (title.isBlank()) return
        dao.insertProjectMilestone(ProjectMilestoneEntity(projectId = projectId, title = title.trim()))
    }
    suspend fun toggleProjectMilestone(milestone: ProjectMilestoneEntity) =
        dao.updateProjectMilestone(milestone.copy(isCompleted = !milestone.isCompleted))
    suspend fun deleteProjectMilestone(id: Long) = dao.deleteProjectMilestoneById(id)

    companion object {
        fun computeFinanceSummary(
            transactions: List<FinanceTransactionEntity>,
            targetMonth: YearMonth = YearMonth.now()
        ): FinanceSummary {
            var totalIncome = 0.0
            var totalExpense = 0.0
            var monthlyIncome = 0.0
            var monthlyExpense = 0.0
            val categoryMap = linkedMapOf<String, Double>()

            val monthStart = targetMonth.atDay(1).toEpochDay()
            val monthEnd = targetMonth.atEndOfMonth().toEpochDay()

            for (tx in transactions) {
                val isIncome = tx.type == TransactionType.INCOME.name
                val amount = tx.amountPkr.coerceAtLeast(0.0)
                if (isIncome) {
                    totalIncome += amount
                } else {
                    totalExpense += amount
                }
                if (tx.dateEpochDay in monthStart..monthEnd) {
                    if (isIncome) {
                        monthlyIncome += amount
                    } else {
                        monthlyExpense += amount
                        categoryMap[tx.category] = (categoryMap[tx.category] ?: 0.0) + amount
                    }
                }
            }
            return FinanceSummary(
                totalIncomePkr = totalIncome,
                totalExpensePkr = totalExpense,
                netBalancePkr = totalIncome - totalExpense,
                monthlyIncomePkr = monthlyIncome,
                monthlyExpensePkr = monthlyExpense,
                categoryExpensesPkr = categoryMap
            )
        }
    }
}
