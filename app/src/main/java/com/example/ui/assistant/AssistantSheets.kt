package com.example.ui.assistant

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material.icons.rounded.ThumbDown
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.ai.AgentActivityState
import com.example.core.ai.AgentStepLog
import com.example.core.ai.AgentStepStatus
import com.example.core.ai.AttachmentType
import com.example.core.ai.ChatAttachment
import com.example.core.ai.ChatAttachmentCodec
import com.example.core.ai.DiscoveredModelInfo
import com.example.core.ai.ToolRiskLevel
import com.example.core.sharing.ExportFormat
import com.example.core.voice.VoiceState
import com.example.data.local.entity.AiProviderConfigEntity
import com.example.data.local.entity.ChatMessageEntity
import com.example.data.local.entity.ConversationEntity
import com.example.data.local.entity.MemoryEntity
import com.example.data.preferences.AssistantLanguage
import com.example.data.preferences.UserPreferences
import com.example.ui.components.PdaCard
import com.example.ui.components.PdaMarkdownText
import com.example.ui.components.PdaSearchField
import com.example.ui.components.PdaStatusChip
import com.example.ui.navigation.PdaEmblem
import com.example.ui.theme.LocalPdaColors
import com.example.ui.theme.PdaSpacing
import kotlinx.serialization.json.Json
import java.io.File

private val traceJsonCodec = Json { ignoreUnknownKeys = true }

@Composable
internal fun VoiceStatusBar(
    voiceState: VoiceState,
    voiceCaptureMode: VoiceCaptureMode,
    partialTranscript: String,
    voiceDraft: String,
    voiceRmsLevel: Float,
    voiceError: String?,
    onDraftChange: (String) -> Unit,
    onSendDraft: () -> Unit,
    onInsertDraftToComposer: (String) -> Unit,
    onRetryDirectSend: () -> Unit,
    onRetryEditCapture: () -> Unit,
    onStopListening: () -> Unit,
    onStopSpeaking: () -> Unit,
    onDismissCapture: () -> Unit,
    onOpenVoiceConversation: () -> Unit
) {
    val isError = voiceCaptureMode == VoiceCaptureMode.ERROR || voiceError != null
    val containerColor = when {
        isError -> MaterialTheme.colorScheme.errorContainer
        voiceCaptureMode == VoiceCaptureMode.PENDING_REVIEW -> MaterialTheme.colorScheme.secondaryContainer
        else -> MaterialTheme.colorScheme.primaryContainer
    }
    Surface(
        color = containerColor,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("voice_status_bar")
    ) {
        Column(
            modifier = Modifier.padding(horizontal = PdaSpacing.md, vertical = PdaSpacing.xs),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Rounded.RecordVoiceOver, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(PdaSpacing.xs))
                    val label = when {
                        isError -> voiceError ?: "Could not transcribe voice. Try again or type manually."
                        voiceCaptureMode == VoiceCaptureMode.RECORDING_FOR_EDIT ->
                            if (partialTranscript.isBlank()) "Listening (Transcribe to Edit)..." else partialTranscript
                        voiceCaptureMode == VoiceCaptureMode.RECORDING_FOR_DIRECT_SEND ->
                            if (partialTranscript.isBlank()) "Listening (Speak & Send)..." else partialTranscript
                        voiceCaptureMode == VoiceCaptureMode.WAITING_SEND ->
                            "Sending: \"$voiceDraft\""
                        voiceCaptureMode == VoiceCaptureMode.PENDING_REVIEW ->
                            "Transcript ready to review & edit"
                        voiceState == VoiceState.LISTENING_WAKE_PHRASE ->
                            "Listening for \"Hello PDA\"... $partialTranscript"
                        voiceState == VoiceState.LISTENING_COMMAND ->
                            if (partialTranscript.isBlank()) "Listening..." else partialTranscript
                        voiceState == VoiceState.PROCESSING -> "Processing voice command..."
                        voiceState == VoiceState.SPEAKING -> "PDA is speaking..."
                        else -> ""
                    }
                    Text(label, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (voiceState == VoiceState.SPEAKING) {
                        TextButton(
                            onClick = onStopSpeaking,
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Rounded.StopCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Stop")
                        }
                    } else if (voiceState == VoiceState.LISTENING_COMMAND || voiceState == VoiceState.LISTENING_WAKE_PHRASE) {
                        TextButton(
                            onClick = onStopListening,
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) { Text("Stop") }
                    } else {
                        IconButton(
                            onClick = onDismissCapture,
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "Close voice bar")
                        }
                    }
                }
            }

            if (voiceState == VoiceState.LISTENING_COMMAND || voiceState == VoiceState.LISTENING_WAKE_PHRASE) {
                val smoothRms by animateFloatAsState(targetValue = voiceRmsLevel.coerceIn(0.08f, 1f), label = "rms")
                LinearProgressIndicator(
                    progress = { smoothRms },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(CircleShape)
                )
            }

            if (voiceCaptureMode == VoiceCaptureMode.PENDING_REVIEW) {
                OutlinedTextField(
                    value = voiceDraft,
                    onValueChange = onDraftChange,
                    label = { Text("Edit voice transcript before sending") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("voice_draft_editor"),
                    maxLines = 4
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { onInsertDraftToComposer(voiceDraft) },
                        enabled = voiceDraft.isNotBlank(),
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Text("Edit in Box")
                    }
                    Button(
                        onClick = onSendDraft,
                        enabled = voiceDraft.isNotBlank(),
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .testTag("voice_send_draft_button")
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Send Transcript")
                    }
                }
            } else if (isError) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onRetryEditCapture,
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Text("Speak & Edit")
                    }
                    FilledTonalButton(
                        onClick = onRetryDirectSend,
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Text("Retry Send")
                    }
                    TextButton(
                        onClick = onOpenVoiceConversation,
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Text("Voice Mode")
                    }
                }
            }
        }
    }
}

