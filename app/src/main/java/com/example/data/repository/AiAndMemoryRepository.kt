package com.example.data.repository

import com.example.data.local.dao.AiAndMemoryDao
import com.example.data.local.entity.ActionAuditEntity
import com.example.data.local.entity.AgentActionStatus
import com.example.data.local.entity.AiAuthMethod
import com.example.data.local.entity.AiProviderConfigEntity
import com.example.data.local.entity.AiProviderKind
import com.example.data.local.entity.AiRequestFormat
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
import java.time.LocalDate

class AiAndMemoryRepository(private val dao: AiAndMemoryDao) {
    val memories: Flow<List<MemoryEntity>> = dao.observeMemories()
    val conversations: Flow<List<ConversationEntity>> = dao.observeConversations()
    val researchItems: Flow<List<ResearchItemEntity>> = dao.observeResearchItems()
    val auditLogs: Flow<List<ActionAuditEntity>> = dao.observeAuditLogs()
    val aiProviders: Flow<List<AiProviderConfigEntity>> = dao.observeAiProviders()
    val automationRules: Flow<List<AutomationRuleEntity>> = dao.observeAutomationRules()
    val automationRunLogs: Flow<List<AutomationRunLogEntity>> = dao.observeAutomationRunLogs()
    val privacyAccessLogs: Flow<List<PrivacyAccessLogEntity>> = dao.observePrivacyLogs()
    val knowledgeDocuments: Flow<List<KnowledgeDocumentEntity>> = dao.observeKnowledgeDocuments()
    val externalIntegrations: Flow<List<ExternalIntegrationEntity>> = dao.observeExternalIntegrations()

    // Personal Memory (strictly separate from chat history)
    suspend fun getApprovedMemories(): List<MemoryEntity> = dao.getApprovedMemoriesSync()

    suspend fun saveMemory(memory: MemoryEntity): Long =
        dao.insertMemory(memory.copy(updatedAtMillis = System.currentTimeMillis()))

    suspend fun deleteMemory(id: Long) = dao.deleteMemoryById(id)

    suspend fun clearMemories() = dao.clearAllMemories()

    // Conversations & Chat History
    fun observeMessages(conversationId: Long): Flow<List<ChatMessageEntity>> =
        dao.observeMessages(conversationId)

    suspend fun getMessages(conversationId: Long): List<ChatMessageEntity> =
        dao.getMessagesSync(conversationId)

    suspend fun createConversation(title: String, languageCode: String): Long {
        val now = System.currentTimeMillis()
        return dao.insertConversation(
            ConversationEntity(
                title = title.ifBlank { "New Conversation" },
                languageCode = languageCode,
                createdAtMillis = now,
                updatedAtMillis = now
            )
        )
    }

    suspend fun renameConversation(id: Long, newTitle: String) {
        val existing = dao.getConversationById(id) ?: return
        if (newTitle.isBlank()) return
        dao.updateConversation(existing.copy(title = newTitle.trim(), updatedAtMillis = System.currentTimeMillis()))
    }

    suspend fun deleteConversation(id: Long) = dao.deleteConversationById(id)

    suspend fun addMessage(message: ChatMessageEntity): Long {
        val id = dao.insertMessage(message)
        dao.getConversationById(message.conversationId)?.let { conv ->
            dao.updateConversation(conv.copy(updatedAtMillis = System.currentTimeMillis()))
        }
        return id
    }

    suspend fun updateMessage(message: ChatMessageEntity) = dao.updateMessage(message)

    // Research
    suspend fun saveResearchItem(item: ResearchItemEntity): Long = dao.insertResearchItem(item)
    suspend fun toggleResearchSaved(item: ResearchItemEntity) =
        dao.updateResearchItem(item.copy(isSaved = !item.isSaved))
    suspend fun deleteResearchItem(id: Long) = dao.deleteResearchItemById(id)

    // Autonomous Agent Audit Log
    suspend fun recordAuditEntry(
        toolName: String,
        plannedSummary: String,
        parametersJson: String,
        status: AgentActionStatus,
        resultSummary: String = ""
    ): Long = dao.insertAuditLog(
        ActionAuditEntity(
            toolName = toolName,
            plannedSummary = plannedSummary,
            parametersJson = parametersJson,
            status = status.name,
            resultSummary = resultSummary
        )
    )

    suspend fun updateAuditStatus(
        auditId: Long,
        toolName: String,
        plannedSummary: String,
        parametersJson: String,
        status: AgentActionStatus,
        resultSummary: String
    ) {
        dao.updateAuditLog(
            ActionAuditEntity(
                id = auditId,
                toolName = toolName,
                plannedSummary = plannedSummary,
                parametersJson = parametersJson,
                status = status.name,
                resultSummary = resultSummary
            )
        )
    }

    suspend fun clearAuditLogs() = dao.clearAuditLogs()

