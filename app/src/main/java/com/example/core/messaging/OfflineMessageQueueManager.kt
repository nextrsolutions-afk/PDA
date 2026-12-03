package com.example.core.messaging

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.telephony.SmsManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.MainActivity
import com.example.R
import com.example.core.notifications.ReminderNotificationHelper
import com.example.core.security.KeystoreCryptoManager
import com.example.data.local.PdaDatabase
import com.example.data.local.entity.IntegrationKind
import com.example.data.local.entity.QueuedMessageChannel
import com.example.data.local.entity.QueuedMessageEntity
import com.example.data.local.entity.QueuedMessageStatus
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.AiAndMemoryRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.TimeUnit

data class QueueDispatchOutcome(
    val status: QueuedMessageStatus,
    val message: String,
    val externalId: String = ""
)

/**
 * Persistent, idempotent Offline Message Queue backed by Room + WorkManager.
 * Enforces user approval policy, connectivity/auth checks, duplicate-send prevention,
 * and strict distinction between SENT and DELIVERED.
 */
class OfflineMessageQueueManager(
    private val context: Context,
    private val aiMemoryRepo: AiAndMemoryRepository,
    private val preferencesRepo: UserPreferencesRepository,
    private val keystoreCrypto: KeystoreCryptoManager
) {
    private val appContext = context.applicationContext
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun enqueueMessage(
        channel: QueuedMessageChannel,
        recipient: String,
        subject: String,
        body: String,
        scheduledAtMillis: Long,
        preApproved: Boolean,
        idempotencyKey: String = UUID.randomUUID().toString()
    ): QueuedMessageEntity {
        val now = System.currentTimeMillis()
        val initialStatus = determineInitialStatus(
            channel = channel,
            scheduledAtMillis = scheduledAtMillis,
            nowMillis = now,
            preApproved = preApproved,
            internetAvailable = isNetworkConnected()
        )
        val entity = QueuedMessageEntity(
            idempotencyKey = idempotencyKey,
            channel = channel.name,
            recipient = recipient.trim(),
            subject = subject.trim(),
            body = body.trim(),
            scheduledAtMillis = scheduledAtMillis,
            status = initialStatus.name,
            preApproved = preApproved,
            requiresFinalConfirmation = !preApproved || channel == QueuedMessageChannel.WHATSAPP,
            createdAtMillis = now,
            updatedAtMillis = now
        )
        val id = aiMemoryRepo.enqueueMessage(entity)
        val saved = entity.copy(id = id)
        if (saved.preApproved && !saved.requiresFinalConfirmation) {
            scheduleProcessing(saved)
        }
        return saved
    }

    suspend fun approveAndSchedule(messageId: Long): QueuedMessageEntity? {
        val msg = aiMemoryRepo.getQueuedMessageById(messageId) ?: return null
        if (msg.status == QueuedMessageStatus.SENT.name ||
            msg.status == QueuedMessageStatus.DELIVERED.name ||
            msg.status == QueuedMessageStatus.CANCELLED.name
        ) {
            return msg
        }
        val channel = runCatching { QueuedMessageChannel.valueOf(msg.channel) }.getOrDefault(QueuedMessageChannel.SMS)
        val nextStatus = if (msg.scheduledAtMillis > System.currentTimeMillis() + 5_000L) {
            QueuedMessageStatus.SCHEDULED
        } else if (channel.requiresInternet && !isNetworkConnected()) {
            QueuedMessageStatus.WAITING_FOR_INTERNET
        } else {
            QueuedMessageStatus.PENDING
        }
        val updated = msg.copy(
            preApproved = true,
            requiresFinalConfirmation = false,
            status = nextStatus.name
        )
        aiMemoryRepo.updateQueuedMessage(updated)
        scheduleProcessing(updated)
        return updated
    }

    suspend fun cancelMessage(messageId: Long) {
        val msg = aiMemoryRepo.getQueuedMessageById(messageId) ?: return
        if (msg.status == QueuedMessageStatus.SENT.name || msg.status == QueuedMessageStatus.DELIVERED.name) return
        aiMemoryRepo.updateQueuedMessage(msg.copy(status = QueuedMessageStatus.CANCELLED.name))
        WorkManager.getInstance(appContext).cancelUniqueWork(workName(messageId))
    }

    suspend fun updateDraft(messageId: Long, recipient: String, subject: String, body: String) {
        val msg = aiMemoryRepo.getQueuedMessageById(messageId) ?: return
        if (msg.status == QueuedMessageStatus.SENT.name || msg.status == QueuedMessageStatus.DELIVERED.name) return
        aiMemoryRepo.updateQueuedMessage(
            msg.copy(
                recipient = recipient.trim(),
                subject = subject.trim(),
                body = body.trim()
            )
        )
    }

    fun scheduleProcessing(msg: QueuedMessageEntity) {
        val channel = runCatching { QueuedMessageChannel.valueOf(msg.channel) }.getOrDefault(QueuedMessageChannel.SMS)
        val delayMs = (msg.scheduledAtMillis - System.currentTimeMillis()).coerceAtLeast(0L)
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (channel.requiresInternet) NetworkType.CONNECTED else NetworkType.NOT_REQUIRED)
            .build()
        val data = Data.Builder().putLong(EXTRA_QUEUE_ID, msg.id).build()
        val request = OneTimeWorkRequestBuilder<QueuedMessageWorker>()
            .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .setInputData(data)
            .addTag(TAG_QUEUE_WORK)
            .build()
        WorkManager.getInstance(appContext).enqueueUniqueWork(
            workName(msg.id),
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    suspend fun recoverPendingAfterRestart() {
        val all = aiMemoryRepo.getQueuedMessagesSync()
        val recoverable = setOf(
            QueuedMessageStatus.SCHEDULED.name,
            QueuedMessageStatus.PENDING.name,
            QueuedMessageStatus.WAITING_FOR_INTERNET.name,
            QueuedMessageStatus.WAITING_FOR_AUTHENTICATION.name
        )
        all.filter { it.preApproved && !it.requiresFinalConfirmation && it.status in recoverable }
            .forEach { scheduleProcessing(it) }
    }

    suspend fun processSingleMessage(messageId: Long): QueueDispatchOutcome {
        val msg = aiMemoryRepo.getQueuedMessageById(messageId)
            ?: return QueueDispatchOutcome(QueuedMessageStatus.CANCELLED, "Queued item no longer exists.")

        // Duplicate prevention: never re-send already sent/delivered/cancelled/processing items
        if (msg.status == QueuedMessageStatus.SENT.name ||
            msg.status == QueuedMessageStatus.DELIVERED.name ||
            msg.status == QueuedMessageStatus.CANCELLED.name ||
            msg.status == QueuedMessageStatus.PROCESSING.name
        ) {
            return QueueDispatchOutcome(
                runCatching { QueuedMessageStatus.valueOf(msg.status) }.getOrDefault(QueuedMessageStatus.SENT),
                "Skipped duplicate execution (already ${msg.status}).",
                msg.externalMessageId
            )
        }

        val now = System.currentTimeMillis()
        if (now - msg.scheduledAtMillis > TimeUnit.DAYS.toMillis(7)) {
            aiMemoryRepo.updateQueuedMessage(
                msg.copy(status = QueuedMessageStatus.EXPIRED.name, lastError = "Expired after 7 days past schedule.")
            )
            return QueueDispatchOutcome(QueuedMessageStatus.EXPIRED, "Message expired.")
        }

        if (!msg.preApproved || msg.requiresFinalConfirmation) {
            aiMemoryRepo.updateQueuedMessage(msg.copy(status = QueuedMessageStatus.WAITING_FOR_APPROVAL.name))
            return QueueDispatchOutcome(QueuedMessageStatus.WAITING_FOR_APPROVAL, "Awaiting explicit user approval.")
        }

        val prefs = preferencesRepo.preferencesFlow.first()
        if (prefs.offlineModeEnabled || prefs.masterExternalLockdown || !prefs.isExternalIntegrationPermitted()) {
            val channel = runCatching { QueuedMessageChannel.valueOf(msg.channel) }.getOrDefault(QueuedMessageChannel.SMS)
            if (channel.requiresInternet) {
                aiMemoryRepo.updateQueuedMessage(
                    msg.copy(
                        status = QueuedMessageStatus.WAITING_FOR_INTERNET.name,
                        lastError = "Paused by Offline Mode or Privacy Lockdown."
                    )
                )
                return QueueDispatchOutcome(QueuedMessageStatus.WAITING_FOR_INTERNET, "Paused by Offline/Privacy mode.")
            }
        }

        val channel = runCatching { QueuedMessageChannel.valueOf(msg.channel) }.getOrDefault(QueuedMessageChannel.SMS)
        if (channel.requiresInternet && !isNetworkConnected()) {
            aiMemoryRepo.updateQueuedMessage(msg.copy(status = QueuedMessageStatus.WAITING_FOR_INTERNET.name))
            return QueueDispatchOutcome(QueuedMessageStatus.WAITING_FOR_INTERNET, "Waiting for internet connectivity.")
        }

        aiMemoryRepo.updateQueuedMessage(msg.copy(status = QueuedMessageStatus.PROCESSING.name))
        val outcome = dispatchToChannel(msg, channel)

        val nextRetries = if (outcome.status == QueuedMessageStatus.FAILED) msg.retryCount + 1 else msg.retryCount
        val finalStatus = if (outcome.status == QueuedMessageStatus.FAILED && nextRetries < msg.maxRetries) {
            QueuedMessageStatus.FAILED
        } else {
            outcome.status
        }
        aiMemoryRepo.updateQueuedMessage(
            msg.copy(
                status = finalStatus.name,
                retryCount = nextRetries,
                externalMessageId = outcome.externalId.ifBlank { msg.externalMessageId },
                lastError = if (outcome.status == QueuedMessageStatus.SENT || outcome.status == QueuedMessageStatus.DELIVERED) "" else outcome.message
            )
        )
        aiMemoryRepo.logPrivacyAccess(
            category = "MESSAGE_QUEUE",
            actor = channel.label,
            detail = "${finalStatus.label} to ${msg.recipient}: ${outcome.message}",
            allowed = outcome.status == QueuedMessageStatus.SENT || outcome.status == QueuedMessageStatus.DELIVERED
        )
        notifyOutcome(msg, finalStatus, outcome.message)
        return outcome
    }

    private suspend fun dispatchToChannel(
        msg: QueuedMessageEntity,
        channel: QueuedMessageChannel
    ): QueueDispatchOutcome = withContext(Dispatchers.IO) {
        when (channel) {
            QueuedMessageChannel.SMS -> dispatchSms(msg)
            QueuedMessageChannel.TELEGRAM -> dispatchTelegram(msg)
            QueuedMessageChannel.EMAIL, QueuedMessageChannel.CUSTOM_WEBHOOK -> dispatchWebhookOrEmail(msg, channel)
            QueuedMessageChannel.WHATSAPP -> dispatchWhatsAppCloud(msg)
        }
    }

    private fun dispatchSms(msg: QueuedMessageEntity): QueueDispatchOutcome {
        val hasSmsPerm = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.SEND_SMS
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasSmsPerm) {
            return QueueDispatchOutcome(
                QueuedMessageStatus.WAITING_FOR_AUTHENTICATION,
                "SEND_SMS runtime permission is not granted."
            )
        }
        return runCatching {
            val smsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                appContext.getSystemService(SmsManager::class.java)
            } else {
                @Suppress("DEPRECATION")
                SmsManager.getDefault()
            } ?: error("SmsManager unavailable on this device.")
            val parts = smsManager.divideMessage(msg.body)
            if (parts.size > 1) {
                smsManager.sendMultipartTextMessage(msg.recipient, null, parts, null, null)
            } else {
                smsManager.sendTextMessage(msg.recipient, null, msg.body, null, null)
            }
            QueueDispatchOutcome(
                status = QueuedMessageStatus.SENT,
                message = "Dispatched SMS to ${msg.recipient} (carrier delivery confirmation requires sent/delivery intents).",
                externalId = msg.idempotencyKey
            )
        }.getOrElse { e ->
            QueueDispatchOutcome(QueuedMessageStatus.FAILED, e.localizedMessage ?: "SMS dispatch failed.")
        }
    }

    private suspend fun dispatchTelegram(msg: QueuedMessageEntity): QueueDispatchOutcome {
        val integrations = aiMemoryRepo.getExternalIntegrationsSync()
        val tg = integrations.firstOrNull {
            it.integrationType == IntegrationKind.TELEGRAM_BOT.name && it.enabled
        } ?: return QueueDispatchOutcome(
            QueuedMessageStatus.WAITING_FOR_AUTHENTICATION,
            "Telegram Bot integration is not configured."
        )
        val token = keystoreCrypto.readSecret(tg.secretSlot)
        if (token.isNullOrBlank()) {
            return QueueDispatchOutcome(
                QueuedMessageStatus.WAITING_FOR_AUTHENTICATION,
                "Telegram Bot token is missing in Keystore."
            )
        }
        val chatId = msg.recipient.ifBlank { tg.accountIdentifier }
        if (chatId.isBlank()) {
            return QueueDispatchOutcome(QueuedMessageStatus.FAILED, "Telegram chat_id recipient is missing.")
        }
        val endpoint = "https://api.telegram.org/bot${token.trim()}/sendMessage"
        val payload = JsonObject(
            mapOf(
                "chat_id" to JsonPrimitive(chatId),
                "text" to JsonPrimitive(msg.body)
            )
        ).toString()
        return runCatching {
            val (code, respBody) = postJson(endpoint, null, payload)
            if (code in 200..299) {
                val obj = json.parseToJsonElement(respBody).jsonObject
                val ok = obj["ok"]?.jsonPrimitive?.booleanOrNull == true
                val msgId = obj["result"]?.jsonObject?.get("message_id")?.jsonPrimitive?.content ?: ""
                if (ok) {
                    QueueDispatchOutcome(QueuedMessageStatus.SENT, "Telegram API accepted message.", msgId)
                } else {
                    QueueDispatchOutcome(QueuedMessageStatus.FAILED, "Telegram API rejected payload.")
                }
            } else {
                QueueDispatchOutcome(QueuedMessageStatus.FAILED, "Telegram HTTP $code: ${respBody.take(120)}")
            }
        }.getOrElse { e ->
            QueueDispatchOutcome(QueuedMessageStatus.FAILED, e.localizedMessage ?: "Telegram send failed.")
        }
    }

    private suspend fun dispatchWhatsAppCloud(msg: QueuedMessageEntity): QueueDispatchOutcome {
        val integrations = aiMemoryRepo.getExternalIntegrationsSync()
        val wa = integrations.firstOrNull {
            it.integrationType == IntegrationKind.WHATSAPP_CLOUD.name && it.enabled
        } ?: return QueueDispatchOutcome(
            QueuedMessageStatus.WAITING_FOR_AUTHENTICATION,
            "WhatsApp Business Cloud API is not configured. Official WhatsApp requires Meta Business Phone Number ID, access token, and template/24h session window compliance."
        )
        val token = keystoreCrypto.readSecret(wa.secretSlot)
        if (token.isNullOrBlank() || wa.accountIdentifier.isBlank()) {
            return QueueDispatchOutcome(
                QueuedMessageStatus.WAITING_FOR_AUTHENTICATION,
                "WhatsApp Business Cloud access token or Phone Number ID is missing."
            )
        }
        val validBase = KeystoreCryptoManager.validateHttpsEndpoint(
            wa.baseUrl.ifBlank { "https://graph.facebook.com/v20.0" }
        ).getOrElse {
            return QueueDispatchOutcome(QueuedMessageStatus.FAILED, it.message ?: "Invalid WhatsApp endpoint.")
        }
        val endpoint = "$validBase/${wa.accountIdentifier.trim()}/messages"
        val payload = JsonObject(
            mapOf(
                "messaging_product" to JsonPrimitive("whatsapp"),
                "to" to JsonPrimitive(msg.recipient),
                "type" to JsonPrimitive("text"),
                "text" to JsonObject(mapOf("body" to JsonPrimitive(msg.body)))
            )
        ).toString()
        return runCatching {
            val (code, respBody) = postJson(endpoint, token, payload)
            if (code in 200..299) {
                QueueDispatchOutcome(
                    QueuedMessageStatus.SENT,
                    "WhatsApp Cloud API accepted message (delivery status arrives via webhook).",
                    msg.idempotencyKey
                )
            } else {
                QueueDispatchOutcome(QueuedMessageStatus.FAILED, "WhatsApp Cloud HTTP $code: ${respBody.take(140)}")
            }
        }.getOrElse { e ->
            QueueDispatchOutcome(QueuedMessageStatus.FAILED, e.localizedMessage ?: "WhatsApp Cloud request failed.")
        }
    }

    private suspend fun dispatchWebhookOrEmail(
        msg: QueuedMessageEntity,
        channel: QueuedMessageChannel
    ): QueueDispatchOutcome {
        val integrations = aiMemoryRepo.getExternalIntegrationsSync()
        val target = integrations.firstOrNull {
            it.enabled && (it.integrationType == IntegrationKind.CUSTOM_WEBHOOK.name ||
                it.integrationType == IntegrationKind.CUSTOM_REST.name ||
                (channel == QueuedMessageChannel.EMAIL && it.integrationType == IntegrationKind.GMAIL_API.name))
        } ?: return QueueDispatchOutcome(
            QueuedMessageStatus.WAITING_FOR_AUTHENTICATION,
            "No configured ${channel.label} connector found."
        )
        val validUrl = KeystoreCryptoManager.validateHttpsEndpoint(target.baseUrl)
            .getOrElse { return QueueDispatchOutcome(QueuedMessageStatus.FAILED, it.message ?: "Invalid HTTPS URL.") }
        val token = if (target.secretSlot.isNotBlank()) keystoreCrypto.readSecret(target.secretSlot) else null
        val payload = JsonObject(
            mapOf(
                "idempotencyKey" to JsonPrimitive(msg.idempotencyKey),
                "channel" to JsonPrimitive(channel.name),
                "recipient" to JsonPrimitive(msg.recipient),
                "subject" to JsonPrimitive(msg.subject),
                "body" to JsonPrimitive(msg.body)
            )
        ).toString()
        return runCatching {
            val (code, respBody) = postJson(validUrl, token, payload, msg.idempotencyKey)
            if (code in 200..299) {
                QueueDispatchOutcome(QueuedMessageStatus.SENT, "Accepted by endpoint (HTTP $code).", msg.idempotencyKey)
            } else {
                QueueDispatchOutcome(QueuedMessageStatus.FAILED, "Endpoint HTTP $code: ${respBody.take(120)}")
            }
        }.getOrElse { e ->
            QueueDispatchOutcome(QueuedMessageStatus.FAILED, e.localizedMessage ?: "HTTP dispatch failed.")
        }
    }

    private fun postJson(
        urlString: String,
        bearerToken: String?,
        payload: String,
        idempotencyKey: String? = null
    ): Pair<Int, String> {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15_000
            readTimeout = 15_000
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("User-Agent", "PDA-Android-Assistant")
            if (!bearerToken.isNullOrBlank()) {
                setRequestProperty("Authorization", "Bearer ${bearerToken.trim()}")
            }
            if (!idempotencyKey.isNullOrBlank()) {
                setRequestProperty("Idempotency-Key", idempotencyKey)
            }
        }
        return try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use {
                it.write(payload)
                it.flush()
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            code to stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        } finally {
            conn.disconnect()
        }
    }

    private fun notifyOutcome(msg: QueuedMessageEntity, status: QueuedMessageStatus, detail: String) {
        ReminderNotificationHelper.ensureChannel(appContext)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val intent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            appContext,
            (40_000 + msg.id).toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(appContext, ReminderNotificationHelper.CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("PDA Queue: ${status.label} (${msg.channel})")
            .setContentText("${msg.recipient}: ${detail.take(120)}")
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(appContext).notify((40_000 + msg.id).toInt(), notification)
    }

    fun isNetworkConnected(): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    companion object {
        const val EXTRA_QUEUE_ID = "extra_queue_id"
        private const val TAG_QUEUE_WORK = "pda_offline_message_queue"

        private fun workName(id: Long) = "pda_queued_msg_$id"

        fun determineInitialStatus(
            channel: QueuedMessageChannel,
            scheduledAtMillis: Long,
            nowMillis: Long,
            preApproved: Boolean,
            internetAvailable: Boolean
        ): QueuedMessageStatus = when {
            !preApproved || channel == QueuedMessageChannel.WHATSAPP -> QueuedMessageStatus.WAITING_FOR_APPROVAL
            scheduledAtMillis > nowMillis + 5_000L -> QueuedMessageStatus.SCHEDULED
            channel.requiresInternet && !internetAvailable -> QueuedMessageStatus.WAITING_FOR_INTERNET
            else -> QueuedMessageStatus.PENDING
        }
    }
}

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

class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val db = PdaDatabase.getInstance(context)
                val queueManager = OfflineMessageQueueManager(
                    context = context,
                    aiMemoryRepo = AiAndMemoryRepository(db.aiAndMemoryDao()),
                    preferencesRepo = UserPreferencesRepository(context),
                    keystoreCrypto = KeystoreCryptoManager(context)
                )
                queueManager.recoverPendingAfterRestart()
            } finally {
                pendingResult.finish()
            }
        }
    }
}
