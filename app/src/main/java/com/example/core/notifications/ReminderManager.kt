package com.example.core.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.MainActivity
import com.example.R
import com.example.data.local.PdaDatabase
import com.example.data.local.entity.RecurrenceType
import com.example.data.local.entity.ReminderEntity
import com.example.data.local.entity.ReminderStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.TimeUnit

object ReminderNotificationHelper {
    const val CHANNEL_ID = "pda_reminders_channel"
    const val EXTRA_REMINDER_ID = "extra_reminder_id"
    const val ACTION_SNOOZE_15M = "com.example.PDA_ACTION_SNOOZE_15M"
    const val ACTION_DISMISS = "com.example.PDA_ACTION_DISMISS"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "PDA Reminders",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Scheduled reminders and study alerts from PDA"
            }
            manager.createNotificationChannel(channel)
        }
    }

    fun showReminderNotification(context: Context, reminder: ReminderEntity) {
        ensureChannel(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            context,
            reminder.id.toInt(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val snoozeIntent = Intent(context, ReminderActionReceiver::class.java).apply {
            action = ACTION_SNOOZE_15M
            putExtra(EXTRA_REMINDER_ID, reminder.id)
        }
        val snoozePending = PendingIntent.getBroadcast(
            context,
            reminder.id.toInt() + 10000,
            snoozeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val dismissIntent = Intent(context, ReminderActionReceiver::class.java).apply {
            action = ACTION_DISMISS
            putExtra(EXTRA_REMINDER_ID, reminder.id)
        }
        val dismissPending = PendingIntent.getBroadcast(
            context,
            reminder.id.toInt() + 20000,
            dismissIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(reminder.title)
            .setContentText(reminder.notes.ifBlank { "PDA Reminder" })
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(openPending)
            .setAutoCancel(true)
            .addAction(0, "Snooze 15m", snoozePending)
            .addAction(0, "Dismiss", dismissPending)
            .build()

        NotificationManagerCompat.from(context).notify(reminder.id.toInt(), notification)
    }
}

class ReminderScheduler(private val context: Context) {
    fun scheduleReminder(reminder: ReminderEntity) {
        val delayMs = computeDelayMillis(reminder.triggerAtMillis, System.currentTimeMillis())
        val workData = Data.Builder()
            .putLong(ReminderNotificationHelper.EXTRA_REMINDER_ID, reminder.id)
            .build()
        val request = OneTimeWorkRequestBuilder<ReminderWorker>()
            .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
            .setInputData(workData)
            .addTag(workTag(reminder.id))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            uniqueWorkName(reminder.id),
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    fun cancelReminder(reminderId: Long) {
        WorkManager.getInstance(context).cancelUniqueWork(uniqueWorkName(reminderId))
        NotificationManagerCompat.from(context).cancel(reminderId.toInt())
    }

    companion object {
        fun computeDelayMillis(triggerAtMillis: Long, nowMillis: Long): Long =
            (triggerAtMillis - nowMillis).coerceAtLeast(0L)

        fun computeNextRecurrenceMillis(
            triggerAtMillis: Long,
            recurrence: RecurrenceType,
            anchorTriggerAtMillis: Long = triggerAtMillis,
            zone: ZoneId = ZoneId.systemDefault()
        ): Long? {
            if (recurrence == RecurrenceType.NONE) return null
            val currentZoned = Instant.ofEpochMilli(triggerAtMillis).atZone(zone)
            val effectiveAnchor = anchorTriggerAtMillis.takeIf { it > 0L } ?: triggerAtMillis
            val anchorZoned = Instant.ofEpochMilli(effectiveAnchor).atZone(zone)
            return when (recurrence) {
                RecurrenceType.NONE -> null
                RecurrenceType.DAILY -> currentZoned.plusDays(1).toInstant().toEpochMilli()
                RecurrenceType.WEEKLY -> currentZoned.plusWeeks(1).toInstant().toEpochMilli()
                RecurrenceType.MONTHLY -> {
                    val anchorDay = anchorZoned.dayOfMonth
                    val nextMonth = currentZoned.plusMonths(1)
                    val clampedDay = minOf(anchorDay, nextMonth.toLocalDate().lengthOfMonth())
                    nextMonth.withDayOfMonth(clampedDay).toInstant().toEpochMilli()
                }
            }
        }

        private fun uniqueWorkName(id: Long) = "pda_reminder_$id"
        private fun workTag(id: Long) = "pda_reminder_tag_$id"
    }
}

class ReminderWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val reminderId = inputData.getLong(ReminderNotificationHelper.EXTRA_REMINDER_ID, -1L)
        if (reminderId <= 0L) return Result.failure()

        val dao = PdaDatabase.getInstance(applicationContext).productivityDao()
        val reminder = dao.getReminderById(reminderId) ?: return Result.success()
        if (reminder.status == ReminderStatus.DISMISSED.name ||
            reminder.status == ReminderStatus.COMPLETED.name
        ) {
            return Result.success()
        }

        ReminderNotificationHelper.showReminderNotification(applicationContext, reminder)

        val recurrence = runCatching { RecurrenceType.valueOf(reminder.recurrence) }
            .getOrDefault(RecurrenceType.NONE)
        val anchor = reminder.anchorTriggerAtMillis.takeIf { it > 0L } ?: reminder.triggerAtMillis
        var nextTrigger = ReminderScheduler.computeNextRecurrenceMillis(
            triggerAtMillis = reminder.triggerAtMillis,
            recurrence = recurrence,
            anchorTriggerAtMillis = anchor
        )
        val now = System.currentTimeMillis()
        var iterations = 0
        while (nextTrigger != null && nextTrigger <= now && iterations < 366) {
            nextTrigger = ReminderScheduler.computeNextRecurrenceMillis(
                triggerAtMillis = nextTrigger,
                recurrence = recurrence,
                anchorTriggerAtMillis = anchor
            )
            iterations++
        }
        if (nextTrigger != null) {
            val updated = reminder.copy(
                triggerAtMillis = nextTrigger,
                status = ReminderStatus.SCHEDULED.name,
                snoozedUntilMillis = null,
                anchorTriggerAtMillis = anchor
            )
            dao.updateReminder(updated)
            ReminderScheduler(applicationContext).scheduleReminder(updated)
        }
        return Result.success()
    }
}

class ReminderActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val reminderId = intent.getLongExtra(ReminderNotificationHelper.EXTRA_REMINDER_ID, -1L)
        if (reminderId <= 0L) return

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val dao = PdaDatabase.getInstance(context).productivityDao()
                val reminder = dao.getReminderById(reminderId) ?: return@launch
                when (intent.action) {
                    ReminderNotificationHelper.ACTION_SNOOZE_15M -> {
                        val snoozeAt = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(15)
                        val anchor = reminder.anchorTriggerAtMillis.takeIf { it > 0L } ?: reminder.triggerAtMillis
                        val updated = reminder.copy(
                            triggerAtMillis = snoozeAt,
                            snoozedUntilMillis = snoozeAt,
                            status = ReminderStatus.SNOOZED.name,
                            anchorTriggerAtMillis = anchor
                        )
                        dao.updateReminder(updated)
                        ReminderScheduler(context).scheduleReminder(updated)
                        NotificationManagerCompat.from(context).cancel(reminderId.toInt())
                    }
                    ReminderNotificationHelper.ACTION_DISMISS -> {
                        dao.updateReminder(reminder.copy(status = ReminderStatus.DISMISSED.name))
                        ReminderScheduler(context).cancelReminder(reminderId)
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
