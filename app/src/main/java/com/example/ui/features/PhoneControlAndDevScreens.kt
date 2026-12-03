package com.example.ui.features

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.os.Build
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.ScreenShare
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.PdaAppContainer
import com.example.core.dev.ControlledDevAdvisor
import com.example.core.dev.ControlledDevProposal
import com.example.core.dev.DevProposalStatus
import com.example.core.device.PdaDeviceServiceBridge
import com.example.core.device.ScreenAwarenessHelper
import com.example.core.voice.HelloPdaBus
import com.example.core.voice.HelloPdaWakeService
import com.example.data.local.entity.AgentActionStatus
import com.example.data.local.entity.PermissionTier
import com.example.data.preferences.UserPreferences
import com.example.ui.components.PdaCard
import com.example.ui.components.PdaDestructiveButton
import com.example.ui.components.PdaPrimaryButton
import com.example.ui.components.PdaSecondaryButton
import com.example.ui.components.PdaSectionHeader
import com.example.ui.components.PdaStatusChip
import com.example.ui.components.PdaSwitchRow
import com.example.ui.navigation.PdaRoute
import com.example.ui.settings.PrivacyAndApiViewModel
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalPdaColors
import com.example.ui.theme.PdaSpacing
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PhoneControlScreen(
    container: PdaAppContainer,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val prefs by container.preferencesRepository.preferencesFlow.collectAsStateWithLifecycle(UserPreferences())
    val accConnected by PdaDeviceServiceBridge.accessibilityConnected.collectAsStateWithLifecycle()
    val foregroundPkg by PdaDeviceServiceBridge.activeForegroundPackage.collectAsStateWithLifecycle()
    val notifConnected by PdaDeviceServiceBridge.notificationListenerConnected.collectAsStateWithLifecycle()
    val capturedNotifs by PdaDeviceServiceBridge.recentNotifications.collectAsStateWithLifecycle()
    val wakeRunning by HelloPdaBus.isRunning.collectAsStateWithLifecycle()
    val wakeStatus by HelloPdaBus.statusText.collectAsStateWithLifecycle()
    val wakePhrase by HelloPdaBus.lastHeardPhrase.collectAsStateWithLifecycle()

    var resumeTick by remember { mutableIntStateOf(0) }
    var actionFeedback by remember { mutableStateOf<String?>(null) }
    var screenCaptureConsentStatus by remember { mutableStateOf("Not requested") }
    var quickTargetInput by remember { mutableStateOf("") }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) resumeTick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val accEnabledInSettings = remember(resumeTick, accConnected) {
        ScreenAwarenessHelper.isAccessibilityServiceEnabled(context)
    }
    val notifEnabledInSettings = remember(resumeTick, notifConnected) {
        ScreenAwarenessHelper.isNotificationListenerEnabled(context)
    }

    val wakePermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val micGranted = grants[Manifest.permission.RECORD_AUDIO] == true ||
            container.deviceManager.hasPermission(Manifest.permission.RECORD_AUDIO)
        if (micGranted) {
            HelloPdaWakeService.start(context)
            scope.launch { container.preferencesRepository.updateHelloPdaBackgroundEnabled(true) }
            actionFeedback = "Started Hello PDA Foreground Wake Listener."
        } else {
            actionFeedback = "RECORD_AUDIO permission is required for Hello PDA wake listener."
        }
    }

    val mediaProjectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        screenCaptureConsentStatus = if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            "One-time MediaProjection screen capture consent granted"
        } else {
            "Screen capture consent cancelled or denied"
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("phone_control_screen"),
        contentPadding = PaddingValues(PdaSpacing.md),
        verticalArrangement = Arrangement.spacedBy(PdaSpacing.md)
    ) {
        item(key = "hello_pda_fg_card") {
            PdaCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.Mic, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    PdaSectionHeader(
                        title = "Hello PDA Wake Listener (Foreground Service)",
                        subtitle = "Opt-in microphone service with persistent Stop notification",
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                PdaStatusChip(
                    label = if (wakeRunning) "Running: $wakeStatus" else wakeStatus,
                    containerColor = if (wakeRunning) LocalPdaColors.current.successContainer else MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = if (wakeRunning) LocalPdaColors.current.success else MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (wakePhrase.isNotBlank()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text("Last heard: \"$wakePhrase\"", style = MaterialTheme.typography.bodySmall)
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!wakeRunning) {
                        PdaPrimaryButton(
                            label = "Start Listener",
                            icon = Icons.Rounded.Mic,
                            onClick = {
                                val perms = buildList {
                                    add(Manifest.permission.RECORD_AUDIO)
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        add(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                }.toTypedArray()
                                wakePermLauncher.launch(perms)
                            },
                            modifier = Modifier.testTag("start_hello_pda_service_button")
                        )
                    } else {
                        PdaDestructiveButton(
                            label = "Stop Listener",
                            icon = Icons.Rounded.Stop,
                            onClick = {
                                HelloPdaWakeService.stop(context)
                                scope.launch { container.preferencesRepository.updateHelloPdaBackgroundEnabled(false) }
                                actionFeedback = "Stopped Hello PDA Wake Listener."
                            },
                            modifier = Modifier.testTag("stop_hello_pda_service_button")
                        )
                    }
                }
                actionFeedback?.let {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        }

        item(key = "accessibility_card") {
            PdaCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.AccessibilityNew, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    PdaSectionHeader(
                        title = "Accessibility UI Control",
                        subtitle = if (accEnabledInSettings || accConnected) {
                            "Enabled • Foreground package: ${foregroundPkg.ifBlank { "Idle" }}"
                        } else {
                            "Requires user toggle in Android Accessibility Settings"
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PdaSecondaryButton(
                        label = "Accessibility Settings",
                        onClick = { ScreenAwarenessHelper.openAccessibilitySettings(context) }
                    )
                    if (accConnected) {
                        OutlinedButton(onClick = { PdaDeviceServiceBridge.performGlobalNavigationAction(AccessibilityService.GLOBAL_ACTION_BACK) }) {
                            Text("Back")
                        }
                        OutlinedButton(onClick = { PdaDeviceServiceBridge.performGlobalNavigationAction(AccessibilityService.GLOBAL_ACTION_HOME) }) {
                            Text("Home")
                        }
                        OutlinedButton(onClick = { PdaDeviceServiceBridge.performGlobalNavigationAction(AccessibilityService.GLOBAL_ACTION_RECENTS) }) {
                            Text("Recents")
                        }
                    }
                }
            }
        }

        item(key = "notification_listener_card") {
            PdaCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.NotificationsActive, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    PdaSectionHeader(
                        title = "Notification Reader Service",
                        subtitle = if (notifEnabledInSettings || notifConnected) {
                            "Active • ${capturedNotifs.size} recent alerts buffered locally"
                        } else {
                            "Requires user toggle in Android Notification Access"
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PdaSecondaryButton(
                        label = "Notification Access",
                        onClick = { ScreenAwarenessHelper.openNotificationListenerSettings(context) }
                    )
                    if (capturedNotifs.isNotEmpty()) {
                        OutlinedButton(onClick = { PdaDeviceServiceBridge.clearCapturedNotifications() }) {
                            Text("Clear Feed")
                        }
                    }
                }
                capturedNotifs.take(5).forEach { n ->
                    Spacer(modifier = Modifier.height(6.dp))
                    PdaCard(containerColor = MaterialTheme.colorScheme.surface) {
                        Text("${n.title.ifBlank { n.packageName }} (${n.packageName})", style = MaterialTheme.typography.labelLarge)
                        if (n.text.isNotBlank()) {
                            Text(n.text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }

        item(key = "screen_awareness_and_actions") {
            PdaCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.ScreenShare, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    PdaSectionHeader(
                        title = "Screen Consent & App Handoffs",
                        subtitle = screenCaptureConsentStatus,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                PdaSecondaryButton(
                    label = "Request MediaProjection Consent",
                    onClick = {
                        val intent = ScreenAwarenessHelper.createScreenCaptureConsentIntent(context)
                        if (intent != null) mediaProjectionLauncher.launch(intent)
                    }
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = quickTargetInput,
                    onValueChange = { quickTargetInput = it },
                    label = { Text("Phone / Search Query") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        actionFeedback = container.deviceManager.openWhatsAppChat(quickTargetInput).fold({ it }, { it.message })
                    }) { Text("WhatsApp Handoff") }
                    OutlinedButton(onClick = {
                        actionFeedback = container.deviceManager.openYouTubeSearch(quickTargetInput).fold({ it }, { it.message })
                    }) { Text("YouTube Search") }
                    OutlinedButton(onClick = {
                        actionFeedback = container.deviceManager.openDialer(quickTargetInput).fold({ it }, { it.message })
                    }) { Text("Open Dialer") }
                }
            }
        }
    }
}

@Composable
fun ControlledDevScreen(
    container: PdaAppContainer,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var targetComponent by remember { mutableStateOf("OfflineCommandProcessor") }
    var objective by remember { mutableStateOf("Add custom greeting rule") }
    var originalSnippet by remember { mutableStateOf("// Existing section") }
    var proposedSnippet by remember { mutableStateOf("// Proposed safe Kotlin enhancement") }
    var proposal by remember { mutableStateOf<ControlledDevProposal?>(null) }
    var devStatus by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("controlled_dev_screen"),
        contentPadding = PaddingValues(PdaSpacing.md),
        verticalArrangement = Arrangement.spacedBy(PdaSpacing.md)
    ) {
        item(key = "dev_header") {
            PdaCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.Code, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    PdaSectionHeader(
                        title = "Controlled Self-Development (Level B)",
                        subtitle = "Inspects changes, checks security rules, and produces review-gated unified diffs. APK bytecode is never modified or dynamically loaded at runtime.",
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        item(key = "dev_editor") {
            PdaCard {
                OutlinedTextField(
                    value = targetComponent,
                    onValueChange = { targetComponent = it },
                    label = { Text("Target Module / File") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = objective,
                    onValueChange = { objective = it },
                    label = { Text("Change Objective") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = originalSnippet,
                    onValueChange = { originalSnippet = it },
                    label = { Text("Original Code / Config") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = proposedSnippet,
                    onValueChange = { proposedSnippet = it },
                    label = { Text("Proposed Code / Config") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth().testTag("dev_proposed_snippet_input")
                )
                Spacer(modifier = Modifier.height(8.dp))
                PdaPrimaryButton(
                    label = "Validate Rules & Preview Diff",
                    onClick = {
                        proposal = ControlledDevAdvisor.createAndValidateProposal(
                            targetComponent = targetComponent,
                            objective = objective,
                            originalSnippet = originalSnippet,
                            proposedSnippet = proposedSnippet
                        )
                        devStatus = null
                    },
                    modifier = Modifier.fillMaxWidth().testTag("validate_dev_proposal_button")
                )
            }
        }

        proposal?.let { prop ->
            item(key = "dev_proposal_result") {
                PdaCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(prop.targetComponent, style = MaterialTheme.typography.titleMedium)
                        PdaStatusChip(
                            label = prop.status.label,
                            containerColor = when (prop.status) {
                                DevProposalStatus.REJECTED -> MaterialTheme.colorScheme.errorContainer
                                DevProposalStatus.APPROVED_FOR_EXPORT, DevProposalStatus.VALIDATED -> LocalPdaColors.current.successContainer
                                else -> MaterialTheme.colorScheme.primaryContainer
                            },
                            contentColor = when (prop.status) {
                                DevProposalStatus.REJECTED -> MaterialTheme.colorScheme.error
                                DevProposalStatus.APPROVED_FOR_EXPORT, DevProposalStatus.VALIDATED -> LocalPdaColors.current.success
                                else -> MaterialTheme.colorScheme.onPrimaryContainer
                            }
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    prop.ruleChecks.forEach { check ->
                        Text(check, style = MaterialTheme.typography.bodySmall)
                    }
                    if (prop.unifiedDiff.isNotBlank()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        PdaCard(containerColor = LocalPdaColors.current.codeBackground) {
                            Text(
                                text = prop.unifiedDiff,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                color = LocalPdaColors.current.codeOnBackground
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PdaSecondaryButton(
                            label = "Copy Diff",
                            icon = Icons.Rounded.ContentCopy,
                            onClick = {
                                clipboard.setText(AnnotatedString(prop.unifiedDiff))
                                devStatus = "Copied unified diff to clipboard."
                            }
                        )
                        if (prop.status == DevProposalStatus.VALIDATED) {
                            PdaPrimaryButton(
                                label = "Approve for Export",
                                icon = Icons.Rounded.CheckCircle,
                                onClick = {
                                    val approved = ControlledDevAdvisor.approveProposalForExport(prop)
                                    proposal = approved
                                    scope.launch {
                                        container.aiAndMemoryRepository.recordAuditEntry(
                                            toolName = "controlled_dev_patch",
                                            plannedSummary = "Approved patch for ${approved.targetComponent}: ${approved.objective}",
                                            parametersJson = "{}",
                                            status = AgentActionStatus.EXECUTED,
                                            resultSummary = approved.unifiedDiff.take(200)
                                        )
                                    }
                                    devStatus = "Approved patch and logged to Agent Audit Log."
                                }
                            )
                        }
                    }
                    devStatus?.let {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}

@Composable
fun PermissionsCenterScreen(
    viewModel: PrivacyAndApiViewModel,
    onNavigate: (PdaRoute) -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("permissions_center_screen"),
        contentPadding = PaddingValues(PdaSpacing.md),
        verticalArrangement = Arrangement.spacedBy(PdaSpacing.md)
    ) {
        item(key = "perm_center_header") {
            PdaCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.Security, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    PdaSectionHeader(
                        title = "4-Tier Permissions & Action Center",
                        subtitle = "Govern what PDA can run automatically vs require explicit approval",
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PdaSecondaryButton(
                        label = "Privacy Center",
                        onClick = { onNavigate(PdaRoute.PrivacyCenter) }
                    )
                    PdaSecondaryButton(
                        label = "Phone Services",
                        onClick = { onNavigate(PdaRoute.PhoneControl) }
                    )
                }
            }
        }

        items(items = state.permissionPolicies, key = { it.id }) { policy ->
            val tier = runCatching { PermissionTier.valueOf(policy.tier) }
                .getOrDefault(PermissionTier.LEVEL_1_LOCAL_ROUTINE)
            val isLevel4 = tier == PermissionTier.LEVEL_4_HIGH_IMPACT
            PdaCard {
                PdaStatusChip(
                    label = tier.label,
                    containerColor = when (tier) {
                        PermissionTier.LEVEL_4_HIGH_IMPACT -> MaterialTheme.colorScheme.errorContainer
                        PermissionTier.LEVEL_3_SENSITIVE_EXTERNAL -> LocalPdaColors.current.warningContainer
                        PermissionTier.LEVEL_2_AUTHORIZED_INTEGRATION -> MaterialTheme.colorScheme.primaryContainer
                        PermissionTier.LEVEL_1_LOCAL_ROUTINE -> LocalPdaColors.current.successContainer
                    },
                    contentColor = when (tier) {
                        PermissionTier.LEVEL_4_HIGH_IMPACT -> MaterialTheme.colorScheme.error
                        PermissionTier.LEVEL_3_SENSITIVE_EXTERNAL -> MaterialTheme.colorScheme.onSurface
                        PermissionTier.LEVEL_2_AUTHORIZED_INTEGRATION -> MaterialTheme.colorScheme.onPrimaryContainer
                        PermissionTier.LEVEL_1_LOCAL_ROUTINE -> LocalPdaColors.current.success
                    }
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(policy.displayName, style = MaterialTheme.typography.titleMedium)
                Text(policy.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                PdaSwitchRow(
                    title = "Scope Granted",
                    checked = policy.isGranted,
                    onCheckedChange = { granted ->
                        viewModel.updatePermissionPolicy(
                            policy.copy(
                                isGranted = granted,
                                allowAutonomous = if (!granted || isLevel4) false else policy.allowAutonomous
                            )
                        )
                    }
                )
                PdaSwitchRow(
                    title = "Allow Autonomous Execution",
                    subtitle = if (isLevel4) "Locked OFF: Level 4 always requires explicit confirmation" else "Run without per-action prompt when enabled",
                    enabled = policy.isGranted && !isLevel4,
                    checked = if (isLevel4) false else policy.allowAutonomous,
                    onCheckedChange = { auto ->
                        viewModel.updatePermissionPolicy(policy.copy(allowAutonomous = auto))
                    }
                )
            }
        }
    }
}
