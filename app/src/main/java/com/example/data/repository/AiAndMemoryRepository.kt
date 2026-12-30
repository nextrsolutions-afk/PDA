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
import com.example.data.local.entity.PermissionTier
import com.example.data.local.entity.PrivacyAccessLogEntity
import com.example.data.local.entity.QueuedMessageEntity
import com.example.data.local.entity.ResearchItemEntity
import com.example.data.local.entity.ToolConfigEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate

class AiAndMemoryRepository(private val dao: AiAndMemoryDao) {
    private val defaultProviderMutex = Mutex()
    val memories: Flow<List<MemoryEntity>> = dao.observeMemories()
    val conversations: Flow<List<ConversationEntity>> = dao.observeConversations()
    val archivedConversations: Flow<List<ConversationEntity>> = dao.observeArchivedConversations()
    val allConversations: Flow<List<ConversationEntity>> = dao.observeAllConversations()
    val researchItems: Flow<List<ResearchItemEntity>> = dao.observeResearchItems()
    val auditLogs: Flow<List<ActionAuditEntity>> = dao.observeAuditLogs()
    val aiProviders: Flow<List<AiProviderConfigEntity>> = dao.observeAiProviders()
    val automationRules: Flow<List<AutomationRuleEntity>> = dao.observeAutomationRules()
    val automationRunLogs: Flow<List<AutomationRunLogEntity>> = dao.observeAutomationRunLogs()
    val privacyAccessLogs: Flow<List<PrivacyAccessLogEntity>> = dao.observePrivacyLogs()
    val knowledgeDocuments: Flow<List<KnowledgeDocumentEntity>> = dao.observeKnowledgeDocuments()
    val externalIntegrations: Flow<List<ExternalIntegrationEntity>> = dao.observeExternalIntegrations()
    val queuedMessages: Flow<List<QueuedMessageEntity>> = dao.observeQueuedMessages()
    val dynamicPages: Flow<List<DynamicPageEntity>> = dao.observeDynamicPages()
    val permissionPolicies: Flow<List<PermissionPolicyEntity>> = dao.observePermissionPolicies()
    val toolConfigs: Flow<List<ToolConfigEntity>> = dao.observeToolConfigs()
    val localModels: Flow<List<LocalModelEntity>> = dao.observeLocalModels()
    val generatedImages: Flow<List<GeneratedImageEntity>> = dao.observeGeneratedImages()
    val focusAttemptLogs: Flow<List<FocusAttemptLogEntity>> = dao.observeFocusAttemptLogs()
    val examPlans: Flow<List<ExamPlanEntity>> = dao.observeExamPlans()
    val googleAccounts: Flow<List<GoogleAccountEntity>> = dao.observeGoogleAccounts()
    val cloudFiles: Flow<List<CloudFileMetadataEntity>> = dao.observeCloudFiles()
    val backupRecords: Flow<List<BackupRecordEntity>> = dao.observeBackupRecords()

    // Personal Memory (strictly separate from chat history)
    suspend fun getApprovedMemories(): List<MemoryEntity> = dao.getApprovedMemoriesSync()

    suspend fun getMemoryById(id: Long): MemoryEntity? = dao.getMemoryById(id)

    suspend fun saveMemory(memory: MemoryEntity): Long {
        val updated = memory.copy(updatedAtMillis = System.currentTimeMillis())
        return if (memory.id > 0L && dao.getMemoryById(memory.id) != null) {
            dao.updateMemory(updated)
            memory.id
        } else {
            dao.insertMemory(updated)
        }
    }

    suspend fun deleteMemory(id: Long) = dao.deleteMemoryById(id)

    suspend fun clearMemories() = dao.clearAllMemories()

    // Conversations & Chat History
    fun observeMessages(conversationId: Long): Flow<List<ChatMessageEntity>> =
        dao.observeMessages(conversationId)

    suspend fun getMessages(conversationId: Long): List<ChatMessageEntity> =
        dao.getMessagesSync(conversationId)

    suspend fun getConversationById(id: Long): ConversationEntity? = dao.getConversationById(id)

    suspend fun createConversation(
        title: String,
        languageCode: String,
        providerId: Long? = null,
        modelName: String = ""
    ): Long {
        val now = System.currentTimeMillis()
        return dao.insertConversation(
            ConversationEntity(
                title = title.ifBlank { "New Conversation" },
                languageCode = languageCode,
                providerId = providerId,
                modelName = modelName,
                isArchived = false,
                createdAtMillis = now,
                updatedAtMillis = now
            )
        )
    }

