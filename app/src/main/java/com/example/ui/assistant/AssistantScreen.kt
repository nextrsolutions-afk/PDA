package com.example.ui.assistant

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddComment
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DashboardCustomize
import androidx.compose.material.icons.rounded.DoNotDisturbOn
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.IncomingSharedContent
import com.example.core.sharing.ConversationExporter
import com.example.core.voice.VoiceState
import com.example.data.local.entity.ChatMessageEntity
import com.example.data.local.entity.ConversationEntity
import com.example.data.preferences.AssistantLanguage
import androidx.compose.ui.graphics.Color
import com.example.ui.components.PdaAnimatedThinkingDots
import com.example.ui.components.PdaConfirmDialog
import com.example.ui.components.PdaErrorBanner
import com.example.ui.components.PdaMarkdownText
import com.example.ui.components.PdaStatusDot
import com.example.ui.navigation.PdaRoute
import com.example.ui.theme.LocalPdaColors
import com.example.ui.theme.PdaSpacing
import kotlinx.coroutines.launch

private enum class PendingAudioAction {
    OPEN_VOICE_SHEET,
    SPEAK_TO_EDIT,
    SPEAK_AND_SEND,
    VOICE_CONVERSATION
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AssistantScreen(
    viewModel: AssistantViewModel,
    initialPrompt: String? = null,
    triggerVoiceOnStart: Boolean = false,
    onConsumeInitialTrigger: () -> Unit = {},
    incomingSharedContent: IncomingSharedContent? = null,
    onConsumeIncomingShare: () -> Unit = {},
    onNavigate: (PdaRoute) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var inputText by remember { mutableStateOf("") }
    var showHistorySheet by remember { mutableStateOf(false) }
    var showToolsSheet by remember { mutableStateOf(false) }
    var showVoiceSheet by remember { mutableStateOf(false) }
    var showModelSheet by remember { mutableStateOf(false) }
    var showExportSheet by remember { mutableStateOf(false) }
    var showLanguageMenu by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<ConversationEntity?>(null) }
    var deleteTarget by remember { mutableStateOf<ConversationEntity?>(null) }
    var editMessageTarget by remember { mutableStateOf<ChatMessageEntity?>(null) }
    var copiedFeedback by remember { mutableStateOf(false) }
    var pendingAudioAction by remember { mutableStateOf(PendingAudioAction.OPEN_VOICE_SHEET) }

