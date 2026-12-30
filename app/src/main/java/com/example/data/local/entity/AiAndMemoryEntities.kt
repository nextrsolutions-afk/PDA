package com.example.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

enum class MemoryCategory(val label: String) {
    PREFERENCE("Preferences"),
    IMPORTANT_INFO("Important Info"),
    GOAL("Goals"),
    PROJECT("Ongoing Projects"),
    LEARNING("Learning Context"),
    INSTRUCTION("Instructions"),
    USER_FACT("Approved Facts")
}

@Serializable
@Entity(tableName = "personal_memories")
data class MemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val category: String = MemoryCategory.USER_FACT.name,
    val title: String,
    val content: String,
    val userApproved: Boolean = true,
    val isSensitive: Boolean = false,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val updatedAtMillis: Long = System.currentTimeMillis()
)

@Serializable
@Entity(tableName = "conversations")
data class ConversationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val languageCode: String = "ENGLISH",
    val providerId: Long? = null,
    val modelName: String = "",
    val isArchived: Boolean = false,
    val isPinned: Boolean = false,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val updatedAtMillis: Long = System.currentTimeMillis()
)

@Serializable
@Entity(
    tableName = "chat_messages",
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversationId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("conversationId")]
)
data class ChatMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val conversationId: Long,
    val role: String, // "USER", "ASSISTANT", "SYSTEM_TOOL"
    val content: String,
    val toolProposalJson: String? = null,
    val attachmentsJson: String = "[]",
    val agentTraceJson: String = "",
    val providerMeta: String = "",
    val timestampMillis: Long = System.currentTimeMillis()
)

@Serializable
@Entity(tableName = "research_items")
data class ResearchItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val query: String,
    val title: String,
    val url: String,
    val summary: String,
    val providerName: String,
    val isSaved: Boolean = false,
    val createdAtMillis: Long = System.currentTimeMillis()
)

enum class AgentActionStatus {
    PENDING_APPROVAL, EXECUTED, CANCELLED, FAILED
}

@Serializable
@Entity(tableName = "action_audit_logs")
data class ActionAuditEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val toolName: String,
    val plannedSummary: String,
    val parametersJson: String,
    val status: String = AgentActionStatus.PENDING_APPROVAL.name,
    val resultSummary: String = "",
    val timestampMillis: Long = System.currentTimeMillis()
)

enum class AiProviderKind(val label: String) {
    OPENAI_COMPATIBLE("OpenAI / ChatGPT API"),
    GEMINI_REST("Google Gemini REST (API Key)"),
    FIREBASE_GEMINI("Legacy Firebase AI (Migrated to REST)"),
    ANTHROPIC_CLAUDE("Anthropic Claude API"),
    DEEPSEEK("DeepSeek API"),
    LOCAL_LLM("Local On-Device LLM"),
    CUSTOM_REST("Custom REST Endpoint")
}

enum class AiAuthMethod(val label: String) {
    NONE("No Auth"),
    FIREBASE_APP_CHECK("Firebase App Check"),
    BEARER_TOKEN("Bearer Token"),
    API_KEY_HEADER("API Key Header"),
    QUERY_PARAM("URL Query Parameter")
}

enum class AiRequestFormat(val label: String) {
    FIREBASE_AI_LOGIC("Firebase AI Logic SDK"),
    GEMINI_GENERATE_CONTENT("Gemini generateContent"),
    OPENAI_CHAT("OpenAI Chat Completions"),
    ANTHROPIC_MESSAGES("Anthropic Messages API"),
    LOCAL_LITERT_LM("LiteRT-LM On-Device"),
    CUSTOM_JSON_TEMPLATE("Custom JSON Template")
}

@Serializable
@Entity(tableName = "ai_provider_configs")
data class AiProviderConfigEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val providerType: String = AiProviderKind.OPENAI_COMPATIBLE.name,
    val baseUrl: String = "https://api.openai.com/v1",
    val endpointPath: String = "/chat/completions",
    val authMethod: String = AiAuthMethod.BEARER_TOKEN.name,
    val authHeaderName: String = "Authorization",
    val modelName: String = "gpt-4o-mini",
    val requestFormat: String = AiRequestFormat.OPENAI_CHAT.name,
    val requestBodyTemplate: String = "",
    val responseJsonPath: String = "choices[0].message.content",
    val customHeadersJson: String = "{}",
    val timeoutSeconds: Int = 30,
    val temperature: Float = 0.7f,
    val maxTokens: Int = 2048,
    val dailyRequestLimit: Int = 0,
    val requestsToday: Int = 0,
    val lastResetEpochDay: Long = 0L,
    val lastTestStatus: String = "UNTESTED",
    val lastTestMessage: String = "",
    val lastTestedAtMillis: Long? = null,
    val enabled: Boolean = true,
    val isDefault: Boolean = false,
    val apiKeySlot: String = "",
    val createdAtMillis: Long = System.currentTimeMillis(),
    val priorityOrder: Int = 100,
    val errorCount: Int = 0,
    val lastLatencyMs: Long = 0L,
    val lastErrorMessage: String = "",
    val lastErrorAtMillis: Long? = null
)

