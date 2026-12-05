package com.example.core.messaging

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.telephony.SmsManager
import android.util.Base64
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.example.MainActivity
import com.example.R
import com.example.core.notifications.ReminderNotificationHelper
import com.example.core.security.KeystoreCryptoManager
import com.example.data.local.entity.IntegrationKind
import com.example.data.local.entity.QueuedMessageChannel
import com.example.data.local.entity.QueuedMessageEntity
import com.example.data.local.entity.QueuedMessageStatus
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.AiAndMemoryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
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
 * Enforces atomic DB processing claims, crash recovery of interrupted PROCESSING rows,
 * real SMS sent/delivered PendingIntent callbacks, network reconnection recovery,
 * and strict separation between SENT and DELIVERED.
 */
class OfflineMessageQueueManager(
    context: Context,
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
        val saved = aiMemoryRepo.getQueuedMessageById(id) ?: entity.copy(id = id)
        if (saved.preApproved && !saved.requiresFinalConfirmation && saved.status != QueuedMessageStatus.SENT.name && saved.status != QueuedMessageStatus.DELIVERED.name) {
            scheduleProcessing(saved)
        }
        return saved
    }

    suspend fun approveAndSchedule(messageId: Long): QueuedMessageEntity? {
        val msg = aiMemoryRepo.getQueuedMessageById(messageId) ?: return null
        if (msg.status in TERMINAL_OR_ACTIVE_STATUSES) return msg
        val channel = parseChannel(msg.channel)
        val nextStatus = when {
            msg.scheduledAtMillis > System.currentTimeMillis() + 5_000L -> QueuedMessageStatus.SCHEDULED
            channel.requiresInternet && !isNetworkConnected() -> QueuedMessageStatus.WAITING_FOR_INTERNET
            else -> QueuedMessageStatus.PENDING
        }
        val updated = msg.copy(
            preApproved = true,
            requiresFinalConfirmation = false,
            status = nextStatus.name,
            lastError = ""
        )
        aiMemoryRepo.updateQueuedMessage(updated)
        scheduleProcessing(updated)
        return updated
    }

    suspend fun cancelMessage(messageId: Long): Boolean {
        val msg = aiMemoryRepo.getQueuedMessageById(messageId) ?: return false
        if (msg.status == QueuedMessageStatus.SENT.name ||
            msg.status == QueuedMessageStatus.DELIVERED.name ||
            msg.status == QueuedMessageStatus.PROCESSING.name
        ) {
            return false
        }
        aiMemoryRepo.updateQueuedMessage(msg.copy(status = QueuedMessageStatus.CANCELLED.name))
        runCatching { WorkManager.getInstance(appContext).cancelUniqueWork(workName(messageId)) }
        return true
    }

    suspend fun updateDraft(messageId: Long, recipient: String, subject: String, body: String): Boolean {
        val msg = aiMemoryRepo.getQueuedMessageById(messageId) ?: return false
        if (msg.status in TERMINAL_OR_ACTIVE_STATUSES || msg.status == QueuedMessageStatus.EXPIRED.name) {
            return false
        }
        val updated = msg.copy(
            recipient = recipient.trim(),
            subject = subject.trim(),
            body = body.trim()
        )
        aiMemoryRepo.updateQueuedMessage(updated)
        if (updated.preApproved && !updated.requiresFinalConfirmation) {
            scheduleProcessing(updated)
        }
        return true
    }

    fun scheduleProcessing(msg: QueuedMessageEntity, extraDelayMillis: Long = 0L) {
        val channel = parseChannel(msg.channel)
        val delayMs = ((msg.scheduledAtMillis - System.currentTimeMillis()).coerceAtLeast(0L) + extraDelayMillis)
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
        runCatching {
            WorkManager.getInstance(appContext).enqueueUniqueWork(
                workName(msg.id),
                ExistingWorkPolicy.REPLACE,
                request
            )
        }
    }

    /**
     * Recovers both pending items and interrupted PROCESSING rows after process crash or reboot.
     */
    suspend fun recoverPendingAfterRestart(staleProcessingAgeMs: Long = 0L) {
        val now = System.currentTimeMillis()
        val all = aiMemoryRepo.getQueuedMessagesSync()
        for (msg in all) {
            if (msg.status == QueuedMessageStatus.PROCESSING.name) {
                val age = now - msg.updatedAtMillis
                if (age < staleProcessingAgeMs) continue
                val recovered = resolveCrashedProcessingMessage(msg, isNetworkConnected())
                aiMemoryRepo.updateQueuedMessage(recovered)
                if (recovered.status == QueuedMessageStatus.PENDING.name ||
                    recovered.status == QueuedMessageStatus.WAITING_FOR_INTERNET.name
                ) {
                    scheduleProcessing(recovered, extraDelayMillis = computeBackoffMillis(recovered.retryCount))
                }
                continue
            }

            if (msg.preApproved && !msg.requiresFinalConfirmation && msg.status in RECOVERABLE_STATUSES) {
                if (msg.status == QueuedMessageStatus.FAILED.name && msg.retryCount >= msg.maxRetries) continue
                scheduleProcessing(msg)
            }
        }
    }

    suspend fun onConnectivityRestored() {
        if (!isNetworkConnected()) return
        val now = System.currentTimeMillis()
        val all = aiMemoryRepo.getQueuedMessagesSync()
        all.filter {
            it.preApproved && !it.requiresFinalConfirmation &&
                (it.status == QueuedMessageStatus.WAITING_FOR_INTERNET.name ||
                    (it.status == QueuedMessageStatus.FAILED.name && it.retryCount < it.maxRetries))
        }.forEach { msg ->
            val nextStatus = if (msg.scheduledAtMillis > now + 5_000L) {
                QueuedMessageStatus.SCHEDULED
            } else {
                QueuedMessageStatus.PENDING
            }
            val reset = msg.copy(status = nextStatus.name)
            aiMemoryRepo.updateQueuedMessage(reset)
            scheduleProcessing(reset)
        }
    }

    suspend fun processSingleMessage(messageId: Long): QueueDispatchOutcome {
        val initial = aiMemoryRepo.getQueuedMessageById(messageId)
            ?: return QueueDispatchOutcome(QueuedMessageStatus.CANCELLED, "Queued item no longer exists.")

        if (initial.status in TERMINAL_OR_ACTIVE_STATUSES) {
            return QueueDispatchOutcome(
                runCatching { QueuedMessageStatus.valueOf(initial.status) }.getOrDefault(QueuedMessageStatus.SENT),
                "Skipped duplicate execution (already ${initial.status}).",
                initial.externalMessageId
            )
        }

        val now = System.currentTimeMillis()
        if (now - initial.scheduledAtMillis > TimeUnit.DAYS.toMillis(7)) {
            aiMemoryRepo.updateQueuedMessage(
                initial.copy(status = QueuedMessageStatus.EXPIRED.name, lastError = "Expired after 7 days past schedule.")
            )
            return QueueDispatchOutcome(QueuedMessageStatus.EXPIRED, "Message expired.")
        }

        if (!initial.preApproved || initial.requiresFinalConfirmation) {
            aiMemoryRepo.updateQueuedMessage(initial.copy(status = QueuedMessageStatus.WAITING_FOR_APPROVAL.name))
            return QueueDispatchOutcome(QueuedMessageStatus.WAITING_FOR_APPROVAL, "Awaiting explicit user approval.")
        }

        val channel = parseChannel(initial.channel)
        val prefs = preferencesRepo.preferencesFlow.first()
        if (prefs.offlineModeEnabled || prefs.masterExternalLockdown || !prefs.isExternalIntegrationPermitted()) {
            if (channel.requiresInternet) {
                aiMemoryRepo.updateQueuedMessage(
                    initial.copy(
                        status = QueuedMessageStatus.WAITING_FOR_INTERNET.name,
                        lastError = "Paused by Offline Mode or Privacy Lockdown."
                    )
                )
                return QueueDispatchOutcome(QueuedMessageStatus.WAITING_FOR_INTERNET, "Paused by Offline/Privacy mode.")
            }
        }

        if (channel.requiresInternet && !isNetworkConnected()) {
            aiMemoryRepo.updateQueuedMessage(initial.copy(status = QueuedMessageStatus.WAITING_FOR_INTERNET.name))
            return QueueDispatchOutcome(QueuedMessageStatus.WAITING_FOR_INTERNET, "Waiting for internet connectivity.")
        }

        // Atomic DB claim prevents concurrent WorkManager/connectivity triggers from double-sending
        val claimed = aiMemoryRepo.claimQueuedMessageForProcessing(messageId, CLAIMABLE_STATUSES)
        if (!claimed) {
            val latest = aiMemoryRepo.getQueuedMessageById(messageId)
            val status = latest?.let { runCatching { QueuedMessageStatus.valueOf(it.status) }.getOrNull() }
                ?: QueuedMessageStatus.PROCESSING
            return QueueDispatchOutcome(status, "Skipped concurrent duplicate claim.", latest?.externalMessageId.orEmpty())
        }

        val msg = aiMemoryRepo.getQueuedMessageById(messageId) ?: initial
        if (msg.body.isBlank() || (channel != QueuedMessageChannel.TELEGRAM && msg.recipient.isBlank())) {
            val invalidMsg = msg.copy(
                status = QueuedMessageStatus.FAILED.name,
                retryCount = msg.maxRetries,
                externalMessageId = "",
                lastError = "Recipient and message body must not be blank."
            )
            aiMemoryRepo.updateQueuedMessage(invalidMsg)
            return QueueDispatchOutcome(QueuedMessageStatus.FAILED, "Recipient and message body must not be blank.")
        }
        val outcome = dispatchToChannel(msg, channel)

        val currentAfterDispatch = aiMemoryRepo.getQueuedMessageById(messageId) ?: msg
        val alreadyTerminalByCallback = currentAfterDispatch.status == QueuedMessageStatus.SENT.name ||
            currentAfterDispatch.status == QueuedMessageStatus.DELIVERED.name ||
            currentAfterDispatch.status == QueuedMessageStatus.CANCELLED.name
        if (alreadyTerminalByCallback) {
            val resolvedStatus = runCatching { QueuedMessageStatus.valueOf(currentAfterDispatch.status) }
                .getOrDefault(QueuedMessageStatus.SENT)
            return QueueDispatchOutcome(resolvedStatus, outcome.message, currentAfterDispatch.externalMessageId)
        }

        val nextRetries = if (outcome.status == QueuedMessageStatus.FAILED) currentAfterDispatch.retryCount + 1 else currentAfterDispatch.retryCount
        val nextExternalId = if (outcome.status == QueuedMessageStatus.FAILED) {
            ""
        } else {
            outcome.externalId.ifBlank { currentAfterDispatch.externalMessageId }
        }
        aiMemoryRepo.updateQueuedMessage(
            currentAfterDispatch.copy(
                status = outcome.status.name,
                retryCount = nextRetries,
                externalMessageId = nextExternalId,
                lastError = if (outcome.status == QueuedMessageStatus.SENT ||
                    outcome.status == QueuedMessageStatus.DELIVERED ||
                    outcome.status == QueuedMessageStatus.PROCESSING
                ) "" else outcome.message
            )
        )
        aiMemoryRepo.logPrivacyAccess(
            category = "MESSAGE_QUEUE",
            actor = channel.label,
            detail = "${outcome.status.label} to ${currentAfterDispatch.recipient}: ${outcome.message}",
            allowed = outcome.status != QueuedMessageStatus.FAILED && outcome.status != QueuedMessageStatus.WAITING_FOR_AUTHENTICATION
        )
        if (outcome.status != QueuedMessageStatus.PROCESSING) {
            notifyOutcome(currentAfterDispatch, outcome.status, outcome.message)
        }
        return outcome
    }

    suspend fun handleSmsSentCallback(
        queueId: Long,
        resultCode: Int,
        partIndex: Int = 0,
        partCount: Int = 1
    ) {
        val msg = aiMemoryRepo.getQueuedMessageById(queueId) ?: return
        if (msg.status == QueuedMessageStatus.DELIVERED.name || msg.status == QueuedMessageStatus.CANCELLED.name) return
        val totalParts = partCount.coerceAtLeast(1)
        val partKey = "sent_${msg.id}_${msg.idempotencyKey}"
        if (resultCode == Activity.RESULT_OK) {
            if (totalParts > 1) {
                val ackCount = recordPartAck(partKey, partIndex)
                if (ackCount < totalParts) {
                    aiMemoryRepo.updateQueuedMessage(
                        msg.copy(
                            lastError = "Carrier accepted SMS part $ackCount/$totalParts."
                        )
                    )
                    return
                }
                clearPartAck(partKey)
            }
            aiMemoryRepo.updateQueuedMessage(
                msg.copy(
                    status = QueuedMessageStatus.SENT.name,
                    externalMessageId = "sms_sent:${msg.idempotencyKey}",
                    lastError = ""
                )
            )
            notifyOutcome(msg, QueuedMessageStatus.SENT, "Carrier accepted SMS (awaiting delivery report).")
        } else {
            clearPartAck(partKey)
            val errDetail = when (resultCode) {
                SmsManager.RESULT_ERROR_NO_SERVICE -> "Carrier reports No Service."
                SmsManager.RESULT_ERROR_RADIO_OFF -> "Cellular radio is off."
                SmsManager.RESULT_ERROR_NULL_PDU -> "SMS PDU failure."
                else -> "Carrier rejected SMS (code $resultCode)."
            }
            val partNote = if (totalParts > 1) " (part ${partIndex + 1}/$totalParts)" else ""
            val nextRetries = msg.retryCount + 1
            val failed = msg.copy(
                status = QueuedMessageStatus.FAILED.name,
                retryCount = nextRetries,
                externalMessageId = "",
                lastError = errDetail + partNote
            )
            aiMemoryRepo.updateQueuedMessage(failed)
            if (nextRetries < failed.maxRetries && failed.preApproved && !failed.requiresFinalConfirmation) {
                scheduleProcessing(failed, extraDelayMillis = computeBackoffMillis(nextRetries))
            }
            notifyOutcome(failed, QueuedMessageStatus.FAILED, errDetail + partNote)
        }
    }

    suspend fun handleSmsDeliveredCallback(
        queueId: Long,
        resultCode: Int,
        partIndex: Int = 0,
        partCount: Int = 1
    ) {
        val msg = aiMemoryRepo.getQueuedMessageById(queueId) ?: return
        if (msg.status == QueuedMessageStatus.CANCELLED.name) return
        val totalParts = partCount.coerceAtLeast(1)
        val partKey = "deliv_${msg.id}_${msg.idempotencyKey}"
        if (resultCode == Activity.RESULT_OK) {
            if (totalParts > 1) {
                val ackCount = recordPartAck(partKey, partIndex)
                if (ackCount < totalParts) return
                clearPartAck(partKey)
            }
            aiMemoryRepo.updateQueuedMessage(
                msg.copy(
                    status = QueuedMessageStatus.DELIVERED.name,
                    externalMessageId = "sms_delivered:${msg.idempotencyKey}",
                    lastError = ""
                )
            )
            notifyOutcome(msg, QueuedMessageStatus.DELIVERED, "Carrier confirmed SMS delivered to recipient.")
        } else {
            clearPartAck(partKey)
            aiMemoryRepo.updateQueuedMessage(
                msg.copy(
                    lastError = "Carrier delivery confirmation failed (code $resultCode); message remains SENT."
                )
            )
        }
    }

    private fun recordPartAck(key: String, partIndex: Int): Int = synchronized(partAckLock) {
        val prefs = appContext.getSharedPreferences(PREFS_MULTIPART_SMS, Context.MODE_PRIVATE)
        val updated = (prefs.getStringSet(key, emptySet()) ?: emptySet()).toMutableSet()
        updated.add(partIndex.toString())
        prefs.edit().putStringSet(key, updated).commit()
        updated.size
    }

    private fun clearPartAck(key: String) = synchronized(partAckLock) {
        val prefs = appContext.getSharedPreferences(PREFS_MULTIPART_SMS, Context.MODE_PRIVATE)
        prefs.edit().remove(key).commit()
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

    private suspend fun dispatchSms(msg: QueuedMessageEntity): QueueDispatchOutcome {
        if (msg.recipient.isBlank() || msg.body.isBlank()) {
            return QueueDispatchOutcome(QueuedMessageStatus.FAILED, "SMS recipient and body are required.")
        }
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
            val partCount = parts.size.coerceAtLeast(1)
            val baseReqCode = ((msg.id.toInt() and 0xFFFF) * 100).coerceAtLeast(100)

            fun buildPartPendingIntent(action: String, partIdx: Int, reqOffset: Int): PendingIntent {
                val intent = Intent(appContext, SmsStatusReceiver::class.java).apply {
                    this.action = action
                    data = Uri.parse("pda://sms/$action/${msg.id}/$partIdx")
                    putExtra(EXTRA_QUEUE_ID, msg.id)
                    putExtra(EXTRA_PART_INDEX, partIdx)
                    putExtra(EXTRA_PART_COUNT, partCount)
                }
                return PendingIntent.getBroadcast(
                    appContext,
                    baseReqCode + reqOffset + partIdx,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            }

            // Persist SMS handoff marker BEFORE invoking telephony IPC so crash mid-handoff cannot silently resend
            val submittedId = "sms_submitted:${msg.idempotencyKey}"
            aiMemoryRepo.updateQueuedMessage(
                msg.copy(
                    externalMessageId = submittedId,
                    lastError = ""
                )
            )

            try {
                if (partCount > 1) {
                    val sentList = ArrayList<PendingIntent>(partCount)
                    val deliveredList = ArrayList<PendingIntent>(partCount)
                    for (idx in 0 until partCount) {
                        sentList.add(buildPartPendingIntent(SmsStatusReceiver.ACTION_SMS_SENT, idx, 0))
                        deliveredList.add(buildPartPendingIntent(SmsStatusReceiver.ACTION_SMS_DELIVERED, idx, 10_000_000))
                    }
                    smsManager.sendMultipartTextMessage(msg.recipient, null, parts, sentList, deliveredList)
                } else {
                    val sentPi = buildPartPendingIntent(SmsStatusReceiver.ACTION_SMS_SENT, 0, 0)
                    val deliveredPi = buildPartPendingIntent(SmsStatusReceiver.ACTION_SMS_DELIVERED, 0, 10_000_000)
                    smsManager.sendTextMessage(msg.recipient, null, msg.body, sentPi, deliveredPi)
                }
            } catch (sendError: Throwable) {
                aiMemoryRepo.updateQueuedMessage(msg.copy(externalMessageId = ""))
                throw sendError
            }
            QueueDispatchOutcome(
                status = QueuedMessageStatus.PROCESSING,
                message = "Submitted SMS ($partCount part${if (partCount == 1) "" else "s"}) to carrier; awaiting sent & delivery callbacks.",
                externalId = submittedId
            )
        }.getOrElse { e ->
            QueueDispatchOutcome(QueuedMessageStatus.FAILED, e.localizedMessage ?: "SMS dispatch failed.")
        }
    }

    private suspend fun dispatchTelegram(msg: QueuedMessageEntity): QueueDispatchOutcome {
        if (msg.body.isBlank()) {
            return QueueDispatchOutcome(QueuedMessageStatus.FAILED, "Telegram message body must not be blank.")
        }
        val integrations = aiMemoryRepo.getExternalIntegrationsSync()
        val tg = integrations.firstOrNull {
            it.integrationType == IntegrationKind.TELEGRAM_BOT.name && it.enabled
        } ?: return QueueDispatchOutcome(
            QueuedMessageStatus.WAITING_FOR_AUTHENTICATION,
            "Telegram Bot integration is not configured."
        )
        val token = extractAccessToken(keystoreCrypto.readSecret(tg.secretSlot))
        if (token.isBlank()) {
            return QueueDispatchOutcome(
                QueuedMessageStatus.WAITING_FOR_AUTHENTICATION,
                "Telegram Bot token is missing in Keystore."
            )
        }
        val chatId = msg.recipient.ifBlank { tg.accountIdentifier }
        if (chatId.isBlank()) {
            return QueueDispatchOutcome(QueuedMessageStatus.FAILED, "Telegram chat_id recipient is missing.")
        }
        val base = KeystoreCryptoManager.validateHttpsEndpoint(tg.baseUrl.ifBlank { "https://api.telegram.org" })
            .getOrElse { return QueueDispatchOutcome(QueuedMessageStatus.FAILED, it.message ?: "Invalid Telegram base URL.") }
        val endpoint = "$base/bot$token/sendMessage"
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
            } else if (code == 401 || code == 403) {
                QueueDispatchOutcome(QueuedMessageStatus.WAITING_FOR_AUTHENTICATION, "Telegram Bot token unauthorized (HTTP $code).")
            } else {
                QueueDispatchOutcome(QueuedMessageStatus.FAILED, "Telegram HTTP $code: ${redactSecret(respBody.take(120), token)}")
            }
        }.getOrElse { e ->
            QueueDispatchOutcome(QueuedMessageStatus.FAILED, redactSecret(e.localizedMessage, token, "Telegram send failed."))
        }
    }

    private fun redactSecret(text: String?, secret: String, fallback: String = ""): String {
        val raw = text?.takeIf { it.isNotBlank() } ?: return fallback
        var sanitized = raw
        if (secret.isNotBlank()) {
            sanitized = sanitized.replace(secret, "[REDACTED]")
        }
        sanitized = sanitized.replace(Regex("/bot[0-9A-Za-z:_-]+"), "/bot[REDACTED]")
        return sanitized
    }

    private suspend fun dispatchWhatsAppCloud(msg: QueuedMessageEntity): QueueDispatchOutcome {
        val integrations = aiMemoryRepo.getExternalIntegrationsSync()
        val wa = integrations.firstOrNull {
            it.integrationType == IntegrationKind.WHATSAPP_CLOUD.name && it.enabled
        } ?: return QueueDispatchOutcome(
            QueuedMessageStatus.WAITING_FOR_AUTHENTICATION,
            "WhatsApp Business Cloud API is not configured. Official WhatsApp requires Meta Business Phone Number ID, access token, and template/24h session window compliance."
        )
        val token = extractAccessToken(keystoreCrypto.readSecret(wa.secretSlot))
        if (token.isBlank() || wa.accountIdentifier.isBlank()) {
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
                val wamid = runCatching {
                    val arr = json.parseToJsonElement(respBody).jsonObject["messages"] as? kotlinx.serialization.json.JsonArray
                    val first = arr?.firstOrNull() as? JsonObject
                    first?.get("id")?.let { (it as? JsonPrimitive)?.content }.orEmpty()
                }.getOrDefault("")
                QueueDispatchOutcome(
                    QueuedMessageStatus.SENT,
                    "WhatsApp Cloud API accepted message (delivery confirmation arrives separately via webhook).",
                    wamid.ifBlank { msg.idempotencyKey }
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
        val gmail = if (channel == QueuedMessageChannel.EMAIL) {
            integrations.firstOrNull { it.enabled && it.integrationType == IntegrationKind.GMAIL_API.name }
        } else null

        if (gmail != null) {
            val rawSecret = keystoreCrypto.readSecret(gmail.secretSlot)
            val bundle = runCatching {
                val raw = rawSecret?.trim().orEmpty()
                if (raw.startsWith("{")) {
                    json.decodeFromString<com.example.core.integrations.OAuthCredentialBundle>(raw)
                } else {
                    com.example.core.integrations.OAuthCredentialBundle(accessToken = raw)
                }
            }.getOrDefault(com.example.core.integrations.OAuthCredentialBundle())

            if (bundle.accessToken.isBlank()) {
                return QueueDispatchOutcome(
                    QueuedMessageStatus.WAITING_FOR_AUTHENTICATION,
                    "Gmail API requires an OAuth 2.0 Bearer token."
                )
            }
            val gmailBase = KeystoreCryptoManager.validateHttpsEndpoint(
                gmail.baseUrl.ifBlank { "https://gmail.googleapis.com/gmail/v1" }
            ).getOrElse {
                return QueueDispatchOutcome(QueuedMessageStatus.FAILED, it.message ?: "Invalid Gmail API URL.")
            }
            val sendEndpoint = if (gmailBase.endsWith("/messages/send")) gmailBase else "$gmailBase/users/me/messages/send"
            val safeTo = sanitizeMimeHeaderValue(msg.recipient)
            val safeSubject = sanitizeMimeHeaderValue(msg.subject).ifBlank { "PDA Message" }
            if (safeTo.isBlank()) {
                return QueueDispatchOutcome(QueuedMessageStatus.FAILED, "Email recipient is blank or invalid.")
            }
            val mime = "To: $safeTo\r\nSubject: $safeSubject\r\nContent-Type: text/plain; charset=\"UTF-8\"\r\n\r\n${msg.body}"
            val raw = Base64.encodeToString(mime.toByteArray(Charsets.UTF_8), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            val payload = JsonObject(mapOf("raw" to JsonPrimitive(raw))).toString()
            return runCatching {
                var (code, respBody) = postJson(sendEndpoint, bundle.accessToken, payload)
                if (code == 401 && bundle.refreshToken.isNotBlank() && bundle.clientId.isNotBlank()) {
                    val refreshed = refreshOAuthBundle(bundle)
                    if (refreshed != null) {
                        keystoreCrypto.saveSecret(
                            gmail.secretSlot,
                            kotlinx.serialization.json.Json.encodeToString(
                                com.example.core.integrations.OAuthCredentialBundle.serializer(),
                                refreshed
                            )
                        )
                        val retry = postJson(sendEndpoint, refreshed.accessToken, payload)
                        code = retry.first
                        respBody = retry.second
                    }
                }
                if (code in 200..299) {
                    val sentId = runCatching {
                        json.parseToJsonElement(respBody).jsonObject["id"]?.jsonPrimitive?.content.orEmpty()
                    }.getOrDefault("")
                    QueueDispatchOutcome(QueuedMessageStatus.SENT, "Gmail API sent email.", sentId.ifBlank { msg.idempotencyKey })
                } else if (code == 401 || code == 403) {
                    QueueDispatchOutcome(QueuedMessageStatus.WAITING_FOR_AUTHENTICATION, "Gmail OAuth unauthorized (HTTP $code).")
                } else {
                    QueueDispatchOutcome(QueuedMessageStatus.FAILED, "Gmail HTTP $code: ${respBody.take(120)}")
                }
            }.getOrElse { e ->
                QueueDispatchOutcome(QueuedMessageStatus.FAILED, e.localizedMessage ?: "Gmail API request failed.")
            }
        }

        val target = integrations.firstOrNull {
            it.enabled && (it.integrationType == IntegrationKind.CUSTOM_WEBHOOK.name ||
                it.integrationType == IntegrationKind.CUSTOM_REST.name)
        } ?: return QueueDispatchOutcome(
            QueuedMessageStatus.WAITING_FOR_AUTHENTICATION,
            "No configured ${channel.label} connector found."
        )
        val validUrl = KeystoreCryptoManager.validateHttpsEndpoint(target.baseUrl)
            .getOrElse { return QueueDispatchOutcome(QueuedMessageStatus.FAILED, it.message ?: "Invalid HTTPS URL.") }
        val token = extractAccessToken(if (target.secretSlot.isNotBlank()) keystoreCrypto.readSecret(target.secretSlot) else null)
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
            val (code, respBody) = postJson(validUrl, token.ifBlank { null }, payload, msg.idempotencyKey)
            if (code in 200..299) {
                QueueDispatchOutcome(QueuedMessageStatus.SENT, "Accepted by endpoint (HTTP $code).", msg.idempotencyKey)
            } else {
                QueueDispatchOutcome(QueuedMessageStatus.FAILED, "Endpoint HTTP $code: ${respBody.take(120)}")
            }
        }.getOrElse { e ->
            QueueDispatchOutcome(QueuedMessageStatus.FAILED, e.localizedMessage ?: "HTTP dispatch failed.")
        }
    }

    private fun refreshOAuthBundle(
        bundle: com.example.core.integrations.OAuthCredentialBundle
    ): com.example.core.integrations.OAuthCredentialBundle? {
        val validEndpoint = KeystoreCryptoManager.validateHttpsEndpoint(
            bundle.tokenEndpoint.ifBlank { "https://oauth2.googleapis.com/token" }
        ).getOrNull() ?: return null
        val formBody = buildString {
            append("client_id=").append(java.net.URLEncoder.encode(bundle.clientId.trim(), "UTF-8"))
            append("&refresh_token=").append(java.net.URLEncoder.encode(bundle.refreshToken.trim(), "UTF-8"))
            append("&grant_type=refresh_token")
        }
        val conn = (URL(validEndpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15_000
            readTimeout = 15_000
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            setRequestProperty("User-Agent", "PDA-Android-Assistant")
        }
        return try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use {
                it.write(formBody)
                it.flush()
            }
            if (conn.responseCode !in 200..299) return null
            val text = conn.inputStream?.bufferedReader()?.use { it.readText() }.orEmpty()
            val obj = json.parseToJsonElement(text).jsonObject
            val newAccess = obj["access_token"]?.jsonPrimitive?.content.orEmpty()
            if (newAccess.isBlank()) return null
            val nextRefresh = obj["refresh_token"]?.jsonPrimitive?.content.orEmpty().ifBlank { bundle.refreshToken }
            bundle.copy(accessToken = newAccess, refreshToken = nextRefresh)
        } catch (_: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

    private fun extractAccessToken(rawSecret: String?): String {
        val raw = rawSecret?.trim().orEmpty()
        if (raw.startsWith("{")) {
            return runCatching {
                json.parseToJsonElement(raw).jsonObject["accessToken"]?.jsonPrimitive?.content.orEmpty()
            }.getOrDefault("")
        }
        return raw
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
        const val EXTRA_PART_INDEX = "extra_sms_part_index"
        const val EXTRA_PART_COUNT = "extra_sms_part_count"
        private const val TAG_QUEUE_WORK = "pda_offline_message_queue"
        private const val PREFS_MULTIPART_SMS = "pda_sms_multipart_state"
        private val partAckLock = Any()

        fun sanitizeMimeHeaderValue(value: String): String =
            value.replace("\r", "").replace("\n", "").trim()

        private val TERMINAL_OR_ACTIVE_STATUSES = setOf(
            QueuedMessageStatus.SENT.name,
            QueuedMessageStatus.DELIVERED.name,
            QueuedMessageStatus.CANCELLED.name,
            QueuedMessageStatus.PROCESSING.name
        )

        private val RECOVERABLE_STATUSES = setOf(
            QueuedMessageStatus.SCHEDULED.name,
            QueuedMessageStatus.PENDING.name,
            QueuedMessageStatus.WAITING_FOR_INTERNET.name,
            QueuedMessageStatus.WAITING_FOR_AUTHENTICATION.name,
            QueuedMessageStatus.FAILED.name
        )

        private val CLAIMABLE_STATUSES = listOf(
            QueuedMessageStatus.DRAFT.name,
            QueuedMessageStatus.SCHEDULED.name,
            QueuedMessageStatus.PENDING.name,
            QueuedMessageStatus.WAITING_FOR_INTERNET.name,
            QueuedMessageStatus.WAITING_FOR_AUTHENTICATION.name,
            QueuedMessageStatus.FAILED.name,
            QueuedMessageStatus.DELIVERY_UNCERTAIN.name
        )

        private fun workName(id: Long) = "pda_queued_msg_$id"

        private fun parseChannel(raw: String): QueuedMessageChannel =
            runCatching { QueuedMessageChannel.valueOf(raw) }.getOrDefault(QueuedMessageChannel.SMS)

        fun computeBackoffMillis(retryCount: Int): Long {
            val step = retryCount.coerceIn(0, 5)
            return TimeUnit.SECONDS.toMillis(15L shl step)
        }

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

        fun resolveCrashedProcessingMessage(
            msg: QueuedMessageEntity,
            internetAvailable: Boolean
        ): QueuedMessageEntity {
            val channel = parseChannel(msg.channel)
            if (msg.externalMessageId.startsWith("sms_submitted:") ||
                msg.externalMessageId.startsWith("sms_pending:")
            ) {
                return msg.copy(
                    status = QueuedMessageStatus.DELIVERY_UNCERTAIN.name,
                    lastError = "Interrupted after SMS handoff to carrier; verify delivery manually before retrying to prevent duplicate SMS."
                )
            }
            if (msg.externalMessageId.isNotBlank()) {
                return msg.copy(
                    status = QueuedMessageStatus.SENT.name,
                    lastError = "Recovered sent record after process restart."
                )
            }
            val nextRetries = msg.retryCount + 1
            if (nextRetries >= msg.maxRetries) {
                return msg.copy(
                    status = QueuedMessageStatus.FAILED.name,
                    retryCount = nextRetries,
                    externalMessageId = "",
                    lastError = "Interrupted during dispatch; max retry limit reached."
                )
            }
            val nextStatus = if (!msg.preApproved || msg.requiresFinalConfirmation) {
                QueuedMessageStatus.WAITING_FOR_APPROVAL
            } else if (channel.requiresInternet && !internetAvailable) {
                QueuedMessageStatus.WAITING_FOR_INTERNET
            } else {
                QueuedMessageStatus.PENDING
            }
            return msg.copy(
                status = nextStatus.name,
                retryCount = nextRetries,
                externalMessageId = "",
                lastError = "Recovered after interrupted processing."
            )
        }
    }
}