    suspend fun updateConversationProvider(conversationId: Long, providerId: Long?, modelName: String) {
        val existing = dao.getConversationById(conversationId) ?: return
        dao.updateConversation(
            existing.copy(
                providerId = providerId,
                modelName = modelName,
                updatedAtMillis = System.currentTimeMillis()
            )
        )
    }

    suspend fun setConversationArchived(conversationId: Long, archived: Boolean) {
        val existing = dao.getConversationById(conversationId) ?: return
        dao.updateConversation(
            existing.copy(
                isArchived = archived,
                updatedAtMillis = System.currentTimeMillis()
            )
        )
    }

    suspend fun setConversationPinned(conversationId: Long, pinned: Boolean) {
        val existing = dao.getConversationById(conversationId) ?: return
        dao.updateConversation(existing.copy(isPinned = pinned))
    }

    suspend fun renameConversation(id: Long, newTitle: String) {
        val existing = dao.getConversationById(id) ?: return
        if (newTitle.isBlank()) return
        dao.updateConversation(existing.copy(title = newTitle.trim(), updatedAtMillis = System.currentTimeMillis()))
    }

    suspend fun clearConversationMessages(conversationId: Long) {
        dao.deleteMessagesForConversation(conversationId)
        dao.getConversationById(conversationId)?.let { conv ->
            dao.updateConversation(conv.copy(updatedAtMillis = System.currentTimeMillis()))
        }
    }

    suspend fun deleteConversation(id: Long) = dao.deleteConversationById(id)

    suspend fun searchConversationsSync(query: String): List<ConversationEntity> {
        val clean = query.trim()
        return if (clean.isBlank()) emptyList() else dao.searchConversationsSync(clean)
    }

    suspend fun searchMessagesByContentSync(query: String): List<ChatMessageEntity> {
        val clean = query.trim()
        return if (clean.isBlank()) emptyList() else dao.searchMessagesByContentSync(clean)
    }

    suspend fun addMessage(message: ChatMessageEntity): Long {
        val id = dao.insertMessage(message)
        dao.getConversationById(message.conversationId)?.let { conv ->
            dao.updateConversation(conv.copy(updatedAtMillis = System.currentTimeMillis()))
        }
        return id
    }

    suspend fun updateMessage(message: ChatMessageEntity) = dao.updateMessage(message)

    suspend fun editUserMessageAndTrimFollowing(
        conversationId: Long,
        messageId: Long,
        newContent: String
    ): ChatMessageEntity? {
        val target = dao.getMessageById(messageId) ?: return null
        if (target.conversationId != conversationId) return null
        val updated = target.copy(content = newContent.trim())
        dao.updateMessage(updated)
        dao.deleteMessagesStrictlyAfter(
            conversationId = conversationId,
            fromTimestampMillis = target.timestampMillis,
            afterId = target.id
        )
        dao.getConversationById(conversationId)?.let { conv ->
            dao.updateConversation(conv.copy(updatedAtMillis = System.currentTimeMillis()))
        }
        return updated
    }

    suspend fun deleteMessagesAfter(conversationId: Long, message: ChatMessageEntity) {
        dao.deleteMessagesStrictlyAfter(
            conversationId = conversationId,
            fromTimestampMillis = message.timestampMillis,
            afterId = message.id
        )
    }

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
    suspend fun ensureDefaultAiProvider(): List<AiProviderConfigEntity> = defaultProviderMutex.withLock {
        val existing = dao.getAiProvidersSync()
        val hasGeminiRest = existing.any { it.providerType == AiProviderKind.GEMINI_REST.name }
        val legacyFirebaseProviders = existing.filter { it.providerType == AiProviderKind.FIREBASE_GEMINI.name }

        // Retire legacy Firebase AI rows without deleting user history or provider records.
        if (legacyFirebaseProviders.isNotEmpty()) {
            val legacyWasDefault = legacyFirebaseProviders.any { it.isDefault }
            val shouldPromoteGeminiRest = legacyWasDefault || existing.none {
                it.isDefault && it.providerType != AiProviderKind.FIREBASE_GEMINI.name
            }
            legacyFirebaseProviders.filter { it.isDefault || it.enabled }.forEach { legacy ->
                dao.updateAiProvider(legacy.copy(isDefault = false, enabled = false))
            }
            if (!hasGeminiRest) {
                dao.insertAiProvider(createGeminiRestPreset(isDefault = shouldPromoteGeminiRest))
            } else if (legacyWasDefault) {
                val replacement = existing.firstOrNull {
                    it.providerType == AiProviderKind.GEMINI_REST.name && it.enabled
                } ?: existing.firstOrNull { it.providerType == AiProviderKind.GEMINI_REST.name }
                if (replacement != null) {
                    dao.clearDefaultAiProvider()
                    dao.updateAiProvider(replacement.copy(isDefault = true))
                }
            }
            return@withLock dao.getAiProvidersSync()
        }

        if (existing.isNotEmpty()) return@withLock existing
        dao.insertAiProvider(createGeminiRestPreset(isDefault = true, enabled = true))
        dao.getAiProvidersSync()
    }

