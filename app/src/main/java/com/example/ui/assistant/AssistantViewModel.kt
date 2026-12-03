package com.example.ui.assistant

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.ai.AgentToolRegistry
import com.example.core.ai.AiProvider
import com.example.core.ai.AiTaskKind
import com.example.core.ai.AssistantReplyParser
import com.example.core.ai.FirebaseGeminiAiProvider
import com.example.core.ai.ToolProposal
import com.example.core.ai.ToolRiskLevel
import com.example.core.knowledge.KnowledgeDocumentExtractor
import com.example.core.voice.VoiceController
import com.example.core.voice.VoiceState
import com.example.data.local.entity.AiProviderConfigEntity
import com.example.data.local.entity.ChatMessageEntity
import com.example.data.local.entity.ConversationEntity
import com.example.data.local.entity.ReminderStatus
import com.example.data.preferences.AssistantLanguage
import com.example.data.preferences.UserPreferences
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.AiAndMemoryRepository
import com.example.data.repository.LifeModulesRepository
import com.example.data.repository.ProductivityRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicLong

sealed interface GenerationUiState {
    data object Idle : GenerationUiState
    data object Loading : GenerationUiState
    data class Streaming(val text: String) : GenerationUiState
    data class Error(val message: String) : GenerationUiState
}

data class PendingToolAction(
    val messageId: Long,
    val proposals: List<ToolProposal>,
    val auditIds: List<Long>,
    val riskLevels: List<ToolRiskLevel>,
    val statusMessage: String? = null,
    val stepOutcomes: List<String> = emptyList(),
    val isResolved: Boolean = false
)

data class AssistantUiState(
    val preferences: UserPreferences = UserPreferences(),
    val conversations: List<ConversationEntity> = emptyList(),
    val activeConversationId: Long? = null,
    val messages: List<ChatMessageEntity> = emptyList(),
    val isTemporaryMode: Boolean = false,
    val availableProviders: List<AiProviderConfigEntity> = emptyList(),
    val activeProviderLabel: String = "Gemini (Firebase AI Logic)",
    val generationState: GenerationUiState = GenerationUiState.Idle,
    val voiceState: VoiceState = VoiceState.IDLE,
    val partialVoiceText: String = "",
    val voiceError: String? = null,
    val searchQuery: String = "",
    val pendingToolActions: Map<Long, PendingToolAction> = emptyMap(),
    val lastFailedPrompt: String? = null,
    val attachedLabel: String? = null,
    val attachedContextText: String? = null,
    val attachmentError: String? = null,
    val messageFeedback: Map<Long, Boolean> = emptyMap()
)

