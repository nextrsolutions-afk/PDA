package com.example.ui.features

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DoNotDisturbOn
import androidx.compose.material.icons.rounded.DynamicFeed
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.PdaAppContainer
import com.example.core.dynamic.DynamicFieldSchema
import com.example.core.dynamic.DynamicFieldType
import com.example.core.dynamic.DynamicPageSchemaDefinition
import com.example.core.dynamic.DynamicPageSchemaEngine
import com.example.data.local.entity.DynamicPageEntity
import com.example.data.local.entity.DynamicPageRecordEntity
import com.example.data.preferences.UserPreferences
import com.example.ui.components.PdaCard
import com.example.ui.components.PdaConfirmDialog
import com.example.ui.components.PdaDestructiveButton
import com.example.ui.components.PdaEmptyState
import com.example.ui.components.PdaPrimaryButton
import com.example.ui.components.PdaSearchField
import com.example.ui.components.PdaSecondaryButton
import com.example.ui.components.PdaSectionHeader
import com.example.ui.components.PdaStatusChip
import com.example.ui.components.PdaSwitchRow
import com.example.ui.theme.LocalPdaColors
import com.example.ui.theme.PdaSpacing
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FocusModeScreen(
    container: PdaAppContainer,
    onOpenSettings: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val prefs by container.preferencesRepository.preferencesFlow.collectAsStateWithLifecycle(UserPreferences())
    val attemptLogs by container.aiAndMemoryRepository.focusAttemptLogs.collectAsStateWithLifecycle(emptyList())
    val lifecycleOwner = LocalLifecycleOwner.current
    var dndTick by remember { mutableIntStateOf(0) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) dndTick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val hasDndAccess = remember(dndTick, prefs.focusModeActive) {
        container.focusModeManager.hasNotificationPolicyAccess()
    }
    val hasUsageAccess = remember(dndTick, prefs.focusModeActive, prefs.focusBlockingFeatureEnabled) {
        container.focusModeManager.hasUsageStatsAccess()
    }
    var title by remember { mutableStateOf("Deep Focus") }
    var allowed by remember { mutableStateOf("Tasks, Notes, Offline Assistant") }
    var durationMinutes by remember { mutableStateOf("30") }
    var syncSystemDnd by remember { mutableStateOf(true) }
    var blockedCsvDraft by remember(prefs.focusBlockedPackagesCsv) {
        mutableStateOf(prefs.focusBlockedPackagesCsv)
    }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    val parsedDurationMinutes = durationMinutes.toIntOrNull()
    val isFocusFormValid = title.isNotBlank() &&
        parsedDurationMinutes != null && parsedDurationMinutes in 1..720

    LaunchedEffect(prefs.focusModeActive, prefs.focusBlockingFeatureEnabled, hasUsageAccess) {
        if (prefs.focusModeActive && prefs.focusBlockingFeatureEnabled && hasUsageAccess) {
            container.focusModeManager.ensureMonitoringIfActive()
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("focus_mode_screen"),
        contentPadding = PaddingValues(PdaSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(PdaSpacing.sm)
    ) {
        item(key = "focus_status") {
            PdaCard {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Rounded.DoNotDisturbOn, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    PdaSectionHeader(
                        title = if (prefs.focusModeActive) "Focus Active: ${prefs.focusModeTitle}" else "Focus Mode Idle",
                        subtitle = if (prefs.focusModeActive && prefs.focusModeEndMillis > 0L) {
                            val endStr = Instant.ofEpochMilli(prefs.focusModeEndMillis)
                                .atZone(ZoneId.systemDefault())
                                .format(DateTimeFormatter.ofPattern("HH:mm"))
                            "Allowed: ${prefs.focusModeAllowedActivities} • Ends ~$endStr"
                        } else {
                            "Blocks distracting alerts and optionally enables Android Priority Do Not Disturb"
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PdaStatusChip(
                        label = if (hasDndAccess) "DND Access Granted" else "DND Access Not Granted",
                        containerColor = if (hasDndAccess) LocalPdaColors.current.successContainer else LocalPdaColors.current.warningContainer,
                        contentColor = if (hasDndAccess) LocalPdaColors.current.success else MaterialTheme.colorScheme.onSurface
                    )
                    if (!hasDndAccess) {
                        PdaSecondaryButton(
                            label = "Grant DND Access",
                            onClick = { container.focusModeManager.openNotificationPolicySettings() }
                        )
                    }
                    if (prefs.focusBlockingFeatureEnabled) {
                        PdaStatusChip(
                            label = if (hasUsageAccess) "Usage Access Granted" else "Usage Access Missing",
                            containerColor = if (hasUsageAccess) LocalPdaColors.current.successContainer else LocalPdaColors.current.warningContainer,
                            contentColor = if (hasUsageAccess) LocalPdaColors.current.success else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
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

        item(key = "focus_controls") {
            PdaCard {
                PdaSectionHeader(title = "Configure Focus Session")
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Session Title") },
                    isError = title.isBlank(),
                    supportingText = {
                        if (title.isBlank()) Text("Enter a title for this focus session.")
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = allowed,
                    onValueChange = { allowed = it },
                    label = { Text("Allowed Activities (Whitelist Note)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text("Duration (Minutes)", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("15", "30", "45", "60", "90").forEach { mins ->
                        FilterChip(
                            selected = durationMinutes == mins,
                            onClick = { durationMinutes = mins },
                            label = { Text("${mins}m") },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        )
                    }
                }
                OutlinedTextField(
                    value = durationMinutes,
                    onValueChange = { durationMinutes = it.filter { c -> c.isDigit() } },
                    label = { Text("Custom minutes (1–720)") },
                    isError = durationMinutes.isBlank() || parsedDurationMinutes == null ||
                        parsedDurationMinutes !in 1..720,
                    supportingText = {
                        if (durationMinutes.isBlank() || parsedDurationMinutes == null ||
                            parsedDurationMinutes !in 1..720) {
                            Text("Enter a duration from 1 to 720 minutes.")
                        }
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                PdaSwitchRow(
                    title = "Enable System Do Not Disturb (if permitted)",
                    subtitle = "Automatically restores your prior interruption filter when Focus Mode stops",
                    checked = syncSystemDnd,
                    onCheckedChange = { syncSystemDnd = it }
                )
                Spacer(modifier = Modifier.height(8.dp))
                if (prefs.focusModeActive) {
                    PdaDestructiveButton(
                        label = "Stop Focus Session",
                        icon = Icons.Rounded.Stop,
                        onClick = {
                            scope.launch {
                                val res = container.focusModeManager.stopFocusSession()
                                statusMessage = res.message
                            }
                        },
                        modifier = Modifier.fillMaxWidth().testTag("stop_focus_button")
                    )
                } else {
                    PdaPrimaryButton(
                        label = "Start Focus Session",
                        icon = Icons.Rounded.PlayArrow,
                        enabled = isFocusFormValid,
                        onClick = {
                            scope.launch {
                                val mins = requireNotNull(parsedDurationMinutes)
                                val res = container.focusModeManager.startFocusSession(
                                    title = title,
                                    durationMinutes = mins,
                                    allowedActivities = allowed,
                                    enableSystemDndIfGranted = syncSystemDnd
                                )
                                statusMessage = res.message
                            }
                        },
                        modifier = Modifier.fillMaxWidth().testTag("start_focus_button")
                    )
                }
            }
        }

        item(key = "focus_usage_monitoring") {
            PdaCard {
                PdaSectionHeader(
                    title = "Optional App Distraction Monitoring",
                    subtitle = if (prefs.focusBlockingFeatureEnabled) {
                        "UsageStats foreground check during active Focus sessions (sends return-to-focus prompt notifications)"
                    } else {
                        "Disabled by default. Enable in Settings → Optional Features to monitor distraction apps."
                    }
                )
                Spacer(modifier = Modifier.height(8.dp))
                if (!prefs.focusBlockingFeatureEnabled) {
                    Text(
                        text = "PDA keeps app monitoring OFF by default so no background UsageStats polling runs unless you turn it on.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PdaSecondaryButton(
                            label = "Enable Monitoring",
                            onClick = {
                                scope.launch {
                                    container.preferencesRepository.updateFocusBlockingFeatureEnabled(true)
                                    statusMessage = "Optional distraction monitoring enabled."
                                }
                            },
                            modifier = Modifier.testTag("enable_focus_monitoring_button")
                        )
                        if (onOpenSettings != null) {
                            OutlinedButton(onClick = onOpenSettings) {
                                Text("Open Settings")
                            }
                        }
                    }
                } else {
                    if (!hasUsageAccess) {
                        PdaStatusChip(
                            label = "Android Usage Access permission required for foreground check",
                            containerColor = LocalPdaColors.current.warningContainer,
                            contentColor = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        PdaPrimaryButton(
                            label = "Grant Usage Access",
                            onClick = { container.focusModeManager.openUsageAccessSettings() }
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                    Text(
                        text = "Honest platform behavior: Android/Samsung One UI cannot hard-lock other apps without Accessibility or Device Admin. PDA uses UsageStats only during active sessions to log distraction launches and alert you to return.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Quick Add Preset Apps", style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val presets = listOf(
                            "Instagram" to "com.instagram.android",
                            "YouTube" to "com.google.android.youtube",
                            "TikTok" to "com.zhiliaoapp.musically",
                            "Facebook" to "com.facebook.katana",
                            "X" to "com.twitter.android"
                        )
                        val currentSet = com.example.core.focus.FocusModeManager.parseBlockedPackages(blockedCsvDraft)
                        presets.forEach { (label, pkg) ->
                            val selected = pkg in currentSet
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    val updated = currentSet.toMutableSet()
                                    if (selected) updated.remove(pkg) else updated.add(pkg)
                                    blockedCsvDraft = updated.joinToString(",")
                                },
                                label = { Text(label) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedTextField(
                        value = blockedCsvDraft,
                        onValueChange = { blockedCsvDraft = it },
                        label = { Text("Distraction Package Names (comma-separated)") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PdaPrimaryButton(
                            label = "Save Distraction List",
                            onClick = {
                                scope.launch {
                                    container.preferencesRepository.updateFocusBlockedPackagesCsv(blockedCsvDraft)
                                    statusMessage = "Updated distraction package list."
                                }
                            }
                        )
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    container.preferencesRepository.updateFocusBlockingFeatureEnabled(false)
                                    statusMessage = "Optional distraction monitoring turned OFF."
                                }
                            }
                        ) {
                            Text("Turn Monitoring OFF")
                        }
                    }
                }
            }
        }

        if (attemptLogs.isNotEmpty() || prefs.focusBlockingFeatureEnabled) {
            item(key = "focus_attempt_logs") {
                PdaCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        PdaSectionHeader(
                            title = "Focus Distraction Summary (${attemptLogs.size})",
                            subtitle = "Recorded only during active sessions when Usage Access is granted",
                            modifier = Modifier.weight(1f)
                        )
                        if (attemptLogs.isNotEmpty()) {
                            TextButton(
                                onClick = { scope.launch { container.aiAndMemoryRepository.clearFocusAttemptLogs() } }
                            ) {
                                Text("Clear")
                            }
                        }
                    }
                    if (attemptLogs.isEmpty()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            "No distraction switches logged yet.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Spacer(modifier = Modifier.height(6.dp))
                        val formatter = DateTimeFormatter.ofPattern("MMM d, HH:mm")
                        attemptLogs.take(12).forEach { log ->
                            val timeStr = Instant.ofEpochMilli(log.timestampMillis)
                                .atZone(ZoneId.systemDefault())
                                .format(formatter)
                            Text(
                                text = "• $timeStr — ${log.appLabel} (${log.packageName}) [${log.sessionTitle}]",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DynamicPagesScreen(
    container: PdaAppContainer,
    onOpenPage: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val pages by container.aiAndMemoryRepository.dynamicPages.collectAsStateWithLifecycle(emptyList())
    var showCreateDialog by remember { mutableStateOf(false) }
    var editTarget by remember { mutableStateOf<DynamicPageEntity?>(null) }
    var deleteTarget by remember { mutableStateOf<DynamicPageEntity?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .testTag("dynamic_pages_screen"),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showCreateDialog = true },
                modifier = Modifier.testTag("create_dynamic_page_fab")
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "Create dynamic page")
            }
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(PdaSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(PdaSpacing.sm)
        ) {
            item(key = "dynamic_header") {
                PdaCard {
                    PdaSectionHeader(
                        title = "Dynamic Personal Pages (Level A)",
                        subtitle = "Create custom trackers, ledgers, or logs safely rendered with validated schemas — zero dynamic code execution"
                    )
                    statusMessage?.let { msg ->
                        Spacer(modifier = Modifier.height(6.dp))
                        PdaStatusChip(
                            label = msg,
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }

            if (pages.isEmpty()) {
                item(key = "dynamic_empty") {
                    PdaEmptyState(
                        icon = Icons.Rounded.DynamicFeed,
                        title = "No custom pages yet",
                        description = "Create trackers like Warranty Vault, Vehicle Service, Book Reading Log, or Medicine Schedule.",
                        actionLabel = "Create Custom Page",
                        onAction = { showCreateDialog = true }
                    )
                }
            } else {
                items(items = pages, key = { it.id }) { page ->
                    val schema = remember(page.schemaJson) { DynamicPageSchemaEngine.decodeSchema(page.schemaJson) }
                    PdaCard(
                        onClick = { onOpenPage(page.id) },
                        modifier = Modifier.testTag("dynamic_page_card_${page.id}")
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(page.title, style = MaterialTheme.typography.titleMedium)
                                if (page.description.isNotBlank()) {
                                    Text(page.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Text(
                                    text = "${schema?.fields?.size ?: 0} fields • slug: ${page.slug}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { editTarget = page },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(
                                        Icons.Rounded.Edit,
                                        contentDescription = "Edit page ${page.title}",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                                IconButton(
                                    onClick = { deleteTarget = page },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(
                                        Icons.Rounded.DeleteOutline,
                                        contentDescription = "Delete page ${page.title}",
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                                Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = "Open ${page.title}")
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        var pageTitle by remember { mutableStateOf("") }
        var pageDesc by remember { mutableStateOf("") }
        var fieldsShorthand by remember { mutableStateOf("Title:TEXT|Amount:NUMBER|Due:DATE|Done:CHECKBOX") }
        var err by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            title = { Text("Create Dynamic Page") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = pageTitle,
                        onValueChange = { pageTitle = it },
                        label = { Text("Page Title") },
                        placeholder = { Text("e.g. Warranty Tracker") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("dynamic_page_title_input")
                    )
                    OutlinedTextField(
                        value = pageDesc,
                        onValueChange = { pageDesc = it },
                        label = { Text("Description (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = fieldsShorthand,
                        onValueChange = { fieldsShorthand = it },
                        label = { Text("Fields Schema (Name:TYPE|...)") },
                        supportingText = { Text("Types: TEXT, NUMBER, DATE, CHECKBOX, SELECT, NOTE") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth()
                    )
                    err?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = pageTitle.isNotBlank(),
                    onClick = {
                        val fields = DynamicPageSchemaEngine.parseShorthandFields(fieldsShorthand)
                        val schemaDef = DynamicPageSchemaDefinition(fields = fields)
                        val validated = DynamicPageSchemaEngine.validateSchema(schemaDef)
                        if (validated.isFailure) {
                            err = validated.exceptionOrNull()?.message ?: "Invalid schema."
                            return@Button
                        }
                        scope.launch {
                            val baseSlug = DynamicPageSchemaEngine.generateSlug(pageTitle)
                            val existing = container.aiAndMemoryRepository.getDynamicPageBySlug(baseSlug)
                            val finalSlug = if (existing == null) baseSlug else "${baseSlug}_${System.currentTimeMillis() % 10000}"
                            val newId = container.aiAndMemoryRepository.saveDynamicPage(
                                DynamicPageEntity(
                                    slug = finalSlug,
                                    title = pageTitle.trim(),
                                    description = pageDesc.trim(),
                                    schemaJson = DynamicPageSchemaEngine.encodeSchema(validated.getOrThrow())
                                )
                            )
                            statusMessage = "Created page \"${pageTitle.trim()}\"."
                            showCreateDialog = false
                            onOpenPage(newId)
                        }
                    },
                    modifier = Modifier.testTag("save_dynamic_page_button")
                ) { Text("Create Page") }
            },
            dismissButton = { TextButton(onClick = { showCreateDialog = false }) { Text("Cancel") } }
        )
    }

    editTarget?.let { target ->
        val existingSchema = remember(target.schemaJson) { DynamicPageSchemaEngine.decodeSchema(target.schemaJson) }
        val initialShorthand = remember(existingSchema) {
            existingSchema?.fields?.joinToString("|") { f ->
                if (f.type == DynamicFieldType.SELECT && f.options.isNotEmpty()) {
                    "${f.label}:SELECT:${f.options.joinToString("/")}"
                } else {
                    "${f.label}:${f.type.name}"
                }
            }.orEmpty()
        }
        var pageTitle by remember(target) { mutableStateOf(target.title) }
        var pageDesc by remember(target) { mutableStateOf(target.description) }
        var fieldsShorthand by remember(target) { mutableStateOf(initialShorthand) }
        var err by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { editTarget = null },
            title = { Text("Edit Dynamic Page") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = pageTitle,
                        onValueChange = { pageTitle = it },
                        label = { Text("Page Title") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("edit_dynamic_page_title_input")
                    )
                    OutlinedTextField(
                        value = pageDesc,
                        onValueChange = { pageDesc = it },
                        label = { Text("Description (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = fieldsShorthand,
                        onValueChange = { fieldsShorthand = it },
                        label = { Text("Fields Schema (Name:TYPE|...)") },
                        supportingText = { Text("Preserves existing records when saving") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth()
                    )
                    err?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = pageTitle.isNotBlank(),
                    onClick = {
                        val fields = DynamicPageSchemaEngine.parseShorthandFields(fieldsShorthand)
                        val schemaDef = DynamicPageSchemaDefinition(fields = fields)
                        val validated = DynamicPageSchemaEngine.validateSchema(schemaDef)
                        if (validated.isFailure) {
                            err = validated.exceptionOrNull()?.message ?: "Invalid schema."
                            return@Button
                        }
                        scope.launch {
                            container.aiAndMemoryRepository.updateDynamicPage(
                                target.copy(
                                    title = pageTitle.trim(),
                                    description = pageDesc.trim(),
                                    schemaJson = DynamicPageSchemaEngine.encodeSchema(validated.getOrThrow())
                                )
                            )
                            statusMessage = "Updated page \"${pageTitle.trim()}\"."
                            editTarget = null
                        }
                    },
                    modifier = Modifier.testTag("update_dynamic_page_button")
                ) { Text("Save Changes") }
            },
            dismissButton = { TextButton(onClick = { editTarget = null }) { Text("Cancel") } }
        )
    }

    deleteTarget?.let { target ->
        PdaConfirmDialog(
            title = "Delete Dynamic Page",
            message = "Delete \"${target.title}\" and all its local records?",
            confirmLabel = "Delete",
            onConfirm = {
                scope.launch { container.aiAndMemoryRepository.deleteDynamicPage(target.id) }
                deleteTarget = null
            },
            onDismiss = { deleteTarget = null }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DynamicPageDetailScreen(
    pageId: Long,
    container: PdaAppContainer,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    var page by remember { mutableStateOf<DynamicPageEntity?>(null) }
    LaunchedEffect(pageId) {
        page = container.aiAndMemoryRepository.getDynamicPageById(pageId)
    }
    val records by container.aiAndMemoryRepository.observeDynamicPageRecords(pageId)
        .collectAsStateWithLifecycle(emptyList())
    val schema = remember(page?.schemaJson) {
        page?.schemaJson?.let { DynamicPageSchemaEngine.decodeSchema(it) }
    }
    var searchQuery by remember { mutableStateOf("") }
    var showAddRecord by remember { mutableStateOf(false) }
    var editingRecord by remember { mutableStateOf<DynamicPageRecordEntity?>(null) }

    val filtered = remember(records, searchQuery) {
        if (searchQuery.isBlank()) records
        else records.filter { it.dataJson.contains(searchQuery, ignoreCase = true) }
    }

    Scaffold(
        modifier = modifier.fillMaxSize().testTag("dynamic_page_detail_screen"),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        floatingActionButton = {
            if (schema != null) {
                FloatingActionButton(
                    onClick = { showAddRecord = true },
                    modifier = Modifier.testTag("add_dynamic_record_fab")
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = "Add record")
                }
            }
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(PdaSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(PdaSpacing.sm)
        ) {
            item(key = "detail_header") {
                PdaCard {
                    PdaSectionHeader(
                        title = page?.title ?: "Custom Page",
                        subtitle = page?.description?.ifBlank { "${records.size} local records" } ?: ""
                    )
                    if (schema?.enableSearch == true) {
                        Spacer(modifier = Modifier.height(8.dp))
                        PdaSearchField(
                            query = searchQuery,
                            onQueryChange = { searchQuery = it },
                            placeholder = "Search records..."
                        )
                    }
                }
            }

            if (filtered.isEmpty()) {
                item(key = "detail_empty") {
                    PdaEmptyState(
                        icon = Icons.Rounded.DynamicFeed,
                        title = "No records yet",
                        description = "Tap + to add a validated record to this custom page.",
                        actionLabel = if (schema != null) "Add Record" else null,
                        onAction = { showAddRecord = true }
                    )
                }
            } else {
                items(items = filtered, key = { it.id }) { rec ->
                    val values = remember(rec.dataJson) { DynamicPageSchemaEngine.decodeRecordValues(rec.dataJson) }
                    PdaCard(onClick = { editingRecord = rec }) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                val fields = schema?.fields.orEmpty()
                                if (fields.isEmpty()) {
                                    values.forEach { (k, v) -> Text("$k: $v", style = MaterialTheme.typography.bodySmall) }
                                } else {
                                    fields.forEach { f ->
                                        val v = values[f.key].orEmpty()
                                        if (v.isNotBlank()) {
                                            Text("${f.label}: $v", style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { editingRecord = rec },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(Icons.Rounded.Edit, contentDescription = "Edit record", tint = MaterialTheme.colorScheme.primary)
                                }
                                IconButton(
                                    onClick = {
                                        scope.launch { container.aiAndMemoryRepository.deleteDynamicPageRecord(rec.id) }
                                    },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete record", tint = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val dialogSchema = schema
    val activeEditRecord = editingRecord
    if ((showAddRecord || activeEditRecord != null) && dialogSchema != null) {
        val initialValues = remember(dialogSchema, activeEditRecord) {
            if (activeEditRecord != null) {
                DynamicPageSchemaEngine.decodeRecordValues(activeEditRecord.dataJson)
            } else {
                emptyMap()
            }
        }
        val fieldValues = remember(dialogSchema, activeEditRecord) {
            mutableStateMapOf<String, String>().apply {
                dialogSchema.fields.forEach { f ->
                    val existingVal = initialValues[f.key]
                    put(
                        f.key,
                        existingVal ?: when (f.type) {
                            DynamicFieldType.CHECKBOX -> "false"
                            DynamicFieldType.SELECT -> f.options.firstOrNull().orEmpty()
                            else -> f.defaultValue
                        }
                    )
                }
            }
        }
        var validationError by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = {
                showAddRecord = false
                editingRecord = null
            },
            title = {
                Text(if (activeEditRecord != null) "Edit ${page?.title ?: "Record"}" else "Add ${page?.title ?: "Record"}")
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    dialogSchema.fields.forEach { field ->
                        DynamicFieldInput(
                            field = field,
                            value = fieldValues[field.key].orEmpty(),
                            onValueChange = { fieldValues[field.key] = it }
                        )
                    }
                    validationError?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        DynamicPageSchemaEngine.validateAndEncodeRecord(dialogSchema, fieldValues).fold(
                            onSuccess = { encoded ->
                                scope.launch {
                                    if (activeEditRecord != null) {
                                        container.aiAndMemoryRepository.updateDynamicPageRecord(
                                            activeEditRecord.copy(dataJson = encoded)
                                        )
                                    } else {
                                        container.aiAndMemoryRepository.saveDynamicPageRecord(
                                            DynamicPageRecordEntity(pageId = pageId, dataJson = encoded)
                                        )
                                    }
                                    showAddRecord = false
                                    editingRecord = null
                                }
                            },
                            onFailure = { e -> validationError = e.message }
                        )
                    },
                    modifier = Modifier.testTag("save_dynamic_record_button")
                ) { Text(if (activeEditRecord != null) "Update" else "Save") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showAddRecord = false
                    editingRecord = null
                }) { Text("Cancel") }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DynamicFieldInput(
    field: DynamicFieldSchema,
    value: String,
    onValueChange: (String) -> Unit
) {
    when (field.type) {
        DynamicFieldType.CHECKBOX -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(field.label, style = MaterialTheme.typography.bodyMedium)
                Switch(
                    checked = value.equals("true", ignoreCase = true),
                    onCheckedChange = { onValueChange(it.toString()) }
                )
            }
        }
        DynamicFieldType.SELECT -> {
            Column {
                Text(field.label, style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    field.options.forEach { opt ->
                        FilterChip(
                            selected = value == opt,
                            onClick = { onValueChange(opt) },
                            label = { Text(opt) },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        )
                    }
                }
            }
        }
        else -> {
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                label = { Text(if (field.required) "${field.label} *" else field.label) },
                placeholder = if (field.type == DynamicFieldType.DATE) {
                    { Text("YYYY-MM-DD") }
                } else {
                    null
                },
                supportingText = if (field.type == DynamicFieldType.DATE) {
                    { Text("Use year-month-day format.") }
                } else {
                    null
                },
                minLines = if (field.type == DynamicFieldType.NOTE) 2 else 1,
                singleLine = field.type != DynamicFieldType.NOTE,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