enum class AutomationTriggerType(val label: String) {
    MANUAL("Manual Only"),
    ONE_TIME("One-Time Schedule"),
    DAILY("Daily"),
    WEEKLY("Weekly"),
    MONTHLY("Monthly"),
    APP_EVENT("On App Check")
}

enum class AutomationConditionType(val label: String) {
    ALWAYS("Always Run"),
    IF_OVERDUE_TASKS("If Overdue Tasks Exist"),
    IF_OPEN_TASKS_GT_ZERO("If Open Tasks > 0"),
    IF_INCOMPLETE_GOAL("If Active Goals Incomplete"),
    IF_UPCOMING_EVENT_TODAY("If Events Scheduled Today"),
    IF_HABIT_PENDING_TODAY("If Habits Pending Today"),
    IF_BUDGET_EXCEEDED_PKR("If Monthly Budget Exceeded")
}

enum class AutomationActionType(val label: String) {
    CREATE_TASK("Create Task"),
    CREATE_REMINDER("Schedule Reminder"),
    CREATE_NOTE("Create Note"),
    POST_DIGEST_NOTIFICATION("Post Digest Notification"),
    GENERATE_DAILY_REPORT_NOTE("Generate Local Progress Report"),
    RUN_AI_DAILY_PLAN("AI Daily Plan Suggestion")
}

@Serializable
@Entity(tableName = "automation_rules")
data class AutomationRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val description: String = "",
    val triggerType: String = AutomationTriggerType.DAILY.name,
    val hourOfDay: Int = 9,
    val minuteOfDay: Int = 0,
    val dayOfWeek: Int = 1,
    val dayOfMonth: Int = 1,
    val oneTimeTriggerAtMillis: Long? = null,
    val conditionType: String = AutomationConditionType.ALWAYS.name,
    val actionType: String = AutomationActionType.POST_DIGEST_NOTIFICATION.name,
    val actionTitle: String = "",
    val actionPayload: String = "",
    val riskLevel: String = "LOW",
    val requiresApproval: Boolean = false,
    val useExactAlarmIfPermitted: Boolean = false,
    val isEnabled: Boolean = true,
    val lastRunAtMillis: Long? = null,
    val lastRunStatus: String = "NEVER",
    val createdAtMillis: Long = System.currentTimeMillis()
)

@Serializable
@Entity(tableName = "automation_run_logs")
data class AutomationRunLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ruleId: Long,
    val ruleName: String,
    val status: String, // SUCCESS, SKIPPED, FAILED, CANCELLED, NEEDS_APPROVAL
    val message: String,
    val startedAtMillis: Long = System.currentTimeMillis(),
    val finishedAtMillis: Long = System.currentTimeMillis()
)

@Serializable
@Entity(tableName = "privacy_access_logs")
data class PrivacyAccessLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val category: String,
    val actor: String,
    val detail: String,
    val allowed: Boolean = true,
    val timestampMillis: Long = System.currentTimeMillis()
)

@Serializable
@Entity(tableName = "knowledge_documents")
data class KnowledgeDocumentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val mimeType: String,
    val sourceUri: String = "",
    val category: String = "Document",
    val pageCount: Int = 1,
    val extractedText: String,
    val summaryText: String = "",
    val importedAtMillis: Long = System.currentTimeMillis()
)

enum class IntegrationKind(val label: String) {
    GITHUB_REST("GitHub REST API"),
    CUSTOM_WEBHOOK("Custom HTTPS Webhook"),
    TELEGRAM_BOT("Telegram Bot API"),
    WHATSAPP_CLOUD("WhatsApp Business Cloud"),
    GMAIL_API("Gmail (OAuth 2.0)"),
    GOOGLE_CALENDAR("Google Calendar (OAuth 2.0)"),
    GOOGLE_DRIVE("Google Drive (OAuth 2.0)"),
    GOOGLE_TASKS("Google Tasks (OAuth 2.0)"),
    YOUTUBE_API("YouTube Data API"),
    CUSTOM_REST("Custom REST Service")
}

