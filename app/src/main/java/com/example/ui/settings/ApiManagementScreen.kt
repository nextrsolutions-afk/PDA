package com.example.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.entity.AiAuthMethod
import com.example.data.local.entity.AiProviderConfigEntity
import com.example.data.local.entity.AiProviderKind
import com.example.ui.components.PdaCard
import com.example.ui.components.PdaConfirmDialog
import com.example.ui.components.PdaDropdownSelector
import com.example.ui.components.PdaSectionHeader
import com.example.ui.components.PdaStatusChip
import com.example.ui.theme.LocalPdaColors
import com.example.ui.theme.PdaSpacing

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ApiManagementScreen(
    viewModel: PrivacyAndApiViewModel,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var editorSeed by remember { mutableStateOf<AiProviderConfigEntity?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<AiProviderConfigEntity?>(null) }
    var catalogPickerProvider by remember { mutableStateOf<AiProviderConfigEntity?>(null) }

    val enabledProviders = remember(state.providers) { state.providers.filter { it.enabled } }
    val routing = state.preferences.modelRouting

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .testTag("api_management_screen"),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    editorSeed = null
                    showEditor = true
                },
                modifier = Modifier.testTag("add_ai_provider_fab")
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "Add AI provider")
            }
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(PdaSpacing.md),
            verticalArrangement = Arrangement.spacedBy(PdaSpacing.md)
        ) {
            item(key = "api_header") {
                PdaCard {
                    PdaSectionHeader(
                        title = "AI Providers & API Management",
                        subtitle = "Configure Gemini REST, OpenAI, Claude, DeepSeek, Custom REST & Local LLM. Keys stay in Android Keystore AES-256-GCM."
                    )
                    Spacer(modifier = Modifier.height(PdaSpacing.xs))
                    Text("Quick Add Provider Preset", style = MaterialTheme.typography.labelLarge)
                    Spacer(modifier = Modifier.height(4.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        AssistChip(
                            onClick = {
                                editorSeed = AiProviderConfigEntity(
                                    name = "OpenAI / ChatGPT",
                                    providerType = AiProviderKind.OPENAI_COMPATIBLE.name,
                                    baseUrl = "https://api.openai.com/v1",
                                    endpointPath = "/chat/completions",
                                    authMethod = AiAuthMethod.BEARER_TOKEN.name,
                                    authHeaderName = "Authorization",
                                    modelName = "gpt-4o-mini",
                                    responseJsonPath = "choices[0].message.content"
                                )
                                showEditor = true
                            },
                            label = { Text("OpenAI / ChatGPT") },
                            leadingIcon = { Icon(Icons.Rounded.Key, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            modifier = Modifier.minimumInteractiveComponentSize().testTag("preset_openai")
                        )
                        AssistChip(
                            onClick = {
                                editorSeed = AiProviderConfigEntity(
                                    name = "Google Gemini REST",
                                    providerType = AiProviderKind.GEMINI_REST.name,
                                    baseUrl = "https://generativelanguage.googleapis.com/v1beta",
                                    endpointPath = "",
                                    authMethod = AiAuthMethod.API_KEY_HEADER.name,
                                    authHeaderName = "x-goog-api-key",
                                    modelName = "gemini-4-hydrogen",
                                    responseJsonPath = "candidates[0].content.parts[0].text"
                                )
                                showEditor = true
                            },
                            label = { Text("Gemini REST") },
                            leadingIcon = { Icon(Icons.Rounded.Key, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            modifier = Modifier.minimumInteractiveComponentSize().testTag("preset_gemini_rest")
                        )
                        AssistChip(
                            onClick = {
                                editorSeed = AiProviderConfigEntity(
                                    name = "Anthropic Claude",
                                    providerType = AiProviderKind.ANTHROPIC_CLAUDE.name,
                                    baseUrl = "https://api.anthropic.com",
                                    endpointPath = "/v1/messages",
                                    authMethod = AiAuthMethod.API_KEY_HEADER.name,
                                    authHeaderName = "x-api-key",
                                    modelName = "claude-sonnet-4-20250514",
                                    responseJsonPath = "content[0].text"
                                )
                                showEditor = true
                            },
                            label = { Text("Anthropic Claude") },
                            leadingIcon = { Icon(Icons.Rounded.Key, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            modifier = Modifier.minimumInteractiveComponentSize().testTag("preset_claude")
                        )
                        AssistChip(
                            onClick = {
                                editorSeed = AiProviderConfigEntity(
                                    name = "DeepSeek API",
                                    providerType = AiProviderKind.DEEPSEEK.name,
                                    baseUrl = "https://api.deepseek.com/v1",
                                    endpointPath = "/chat/completions",
                                    authMethod = AiAuthMethod.BEARER_TOKEN.name,
                                    authHeaderName = "Authorization",
                                    modelName = "deepseek-chat",
                                    responseJsonPath = "choices[0].message.content"
                                )
                                showEditor = true
                            },
                            label = { Text("DeepSeek") },
                            leadingIcon = { Icon(Icons.Rounded.Key, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            modifier = Modifier.minimumInteractiveComponentSize().testTag("preset_deepseek")
                        )
                        AssistChip(
                            onClick = {
                                editorSeed = AiProviderConfigEntity(
                                    name = "Local On-Device LLM",
                                    providerType = AiProviderKind.LOCAL_LLM.name,
                                    baseUrl = "local://litert-lm",
                                    endpointPath = "",
                                    authMethod = AiAuthMethod.NONE.name,
                                    authHeaderName = "",
                                    modelName = "qwen2_5_1_5b_litertlm",
                                    responseJsonPath = ""
                                )
                                showEditor = true
                            },
                            label = { Text("Local LLM") },
                            leadingIcon = { Icon(Icons.Rounded.Memory, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            modifier = Modifier.minimumInteractiveComponentSize().testTag("preset_local_llm")
                        )
                        AssistChip(
                            onClick = {
                                editorSeed = AiProviderConfigEntity(
                                    name = "Custom HTTPS Gateway",
                                    providerType = AiProviderKind.CUSTOM_REST.name,
                                    baseUrl = "https://your-gateway.example.com",
                                    endpointPath = "/v1/generate",
                                    authMethod = AiAuthMethod.BEARER_TOKEN.name,
                                    authHeaderName = "Authorization",
                                    modelName = "custom-model",
                                    responseJsonPath = "choices[0].message.content"
                                )
                                showEditor = true
                            },
                            label = { Text("Custom REST") },
                            leadingIcon = { Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        )
                    }
                    state.statusMessage?.let { msg ->
                        Spacer(modifier = Modifier.height(6.dp))
                        PdaStatusChip(
                            label = msg,
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }

            if (enabledProviders.isNotEmpty()) {
                item(key = "routing_card") {
                    PdaCard {
                        PdaSectionHeader(
                            title = "Workload Routing & Fallback Chain",
                            subtitle = "Assign primary per task and build an ordered multi-step fallback chain"
                        )
                        Spacer(modifier = Modifier.height(PdaSpacing.xs))
                        val routingOptions = remember(enabledProviders) {
                            listOf(0L to "Default Active Provider") + enabledProviders.map { it.id to "${it.name} (${it.modelName})" }
                        }
                        RoutingDropdown(
                            label = "General Chat",
                            selectedId = routing.chatProviderId,
                            options = routingOptions,
                            onSelect = { viewModel.updateModelRouting(routing.copy(chatProviderId = it)) }
                        )
                        RoutingDropdown(
                            label = "Complex Reasoning",
                            selectedId = routing.reasoningProviderId,
                            options = routingOptions,
                            onSelect = { viewModel.updateModelRouting(routing.copy(reasoningProviderId = it)) }
                        )
                        RoutingDropdown(
                            label = "Research & Documents",
                            selectedId = routing.researchProviderId,
                            options = routingOptions,
                            onSelect = { viewModel.updateModelRouting(routing.copy(researchProviderId = it)) }
                        )
                        RoutingDropdown(
                            label = "Summaries & Plans",
                            selectedId = routing.summaryProviderId,
                            options = routingOptions,
                            onSelect = { viewModel.updateModelRouting(routing.copy(summaryProviderId = it)) }
                        )
                        RoutingDropdown(
                            label = "Vision & Multimodal",
                            selectedId = routing.multimodalProviderId,
                            options = routingOptions,
                            onSelect = { viewModel.updateModelRouting(routing.copy(multimodalProviderId = it)) }
                        )
                        RoutingDropdown(
                            label = "First Fallback Provider",
                            selectedId = routing.fallbackProviderId,
                            options = routingOptions,
                            onSelect = { viewModel.updateModelRouting(routing.copy(fallbackProviderId = it)) }
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "Ordered Multi-Step Fallback Chain (tap in desired fallback order; Local AI acts as final offline fallback when ON in Offline AI Settings):",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            enabledProviders.forEach { p ->
                                val orderIdx = routing.fallbackProviderIds.indexOf(p.id)
                                val labelText = if (orderIdx >= 0) "${orderIdx + 1}. ${p.name}" else p.name
                                FilterChip(
                                    selected = orderIdx >= 0,
                                    onClick = { viewModel.toggleFallbackChainMember(p.id) },
                                    label = { Text(labelText) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                )
                            }
                        }
                    }
                }
            }

            items(items = state.providers, key = { it.id }) { provider ->
                val kind = runCatching { AiProviderKind.valueOf(provider.providerType) }
                    .getOrDefault(AiProviderKind.CUSTOM_REST)
                val isLegacyFirebase = kind == AiProviderKind.FIREBASE_GEMINI
                val isTesting = state.testingProviderId == provider.id
                val isDiscovering = state.discoveringProviderId == provider.id
                val maskedKey = state.maskedSecrets[provider.id] ?: "Not set"
                val limitText = if (provider.dailyRequestLimit > 0) {
                    "${provider.requestsToday}/${provider.dailyRequestLimit} today"
                } else "${provider.requestsToday} today"
                val detailedCatalog = state.discoveredModelsDetailed[provider.id].orEmpty()
                val activeInCatalog = detailedCatalog.isEmpty() || detailedCatalog.any { it.id == provider.modelName }

                PdaCard(modifier = Modifier.testTag("provider_card_${provider.id}")) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(provider.name, style = MaterialTheme.typography.titleMedium)
                                if (provider.isDefault) {
                                    PdaStatusChip(
                                        label = "Default",
                                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                }
                                if (detailedCatalog.isNotEmpty()) {
                                    PdaStatusChip(
                                        label = if (activeInCatalog) "Catalog Verified" else "Manual ID",
                                        containerColor = if (activeInCatalog) {
                                            LocalPdaColors.current.successContainer
                                        } else {
                                            MaterialTheme.colorScheme.secondaryContainer
                                        },
                                        contentColor = if (activeInCatalog) {
                                            LocalPdaColors.current.success
                                        } else {
                                            MaterialTheme.colorScheme.onSecondaryContainer
                                        }
                                    )
                                }
                            }
                            val backendChannel = when (kind) {
                                AiProviderKind.GEMINI_REST -> "Google Gemini REST API (API Key)"
                                AiProviderKind.FIREBASE_GEMINI -> "Legacy Firebase provider (inactive)"
                                AiProviderKind.LOCAL_LLM -> "On-Device LiteRT-LM"
                                else -> kind.label
                            }
                            Text(
                                text = "$backendChannel • Model: ${provider.modelName}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (isLegacyFirebase) {
                            PdaStatusChip(
                                label = "Inactive — delete and add Gemini REST",
                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            Switch(
                                checked = provider.enabled,
                                onCheckedChange = { viewModel.toggleProviderEnabled(provider, it) }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    val latestResultForProvider = state.lastTestResult?.takeIf { it.first == provider.id }?.second
                    val httpCodeNote = latestResultForProvider?.statusCode?.let { " (HTTP $it)" }.orEmpty()
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        PdaStatusChip(
                            label = "${provider.lastTestStatus}$httpCodeNote",
                            containerColor = when (provider.lastTestStatus) {
                                "OK" -> LocalPdaColors.current.successContainer
                                "ERROR" -> MaterialTheme.colorScheme.errorContainer
                                else -> MaterialTheme.colorScheme.surfaceVariant
                            },
                            contentColor = when (provider.lastTestStatus) {
                                "OK" -> LocalPdaColors.current.success
                                "ERROR" -> MaterialTheme.colorScheme.error
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                        Text(
                            text = "${if (kind == AiProviderKind.FIREBASE_GEMINI) "Legacy Firebase config; create Gemini REST with your AI Studio key" else "Key: $maskedKey"} • $limitText" +
                                (if (provider.lastLatencyMs > 0) " • ${provider.lastLatencyMs}ms" else "") +
                                (if (provider.errorCount > 0) " • ${provider.errorCount} err" else ""),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (provider.lastTestMessage.isNotBlank() || provider.lastErrorMessage.isNotBlank()) {
                        Text(
                            text = provider.lastErrorMessage.ifBlank { provider.lastTestMessage },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (provider.lastErrorMessage.isNotBlank()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                    if (detailedCatalog.isEmpty() &&
                        kind == AiProviderKind.GEMINI_REST
                    ) {
                        Spacer(modifier = Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf("gemini-4-hydrogen", "gemini-3.5-flash-lite").forEach { quickModel ->
                                FilterChip(
                                    selected = provider.modelName == quickModel,
                                    onClick = { viewModel.selectProviderModel(provider, quickModel) },
                                    label = { Text(quickModel) },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("quick_model_chip_${provider.id}_$quickModel")
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(PdaSpacing.xs))
                    if (detailedCatalog.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "All ${detailedCatalog.size} Discovered Models (scroll or search):",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedButton(
                                onClick = { catalogPickerProvider = provider },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("browse_models_button_${provider.id}")
                            ) {
                                Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                                Text(" Browse All (${detailedCatalog.size})")
                            }
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("discovered_models_row_${provider.id}")
                        ) {
                            items(items = detailedCatalog, key = { it.id }) { modelInfo ->
                                val capTag = if (modelInfo.isChatRecommended) {
                                    modelInfo.capabilities.joinToString("/") { it.label }
                                } else {
                                    "Non-Chat"
                                }
                                FilterChip(
                                    selected = provider.modelName == modelInfo.id,
                                    onClick = { viewModel.selectProviderModel(provider, modelInfo.id) },
                                    label = { Text("${modelInfo.id} [$capTag]") },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("discovered_chip_${provider.id}_${modelInfo.id}")
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedButton(
                            onClick = { viewModel.testProvider(provider) },
                            enabled = !isLegacyFirebase && !isTesting && !isDiscovering,
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            if (isTesting) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Rounded.NetworkCheck, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                            Text(if (isTesting) " Testing..." else " Test Connection")
                        }
                        OutlinedButton(
                            onClick = { viewModel.discoverModels(provider) },
                            enabled = !isTesting && !isDiscovering,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("discover_models_button_${provider.id}")
                        ) {
                            if (isDiscovering) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                Text(" Discovering...")
                            } else {
                                Text("Discover Models")
                            }
                        }
                        if (!isLegacyFirebase && !provider.isDefault && provider.enabled) {
                            OutlinedButton(
                                onClick = { viewModel.setDefaultProvider(provider) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                                Text(" Set Default")
                            }
                        }
                        IconButton(
                            onClick = { viewModel.moveProviderPriority(provider.id, -1) },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Rounded.ArrowUpward, contentDescription = "Move ${provider.name} higher priority")
                        }
                        IconButton(
                            onClick = { viewModel.moveProviderPriority(provider.id, 1) },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Rounded.ArrowDownward, contentDescription = "Move ${provider.name} lower priority")
                        }
                        IconButton(
                            onClick = {
                                editorSeed = provider
                                showEditor = true
                            },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Rounded.Edit, contentDescription = "Edit ${provider.name}")
                        }
                        if (true) {
                            IconButton(
                                onClick = { deleteTarget = provider },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(
                                    Icons.Rounded.DeleteOutline,
                                    contentDescription = "Delete ${provider.name}",
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    catalogPickerProvider?.let { target ->
        val freshTarget = state.providers.firstOrNull { it.id == target.id } ?: target
        val catalog = state.discoveredModelsDetailed[freshTarget.id].orEmpty()
        ModelCatalogPickerDialog(
            provider = freshTarget,
            models = catalog,
            onSelectModel = { modelId ->
                viewModel.selectProviderModel(freshTarget, modelId)
                catalogPickerProvider = null
            },
            onDismiss = { catalogPickerProvider = null }
        )
    }

    if (showEditor) {
        ProviderEditorDialog(
            initial = editorSeed,
            discoveredForInitial = editorSeed?.let { state.discoveredModelsDetailed[it.id] }.orEmpty(),
            onDismiss = {
                showEditor = false
                editorSeed = null
            },
            onSave = { data ->
                viewModel.saveProvider(
                    id = editorSeed?.id ?: 0L,
                    name = data.name,
                    kind = data.kind,
                    baseUrl = data.baseUrl,
                    endpointPath = data.endpointPath,
                    modelName = data.modelName,
                    authMethod = data.authMethod,
                    authHeaderName = data.authHeaderName,
                    customHeadersJson = data.customHeadersJson,
                    requestTemplate = data.requestTemplate,
                    responseJsonPath = data.responseJsonPath,
                    timeoutSeconds = data.timeoutSeconds,
                    temperature = data.temperature,
                    maxTokens = data.maxTokens,
                    dailyRequestLimit = data.dailyLimit,
                    enabled = data.enabled,
                    isDefault = data.isDefault,
                    secretInput = data.secret
                )
                showEditor = false
                editorSeed = null
            }
        )
    }

    deleteTarget?.let { target ->
        PdaConfirmDialog(
            title = "Delete AI Provider",
            message = "Remove \"${target.name}\" and delete its stored Keystore secret?",
            confirmLabel = "Delete",
            onConfirm = {
                viewModel.deleteProvider(target)
                deleteTarget = null
            },
            onDismiss = { deleteTarget = null }
        )
    }
}

@Composable
private fun RoutingDropdown(
    label: String,
    selectedId: Long,
    options: List<Pair<Long, String>>,
    onSelect: (Long) -> Unit
) {
    val selectedPair = options.firstOrNull { it.first == selectedId } ?: options.first()
    Spacer(modifier = Modifier.height(6.dp))
    PdaDropdownSelector(
        label = label,
        options = options,
        selectedOption = selectedPair,
        optionLabel = { it.second },
        onOptionSelected = { onSelect(it.first) }
    )
}
