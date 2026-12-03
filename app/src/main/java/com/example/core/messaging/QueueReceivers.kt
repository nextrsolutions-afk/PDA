package com.example.core.messaging

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.core.security.KeystoreCryptoManager
import com.example.core.voice.HelloPdaBus
import com.example.core.voice.HelloPdaWakeService
import com.example.data.local.PdaDatabase
import com.example.data.local.entity.QueuedMessageStatus
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.AiAndMemoryRepository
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
                    ACTION_SMS_SENT -> manager.handleSmsSentCallback(queueId, result)
                    ACTION_SMS_DELIVERED -> manager.handleSmsDeliveredCallback(queueId, result)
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
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val db = PdaDatabase.getInstance(context)
                val prefsRepo = UserPreferencesRepository(context)
                val queueManager = OfflineMessageQueueManager(
                    context = context,
                    aiMemoryRepo = AiAndMemoryRepository(db.aiAndMemoryDao()),
                    preferencesRepo = prefsRepo,
                    keystoreCrypto = KeystoreCryptoManager(context)
                )
                queueManager.recoverPendingAfterRestart(staleProcessingAgeMs = 0L)

                val prefs = prefsRepo.preferencesFlow.first()
                if (prefs.helloPdaBackgroundEnabled &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                ) {
                    if (Build.VERSION.SDK_INT >= 35) {
                        HelloPdaBus.updateRunning(
                            false,
                            "Android 15+ restricts microphone services on boot; tap Start Listener when ready"
                        )
                    } else {
                        runCatching { HelloPdaWakeService.start(context) }
                            .onFailure {
                                HelloPdaBus.updateRunning(false, "Tap Start Listener to resume after reboot")
                            }
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
