package com.example.ui.features

import android.Manifest
import android.speech.SpeechRecognizer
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
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Queue
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import com.example.core.offline.OfflineCapabilityInspector
import com.example.core.offline.OfflineCapabilityStatus
import com.example.core.offline.OfflineCommandResult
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
    var modelActionMessage by remember { mutableStateOf<String?>(null) }

    val capabilities = remember(isOnline, prefs.offlineModeEnabled, hasSmsPermission, speechAvailable, prefs.selectedLocalAiModelId) {
        listOf(
            OfflineCapabilityStatus(
                name = "Tasks, Notes, Reminders & Memory",
                description = "Full Room SQLite CRUD & search on device",
                status = CapabilityAvailability.AVAILABLE_OFFLINE,
                isLocal = true
            ),
            OfflineCapabilityStatus(
                name = "Offline Command & Calculator Engine",
                description = "Deterministic rule-based commands & math evaluator",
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
                name = "Optional On-Device LLM Runtime",
                description = if (prefs.selectedLocalAiModelId.isBlank()) "No model downloaded (optional)" else "Selected profile: ${prefs.selectedLocalAiModelId}",
                status = if (prefs.selectedLocalAiModelId.isBlank()) CapabilityAvailability.NOT_INSTALLED else CapabilityAvailability.AVAILABLE_OFFLINE,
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
                    subtitle = "Forces Assistant chat and tools to run strictly on-device",
                    checked = prefs.offlineModeEnabled,
                    onCheckedChange = { enabled ->
                        scope.launch { container.preferencesRepository.updateOfflineModeEnabled(enabled) }
                    },
                    switchTestTag = "offline_mode_master_switch"
                )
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

        item(key = "offline_command_card") {
            PdaCard {
                PdaSectionHeader(
                    title = "Offline Command Runner",
                    subtitle = "Runs deterministically without internet or a local LLM"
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

        item(key = "local_ai_catalog_card") {
            PdaCard {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Rounded.Memory, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    PdaSectionHeader(
                        title = "Optional On-Device AI Check",
                        subtitle = deviceReport.recommendedTier,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(deviceReport.summary, style = MaterialTheme.typography.bodySmall)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Runtime note: This personal APK keeps size light by not bundling a native .gguf LLM engine. Selecting a profile records device compatibility and opens the model download page; deterministic offline commands above execute immediately without downloading a model.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                modelActionMessage?.let { msg ->
                    Spacer(modifier = Modifier.height(6.dp))
                    PdaStatusChip(
                        label = msg,
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
                Spacer(modifier = Modifier.height(PdaSpacing.sm))
                deviceReport.modelCatalog.forEach { opt ->
                    val isSelected = prefs.selectedLocalAiModelId == opt.id
                    PdaCard(
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.padding(bottom = 8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(opt.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            PdaStatusChip(
                                label = "${opt.sizeMb} MB",
                                containerColor = if (opt.compatible) LocalPdaColors.current.successContainer else MaterialTheme.colorScheme.errorContainer,
                                contentColor = if (opt.compatible) LocalPdaColors.current.success else MaterialTheme.colorScheme.error
                            )
                        }
                        Text(opt.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(opt.compatibilityReason, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    val opened = container.deviceManager.openExternalUrl(opt.downloadUrl)
                                    modelActionMessage = if (opened) {
                                        "Opened manual model download page for ${opt.name}. No auto-download performed."
                                    } else {
                                        "Could not open browser for ${opt.downloadUrl}"
                                    }
                                },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Text("Manual Download")
                            }
                            OutlinedButton(
                                enabled = opt.compatible,
                                onClick = {
                                    scope.launch {
                                        val nextId = if (isSelected) "" else opt.id
                                        container.preferencesRepository.updateSelectedLocalAiModelId(nextId)
                                        modelActionMessage = if (nextId.isBlank()) "Cleared local model selection." else "Selected ${opt.name} profile."
                                    }
                                },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Rounded.AutoAwesome, contentDescription = null)
                                Text(if (isSelected) " Selected" else " Select Profile")
                            }
                        }
                    }
                }
            }
        }
    }
}
