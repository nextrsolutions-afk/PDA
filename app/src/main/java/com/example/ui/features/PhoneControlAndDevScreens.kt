package com.example.ui.features

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.content.pm.PackageManager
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.automirrored.rounded.ScreenShare
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.core.content.ContextCompat
import com.example.data.local.entity.GeneratedImageEntity
import java.io.File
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
import com.example.core.device.PdaScreenCaptureService
import com.example.core.device.ScreenAwarenessHelper
import com.example.core.device.ScreenCaptureBus
import com.example.core.voice.HelloPdaBus
import com.example.core.voice.HelloPdaWakeService
import androidx.compose.material3.AssistChip
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.runtime.LaunchedEffect
import com.example.core.dev.DevModuleSpec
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    var visibleUiSummary by remember { mutableStateOf("") }
    var screenCaptureConsentStatus by remember { mutableStateOf("Not requested") }
    var quickTargetInput by remember { mutableStateOf("") }
    var showScreenAnalysisConsent by remember { mutableStateOf(false) }
    var isAnalyzingScreen by remember { mutableStateOf(false) }
    var screenAnalysisResult by remember { mutableStateOf<String?>(null) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) resumeTick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val screenCaptureActive by ScreenCaptureBus.isCapturing.collectAsStateWithLifecycle()
    val screenCaptureStatus by ScreenCaptureBus.status.collectAsStateWithLifecycle()
    val lastFrameSummary by ScreenCaptureBus.lastFrameSummary.collectAsStateWithLifecycle()
    val lastCapturedFilePath by ScreenCaptureBus.lastCapturedFilePath.collectAsStateWithLifecycle()

    val accEnabledInSettings = remember(resumeTick, accConnected) {
        ScreenAwarenessHelper.isAccessibilityServiceEnabled(context)
    }
    val notifEnabledInSettings = remember(resumeTick, notifConnected) {
        ScreenAwarenessHelper.isNotificationListenerEnabled(context)
    }
    val ignoringBatteryOpt = remember(resumeTick) {
        ScreenAwarenessHelper.isIgnoringBatteryOptimizations(context)
    }

    val wakePermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val micGranted = grants[Manifest.permission.RECORD_AUDIO] == true ||
            container.deviceManager.hasPermission(Manifest.permission.RECORD_AUDIO)
        if (micGranted) {
            if (prefs.masterExternalLockdown) {
                actionFeedback = "Blocked: disable Master External Lockdown before starting the background wake listener."
            } else {
                HelloPdaWakeService.start(context)
                val latestState = HelloPdaBus.serviceState.value
                val unavailable = latestState.detectorState is com.example.core.voice.WakeWordDetectorState.Unavailable
                if (unavailable) {
                    scope.launch { container.preferencesRepository.updateHelloPdaBackgroundEnabled(false) }
                    actionFeedback = latestState.statusText
                } else {
                    scope.launch { container.preferencesRepository.updateHelloPdaBackgroundEnabled(true) }
                    actionFeedback = latestState.statusText.ifBlank { "Requested Hello PDA Foreground Wake Listener." }
                }
            }
        } else {
            actionFeedback = "RECORD_AUDIO permission is required for Hello PDA wake listener."
        }
    }

    val mediaProjectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            PdaScreenCaptureService.start(context, result.resultCode, data)
            screenCaptureConsentStatus = "MediaProjection service started"
        } else {
            screenCaptureConsentStatus = "Screen capture consent cancelled or denied"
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
                        title = "Hey PDA / Hello PDA Wake Listener (Opt-In)",
                        subtitle = "Foreground microphone service with persistent Stop button — NEVER auto-starts on boot or launch",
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
                PdaSwitchRow(
                    title = "Route \"Hey PDA\" / \"Hello PDA\" Commands",
                    subtitle = "Send spoken wake commands directly into the Assistant",
                    checked = prefs.voiceCommandRoutingEnabled,
                    onCheckedChange = { enabled ->
                        scope.launch { container.preferencesRepository.updateVoiceCommandRoutingEnabled(enabled) }
                    }
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Language: ${prefs.language.label}. Android 15/16 & Samsung One UI note: background and lockscreen microphone capture can be paused or denied by OS privacy/battery policies — use the in-app mic button in Assistant as your reliable manual fallback.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                                actionFeedback = "Stopped Hey/Hello PDA Wake Listener."
                            },
                            modifier = Modifier.testTag("stop_hello_pda_service_button")
                        )
                    }
                    PdaSecondaryButton(
                        label = if (ignoringBatteryOpt) "Battery Unrestricted" else "Allow Background Battery",
                        onClick = { ScreenAwarenessHelper.openBatteryOptimizationSettings(context) }
                    )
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
                if (!accEnabledInSettings && !accConnected) {
                    Text(
                        text = "Android 13–16 sideloads: if PDA is greyed out in Accessibility, open App Info → top-right ⋮ menu → Allow restricted settings first.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PdaSecondaryButton(
                        label = "Accessibility Settings",
                        onClick = { ScreenAwarenessHelper.openAccessibilitySettings(context) }
                    )
                    if (!accEnabledInSettings && !accConnected) {
                        OutlinedButton(onClick = { ScreenAwarenessHelper.openAppSettings(context) }) {
                            Text("App Info (Restricted Settings)")
                        }
                    }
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
                        OutlinedButton(onClick = { visibleUiSummary = PdaDeviceServiceBridge.readVisibleWindowSummary() }) {
                            Text("Inspect Visible UI")
                        }
                    }
                }
                if (visibleUiSummary.isNotBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    PdaCard(containerColor = MaterialTheme.colorScheme.surface) {
                        Text(visibleUiSummary, style = MaterialTheme.typography.bodySmall)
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
                if (!notifEnabledInSettings && !notifConnected) {
                    Text(
                        text = "If Notification Access is blocked on Android 13–16, tap App Info → top-right ⋮ menu → Allow restricted settings, then return.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PdaSecondaryButton(
                        label = "Notification Access",
                        onClick = { ScreenAwarenessHelper.openNotificationListenerSettings(context) }
                    )
                    if (!notifEnabledInSettings && !notifConnected) {
                        OutlinedButton(onClick = { ScreenAwarenessHelper.openAppSettings(context) }) {
                            Text("App Info (Restricted Settings)")
                        }
                    }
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
                    Icon(Icons.AutoMirrored.Rounded.ScreenShare, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    PdaSectionHeader(
                        title = "Screen Capture & App Handoffs",
                        subtitle = if (screenCaptureActive) screenCaptureStatus else screenCaptureConsentStatus,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PdaSecondaryButton(
                        label = "Start Screen Capture",
                        onClick = {
                            val intent = ScreenAwarenessHelper.createScreenCaptureConsentIntent(context)
                            if (intent != null) mediaProjectionLauncher.launch(intent)
                        }
                    )
                    if (screenCaptureActive) {
                        PdaDestructiveButton(
                            label = "Stop Screen Capture",
                            icon = Icons.Rounded.Stop,
                            onClick = {
                                PdaScreenCaptureService.stop(context)
                                screenCaptureConsentStatus = "Screen capture stopped"
                            }
                        )
                    }
                }
                if (lastFrameSummary.isNotBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = lastFrameSummary,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                if (lastCapturedFilePath.isNotBlank() && File(lastCapturedFilePath).exists()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        PdaPrimaryButton(
                            label = if (isAnalyzingScreen) "Analyzing..." else "Analyze Captured Frame",
                            icon = Icons.Rounded.AutoAwesome,
                            onClick = { showScreenAnalysisConsent = true },
                            enabled = !isAnalyzingScreen,
                            modifier = Modifier.testTag("analyze_captured_screen_button")
                        )
                        PdaSecondaryButton(
                            label = "Clear Frame",
                            onClick = {
                                ScreenCaptureBus.clearCapturedFrame()
                                screenAnalysisResult = null
                            }
                        )
                    }
                }
                if (isAnalyzingScreen) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text("Running consented Vision inspection...", style = MaterialTheme.typography.bodySmall)
                    }
                }
                screenAnalysisResult?.let { analysis ->
                    Spacer(modifier = Modifier.height(6.dp))
                    PdaCard(containerColor = MaterialTheme.colorScheme.surface) {
                        Text("Screen Frame Analysis", style = MaterialTheme.typography.labelLarge)
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(analysis, style = MaterialTheme.typography.bodySmall)
                    }
                }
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

    if (showScreenAnalysisConsent && lastCapturedFilePath.isNotBlank()) {
        AlertDialog(
            onDismissRequest = { showScreenAnalysisConsent = false },
            title = { Text("Confirm Screen Frame Upload") },
            text = {
                Text(
                    "Uploading the captured screen frame to external Vision AI requires explicit confirmation and respects your Privacy Mode & Image Studio API key.",
                    style = MaterialTheme.typography.bodySmall
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showScreenAnalysisConsent = false
                        isAnalyzingScreen = true
                        screenAnalysisResult = null
                        val targetPath = lastCapturedFilePath
                        scope.launch {
                            val entity = GeneratedImageEntity(
                                prompt = "Screen Frame Inspection",
                                providerKind = prefs.imageProviderKind,
                                modelName = prefs.imageModelName,
                                localFilePath = targetPath
                            )
                            val res = container.imageStudioService.analyzeImageWithConsent(
                                image = entity,
                                userConsentedUpload = true,
                                question = "Summarize the visible UI state, alerts, or actionable items on this Android screen frame concisely."
                            )
                            isAnalyzingScreen = false
                            screenAnalysisResult = res.fold(
                                onSuccess = { it },
                                onFailure = { "Analysis failed: ${it.localizedMessage}" }
                            )
                        }
                    }
                ) { Text("Upload & Analyze") }
            },
            dismissButton = {
                TextButton(onClick = { showScreenAnalysisConsent = false }) { Text("Cancel") }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ControlledDevScreen(
    container: PdaAppContainer,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var selectedModule by remember { mutableStateOf(ControlledDevAdvisor.inspectedModules.first()) }
    var targetComponent by remember { mutableStateOf(ControlledDevAdvisor.inspectedModules.first().path) }
    var objective by remember { mutableStateOf("Inspect & enhance ${ControlledDevAdvisor.inspectedModules.first().name}") }
    var originalSnippet by remember { mutableStateOf("") }
    var proposedSnippet by remember { mutableStateOf("") }
    var proposal by remember { mutableStateOf<ControlledDevProposal?>(null) }
    var devStatus by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(selectedModule) {
        val loaded = withContext(Dispatchers.IO) {
            ControlledDevAdvisor.loadRealModuleSource(context, selectedModule)
        }
        loaded.onSuccess { src ->
            originalSnippet = src
            proposedSnippet = src
            proposal = null
            devStatus = "Loaded real source (${src.lines().size} lines) — ${selectedModule.summary}"
        }.onFailure { err ->
            devStatus = "Could not load bundled source for ${selectedModule.name}: ${err.localizedMessage}"
        }
    }

    val patchExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/x-diff")
    ) { uri ->
        val activeProp = proposal ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(activeProp.unifiedDiff.toByteArray(Charsets.UTF_8))
            }
        }.onSuccess {
            devStatus = "Exported .patch file via Storage Access Framework."
        }.onFailure { err ->
            devStatus = "Patch export failed: ${err.localizedMessage}"
        }
    }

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
                        subtitle = "Loads bundled PDA Kotlin source files, runs policy + brace checks, generates real LCS unified .patch diffs, and exports via SAF. APK bytecode is immutable at runtime.",
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        item(key = "dev_module_inspector") {
            PdaCard {
                PdaSectionHeader(
                    title = "Bundled PDA Module Source Inspector",
                    subtitle = "Tap a whitelisted module to load its live compiled source file"
                )
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ControlledDevAdvisor.inspectedModules.forEach { mod ->
                        AssistChip(
                            onClick = {
                                selectedModule = mod
                                targetComponent = mod.path
                                objective = "Enhance ${mod.name}"
                            },
                            label = { Text(mod.name) },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        )
                    }
                }
                devStatus?.let {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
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
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("Baseline Source (Read-Only • ${originalSnippet.lines().size} lines)") },
                    minLines = 3,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = proposedSnippet,
                    onValueChange = { proposedSnippet = it },
                    label = { Text("Proposed Source Edit (${proposedSnippet.lines().size} lines)") },
                    minLines = 4,
                    maxLines = 12,
                    modifier = Modifier.fillMaxWidth().testTag("dev_proposed_snippet_input")
                )
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                        modifier = Modifier.testTag("validate_dev_proposal_button")
                    )
                    PdaSecondaryButton(
                        label = "Reload Real Source",
                        onClick = {
                            scope.launch {
                                val reloaded = withContext(Dispatchers.IO) {
                                    ControlledDevAdvisor.loadRealModuleSource(context, selectedModule)
                                }
                                reloaded.onSuccess { src ->
                                    originalSnippet = src
                                    proposedSnippet = src
                                    proposal = null
                                    devStatus = "Reloaded baseline ${selectedModule.assetFileName}."
                                }
                            }
                        }
                    )
                }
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
                        Text(prop.targetComponent, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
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
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                        if (prop.status == DevProposalStatus.APPROVED_FOR_EXPORT && prop.unifiedDiff.isNotBlank()) {
                            PdaSecondaryButton(
                                label = "Export .patch",
                                icon = Icons.Rounded.SaveAlt,
                                onClick = {
                                    patchExportLauncher.launch("${prop.id}.patch")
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

private data class OsPermissionRowSpec(
    val key: String,
    val title: String,
    val description: String,
    val permissions: Array<String>,
    val granted: Boolean
)

private data class SpecialAccessRowSpec(
    val key: String,
    val title: String,
    val description: String,
    val granted: Boolean,
    val actionLabel: String,
    val onOpenSettings: () -> Unit
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PermissionsCenterScreen(
    viewModel: PrivacyAndApiViewModel,
    onNavigate: (PdaRoute) -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var resumeTick by remember { mutableIntStateOf(0) }
    var lastPermissionMessage by remember { mutableStateOf<String?>(null) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) resumeTick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val multiPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        resumeTick++
        val denied = results.filterValues { !it }.keys
        lastPermissionMessage = if (denied.isEmpty()) {
            "Runtime permission granted."
        } else {
            "Denied: ${denied.joinToString { it.substringAfterLast('.') }}. Open App Permissions if permanently denied."
        }
    }

    fun isPermGranted(perm: String): Boolean =
        ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED

    val runtimeRows = remember(resumeTick) {
        buildList {
            add(
                OsPermissionRowSpec(
                    key = "mic",
                    title = "Microphone (RECORD_AUDIO)",
                    description = "Required for Voice Assistant dictation and optional Hello PDA wake listener.",
                    permissions = arrayOf(Manifest.permission.RECORD_AUDIO),
                    granted = isPermGranted(Manifest.permission.RECORD_AUDIO)
                )
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(
                    OsPermissionRowSpec(
                        key = "notif",
                        title = "Notifications (POST_NOTIFICATIONS)",
                        description = "Required for Reminders, Focus distraction alerts, and foreground service controls.",
                        permissions = arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                        granted = isPermGranted(Manifest.permission.POST_NOTIFICATIONS)
                    )
                )
            }
            add(
                OsPermissionRowSpec(
                    key = "calendar",
                    title = "Calendar (READ/WRITE_CALENDAR)",
                    description = "Required to inspect upcoming schedule items and export planner events to your device calendar.",
                    permissions = arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR),
                    granted = isPermGranted(Manifest.permission.READ_CALENDAR) &&
                        isPermGranted(Manifest.permission.WRITE_CALENDAR)
                )
            )
            add(
                OsPermissionRowSpec(
                    key = "contacts",
                    title = "Contacts (READ_CONTACTS)",
                    description = "Required only when looking up a contact name for confirmed call/SMS/WhatsApp drafts.",
                    permissions = arrayOf(Manifest.permission.READ_CONTACTS),
                    granted = isPermGranted(Manifest.permission.READ_CONTACTS)
                )
            )
            add(
                OsPermissionRowSpec(
                    key = "sms",
                    title = "SMS Dispatch (SEND_SMS)",
                    description = "Used solely when you confirm sending a queued offline SMS or SOS/check-in alert.",
                    permissions = arrayOf(Manifest.permission.SEND_SMS),
                    granted = isPermGranted(Manifest.permission.SEND_SMS)
                )
            )
            add(
                OsPermissionRowSpec(
                    key = "location",
                    title = "Coarse Location (ACCESS_COARSE_LOCATION)",
                    description = "Optional local city-level context for weather or check-ins when permitted.",
                    permissions = arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION),
                    granted = isPermGranted(Manifest.permission.ACCESS_COARSE_LOCATION)
                )
            )
        }
    }

    val specialRows = remember(resumeTick) {
        listOf(
            SpecialAccessRowSpec(
                key = "accessibility",
                title = "Accessibility UI Control",
                description = "Enables Back/Home/Recents and explicit button inspection when enabled in Android Accessibility.",
                granted = ScreenAwarenessHelper.isAccessibilityServiceEnabled(context),
                actionLabel = "Accessibility Settings",
                onOpenSettings = { ScreenAwarenessHelper.openAccessibilitySettings(context) }
            ),
            SpecialAccessRowSpec(
                key = "notif_listener",
                title = "Notification Reader Access",
                description = "Allows PDA to locally summarize recent Android notifications when you approve.",
                granted = ScreenAwarenessHelper.isNotificationListenerEnabled(context),
                actionLabel = "Notification Access",
                onOpenSettings = { ScreenAwarenessHelper.openNotificationListenerSettings(context) }
            ),
            SpecialAccessRowSpec(
                key = "usage_stats",
                title = "Usage Access (Focus Alerts)",
                description = "Detects distraction apps during an active Focus Mode session when enabled.",
                granted = ScreenAwarenessHelper.hasUsageStatsAccess(context),
                actionLabel = "Usage Access Settings",
                onOpenSettings = { ScreenAwarenessHelper.openUsageAccessSettings(context) }
            ),
            SpecialAccessRowSpec(
                key = "dnd_policy",
                title = "Do Not Disturb Policy Access",
                description = "Allows Focus Mode to temporarily set Priority DND and restore your prior policy afterward.",
                granted = ScreenAwarenessHelper.hasNotificationPolicyAccess(context),
                actionLabel = "DND Access Settings",
                onOpenSettings = { ScreenAwarenessHelper.openNotificationPolicySettings(context) }
            ),
            SpecialAccessRowSpec(
                key = "battery_opt",
                title = "Unrestricted Background Battery",
                description = "Prevents One UI / Android 16 from aggressively killing alarms or foreground wake services.",
                granted = ScreenAwarenessHelper.isIgnoringBatteryOptimizations(context),
                actionLabel = "Battery Settings",
                onOpenSettings = { ScreenAwarenessHelper.openBatteryOptimizationSettings(context) }
            )
        )
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("permissions_center_screen"),
        contentPadding = PaddingValues(PdaSpacing.md),
        verticalArrangement = Arrangement.spacedBy(PdaSpacing.md)
    ) {
        item(key = "perm_center_header") {
            val runtimeGranted = runtimeRows.count { it.granted }
            val specialGranted = specialRows.count { it.granted }
            Column(verticalArrangement = Arrangement.spacedBy(PdaSpacing.sm)) {
                com.example.ui.components.PdaHeaderSummaryCard(
                    title = "Permissions Center",
                    subtitle = "Manage Android runtime access, special OS controls, and agent execution policies.",
                    icon = Icons.Rounded.Security,
                    badgeLabel = "${runtimeGranted + specialGranted}/${runtimeRows.size + specialRows.size}"
                ) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        PdaSecondaryButton(
                            label = "Recheck",
                            icon = Icons.Rounded.Refresh,
                            onClick = { resumeTick++ },
                            modifier = Modifier.testTag("recheck_os_permissions_button")
                        )
                        PdaSecondaryButton(
                            label = "App Permissions",
                            onClick = { ScreenAwarenessHelper.openAppSettings(context) },
                            modifier = Modifier.testTag("open_app_permissions_button")
                        )
                        PdaSecondaryButton(
                            label = "Privacy",
                            onClick = { onNavigate(PdaRoute.PrivacyCenter) }
                        )
                        PdaSecondaryButton(
                            label = "Phone Services",
                            onClick = { onNavigate(PdaRoute.PhoneControl) }
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(PdaSpacing.xs)
                ) {
                    com.example.ui.components.PdaMetricTile(
                        label = "Runtime",
                        value = "$runtimeGranted/${runtimeRows.size}",
                        modifier = Modifier.weight(1f)
                    )
                    com.example.ui.components.PdaMetricTile(
                        label = "Special Access",
                        value = "$specialGranted/${specialRows.size}",
                        modifier = Modifier.weight(1f)
                    )
                }
                lastPermissionMessage?.let { msg ->
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
                state.statusMessage?.let { msg ->
                    val isLocked = msg.contains("Security Center", ignoreCase = true)
                    Spacer(modifier = Modifier.height(6.dp))
                    PdaStatusChip(
                        label = msg,
                        containerColor = if (isLocked) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
                        contentColor = if (isLocked) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    if (isLocked) {
                        Spacer(modifier = Modifier.height(6.dp))
                        PdaSecondaryButton(
                            label = "Open Security Center",
                            icon = Icons.Rounded.Security,
                            onClick = { onNavigate(PdaRoute.SecurityCenter) },
                            modifier = Modifier.testTag("permissions_open_security_center_button")
                        )
                    }
                }
            }
        }

        item(key = "os_runtime_permissions_card") {
            PdaCard {
                PdaSectionHeader(
                    title = "Android Runtime Permissions",
                    subtitle = "Granted ${runtimeRows.count { it.granted }} / ${runtimeRows.size} requested runtime permissions"
                )
                Spacer(modifier = Modifier.height(6.dp))
                runtimeRows.forEachIndexed { idx, row ->
                    if (idx > 0) {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(row.title, style = MaterialTheme.typography.titleSmall)
                            Text(
                                row.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (row.granted) {
                            PdaStatusChip(
                                label = "Granted",
                                containerColor = LocalPdaColors.current.successContainer,
                                contentColor = LocalPdaColors.current.success
                            )
                        } else {
                            OutlinedButton(
                                onClick = { multiPermLauncher.launch(row.permissions) },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("grant_perm_${row.key}")
                            ) {
                                Text("Grant")
                            }
                        }
                    }
                }
            }
        }

        item(key = "os_special_access_card") {
            PdaCard {
                PdaSectionHeader(
                    title = "Special Android Access & System Toggles",
                    subtitle = "Granted ${specialRows.count { it.granted }} / ${specialRows.size} OS special capabilities"
                )
                Spacer(modifier = Modifier.height(6.dp))
                specialRows.forEachIndexed { idx, row ->
                    if (idx > 0) {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(row.title, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    row.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            PdaStatusChip(
                                label = if (row.granted) "Granted" else "Needs Setup",
                                containerColor = if (row.granted) LocalPdaColors.current.successContainer else LocalPdaColors.current.warningContainer,
                                contentColor = if (row.granted) LocalPdaColors.current.success else MaterialTheme.colorScheme.onSurface
                            )
                        }
                        OutlinedButton(
                            onClick = row.onOpenSettings,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("open_special_${row.key}")
                        ) {
                            Text(row.actionLabel)
                        }
                    }
                }
            }
        }

        item(key = "policy_tiers_header") {
            PdaSectionHeader(
                title = "4-Tier PDA Action Execution Policies",
                subtitle = "Controls which agent tools can run automatically vs require approval"
            )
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
