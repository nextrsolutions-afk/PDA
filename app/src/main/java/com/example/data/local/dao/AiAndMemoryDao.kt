package com.example.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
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
import com.example.data.local.entity.FocusAttemptLogEntity
import com.example.data.local.entity.GeneratedImageEntity
import com.example.data.local.entity.GoogleAccountEntity
import com.example.data.local.entity.KnowledgeDocumentEntity
import com.example.data.local.entity.LocalModelEntity
import com.example.data.local.entity.MemoryEntity
import com.example.data.local.entity.PermissionPolicyEntity
import com.example.data.local.entity.PrivacyAccessLogEntity
import com.example.data.local.entity.QueuedMessageEntity
import com.example.data.local.entity.ResearchItemEntity
import com.example.data.local.entity.ToolConfigEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface AiAndMemoryDao {
    // Personal Memory (separate from chat history)
    @Query("SELECT * FROM personal_memories ORDER BY updatedAtMillis DESC")
    fun observeMemories(): Flow<List<MemoryEntity>>

    @Query("SELECT * FROM personal_memories WHERE userApproved = 1 ORDER BY updatedAtMillis DESC")
    suspend fun getApprovedMemoriesSync(): List<MemoryEntity>

    @Query("SELECT * FROM personal_memories WHERE id = :id LIMIT 1")
    suspend fun getMemoryById(id: Long): MemoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMemory(memory: MemoryEntity): Long

    @Update
    suspend fun updateMemory(memory: MemoryEntity)

    @Query("DELETE FROM personal_memories WHERE id = :id")
    suspend fun deleteMemoryById(id: Long)

    @Query("DELETE FROM personal_memories")
    suspend fun clearAllMemories()

    // Conversations
    @Query("SELECT * FROM conversations WHERE isArchived = 0 ORDER BY isPinned DESC, updatedAtMillis DESC")
    fun observeConversations(): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE isArchived = 1 ORDER BY isPinned DESC, updatedAtMillis DESC")
    fun observeArchivedConversations(): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations ORDER BY isPinned DESC, updatedAtMillis DESC")
    fun observeAllConversations(): Flow<List<ConversationEntity>>

    @Query(
        "SELECT DISTINCT c.* FROM conversations c " +
            "LEFT JOIN chat_messages m ON c.id = m.conversationId " +
            "WHERE c.title LIKE '%' || :query || '%' OR m.content LIKE '%' || :query || '%' " +
            "ORDER BY c.isPinned DESC, c.updatedAtMillis DESC"
      )
    suspend fun searchConversationsSync(query: String): List<ConversationEntity>

    @Query("SELECT * FROM conversations WHERE id = :id LIMIT 1")
    suspend fun getConversationById(id: Long): ConversationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertConversation(conversation: ConversationEntity): Long

    @Update
    suspend fun updateConversation(conversation: ConversationEntity)

    @Query("UPDATE conversations SET modelName = :modelName WHERE providerId = :providerId")
    suspend fun syncConversationModelNames(providerId: Long, modelName: String)

    @Query("DELETE FROM conversations WHERE id = :id")
    suspend fun deleteConversationById(id: Long)

    @Query("SELECT * FROM chat_messages WHERE conversationId = :conversationId ORDER BY timestampMillis ASC, id ASC")
    fun observeMessages(conversationId: Long): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE conversationId = :conversationId ORDER BY timestampMillis ASC, id ASC")
    suspend fun getMessagesSync(conversationId: Long): List<ChatMessageEntity>

    @Query("SELECT * FROM chat_messages WHERE id = :id LIMIT 1")
    suspend fun getMessageById(id: Long): ChatMessageEntity?

    @Query("SELECT * FROM chat_messages WHERE content LIKE '%' || :query || '%' ORDER BY timestampMillis DESC LIMIT 60")
    suspend fun searchMessagesByContentSync(query: String): List<ChatMessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: ChatMessageEntity): Long

    @Update
    suspend fun updateMessage(message: ChatMessageEntity)

    @Query("DELETE FROM chat_messages WHERE conversationId = :conversationId")
    suspend fun deleteMessagesForConversation(conversationId: Long)

    @Query(
        "DELETE FROM chat_messages WHERE conversationId = :conversationId " +
            "AND (timestampMillis > :fromTimestampMillis OR (timestampMillis = :fromTimestampMillis AND id > :afterId))"
    )
    suspend fun deleteMessagesStrictlyAfter(
        conversationId: Long,
        fromTimestampMillis: Long,
        afterId: Long
    )

    @Transaction
    suspend fun insertMessageAndTouchConversation(
        message: ChatMessageEntity,
        nowMillis: Long = System.currentTimeMillis()
    ): Long {
        val id = insertMessage(message)
        getConversationById(message.conversationId)?.let { conv ->
            updateConversation(conv.copy(updatedAtMillis = nowMillis))
        }
        return id
    }

    @Transaction
    suspend fun clearConversationMessagesAtomic(
        conversationId: Long,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        deleteMessagesForConversation(conversationId)
        getConversationById(conversationId)?.let { conv ->
            updateConversation(conv.copy(updatedAtMillis = nowMillis))
        }
    }

    @Transaction
    suspend fun editUserMessageAndTrimFollowingAtomic(
        conversationId: Long,
        messageId: Long,
        newContent: String,
        nowMillis: Long = System.currentTimeMillis()
    ): ChatMessageEntity? {
        val target = getMessageById(messageId) ?: return null
        if (target.conversationId != conversationId) return null
        val updated = target.copy(content = newContent.trim())
        updateMessage(updated)
        deleteMessagesStrictlyAfter(
            conversationId = conversationId,
            fromTimestampMillis = target.timestampMillis,
            afterId = target.id
        )
        getConversationById(conversationId)?.let { conv ->
            updateConversation(conv.copy(updatedAtMillis = nowMillis))
        }
        return updated
    }

    // Research
    @Query("SELECT * FROM research_items ORDER BY isSaved DESC, createdAtMillis DESC")
    fun observeResearchItems(): Flow<List<ResearchItemEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertResearchItem(item: ResearchItemEntity): Long

    @Update
    suspend fun updateResearchItem(item: ResearchItemEntity)

    @Query("DELETE FROM research_items WHERE id = :id")
    suspend fun deleteResearchItemById(id: Long)

    // Autonomous Agent Audit Log
    @Query("SELECT * FROM action_audit_logs ORDER BY timestampMillis DESC")
    fun observeAuditLogs(): Flow<List<ActionAuditEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAuditLog(log: ActionAuditEntity): Long

    @Update
    suspend fun updateAuditLog(log: ActionAuditEntity)

    @Query("DELETE FROM action_audit_logs")
    suspend fun clearAuditLogs()

    // AI Provider Configs
    @Query("SELECT * FROM ai_provider_configs ORDER BY isDefault DESC, priorityOrder ASC, id ASC")
    fun observeAiProviders(): Flow<List<AiProviderConfigEntity>>

    @Query("SELECT * FROM ai_provider_configs ORDER BY isDefault DESC, priorityOrder ASC, id ASC")
    suspend fun getAiProvidersSync(): List<AiProviderConfigEntity>

    @Query("SELECT * FROM ai_provider_configs WHERE id = :id LIMIT 1")
    suspend fun getAiProviderById(id: Long): AiProviderConfigEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAiProvider(provider: AiProviderConfigEntity): Long

    @Update
    suspend fun updateAiProvider(provider: AiProviderConfigEntity)

    @Query("UPDATE ai_provider_configs SET isDefault = 0")
    suspend fun clearDefaultAiProvider()

    @Transaction
    suspend fun setDefaultAiProviderAtomic(id: Long) {
        val target = getAiProviderById(id) ?: return
        clearDefaultAiProvider()
        updateAiProvider(target.copy(isDefault = true, enabled = true))
    }

    @Query("UPDATE ai_provider_configs SET priorityOrder = :priorityOrder WHERE id = :id")
    suspend fun updateProviderPriorityOrder(id: Long, priorityOrder: Int)

    @Query(
        "UPDATE ai_provider_configs " +
            "SET requestsToday = CASE WHEN lastResetEpochDay = :today THEN requestsToday + 1 ELSE 1 END, " +
            "lastResetEpochDay = :today " +
            "WHERE id = :id"
    )
    suspend fun incrementProviderUsageAtomic(id: Long, today: Long)

    @Query("UPDATE ai_provider_configs SET lastLatencyMs = :latencyMs WHERE id = :id")
    suspend fun recordProviderSuccessLatency(id: Long, latencyMs: Long)

    @Query(
        "UPDATE ai_provider_configs " +
            "SET errorCount = errorCount + 1, lastLatencyMs = :latencyMs, lastErrorMessage = :errorMessage, lastErrorAtMillis = :errorAtMillis " +
            "WHERE id = :id"
    )
    suspend fun recordProviderFailure(id: Long, latencyMs: Long, errorMessage: String, errorAtMillis: Long)

    @Query("DELETE FROM ai_provider_configs WHERE id = :id")
    suspend fun deleteAiProviderById(id: Long)

    // Automation Rules & Logs
    @Query("SELECT * FROM automation_rules ORDER BY isEnabled DESC, id DESC")
    fun observeAutomationRules(): Flow<List<AutomationRuleEntity>>

    @Query("SELECT * FROM automation_rules")
    suspend fun getAutomationRulesSync(): List<AutomationRuleEntity>

    @Query("SELECT * FROM automation_rules WHERE id = :id LIMIT 1")
    suspend fun getAutomationRuleById(id: Long): AutomationRuleEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAutomationRule(rule: AutomationRuleEntity): Long

    @Update
    suspend fun updateAutomationRule(rule: AutomationRuleEntity)

    @Query("DELETE FROM automation_rules WHERE id = :id")
    suspend fun deleteAutomationRuleById(id: Long)

    @Query("UPDATE automation_rules SET isEnabled = 0")
    suspend fun disableAllAutomationRules()

    @Query("SELECT * FROM automation_run_logs ORDER BY startedAtMillis DESC LIMIT 100")
    fun observeAutomationRunLogs(): Flow<List<AutomationRunLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAutomationRunLog(log: AutomationRunLogEntity): Long

    @Query("DELETE FROM automation_run_logs")
    suspend fun clearAutomationRunLogs()

    // Privacy Access Logs
    @Query("SELECT * FROM privacy_access_logs ORDER BY timestampMillis DESC LIMIT 120")
    fun observePrivacyLogs(): Flow<List<PrivacyAccessLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPrivacyLog(log: PrivacyAccessLogEntity): Long

    @Query("DELETE FROM privacy_access_logs")
    suspend fun clearPrivacyLogs()

    // Knowledge Documents
    @Query("SELECT * FROM knowledge_documents ORDER BY importedAtMillis DESC")
    fun observeKnowledgeDocuments(): Flow<List<KnowledgeDocumentEntity>>

    @Query("SELECT * FROM knowledge_documents")
    suspend fun getKnowledgeDocumentsSync(): List<KnowledgeDocumentEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertKnowledgeDocument(doc: KnowledgeDocumentEntity): Long

    @Update
    suspend fun updateKnowledgeDocument(doc: KnowledgeDocumentEntity)

    @Query("DELETE FROM knowledge_documents WHERE id = :id")
    suspend fun deleteKnowledgeDocumentById(id: Long)

    // External Integrations
    @Query("SELECT * FROM external_integrations ORDER BY id ASC")
    fun observeExternalIntegrations(): Flow<List<ExternalIntegrationEntity>>

    @Query("SELECT * FROM external_integrations")
    suspend fun getExternalIntegrationsSync(): List<ExternalIntegrationEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertExternalIntegration(integration: ExternalIntegrationEntity): Long

    @Update
    suspend fun updateExternalIntegration(integration: ExternalIntegrationEntity)

    @Query("DELETE FROM external_integrations WHERE id = :id")
    suspend fun deleteExternalIntegrationById(id: Long)

    // Offline Message Queue
    @Query("SELECT * FROM queued_messages ORDER BY scheduledAtMillis ASC, id DESC")
    fun observeQueuedMessages(): Flow<List<QueuedMessageEntity>>

    @Query("SELECT * FROM queued_messages ORDER BY scheduledAtMillis ASC, id DESC")
    suspend fun getQueuedMessagesSync(): List<QueuedMessageEntity>

    @Query("SELECT * FROM queued_messages WHERE id = :id LIMIT 1")
    suspend fun getQueuedMessageById(id: Long): QueuedMessageEntity?

    @Query("SELECT * FROM queued_messages WHERE idempotencyKey = :key LIMIT 1")
    suspend fun getQueuedMessageByIdempotencyKey(key: String): QueuedMessageEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertQueuedMessage(msg: QueuedMessageEntity): Long

    @Update
    suspend fun updateQueuedMessage(msg: QueuedMessageEntity)

    @Query("UPDATE queued_messages SET status = 'PROCESSING', updatedAtMillis = :nowMillis WHERE id = :id AND status IN (:eligibleStatuses)")
    suspend fun claimQueuedMessageForProcessing(id: Long, nowMillis: Long, eligibleStatuses: List<String>): Int

    @Query("DELETE FROM queued_messages WHERE id = :id")
    suspend fun deleteQueuedMessageById(id: Long)

    // Dynamic Pages (Level A)
    @Query("SELECT * FROM dynamic_pages ORDER BY updatedAtMillis DESC")
    fun observeDynamicPages(): Flow<List<DynamicPageEntity>>

    @Query("SELECT * FROM dynamic_pages ORDER BY updatedAtMillis DESC")
    suspend fun getDynamicPagesSync(): List<DynamicPageEntity>

    @Query("SELECT * FROM dynamic_pages WHERE id = :id LIMIT 1")
    suspend fun getDynamicPageById(id: Long): DynamicPageEntity?

    @Query("SELECT * FROM dynamic_pages WHERE slug = :slug LIMIT 1")
    suspend fun getDynamicPageBySlug(slug: String): DynamicPageEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDynamicPage(page: DynamicPageEntity): Long

    @Update
    suspend fun updateDynamicPage(page: DynamicPageEntity)

    @Query("DELETE FROM dynamic_pages WHERE id = :id")
    suspend fun deleteDynamicPageById(id: Long)

    @Query("SELECT * FROM dynamic_page_records WHERE pageId = :pageId ORDER BY updatedAtMillis DESC")
    fun observeDynamicPageRecords(pageId: Long): Flow<List<DynamicPageRecordEntity>>

    @Query("SELECT * FROM dynamic_page_records ORDER BY updatedAtMillis DESC")
    suspend fun getAllDynamicPageRecordsSync(): List<DynamicPageRecordEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDynamicPageRecord(record: DynamicPageRecordEntity): Long

    @Update
    suspend fun updateDynamicPageRecord(record: DynamicPageRecordEntity)

    @Query("DELETE FROM dynamic_page_records WHERE id = :id")
    suspend fun deleteDynamicPageRecordById(id: Long)

    // Permission Policies (4-tier authorization center)
    @Query("SELECT * FROM permission_policies ORDER BY tier ASC, scopeKey ASC")
    fun observePermissionPolicies(): Flow<List<PermissionPolicyEntity>>

    @Query("SELECT * FROM permission_policies ORDER BY tier ASC, scopeKey ASC")
    suspend fun getPermissionPoliciesSync(): List<PermissionPolicyEntity>

    @Query("SELECT * FROM permission_policies WHERE scopeKey = :scopeKey LIMIT 1")
    suspend fun getPermissionPolicy(scopeKey: String): PermissionPolicyEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPermissionPolicy(policy: PermissionPolicyEntity): Long

    // Agent Tool Configurations & Execution Telemetry
    @Query("SELECT * FROM tool_configs ORDER BY toolName ASC")
    fun observeToolConfigs(): Flow<List<ToolConfigEntity>>

    @Query("SELECT * FROM tool_configs ORDER BY toolName ASC")
    suspend fun getToolConfigsSync(): List<ToolConfigEntity>

    @Query("SELECT * FROM tool_configs WHERE toolName = :toolName LIMIT 1")
    suspend fun getToolConfig(toolName: String): ToolConfigEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertToolConfig(config: ToolConfigEntity)

    // Local LLM Models
    @Query("SELECT * FROM local_llm_models ORDER BY isSelected DESC, minRamGb ASC, displayName ASC")
    fun observeLocalModels(): Flow<List<LocalModelEntity>>

    @Query("SELECT * FROM local_llm_models ORDER BY isSelected DESC, minRamGb ASC, displayName ASC")
    suspend fun getLocalModelsSync(): List<LocalModelEntity>

    @Query("SELECT * FROM local_llm_models WHERE id = :id LIMIT 1")
    suspend fun getLocalModelById(id: String): LocalModelEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLocalModel(model: LocalModelEntity)

    @Query("UPDATE local_llm_models SET isSelected = CASE WHEN id = :id THEN 1 ELSE 0 END")
    suspend fun selectLocalModelExclusive(id: String)

    @Query("DELETE FROM local_llm_models WHERE id = :id")
    suspend fun deleteLocalModelById(id: String)

    // Generated Images (Image Studio)
    @Query("SELECT * FROM generated_images ORDER BY createdAtMillis DESC")
    fun observeGeneratedImages(): Flow<List<GeneratedImageEntity>>

    @Query("SELECT * FROM generated_images ORDER BY createdAtMillis DESC")
    suspend fun getGeneratedImagesSync(): List<GeneratedImageEntity>

    @Query("SELECT * FROM generated_images WHERE id = :id LIMIT 1")
    suspend fun getGeneratedImageById(id: Long): GeneratedImageEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertGeneratedImage(image: GeneratedImageEntity): Long

    @Update
    suspend fun updateGeneratedImage(image: GeneratedImageEntity)

    @Query("DELETE FROM generated_images WHERE id = :id")
    suspend fun deleteGeneratedImageById(id: Long)

    // Focus Attempt Logs
    @Query("SELECT * FROM focus_attempt_logs ORDER BY timestampMillis DESC LIMIT 200")
    fun observeFocusAttemptLogs(): Flow<List<FocusAttemptLogEntity>>

    @Query("SELECT * FROM focus_attempt_logs ORDER BY timestampMillis DESC LIMIT 200")
    suspend fun getFocusAttemptLogsSync(): List<FocusAttemptLogEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFocusAttemptLog(log: FocusAttemptLogEntity): Long

    @Query("DELETE FROM focus_attempt_logs")
    suspend fun clearFocusAttemptLogs()

    // Exam Plans
    @Query("SELECT * FROM exam_plans ORDER BY isActive DESC, examEpochDay ASC, updatedAtMillis DESC")
    fun observeExamPlans(): Flow<List<ExamPlanEntity>>

    @Query("SELECT * FROM exam_plans ORDER BY isActive DESC, examEpochDay ASC, updatedAtMillis DESC")
    suspend fun getExamPlansSync(): List<ExamPlanEntity>

    @Query("SELECT * FROM exam_plans WHERE id = :id LIMIT 1")
    suspend fun getExamPlanById(id: Long): ExamPlanEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertExamPlan(plan: ExamPlanEntity): Long

    @Query("DELETE FROM exam_plans WHERE id = :id")
    suspend fun deleteExamPlanById(id: Long)

    // Multi-Account Google Workspace Accounts
    @Query("SELECT * FROM google_accounts ORDER BY isDefault DESC, createdAtMillis ASC")
    fun observeGoogleAccounts(): Flow<List<GoogleAccountEntity>>

    @Query("SELECT * FROM google_accounts ORDER BY isDefault DESC, createdAtMillis ASC")
    suspend fun getGoogleAccountsSync(): List<GoogleAccountEntity>

    @Query("SELECT * FROM google_accounts WHERE accountKey = :accountKey LIMIT 1")
    suspend fun getGoogleAccountByKey(accountKey: String): GoogleAccountEntity?

    @Query("SELECT * FROM google_accounts WHERE LOWER(email) = LOWER(:email) LIMIT 1")
    suspend fun getGoogleAccountByEmail(email: String): GoogleAccountEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertGoogleAccount(account: GoogleAccountEntity)

    @Query("UPDATE google_accounts SET isDefault = CASE WHEN accountKey = :accountKey THEN 1 ELSE 0 END")
    suspend fun setDefaultGoogleAccountExclusive(accountKey: String)

    @Query("DELETE FROM google_accounts WHERE accountKey = :accountKey")
    suspend fun deleteGoogleAccountByKey(accountKey: String)

    // Cloud-First Drive File Metadata
    @Query("SELECT * FROM cloud_file_metadata ORDER BY updatedAtMillis DESC")
    fun observeCloudFiles(): Flow<List<CloudFileMetadataEntity>>

    @Query("SELECT * FROM cloud_file_metadata WHERE accountKey = :accountKey ORDER BY updatedAtMillis DESC")
    suspend fun getCloudFilesForAccountSync(accountKey: String): List<CloudFileMetadataEntity>

    @Query("SELECT * FROM cloud_file_metadata WHERE accountKey = :accountKey AND driveFileId = :driveFileId LIMIT 1")
    suspend fun getCloudFileByDriveId(accountKey: String, driveFileId: String): CloudFileMetadataEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCloudFile(file: CloudFileMetadataEntity): Long

    @Query("DELETE FROM cloud_file_metadata WHERE accountKey = :accountKey")
    suspend fun deleteCloudFilesForAccount(accountKey: String)

    @Query("DELETE FROM cloud_file_metadata WHERE id = :id")
    suspend fun deleteCloudFileById(id: Long)

    // Encrypted Cloud Backup Records
    @Query("SELECT * FROM backup_records ORDER BY createdAtMillis DESC")
    fun observeBackupRecords(): Flow<List<BackupRecordEntity>>

    @Query("SELECT * FROM backup_records ORDER BY createdAtMillis DESC")
    suspend fun getBackupRecordsSync(): List<BackupRecordEntity>

    @Query("SELECT * FROM backup_records WHERE accountKey = :accountKey AND status = 'COMPLETED' ORDER BY createdAtMillis DESC")
    suspend fun getCompletedBackupsForAccount(accountKey: String): List<BackupRecordEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBackupRecord(record: BackupRecordEntity): Long

    @Query("DELETE FROM backup_records WHERE id = :id")
    suspend fun deleteBackupRecordById(id: Long)
}
