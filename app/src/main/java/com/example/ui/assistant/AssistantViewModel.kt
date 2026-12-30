package com.example.ui.assistant

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.ai.AgentActivityState
import com.example.core.ai.AgentStepLog
import com.example.core.ai.AgentStepStatus
import com.example.core.ai.AgentToolRegistry
import com.example.core.ai.AiProvider
import com.example.core.ai.AiRouter
import com.example.core.ai.AiTaskKind
import com.example.core.ai.AssistantReplyParser
import com.example.core.ai.ChatAttachment
import com.example.core.ai.ChatAttachmentCodec
import com.example.core.ai.DiscoveredModelInfo
import com.example.core.ai.FirebaseGeminiAiProvider
import com.example.core.ai.ToolProposal
import com.example.core.ai.ToolRiskLevel
import com.example.core.device.DeviceIntegrationManager
import com.example.core.knowledge.KnowledgeDocumentExtractor
import com.example.core.offline.OfflineCapabilityInspector
import com.example.core.offline.OfflineCommandProcessor
import com.example.core.security.KeystoreCryptoManager
import com.example.core.security.SecurityCenterManager
import com.example.core.security.SecurityScope
import com.example.core.sharing.ConversationExporter
import com.example.core.sharing.ExportFormat
import com.example.core.voice.HelloPdaBus
import com.example.core.voice.VoiceController
import com.example.core.voice.VoiceState
import com.example.data.local.entity.AiAuthMethod
import com.example.data.local.entity.AiProviderConfigEntity
import com.example.data.local.entity.AiProviderKind
import com.example.data.local.entity.AiRequestFormat
import com.example.data.local.entity.ChatMessageEntity
import com.example.data.local.entity.ConversationEntity
import com.example.data.local.entity.KnowledgeDocumentEntity
import com.example.data.local.entity.LocalModelEntity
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicLong

sealed interface GenerationUiState {
    data object Idle : GenerationUiState
    data object Loading : GenerationUiState
    data class Streaming(val text: String) : GenerationUiState
    data class Error(val message: String) : GenerationUiState
}

