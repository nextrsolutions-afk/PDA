package com.example.ui.features

import android.Manifest
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Queue
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AssistChip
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.PdaAppContainer
import com.example.core.offline.CapabilityAvailability
import com.example.core.offline.LocalLlmRuntimeState
import com.example.core.offline.OfflineCapabilityInspector
import com.example.core.offline.OfflineCapabilityStatus
import com.example.core.offline.OfflineCommandResult
import com.example.core.security.SecurityScope
import com.example.data.preferences.UserPreferences
import com.example.ui.components.PdaCard
import com.example.ui.components.PdaPrimaryButton
import com.example.ui.components.PdaSecondaryButton
import com.example.ui.components.PdaSectionHeader
import com.example.ui.components.PdaStatusChip
import com.example.ui.components.PdaSwitchRow
import com.example.ui.navigation.PdaRoute
import com.example.ui.theme.LocalPdaColors
import com.example.ui.theme.PdaSpacing
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OfflineSystemScreen(
    container: PdaAppContainer,
    onNavigate: (PdaRoute) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs by container.preferencesRepository.preferencesFlow.collectAsStateWithLifecycle(UserPreferences())
    val tasks by container.productivityRepository.tasks.collectAsStateWithLifecycle(emptyList())
    val notes by container.productivityRepository.notes.collectAsStateWithLifecycle(emptyList())
    val reminders by container.productivityRepository.reminders.collectAsStateWithLifecycle(emptyList())
    val memories by container.aiAndMemoryRepository.memories.collectAsStateWithLifecycle(emptyList())
    val queuedMessages by container.aiAndMemoryRepository.queuedMessages.collectAsStateWithLifecycle(emptyList())
    val installedModels by container.aiAndMemoryRepository.localModels.collectAsStateWithLifecycle(emptyList())
    val llmSnapshot by container.localLlmManager.snapshot.collectAsStateWithLifecycle()

    val isOnline by remember(context) {
        OfflineCapabilityInspector.observeConnectivity(context)
    }.collectAsStateWithLifecycle(
        initialValue = OfflineCapabilityInspector.isInternetAvailable(context)
    )
    val deviceReport = remember {
        OfflineCapabilityInspector.inspectDeviceAiCompatibility(context)
    }
    val hasSmsPermission = remember(prefs) {
        container.deviceManager.hasPermission(Manifest.permission.SEND_SMS)
    }
    val speechAvailable = remember {
        SpeechRecognizer.isRecognitionAvailable(context)
    }

    var commandInput by remember { mutableStateOf("") }
    var commandResult by remember { mutableStateOf<OfflineCommandResult?>(null) }
    var offlineSecurityMessage by remember { mutableStateOf<String?>(null) }
    var modelActionMessage by remember { mutableStateOf<String?>(null) }
    var customModelName by remember { mutableStateOf("") }
    var customModelUrl by remember { mutableStateOf("") }
    var customExpectedSha by remember { mutableStateOf("") }
    var localTestPrompt by remember { mutableStateOf("") }
    var localTestResponse by remember { mutableStateOf<String?>(null) }

    val importModelLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val res = container.localLlmManager.importModelFromUri(uri, customExpectedSha.trim())
                modelActionMessage = res.fold(
                    onSuccess = {
                        if (it.status == "VERIFIED") {
                            "Imported & verified ${it.displayName} (SHA-256: ${it.sha256Actual.take(12)}...)."
                        } else {
                            "Imported ${it.displayName}. Local SHA-256 recorded (${it.sha256Actual.take(12)}...); source unverified until expected SHA-256 is supplied."
                        }
                    },
                    onFailure = { it.localizedMessage ?: "Failed to import model." }
                )
            }
        }
    }

    val capabilities = remember(
        isOnline,
        prefs.offlineModeEnabled,
        hasSmsPermission,
        speechAvailable,
        llmSnapshot.runtimeState,
        llmSnapshot.activeModelName
    ) {
        listOf(
            OfflineCapabilityStatus(
                name = "Tasks, Notes, Reminders & Memory",
                description = "Full Room SQLite CRUD & search on device",
                status = CapabilityAvailability.AVAILABLE_OFFLINE,
                isLocal = true
            ),
            OfflineCapabilityStatus(
                name = "Offline Command & Calculator Engine",
                description = "Deterministic rule-based commands & math evaluator (NOT an LLM)",
                status = CapabilityAvailability.AVAILABLE_OFFLINE,
                isLocal = true
            ),
            OfflineCapabilityStatus(
                name = "Offline Message Queue",
                description = "Persistent Room + WorkManager outbox with replay protection",
                status = CapabilityAvailability.AVAILABLE_OFFLINE,
                isLocal = true
            ),
            OfflineCapabilityStatus(
                name = "Direct SMS Dispatch",
                description = if (hasSmsPermission) "SMS hardware ready when pre-approved" else "Requires SEND_SMS runtime permission",
                status = if (hasSmsPermission) CapabilityAvailability.AVAILABLE_OFFLINE else CapabilityAvailability.WAITING_FOR_PERMISSION,
                isLocal = true
            ),
            OfflineCapabilityStatus(
                name = "Speech Recognition / TTS",
                description = if (speechAvailable) "Android SpeechRecognizer available (depends on offline voice pack)" else "SpeechRecognizer unavailable on device",
                status = if (speechAvailable) CapabilityAvailability.AVAILABLE_OFFLINE else CapabilityAvailability.TEMPORARILY_UNAVAILABLE,
                isLocal = true
            ),
            OfflineCapabilityStatus(
                name = "Cloud AI & Web Integrations",
                description = if (prefs.offlineModeEnabled) "Paused by dedicated Offline Mode" else if (isOnline) "Online and reachable" else "Requires internet connection",
                status = if (prefs.offlineModeEnabled) CapabilityAvailability.TEMPORARILY_UNAVAILABLE else CapabilityAvailability.AVAILABLE_ONLINE_ONLY,
                isLocal = false
            ),
            OfflineCapabilityStatus(
                name = "Local LiteRT-LM Runtime (.litertlm)",
                description = llmSnapshot.statusDetail,
                status = when (llmSnapshot.runtimeState) {
                    LocalLlmRuntimeState.LOADED_IDLE,
                    LocalLlmRuntimeState.GENERATING,
                    LocalLlmRuntimeState.INSTALLED_UNLOADED -> CapabilityAvailability.AVAILABLE_OFFLINE
                    LocalLlmRuntimeState.DISABLED,
                    LocalLlmRuntimeState.UNSUPPORTED,
                    LocalLlmRuntimeState.ERROR -> CapabilityAvailability.TEMPORARILY_UNAVAILABLE
                    LocalLlmRuntimeState.NOT_INSTALLED,
                    LocalLlmRuntimeState.DOWNLOADING,
                    LocalLlmRuntimeState.LOADING -> CapabilityAvailability.NOT_INSTALLED
                },
                isLocal = true
            )
        )
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("offline_system_screen"),
        contentPadding = PaddingValues(PdaSpacing.md),
        verticalArrangement = Arrangement.spacedBy(PdaSpacing.md)
    ) {
        item(key = "offline_mode_card") {
            PdaCard {
                PdaSectionHeader(
                    title = "Dedicated Offline System",
                    subtitle = if (prefs.offlineModeEnabled) {
                        "Offline Mode is ACTIVE — all cloud calls paused"
                    } else if (isOnline) {
                        "Online connectivity detected • Local tools always ready"
                    } else {
                        "No internet detected • PDA auto-routes to offline engine"
                    }
                )
                Spacer(modifier = Modifier.height(PdaSpacing.xs))
                PdaSwitchRow(
                    title = "Enable Dedicated Offline Mode",
                    subtitle = "Forces Assistant chat and tools to run strictly on-device (Code B protected)",
                    checked = prefs.offlineModeEnabled,
                    onCheckedChange = { enabled ->
                        if (!container.securityCenterManager.isScopeUnlockedInSession(SecurityScope.CODE_B)) {
                            offlineSecurityMessage = "Locked: Unlock Owner Code B in Security Center before changing Offline Mode."
                        } else {
                            offlineSecurityMessage = null
                            scope.launch { container.preferencesRepository.updateOfflineModeEnabled(enabled) }
                        }
                    },
                    switchTestTag = "offline_mode_master_switch"
                )
                offlineSecurityMessage?.let { lockMsg ->
                    Spacer(modifier = Modifier.height(6.dp))
                    PdaStatusChip(
                        label = lockMsg,
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    PdaSecondaryButton(
                        label = "Open Security Center",
                        icon = Icons.Rounded.Security,
                        onClick = { onNavigate(PdaRoute.SecurityCenter) },
                        modifier = Modifier.testTag("offline_open_security_center_button")
                    )
                }
                Spacer(modifier = Modifier.height(PdaSpacing.xs))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PdaPrimaryButton(
                        label = "Message Queue (${queuedMessages.size})",
                        icon = Icons.Rounded.Queue,
                        onClick = { onNavigate(PdaRoute.OfflineMessageQueue) },
                        modifier = Modifier.testTag("open_message_queue_button")
                    )
                    PdaSecondaryButton(
                        label = "Focus Mode",
                        onClick = { onNavigate(PdaRoute.FocusMode) }
                    )
                }
            }
        }

        item(key = "local_llm_manager_card") {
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
                        Icon(Icons.Rounded.Memory, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        PdaSectionHeader(
                            title = "Local LLM Manager (LiteRT-LM)",
                            subtitle = deviceReport.recommendedTier
                        )
                    }
                    val (chipBg, chipFg) = when (llmSnapshot.runtimeState) {
                        LocalLlmRuntimeState.LOADED_IDLE,
                        LocalLlmRuntimeState.GENERATING ->
                            LocalPdaColors.current.successContainer to LocalPdaColors.current.success
                        LocalLlmRuntimeState.INSTALLED_UNLOADED,
                        LocalLlmRuntimeState.LOADING,
                        LocalLlmRuntimeState.DOWNLOADING ->
                            MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
                        LocalLlmRuntimeState.ERROR,
                        LocalLlmRuntimeState.UNSUPPORTED ->
                            MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    PdaStatusChip(
                        label = llmSnapshot.runtimeState.label,
                        containerColor = chipBg,
                        contentColor = chipFg,
                        modifier = Modifier.testTag("local_llm_state_chip")
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(deviceReport.summary, style = MaterialTheme.typography.bodySmall)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = llmSnapshot.statusDetail,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Supported format: .litertlm only (.gguf is NOT supported by LiteRT-LM). Models load on demand when Local AI is ON and release RAM when turned OFF or unloaded. Zero background LLM inference.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(PdaSpacing.xs))
                PdaSwitchRow(
                    title = "Local AI Enabled",
                    subtitle = if (prefs.localAiEnabled) {
                        "ON — Selected .litertlm model loads lazily only when needed as final fallback or offline chat"
                    } else {
                        "OFF — Stops active generation and releases loaded model RAM"
                    },
                    checked = prefs.localAiEnabled,
                    onCheckedChange = { enabled ->
                        scope.launch {
                            container.localLlmManager.setLocalAiEnabled(enabled)
                            modelActionMessage = if (enabled) "Local AI enabled (on-demand load)." else "Local AI disabled and RAM released."
                        }
                    },
                    switchTestTag = "local_ai_toggle_switch"
                )
                PdaSwitchRow(
                    title = "Allow Unverified Local Models",
                    subtitle = "When OFF, only models with matching publisher SHA-256 run automatically. Turn ON only if you trust a manually imported/downloaded model.",
                    checked = prefs.allowUnverifiedLocalAi,
                    onCheckedChange = { allowed ->
                        scope.launch {
                            container.localLlmManager.setAllowUnverifiedLocalAi(allowed)
                            modelActionMessage = if (allowed) {
                                "Unverified local models allowed by owner."
                            } else {
                                "Strict SHA-256 verification required for local execution."
                            }
                        }
                    },
                    switchTestTag = "local_ai_allow_unverified_switch"
                )

                if (llmSnapshot.runtimeState == LocalLlmRuntimeState.DOWNLOADING) {
                    Spacer(modifier = Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { (llmSnapshot.downloadState.progressPercent / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = llmSnapshot.downloadState.statusMessage,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = {
                                container.localLlmManager.cancelActiveDownload()
                                modelActionMessage = "Download paused — partial file kept for resume."
                            },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("cancel_local_model_download_button")
                        ) {
                            Text("Cancel")
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { importModelLauncher.launch(arrayOf("*/*")) },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("import_litertlm_button")
                    ) {
                        Icon(Icons.Rounded.FolderOpen, contentDescription = null)
                        Text(" Import .litertlm")
                    }
                    if (llmSnapshot.runtimeState == LocalLlmRuntimeState.LOADED_IDLE ||
                        llmSnapshot.runtimeState == LocalLlmRuntimeState.GENERATING
                    ) {
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    container.localLlmManager.unloadModel("Manually unloaded from RAM.")
                                    modelActionMessage = "Released local model memory."
                                }
                            },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("unload_local_model_button")
                        ) {
                            Text("Release RAM")
                        }
                    }
                }

                modelActionMessage?.let { msg ->
                    Spacer(modifier = Modifier.height(8.dp))
                    PdaStatusChip(
                        label = msg,
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }

                if (installedModels.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(PdaSpacing.sm))
                    Text("Installed Local Models", style = MaterialTheme.typography.titleSmall)
                    Spacer(modifier = Modifier.height(6.dp))
                    installedModels.forEach { model ->
                        val sizeMb = model.sizeBytes / (1024L * 1024L)
                        PdaCard(
                            containerColor = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.padding(bottom = 8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(model.displayName, style = MaterialTheme.typography.titleSmall)
                                    val statusText = when (model.status) {
                                        "VERIFIED" -> "SHA-256 Verified"
                                        "LOCAL_HASH_ONLY" -> "SHA-256 Recorded (Unverified Source)"
                                        else -> model.status
                                    }
                                    Text(
                                        "${model.format.uppercase()} • ${sizeMb} MB • $statusText",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (model.sha256Actual.isNotBlank()) {
                                        Text(
                                            "SHA-256: ${model.sha256Actual.take(16)}...",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = {
                                        scope.launch {
                                            container.localLlmManager.deleteInstalledModel(model)
                                            modelActionMessage = "Deleted ${model.displayName}."
                                        }
                                    },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete model")
                                }
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            container.localLlmManager.selectInstalledModel(model)
                                            modelActionMessage = "Selected ${model.displayName}."
                                        }
                                    },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(
                                        if (model.isSelected) Icons.Rounded.CheckCircle else Icons.Rounded.AutoAwesome,
                                        contentDescription = null
                                    )
                                    Text(if (model.isSelected) " Selected" else " Select")
                                }
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            val hasExpected = customExpectedSha.trim().isNotBlank() ||
                                                model.sha256Expected.trim().isNotBlank()
                                            val res = container.localLlmManager.verifyInstalledModel(model, customExpectedSha)
                                            modelActionMessage = res.fold(
                                                onSuccess = {
                                                    if (hasExpected) {
                                                        "Verified trusted SHA-256: ${it.take(16)}..."
                                                    } else {
                                                        "Local SHA-256 recorded (${it.take(16)}...) — no expected publisher SHA-256 supplied, source unverified."
                                                    }
                                                },
                                                onFailure = { it.localizedMessage ?: "Verification failed." }
                                            )
                                        }
                                    },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(Icons.Rounded.VerifiedUser, contentDescription = null)
                                    Text(" Verify")
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(PdaSpacing.sm))
                Text("Curated .litertlm Models (Manual Download Only)", style = MaterialTheme.typography.titleSmall)
                Spacer(modifier = Modifier.height(6.dp))
                container.localLlmManager.curatedModels.forEach { spec ->
                    val compatible = deviceReport.isArm64 &&
                        deviceReport.totalRamMb >= spec.minRamMb &&
                        deviceReport.availableStorageMb >= spec.minStorageMb
                    PdaCard(
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.padding(bottom = 8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(spec.displayName, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            PdaStatusChip(
                                label = "${spec.approximateSizeMb} MB",
                                containerColor = if (compatible) LocalPdaColors.current.successContainer else MaterialTheme.colorScheme.errorContainer,
                                contentColor = if (compatible) LocalPdaColors.current.success else MaterialTheme.colorScheme.error
                            )
                        }
                        Text(spec.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            "Requires ${spec.minRamMb} MB RAM & ${spec.minStorageMb} MB free storage" +
                                if (spec.expectedSha256.isBlank()) " • Expected publisher SHA-256 not bundled (supply below or verify manually)" else "",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        val partialBytes = remember(spec.id, llmSnapshot.runtimeState, llmSnapshot.downloadState.bytesDownloaded) {
                            container.localLlmManager.partialDownloadedBytes(spec.id, spec.downloadUrl)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PdaSecondaryButton(
                                label = if (partialBytes > 0L) "Resume (${partialBytes / (1024 * 1024)} MB)" else "Download Model",
                                icon = Icons.Rounded.CloudDownload,
                                enabled = llmSnapshot.runtimeState != LocalLlmRuntimeState.DOWNLOADING,
                                onClick = {
                                    scope.launch {
                                        val res = container.localLlmManager.downloadModelManually(
                                            modelId = spec.id,
                                            displayName = spec.displayName,
                                            url = spec.downloadUrl,
                                            expectedSha256 = spec.expectedSha256
                                        )
                                        modelActionMessage = res.fold(
                                            onSuccess = { "Installed ${it.displayName} (${it.status})." },
                                            onFailure = { it.localizedMessage ?: "Download failed." }
                                        )
                                    }
                                },
                                modifier = Modifier.testTag("download_${spec.id}_button")
                            )
                            TextButton(
                                onClick = {
                                    container.deviceManager.openExternalUrl(spec.downloadUrl)
                                },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Text("Open URL")
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
                Text("Custom .litertlm URL & Optional SHA-256", style = MaterialTheme.typography.titleSmall)
                Spacer(modifier = Modifier.height(4.dp))
                OutlinedTextField(
                    value = customModelName,
                    onValueChange = { customModelName = it },
                    label = { Text("Display Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(4.dp))
                OutlinedTextField(
                    value = customModelUrl,
                    onValueChange = { customModelUrl = it },
                    label = { Text("Direct HTTPS .litertlm URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(4.dp))
                OutlinedTextField(
                    value = customExpectedSha,
                    onValueChange = { customExpectedSha = it },
                    label = { Text("Expected SHA-256 (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(6.dp))
                PdaSecondaryButton(
                    label = "Download Custom .litertlm",
                    enabled = customModelUrl.isNotBlank() && llmSnapshot.runtimeState != LocalLlmRuntimeState.DOWNLOADING,
                    onClick = {
                        scope.launch {
                            val name = customModelName.trim().ifBlank { "Custom LiteRT-LM" }
                            val res = container.localLlmManager.downloadModelManually(
                                modelId = "custom_${System.currentTimeMillis()}",
                                displayName = name,
                                url = customModelUrl.trim(),
                                expectedSha256 = customExpectedSha.trim()
                            )
                            modelActionMessage = res.fold(
                                onSuccess = { "Installed ${it.displayName}." },
                                onFailure = { it.localizedMessage ?: "Custom download failed." }
                            )
                        }
                    }
                )

                Spacer(modifier = Modifier.height(PdaSpacing.sm))
                Text("Test Local LLM Prompt (On-Demand)", style = MaterialTheme.typography.titleSmall)
                Spacer(modifier = Modifier.height(4.dp))
                OutlinedTextField(
                    value = localTestPrompt,
                    onValueChange = { localTestPrompt = it },
                    label = { Text("Prompt for selected .litertlm model") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("local_llm_test_prompt_input")
                )
                Spacer(modifier = Modifier.height(6.dp))
                PdaPrimaryButton(
                    label = "Run Local LLM",
                    icon = Icons.Rounded.AutoAwesome,
                    enabled = localTestPrompt.isNotBlank() && llmSnapshot.runtimeState != LocalLlmRuntimeState.GENERATING,
                    onClick = {
                        scope.launch {
                            val res = container.localLlmManager.generateText(
                                systemPrompt = "You are PDA's offline local assistant. Be concise.",
                                userPrompt = localTestPrompt
                            )
                            localTestResponse = res.fold(
                                onSuccess = { it },
                                onFailure = { "Error: ${it.localizedMessage ?: "Local generation failed."}" }
                            )
                        }
                    },
                    modifier = Modifier.testTag("run_local_llm_button")
                )
                localTestResponse?.let { reply ->
                    Spacer(modifier = Modifier.height(6.dp))
                    PdaCard(containerColor = MaterialTheme.colorScheme.surface) {
                        Text(reply, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        item(key = "offline_command_card") {
            PdaCard {
                PdaSectionHeader(
                    title = "Deterministic Offline Command Runner",
                    subtitle = "Rule-based local command parser (instant, zero RAM, NOT an LLM)"
                )
                Spacer(modifier = Modifier.height(PdaSpacing.xs))
                OutlinedTextField(
                    value = commandInput,
                    onValueChange = { commandInput = it },
                    label = { Text("Enter offline command") },
                    placeholder = { Text("e.g. Create a task for tomorrow to buy groceries") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("offline_command_input")
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Supports tasks, notes, reminders, memory, math, search, and queue",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    PdaPrimaryButton(
                        label = "Run",
                        icon = Icons.Rounded.PlayArrow,
                        enabled = commandInput.isNotBlank(),
                        onClick = {
                            scope.launch {
                                commandResult = container.offlineCommandProcessor.process(commandInput)
                            }
                        },
                        modifier = Modifier.testTag("run_offline_command_button")
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        "Show my pending tasks",
                        "Naya kaam kal ke liye: Review bills",
                        "Note likho: Quick backup done",
                        "What do you remember?",
                        "Calculate (1250 * 4) + 300",
                        "Search local project",
                        "Prepare a message to Ali saying I will call tomorrow"
                    ).forEach { sample ->
                        AssistChip(
                            onClick = {
                                commandInput = sample
                                scope.launch {
                                    commandResult = container.offlineCommandProcessor.process(sample)
                                }
                            },
                            label = { Text(sample) },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        )
                    }
                }
                commandResult?.let { res ->
                    Spacer(modifier = Modifier.height(PdaSpacing.sm))
                    PdaCard(containerColor = MaterialTheme.colorScheme.surface) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(Icons.Rounded.Terminal, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Text(res.title, style = MaterialTheme.typography.titleSmall)
                            }
                            PdaStatusChip(
                                label = res.category,
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(res.reply, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        item(key = "local_snapshot_card") {
            PdaCard {
                PdaSectionHeader(
                    title = "Local On-Device Records",
                    subtitle = "Stored locally in Room SQLite and available 24/7 offline"
                )
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AssistChip(
                        onClick = { onNavigate(PdaRoute.Tasks) },
                        label = { Text("${tasks.count { !it.isCompleted }} Pending Tasks") },
                        modifier = Modifier.minimumInteractiveComponentSize()
                    )
                    AssistChip(
                        onClick = { onNavigate(PdaRoute.Notes) },
                        label = { Text("${notes.size} Notes") },
                        modifier = Modifier.minimumInteractiveComponentSize()
                    )
                    AssistChip(
                        onClick = { onNavigate(PdaRoute.Reminders) },
                        label = { Text("${reminders.size} Reminders") },
                        modifier = Modifier.minimumInteractiveComponentSize()
                    )
                    AssistChip(
                        onClick = { onNavigate(PdaRoute.Memory) },
                        label = { Text("${memories.size} Memories") },
                        modifier = Modifier.minimumInteractiveComponentSize()
                    )
                }
            }
        }

        item(key = "capability_matrix_card") {
            PdaCard {
                PdaSectionHeader(
                    title = "Offline Capability Matrix",
                    subtitle = "Explicit availability status for every PDA subsystem"
                )
                Spacer(modifier = Modifier.height(PdaSpacing.xs))
                capabilities.forEach { cap ->
                    val (bg, fg) = when (cap.status) {
                        CapabilityAvailability.AVAILABLE_OFFLINE ->
                            LocalPdaColors.current.successContainer to LocalPdaColors.current.success
                        CapabilityAvailability.AVAILABLE_ONLINE_ONLY ->
                            MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
                        CapabilityAvailability.WAITING_FOR_PERMISSION, CapabilityAvailability.WAITING_FOR_AUTH ->
                            LocalPdaColors.current.warningContainer to MaterialTheme.colorScheme.onSurface
                        CapabilityAvailability.NOT_INSTALLED, CapabilityAvailability.TEMPORARILY_UNAVAILABLE ->
                            MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(cap.name, style = MaterialTheme.typography.titleSmall)
                            Text(cap.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        PdaStatusChip(label = cap.status.label, containerColor = bg, contentColor = fg)
                    }
                }
            }
        }
    }
}
