package com.example.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.ai.AiRouter
import com.example.core.ai.ProviderConnectivityResult
import com.example.core.security.KeystoreCryptoManager
import com.example.data.local.entity.AiAuthMethod
import com.example.data.local.entity.AiProviderConfigEntity
import com.example.data.local.entity.AiProviderKind
import com.example.data.local.entity.AiRequestFormat
import com.example.data.local.entity.PrivacyAccessLogEntity
import com.example.data.preferences.ModelRoutingConfig
import com.example.data.preferences.PrivacyCategoryPermissions
import com.example.data.preferences.PrivacyMode
import com.example.data.preferences.UserPreferences
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.AiAndMemoryRepository
import com.example.data.repository.BackupRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class PrivacyAndApiUiState(
    val preferences: UserPreferences = UserPreferences(),
    val providers: List<AiProviderConfigEntity> = emptyList(),
    val maskedSecrets: Map<Long, String> = emptyMap(),
    val privacyLogs: List<PrivacyAccessLogEntity> = emptyList(),
    val permissionPolicies: List<com.example.data.local.entity.PermissionPolicyEntity> = emptyList(),
    val discoveredModels: Map<Long, List<String>> = emptyMap(),
    val enabledAutomationsCount: Int = 0,
    val memoriesCount: Int = 0,
    val testingProviderId: Long? = null,
    val lastTestResult: Pair<Long, ProviderConnectivityResult>? = null,
    val statusMessage: String? = null
)

