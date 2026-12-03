package com.example.core.focus

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.data.preferences.UserPreferencesRepository
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

data class FocusOperationResult(
    val active: Boolean,
    val dndApplied: Boolean,
    val message: String
)

/**
 * Manages PDA Focus Mode sessions, optional Android Do Not Disturb policy access,
 * automatic restoration of the prior interruption filter, and restart recovery.
 */
class FocusModeManager(
    private val context: Context,
    private val preferencesRepo: UserPreferencesRepository
) {
    private val appContext = context.applicationContext

    fun hasNotificationPolicyAccess(): Boolean {
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
        return nm.isNotificationPolicyAccessGranted
    }

    fun openNotificationPolicySettings() {
        val intent = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        appContext.startActivity(intent)
    }

    suspend fun startFocusSession(
        title: String,
        durationMinutes: Int,
        allowedActivities: String,
        enableSystemDndIfGranted: Boolean
    ): FocusOperationResult {
        val mins = durationMinutes.coerceIn(1, 720)
        val endMillis = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(mins.toLong())
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        var prevFilter = -1
        var dndApplied = false

        if (enableSystemDndIfGranted && nm != null && nm.isNotificationPolicyAccessGranted) {
            prevFilter = nm.currentInterruptionFilter
            nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
            dndApplied = nm.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_PRIORITY
        }

        preferencesRepo.startFocusSession(
            title = title,
            endMillis = endMillis,
            allowedActivities = allowedActivities.ifBlank { "Tasks, Notes, Offline Assistant" },
            previousInterruptionFilter = prevFilter
        )

        val request = OneTimeWorkRequestBuilder<FocusSessionEndWorker>()
            .setInitialDelay(mins.toLong(), TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(appContext).enqueueUniqueWork(
            UNIQUE_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request
        )

        val dndNote = when {
            dndApplied -> "System Do Not Disturb (Priority Only) activated."
            enableSystemDndIfGranted -> "In-app Focus Mode active. System DND was NOT modified because Notification Policy Access is not granted."
            else -> "In-app Focus Mode active without modifying system DND."
        }
        return FocusOperationResult(
            active = true,
            dndApplied = dndApplied,
            message = "Focus Mode \"$title\" started for $mins min. $dndNote"
        )
    }

    suspend fun stopFocusSession(): FocusOperationResult {
        val prefs = preferencesRepo.preferencesFlow.first()
        val prev = prefs.focusModePreviousInterruptionFilter
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        var restored = false
        if (prev >= 0 && nm != null && nm.isNotificationPolicyAccessGranted) {
            val targetFilter = when (prev) {
                NotificationManager.INTERRUPTION_FILTER_NONE -> NotificationManager.INTERRUPTION_FILTER_NONE
                NotificationManager.INTERRUPTION_FILTER_PRIORITY -> NotificationManager.INTERRUPTION_FILTER_PRIORITY
                NotificationManager.INTERRUPTION_FILTER_ALARMS -> NotificationManager.INTERRUPTION_FILTER_ALARMS
                NotificationManager.INTERRUPTION_FILTER_UNKNOWN -> NotificationManager.INTERRUPTION_FILTER_UNKNOWN
                else -> NotificationManager.INTERRUPTION_FILTER_ALL
            }
            nm.setInterruptionFilter(targetFilter)
            restored = true
        }
        preferencesRepo.clearFocusSession()
        WorkManager.getInstance(appContext).cancelUniqueWork(UNIQUE_WORK_NAME)
        return FocusOperationResult(
            active = false,
            dndApplied = restored,
            message = if (restored) {
                "Focus Mode ended and previous Android interruption policy restored."
            } else {
                "Focus Mode ended."
            }
        )
    }

    suspend fun recoverExpiredSessionOnStartup() {
        val prefs = preferencesRepo.preferencesFlow.first()
        if (prefs.focusModeActive && prefs.focusModeEndMillis > 0L && System.currentTimeMillis() >= prefs.focusModeEndMillis) {
            stopFocusSession()
        }
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "pda_focus_session_end"
    }
}

class FocusSessionEndWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val manager = FocusModeManager(applicationContext, UserPreferencesRepository(applicationContext))
        manager.stopFocusSession()
        return Result.success()
    }
}