enum class VoiceCaptureMode {
    NONE,
    RECORDING_FOR_EDIT,
    RECORDING_FOR_DIRECT_SEND,
    PENDING_REVIEW,
    WAITING_SEND,
    ERROR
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
    val activeConversationModelName: String = "",
    val messages: List<ChatMessageEntity> = emptyList(),
    val isTemporaryMode: Boolean = false,
    val availableProviders: List<AiProviderConfigEntity> = emptyList(),
    val discoveredModelsByProvider: Map<Long, List<DiscoveredModelInfo>> = emptyMap(),
    val isDiscoveringModels: Boolean = false,
    val activeProviderLabel: String = "Gemini (Built-in)",
    val localAiPrimaryActive: Boolean = false,
    val localAiNeedsSetupPrompt: Boolean = false,
    val generationState: GenerationUiState = GenerationUiState.Idle,
    val voiceState: VoiceState = VoiceState.IDLE,
    val partialVoiceText: String = "",
    val voiceError: String? = null,
    val voiceCaptureMode: VoiceCaptureMode = VoiceCaptureMode.NONE,
    val voiceTranscriptDraft: String = "",
    val voiceRmsLevel: Float = 0f,
    val voiceConversationActive: Boolean = false,
    val lastSpokenText: String = "",
    val isLiveDictating: Boolean = false,
    val liveDictationPrefix: String = "",
    val finalizedDictationText: String? = null,
    val finalizedDictationVersion: Long = 0L,
    val searchQuery: String = "",
    val contentMatchedConversationIds: Set<Long> = emptySet(),
    val pendingToolActions: Map<Long, PendingToolAction> = emptyMap(),
    val agentActivity: AgentActivityState = AgentActivityState(),
    val lastFailedPrompt: String? = null,
    val attachedLabel: String? = null,
    val attachedContextText: String? = null,
    val attachments: List<ChatAttachment> = emptyList(),
    val attachmentError: String? = null,
    val messageFeedback: Map<Long, Boolean> = emptyMap(),
    val selectedMessageIds: Set<Long> = emptySet(),
    val pendingMemorySuggestions: List<MemoryEntity> = emptyList(),
    val providerKeyPrompt: ProviderKeyPromptRequest? = null,
    val showArchivedHistory: Boolean = false,
    val statusBanner: String? = null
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
    private val keystoreCrypto: KeystoreCryptoManager? = null,
    private val deviceManager: DeviceIntegrationManager? = null,
    private val securityCenterManager: SecurityCenterManager? = null
) : ViewModel() {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val ephemeralIdGen = AtomicLong(-10L)

    private val _activeConversationId = MutableStateFlow<Long?>(null)
    private val _pendingNewChatProviderId = MutableStateFlow<Long?>(null)
    private val _pendingNewChatModelName = MutableStateFlow("")
    private val _isTemporaryMode = MutableStateFlow(false)
    private val _ephemeralMessages = MutableStateFlow<List<ChatMessageEntity>>(emptyList())
    private val _generationState = MutableStateFlow<GenerationUiState>(GenerationUiState.Idle)
    private val _searchQuery = MutableStateFlow("")
    private val _contentMatchedConvIds = MutableStateFlow<Set<Long>>(emptySet())
    private val _showArchivedHistory = MutableStateFlow(false)
    private val _pendingTools = MutableStateFlow<Map<Long, PendingToolAction>>(emptyMap())
    private val _agentActivity = MutableStateFlow(AgentActivityState())
    private val _lastFailedPrompt = MutableStateFlow<String?>(null)
    private val _attachedLabel = MutableStateFlow<String?>(null)
    private val _attachedContextText = MutableStateFlow<String?>(null)
    private val _attachments = MutableStateFlow<List<ChatAttachment>>(emptyList())
    private val _attachmentError = MutableStateFlow<String?>(null)
    private val _messageFeedback = MutableStateFlow<Map<Long, Boolean>>(emptyMap())
    private val _selectedMessageIds = MutableStateFlow<Set<Long>>(emptySet())
    private val _providerKeyPrompt = MutableStateFlow<ProviderKeyPromptRequest?>(null)
    private val _voiceCaptureMode = MutableStateFlow(VoiceCaptureMode.NONE)
    private val _voiceTranscriptDraft = MutableStateFlow("")
    private val _voiceConversationActive = MutableStateFlow(false)
    private val _isLiveDictating = MutableStateFlow(false)
    private val _liveDictationPrefix = MutableStateFlow("")
    private val _finalizedDictation = MutableStateFlow<Pair<Long, String?>>(0L to null)
    private val _statusBanner = MutableStateFlow<String?>(null)
    private val _discoveredModelsByProvider = MutableStateFlow<Map<Long, List<DiscoveredModelInfo>>>(emptyMap())
    private val _isDiscoveringModels = MutableStateFlow(false)
    private val _localSetupPromptDismissed = MutableStateFlow(false)

    private var activeGenerationJob: Job? = null
    private var pendingDirectSendJob: Job? = null
    private var pendingVoiceContinuationJob: Job? = null
    private val wakeDispatchLock = Any()
    private var lastWakeCommandText: String = ""
    private var lastWakeCommandAtMillis: Long = 0L

    private fun isEphemeralSession(prefs: UserPreferences, temporary: Boolean): Boolean =
        temporary || !prefs.saveConversationHistory

    private val saveHistoryEnabledFlow = preferencesRepo.preferencesFlow
        .map { it.saveConversationHistory }
        .distinctUntilChanged()

    private val activeMessagesFlow = combine(
        _isTemporaryMode,
        _activeConversationId,
        _ephemeralMessages,
        saveHistoryEnabledFlow
    ) { temp, id, ephem, saveHistory ->
        listOf(temp, id, ephem, saveHistory)
    }.flatMapLatest { arr ->
        val temp = arr[0] as Boolean
        val id = arr[1] as Long?
        @Suppress("UNCHECKED_CAST")
        val ephem = arr[2] as List<ChatMessageEntity>
        val saveHistory = arr[3] as Boolean
        when {
            temp -> flowOf(ephem)
            id == null -> if (saveHistory) flowOf(emptyList()) else flowOf(ephem)
            saveHistory -> aiMemoryRepo.observeMessages(id)
            else -> combine(aiMemoryRepo.observeMessages(id), _ephemeralMessages) { persisted, sessionEphem ->
                persisted + sessionEphem
            }
        }
    }

    private val voiceBundleFlow = combine(
        voiceController.voiceState,
        voiceController.partialTranscript,
        voiceController.voiceError,
        voiceController.rmsLevel,
        voiceController.lastSpokenText
    ) { state, partial, err, rms, lastSpoken ->
        VoiceBundle(state, partial, err, rms, lastSpoken)
    }

    private val voiceUiBundleFlow = combine(
        _voiceCaptureMode,
        _voiceTranscriptDraft,
        _voiceConversationActive,
        _isLiveDictating,
        _liveDictationPrefix,
        _finalizedDictation
    ) { arr ->
        @Suppress("UNCHECKED_CAST")
        val fin = arr[5] as Pair<Long, String?>
        VoiceUiStateBundle(
            mode = arr[0] as VoiceCaptureMode,
            draft = arr[1] as String,
            convActive = arr[2] as Boolean,
            isLiveDictating = arr[3] as Boolean,
            livePrefix = arr[4] as String,
            finalizedVersion = fin.first,
            finalizedText = fin.second
        )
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
        _contentMatchedConvIds,
        _pendingTools,
        _lastFailedPrompt,
        _pendingNewChatProviderId,
        _pendingNewChatModelName,
        _showArchivedHistory
    ) { arr ->
        @Suppress("UNCHECKED_CAST")
        ExtrasBundle(
            isTemp = arr[0] as Boolean,
            providers = arr[1] as List<AiProviderConfigEntity>,
            query = arr[2] as String,
            contentMatches = arr[3] as Set<Long>,
            pending = arr[4] as Map<Long, PendingToolAction>,
            failed = arr[5] as String?,
            pendingProviderId = arr[6] as Long?,
            pendingModelName = arr[7] as String,
            showArchived = arr[8] as Boolean
        )
    }

    private val composerExtrasFlow = combine(
        _attachedLabel,
        _attachedContextText,
        _attachments,
        _attachmentError,
        _messageFeedback,
        _providerKeyPrompt,
        _selectedMessageIds,
        _agentActivity,
        aiMemoryRepo.memories,
        _statusBanner
    ) { arr ->
        @Suppress("UNCHECKED_CAST")
        ComposerExtrasBundle(
            attachedLabel = arr[0] as String?,
            attachedContextText = arr[1] as String?,
            attachments = arr[2] as List<ChatAttachment>,
            attachmentError = arr[3] as String?,
            messageFeedback = arr[4] as Map<Long, Boolean>,
            providerKeyPrompt = arr[5] as ProviderKeyPromptRequest?,
            selectedMessageIds = arr[6] as Set<Long>,
            agentActivity = arr[7] as AgentActivityState,
            pendingMemories = (arr[8] as List<MemoryEntity>).filter { !it.userApproved }.take(3),
            statusBanner = arr[9] as String?
        )
    }

    private val discoveryBundleFlow = combine(
        _discoveredModelsByProvider,
        _isDiscoveringModels,
        aiMemoryRepo.localModels,
        _localSetupPromptDismissed
    ) { map, loading, localModels, setupDismissed ->
        DiscoveryAndLocalBundle(
            discoveredModels = map,
            isDiscovering = loading,
            localModels = localModels,
            localSetupDismissed = setupDismissed
        )
    }

    val uiState: StateFlow<AssistantUiState> = combine(
        baseFlow,
        voiceBundleFlow,
        voiceUiBundleFlow,
        extrasFlow,
        composerExtrasFlow,
        discoveryBundleFlow
    ) { arr ->
        @Suppress("UNCHECKED_CAST")
        val base = arr[0] as BaseBundle
        val voice = arr[1] as VoiceBundle
        val voiceUi = arr[2] as VoiceUiStateBundle
        val ext = arr[3] as ExtrasBundle
        val composer = arr[4] as ComposerExtrasBundle
        val discovery = arr[5] as DiscoveryAndLocalBundle
        val filteredConvs = if (ext.query.isBlank()) {
            base.conversations
        } else {
            base.conversations.filter {
                it.title.contains(ext.query, ignoreCase = true) || it.id in ext.contentMatches
            }
        }
        val filteredArchived = if (ext.query.isBlank()) {
            base.archived
        } else {
            base.archived.filter {
                it.title.contains(ext.query, ignoreCase = true) || it.id in ext.contentMatches
            }
        }
        val enabledProviders = ext.providers.filter { it.enabled }
        val activeConv = (base.conversations + base.archived).firstOrNull { it.id == base.activeId }
        val effectiveConvProviderId = activeConv?.providerId ?: ext.pendingProviderId
        val effectiveConvModelName = activeConv?.modelName?.takeIf { it.isNotBlank() }
            ?: ext.pendingModelName

        val convPreferred = effectiveConvProviderId?.let { pid ->
            enabledProviders.firstOrNull { it.id == pid }
        }
        val chatRoutedProvider = base.prefs.modelRouting.chatProviderId.takeIf { it > 0L }?.let { pid ->
            enabledProviders.firstOrNull { it.id == pid }
        }
        val selectedLocal = discovery.localModels.firstOrNull { it.isSelected }
        val selectedLocalFile = selectedLocal?.localFilePath?.takeIf { it.isNotBlank() }?.let { File(it) }
        val localTrusted = selectedLocal != null &&
            selectedLocalFile != null &&
            selectedLocalFile.exists() &&
            selectedLocalFile.length() > 0L &&
            selectedLocal.format.equals("LITERTLM", ignoreCase = true) &&
            selectedLocalFile.name.lowercase().endsWith(".litertlm") &&
            (selectedLocal.status == "VERIFIED" ||
                (selectedLocal.status == "LOCAL_HASH_ONLY" && base.prefs.allowUnverifiedLocalAi))
        val localReady = base.prefs.localAiEnabled && localTrusted
        val explicitConvCloud = convPreferred != null && convPreferred.providerType != AiProviderKind.LOCAL_LLM.name
        val explicitChatCloud = chatRoutedProvider != null && chatRoutedProvider.providerType != AiProviderKind.LOCAL_LLM.name
        val localAiPrimaryActive = localReady && !explicitConvCloud && !explicitChatCloud
        val hasAnyInstalledLitertModel = discovery.localModels.any { model ->
            val path = model.localFilePath.trim()
            path.isNotBlank() &&
                path.lowercase().endsWith(".litertlm") &&
                File(path).let { it.exists() && it.length() > 0L }
        }
        val localAiNeedsSetupPrompt = base.prefs.localAiEnabled &&
            !discovery.localSetupDismissed &&
            !hasAnyInstalledLitertModel

        val activeProviderLabel = when {
            localReady && (base.prefs.offlineModeEnabled || localAiPrimaryActive) ->
                "Local On-Device LLM (${selectedLocal.displayName})"
            base.prefs.offlineModeEnabled -> "Offline System (Local Engine)"
            !base.prefs.isExternalAiPermitted() -> "Local Private Mode (AI Off)"
            else -> {
                val selected = convPreferred
                    ?: chatRoutedProvider
                    ?: enabledProviders.firstOrNull { it.isDefault }
                    ?: enabledProviders.firstOrNull()
                val shownModel = effectiveConvModelName.ifBlank { selected?.modelName.orEmpty() }
                selected?.let {
                    if (shownModel.isNotBlank()) "${it.name} ($shownModel)" else it.name
                } ?: aiProvider.providerName
            }
        }

        AssistantUiState(
            preferences = base.prefs,
            conversations = filteredConvs,
            archivedConversations = filteredArchived,
            activeConversationId = base.activeId,
            activeConversationProviderId = effectiveConvProviderId,
            activeConversationModelName = effectiveConvModelName,
            messages = base.messages,
            isTemporaryMode = ext.isTemp,
            availableProviders = enabledProviders,
            discoveredModelsByProvider = discovery.discoveredModels,
            isDiscoveringModels = discovery.isDiscovering,
            activeProviderLabel = activeProviderLabel,
            localAiPrimaryActive = localAiPrimaryActive,
            localAiNeedsSetupPrompt = localAiNeedsSetupPrompt,
            generationState = base.genState,
            voiceState = voice.voiceState,
            partialVoiceText = voice.partialTranscript,
            voiceError = voice.voiceError,
            voiceCaptureMode = voiceUi.mode,
            voiceTranscriptDraft = voiceUi.draft,
            voiceRmsLevel = voice.rmsLevel,
            voiceConversationActive = voiceUi.convActive,
            lastSpokenText = voice.lastSpokenText,
            isLiveDictating = voiceUi.isLiveDictating,
            liveDictationPrefix = voiceUi.livePrefix,
            finalizedDictationText = voiceUi.finalizedText,
            finalizedDictationVersion = voiceUi.finalizedVersion,
            searchQuery = ext.query,
            contentMatchedConversationIds = ext.contentMatches,
            pendingToolActions = ext.pending,
            agentActivity = composer.agentActivity,
            lastFailedPrompt = ext.failed,
            attachedLabel = composer.attachedLabel,
            attachedContextText = composer.attachedContextText,
            attachments = composer.attachments,
            attachmentError = composer.attachmentError,
            messageFeedback = composer.messageFeedback,
            selectedMessageIds = composer.selectedMessageIds,
            pendingMemorySuggestions = composer.pendingMemories,
            providerKeyPrompt = composer.providerKeyPrompt,
            showArchivedHistory = ext.showArchived,
            statusBanner = composer.statusBanner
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
        val clean = com.example.core.voice.WakeCommandSanitizer.stripLeadingWakePhrase(command)
        if (clean.isEmpty()) {
            return
        }
        viewModelScope.launch {
            val prefs = runCatching { preferencesRepo.preferencesFlow.first() }
                .getOrDefault(uiState.value.preferences)
            if (!prefs.voiceCommandRoutingEnabled) {
                com.example.core.voice.VoiceDiagnostics.record(
                    com.example.core.voice.VoiceComponent.ASSISTANT_VM,
                    com.example.core.voice.VoiceDiagnosticEvent.WAKE_ROUTING_DISABLED,
                    state = "IGNORED",
                    detailCode = "routing_off"
                )
                return@launch
            }
            val shouldDispatch = synchronized(wakeDispatchLock) {
                val now = System.currentTimeMillis()
                if (clean == lastWakeCommandText && (now - lastWakeCommandAtMillis) < 2500L) {
                    false
                } else {
                    lastWakeCommandText = clean
                    lastWakeCommandAtMillis = now
                    true
                }
            }
            if (!shouldDispatch) {
                com.example.core.voice.VoiceDiagnostics.record(
                    com.example.core.voice.VoiceComponent.ASSISTANT_VM,
                    com.example.core.voice.VoiceDiagnosticEvent.WAKE_DEDUP_DROPPED,
                    state = "IGNORED",
                    detailCode = "vm_dedup"
                )
                return@launch
            }
            sendMessage(clean, speakResponse = true)
        }
    }

    fun selectConversation(id: Long) {
        activeGenerationJob?.cancel()
        activeGenerationJob = null
        _isTemporaryMode.value = false
        _activeConversationId.value = id
        _pendingNewChatProviderId.value = null
        _pendingNewChatModelName.value = ""
        _generationState.value = GenerationUiState.Idle
        _selectedMessageIds.value = emptySet()
        _agentActivity.value = AgentActivityState()
    }

    fun startNewConversation() {
        activeGenerationJob?.cancel()
        activeGenerationJob = null
        _ephemeralMessages.value = emptyList()
        _activeConversationId.value = null
        _pendingNewChatProviderId.value = null
        _pendingNewChatModelName.value = ""
        _generationState.value = GenerationUiState.Idle
        _lastFailedPrompt.value = null
        _selectedMessageIds.value = emptySet()
        _agentActivity.value = AgentActivityState()
    }

    fun toggleTemporaryMode() {
        activeGenerationJob?.cancel()
        activeGenerationJob = null
        val next = !_isTemporaryMode.value
        _isTemporaryMode.value = next
        _ephemeralMessages.value = emptyList()
        _generationState.value = GenerationUiState.Idle
        _lastFailedPrompt.value = null
        _selectedMessageIds.value = emptySet()
        _agentActivity.value = AgentActivityState()
    }

    fun selectChatProvider(providerId: Long) {
        viewModelScope.launch {
            val provider = aiMemoryRepo.getAiProviderById(providerId) ?: return@launch
            selectConversationModel(providerId, provider.modelName)
        }
    }

    fun selectConversationModel(providerId: Long, modelName: String) {
        viewModelScope.launch {
            val provider = aiMemoryRepo.getAiProviderById(providerId) ?: return@launch
            val cleanModel = modelName.trim().ifBlank { provider.modelName }
            val activeId = _activeConversationId.value
            if (activeId == null) {
                _pendingNewChatProviderId.value = providerId
                _pendingNewChatModelName.value = cleanModel
            } else {
                aiMemoryRepo.updateConversationProvider(activeId, providerId, cleanModel)
            }
        }
    }

    fun discoverModelsForProvider(provider: AiProviderConfigEntity) {
        val router = aiProvider as? AiRouter ?: return
        if (_isDiscoveringModels.value) return
        viewModelScope.launch {
            _isDiscoveringModels.value = true
            router.fetchAvailableModelDetails(provider)
                .onSuccess { list ->
                    _discoveredModelsByProvider.value = _discoveredModelsByProvider.value + (provider.id to list)
                    if (list.isEmpty()) {
                        _statusBanner.value = "No models returned for ${provider.name}. Check your API key or base URL."
                    }
                }
                .onFailure { err ->
                    _statusBanner.value = err.localizedMessage ?: "Model discovery failed for ${provider.name}."
                }
            _isDiscoveringModels.value = false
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

    fun pinConversation(id: Long, pinned: Boolean) {
        viewModelScope.launch {
            aiMemoryRepo.setConversationPinned(id, pinned)
        }
    }

    fun clearActiveConversation() {
        viewModelScope.launch {
            if (_isTemporaryMode.value) {
                _ephemeralMessages.value = emptyList()
            } else {
                val activeId = _activeConversationId.value ?: return@launch
                aiMemoryRepo.clearConversationMessages(activeId)
            }
            _pendingTools.value = emptyMap()
            _selectedMessageIds.value = emptySet()
            _agentActivity.value = AgentActivityState()
        }
    }

    fun toggleShowArchivedHistory(show: Boolean) {
        _showArchivedHistory.value = show
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
        val clean = query.trim()
        if (clean.isBlank()) {
            _contentMatchedConvIds.value = emptySet()
            return
        }
        viewModelScope.launch {
            val matched = aiMemoryRepo.searchMessagesByContentSync(clean)
            _contentMatchedConvIds.value = matched.map { it.conversationId }.toSet()
        }
    }

    suspend fun searchMessageMatches(query: String): List<ChatMessageEntity> =
        aiMemoryRepo.searchMessagesByContentSync(query)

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
        val scm = securityCenterManager
        if (scm == null || !scm.isScopeUnlockedInSession(SecurityScope.CODE_B)) {
            _statusBanner.value = "Locked: Unlock Owner Code B in Security Center before changing Offline Mode."
            return
        }
        scm.touchActiveSessions()
        viewModelScope.launch { preferencesRepo.updateOfflineModeEnabled(enabled) }
    }

    fun dismissProviderKeyPrompt() {
        _providerKeyPrompt.value = null
    }

    fun dismissStatusBanner() {
        _statusBanner.value = null
    }

    fun toggleAgentActivityExpanded() {
        _agentActivity.value = _agentActivity.value.copy(isExpanded = !_agentActivity.value.isExpanded)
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
        val scm = securityCenterManager
        if (scm == null || !scm.isScopeUnlockedInSession(SecurityScope.CODE_B)) {
            _providerKeyPrompt.value = null
            _statusBanner.value = "Protected by Code B: unlock API Management in Security Center before saving API credentials."
            return
        }
        viewModelScope.launch {
            val trimmedKey = apiKey.trim()
            val slot = if (trimmedKey.isNotEmpty()) {
                val targetSlot = KeystoreCryptoManager.providerSlot(System.currentTimeMillis())
                val stored = crypto.saveSecret(targetSlot, trimmedKey)
                val verified = stored && crypto.readSecret(targetSlot) == trimmedKey
                if (!verified) {
                    _statusBanner.value = "Keystore write/readback verification failed. API key was not saved."
                    return@launch
                }
                targetSlot
            } else ""
            val savedId = aiMemoryRepo.saveAiProvider(
                AiProviderConfigEntity(
                    name = name.trim(),
                    providerType = kind.name,
                    baseUrl = baseUrl.trim().trimEnd('/'),
                    endpointPath = when (kind) {
                        AiProviderKind.OPENAI_COMPATIBLE, AiProviderKind.DEEPSEEK -> "/chat/completions"
                        AiProviderKind.ANTHROPIC_CLAUDE -> "/v1/messages"
                        else -> ""
                    },
                    authMethod = when (kind) {
                        AiProviderKind.GEMINI_REST, AiProviderKind.ANTHROPIC_CLAUDE -> AiAuthMethod.API_KEY_HEADER.name
                        AiProviderKind.FIREBASE_GEMINI -> AiAuthMethod.FIREBASE_APP_CHECK.name
                        AiProviderKind.LOCAL_LLM -> AiAuthMethod.NONE.name
                        else -> AiAuthMethod.BEARER_TOKEN.name
                    },
                    authHeaderName = when (kind) {
                        AiProviderKind.GEMINI_REST -> "x-goog-api-key"
                        AiProviderKind.ANTHROPIC_CLAUDE -> "x-api-key"
                        else -> "Authorization"
                    },
                    modelName = modelName.trim(),
                    requestFormat = when (kind) {
                        AiProviderKind.GEMINI_REST -> AiRequestFormat.GEMINI_GENERATE_CONTENT.name
                        AiProviderKind.ANTHROPIC_CLAUDE -> AiRequestFormat.ANTHROPIC_MESSAGES.name
                        AiProviderKind.FIREBASE_GEMINI -> AiRequestFormat.FIREBASE_AI_LOGIC.name
                        AiProviderKind.LOCAL_LLM -> AiRequestFormat.LOCAL_LITERT_LM.name
                        else -> AiRequestFormat.OPENAI_CHAT.name
                    },
                    apiKeySlot = slot,
                    enabled = true,
                    isDefault = false
                )
            )
            selectChatProvider(savedId)
            _providerKeyPrompt.value = null
            val convId = _activeConversationId.value
            val prefs = preferencesRepo.preferencesFlow.first()
            if (convId != null && !isEphemeralSession(prefs, _isTemporaryMode.value)) {
                aiMemoryRepo.addMessage(
                    ChatMessageEntity(
                        conversationId = convId,
                        role = "SYSTEM_TOOL",
                        content = "✓ Securely stored API credentials for \"$name\" in Android Keystore and switched this chat to it."
                    )
                )
            } else {
                appendEphemeralMessage(
                    role = "SYSTEM_TOOL",
                    content = "✓ Securely stored API credentials for \"$name\" in Android Keystore and switched this chat to it."
                )
            }
        }
    }

    fun stopGeneration() {
        activeGenerationJob?.cancel()
        activeGenerationJob = null
        val streamingText = (_generationState.value as? GenerationUiState.Streaming)?.text
        if (!streamingText.isNullOrBlank()) {
            val prefs = uiState.value.preferences
            if (isEphemeralSession(prefs, _isTemporaryMode.value) || _activeConversationId.value == null) {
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
        _agentActivity.value = _agentActivity.value.copy(isRunning = false, currentOperation = "Stopped by user")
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

    // --- Multimodal Attachments ---

    fun attachDocument(context: Context, uri: Uri) {
        viewModelScope.launch {
            _attachmentError.value = null
            KnowledgeDocumentExtractor.extractAttachmentFromUri(context, uri, forceImage = false)
                .onSuccess { attachment -> addAttachment(attachment) }
                .onFailure { e ->
                    _attachmentError.value = e.localizedMessage ?: "Unable to read attachment."
                }
        }
    }

    fun attachImage(context: Context, uri: Uri) {
        viewModelScope.launch {
            _attachmentError.value = null
            KnowledgeDocumentExtractor.extractAttachmentFromUri(context, uri, forceImage = true)
                .onSuccess { attachment -> addAttachment(attachment) }
                .onFailure { e ->
                    _attachmentError.value = e.localizedMessage ?: "Unable to load selected photo."
                }
        }
    }

    fun attachImageLabel(uri: Uri) {
        val ctx = appContext
        if (ctx != null) {
            attachImage(ctx, uri)
            return
        }
        val name = uri.lastPathSegment?.substringAfterLast('/') ?: "Selected Image"
        _attachmentError.value = null
        _attachedLabel.value = "Image: $name"
        _attachedContextText.value = "User selected an image ($name) from Android Photo Picker."
    }

    private fun addAttachment(attachment: ChatAttachment) {
        val current = _attachments.value
        val updated = (current + attachment).takeLast(MAX_ATTACHMENTS)
        _attachments.value = updated
        syncLegacyAttachmentFields(updated)
    }

    fun removeAttachment(attachmentId: String) {
        val updated = _attachments.value.filterNot { it.id == attachmentId }
        _attachments.value = updated
        syncLegacyAttachmentFields(updated)
    }

    fun clearAttachment() {
        _attachments.value = emptyList()
        _attachedLabel.value = null
        _attachedContextText.value = null
        _attachmentError.value = null
    }

    private fun syncLegacyAttachmentFields(list: List<ChatAttachment>) {
        if (list.isEmpty()) {
            _attachedLabel.value = null
            _attachedContextText.value = null
        } else {
            _attachedLabel.value = list.joinToString(", ") { it.title }
            _attachedContextText.value = list.mapNotNull {
                it.extractedText.takeIf { txt -> txt.isNotBlank() }?.let { txt -> "[${it.title}]\n$txt" }
            }.joinToString("\n\n").take(12_000).ifBlank { null }
        }
    }

    fun saveAttachmentToKnowledgeLibrary(attachment: ChatAttachment) {
        if (attachment.extractedText.isBlank()) {
            _statusBanner.value = "No extractable text in '${attachment.title}' to save to Library."
            return
        }
        viewModelScope.launch {
            aiMemoryRepo.saveKnowledgeDocument(
                KnowledgeDocumentEntity(
                    title = attachment.title,
                    mimeType = attachment.mimeType,
                    pageCount = attachment.pageCount,
                    extractedText = attachment.extractedText
                )
            )
            _statusBanner.value = "Saved \"${attachment.title}\" to Knowledge Library."
        }
    }

    // --- Memory Suggestions ---

    fun approveSuggestedMemory(memory: MemoryEntity) {
        val scm = securityCenterManager
        if (scm == null || !scm.isScopeUnlockedInSession(SecurityScope.CODE_A)) {
            _statusBanner.value = "Locked: Unlock Owner Code A in Security Center before saving personal memories."
            return
        }
        scm.touchActiveSessions()
        viewModelScope.launch {
            aiMemoryRepo.saveMemory(memory.copy(userApproved = true))
            _statusBanner.value = "Saved to Personal Memory."
        }
    }

    fun dismissSuggestedMemory(memoryId: Long) {
        val scm = securityCenterManager
        if (scm == null || !scm.isScopeUnlockedInSession(SecurityScope.CODE_A)) {
            _statusBanner.value = "Locked: Unlock Owner Code A in Security Center before modifying personal memories."
            return
        }
        scm.touchActiveSessions()
        viewModelScope.launch {
            aiMemoryRepo.deleteMemory(memoryId)
        }
    }

    // --- Sharing & Exporting ---

    fun toggleMessageSelection(messageId: Long) {
        val cur = _selectedMessageIds.value
        _selectedMessageIds.value = if (messageId in cur) cur - messageId else cur + messageId
    }

    fun clearMessageSelection() {
        _selectedMessageIds.value = emptySet()
    }

    fun shareMessageText(message: ChatMessageEntity) {
        val mgr = deviceManager ?: return
        mgr.shareText("PDA Response", message.content)
    }

    fun exportAndShareConversation(format: ExportFormat, onlySelected: Boolean = false) {
        val ctx = appContext ?: return
        val mgr = deviceManager ?: return
        val state = uiState.value
        val targetMessages = if (onlySelected && state.selectedMessageIds.isNotEmpty()) {
            state.messages.filter { it.id in state.selectedMessageIds }
        } else {
            state.messages
        }
        if (targetMessages.isEmpty()) {
            _statusBanner.value = "No messages available to export."
            return
        }
        val activeConv = (state.conversations + state.archivedConversations)
            .firstOrNull { it.id == state.activeConversationId }
        val title = activeConv?.title ?: if (state.isTemporaryMode) "Incognito Chat" else "PDA Conversation"

        viewModelScope.launch {
            ConversationExporter.exportToCacheFile(ctx, title, targetMessages, format)
                .onSuccess { (_, uri) ->
                    mgr.shareFileUri(
                        uri = uri,
                        mimeType = format.mimeType,
                        title = "$title (${format.extension.uppercase()})"
                    ).onFailure { err ->
                        _statusBanner.value = err.localizedMessage ?: "Failed to open share sheet."
                    }
                    if (onlySelected) _selectedMessageIds.value = emptySet()
                }
                .onFailure { err ->
                    _statusBanner.value = err.localizedMessage ?: "Export failed."
                }
        }
    }

    // --- Regenerate & Edit User Message ---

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
                val ephemeralTurn = isEphemeralSession(prefs, _isTemporaryMode.value)
                val activeConv = if (!_isTemporaryMode.value) _activeConversationId.value?.let { aiMemoryRepo.getConversationById(it) } else null
                val convProviderId = activeConv?.providerId ?: _pendingNewChatProviderId.value
                val convModelName = activeConv?.modelName?.takeIf { it.isNotBlank() }
                    ?: _pendingNewChatModelName.value.takeIf { it.isNotBlank() }
                val historyBefore = if (prefs.privacyCategories.shareConversationsWithAi) {
                    currentMessages.take(lastUserIdx)
                } else emptyList()

                val internetConnected = appContext?.let { OfflineCapabilityInspector.isInternetAvailable(it) } ?: true
                val canUseExternal = prefs.isExternalAiPermitted() && internetConnected
                if (!canUseExternal) {
                    val offlineResult = offlineCommandProcessor?.process(lastUserMsg.content)
                    if (offlineResult?.handled == true) {
                        val offlineText = "**[${offlineResult.title}]**\n${offlineResult.reply}"
                        replaceOrAppendRegeneratedAssistant(ephemeralTurn, existingAssistant, offlineText, null, "", "Offline Engine")
                        _generationState.value = GenerationUiState.Idle
                        return@launch
                    }
                    val localReady = (aiProvider as? AiRouter)?.hasLocalFallbackReady() == true
                    if (!localReady && offlineResult != null) {
                        val offlineText = "**[${offlineResult.title}]**\n${offlineResult.reply}"
                        replaceOrAppendRegeneratedAssistant(ephemeralTurn, existingAssistant, offlineText, null, "", "Offline Engine")
                        _generationState.value = GenerationUiState.Idle
                        return@launch
                    }
                }

                val decodedAttachments = ChatAttachmentCodec.decode(lastUserMsg.attachmentsJson)
                val (parsed, traceJson, providerMeta) = executeAgentLoop(
                    prompt = lastUserMsg.content,
                    aiUserMessage = lastUserMsg.content,
                    historyBefore = historyBefore,
                    prefs = prefs,
                    temporary = ephemeralTurn,
                    preferredProviderId = convProviderId,
                    preferredModelName = convModelName,
                    attachments = decodedAttachments
                ) ?: run {
                    _generationState.value = GenerationUiState.Error("Empty response during regeneration.")
                    return@launch
                }

                val proposalJson = parsed.toolProposals.firstOrNull()?.let { json.encodeToString(it) }
                val assistantMsgId = replaceOrAppendRegeneratedAssistant(
                    temporary = ephemeralTurn,
                    existingAssistant = existingAssistant,
                    content = parsed.visibleText,
                    proposalJson = proposalJson,
                    agentTraceJson = traceJson,
                    providerMeta = providerMeta
                )
                handlePostReplyProposals(assistantMsgId, parsed.toolProposals, prefs)
                _generationState.value = GenerationUiState.Idle
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Regenerate failed", e)
                if (offlineCommandProcessor != null) {
                    val fallbackRes = offlineCommandProcessor.process(lastUserMsg.content)
                    if (fallbackRes.handled) {
                        val prefs = preferencesRepo.preferencesFlow.first()
                        val msg = "**[Local Fallback: ${fallbackRes.title}]**\n${fallbackRes.reply}"
                        replaceOrAppendRegeneratedAssistant(
                            isEphemeralSession(prefs, _isTemporaryMode.value),
                            existingAssistant,
                            msg,
                            null,
                            "",
                            "Offline Fallback"
                        )
                        _generationState.value = GenerationUiState.Idle
                        return@launch
                    }
                }
                _agentActivity.value = _agentActivity.value.copy(isRunning = false, currentOperation = "Error")
                _generationState.value = GenerationUiState.Error(
                    e.localizedMessage ?: "Failed to regenerate response."
                )
            }
        }
    }

    fun editUserMessageAndRegenerate(messageId: Long, newContent: String) {
        val clean = newContent.trim()
        if (clean.isEmpty()) return
        if (_generationState.value is GenerationUiState.Loading ||
            _generationState.value is GenerationUiState.Streaming
        ) return

        activeGenerationJob = viewModelScope.launch {
            val prefs = preferencesRepo.preferencesFlow.first()
            val ephemeralTurn = isEphemeralSession(prefs, _isTemporaryMode.value)
            val convId = _activeConversationId.value
            val updatedMsg: ChatMessageEntity?
            val historyBefore: List<ChatMessageEntity>

            if (_isTemporaryMode.value || (convId == null && !prefs.saveConversationHistory) || existingMessageInEphemeral(messageId)) {
                val list = _ephemeralMessages.value
                val idx = list.indexOfFirst { it.id == messageId && it.role == "USER" }
                if (idx < 0) return@launch
                updatedMsg = list[idx].copy(content = clean)
                _ephemeralMessages.value = list.take(idx) + updatedMsg
                historyBefore = list.take(idx)
            } else {
                if (convId == null) return@launch
                updatedMsg = if (prefs.saveConversationHistory) {
                    aiMemoryRepo.editUserMessageAndTrimFollowing(convId, messageId, clean)
                } else {
                    val persisted = aiMemoryRepo.getMessages(convId)
                    val idx = persisted.indexOfFirst { it.id == messageId && it.role == "USER" }
                    if (idx < 0) null else persisted[idx].copy(content = clean)
                } ?: return@launch
                historyBefore = if (prefs.saveConversationHistory) {
                    aiMemoryRepo.getMessages(convId).dropLast(1)
                } else {
                    val persisted = aiMemoryRepo.getMessages(convId)
                    val idx = persisted.indexOfFirst { it.id == messageId }
                    if (idx >= 0) persisted.take(idx) else emptyList()
                }
            }

            _pendingTools.value = emptyMap()
            _lastFailedPrompt.value = null
            _generationState.value = GenerationUiState.Loading

            try {
                val activeConv = if (!_isTemporaryMode.value && convId != null) aiMemoryRepo.getConversationById(convId) else null
                val convProviderId = activeConv?.providerId ?: _pendingNewChatProviderId.value
                val convModelName = activeConv?.modelName?.takeIf { it.isNotBlank() }
                    ?: _pendingNewChatModelName.value.takeIf { it.isNotBlank() }

                val internetConnected = appContext?.let { OfflineCapabilityInspector.isInternetAvailable(it) } ?: true
                val canUseExternal = prefs.isExternalAiPermitted() && internetConnected
                if (!canUseExternal) {
                    val offlineResult = offlineCommandProcessor?.process(clean)
                    if (offlineResult?.handled == true) {
                        val offlineText = "**[${offlineResult.title}]**\n${offlineResult.reply}"
                        appendAssistantMessage(ephemeralTurn, convId ?: -1L, offlineText, null, "", "Offline Engine")
                        _generationState.value = GenerationUiState.Idle
                        return@launch
                    }
                    val localReady = (aiProvider as? AiRouter)?.hasLocalFallbackReady() == true
                    if (!localReady && offlineResult != null) {
                        val offlineText = "**[${offlineResult.title}]**\n${offlineResult.reply}"
                        appendAssistantMessage(ephemeralTurn, convId ?: -1L, offlineText, null, "", "Offline Engine")
                        _generationState.value = GenerationUiState.Idle
                        return@launch
                    }
                }

                val trimmedHistory = if (prefs.privacyCategories.shareConversationsWithAi) historyBefore else emptyList()
                val (parsed, traceJson, providerMeta) = executeAgentLoop(
                    prompt = clean,
                    aiUserMessage = clean,
                    historyBefore = trimmedHistory,
                    prefs = prefs,
                    temporary = ephemeralTurn,
                    preferredProviderId = convProviderId,
                    preferredModelName = convModelName,
                    attachments = ChatAttachmentCodec.decode(updatedMsg.attachmentsJson)
                ) ?: run {
                    _lastFailedPrompt.value = clean
                    _generationState.value = GenerationUiState.Error("Empty response after editing.")
                    return@launch
                }

                val proposalJson = parsed.toolProposals.firstOrNull()?.let { json.encodeToString(it) }
                val assistantMsgId = appendAssistantMessage(
                    temporary = ephemeralTurn,
                    convId = convId ?: -1L,
                    content = parsed.visibleText,
                    proposalJson = proposalJson,
                    agentTraceJson = traceJson,
                    providerMeta = providerMeta
                )
                handlePostReplyProposals(assistantMsgId, parsed.toolProposals, prefs)
                _generationState.value = GenerationUiState.Idle
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Edit & regenerate failed", e)
                _agentActivity.value = _agentActivity.value.copy(isRunning = false, currentOperation = "Error")
                _lastFailedPrompt.value = clean
                _generationState.value = GenerationUiState.Error(
                    e.localizedMessage ?: "Failed to generate response for edited prompt."
                )
            }
        }
    }

    private fun existingMessageInEphemeral(messageId: Long): Boolean =
        _ephemeralMessages.value.any { it.id == messageId }

    private suspend fun replaceOrAppendRegeneratedAssistant(
        temporary: Boolean,
        existingAssistant: ChatMessageEntity?,
        content: String,
        proposalJson: String?,
        agentTraceJson: String = "",
        providerMeta: String = ""
    ): Long {
        if (temporary) {
            if (existingAssistant != null) {
                _ephemeralMessages.value = _ephemeralMessages.value.map {
                    if (it.id == existingAssistant.id) {
                        it.copy(
                            content = content,
                            toolProposalJson = proposalJson,
                            agentTraceJson = agentTraceJson,
                            providerMeta = providerMeta
                        )
                    } else it
                }
                return existingAssistant.id
            }
            return appendEphemeralMessage("ASSISTANT", content, proposalJson, agentTraceJson = agentTraceJson, providerMeta = providerMeta)
        } else {
            if (existingAssistant != null) {
                aiMemoryRepo.updateMessage(
                    existingAssistant.copy(
                        content = content,
                        toolProposalJson = proposalJson,
                        agentTraceJson = agentTraceJson,
                        providerMeta = providerMeta,
                        timestampMillis = System.currentTimeMillis()
                    )
                )
                return existingAssistant.id
            }
            val convId = _activeConversationId.value ?: return -1L
            return aiMemoryRepo.addMessage(
                ChatMessageEntity(
                    conversationId = convId,
                    role = "ASSISTANT",
                    content = content,
                    toolProposalJson = proposalJson,
                    agentTraceJson = agentTraceJson,
                    providerMeta = providerMeta
                )
            )
        }
    }

    private suspend fun appendAssistantMessage(
        temporary: Boolean,
        convId: Long,
        content: String,
        proposalJson: String?,
        agentTraceJson: String,
        providerMeta: String
    ): Long {
        return if (temporary) {
            appendEphemeralMessage(
                role = "ASSISTANT",
                content = content,
                toolJson = proposalJson,
                agentTraceJson = agentTraceJson,
                providerMeta = providerMeta
            )
        } else {
            aiMemoryRepo.addMessage(
                ChatMessageEntity(
                    conversationId = convId,
                    role = "ASSISTANT",
                    content = content,
                    toolProposalJson = proposalJson,
                    agentTraceJson = agentTraceJson,
                    providerMeta = providerMeta
                )
            )
        }
    }

    private fun appendEphemeralMessage(
        role: String,
        content: String,
        toolJson: String? = null,
        attachmentsJson: String = "[]",
        agentTraceJson: String = "",
        providerMeta: String = ""
    ): Long {
        val id = ephemeralIdGen.decrementAndGet()
        _ephemeralMessages.value = _ephemeralMessages.value + ChatMessageEntity(
            id = id,
            conversationId = -1L,
            role = role,
            content = content,
            toolProposalJson = toolJson,
            attachmentsJson = attachmentsJson,
            agentTraceJson = agentTraceJson,
            providerMeta = providerMeta
        )
        return id
    }

    // --- Core Send Message + Multi-Step ReAct Agent Loop ---

    fun sendMessage(rawPrompt: String, speakResponse: Boolean = false) {
        val prompt = rawPrompt.trim()
        val pendingAttachments = _attachments.value
        val attachedTitle = _attachedLabel.value
        val attachedBody = _attachedContextText.value
        val effectivePrompt = if (prompt.isEmpty() && pendingAttachments.isNotEmpty()) {
            "Analyze the attached ${pendingAttachments.joinToString { it.title }}."
        } else {
            prompt
        }
        if (effectivePrompt.isEmpty()) return
        if (activeGenerationJob?.isActive == true ||
            _generationState.value is GenerationUiState.Loading ||
            _generationState.value is GenerationUiState.Streaming
        ) return

        securityCenterManager?.touchActiveSessions()
        _lastFailedPrompt.value = null
        _generationState.value = GenerationUiState.Loading
        activeGenerationJob = viewModelScope.launch {
            try {
                val prefs = preferencesRepo.preferencesFlow.first()
                val temporary = _isTemporaryMode.value
                val ephemeralTurn = isEphemeralSession(prefs, temporary)
                val pendingProviderId = _pendingNewChatProviderId.value
                val pendingModel = _pendingNewChatModelName.value
                val convId = if (ephemeralTurn) {
                    _activeConversationId.value ?: -1L
                } else {
                    _activeConversationId.value ?: run {
                        val prov = pendingProviderId?.let { aiMemoryRepo.getAiProviderById(it) }
                        aiMemoryRepo.createConversation(
                            title = effectivePrompt.take(38),
                            languageCode = prefs.language.name,
                            providerId = pendingProviderId,
                            modelName = pendingModel.ifBlank { prov?.modelName.orEmpty() }
                        ).also {
                            _activeConversationId.value = it
                            _pendingNewChatProviderId.value = null
                            _pendingNewChatModelName.value = ""
                        }
                    }
                }

                val activeConv = if (!temporary && convId > 0L) aiMemoryRepo.getConversationById(convId) else null
                val preferredProviderId = activeConv?.providerId ?: pendingProviderId
                val preferredModelName = activeConv?.modelName?.takeIf { it.isNotBlank() }
                    ?: pendingModel.takeIf { it.isNotBlank() }

                val historyBefore = when {
                    !prefs.privacyCategories.shareConversationsWithAi -> emptyList()
                    temporary -> _ephemeralMessages.value
                    !prefs.saveConversationHistory -> (if (convId > 0L) aiMemoryRepo.getMessages(convId) else emptyList()) + _ephemeralMessages.value
                    else -> aiMemoryRepo.getMessages(convId)
                }

                val attachmentsJson = ChatAttachmentCodec.encode(pendingAttachments)
                val displayPrompt = if (!attachedTitle.isNullOrBlank()) {
                    "[Attachment: $attachedTitle]\n$effectivePrompt"
                } else {
                    effectivePrompt
                }
                val aiUserMessage = if (!attachedTitle.isNullOrBlank() && !attachedBody.isNullOrBlank()) {
                    KnowledgeDocumentExtractor.wrapUntrustedDocumentForAi(
                        title = attachedTitle,
                        body = attachedBody,
                        userQuestion = effectivePrompt
                    )
                } else {
                    effectivePrompt
                }
                clearAttachment()

                if (ephemeralTurn) {
                    appendEphemeralMessage("USER", displayPrompt, attachmentsJson = attachmentsJson)
                } else {
                    aiMemoryRepo.addMessage(
                        ChatMessageEntity(
                            conversationId = convId,
                            role = "USER",
                            content = displayPrompt,
                            attachmentsJson = attachmentsJson
                        )
                    )
                }

                val handledBySettingPreview = tryHandleConversationalSettingOrSecurityBoundary(
                    prompt = effectivePrompt,
                    temporary = ephemeralTurn,
                    convId = convId,
                    prefs = prefs
                )
                if (handledBySettingPreview) {
                    _generationState.value = GenerationUiState.Idle
                    if (speakResponse || prefs.ttsEnabled || _voiceConversationActive.value) {
                        val lastMsg = uiState.value.messages.lastOrNull()?.content.orEmpty()
                        if (lastMsg.isNotBlank()) speakWithVoiceConversationContinuation(lastMsg, prefs)
                    }
                    return@launch
                }

                val internetConnected = appContext?.let { OfflineCapabilityInspector.isInternetAvailable(it) } ?: true
                val canUseExternal = prefs.isExternalAiPermitted() && internetConnected

                if (!canUseExternal) {
                    val offlineResult = offlineCommandProcessor?.process(effectivePrompt)
                    if (offlineResult?.handled == true) {
                        val offlineText = "**[${offlineResult.title}]**\n${offlineResult.reply}"
                        appendAssistantMessage(ephemeralTurn, convId, offlineText, null, "", "Offline System")
                        _generationState.value = GenerationUiState.Idle
                        if (speakResponse || prefs.ttsEnabled || _voiceConversationActive.value) {
                            speakWithVoiceConversationContinuation(offlineResult.reply, prefs)
                        }
                        return@launch
                    }
                    val localStatus = (aiProvider as? AiRouter)?.localAvailabilityStatus()
                    val localReady = localStatus?.ready == true || (aiProvider as? AiRouter)?.hasLocalFallbackReady() == true
                    if (!localReady && offlineResult != null) {
                        val diagnosticPrefix = if (prefs.localAiEnabled && localStatus != null) {
                            "Local LLM unavailable (${localStatus.reasonLabel}): ${localStatus.detail}\n\n"
                        } else {
                            ""
                        }
                        val offlineText = "$diagnosticPrefix**[${offlineResult.title}]**\n${offlineResult.reply}"
                        appendAssistantMessage(ephemeralTurn, convId, offlineText, null, "", "Offline System")
                        _generationState.value = GenerationUiState.Idle
                        if (speakResponse || prefs.ttsEnabled || _voiceConversationActive.value) {
                            speakWithVoiceConversationContinuation(offlineResult.reply, prefs)
                        }
                        return@launch
                    }
                }

                maybeSuggestPendingMemory(effectivePrompt, prefs, ephemeralTurn)

                val loopOutcome = executeAgentLoop(
                    prompt = effectivePrompt,
                    aiUserMessage = aiUserMessage,
                    historyBefore = historyBefore,
                    prefs = prefs,
                    temporary = ephemeralTurn,
                    preferredProviderId = preferredProviderId,
                    preferredModelName = preferredModelName,
                    attachments = pendingAttachments
                )

                if (loopOutcome == null) {
                    _lastFailedPrompt.value = effectivePrompt
                    _generationState.value = GenerationUiState.Error("PDA received an empty response. Please retry.")
                    return@launch
                }

                val (parsed, traceJson, providerMeta) = loopOutcome
                val proposalJson = parsed.toolProposals.firstOrNull()?.let { json.encodeToString(it) }
                val assistantMsgId = appendAssistantMessage(
                    temporary = ephemeralTurn,
                    convId = convId,
                    content = parsed.visibleText,
                    proposalJson = proposalJson,
                    agentTraceJson = traceJson,
                    providerMeta = providerMeta
                )

                handlePostReplyProposals(assistantMsgId, parsed.toolProposals, prefs)

                _generationState.value = GenerationUiState.Idle
                if (speakResponse || prefs.voiceAutoSpeakReplies && _voiceConversationActive.value ||
                    (prefs.ttsEnabled && voiceController.voiceState.value == VoiceState.PROCESSING)
                ) {
                    speakWithVoiceConversationContinuation(parsed.visibleText, prefs)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Assistant chat failed", e)
                if (offlineCommandProcessor != null) {
                    val fallbackRes = offlineCommandProcessor.process(effectivePrompt)
                    if (fallbackRes.handled) {
                        val msg = "**[Local Fallback: ${fallbackRes.title}]**\n${fallbackRes.reply}"
                        val convId = _activeConversationId.value
                        val prefs = preferencesRepo.preferencesFlow.first()
                        if (isEphemeralSession(prefs, _isTemporaryMode.value) || convId == null || convId <= 0L) {
                            appendEphemeralMessage("ASSISTANT", msg, providerMeta = "Offline Fallback")
                        } else {
                            aiMemoryRepo.addMessage(
                                ChatMessageEntity(
                                    conversationId = convId,
                                    role = "ASSISTANT",
                                    content = msg,
                                    providerMeta = "Offline Fallback"
                                )
                            )
                        }
                        _agentActivity.value = _agentActivity.value.copy(isRunning = false, currentOperation = "Used local fallback")
                        _generationState.value = GenerationUiState.Idle
                        return@launch
                    }
                }
                _agentActivity.value = _agentActivity.value.copy(isRunning = false, currentOperation = "Failed")
                _lastFailedPrompt.value = effectivePrompt
                val safeError = com.example.core.ai.sanitizeDiagnosticMessage(
                    e.localizedMessage ?: "Failed to connect to AI provider. Check Privacy Center or network.",
                    null
                )
                _generationState.value = GenerationUiState.Error(safeError)
            }
        }
    }

    private data class AgentLoopOutcome(
        val parsed: com.example.core.ai.ParsedAssistantReply,
        val traceJson: String,
        val providerMeta: String
    )

    private suspend fun executeAgentLoop(
        prompt: String,
        aiUserMessage: String,
        historyBefore: List<ChatMessageEntity>,
        prefs: UserPreferences,
        temporary: Boolean,
        preferredProviderId: Long?,
        preferredModelName: String?,
        attachments: List<ChatAttachment>
    ): AgentLoopOutcome? {
        val taskKind = resolveTaskKind(prompt, prefs, preferredProviderId, attachments)
        val systemContext = buildSystemPrompt(prefs, temporary, prompt)
        val stepLogs = mutableListOf<AgentStepLog>()
        val seenSignatures = mutableSetOf<String>()
        val observationBuffer = StringBuilder()

        _agentActivity.value = AgentActivityState(
            goal = prompt.take(80),
            isRunning = true,
            steps = emptyList(),
            currentOperation = "Thinking & planning..."
        )

        var stepNumber = 0
        var lastParsed: com.example.core.ai.ParsedAssistantReply? = null
        var lastMeta = ""

        for (iteration in 0 until MAX_AGENT_STEPS) {
            val iterMessage = if (iteration == 0) {
                aiUserMessage
            } else {
                buildString {
                    appendLine(aiUserMessage)
                    appendLine()
                    appendLine("[AGENT OBSERVATIONS FROM PREVIOUS READ TOOLS]")
                    append(observationBuffer.toString())
                    appendLine("Use these verified tool outputs to write the final helpful answer. Only call a tool again if a required write/device action remains.")
                }
            }

            _generationState.value = GenerationUiState.Loading
            val startMs = System.currentTimeMillis()
            val (rawReply, usedProvider) = aiProvider.streamForTask(
                taskKind = taskKind,
                history = historyBefore,
                userMessage = iterMessage,
                systemInstructionText = systemContext,
                preferredProviderId = preferredProviderId,
                attachments = if (iteration == 0) attachments else emptyList(),
                modelOverride = preferredModelName,
                onPartialText = { partial ->
                    if (partial.isNotBlank()) {
                        _generationState.value = GenerationUiState.Streaming(partial)
                    }
                }
            )
            val elapsedMs = System.currentTimeMillis() - startMs
            lastMeta = "$usedProvider • ${elapsedMs}ms"

            if (rawReply.isBlank()) {
                break
            }
            val parsed = AssistantReplyParser.parse(rawReply)
            lastParsed = parsed

            val validProposals = parsed.toolProposals.filter { toolRegistry.validateProposal(it).isSuccess }
            if (validProposals.isEmpty()) {
                _agentActivity.value = _agentActivity.value.copy(
                    isRunning = false,
                    currentOperation = "Completed",
                    finalSummary = if (stepLogs.isNotEmpty()) "${stepLogs.size} tool step(s) executed." else ""
                )
                break
            }

            val allReadOnly = validProposals.all {
                toolRegistry.isReadOnlyTool(it.tool) && (!it.requiresConfirmation || toolRegistry.canAutoApprove(it))
            }
            val signatures = validProposals.map { "${it.tool}:${it.params.entries.sortedBy { e -> e.key }.joinToString()}" }
            val hasCycle = signatures.all { it in seenSignatures }

            if (allReadOnly && iteration < MAX_AGENT_STEPS - 1 && !hasCycle) {
                seenSignatures.addAll(signatures)
                for (proposal in validProposals) {
                    stepNumber++
                    val logId = "step_$stepNumber"
                    val runningLog = AgentStepLog(
                        id = logId,
                        stepNumber = stepNumber,
                        toolName = proposal.tool,
                        summary = proposal.summary,
                        status = AgentStepStatus.RUNNING,
                        proposal = proposal
                    )
                    stepLogs.add(runningLog)
                    _agentActivity.value = _agentActivity.value.copy(
                        isRunning = true,
                        steps = stepLogs.toList(),
                        currentOperation = "Running ${proposal.tool}..."
                    )

                    val auditId = toolRegistry.recordPending(proposal)
                    val res = toolRegistry.executeProposal(proposal, prefs.searchProvider, auditId)
                    val completedLog = runningLog.copy(
                        status = if (res.success) AgentStepStatus.COMPLETED else AgentStepStatus.FAILED,
                        resultMessage = if (res.success) res.message else "",
                        errorMessage = if (res.success) "" else res.message,
                        verified = res.verified
                    )
                    stepLogs[stepLogs.lastIndex] = completedLog
                    _agentActivity.value = _agentActivity.value.copy(
                        steps = stepLogs.toList(),
                        currentOperation = if (res.success) "Analyzing ${proposal.tool} output..." else "Tool error on ${proposal.tool}"
                    )
                    observationBuffer.appendLine("- Tool `${proposal.tool}` (${if (res.success) "SUCCESS" else "FAILED"}): ${res.message.take(1500)}")
                }
                continue
            }

            // Either write/confirmation-required tools OR final step reached
            validProposals.forEach { proposal ->
                stepNumber++
                stepLogs.add(
                    AgentStepLog(
                        id = "step_$stepNumber",
                        stepNumber = stepNumber,
                        toolName = proposal.tool,
                        summary = proposal.summary,
                        status = AgentStepStatus.WAITING_APPROVAL,
                        proposal = proposal
                    )
                )
            }
            _agentActivity.value = _agentActivity.value.copy(
                isRunning = false,
                steps = stepLogs.toList(),
                currentOperation = "Waiting for confirmation on ${validProposals.size} action(s)",
                finalSummary = parsed.visibleText.take(120)
            )
            break
        }

        val finalParsed = lastParsed ?: return null
        val traceJson = if (stepLogs.isNotEmpty()) json.encodeToString(stepLogs) else ""
        return AgentLoopOutcome(
            parsed = finalParsed,
            traceJson = traceJson,
            providerMeta = lastMeta
        )
    }

    private suspend fun handlePostReplyProposals(
        assistantMsgId: Long,
        proposals: List<ToolProposal>,
        prefs: UserPreferences
    ) {
        val validProposals = proposals.filter { toolRegistry.validateProposal(it).isSuccess }
        if (validProposals.isEmpty()) return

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
            updateWaitingAgentSteps(
                outcomes = listOf(validProposals.first().tool to res.success),
                resultText = res.message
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

    private fun updateWaitingAgentSteps(outcomes: List<Pair<String, Boolean>>, resultText: String) {
        val current = _agentActivity.value
        if (current.steps.isEmpty()) return
        var outcomeIdx = 0
        val updatedSteps = current.steps.map { step ->
            if (step.status == AgentStepStatus.WAITING_APPROVAL && outcomeIdx < outcomes.size) {
                val (_, ok) = outcomes[outcomeIdx++]
                step.copy(
                    status = if (ok) AgentStepStatus.COMPLETED else AgentStepStatus.FAILED,
                    resultMessage = if (ok) resultText else "",
                    errorMessage = if (ok) "" else resultText,
                    verified = ok
                )
            } else step
        }
        _agentActivity.value = current.copy(
            isRunning = false,
            steps = updatedSteps,
            currentOperation = "Actions resolved",
            finalSummary = resultText.take(140)
        )
    }

    private fun openProviderPromptFromParams(params: Map<String, String>) {
        val kind = runCatching { AiProviderKind.valueOf(params["kind"].orEmpty().uppercase()) }
            .getOrDefault(AiProviderKind.OPENAI_COMPATIBLE)
        _providerKeyPrompt.value = ProviderKeyPromptRequest(
            providerName = params["providerName"].orEmpty().ifBlank { "Custom AI Provider" },
            kind = kind,
            modelName = params["modelName"].orEmpty().ifBlank {
                when (kind) {
                    AiProviderKind.GEMINI_REST -> "gemini-4-hydrogen"
                    AiProviderKind.ANTHROPIC_CLAUDE -> "claude-sonnet-4-20250514"
                    AiProviderKind.DEEPSEEK -> "deepseek-chat"
                    else -> "gpt-4o-mini"
                }
            },
            baseUrl = params["baseUrl"].orEmpty().ifBlank {
                when (kind) {
                    AiProviderKind.GEMINI_REST -> "https://generativelanguage.googleapis.com/v1beta"
                    AiProviderKind.ANTHROPIC_CLAUDE -> "https://api.anthropic.com"
                    AiProviderKind.DEEPSEEK -> "https://api.deepseek.com/v1"
                    else -> "https://api.openai.com/v1"
                }
            }
        )
    }

    fun approveToolAction(messageId: Long) {
        val pending = _pendingTools.value[messageId] ?: return
        if (pending.isResolved) return
        securityCenterManager?.touchActiveSessions()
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
            updateWaitingAgentSteps(
                outcomes = outcomes.map { (p, r) -> p.tool to r.success },
                resultText = summary
            )
            if (isEphemeralSession(prefs, _isTemporaryMode.value) || _activeConversationId.value == null) {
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
            val current = _agentActivity.value
            if (current.steps.isNotEmpty()) {
                _agentActivity.value = current.copy(
                    steps = current.steps.map {
                        if (it.status == AgentStepStatus.WAITING_APPROVAL) {
                            it.copy(status = AgentStepStatus.CANCELLED)
                        } else it
                    },
                    currentOperation = "Cancelled by user"
                )
            }
        }
    }

    // --- Voice Agent: 2-Button Capture + Voice Conversation Mode ---

    fun startVoiceCommand(wakePhraseOnly: Boolean = false) {
        startVoiceDirectSend(wakePhraseOnly = wakePhraseOnly)
    }

    private fun shouldPreferOfflineVoice(prefs: UserPreferences): Boolean =
        prefs.offlineModeEnabled ||
            prefs.masterExternalLockdown ||
            prefs.privacyMode == com.example.data.preferences.PrivacyMode.LOCAL_PRIVATE

    private fun shouldRequireOnDeviceVoice(prefs: UserPreferences): Boolean =
        prefs.masterExternalLockdown ||
            prefs.privacyMode == com.example.data.preferences.PrivacyMode.LOCAL_PRIVATE

    fun startVoiceForReviewEdit() {
        val prefs = uiState.value.preferences
        _voiceTranscriptDraft.value = ""
        _voiceCaptureMode.value = VoiceCaptureMode.RECORDING_FOR_EDIT
        voiceController.startListening(
            language = prefs.language,
            wakePhraseOnly = false,
            preferOffline = shouldPreferOfflineVoice(prefs),
            requireOnDevice = shouldRequireOnDeviceVoice(prefs),
            onError = { _voiceCaptureMode.value = VoiceCaptureMode.ERROR }
        ) { transcript ->
            val outcome = evaluateVoiceTranscript(VoiceCaptureMode.RECORDING_FOR_EDIT, transcript)
            _voiceCaptureMode.value = outcome.first
            _voiceTranscriptDraft.value = outcome.second
        }
    }

    fun startVoiceDirectSend(wakePhraseOnly: Boolean = false) {
        pendingDirectSendJob?.cancel()
        pendingDirectSendJob = null
        val prefs = uiState.value.preferences
        _voiceTranscriptDraft.value = ""
        _voiceCaptureMode.value = VoiceCaptureMode.RECORDING_FOR_DIRECT_SEND
        voiceController.startListening(
            language = prefs.language,
            wakePhraseOnly = wakePhraseOnly,
            preferOffline = shouldPreferOfflineVoice(prefs),
            requireOnDevice = shouldRequireOnDeviceVoice(prefs),
            onError = { _voiceCaptureMode.value = VoiceCaptureMode.ERROR }
        ) { transcript ->
            val outcome = evaluateVoiceTranscript(VoiceCaptureMode.RECORDING_FOR_DIRECT_SEND, transcript)
            _voiceCaptureMode.value = outcome.first
            _voiceTranscriptDraft.value = outcome.second
            if (outcome.first == VoiceCaptureMode.WAITING_SEND && outcome.second.isNotBlank()) {
                pendingDirectSendJob?.cancel()
                pendingDirectSendJob = viewModelScope.launch {
                    delay(180L)
                    if (_voiceCaptureMode.value == VoiceCaptureMode.WAITING_SEND) {
                        val toSend = _voiceTranscriptDraft.value
                        _voiceCaptureMode.value = VoiceCaptureMode.NONE
                        _voiceTranscriptDraft.value = ""
                        val latestPrefs = uiState.value.preferences
                        sendMessage(
                            toSend,
                            speakResponse = latestPrefs.voiceAutoSpeakReplies || latestPrefs.ttsEnabled
                        )
                    }
                }
            }
        }
    }

    fun updateVoiceTranscriptDraft(draft: String) {
        _voiceTranscriptDraft.value = draft
    }

    fun sendVoiceDraft(speakResponse: Boolean = false) {
        val clean = _voiceTranscriptDraft.value.trim()
        if (clean.isEmpty()) return
        _voiceCaptureMode.value = VoiceCaptureMode.NONE
        _voiceTranscriptDraft.value = ""
        sendMessage(clean, speakResponse = speakResponse)
    }

    fun startLiveDictation(currentComposerText: String) {
        val prefs = uiState.value.preferences
        voiceController.clearError()
        voiceController.clearTranscripts()
        _voiceCaptureMode.value = VoiceCaptureMode.NONE
        _voiceTranscriptDraft.value = ""
        _liveDictationPrefix.value = currentComposerText
        _isLiveDictating.value = true
        voiceController.startListening(
            language = prefs.language,
            wakePhraseOnly = false,
            preferOffline = shouldPreferOfflineVoice(prefs),
            requireOnDevice = shouldRequireOnDeviceVoice(prefs),
            onError = {
                _isLiveDictating.value = false
            }
        ) { transcript ->
            val combined = combineVoiceDictation(_liveDictationPrefix.value, transcript)
            _isLiveDictating.value = false
            _finalizedDictation.value = (_finalizedDictation.value.first + 1L) to combined
            voiceController.clearTranscripts()
        }
    }

    fun stopLiveDictation(currentComposerText: String = ""): String {
        val spoken = voiceController.partialTranscript.value.ifBlank {
            voiceController.lastFinalTranscript.value
        }
        val preserved = if (_isLiveDictating.value || spoken.isNotBlank()) {
            combineVoiceDictation(_liveDictationPrefix.value, spoken).ifBlank { currentComposerText }
        } else {
            currentComposerText
        }
        _isLiveDictating.value = false
        voiceController.stopListening()
        voiceController.clearError()
        voiceController.clearTranscripts()
        return preserved
    }

    fun consumeFinalizedDictation() {
        _finalizedDictation.value = _finalizedDictation.value.first to null
    }

    fun dismissVoiceError() {
        voiceController.clearError()
    }

    fun cancelVoiceCapture() {
        pendingDirectSendJob?.cancel()
        pendingDirectSendJob = null
        _isLiveDictating.value = false
        voiceController.stopListening()
        voiceController.clearError()
        voiceController.clearTranscripts()
        _voiceTranscriptDraft.value = ""
        _voiceCaptureMode.value = VoiceCaptureMode.NONE
    }

    fun startVoiceConversation() {
        pendingVoiceContinuationJob?.cancel()
        pendingVoiceContinuationJob = null
        _voiceConversationActive.value = true
        listenNextVoiceConversationTurn()
    }

    fun listenNextVoiceConversationTurn() {
        if (!_voiceConversationActive.value) return
        val prefs = uiState.value.preferences
        pendingVoiceContinuationJob?.cancel()
        pendingVoiceContinuationJob = null
        voiceController.interruptSpeech()
        _voiceTranscriptDraft.value = ""
        _voiceCaptureMode.value = VoiceCaptureMode.RECORDING_FOR_DIRECT_SEND
        voiceController.startListening(
            language = prefs.language,
            wakePhraseOnly = false,
            preferOffline = shouldPreferOfflineVoice(prefs),
            requireOnDevice = shouldRequireOnDeviceVoice(prefs),
            onError = { _voiceCaptureMode.value = VoiceCaptureMode.ERROR }
        ) { transcript ->
            val clean = transcript.trim()
            if (clean.isEmpty()) {
                _voiceCaptureMode.value = VoiceCaptureMode.ERROR
            } else {
                _voiceCaptureMode.value = VoiceCaptureMode.NONE
                sendMessage(clean, speakResponse = prefs.voiceAutoSpeakReplies)
            }
        }
    }

    fun stopVoiceConversation() {
        _voiceConversationActive.value = false
        pendingDirectSendJob?.cancel()
        pendingDirectSendJob = null
        pendingVoiceContinuationJob?.cancel()
        pendingVoiceContinuationJob = null
        voiceController.stopListening()
        voiceController.interruptSpeech()
        voiceController.clearError()
        _voiceCaptureMode.value = VoiceCaptureMode.NONE
        _voiceTranscriptDraft.value = ""
    }

    override fun onCleared() {
        activeGenerationJob?.cancel()
        activeGenerationJob = null
        _voiceConversationActive.value = false
        pendingDirectSendJob?.cancel()
        pendingDirectSendJob = null
        pendingVoiceContinuationJob?.cancel()
        pendingVoiceContinuationJob = null
        voiceController.stopListening()
        voiceController.stopSpeaking()
        super.onCleared()
    }

    internal fun clearForTesting() {
        onCleared()
    }

    internal fun isVoiceConversationActiveForTesting(): Boolean = _voiceConversationActive.value

    fun interruptAssistantSpeech() {
        voiceController.interruptSpeech()
        if (_voiceConversationActive.value) {
            listenNextVoiceConversationTurn()
        }
    }

    fun repeatAssistantSpeech() {
        val prefs = uiState.value.preferences
        val repeated = voiceController.repeatLastResponse(prefs.language, prefs.ttsSpeechRate, prefs.ttsPitch)
        if (!repeated) {
            val lastAssistant = uiState.value.messages.lastOrNull { it.role == "ASSISTANT" }?.content
            if (!lastAssistant.isNullOrBlank()) {
                speakMessage(lastAssistant)
            }
        }
    }

    fun updateVoiceSettings(
        ttsEnabled: Boolean,
        speechRate: Float,
        pitch: Float,
        autoSpeakReplies: Boolean,
        continuousConversation: Boolean
    ) {
        viewModelScope.launch {
            preferencesRepo.updateTtsSettings(ttsEnabled, speechRate, pitch)
            preferencesRepo.updateVoiceAgentSettings(autoSpeakReplies, continuousConversation)
        }
    }

    private fun speakWithVoiceConversationContinuation(text: String, prefs: UserPreferences) {
        pendingVoiceContinuationJob?.cancel()
        pendingVoiceContinuationJob = null
        voiceController.speak(
            text = text,
            language = prefs.language,
            speechRate = prefs.ttsSpeechRate,
            pitch = prefs.ttsPitch,
            onComplete = {
                pendingVoiceContinuationJob?.cancel()
                pendingVoiceContinuationJob = viewModelScope.launch {
                    val latestPrefs = runCatching { preferencesRepo.preferencesFlow.first() }
                        .getOrDefault(prefs)
                    if (_voiceConversationActive.value &&
                        latestPrefs.voiceContinuousConversation &&
                        !latestPrefs.masterExternalLockdown
                    ) {
                        delay(350L)
                        val refreshedPrefs = runCatching { preferencesRepo.preferencesFlow.first() }
                            .getOrDefault(latestPrefs)
                        if (_voiceConversationActive.value &&
                            refreshedPrefs.voiceContinuousConversation &&
                            !refreshedPrefs.masterExternalLockdown
                        ) {
                            listenNextVoiceConversationTurn()
                        }
                    }
                }
            }
        )
    }

    fun speakMessage(text: String) {
        val prefs = uiState.value.preferences
        voiceController.speak(text, prefs.language, prefs.ttsSpeechRate, prefs.ttsPitch)
    }

    private suspend fun tryHandleConversationalSettingOrSecurityBoundary(
        prompt: String,
        temporary: Boolean,
        convId: Long,
        prefs: UserPreferences
    ): Boolean {
        val lower = prompt.trim().lowercase()
        val asksRestrictedSecurity = listOf(
            "code a", "code b", "code_a", "code_b", "recovery code", "security code",
            "reveal api key", "show api key", "my api key", "reset code a", "reset code b",
            "change code a", "change code b", "bypass code", "disable security",
            "remove code a", "remove code b", "unlock code a", "unlock code b",
            "turn off security", "api key slot"
        ).any { it in lower }
        if (asksRestrictedSecurity) {
            val reply = "Security Boundary: Code A, Code B, offline recovery codes, and raw API keys cannot be viewed, changed, or reset through AI chat. Open Settings -> Security Center or API Management manually."
            appendAssistantMessage(temporary, convId, reply, null, "", "Security Boundary")
            return true
        }

        val parsedSetting: Pair<String, String>? = parseDirectSettingCommand(lower, prefs.voiceCommandRoutingEnabled)
        if (parsedSetting != null) {
            val (settingKey, settingVal) = parsedSetting
            val preview = toolRegistry.previewSettingChange(settingKey, settingVal)
            if (!preview.success) {
                appendAssistantMessage(temporary, convId, preview.message, null, "", "Settings Guard")
                return true
            }
            val proposal = ToolProposal(
                tool = "update_setting",
                summary = preview.message,
                params = mapOf("setting" to settingKey, "value" to settingVal),
                requiresConfirmation = true
            )
            val proposalJson = json.encodeToString(proposal)
            val assistantMsgId = appendAssistantMessage(
                temporary = temporary,
                convId = convId,
                content = "Please confirm this setting change:\n\n${preview.message}",
                proposalJson = proposalJson,
                agentTraceJson = "",
                providerMeta = "Settings Manager"
            )
            handlePostReplyProposals(assistantMsgId, listOf(proposal), prefs)
            return true
        }
        return false
    }

    private fun parseDirectSettingCommand(lower: String, allowVoiceProviderShortcuts: Boolean): Pair<String, String>? {
        val isEnable = Regex("^(turn on|enable|switch on|activate|start)\\b").containsMatchIn(lower) || lower.endsWith(" on")
        val isDisable = Regex("^(turn off|disable|switch off|deactivate|stop)\\b").containsMatchIn(lower) || lower.endsWith(" off")
        val hasChangeVerb = Regex("\\b(change|set|switch|update|turn on|turn off|enable|disable|use)\\b").containsMatchIn(lower)
        if (!hasChangeVerb) return null

        return when {
            "local ai" in lower || "local llm" in lower ->
                "local_ai" to (if (isDisable) "off" else if (isEnable) "on" else return null)
            "offline mode" in lower ->
                "offline_mode" to (if (isDisable) "off" else if (isEnable) "on" else return null)
            "voice command routing" in lower ->
                "voice_command_routing" to (if (isDisable) "off" else if (isEnable) "on" else return null)
            "wake phrase" in lower ->
                "wake_phrase" to (if (isDisable) "off" else if (isEnable) "on" else return null)
            "notification" in lower ->
                "notifications" to (if (isDisable) "off" else if (isEnable) "on" else return null)
            "tts" in lower || "voice speech" in lower ->
                "tts" to (if (isDisable) "off" else if (isEnable) "on" else return null)
            "focus blocking" in lower ->
                "focus_blocking_feature" to (if (isDisable) "off" else if (isEnable) "on" else return null)
            "exam planner" in lower ->
                "exam_planner" to (if (isDisable) "off" else if (isEnable) "on" else return null)
            "theme" in lower && "dark" in lower -> "theme" to "dark"
            "theme" in lower && "light" in lower -> "theme" to "light"
            "theme" in lower && "system" in lower -> "theme" to "system"
            "language" in lower && "roman" in lower -> "language" to "roman urdu"
            "language" in lower && "urdu" in lower -> "language" to "urdu"
            "language" in lower && "english" in lower -> "language" to "english"
            (allowVoiceProviderShortcuts || "provider" in lower || "default ai" in lower) &&
                ("chatgpt" in lower || "openai" in lower || "gpt" in lower) -> "default_provider" to "openai"
            (allowVoiceProviderShortcuts || "provider" in lower || "default ai" in lower) &&
                "gemini" in lower -> "default_provider" to "gemini"
            (allowVoiceProviderShortcuts || "provider" in lower || "default ai" in lower) &&
                "claude" in lower -> "default_provider" to "claude"
            (allowVoiceProviderShortcuts || "provider" in lower || "default ai" in lower) &&
                "deepseek" in lower -> "default_provider" to "deepseek"
            else -> null
        }
    }

    fun dismissLocalSetupPrompt() {
        _localSetupPromptDismissed.value = true
    }

    private fun resolveTaskKind(
        prompt: String,
        prefs: UserPreferences,
        preferredProviderId: Long?,
        attachments: List<ChatAttachment> = emptyList()
    ): AiTaskKind {
        if (preferredProviderId != null && preferredProviderId > 0L) return AiTaskKind.CHAT
        if (attachments.any { it.type == com.example.core.ai.AttachmentType.IMAGE } &&
            prefs.modelRouting.multimodalProviderId > 0L
        ) {
            return AiTaskKind.MULTIMODAL
        }
        val lower = prompt.trim().lowercase()
        val isResearchQuery = lower.startsWith("/research") ||
            lower.startsWith("/web") ||
            RESEARCH_HINTS.any { it in lower }
        if (isResearchQuery) return AiTaskKind.RESEARCH
        if (prefs.modelRouting.reasoningProviderId <= 0L) return AiTaskKind.CHAT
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
        if (temporary ||
            !prefs.memoryEnabled ||
            !prefs.memoryAutoSuggest ||
            !prefs.privacyCategories.shareMemoriesWithAi ||
            securityCenterManager?.isScopeUnlockedInSession(SecurityScope.CODE_A) != true
        ) {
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
        val codeAUnlocked = securityCenterManager?.isScopeUnlockedInSession(SecurityScope.CODE_A) == true
        val memoriesText = if (!temporary && prefs.memoryEnabled && prefs.privacyCategories.shareMemoriesWithAi && codeAUnlocked) {
            val memories = aiMemoryRepo.getApprovedMemories().filter { mem ->
                (!mem.isSensitive || prefs.privacyCategories.shareSensitiveMemories) &&
                    !com.example.core.security.SecurityCenterManager.containsSensitiveSecurityMaterial(mem.content)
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

    private data class VoiceBundle(
        val voiceState: VoiceState,
        val partialTranscript: String,
        val voiceError: String?,
        val rmsLevel: Float,
        val lastSpokenText: String
    )

    private data class VoiceUiStateBundle(
        val mode: VoiceCaptureMode,
        val draft: String,
        val convActive: Boolean,
        val isLiveDictating: Boolean,
        val livePrefix: String,
        val finalizedVersion: Long,
        val finalizedText: String?
    )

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
        val contentMatches: Set<Long>,
        val pending: Map<Long, PendingToolAction>,
        val failed: String?,
        val pendingProviderId: Long?,
        val pendingModelName: String,
        val showArchived: Boolean
    )

    private data class ComposerExtrasBundle(
        val attachedLabel: String?,
        val attachedContextText: String?,
        val attachments: List<ChatAttachment>,
        val attachmentError: String?,
        val messageFeedback: Map<Long, Boolean>,
        val providerKeyPrompt: ProviderKeyPromptRequest?,
        val selectedMessageIds: Set<Long>,
        val agentActivity: AgentActivityState,
        val pendingMemories: List<MemoryEntity>,
        val statusBanner: String?
    )

    private data class DiscoveryAndLocalBundle(
        val discoveredModels: Map<Long, List<DiscoveredModelInfo>>,
        val isDiscovering: Boolean,
        val localModels: List<LocalModelEntity>,
        val localSetupDismissed: Boolean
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
        private val keystoreCrypto: KeystoreCryptoManager? = null,
        private val deviceManager: DeviceIntegrationManager? = null,
        private val securityCenterManager: SecurityCenterManager? = null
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
                keystoreCrypto,
                deviceManager,
                securityCenterManager
            ) as T
    }

    companion object {
        private const val TAG = "AssistantViewModel"
        private const val MAX_MEMORY_PROMPT_CHARS = 3500
        private const val MAX_AGENT_STEPS = 4
        private const val MAX_ATTACHMENTS = 5

        fun combineVoiceDictation(prefix: String, spoken: String): String {
            val cleanSpoken = spoken.trim()
            if (cleanSpoken.isEmpty()) return prefix
            if (prefix.isBlank()) return cleanSpoken
            return if (prefix.endsWith("\n") || prefix.endsWith(" ")) {
                "$prefix$cleanSpoken"
            } else {
                "${prefix.trimEnd()} $cleanSpoken"
            }
        }

        fun evaluateVoiceTranscript(
            mode: VoiceCaptureMode,
            rawTranscript: String
        ): Pair<VoiceCaptureMode, String> {
            val clean = rawTranscript.trim()
            if (clean.isEmpty()) return VoiceCaptureMode.ERROR to ""
            return when (mode) {
                VoiceCaptureMode.RECORDING_FOR_EDIT -> VoiceCaptureMode.PENDING_REVIEW to clean
                VoiceCaptureMode.RECORDING_FOR_DIRECT_SEND -> VoiceCaptureMode.WAITING_SEND to clean
                else -> VoiceCaptureMode.PENDING_REVIEW to clean
            }
        }

        private val RESEARCH_HINTS = listOf(
            "search the web", "web search", "search online", "look up online",
            "latest news", "current price", "today's news", "research ",
            "fact check", "find online", "browse ", "google "
        )
        private val REASONING_HINTS = listOf(
            "step by step", "step-by-step", "analyze", "architecture", "debug", "proof",
            "trade-off", "tradeoff", "compare", "algorithm", "refactor", "root cause"
        )
        private val SENSITIVE_MEMORY_KEYWORDS = listOf(
            "password", "pin", "otp", "api key", "secret", "token", "cnic", "credit card", "cvv"
        )
    }
}
