package com.example.data.repository

import androidx.room.withTransaction
import com.example.data.local.PdaDatabase
import com.example.data.local.entity.AiProviderConfigEntity
import com.example.data.local.entity.AutomationRuleEntity
import com.example.data.local.entity.ChatMessageEntity
import com.example.data.local.entity.ConversationEntity
import com.example.data.local.entity.DynamicPageEntity
import com.example.data.local.entity.ExamPlanEntity
import com.example.data.local.entity.ExternalIntegrationEntity
import com.example.data.local.entity.FinanceBudgetEntity
import com.example.data.local.entity.FinanceTransactionEntity
import com.example.data.local.entity.GoalEntity
import com.example.data.local.entity.HabitEntity
import com.example.data.local.entity.HabitLogEntity
import com.example.data.local.entity.KnowledgeDocumentEntity
import com.example.data.local.entity.LearningSessionEntity
import com.example.data.local.entity.LearningSubjectEntity
import com.example.data.local.entity.MemoryEntity
import com.example.data.local.entity.NoteEntity
import com.example.data.local.entity.PermissionPolicyEntity
import com.example.data.local.entity.PlannerEventEntity
import com.example.data.local.entity.ProjectEntity
import com.example.data.local.entity.QueuedMessageEntity
import com.example.data.local.entity.ReminderEntity
import com.example.data.local.entity.SavingsGoalEntity
import com.example.data.local.entity.TaskEntity
import com.example.data.local.entity.ToolConfigEntity
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class PdaBackupSnapshot(
    val schemaVersion: Int = 5,
    val exportedAtMillis: Long = System.currentTimeMillis(),
    val tasks: List<TaskEntity> = emptyList(),
    val goals: List<GoalEntity> = emptyList(),
    val habits: List<HabitEntity> = emptyList(),
    val habitLogs: List<HabitLogEntity> = emptyList(),
    val plannerEvents: List<PlannerEventEntity> = emptyList(),
    val notes: List<NoteEntity> = emptyList(),
    val reminders: List<ReminderEntity> = emptyList(),
    val transactions: List<FinanceTransactionEntity> = emptyList(),
    val budgets: List<FinanceBudgetEntity> = emptyList(),
    val savingsGoals: List<SavingsGoalEntity> = emptyList(),
    val learningSubjects: List<LearningSubjectEntity> = emptyList(),
    val learningSessions: List<LearningSessionEntity> = emptyList(),
    val projects: List<ProjectEntity> = emptyList(),
    val memories: List<MemoryEntity> = emptyList(),
    // API provider metadata ONLY (API keys/secrets and security PIN hashes are never exported)
    val aiProviders: List<AiProviderConfigEntity> = emptyList(),
    val automationRules: List<AutomationRuleEntity> = emptyList(),
    val knowledgeDocuments: List<KnowledgeDocumentEntity> = emptyList(),
    val externalIntegrations: List<ExternalIntegrationEntity> = emptyList(),
    val queuedMessages: List<QueuedMessageEntity> = emptyList(),
    val dynamicPages: List<DynamicPageEntity> = emptyList(),
    val permissionPolicies: List<PermissionPolicyEntity> = emptyList(),
    val conversations: List<ConversationEntity> = emptyList(),
    val chatMessages: List<ChatMessageEntity> = emptyList(),
    val toolConfigs: List<ToolConfigEntity> = emptyList(),
    val examPlans: List<ExamPlanEntity> = emptyList()
)