    val listState = rememberLazyListState()
    val showScrollToBottom by remember {
        derivedStateOf {
            val layout = listState.layoutInfo
            val lastVisible = layout.visibleItemsInfo.lastOrNull()?.index ?: 0
            layout.totalItemsCount > 3 && lastVisible < layout.totalItemsCount - 2
        }
    }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            when (pendingAudioAction) {
                PendingAudioAction.OPEN_VOICE_SHEET -> showVoiceSheet = true
                PendingAudioAction.SPEAK_TO_EDIT -> {
                    showVoiceSheet = false
                    viewModel.startVoiceForReviewEdit()
                }
                PendingAudioAction.SPEAK_AND_SEND -> {
                    showVoiceSheet = false
                    viewModel.startVoiceDirectSend(wakePhraseOnly = state.preferences.inAppWakePhraseEnabled)
                }
                PendingAudioAction.VOICE_CONVERSATION -> viewModel.startVoiceConversation()
            }
        }
    }

    fun runWithAudioPermission(action: PendingAudioAction, block: () -> Unit) {
        if (viewModel.voiceController.hasAudioPermission()) {
            block()
        } else {
            pendingAudioAction = action
            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val documentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.attachDocument(context, uri)
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            viewModel.attachImage(context, uri)
        }
    }

    LaunchedEffect(initialPrompt, triggerVoiceOnStart) {
        if (!initialPrompt.isNullOrBlank()) {
            viewModel.sendMessage(initialPrompt)
            onConsumeInitialTrigger()
        } else if (triggerVoiceOnStart) {
            runWithAudioPermission(PendingAudioAction.SPEAK_AND_SEND) {
                viewModel.startVoiceDirectSend(wakePhraseOnly = false)
            }
            onConsumeInitialTrigger()
        }
    }

    LaunchedEffect(incomingSharedContent?.id) {
        val shared = incomingSharedContent ?: return@LaunchedEffect
        val sharedText = shared.text?.trim().orEmpty()
        if (sharedText.isNotEmpty()) {
            inputText = if (inputText.isBlank()) {
                sharedText
            } else {
                "${inputText.trimEnd()}\n$sharedText"
            }
        }
        shared.streamUris.forEach { uri ->
            val resolvedMime = context.contentResolver.getType(uri) ?: shared.mimeType
            if (resolvedMime?.startsWith("image/", ignoreCase = true) == true) {
                viewModel.attachImage(context, uri)
            } else {
                viewModel.attachDocument(context, uri)
            }
        }
        onConsumeIncomingShare()
    }

    LaunchedEffect(state.messages.size, state.generationState) {
        if (state.messages.isNotEmpty() && !showScrollToBottom) {
            listState.animateScrollToItem(state.messages.lastIndex)
        }
    }

    val lastAssistantMessageId = remember(state.messages) {
        state.messages.lastOrNull { it.role == "ASSISTANT" }?.id
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
            .testTag("assistant_screen")
    ) {
        // Sleek frosted model/session bar + History + Share + Overflow Menu
        Surface(
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
            tonalElevation = 1.dp
        ) {
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = PdaSpacing.md, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(PdaSpacing.xs),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilterChip(
                            selected = true,
                            onClick = {
                                if (state.availableProviders.isNotEmpty()) {
                                    showModelSheet = true
                                } else {
                                    onNavigate(PdaRoute.ApiManagement)
                                }
                            },
                            shape = CircleShape,
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f),
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                            ),
                            label = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    PdaStatusDot(active = !state.preferences.offlineModeEnabled)
                                    Text(
                                        text = state.activeProviderLabel,
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Icon(
                                        imageVector = Icons.Rounded.KeyboardArrowDown,
                                        contentDescription = "Switch AI model for this chat",
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("assistant_model_chip")
                        )

                        FilterChip(
                            selected = state.preferences.offlineModeEnabled,
                            onClick = { viewModel.toggleOfflineMode(!state.preferences.offlineModeEnabled) },
                            leadingIcon = {
                                Icon(Icons.Rounded.CloudOff, contentDescription = null, modifier = Modifier.size(15.dp))
                            },
                            label = {
                                Text(
                                    if (state.preferences.offlineModeEnabled) "Offline ON" else "Offline",
                                    style = MaterialTheme.typography.labelMedium
                                )
                            },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("assistant_offline_chip")
                        )

                        FilterChip(
                            selected = state.isTemporaryMode,
                            onClick = viewModel::toggleTemporaryMode,
                            leadingIcon = {
                                Icon(Icons.Rounded.VisibilityOff, contentDescription = null, modifier = Modifier.size(15.dp))
                            },
                            label = { Text("Incognito", style = MaterialTheme.typography.labelMedium) },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("assistant_incognito_chip")
                        )

                        Box {
                            FilterChip(
                                selected = false,
                                onClick = { showLanguageMenu = true },
                                leadingIcon = {
                                    Icon(Icons.Rounded.Language, contentDescription = null, modifier = Modifier.size(15.dp))
                                },
                                label = { Text(state.preferences.language.label, style = MaterialTheme.typography.labelMedium) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            )
                            DropdownMenu(
                                expanded = showLanguageMenu,
                                onDismissRequest = { showLanguageMenu = false }
                            ) {
                                AssistantLanguage.entries.forEach { lang ->
                                    DropdownMenuItem(
                                        text = { Text(lang.label) },
                                        onClick = {
                                            viewModel.setLanguage(lang)
                                            showLanguageMenu = false
                                        }
                                    )
                                }
                            }
                        }
                    }

                    IconButton(
                        onClick = { showHistorySheet = true },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("assistant_history_button")
                    ) {
                        Icon(Icons.Rounded.History, contentDescription = "Conversation history")
                    }

                    if (state.messages.isNotEmpty()) {
                        IconButton(
                            onClick = { showExportSheet = true },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("assistant_share_button")
                        ) {
                            Icon(Icons.Rounded.Share, contentDescription = "Share or export conversation")
                        }
                    }

                    Box {
                        IconButton(
                            onClick = { showOverflowMenu = true },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("assistant_overflow_button")
                        ) {
                            Icon(Icons.Rounded.MoreVert, contentDescription = "Chat menu")
                        }
                        DropdownMenu(
                            expanded = showOverflowMenu,
                            onDismissRequest = { showOverflowMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("New Chat") },
                                leadingIcon = { Icon(Icons.Rounded.AddComment, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    showOverflowMenu = false
                                    viewModel.startNewConversation()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Voice Agent & Settings") },
                                leadingIcon = { Icon(Icons.Rounded.RecordVoiceOver, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    showOverflowMenu = false
                                    showVoiceSheet = true
                                }
                            )
                            if (state.messages.isNotEmpty()) {
                                DropdownMenuItem(
                                    text = { Text("Share / Export Chat") },
                                    leadingIcon = { Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                    onClick = {
                                        showOverflowMenu = false
                                        showExportSheet = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Clear Current Chat") },
                                    leadingIcon = { Icon(Icons.Rounded.CleaningServices, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                    onClick = {
                                        showOverflowMenu = false
                                        showClearConfirm = true
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Conversation History") },
                                leadingIcon = { Icon(Icons.Rounded.History, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    showOverflowMenu = false
                                    showHistorySheet = true
                                }
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("Agent Tools Manager") },
                                leadingIcon = { Icon(Icons.Rounded.Tune, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    showOverflowMenu = false
                                    onNavigate(PdaRoute.ToolManagement)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Offline System") },
                                leadingIcon = { Icon(Icons.Rounded.CloudOff, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    showOverflowMenu = false
                                    onNavigate(PdaRoute.OfflineSystem)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("AI Providers & Models") },
                                leadingIcon = { Icon(Icons.Rounded.Key, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    showOverflowMenu = false
                                    onNavigate(PdaRoute.ApiManagement)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Integrations & Queue") },
                                leadingIcon = { Icon(Icons.Rounded.Extension, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    showOverflowMenu = false
                                    onNavigate(PdaRoute.Integrations)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Tasks & Automations") },
                                leadingIcon = { Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    showOverflowMenu = false
                                    onNavigate(PdaRoute.Tasks)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Focus Mode") },
                                leadingIcon = { Icon(Icons.Rounded.DoNotDisturbOn, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    showOverflowMenu = false
                                    onNavigate(PdaRoute.FocusMode)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Dynamic Pages (Level A)") },
                                leadingIcon = { Icon(Icons.Rounded.DashboardCustomize, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    showOverflowMenu = false
                                    onNavigate(PdaRoute.DynamicPages)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Phone Control Services") },
                                leadingIcon = { Icon(Icons.Rounded.PhoneAndroid, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    showOverflowMenu = false
                                    onNavigate(PdaRoute.PhoneControl)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Controlled Dev (Level B)") },
                                leadingIcon = { Icon(Icons.Rounded.Code, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    showOverflowMenu = false
                                    onNavigate(PdaRoute.ControlledDev)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Privacy & Permissions") },
                                leadingIcon = { Icon(Icons.Rounded.Security, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    showOverflowMenu = false
                                    onNavigate(PdaRoute.PrivacyCenter)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Settings") },
                                leadingIcon = { Icon(Icons.Rounded.Settings, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    showOverflowMenu = false
                                    onNavigate(PdaRoute.Settings)
                                }
                            )
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            }
        }

        if (state.selectedMessageIds.isNotEmpty()) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = PdaSpacing.md, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${state.selectedMessageIds.size} message(s) selected",
                        style = MaterialTheme.typography.labelLarge
                    )
                    Row {
                        TextButton(onClick = { showExportSheet = true }) {
                            Text("Share Selected")
                        }
                        TextButton(onClick = viewModel::clearMessageSelection) {
                            Text("Cancel")
                        }
                    }
                }
            }
        }

        if (state.preferences.focusModeActive || state.preferences.offlineModeEnabled) {
            Surface(
                color = if (state.preferences.focusModeActive) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = PdaSpacing.md, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = buildString {
                            if (state.preferences.focusModeActive) {
                                append("Focus: ${state.preferences.focusModeTitle}")
                            }
                            if (state.preferences.focusModeActive && state.preferences.offlineModeEnabled) {
                                append(" • ")
                            }
                            if (state.preferences.offlineModeEnabled) {
                                append("Offline System Active (Local Mode)")
                            }
                        },
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = {
                            if (state.preferences.focusModeActive) onNavigate(PdaRoute.FocusMode)
                            else onNavigate(PdaRoute.OfflineSystem)
                        }
                    ) {
                        Text("Open")
                    }
                }
            }
        }

        val showVoiceBar = state.voiceState != VoiceState.IDLE ||
            state.voiceError != null ||
            state.voiceCaptureMode != VoiceCaptureMode.NONE
        AnimatedVisibility(visible = showVoiceBar) {
            VoiceStatusBar(
                voiceState = state.voiceState,
                voiceCaptureMode = state.voiceCaptureMode,
                partialTranscript = state.partialVoiceText,
                voiceDraft = state.voiceTranscriptDraft,
                voiceRmsLevel = state.voiceRmsLevel,
                voiceError = state.voiceError,
                onDraftChange = viewModel::updateVoiceTranscriptDraft,
                onSendDraft = { viewModel.sendVoiceDraft(speakResponse = state.preferences.ttsEnabled) },
                onInsertDraftToComposer = { draft ->
                    inputText = if (inputText.isBlank()) draft else "$inputText $draft"
                    viewModel.cancelVoiceCapture()
                },
                onRetryDirectSend = {
                    runWithAudioPermission(PendingAudioAction.SPEAK_AND_SEND) {
                        viewModel.startVoiceDirectSend()
                    }
                },
                onRetryEditCapture = {
                    runWithAudioPermission(PendingAudioAction.SPEAK_TO_EDIT) {
                        viewModel.startVoiceForReviewEdit()
                    }
                },
                onStopListening = { viewModel.voiceController.stopListening() },
                onStopSpeaking = { viewModel.voiceController.stopSpeaking() },
                onDismissCapture = viewModel::cancelVoiceCapture,
                onOpenVoiceConversation = { showVoiceSheet = true }
            )
        }

        AgentActivityBanner(
            activity = state.agentActivity,
            onToggleExpand = viewModel::toggleAgentActivityExpanded
        )

        state.pendingMemorySuggestions.firstOrNull()?.let { pendingMem ->
            MemorySuggestionInlineBanner(
                suggestion = pendingMem,
                onApprove = { viewModel.approveSuggestedMemory(pendingMem) },
                onDismiss = { viewModel.dismissSuggestedMemory(pendingMem.id) }
            )
        }

        state.statusBanner?.let { banner ->
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = PdaSpacing.md, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(banner, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    TextButton(onClick = viewModel::dismissStatusBanner) { Text("OK") }
                }
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(PdaSpacing.md),
                verticalArrangement = Arrangement.spacedBy(PdaSpacing.md)
            ) {
                if (state.messages.isEmpty() && state.generationState is GenerationUiState.Idle) {
                    item(key = "welcome_suggestions") {
                        AssistantWelcomeCard(
                            isTemporary = state.isTemporaryMode,
                            onPromptSelected = { prompt -> viewModel.sendMessage(prompt) }
                        )
                    }
                }

                items(items = state.messages, key = { it.id }) { msg ->
                    ChatMessageBubble(
                        message = msg,
                        isLastAssistantMessage = msg.id == lastAssistantMessageId,
                        isSpeaking = state.voiceState == VoiceState.SPEAKING,
                        selectionMode = state.selectedMessageIds.isNotEmpty(),
                        isSelected = msg.id in state.selectedMessageIds,
                        feedback = state.messageFeedback[msg.id],
                        pendingTool = state.pendingToolActions[msg.id],
                        onCopy = {
                            clipboard.setText(AnnotatedString(msg.content))
                            copiedFeedback = true
                        },
                        onSpeak = { viewModel.speakMessage(msg.content) },
                        onStopSpeak = { viewModel.voiceController.stopSpeaking() },
                        onRegenerate = { viewModel.regenerateLastResponse() },
                        onEditUserMessage = { editMessageTarget = msg },
                        onShare = { viewModel.shareMessageText(msg) },
                        onToggleSelect = { viewModel.toggleMessageSelection(msg.id) },
                        onFeedback = { positive -> viewModel.setMessageFeedback(msg.id, positive) },
                        onApproveTool = { viewModel.approveToolAction(msg.id) },
                        onCancelTool = { viewModel.cancelToolAction(msg.id) }
                    )
                }

                when (val gen = state.generationState) {
                    is GenerationUiState.Loading -> item(key = "loading_indicator") {
                        PdaAnimatedThinkingDots(
                            label = state.agentActivity.currentOperation.ifBlank { "PDA is thinking..." },
                            modifier = Modifier.padding(vertical = PdaSpacing.xs)
                        )
                    }
                    is GenerationUiState.Streaming -> item(key = "streaming_bubble") {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, LocalPdaColors.current.glassBorder),
                            shadowElevation = 2.dp,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(PdaSpacing.md)) {
                                PdaMarkdownText(markdown = gen.text)
                            }
                        }
                    }
                    is GenerationUiState.Error -> item(key = "error_banner") {
                        PdaErrorBanner(
                            message = gen.message,
                            onRetry = if (state.lastFailedPrompt != null) {
                                { viewModel.retryLastFailed() }
                            } else null
                        )
                    }
                    GenerationUiState.Idle -> Unit
                }
            }

            if (showScrollToBottom) {
                SmallFloatingActionButton(
                    onClick = {
                        coroutineScope.launch {
                            if (state.messages.isNotEmpty()) {
                                listState.animateScrollToItem(state.messages.lastIndex)
                            }
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(PdaSpacing.md)
                        .testTag("jump_to_bottom_fab")
                ) {
                    Icon(Icons.Rounded.ArrowDownward, contentDescription = "Scroll to latest message")
                }
            }
        }

        if (copiedFeedback) {
            LaunchedEffect(Unit) {
                kotlinx.coroutines.delay(1500)
                copiedFeedback = false
            }
            Text(
                text = "Copied to clipboard",
                style = MaterialTheme.typography.labelSmall,
                color = LocalPdaColors.current.success,
                modifier = Modifier.padding(horizontal = PdaSpacing.md, vertical = 2.dp)
            )
        }

        state.attachmentError?.let { err ->
            PdaErrorBanner(
                message = err,
                onDismiss = viewModel::clearAttachment,
                modifier = Modifier.padding(horizontal = PdaSpacing.md, vertical = 4.dp)
            )
        }

        if (state.attachments.isNotEmpty()) {
            ComposerAttachmentsStrip(
                attachments = state.attachments,
                onRemove = viewModel::removeAttachment,
                onSaveToLibrary = viewModel::saveAttachmentToKnowledgeLibrary
            )
        } else {
            state.attachedLabel?.let { label ->
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier
                        .padding(horizontal = PdaSpacing.md, vertical = 4.dp)
                        .fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Attached: $label",
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = viewModel::clearAttachment,
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "Remove attachment", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }

        // Bottom Floating Capsule Composer Bar
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = PdaSpacing.sm, vertical = PdaSpacing.xs)
        ) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, LocalPdaColors.current.glassBorder),
                shadowElevation = if (LocalPdaColors.current.isDark) 6.dp else 3.dp,
                tonalElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    FilledTonalIconButton(
                        onClick = { showToolsSheet = true },
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.primary
                        ),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("assistant_attach_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "Attachments and tools"
                        )
                    }

                    OutlinedTextField(
                        value = inputText,
                        onValueChange = { inputText = it },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("assistant_message_input"),
                        placeholder = {
                            Text(
                                text = when {
                                    state.isTemporaryMode -> "Incognito message..."
                                    state.preferences.offlineModeEnabled -> "Offline command or search..."
                                    else -> "Message PDA..."
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Color.Transparent,
                            unfocusedBorderColor = Color.Transparent,
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent
                        ),
                        maxLines = 4,
                        shape = RoundedCornerShape(20.dp)
                    )

                    val isVoiceActive = state.voiceState != VoiceState.IDLE || state.voiceConversationActive
                    IconButton(
                        onClick = {
                            if (state.voiceState == VoiceState.LISTENING_COMMAND ||
                                state.voiceState == VoiceState.LISTENING_WAKE_PHRASE
                            ) {
                                viewModel.voiceController.stopListening()
                            } else if (state.voiceState == VoiceState.SPEAKING) {
                                viewModel.interruptAssistantSpeech()
                            } else {
                                showVoiceSheet = true
                            }
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("assistant_mic_button")
                    ) {
                        Icon(
                            imageVector = if (state.voiceState == VoiceState.LISTENING_COMMAND ||
                                state.voiceState == VoiceState.LISTENING_WAKE_PHRASE ||
                                state.voiceConversationActive
                            ) Icons.Rounded.GraphicEq else Icons.Rounded.Mic,
                            contentDescription = "Voice Agent",
                            tint = if (isVoiceActive) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }

                    val isGenerating = state.generationState is GenerationUiState.Loading ||
                        state.generationState is GenerationUiState.Streaming

                    if (isGenerating) {
                        FilledIconButton(
                            onClick = { viewModel.stopGeneration() },
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError
                            ),
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("assistant_stop_button")
                        ) {
                            Icon(Icons.Rounded.Stop, contentDescription = "Stop generation")
                        }
                    } else {
                        val canSend = inputText.isNotBlank() || state.attachments.isNotEmpty()
                        FilledIconButton(
                            onClick = {
                                if (canSend) {
                                    val text = inputText
                                    inputText = ""
                                    viewModel.sendMessage(text)
                                }
                            },
                            enabled = canSend,
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                                disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                            ),
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("assistant_send_button")
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Send message")
                        }
                    }
                }
            }
        }
    }

    if (showHistorySheet) {
        ModalBottomSheet(onDismissRequest = { showHistorySheet = false }) {
            AssistantHistorySheetContent(
                conversations = state.conversations,
                archivedConversations = state.archivedConversations,
                contentMatchedIds = state.contentMatchedConversationIds,
                showArchived = state.showArchivedHistory,
                onToggleShowArchived = viewModel::toggleShowArchivedHistory,
                activeConversationId = state.activeConversationId,
                searchQuery = state.searchQuery,
                onSearchChange = viewModel::updateSearchQuery,
                onNewChat = {
                    viewModel.startNewConversation()
                    showHistorySheet = false
                },
                onClearActiveChat = {
                    showHistorySheet = false
                    showClearConfirm = true
                },
                onSelect = { id ->
                    viewModel.selectConversation(id)
                    showHistorySheet = false
                },
                onPinToggle = { conv -> viewModel.pinConversation(conv.id, !conv.isPinned) },
                onRename = { renameTarget = it },
                onArchiveToggle = { conv -> viewModel.setConversationArchived(conv.id, !conv.isArchived) },
                onDelete = { deleteTarget = it }
            )
        }
    }

    if (showToolsSheet) {
        ModalBottomSheet(onDismissRequest = { showToolsSheet = false }) {
            AssistantToolsSheetContent(
                isTemporaryMode = state.isTemporaryMode,
                onAttachDocument = {
                    showToolsSheet = false
                    documentPickerLauncher.launch(
                        arrayOf(
                            "application/pdf",
                            "text/*",
                            "application/json",
                            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                        )
                    )
                },
                onPickImage = {
                    showToolsSheet = false
                    photoPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
                onPromptWebResearch = {
                    showToolsSheet = false
                    inputText = "Search the web and summarize: "
                },
                onPromptTaskPlan = {
                    showToolsSheet = false
                    inputText = "Create tasks and schedule for: "
                },
                onToggleIncognito = {
                    showToolsSheet = false
                    viewModel.toggleTemporaryMode()
                },
                onOpenToolManager = {
                    showToolsSheet = false
                    onNavigate(PdaRoute.ToolManagement)
                },
                onOpenApiManagement = {
                    showToolsSheet = false
                    onNavigate(PdaRoute.ApiManagement)
                }
            )
        }
    }

    if (showVoiceSheet) {
        ModalBottomSheet(onDismissRequest = { showVoiceSheet = false }) {
            VoiceAgentSheetContent(
                voiceState = state.voiceState,
                voiceCaptureMode = state.voiceCaptureMode,
                partialTranscript = state.partialVoiceText,
                voiceRmsLevel = state.voiceRmsLevel,
                lastSpokenText = state.lastSpokenText,
                voiceConversationActive = state.voiceConversationActive,
                preferences = state.preferences,
                onSpeakToEdit = {
                    runWithAudioPermission(PendingAudioAction.SPEAK_TO_EDIT) {
                        showVoiceSheet = false
                        viewModel.startVoiceForReviewEdit()
                    }
                },
                onSpeakAndSend = {
                    runWithAudioPermission(PendingAudioAction.SPEAK_AND_SEND) {
                        showVoiceSheet = false
                        viewModel.startVoiceDirectSend(wakePhraseOnly = state.preferences.inAppWakePhraseEnabled)
                    }
                },
                onStartVoiceConversation = {
                    runWithAudioPermission(PendingAudioAction.VOICE_CONVERSATION) {
                        viewModel.startVoiceConversation()
                    }
                },
                onStopVoiceConversation = viewModel::stopVoiceConversation,
                onInterruptSpeech = viewModel::interruptAssistantSpeech,
                onStopSpeech = { viewModel.voiceController.stopSpeaking() },
                onRepeatSpeech = viewModel::repeatAssistantSpeech,
                onSelectLanguage = viewModel::setLanguage,
                onUpdateVoiceSettings = viewModel::updateVoiceSettings
            )
        }
    }

    if (showModelSheet) {
        ModalBottomSheet(onDismissRequest = { showModelSheet = false }) {
            ConversationModelSheetContent(
                providers = state.availableProviders,
                activeProviderId = state.activeConversationProviderId,
                activeModelName = state.activeConversationModelName,
                discoveredModelsByProvider = state.discoveredModelsByProvider,
                isDiscoveringModels = state.isDiscoveringModels,
                onDiscoverModels = viewModel::discoverModelsForProvider,
                onApplyModel = { pid, model ->
                    viewModel.selectConversationModel(pid, model)
                    showModelSheet = false
                },
                onOpenApiManagement = {
                    showModelSheet = false
                    onNavigate(PdaRoute.ApiManagement)
                }
            )
        }
    }

    if (showExportSheet) {
        ModalBottomSheet(onDismissRequest = { showExportSheet = false }) {
            ExportShareSheetContent(
                selectedCount = state.selectedMessageIds.size,
                totalCount = state.messages.size,
                onExportFormat = { fmt, onlySelected ->
                    showExportSheet = false
                    viewModel.exportAndShareConversation(fmt, onlySelected)
                },
                onCopyAll = {
                    showExportSheet = false
                    val targets = if (state.selectedMessageIds.isNotEmpty()) {
                        state.messages.filter { it.id in state.selectedMessageIds }
                    } else state.messages
                    val activeTitle = (state.conversations + state.archivedConversations)
                        .firstOrNull { it.id == state.activeConversationId }?.title
                        ?: "PDA Conversation"
                    val formatted = ConversationExporter.formatAsPlainText(activeTitle, targets)
                    clipboard.setText(AnnotatedString(formatted))
                    copiedFeedback = true
                    viewModel.clearMessageSelection()
                }
            )
        }
    }

    state.providerKeyPrompt?.let { prompt ->
        var keyInput by remember(prompt) { mutableStateOf("") }
        var modelInput by remember(prompt) { mutableStateOf(prompt.modelName) }
        AlertDialog(
            onDismissRequest = viewModel::dismissProviderKeyPrompt,
            title = { Text("Secure API Key Setup") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(PdaSpacing.xs)) {
                    Text(
                        text = "Enter credentials for ${prompt.providerName}. Keys are encrypted via Android Keystore and never saved in chat history.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = modelInput,
                        onValueChange = { modelInput = it },
                        label = { Text("Model ID") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = keyInput,
                        onValueChange = { keyInput = it },
                        label = { Text("API Key (Masked)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.saveConversationalProviderKey(
                            name = prompt.providerName,
                            kind = prompt.kind,
                            modelName = modelInput,
                            baseUrl = prompt.baseUrl,
                            apiKey = keyInput
                        )
                    },
                    enabled = modelInput.isNotBlank() && keyInput.isNotBlank()
                ) { Text("Save Securely") }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissProviderKeyPrompt) { Text("Cancel") }
            }
        )
    }

    editMessageTarget?.let { target ->
        var edited by remember(target.id) { mutableStateOf(target.content) }
        AlertDialog(
            onDismissRequest = { editMessageTarget = null },
            title = { Text("Edit Message & Regenerate") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Updating this prompt will replace subsequent replies in this thread.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = edited,
                        onValueChange = { edited = it },
                        label = { Text("Message") },
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val nextText = edited
                        editMessageTarget = null
                        viewModel.editUserMessageAndRegenerate(target.id, nextText)
                    },
                    enabled = edited.isNotBlank()
                ) { Text("Regenerate") }
            },
            dismissButton = {
                TextButton(onClick = { editMessageTarget = null }) { Text("Cancel") }
            }
        )
    }

    if (showClearConfirm) {
        PdaConfirmDialog(
            title = "Clear Conversation",
            message = "Remove all messages in this chat? The conversation entry will remain.",
            confirmLabel = "Clear",
            onConfirm = {
                showClearConfirm = false
                viewModel.clearActiveConversation()
            },
            onDismiss = { showClearConfirm = false }
        )
    }

    renameTarget?.let { target ->
        var newTitle by remember(target.id) { mutableStateOf(target.title) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename Conversation") },
            text = {
                OutlinedTextField(
                    value = newTitle,
                    onValueChange = { newTitle = it },
                    singleLine = true,
                    label = { Text("Title") }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.renameConversation(target.id, newTitle)
                    renameTarget = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("Cancel") } }
        )
    }

    deleteTarget?.let { target ->
        PdaConfirmDialog(
            title = "Delete Conversation",
            message = "Delete \"${target.title}\"? This conversation history will be permanently removed.",
            confirmLabel = "Delete",
            onConfirm = {
                viewModel.deleteConversation(target.id)
                deleteTarget = null
            },
            onDismiss = { deleteTarget = null }
        )
    }
}
