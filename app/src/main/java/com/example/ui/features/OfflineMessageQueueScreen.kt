package com.example.ui.features

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Outbox
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.PdaAppContainer
import com.example.data.local.entity.QueuedMessageChannel
import com.example.data.local.entity.QueuedMessageEntity
import com.example.data.local.entity.QueuedMessageStatus
import com.example.ui.components.PdaCard
import com.example.ui.components.PdaEmptyState
import com.example.ui.components.PdaPrimaryButton
import com.example.ui.components.PdaSecondaryButton
import com.example.ui.components.PdaSectionHeader
import com.example.ui.components.PdaStatusChip
import com.example.ui.theme.LocalPdaColors
import com.example.ui.theme.PdaSpacing
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OfflineMessageQueueScreen(
    container: PdaAppContainer,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val messages by container.aiAndMemoryRepository.queuedMessages.collectAsStateWithLifecycle(emptyList())
    var permRefresh by remember { mutableIntStateOf(0) }
    val hasSmsPerm = remember(permRefresh) { container.deviceManager.hasPermission(Manifest.permission.SEND_SMS) }
    var statusBanner by remember { mutableStateOf<String?>(null) }
    var showComposeDialog by remember { mutableStateOf(false) }
    var editingMessage by remember { mutableStateOf<QueuedMessageEntity?>(null) }

    val smsPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        permRefresh++
        statusBanner = if (granted) "SEND_SMS permission granted." else "SEND_SMS permission denied. Use SMS Draft handoff instead."
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .testTag("offline_message_queue_screen"),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showComposeDialog = true },
                modifier = Modifier.testTag("compose_queued_message_fab")
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "Queue new message")
            }
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(PdaSpacing.md),
            verticalArrangement = Arrangement.spacedBy(PdaSpacing.md)
        ) {
            item(key = "queue_header") {
                PdaCard {
                    PdaSectionHeader(
                        title = "Offline Message Queue (${messages.size})",
                        subtitle = "Pre-approved API/SMS auto-send via WorkManager when ready; WhatsApp & unapproved drafts always ask confirmation"
                    )
                    Spacer(modifier = Modifier.height(PdaSpacing.xs))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        PdaStatusChip(
                            label = if (hasSmsPerm) "SMS Ready" else "SMS Permission Needed",
                            containerColor = if (hasSmsPerm) LocalPdaColors.current.successContainer else LocalPdaColors.current.warningContainer,
                            contentColor = if (hasSmsPerm) LocalPdaColors.current.success else MaterialTheme.colorScheme.onSurface
                        )
                        if (!hasSmsPerm) {
                            PdaSecondaryButton(
                                label = "Grant SMS",
                                onClick = { smsPermLauncher.launch(Manifest.permission.SEND_SMS) },
                                modifier = Modifier.testTag("grant_sms_permission_button")
                            )
                        }
                        PdaPrimaryButton(
                            label = "Queue",
                            icon = Icons.Rounded.Add,
                            onClick = { showComposeDialog = true }
                        )
                    }
                    statusBanner?.let { msg ->
                        Spacer(modifier = Modifier.height(6.dp))
                        PdaStatusChip(
                            label = msg,
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }

            if (messages.isEmpty()) {
                item(key = "queue_empty") {
                    PdaEmptyState(
                        icon = Icons.Rounded.Outbox,
                        title = "No queued messages",
                        description = "Prepare or schedule SMS, Telegram, Email, Webhook, or WhatsApp drafts even offline.",
                        actionLabel = "Compose Queued Message",
                        onAction = { showComposeDialog = true }
                    )
                }
            } else {
                items(items = messages, key = { it.id }) { item ->
                    val statusEnum = runCatching { QueuedMessageStatus.valueOf(item.status) }
                        .getOrDefault(QueuedMessageStatus.DRAFT)
                    val channelEnum = runCatching { QueuedMessageChannel.valueOf(item.channel) }
                        .getOrDefault(QueuedMessageChannel.SMS)
                    val (bg, fg) = statusColorsFor(statusEnum)
                    val schedStr = Instant.ofEpochMilli(item.scheduledAtMillis)
                        .atZone(ZoneId.systemDefault())
                        .format(DateTimeFormatter.ofPattern("MMM d, HH:mm"))
                    val isTerminal = statusEnum == QueuedMessageStatus.SENT ||
                        statusEnum == QueuedMessageStatus.DELIVERED ||
                        statusEnum == QueuedMessageStatus.CANCELLED ||
                        statusEnum == QueuedMessageStatus.EXPIRED
                    val needsApproval = !item.preApproved ||
                        item.requiresFinalConfirmation ||
                        statusEnum == QueuedMessageStatus.WAITING_FOR_APPROVAL ||
                        statusEnum == QueuedMessageStatus.DRAFT

                    PdaCard(modifier = Modifier.testTag("queued_message_card_${item.id}")) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${channelEnum.label} -> ${item.recipient}",
                                    style = MaterialTheme.typography.titleSmall
                                )
                                Text(
                                    text = "Scheduled: $schedStr • Attempts: ${item.retryCount}/${item.maxRetries}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            PdaStatusChip(label = statusEnum.label, containerColor = bg, contentColor = fg)
                        }
                        if (item.subject.isNotBlank()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text("Subject: ${item.subject}", style = MaterialTheme.typography.labelMedium)
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(item.body, style = MaterialTheme.typography.bodySmall)
                        if (item.lastError.isNotBlank()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = item.lastError,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        if (item.externalMessageId.isNotBlank()) {
                            Text(
                                text = "Receipt ID: ${item.externalMessageId}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (!isTerminal) {
                                if (needsApproval) {
                                    OutlinedButton(
                                        onClick = {
                                            if (channelEnum == QueuedMessageChannel.SMS && !hasSmsPerm) {
                                                smsPermLauncher.launch(Manifest.permission.SEND_SMS)
                                            }
                                            scope.launch {
                                                val updated = container.offlineMessageQueueManager.approveAndSchedule(item.id)
                                                statusBanner = "Approved #${item.id} (${updated?.status ?: "SCHEDULED"})"
                                            }
                                        },
                                        modifier = Modifier.minimumInteractiveComponentSize()
                                    ) {
                                        Icon(Icons.Rounded.CheckCircle, contentDescription = null)
                                        Text(" Approve & Send")
                                    }
                                } else {
                                    OutlinedButton(
                                        onClick = {
                                            scope.launch {
                                                val outcome = container.offlineMessageQueueManager.processSingleMessage(item.id)
                                                statusBanner = "${outcome.status.label}: ${outcome.message}"
                                            }
                                        },
                                        modifier = Modifier.minimumInteractiveComponentSize()
                                    ) {
                                        Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = null)
                                        Text(
                                            if (statusEnum == QueuedMessageStatus.DELIVERY_UNCERTAIN || statusEnum == QueuedMessageStatus.FAILED) {
                                                " Retry Send"
                                            } else {
                                                " Dispatch Now"
                                            }
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { editingMessage = item },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(Icons.Rounded.Edit, contentDescription = "Edit queued draft")
                                }
                                IconButton(
                                    onClick = {
                                        scope.launch {
                                            container.offlineMessageQueueManager.cancelMessage(item.id)
                                            statusBanner = "Cancelled queued message #${item.id}."
                                        }
                                    },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(Icons.Rounded.Cancel, contentDescription = "Cancel queued message")
                                }
                            }
                            IconButton(
                                onClick = {
                                    scope.launch { container.aiAndMemoryRepository.deleteQueuedMessage(item.id) }
                                },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(
                                    Icons.Rounded.DeleteOutline,
                                    contentDescription = "Delete queued item",
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showComposeDialog) {
        ComposeQueuedMessageDialog(
            initial = null,
            hasSmsPermission = hasSmsPerm,
            onRequestSmsPermission = { smsPermLauncher.launch(Manifest.permission.SEND_SMS) },
            onDismiss = { showComposeDialog = false },
            onSave = { channel, recipient, subject, body, delayMinutes, preApproved ->
                scope.launch {
                    val trigger = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(delayMinutes.toLong().coerceAtLeast(0L))
                    val saved = container.offlineMessageQueueManager.enqueueMessage(
                        channel = channel,
                        recipient = recipient,
                        subject = subject,
                        body = body,
                        scheduledAtMillis = trigger,
                        preApproved = preApproved
                    )
                    statusBanner = "Queued ${channel.label} -> ${saved.recipient} (${saved.status})"
                    showComposeDialog = false
                }
            }
        )
    }

    editingMessage?.let { existing ->
        ComposeQueuedMessageDialog(
            initial = existing,
            hasSmsPermission = hasSmsPerm,
            onRequestSmsPermission = { smsPermLauncher.launch(Manifest.permission.SEND_SMS) },
            onDismiss = { editingMessage = null },
            onSave = { _, recipient, subject, body, _, _ ->
                scope.launch {
                    container.offlineMessageQueueManager.updateDraft(existing.id, recipient, subject, body)
                    statusBanner = "Updated queued message #${existing.id}."
                    editingMessage = null
                }
            }
        )
    }
}

@Composable
private fun statusColorsFor(status: QueuedMessageStatus) = when (status) {
    QueuedMessageStatus.SENT, QueuedMessageStatus.DELIVERED ->
        LocalPdaColors.current.successContainer to LocalPdaColors.current.success
    QueuedMessageStatus.FAILED, QueuedMessageStatus.EXPIRED ->
        MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.error
    QueuedMessageStatus.DELIVERY_UNCERTAIN ->
        LocalPdaColors.current.warningContainer to MaterialTheme.colorScheme.error
    QueuedMessageStatus.WAITING_FOR_APPROVAL, QueuedMessageStatus.WAITING_FOR_AUTHENTICATION, QueuedMessageStatus.WAITING_FOR_INTERNET ->
        LocalPdaColors.current.warningContainer to MaterialTheme.colorScheme.onSurface
    QueuedMessageStatus.PROCESSING, QueuedMessageStatus.PENDING, QueuedMessageStatus.SCHEDULED ->
        MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
    QueuedMessageStatus.DRAFT, QueuedMessageStatus.CANCELLED ->
        MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ComposeQueuedMessageDialog(
    initial: QueuedMessageEntity?,
    hasSmsPermission: Boolean,
    onRequestSmsPermission: () -> Unit,
    onDismiss: () -> Unit,
    onSave: (QueuedMessageChannel, String, String, String, Int, Boolean) -> Unit
) {
    var channel by remember(initial) {
        mutableStateOf(
            runCatching { QueuedMessageChannel.valueOf(initial?.channel ?: QueuedMessageChannel.SMS.name) }
                .getOrDefault(QueuedMessageChannel.SMS)
        )
    }
    var recipient by remember(initial) { mutableStateOf(initial?.recipient ?: "") }
    var subject by remember(initial) { mutableStateOf(initial?.subject ?: "") }
    var body by remember(initial) { mutableStateOf(initial?.body ?: "") }
    var delayStr by remember(initial) { mutableStateOf("0") }
    var preApproved by remember(initial) { mutableStateOf(initial?.preApproved ?: false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Queue Offline / Scheduled Message" else "Edit Queued Draft") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (initial == null) {
                    Text("Channel", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        QueuedMessageChannel.entries.forEach { ch ->
                            FilterChip(
                                selected = channel == ch,
                                onClick = {
                                    channel = ch
                                    if (ch == QueuedMessageChannel.WHATSAPP) preApproved = false
                                },
                                label = { Text(ch.label) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = recipient,
                    onValueChange = { recipient = it },
                    label = { Text("Recipient (Phone, Chat ID, or Email)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("queue_recipient_input")
                )
                if (channel == QueuedMessageChannel.EMAIL || channel == QueuedMessageChannel.CUSTOM_WEBHOOK) {
                    OutlinedTextField(
                        value = subject,
                        onValueChange = { subject = it },
                        label = { Text("Subject / Event Tag") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                OutlinedTextField(
                    value = body,
                    onValueChange = { body = it },
                    label = { Text("Message Body") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth().testTag("queue_body_input")
                )
                if (initial == null) {
                    OutlinedTextField(
                        value = delayStr,
                        onValueChange = { delayStr = it.filter { c -> c.isDigit() } },
                        label = { Text("Delay in minutes (0 = immediate/next online)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (channel == QueuedMessageChannel.WHATSAPP) {
                        Text(
                            text = "WhatsApp messages always require final confirmation before sending (or use WhatsApp Cloud API connector).",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Pre-approve auto-send", modifier = Modifier.weight(1f))
                            Switch(checked = preApproved, onCheckedChange = { preApproved = it })
                        }
                        if (preApproved && channel == QueuedMessageChannel.SMS && !hasSmsPermission) {
                            OutlinedButton(onClick = onRequestSmsPermission) {
                                Text("Grant SEND_SMS Permission First")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        channel,
                        recipient,
                        subject,
                        body,
                        delayStr.toIntOrNull() ?: 0,
                        preApproved && channel != QueuedMessageChannel.WHATSAPP
                    )
                },
                enabled = recipient.isNotBlank() && body.isNotBlank(),
                modifier = Modifier.testTag("queue_save_button")
            ) {
                Text(if (initial == null) "Save to Queue" else "Update Draft")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
