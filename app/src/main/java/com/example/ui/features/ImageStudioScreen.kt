package com.example.ui.features

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.PdaAppContainer
import com.example.core.ai.ImageGenerationRequest
import com.example.core.ai.ImageStudioProviderKind
import com.example.data.local.entity.GeneratedImageEntity
import com.example.data.preferences.UserPreferences
import com.example.ui.components.PdaCard
import com.example.ui.components.PdaEmptyState
import com.example.ui.components.PdaPrimaryButton
import com.example.ui.components.PdaSearchField
import com.example.ui.components.PdaSecondaryButton
import com.example.ui.components.PdaSectionHeader
import com.example.ui.components.PdaStatusChip
import com.example.ui.theme.LocalPdaColors
import com.example.ui.theme.PdaSpacing
import kotlinx.coroutines.launch
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ImageStudioScreen(
    container: PdaAppContainer,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val prefs by container.preferencesRepository.preferencesFlow.collectAsStateWithLifecycle(UserPreferences())
    val gallery by container.aiAndMemoryRepository.generatedImages.collectAsStateWithLifecycle(emptyList())
    val studio = container.imageStudioService

    var promptInput by remember { mutableStateOf("") }
    var sizeChoice by remember { mutableStateOf("1024x1024") }
    var searchQuery by remember { mutableStateOf("") }
    var isGenerating by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var showConfigDialog by remember { mutableStateOf(false) }
    var previewImage by remember { mutableStateOf<GeneratedImageEntity?>(null) }
    var consentVisionTarget by remember { mutableStateOf<GeneratedImageEntity?>(null) }
    var isAnalyzingVision by remember { mutableStateOf(false) }

    val configuredKind = runCatching { ImageStudioProviderKind.valueOf(prefs.imageProviderKind) }
        .getOrDefault(ImageStudioProviderKind.OPENAI_IMAGES)
    val hasKey = remember(statusMessage, showConfigDialog) { studio.hasIsolatedApiKey() }

    val filtered = remember(gallery, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) gallery
        else gallery.filter {
            it.prompt.contains(q, true) || it.modelName.contains(q, true) || it.visionAnalysis.contains(q, true)
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("image_studio_screen"),
        contentPadding = PaddingValues(PdaSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(PdaSpacing.sm)
    ) {
        item(key = "image_studio_header") {
            PdaCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Rounded.Image, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        PdaSectionHeader(
                            title = "AI Image Studio (Isolated)",
                            subtitle = "${configuredKind.label} • Model: ${prefs.imageModelName} • Separate API config from chat"
                        )
                    }
                    PdaStatusChip(
                        label = if (hasKey) "Key Set" else "Key Missing",
                        containerColor = if (hasKey) LocalPdaColors.current.successContainer else LocalPdaColors.current.warningContainer,
                        contentColor = if (hasKey) LocalPdaColors.current.success else MaterialTheme.colorScheme.onSurface
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                PdaSecondaryButton(
                    label = "Configure Isolated Image API (${studio.maskedIsolatedApiKey()})",
                    icon = Icons.Rounded.Key,
                    onClick = { showConfigDialog = true },
                    modifier = Modifier.testTag("configure_image_api_button")
                )
            }
        }

        item(key = "image_generator_form") {
            PdaCard {
                PdaSectionHeader(
                    title = "Generate Image",
                    subtitle = "Generates locally saved assets via your configured Image Studio provider"
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = promptInput,
                    onValueChange = { promptInput = it },
                    label = { Text("Image Prompt") },
                    placeholder = { Text("e.g. Clean minimalist study desk with warm ambient lamp") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth().testTag("image_prompt_input")
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text("Resolution / Size", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("1024x1024", "1024x1536", "1536x1024").forEach { sz ->
                        FilterChip(
                            selected = sizeChoice == sz,
                            onClick = { sizeChoice = sz },
                            label = { Text(sz) },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        )
                    }
                }
                if (isGenerating) {
                    Spacer(modifier = Modifier.height(8.dp))
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                Spacer(modifier = Modifier.height(8.dp))
                PdaPrimaryButton(
                    label = if (isGenerating) "Generating..." else "Generate Image",
                    icon = Icons.Rounded.AutoAwesome,
                    enabled = !isGenerating && promptInput.isNotBlank(),
                    onClick = {
                        scope.launch {
                            isGenerating = true
                            statusMessage = null
                            val res = studio.generateImage(
                                ImageGenerationRequest(
                                    prompt = promptInput,
                                    size = sizeChoice
                                )
                            )
                            isGenerating = false
                            statusMessage = res.fold(
                                onSuccess = {
                                    promptInput = ""
                                    "Saved generated image locally (${it.modelName})."
                                },
                                onFailure = { it.localizedMessage ?: "Image generation failed." }
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("generate_image_button")
                )
                statusMessage?.let { msg ->
                    Spacer(modifier = Modifier.height(8.dp))
                    PdaStatusChip(
                        label = msg,
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
        }

        item(key = "gallery_search") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PdaSectionHeader(
                    title = "Local Image History (${gallery.size})",
                    subtitle = "Stored privately inside PDA app storage"
                )
                if (gallery.isNotEmpty()) {
                    PdaSearchField(
                        query = searchQuery,
                        onQueryChange = { searchQuery = it },
                        placeholder = "Search image prompts or models...",
                        testTag = "image_gallery_search_input"
                    )
                }
            }
        }

        if (filtered.isEmpty()) {
            item(key = "gallery_empty") {
                PdaEmptyState(
                    icon = Icons.Rounded.Image,
                    title = if (gallery.isEmpty()) "No generated images yet" else "No matching images",
                    description = if (gallery.isEmpty()) {
                        "Configure an isolated Image Studio API key and generate an image above."
                    } else {
                        "No saved image matches this search. Clear the search to see your full image history."
                    }
                )
            }
        } else {
            items(items = filtered, key = { it.id }) { item ->
                val dateLabel = Instant.ofEpochMilli(item.createdAtMillis)
                    .atZone(ZoneId.systemDefault())
                    .format(DateTimeFormatter.ofPattern("MMM d, HH:mm"))
                PdaCard(onClick = { previewImage = item }) {
                    AsyncImage(
                        model = File(item.localFilePath),
                        contentDescription = item.prompt,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(160.dp)
                            .clip(MaterialTheme.shapes.small)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(item.prompt, style = MaterialTheme.typography.titleSmall)
                    Text(
                        "${item.modelName} • ${item.width}x${item.height} • $dateLabel",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (item.visionAnalysis.isNotBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            "Vision: ${item.visionAnalysis}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            enabled = !isAnalyzingVision,
                            onClick = { consentVisionTarget = item },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Rounded.Visibility, contentDescription = null)
                            Text(" Vision Analysis")
                        }
                        IconButton(
                            onClick = {
                                scope.launch {
                                    studio.deleteImage(item)
                                    statusMessage = "Deleted generated image."
                                }
                            },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete image", tint = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }

    if (showConfigDialog) {
        var selectedKind by remember { mutableStateOf(configuredKind) }
        var baseUrl by remember { mutableStateOf(prefs.imageBaseUrl) }
        var modelName by remember { mutableStateOf(prefs.imageModelName) }
        var apiKeyInput by remember { mutableStateOf("") }
        var err by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { showConfigDialog = false },
            title = { Text("Isolated Image Studio API") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Stored in its own Keystore slot, completely isolated from Chat/Reasoning API providers.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ImageStudioProviderKind.entries.forEach { k ->
                            FilterChip(
                                selected = selectedKind == k,
                                onClick = {
                                    selectedKind = k
                                    baseUrl = k.defaultBaseUrl
                                    modelName = k.defaultModel
                                },
                                label = { Text(k.label) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            )
                        }
                    }
                    OutlinedTextField(
                        value = baseUrl,
                        onValueChange = { baseUrl = it },
                        label = { Text("HTTPS Base URL") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = modelName,
                        onValueChange = { modelName = it },
                        label = { Text("Image Model Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = apiKeyInput,
                        onValueChange = { apiKeyInput = it },
                        label = { Text(if (hasKey) "Replace API Key (leave blank to keep)" else "Image API Key") },
                        supportingText = if (!hasKey) {
                            { Text("An API key is required before Image Studio can generate or analyze images.") }
                        } else {
                            null
                        },
                        isError = !hasKey && apiKeyInput.isBlank(),
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("image_studio_api_key_input")
                    )
                    err?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                Button(
                    enabled = hasKey || apiKeyInput.isNotBlank(),
                    onClick = {
                        scope.launch {
                            val res = studio.saveConfig(selectedKind, baseUrl, modelName)
                            if (res.isFailure) {
                                err = res.exceptionOrNull()?.message
                                return@launch
                            }
                            if (apiKeyInput.isNotBlank()) {
                                studio.saveIsolatedApiKey(apiKeyInput)
                            }
                            statusMessage = "Updated isolated Image Studio configuration."
                            showConfigDialog = false
                        }
                    },
                    modifier = Modifier.testTag("save_image_api_button")
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showConfigDialog = false }) { Text("Cancel") } }
        )
    }

    consentVisionTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { consentVisionTarget = null },
            title = { Text("Upload for Vision Analysis?") },
            text = {
                Text(
                    "Do you consent to uploading this local image to ${configuredKind.label} for Vision description? No upload occurs without confirmation.",
                    style = MaterialTheme.typography.bodySmall
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        consentVisionTarget = null
                        scope.launch {
                            isAnalyzingVision = true
                            val res = studio.analyzeImageWithConsent(target, userConsentedUpload = true)
                            isAnalyzingVision = false
                            statusMessage = res.fold(
                                onSuccess = { "Vision analysis saved." },
                                onFailure = { it.localizedMessage ?: "Vision analysis failed." }
                            )
                        }
                    },
                    modifier = Modifier.testTag("confirm_vision_consent_button")
                ) { Text("Consent & Analyze") }
            },
            dismissButton = { TextButton(onClick = { consentVisionTarget = null }) { Text("Cancel") } }
        )
    }

    previewImage?.let { img ->
        AlertDialog(
            onDismissRequest = { previewImage = null },
            title = { Text("Image Details") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AsyncImage(
                        model = File(img.localFilePath),
                        contentDescription = img.prompt,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(260.dp)
                            .clip(MaterialTheme.shapes.small)
                    )
                    Text(img.prompt, style = MaterialTheme.typography.bodySmall)
                    Text("${img.providerKind} • ${img.modelName}", style = MaterialTheme.typography.labelSmall)
                    if (img.visionAnalysis.isNotBlank()) {
                        Text("Vision: ${img.visionAnalysis}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { previewImage = null }) { Text("Close") }
            }
        )
    }
}