    private fun createGeminiRestPreset(
        isDefault: Boolean,
        enabled: Boolean = false
    ) = AiProviderConfigEntity(
        name = "Google Gemini REST (AI Studio)",
        providerType = AiProviderKind.GEMINI_REST.name,
        baseUrl = "https://generativelanguage.googleapis.com/v1beta",
        endpointPath = "",
        authMethod = AiAuthMethod.API_KEY_HEADER.name,
        authHeaderName = "x-goog-api-key",
        modelName = "gemini-4-hydrogen",
        requestFormat = AiRequestFormat.GEMINI_GENERATE_CONTENT.name,
        responseJsonPath = "candidates[0].content.parts[0].text",
        timeoutSeconds = 30,
        temperature = 0.7f,
        maxTokens = 4096,
        enabled = enabled,
        isDefault = isDefault,
        apiKeySlot = ""
    )

    suspend fun getAiProvidersSync(): List<AiProviderConfigEntity> = ensureDefaultAiProvider()

    /**
     * Repairs only untouched legacy gemini-2.5-flash default rows/paths cleanly in place
     * without destroying existing user data or overwriting user-selected custom models.
     */
    suspend fun repairUntouchedLegacyDefaults() {
        val existing = dao.getAiProvidersSync()
        existing.forEach { p ->
            val isGemini = p.providerType == AiProviderKind.GEMINI_REST.name ||
                p.providerType == AiProviderKind.FIREBASE_GEMINI.name
            if (isGemini && p.modelName.equals("gemini-2.5-flash", ignoreCase = true)) {
                val trimmedPath = p.endpointPath.trim()
                val isLegacyPath = p.providerType == AiProviderKind.FIREBASE_GEMINI.name ||
                    trimmedPath.isBlank() ||
                    trimmedPath == "/chat/completions" ||
                    trimmedPath.startsWith("/models/gemini-2.5-flash", ignoreCase = true) ||
                    trimmedPath.startsWith("models/gemini-2.5-flash", ignoreCase = true)
                if (isLegacyPath) {
                    dao.updateAiProvider(
                        p.copy(
                            modelName = "gemini-4-hydrogen",
                            endpointPath = if (trimmedPath.isNotBlank() && p.providerType == AiProviderKind.GEMINI_REST.name) {
                                ""
                            } else {
                                p.endpointPath
                            }
                        )
                    )
                }
            }
        }
    }

    suspend fun getAiProviderById(id: Long): AiProviderConfigEntity? = dao.getAiProviderById(id)

    suspend fun saveAiProvider(provider: AiProviderConfigEntity): Long {
        if (provider.isDefault) {
            dao.clearDefaultAiProvider()
        }
        val savedId = dao.insertAiProvider(provider)
        val effectiveId = if (provider.id > 0L) provider.id else savedId
        if (effectiveId > 0L && provider.modelName.isNotBlank()) {
            dao.syncConversationModelNames(effectiveId, provider.modelName)
        }
        return effectiveId
    }

    suspend fun setDefaultAiProvider(id: Long) {
        val target = dao.getAiProviderById(id) ?: return
        dao.clearDefaultAiProvider()
        dao.updateAiProvider(target.copy(isDefault = true, enabled = true))
    }

    suspend fun deleteAiProvider(id: Long) = dao.deleteAiProviderById(id)

