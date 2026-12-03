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
import com.example.core.offline.OfflineCapabilityInspector
import com.example.core.offline.OfflineCommandProcessor
import com.example.core.security.KeystoreCryptoManager
import com.example.core.voice.HelloPdaBus
import com.example.core.voice.VoiceController
import com.example.core.voice.VoiceState
import com.example.data.local.entity.AiAuthMethod
import com.example.data.local.entity.AiProviderConfigEntity
import com.example.data.local.entity.AiProviderKind
import com.example.data.local.entity.AiRequestFormat
import com.example.data.local.entity.ChatMessageEntity
import com.example.data.local.entity.ConversationEntity
import com.example.data.local.entity.MemoryCategory
import com.example.data.local.entity.MemoryEntity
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

data class ProviderKeyPromptRequest(
    val providerName: String,
    val kind: AiProviderKind,
    val modelName: String,
    val baseUrl: String
)

data class AssistantUiState(
    val preferences: UserPreferences = UserPreferences(),
    val conversations: List<ConversationEntity> = emptyList(),
    val archivedConversations: List<ConversationEntity> = emptyList(),
    val activeConversationId: Long? = null,
    val activeConversationProviderId: Long? = null,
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
    val messageFeedback: Map<Long, Boolean> = emptyMap(),
    val providerKeyPrompt: ProviderKeyPromptRequest? = null,
    val showArchivedHistory: Boolean = false
)

