package com.example.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.example.data.local.entity.FinanceBudgetEntity
import com.example.data.local.entity.FinanceTransactionEntity
import com.example.data.local.entity.LearningSessionEntity
import com.example.data.local.entity.LearningSubjectEntity
import com.example.data.local.entity.ProjectEntity
import com.example.data.local.entity.ProjectMilestoneEntity
import com.example.data.local.entity.SavingsGoalEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface LifeModulesDao {
    // Finance
    @Query("SELECT * FROM finance_transactions ORDER BY dateEpochDay DESC, createdAtMillis DESC")
    fun observeTransactions(): Flow<List<FinanceTransactionEntity>>

    @Query("SELECT * FROM finance_transactions")
    suspend fun getAllTransactionsSync(): List<FinanceTransactionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTransaction(tx: FinanceTransactionEntity): Long

    @Query("DELETE FROM finance_transactions WHERE id = :id")
    suspend fun deleteTransactionById(id: Long)

    @Query("SELECT * FROM finance_budgets ORDER BY category ASC")
    fun observeBudgets(): Flow<List<FinanceBudgetEntity>>

    @Query("SELECT * FROM finance_budgets")
    suspend fun getAllBudgetsSync(): List<FinanceBudgetEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBudget(budget: FinanceBudgetEntity)

    @Query("DELETE FROM finance_budgets WHERE category = :category")
    suspend fun deleteBudget(category: String)

    @Query("SELECT * FROM savings_goals ORDER BY id DESC")
    fun observeSavingsGoals(): Flow<List<SavingsGoalEntity>>

    @Query("SELECT * FROM savings_goals")
    suspend fun getAllSavingsGoalsSync(): List<SavingsGoalEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSavingsGoal(goal: SavingsGoalEntity): Long

    @Update
    suspend fun updateSavingsGoal(goal: SavingsGoalEntity)

    @Query("DELETE FROM savings_goals WHERE id = :id")
    suspend fun deleteSavingsGoalById(id: Long)

    // Learning
    @Query("SELECT * FROM learning_subjects ORDER BY name ASC")
    fun observeSubjects(): Flow<List<LearningSubjectEntity>>

    @Query("SELECT * FROM learning_subjects")
    suspend fun getAllSubjectsSync(): List<LearningSubjectEntity>

    @Query("SELECT * FROM learning_subjects WHERE id = :id LIMIT 1")
    suspend fun getSubjectById(id: Long): LearningSubjectEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSubject(subject: LearningSubjectEntity): Long

    @Update
    suspend fun updateSubject(subject: LearningSubjectEntity)

    @Query("DELETE FROM learning_subjects WHERE id = :id")
    suspend fun deleteSubjectById(id: Long)

    @Query("SELECT * FROM learning_sessions ORDER BY dateEpochDay DESC, id DESC")
    fun observeSessions(): Flow<List<LearningSessionEntity>>

    @Query("SELECT * FROM learning_sessions")
    suspend fun getAllSessionsSync(): List<LearningSessionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSession(session: LearningSessionEntity): Long

    @Query("DELETE FROM learning_sessions WHERE id = :id")
    suspend fun deleteSessionById(id: Long)

    // Projects
    @Query("SELECT * FROM projects ORDER BY createdAtMillis DESC")
    fun observeProjects(): Flow<List<ProjectEntity>>

    @Query("SELECT * FROM projects")
    suspend fun getAllProjectsSync(): List<ProjectEntity>

    @Query("SELECT * FROM projects WHERE id = :id LIMIT 1")
    suspend fun getProjectById(id: Long): ProjectEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertProject(project: ProjectEntity): Long

    @Update
    suspend fun updateProject(project: ProjectEntity)

    @Query("DELETE FROM projects WHERE id = :id")
    suspend fun deleteProjectById(id: Long)

    @Query("SELECT * FROM project_milestones ORDER BY id ASC")
    fun observeProjectMilestones(): Flow<List<ProjectMilestoneEntity>>

    @Query("SELECT * FROM project_milestones ORDER BY id ASC")
    suspend fun getAllProjectMilestonesSync(): List<ProjectMilestoneEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertProjectMilestone(milestone: ProjectMilestoneEntity): Long

    @Update
    suspend fun updateProjectMilestone(milestone: ProjectMilestoneEntity)

    @Query("DELETE FROM project_milestones WHERE id = :id")
    suspend fun deleteProjectMilestoneById(id: Long)

    // Learning Chapters & Practice Items
    @Query("SELECT * FROM learning_chapters ORDER BY id ASC")
    fun observeChapters(): Flow<List<com.example.data.local.entity.LearningChapterEntity>>

    @Query("SELECT * FROM learning_chapters ORDER BY id ASC")
    suspend fun getAllChaptersSync(): List<com.example.data.local.entity.LearningChapterEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertChapter(chapter: com.example.data.local.entity.LearningChapterEntity): Long

    @Update
    suspend fun updateChapter(chapter: com.example.data.local.entity.LearningChapterEntity)

    @Query("DELETE FROM learning_chapters WHERE id = :id")
    suspend fun deleteChapterById(id: Long)

    @Query("SELECT * FROM learning_practice_items ORDER BY mastered ASC, id DESC")
    fun observePracticeItems(): Flow<List<com.example.data.local.entity.LearningPracticeItemEntity>>

    @Query("SELECT * FROM learning_practice_items ORDER BY mastered ASC, id DESC")
    suspend fun getAllPracticeItemsSync(): List<com.example.data.local.entity.LearningPracticeItemEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPracticeItem(item: com.example.data.local.entity.LearningPracticeItemEntity): Long

    @Update
    suspend fun updatePracticeItem(item: com.example.data.local.entity.LearningPracticeItemEntity)

    @Query("DELETE FROM learning_practice_items WHERE id = :id")
    suspend fun deletePracticeItemById(id: Long)
}