@Composable
internal fun AgentActivityBanner(
    activity: AgentActivityState,
    onToggleExpand: () -> Unit
) {
    if (!activity.isRunning && activity.steps.isEmpty()) return
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
        shape = MaterialTheme.shapes.small,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = PdaSpacing.md, vertical = 4.dp)
            .clickable { onToggleExpand() }
            .testTag("agent_activity_banner")
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    if (activity.isRunning) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = activity.currentOperation.ifBlank { "Agent Activity (${activity.steps.size} steps)" },
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (activity.steps.isNotEmpty()) {
                            Text(
                                text = "${activity.steps.count { it.status == AgentStepStatus.COMPLETED }}/${activity.steps.size} steps completed",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                Icon(
                    imageVector = if (activity.isExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (activity.isExpanded) "Collapse agent steps" else "Expand agent steps"
                )
            }
            AnimatedVisibility(visible = activity.isExpanded && activity.steps.isNotEmpty()) {
                Column(
                    modifier = Modifier.padding(top = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    activity.steps.forEach { step ->
                        AgentStepRow(step)
                    }
                }
            }
        }
    }
}

@Composable
private fun AgentStepRow(step: AgentStepLog) {
    val pdaColors = LocalPdaColors.current
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        when (step.status) {
            AgentStepStatus.RUNNING -> CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
            AgentStepStatus.COMPLETED -> Icon(Icons.Rounded.Check, contentDescription = null, tint = pdaColors.success, modifier = Modifier.size(16.dp))
            AgentStepStatus.FAILED -> Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
            else -> Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Step ${step.stepNumber}: ${step.toolName} (${step.status.name.lowercase()})",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold)
            )
            Text(
                text = step.errorMessage.ifBlank { step.resultMessage.ifBlank { step.summary } },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun MemorySuggestionInlineBanner(
    suggestion: MemoryEntity,
    onApprove: () -> Unit,
    onDismiss: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.65f),
        shape = MaterialTheme.shapes.small,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = PdaSpacing.md, vertical = 4.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(Icons.Rounded.BookmarkAdd, contentDescription = null, modifier = Modifier.size(18.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("Remember this preference?", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold))
                Text(suggestion.content, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            TextButton(onClick = onApprove, modifier = Modifier.minimumInteractiveComponentSize()) {
                Text("Save")
            }
            IconButton(onClick = onDismiss, modifier = Modifier.minimumInteractiveComponentSize()) {
                Icon(Icons.Rounded.Close, contentDescription = "Dismiss memory suggestion", modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
internal fun ComposerAttachmentsStrip(
    attachments: List<ChatAttachment>,
    onRemove: (String) -> Unit,
    onSaveToLibrary: (ChatAttachment) -> Unit
) {
    if (attachments.isEmpty()) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = PdaSpacing.md, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        attachments.forEach { att ->
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.secondaryContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AttachmentThumbnail(att, sizeDp = 36)
                    Column(modifier = Modifier.widthIn(max = 160.dp)) {
                        Text(
                            text = att.title,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val sub = when {
                            att.type == AttachmentType.IMAGE -> "Photo • ${(att.sizeBytes / 1024).coerceAtLeast(1)} KB"
                            att.isScannedPdfFallback -> "Scanned PDF • ${att.pageCount}p (Vision)"
                            else -> "${att.pageCount} page(s)"
                        }
                        Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.75f))
                    }
                    if (att.type == AttachmentType.DOCUMENT && att.extractedText.isNotBlank()) {
                        IconButton(
                            onClick = { onSaveToLibrary(att) },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(Icons.Rounded.BookmarkAdd, contentDescription = "Save to Knowledge Library", modifier = Modifier.size(16.dp))
                        }
                    }
                    IconButton(
                        onClick = { onRemove(att.id) },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "Remove attachment", modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun AttachmentThumbnail(att: ChatAttachment, sizeDp: Int) {
    val bitmap = remember(att.previewUri, sizeDp) {
        if (att.previewUri.startsWith("file://")) {
            val file = File(Uri.parse(att.previewUri).path ?: att.previewUri.removePrefix("file://"))
            if (file.exists()) {
                runCatching {
                    val targetPx = (sizeDp * 3).coerceIn(64, 256)
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(file.absolutePath, bounds)
                    var sample = 1
                    var w = bounds.outWidth
                    var h = bounds.outHeight
                    while (w / 2 >= targetPx && h / 2 >= targetPx) {
                        sample *= 2
                        w /= 2
                        h /= 2
                    }
                    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                    BitmapFactory.decodeFile(file.absolutePath, opts)?.asImageBitmap()
                }.getOrNull()
            } else null
        } else null
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = att.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(sizeDp.dp)
                .clip(RoundedCornerShape(6.dp))
        )
    } else {
        Icon(
            imageVector = if (att.type == AttachmentType.IMAGE) Icons.Rounded.Image else Icons.Rounded.Description,
            contentDescription = att.title,
            modifier = Modifier.size(22.dp)
        )
    }
}

private data class WelcomeStarter(
    val title: String,
    val prompt: String,
    val icon: ImageVector,
    val tintColor: Color
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AssistantWelcomeCard(
    isTemporary: Boolean,
    onPromptSelected: (String) -> Unit
) {
    val pdaColors = LocalPdaColors.current
    val starters = listOf(
        WelcomeStarter(
            title = "Today's Brief",
            prompt = "What tasks and events do I have today?",
            icon = Icons.Rounded.CalendarMonth,
            tintColor = MaterialTheme.colorScheme.primary
        ),
        WelcomeStarter(
            title = "PKR Budget",
            prompt = "Summarize my monthly spending in PKR",
            icon = Icons.Rounded.AccountBalanceWallet,
            tintColor = pdaColors.success
        ),
        WelcomeStarter(
            title = "Plan Project",
            prompt = "Create a task for tomorrow to review my project plan",
            icon = Icons.Rounded.Checklist,
            tintColor = MaterialTheme.colorScheme.tertiary
        ),
        WelcomeStarter(
            title = "Kotlin Table",
            prompt = "Show a comparison table of Kotlin Flow vs LiveData",
            icon = Icons.Rounded.Code,
            tintColor = pdaColors.warning
        ),
        WelcomeStarter(
            title = "Recall Memory",
            prompt = "Search my notes and memories for recent updates",
            icon = Icons.Rounded.Psychology,
            tintColor = MaterialTheme.colorScheme.secondary
        )
    )

    Column(verticalArrangement = Arrangement.spacedBy(PdaSpacing.md)) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, pdaColors.glassBorder),
            shadowElevation = if (pdaColors.isDark) 6.dp else 2.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(modifier = Modifier.fillMaxWidth()) {
                Image(
                    painter = painterResource(id = R.drawable.img_hero_banner),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize()
                )
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color(0x99060C18),
                                    Color(0xEC09101E)
                                )
                            )
                        )
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(PdaSpacing.lg),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(PdaSpacing.sm)
                ) {
                    PdaEmblem(size = 62.dp)
                    Text(
                        text = if (isTemporary) "Temporary Private Chat" else "How can PDA help today?",
                        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                        color = Color.White
                    )
                    Text(
                        text = if (isTemporary) {
                            "Incognito session: messages are never saved to history or personal memory."
                        } else {
                            "English • اردو • Roman Urdu • Multimodal & Agent Tools"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFB6EDF5)
                    )
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(PdaSpacing.xs)) {
            Text(
                text = "QUICK STARTERS",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.primary
            )
            starters.forEach { item ->
                Surface(
                    onClick = { onPromptSelected(item.prompt) },
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
                    tonalElevation = 1.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = PdaSpacing.md, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(PdaSpacing.sm)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = item.tintColor.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, item.tintColor.copy(alpha = 0.28f)),
                            modifier = Modifier.size(38.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = item.icon,
                                    contentDescription = null,
                                    tint = item.tintColor,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = item.prompt,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ChatMessageBubble(
    message: ChatMessageEntity,
    isLastAssistantMessage: Boolean,
    isSpeaking: Boolean = false,
    selectionMode: Boolean = false,
    isSelected: Boolean = false,
    feedback: Boolean?,
    pendingTool: PendingToolAction?,
    onCopy: () -> Unit,
    onSpeak: () -> Unit,
    onStopSpeak: () -> Unit = {},
    onRegenerate: () -> Unit,
    onEditUserMessage: () -> Unit = {},
    onShare: () -> Unit = {},
    onToggleSelect: () -> Unit = {},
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

    val msgAttachments = remember(message.attachmentsJson) {
        ChatAttachmentCodec.decode(message.attachmentsJson)
    }

    if (isUser) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.End
        ) {
            if (msgAttachments.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(bottom = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    msgAttachments.forEach { att ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer
                        ) {
                            Row(
                                modifier = Modifier.padding(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                AttachmentThumbnail(att, sizeDp = 42)
                                Text(att.title, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End
            ) {
                if (selectionMode) {
                    Checkbox(
                        checked = isSelected,
                        onCheckedChange = { onToggleSelect() }
                    )
                }
                Surface(
                    shape = RoundedCornerShape(
                        topStart = 20.dp,
                        topEnd = 20.dp,
                        bottomStart = 20.dp,
                        bottomEnd = 6.dp
                    ),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
                    shadowElevation = 2.dp,
                    modifier = Modifier.widthIn(max = 520.dp)
                ) {
                    Text(
                        text = message.content,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp)
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End
            ) {
                IconButton(
                    onClick = onEditUserMessage,
                    modifier = Modifier
                        .size(36.dp)
                        .testTag("msg_edit_${message.id}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Edit,
                        contentDescription = "Edit and regenerate",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
                IconButton(
                    onClick = onCopy,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = "Copy prompt",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
        return
    }

    val traceSteps = remember(message.agentTraceJson) {
        if (message.agentTraceJson.isBlank()) emptyList()
        else runCatching {
            traceJsonCodec.decodeFromString<List<AgentStepLog>>(message.agentTraceJson)
        }.getOrDefault(emptyList())
    }
    var showTrace by remember(message.id) { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 620.dp),
        horizontalAlignment = Alignment.Start
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 4.dp)
        ) {
            if (selectionMode) {
                Checkbox(
                    checked = isSelected,
                    onCheckedChange = { onToggleSelect() }
                )
            }
            PdaEmblem(size = 24.dp)
            Text(
                text = "PDA",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface
            )
            if (message.providerMeta.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.weight(1f, fill = false)
                ) {
                    Text(
                        text = message.providerMeta,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }
        }

        if (traceSteps.isNotEmpty()) {
            AssistChip(
                onClick = { showTrace = !showTrace },
                leadingIcon = { Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(14.dp)) },
                label = {
                    Text(
                        text = if (showTrace) "Hide ${traceSteps.size} agent step(s)" else "Used ${traceSteps.size} agent tool(s)",
                        style = MaterialTheme.typography.labelSmall
                    )
                },
                modifier = Modifier.padding(bottom = 4.dp)
            )
            AnimatedVisibility(visible = showTrace) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 6.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        traceSteps.forEach { AgentStepRow(it) }
                    }
                }
            }
        }

        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(
                width = if (isSelected) 2.dp else 1.dp,
                color = if (isSelected) MaterialTheme.colorScheme.primary else LocalPdaColors.current.glassBorder
            ),
            shadowElevation = if (LocalPdaColors.current.isDark) 3.dp else 1.dp,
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
            modifier = Modifier
                .padding(top = 2.dp)
                .horizontalScroll(rememberScrollState()),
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
                onClick = { if (isSpeaking) onStopSpeak() else onSpeak() },
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("msg_speak_${message.id}")
            ) {
                Icon(
                    imageVector = if (isSpeaking) Icons.Rounded.StopCircle else Icons.AutoMirrored.Rounded.VolumeUp,
                    contentDescription = if (isSpeaking) "Stop speaking" else "Read response aloud",
                    tint = if (isSpeaking) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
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
                onClick = onShare,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("msg_share_${message.id}")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Share,
                    contentDescription = "Share response",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
            IconButton(
                onClick = onToggleSelect,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("msg_select_${message.id}")
            ) {
                Icon(
                    imageVector = if (isSelected) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
                    contentDescription = "Select message for export",
                    tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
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
    contentMatchedIds: Set<Long> = emptySet(),
    showArchived: Boolean = false,
    onToggleShowArchived: (Boolean) -> Unit = {},
    activeConversationId: Long?,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    onNewChat: () -> Unit,
    onClearActiveChat: () -> Unit = {},
    onSelect: (Long) -> Unit,
    onPinToggle: (ConversationEntity) -> Unit = {},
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
            placeholder = "Search titles & message contents...",
            testTag = "history_search_input"
        )
        if (activeConversationId != null) {
            TextButton(
                onClick = onClearActiveChat,
                modifier = Modifier.align(Alignment.End)
            ) {
                Icon(Icons.Rounded.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Clear Messages in Current Chat")
            }
        }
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
                            IconButton(
                                onClick = { onPinToggle(conv) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(
                                    imageVector = if (conv.isPinned) Icons.Rounded.PushPin else Icons.Outlined.PushPin,
                                    contentDescription = if (conv.isPinned) "Unpin conversation" else "Pin conversation",
                                    tint = if (conv.isPinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = conv.title,
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontWeight = if (conv.isPinned) FontWeight.SemiBold else FontWeight.Normal
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val sub = buildString {
                                    if (conv.isPinned) append("Pinned")
                                    if (conv.modelName.isNotBlank()) {
                                        if (isNotEmpty()) append(" • ")
                                        append(conv.modelName)
                                    }
                                    if (searchQuery.isNotBlank() && conv.id in contentMatchedIds) {
                                        if (isNotEmpty()) append(" • ")
                                        append("Matched in messages")
                                    }
                                }
                                if (sub.isNotBlank()) {
                                    Text(
                                        text = sub,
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
    onOpenToolManager: () -> Unit,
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
            text = "Attach photos or documents (up to 20 MB) or launch an agent workflow.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(PdaSpacing.xxs))
        ToolSheetActionRow(
            icon = Icons.Rounded.UploadFile,
            title = "Attach Document (PDF, DOCX, XLSX, TXT, CSV)",
            subtitle = "Extract text locally (scanned PDFs render pages for Vision AI)",
            onClick = onAttachDocument,
            testTag = "tool_attach_document"
        )
        ToolSheetActionRow(
            icon = Icons.Rounded.Image,
            title = "Select Photo (Android Photo Picker)",
            subtitle = "Compress & send image directly to Vision AI",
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
            icon = Icons.Rounded.Tune,
            title = "Agent Tools Manager",
            subtitle = "Enable, disable, or inspect all 31 local & device tools",
            onClick = onOpenToolManager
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VoiceAgentSheetContent(
    voiceState: VoiceState,
    voiceCaptureMode: VoiceCaptureMode,
    partialTranscript: String,
    voiceRmsLevel: Float,
    lastSpokenText: String,
    voiceConversationActive: Boolean,
    preferences: UserPreferences,
    onSpeakToEdit: () -> Unit,
    onSpeakAndSend: () -> Unit,
    onStartVoiceConversation: () -> Unit,
    onStopVoiceConversation: () -> Unit,
    onInterruptSpeech: () -> Unit,
    onStopSpeech: () -> Unit,
    onRepeatSpeech: () -> Unit,
    onSelectLanguage: (AssistantLanguage) -> Unit,
    onUpdateVoiceSettings: (Boolean, Float, Float, Boolean, Boolean) -> Unit
) {
    var showVoiceSettings by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = PdaSpacing.md, vertical = PdaSpacing.sm)
            .testTag("voice_agent_sheet"),
        verticalArrangement = Arrangement.spacedBy(PdaSpacing.sm)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("PDA Voice Agent", style = MaterialTheme.typography.titleLarge)
                Text(
                    text = "Language: ${preferences.language.label} • Speech Status: ${voiceState.name.lowercase().replace('_', ' ')}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(
                onClick = { showVoiceSettings = !showVoiceSettings },
                modifier = Modifier.minimumInteractiveComponentSize()
            ) {
                Icon(Icons.Rounded.Tune, contentDescription = "Voice settings")
            }
        }

        // Live Audio Level + Transcript Box
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(PdaSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val smoothRms by animateFloatAsState(
                    targetValue = if (voiceState == VoiceState.LISTENING_COMMAND || voiceState == VoiceState.LISTENING_WAKE_PHRASE) {
                        voiceRmsLevel.coerceIn(0.1f, 1f)
                    } else 0f,
                    label = "sheet_rms"
                )
                LinearProgressIndicator(
                    progress = { smoothRms },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(CircleShape)
                )
                Text(
                    text = when {
                        partialTranscript.isNotBlank() -> partialTranscript
                        voiceState == VoiceState.SPEAKING -> "Speaking reply aloud..."
                        voiceConversationActive -> "Voice conversation active. Tap Listen or Interrupt anytime."
                        else -> "Choose how you want to capture your voice message below."
                    },
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }

        // Language chips
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AssistantLanguage.entries.forEach { lang ->
                FilterChip(
                    selected = preferences.language == lang,
                    onClick = { onSelectLanguage(lang) },
                    label = { Text(lang.label) }
                )
            }
        }

        // TWO DISTINCT VOICE TRANSCRIPTION BUTTONS
        Text(
            text = "Voice Message Capture",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = onSpeakToEdit,
                modifier = Modifier
                    .weight(1f)
                    .minimumInteractiveComponentSize()
                    .testTag("voice_btn_transcribe_edit")
            ) {
                Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Transcribe & Edit", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Button(
                onClick = onSpeakAndSend,
                modifier = Modifier
                    .weight(1f)
                    .minimumInteractiveComponentSize()
                    .testTag("voice_btn_speak_send")
            ) {
                Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Speak & Send", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

        // HANDS-FREE VOICE CONVERSATION CONTROLS
        Text(
            text = "Hands-Free Voice Conversation",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (voiceConversationActive) {
                FilledTonalButton(
                    onClick = onStopVoiceConversation,
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("voice_btn_stop_conversation")
                ) {
                    Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("End Session")
                }
            } else {
                FilledTonalButton(
                    onClick = onStartVoiceConversation,
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("voice_btn_conversation_mode")
                ) {
                    Icon(Icons.Rounded.GraphicEq, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Start Voice Chat")
                }
            }

            if (voiceState == VoiceState.SPEAKING) {
                OutlinedButton(
                    onClick = onInterruptSpeech,
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Icon(Icons.Rounded.Mic, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Interrupt")
                }
                IconButton(
                    onClick = onStopSpeech,
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Icon(Icons.Rounded.StopCircle, contentDescription = "Stop speech")
                }
            } else {
                OutlinedButton(
                    onClick = onRepeatSpeech,
                    enabled = lastSpokenText.isNotBlank(),
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Icon(Icons.Rounded.Replay, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Repeat")
                }
            }
        }

        AnimatedVisibility(visible = showVoiceSettings) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Auto-speak replies in Voice Mode", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = preferences.voiceAutoSpeakReplies,
                        onCheckedChange = {
                            onUpdateVoiceSettings(
                                preferences.ttsEnabled,
                                preferences.ttsSpeechRate,
                                preferences.ttsPitch,
                                it,
                                preferences.voiceContinuousConversation
                            )
                        }
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Continuous listen after reply", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = preferences.voiceContinuousConversation,
                        onCheckedChange = {
                            onUpdateVoiceSettings(
                                preferences.ttsEnabled,
                                preferences.ttsSpeechRate,
                                preferences.ttsPitch,
                                preferences.voiceAutoSpeakReplies,
                                it
                            )
                        }
                    )
                }
                Text("Speech Rate (${"%.1fx".format(preferences.ttsSpeechRate)})", style = MaterialTheme.typography.labelMedium)
                Slider(
                    value = preferences.ttsSpeechRate,
                    onValueChange = {
                        onUpdateVoiceSettings(
                            preferences.ttsEnabled,
                            it,
                            preferences.ttsPitch,
                            preferences.voiceAutoSpeakReplies,
                            preferences.voiceContinuousConversation
                        )
                    },
                    valueRange = 0.6f..1.6f
                )
                Text("Voice Pitch (${"%.1fx".format(preferences.ttsPitch)})", style = MaterialTheme.typography.labelMedium)
                Slider(
                    value = preferences.ttsPitch,
                    onValueChange = {
                        onUpdateVoiceSettings(
                            preferences.ttsEnabled,
                            preferences.ttsSpeechRate,
                            it,
                            preferences.voiceAutoSpeakReplies,
                            preferences.voiceContinuousConversation
                        )
                    },
                    valueRange = 0.7f..1.4f
                )
            }
        }

        Spacer(modifier = Modifier.height(PdaSpacing.md))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ConversationModelSheetContent(
    providers: List<AiProviderConfigEntity>,
    activeProviderId: Long?,
    activeModelName: String,
    discoveredModelsByProvider: Map<Long, List<DiscoveredModelInfo>> = emptyMap(),
    isDiscoveringModels: Boolean = false,
    onDiscoverModels: (AiProviderConfigEntity) -> Unit = {},
    onApplyModel: (Long, String) -> Unit,
    onOpenApiManagement: () -> Unit
) {
    val defaultProvider = providers.firstOrNull { it.id == activeProviderId }
        ?: providers.firstOrNull { it.isDefault }
        ?: providers.firstOrNull()
    var selectedProviderId by remember(activeProviderId, providers) {
        mutableStateOf(defaultProvider?.id ?: 0L)
    }
    val selectedProvider = providers.firstOrNull { it.id == selectedProviderId } ?: defaultProvider
    var modelOverride by remember(selectedProviderId, activeModelName) {
        mutableStateOf(
            if (selectedProviderId == activeProviderId && activeModelName.isNotBlank()) activeModelName
            else selectedProvider?.modelName.orEmpty()
        )
    }
    var modelSearchQuery by remember(selectedProviderId) { mutableStateOf("") }

    val catalogForSelected = selectedProvider?.let { discoveredModelsByProvider[it.id].orEmpty() }.orEmpty()
    val filteredCatalog = remember(catalogForSelected, modelSearchQuery) {
        val q = modelSearchQuery.trim().lowercase()
        catalogForSelected.filter { m ->
            q.isEmpty() || m.id.lowercase().contains(q) || m.displayName.lowercase().contains(q)
        }
    }
    val isManualUnverified = catalogForSelected.isNotEmpty() &&
        modelOverride.isNotBlank() &&
        catalogForSelected.none { it.id == modelOverride.trim() }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = PdaSpacing.md, vertical = PdaSpacing.sm)
            .testTag("conversation_model_sheet"),
        verticalArrangement = Arrangement.spacedBy(PdaSpacing.sm)
    ) {
        Text("Model & Provider for This Chat", style = MaterialTheme.typography.titleLarge)
        Text(
            text = "Choose a configured AI provider, discover all available models, or set a custom model ID for this conversation.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 180.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(items = providers, key = { it.id }) { p ->
                val isSelected = p.id == selectedProviderId
                Surface(
                    onClick = {
                        selectedProviderId = p.id
                        modelOverride = p.modelName
                    },
                    shape = MaterialTheme.shapes.small,
                    color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(p.name, style = MaterialTheme.typography.titleSmall)
                            Text("Default model: ${p.modelName}", style = MaterialTheme.typography.bodySmall)
                        }
                        if (isSelected) {
                            Icon(Icons.Rounded.Check, contentDescription = "Selected provider")
                        }
                    }
                }
            }
        }

        if (selectedProvider != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (catalogForSelected.isNotEmpty()) {
                        "Discovered Models (${catalogForSelected.size})"
                    } else {
                        "Live Model Catalog"
                    },
                    style = MaterialTheme.typography.labelLarge
                )
                OutlinedButton(
                    onClick = { onDiscoverModels(selectedProvider) },
                    enabled = !isDiscoveringModels,
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    if (isDiscoveringModels) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(" Loading...")
                    } else {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(" Discover")
                    }
                }
            }
            if (catalogForSelected.isNotEmpty()) {
                OutlinedTextField(
                    value = modelSearchQuery,
                    onValueChange = { modelSearchQuery = it },
                    label = { Text("Search ${catalogForSelected.size} discovered models") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(items = filteredCatalog, key = { it.id }) { info ->
                        val caps = if (info.isChatRecommended) {
                            info.capabilities.joinToString("/") { it.label }
                        } else {
                            "Non-Chat"
                        }
                        FilterChip(
                            selected = modelOverride == info.id,
                            onClick = { modelOverride = info.id },
                            label = { Text("${info.id} [$caps]") },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        )
                    }
                }
            }
        }

        OutlinedTextField(
            value = modelOverride,
            onValueChange = { modelOverride = it },
            label = {
                Text(if (isManualUnverified) "Per-Chat Model ID (Manual / Unverified)" else "Per-Chat Model ID")
            },
            supportingText = if (isManualUnverified) {
                { Text("Not found in discovered catalog for this provider — manual override.") }
            } else null,
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            TextButton(onClick = onOpenApiManagement) {
                Text("Manage APIs...")
            }
            Button(
                onClick = {
                    if (selectedProvider != null) {
                        onApplyModel(selectedProvider.id, modelOverride)
                    }
                },
                enabled = selectedProvider != null && modelOverride.isNotBlank()
            ) {
                Text("Apply to Chat")
            }
        }
        Spacer(modifier = Modifier.height(PdaSpacing.md))
    }
}

@Composable
internal fun ExportShareSheetContent(
    selectedCount: Int,
    totalCount: Int,
    onExportFormat: (ExportFormat, Boolean) -> Unit,
    onCopyAll: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = PdaSpacing.md, vertical = PdaSpacing.sm)
            .testTag("export_share_sheet"),
        verticalArrangement = Arrangement.spacedBy(PdaSpacing.xs)
    ) {
        Text("Share & Export Conversation", style = MaterialTheme.typography.titleLarge)
        Text(
            text = if (selectedCount > 0) {
                "$selectedCount message(s) selected for sharing."
            } else {
                "Export all $totalCount message(s) using Android Share Sheet."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(4.dp))
        ToolSheetActionRow(
            icon = Icons.Rounded.PictureAsPdf,
            title = if (selectedCount > 0) "Share Selected as PDF" else "Share Chat as PDF",
            subtitle = "Multi-page formatted PDF via secure FileProvider",
            onClick = { onExportFormat(ExportFormat.PDF, selectedCount > 0) },
            testTag = "export_pdf_button"
        )
        ToolSheetActionRow(
            icon = Icons.Rounded.Description,
            title = if (selectedCount > 0) "Share Selected as Markdown (.md)" else "Share Chat as Markdown (.md)",
            subtitle = "Preserves tables, headings, and code blocks",
            onClick = { onExportFormat(ExportFormat.MARKDOWN, selectedCount > 0) },
            testTag = "export_md_button"
        )
        ToolSheetActionRow(
            icon = Icons.Rounded.UploadFile,
            title = if (selectedCount > 0) "Share Selected as Plain Text (.txt)" else "Share Chat as Plain Text (.txt)",
            subtitle = "Clean readable transcript for notes or messaging",
            onClick = { onExportFormat(ExportFormat.TXT, selectedCount > 0) },
            testTag = "export_txt_button"
        )
        ToolSheetActionRow(
            icon = Icons.Rounded.ContentCopy,
            title = "Copy Full Transcript to Clipboard",
            subtitle = "Copies formatted plain-text messages immediately",
            onClick = onCopyAll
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