@Serializable
@Entity(tableName = "external_integrations")
data class ExternalIntegrationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val integrationType: String = IntegrationKind.GITHUB_REST.name,
    val baseUrl: String = "https://api.github.com",
    val accountIdentifier: String = "",
    val secretSlot: String = "",
    val isConnected: Boolean = false,
    val lastTestedAtMillis: Long? = null,
    val lastStatusMessage: String = "Not connected",
    val authMethod: String = "BEARER_TOKEN",
    val scopes: String = "",
    val documentationUrl: String = "",
    val pluginVersion: String = "1.0.0",
    val connectionStatus: String = "WAITING_AUTH",
    val enabled: Boolean = true,
    val configSchemaJson: String = "{}"
)

enum class QueuedMessageStatus(val label: String) {
    DRAFT("Draft"),
    SCHEDULED("Scheduled"),
    PENDING("Pending"),
    WAITING_FOR_INTERNET("Waiting for Internet"),
    WAITING_FOR_AUTHENTICATION("Waiting for Authentication"),
    WAITING_FOR_APPROVAL("Waiting for Approval"),
    PROCESSING("Processing"),
    DELIVERY_UNCERTAIN("Delivery Uncertain"),
    SENT("Sent"),
    DELIVERED("Delivered"),
    FAILED("Failed"),
    CANCELLED("Cancelled"),
    EXPIRED("Expired")
}

enum class QueuedMessageChannel(val label: String, val requiresInternet: Boolean) {
    SMS("SMS", false),
    TELEGRAM("Telegram Bot", true),
    EMAIL("Email (Webhook/API)", true),
    WHATSAPP("WhatsApp", true),
    CUSTOM_WEBHOOK("Custom Webhook", true)
}

@Serializable
@Entity(
    tableName = "queued_messages",
    indices = [Index(value = ["idempotencyKey"], unique = true)]
)
data class QueuedMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val idempotencyKey: String,
    val channel: String = QueuedMessageChannel.SMS.name,
    val recipient: String,
    val subject: String = "",
    val body: String,
    val scheduledAtMillis: Long = System.currentTimeMillis(),
    val status: String = QueuedMessageStatus.DRAFT.name,
    val preApproved: Boolean = false,
    val requiresFinalConfirmation: Boolean = true,
    val retryCount: Int = 0,
    val maxRetries: Int = 3,
    val externalMessageId: String = "",
    val lastError: String = "",
    val createdAtMillis: Long = System.currentTimeMillis(),
    val updatedAtMillis: Long = System.currentTimeMillis()
)

@Serializable
@Entity(
    tableName = "dynamic_pages",
    indices = [Index(value = ["slug"], unique = true)]
)
data class DynamicPageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val slug: String,
    val title: String,
    val description: String = "",
    val iconName: String = "Dashboard",
    val schemaJson: String,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val updatedAtMillis: Long = System.currentTimeMillis()
)

