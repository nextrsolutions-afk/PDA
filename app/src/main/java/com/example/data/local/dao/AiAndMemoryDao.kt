package com.example.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.example.data.local.entity.ActionAuditEntity
import com.example.data.local.entity.AiProviderConfigEntity
import com.example.data.local.entity.AutomationRuleEntity
import com.example.data.local.entity.AutomationRunLogEntity
import com.example.data.local.entity.ChatMessageEntity
import com.example.data.local.entity.ConversationEntity
import com.example.data.local.entity.ExternalIntegrationEntity
import com.example.data.local.entity.KnowledgeDocumentEntity
import com.example.data.local.entity.MemoryEntity
import com.example.data.local.entity.PrivacyAccessLogEntity
import com.example.data.local.entity.ResearchItemEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface AiAndMemoryDao {
    // Personal Memory (separate from chat history)
    @Query("SELECT * FROM personal_memories ORDER BY updatedAtMillis DESC")
    fun observeMemories(): Flow<List<MemoryEntity>>

    @Query("SELECT * FROM personal_memories WHERE userApproved = 1 ORDER BY updatedAtMillis DESC")
    suspend fun getApprovedMemoriesSync(): List<MemoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMemory(memory: MemoryEntity): Long

    @Update
    suspend fun updateMemory(memory: MemoryEntity)

    @Query("DELETE FROM personal_memories WHERE id = :id")
    suspend fun deleteMemoryById(id: Long)

    @Query("DELETE FROM personal_memories")
    suspend fun clearAllMemories()

    // Conversations
    @Query("SELECT * FROM conversations ORDER BY updatedAtMillis DESC")
    fun observeConversations(): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE id = :id LIMIT 1")
    suspend fun getConversationById(id: Long): ConversationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertConversation(conversation: ConversationEntity): Long

    @Update
    suspend fun updateConversation(conversation: ConversationEntity)

    @Query("DELETE FROM conversations WHERE id = :id")
    suspend fun deleteConversationById(id: Long)

    @Query("SELECT * FROM chat_messages WHERE conversationId = :conversationId ORDER BY timestampMillis ASC, id ASC")
    fun observeMessages(conversationId: Long): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE conversationId = :conversationId ORDER BY timestampMillis ASC, id ASC")
    suspend fun getMessagesSync(conversationId: Long): List<ChatMessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: ChatMessageEntity): Long

    @Update
    suspend fun updateMessage(message: ChatMessageEntity)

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
    @Query("SELECT * FROM ai_provider_configs ORDER BY isDefault DESC, id ASC")
    fun observeAiProviders(): Flow<List<AiProviderConfigEntity>>

    @Query("SELECT * FROM ai_provider_configs ORDER BY isDefault DESC, id ASC")
    suspend fun getAiProvidersSync(): List<AiProviderConfigEntity>

    @Query("SELECT * FROM ai_provider_configs WHERE id = :id LIMIT 1")
    suspend fun getAiProviderById(id: Long): AiProviderConfigEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAiProvider(provider: AiProviderConfigEntity): Long

    @Update
    suspend fun updateAiProvider(provider: AiProviderConfigEntity)

    @Query("UPDATE ai_provider_configs SET isDefault = 0")
    suspend fun clearDefaultAiProvider()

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
}
