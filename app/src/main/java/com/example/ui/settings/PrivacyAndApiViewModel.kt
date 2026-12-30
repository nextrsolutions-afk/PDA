package com.example.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.ai.AiRouter
import com.example.core.ai.DiscoveredModelInfo
import com.example.core.ai.GeminiRestAdapter
import com.example.core.ai.ProviderConnectivityResult
import com.example.core.security.KeystoreCryptoManager
import com.example.core.security.SecurityCenterManager
import com.example.core.security.SecurityScope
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
import com.example.data.preferences.WorkspacePrivacySettings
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
    val discoveredModelsDetailed: Map<Long, List<DiscoveredModelInfo>> = emptyMap(),
    val discoveringProviderId: Long? = null,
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
    private val backupRepo: BackupRepository,
    private val securityCenterManager: SecurityCenterManager? = null
) : ViewModel() {

    private val _testingProviderId = MutableStateFlow<Long?>(null)
    private val _discoveringProviderId = MutableStateFlow<Long?>(null)
    private val _lastTestResult = MutableStateFlow<Pair<Long, ProviderConnectivityResult>?>(null)
    private val _statusMessage = MutableStateFlow<String?>(null)
    private val _secretTick = MutableStateFlow(0)
    private val _discoveredModels = MutableStateFlow<Map<Long, List<String>>>(emptyMap())
    private val _discoveredModelsDetailed = MutableStateFlow<Map<Long, List<DiscoveredModelInfo>>>(emptyMap())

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
        _discoveredModels,
        _discoveredModelsDetailed,
        _discoveringProviderId
    ) { policies, models, detailed, discoveringId ->
        ExtrasSnapshot(policies, models, detailed, discoveringId)
    }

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
        val extras = array[5] as ExtrasSnapshot
        val masks = snap.providers.associate { p ->
            val preview = if (p.apiKeySlot.isNotBlank()) keystoreCrypto.getMaskedPreview(p.apiKeySlot) else "App Check"
            p.id to preview
        }
        PrivacyAndApiUiState(
            preferences = snap.prefs,
            providers = snap.providers,
            maskedSecrets = masks,
            privacyLogs = snap.logs,
            permissionPolicies = extras.policies,
            discoveredModels = extras.models,
            discoveredModelsDetailed = extras.detailed,
            discoveringProviderId = extras.discoveringId,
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

    private fun requireScopeUnlocked(scope: SecurityScope, actionLabel: String): Boolean {
        val codeLabel = if (scope == SecurityScope.CODE_A) "Owner Code A" else "Owner Code B"
        val scm = securityCenterManager ?: run {
            _statusMessage.value = "Locked: Unlock $codeLabel in Security Center before $actionLabel."
            return false
        }
        if (!scm.isScopeUnlockedInSession(scope)) {
            _statusMessage.value = "Locked: Unlock $codeLabel in Security Center before $actionLabel."
            return false
        }
        return true
    }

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
        if (!requireScopeUnlocked(SecurityScope.CODE_B, "saving AI provider settings")) return
        if (name.isBlank() || modelName.isBlank()) {
            _statusMessage.value = "Provider name and model ID are required."
            return
        }
        val effectiveBase = baseUrl.trim().ifBlank {
            when (kind) {
                AiProviderKind.OPENAI_COMPATIBLE -> "https://api.openai.com/v1"
                AiProviderKind.GEMINI_REST -> "https://generativelanguage.googleapis.com/v1beta"
                AiProviderKind.ANTHROPIC_CLAUDE -> "https://api.anthropic.com"
                AiProviderKind.DEEPSEEK -> "https://api.deepseek.com/v1"
                else -> baseUrl.trim()
            }
        }
        if (kind != AiProviderKind.FIREBASE_GEMINI && kind != AiProviderKind.LOCAL_LLM) {
            val validUrl = KeystoreCryptoManager.validateHttpsEndpoint(effectiveBase)
            if (validUrl.isFailure) {
                _statusMessage.value = validUrl.exceptionOrNull()?.message ?: "Valid HTTPS endpoint required."
                return
            }
        }
        viewModelScope.launch {
            val cleanBase = effectiveBase.trim().trimEnd('/')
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
                ?: if (kind == AiProviderKind.LOCAL_LLM) "" else KeystoreCryptoManager.providerSlot(
                    if (id > 0L) id else System.currentTimeMillis()
                )
            val trimmedSecret = secretInput.trim()
            if (trimmedSecret.isNotBlank() && provisionalSlot.isNotBlank()) {
                val savedOk = keystoreCrypto.saveSecret(provisionalSlot, trimmedSecret) &&
                    keystoreCrypto.readSecret(provisionalSlot) == trimmedSecret
                if (!savedOk) {
                    _statusMessage.value = "Failed to verify encrypted secret in Android Keystore."
                    return@launch
                }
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
            val normalizedEndpointPath = if (kind == AiProviderKind.GEMINI_REST && endpointPath.trim().isNotBlank()) {
                GeminiRestAdapter.resolveGeminiEndpointPath(endpointPath.trim(), modelName.trim())
            } else {
                endpointPath.trim()
            }
            val savedId = aiMemoryRepo.saveAiProvider(
                AiProviderConfigEntity(
                    id = id,
                    name = name.trim(),
                    providerType = kind.name,
                    baseUrl = cleanBase,
                    endpointPath = normalizedEndpointPath,
                    authMethod = authMethod.name,
                    authHeaderName = authHeaderName.trim().ifBlank {
                        when (kind) {
                            AiProviderKind.GEMINI_REST -> "x-goog-api-key"
                            AiProviderKind.ANTHROPIC_CLAUDE -> "x-api-key"
                            AiProviderKind.LOCAL_LLM -> ""
                            else -> "Authorization"
                        }
                    },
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

    fun selectProviderModel(provider: AiProviderConfigEntity, modelId: String) {
        if (!requireScopeUnlocked(SecurityScope.CODE_B, "changing active provider model")) return
        val clean = modelId.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            val updatedPath = if (provider.providerType == AiProviderKind.GEMINI_REST.name &&
                provider.endpointPath.trim().isNotBlank()
            ) {
                GeminiRestAdapter.resolveGeminiEndpointPath(provider.endpointPath, clean)
            } else {
                provider.endpointPath
            }
            val savedId = aiMemoryRepo.saveAiProvider(
                provider.copy(modelName = clean, endpointPath = updatedPath)
            )
            val catalog = _discoveredModelsDetailed.value[savedId]
            val verifiedNote = if (catalog != null && catalog.none { it.id == clean }) " (manual/unverified ID)" else ""
            _statusMessage.value = "${provider.name}: active model set to $clean$verifiedNote."
        }
    }

    fun moveProviderPriority(providerId: Long, delta: Int) {
        if (!requireScopeUnlocked(SecurityScope.CODE_B, "reordering AI providers")) return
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
        if (!requireScopeUnlocked(SecurityScope.CODE_B, "updating AI fallback chain")) return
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
        if (!requireScopeUnlocked(SecurityScope.CODE_B, "toggling AI provider state")) return
        viewModelScope.launch {
            aiMemoryRepo.saveAiProvider(provider.copy(enabled = enabled))
        }
    }

    fun setDefaultProvider(provider: AiProviderConfigEntity) {
        if (!requireScopeUnlocked(SecurityScope.CODE_B, "setting default AI provider")) return
        viewModelScope.launch {
            aiMemoryRepo.setDefaultAiProvider(provider.id)
            _statusMessage.value = "${provider.name} set as default AI provider."
        }
    }

    fun deleteProvider(provider: AiProviderConfigEntity) {
        if (!requireScopeUnlocked(SecurityScope.CODE_B, "deleting an AI provider")) return
        viewModelScope.launch {
            if (provider.apiKeySlot.isNotBlank()) {
                keystoreCrypto.saveSecret(provider.apiKeySlot, "")
                _secretTick.value++
            }
            aiMemoryRepo.deleteAiProvider(provider.id)
            _discoveredModels.value = _discoveredModels.value - provider.id
            _discoveredModelsDetailed.value = _discoveredModelsDetailed.value - provider.id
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
            val codeTag = result.statusCode?.let { " [HTTP $it]" }.orEmpty()
            _statusMessage.value = "${provider.name} (${provider.modelName})$codeTag: ${result.message}"
        }
    }

    fun discoverModels(provider: AiProviderConfigEntity) {
        if (_testingProviderId.value != null || _discoveringProviderId.value != null) return
        viewModelScope.launch {
            _discoveringProviderId.value = provider.id
            aiRouter.fetchAvailableModelDetails(provider).fold(
                onSuccess = { detailedList ->
                    _discoveredModelsDetailed.value = _discoveredModelsDetailed.value + (provider.id to detailedList)
                    _discoveredModels.value = _discoveredModels.value + (provider.id to detailedList.map { it.id })
                    val chatCount = detailedList.count { it.isChatRecommended }
                    _statusMessage.value = if (detailedList.isEmpty()) {
                        "${provider.name}: Endpoint returned 0 discoverable models (enter a model ID manually in Edit)."
                    } else {
                        "${provider.name}: Discovered ${detailedList.size} models ($chatCount chat-ready)."
                    }
                },
                onFailure = { e ->
                    _statusMessage.value = "${provider.name} model discovery failed: ${e.message}"
                }
            )
            _discoveringProviderId.value = null
        }
    }

    fun updatePermissionPolicy(policy: com.example.data.local.entity.PermissionPolicyEntity) {
        if (!requireScopeUnlocked(SecurityScope.CODE_B, "changing agent permission policy")) return
        viewModelScope.launch {
            aiMemoryRepo.upsertPermissionPolicy(policy)
            _statusMessage.value = "Updated permission policy: ${policy.displayName}"
        }
    }

    fun updateModelRouting(routing: ModelRoutingConfig) {
        if (!requireScopeUnlocked(SecurityScope.CODE_B, "changing AI task routing")) return
        viewModelScope.launch {
            preferencesRepo.updateModelRouting(routing)
            _statusMessage.value = "Updated task-level AI routing."
        }
    }

    // Privacy Controls
    fun setMasterLockdown(enabled: Boolean) {
        if (!requireScopeUnlocked(SecurityScope.CODE_B, "toggling Master External Lockdown")) return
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
        if (!requireScopeUnlocked(SecurityScope.CODE_B, "changing Privacy Operating Mode")) return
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
        if (!requireScopeUnlocked(SecurityScope.CODE_B, "changing data sharing categories")) return
        viewModelScope.launch { preferencesRepo.updatePrivacyCategories(categories) }
    }

    fun updateWorkspacePrivacy(settings: WorkspacePrivacySettings) {
        if (!requireScopeUnlocked(SecurityScope.CODE_B, "changing Google Workspace privacy permissions")) return
        viewModelScope.launch {
            preferencesRepo.updateWorkspacePrivacy(settings)
            aiMemoryRepo.logPrivacyAccess(
                category = "GOOGLE_WORKSPACE_FIREWALL",
                actor = "User",
                detail = "Updated Google Workspace privacy toggles",
                allowed = true
            )
        }
    }

    fun setMemoryEnabled(enabled: Boolean) {
        if (!requireScopeUnlocked(SecurityScope.CODE_B, "changing persistent memory settings")) return
        viewModelScope.launch { preferencesRepo.updateMemoryEnabled(enabled) }
    }

    fun setToolApprovalPolicy(lowRisk: Boolean, mediumRisk: Boolean) {
        if (!requireScopeUnlocked(SecurityScope.CODE_B, "changing agent tool approval policy")) return
        viewModelScope.launch { preferencesRepo.updateToolApprovalPolicy(lowRisk, mediumRisk) }
    }

    fun clearAllMemories() {
        if (!requireScopeUnlocked(SecurityScope.CODE_A, "clearing all AI memories")) return
        viewModelScope.launch {
            aiMemoryRepo.clearMemories()
            _statusMessage.value = "All AI memories cleared from local database."
        }
    }

    suspend fun exportMemoriesJson(): String {
        if (!requireScopeUnlocked(SecurityScope.CODE_A, "exporting personal memories")) {
            throw SecurityException("Locked: Unlock Owner Code A in Security Center before exporting personal memories.")
        }
        return backupRepo.exportMemoriesJson()
    }

    fun clearPrivacyLogs() {
        if (!requireScopeUnlocked(SecurityScope.CODE_B, "clearing privacy access logs")) return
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

    private data class ExtrasSnapshot(
        val policies: List<com.example.data.local.entity.PermissionPolicyEntity>,
        val models: Map<Long, List<String>>,
        val detailed: Map<Long, List<DiscoveredModelInfo>>,
        val discoveringId: Long?
    )

    class Factory(
        private val preferencesRepo: UserPreferencesRepository,
        private val aiMemoryRepo: AiAndMemoryRepository,
        private val aiRouter: AiRouter,
        private val keystoreCrypto: KeystoreCryptoManager,
        private val backupRepo: BackupRepository,
        private val securityCenterManager: SecurityCenterManager? = null
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            PrivacyAndApiViewModel(
                preferencesRepo,
                aiMemoryRepo,
                aiRouter,
                keystoreCrypto,
                backupRepo,
                securityCenterManager
            ) as T
    }
}