class BackupRepository(private val database: PdaDatabase) {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    suspend fun exportBackupJson(): String {
        val prodDao = database.productivityDao()
        val lifeDao = database.lifeModulesDao()
        val aiDao = database.aiAndMemoryDao()
        val allConversations = aiDao.observeAllConversations().first()
        val allMessages = allConversations.flatMap { aiDao.getMessagesSync(it.id) }
        val snapshot = PdaBackupSnapshot(
            tasks = prodDao.getAllTasksSync(),
            goals = prodDao.getAllGoalsSync(),
            habits = prodDao.getAllHabitsSync(),
            habitLogs = prodDao.getAllHabitLogsSync(),
            plannerEvents = prodDao.getAllPlannerEventsSync(),
            notes = prodDao.getAllNotesSync(),
            reminders = prodDao.getAllRemindersSync(),
            transactions = lifeDao.getAllTransactionsSync(),
            budgets = lifeDao.getAllBudgetsSync(),
            savingsGoals = lifeDao.getAllSavingsGoalsSync(),
            learningSubjects = lifeDao.getAllSubjectsSync(),
            learningSessions = lifeDao.getAllSessionsSync(),
            projects = lifeDao.getAllProjectsSync(),
            memories = aiDao.getApprovedMemoriesSync(),
            aiProviders = aiDao.getAiProvidersSync(),
            automationRules = aiDao.getAutomationRulesSync(),
            knowledgeDocuments = aiDao.getKnowledgeDocumentsSync(),
            externalIntegrations = aiDao.getExternalIntegrationsSync(),
            queuedMessages = aiDao.getQueuedMessagesSync(),
            dynamicPages = aiDao.getDynamicPagesSync(),
            permissionPolicies = aiDao.getPermissionPoliciesSync(),
            conversations = allConversations,
            chatMessages = allMessages,
            toolConfigs = aiDao.getToolConfigsSync(),
            examPlans = aiDao.getExamPlansSync()
        )
        return json.encodeToString(snapshot)
    }

    suspend fun exportMemoriesJson(): String {
        val memories = database.aiAndMemoryDao().getApprovedMemoriesSync()
        return json.encodeToString(memories)
    }

    suspend fun restoreFromJson(rawJson: String): Result<Int> = runCatching {
        val snapshot = json.decodeFromString<PdaBackupSnapshot>(rawJson)
        var restoredCount = 0
        database.withTransaction {
            val prodDao = database.productivityDao()
            val lifeDao = database.lifeModulesDao()
            val aiDao = database.aiAndMemoryDao()

            snapshot.tasks.forEach { prodDao.insertTask(it); restoredCount++ }
            snapshot.goals.forEach { prodDao.insertGoal(it); restoredCount++ }
            snapshot.habits.forEach { prodDao.insertHabit(it); restoredCount++ }
            snapshot.habitLogs.forEach { prodDao.insertHabitLog(it); restoredCount++ }
            snapshot.plannerEvents.forEach { prodDao.insertPlannerEvent(it); restoredCount++ }
            snapshot.notes.forEach { prodDao.insertNote(it); restoredCount++ }
            snapshot.reminders.forEach { prodDao.insertReminder(it); restoredCount++ }
            snapshot.transactions.forEach { lifeDao.insertTransaction(it); restoredCount++ }
            snapshot.budgets.forEach { lifeDao.upsertBudget(it); restoredCount++ }
            snapshot.savingsGoals.forEach { lifeDao.insertSavingsGoal(it); restoredCount++ }
            snapshot.learningSubjects.forEach { lifeDao.insertSubject(it); restoredCount++ }
            snapshot.learningSessions.forEach { lifeDao.insertSession(it); restoredCount++ }
            snapshot.projects.forEach { lifeDao.insertProject(it); restoredCount++ }
            snapshot.memories.forEach { aiDao.insertMemory(it); restoredCount++ }
            snapshot.aiProviders.forEach { aiDao.insertAiProvider(it); restoredCount++ }
            snapshot.automationRules.forEach { aiDao.insertAutomationRule(it); restoredCount++ }
            snapshot.knowledgeDocuments.forEach { aiDao.insertKnowledgeDocument(it); restoredCount++ }
            snapshot.externalIntegrations.forEach { aiDao.insertExternalIntegration(it); restoredCount++ }
            snapshot.queuedMessages.forEach { aiDao.insertQueuedMessage(it); restoredCount++ }
            snapshot.dynamicPages.forEach { aiDao.insertDynamicPage(it); restoredCount++ }
            snapshot.permissionPolicies.forEach { aiDao.upsertPermissionPolicy(it); restoredCount++ }
            snapshot.conversations.forEach { aiDao.insertConversation(it); restoredCount++ }
            snapshot.chatMessages.forEach { aiDao.insertMessage(it); restoredCount++ }
            snapshot.toolConfigs.forEach { aiDao.upsertToolConfig(it); restoredCount++ }
            snapshot.examPlans.forEach { aiDao.upsertExamPlan(it); restoredCount++ }
        }
        restoredCount
    }
}
