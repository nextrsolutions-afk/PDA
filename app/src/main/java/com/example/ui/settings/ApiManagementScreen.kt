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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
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
                        subtitle = "Secrets are stored encrypted via Android Keystore AES-256-GCM"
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
                                    modelName = "gemini-2.5-flash",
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
                val isTesting = state.testingProviderId == provider.id
                val maskedKey = state.maskedSecrets[provider.id] ?: "Not set"
                val limitText = if (provider.dailyRequestLimit > 0) {
                    "${provider.requestsToday}/${provider.dailyRequestLimit} today"
                } else "${provider.requestsToday} today"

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
                            }
                            Text(
                                text = "${kind.label} • ${provider.modelName}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = provider.enabled,
                            onCheckedChange = { viewModel.toggleProviderEnabled(provider, it) }
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        PdaStatusChip(
                            label = provider.lastTestStatus,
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
                            text = "Key: $maskedKey • $limitText" +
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

                    Spacer(modifier = Modifier.height(PdaSpacing.xs))
                    val discoveredList = state.discoveredModels[provider.id].orEmpty()
                    if (discoveredList.isNotEmpty()) {
                        Text("Discovered Models (tap to select):", style = MaterialTheme.typography.labelSmall)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            discoveredList.take(10).forEach { modelId ->
                                FilterChip(
                                    selected = provider.modelName == modelId,
                                    onClick = {
                                        viewModel.saveProvider(
                                            id = provider.id,
                                            name = provider.name,
                                            kind = kind,
                                            baseUrl = provider.baseUrl,
                                            endpointPath = provider.endpointPath,
                                            modelName = modelId,
                                            authMethod = runCatching { AiAuthMethod.valueOf(provider.authMethod) }
                                                .getOrDefault(AiAuthMethod.BEARER_TOKEN),
                                            authHeaderName = provider.authHeaderName,
                                            customHeadersJson = provider.customHeadersJson,
                                            requestTemplate = provider.requestBodyTemplate,
                                            responseJsonPath = provider.responseJsonPath,
                                            timeoutSeconds = provider.timeoutSeconds,
                                            temperature = provider.temperature,
                                            maxTokens = provider.maxTokens,
                                            dailyRequestLimit = provider.dailyRequestLimit,
                                            enabled = provider.enabled,
                                            isDefault = provider.isDefault,
                                            secretInput = ""
                                        )
                                    },
                                    label = { Text(modelId) }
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
                            enabled = !isTesting,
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
                            enabled = !isTesting,
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Text("Discover Models")
                        }
                        if (!provider.isDefault && provider.enabled) {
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
                        if (provider.providerType != AiProviderKind.FIREBASE_GEMINI.name) {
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

    if (showEditor) {
        ProviderEditorDialog(
            initial = editorSeed,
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

private data class ProviderFormInput(
    val name: String,
    val kind: AiProviderKind,
    val baseUrl: String,
    val endpointPath: String,
    val modelName: String,
    val authMethod: AiAuthMethod,
    val authHeaderName: String,
    val customHeadersJson: String,
    val requestTemplate: String,
    val responseJsonPath: String,
    val timeoutSeconds: Int,
    val temperature: Float,
    val maxTokens: Int,
    val dailyLimit: Int,
    val enabled: Boolean,
    val isDefault: Boolean,
    val secret: String
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProviderEditorDialog(
    initial: AiProviderConfigEntity?,
    onDismiss: () -> Unit,
    onSave: (ProviderFormInput) -> Unit
) {
    var kind by remember(initial) {
        mutableStateOf(
            runCatching { AiProviderKind.valueOf(initial?.providerType ?: AiProviderKind.OPENAI_COMPATIBLE.name) }
                .getOrDefault(AiProviderKind.OPENAI_COMPATIBLE)
        )
    }
    var name by remember(initial) { mutableStateOf(initial?.name ?: "") }
    var baseUrl by remember(initial) { mutableStateOf(initial?.baseUrl ?: "https://api.openai.com/v1") }
    var endpointPath by remember(initial) { mutableStateOf(initial?.endpointPath ?: "/chat/completions") }
    var modelName by remember(initial) { mutableStateOf(initial?.modelName ?: "gpt-4o-mini") }
    var authMethod by remember(initial) {
        mutableStateOf(
            runCatching { AiAuthMethod.valueOf(initial?.authMethod ?: AiAuthMethod.BEARER_TOKEN.name) }
                .getOrDefault(AiAuthMethod.BEARER_TOKEN)
        )
    }
    var authHeaderName by remember(initial) { mutableStateOf(initial?.authHeaderName ?: "Authorization") }
    var customHeaders by remember(initial) { mutableStateOf(initial?.customHeadersJson ?: "") }
    var requestTemplate by remember(initial) { mutableStateOf(initial?.requestBodyTemplate ?: "") }
    var responseJsonPath by remember(initial) {
        mutableStateOf(
            initial?.responseJsonPath ?: when (kind) {
                AiProviderKind.GEMINI_REST -> "candidates[0].content.parts[0].text"
                AiProviderKind.FIREBASE_GEMINI -> ""
                else -> "choices[0].message.content"
            }
        )
    }
    var timeoutSec by remember(initial) { mutableStateOf((initial?.timeoutSeconds ?: 30).toString()) }
    var temperatureInput by remember(initial) { mutableStateOf((initial?.temperature ?: 0.7f).toString()) }
    var maxTokens by remember(initial) { mutableStateOf((initial?.maxTokens ?: 4096).toString()) }
    var dailyLimit by remember(initial) { mutableStateOf((initial?.dailyRequestLimit ?: 0).toString()) }
    var secret by remember(initial) { mutableStateOf("") }
    var enabled by remember(initial) { mutableStateOf(initial?.enabled ?: true) }
    var isDefault by remember(initial) { mutableStateOf(initial?.isDefault ?: false) }

    val urlValid = kind == AiProviderKind.FIREBASE_GEMINI ||
        kind == AiProviderKind.LOCAL_LLM ||
        baseUrl.startsWith("https://", ignoreCase = true) ||
        baseUrl.startsWith("http://localhost", ignoreCase = true) ||
        baseUrl.startsWith("http://127.0.0.1", ignoreCase = true)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null || initial.id == 0L) "Add AI Provider" else "Edit AI Provider") },
        text = {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .testTag("provider_editor_dialog"),
                verticalArrangement = Arrangement.spacedBy(PdaSpacing.xs)
            ) {
                Text("Provider Type", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AiProviderKind.entries.forEach { k ->
                        FilterChip(
                            selected = kind == k,
                            onClick = {
                                kind = k
                                if (initial == null || initial.id == 0L) {
                                    when (k) {
                                        AiProviderKind.OPENAI_COMPATIBLE -> {
                                            baseUrl = "https://api.openai.com/v1"
                                            endpointPath = "/chat/completions"
                                            modelName = "gpt-4o-mini"
                                            authMethod = AiAuthMethod.BEARER_TOKEN
                                            authHeaderName = "Authorization"
                                            responseJsonPath = "choices[0].message.content"
                                        }
                                        AiProviderKind.GEMINI_REST -> {
                                            baseUrl = "https://generativelanguage.googleapis.com/v1beta"
                                            endpointPath = ""
                                            modelName = "gemini-2.5-flash"
                                            authMethod = AiAuthMethod.API_KEY_HEADER
                                            authHeaderName = "x-goog-api-key"
                                            responseJsonPath = "candidates[0].content.parts[0].text"
                                        }
                                        AiProviderKind.ANTHROPIC_CLAUDE -> {
                                            baseUrl = "https://api.anthropic.com"
                                            endpointPath = "/v1/messages"
                                            modelName = "claude-sonnet-4-20250514"
                                            authMethod = AiAuthMethod.API_KEY_HEADER
                                            authHeaderName = "x-api-key"
                                            responseJsonPath = "content[0].text"
                                        }
                                        AiProviderKind.DEEPSEEK -> {
                                            baseUrl = "https://api.deepseek.com/v1"
                                            endpointPath = "/chat/completions"
                                            modelName = "deepseek-chat"
                                            authMethod = AiAuthMethod.BEARER_TOKEN
                                            authHeaderName = "Authorization"
                                            responseJsonPath = "choices[0].message.content"
                                        }
                                        AiProviderKind.LOCAL_LLM -> {
                                            baseUrl = "local://litert-lm"
                                            endpointPath = ""
                                            modelName = "gemma-local"
                                            authMethod = AiAuthMethod.NONE
                                            authHeaderName = ""
                                            responseJsonPath = ""
                                        }
                                        AiProviderKind.CUSTOM_REST -> {
                                            baseUrl = "https://your-gateway.example.com"
                                            endpointPath = "/v1/generate"
                                            modelName = "custom-model"
                                            responseJsonPath = "choices[0].message.content"
                                        }
                                        AiProviderKind.FIREBASE_GEMINI -> {
                                            baseUrl = "https://firebase.google.com"
                                            endpointPath = ""
                                            modelName = "gemini-4-hydrogen"
                                            authMethod = AiAuthMethod.FIREBASE_APP_CHECK
                                            responseJsonPath = ""
                                        }
                                    }
                                }
                            },
                            label = { Text(k.label) },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        )
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Provider Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("provider_name_input")
                )
                OutlinedTextField(
                    value = modelName,
                    onValueChange = { modelName = it },
                    label = { Text("Model ID") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("provider_model_input")
                )

                if (kind != AiProviderKind.FIREBASE_GEMINI && kind != AiProviderKind.LOCAL_LLM) {
                    OutlinedTextField(
                        value = baseUrl,
                        onValueChange = { baseUrl = it },
                        label = { Text("HTTPS Base URL") },
                        isError = !urlValid,
                        supportingText = if (!urlValid) {
                            { Text("Use https:// (or localhost for local test gateways)") }
                        } else null,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("provider_url_input")
                    )
                    OutlinedTextField(
                        value = endpointPath,
                        onValueChange = { endpointPath = it },
                        label = { Text("Endpoint Path (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("Authentication", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AiAuthMethod.entries.forEach { m ->
                            FilterChip(
                                selected = authMethod == m,
                                onClick = { authMethod = m },
                                label = { Text(m.label) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            )
                        }
                    }
                    if (authMethod != AiAuthMethod.NONE) {
                        OutlinedTextField(
                            value = authHeaderName,
                            onValueChange = { authHeaderName = it },
                            label = { Text("Header / Query Key") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = secret,
                            onValueChange = { secret = it },
                            label = { Text(if (initial == null || initial.id == 0L) "API Key / Token" else "New API Key (blank = keep existing)") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                if (kind == AiProviderKind.CUSTOM_REST) {
                    OutlinedTextField(value = customHeaders, onValueChange = { customHeaders = it }, label = { Text("Custom Headers JSON") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = requestTemplate, onValueChange = { requestTemplate = it }, label = { Text("Request JSON Template ({{model}}, {{prompt}}, {{system}})") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = responseJsonPath, onValueChange = { responseJsonPath = it }, label = { Text("Response JSON Path") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(value = timeoutSec, onValueChange = { timeoutSec = it }, label = { Text("Timeout (s)") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = temperatureInput, onValueChange = { temperatureInput = it }, label = { Text("Temp (0–2)") }, singleLine = true, modifier = Modifier.weight(1f).testTag("provider_temperature_input"))
                    OutlinedTextField(value = maxTokens, onValueChange = { maxTokens = it }, label = { Text("Max Tokens") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = dailyLimit, onValueChange = { dailyLimit = it }, label = { Text("Daily Cap") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Enabled")
                    Switch(checked = enabled, onCheckedChange = { enabled = it })
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Set as Default")
                    Switch(checked = isDefault, onCheckedChange = { isDefault = it })
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        ProviderFormInput(
                            name = name,
                            kind = kind,
                            baseUrl = baseUrl,
                            endpointPath = endpointPath,
                            modelName = modelName,
                            authMethod = authMethod,
                            authHeaderName = authHeaderName,
                            customHeadersJson = customHeaders,
                            requestTemplate = requestTemplate,
                            responseJsonPath = responseJsonPath,
                            timeoutSeconds = timeoutSec.toIntOrNull() ?: 30,
                            temperature = temperatureInput.toFloatOrNull()?.coerceIn(0f, 2f) ?: 0.7f,
                            maxTokens = maxTokens.toIntOrNull() ?: 4096,
                            dailyLimit = dailyLimit.toIntOrNull() ?: 0,
                            enabled = enabled,
                            isDefault = isDefault,
                            secret = secret
                        )
                    )
                },
                enabled = name.isNotBlank() && modelName.isNotBlank() && urlValid,
                modifier = Modifier.testTag("save_provider_button")
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
