package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.ui.theme.AccentPalette
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.pdaDataStore: DataStore<Preferences> by preferencesDataStore(name = "pda_user_preferences")

enum class AssistantLanguage(val label: String, val localeTag: String) {
    ENGLISH("English", "en-US"),
    URDU("Urdu (اردو)", "ur-PK"),
    ROMAN_URDU("Roman Urdu", "en-PK");

    companion object {
        fun fromName(name: String): AssistantLanguage =
            entries.firstOrNull { it.name == name } ?: ENGLISH
    }
}

enum class SearchProviderType(val label: String, val requiresKey: Boolean) {
    WIKIPEDIA_OPEN("Open Knowledge (Wikipedia)", false),
    TAVILY_WEB("Tavily Web Search API", true),
    GOOGLE_CSE("Google Custom Search API", true);

    companion object {
        fun fromName(name: String): SearchProviderType =
            entries.firstOrNull { it.name == name } ?: WIKIPEDIA_OPEN
    }
}

enum class PrivacyMode(val label: String, val summary: String) {
    LOCAL_PRIVATE(
        "Local Private Mode",
        "100% on-device data. Blocks all external AI requests, web searches, and cloud sync."
    ),
    AI_PROCESSING(
        "AI Processing Mode",
        "Minimizes prompt context, redacts PII & sensitive memories, and shows active AI provider."
    ),
    CONTROLLED_CLOUD(
        "Controlled Cloud Mode",
        "Shares only the data categories you explicitly permit with active AI/cloud integrations."
    );

    companion object {
        fun fromName(name: String): PrivacyMode =
            entries.firstOrNull { it.name == name } ?: AI_PROCESSING
    }
}

@Serializable
data class PrivacyCategoryPermissions(
    val shareConversationsWithAi: Boolean = true,
    val shareMemoriesWithAi: Boolean = true,
    val shareSensitiveMemories: Boolean = false,
    val shareTasksAndSchedule: Boolean = true,
    val shareFinanceSummary: Boolean = false,
    val shareDocumentsContext: Boolean = true,
    val allowContactsTool: Boolean = true,
    val allowCalendarTool: Boolean = true,
    val allowLocationTool: Boolean = false,
    val allowExternalAi: Boolean = true,
    val allowExternalSearch: Boolean = true,
    val allowExternalIntegrations: Boolean = true,
    val redactPiiInPrompts: Boolean = true,
    val shareNotificationsWithAi: Boolean = false
)

@Serializable
data class ModelRoutingConfig(
    val chatProviderId: Long = 0L,
    val researchProviderId: Long = 0L,
    val summaryProviderId: Long = 0L,
    val reasoningProviderId: Long = 0L,
    val multimodalProviderId: Long = 0L,
    val fallbackProviderId: Long = 0L,
    val fallbackProviderIds: List<Long> = emptyList()
)

enum class CloudStoragePolicy(val label: String, val description: String) {
    LOCAL_ONLY("Local Only", "Keep media and files solely on your phone unless you manually upload."),
    CLOUD_PREFERRED_LOCAL_CACHE(
        "Cloud-Preferred + Local Cache",
        "Keep lightweight local cache for fast viewing while tracking files in Google Drive."
    ),
    CLOUD_ONLY_SELECTED(
        "Cloud-Only Selected Files",
        "Store chosen items on Google Drive; manually release local copies only after upload verification."
    ),
    MANUAL("Manual Control", "Every upload, download, and local cache cleanup requires explicit action.");

    companion object {
        fun fromName(name: String): CloudStoragePolicy =
            entries.firstOrNull { it.name == name } ?: CLOUD_PREFERRED_LOCAL_CACHE
    }
}

@Serializable
data class WorkspacePrivacySettings(
    val allowGmailRead: Boolean = true,
    val allowGmailAttachments: Boolean = true,
    val allowDriveBrowse: Boolean = true,
    val allowDriveDownload: Boolean = true,
    val allowDriveUpload: Boolean = true,
    val allowAiGmailAccess: Boolean = false,
    val allowAiDriveAccess: Boolean = false,
    val allowScheduledCloudBackup: Boolean = false,
    val allowHtmlRemoteImages: Boolean = false
)

