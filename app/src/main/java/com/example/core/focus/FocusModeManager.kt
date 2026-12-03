package com.example.core.focus

import android.Manifest
import android.app.AppOpsManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.MainActivity
import com.example.R
import com.example.data.local.entity.FocusAttemptLogEntity
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.AiAndMemoryRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

data class FocusOperationResult(
    val active: Boolean,
    val dndApplied: Boolean,
    val message: String
)

/**
 * Manages PDA Focus Mode sessions, optional Android Do Not Disturb policy access,
 * optional UsageStatsManager foreground distraction monitoring (default OFF),
 * automatic restoration of the prior interruption filter, and restart recovery.
 */
class FocusModeManager(
    private val context: Context,
    private val preferencesRepo: UserPreferencesRepository,
    private val aiMemoryRepo: AiAndMemoryRepository? = null
) {
    private val appContext = context.applicationContext
    private val monitorScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var monitorJob: Job? = null
    private val lastAlertByPackage = mutableMapOf<String, Long>()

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

    fun hasUsageStatsAccess(): Boolean {
        val appOps = appContext.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                appContext.packageName
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                appContext.packageName
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun openUsageAccessSettings() {
        val intent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { appContext.startActivity(intent) }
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

        val prefs = preferencesRepo.preferencesFlow.first()
        val monitoringActive = if (prefs.focusBlockingFeatureEnabled && hasUsageStatsAccess()) {
            startForegroundMonitorLoop()
            true
        } else {
            false
        }

        val dndNote = when {
            dndApplied -> "System Do Not Disturb (Priority Only) activated."
            enableSystemDndIfGranted -> "System DND not modified (Notification Policy Access not granted)."
            else -> "System DND unchanged."
        }
        val monitorNote = when {
            monitoringActive -> " UsageStats distraction alerts active."
            prefs.focusBlockingFeatureEnabled -> " Grant Usage Access to enable distraction alerts."
            else -> ""
        }
        return FocusOperationResult(
            active = true,
            dndApplied = dndApplied,
            message = "Focus Mode \"$title\" started for $mins min. $dndNote$monitorNote"
        )
    }

    suspend fun stopFocusSession(): FocusOperationResult {
        monitorJob?.cancel()
        monitorJob = null
        lastAlertByPackage.clear()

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
        NotificationManagerCompat.from(appContext).cancel(FOCUS_ALERT_NOTIFICATION_ID)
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
        } else if (prefs.focusModeActive && prefs.focusBlockingFeatureEnabled && hasUsageStatsAccess()) {
            startForegroundMonitorLoop()
        }
    }

    fun ensureMonitoringIfActive() {
        if (monitorJob?.isActive == true) return
        monitorScope.launch {
            val prefs = preferencesRepo.preferencesFlow.first()
            if (prefs.focusModeActive && prefs.focusBlockingFeatureEnabled && hasUsageStatsAccess()) {
                startForegroundMonitorLoop()
            }
        }
    }

    private fun startForegroundMonitorLoop() {
        monitorJob?.cancel()
        monitorJob = monitorScope.launch {
            while (isActive) {
                delay(MONITOR_INTERVAL_MS)
                val prefs = preferencesRepo.preferencesFlow.first()
                if (!prefs.focusModeActive || !prefs.focusBlockingFeatureEnabled) {
                    break
                }
                if (prefs.focusModeEndMillis > 0L && System.currentTimeMillis() >= prefs.focusModeEndMillis) {
                    stopFocusSession()
                    break
                }
                if (!hasUsageStatsAccess()) continue
                val blocked = parseBlockedPackages(prefs.focusBlockedPackagesCsv)
                if (blocked.isEmpty()) continue
                val fgPackage = detectForegroundPackage()
                if (shouldTriggerDistractionAlert(fgPackage, blocked, appContext.packageName)) {
                    val pkg = fgPackage!!
                    val now = System.currentTimeMillis()
                    val prevAlert = lastAlertByPackage[pkg] ?: 0L
                    if (now - prevAlert >= ALERT_COOLDOWN_MS) {
                        lastAlertByPackage[pkg] = now
                        val appLabel = resolveAppLabel(pkg)
                        aiMemoryRepo?.recordFocusAttempt(
                            FocusAttemptLogEntity(
                                sessionTitle = prefs.focusModeTitle,
                                packageName = pkg,
                                appLabel = appLabel,
                                actionTaken = "PROMPT_ALERT",
                                timestampMillis = now
                            )
                        )
                        postDistractionPromptNotification(prefs.focusModeTitle, appLabel)
                    }
                }
            }
        }
    }

    private fun detectForegroundPackage(nowMillis: Long = System.currentTimeMillis()): String? {
        val usm = appContext.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return null
        var latestPkg: String? = null
        var latestTime = 0L
        runCatching {
            val events = usm.queryEvents(nowMillis - 30_000L, nowMillis)
            val event = UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                val isForegroundEvent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    event.eventType == UsageEvents.Event.ACTIVITY_RESUMED
                } else {
                    @Suppress("DEPRECATION")
                    event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND
                }
                if (isForegroundEvent && event.timeStamp >= latestTime) {
                    latestTime = event.timeStamp
                    latestPkg = event.packageName
                }
            }
        }
        if (!latestPkg.isNullOrBlank()) return latestPkg
        return runCatching {
            usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, nowMillis - 60_000L, nowMillis)
                ?.maxByOrNull { it.lastTimeUsed }
                ?.packageName
        }.getOrNull()
    }

    private fun resolveAppLabel(packageName: String): String = runCatching {
        val pm = appContext.packageManager
        val info = pm.getApplicationInfo(packageName, 0)
        pm.getApplicationLabel(info).toString()
    }.getOrDefault(packageName)

    private fun postDistractionPromptNotification(sessionTitle: String, appLabel: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        ensureAlertChannel()
        val openIntent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            appContext,
            FOCUS_ALERT_NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(appContext, FOCUS_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Focus Check: Return to $sessionTitle")
            .setContentText("$appLabel is on your Focus distraction list. Tap to return to PDA.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(openPending)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(appContext).notify(FOCUS_ALERT_NOTIFICATION_ID, notification)
    }

    private fun ensureAlertChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = appContext.getSystemService(NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                FOCUS_CHANNEL_ID,
                "PDA Focus Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Return-to-focus prompts during active Focus Mode sessions"
            }
            nm.createNotificationChannel(channel)
        }
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "pda_focus_session_end"
        private const val FOCUS_CHANNEL_ID = "pda_focus_alerts_channel"
        private const val FOCUS_ALERT_NOTIFICATION_ID = 7401
        private const val MONITOR_INTERVAL_MS = 3_000L
        private const val ALERT_COOLDOWN_MS = 30_000L

        fun parseBlockedPackages(csv: String): Set<String> =
            csv.split(',', '\n', ';')
                .map { it.trim().lowercase() }
                .filter { it.isNotEmpty() && it.contains('.') }
                .toSet()

        fun shouldTriggerDistractionAlert(
            foregroundPackage: String?,
            blockedPackages: Set<String>,
            selfPackage: String
        ): Boolean {
            val pkg = foregroundPackage?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return false
            if (pkg == selfPackage.lowercase()) return false
            return pkg in blockedPackages
        }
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
