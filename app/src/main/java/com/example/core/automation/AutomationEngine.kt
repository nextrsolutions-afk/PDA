package com.example.core.automation

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.MainActivity
import com.example.R
import com.example.core.ai.AiProvider
import com.example.core.ai.AiRouter
import com.example.core.ai.AiTaskKind
import com.example.core.ai.AssistantReplyParser
import com.example.core.ai.PrivacyBlockedException
import com.example.core.notifications.ReminderNotificationHelper
import com.example.core.notifications.ReminderScheduler
import com.example.core.offline.LocalLlmManager
import com.example.data.local.PdaDatabase
import com.example.data.local.entity.AutomationActionType
import com.example.data.local.entity.AutomationConditionType
import com.example.data.local.entity.AutomationRuleEntity
import com.example.data.local.entity.AutomationRunLogEntity
import com.example.data.local.entity.AutomationTriggerType
import com.example.data.local.entity.FinanceTransactionEntity
import com.example.data.local.entity.GoalEntity
import com.example.data.local.entity.HabitEntity
import com.example.data.local.entity.HabitLogEntity
import com.example.data.local.entity.NoteEntity
import com.example.data.local.entity.PlannerEventEntity
import com.example.data.local.entity.RecurrenceType
import com.example.data.local.entity.ReminderEntity
import com.example.data.local.entity.TaskEntity
import com.example.data.local.entity.TaskPriority
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.AiAndMemoryRepository
import com.example.data.repository.LifeModulesRepository
import com.example.data.repository.ProductivityRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import java.util.concurrent.TimeUnit

data class AutomationExecutionOutcome(
    val status: String, // SUCCESS, SKIPPED, FAILED, CANCELLED, NEEDS_APPROVAL
    val message: String
)

