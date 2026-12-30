package com.example.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FactCheck
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.components.PdaCard
import com.example.ui.components.PdaConfirmDialog
import com.example.ui.components.PdaEmptyState
import com.example.ui.components.PdaStatusChip
import com.example.ui.theme.LocalPdaColors
import com.example.ui.theme.PdaSpacing
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun AgentAuditLogScreen(
    viewModel: KnowledgeAndSettingsViewModel,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var showClearConfirmation by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(PdaSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(PdaSpacing.sm)
    ) {
        item(key = "audit_header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Agent Action Audit Log", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        text = "Every autonomous tool proposal, confirmation, and outcome is logged locally.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (state.auditLogs.isNotEmpty()) {
                    OutlinedButton(
                        onClick = { showClearConfirmation = true },
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Text("Clear")
                    }
                }
            }
        }

        if (state.auditLogs.isEmpty()) {
            item(key = "audit_empty") {
                PdaEmptyState(
                    icon = Icons.AutoMirrored.Rounded.FactCheck,
                    title = "No agent actions yet",
                    description = "Ask PDA Assistant to create tasks, reminders, notes, or search the web to see tool execution audits here."
                )
            }
        } else {
            items(items = state.auditLogs, key = { it.id }) { log ->
                val ts = Instant.ofEpochMilli(log.timestampMillis)
                    .atZone(ZoneId.systemDefault())
                    .format(DateTimeFormatter.ofPattern("MMM d, HH:mm"))
                PdaCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(log.toolName, style = MaterialTheme.typography.titleSmall)
                        PdaStatusChip(
                            label = log.status,
                            containerColor = when (log.status) {
                                "EXECUTED" -> LocalPdaColors.current.successContainer
                                "FAILED" -> MaterialTheme.colorScheme.errorContainer
                                else -> MaterialTheme.colorScheme.surfaceVariant
                            },
                            contentColor = when (log.status) {
                                "EXECUTED" -> LocalPdaColors.current.success
                                "FAILED" -> MaterialTheme.colorScheme.error
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    Text(log.plannedSummary, style = MaterialTheme.typography.bodyMedium)
                    if (log.resultSummary.isNotBlank()) {
                        Text(
                            text = log.resultSummary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = "$ts • ${log.parametersJson}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
    if (showClearConfirmation) {
        PdaConfirmDialog(
            title = "Clear agent audit history?",
            message = "This permanently removes the locally stored agent action history. This cannot be undone.",
            confirmLabel = "Clear History",
            isDestructive = true,
            onConfirm = {
                viewModel.clearAuditLogs()
                showClearConfirmation = false
            },
            onDismiss = { showClearConfirmation = false }
        )
    }

}