class PrivacyAndApiViewModel(
    private val preferencesRepo: UserPreferencesRepository,
    private val aiMemoryRepo: AiAndMemoryRepository,
    private val aiRouter: AiRouter,
    private val keystoreCrypto: KeystoreCryptoManager,
    private val backupRepo: BackupRepository
) : ViewModel() {

    private val _testingProviderId = MutableStateFlow<Long?>(null)
    private val _lastTestResult = MutableStateFlow<Pair<Long, ProviderConnectivityResult>?>(null)
    private val _statusMessage = MutableStateFlow<String?>(null)
    private val _secretTick = MutableStateFlow(0)
    private val _discoveredModels = MutableStateFlow<Map<Long, List<String>>>(emptyMap())

    private val dataFlow = combine(
        preferencesRepo.preferencesFlow,
        aiMemoryRepo.aiProviders,
        aiMemoryRepo.privacyAccessLogs,
        aiMemoryRepo.automationRules,
        aiMemoryRepo.memories
    ) { prefs, providers, logs, rules, memories ->
        DataSnapshot(prefs, providers, logs, rules.count { it.isEnabled }, memories.size)
    }

    private val extrasFlow = combine(
        aiMemoryRepo.permissionPolicies,
        _discoveredModels
    ) { policies, models -> policies to models }

    val uiState: StateFlow<PrivacyAndApiUiState> = combine(
        dataFlow,
        _testingProviderId,
        _lastTestResult,
        _statusMessage,
        _secretTick,
        extrasFlow
    ) { array ->
        val snap = array[0] as DataSnapshot
        val testingId = array[1] as Long?
        @Suppress("UNCHECKED_CAST")
        val testResult = array[2] as Pair<Long, ProviderConnectivityResult>?
        val statusMsg = array[3] as String?
        @Suppress("UNCHECKED_CAST")
        val extras = array[5] as Pair<List<com.example.data.local.entity.PermissionPolicyEntity>, Map<Long, List<String>>>
        val masks = snap.providers.associate { p ->
            val preview = if (p.apiKeySlot.isNotBlank()) keystoreCrypto.getMaskedPreview(p.apiKeySlot) else "App Check"
            p.id to preview
        }
        PrivacyAndApiUiState(
            preferences = snap.prefs,
            providers = snap.providers,
            maskedSecrets = masks,
            privacyLogs = snap.logs,
            permissionPolicies = extras.first,
            discoveredModels = extras.second,
            enabledAutomationsCount = snap.enabledAutos,
            memoriesCount = snap.memoriesCount,
            testingProviderId = testingId,
            lastTestResult = testResult,
            statusMessage = statusMsg
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = PrivacyAndApiUiState()
    )

    fun saveProvider(
        id: Long = 0L,
        name: String,
        kind: AiProviderKind,
        baseUrl: String,
        endpointPath: String,
        modelName: String,
        authMethod: AiAuthMethod,
        authHeaderName: String,
        customHeadersJson: String,
        requestTemplate: String,
        responseJsonPath: String,
        timeoutSeconds: Int,
        temperature: Float,
        maxTokens: Int,
        dailyRequestLimit: Int,
        enabled: Boolean,
        isDefault: Boolean,
        secretInput: String
    ) {
        if (name.isBlank() || modelName.isBlank()) {
            _statusMessage.value = "Provider name and model ID are required."
            return
        }
        if (kind != AiProviderKind.FIREBASE_GEMINI && kind != AiProviderKind.LOCAL_LLM) {
            val validUrl = KeystoreCryptoManager.validateHttpsEndpoint(baseUrl)
            if (validUrl.isFailure) {
                _statusMessage.value = validUrl.exceptionOrNull()?.message ?: "Valid HTTPS endpoint required."
                return
            }
        }
        viewModelScope.launch {
            val cleanBase = baseUrl.trim().trimEnd('/')
            val format = when (kind) {
                AiProviderKind.FIREBASE_GEMINI -> AiRequestFormat.FIREBASE_AI_LOGIC.name
                AiProviderKind.GEMINI_REST -> AiRequestFormat.GEMINI_GENERATE_CONTENT.name
                AiProviderKind.OPENAI_COMPATIBLE, AiProviderKind.DEEPSEEK -> AiRequestFormat.OPENAI_CHAT.name
                AiProviderKind.ANTHROPIC_CLAUDE -> AiRequestFormat.ANTHROPIC_MESSAGES.name
                AiProviderKind.LOCAL_LLM -> AiRequestFormat.LOCAL_LITERT_LM.name
                AiProviderKind.CUSTOM_REST -> AiRequestFormat.CUSTOM_JSON_TEMPLATE.name
            }
            val existing = uiState.value.providers.firstOrNull { it.id == id }
            val provisionalSlot = existing?.apiKeySlot?.takeIf { it.isNotBlank() }
                ?: if (kind == AiProviderKind.FIREBASE_GEMINI || kind == AiProviderKind.LOCAL_LLM) "" else KeystoreCryptoManager.providerSlot(
                    if (id > 0L) id else System.currentTimeMillis()
                )
            if (secretInput.isNotBlank() && provisionalSlot.isNotBlank()) {
                keystoreCrypto.saveSecret(provisionalSlot, secretInput)
                _secretTick.value++
            }
            val defaultPriority = existing?.priorityOrder ?: when (kind) {
                AiProviderKind.OPENAI_COMPATIBLE -> 10
                AiProviderKind.GEMINI_REST, AiProviderKind.FIREBASE_GEMINI -> 20
                AiProviderKind.ANTHROPIC_CLAUDE -> 30
                AiProviderKind.DEEPSEEK -> 40
                AiProviderKind.CUSTOM_REST -> 50
                AiProviderKind.LOCAL_LLM -> 900
            }
            val savedId = aiMemoryRepo.saveAiProvider(
                AiProviderConfigEntity(
                    id = id,
                    name = name.trim(),
                    providerType = kind.name,
                    baseUrl = cleanBase,
                    endpointPath = endpointPath.trim(),
                    authMethod = authMethod.name,
                    authHeaderName = authHeaderName.trim().ifBlank { "Authorization" },
                    modelName = modelName.trim(),
                    requestFormat = format,
                    customHeadersJson = customHeadersJson.trim().ifBlank { "{}" },
                    requestBodyTemplate = requestTemplate.trim(),
                    responseJsonPath = responseJsonPath.trim(),
                    timeoutSeconds = timeoutSeconds.coerceIn(10, 120),
                    temperature = temperature.coerceIn(0f, 2f),
                    maxTokens = maxTokens.coerceIn(256, 32768),
                    dailyRequestLimit = dailyRequestLimit.coerceAtLeast(0),
                    requestsToday = existing?.requestsToday ?: 0,
                    lastResetEpochDay = existing?.lastResetEpochDay ?: 0L,
                    apiKeySlot = provisionalSlot,
                    enabled = enabled,
                    isDefault = isDefault,
                    lastTestStatus = existing?.lastTestStatus ?: "UNTESTED",
                    lastTestMessage = existing?.lastTestMessage ?: "",
                    priorityOrder = defaultPriority,
                    errorCount = existing?.errorCount ?: 0,
                    lastLatencyMs = existing?.lastLatencyMs ?: 0L,
                    lastErrorMessage = existing?.lastErrorMessage ?: "",
                    lastErrorAtMillis = existing?.lastErrorAtMillis
                )
            )
            if (isDefault) {
                aiMemoryRepo.setDefaultAiProvider(savedId)
            }
            _statusMessage.value = "Saved provider \"${name.trim()}\"."
        }
    }

    fun moveProviderPriority(providerId: Long, delta: Int) {
        val current = uiState.value.providers.toMutableList()
        val index = current.indexOfFirst { it.id == providerId }
        val targetIndex = index + delta
        if (index < 0 || targetIndex !in current.indices) return
        val moved = current.removeAt(index)
        current.add(targetIndex, moved)
        viewModelScope.launch {
            aiMemoryRepo.reorderAiProviders(current.map { it.id })
            _statusMessage.value = "Updated provider order."
        }
    }

    fun toggleFallbackChainMember(providerId: Long) {
        viewModelScope.launch {
            val routing = uiState.value.preferences.modelRouting
            val currentList = routing.fallbackProviderIds.toMutableList()
            if (providerId in currentList) {
                currentList.remove(providerId)
            } else {
                currentList.add(providerId)
            }
            preferencesRepo.updateModelRouting(routing.copy(fallbackProviderIds = currentList))
            _statusMessage.value = "Updated ordered fallback chain."
        }
    }

    fun toggleProviderEnabled(provider: AiProviderConfigEntity, enabled: Boolean) {
        viewModelScope.launch {
            aiMemoryRepo.saveAiProvider(provider.copy(enabled = enabled))
        }
    }

    fun setDefaultProvider(provider: AiProviderConfigEntity) {
        viewModelScope.launch {
            aiMemoryRepo.setDefaultAiProvider(provider.id)
            _statusMessage.value = "${provider.name} set as default AI provider."
        }
    }

    fun deleteProvider(provider: AiProviderConfigEntity) {
        viewModelScope.launch {
            if (provider.apiKeySlot.isNotBlank()) {
                keystoreCrypto.saveSecret(provider.apiKeySlot, "")
                _secretTick.value++
            }
            aiMemoryRepo.deleteAiProvider(provider.id)
            _statusMessage.value = "Deleted ${provider.name}."
        }
    }

    fun testProvider(provider: AiProviderConfigEntity) {
        if (_testingProviderId.value != null) return
        viewModelScope.launch {
            _testingProviderId.value = provider.id
            val result = aiRouter.testProviderConnection(provider)
            _lastTestResult.value = provider.id to result
            _testingProviderId.value = null
            _statusMessage.value = "${provider.name}: ${result.message}"
        }
    }

    fun discoverModels(provider: AiProviderConfigEntity) {
        if (_testingProviderId.value != null) return
        viewModelScope.launch {
            _testingProviderId.value = provider.id
            aiRouter.fetchAvailableModels(provider).fold(
                onSuccess = { list ->
                    _discoveredModels.value = _discoveredModels.value + (provider.id to list)
                    _statusMessage.value = if (list.isEmpty()) {
                        "${provider.name}: No model catalog returned by endpoint."
                    } else {
                        "${provider.name}: Discovered ${list.size} models."
                    }
                },
                onFailure = { e ->
                    _statusMessage.value = "${provider.name} model discovery failed: ${e.message}"
                }
            )
            _testingProviderId.value = null
        }
    }

    fun updatePermissionPolicy(policy: com.example.data.local.entity.PermissionPolicyEntity) {
        viewModelScope.launch {
            aiMemoryRepo.upsertPermissionPolicy(policy)
            _statusMessage.value = "Updated permission policy: ${policy.displayName}"
        }
    }

    fun updateModelRouting(routing: ModelRoutingConfig) {
        viewModelScope.launch {
            preferencesRepo.updateModelRouting(routing)
            _statusMessage.value = "Updated task-level AI routing."
        }
    }

    // Privacy Controls
    fun setMasterLockdown(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepo.updateMasterExternalLockdown(enabled)
            aiMemoryRepo.logPrivacyAccess(
                category = "PRIVACY_SETTING",
                actor = "User",
                detail = if (enabled) "Master External Lockdown enabled" else "Master External Lockdown disabled",
                allowed = true
            )
        }
    }

    fun setPrivacyMode(mode: PrivacyMode) {
        viewModelScope.launch {
            preferencesRepo.updatePrivacyMode(mode)
            aiMemoryRepo.logPrivacyAccess(
                category = "PRIVACY_SETTING",
                actor = "User",
                detail = "Privacy mode changed to ${mode.label}",
                allowed = true
            )
        }
    }

    fun updatePrivacyCategories(categories: PrivacyCategoryPermissions) {
        viewModelScope.launch { preferencesRepo.updatePrivacyCategories(categories) }
    }

    fun setMemoryEnabled(enabled: Boolean) {
        viewModelScope.launch { preferencesRepo.updateMemoryEnabled(enabled) }
    }

    fun setToolApprovalPolicy(lowRisk: Boolean, mediumRisk: Boolean) {
        viewModelScope.launch { preferencesRepo.updateToolApprovalPolicy(lowRisk, mediumRisk) }
    }

    fun clearAllMemories() {
        viewModelScope.launch {
            aiMemoryRepo.clearMemories()
            _statusMessage.value = "All AI memories cleared from local database."
        }
    }

    suspend fun exportMemoriesJson(): String = backupRepo.exportMemoriesJson()

    fun clearPrivacyLogs() {
        viewModelScope.launch { aiMemoryRepo.clearPrivacyLogs() }
    }

    fun setStatusMessage(msg: String?) {
        _statusMessage.value = msg
    }

    private data class DataSnapshot(
        val prefs: UserPreferences,
        val providers: List<AiProviderConfigEntity>,
        val logs: List<PrivacyAccessLogEntity>,
        val enabledAutos: Int,
        val memoriesCount: Int
    )

    class Factory(
        private val preferencesRepo: UserPreferencesRepository,
        private val aiMemoryRepo: AiAndMemoryRepository,
        private val aiRouter: AiRouter,
        private val keystoreCrypto: KeystoreCryptoManager,
        private val backupRepo: BackupRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            PrivacyAndApiViewModel(preferencesRepo, aiMemoryRepo, aiRouter, keystoreCrypto, backupRepo) as T
    }
}