class AutomationEngine(
    private val context: Context,
    private val productivityRepo: ProductivityRepository,
    private val lifeModulesRepo: LifeModulesRepository,
    private val aiMemoryRepo: AiAndMemoryRepository,
    private val preferencesRepo: UserPreferencesRepository,
    private val reminderScheduler: ReminderScheduler,
    private val aiProvider: AiProvider
) {

    fun scheduleRule(rule: AutomationRuleEntity) {
        if (!rule.isEnabled) {
            cancelRuleSchedule(rule.id)
            return
        }
        val wm = WorkManager.getInstance(context)
        val input = Data.Builder().putLong(EXTRA_RULE_ID, rule.id).build()
        val trigger = runCatching { AutomationTriggerType.valueOf(rule.triggerType) }
            .getOrDefault(AutomationTriggerType.MANUAL)

        when (trigger) {
            AutomationTriggerType.MANUAL, AutomationTriggerType.APP_EVENT -> {
                cancelRuleSchedule(rule.id)
            }
            AutomationTriggerType.ONE_TIME -> {
                val targetMs = rule.oneTimeTriggerAtMillis
                    ?: computeNextTriggerMillis(rule, System.currentTimeMillis())
                val delayMs = (targetMs - System.currentTimeMillis()).coerceAtLeast(0L)
                if (rule.useExactAlarmIfPermitted) {
                    scheduleAlarmWindow(rule.id, targetMs)
                } else {
                    val req = OneTimeWorkRequestBuilder<AutomationWorker>()
                        .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                        .setInputData(input)
                        .addTag(TAG_ALL_AUTOMATIONS)
                        .addTag(ruleTag(rule.id))
                        .build()
                    wm.enqueueUniqueWork(uniqueWorkName(rule.id), ExistingWorkPolicy.REPLACE, req)
                }
            }
            AutomationTriggerType.DAILY -> {
                val nextMs = computeNextTriggerMillis(rule, System.currentTimeMillis())
                val initialDelayMs = (nextMs - System.currentTimeMillis()).coerceAtLeast(0L)
                val req = PeriodicWorkRequestBuilder<AutomationWorker>(1, TimeUnit.DAYS)
                    .setInitialDelay(initialDelayMs, TimeUnit.MILLISECONDS)
                    .setInputData(input)
                    .addTag(TAG_ALL_AUTOMATIONS)
                    .addTag(ruleTag(rule.id))
                    .build()
                wm.enqueueUniquePeriodicWork(uniqueWorkName(rule.id), ExistingPeriodicWorkPolicy.UPDATE, req)
            }
            AutomationTriggerType.WEEKLY -> {
                val nextMs = computeNextTriggerMillis(rule, System.currentTimeMillis())
                val initialDelayMs = (nextMs - System.currentTimeMillis()).coerceAtLeast(0L)
                val req = PeriodicWorkRequestBuilder<AutomationWorker>(7, TimeUnit.DAYS)
                    .setInitialDelay(initialDelayMs, TimeUnit.MILLISECONDS)
                    .setInputData(input)
                    .addTag(TAG_ALL_AUTOMATIONS)
                    .addTag(ruleTag(rule.id))
                    .build()
                wm.enqueueUniquePeriodicWork(uniqueWorkName(rule.id), ExistingPeriodicWorkPolicy.UPDATE, req)
            }
            AutomationTriggerType.MONTHLY -> {
                val nextMs = computeNextTriggerMillis(rule, System.currentTimeMillis())
                val initialDelayMs = (nextMs - System.currentTimeMillis()).coerceAtLeast(0L)
                val req = OneTimeWorkRequestBuilder<AutomationWorker>()
                    .setInitialDelay(initialDelayMs, TimeUnit.MILLISECONDS)
                    .setInputData(input)
                    .addTag(TAG_ALL_AUTOMATIONS)
                    .addTag(ruleTag(rule.id))
                    .build()
                wm.enqueueUniqueWork(uniqueWorkName(rule.id), ExistingWorkPolicy.REPLACE, req)
            }
        }
    }

    private fun scheduleAlarmWindow(ruleId: Long, triggerAtMillis: Long) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, AutomationAlarmReceiver::class.java).apply {
            putExtra(EXTRA_RULE_ID, ruleId)
        }
        val pi = PendingIntent.getBroadcast(
            context,
            (ruleId + 50_000L).toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarmManager.canScheduleExactAlarms()
        } else {
            true
        }
        if (canExact) {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
        } else {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
        }
    }

    fun canScheduleExactAlarms(): Boolean {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarmManager.canScheduleExactAlarms()
        } else {
            true
        }
    }

    fun cancelRuleSchedule(ruleId: Long) {
        WorkManager.getInstance(context).cancelUniqueWork(uniqueWorkName(ruleId))
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
        val intent = Intent(context, AutomationAlarmReceiver::class.java)
        val pi = PendingIntent.getBroadcast(
            context,
            (ruleId + 50_000L).toInt(),
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (pi != null) alarmManager?.cancel(pi)
    }

    suspend fun emergencyShutdownAll() {
        preferencesRepo.updateEmergencyAutomationShutdown(true)
        aiMemoryRepo.disableAllAutomationRules()
        WorkManager.getInstance(context).cancelAllWorkByTag(TAG_ALL_AUTOMATIONS)
        aiMemoryRepo.recordAutomationRun(
            AutomationRunLogEntity(
                ruleId = 0L,
                ruleName = "Emergency Shutdown",
                status = "CANCELLED",
                message = "All automations paused and background jobs cancelled by user."
            )
        )
    }

    suspend fun runRuleById(
        ruleId: Long,
        bypassApproval: Boolean = false,
        isScheduledTrigger: Boolean = false
    ): AutomationExecutionOutcome {
        val rule = aiMemoryRepo.getAutomationRuleById(ruleId)
            ?: return AutomationExecutionOutcome("FAILED", "Automation rule #$ruleId not found.")
        return executeRule(rule, bypassApproval, isScheduledTrigger)
    }

    suspend fun runAppEventRules() {
        val prefs = preferencesRepo.preferencesFlow.first()
        if (prefs.emergencyAutomationShutdown) return
        val rules = aiMemoryRepo.getAutomationRulesSync().filter {
            it.isEnabled && it.triggerType == AutomationTriggerType.APP_EVENT.name
        }
        rules.forEach { rule -> executeRule(rule, bypassApproval = false) }
    }

    suspend fun executeRule(
        rule: AutomationRuleEntity,
        bypassApproval: Boolean = false,
        isScheduledTrigger: Boolean = false
    ): AutomationExecutionOutcome {
        val startedAt = System.currentTimeMillis()
        val prefs = preferencesRepo.preferencesFlow.first()

        if (prefs.emergencyAutomationShutdown) {
            val outcome = AutomationExecutionOutcome("CANCELLED", "Blocked: Emergency Automation Shutdown is active.")
            persistOutcome(rule, outcome, startedAt)
            return outcome
        }

        if (!rule.isEnabled) {
            val outcome = AutomationExecutionOutcome("SKIPPED", "Rule '${rule.name}' is disabled.")
            persistOutcome(rule, outcome, startedAt)
            return outcome
        }

        if (isScheduledTrigger && isDuplicateScheduledTrigger(rule, startedAt)) {
            val outcome = AutomationExecutionOutcome(
                "SKIPPED",
                "Skipped duplicate scheduled trigger for '${rule.name}' within 60s cooldown."
            )
            aiMemoryRepo.recordAutomationRun(
                AutomationRunLogEntity(
                    ruleId = rule.id,
                    ruleName = rule.name,
                    status = outcome.status,
                    message = outcome.message,
                    startedAtMillis = startedAt,
                    finishedAtMillis = System.currentTimeMillis()
                )
            )
            return outcome
        }

        if (rule.requiresApproval && !bypassApproval) {
            val outcome = AutomationExecutionOutcome("NEEDS_APPROVAL", "Rule requires manual approval before execution.")
            persistOutcome(rule, outcome, startedAt)
            return outcome
        }

        val tasks = productivityRepo.tasks.first()
        val goals = productivityRepo.goals.first()
        val events = productivityRepo.plannerEvents.first()
        val habits = productivityRepo.habits.first()
        val habitLogs = productivityRepo.habitLogs.first()
        val transactions = lifeModulesRepo.transactions.first()

        val conditionType = runCatching { AutomationConditionType.valueOf(rule.conditionType) }
            .getOrDefault(AutomationConditionType.ALWAYS)

        val conditionMet = evaluateCondition(
            conditionType = conditionType,
            tasks = tasks,
            goals = goals,
            events = events,
            habits = habits,
            habitLogs = habitLogs,
            transactions = transactions,
            monthlyBudgetPkr = prefs.monthlyBudgetPkr.toDouble(),
            todayEpochDay = LocalDate.now().toEpochDay()
        )

        if (!conditionMet) {
            val outcome = AutomationExecutionOutcome(
                status = "SKIPPED",
                message = "Condition '${conditionType.label}' not satisfied."
            )
            persistOutcome(rule, outcome, startedAt)
            return outcome
        }

        val outcome = runCatching {
            val action = runCatching { AutomationActionType.valueOf(rule.actionType) }
                .getOrDefault(AutomationActionType.POST_DIGEST_NOTIFICATION)
            val title = rule.actionTitle.ifBlank { rule.name }
            val body = rule.actionPayload.ifBlank { "Triggered by automation: ${rule.name}" }

            when (action) {
                AutomationActionType.CREATE_TASK -> {
                    productivityRepo.saveTask(
                        TaskEntity(
                            title = title,
                            description = body,
                            priority = TaskPriority.MEDIUM.name,
                            dueDateEpochDay = LocalDate.now().toEpochDay(),
                            category = "Automation"
                        )
                    )
                    AutomationExecutionOutcome("SUCCESS", "Created task \"$title\".")
                }
                AutomationActionType.CREATE_REMINDER -> {
                    val triggerAt = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(15)
                    val reminder = ReminderEntity(
                        title = title,
                        notes = body,
                        triggerAtMillis = triggerAt,
                        recurrence = RecurrenceType.NONE.name
                    )
                    val id = productivityRepo.saveReminder(reminder)
                    reminderScheduler.scheduleReminder(reminder.copy(id = id))
                    AutomationExecutionOutcome("SUCCESS", "Scheduled reminder \"$title\" in 15 min.")
                }
                AutomationActionType.CREATE_NOTE -> {
                    productivityRepo.saveNote(
                        NoteEntity(title = title, content = body, category = "Automation")
                    )
                    AutomationExecutionOutcome("SUCCESS", "Created note \"$title\".")
                }
                AutomationActionType.POST_DIGEST_NOTIFICATION -> {
                    postAutomationNotification(rule.id.toInt() + 40_000, title, body)
                    AutomationExecutionOutcome("SUCCESS", "Posted notification \"$title\".")
                }
                AutomationActionType.GENERATE_DAILY_REPORT_NOTE -> {
                    val openCount = tasks.count { !it.isCompleted }
                    val overdueCount = tasks.count {
                        !it.isCompleted && it.dueDateEpochDay != null && it.dueDateEpochDay < LocalDate.now().toEpochDay()
                    }
                    val fin = LifeModulesRepository.computeFinanceSummary(transactions)
                    val report = """
                        PDA Local Daily Report (${LocalDate.now()})
                        - Open Tasks: $openCount (Overdue: $overdueCount)
                        - Active Goals: ${goals.count { !it.isCompleted }}
                        - Habits Tracked: ${habits.size}
                        - Monthly Spend (PKR): ${"%,.0f".format(fin.monthlyExpensePkr)} / ${"%,.0f".format(prefs.monthlyBudgetPkr)}
                    """.trimIndent()
                    productivityRepo.saveNote(
                        NoteEntity(
                            title = "Daily Report • ${LocalDate.now()}",
                            content = report,
                            category = "Report"
                        )
                    )
                    AutomationExecutionOutcome("SUCCESS", "Saved local daily report note.")
                }
                AutomationActionType.RUN_AI_DAILY_PLAN -> {
                    val localReady = (aiProvider as? AiRouter)?.hasLocalFallbackReady() == true
                    if (!prefs.isExternalAiPermitted() && !localReady) {
                        AutomationExecutionOutcome(
                            "BLOCKED",
                            "External AI is blocked by Privacy Mode (${prefs.privacyMode.label}) and no local model is ready."
                        )
                    } else {
                        val prompt = "Create a concise 3-bullet action plan for today based on ${tasks.count { !it.isCompleted }} open tasks and ${goals.count { !it.isCompleted }} active goals."
                        val (reply, providerLabel) = aiProvider.streamForTask(
                            taskKind = AiTaskKind.SUMMARY,
                            history = emptyList(),
                            userMessage = prompt,
                            systemInstructionText = "You are PDA generating a concise daily plan note.",
                            onPartialText = {}
                        )
                        productivityRepo.saveNote(
                            NoteEntity(
                                title = "AI Plan • ${LocalDate.now()}",
                                content = "$reply\n\nGenerated via $providerLabel",
                                category = "Plan"
                            )
                        )
                        AutomationExecutionOutcome("SUCCESS", "Generated AI plan note via $providerLabel.")
                    }
                }
            }
        }.getOrElse { e ->
            val status = if (e is PrivacyBlockedException || e is SecurityException) "BLOCKED" else "FAILED"
            AutomationExecutionOutcome(status, e.message ?: "Automation execution error.")
        }

        // If MONTHLY and enabled, queue next month's one-time run
        if (rule.isEnabled && rule.triggerType == AutomationTriggerType.MONTHLY.name) {
            scheduleRule(rule)
        }
        persistOutcome(rule, outcome, startedAt)
        return outcome
    }

    private suspend fun persistOutcome(
        rule: AutomationRuleEntity,
        outcome: AutomationExecutionOutcome,
        startedAtMillis: Long
    ) {
        val now = System.currentTimeMillis()
        aiMemoryRepo.updateAutomationRule(
            rule.copy(
                lastRunAtMillis = now,
                lastRunStatus = outcome.status,
                isEnabled = if (rule.triggerType == AutomationTriggerType.ONE_TIME.name && outcome.status == "SUCCESS") false else rule.isEnabled
            )
        )
        aiMemoryRepo.recordAutomationRun(
            AutomationRunLogEntity(
                ruleId = rule.id,
                ruleName = rule.name,
                status = outcome.status,
                message = outcome.message,
                startedAtMillis = startedAtMillis,
                finishedAtMillis = now
            )
        )
    }

    private fun postAutomationNotification(notificationId: Int, title: String, body: String) {
        ReminderNotificationHelper.ensureChannel(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.POST_NOTIFICATIONS
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            context,
            notificationId,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(context, ReminderNotificationHelper.CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(notificationId, notif)
    }

    suspend fun draftRuleFromNaturalLanguage(prompt: String): Result<AutomationRuleEntity> = runCatching {
        val sys = """
            Convert the user's request into a single raw JSON automation rule with NO markdown fences.
            Fields:
            {"name":"...","description":"...","triggerType":"DAILY|WEEKLY|MONTHLY|ONE_TIME|MANUAL","hourOfDay":9,"minuteOfDay":0,"conditionType":"ALWAYS|IF_OVERDUE_TASKS|IF_OPEN_TASKS_GT_ZERO|IF_INCOMPLETE_GOAL|IF_UPCOMING_EVENT_TODAY|IF_HABIT_PENDING_TODAY|IF_BUDGET_EXCEEDED_PKR","actionType":"CREATE_TASK|CREATE_REMINDER|CREATE_NOTE|POST_DIGEST_NOTIFICATION|GENERATE_DAILY_REPORT_NOTE|RUN_AI_DAILY_PLAN","actionTitle":"...","actionPayload":"..."}
        """.trimIndent()
        val (reply, _) = aiProvider.streamForTask(
            taskKind = AiTaskKind.SUMMARY,
            history = emptyList(),
            userMessage = prompt,
            systemInstructionText = sys,
            onPartialText = {}
        )
        val obj = AssistantReplyParser.extractFirstJsonObject(reply)
        val trig = obj["triggerType"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val cond = obj["conditionType"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val act = obj["actionType"]?.jsonPrimitive?.contentOrNull.orEmpty()
        AutomationRuleEntity(
            name = obj["name"]?.jsonPrimitive?.contentOrNull?.ifBlank { prompt.take(36) } ?: prompt.take(36),
            description = obj["description"]?.jsonPrimitive?.contentOrNull ?: prompt,
            triggerType = AutomationTriggerType.entries.firstOrNull { it.name == trig }?.name
                ?: AutomationTriggerType.DAILY.name,
            hourOfDay = (obj["hourOfDay"]?.jsonPrimitive?.intOrNull ?: 9).coerceIn(0, 23),
            minuteOfDay = (obj["minuteOfDay"]?.jsonPrimitive?.intOrNull ?: 0).coerceIn(0, 59),
            conditionType = AutomationConditionType.entries.firstOrNull { it.name == cond }?.name
                ?: AutomationConditionType.ALWAYS.name,
            actionType = AutomationActionType.entries.firstOrNull { it.name == act }?.name
                ?: AutomationActionType.POST_DIGEST_NOTIFICATION.name,
            actionTitle = obj["actionTitle"]?.jsonPrimitive?.contentOrNull ?: "PDA Automation",
            actionPayload = obj["actionPayload"]?.jsonPrimitive?.contentOrNull ?: prompt,
            riskLevel = if (act == AutomationActionType.RUN_AI_DAILY_PLAN.name) "MEDIUM" else "LOW",
            requiresApproval = act == AutomationActionType.RUN_AI_DAILY_PLAN.name
        )
    }

    companion object {
        const val EXTRA_RULE_ID = "extra_automation_rule_id"
        const val SCHEDULED_DEDUP_WINDOW_MS = 60_000L
        private const val TAG_ALL_AUTOMATIONS = "pda_automation"

        private fun uniqueWorkName(ruleId: Long) = "pda_automation_rule_$ruleId"
        private fun ruleTag(ruleId: Long) = "pda_automation_tag_$ruleId"

        fun isDuplicateScheduledTrigger(
            rule: AutomationRuleEntity,
            nowMillis: Long,
            dedupWindowMs: Long = SCHEDULED_DEDUP_WINDOW_MS
        ): Boolean {
            val lastRun = rule.lastRunAtMillis ?: return false
            if (rule.lastRunStatus != "SUCCESS") return false
            return (nowMillis - lastRun) in 0L until dedupWindowMs
        }

        fun evaluateCondition(
            conditionType: AutomationConditionType,
            tasks: List<TaskEntity>,
            goals: List<GoalEntity>,
            events: List<PlannerEventEntity>,
            habits: List<HabitEntity>,
            habitLogs: List<HabitLogEntity>,
            transactions: List<FinanceTransactionEntity>,
            monthlyBudgetPkr: Double,
            todayEpochDay: Long
        ): Boolean = when (conditionType) {
            AutomationConditionType.ALWAYS -> true
            AutomationConditionType.IF_OVERDUE_TASKS ->
                tasks.any { !it.isCompleted && it.dueDateEpochDay != null && it.dueDateEpochDay < todayEpochDay }
            AutomationConditionType.IF_OPEN_TASKS_GT_ZERO ->
                tasks.any { !it.isCompleted }
            AutomationConditionType.IF_INCOMPLETE_GOAL ->
                goals.any { !it.isCompleted }
            AutomationConditionType.IF_UPCOMING_EVENT_TODAY ->
                events.any { it.dateEpochDay == todayEpochDay }
            AutomationConditionType.IF_HABIT_PENDING_TODAY ->
                habits.isNotEmpty() && habits.any { h ->
                    habitLogs.none { it.habitId == h.id && it.epochDay == todayEpochDay }
                }
            AutomationConditionType.IF_BUDGET_EXCEEDED_PKR -> {
                val summary = LifeModulesRepository.computeFinanceSummary(transactions)
                monthlyBudgetPkr > 0.0 && summary.monthlyExpensePkr > monthlyBudgetPkr
            }
        }

        fun computeNextTriggerMillis(rule: AutomationRuleEntity, nowMillis: Long): Long {
            val zone = ZoneId.systemDefault()
            val nowZoned = java.time.Instant.ofEpochMilli(nowMillis).atZone(zone)
            val nowDt = nowZoned.toLocalDateTime()
            val targetTime = LocalTime.of(rule.hourOfDay.coerceIn(0, 23), rule.minuteOfDay.coerceIn(0, 59))
            val trigger = runCatching { AutomationTriggerType.valueOf(rule.triggerType) }
                .getOrDefault(AutomationTriggerType.DAILY)

            val candidate: LocalDateTime = when (trigger) {
                AutomationTriggerType.DAILY, AutomationTriggerType.ONE_TIME -> {
                    val todayCandidate = LocalDateTime.of(nowDt.toLocalDate(), targetTime)
                    if (todayCandidate.atZone(zone).toInstant().toEpochMilli() > nowMillis) todayCandidate else todayCandidate.plusDays(1)
                }
                AutomationTriggerType.WEEKLY -> {
                    val dow = DayOfWeek.of(rule.dayOfWeek.coerceIn(1, 7))
                    var next = nowDt.with(TemporalAdjusters.nextOrSame(dow)).with(targetTime)
                    if (next.atZone(zone).toInstant().toEpochMilli() <= nowMillis) next = next.plusWeeks(1)
                    next
                }
                AutomationTriggerType.MONTHLY -> {
                    val requestedDom = rule.dayOfMonth.coerceIn(1, 31)
                    val baseDate = nowDt.toLocalDate()
                    val firstDom = requestedDom.coerceAtMost(baseDate.lengthOfMonth())
                    var next = LocalDateTime.of(baseDate.withDayOfMonth(firstDom), targetTime)
                    if (next.atZone(zone).toInstant().toEpochMilli() <= nowMillis) {
                        val nextMonthDate = baseDate.plusMonths(1)
                        val nextDom = requestedDom.coerceAtMost(nextMonthDate.lengthOfMonth())
                        next = LocalDateTime.of(nextMonthDate.withDayOfMonth(nextDom), targetTime)
                    }
                    next
                }
                AutomationTriggerType.MANUAL, AutomationTriggerType.APP_EVENT -> nowDt
            }
            return candidate.atZone(zone).toInstant().toEpochMilli().coerceAtLeast(nowMillis)
        }
    }
}

class AutomationWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val ruleId = inputData.getLong(AutomationEngine.EXTRA_RULE_ID, -1L)
        if (ruleId <= 0L) return Result.failure()

        val db = PdaDatabase.getInstance(applicationContext)
        val prodRepo = ProductivityRepository(db.productivityDao())
        val lifeRepo = LifeModulesRepository(db.lifeModulesDao())
        val aiRepo = AiAndMemoryRepository(db.aiAndMemoryDao())
        val prefsRepo = UserPreferencesRepository(applicationContext)
        val crypto = com.example.core.security.KeystoreCryptoManager(applicationContext)
        val localLlm = LocalLlmManager(applicationContext, aiRepo, prefsRepo)
        return try {
            val aiRouter = AiRouter(aiRepo, prefsRepo, crypto, localInferenceGateway = localLlm, appContext = applicationContext)
            val engine = AutomationEngine(
                context = applicationContext,
                productivityRepo = prodRepo,
                lifeModulesRepo = lifeRepo,
                aiMemoryRepo = aiRepo,
                preferencesRepo = prefsRepo,
                reminderScheduler = ReminderScheduler(applicationContext),
                aiProvider = aiRouter
            )

            val outcome = engine.runRuleById(ruleId, bypassApproval = false, isScheduledTrigger = true)
            when {
                outcome.status == "BLOCKED" -> Result.failure()
                outcome.status == "FAILED" && outcome.message.contains("not found", ignoreCase = true) -> Result.failure()
                outcome.status == "FAILED" -> if (runAttemptCount < 3) Result.retry() else Result.failure()
                else -> Result.success()
            }
        } finally {
            localLlm.shutdown()
        }
    }
}

class AutomationAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val ruleId = intent.getLongExtra(AutomationEngine.EXTRA_RULE_ID, -1L)
        if (ruleId <= 0L) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val wm = WorkManager.getInstance(context)
                val req = OneTimeWorkRequestBuilder<AutomationWorker>()
                    .setInputData(Data.Builder().putLong(AutomationEngine.EXTRA_RULE_ID, ruleId).build())
                    .build()
                wm.enqueueUniqueWork("pda_alarm_dispatch_$ruleId", ExistingWorkPolicy.REPLACE, req)
            } finally {
                pending.finish()
            }
        }
    }
}
