package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.data.local.dao.AiAndMemoryDao
import com.example.data.local.dao.LifeModulesDao
import com.example.data.local.dao.ProductivityDao
import com.example.data.local.entity.ActionAuditEntity
import com.example.data.local.entity.AiProviderConfigEntity
import com.example.data.local.entity.AutomationRuleEntity
import com.example.data.local.entity.AutomationRunLogEntity
import com.example.data.local.entity.ChatMessageEntity
import com.example.data.local.entity.ConversationEntity
import com.example.data.local.entity.ExternalIntegrationEntity
import com.example.data.local.entity.FinanceBudgetEntity
import com.example.data.local.entity.FinanceTransactionEntity
import com.example.data.local.entity.GoalEntity
import com.example.data.local.entity.GoalMilestoneEntity
import com.example.data.local.entity.HabitEntity
import com.example.data.local.entity.HabitLogEntity
import com.example.data.local.entity.KnowledgeDocumentEntity
import com.example.data.local.entity.LearningChapterEntity
import com.example.data.local.entity.LearningPracticeItemEntity
import com.example.data.local.entity.LearningSessionEntity
import com.example.data.local.entity.LearningSubjectEntity
import com.example.data.local.entity.MemoryEntity
import com.example.data.local.entity.NoteEntity
import com.example.data.local.entity.PlannerEventEntity
import com.example.data.local.entity.PrivacyAccessLogEntity
import com.example.data.local.entity.ProjectEntity
import com.example.data.local.entity.ProjectMilestoneEntity
import com.example.data.local.entity.ReminderEntity
import com.example.data.local.entity.ResearchItemEntity
import com.example.data.local.entity.SavingsGoalEntity
import com.example.data.local.entity.SubtaskEntity
import com.example.data.local.entity.TaskEntity