@OptIn(ExperimentalCoroutinesApi::class)
class AssistantViewModel(
    private val appContext: Context? = null,
    private val aiProvider: AiProvider,
    private val toolRegistry: AgentToolRegistry,
    private val aiMemoryRepo: AiAndMemoryRepository,
    private val productivityRepo: ProductivityRepository,
    private val lifeModulesRepo: LifeModulesRepository,
    private val preferencesRepo: UserPreferencesRepository,
    val voiceController: VoiceController,
    private val offlineCommandProcessor: OfflineCommandProcessor? = null,
    private val keystoreCrypto: KeystoreCryptoManager? = null
) : ViewModel() {

    private val json = Json { ignoreUnknownKeys = true }
    private val ephemeralIdGen = AtomicLong(-10L)

    // Cold-start intentionally opens in a blank new chat (activeConversationId = null)
    private val _activeConversationId = MutableStateFlow<Long?>(null)
    private val _pendingNewChatProviderId = MutableStateFlow<Long?>(null)
    private val _isTemporaryMode = MutableStateFlow(false)
    private val _ephemeralMessages = MutableStateFlow<List<ChatMessageEntity>>(emptyList())
    private val _generationState = MutableStateFlow<GenerationUiState>(GenerationUiState.Idle)
    private val _searchQuery = MutableStateFlow("")
    private val _showArchivedHistory = MutableStateFlow(false)
    private val _pendingTools = MutableStateFlow<Map<Long, PendingToolAction>>(emptyMap())
    private val _lastFailedPrompt = MutableStateFlow<String?>(null)
    private val _attachedLabel = MutableStateFlow<String?>(null)
    private val _attachedContextText = MutableStateFlow<String?>(null)
    private val _attachmentError = MutableStateFlow<String?>(null)
    private val _messageFeedback = MutableStateFlow<Map<Long, Boolean>>(emptyMap())
    private val _providerKeyPrompt = MutableStateFlow<ProviderKeyPromptRequest?>(null)
    private var activeGenerationJob: Job? = null
    private var lastWakeCommandText: String = ""
    private var lastWakeCommandAtMillis: Long = 0L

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
        aiMemoryRepo.archivedConversations,
        _activeConversationId,
        activeMessagesFlow,
        _generationState
    ) { arr ->
        @Suppress("UNCHECKED_CAST")
        BaseBundle(
            prefs = arr[0] as UserPreferences,
            conversations = arr[1] as List<ConversationEntity>,
            archived = arr[2] as List<ConversationEntity>,
            activeId = arr[3] as Long?,
            messages = arr[4] as List<ChatMessageEntity>,
            genState = arr[5] as GenerationUiState
        )
    }

    private val extrasFlow = combine(
        _isTemporaryMode,
        aiMemoryRepo.aiProviders,
        _searchQuery,
        _pendingTools,
        _lastFailedPrompt,
        _pendingNewChatProviderId,
        _showArchivedHistory
    ) { arr ->
        @Suppress("UNCHECKED_CAST")
        ExtrasBundle(
            isTemp = arr[0] as Boolean,
            providers = arr[1] as List<AiProviderConfigEntity>,
            query = arr[2] as String,
            pending = arr[3] as Map<Long, PendingToolAction>,
            failed = arr[4] as String?,
            pendingProviderId = arr[5] as Long?,
            showArchived = arr[6] as Boolean
        )
    }

    private val composerExtrasFlow = combine(
        _attachedLabel,
        _attachedContextText,
        _attachmentError,
        _messageFeedback,
        _providerKeyPrompt
    ) { label, ctx, err, feedback, keyPrompt ->
        ComposerExtrasBundle(label, ctx, err, feedback, keyPrompt)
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
        val filteredArchived = if (ext.query.isBlank()) {
            base.archived
        } else {
            base.archived.filter { it.title.contains(ext.query, ignoreCase = true) }
        }
        val enabledProviders = ext.providers.filter { it.enabled }
        val activeConv = (base.conversations + base.archived).firstOrNull { it.id == base.activeId }
        val effectiveConvProviderId = activeConv?.providerId ?: ext.pendingProviderId

        val activeProviderLabel = when {
            base.prefs.offlineModeEnabled -> "Offline System (Local Engine)"
            !base.prefs.isExternalAiPermitted() -> "Local Private Mode (AI Off)"
            else -> {
                val convPreferred = effectiveConvProviderId?.let { pid ->
                    enabledProviders.firstOrNull { it.id == pid }
                }
                val selected = convPreferred
                    ?: enabledProviders.firstOrNull { it.id == base.prefs.modelRouting.chatProviderId }
                    ?: enabledProviders.firstOrNull { it.isDefault }
                    ?: enabledProviders.firstOrNull()
                selected?.let { "${it.name} (${it.modelName})" } ?: aiProvider.providerName
            }
        }

        AssistantUiState(
            preferences = base.prefs,
            conversations = filteredConvs,
            archivedConversations = filteredArchived,
            activeConversationId = base.activeId,
            activeConversationProviderId = effectiveConvProviderId,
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
            messageFeedback = composer.messageFeedback,
            providerKeyPrompt = composer.providerKeyPrompt,
            showArchivedHistory = ext.showArchived
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = AssistantUiState()
    )

    init {
        viewModelScope.launch {
            HelloPdaBus.wakeCommands.collect { command ->
                handleWakeCommand(command)
            }
        }
    }

    fun handleWakeCommand(command: String) {
        val clean = command.trim()
        if (clean.isEmpty() || clean == "Hello PDA") return
        val now = System.currentTimeMillis()
        if (clean == lastWakeCommandText && (now - lastWakeCommandAtMillis) < 2500L) {
            return
        }
        lastWakeCommandText = clean
        lastWakeCommandAtMillis = now
        sendMessage(clean, speakResponse = true)
    }

    fun selectConversation(id: Long) {
        _isTemporaryMode.value = false
        _activeConversationId.value = id
        _pendingNewChatProviderId.value = null
        _generationState.value = GenerationUiState.Idle
    }

    fun startNewConversation() {
        _ephemeralMessages.value = emptyList()
        _activeConversationId.value = null
        _pendingNewChatProviderId.value = null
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

    /**
     * Switches the AI provider ONLY for the current conversation (preserving context),
     * falling back cleanly if the provider was removed/disabled later.
     */
    fun selectChatProvider(providerId: Long) {
        viewModelScope.launch {
            val provider = aiMemoryRepo.getAiProviderById(providerId) ?: return@launch
            val activeId = _activeConversationId.value
            if (activeId == null) {
                _pendingNewChatProviderId.value = providerId
            } else {
                aiMemoryRepo.updateConversationProvider(activeId, providerId, provider.modelName)
            }
        }
    }

    fun setConversationArchived(id: Long, archived: Boolean) {
        viewModelScope.launch {
            aiMemoryRepo.setConversationArchived(id, archived)
            if (archived && _activeConversationId.value == id) {
                _activeConversationId.value = null
            }
        }
    }

    fun toggleShowArchivedHistory(show: Boolean) {
        _showArchivedHistory.value = show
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
                _activeConversationId.value = null
            }
        }
    }

    fun setLanguage(language: AssistantLanguage) {
        viewModelScope.launch { preferencesRepo.updateLanguage(language) }
    }

    fun toggleOfflineMode(enabled: Boolean) {
        viewModelScope.launch { preferencesRepo.updateOfflineModeEnabled(enabled) }
    }

    fun dismissProviderKeyPrompt() {
        _providerKeyPrompt.value = null
    }

    fun saveConversationalProviderKey(
        name: String,
        kind: AiProviderKind,
        modelName: String,
        baseUrl: String,
        apiKey: String
    ) {
        val crypto = keystoreCrypto ?: return
        if (name.isBlank() || modelName.isBlank()) return
        viewModelScope.launch {
            val slot = if (apiKey.isNotBlank()) {
                KeystoreCryptoManager.providerSlot(System.currentTimeMillis()).also {
                    crypto.saveSecret(it, apiKey)
                }
            } else ""
            val savedId = aiMemoryRepo.saveAiProvider(
                AiProviderConfigEntity(
                    name = name.trim(),
                    providerType = kind.name,
                    baseUrl = baseUrl.trim().trimEnd('/'),
                    endpointPath = if (kind == AiProviderKind.OPENAI_COMPATIBLE) "/chat/completions" else "",
                    authMethod = if (kind == AiProviderKind.GEMINI_REST) AiAuthMethod.API_KEY_HEADER.name else AiAuthMethod.BEARER_TOKEN.name,
                    authHeaderName = if (kind == AiProviderKind.GEMINI_REST) "x-goog-api-key" else "Authorization",
                    modelName = modelName.trim(),
                    requestFormat = if (kind == AiProviderKind.GEMINI_REST) AiRequestFormat.GEMINI_GENERATE_CONTENT.name else AiRequestFormat.OPENAI_CHAT.name,
                    apiKeySlot = slot,
                    enabled = true,
                    isDefault = false
                )
            )
            selectChatProvider(savedId)
            _providerKeyPrompt.value = null
            val convId = _activeConversationId.value
            if (convId != null) {
                aiMemoryRepo.addMessage(
                    ChatMessageEntity(
                        conversationId = convId,
                        role = "SYSTEM_TOOL",
                        content = "✓ Securely stored API credentials for \"$name\" in Android Keystore and switched this chat to it."
                    )
                )
            }
        }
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
                val convProviderId = _activeConversationId.value?.let { aiMemoryRepo.getConversationById(it)?.providerId }
                    ?: _pendingNewChatProviderId.value
                val historyBefore = if (prefs.privacyCategories.shareConversationsWithAi) {
                    currentMessages.take(lastUserIdx)
                } else emptyList()

                val internetConnected = appContext?.let { OfflineCapabilityInspector.isInternetAvailable(it) } ?: true
                if ((prefs.offlineModeEnabled || !internetConnected || !prefs.isExternalAiPermitted()) &&
                    offlineCommandProcessor != null
                ) {
                    val offlineResult = offlineCommandProcessor.process(lastUserMsg.content)
                    val offlineText = "**[${offlineResult.title}]**\n${offlineResult.reply}"
                    replaceOrAppendRegeneratedAssistant(temporary, existingAssistant, offlineText, null)
                    _generationState.value = GenerationUiState.Idle
                    return@launch
                }

                val taskKind = resolveTaskKind(lastUserMsg.content, prefs, convProviderId)
                val systemContext = buildSystemPrompt(prefs, temporary, lastUserMsg.content)
                val (fullRawReply, _) = aiProvider.streamForTask(
                    taskKind = taskKind,
                    history = historyBefore,
                    userMessage = lastUserMsg.content,
                    systemInstructionText = systemContext,
                    preferredProviderId = convProviderId,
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
                replaceOrAppendRegeneratedAssistant(temporary, existingAssistant, parsed.visibleText, proposalJson)
                _generationState.value = GenerationUiState.Idle
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Regenerate failed", e)
                if (offlineCommandProcessor != null) {
                    val fallbackRes = offlineCommandProcessor.process(lastUserMsg.content)
                    if (fallbackRes.handled) {
                        val msg = "**[Local Fallback: ${fallbackRes.title}]**\n${fallbackRes.reply}"
                        replaceOrAppendRegeneratedAssistant(_isTemporaryMode.value, existingAssistant, msg, null)
                        _generationState.value = GenerationUiState.Idle
                        return@launch
                    }
                }
                _generationState.value = GenerationUiState.Error(
                    e.localizedMessage ?: "Failed to regenerate response."
                )
            }
        }
    }

    private suspend fun replaceOrAppendRegeneratedAssistant(
        temporary: Boolean,
        existingAssistant: ChatMessageEntity?,
        content: String,
        proposalJson: String?
    ) {
        if (temporary) {
            if (existingAssistant != null) {
                _ephemeralMessages.value = _ephemeralMessages.value.map {
                    if (it.id == existingAssistant.id) {
                        it.copy(content = content, toolProposalJson = proposalJson)
                    } else it
                }
            } else {
                appendEphemeralMessage("ASSISTANT", content, proposalJson)
            }
        } else {
            if (existingAssistant != null) {
                aiMemoryRepo.updateMessage(
                    existingAssistant.copy(
                        content = content,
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
                            content = content,
                            toolProposalJson = proposalJson
                        )
                    )
                }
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
                val pendingProviderId = _pendingNewChatProviderId.value
                val convId = if (temporary) -1L else {
                    _activeConversationId.value ?: run {
                        val prov = pendingProviderId?.let { aiMemoryRepo.getAiProviderById(it) }
                        aiMemoryRepo.createConversation(
                            title = prompt.take(38),
                            languageCode = prefs.language.name,
                            providerId = pendingProviderId,
                            modelName = prov?.modelName.orEmpty()
                        ).also {
                            _activeConversationId.value = it
                            _pendingNewChatProviderId.value = null
                        }
                    }
                }

                val activeConv = if (!temporary && convId > 0L) aiMemoryRepo.getConversationById(convId) else null
                val preferredProviderId = activeConv?.providerId ?: pendingProviderId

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

                // Route through deterministic OfflineCommandProcessor when Offline Mode or no internet
                val internetConnected = appContext?.let { OfflineCapabilityInspector.isInternetAvailable(it) } ?: true
                if ((prefs.offlineModeEnabled || !internetConnected || !prefs.isExternalAiPermitted()) &&
                    offlineCommandProcessor != null
                ) {
                    val offlineResult = offlineCommandProcessor.process(prompt)
                    val offlineText = "**[${offlineResult.title}]**\n${offlineResult.reply}"
                    if (temporary) {
                        appendEphemeralMessage("ASSISTANT", offlineText)
                    } else {
                        aiMemoryRepo.addMessage(
                            ChatMessageEntity(
                                conversationId = convId,
                                role = "ASSISTANT",
                                content = offlineText
                            )
                        )
                    }
                    _generationState.value = GenerationUiState.Idle
                    if (speakResponse || prefs.ttsEnabled) {
                        voiceController.speak(offlineResult.reply, prefs.language, prefs.ttsSpeechRate)
                    }
                    return@launch
                }

                maybeSuggestPendingMemory(prompt, prefs, temporary)

                val taskKind = resolveTaskKind(prompt, prefs, preferredProviderId)
                val systemContext = buildSystemPrompt(prefs, temporary, prompt)
                val (fullRawReply, _) = aiProvider.streamForTask(
                    taskKind = taskKind,
                    history = historyBefore,
                    userMessage = aiUserMessage,
                    systemInstructionText = systemContext,
                    preferredProviderId = preferredProviderId,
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
                        if (res.requiresUiPrompt == "PROVIDER_KEY_SHEET") {
                            openProviderPromptFromParams(res.promptParams)
                        }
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
                // If online call fails due to network, try deterministic local fallback gracefully
                if (offlineCommandProcessor != null) {
                    val fallbackRes = offlineCommandProcessor.process(prompt)
                    if (fallbackRes.handled) {
                        val msg = "**[Local Fallback: ${fallbackRes.title}]**\n${fallbackRes.reply}"
                        val convId = _activeConversationId.value
                        if (_isTemporaryMode.value) {
                            appendEphemeralMessage("ASSISTANT", msg)
                        } else if (convId != null) {
                            aiMemoryRepo.addMessage(
                                ChatMessageEntity(
                                    conversationId = convId,
                                    role = "ASSISTANT",
                                    content = msg
                                )
                            )
                        }
                        _generationState.value = GenerationUiState.Idle
                        return@launch
                    }
                }
                _lastFailedPrompt.value = prompt
                _generationState.value = GenerationUiState.Error(
                    e.localizedMessage ?: "Failed to connect to AI provider. Check Privacy Center or network."
                )
            }
        }
    }

    private fun openProviderPromptFromParams(params: Map<String, String>) {
        val kind = runCatching { AiProviderKind.valueOf(params["kind"].orEmpty().uppercase()) }
            .getOrDefault(AiProviderKind.OPENAI_COMPATIBLE)
        _providerKeyPrompt.value = ProviderKeyPromptRequest(
            providerName = params["providerName"].orEmpty().ifBlank { "Custom AI Provider" },
            kind = kind,
            modelName = params["modelName"].orEmpty().ifBlank {
                if (kind == AiProviderKind.GEMINI_REST) "gemini-2.5-flash" else "gpt-4o-mini"
            },
            baseUrl = params["baseUrl"].orEmpty().ifBlank {
                if (kind == AiProviderKind.GEMINI_REST) "https://generativelanguage.googleapis.com/v1beta"
                else "https://api.openai.com/v1"
            }
        )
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
            outcomes.forEach { (_, r) ->
                if (r.requiresUiPrompt == "PROVIDER_KEY_SHEET") {
                    openProviderPromptFromParams(r.promptParams)
                }
            }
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

    private fun resolveTaskKind(
        prompt: String,
        prefs: UserPreferences,
        preferredProviderId: Long?
    ): AiTaskKind {
        if (preferredProviderId != null && preferredProviderId > 0L) return AiTaskKind.CHAT
        if (prefs.modelRouting.reasoningProviderId <= 0L) return AiTaskKind.CHAT
        val lower = prompt.trim().lowercase()
        val isExplicitOrComplex = lower.startsWith("/reason") ||
            lower.startsWith("/think") ||
            REASONING_HINTS.any { it in lower } ||
            lower.length >= 240
        return if (isExplicitOrComplex) AiTaskKind.REASONING else AiTaskKind.CHAT
    }

    private suspend fun maybeSuggestPendingMemory(
        prompt: String,
        prefs: UserPreferences,
        temporary: Boolean
    ) {
        if (temporary || !prefs.memoryEnabled || !prefs.memoryAutoSuggest || !prefs.privacyCategories.shareMemoriesWithAi) {
            return
        }
        val clean = prompt.trim()
        if (clean.length < 12 || clean.length > 260) return
        val lower = clean.lowercase()
        if (SENSITIVE_MEMORY_KEYWORDS.any { it in lower }) return

        val category = when {
            lower.startsWith("i prefer ") || lower.startsWith("my favorite ") || lower.startsWith("always respond ") ->
                MemoryCategory.PREFERENCE
            lower.startsWith("my goal is ") || lower.startsWith("i want to learn ") ->
                MemoryCategory.GOAL
            lower.startsWith("i am a ") || lower.startsWith("i work as ") || lower.startsWith("my name is ") ->
                MemoryCategory.USER_FACT
            else -> return
        }
        val existing = aiMemoryRepo.memories.first()
        if (existing.any { it.content.equals(clean, ignoreCase = true) }) return

        val title = clean.take(40).trimEnd('.', ' ')
        aiMemoryRepo.saveMemory(
            MemoryEntity(
                category = category.name,
                title = "Suggested: $title",
                content = clean,
                userApproved = false,
                isSensitive = false
            )
        )
    }

    private suspend fun buildSystemPrompt(
        prefs: UserPreferences,
        temporary: Boolean,
        userQuery: String = ""
    ): String {
        val memoriesText = if (!temporary && prefs.memoryEnabled && prefs.privacyCategories.shareMemoriesWithAi) {
            val memories = aiMemoryRepo.getApprovedMemories().filter {
                !it.isSensitive || prefs.privacyCategories.shareSensitiveMemories
            }
            if (memories.isEmpty()) {
                "None saved yet."
            } else {
                val queryTokens = userQuery.lowercase()
                    .split(Regex("[^a-z0-9]+"))
                    .filter { it.length >= 3 }
                    .toSet()
                val ranked = memories.sortedWith(
                    compareByDescending<MemoryEntity> { mem ->
                        if (queryTokens.isEmpty()) 0
                        else queryTokens.count { tok ->
                            mem.title.contains(tok, ignoreCase = true) ||
                                mem.content.contains(tok, ignoreCase = true)
                        }
                    }.thenByDescending { it.updatedAtMillis }
                )
                val sb = StringBuilder()
                for (mem in ranked.take(25)) {
                    val line = "- [${mem.category}] ${mem.title}: ${mem.content}"
                    if (sb.length + line.length + 1 > MAX_MEMORY_PROMPT_CHARS) break
                    if (sb.isNotEmpty()) sb.append('\n')
                    sb.append(line)
                }
                sb.toString().ifBlank { "None saved yet." }
            }
        } else {
            "Memory context disabled for this conversation."
        }

        val liveSummary = buildString {
            appendLine("Date: ${LocalDate.now()}")
            if (prefs.focusModeActive) {
                appendLine("Focus Mode: ACTIVE ('${prefs.focusModeTitle}', allowed: ${prefs.focusModeAllowedActivities})")
            }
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
        val archived: List<ConversationEntity>,
        val activeId: Long?,
        val messages: List<ChatMessageEntity>,
        val genState: GenerationUiState
    )

    private data class ExtrasBundle(
        val isTemp: Boolean,
        val providers: List<AiProviderConfigEntity>,
        val query: String,
        val pending: Map<Long, PendingToolAction>,
        val failed: String?,
        val pendingProviderId: Long?,
        val showArchived: Boolean
    )

    private data class ComposerExtrasBundle(
        val attachedLabel: String?,
        val attachedContextText: String?,
        val attachmentError: String?,
        val messageFeedback: Map<Long, Boolean>,
        val providerKeyPrompt: ProviderKeyPromptRequest?
    )

    class Factory(
        private val appContext: Context? = null,
        private val aiProvider: AiProvider,
        private val toolRegistry: AgentToolRegistry,
        private val aiMemoryRepo: AiAndMemoryRepository,
        private val productivityRepo: ProductivityRepository,
        private val lifeModulesRepo: LifeModulesRepository,
        private val preferencesRepo: UserPreferencesRepository,
        private val voiceController: VoiceController,
        private val offlineCommandProcessor: OfflineCommandProcessor? = null,
        private val keystoreCrypto: KeystoreCryptoManager? = null
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            AssistantViewModel(
                appContext,
                aiProvider,
                toolRegistry,
                aiMemoryRepo,
                productivityRepo,
                lifeModulesRepo,
                preferencesRepo,
                voiceController,
                offlineCommandProcessor,
                keystoreCrypto
            ) as T
    }

    companion object {
        private const val TAG = "AssistantViewModel"
        private const val MAX_MEMORY_PROMPT_CHARS = 3500
        private val REASONING_HINTS = listOf(
            "step by step", "step-by-step", "analyze", "architecture", "debug", "proof",
            "trade-off", "tradeoff", "compare", "algorithm", "refactor", "root cause"
        )
        private val SENSITIVE_MEMORY_KEYWORDS = listOf(
            "password", "pin", "otp", "api key", "secret", "token", "cnic", "credit card", "cvv"
        )
    }
}
