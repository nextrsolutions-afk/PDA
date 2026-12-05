package com.example.core.integrations

import com.example.data.local.entity.IntegrationKind

data class IntegrationPluginDescriptor(
    val kind: IntegrationKind,
    val displayName: String,
    val category: String,
    val authMethodLabel: String,
    val defaultBaseUrl: String,
    val identifierLabel: String,
    val scopes: String,
    val documentationUrl: String,
    val pluginVersion: String,
    val supportsDirectApiKey: Boolean,
    val setupNotes: String
)

/**
 * Standard Universal Integration Plugin Descriptor registry.
 * Every service declares its real authentication method, scopes, docs, and setup constraints.
 */
object UniversalPluginRegistry {
    val catalog: List<IntegrationPluginDescriptor> = listOf(
        IntegrationPluginDescriptor(
            kind = IntegrationKind.GITHUB_REST,
            displayName = "GitHub REST API",
            category = "Developer",
            authMethodLabel = "Bearer Personal Access Token (optional for public repos)",
            defaultBaseUrl = "https://api.github.com",
            identifierLabel = "GitHub Username",
            scopes = "public_repo, read:user",
            documentationUrl = "https://docs.github.com/en/rest",
            pluginVersion = "1.1.0",
            supportsDirectApiKey = true,
            setupNotes = "Public repositories work with just username; private repos require a GitHub PAT stored in Android Keystore."
        ),
        IntegrationPluginDescriptor(
            kind = IntegrationKind.TELEGRAM_BOT,
            displayName = "Telegram Bot API",
            category = "Messaging",
            authMethodLabel = "Bot Token (Keystore)",
            defaultBaseUrl = "https://api.telegram.org",
            identifierLabel = "Default Chat ID (numeric or @channel)",
            scopes = "bot.getMe, bot.sendMessage",
            documentationUrl = "https://core.telegram.org/bots/api",
            pluginVersion = "1.0.0",
            supportsDirectApiKey = true,
            setupNotes = "Create a bot via @BotFather and provide your Bot Token + target Chat ID."
        ),
        IntegrationPluginDescriptor(
            kind = IntegrationKind.WHATSAPP_CLOUD,
            displayName = "WhatsApp Business Cloud",
            category = "Messaging",
            authMethodLabel = "Meta Bearer Access Token",
            defaultBaseUrl = "https://graph.facebook.com/v20.0",
            identifierLabel = "Phone Number ID",
            scopes = "whatsapp_business_messaging",
            documentationUrl = "https://developers.facebook.com/docs/whatsapp/cloud-api",
            pluginVersion = "1.0.0",
            supportsDirectApiKey = true,
            setupNotes = "Official Meta Business Cloud API. Requires Phone Number ID, Bearer token, and Meta template/24h window compliance."
        ),
        IntegrationPluginDescriptor(
            kind = IntegrationKind.YOUTUBE_API,
            displayName = "YouTube Data API v3",
            category = "Media & Research",
            authMethodLabel = "Google API Key",
            defaultBaseUrl = "https://www.googleapis.com/youtube/v3",
            identifierLabel = "Channel ID or Search Topic",
            scopes = "youtube.readonly",
            documentationUrl = "https://developers.google.com/youtube/v3",
            pluginVersion = "1.0.0",
            supportsDirectApiKey = true,
            setupNotes = "Read public channel stats and search videos using a YouTube Data API v3 key."
        ),
        IntegrationPluginDescriptor(
            kind = IntegrationKind.GMAIL_API,
            displayName = "Gmail (OAuth 2.0 / App Handoff)",
            category = "Google Workspace",
            authMethodLabel = "OAuth 2.0 PKCE (Read-Only Default)",
            defaultBaseUrl = "https://gmail.googleapis.com/gmail/v1",
            identifierLabel = "Google Account Email",
            scopes = "openid, email, profile, gmail.readonly",
            documentationUrl = "https://developers.google.com/gmail/api",
            pluginVersion = "2.0.0",
            supportsDirectApiKey = false,
            setupNotes = "Uses least-privilege read-only Gmail access (gmail.readonly) across multiple connected accounts; sending/composing uses explicit user Intent handoff or approved queue."
        ),
        IntegrationPluginDescriptor(
            kind = IntegrationKind.GOOGLE_CALENDAR,
            displayName = "Google Calendar (Device Sync / OAuth)",
            category = "Google Workspace",
            authMethodLabel = "Device CalendarProvider or OAuth 2.0",
            defaultBaseUrl = "https://www.googleapis.com/calendar/v3",
            identifierLabel = "Calendar Account",
            scopes = "calendar.events",
            documentationUrl = "https://developers.google.com/calendar/api",
            pluginVersion = "1.0.0",
            supportsDirectApiKey = false,
            setupNotes = "PDA reads & writes local Android CalendarProvider accounts directly with runtime Calendar permission; cloud REST requires OAuth 2.0."
        ),
        IntegrationPluginDescriptor(
            kind = IntegrationKind.GOOGLE_DRIVE,
            displayName = "Google Drive (Optional OAuth 2.0 / Picker)",
            category = "Google Workspace",
            authMethodLabel = "Optional OAuth 2.0 / Android Document Picker",
            defaultBaseUrl = "https://www.googleapis.com/drive/v3",
            identifierLabel = "Workspace Email",
            scopes = "drive.readonly, drive.file",
            documentationUrl = "https://developers.google.com/drive/api",
            pluginVersion = "1.1.0",
            supportsDirectApiKey = false,
            setupNotes = "Completely optional. Import local/Drive files anytime via Android OpenDocument picker without login, or configure OAuth 2.0 to browse files and upload optional PDA backups."
        ),
        IntegrationPluginDescriptor(
            kind = IntegrationKind.GOOGLE_TASKS,
            displayName = "Google Tasks (OAuth 2.0)",
            category = "Google Workspace",
            authMethodLabel = "OAuth 2.0 (External Client Required)",
            defaultBaseUrl = "https://tasks.googleapis.com/tasks/v1",
            identifierLabel = "Google Account Email",
            scopes = "tasks",
            documentationUrl = "https://developers.google.com/tasks",
            pluginVersion = "1.0.0",
            supportsDirectApiKey = false,
            setupNotes = "Local tasks live in PDA Room DB; remote Google Tasks sync requires configured OAuth 2.0 credentials."
        ),
        IntegrationPluginDescriptor(
            kind = IntegrationKind.CUSTOM_WEBHOOK,
            displayName = "Custom HTTPS Webhook",
            category = "Automation & Bridge",
            authMethodLabel = "Optional Bearer Token / Webhook Secret",
            defaultBaseUrl = "https://your-webhook.example.com/hook",
            identifierLabel = "Event Source Tag",
            scopes = "webhook.emit",
            documentationUrl = "https://en.wikipedia.org/wiki/Webhook",
            pluginVersion = "1.1.0",
            supportsDirectApiKey = true,
            setupNotes = "Posts signed JSON payloads over HTTPS to your Zapier, n8n, Make, or self-hosted automation server."
        ),
        IntegrationKind.CUSTOM_REST.let { kind ->
            IntegrationPluginDescriptor(
                kind = kind,
                displayName = "Custom REST API Bridge",
                category = "Developer",
                authMethodLabel = "Bearer Token / Custom Endpoint",
                defaultBaseUrl = "https://api.example.com",
                identifierLabel = "Service Account / Label",
                scopes = "custom",
                documentationUrl = "https://swagger.io/specification/",
                pluginVersion = "1.0.0",
                supportsDirectApiKey = true,
                setupNotes = "Connect any custom HTTPS JSON service with Keystore-protected credentials."
            )
        }
    )

    fun descriptorFor(kind: IntegrationKind): IntegrationPluginDescriptor =
        catalog.firstOrNull { it.kind == kind } ?: catalog.last()
}
