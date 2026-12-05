package com.example.data.repository

import androidx.room.withTransaction
import com.example.data.local.PdaDatabase
import com.example.data.local.entity.AiProviderConfigEntity
import com.example.data.local.entity.AutomationRuleEntity
import com.example.data.local.entity.ChatMessageEntity
import com.example.data.local.entity.ConversationEntity
import com.example.data.local.entity.DynamicPageEntity
import com.example.data.local.entity.DynamicPageRecordEntity
import com.example.data.local.entity.ExamPlanEntity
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
import com.example.data.local.entity.PermissionPolicyEntity
import com.example.data.local.entity.PlannerEventEntity
import com.example.data.local.entity.ProjectEntity
import com.example.data.local.entity.ProjectMilestoneEntity
import com.example.data.local.entity.QueuedMessageEntity
import com.example.data.local.entity.ReminderEntity
import com.example.data.local.entity.SavingsGoalEntity
import com.example.data.local.entity.SubtaskEntity
import com.example.data.local.entity.TaskEntity
import com.example.data.local.entity.ToolConfigEntity
import com.example.core.security.EncryptedBackupCrypto
import com.example.core.security.PdaEncryptedBackupEnvelope
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

enum class BackupCategory(val key: String, val label: String) {
    TASKS("tasks", "Tasks, Events & Reminders"),
    NOTES("notes", "Notes"),
    PROJECTS("projects", "Projects & Goals & Habits"),
    MEMORIES("memories", "Personal Memories"),
    LEARNING("learning", "Learning & Exam Plans"),
    FINANCE("finance", "Finance & Budgets"),
    CONVERSATIONS("conversations", "Chat Conversations"),
    SETTINGS("settings", "AI Providers, Integrations & Settings"),
    AUTOMATIONS("automations", "Automation Rules & Queue"),
    DYNAMIC_PAGES("dynamicPages", "Dynamic Pages & Knowledge Docs");

    companion object {
        fun allSet(): Set<BackupCategory> = entries.toSet()
        fun fromCsv(csv: String): Set<BackupCategory> {
            val tokens = csv.split(",").map { it.trim() }.filter { it.isNotBlank() }.toSet()
            if (tokens.isEmpty()) return allSet()
            val matched = entries.filter { it.key in tokens || it.name in tokens }.toSet()
            return matched.ifEmpty { allSet() }
        }
        fun toCsv(categories: Set<BackupCategory>): String =
            categories.joinToString(",") { it.key }
    }
}