@Serializable
data class ScheduledBackupConfig(
    val enabled: Boolean = false,
    val accountKey: String = "",
    val frequencyHours: Int = 24,
    val folderId: String = "root",
    val folderName: String = "My Drive (Root)",
    val categoriesCsv: String = "tasks,notes,projects,memories,learning,finance,conversations,settings,automations,dynamicPages",
    val retentionCount: Int = 5,
    val wifiOnly: Boolean = true,
    val lastAttemptMillis: Long = 0L,
    val lastSuccessMillis: Long = 0L,
    val lastStatus: String = "Disabled",
    val nextScheduledMillis: Long = 0L
)

enum class DashboardWidgetId(
    val defaultTitle: String,
    val description: String,
    val category: String
) {
    HERO_AI_ASSISTANT("PDA Assistant", "Quick prompt bar, voice input, and latest thread", "AI & Intelligence"),
    TODAY_OVERVIEW("Today's Overview", "Due tasks, upcoming events, and active reminders", "Productivity"),
    QUICK_ACTIONS("Quick Actions", "One-tap creation for tasks, notes, reminders, and AI", "Productivity"),
    AUTOMATION_STATUS("Automation & Agent", "Active rules, recent runs, and safety status", "Automation"),
    PRODUCTIVITY_STATS("Productivity Overview", "Goals, habits, projects, and weekly pulse", "Productivity"),
    CALENDAR_UPCOMING("Upcoming Schedule", "Today's planner schedule and time blocks", "Schedule"),
    REMINDERS_ACTIVE("Active Reminders", "Scheduled and snoozed reminders", "Schedule"),
    GOALS_PROGRESS("Goals Progress", "Active goals and completion milestones", "Productivity"),
    HABITS_TRACKER("Habits Streak", "Daily habit check-ins and streak status", "Productivity"),
    RECENT_PROJECTS("Active Projects", "Current workspace projects and status", "Workspace"),
    RECENT_NOTES("Recent Notes", "Latest pinned and edited personal notes", "Workspace"),
    FINANCE_SNAPSHOT("Finance Snapshot", "Monthly income, expenses, and PKR budget", "Finance"),
    LEARNING_PULSE("Learning & Focus", "Active subjects and weekly study minutes", "Learning"),
    NOTIFICATIONS_FEED("Recent Alerts & Runs", "Latest automation executions and system digests", "Automation")
}

enum class WidgetSize { COMPACT, EXPANDED }

@Serializable
data class DashboardWidgetConfig(
    val id: String,
    val visible: Boolean = true,
    val size: String = WidgetSize.EXPANDED.name,
    val showSubtitle: Boolean = true
)

@Serializable
data class PendingLocalDownloadSpec(
    val modelId: String,
    val displayName: String,
    val url: String,
    val expectedSha256: String = "",
    val minRamGb: Int = 4,
    val totalBytes: Long = 0L,
    val isPaused: Boolean = false,
    val lastError: String = ""
)

