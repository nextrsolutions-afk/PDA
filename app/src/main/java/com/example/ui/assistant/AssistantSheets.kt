package com.example.ui.assistant

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material.icons.rounded.ThumbDown
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.ai.ToolRiskLevel
import com.example.core.voice.VoiceState
import com.example.data.local.entity.ChatMessageEntity
import com.example.data.local.entity.ConversationEntity
import com.example.ui.components.PdaCard
import com.example.ui.components.PdaMarkdownText
import com.example.ui.components.PdaSearchField
import com.example.ui.components.PdaStatusChip
import com.example.ui.navigation.PdaEmblem
import com.example.ui.theme.LocalPdaColors
import com.example.ui.theme.PdaSpacing

@Composable
internal fun VoiceStatusBar(
    voiceState: VoiceState,
    partialTranscript: String,
    voiceError: String?,
    onStopListening: () -> Unit,
    onStopSpeaking: () -> Unit,
    onDismissError: () -> Unit
) {
    Surface(
        color = if (voiceError != null) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = PdaSpacing.md, vertical = PdaSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Icon(Icons.Rounded.RecordVoiceOver, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(PdaSpacing.xs))
                val label = when {
                    voiceError != null -> voiceError
                    voiceState == VoiceState.LISTENING_WAKE_PHRASE -> "Listening for \"Hello PDA\"... $partialTranscript"
                    voiceState == VoiceState.LISTENING_COMMAND -> if (partialTranscript.isBlank()) "Listening..." else partialTranscript
                    voiceState == VoiceState.PROCESSING -> "Processing voice command..."
                    voiceState == VoiceState.SPEAKING -> "PDA is speaking..."
                    else -> ""
                }
                Text(label, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            when {
                voiceError != null -> IconButton(
                    onClick = onDismissError,
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "Dismiss voice error")
                }
                voiceState == VoiceState.LISTENING_COMMAND || voiceState == VoiceState.LISTENING_WAKE_PHRASE ->
                    TextButton(
                        onClick = onStopListening,
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) { Text("Stop") }
                voiceState == VoiceState.SPEAKING -> TextButton(
                    onClick = onStopSpeaking,
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Icon(Icons.Rounded.StopCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Stop")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AssistantWelcomeCard(
    isTemporary: Boolean,
    onPromptSelected: (String) -> Unit
) {
    val suggestions = listOf(
        "What do I have due today?",
        "Create a task for tomorrow to review my project plan",
        "Summarize my goals and habits progress",
        "Write a clean Kotlin coroutine example",
        "Log an expense of 1200 PKR for lunch"
    )
    PdaCard(
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(PdaSpacing.sm)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(PdaSpacing.sm)
            ) {
                PdaEmblem(size = 34.dp)
                Column {
                    Text(
                        text = if (isTemporary) "Temporary Private Chat" else "How can PDA help today?",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (isTemporary) {
                            "Incognito session: messages are never saved to history or memory."
                        } else {
                            "English, Urdu, & Roman Urdu • Tool actions always ask approval"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(PdaSpacing.xs),
                verticalArrangement = Arrangement.spacedBy(PdaSpacing.xs)
            ) {
                suggestions.forEach { suggestion ->
                    AssistChip(
                        onClick = { onPromptSelected(suggestion) },
                        modifier = Modifier.minimumInteractiveComponentSize(),
                        leadingIcon = {
                            Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(15.dp))
                        },
                        label = {
                            Text(
                                text = suggestion,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    )
                }
            }
        }
    }
}

@Composable
internal fun ChatMessageBubble(
    message: ChatMessageEntity,
    isLastAssistantMessage: Boolean,
    feedback: Boolean?,
    pendingTool: PendingToolAction?,
    onCopy: () -> Unit,
    onSpeak: () -> Unit,
    onRegenerate: () -> Unit,
    onFeedback: (Boolean?) -> Unit,
    onApproveTool: () -> Unit,
    onCancelTool: () -> Unit
) {
    val isUser = message.role == "USER"
    val isToolLog = message.role == "SYSTEM_TOOL"

    if (isToolLog) {
        PdaStatusChip(
            label = message.content,
            containerColor = LocalPdaColors.current.successContainer,
            contentColor = LocalPdaColors.current.success
        )
        return
    }

    if (isUser) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.End
        ) {
            Surface(
                shape = RoundedCornerShape(
                    topStart = 18.dp,
                    topEnd = 18.dp,
                    bottomStart = 18.dp,
                    bottomEnd = 6.dp
                ),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.widthIn(max = 520.dp)
            ) {
                Text(
                    text = message.content,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                )
            }
        }
        return
    }

    // AI Assistant clean message block (ChatGPT-inspired hierarchy)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 620.dp),
        horizontalAlignment = Alignment.Start
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(bottom = 4.dp)
        ) {
            PdaEmblem(size = 22.dp)
            Text(
                text = "PDA",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface
            )
        }

        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(PdaSpacing.md)) {
                PdaMarkdownText(
                    markdown = message.content,
                    textColor = MaterialTheme.colorScheme.onSurface
                )
            }
        }

        // 48dp accessible AI response action bar
        Row(
            modifier = Modifier.padding(top = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onCopy,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("msg_copy_${message.id}")
            ) {
                Icon(
                    imageVector = Icons.Rounded.ContentCopy,
                    contentDescription = "Copy response",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
            IconButton(
                onClick = onSpeak,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("msg_speak_${message.id}")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                    contentDescription = "Read response aloud",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
            if (isLastAssistantMessage) {
                IconButton(
                    onClick = onRegenerate,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("msg_regenerate_${message.id}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Regenerate response",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            IconButton(
                onClick = { onFeedback(if (feedback == true) null else true) },
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("msg_thumbs_up_${message.id}")
            ) {
                Icon(
                    imageVector = if (feedback == true) Icons.Rounded.ThumbUp else Icons.Outlined.ThumbUp,
                    contentDescription = "Helpful response",
                    tint = if (feedback == true) LocalPdaColors.current.success else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
            IconButton(
                onClick = { onFeedback(if (feedback == false) null else false) },
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("msg_thumbs_down_${message.id}")
            ) {
                Icon(
                    imageVector = if (feedback == false) Icons.Rounded.ThumbDown else Icons.Outlined.ThumbDown,
                    contentDescription = "Not helpful",
                    tint = if (feedback == false) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        if (pendingTool != null) {
            Spacer(modifier = Modifier.height(4.dp))
            val highestRisk = pendingTool.riskLevels.maxByOrNull { it.ordinal } ?: ToolRiskLevel.MEDIUM
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(PdaSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(PdaSpacing.xs)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (pendingTool.proposals.size > 1) {
                                "Multi-Step Action (${pendingTool.proposals.size} steps)"
                            } else {
                                "Action Proposal: ${pendingTool.proposals.first().tool}"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                        PdaStatusChip(
                            label = highestRisk.label,
                            containerColor = when (highestRisk) {
                                ToolRiskLevel.HIGH -> MaterialTheme.colorScheme.errorContainer
                                ToolRiskLevel.MEDIUM -> MaterialTheme.colorScheme.secondaryContainer
                                ToolRiskLevel.LOW -> LocalPdaColors.current.successContainer
                            },
                            contentColor = when (highestRisk) {
                                ToolRiskLevel.HIGH -> MaterialTheme.colorScheme.error
                                ToolRiskLevel.MEDIUM -> MaterialTheme.colorScheme.onSecondaryContainer
                                ToolRiskLevel.LOW -> LocalPdaColors.current.success
                            }
                        )
                    }
                    pendingTool.proposals.forEachIndexed { idx, step ->
                        val risk = pendingTool.riskLevels.getOrElse(idx) { ToolRiskLevel.MEDIUM }
                        Text(
                            text = if (pendingTool.proposals.size > 1) {
                                "${idx + 1}. [${step.tool} • ${risk.label}] ${step.summary}"
                            } else step.summary,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    if (!pendingTool.isResolved) {
                        Row(horizontalArrangement = Arrangement.spacedBy(PdaSpacing.xs)) {
                            Button(
                                onClick = onApproveTool,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("approve_tool_button")
                            ) {
                                Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(if (pendingTool.proposals.size > 1) "Approve All" else "Approve")
                            }
                            OutlinedButton(
                                onClick = onCancelTool,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("cancel_tool_button")
                            ) {
                                Text("Cancel")
                            }
                        }
                    } else if (!pendingTool.statusMessage.isNullOrBlank()) {
                        Text(
                            text = pendingTool.statusMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun AssistantHistorySheetContent(
    conversations: List<ConversationEntity>,
    archivedConversations: List<ConversationEntity> = emptyList(),
    showArchived: Boolean = false,
    onToggleShowArchived: (Boolean) -> Unit = {},
    activeConversationId: Long?,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    onNewChat: () -> Unit,
    onSelect: (Long) -> Unit,
    onRename: (ConversationEntity) -> Unit,
    onArchiveToggle: (ConversationEntity) -> Unit = {},
    onDelete: (ConversationEntity) -> Unit
) {
    val visibleList = if (showArchived) archivedConversations else conversations
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = PdaSpacing.md, vertical = PdaSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(PdaSpacing.sm)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (showArchived) "Archived (${archivedConversations.size})" else "Chat History (${conversations.size})",
                style = MaterialTheme.typography.titleLarge
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(
                    onClick = { onToggleShowArchived(!showArchived) },
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Text(if (showArchived) "Active (${conversations.size})" else "Archived (${archivedConversations.size})")
                }
                FilledTonalButton(
                    onClick = onNewChat,
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Text("New Chat")
                }
            }
        }
        PdaSearchField(
            query = searchQuery,
            onQueryChange = onSearchChange,
            placeholder = "Search conversations...",
            testTag = "history_search_input"
        )
        if (visibleList.isEmpty()) {
            Text(
                text = if (showArchived) "No archived conversations." else "No matching conversations yet.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = PdaSpacing.lg)
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(PdaSpacing.xs)
            ) {
                items(items = visibleList, key = { it.id }) { conv ->
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(conv.id) },
                        shape = MaterialTheme.shapes.small,
                        color = if (conv.id == activeConversationId) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                        } else MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = PdaSpacing.sm, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = conv.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (conv.modelName.isNotBlank()) {
                                    Text(
                                        text = conv.modelName,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            TextButton(
                                onClick = { onArchiveToggle(conv) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Text(if (conv.isArchived) "Restore" else "Archive")
                            }
                            IconButton(
                                onClick = { onRename(conv) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Rounded.Edit, contentDescription = "Rename conversation")
                            }
                            IconButton(
                                onClick = { onDelete(conv) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(
                                    Icons.Rounded.DeleteOutline,
                                    contentDescription = "Delete conversation",
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(PdaSpacing.md))
    }
}

@Composable
internal fun AssistantToolsSheetContent(
    isTemporaryMode: Boolean,
    onAttachDocument: () -> Unit,
    onPickImage: () -> Unit,
    onPromptWebResearch: () -> Unit,
    onPromptTaskPlan: () -> Unit,
    onToggleIncognito: () -> Unit,
    onOpenApiManagement: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = PdaSpacing.md, vertical = PdaSpacing.sm)
            .testTag("assistant_tools_sheet"),
        verticalArrangement = Arrangement.spacedBy(PdaSpacing.xs)
    ) {
        Text("Tools & Attachments", style = MaterialTheme.typography.titleLarge)
        Text(
            text = "Attach local context or choose a structured workflow.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(PdaSpacing.xxs))
        ToolSheetActionRow(
            icon = Icons.Rounded.UploadFile,
            title = "Attach Document (PDF, TXT, CSV, MD)",
            subtitle = "Extract text locally and ask questions safely",
            onClick = onAttachDocument,
            testTag = "tool_attach_document"
        )
        ToolSheetActionRow(
            icon = Icons.Rounded.Image,
            title = "Select Photo (Photo Picker)",
            subtitle = "Zero-permission media selection",
            onClick = onPickImage,
            testTag = "tool_pick_image"
        )
        ToolSheetActionRow(
            icon = Icons.Rounded.Public,
            title = "Web Research Prompt",
            subtitle = "Ask PDA to search verifiable sources",
            onClick = onPromptWebResearch
        )
        ToolSheetActionRow(
            icon = Icons.Rounded.Checklist,
            title = "Plan & Create Tasks",
            subtitle = "Draft structured tasks or reminders for approval",
            onClick = onPromptTaskPlan
        )
        ToolSheetActionRow(
            icon = Icons.Rounded.VisibilityOff,
            title = if (isTemporaryMode) "Exit Incognito Mode" else "Switch to Incognito Chat",
            subtitle = "Messages stay in memory only and are never saved",
            onClick = onToggleIncognito
        )
        ToolSheetActionRow(
            icon = Icons.Rounded.Key,
            title = "Manage AI Models & APIs",
            subtitle = "Configure Gemini, OpenAI, or Custom HTTPS endpoints",
            onClick = onOpenApiManagement
        )
        Spacer(modifier = Modifier.height(PdaSpacing.md))
    }
}

@Composable
private fun ToolSheetActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    testTag: String? = null
) {
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
        modifier = Modifier
            .fillMaxWidth()
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
    ) {
        Row(
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .padding(horizontal = PdaSpacing.md, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(PdaSpacing.sm)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