@Serializable
data class PdaBackupSnapshot(
    val schemaVersion: Int = 7,
    val exportedAtMillis: Long = System.currentTimeMillis(),
    val includedCategoriesCsv: String = "",
    val preferencesJson: String = "",
    val tasks: List<TaskEntity> = emptyList(),
    val subtasks: List<SubtaskEntity> = emptyList(),
    val goals: List<GoalEntity> = emptyList(),
    val goalMilestones: List<GoalMilestoneEntity> = emptyList(),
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
    val learningChapters: List<LearningChapterEntity> = emptyList(),
    val learningPracticeItems: List<LearningPracticeItemEntity> = emptyList(),
    val projects: List<ProjectEntity> = emptyList(),
    val projectMilestones: List<ProjectMilestoneEntity> = emptyList(),
    val memories: List<MemoryEntity> = emptyList(),
    // API provider metadata ONLY (API keys/secrets and security PIN hashes are never exported)
    val aiProviders: List<AiProviderConfigEntity> = emptyList(),
    val automationRules: List<AutomationRuleEntity> = emptyList(),
    val knowledgeDocuments: List<KnowledgeDocumentEntity> = emptyList(),
    val externalIntegrations: List<ExternalIntegrationEntity> = emptyList(),
    val queuedMessages: List<QueuedMessageEntity> = emptyList(),
    val dynamicPages: List<DynamicPageEntity> = emptyList(),
    val dynamicPageRecords: List<DynamicPageRecordEntity> = emptyList(),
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

    suspend fun exportBackupJson(): String =
        exportSelectiveBackupJson(BackupCategory.allSet())

    suspend fun exportSelectiveBackupJson(
        selection: Set<BackupCategory>,
        preferencesJson: String = ""
    ): String {
        val cats = if (selection.isEmpty()) BackupCategory.allSet() else selection
        val prodDao = database.productivityDao()
        val lifeDao = database.lifeModulesDao()
        val aiDao = database.aiAndMemoryDao()
        val includeConvs = BackupCategory.CONVERSATIONS in cats
        val allConversations = if (includeConvs) aiDao.observeAllConversations().first() else emptyList()
        val allMessages = if (includeConvs) allConversations.flatMap { aiDao.getMessagesSync(it.id) } else emptyList()
        val snapshot = PdaBackupSnapshot(
            schemaVersion = CURRENT_SUPPORTED_SCHEMA_VERSION,
            exportedAtMillis = System.currentTimeMillis(),
            includedCategoriesCsv = BackupCategory.toCsv(cats),
            preferencesJson = if (BackupCategory.SETTINGS in cats) preferencesJson else "",
            tasks = if (BackupCategory.TASKS in cats) prodDao.getAllTasksSync() else emptyList(),
            subtasks = if (BackupCategory.TASKS in cats) prodDao.getAllSubtasksSync() else emptyList(),
            plannerEvents = if (BackupCategory.TASKS in cats) prodDao.getAllPlannerEventsSync() else emptyList(),
            reminders = if (BackupCategory.TASKS in cats) prodDao.getAllRemindersSync() else emptyList(),
            notes = if (BackupCategory.NOTES in cats) prodDao.getAllNotesSync() else emptyList(),
            goals = if (BackupCategory.PROJECTS in cats) prodDao.getAllGoalsSync() else emptyList(),
            goalMilestones = if (BackupCategory.PROJECTS in cats) prodDao.getAllGoalMilestonesSync() else emptyList(),
            habits = if (BackupCategory.PROJECTS in cats) prodDao.getAllHabitsSync() else emptyList(),
            habitLogs = if (BackupCategory.PROJECTS in cats) prodDao.getAllHabitLogsSync() else emptyList(),
            projects = if (BackupCategory.PROJECTS in cats) lifeDao.getAllProjectsSync() else emptyList(),
            projectMilestones = if (BackupCategory.PROJECTS in cats) lifeDao.getAllProjectMilestonesSync() else emptyList(),
            transactions = if (BackupCategory.FINANCE in cats) lifeDao.getAllTransactionsSync() else emptyList(),
            budgets = if (BackupCategory.FINANCE in cats) lifeDao.getAllBudgetsSync() else emptyList(),
            savingsGoals = if (BackupCategory.FINANCE in cats) lifeDao.getAllSavingsGoalsSync() else emptyList(),
            learningSubjects = if (BackupCategory.LEARNING in cats) lifeDao.getAllSubjectsSync() else emptyList(),
            learningSessions = if (BackupCategory.LEARNING in cats) lifeDao.getAllSessionsSync() else emptyList(),
            learningChapters = if (BackupCategory.LEARNING in cats) lifeDao.getAllChaptersSync() else emptyList(),
            learningPracticeItems = if (BackupCategory.LEARNING in cats) lifeDao.getAllPracticeItemsSync() else emptyList(),
            examPlans = if (BackupCategory.LEARNING in cats) aiDao.getExamPlansSync() else emptyList(),
            memories = if (BackupCategory.MEMORIES in cats) aiDao.getApprovedMemoriesSync() else emptyList(),
            aiProviders = if (BackupCategory.SETTINGS in cats) aiDao.getAiProvidersSync() else emptyList(),
            externalIntegrations = if (BackupCategory.SETTINGS in cats) aiDao.getExternalIntegrationsSync() else emptyList(),
            permissionPolicies = if (BackupCategory.SETTINGS in cats) aiDao.getPermissionPoliciesSync() else emptyList(),
            toolConfigs = if (BackupCategory.SETTINGS in cats) aiDao.getToolConfigsSync() else emptyList(),
            automationRules = if (BackupCategory.AUTOMATIONS in cats) aiDao.getAutomationRulesSync() else emptyList(),
            queuedMessages = if (BackupCategory.AUTOMATIONS in cats) aiDao.getQueuedMessagesSync() else emptyList(),
            knowledgeDocuments = if (BackupCategory.DYNAMIC_PAGES in cats) aiDao.getKnowledgeDocumentsSync() else emptyList(),
            dynamicPages = if (BackupCategory.DYNAMIC_PAGES in cats) aiDao.getDynamicPagesSync() else emptyList(),
            dynamicPageRecords = if (BackupCategory.DYNAMIC_PAGES in cats) aiDao.getAllDynamicPageRecordsSync() else emptyList(),
            conversations = allConversations,
            chatMessages = allMessages
        )
        return json.encodeToString(snapshot)
    }

    suspend fun exportEncryptedBackup(
        passphrase: String,
        selection: Set<BackupCategory> = BackupCategory.allSet(),
        preferencesJson: String = ""
    ): Result<String> {
        val cats = if (selection.isEmpty()) BackupCategory.allSet() else selection
        val rawJson = exportSelectiveBackupJson(cats, preferencesJson)
        return EncryptedBackupCrypto.encryptJsonPayload(
            plaintextJson = rawJson,
            passphrase = passphrase,
            schemaVersion = CURRENT_SUPPORTED_SCHEMA_VERSION,
            categoriesCsv = BackupCategory.toCsv(cats)
        )
    }

    fun inspectEncryptedBackup(rawEnvelopeJson: String): Result<PdaEncryptedBackupEnvelope> =
        EncryptedBackupCrypto.inspectEnvelope(rawEnvelopeJson)

    suspend fun restoreEncryptedBackup(
        rawEnvelopeJson: String,
        passphrase: String
    ): Result<Pair<Int, PdaEncryptedBackupEnvelope>> = runCatching {
        val (plainJson, envelope) = EncryptedBackupCrypto.decryptJsonPayload(rawEnvelopeJson, passphrase).getOrThrow()
        val restoredCount = restoreFromJson(plainJson).getOrThrow()
        restoredCount to envelope
    }

    suspend fun exportMemoriesJson(): String {
        val memories = database.aiAndMemoryDao().getApprovedMemoriesSync()
        return json.encodeToString(memories)
    }

    suspend fun restoreFromJson(rawJson: String): Result<Int> = runCatching {
        require(rawJson.isNotBlank()) { "Backup JSON is empty." }
        val jsonByteCount = rawJson.toByteArray(Charsets.UTF_8).size.toLong()
        require(jsonByteCount <= MAX_BACKUP_JSON_BYTES) {
            "Backup file exceeds maximum safe size (${MAX_BACKUP_JSON_BYTES / (1024L * 1024L)} MB)."
        }
        val snapshot = json.decodeFromString<PdaBackupSnapshot>(rawJson)
        require(snapshot.schemaVersion in 1..CURRENT_SUPPORTED_SCHEMA_VERSION) {
            "Unsupported backup schemaVersion=${snapshot.schemaVersion}."
        }
        require(snapshot.exportedAtMillis > 0L) { "Backup JSON is missing a valid export timestamp." }

        var restoredCount = 0
        database.withTransaction {
            val prodDao = database.productivityDao()
            val lifeDao = database.lifeModulesDao()
            val aiDao = database.aiAndMemoryDao()

            // Natural-key dedup & ID remapping so existing unrelated records are never overwritten
            val projectIdMap = mutableMapOf<Long, Long>()
            val existingProjects = lifeDao.getAllProjectsSync().toMutableList()
            snapshot.projects.forEach { proj ->
                val match = existingProjects.firstOrNull {
                    it.title.equals(proj.title, ignoreCase = true) && it.createdAtMillis == proj.createdAtMillis
                }
                val targetId = if (match != null) {
                    match.id
                } else {
                    val insertedId = lifeDao.insertProject(proj.copy(id = 0))
                    existingProjects.add(proj.copy(id = insertedId))
                    restoredCount++
                    insertedId
                }
                if (proj.id > 0L) projectIdMap[proj.id] = targetId
            }

            val existingProjectMilestones = lifeDao.getAllProjectMilestonesSync().toMutableList()
            snapshot.projectMilestones.forEach { ms ->
                val mappedProjectId = projectIdMap[ms.projectId] ?: ms.projectId
                val exists = existingProjectMilestones.any {
                    it.projectId == mappedProjectId && it.title.equals(ms.title, ignoreCase = true)
                }
                if (!exists && existingProjects.any { it.id == mappedProjectId }) {
                    val insertedId = lifeDao.insertProjectMilestone(ms.copy(id = 0, projectId = mappedProjectId))
                    existingProjectMilestones.add(ms.copy(id = insertedId, projectId = mappedProjectId))
                    restoredCount++
                }
            }

            val taskIdMap = mutableMapOf<Long, Long>()
            val existingTasks = prodDao.getAllTasksSync().toMutableList()
            snapshot.tasks.forEach { task ->
                val match = existingTasks.firstOrNull {
                    it.title == task.title && it.createdAtMillis == task.createdAtMillis
                }
                val mappedProj = task.projectId?.let { projectIdMap[it] ?: it }
                val targetId = if (match != null) {
                    match.id
                } else {
                    val insertedId = prodDao.insertTask(task.copy(id = 0, projectId = mappedProj))
                    existingTasks.add(task.copy(id = insertedId, projectId = mappedProj))
                    restoredCount++
                    insertedId
                }
                if (task.id > 0L) taskIdMap[task.id] = targetId
            }

            val existingSubtasks = prodDao.getAllSubtasksSync().toMutableList()
            snapshot.subtasks.forEach { sub ->
                val mappedTaskId = taskIdMap[sub.taskId] ?: sub.taskId
                val exists = existingSubtasks.any { it.taskId == mappedTaskId && it.title == sub.title }
                if (!exists && existingTasks.any { it.id == mappedTaskId }) {
                    val insertedId = prodDao.insertSubtask(sub.copy(id = 0, taskId = mappedTaskId))
                    existingSubtasks.add(sub.copy(id = insertedId, taskId = mappedTaskId))
                    restoredCount++
                }
            }

            val goalIdMap = mutableMapOf<Long, Long>()
            val existingGoals = prodDao.getAllGoalsSync().toMutableList()
            snapshot.goals.forEach { goal ->
                val match = existingGoals.firstOrNull {
                    it.title == goal.title && it.createdAtMillis == goal.createdAtMillis
                }
                val targetId = if (match != null) {
                    match.id
                } else {
                    val insertedId = prodDao.insertGoal(goal.copy(id = 0))
                    existingGoals.add(goal.copy(id = insertedId))
                    restoredCount++
                    insertedId
                }
                if (goal.id > 0L) goalIdMap[goal.id] = targetId
            }

            val existingGoalMilestones = prodDao.getAllGoalMilestonesSync().toMutableList()
            snapshot.goalMilestones.forEach { ms ->
                val mappedGoalId = goalIdMap[ms.goalId] ?: ms.goalId
                val exists = existingGoalMilestones.any { it.goalId == mappedGoalId && it.title == ms.title }
                if (!exists && existingGoals.any { it.id == mappedGoalId }) {
                    val insertedId = prodDao.insertGoalMilestone(ms.copy(id = 0, goalId = mappedGoalId))
                    existingGoalMilestones.add(ms.copy(id = insertedId, goalId = mappedGoalId))
                    restoredCount++
                }
            }

            val habitIdMap = mutableMapOf<Long, Long>()
            val existingHabits = prodDao.getAllHabitsSync().toMutableList()
            snapshot.habits.forEach { habit ->
                val match = existingHabits.firstOrNull {
                    it.title == habit.title && it.createdAtMillis == habit.createdAtMillis
                }
                val targetId = if (match != null) {
                    match.id
                } else {
                    val insertedId = prodDao.insertHabit(habit.copy(id = 0))
                    existingHabits.add(habit.copy(id = insertedId))
                    restoredCount++
                    insertedId
                }
                if (habit.id > 0L) habitIdMap[habit.id] = targetId
            }

            val existingHabitLogs = prodDao.getAllHabitLogsSync().toMutableList()
            snapshot.habitLogs.forEach { log ->
                val mappedHabitId = habitIdMap[log.habitId] ?: log.habitId
                val exists = existingHabitLogs.any {
                    it.habitId == mappedHabitId && it.epochDay == log.epochDay
                }
                if (!exists && existingHabits.any { it.id == mappedHabitId }) {
                    val insertedId = prodDao.insertHabitLog(log.copy(id = 0, habitId = mappedHabitId))
                    existingHabitLogs.add(log.copy(id = insertedId, habitId = mappedHabitId))
                    restoredCount++
                }
            }

            val existingEvents = prodDao.getAllPlannerEventsSync().toMutableList()
            snapshot.plannerEvents.forEach { ev ->
                val mappedTaskId = ev.linkedTaskId?.let { taskIdMap[it] ?: it }
                val exists = existingEvents.any {
                    it.title == ev.title &&
                        it.dateEpochDay == ev.dateEpochDay &&
                        it.startMinuteOfDay == ev.startMinuteOfDay
                }
                if (!exists) {
                    val insertedId = prodDao.insertPlannerEvent(ev.copy(id = 0, linkedTaskId = mappedTaskId))
                    existingEvents.add(ev.copy(id = insertedId, linkedTaskId = mappedTaskId))
                    restoredCount++
                }
            }

            val existingNotes = prodDao.getAllNotesSync().toMutableList()
            snapshot.notes.forEach { note ->
                val exists = existingNotes.any {
                    it.title == note.title && it.createdAtMillis == note.createdAtMillis
                }
                if (!exists) {
                    val insertedId = prodDao.insertNote(note.copy(id = 0))
                    existingNotes.add(note.copy(id = insertedId))
                    restoredCount++
                }
            }

            val existingReminders = prodDao.getAllRemindersSync().toMutableList()
            snapshot.reminders.forEach { rem ->
                val exists = existingReminders.any {
                    it.title == rem.title &&
                        it.triggerAtMillis == rem.triggerAtMillis &&
                        it.createdAtMillis == rem.createdAtMillis
                }
                if (!exists) {
                    val insertedId = prodDao.insertReminder(rem.copy(id = 0))
                    existingReminders.add(rem.copy(id = insertedId))
                    restoredCount++
                }
            }

            val existingTx = lifeDao.getAllTransactionsSync().toMutableList()
            snapshot.transactions.forEach { tx ->
                val exists = existingTx.any {
                    it.title == tx.title &&
                        it.amountPkr == tx.amountPkr &&
                        it.dateEpochDay == tx.dateEpochDay &&
                        it.createdAtMillis == tx.createdAtMillis
                }
                if (!exists) {
                    val insertedId = lifeDao.insertTransaction(tx.copy(id = 0))
                    existingTx.add(tx.copy(id = insertedId))
                    restoredCount++
                }
            }

            val existingBudgets = lifeDao.getAllBudgetsSync().associateBy { it.category }.toMutableMap()
            snapshot.budgets.forEach { budget ->
                if (budget.category !in existingBudgets) {
                    lifeDao.upsertBudget(budget)
                    existingBudgets[budget.category] = budget
                    restoredCount++
                }
            }

            val existingSavings = lifeDao.getAllSavingsGoalsSync().toMutableList()
            snapshot.savingsGoals.forEach { goal ->
                val exists = existingSavings.any {
                    it.title == goal.title && it.targetAmountPkr == goal.targetAmountPkr
                }
                if (!exists) {
                    val insertedId = lifeDao.insertSavingsGoal(goal.copy(id = 0))
                    existingSavings.add(goal.copy(id = insertedId))
                    restoredCount++
                }
            }

            val subjectIdMap = mutableMapOf<Long, Long>()
            val existingSubjects = lifeDao.getAllSubjectsSync().toMutableList()
            snapshot.learningSubjects.forEach { subj ->
                val match = existingSubjects.firstOrNull { it.name.equals(subj.name, ignoreCase = true) }
                val targetId = if (match != null) {
                    match.id
                } else {
                    val insertedId = lifeDao.insertSubject(subj.copy(id = 0))
                    existingSubjects.add(subj.copy(id = insertedId))
                    restoredCount++
                    insertedId
                }
                if (subj.id > 0L) subjectIdMap[subj.id] = targetId
            }

            val existingSessions = lifeDao.getAllSessionsSync().toMutableList()
            snapshot.learningSessions.forEach { sess ->
                val mappedSubjId = subjectIdMap[sess.subjectId] ?: sess.subjectId
                val exists = existingSessions.any {
                    it.subjectId == mappedSubjId &&
                        it.topic == sess.topic &&
                        it.dateEpochDay == sess.dateEpochDay
                }
                if (!exists && existingSubjects.any { it.id == mappedSubjId }) {
                    val insertedId = lifeDao.insertSession(sess.copy(id = 0, subjectId = mappedSubjId))
                    existingSessions.add(sess.copy(id = insertedId, subjectId = mappedSubjId))
                    restoredCount++
                }
            }

            val existingChapters = lifeDao.getAllChaptersSync().toMutableList()
            snapshot.learningChapters.forEach { ch ->
                val mappedSubjId = subjectIdMap[ch.subjectId] ?: ch.subjectId
                val exists = existingChapters.any { it.subjectId == mappedSubjId && it.title == ch.title }
                if (!exists && existingSubjects.any { it.id == mappedSubjId }) {
                    val insertedId = lifeDao.insertChapter(ch.copy(id = 0, subjectId = mappedSubjId))
                    existingChapters.add(ch.copy(id = insertedId, subjectId = mappedSubjId))
                    restoredCount++
                }
            }

            val existingPractice = lifeDao.getAllPracticeItemsSync().toMutableList()
            snapshot.learningPracticeItems.forEach { item ->
                val mappedSubjId = subjectIdMap[item.subjectId] ?: item.subjectId
                val exists = existingPractice.any {
                    it.subjectId == mappedSubjId && it.itemType == item.itemType && it.prompt == item.prompt
                }
                if (!exists && existingSubjects.any { it.id == mappedSubjId }) {
                    val insertedId = lifeDao.insertPracticeItem(item.copy(id = 0, subjectId = mappedSubjId))
                    existingPractice.add(item.copy(id = insertedId, subjectId = mappedSubjId))
                    restoredCount++
                }
            }

            val existingMemories = aiDao.getApprovedMemoriesSync().toMutableList()
            snapshot.memories.forEach { mem ->
                val exists = existingMemories.any {
                    it.category == mem.category && it.title == mem.title && it.content == mem.content
                }
                if (!exists) {
                    val insertedId = aiDao.insertMemory(mem.copy(id = 0))
                    existingMemories.add(mem.copy(id = insertedId))
                    restoredCount++
                }
            }

            val providerIdMap = mutableMapOf<Long, Long>()
            val existingProviders = aiDao.getAiProvidersSync().toMutableList()
            snapshot.aiProviders.forEach { prov ->
                val match = existingProviders.firstOrNull {
                    it.name == prov.name &&
                        it.providerType == prov.providerType &&
                        it.modelName == prov.modelName
                }
                val targetId = if (match != null) {
                    match.id
                } else {
                    val insertedId = aiDao.insertAiProvider(prov.copy(id = 0, isDefault = existingProviders.isEmpty() && prov.isDefault))
                    existingProviders.add(prov.copy(id = insertedId))
                    restoredCount++
                    insertedId
                }
                if (prov.id > 0L) providerIdMap[prov.id] = targetId
            }

            val existingRules = aiDao.getAutomationRulesSync().toMutableList()
            snapshot.automationRules.forEach { rule ->
                val exists = existingRules.any {
                    it.name == rule.name && it.createdAtMillis == rule.createdAtMillis
                }
                if (!exists) {
                    val insertedId = aiDao.insertAutomationRule(rule.copy(id = 0))
                    existingRules.add(rule.copy(id = insertedId))
                    restoredCount++
                }
            }

            val existingDocs = aiDao.getKnowledgeDocumentsSync().toMutableList()
            snapshot.knowledgeDocuments.forEach { doc ->
                val exists = existingDocs.any {
                    it.title == doc.title && it.importedAtMillis == doc.importedAtMillis
                }
                if (!exists) {
                    val insertedId = aiDao.insertKnowledgeDocument(doc.copy(id = 0))
                    existingDocs.add(doc.copy(id = insertedId))
                    restoredCount++
                }
            }

            val existingIntegrations = aiDao.getExternalIntegrationsSync().toMutableList()
            snapshot.externalIntegrations.forEach { integ ->
                val exists = existingIntegrations.any {
                    it.name == integ.name && it.integrationType == integ.integrationType
                }
                if (!exists) {
                    val insertedId = aiDao.insertExternalIntegration(integ.copy(id = 0))
                    existingIntegrations.add(integ.copy(id = insertedId))
                    restoredCount++
                }
            }

            snapshot.queuedMessages.forEach { qm ->
                if (aiDao.getQueuedMessageByIdempotencyKey(qm.idempotencyKey) == null) {
                    aiDao.insertQueuedMessage(qm.copy(id = 0))
                    restoredCount++
                }
            }

            val pageIdMap = mutableMapOf<Long, Long>()
            val existingPages = aiDao.getDynamicPagesSync().toMutableList()
            snapshot.dynamicPages.forEach { page ->
                val match = aiDao.getDynamicPageBySlug(page.slug)
                    ?: existingPages.firstOrNull { it.slug == page.slug }
                val targetId = if (match != null) {
                    match.id
                } else {
                    val insertedId = aiDao.insertDynamicPage(page.copy(id = 0))
                    existingPages.add(page.copy(id = insertedId))
                    restoredCount++
                    insertedId
                }
                if (page.id > 0L) pageIdMap[page.id] = targetId
            }

            val existingRecords = aiDao.getAllDynamicPageRecordsSync().toMutableList()
            snapshot.dynamicPageRecords.forEach { rec ->
                val mappedPageId = pageIdMap[rec.pageId] ?: rec.pageId
                val exists = existingRecords.any {
                    it.pageId == mappedPageId &&
                        it.dataJson == rec.dataJson &&
                        it.createdAtMillis == rec.createdAtMillis
                }
                if (!exists && existingPages.any { it.id == mappedPageId }) {
                    val insertedId = aiDao.insertDynamicPageRecord(rec.copy(id = 0, pageId = mappedPageId))
                    existingRecords.add(rec.copy(id = insertedId, pageId = mappedPageId))
                    restoredCount++
                }
            }

            snapshot.permissionPolicies.forEach { pol ->
                val existing = aiDao.getPermissionPolicy(pol.scopeKey)
                if (existing == null) {
                    aiDao.upsertPermissionPolicy(pol.copy(id = 0))
                    restoredCount++
                }
            }

            val convIdMap = mutableMapOf<Long, Long>()
            val existingConversations = aiDao.observeAllConversations().first().toMutableList()
            snapshot.conversations.forEach { conv ->
                val match = existingConversations.firstOrNull {
                    (it.id == conv.id && it.title == conv.title && it.createdAtMillis == conv.createdAtMillis) ||
                        (it.title == conv.title && it.createdAtMillis == conv.createdAtMillis)
                }
                val mappedProvider = conv.providerId?.let { providerIdMap[it] ?: it }
                val targetId = if (match != null) {
                    match.id
                } else {
                    val insertedId = aiDao.insertConversation(conv.copy(id = 0, providerId = mappedProvider))
                    existingConversations.add(conv.copy(id = insertedId, providerId = mappedProvider))
                    restoredCount++
                    insertedId
                }
                if (conv.id > 0L) convIdMap[conv.id] = targetId
            }

            val messagesByConv = mutableMapOf<Long, MutableList<ChatMessageEntity>>()
            snapshot.chatMessages.forEach { msg ->
                val mappedConvId = convIdMap[msg.conversationId] ?: msg.conversationId
                if (existingConversations.none { it.id == mappedConvId }) return@forEach
                val existingList = messagesByConv.getOrPut(mappedConvId) {
                    aiDao.getMessagesSync(mappedConvId).toMutableList()
                }
                val exists = existingList.any {
                    it.role == msg.role &&
                        it.content == msg.content &&
                        it.timestampMillis == msg.timestampMillis
                }
                if (!exists) {
                    val insertedId = aiDao.insertMessage(msg.copy(id = 0, conversationId = mappedConvId))
                    existingList.add(msg.copy(id = insertedId, conversationId = mappedConvId))
                    restoredCount++
                }
            }

            snapshot.toolConfigs.forEach { tool ->
                aiDao.upsertToolConfig(tool)
                restoredCount++
            }

            val existingPlans = aiDao.getExamPlansSync().toMutableList()
            snapshot.examPlans.forEach { plan ->
                val mappedSubj = plan.subjectId?.let { subjectIdMap[it] ?: it }
                val exists = existingPlans.any {
                    it.title == plan.title && it.examEpochDay == plan.examEpochDay
                }
                if (!exists) {
                    val insertedId = aiDao.upsertExamPlan(plan.copy(id = 0, subjectId = mappedSubj))
                    existingPlans.add(plan.copy(id = insertedId, subjectId = mappedSubj))
                    restoredCount++
                }
            }
        }
        restoredCount
    }

    companion object {
        const val CURRENT_SUPPORTED_SCHEMA_VERSION = 7
        const val MAX_BACKUP_JSON_BYTES = 16L * 1024L * 1024L
    }
}
