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
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.DashboardCustomize
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Security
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

    val sectionVisibility = mapOf(
        "services" to matches("services", "automation", "local ai", "offline system", "connected accounts", "google workspace", "providers", "privacy", "help"),
        "general" to matches("general", "profile", "name", "language", "urdu", "english"),
        "appearance" to matches("appearance", "theme", "dark", "light", "accent", "color", "material you", "dashboard"),
        "ai_api" to matches("ai", "providers", "models", "gemini", "openai", "routing", "api", "management", "keys", "search", "tavily", "google cse", "keystore"),
        "voice" to matches("voice", "speech", "tts", "wake", "hello pda", "microphone", "offline", "local llm"),
        "privacy" to matches("privacy", "security", "lockdown", "pii", "redaction", "history", "memory", "permissions", "notifications", "alerts", "reminders"),
        "optional" to matches("optional", "focus", "distraction", "blocking", "exam", "study", "planner"),
        "backup" to matches("data", "backup", "restore", "export", "import", "json", "storage", "database", "sqlite", "clear", "cache", "advanced", "reset", "audit"),
        "about" to matches("about", "pda", "version", "help", "support")
    )
    val anyMatches = sectionVisibility.values.any { it }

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

        // Workspace services and advanced configuration are grouped here,
        // rather than spreading separate settings destinations through the drawer.
        if (sectionVisibility["services"] == true) {
            item(key = "settings_services") {
                SettingsSectionCard(
                    title = "PDA Services & Connections",
                    subtitle = "Manage automation, local AI, accounts, privacy and providers",
                    icon = Icons.Rounded.Tune,
                    testTag = "settings_section_services"
                ) {
                    PdaSecondaryButton(
                        label = "Automation",
                        icon = Icons.Rounded.Bolt,
                        onClick = { onNavigate(PdaRoute.Automations) },
                        modifier = Modifier.testTag("settings_open_automation")
                    )
                    PdaSecondaryButton(
                        label = "Local AI & Models",
                        icon = Icons.Rounded.CloudOff,
                        onClick = { onNavigate(PdaRoute.OfflineSystem) },
                        modifier = Modifier.testTag("settings_open_local_ai")
                    )
                    PdaSecondaryButton(
                        label = "Connected Accounts",
                        icon = Icons.Rounded.CloudQueue,
                        onClick = { onNavigate(PdaRoute.GoogleAccountsHub) },
                        modifier = Modifier.testTag("settings_open_connected_accounts")
                    )
                    PdaSecondaryButton(
                        label = "Privacy & Security",
                        icon = Icons.Rounded.Security,
                        onClick = { onNavigate(PdaRoute.PrivacyCenter) },
                        modifier = Modifier.testTag("settings_open_privacy")
                    )
                    PdaSecondaryButton(
                        label = "AI Providers & Models",
                        icon = Icons.Rounded.Key,
                        onClick = { onNavigate(PdaRoute.ApiManagement) },
                        modifier = Modifier.testTag("settings_open_providers")
                    )
                    PdaSecondaryButton(
                        label = "Help & Support",
                        icon = Icons.AutoMirrored.Rounded.HelpOutline,
                        onClick = { onNavigate(PdaRoute.HelpAbout) },
                        modifier = Modifier.testTag("settings_open_help")
                    )
                }
            }
        }

        // 1. General
        if (sectionVisibility["general"] == true) {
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
        if (sectionVisibility["appearance"] == true) {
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

        // 3. AI Models, Search & API Keys
        if (sectionVisibility["ai_api"] == true) {
            item(key = "sec_api") {
                val activeCount = apiState?.providers?.count { it.enabled } ?: 1
                val defaultName = apiState?.providers?.firstOrNull { it.isDefault }?.let { "${it.name} (${it.modelName})" }
                    ?: "Gemini REST (not configured)"
                SettingsSectionCard(
                    title = "AI Models, Search & Keys",
                    subtitle = "$activeCount enabled • Default: $defaultName",
                    icon = Icons.Rounded.Key,
                    testTag = "settings_section_api"
                ) {
                    Text(
                        text = "Gemini REST uses the API key you configure. Provider credentials are encrypted with Android Keystore AES-256-GCM.",
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalPdaColors.current.success
                    )
                    Spacer(modifier = Modifier.height(PdaSpacing.xs))
                    PdaPrimaryButton(
                        label = "Manage AI Providers & Models",
                        icon = Icons.Rounded.Key,
                        onClick = { onNavigate(PdaRoute.ApiManagement) }
                    )
                    Spacer(modifier = Modifier.height(PdaSpacing.sm))
                    Text("Web Search Provider", style = MaterialTheme.typography.labelLarge)
                    Text(
                        text = "Tavily and Google Custom Search are external API services and may incur provider charges after any free quota. PDA does not process payments. Open Knowledge (Wikipedia) is the no-API-key option.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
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
                    PdaSecondaryButton(
                        label = "Save Google CSE",
                        onClick = {
                            viewModel.saveGoogleCseCredentials(cseKeyInput, cseCxInput)
                            cseKeyInput = ""
                            cseCxInput = ""
                        }
                    )
                }
            }
        }

        // 4. Voice, Wake & Offline Mode
        if (sectionVisibility["voice"] == true) {
            item(key = "sec_voice") {
                SettingsSectionCard(
                    title = "Voice, Wake & Offline",
                    subtitle = "Text-to-speech playback, wake phrase, and offline engine",
                    icon = Icons.Rounded.RecordVoiceOver,
                    testTag = "settings_section_voice"
                ) {
                    PdaSwitchRow(
                        title = "Speak AI Responses (TTS)",
                        subtitle = "Read assistant replies aloud",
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
                        subtitle = "Detects wake phrase when listening inside Assistant",
                        checked = prefs.inAppWakePhraseEnabled,
                        onCheckedChange = viewModel::updateInAppWakePhrase
                    )
                    PdaSwitchRow(
                        title = "Route Voice Commands",
                        subtitle = "Forward \"Hey PDA ...\" spoken queries directly to PDA",
                        checked = prefs.voiceCommandRoutingEnabled,
                        onCheckedChange = viewModel::updateVoiceCommandRoutingEnabled
                    )
                    PdaSwitchRow(
                        title = "Dedicated Offline Mode",
                        subtitle = "Pause cloud AI and run deterministic local engine / Local LLM",
                        checked = prefs.offlineModeEnabled,
                        onCheckedChange = viewModel::updateOfflineMode
                    )
                    Text(
                        text = "Android 15/16 note: background mic wake may be restricted by OS power policies. Tap the chat Mic button for instant live dictation anytime.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // 5. Privacy, Memory & Notifications
        if (sectionVisibility["privacy"] == true) {
            item(key = "sec_privacy") {
                val approvedCount = state.memories.count { it.userApproved }
                SettingsSectionCard(
                    title = "Privacy, Memory & Safety",
                    subtitle = if (prefs.masterExternalLockdown) {
                        "Master Lockdown ON • $approvedCount saved memories"
                    } else {
                        "${prefs.privacyMode.label} • $approvedCount saved memories"
                    },
                    icon = Icons.Rounded.Security,
                    testTag = "settings_section_privacy"
                ) {
                    PdaSwitchRow(
                        title = "Save Conversation History",
                        subtitle = "Keep past chat threads in local Room database",
                        checked = prefs.saveConversationHistory,
                        onCheckedChange = { viewModel.updatePrivacySettings(prefs.memoryAutoSuggest, it) }
                    )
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
                    PdaSwitchRow(
                        title = "Reminder & Automation Notifications",
                        subtitle = "Show local alerts for due reminders and rule runs",
                        checked = prefs.notificationsEnabled,
                        onCheckedChange = viewModel::updateNotificationsEnabled
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PdaPrimaryButton(
                            label = "Owner Security (Code A/B)",
                            icon = Icons.Rounded.VerifiedUser,
                            onClick = { onNavigate(PdaRoute.SecurityCenter) }
                        )
                        PdaSecondaryButton(
                            label = "Privacy Center",
                            icon = Icons.Rounded.Security,
                            onClick = { onNavigate(PdaRoute.PrivacyCenter) }
                        )
                        PdaSecondaryButton(
                            label = "4-Tier Permissions",
                            onClick = { onNavigate(PdaRoute.PermissionsCenter) }
                        )
                        PdaSecondaryButton(
                            label = "Saved Memories ($approvedCount)",
                            onClick = { onNavigate(PdaRoute.Memory) }
                        )
                    }
                }
            }
        }

        // 6. Optional Modules (Default OFF)
        if (sectionVisibility["optional"] == true) {
            item(key = "sec_optional_features") {
                SettingsSectionCard(
                    title = "Optional Modules (Default OFF)",
                    subtitle = "Enable Focus Distraction Monitoring or Exam Planner only when needed",
                    icon = Icons.Rounded.School,
                    testTag = "settings_section_optional"
                ) {
                    PdaSwitchRow(
                        title = "Focus Distraction Monitoring",
                        subtitle = "Uses UsageStats during active Focus sessions to log distraction switches",
                        checked = prefs.focusBlockingFeatureEnabled,
                        onCheckedChange = viewModel::updateFocusBlockingFeatureEnabled
                    )
                    PdaSwitchRow(
                        title = "Exam & Study Planner",
                        subtitle = "Exam deadlines, chapter readiness & AI timetable builder",
                        checked = prefs.examPlannerEnabled,
                        onCheckedChange = viewModel::updateExamPlannerEnabled
                    )
                }
            }
        }

        // 7. Data, Storage & Backup
        if (sectionVisibility["backup"] == true) {
            item(key = "sec_backup") {
                val driveConnected = state.integrations.any {
                    it.integrationType == IntegrationKind.GOOGLE_DRIVE.name && it.isConnected
                }
                SettingsSectionCard(
                    title = "Data, Storage & Backup",
                    subtitle = "${state.localStorageLabel} • ${state.conversations.size} chats • ${state.knowledgeDocs.size} docs",
                    icon = Icons.Rounded.Backup,
                    testTag = "settings_section_backup"
                ) {
                    Text(
                        text = if (driveConnected) {
                            "Export/restore encrypted-safe JSON backups locally or upload to connected Google Drive."
                        } else {
                            "Export or restore all local Room records as JSON anytime."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(6.dp))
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
                        PdaDestructiveButton(
                            label = "Clear Chat History",
                            icon = Icons.Rounded.DeleteSweep,
                            onClick = { showConfirmClearHistory = true }
                        )
                        PdaDestructiveButton(
                            label = "Reset UI",
                            icon = Icons.Rounded.RestartAlt,
                            onClick = { showConfirmResetUi = true }
                        )
                    }
                }
            }
        }

        // 8. About PDA
        if (sectionVisibility["about"] == true) {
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
