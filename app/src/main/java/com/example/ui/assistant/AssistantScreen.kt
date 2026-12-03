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
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.voice.VoiceState
import com.example.data.local.entity.ConversationEntity
import com.example.data.preferences.AssistantLanguage
import com.example.ui.components.PdaConfirmDialog
import com.example.ui.components.PdaErrorBanner
import com.example.ui.components.PdaMarkdownText
import com.example.ui.navigation.PdaRoute
import com.example.ui.theme.LocalPdaColors
import com.example.ui.theme.PdaSpacing

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AssistantScreen(
    viewModel: AssistantViewModel,
    initialPrompt: String? = null,
    triggerVoiceOnStart: Boolean = false,
    onConsumeInitialTrigger: () -> Unit = {},
    onNavigate: (PdaRoute) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current

    var inputText by remember { mutableStateOf("") }
    var showHistorySheet by remember { mutableStateOf(false) }
    var showToolsSheet by remember { mutableStateOf(false) }
    var showProviderMenu by remember { mutableStateOf(false) }
    var showLanguageMenu by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<ConversationEntity?>(null) }
    var deleteTarget by remember { mutableStateOf<ConversationEntity?>(null) }
    var copiedFeedback by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) viewModel.startVoiceCommand(wakePhraseOnly = false)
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
            viewModel.attachImageLabel(uri)
        }
    }

    LaunchedEffect(initialPrompt, triggerVoiceOnStart) {
        if (!initialPrompt.isNullOrBlank()) {
            viewModel.sendMessage(initialPrompt)
            onConsumeInitialTrigger()
        } else if (triggerVoiceOnStart) {
            if (viewModel.voiceController.hasAudioPermission()) {
                viewModel.startVoiceCommand(wakePhraseOnly = false)
            } else {
                audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
            onConsumeInitialTrigger()
        }
    }

    LaunchedEffect(state.messages.size, state.generationState) {
        if (state.messages.isNotEmpty()) {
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
        // Sleek ChatGPT-style model/session bar
        Surface(color = MaterialTheme.colorScheme.surface) {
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
                        Box {
                            FilterChip(
                                selected = true,
                                onClick = {
                                    if (state.availableProviders.size > 1) {
                                        showProviderMenu = true
                                    } else {
                                        onNavigate(PdaRoute.ApiManagement)
                                    }
                                },
                                label = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = state.activeProviderLabel,
                                            style = MaterialTheme.typography.labelMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (state.availableProviders.size > 1) {
                                            Icon(
                                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                                contentDescription = "Switch AI model",
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            )
                            DropdownMenu(
                                expanded = showProviderMenu,
                                onDismissRequest = { showProviderMenu = false }
                            ) {
                                state.availableProviders.forEach { provider ->
                                    DropdownMenuItem(
                                        text = { Text("${provider.name} (${provider.modelName})") },
                                        onClick = {
                                            viewModel.selectChatProvider(provider.id)
                                            showProviderMenu = false
                                        }
                                    )
                                }
                            }
                        }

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
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            }
        }

        AnimatedVisibility(visible = state.voiceState != VoiceState.IDLE || state.voiceError != null) {
            VoiceStatusBar(
                voiceState = state.voiceState,
                partialTranscript = state.partialVoiceText,
                voiceError = state.voiceError,
                onStopListening = { viewModel.voiceController.stopListening() },
                onStopSpeaking = { viewModel.voiceController.stopSpeaking() },
                onDismissError = { viewModel.voiceController.clearError() }
            )
        }

        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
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
                    feedback = state.messageFeedback[msg.id],
                    pendingTool = state.pendingToolActions[msg.id],
                    onCopy = {
                        clipboard.setText(AnnotatedString(msg.content))
                        copiedFeedback = true
                    },
                    onSpeak = { viewModel.speakMessage(msg.content) },
                    onRegenerate = { viewModel.regenerateLastResponse() },
                    onFeedback = { positive -> viewModel.setMessageFeedback(msg.id, positive) },
                    onApproveTool = { viewModel.approveToolAction(msg.id) },
                    onCancelTool = { viewModel.cancelToolAction(msg.id) }
                )
            }

            when (val gen = state.generationState) {
                is GenerationUiState.Loading -> item(key = "loading_indicator") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(PdaSpacing.xs),
                        modifier = Modifier.padding(vertical = PdaSpacing.xs)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text("PDA is thinking...", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                is GenerationUiState.Streaming -> item(key = "streaming_bubble") {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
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

        if (copiedFeedback) {
            LaunchedEffect(Unit) {
                kotlinx.coroutines.delay(1500)
                copiedFeedback = false
            }
            Text(
                text = "Response copied to clipboard",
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
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Rounded.AttachFile, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Attached: $label",
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = viewModel::clearAttachment,
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "Remove attachment", modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        // Bottom IME-safe Composer Bar
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 1.dp
        ) {
            Column {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = PdaSpacing.sm, vertical = PdaSpacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(
                        onClick = { showToolsSheet = true },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("assistant_attach_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "Attachments and tools",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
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
                                text = if (state.isTemporaryMode) "Incognito message..." else "Message PDA...",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        maxLines = 4,
                        shape = MaterialTheme.shapes.large
                    )

                    IconButton(
                        onClick = {
                            if (viewModel.voiceController.hasAudioPermission()) {
                                if (state.voiceState == VoiceState.LISTENING_COMMAND ||
                                    state.voiceState == VoiceState.LISTENING_WAKE_PHRASE
                                ) {
                                    viewModel.voiceController.stopListening()
                                } else {
                                    viewModel.startVoiceCommand(wakePhraseOnly = state.preferences.inAppWakePhraseEnabled)
                                }
                            } else {
                                audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("assistant_mic_button")
                    ) {
                        Icon(
                            imageVector = if (state.voiceState == VoiceState.LISTENING_COMMAND ||
                                state.voiceState == VoiceState.LISTENING_WAKE_PHRASE
                            ) Icons.Rounded.GraphicEq else Icons.Rounded.Mic,
                            contentDescription = "Voice input",
                            tint = if (state.voiceState != VoiceState.IDLE) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    val isGenerating = state.generationState is GenerationUiState.Loading ||
                        state.generationState is GenerationUiState.Streaming

                    if (isGenerating) {
                        FilledIconButton(
                            onClick = { viewModel.stopGeneration() },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("assistant_stop_button")
                        ) {
                            Icon(Icons.Rounded.Stop, contentDescription = "Stop generation")
                        }
                    } else {
                        FilledIconButton(
                            onClick = {
                                if (inputText.isNotBlank()) {
                                    val text = inputText
                                    inputText = ""
                                    viewModel.sendMessage(text)
                                }
                            },
                            enabled = inputText.isNotBlank(),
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
                activeConversationId = state.activeConversationId,
                searchQuery = state.searchQuery,
                onSearchChange = viewModel::updateSearchQuery,
                onNewChat = {
                    viewModel.startNewConversation()
                    showHistorySheet = false
                },
                onSelect = { id ->
                    viewModel.selectConversation(id)
                    showHistorySheet = false
                },
                onRename = { renameTarget = it },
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
                    documentPickerLauncher.launch(arrayOf("application/pdf", "text/*", "application/json"))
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
                onOpenApiManagement = {
                    showToolsSheet = false
                    onNavigate(PdaRoute.ApiManagement)
                }
            )
        }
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
