package com.example.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.ai.DiscoveredModelInfo
import com.example.core.ai.ModelCapability
import com.example.data.local.entity.AiAuthMethod
import com.example.data.local.entity.AiProviderConfigEntity
import com.example.data.local.entity.AiProviderKind
import com.example.ui.components.PdaStatusChip
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalPdaColors
import com.example.ui.theme.PdaSpacing

internal data class ProviderFormInput(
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

private enum class ModelCatalogFilter(val label: String) {
    CHAT_READY("Chat Ready"),
    ALL("All"),
    VISION("Vision"),
    REASONING("Reasoning")
}

private enum class ModelCatalogSort(val label: String) {
    RECOMMENDED("Recommended"),
    NAME_ASC("Name A-Z")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ModelCatalogPickerDialog(
    provider: AiProviderConfigEntity,
    models: List<DiscoveredModelInfo>,
    onSelectModel: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(ModelCatalogFilter.CHAT_READY) }
    var sort by remember { mutableStateOf(ModelCatalogSort.RECOMMENDED) }
    var manualModelInput by remember(provider.modelName) { mutableStateOf(provider.modelName) }

    val filteredModels = remember(models, searchQuery, filter, sort) {
        val q = searchQuery.trim().lowercase()
        val base = models.filter { item ->
            val matchesQuery = q.isEmpty() ||
                item.id.lowercase().contains(q) ||
                item.displayName.lowercase().contains(q) ||
                item.family.lowercase().contains(q)
            val matchesFilter = when (filter) {
                ModelCatalogFilter.ALL -> true
                ModelCatalogFilter.CHAT_READY -> item.isChatRecommended
                ModelCatalogFilter.VISION -> ModelCapability.VISION in item.capabilities
                ModelCatalogFilter.REASONING -> ModelCapability.REASONING in item.capabilities
            }
            matchesQuery && matchesFilter
        }
        when (sort) {
            ModelCatalogSort.RECOMMENDED -> base.sortedWith(
                compareByDescending<DiscoveredModelInfo> { it.isChatRecommended }
                    .thenByDescending { ModelCapability.REASONING in it.capabilities }
                    .thenBy { it.id }
            )
            ModelCatalogSort.NAME_ASC -> base.sortedBy { it.id.lowercase() }
        }
    }

    val isManualInCatalog = models.any { it.id == manualModelInput.trim() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("${provider.name} Models (${models.size})")
                Text(
                    text = "Full discovered catalog — search, filter by capability, or enter a manual ID",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("model_catalog_dialog_${provider.id}"),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    label = { Text("Search all ${models.size} models") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("model_catalog_search_${provider.id}")
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    ModelCatalogFilter.entries.forEach { option ->
                        FilterChip(
                            selected = filter == option,
                            onClick = { filter = option },
                            label = { Text(option.label) },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        )
                    }
                    FilterChip(
                        selected = sort == ModelCatalogSort.NAME_ASC,
                        onClick = {
                            sort = if (sort == ModelCatalogSort.RECOMMENDED) ModelCatalogSort.NAME_ASC else ModelCatalogSort.RECOMMENDED
                        },
                        leadingIcon = { Icon(Icons.Rounded.SwapVert, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text(sort.label) },
                        modifier = Modifier.minimumInteractiveComponentSize()
                    )
                }

                Text(
                    text = "Showing ${filteredModels.size} of ${models.size} discovered model(s)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(items = filteredModels, key = { it.id }) { item ->
                        val isSelected = provider.modelName == item.id
                        Surface(
                            onClick = { onSelectModel(item.id) },
                            shape = MaterialTheme.shapes.small,
                            color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(
                                1.dp,
                                if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("catalog_model_item_${item.id}")
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.displayName,
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = item.id,
                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    if (isSelected) {
                                        Icon(Icons.Rounded.Check, contentDescription = "Selected model")
                                    }
                                }
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    item.capabilities.forEach { cap ->
                                        PdaStatusChip(
                                            label = cap.label,
                                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                                        )
                                    }
                                    if (item.inputTokenLimit != null) {
                                        PdaStatusChip(
                                            label = "Ctx ${item.inputTokenLimit / 1000}k",
                                            containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    if (!item.isChatRecommended) {
                                        PdaStatusChip(
                                            label = "Non-Chat",
                                            containerColor = MaterialTheme.colorScheme.errorContainer,
                                            contentColor = MaterialTheme.colorScheme.onErrorContainer
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = manualModelInput,
                        onValueChange = { manualModelInput = it },
                        label = {
                            Text(if (isManualInCatalog) "Verified Model ID" else "Manual / Unverified Model ID")
                        },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = { onSelectModel(manualModelInput.trim()) },
                        enabled = manualModelInput.isNotBlank(),
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Text("Use")
                    }
                }
                if (manualModelInput.isNotBlank() && !isManualInCatalog) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            Icons.Rounded.WarningAmber,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = LocalPdaColors.current.warning
                        )
                        Text(
                            text = "Manual entry: not in the discovered catalog for ${provider.name}.",
                            style = MaterialTheme.typography.labelSmall,
                            color = LocalPdaColors.current.warning
                        )
                    }
                } else if (manualModelInput.isNotBlank() && isManualInCatalog) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Verified,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = LocalPdaColors.current.success
                        )
                        Text(
                            text = "Verified against ${provider.name} catalog.",
                            style = MaterialTheme.typography.labelSmall,
                            color = LocalPdaColors.current.success
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ProviderEditorDialog(
    initial: AiProviderConfigEntity?,
    discoveredForInitial: List<DiscoveredModelInfo> = emptyList(),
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

    val modelInCatalog = discoveredForInitial.isNotEmpty() && discoveredForInitial.any { it.id == modelName.trim() }
    val showUnverifiedHint = discoveredForInitial.isNotEmpty() && !modelInCatalog && modelName.isNotBlank()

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
                    AiProviderKind.entries
                        .filter { it != AiProviderKind.FIREBASE_GEMINI || kind == AiProviderKind.FIREBASE_GEMINI }
                        .forEach { k ->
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
                                            modelName = "gemini-4-hydrogen"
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
                                            modelName = "qwen2_5_1_5b_litertlm"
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
                    supportingText = if (showUnverifiedHint) {
                        { Text("Manual / unverified model ID (not in last discovered catalog)") }
                    } else null,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("provider_model_input")
                )
                if (kind == AiProviderKind.GEMINI_REST || kind == AiProviderKind.FIREBASE_GEMINI) {
                    Text(
                        text = if (kind == AiProviderKind.FIREBASE_GEMINI) {
                            "Legacy Firebase AI rows now use Google AI Studio Gemini REST. Switch to Gemini REST or add an API key."
                        } else {
                            "Gemini REST uses your Google AI Studio API key"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("gemini-4-hydrogen", "gemini-3.5-flash-lite").forEach { suggested ->
                            FilterChip(
                                selected = modelName.trim() == suggested,
                                onClick = { modelName = suggested },
                                label = { Text(suggested) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            )
                        }
                    }
                }

                if (kind == AiProviderKind.FIREBASE_GEMINI) {
                    OutlinedTextField(
                        value = secret,
                        onValueChange = { secret = it },
                        label = { Text("Gemini REST API Key (migrates auth to Keystore)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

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
                            label = {
                                Text(
                                    if (initial == null || initial.id == 0L) "API Key / Token"
                                    else "New API Key (blank = keep existing)"
                                )
                            },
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