@Database(
    entities = [
        TaskEntity::class,
        SubtaskEntity::class,
        GoalEntity::class,
        GoalMilestoneEntity::class,
        HabitEntity::class,
        HabitLogEntity::class,
        PlannerEventEntity::class,
        NoteEntity::class,
        ReminderEntity::class,
        FinanceTransactionEntity::class,
        FinanceBudgetEntity::class,
        SavingsGoalEntity::class,
        LearningSubjectEntity::class,
        LearningSessionEntity::class,
        LearningChapterEntity::class,
        LearningPracticeItemEntity::class,
        ProjectEntity::class,
        ProjectMilestoneEntity::class,
        MemoryEntity::class,
        ConversationEntity::class,
        ChatMessageEntity::class,
        ResearchItemEntity::class,
        ActionAuditEntity::class,
        AiProviderConfigEntity::class,
        AutomationRuleEntity::class,
        AutomationRunLogEntity::class,
        PrivacyAccessLogEntity::class,
        KnowledgeDocumentEntity::class,
        ExternalIntegrationEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class PdaDatabase : RoomDatabase() {
    abstract fun productivityDao(): ProductivityDao
    abstract fun lifeModulesDao(): LifeModulesDao
    abstract fun aiAndMemoryDao(): AiAndMemoryDao

    companion object {
        @Volatile
        private var INSTANCE: PdaDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `notes` ADD COLUMN `attachmentUri` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `notes` ADD COLUMN `attachmentLabel` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `personal_memories` ADD COLUMN `isSensitive` INTEGER NOT NULL DEFAULT 0")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `learning_chapters` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `subjectId` INTEGER NOT NULL,
                        `title` TEXT NOT NULL,
                        `notes` TEXT NOT NULL,
                        `isCompleted` INTEGER NOT NULL,
                        FOREIGN KEY(`subjectId`) REFERENCES `learning_subjects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_learning_chapters_subjectId` ON `learning_chapters` (`subjectId`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `learning_practice_items` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `subjectId` INTEGER NOT NULL,
                        `itemType` TEXT NOT NULL,
                        `prompt` TEXT NOT NULL,
                        `answer` TEXT NOT NULL,
                        `mastered` INTEGER NOT NULL,
                        FOREIGN KEY(`subjectId`) REFERENCES `learning_subjects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_learning_practice_items_subjectId` ON `learning_practice_items` (`subjectId`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `ai_provider_configs` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL,
                        `providerType` TEXT NOT NULL,
                        `baseUrl` TEXT NOT NULL,
                        `endpointPath` TEXT NOT NULL,
                        `authMethod` TEXT NOT NULL,
                        `authHeaderName` TEXT NOT NULL,
                        `modelName` TEXT NOT NULL,
                        `requestFormat` TEXT NOT NULL,
                        `requestBodyTemplate` TEXT NOT NULL,
                        `responseJsonPath` TEXT NOT NULL,
                        `customHeadersJson` TEXT NOT NULL,
                        `timeoutSeconds` INTEGER NOT NULL,
                        `temperature` REAL NOT NULL,
                        `maxTokens` INTEGER NOT NULL,
                        `dailyRequestLimit` INTEGER NOT NULL,
                        `requestsToday` INTEGER NOT NULL,
                        `lastResetEpochDay` INTEGER NOT NULL,
                        `lastTestStatus` TEXT NOT NULL,
                        `lastTestMessage` TEXT NOT NULL,
                        `lastTestedAtMillis` INTEGER,
                        `enabled` INTEGER NOT NULL,
                        `isDefault` INTEGER NOT NULL,
                        `apiKeySlot` TEXT NOT NULL,
                        `createdAtMillis` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `automation_rules` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL,
                        `description` TEXT NOT NULL,
                        `triggerType` TEXT NOT NULL,
                        `hourOfDay` INTEGER NOT NULL,
                        `minuteOfDay` INTEGER NOT NULL,
                        `dayOfWeek` INTEGER NOT NULL,
                        `dayOfMonth` INTEGER NOT NULL,
                        `oneTimeTriggerAtMillis` INTEGER,
                        `conditionType` TEXT NOT NULL,
                        `actionType` TEXT NOT NULL,
                        `actionTitle` TEXT NOT NULL,
                        `actionPayload` TEXT NOT NULL,
                        `riskLevel` TEXT NOT NULL,
                        `requiresApproval` INTEGER NOT NULL,
                        `useExactAlarmIfPermitted` INTEGER NOT NULL,
                        `isEnabled` INTEGER NOT NULL,
                        `lastRunAtMillis` INTEGER,
                        `lastRunStatus` TEXT NOT NULL,
                        `createdAtMillis` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `automation_run_logs` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `ruleId` INTEGER NOT NULL,
                        `ruleName` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `message` TEXT NOT NULL,
                        `startedAtMillis` INTEGER NOT NULL,
                        `finishedAtMillis` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `privacy_access_logs` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `category` TEXT NOT NULL,
                        `actor` TEXT NOT NULL,
                        `detail` TEXT NOT NULL,
                        `allowed` INTEGER NOT NULL,
                        `timestampMillis` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `knowledge_documents` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `title` TEXT NOT NULL,
                        `mimeType` TEXT NOT NULL,
                        `sourceUri` TEXT NOT NULL,
                        `category` TEXT NOT NULL,
                        `pageCount` INTEGER NOT NULL,
                        `extractedText` TEXT NOT NULL,
                        `summaryText` TEXT NOT NULL,
                        `importedAtMillis` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `external_integrations` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL,
                        `integrationType` TEXT NOT NULL,
                        `baseUrl` TEXT NOT NULL,
                        `accountIdentifier` TEXT NOT NULL,
                        `secretSlot` TEXT NOT NULL,
                        `isConnected` INTEGER NOT NULL,
                        `lastTestedAtMillis` INTEGER,
                        `lastStatusMessage` TEXT NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        fun getInstance(context: Context): PdaDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    PdaDatabase::class.java,
                    "pda_database.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