    // AI Providers
    suspend fun ensureDefaultAiProvider(): List<AiProviderConfigEntity> {
        val existing = dao.getAiProvidersSync()
        if (existing.isNotEmpty()) return existing
        dao.insertAiProvider(
            AiProviderConfigEntity(
                name = "Firebase Gemini (Built-in)",
                providerType = AiProviderKind.FIREBASE_GEMINI.name,
                baseUrl = "https://firebase.google.com",
                endpointPath = "",
                authMethod = AiAuthMethod.FIREBASE_APP_CHECK.name,
                authHeaderName = "",
                modelName = "gemini-4-hydrogen",
                requestFormat = AiRequestFormat.FIREBASE_AI_LOGIC.name,
                responseJsonPath = "",
                timeoutSeconds = 30,
                temperature = 0.7f,
                maxTokens = 4096,
                enabled = true,
                isDefault = true,
                apiKeySlot = ""
            )
        )
        return dao.getAiProvidersSync()
    }

    suspend fun getAiProvidersSync(): List<AiProviderConfigEntity> = ensureDefaultAiProvider()

    suspend fun getAiProviderById(id: Long): AiProviderConfigEntity? = dao.getAiProviderById(id)

    suspend fun saveAiProvider(provider: AiProviderConfigEntity): Long {
        if (provider.isDefault) {
            dao.clearDefaultAiProvider()
        }
        return dao.insertAiProvider(provider)
    }

    suspend fun setDefaultAiProvider(id: Long) {
        val target = dao.getAiProviderById(id) ?: return
        dao.clearDefaultAiProvider()
        dao.updateAiProvider(target.copy(isDefault = true, enabled = true))
    }

    suspend fun deleteAiProvider(id: Long) = dao.deleteAiProviderById(id)

    suspend fun incrementProviderUsage(provider: AiProviderConfigEntity) {
        val today = LocalDate.now().toEpochDay()
        val nextCount = if (provider.lastResetEpochDay == today) provider.requestsToday + 1 else 1
        dao.updateAiProvider(
            provider.copy(
                requestsToday = nextCount,
                lastResetEpochDay = today
            )
        )
    }

    suspend fun updateProviderTestResult(id: Long, status: String, message: String) {
        val existing = dao.getAiProviderById(id) ?: return
        dao.updateAiProvider(
            existing.copy(
                lastTestStatus = status,
                lastTestMessage = message.take(300),
                lastTestedAtMillis = System.currentTimeMillis()
            )
        )
    }

    // Automation Rules & Logs
    suspend fun getAutomationRulesSync(): List<AutomationRuleEntity> = dao.getAutomationRulesSync()
    suspend fun getAutomationRuleById(id: Long): AutomationRuleEntity? = dao.getAutomationRuleById(id)
    suspend fun saveAutomationRule(rule: AutomationRuleEntity): Long = dao.insertAutomationRule(rule)
    suspend fun updateAutomationRule(rule: AutomationRuleEntity) = dao.updateAutomationRule(rule)
    suspend fun deleteAutomationRule(id: Long) = dao.deleteAutomationRuleById(id)
    suspend fun disableAllAutomationRules() = dao.disableAllAutomationRules()
    suspend fun recordAutomationRun(log: AutomationRunLogEntity): Long = dao.insertAutomationRunLog(log)
    suspend fun clearAutomationLogs() = dao.clearAutomationRunLogs()

    // Privacy Logs
    suspend fun logPrivacyAccess(
        category: String,
        actor: String,
        detail: String,
        allowed: Boolean
    ) {
        dao.insertPrivacyLog(
            PrivacyAccessLogEntity(
                category = category,
                actor = actor,
                detail = detail.take(240),
                allowed = allowed
            )
        )
    }

    suspend fun clearPrivacyLogs() = dao.clearPrivacyLogs()

    // Knowledge Documents
    suspend fun getKnowledgeDocumentsSync(): List<KnowledgeDocumentEntity> = dao.getKnowledgeDocumentsSync()
    suspend fun saveKnowledgeDocument(doc: KnowledgeDocumentEntity): Long = dao.insertKnowledgeDocument(doc)
    suspend fun updateKnowledgeDocument(doc: KnowledgeDocumentEntity) = dao.updateKnowledgeDocument(doc)
    suspend fun deleteKnowledgeDocument(id: Long) = dao.deleteKnowledgeDocumentById(id)

    // External Integrations
    suspend fun getExternalIntegrationsSync(): List<ExternalIntegrationEntity> = dao.getExternalIntegrationsSync()
    suspend fun saveExternalIntegration(integration: ExternalIntegrationEntity): Long =
        dao.insertExternalIntegration(integration)
    suspend fun deleteExternalIntegration(id: Long) = dao.deleteExternalIntegrationById(id)
}