@Serializable
data class UserPreferences(
    val userName: String = "Alex",
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val accentPalette: AccentPalette = AccentPalette.INDIGO_NEURAL,
    val useDynamicColor: Boolean = false,
    val language: AssistantLanguage = AssistantLanguage.ENGLISH,
    val ttsEnabled: Boolean = true,
    val ttsSpeechRate: Float = 1.0f,
    val ttsPitch: Float = 1.0f,
    val voiceAutoSpeakReplies: Boolean = true,
    val voiceContinuousConversation: Boolean = false,
    val inAppWakePhraseEnabled: Boolean = false,
    val notificationsEnabled: Boolean = true,
    val memoryEnabled: Boolean = true,
    val memoryAutoSuggest: Boolean = true,
    val saveConversationHistory: Boolean = true,
    val searchProvider: SearchProviderType = SearchProviderType.WIKIPEDIA_OPEN,
    val currencyCode: String = "PKR",
    val monthlyBudgetPkr: Float = 50000f,
    val privacyMode: PrivacyMode = PrivacyMode.AI_PROCESSING,
    val masterExternalLockdown: Boolean = false,
    val privacyCategories: PrivacyCategoryPermissions = PrivacyCategoryPermissions(),
    val autoApproveLowRiskTools: Boolean = false,
    val autoApproveMediumRiskTools: Boolean = false,
    val emergencyAutomationShutdown: Boolean = false,
    val modelRouting: ModelRoutingConfig = ModelRoutingConfig(),
    val offlineModeEnabled: Boolean = false,
    val focusModeActive: Boolean = false,
    val focusModeTitle: String = "Deep Focus",
    val focusModeEndMillis: Long = 0L,
    val focusModeAllowedActivities: String = "Tasks, Notes, Offline Assistant",
    val focusModePreviousInterruptionFilter: Int = -1,
    val helloPdaBackgroundEnabled: Boolean = false,
    val voiceCommandRoutingEnabled: Boolean = true,
    val localAiEnabled: Boolean = false,
    val allowUnverifiedLocalAi: Boolean = false,
    val selectedLocalAiModelId: String = "",
    val localAiWifiOnlyDownload: Boolean = true,
    val pendingLocalDownloadJson: String = "",
    val focusBlockingFeatureEnabled: Boolean = false,
    val focusBlockedPackagesCsv: String = "com.instagram.android,com.zhiliaoapp.musically,com.google.android.youtube",
    val examPlannerEnabled: Boolean = false,
    val imageProviderKind: String = "OPENAI",
    val imageBaseUrl: String = "https://api.openai.com/v1",
    val imageModelName: String = "gpt-image-1",
    val cloudStoragePolicy: CloudStoragePolicy = CloudStoragePolicy.CLOUD_PREFERRED_LOCAL_CACHE,
    val workspacePrivacy: WorkspacePrivacySettings = WorkspacePrivacySettings(),
    val scheduledBackup: ScheduledBackupConfig = ScheduledBackupConfig(),
    val workspaceOAuthClientId: String = "",
    val dashboardWidgets: List<DashboardWidgetConfig> = defaultDashboardWidgets()
) {
    fun isExternalAiPermitted(): Boolean =
        !offlineModeEnabled &&
            !masterExternalLockdown &&
            privacyMode != PrivacyMode.LOCAL_PRIVATE &&
            privacyCategories.allowExternalAi

    fun isExternalSearchPermitted(): Boolean =
        !offlineModeEnabled &&
            !masterExternalLockdown &&
            privacyMode != PrivacyMode.LOCAL_PRIVATE &&
            privacyCategories.allowExternalSearch

    fun isExternalIntegrationPermitted(): Boolean =
        !offlineModeEnabled &&
            !masterExternalLockdown &&
            privacyMode != PrivacyMode.LOCAL_PRIVATE &&
            privacyCategories.allowExternalIntegrations

    companion object {
        fun defaultDashboardWidgets(): List<DashboardWidgetConfig> = listOf(
            DashboardWidgetConfig(DashboardWidgetId.HERO_AI_ASSISTANT.name, true, WidgetSize.EXPANDED.name),
            DashboardWidgetConfig(DashboardWidgetId.TODAY_OVERVIEW.name, true, WidgetSize.EXPANDED.name),
            DashboardWidgetConfig(DashboardWidgetId.QUICK_ACTIONS.name, true, WidgetSize.COMPACT.name),
            DashboardWidgetConfig(DashboardWidgetId.AUTOMATION_STATUS.name, true, WidgetSize.COMPACT.name),
            DashboardWidgetConfig(DashboardWidgetId.PRODUCTIVITY_STATS.name, true, WidgetSize.EXPANDED.name)
        )
    }
}