@OptIn(ExperimentalCoroutinesApi::class)
class AssistantViewModel(
    private val aiProvider: AiProvider,
    private val toolRegistry: AgentToolRegistry,
    private val aiMemoryRepo: AiAndMemoryRepository,
    private val productivityRepo: ProductivityRepository,
    private val lifeModulesRepo: LifeModulesRepository,
    private val preferencesRepo: UserPreferencesRepository,
    val voiceController: VoiceController
) : ViewModel() {

    private val json = Json { ignoreUnknownKeys = true }
    private val ephemeralIdGen = AtomicLong(-10L)

    private val _activeConversationId = MutableStateFlow<Long?>(null)
    private val _isTemporaryMode = MutableStateFlow(false)
    private val _ephemeralMessages = MutableStateFlow<List<ChatMessageEntity>>(emptyList())
    private val _generationState = MutableStateFlow<GenerationUiState>(GenerationUiState.Idle)
    private val _searchQuery = MutableStateFlow("")
    private val _pendingTools = MutableStateFlow<Map<Long, PendingToolAction>>(emptyMap())
    private val _lastFailedPrompt = MutableStateFlow<String?>(null)
    private val _attachedLabel = MutableStateFlow<String?>(null)
    private val _attachedContextText = MutableStateFlow<String?>(null)
    private val _attachmentError = MutableStateFlow<String?>(null)
    private val _messageFeedback = MutableStateFlow<Map<Long, Boolean>>(emptyMap())
    private var activeGenerationJob: Job? = null

    private val activeMessagesFlow = combine(_isTemporaryMode, _activeConversationId, _ephemeralMessages) { temp, id, ephem ->
        Triple(temp, id, ephem)
    }.flatMapLatest { (temp, id, ephem) ->
        if (temp) flowOf(ephem)
        else if (id == null) flowOf(emptyList())
        else aiMemoryRepo.observeMessages(id)
    }

    private val voiceBundleFlow = combine(
        voiceController.voiceState,
        voiceController.partialTranscript,
        voiceController.voiceError
    ) { state, partial, err ->
        Triple(state, partial, err)
    }

    private val baseFlow = combine(
        preferencesRepo.preferencesFlow,
        aiMemoryRepo.conversations,
        _activeConversationId,
        activeMessagesFlow,
        _generationState
    ) { prefs, convs, activeId, msgs, genState ->
        BaseBundle(prefs, convs, activeId, msgs, genState)
    }

    private val extrasFlow = combine(
        _isTemporaryMode,
        aiMemoryRepo.aiProviders,
        _searchQuery,
        _pendingTools,
        _lastFailedPrompt
    ) { temp, providers, query, pending, failed ->
        ExtrasBundle(temp, providers, query, pending, failed)
    }

    private val composerExtrasFlow = combine(
        _attachedLabel,
        _attachedContextText,
        _attachmentError,
        _messageFeedback
    ) { label, ctx, err, feedback ->
        ComposerExtrasBundle(label, ctx, err, feedback)
    }

    val uiState: StateFlow<AssistantUiState> = combine(
        baseFlow,
        voiceBundleFlow,
        extrasFlow,
        composerExtrasFlow
    ) { base, voice, ext, composer ->
        val filteredConvs = if (ext.query.isBlank()) {
            base.conversations
        } else {
            base.conversations.filter { it.title.contains(ext.query, ignoreCase = true) }
        }
        val enabledProviders = ext.providers.filter { it.enabled }
        val activeProviderLabel = if (!base.prefs.isExternalAiPermitted()) {
            "Local Private Mode (AI Off)"
        } else {
            val selected = enabledProviders.firstOrNull { it.id == base.prefs.modelRouting.chatProviderId }
                ?: enabledProviders.firstOrNull { it.isDefault }
                ?: enabledProviders.firstOrNull()
            selected?.let { "${it.name} (${it.modelName})" } ?: aiProvider.providerName
        }

        AssistantUiState(
            preferences = base.prefs,
            conversations = filteredConvs,
            activeConversationId = base.activeId,
            messages = base.messages,
            isTemporaryMode = ext.isTemp,
            availableProviders = enabledProviders,
            activeProviderLabel = activeProviderLabel,
            generationState = base.genState,
            voiceState = voice.first,
            partialVoiceText = voice.second,
            voiceError = voice.third,
            searchQuery = ext.query,
            pendingToolActions = ext.pending,
            lastFailedPrompt = ext.failed,
            attachedLabel = composer.attachedLabel,
            attachedContextText = composer.attachedContextText,
            attachmentError = composer.attachmentError,
            messageFeedback = composer.messageFeedback
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = AssistantUiState()
    )

    init {
        viewModelScope.launch {
            val convs = aiMemoryRepo.conversations.first()
            if (convs.isNotEmpty() && _activeConversationId.value == null) {
                _activeConversationId.value = convs.first().id
            }
        }
    }

    fun selectConversation(id: Long) {
        _isTemporaryMode.value = false
        _activeConversationId.value = id
        _generationState.value = GenerationUiState.Idle
    }

    fun startNewConversation() {
        _ephemeralMessages.value = emptyList()
        _activeConversationId.value = null
        _generationState.value = GenerationUiState.Idle
        _lastFailedPrompt.value = null
    }

    fun toggleTemporaryMode() {
        val next = !_isTemporaryMode.value
        _isTemporaryMode.value = next
        _ephemeralMessages.value = emptyList()
        _generationState.value = GenerationUiState.Idle
        _lastFailedPrompt.value = null
    }

    fun selectChatProvider(providerId: Long) {
        viewModelScope.launch {
            val currentRouting = preferencesRepo.preferencesFlow.first().modelRouting
            preferencesRepo.updateModelRouting(currentRouting.copy(chatProviderId = providerId))
        }
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun renameConversation(id: Long, title: String) {
        viewModelScope.launch { aiMemoryRepo.renameConversation(id, title) }
    }

    fun deleteConversation(id: Long) {
        viewModelScope.launch {
            aiMemoryRepo.deleteConversation(id)
            if (_activeConversationId.value == id) {
                val remaining = aiMemoryRepo.conversations.first()
                _activeConversationId.value = remaining.firstOrNull()?.id
            }
        }
    }

    fun setLanguage(language: AssistantLanguage) {
        viewModelScope.launch { preferencesRepo.updateLanguage(language) }
    }

    fun stopGeneration() {
        activeGenerationJob?.cancel()
        activeGenerationJob = null
        val streamingText = (_generationState.value as? GenerationUiState.Streaming)?.text
        if (!streamingText.isNullOrBlank()) {
            if (_isTemporaryMode.value) {
                appendEphemeralMessage("ASSISTANT", "$streamingText\n\n[Stopped]")
            } else {
                _activeConversationId.value?.let { convId ->
                    viewModelScope.launch {
                        aiMemoryRepo.addMessage(
                            ChatMessageEntity(
                                conversationId = convId,
                                role = "ASSISTANT",
                                content = "$streamingText\n\n[Stopped]"
                            )
                        )
                    }
                }
            }
        }
        _generationState.value = GenerationUiState.Idle
    }

    fun retryLastFailed() {
        val prompt = _lastFailedPrompt.value ?: return
        sendMessage(prompt, speakResponse = false)
    }

    fun setMessageFeedback(messageId: Long, isPositive: Boolean?) {
        _messageFeedback.value = if (isPositive == null) {
            _messageFeedback.value - messageId
        } else {
            _messageFeedback.value + (messageId to isPositive)
        }
    }

    fun attachDocument(context: Context, uri: Uri) {
        viewModelScope.launch {
            _attachmentError.value = null
            KnowledgeDocumentExtractor.extractFromUri(context, uri)
                .onSuccess { extracted ->
                    _attachedLabel.value = extracted.title
                    _attachedContextText.value = extracted.extractedText.take(8000)
                }
                .onFailure { e ->
                    _attachmentError.value = e.localizedMessage ?: "Unable to read attachment."
                }
        }
    }

    fun attachImageLabel(uri: Uri) {
        val name = uri.lastPathSegment?.substringAfterLast('/') ?: "Selected Image"
        _attachmentError.value = null
        _attachedLabel.value = "Image: $name"
        _attachedContextText.value = "User selected an image ($name) from Android Photo Picker. Provide relevant guidance or ask the user for details if visual text isn't included."
    }

    fun clearAttachment() {
        _attachedLabel.value = null
        _attachedContextText.value = null
        _attachmentError.value = null
    }

    fun regenerateLastResponse() {
        if (_generationState.value is GenerationUiState.Loading ||
            _generationState.value is GenerationUiState.Streaming
        ) return
        val currentMessages = uiState.value.messages
        val lastUserIdx = currentMessages.indexOfLast { it.role == "USER" }
        if (lastUserIdx < 0) return
        val lastUserMsg = currentMessages[lastUserIdx]
        val existingAssistant = currentMessages.drop(lastUserIdx + 1).lastOrNull { it.role == "ASSISTANT" }

        activeGenerationJob = viewModelScope.launch {
            _lastFailedPrompt.value = null
            _generationState.value = GenerationUiState.Loading
            try {
                val prefs = preferencesRepo.preferencesFlow.first()
                val temporary = _isTemporaryMode.value
                val historyBefore = if (prefs.privacyCategories.shareConversationsWithAi) {
                    currentMessages.take(lastUserIdx)
                } else emptyList()

                val systemContext = buildSystemPrompt(prefs, temporary)
                val (fullRawReply, _) = aiProvider.streamForTask(
                    taskKind = AiTaskKind.CHAT,
                    history = historyBefore,
                    userMessage = lastUserMsg.content,
                    systemInstructionText = systemContext,
                    onPartialText = { partial ->
                        if (partial.isNotBlank()) {
                            _generationState.value = GenerationUiState.Streaming(partial)
                        }
                    }
                )
                if (fullRawReply.isBlank()) {
                    _generationState.value = GenerationUiState.Error("Empty response during regeneration.")
                    return@launch
                }
                val parsed = AssistantReplyParser.parse(fullRawReply)
                val proposalJson = parsed.toolProposals.firstOrNull()?.let { json.encodeToString(it) }
                if (temporary) {
                    if (existingAssistant != null) {
                        _ephemeralMessages.value = _ephemeralMessages.value.map {
                            if (it.id == existingAssistant.id) {
                                it.copy(content = parsed.visibleText, toolProposalJson = proposalJson)
                            } else it
                        }
                    } else {
                        appendEphemeralMessage("ASSISTANT", parsed.visibleText, proposalJson)
                    }
                } else {
                    if (existingAssistant != null) {
                        aiMemoryRepo.updateMessage(
                            existingAssistant.copy(
                                content = parsed.visibleText,
                                toolProposalJson = proposalJson,
                                timestampMillis = System.currentTimeMillis()
                            )
                        )
                    } else {
                        _activeConversationId.value?.let { convId ->
                            aiMemoryRepo.addMessage(
                                ChatMessageEntity(
                                    conversationId = convId,
                                    role = "ASSISTANT",
                                    content = parsed.visibleText,
                                    toolProposalJson = proposalJson
                                )
                            )
                        }
                    }
                }
                _generationState.value = GenerationUiState.Idle
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Regenerate failed", e)
                _generationState.value = GenerationUiState.Error(
                    e.localizedMessage ?: "Failed to regenerate response."
                )
            }
        }
    }

    private fun appendEphemeralMessage(role: String, content: String, toolJson: String? = null): Long {
        val id = ephemeralIdGen.decrementAndGet()
        _ephemeralMessages.value = _ephemeralMessages.value + ChatMessageEntity(
            id = id,
            conversationId = -1L,
            role = role,
            content = content,
            toolProposalJson = toolJson
        )
        return id
    }

    fun sendMessage(rawPrompt: String, speakResponse: Boolean = false) {
        val prompt = rawPrompt.trim()
        if (prompt.isEmpty()) return
        if (_generationState.value is GenerationUiState.Loading ||
            _generationState.value is GenerationUiState.Streaming
        ) return

        activeGenerationJob = viewModelScope.launch {
            _lastFailedPrompt.value = null
            _generationState.value = GenerationUiState.Loading
            try {
                val prefs = preferencesRepo.preferencesFlow.first()
                val temporary = _isTemporaryMode.value
                val convId = if (temporary) -1L else {
                    _activeConversationId.value ?: aiMemoryRepo.createConversation(
                        title = prompt.take(38),
                        languageCode = prefs.language.name
                    ).also { _activeConversationId.value = it }
                }

                val historyBefore = when {
                    !prefs.privacyCategories.shareConversationsWithAi -> emptyList()
                    temporary -> _ephemeralMessages.value
                    else -> aiMemoryRepo.getMessages(convId)
                }

                val attachedTitle = _attachedLabel.value
                val attachedBody = _attachedContextText.value
                val displayPrompt = if (!attachedTitle.isNullOrBlank()) {
                    "[Attachment: $attachedTitle]\n$prompt"
                } else {
                    prompt
                }
                val aiUserMessage = if (!attachedTitle.isNullOrBlank() && !attachedBody.isNullOrBlank()) {
                    KnowledgeDocumentExtractor.wrapUntrustedDocumentForAi(
                        title = attachedTitle,
                        body = attachedBody,
                        userQuestion = prompt
                    )
                } else {
                    prompt
                }
                clearAttachment()

                if (temporary) {
                    appendEphemeralMessage("USER", displayPrompt)
                } else if (prefs.saveConversationHistory) {
                    aiMemoryRepo.addMessage(
                        ChatMessageEntity(
                            conversationId = convId,
                            role = "USER",
                            content = displayPrompt
                        )
                    )
                }

                val systemContext = buildSystemPrompt(prefs, temporary)
                val (fullRawReply, _) = aiProvider.streamForTask(
                    taskKind = AiTaskKind.CHAT,
                    history = historyBefore,
                    userMessage = aiUserMessage,
                    systemInstructionText = systemContext,
                    onPartialText = { partial ->
                        if (partial.isNotBlank()) {
                            _generationState.value = GenerationUiState.Streaming(partial)
                        }
                    }
                )

                if (fullRawReply.isBlank()) {
                    _lastFailedPrompt.value = prompt
                    _generationState.value = GenerationUiState.Error("PDA received an empty response. Please retry.")
                    return@launch
                }

                val parsed = AssistantReplyParser.parse(fullRawReply)
                val proposalJson = parsed.toolProposals.firstOrNull()?.let { json.encodeToString(it) }
                val assistantMsgId = if (temporary) {
                    appendEphemeralMessage("ASSISTANT", parsed.visibleText, proposalJson)
                } else {
                    aiMemoryRepo.addMessage(
                        ChatMessageEntity(
                            conversationId = convId,
                            role = "ASSISTANT",
                            content = parsed.visibleText,
                            toolProposalJson = proposalJson
                        )
                    )
                }

                val validProposals = parsed.toolProposals.filter { toolRegistry.validateProposal(it).isSuccess }
                if (validProposals.isNotEmpty()) {
                    val auditIds = validProposals.map { toolRegistry.recordPending(it) }
                    val risks = validProposals.map { toolRegistry.riskLevelOf(it.tool) }
                    if (validProposals.size == 1 && toolRegistry.canAutoApprove(validProposals.first())) {
                        val res = toolRegistry.executeProposal(validProposals.first(), prefs.searchProvider, auditIds.first())
                        _pendingTools.value = _pendingTools.value + (
                            assistantMsgId to PendingToolAction(
                                messageId = assistantMsgId,
                                proposals = validProposals,
                                auditIds = auditIds,
                                riskLevels = risks,
                                statusMessage = res.message,
                                stepOutcomes = listOf(res.message),
                                isResolved = true
                            )
                        )
                    } else {
                        _pendingTools.value = _pendingTools.value + (
                            assistantMsgId to PendingToolAction(
                                messageId = assistantMsgId,
                                proposals = validProposals,
                                auditIds = auditIds,
                                riskLevels = risks
                            )
                        )
                    }
                }

                _generationState.value = GenerationUiState.Idle
                if (speakResponse || (prefs.ttsEnabled && voiceController.voiceState.value == VoiceState.PROCESSING)) {
                    voiceController.speak(parsed.visibleText, prefs.language, prefs.ttsSpeechRate)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Assistant chat failed", e)
                _lastFailedPrompt.value = prompt
                _generationState.value = GenerationUiState.Error(
                    e.localizedMessage ?: "Failed to connect to AI provider. Check Privacy Center or network."
                )
            }
        }
    }

    fun approveToolAction(messageId: Long) {
        val pending = _pendingTools.value[messageId] ?: return
        if (pending.isResolved) return
        viewModelScope.launch {
            val prefs = preferencesRepo.preferencesFlow.first()
            val outcomes = toolRegistry.executeBatchProposals(
                proposals = pending.proposals,
                searchProviderType = prefs.searchProvider,
                auditIds = pending.auditIds
            )
            val outcomeStrings = outcomes.map { (p, r) ->
                val badge = if (r.success) "✓" else "✗"
                "$badge ${p.tool}: ${r.message}"
            }
            val summary = outcomeStrings.joinToString("\n")
            _pendingTools.value = _pendingTools.value + (
                messageId to pending.copy(
                    isResolved = true,
                    statusMessage = summary,
                    stepOutcomes = outcomeStrings
                )
            )
            if (_isTemporaryMode.value) {
                appendEphemeralMessage("SYSTEM_TOOL", summary)
            } else {
                _activeConversationId.value?.let { convId ->
                    aiMemoryRepo.addMessage(
                        ChatMessageEntity(
                            conversationId = convId,
                            role = "SYSTEM_TOOL",
                            content = summary
                        )
                    )
                }
            }
        }
    }

    fun cancelToolAction(messageId: Long) {
        val pending = _pendingTools.value[messageId] ?: return
        if (pending.isResolved) return
        viewModelScope.launch {
            pending.proposals.forEachIndexed { idx, proposal ->
                toolRegistry.cancelProposal(proposal, pending.auditIds.getOrNull(idx))
            }
            _pendingTools.value = _pendingTools.value + (
                messageId to pending.copy(
                    isResolved = true,
                    statusMessage = "Cancelled by user."
                )
            )
        }
    }

    fun startVoiceCommand(wakePhraseOnly: Boolean = false) {
        val prefs = uiState.value.preferences
        voiceController.startListening(
            language = prefs.language,
            wakePhraseOnly = wakePhraseOnly
        ) { transcript ->
            sendMessage(transcript, speakResponse = prefs.ttsEnabled)
        }
    }

    fun speakMessage(text: String) {
        val prefs = uiState.value.preferences
        voiceController.speak(text, prefs.language, prefs.ttsSpeechRate)
    }

    private suspend fun buildSystemPrompt(prefs: UserPreferences, temporary: Boolean): String {
        val memoriesText = if (!temporary && prefs.memoryEnabled && prefs.privacyCategories.shareMemoriesWithAi) {
            val memories = aiMemoryRepo.getApprovedMemories().filter {
                !it.isSensitive || prefs.privacyCategories.shareSensitiveMemories
            }
            if (memories.isEmpty()) "None saved yet."
            else memories.take(20).joinToString("\n") { "- [${it.category}] ${it.title}: ${it.content}" }
        } else {
            "Memory context disabled for this conversation."
        }

        val liveSummary = buildString {
            appendLine("Date: ${LocalDate.now()}")
            if (prefs.privacyCategories.shareTasksAndSchedule) {
                val todayEpoch = LocalDate.now().toEpochDay()
                val tasks = productivityRepo.tasks.first()
                val openTasks = tasks.filter { !it.isCompleted }
                val dueToday = openTasks.filter { it.dueDateEpochDay == todayEpoch }
                val goals = productivityRepo.goals.first().filter { !it.isCompleted }
                val reminders = productivityRepo.reminders.first().filter {
                    it.status == ReminderStatus.SCHEDULED.name || it.status == ReminderStatus.SNOOZED.name
                }
                val eventsToday = productivityRepo.plannerEvents.first().filter { it.dateEpochDay == todayEpoch }
                appendLine("Open tasks: ${openTasks.size} (${dueToday.size} due today: ${dueToday.take(5).joinToString { it.title }})")
                appendLine("Active reminders: ${reminders.size} (${reminders.take(4).joinToString { it.title }})")
                appendLine("Today's planner events: ${eventsToday.size} (${eventsToday.take(4).joinToString { it.title }})")
                appendLine("Active goals: ${goals.size} (${goals.take(4).joinToString { "${it.title} (${it.progressPercent}%)" }})")
            } else {
                appendLine("Tasks & schedule sharing disabled in Privacy Center.")
            }
            if (prefs.privacyCategories.shareFinanceSummary) {
                val transactions = lifeModulesRepo.transactions.first()
                val finSummary = LifeModulesRepository.computeFinanceSummary(transactions)
                appendLine("Monthly Finance (PKR): Income ${"%.0f".format(finSummary.monthlyIncomePkr)}, Expense ${"%.0f".format(finSummary.monthlyExpensePkr)}, Budget ${"%.0f".format(prefs.monthlyBudgetPkr)}")
            }
        }.trim()

        return FirebaseGeminiAiProvider.buildSystemInstruction(
            userName = prefs.userName,
            language = prefs.language,
            memoriesSummary = memoriesText,
            liveWorkspaceSummary = liveSummary
        )
    }

    private data class BaseBundle(
        val prefs: UserPreferences,
        val conversations: List<ConversationEntity>,
        val activeId: Long?,
        val messages: List<ChatMessageEntity>,
        val genState: GenerationUiState
    )

    private data class ExtrasBundle(
        val isTemp: Boolean,
        val providers: List<AiProviderConfigEntity>,
        val query: String,
        val pending: Map<Long, PendingToolAction>,
        val failed: String?
    )

    private data class ComposerExtrasBundle(
        val attachedLabel: String?,
        val attachedContextText: String?,
        val attachmentError: String?,
        val messageFeedback: Map<Long, Boolean>
    )

    class Factory(
        private val aiProvider: AiProvider,
        private val toolRegistry: AgentToolRegistry,
        private val aiMemoryRepo: AiAndMemoryRepository,
        private val productivityRepo: ProductivityRepository,
        private val lifeModulesRepo: LifeModulesRepository,
        private val preferencesRepo: UserPreferencesRepository,
        private val voiceController: VoiceController
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            AssistantViewModel(
                aiProvider,
                toolRegistry,
                aiMemoryRepo,
                productivityRepo,
                lifeModulesRepo,
                preferencesRepo,
                voiceController
            ) as T
    }

    companion object {
        private const val TAG = "AssistantViewModel"
    }
}
