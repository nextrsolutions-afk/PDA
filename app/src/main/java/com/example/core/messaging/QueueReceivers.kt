package com.example.core.messaging

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.core.ai.AiRouter
import com.example.core.automation.AutomationEngine
import com.example.core.focus.FocusModeManager
import com.example.core.integrations.BackupSyncCoordinator
import com.example.core.notifications.ReminderScheduler
import com.example.core.security.KeystoreCryptoManager
import com.example.core.voice.HelloPdaBus
import com.example.data.local.PdaDatabase
import com.example.data.local.entity.AutomationTriggerType
import com.example.data.local.entity.QueuedMessageStatus
import com.example.data.local.entity.RecurrenceType
import com.example.data.local.entity.ReminderStatus
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.AiAndMemoryRepository
import com.example.data.repository.LifeModulesRepository
import com.example.data.repository.ProductivityRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class QueuedMessageWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val queueId = inputData.getLong(OfflineMessageQueueManager.EXTRA_QUEUE_ID, -1L)
        if (queueId <= 0L) return Result.failure()

        val db = PdaDatabase.getInstance(applicationContext)
        val manager = OfflineMessageQueueManager(
            context = applicationContext,
            aiMemoryRepo = AiAndMemoryRepository(db.aiAndMemoryDao()),
            preferencesRepo = UserPreferencesRepository(applicationContext),
            keystoreCrypto = KeystoreCryptoManager(applicationContext)
        )
        val outcome = manager.processSingleMessage(queueId)
        val entity = db.aiAndMemoryDao().getQueuedMessageById(queueId)
        return when (outcome.status) {
            QueuedMessageStatus.WAITING_FOR_INTERNET -> Result.retry()
            QueuedMessageStatus.FAILED -> {
                if (entity != null && entity.retryCount < entity.maxRetries) Result.retry() else Result.failure()
            }
            else -> Result.success()
        }
    }
}

class SmsStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val queueId = intent.getLongExtra(OfflineMessageQueueManager.EXTRA_QUEUE_ID, -1L)
        if (queueId <= 0L) return
        val partIndex = intent.getIntExtra(OfflineMessageQueueManager.EXTRA_PART_INDEX, 0)
        val partCount = intent.getIntExtra(OfflineMessageQueueManager.EXTRA_PART_COUNT, 1)
        val action = intent.action ?: return
        val result = resultCode
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val db = PdaDatabase.getInstance(context)
                val manager = OfflineMessageQueueManager(
                    context = context,
                    aiMemoryRepo = AiAndMemoryRepository(db.aiAndMemoryDao()),
                    preferencesRepo = UserPreferencesRepository(context),
                    keystoreCrypto = KeystoreCryptoManager(context)
                )
                when (action) {
                    ACTION_SMS_SENT -> manager.handleSmsSentCallback(queueId, result, partIndex, partCount)
                    ACTION_SMS_DELIVERED -> manager.handleSmsDeliveredCallback(queueId, result, partIndex, partCount)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_SMS_SENT = "com.example.action.PDA_SMS_SENT"
        const val ACTION_SMS_DELIVERED = "com.example.action.PDA_SMS_DELIVERED"
    }
}

class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!isRecoveryAction(intent.action)) return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val db = PdaDatabase.getInstance(context)
                val prefsRepo = UserPreferencesRepository(context)
                val keystore = KeystoreCryptoManager(context)
                val aiRepo = AiAndMemoryRepository(db.aiAndMemoryDao())
                val prodRepo = ProductivityRepository(db.productivityDao())
                val lifeRepo = LifeModulesRepository(db.lifeModulesDao())
                val reminderScheduler = ReminderScheduler(context)

                // 1. Reschedule active reminders (advancing missed recurring reminders while preserving anchor)
                val now = System.currentTimeMillis()
                db.productivityDao().getAllRemindersSync().forEach { reminder ->
                    if (reminder.status == ReminderStatus.DISMISSED.name ||
                        reminder.status == ReminderStatus.COMPLETED.name
                    ) {
                        return@forEach
                    }
                    val recurrence = runCatching { RecurrenceType.valueOf(reminder.recurrence) }
                        .getOrDefault(RecurrenceType.NONE)
                    if (recurrence != RecurrenceType.NONE && reminder.triggerAtMillis <= now) {
                        val anchor = reminder.anchorTriggerAtMillis.takeIf { it > 0L } ?: reminder.triggerAtMillis
                        var next = ReminderScheduler.computeNextRecurrenceMillis(
                            triggerAtMillis = reminder.triggerAtMillis,
                            recurrence = recurrence,
                            anchorTriggerAtMillis = anchor
                        )
                        var guard = 0
                        while (next != null && next <= now && guard < 366) {
                            next = ReminderScheduler.computeNextRecurrenceMillis(next, recurrence, anchor)
                            guard++
                        }
                        if (next != null) {
                            val updated = reminder.copy(
                                triggerAtMillis = next,
                                status = ReminderStatus.SCHEDULED.name,
                                snoozedUntilMillis = null,
                                anchorTriggerAtMillis = anchor
                            )
                            db.productivityDao().updateReminder(updated)
                            reminderScheduler.scheduleReminder(updated)
                        }
                    } else {
                        reminderScheduler.scheduleReminder(reminder)
                    }
                }

                // 2. Reschedule enabled automation rules unless emergency shutdown is active
                val prefs = prefsRepo.preferencesFlow.first()
                if (!prefs.emergencyAutomationShutdown) {
                    val engine = AutomationEngine(
                        context = context,
                        productivityRepo = prodRepo,
                        lifeModulesRepo = lifeRepo,
                        aiMemoryRepo = aiRepo,
                        preferencesRepo = prefsRepo,
                        reminderScheduler = reminderScheduler,
                        aiProvider = AiRouter(aiRepo, prefsRepo, keystore, appContext = context)
                    )
                    aiRepo.getAutomationRulesSync().filter { rule ->
                        rule.isEnabled && !(rule.triggerType == AutomationTriggerType.ONE_TIME.name &&
                            rule.oneTimeTriggerAtMillis != null &&
                            rule.oneTimeTriggerAtMillis < now &&
                            rule.lastRunStatus == "SUCCESS")
                    }.forEach { rule ->
                        engine.scheduleRule(rule)
                    }
                }

                // 3. Recover active or expired Focus Mode sessions
                FocusModeManager(context, prefsRepo, aiRepo).recoverExpiredSessionOnStartup()

                // 4. Recover pending offline queued messages
                val queueManager = OfflineMessageQueueManager(
                    context = context,
                    aiMemoryRepo = aiRepo,
                    preferencesRepo = prefsRepo,
                    keystoreCrypto = keystore
                )
                queueManager.recoverPendingAfterRestart(staleProcessingAgeMs = 0L)

                // 5. Re-arm scheduled encrypted Google Drive backup worker if enabled
                if (prefs.scheduledBackup.enabled) {
                    BackupSyncCoordinator.schedule(context, prefs.scheduledBackup)
                }

                HelloPdaBus.updateRunning(
                    false,
                    "Opt-in only: microphone never auto-starts on boot. Tap Start Listener in Phone Control when ready."
                )
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private const val ACTION_QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON"
        private const val ACTION_HTC_QUICKBOOT_POWERON = "com.htc.intent.action.QUICKBOOT_POWERON"

        fun isRecoveryAction(action: String?): Boolean = action in setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            ACTION_QUICKBOOT_POWERON,
            ACTION_HTC_QUICKBOOT_POWERON
        )
    }
}