class UserPreferencesRepository(
    context: Context,
    private val dataStore: DataStore<Preferences> = context.applicationContext.pdaDataStore
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private object Keys {
        val USER_NAME = stringPreferencesKey("user_name")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val ACCENT_PALETTE = stringPreferencesKey("accent_palette")
        val USE_DYNAMIC_COLOR = booleanPreferencesKey("use_dynamic_color")
        val LANGUAGE = stringPreferencesKey("language")
        val TTS_ENABLED = booleanPreferencesKey("tts_enabled")
        val TTS_SPEECH_RATE = floatPreferencesKey("tts_speech_rate")
        val TTS_PITCH = floatPreferencesKey("tts_pitch")
        val VOICE_AUTO_SPEAK = booleanPreferencesKey("voice_auto_speak")
        val VOICE_CONTINUOUS = booleanPreferencesKey("voice_continuous")
        val IN_APP_WAKE_PHRASE = booleanPreferencesKey("in_app_wake_phrase")
        val NOTIFICATIONS_ENABLED = booleanPreferencesKey("notifications_enabled")
        val MEMORY_ENABLED = booleanPreferencesKey("memory_enabled")
        val MEMORY_AUTO_SUGGEST = booleanPreferencesKey("memory_auto_suggest")
        val SAVE_CONVERSATION_HISTORY = booleanPreferencesKey("save_conversation_history")
        val SEARCH_PROVIDER = stringPreferencesKey("search_provider")
        val CURRENCY_CODE = stringPreferencesKey("currency_code")
        val MONTHLY_BUDGET_PKR = floatPreferencesKey("monthly_budget_pkr")
        val DASHBOARD_WIDGETS = stringPreferencesKey("dashboard_widgets")
        val PRIVACY_MODE = stringPreferencesKey("privacy_mode")
        val MASTER_EXTERNAL_LOCKDOWN = booleanPreferencesKey("master_external_lockdown")
        val PRIVACY_CATEGORIES = stringPreferencesKey("privacy_categories")
        val AUTO_APPROVE_LOW_RISK = booleanPreferencesKey("auto_approve_low_risk")
        val AUTO_APPROVE_MEDIUM_RISK = booleanPreferencesKey("auto_approve_medium_risk")
        val EMERGENCY_AUTOMATION_SHUTDOWN = booleanPreferencesKey("emergency_automation_shutdown")
        val MODEL_ROUTING = stringPreferencesKey("model_routing")
        val DEFAULT_CHAT_PROVIDER_ID = longPreferencesKey("default_chat_provider_id")
        val OFFLINE_MODE_ENABLED = booleanPreferencesKey("offline_mode_enabled")
        val FOCUS_MODE_ACTIVE = booleanPreferencesKey("focus_mode_active")
        val FOCUS_MODE_TITLE = stringPreferencesKey("focus_mode_title")
        val FOCUS_MODE_END_MILLIS = longPreferencesKey("focus_mode_end_millis")
        val FOCUS_MODE_ALLOWED = stringPreferencesKey("focus_mode_allowed")
        val FOCUS_MODE_PREV_FILTER = androidx.datastore.preferences.core.intPreferencesKey("focus_mode_prev_filter")
        val HELLO_PDA_BG_ENABLED = booleanPreferencesKey("hello_pda_bg_enabled")
        val VOICE_COMMAND_ROUTING = booleanPreferencesKey("voice_command_routing")
        val LOCAL_AI_ENABLED = booleanPreferencesKey("local_ai_enabled")
        val ALLOW_UNVERIFIED_LOCAL_AI = booleanPreferencesKey("allow_unverified_local_ai")
        val SELECTED_LOCAL_MODEL_ID = stringPreferencesKey("selected_local_model_id")
        val LOCAL_AI_WIFI_ONLY_DOWNLOAD = booleanPreferencesKey("local_ai_wifi_only_download")
        val PENDING_LOCAL_DOWNLOAD_JSON = stringPreferencesKey("pending_local_download_json")
        val FOCUS_BLOCKING_FEATURE = booleanPreferencesKey("focus_blocking_feature")
        val FOCUS_BLOCKED_PACKAGES = stringPreferencesKey("focus_blocked_packages")
        val EXAM_PLANNER_ENABLED = booleanPreferencesKey("exam_planner_enabled")
        val IMAGE_PROVIDER_KIND = stringPreferencesKey("image_provider_kind")
        val IMAGE_BASE_URL = stringPreferencesKey("image_base_url")
        val IMAGE_MODEL_NAME = stringPreferencesKey("image_model_name")
        val CLOUD_STORAGE_POLICY = stringPreferencesKey("cloud_storage_policy")
        val WORKSPACE_PRIVACY = stringPreferencesKey("workspace_privacy")
        val SCHEDULED_BACKUP = stringPreferencesKey("scheduled_backup")
        val WORKSPACE_OAUTH_CLIENT_ID = stringPreferencesKey("workspace_oauth_client_id")
    }

    val preferencesFlow: Flow<UserPreferences> = dataStore.data.map { prefs ->
        val widgetsJson = prefs[Keys.DASHBOARD_WIDGETS]
        val parsedWidgets = if (widgetsJson.isNullOrBlank()) {
            UserPreferences.defaultDashboardWidgets()
        } else {
            runCatching { json.decodeFromString<List<DashboardWidgetConfig>>(widgetsJson) }
                .getOrDefault(UserPreferences.defaultDashboardWidgets())
        }
        val privacyCatJson = prefs[Keys.PRIVACY_CATEGORIES]
        val parsedPrivacyCats = if (privacyCatJson.isNullOrBlank()) {
            PrivacyCategoryPermissions()
        } else {
            runCatching { json.decodeFromString<PrivacyCategoryPermissions>(privacyCatJson) }
                .getOrDefault(PrivacyCategoryPermissions())
        }
        val routingJson = prefs[Keys.MODEL_ROUTING]
        val parsedRouting = if (routingJson.isNullOrBlank()) {
            ModelRoutingConfig()
        } else {
            runCatching { json.decodeFromString<ModelRoutingConfig>(routingJson) }
                .getOrDefault(ModelRoutingConfig())
        }
        val wsPrivacyJson = prefs[Keys.WORKSPACE_PRIVACY]
        val parsedWsPrivacy = if (wsPrivacyJson.isNullOrBlank()) {
            WorkspacePrivacySettings()
        } else {
            runCatching { json.decodeFromString<WorkspacePrivacySettings>(wsPrivacyJson) }
                .getOrDefault(WorkspacePrivacySettings())
        }
        val scheduledBackupJson = prefs[Keys.SCHEDULED_BACKUP]
        val parsedScheduledBackup = if (scheduledBackupJson.isNullOrBlank()) {
            ScheduledBackupConfig()
        } else {
            runCatching { json.decodeFromString<ScheduledBackupConfig>(scheduledBackupJson) }
                .getOrDefault(ScheduledBackupConfig())
        }

        UserPreferences(
            userName = prefs[Keys.USER_NAME] ?: "Alex",
            themeMode = runCatching {
                ThemeMode.valueOf(prefs[Keys.THEME_MODE] ?: ThemeMode.SYSTEM.name)
            }.getOrDefault(ThemeMode.SYSTEM),
            accentPalette = AccentPalette.fromId(prefs[Keys.ACCENT_PALETTE] ?: AccentPalette.INDIGO_NEURAL.id),
            useDynamicColor = prefs[Keys.USE_DYNAMIC_COLOR] ?: false,
            language = AssistantLanguage.fromName(prefs[Keys.LANGUAGE] ?: AssistantLanguage.ENGLISH.name),
            ttsEnabled = prefs[Keys.TTS_ENABLED] ?: true,
            ttsSpeechRate = prefs[Keys.TTS_SPEECH_RATE] ?: 1.0f,
            ttsPitch = prefs[Keys.TTS_PITCH] ?: 1.0f,
            voiceAutoSpeakReplies = prefs[Keys.VOICE_AUTO_SPEAK] ?: true,
            voiceContinuousConversation = prefs[Keys.VOICE_CONTINUOUS] ?: false,
            inAppWakePhraseEnabled = prefs[Keys.IN_APP_WAKE_PHRASE] ?: false,
            notificationsEnabled = prefs[Keys.NOTIFICATIONS_ENABLED] ?: true,
            memoryEnabled = prefs[Keys.MEMORY_ENABLED] ?: true,
            memoryAutoSuggest = prefs[Keys.MEMORY_AUTO_SUGGEST] ?: true,
            saveConversationHistory = prefs[Keys.SAVE_CONVERSATION_HISTORY] ?: true,
            searchProvider = SearchProviderType.fromName(
                prefs[Keys.SEARCH_PROVIDER] ?: SearchProviderType.WIKIPEDIA_OPEN.name
            ),
            currencyCode = prefs[Keys.CURRENCY_CODE] ?: "PKR",
            monthlyBudgetPkr = prefs[Keys.MONTHLY_BUDGET_PKR] ?: 50000f,
            privacyMode = PrivacyMode.fromName(prefs[Keys.PRIVACY_MODE] ?: PrivacyMode.AI_PROCESSING.name),
            masterExternalLockdown = prefs[Keys.MASTER_EXTERNAL_LOCKDOWN] ?: false,
            privacyCategories = parsedPrivacyCats,
            autoApproveLowRiskTools = prefs[Keys.AUTO_APPROVE_LOW_RISK] ?: false,
            autoApproveMediumRiskTools = prefs[Keys.AUTO_APPROVE_MEDIUM_RISK] ?: false,
            emergencyAutomationShutdown = prefs[Keys.EMERGENCY_AUTOMATION_SHUTDOWN] ?: false,
            modelRouting = parsedRouting,
            offlineModeEnabled = prefs[Keys.OFFLINE_MODE_ENABLED] ?: false,
            focusModeActive = prefs[Keys.FOCUS_MODE_ACTIVE] ?: false,
            focusModeTitle = prefs[Keys.FOCUS_MODE_TITLE] ?: "Deep Focus",
            focusModeEndMillis = prefs[Keys.FOCUS_MODE_END_MILLIS] ?: 0L,
            focusModeAllowedActivities = prefs[Keys.FOCUS_MODE_ALLOWED] ?: "Tasks, Notes, Offline Assistant",
            focusModePreviousInterruptionFilter = prefs[Keys.FOCUS_MODE_PREV_FILTER] ?: -1,
            helloPdaBackgroundEnabled = prefs[Keys.HELLO_PDA_BG_ENABLED] ?: false,
            voiceCommandRoutingEnabled = prefs[Keys.VOICE_COMMAND_ROUTING] ?: true,
            localAiEnabled = prefs[Keys.LOCAL_AI_ENABLED] ?: false,
            allowUnverifiedLocalAi = prefs[Keys.ALLOW_UNVERIFIED_LOCAL_AI] ?: false,
            selectedLocalAiModelId = prefs[Keys.SELECTED_LOCAL_MODEL_ID] ?: "",
            localAiWifiOnlyDownload = prefs[Keys.LOCAL_AI_WIFI_ONLY_DOWNLOAD] ?: true,
            pendingLocalDownloadJson = prefs[Keys.PENDING_LOCAL_DOWNLOAD_JSON] ?: "",
            focusBlockingFeatureEnabled = prefs[Keys.FOCUS_BLOCKING_FEATURE] ?: false,
            focusBlockedPackagesCsv = prefs[Keys.FOCUS_BLOCKED_PACKAGES]
                ?: "com.instagram.android,com.zhiliaoapp.musically,com.google.android.youtube",
            examPlannerEnabled = prefs[Keys.EXAM_PLANNER_ENABLED] ?: false,
            imageProviderKind = prefs[Keys.IMAGE_PROVIDER_KIND] ?: "OPENAI",
            imageBaseUrl = prefs[Keys.IMAGE_BASE_URL] ?: "https://api.openai.com/v1",
            imageModelName = prefs[Keys.IMAGE_MODEL_NAME] ?: "gpt-image-1",
            cloudStoragePolicy = CloudStoragePolicy.fromName(
                prefs[Keys.CLOUD_STORAGE_POLICY] ?: CloudStoragePolicy.CLOUD_PREFERRED_LOCAL_CACHE.name
            ),
            workspacePrivacy = parsedWsPrivacy,
            scheduledBackup = parsedScheduledBackup,
            workspaceOAuthClientId = prefs[Keys.WORKSPACE_OAUTH_CLIENT_ID] ?: "",
            dashboardWidgets = parsedWidgets
        )
    }

    suspend fun updateUserName(name: String) {
        dataStore.edit { it[Keys.USER_NAME] = name.trim().ifEmpty { "Alex" } }
    }

    suspend fun updateThemeMode(mode: ThemeMode) {
        dataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun updateAccentPalette(palette: AccentPalette) {
        dataStore.edit { it[Keys.ACCENT_PALETTE] = palette.id }
    }

    suspend fun updateUseDynamicColor(enabled: Boolean) {
        dataStore.edit { it[Keys.USE_DYNAMIC_COLOR] = enabled }
    }

    suspend fun updateLanguage(language: AssistantLanguage) {
        dataStore.edit { it[Keys.LANGUAGE] = language.name }
    }

    suspend fun updateTtsSettings(enabled: Boolean, speechRate: Float, pitch: Float = 1.0f) {
        dataStore.edit {
            it[Keys.TTS_ENABLED] = enabled
            it[Keys.TTS_SPEECH_RATE] = speechRate.coerceIn(0.6f, 1.6f)
            it[Keys.TTS_PITCH] = pitch.coerceIn(0.7f, 1.4f)
        }
    }

    suspend fun updateVoiceAgentSettings(autoSpeakReplies: Boolean, continuousConversation: Boolean) {
        dataStore.edit {
            it[Keys.VOICE_AUTO_SPEAK] = autoSpeakReplies
            it[Keys.VOICE_CONTINUOUS] = continuousConversation
        }
    }

    suspend fun updateInAppWakePhrase(enabled: Boolean) {
        dataStore.edit { it[Keys.IN_APP_WAKE_PHRASE] = enabled }
    }

    suspend fun updateHelloPdaBackgroundEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.HELLO_PDA_BG_ENABLED] = enabled }
    }

    suspend fun updateVoiceCommandRoutingEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.VOICE_COMMAND_ROUTING] = enabled }
    }

    suspend fun updateOfflineModeEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.OFFLINE_MODE_ENABLED] = enabled }
    }

    suspend fun updateLocalAiEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.LOCAL_AI_ENABLED] = enabled }
    }

    suspend fun updateAllowUnverifiedLocalAi(allowed: Boolean) {
        dataStore.edit { it[Keys.ALLOW_UNVERIFIED_LOCAL_AI] = allowed }
    }

    suspend fun updateSelectedLocalAiModelId(modelId: String) {
        dataStore.edit { it[Keys.SELECTED_LOCAL_MODEL_ID] = modelId }
    }

    suspend fun updateLocalAiWifiOnlyDownload(wifiOnly: Boolean) {
        dataStore.edit { it[Keys.LOCAL_AI_WIFI_ONLY_DOWNLOAD] = wifiOnly }
    }

    suspend fun updatePendingLocalDownloadJson(rawJson: String) {
        dataStore.edit { it[Keys.PENDING_LOCAL_DOWNLOAD_JSON] = rawJson }
    }

    suspend fun updateFocusBlockingFeatureEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.FOCUS_BLOCKING_FEATURE] = enabled }
    }

    suspend fun updateFocusBlockedPackagesCsv(csv: String) {
        dataStore.edit { it[Keys.FOCUS_BLOCKED_PACKAGES] = csv.trim() }
    }

    suspend fun updateExamPlannerEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.EXAM_PLANNER_ENABLED] = enabled }
    }

    suspend fun updateImageStudioConfig(providerKind: String, baseUrl: String, modelName: String) {
        dataStore.edit {
            it[Keys.IMAGE_PROVIDER_KIND] = providerKind.trim()
            it[Keys.IMAGE_BASE_URL] = baseUrl.trim().trimEnd('/')
            it[Keys.IMAGE_MODEL_NAME] = modelName.trim()
        }
    }

    suspend fun startFocusSession(
        title: String,
        endMillis: Long,
        allowedActivities: String,
        previousInterruptionFilter: Int
    ) {
        dataStore.edit {
            it[Keys.FOCUS_MODE_ACTIVE] = true
            it[Keys.FOCUS_MODE_TITLE] = title.ifBlank { "Deep Focus" }
            it[Keys.FOCUS_MODE_END_MILLIS] = endMillis
            it[Keys.FOCUS_MODE_ALLOWED] = allowedActivities
            it[Keys.FOCUS_MODE_PREV_FILTER] = previousInterruptionFilter
        }
    }

    suspend fun clearFocusSession() {
        dataStore.edit {
            it[Keys.FOCUS_MODE_ACTIVE] = false
            it[Keys.FOCUS_MODE_END_MILLIS] = 0L
            it[Keys.FOCUS_MODE_PREV_FILTER] = -1
        }
    }

    suspend fun updateNotificationsEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.NOTIFICATIONS_ENABLED] = enabled }
    }

    suspend fun updateMemoryEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.MEMORY_ENABLED] = enabled }
    }

    suspend fun updatePrivacySettings(memoryAutoSuggest: Boolean, saveHistory: Boolean) {
        dataStore.edit {
            it[Keys.MEMORY_AUTO_SUGGEST] = memoryAutoSuggest
            it[Keys.SAVE_CONVERSATION_HISTORY] = saveHistory
        }
    }

    suspend fun updatePrivacyMode(mode: PrivacyMode) {
        dataStore.edit { it[Keys.PRIVACY_MODE] = mode.name }
    }

    suspend fun updateMasterExternalLockdown(locked: Boolean) {
        dataStore.edit { it[Keys.MASTER_EXTERNAL_LOCKDOWN] = locked }
    }

    suspend fun updatePrivacyCategories(categories: PrivacyCategoryPermissions) {
        dataStore.edit { it[Keys.PRIVACY_CATEGORIES] = json.encodeToString(categories) }
    }

    suspend fun updateToolApprovalPolicy(autoLow: Boolean, autoMedium: Boolean) {
        dataStore.edit {
            it[Keys.AUTO_APPROVE_LOW_RISK] = autoLow
            it[Keys.AUTO_APPROVE_MEDIUM_RISK] = autoMedium
        }
    }

    suspend fun updateEmergencyAutomationShutdown(shutdown: Boolean) {
        dataStore.edit { it[Keys.EMERGENCY_AUTOMATION_SHUTDOWN] = shutdown }
    }

    suspend fun updateModelRouting(routing: ModelRoutingConfig) {
        dataStore.edit { it[Keys.MODEL_ROUTING] = json.encodeToString(routing) }
    }

    suspend fun updateSearchProvider(provider: SearchProviderType) {
        dataStore.edit { it[Keys.SEARCH_PROVIDER] = provider.name }
    }

    suspend fun updateMonthlyBudget(amountPkr: Float) {
        dataStore.edit { it[Keys.MONTHLY_BUDGET_PKR] = amountPkr.coerceAtLeast(0f) }
    }

    suspend fun saveDashboardWidgets(widgets: List<DashboardWidgetConfig>) {
        dataStore.edit { it[Keys.DASHBOARD_WIDGETS] = json.encodeToString(widgets) }
    }

    suspend fun restoreDefaultDashboard() {
        saveDashboardWidgets(UserPreferences.defaultDashboardWidgets())
    }

    suspend fun resetUiPreferences() {
        dataStore.edit {
            it[Keys.THEME_MODE] = ThemeMode.SYSTEM.name
            it[Keys.ACCENT_PALETTE] = AccentPalette.INDIGO_NEURAL.id
            it[Keys.USE_DYNAMIC_COLOR] = false
            it[Keys.TTS_ENABLED] = true
            it[Keys.TTS_SPEECH_RATE] = 1.0f
            it[Keys.IN_APP_WAKE_PHRASE] = false
            it[Keys.NOTIFICATIONS_ENABLED] = true
            it[Keys.DASHBOARD_WIDGETS] = json.encodeToString(UserPreferences.defaultDashboardWidgets())
        }
    }

    suspend fun exportPreferencesJson(): String = json.encodeToString(preferencesFlow.first())

    suspend fun updateCloudStoragePolicy(policy: CloudStoragePolicy) {
        dataStore.edit { it[Keys.CLOUD_STORAGE_POLICY] = policy.name }
    }

    suspend fun updateWorkspacePrivacy(settings: WorkspacePrivacySettings) {
        dataStore.edit { it[Keys.WORKSPACE_PRIVACY] = json.encodeToString(settings) }
    }

    suspend fun updateScheduledBackupConfig(config: ScheduledBackupConfig) {
        dataStore.edit { it[Keys.SCHEDULED_BACKUP] = json.encodeToString(config) }
    }

    suspend fun updateWorkspaceOAuthClientId(clientId: String) {
        dataStore.edit { it[Keys.WORKSPACE_OAUTH_CLIENT_ID] = clientId.trim() }
    }
}