    suspend fun incrementProviderUsage(provider: AiProviderConfigEntity) {
        val today = LocalDate.now().toEpochDay()
        if (provider.id > 0L) {
            dao.incrementProviderUsageAtomic(provider.id, today)
        }
    }

    suspend fun recordProviderSuccess(id: Long, latencyMs: Long) {
        if (id > 0L) {
            dao.recordProviderSuccessLatency(id, latencyMs.coerceAtLeast(0L))
        }
    }

    suspend fun recordProviderFailure(id: Long, latencyMs: Long, errorMessage: String) {
        if (id > 0L) {
            dao.recordProviderFailure(
                id = id,
                latencyMs = latencyMs.coerceAtLeast(0L),
                errorMessage = errorMessage.take(240),
                errorAtMillis = System.currentTimeMillis()
            )
        }
    }

    suspend fun reorderAiProviders(orderedIds: List<Long>) {
        orderedIds.forEachIndexed { index, id ->
            dao.updateProviderPriorityOrder(id, (index + 1) * 10)
        }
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
    suspend fun saveAutomationRule(rule: AutomationRuleEntity): Long =
        if (rule.id > 0L && dao.getAutomationRuleById(rule.id) != null) {
            dao.updateAutomationRule(rule)
            rule.id
        } else {
            dao.insertAutomationRule(rule)
        }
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

    // Offline Message Queue
    suspend fun getQueuedMessagesSync(): List<QueuedMessageEntity> = dao.getQueuedMessagesSync()
    suspend fun getQueuedMessageById(id: Long): QueuedMessageEntity? = dao.getQueuedMessageById(id)
    suspend fun enqueueMessage(message: QueuedMessageEntity): Long {
        val existing = dao.getQueuedMessageByIdempotencyKey(message.idempotencyKey)
        if (existing != null) return existing.id
        return dao.insertQueuedMessage(message)
    }
    suspend fun updateQueuedMessage(message: QueuedMessageEntity) =
        dao.updateQueuedMessage(message.copy(updatedAtMillis = System.currentTimeMillis()))
    suspend fun claimQueuedMessageForProcessing(id: Long, eligibleStatuses: List<String>): Boolean =
        dao.claimQueuedMessageForProcessing(id, System.currentTimeMillis(), eligibleStatuses) == 1
    suspend fun deleteQueuedMessage(id: Long) = dao.deleteQueuedMessageById(id)

    // Dynamic Pages (Level A)
    suspend fun getDynamicPagesSync(): List<DynamicPageEntity> = dao.getDynamicPagesSync()
    suspend fun getDynamicPageById(id: Long): DynamicPageEntity? = dao.getDynamicPageById(id)
    suspend fun getDynamicPageBySlug(slug: String): DynamicPageEntity? = dao.getDynamicPageBySlug(slug)
    suspend fun saveDynamicPage(page: DynamicPageEntity): Long {
        val now = System.currentTimeMillis()
        if (page.id > 0L && dao.getDynamicPageById(page.id) != null) {
            dao.updateDynamicPage(page.copy(updatedAtMillis = now))
            return page.id
        }
        val existingBySlug = dao.getDynamicPageBySlug(page.slug)
        if (existingBySlug != null) {
            dao.updateDynamicPage(
                page.copy(
                    id = existingBySlug.id,
                    createdAtMillis = existingBySlug.createdAtMillis,
                    updatedAtMillis = now
                )
            )
            return existingBySlug.id
        }
        return dao.insertDynamicPage(page.copy(updatedAtMillis = now))
    }
    suspend fun updateDynamicPage(page: DynamicPageEntity) =
        dao.updateDynamicPage(page.copy(updatedAtMillis = System.currentTimeMillis()))
    suspend fun deleteDynamicPage(id: Long) = dao.deleteDynamicPageById(id)
    fun observeDynamicPageRecords(pageId: Long): Flow<List<DynamicPageRecordEntity>> =
        dao.observeDynamicPageRecords(pageId)
    suspend fun saveDynamicPageRecord(record: DynamicPageRecordEntity): Long =
        dao.insertDynamicPageRecord(record.copy(updatedAtMillis = System.currentTimeMillis()))
    suspend fun updateDynamicPageRecord(record: DynamicPageRecordEntity) =
        dao.updateDynamicPageRecord(record.copy(updatedAtMillis = System.currentTimeMillis()))
    suspend fun deleteDynamicPageRecord(id: Long) = dao.deleteDynamicPageRecordById(id)

    // Permission Policies (4-tier authorization center)
    suspend fun ensureDefaultPermissionPolicies(): List<PermissionPolicyEntity> {
        val existing = dao.getPermissionPoliciesSync()
        val existingKeys = existing.map { it.scopeKey }.toSet()
        val defaults = listOf(
            PermissionPolicyEntity(
                scopeKey = "local_routine_ops",
                displayName = "Local Tasks, Notes & Preferences",
                tier = PermissionTier.LEVEL_1_LOCAL_ROUTINE.name,
                isGranted = true,
                allowAutonomous = true,
                description = "Create/edit local tasks, notes, reminders, and app preferences."
            ),
            PermissionPolicyEntity(
                scopeKey = "local_dynamic_pages",
                displayName = "Dynamic Pages & Records",
                tier = PermissionTier.LEVEL_1_LOCAL_ROUTINE.name,
                isGranted = true,
                allowAutonomous = true,
                description = "Create and update local schema-driven pages and records."
            ),
            PermissionPolicyEntity(
                scopeKey = "integration_read_sync",
                displayName = "Authorized Integrations (Read & Webhooks)",
                tier = PermissionTier.LEVEL_2_AUTHORIZED_INTEGRATION.name,
                isGranted = false,
                allowAutonomous = false,
                description = "Read approved calendar/GitHub/API data or trigger pre-approved webhooks."
            ),
            PermissionPolicyEntity(
                scopeKey = "external_messaging_send",
                displayName = "External Messaging (SMS / Telegram / Email / WhatsApp)",
                tier = PermissionTier.LEVEL_3_SENSITIVE_EXTERNAL.name,
                isGranted = false,
                allowAutonomous = false,
                description = "Send queued or live messages to external contacts; requires explicit policy or confirmation."
            ),
            PermissionPolicyEntity(
                scopeKey = "device_accessibility_control",
                displayName = "Device UI & Notification Control",
                tier = PermissionTier.LEVEL_3_SENSITIVE_EXTERNAL.name,
                isGranted = false,
                allowAutonomous = false,
                description = "Use AccessibilityService or NotificationListenerService with user-granted Android consent."
            ),
            PermissionPolicyEntity(
                scopeKey = "high_impact_irreversible",
                displayName = "High-Impact / Irreversible Operations",
                tier = PermissionTier.LEVEL_4_HIGH_IMPACT.name,
                isGranted = false,
                allowAutonomous = false,
                description = "Destructive deletions, security resets, and code patches always require explicit execution-time approval."
            )
        )
        defaults.filter { it.scopeKey !in existingKeys }.forEach { dao.upsertPermissionPolicy(it) }
        return dao.getPermissionPoliciesSync()
    }

    suspend fun getPermissionPolicy(scopeKey: String): PermissionPolicyEntity? {
        ensureDefaultPermissionPolicies()
        return dao.getPermissionPolicy(scopeKey)
    }

    suspend fun upsertPermissionPolicy(policy: PermissionPolicyEntity): Long =
        dao.upsertPermissionPolicy(policy.copy(updatedAtMillis = System.currentTimeMillis()))

    // Agent Tool Configurations
    suspend fun getToolConfigsSync(): List<ToolConfigEntity> = dao.getToolConfigsSync()

    suspend fun isToolEnabled(toolName: String): Boolean =
        dao.getToolConfig(toolName)?.enabled ?: true

    suspend fun setToolEnabled(toolName: String, enabled: Boolean) {
        val existing = dao.getToolConfig(toolName)
        dao.upsertToolConfig(
            (existing ?: ToolConfigEntity(toolName = toolName)).copy(enabled = enabled)
        )
    }

    suspend fun recordToolExecution(toolName: String, status: String, error: String = "") {
        val existing = dao.getToolConfig(toolName)
        dao.upsertToolConfig(
            (existing ?: ToolConfigEntity(toolName = toolName)).copy(
                lastExecutedAtMillis = System.currentTimeMillis(),
                lastStatus = status,
                lastError = error.take(240)
            )
        )
    }

    // Local LLM Models
    suspend fun getLocalModelsSync(): List<LocalModelEntity> = dao.getLocalModelsSync()
    suspend fun getLocalModelById(id: String): LocalModelEntity? = dao.getLocalModelById(id)
    suspend fun upsertLocalModel(model: LocalModelEntity) = dao.upsertLocalModel(model)
    suspend fun selectLocalModelExclusive(id: String) = dao.selectLocalModelExclusive(id)
    suspend fun deleteLocalModelById(id: String) = dao.deleteLocalModelById(id)

    // Generated Images
    suspend fun getGeneratedImagesSync(): List<GeneratedImageEntity> = dao.getGeneratedImagesSync()
    suspend fun getGeneratedImageById(id: Long): GeneratedImageEntity? = dao.getGeneratedImageById(id)
    suspend fun saveGeneratedImage(image: GeneratedImageEntity): Long = dao.insertGeneratedImage(image)
    suspend fun updateGeneratedImage(image: GeneratedImageEntity) = dao.updateGeneratedImage(image)
    suspend fun deleteGeneratedImage(id: Long) = dao.deleteGeneratedImageById(id)

    // Focus Attempt Logs
    suspend fun getFocusAttemptLogsSync(): List<FocusAttemptLogEntity> = dao.getFocusAttemptLogsSync()
    suspend fun recordFocusAttempt(log: FocusAttemptLogEntity): Long = dao.insertFocusAttemptLog(log)
    suspend fun clearFocusAttemptLogs() = dao.clearFocusAttemptLogs()

    // Exam Plans
    suspend fun getExamPlansSync(): List<ExamPlanEntity> = dao.getExamPlansSync()
    suspend fun getExamPlanById(id: Long): ExamPlanEntity? = dao.getExamPlanById(id)
    suspend fun saveExamPlan(plan: ExamPlanEntity): Long =
        dao.upsertExamPlan(plan.copy(updatedAtMillis = System.currentTimeMillis()))
    suspend fun deleteExamPlan(id: Long) = dao.deleteExamPlanById(id)

    // Multi-Account Google Workspace Accounts
    suspend fun getGoogleAccountsSync(): List<GoogleAccountEntity> = dao.getGoogleAccountsSync()
    suspend fun getGoogleAccountByKey(accountKey: String): GoogleAccountEntity? =
        dao.getGoogleAccountByKey(accountKey)
    suspend fun getGoogleAccountByEmail(email: String): GoogleAccountEntity? =
        dao.getGoogleAccountByEmail(email)
    suspend fun upsertGoogleAccount(account: GoogleAccountEntity) {
        val now = System.currentTimeMillis()
        dao.upsertGoogleAccount(account.copy(updatedAtMillis = now))
        if (account.isDefault) {
            dao.setDefaultGoogleAccountExclusive(account.accountKey)
        }
    }
    suspend fun setDefaultGoogleAccount(accountKey: String) =
        dao.setDefaultGoogleAccountExclusive(accountKey)
    suspend fun deleteGoogleAccount(accountKey: String) {
        dao.deleteGoogleAccountByKey(accountKey)
        dao.deleteCloudFilesForAccount(accountKey)
    }

    // Cloud-First Drive File Metadata
    suspend fun getCloudFilesForAccountSync(accountKey: String): List<CloudFileMetadataEntity> =
        dao.getCloudFilesForAccountSync(accountKey)
    suspend fun getCloudFileByDriveId(accountKey: String, driveFileId: String): CloudFileMetadataEntity? =
        dao.getCloudFileByDriveId(accountKey, driveFileId)
    suspend fun upsertCloudFile(file: CloudFileMetadataEntity): Long =
        dao.upsertCloudFile(file.copy(updatedAtMillis = System.currentTimeMillis()))
    suspend fun deleteCloudFile(id: Long) = dao.deleteCloudFileById(id)

    // Encrypted Cloud Backup Records
    suspend fun getBackupRecordsSync(): List<BackupRecordEntity> = dao.getBackupRecordsSync()
    suspend fun getCompletedBackupsForAccount(accountKey: String): List<BackupRecordEntity> =
        dao.getCompletedBackupsForAccount(accountKey)
    suspend fun saveBackupRecord(record: BackupRecordEntity): Long =
        dao.upsertBackupRecord(record)
    suspend fun deleteBackupRecord(id: Long) = dao.deleteBackupRecordById(id)
}

