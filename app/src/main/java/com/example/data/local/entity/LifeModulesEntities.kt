package com.example.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

enum class TransactionType {
    INCOME, EXPENSE
}

@Serializable
@Entity(tableName = "finance_transactions")
data class FinanceTransactionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val type: String, // INCOME or EXPENSE
    val amountPkr: Double,
    val category: String,
    val title: String,
    val note: String = "",
    val dateEpochDay: Long,
    val createdAtMillis: Long = System.currentTimeMillis()
)

@Serializable
@Entity(tableName = "finance_budgets")
data class FinanceBudgetEntity(
    @PrimaryKey val category: String,
    val monthlyLimitPkr: Double
)

@Serializable
@Entity(tableName = "savings_goals")
data class SavingsGoalEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val targetAmountPkr: Double,
    val savedAmountPkr: Double = 0.0,
    val targetDateEpochDay: Long? = null
)

@Serializable
@Entity(tableName = "learning_subjects")
data class LearningSubjectEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val goalDescription: String = "",
    val progressPercent: Int = 0,
    val revisionDueEpochDay: Long? = null,
    val notes: String = ""
)

@Serializable
@Entity(
    tableName = "learning_sessions",
    foreignKeys = [
        ForeignKey(
            entity = LearningSubjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["subjectId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("subjectId")]
)
data class LearningSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val subjectId: Long,
    val topic: String,
    val durationMinutes: Int,
    val dateEpochDay: Long,
    val notes: String = ""
)

enum class ProjectStatus(val label: String) {
    PLANNING("Planning"),
    ACTIVE("Active"),
    ON_HOLD("On Hold"),
    COMPLETED("Completed")
}

@Serializable
@Entity(tableName = "projects")
data class ProjectEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val description: String = "",
    val status: String = ProjectStatus.ACTIVE.name,
    val deadlineEpochDay: Long? = null,
    val notes: String = "",
    val createdAtMillis: Long = System.currentTimeMillis()
)

@Serializable
@Entity(
    tableName = "project_milestones",
    foreignKeys = [
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("projectId")]
)
data class ProjectMilestoneEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val projectId: Long,
    val title: String,
    val isCompleted: Boolean = false
)

@Serializable
@Entity(
    tableName = "learning_chapters",
    foreignKeys = [
        ForeignKey(
            entity = LearningSubjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["subjectId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("subjectId")]
)
data class LearningChapterEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val subjectId: Long,
    val title: String,
    val notes: String = "",
    val isCompleted: Boolean = false
)

@Serializable
@Entity(
    tableName = "learning_practice_items",
    foreignKeys = [
        ForeignKey(
            entity = LearningSubjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["subjectId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("subjectId")]
)
data class LearningPracticeItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val subjectId: Long,
    val itemType: String = "QUESTION", // QUESTION or VOCABULARY
    val prompt: String,
    val answer: String,
    val mastered: Boolean = false
)
