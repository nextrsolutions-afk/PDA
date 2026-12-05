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
import com.example.data.local.entity.BackupRecordEntity
import com.example.data.local.entity.ChatMessageEntity
import com.example.data.local.entity.CloudFileMetadataEntity
import com.example.data.local.entity.ConversationEntity
import com.example.data.local.entity.DynamicPageEntity
import com.example.data.local.entity.DynamicPageRecordEntity
import com.example.data.local.entity.ExamPlanEntity
import com.example.data.local.entity.ExternalIntegrationEntity
import com.example.data.local.entity.FinanceBudgetEntity
import com.example.data.local.entity.FinanceTransactionEntity
import com.example.data.local.entity.FocusAttemptLogEntity
import com.example.data.local.entity.GeneratedImageEntity
import com.example.data.local.entity.GoalEntity
import com.example.data.local.entity.GoalMilestoneEntity
import com.example.data.local.entity.GoogleAccountEntity
import com.example.data.local.entity.HabitEntity
import com.example.data.local.entity.HabitLogEntity
import com.example.data.local.entity.KnowledgeDocumentEntity
import com.example.data.local.entity.LearningChapterEntity
import com.example.data.local.entity.LearningPracticeItemEntity
import com.example.data.local.entity.LearningSessionEntity
import com.example.data.local.entity.LearningSubjectEntity
import com.example.data.local.entity.LocalModelEntity
import com.example.data.local.entity.MemoryEntity
import com.example.data.local.entity.NoteEntity
import com.example.data.local.entity.PermissionPolicyEntity
import com.example.data.local.entity.PlannerEventEntity
import com.example.data.local.entity.PrivacyAccessLogEntity
import com.example.data.local.entity.ProjectEntity
import com.example.data.local.entity.ProjectMilestoneEntity
import com.example.data.local.entity.QueuedMessageEntity
import com.example.data.local.entity.ReminderEntity
import com.example.data.local.entity.ResearchItemEntity
import com.example.data.local.entity.SavingsGoalEntity
import com.example.data.local.entity.SubtaskEntity
import com.example.data.local.entity.TaskEntity
import com.example.data.local.entity.ToolConfigEntity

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
        ExternalIntegrationEntity::class,
        QueuedMessageEntity::class,
        DynamicPageEntity::class,
        DynamicPageRecordEntity::class,
        PermissionPolicyEntity::class,
        ToolConfigEntity::class,
        LocalModelEntity::class,
        GeneratedImageEntity::class,
        FocusAttemptLogEntity::class,
        ExamPlanEntity::class,
        GoogleAccountEntity::class,
        CloudFileMetadataEntity::class,
        BackupRecordEntity::class
    ],
    version = 7,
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

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `conversations` ADD COLUMN `providerId` INTEGER DEFAULT NULL")
                db.execSQL("ALTER TABLE `conversations` ADD COLUMN `modelName` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `conversations` ADD COLUMN `isArchived` INTEGER NOT NULL DEFAULT 0")

                db.execSQL("ALTER TABLE `external_integrations` ADD COLUMN `authMethod` TEXT NOT NULL DEFAULT 'BEARER_TOKEN'")
                db.execSQL("ALTER TABLE `external_integrations` ADD COLUMN `scopes` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `external_integrations` ADD COLUMN `documentationUrl` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `external_integrations` ADD COLUMN `pluginVersion` TEXT NOT NULL DEFAULT '1.0.0'")
                db.execSQL("ALTER TABLE `external_integrations` ADD COLUMN `connectionStatus` TEXT NOT NULL DEFAULT 'WAITING_AUTH'")
                db.execSQL("ALTER TABLE `external_integrations` ADD COLUMN `enabled` INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE `external_integrations` ADD COLUMN `configSchemaJson` TEXT NOT NULL DEFAULT '{}'")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `queued_messages` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `idempotencyKey` TEXT NOT NULL,
                        `channel` TEXT NOT NULL,
                        `recipient` TEXT NOT NULL,
                        `subject` TEXT NOT NULL,
                        `body` TEXT NOT NULL,
                        `scheduledAtMillis` INTEGER NOT NULL,
                        `status` TEXT NOT NULL,
                        `preApproved` INTEGER NOT NULL,
                        `requiresFinalConfirmation` INTEGER NOT NULL,
                        `retryCount` INTEGER NOT NULL,
                        `maxRetries` INTEGER NOT NULL,
                        `externalMessageId` TEXT NOT NULL,
                        `lastError` TEXT NOT NULL,
                        `createdAtMillis` INTEGER NOT NULL,
                        `updatedAtMillis` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_queued_messages_idempotencyKey` ON `queued_messages` (`idempotencyKey`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `dynamic_pages` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `slug` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `description` TEXT NOT NULL,
                        `iconName` TEXT NOT NULL,
                        `schemaJson` TEXT NOT NULL,
                        `createdAtMillis` INTEGER NOT NULL,
                        `updatedAtMillis` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_dynamic_pages_slug` ON `dynamic_pages` (`slug`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `dynamic_page_records` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `pageId` INTEGER NOT NULL,
                        `dataJson` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `createdAtMillis` INTEGER NOT NULL,
                        `updatedAtMillis` INTEGER NOT NULL,
                        FOREIGN KEY(`pageId`) REFERENCES `dynamic_pages`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_dynamic_page_records_pageId` ON `dynamic_page_records` (`pageId`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `permission_policies` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `scopeKey` TEXT NOT NULL,
                        `displayName` TEXT NOT NULL,
                        `tier` TEXT NOT NULL,
                        `isGranted` INTEGER NOT NULL,
                        `allowAutonomous` INTEGER NOT NULL,
                        `description` TEXT NOT NULL,
                        `updatedAtMillis` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_permission_policies_scopeKey` ON `permission_policies` (`scopeKey`)")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `conversations` ADD COLUMN `isPinned` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `chat_messages` ADD COLUMN `attachmentsJson` TEXT NOT NULL DEFAULT '[]'")
                db.execSQL("ALTER TABLE `chat_messages` ADD COLUMN `agentTraceJson` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `chat_messages` ADD COLUMN `providerMeta` TEXT NOT NULL DEFAULT ''")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `tool_configs` (
                        `toolName` TEXT NOT NULL,
                        `enabled` INTEGER NOT NULL,
                        `lastExecutedAtMillis` INTEGER,
                        `lastStatus` TEXT NOT NULL,
                        `lastError` TEXT NOT NULL,
                        PRIMARY KEY(`toolName`)
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `ai_provider_configs` ADD COLUMN `priorityOrder` INTEGER NOT NULL DEFAULT 100")
                db.execSQL("ALTER TABLE `ai_provider_configs` ADD COLUMN `errorCount` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `ai_provider_configs` ADD COLUMN `lastLatencyMs` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `ai_provider_configs` ADD COLUMN `lastErrorMessage` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `ai_provider_configs` ADD COLUMN `lastErrorAtMillis` INTEGER DEFAULT NULL")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `local_llm_models` (
                        `id` TEXT NOT NULL,
                        `displayName` TEXT NOT NULL,
                        `fileName` TEXT NOT NULL,
                        `format` TEXT NOT NULL,
                        `downloadUrl` TEXT NOT NULL,
                        `sha256Expected` TEXT NOT NULL,
                        `sha256Actual` TEXT NOT NULL,
                        `sizeBytes` INTEGER NOT NULL,
                        `minRamGb` INTEGER NOT NULL,
                        `localFilePath` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `isSelected` INTEGER NOT NULL,
                        `installedAtMillis` INTEGER,
                        `lastError` TEXT NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `generated_images` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `prompt` TEXT NOT NULL,
                        `negativePrompt` TEXT NOT NULL,
                        `providerKind` TEXT NOT NULL,
                        `modelName` TEXT NOT NULL,
                        `width` INTEGER NOT NULL,
                        `height` INTEGER NOT NULL,
                        `localFilePath` TEXT NOT NULL,
                        `visionAnalysis` TEXT NOT NULL,
                        `createdAtMillis` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `focus_attempt_logs` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `sessionTitle` TEXT NOT NULL,
                        `packageName` TEXT NOT NULL,
                        `appLabel` TEXT NOT NULL,
                        `actionTaken` TEXT NOT NULL,
                        `timestampMillis` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `exam_plans` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `title` TEXT NOT NULL,
                        `subjectId` INTEGER,
                        `examEpochDay` INTEGER NOT NULL,
                        `totalChapters` INTEGER NOT NULL,
                        `preparedChapters` INTEGER NOT NULL,
                        `dailyStudyMinutes` INTEGER NOT NULL,
                        `notes` TEXT NOT NULL,
                        `aiTimetableJson` TEXT NOT NULL,
                        `isActive` INTEGER NOT NULL,
                        `updatedAtMillis` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `reminders` ADD COLUMN `anchorTriggerAtMillis` INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `google_accounts` (
                        `accountKey` TEXT NOT NULL,
                        `email` TEXT NOT NULL,
                        `displayName` TEXT NOT NULL,
                        `avatarUrl` TEXT NOT NULL,
                        `secretSlot` TEXT NOT NULL,
                        `clientId` TEXT NOT NULL,
                        `grantedScopes` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `lastError` TEXT NOT NULL,
                        `lastSyncAtMillis` INTEGER,
                        `storageQuotaUsedBytes` INTEGER NOT NULL,
                        `storageQuotaTotalBytes` INTEGER NOT NULL,
                        `isDefault` INTEGER NOT NULL,
                        `createdAtMillis` INTEGER NOT NULL,
                        `updatedAtMillis` INTEGER NOT NULL,
                        PRIMARY KEY(`accountKey`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_google_accounts_email` ON `google_accounts` (`email`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `cloud_file_metadata` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `accountKey` TEXT NOT NULL,
                        `driveFileId` TEXT NOT NULL,
                        `parentFolderId` TEXT NOT NULL,
                        `fileName` TEXT NOT NULL,
                        `mimeType` TEXT NOT NULL,
                        `sizeBytes` INTEGER NOT NULL,
                        `modifiedTime` TEXT NOT NULL,
                        `localCachePath` TEXT NOT NULL,
                        `storagePolicy` TEXT NOT NULL,
                        `syncStatus` TEXT NOT NULL,
                        `isEncrypted` INTEGER NOT NULL,
                        `localOriginalDeleted` INTEGER NOT NULL,
                        `updatedAtMillis` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_cloud_file_metadata_accountKey` ON `cloud_file_metadata` (`accountKey`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_cloud_file_metadata_driveFileId` ON `cloud_file_metadata` (`driveFileId`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `backup_records` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `accountKey` TEXT NOT NULL,
                        `driveFileId` TEXT NOT NULL,
                        `folderId` TEXT NOT NULL,
                        `fileName` TEXT NOT NULL,
                        `createdAtMillis` INTEGER NOT NULL,
                        `sizeBytes` INTEGER NOT NULL,
                        `sha256Hex` TEXT NOT NULL,
                        `isEncrypted` INTEGER NOT NULL,
                        `categoriesCsv` TEXT NOT NULL,
                        `schemaVersion` INTEGER NOT NULL,
                        `verified` INTEGER NOT NULL,
                        `status` TEXT NOT NULL,
                        `errorMessage` TEXT NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_backup_records_accountKey` ON `backup_records` (`accountKey`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_backup_records_driveFileId` ON `backup_records` (`driveFileId`)")
            }
        }

        fun getInstance(context: Context): PdaDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    PdaDatabase::class.java,
                    "pda_database.db"
                )
                    .addMigrations(
                        MIGRATION_1_2,
                        MIGRATION_2_3,
                        MIGRATION_3_4,
                        MIGRATION_4_5,
                        MIGRATION_5_6,
                        MIGRATION_6_7
                    )
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