@Serializable
@Entity(
    tableName = "dynamic_page_records",
    foreignKeys = [
        ForeignKey(
            entity = DynamicPageEntity::class,
            parentColumns = ["id"],
            childColumns = ["pageId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("pageId")]
)
data class DynamicPageRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val pageId: Long,
    val dataJson: String,
    val status: String = "Active",
    val createdAtMillis: Long = System.currentTimeMillis(),
    val updatedAtMillis: Long = System.currentTimeMillis()
)

enum class PermissionTier(val level: Int, val label: String) {
    LEVEL_1_LOCAL_ROUTINE(1, "Level 1 — Local Routine"),
    LEVEL_2_AUTHORIZED_INTEGRATION(2, "Level 2 — Authorized Integration"),
    LEVEL_3_SENSITIVE_EXTERNAL(3, "Level 3 — Sensitive External"),
    LEVEL_4_HIGH_IMPACT(4, "Level 4 — High-Impact / Irreversible")
}

@Serializable
@Entity(
    tableName = "permission_policies",
    indices = [Index(value = ["scopeKey"], unique = true)]
)
data class PermissionPolicyEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val scopeKey: String,
    val displayName: String,
    val tier: String = PermissionTier.LEVEL_1_LOCAL_ROUTINE.name,
    val isGranted: Boolean = false,
    val allowAutonomous: Boolean = false,
    val description: String = "",
    val updatedAtMillis: Long = System.currentTimeMillis()
)

@Serializable
@Entity(tableName = "tool_configs")
data class ToolConfigEntity(
    @PrimaryKey val toolName: String,
    val enabled: Boolean = true,
    val lastExecutedAtMillis: Long? = null,
    val lastStatus: String = "NEVER",
    val lastError: String = ""
)

@Serializable
@Entity(tableName = "local_llm_models")
data class LocalModelEntity(
    @PrimaryKey val id: String,
    val displayName: String,
    val fileName: String,
    val format: String = "LITERTLM",
    val downloadUrl: String = "",
    val sha256Expected: String = "",
    val sha256Actual: String = "",
    val sizeBytes: Long = 0L,
    val minRamGb: Int = 4,
    val localFilePath: String = "",
    val status: String = "NOT_INSTALLED",
    val isSelected: Boolean = false,
    val installedAtMillis: Long? = null,
    val lastError: String = ""
)

@Serializable
@Entity(tableName = "generated_images")
data class GeneratedImageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val prompt: String,
    val negativePrompt: String = "",
    val providerKind: String,
    val modelName: String,
    val width: Int = 1024,
    val height: Int = 1024,
    val localFilePath: String,
    val visionAnalysis: String = "",
    val createdAtMillis: Long = System.currentTimeMillis()
)

@Serializable
@Entity(tableName = "focus_attempt_logs")
data class FocusAttemptLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionTitle: String,
    val packageName: String,
    val appLabel: String,
    val actionTaken: String,
    val timestampMillis: Long = System.currentTimeMillis()
)

@Serializable
@Entity(tableName = "exam_plans")
data class ExamPlanEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val subjectId: Long? = null,
    val examEpochDay: Long,
    val totalChapters: Int = 0,
    val preparedChapters: Int = 0,
    val dailyStudyMinutes: Int = 90,
    val notes: String = "",
    val aiTimetableJson: String = "[]",
    val isActive: Boolean = true,
    val updatedAtMillis: Long = System.currentTimeMillis()
)

@Serializable
@Entity(
    tableName = "google_accounts",
    indices = [Index(value = ["email"], unique = true)]
)
data class GoogleAccountEntity(
    @PrimaryKey val accountKey: String,
    val email: String,
    val displayName: String = "",
    val avatarUrl: String = "",
    val secretSlot: String,
    val clientId: String = "",
    val grantedScopes: String = "",
    val status: String = "CONNECTED", // CONNECTED, NEEDS_REAUTH, INSUFFICIENT_SCOPE, DISCONNECTED, REVOKED, ERROR
    val lastError: String = "",
    val lastSyncAtMillis: Long? = null,
    val storageQuotaUsedBytes: Long = 0L,
    val storageQuotaTotalBytes: Long = 0L,
    val isDefault: Boolean = false,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val updatedAtMillis: Long = System.currentTimeMillis()
)

@Serializable
@Entity(
    tableName = "cloud_file_metadata",
    indices = [Index("accountKey"), Index("driveFileId")]
)
data class CloudFileMetadataEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val accountKey: String,
    val driveFileId: String,
    val parentFolderId: String = "root",
    val fileName: String,
    val mimeType: String = "application/octet-stream",
    val sizeBytes: Long = 0L,
    val modifiedTime: String = "",
    val localCachePath: String = "",
    val storagePolicy: String = "CLOUD_PREFERRED_LOCAL_CACHE",
    val syncStatus: String = "SYNCED", // SYNCED, CACHED, LOCAL_REMOVED, UPLOAD_PENDING, ERROR
    val isEncrypted: Boolean = false,
    val localOriginalDeleted: Boolean = false,
    val updatedAtMillis: Long = System.currentTimeMillis()
)

@Serializable
@Entity(
    tableName = "backup_records",
    indices = [Index("accountKey"), Index("driveFileId")]
)
data class BackupRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val accountKey: String,
    val driveFileId: String = "",
    val folderId: String = "root",
    val fileName: String,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val sizeBytes: Long = 0L,
    val sha256Hex: String = "",
    val isEncrypted: Boolean = true,
    val categoriesCsv: String = "",
    val schemaVersion: Int = 7,
    val verified: Boolean = false,
    val status: String = "COMPLETED", // IN_PROGRESS, COMPLETED, FAILED, PRUNED
    val errorMessage: String = ""
)
