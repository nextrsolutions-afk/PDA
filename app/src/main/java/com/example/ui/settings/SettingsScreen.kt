package com.example.ui.settings

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.DashboardCustomize
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.data.local.entity.IntegrationKind
import com.example.data.preferences.AssistantLanguage
import com.example.data.preferences.SearchProviderType
import com.example.ui.components.PdaCard
import com.example.ui.components.PdaConfirmDialog
import com.example.ui.components.PdaDestructiveButton
import com.example.ui.components.PdaEmptyState
import com.example.ui.components.PdaPrimaryButton
import com.example.ui.components.PdaSearchField
import com.example.ui.components.PdaSecondaryButton
import com.example.ui.components.PdaStatusChip
import com.example.ui.components.PdaSwitchRow
import com.example.ui.navigation.PdaRoute
import com.example.ui.theme.AccentPalette
import com.example.ui.theme.LocalPdaColors
import com.example.ui.theme.PdaSpacing
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    viewModel: KnowledgeAndSettingsViewModel,
    privacyAndApiViewModel: PrivacyAndApiViewModel? = null,
    onNavigate: (PdaRoute) -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val apiState = privacyAndApiViewModel?.uiState?.collectAsStateWithLifecycle()?.value
    val prefs = state.preferences
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        viewModel.refreshStorageStats(context)
    }

    var searchQuery by remember { mutableStateOf("") }
    var nameInput by remember(prefs.userName) { mutableStateOf(prefs.userName) }
    var speechRate by remember(prefs.ttsSpeechRate) { mutableFloatStateOf(prefs.ttsSpeechRate) }
    var tavilyKeyInput by remember { mutableStateOf("") }
    var cseKeyInput by remember { mutableStateOf("") }
    var cseCxInput by remember { mutableStateOf("") }

    var showConfirmClearHistory by remember { mutableStateOf(false) }
    var showConfirmResetUi by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    val jsonText = viewModel.exportBackupJson()
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(jsonText.toByteArray(Charsets.UTF_8))
                    }
                    viewModel.setBackupMessage("Backup exported successfully.")
                }.onFailure { e ->
                    viewModel.setBackupMessage("Export failed: ${e.localizedMessage}")
                }
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    val maxBytes = com.example.data.repository.BackupRepository.MAX_BACKUP_JSON_BYTES
                    context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)?.use { c ->
                        if (c.moveToFirst()) {
                            val idx = c.getColumnIndex(android.provider.OpenableColumns.SIZE)
                            if (idx >= 0 && !c.isNull(idx) && c.getLong(idx) > maxBytes) {
                                error("Backup file exceeds maximum safe size (${maxBytes / (1024L * 1024L)} MB).")
                            }
                        }
                    }
                    val raw = context.contentResolver.openInputStream(uri)?.use { input ->
                        val out = java.io.ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        var total = 0L
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            total += read
                            if (total > maxBytes) {
                                error("Backup file exceeds maximum safe size (${maxBytes / (1024L * 1024L)} MB).")
                            }
                            out.write(buf, 0, read)
                        }
                        out.toString(Charsets.UTF_8.name())
                    }
                    if (raw.isNullOrBlank()) {
                        viewModel.setBackupMessage("Selected file was empty.")
                    } else {
                        viewModel.restoreFromJson(raw)
                    }
                }.onFailure { e ->
                    viewModel.setBackupMessage("Import failed: ${e.localizedMessage}")
                }
            }
        }
    }

    fun matches(vararg keywords: String): Boolean {
        val q = searchQuery.trim()
        if (q.isEmpty()) return true
        return keywords.any { it.contains(q, ignoreCase = true) }
    }

    val sectionVisibility = listOf(
        "general" to matches("general", "profile", "name", "language", "urdu", "english"),
        "appearance" to matches("appearance", "theme", "dark", "light", "accent", "color", "material you", "dashboard"),
        "providers" to matches("ai", "providers", "models", "gemini", "openai", "routing"),
        "api" to matches("api", "management", "keys", "search", "tavily", "google cse", "keystore"),
        "voice" to matches("voice", "speech", "tts", "wake", "hello pda", "microphone"),
        "memory" to matches("memory", "personal memory", "auto suggest"),
        "privacy" to matches("privacy", "security", "lockdown", "pii", "redaction", "history"),
        "automations" to matches("automations", "rules", "schedule", "agent", "emergency"),
        "notifications" to matches("notifications", "reminders", "alerts"),
        "integrations" to matches("integrations", "github", "webhook", "workspace", "apps"),
        "backup" to matches("data", "backup", "restore", "export", "import", "json"),
        "permissions" to matches("permissions", "microphone", "calendar", "contacts", "location"),
        "storage" to matches("storage", "database", "sqlite", "clear", "cache"),
        "advanced" to matches("advanced", "reset", "audit", "logs"),
        "about" to matches("about", "pda", "version", "help", "support"),
        "optional" to matches("optional", "focus", "distraction", "blocking", "exam", "study", "planner")
    )
    val anyMatches = sectionVisibility.any { it.second }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("settings_screen"),
        contentPadding = PaddingValues(PdaSpacing.md),
        verticalArrangement = Arrangement.spacedBy(PdaSpacing.md)
    ) {
        item(key = "settings_search") {
            Column(verticalArrangement = Arrangement.spacedBy(PdaSpacing.xs)) {
                PdaSearchField(
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                    placeholder = "Search settings (theme, API, privacy, voice, backup...)",
                    testTag = "settings_search_input"
                )
                state.backupMessage?.let { msg ->
                    val isLocked = msg.contains("Security Center", ignoreCase = true)
                    PdaStatusChip(
                        label = msg,
                        containerColor = if (isLocked) {
                            MaterialTheme.colorScheme.errorContainer
                        } else {
                            MaterialTheme.colorScheme.primaryContainer
                        },
                        contentColor = if (isLocked) {
                            MaterialTheme.colorScheme.onErrorContainer
                        } else {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        }
                    )
                    if (isLocked) {
                        PdaSecondaryButton(
                            label = "Open Security Center",
                            icon = Icons.Rounded.Security,
                            onClick = { onNavigate(PdaRoute.SecurityCenter) },
                            modifier = Modifier.testTag("settings_open_security_center_button")
                        )
                    }
                }
            }
        }

        if (!anyMatches) {
            item(key = "settings_no_match") {
                PdaEmptyState(
                    icon = Icons.Rounded.Tune,
                    title = "No matching settings",
                    description = "Try searching for theme, voice, privacy, API, backup, or storage.",
                    actionLabel = "Clear Search",
                    onAction = { searchQuery = "" }
                )
            }
        }

        // 1. General
        if (sectionVisibility[0].second) {
            item(key = "sec_general") {
                SettingsSectionCard(
                    title = "General",
                    subtitle = "Profile name and assistant language",
                    icon = Icons.Rounded.Person,
                    testTag = "settings_section_general"
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(PdaSpacing.xs)
                    ) {
                        OutlinedTextField(
                            value = nameInput,
                            onValueChange = { nameInput = it },
                            label = { Text("Display Name") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        PdaPrimaryButton(
                            label = "Save",
                            onClick = { viewModel.updateUserName(nameInput) }
                        )
                    }
                    Spacer(modifier = Modifier.height(PdaSpacing.xs))
                    Text("Assistant Language", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AssistantLanguage.entries.forEach { lang ->
                            FilterChip(
                                selected = prefs.language == lang,
                                onClick = { viewModel.updateLanguage(lang) },
                                label = { Text(lang.label) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            )
                        }
                    }
                }
            }
        }

        // 2. Appearance
        if (sectionVisibility[1].second) {
            item(key = "sec_appearance") {
                SettingsSectionCard(
                    title = "Appearance",
                    subtitle = "Theme mode, accent colors, and dashboard layout",
                    icon = Icons.Rounded.Palette,
                    testTag = "settings_section_appearance"
                ) {
                    Text("Theme Mode", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ThemeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = prefs.themeMode == mode,
                                onClick = { viewModel.updateThemeMode(mode) },
                                label = { Text(mode.label) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(PdaSpacing.xs))
                    Text("Accent Palette", style = MaterialTheme.typography.labelLarge)
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        AccentPalette.entries.forEach { palette ->
                            val selected = prefs.accentPalette == palette
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .clickable { viewModel.updateAccentPalette(palette) },
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(palette.primaryDark)
                                        .border(
                                            width = if (selected) 3.dp else 1.dp,
                                            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant,
                                            shape = CircleShape
                                        )
                                )
                            }
                        }
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        PdaSwitchRow(
                            title = "Material You Dynamic Color",
                            subtitle = "Match Android system wallpaper tones",
                            checked = prefs.useDynamicColor,
                            onCheckedChange = viewModel::updateUseDynamicColor
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    PdaSecondaryButton(
                        label = "Edit Home Dashboard Widgets",
                        icon = Icons.Rounded.DashboardCustomize,
                        onClick = { onNavigate(PdaRoute.EditDashboard) }
                    )
                }
            }
        }

        // 3. AI Providers & Models
        if (sectionVisibility[2].second) {
            item(key = "sec_providers") {
                val activeCount = apiState?.providers?.count { it.enabled } ?: 1
                val defaultName = apiState?.providers?.firstOrNull { it.isDefault }?.let { "${it.name} (${it.modelName})" }
                    ?: "Firebase Gemini (Built-in)"
                SettingsSectionCard(
                    title = "AI Providers & Models",
                    subtitle = "$activeCount enabled • Default: $defaultName",
                    icon = Icons.Rounded.AutoAwesome,
                    testTag = "settings_section_providers"
                ) {
                    Text(
                        text = "Built-in Gemini uses Firebase AI Logic with App Check attestation. Add OpenAI-compatible or custom HTTPS models anytime.",
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalPdaColors.current.success
                    )
                    Spacer(modifier = Modifier.height(PdaSpacing.xs))
                    PdaPrimaryButton(
                        label = "Configure Models & Routing",
                        icon = Icons.Rounded.Key,
                        onClick = { onNavigate(PdaRoute.ApiManagement) }
                    )
                }
            }
        }

        // 4. API Management
        if (sectionVisibility[3].second) {
            item(key = "sec_api") {
                SettingsSectionCard(
                    title = "API Management",
                    subtitle = "Search providers and Keystore-encrypted API credentials",
                    icon = Icons.Rounded.Key,
                    testTag = "settings_section_api"
                ) {
                    Text("Web Search Provider", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SearchProviderType.entries.forEach { p ->
                            FilterChip(
                                selected = prefs.searchProvider == p,
                                onClick = { viewModel.updateSearchProvider(p) },
                                label = { Text(p.label) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(PdaSpacing.xs))
                    Text(
                        text = "Encrypted at rest with Android Keystore AES-256-GCM.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedTextField(
                        value = tavilyKeyInput,
                        onValueChange = { tavilyKeyInput = it },
                        label = { Text(if (state.hasTavilyKey) "Tavily Key (Configured)" else "Tavily API Key") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PdaSecondaryButton(
                            label = "Save Tavily Key",
                            onClick = {
                                viewModel.saveTavilyKey(tavilyKeyInput)
                                tavilyKeyInput = ""
                            }
                        )
                        if (state.hasTavilyKey) {
                            PdaDestructiveButton(label = "Clear", onClick = { viewModel.saveTavilyKey("") })
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = cseKeyInput,
                        onValueChange = { cseKeyInput = it },
                        label = { Text(if (state.hasGoogleCseCredentials) "Google CSE Key (Configured)" else "Google CSE API Key") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedTextField(
                        value = cseCxInput,
                        onValueChange = { cseCxInput = it },
                        label = { Text("Google CSE Engine ID (cx)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PdaSecondaryButton(
                            label = "Save Google CSE",
                            onClick = {
                                viewModel.saveGoogleCseCredentials(cseKeyInput, cseCxInput)
                                cseKeyInput = ""
                                cseCxInput = ""
                            }
                        )
                        PdaSecondaryButton(
                            label = "AI APIs",
                            onClick = { onNavigate(PdaRoute.ApiManagement) }
                        )
                    }
                }
            }
        }

        // 5. Voice & Speech
        if (sectionVisibility[4].second) {
            item(key = "sec_voice") {
                SettingsSectionCard(
                    title = "Voice & Speech",
                    subtitle = "Text-to-speech playback and \"Hello PDA\" wake trigger",
                    icon = Icons.Rounded.RecordVoiceOver,
                    testTag = "settings_section_voice"
                ) {
                    PdaSwitchRow(
                        title = "Speak AI Responses (TTS)",
                        subtitle = "Read assistant replies aloud after voice prompts",
                        checked = prefs.ttsEnabled,
                        onCheckedChange = { viewModel.updateTtsSettings(it, speechRate) }
                    )
                    Text("Speech Rate: ${"%.1f".format(speechRate)}x", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = speechRate,
                        onValueChange = { speechRate = it },
                        valueRange = 0.6f..1.5f,
                        onValueChangeFinished = { viewModel.updateTtsSettings(prefs.ttsEnabled, speechRate) }
                    )
                    PdaSwitchRow(
                        title = "In-App \"Hey PDA\" / \"Hello PDA\" Wake Phrase",
                        subtitle = "Detects \"Hey PDA\" or \"Hello PDA\" while mic is active inside Assistant",
                        checked = prefs.inAppWakePhraseEnabled,
                        onCheckedChange = viewModel::updateInAppWakePhrase
                    )
                    PdaSwitchRow(
                        title = "Route Voice Commands",
                        subtitle = "Forward \"Hey PDA ...\" / \"Hello PDA ...\" spoken queries directly to PDA",
                        checked = prefs.voiceCommandRoutingEnabled,
                        onCheckedChange = viewModel::updateVoiceCommandRoutingEnabled
                    )
                    PdaSwitchRow(
                        title = "Dedicated Offline Mode",
                        subtitle = "Pause cloud AI/integrations and run deterministic local engine / Local LLM",
                        checked = prefs.offlineModeEnabled,
                        onCheckedChange = viewModel::updateOfflineMode
                    )
                    Text(
                        text = "Android 15/16 & Samsung One UI note: background and lockscreen microphone wake may be restricted by OS power policies. Use the in-app mic button or opt-in Foreground Listener when needed.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        PdaSecondaryButton(
                            label = "Opt-In Wake & Phone Control",
                            onClick = { onNavigate(PdaRoute.PhoneControl) }
                        )
                        PdaSecondaryButton(
                            label = "Offline & Local AI",
                            onClick = { onNavigate(PdaRoute.OfflineSystem) }
                        )
                    }
                }
            }
        }

        // 6. Memory
        if (sectionVisibility[5].second) {
            item(key = "sec_memory") {
                val approvedCount = state.memories.count { it.userApproved }
                val pendingCount = state.memories.count { !it.userApproved }
                val memorySubtitle = if (pendingCount > 0) {
                    "$approvedCount approved • $pendingCount pending review"
                } else {
                    "$approvedCount approved personal facts stored"
                }
                SettingsSectionCard(
                    title = "Memory",
                    subtitle = memorySubtitle,
                    icon = Icons.Rounded.Psychology,
                    testTag = "settings_section_memory"
                ) {
                    PdaSwitchRow(
                        title = "Enable Persistent AI Memory",
                        subtitle = "Allow PDA to reference approved personal facts",
                        checked = prefs.memoryEnabled,
                        onCheckedChange = viewModel::updateMemoryEnabled
                    )
                    PdaSwitchRow(
                        title = "Auto-Suggest Memories",
                        subtitle = "Suggest saving important preferences during chat",
                        checked = prefs.memoryAutoSuggest,
                        onCheckedChange = { viewModel.updatePrivacySettings(it, prefs.saveConversationHistory) }
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    PdaSecondaryButton(
                        label = "Manage Saved Memories",
                        onClick = { onNavigate(PdaRoute.Memory) }
                    )
                }
            }
        }

        // 7. Privacy & Security
        if (sectionVisibility[6].second) {
            item(key = "sec_privacy") {
                SettingsSectionCard(
                    title = "Privacy & Security",
                    subtitle = if (prefs.masterExternalLockdown) "Master Lockdown ON" else prefs.privacyMode.label,
                    icon = Icons.Rounded.Security,
                    testTag = "settings_section_privacy"
                ) {
                    PdaSwitchRow(
                        title = "Save Conversation History",
                        subtitle = "Keep past chat threads in local Room database",
                        checked = prefs.saveConversationHistory,
                        onCheckedChange = { viewModel.updatePrivacySettings(prefs.memoryAutoSuggest, it) }
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        PdaPrimaryButton(
                            label = "Owner Security Center (Code A / B)",
                            icon = Icons.Rounded.VerifiedUser,
                            onClick = { onNavigate(PdaRoute.SecurityCenter) }
                        )
                        PdaSecondaryButton(
                            label = "Open Privacy Center",
                            icon = Icons.Rounded.Security,
                            onClick = { onNavigate(PdaRoute.PrivacyCenter) }
                        )
                    }
                }
            }
        }

        // 8. Automations
        if (sectionVisibility[7].second) {
            item(key = "sec_automations") {
                SettingsSectionCard(
                    title = "Automations",
                    subtitle = if (prefs.emergencyAutomationShutdown) "Emergency Shutdown Active" else "Scheduled triggers & agent approval policy",
                    icon = Icons.Rounded.Bolt,
                    testTag = "settings_section_automations"
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PdaSecondaryButton(
                            label = "Automation Center",
                            onClick = { onNavigate(PdaRoute.Automations) }
                        )
                        PdaSecondaryButton(
                            label = "Agent Audit Log",
                            onClick = { onNavigate(PdaRoute.AuditLog) }
                        )
                    }
                }
            }
        }

        // 9. Notifications
        if (sectionVisibility[8].second) {
            item(key = "sec_notifications") {
                SettingsSectionCard(
                    title = "Notifications",
                    subtitle = "Reminders and automation digest alerts",
                    icon = Icons.Rounded.Notifications,
                    testTag = "settings_section_notifications"
                ) {
                    PdaSwitchRow(
                        title = "Enable Notifications",
                        subtitle = "Show local notifications for due reminders and rules",
                        checked = prefs.notificationsEnabled,
                        onCheckedChange = viewModel::updateNotificationsEnabled
                    )
                }
            }
        }

        // 10. Integrations
        if (sectionVisibility[9].second) {
            item(key = "sec_integrations") {
                SettingsSectionCard(
                    title = "Integrations",
                    subtitle = "${state.integrations.size} connected services & device intents",
                    icon = Icons.Rounded.Extension,
                    testTag = "settings_section_integrations"
                ) {
                    PdaSecondaryButton(
                        label = "Manage Integrations",
                        onClick = { onNavigate(PdaRoute.Integrations) }
                    )
                }
            }
        }

        // 11. Data & Backup
        if (sectionVisibility[10].second) {
            item(key = "sec_backup") {
                val driveConnected = state.integrations.any {
                    it.integrationType == IntegrationKind.GOOGLE_DRIVE.name && it.isConnected
                }
                SettingsSectionCard(
                    title = "Data & Backup",
                    subtitle = if (driveConnected) {
                        "Export/restore local JSON or optionally upload to Google Drive"
                    } else {
                        "Export or restore all local Room records as JSON (Google Drive optional)"
                    },
                    icon = Icons.Rounded.Backup,
                    testTag = "settings_section_backup"
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PdaPrimaryButton(
                            label = "Export JSON",
                            icon = Icons.Rounded.Upload,
                            onClick = {
                                if (!viewModel.canExportFullBackup()) {
                                    viewModel.setBackupMessage(
                                        "Locked: Unlock both Owner Code A and Code B in Security Center before exporting a full backup."
                                    )
                                } else {
                                    exportLauncher.launch("pda_backup.json")
                                }
                            }
                        )
                        PdaSecondaryButton(
                            label = "Restore JSON",
                            icon = Icons.Rounded.Download,
                            onClick = {
                                if (!viewModel.canExportFullBackup()) {
                                    viewModel.setBackupMessage(
                                        "Locked: Unlock both Owner Code A and Code B in Security Center before restoring a full backup."
                                    )
                                } else {
                                    importLauncher.launch(arrayOf("application/json", "*/*"))
                                }
                            }
                        )
                        if (driveConnected) {
                            PdaSecondaryButton(
                                label = "Backup to Drive",
                                icon = Icons.Rounded.Backup,
                                onClick = { viewModel.backupToConnectedDrive() }
                            )
                        }
                    }
                }
            }
        }

        // 12. Permissions
        if (sectionVisibility[11].second) {
            item(key = "sec_permissions") {
                SettingsSectionCard(
                    title = "Permissions",
                    subtitle = "4-Tier Action Governance, Runtime Permissions & Android Services",
                    icon = Icons.Rounded.Security,
                    testTag = "settings_section_permissions"
                ) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        PdaSecondaryButton(
                            label = "4-Tier Permissions Center",
                            onClick = { onNavigate(PdaRoute.PermissionsCenter) }
                        )
                        PdaSecondaryButton(
                            label = "Android Runtime Permissions",
                            onClick = { onNavigate(PdaRoute.Integrations) }
                        )
                    }
                }
            }
        }

        // 13. Storage
        if (sectionVisibility[12].second) {
            item(key = "sec_storage") {
                SettingsSectionCard(
                    title = "Storage",
                    subtitle = state.localStorageLabel,
                    icon = Icons.Rounded.Storage,
                    testTag = "settings_section_storage"
                ) {
                    Text(
                        text = "${state.conversations.size} conversations • ${state.memories.size} memories • ${state.knowledgeDocs.size} documents",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(PdaSpacing.xs))
                    PdaDestructiveButton(
                        label = "Clear All Chat History",
                        icon = Icons.Rounded.DeleteSweep,
                        onClick = { showConfirmClearHistory = true }
                    )
                }
            }
        }

        // 14. Advanced Settings
        if (sectionVisibility[13].second) {
            item(key = "sec_advanced") {
                SettingsSectionCard(
                    title = "Advanced Settings",
                    subtitle = "Audit logs, UI reset, and developer diagnostics",
                    icon = Icons.Rounded.Tune,
                    testTag = "settings_section_advanced"
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PdaSecondaryButton(
                            label = "Agent Audit Log",
                            onClick = { onNavigate(PdaRoute.AuditLog) }
                        )
                        PdaDestructiveButton(
                            label = "Reset UI Preferences",
                            icon = Icons.Rounded.RestartAlt,
                            onClick = { showConfirmResetUi = true }
                        )
                    }
                }
            }
        }

        // 15. Optional Study & Focus Features (Default OFF)
        if (sectionVisibility[15].second) {
            item(key = "sec_optional_features") {
                SettingsSectionCard(
                    title = "Optional Features (Default OFF)",
                    subtitle = "Enable Focus Distraction Monitoring or Exam & Study Planner only if you need them",
                    icon = Icons.Rounded.School,
                    testTag = "settings_section_optional"
                ) {
                    PdaSwitchRow(
                        title = "Focus Distraction Monitoring",
                        subtitle = "Uses UsageStats during active Focus sessions to log distraction switches & alert you",
                        checked = prefs.focusBlockingFeatureEnabled,
                        onCheckedChange = viewModel::updateFocusBlockingFeatureEnabled
                    )
                    PdaSwitchRow(
                        title = "Exam & Study Planner",
                        subtitle = "Exam deadlines, chapter readiness & AI timetable builder",
                        checked = prefs.examPlannerEnabled,
                        onCheckedChange = viewModel::updateExamPlannerEnabled
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        PdaSecondaryButton(
                            label = "Open Focus Mode",
                            onClick = { onNavigate(PdaRoute.FocusMode) }
                        )
                        PdaSecondaryButton(
                            label = "Open Exam Planner",
                            onClick = { onNavigate(PdaRoute.ExamPlanner) }
                        )
                        PdaSecondaryButton(
                            label = "AI Image Studio",
                            onClick = { onNavigate(PdaRoute.ImageStudio) }
                        )
                    }
                }
            }
        }

        // 16. About PDA
        if (sectionVisibility[14].second) {
            item(key = "sec_about") {
                SettingsSectionCard(
                    title = "About PDA",
                    subtitle = "Personal Digital Assistant • v${BuildConfig.VERSION_NAME}",
                    icon = Icons.Rounded.Info,
                    testTag = "settings_section_about"
                ) {
                    Text(
                        text = "Package: ${BuildConfig.APPLICATION_ID}\nAll personal records live locally in SQLite (Room) with Keystore-encrypted API keys.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(PdaSpacing.xs))
                    PdaSecondaryButton(
                        label = "Help, Shortcuts & Guide",
                        icon = Icons.AutoMirrored.Rounded.HelpOutline,
                        onClick = { onNavigate(PdaRoute.HelpAbout) }
                    )
                }
            }
        }
    }

    if (showConfirmClearHistory) {
        PdaConfirmDialog(
            title = "Clear All Chat History?",
            message = "Delete all ${state.conversations.size} saved conversations? Saved personal memories and tasks are kept.",
            confirmLabel = "Clear All",
            onConfirm = {
                viewModel.clearAllConversations()
                showConfirmClearHistory = false
            },
            onDismiss = { showConfirmClearHistory = false }
        )
    }

    if (showConfirmResetUi) {
        PdaConfirmDialog(
            title = "Reset UI Preferences?",
            message = "Restores default theme, accent palette, speech rate, and Home dashboard layout. Your data and API keys remain intact.",
            confirmLabel = "Reset",
            isDestructive = false,
            onConfirm = {
                viewModel.resetUiPreferences()
                showConfirmResetUi = false
            },
            onDismiss = { showConfirmResetUi = false }
        )
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    testTag: String,
    content: @Composable () -> Unit
) {
    PdaCard(modifier = Modifier.testTag(testTag)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(PdaSpacing.sm),
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(modifier = Modifier.height(PdaSpacing.sm))
        content()
    }
}
