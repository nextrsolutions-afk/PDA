package com.example.core.offline

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Environment
import android.os.StatFs
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import com.example.core.focus.FocusModeManager
import com.example.core.messaging.OfflineMessageQueueManager
import com.example.core.security.SecurityCenterManager
import com.example.core.security.SecurityScope
import com.example.data.local.entity.DynamicPageEntity
import com.example.data.local.entity.MemoryCategory
import com.example.data.local.entity.MemoryEntity
import com.example.data.local.entity.NoteEntity
import com.example.data.local.entity.QueuedMessageChannel
import com.example.data.local.entity.RecurrenceType
import com.example.data.local.entity.ReminderEntity
import com.example.data.local.entity.ReminderStatus
import com.example.data.local.entity.TaskEntity
import com.example.data.local.entity.TaskPriority
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.AiAndMemoryRepository
import com.example.data.repository.ProductivityRepository
import kotlinx.coroutines.flow.first
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import kotlin.math.pow

data class OfflineCommandResult(
    val handled: Boolean,
    val title: String,
    val reply: String,
    val category: String = "LOCAL"
)

data class OfflineCapabilityStatus(
    val name: String,
    val description: String,
    val status: CapabilityAvailability,
    val isLocal: Boolean
)

enum class CapabilityAvailability(val label: String) {
    AVAILABLE_OFFLINE("Available Offline"),
    AVAILABLE_ONLINE_ONLY("Online Only"),
    WAITING_FOR_PERMISSION("Waiting for Permission"),
    WAITING_FOR_AUTH("Waiting for Auth"),
    NOT_INSTALLED("Not Installed"),
    TEMPORARILY_UNAVAILABLE("Temporarily Unavailable")
}

data class DeviceAiCompatibilityReport(
    val totalRamMb: Long,
    val availableStorageMb: Long,
    val primaryAbi: String,
    val isArm64: Boolean,
    val recommendedTier: String,
    val canRunSmallModel: Boolean,
    val summary: String,
    val modelCatalog: List<LocalAiModelOption>
)

data class LocalAiModelOption(
    val id: String,
    val name: String,
    val sizeMb: Int,
    val minRamMb: Int,
    val minStorageMb: Int,
    val description: String,
    val downloadUrl: String,
    val compatible: Boolean,
    val compatibilityReason: String
)

object OfflineCapabilityInspector {
    fun isInternetAvailable(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    fun observeConnectivity(context: Context): Flow<Boolean> = callbackFlow {
        val appContext = context.applicationContext
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        trySend(isInternetAvailable(appContext))
        if (cm == null) {
            close()
            return@callbackFlow
        }
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                trySend(isInternetAvailable(appContext))
            }

            override fun onLost(network: Network) {
                trySend(isInternetAvailable(appContext))
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                val hasInternet = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                trySend(hasInternet)
            }
        }
        val registered = runCatching {
            cm.registerDefaultNetworkCallback(callback)
            true
        }.getOrDefault(false)
        awaitClose {
            if (registered) {
                runCatching { cm.unregisterNetworkCallback(callback) }
            }
        }
    }

    fun inspectDeviceAiCompatibility(context: Context): DeviceAiCompatibilityReport {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)
        val totalRamMb = (memInfo.totalMem / (1024L * 1024L)).coerceAtLeast(1024L)

        val stat = StatFs(Environment.getDataDirectory().path)
        val availableStorageMb = (stat.availableBytes / (1024L * 1024L)).coerceAtLeast(0L)
        val abis = Build.SUPPORTED_ABIS?.toList().orEmpty()
        val primaryAbi = abis.firstOrNull().orEmpty().ifBlank { "arm64-v8a" }
        val isArm64 = abis.isEmpty() || abis.any {
            it.contains("arm64", ignoreCase = true) || it.contains("x86_64", ignoreCase = true)
        }

        val candidates = listOf(
            LocalAiModelOption(
                id = "gemma3_1b_it_litertlm",
                name = "Gemma 3 1B IT (int4 .litertlm)",
                sizeMb = 550,
                minRamMb = 4096,
                minStorageMb = 1400,
                description = "Compact instruction model formatted for Android LiteRT-LM.",
                downloadUrl = "https://huggingface.co/litert-community/Gemma3-1B-IT",
                compatible = isArm64 && totalRamMb >= 4096 && availableStorageMb >= 1400,
                compatibilityReason = buildReason(isArm64, totalRamMb, 4096, availableStorageMb, 1400)
            ),
            LocalAiModelOption(
                id = "qwen2_5_1_5b_litertlm",
                name = "Qwen 2.5 1.5B Instruct (int8 .litertlm)",
                sizeMb = 1550,
                minRamMb = 4096,
                minStorageMb = 2500,
                description = "General reasoning LiteRT-LM bundle; requires ~2.5 GB free space.",
                downloadUrl = "https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct",
                compatible = isArm64 && totalRamMb >= 4096 && availableStorageMb >= 2500,
                compatibilityReason = buildReason(isArm64, totalRamMb, 4096, availableStorageMb, 2500)
            )
        )

        val canRunSmall = candidates.any { it.compatible }
        val tier = when {
            totalRamMb >= 6144 && isArm64 -> "Capable (1B–3B quantized)"
            totalRamMb >= 4096 && isArm64 -> "Standard (0.5B–1B quantized)"
            else -> "Basic (Deterministic offline engine recommended)"
        }
        val summary = "RAM: ${totalRamMb} MB • Free storage: ${availableStorageMb} MB • ABI: $primaryAbi. " +
            if (canRunSmall) "On-device quantized models can be downloaded manually with your consent; basic offline commands always run without any model."
            else "Insufficient RAM/storage or unsupported ABI for local LLMs. PDA's deterministic offline system remains 100% functional."

        return DeviceAiCompatibilityReport(
            totalRamMb = totalRamMb,
            availableStorageMb = availableStorageMb,
            primaryAbi = primaryAbi,
            isArm64 = isArm64,
            recommendedTier = tier,
            canRunSmallModel = canRunSmall,
            summary = summary,
            modelCatalog = candidates
        )
    }

    private fun buildReason(
        isArm64: Boolean,
        ramMb: Long,
        minRam: Int,
        storageMb: Long,
        minStorage: Int
    ): String = when {
        !isArm64 -> "Requires 64-bit ARM64/x86_64 ABI"
        ramMb < minRam -> "Needs ${minRam} MB RAM (detected ${ramMb} MB)"
        storageMb < minStorage -> "Needs ${minStorage} MB free storage (detected ${storageMb} MB)"
        else -> "Compatible with this device (manual download required)"
    }
}

/**
 * Deterministic, zero-dependency local command engine so PDA works reliably offline
 * without requiring cloud APIs or a downloaded local LLM.
 */
class OfflineCommandProcessor(
    private val productivityRepo: ProductivityRepository,
    private val aiMemoryRepo: AiAndMemoryRepository,
    private val preferencesRepo: UserPreferencesRepository,
    private val queueManager: OfflineMessageQueueManager? = null,
    private val focusModeManager: FocusModeManager? = null,
    private val securityCenterManager: SecurityCenterManager? = null
) {

    private fun isScopeUnlocked(scope: SecurityScope): Boolean =
        securityCenterManager?.isScopeUnlockedInSession(scope) == true

    private fun lockedScopeMessage(scope: SecurityScope, actionLabel: String): String {
        val codeName = if (scope == SecurityScope.CODE_A) "Code A" else "Code B"
        val sec = securityCenterManager
        return when {
            sec == null -> "$codeName (Owner Security) is locked: Security Center unavailable before $actionLabel."
            sec.isScopeConfigured(scope) -> "$codeName is locked. Unlock $codeName in Owner Security Center before $actionLabel."
            else -> "$codeName is not configured yet. Configure and unlock $codeName in Owner Security Center before $actionLabel."
        }
    }

    suspend fun process(rawInput: String): OfflineCommandResult {
        val text = rawInput.trim()
        if (text.isEmpty()) {
            return OfflineCommandResult(false, "Empty input", "Enter a command or question.")
        }
        val lower = text.lowercase()

        // 1. Offline Mode / Focus Mode toggles (English, Roman Urdu, Urdu)
        if (lower.contains("enable offline mode") || lower == "offline mode on" || lower == "go offline" ||
            lower.contains("offline chalu") || lower.contains("offline on") || lower.contains("آف لائن موڈ آن")
        ) {
            if (!isScopeUnlocked(SecurityScope.CODE_B)) {
                return OfflineCommandResult(true, "Code B Required", lockedScopeMessage(SecurityScope.CODE_B, "enabling Offline Mode"), "SETTINGS")
            }
            preferencesRepo.updateOfflineModeEnabled(true)
            return OfflineCommandResult(true, "Offline Mode Enabled", "PDA is now in dedicated Offline Mode. External AI & API requests are paused.", "SETTINGS")
        }
        if (lower.contains("disable offline mode") || lower == "offline mode off" || lower == "go online" ||
            lower.contains("offline band") || lower.contains("offline off") || lower.contains("آف لائن موڈ بند")
        ) {
            if (!isScopeUnlocked(SecurityScope.CODE_B)) {
                return OfflineCommandResult(true, "Code B Required", lockedScopeMessage(SecurityScope.CODE_B, "disabling Offline Mode"), "SETTINGS")
            }
            preferencesRepo.updateOfflineModeEnabled(false)
            return OfflineCommandResult(true, "Offline Mode Disabled", "External requests are permitted again (subject to Privacy Center rules).", "SETTINGS")
        }
        if (lower.contains("stop focus") || lower.contains("exit focus") || lower.contains("end focus") ||
            lower.contains("focus band") || lower.contains("focus khatam") || lower.contains("فوکس بند")
        ) {
            val msg = focusModeManager?.stopFocusSession()?.message ?: run {
                preferencesRepo.clearFocusSession()
                "Focus Mode ended and previous preferences restored."
            }
            return OfflineCommandResult(true, "Focus Mode Ended", msg, "FOCUS")
        }
        if ((lower.contains("focus mode") || lower.contains("focus")) &&
            (lower.contains("enable") || lower.contains("start") || lower.contains("shuru") || lower.contains("lagao") || lower.contains("شروع"))
        ) {
            val mins = Regex("(\\d+)\\s*(?:min|minute|minutes|m|منٹ)\\b").find(lower)?.groupValues?.get(1)?.toIntOrNull() ?: 30
            val result = focusModeManager?.startFocusSession(
                title = "Focus Session",
                durationMinutes = mins.coerceIn(5, 480),
                allowedActivities = "Tasks, Notes, Offline Assistant",
                enableSystemDndIfGranted = true
            )
            val msg = result?.message ?: "Focus Mode active for $mins minutes."
            return OfflineCommandResult(true, "Focus Mode Started", msg, "FOCUS")
        }

        // 2. Show pending tasks
        if (lower.contains("pending tasks") || lower.contains("show tasks") || lower.contains("my tasks") || lower == "tasks" ||
            lower.contains("mere tasks") || lower.contains("pending kam") || lower.contains("pending kaam") ||
            lower.contains("kaam dikhao") || lower.contains("tasks dikhao") || lower.contains("میرے کام") || lower.contains("کام دکھاؤ")
        ) {
            val tasks = productivityRepo.tasks.first().filter { !it.isCompleted }
            val reply = if (tasks.isEmpty()) {
                "You have no pending local tasks."
            } else {
                "Pending tasks (${tasks.size}):\n" + tasks.take(10).joinToString("\n") {
                    "• [${it.priority}] ${it.title} (${it.category})"
                }
            }
            return OfflineCommandResult(true, "Local Tasks", reply, "TASKS")
        }

        // 3. Complete a task
        if (lower.startsWith("complete task ") || lower.startsWith("finish task ") || lower.startsWith("mark task ") ||
            lower.startsWith("task mukammal ") || lower.startsWith("kaam mukammal ")
        ) {
            val query = text
                .replace(Regex("(?i)^(complete task|finish task|mark task|task mukammal|kaam mukammal)\\s+"), "")
                .removeSuffix("done").trim()
            val match = productivityRepo.tasks.first().firstOrNull {
                !it.isCompleted && it.title.contains(query, ignoreCase = true)
            }
            return if (match != null) {
                productivityRepo.toggleTaskComplete(match)
                OfflineCommandResult(true, "Task Completed", "Marked \"${match.title}\" as completed.", "TASKS")
            } else {
                OfflineCommandResult(true, "Task Not Found", "No open task matching \"$query\".", "TASKS")
            }
        }

        // 4. Create task
        if (lower.startsWith("create a task") || lower.startsWith("create task") || lower.startsWith("add task") ||
            lower.startsWith("naya kam") || lower.startsWith("naya kaam") || lower.startsWith("task banao") ||
            lower.startsWith("kaam shamil") || lower.startsWith("نیا کام")
        ) {
            val cleaned = text
                .replace(Regex("^(?i)(create a task|create task|add task|naya kam|naya kaam|task banao|kaam shamil karo|kaam shamil|نیا کام)\\s*(?:for tomorrow|tomorrow|kal ke liye|kal|today|aaj|to)?[:\\s]*"), "")
                .trim()
                .ifBlank { "Offline Task" }
            val daysOffset = if (lower.contains("tomorrow") || lower.contains("kal") || lower.contains("کل")) 1L else 0L
            val due = LocalDate.now().plusDays(daysOffset).toEpochDay()
            productivityRepo.saveTask(
                TaskEntity(
                    title = cleaned,
                    priority = TaskPriority.MEDIUM.name,
                    category = "Personal",
                    dueDateEpochDay = due
                )
            )
            val dayLabel = if (daysOffset == 1L) "tomorrow" else "today"
            return OfflineCommandResult(true, "Task Saved Locally", "Created task \"$cleaned\" due $dayLabel.", "TASKS")
        }

        // 5. Save note
        if (lower.startsWith("save this note") || lower.startsWith("create a note") || lower.startsWith("create note") || lower.startsWith("note:") ||
            lower.startsWith("note likho") || lower.startsWith("note save karo") || lower.startsWith("نوٹ لکھیں")
        ) {
            val body = text
                .replace(Regex("^(?i)(save this note|create a note|create note|note likho|note save karo|note|نوٹ لکھیں)[:\\s]*"), "")
                .trim()
            if (body.isBlank()) {
                return OfflineCommandResult(true, "Note Empty", "Please provide note text after the command.", "NOTES")
            }
            val title = body.lineSequence().first().take(42)
            productivityRepo.saveNote(NoteEntity(title = title, content = body, category = "Offline"))
            return OfflineCommandResult(true, "Note Saved Locally", "Saved note \"$title\".", "NOTES")
        }

        // 6. Create reminder
        if (lower.startsWith("remind me") || lower.startsWith("create a reminder") || lower.startsWith("create reminder") ||
            lower.startsWith("yaad dilana") || lower.startsWith("mujhe yaad dila") || lower.startsWith("reminder lagao") ||
            lower.startsWith("مجھے یاد دلائیں") || lower.startsWith("یاد دلانا")
        ) {
            val mins = Regex("(?:in|baad)\\s+(\\d+)\\s*(?:min|minute|minutes|m|منٹ)").find(lower)?.groupValues?.get(1)?.toLongOrNull()
                ?: Regex("(\\d+)\\s*(?:min|minute|minutes|منٹ)\\s*(?:baad|later)?").find(lower)?.groupValues?.get(1)?.toLongOrNull()
                ?: if (lower.contains("tomorrow") || lower.contains("kal") || lower.contains("کل")) 24L * 60L else 30L
            val title = text
                .replace(Regex("^(?i)(remind me to|remind me|create a reminder|create reminder|yaad dilana|mujhe yaad dilao|mujhe yaad dila|reminder lagao|مجھے یاد دلائیں|یاد دلانا)\\s*(later|tomorrow|kal|in \\d+ minutes?|\\d+ minutes? baad)?[:\\s]*"), "")
                .trim()
                .ifBlank { "PDA Reminder" }
            val trigger = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(mins.coerceIn(1L, 525600L))
            productivityRepo.saveReminder(
                ReminderEntity(
                    title = title,
                    notes = "Created in Offline System",
                    triggerAtMillis = trigger,
                    recurrence = RecurrenceType.NONE.name,
                    status = ReminderStatus.SCHEDULED.name
                )
            )
            return OfflineCommandResult(true, "Reminder Scheduled", "Saved local reminder \"$title\" (${mins}m from now).", "REMINDERS")
        }

        // 7. Prepare / schedule offline message
        if (lower.contains("prepare a message") || lower.contains("schedule a message") || lower.contains("schedule this message") ||
            lower.contains("paigham schedule") || lower.contains("message schedule") || lower.contains("پیغام شیڈول") ||
            ((lower.contains("send ") || lower.contains("bhejo ")) && (lower.contains("whatsapp") || lower.contains("telegram") || lower.contains("sms") || lower.contains("email")))
        ) {
            val channel = when {
                lower.contains("whatsapp") -> QueuedMessageChannel.WHATSAPP
                lower.contains("telegram") -> QueuedMessageChannel.TELEGRAM
                lower.contains("email") -> QueuedMessageChannel.EMAIL
                else -> QueuedMessageChannel.SMS
            }
            val recipientMatch = Regex("(?i)(?:to|for|send|ko)\\s+([A-Za-z0-9_+@. -]{2,32})").find(text)
            val recipient = recipientMatch?.groupValues?.get(1)?.trim() ?: "Pending Recipient"
            val bodyMatch = Regex("(?i)(?:saying|message|kehna|:)\\s+(.+)$").find(text)
            val body = bodyMatch?.groupValues?.get(1)?.trim().orEmpty().ifBlank { text }
            val scheduleAt = if (lower.contains("tomorrow") || lower.contains("kal") || lower.contains("کل")) {
                System.currentTimeMillis() + TimeUnit.HOURS.toMillis(12)
            } else {
                System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(1)
            }
            val queued = queueManager?.enqueueMessage(
                channel = channel,
                recipient = recipient,
                subject = if (channel == QueuedMessageChannel.EMAIL) "PDA Message" else "",
                body = body,
                scheduledAtMillis = scheduleAt,
                preApproved = false
            )
            return if (queued != null) {
                OfflineCommandResult(
                    true,
                    "Queued Locally (${queued.status})",
                    "Saved ${channel.label} message for \"$recipient\" in Offline Message Queue (status: ${queued.status}). It will NOT be sent until approved and required connectivity/auth are available.",
                    "QUEUE"
                )
            } else {
                OfflineCommandResult(true, "Queue Unavailable", "Unable to enqueue message.", "QUEUE")
            }
        }

        // 8a. Save explicit local memory offline
        if (lower.startsWith("remember that ") || lower.startsWith("remember ") ||
            lower.startsWith("save memory ") || lower.startsWith("save memory:") ||
            lower.startsWith("yaad rakho ") || lower.startsWith("yaad rakhna ") || lower.startsWith("یاد رکھو ")
        ) {
            if (!isScopeUnlocked(SecurityScope.CODE_A)) {
                return OfflineCommandResult(
                    true,
                    "Code A Required",
                    lockedScopeMessage(SecurityScope.CODE_A, "saving personal memories"),
                    "MEMORY"
                )
            }
            val prefs = preferencesRepo.preferencesFlow.first()
            if (!prefs.memoryEnabled) {
                return OfflineCommandResult(
                    true,
                    "Local Memory Disabled",
                    "Personal memory is turned off in Privacy Center.",
                    "MEMORY"
                )
            }
            val fact = text
                .replace(Regex("^(?i)(remember that|remember|save memory|yaad rakho|yaad rakhna|یاد رکھو)[:\\s]*"), "")
                .trim()
            if (fact.isBlank()) {
                return OfflineCommandResult(true, "Memory Empty", "Specify what you want PDA to remember.", "MEMORY")
            }
            val lowerFact = fact.lowercase()
            val sensitiveKeywords = listOf("password", "pin ", "pin:", "otp", "cvv", "cnic", "credit card", "bank account")
            if (sensitiveKeywords.any { lowerFact.contains(it) }) {
                return OfflineCommandResult(
                    true,
                    "Sensitive Memory Held",
                    "This looks sensitive (${sensitiveKeywords.first { lowerFact.contains(it) }}). Please save sensitive credentials explicitly inside the Memory screen so they can be marked Sensitive.",
                    "MEMORY"
                )
            }
            val title = fact.lineSequence().first().take(40)
            aiMemoryRepo.saveMemory(
                MemoryEntity(
                    title = title,
                    content = fact,
                    category = MemoryCategory.USER_FACT.name,
                    userApproved = true,
                    isSensitive = false
                )
            )
            return OfflineCommandResult(true, "Saved to Local Memory", "Remembered locally: \"$fact\".", "MEMORY")
        }

        // 8b. What do you remember?
        if (lower.contains("what do you remember") || lower.contains("show memory") || lower.contains("my memories") ||
            lower.contains("tumhe kya yaad") || lower.contains("meri yaad") || lower.contains("میری یادیں") || lower.contains("تمہیں کیا یاد")
        ) {
            if (!isScopeUnlocked(SecurityScope.CODE_A)) {
                return OfflineCommandResult(
                    true,
                    "Code A Required",
                    lockedScopeMessage(SecurityScope.CODE_A, "reading personal memories"),
                    "MEMORY"
                )
            }
            val prefs = preferencesRepo.preferencesFlow.first()
            if (!prefs.memoryEnabled) {
                return OfflineCommandResult(
                    true,
                    "Local Memory Disabled",
                    "Personal memory access is disabled in Privacy Center.",
                    "MEMORY"
                )
            }
            val memories = aiMemoryRepo.getApprovedMemories().filter {
                !it.isSensitive || prefs.privacyCategories.shareSensitiveMemories
            }
            val reply = if (memories.isEmpty()) {
                "No personal memories saved yet."
            } else {
                "Approved local memories (${memories.size}):\n" + memories.take(10).joinToString("\n") {
                    "• [${it.category}] ${it.title}: ${it.content}"
                }
            }
            return OfflineCommandResult(true, "Local Memory", reply, "MEMORY")
        }

        // 8c. Today's schedule / calendar & reminders offline
        if (lower.contains("my schedule") || lower.contains("today's schedule") || lower.contains("todays schedule") ||
            lower.contains("upcoming events") || lower == "schedule" || lower == "calendar" ||
            lower.contains("aaj ka schedule") || lower.contains("آج کا شیڈول")
        ) {
            val todayEpoch = LocalDate.now().toEpochDay()
            val tomorrowEpoch = todayEpoch + 1L
            val events = productivityRepo.plannerEvents.first()
                .filter { it.dateEpochDay in todayEpoch..tomorrowEpoch }
                .sortedWith(compareBy({ it.dateEpochDay }, { it.startMinuteOfDay }))
            val nowMs = System.currentTimeMillis()
            val next48h = nowMs + TimeUnit.HOURS.toMillis(48)
            val reminders = productivityRepo.reminders.first()
                .filter { it.status == ReminderStatus.SCHEDULED.name && it.triggerAtMillis in nowMs..next48h }
                .sortedBy { it.triggerAtMillis }
            val lines = mutableListOf<String>()
            events.forEach { ev ->
                val dayLabel = if (ev.dateEpochDay == todayEpoch) "Today" else "Tomorrow"
                val hh = ev.startMinuteOfDay / 60
                val mm = ev.startMinuteOfDay % 60
                lines += "• [$dayLabel %02d:%02d] ${ev.title}".format(hh, mm)
            }
            val timeFmt = DateTimeFormatter.ofPattern("MMM d HH:mm")
            reminders.forEach { rem ->
                val whenStr = Instant.ofEpochMilli(rem.triggerAtMillis)
                    .atZone(ZoneId.systemDefault())
                    .toLocalDateTime()
                    .format(timeFmt)
                lines += "• [Reminder $whenStr] ${rem.title}"
            }
            val reply = if (lines.isEmpty()) {
                "No scheduled events or reminders for today or tomorrow."
            } else {
                "Upcoming Local Schedule (${lines.size}):\n" + lines.joinToString("\n")
            }
            return OfflineCommandResult(true, "Local Schedule", reply, "PLANNER")
        }

        // 9. Local math calculation
        if (lower.startsWith("calc ") || lower.startsWith("calculate ") ||
            lower.startsWith("hisab ") || lower.startsWith("hisaab ") || lower.startsWith("حساب ") ||
            Regex("^[0-9+\\-*/().\\s^]+$").matches(text)
        ) {
            val expr = text.replace(Regex("^(?i)(calculate|calc|hisab|hisaab|حساب)\\s+"), "").trim()
            val evaluated = safeEvaluateMath(expr)
            return if (evaluated != null) {
                OfflineCommandResult(true, "Offline Calculator", "$expr = $evaluated", "CALCULATOR")
            } else {
                OfflineCommandResult(true, "Calculator Error", "Could not parse expression \"$expr\".", "CALCULATOR")
            }
        }

        // 10. Local search across PDA records
        if (lower.startsWith("search ") || lower.startsWith("find ") ||
            lower.startsWith("talash ") || lower.startsWith("dhundo ") || lower.startsWith("تلاش ")
        ) {
            val query = text.replace(Regex("^(?i)(search local|search|find|talash|dhundo|تلاش)\\s+"), "").trim()
            val results = searchLocalRecords(query)
            return OfflineCommandResult(true, "Local Search: \"$query\"", results, "SEARCH")
        }

        return OfflineCommandResult(
            handled = false,
            title = "Offline Command Processor",
            reply = "Offline mode supports English, Roman Urdu & Urdu commands:\n" +
                "• \"Create a task for tomorrow to review notes\" / \"Naya kaam kal ke liye: Bill jama karna\"\n" +
                "• \"Save this note: Meeting summary\" / \"Note likho: Wifi details\"\n" +
                "• \"Show my pending tasks\" / \"Mere tasks dikhao\"\n" +
                "• \"Today's schedule\" / \"Aaj ka schedule\"\n" +
                "• \"Remind me in 30 minutes to call Ali\" / \"Mujhe yaad dila 15 min baad\"\n" +
                "• \"Remember that my dentist is Dr. Ahmed\" / \"Yaad rakho...\"\n" +
                "• \"Prepare a message to Ali saying I will call tomorrow\"\n" +
                "• \"Calculate (1250 * 4) + 300\" / \"Hisab 1250 * 4\"\n" +
                "• \"Search local project\" / \"Talash project\"\n" +
                "• \"What do you remember?\" / \"Tumhe kya yaad hai?\"",
            category = "HELP"
        )
    }

    suspend fun searchLocalRecords(query: String): String {
        val q = query.trim()
        if (q.isEmpty()) return "Enter a search keyword."
        val prefs = preferencesRepo.preferencesFlow.first()
        val tasks = productivityRepo.tasks.first().filter {
            it.title.contains(q, true) || it.description.contains(q, true)
        }
        val notes = productivityRepo.notes.first().filter {
            it.title.contains(q, true) || it.content.contains(q, true)
        }
        val memories = if (prefs.memoryEnabled && isScopeUnlocked(SecurityScope.CODE_A)) {
            aiMemoryRepo.getApprovedMemories().filter {
                (!it.isSensitive || prefs.privacyCategories.shareSensitiveMemories) &&
                    (it.title.contains(q, true) || it.content.contains(q, true))
            }
        } else emptyList()
        val docs = aiMemoryRepo.getKnowledgeDocumentsSync().filter {
            it.title.contains(q, true) || it.extractedText.contains(q, true)
        }
        val pages = aiMemoryRepo.getDynamicPagesSync().filter {
            it.title.contains(q, true) || it.description.contains(q, true)
        }
        val lines = mutableListOf<String>()
        tasks.take(4).forEach { lines += "• [Task] ${it.title}" }
        notes.take(4).forEach { lines += "• [Note] ${it.title}" }
        memories.take(4).forEach { lines += "• [Memory] ${it.title}: ${it.content.take(60)}" }
        docs.take(4).forEach { lines += "• [Document] ${it.title} (${it.pageCount}p)" }
        pages.take(3).forEach { lines += "• [Page] ${it.title}" }
        return if (lines.isEmpty()) {
            if (prefs.memoryEnabled && !isScopeUnlocked(SecurityScope.CODE_A)) {
                "No unlocked local records found. (Personal memories require Owner Code A.)"
            } else {
                "No matching local records found."
            }
        } else {
            lines.joinToString("\n")
        }
    }

    companion object {
        fun safeEvaluateMath(expr: String): Double? {
            val cleaned = expr.replace(" ", "")
            if (cleaned.isEmpty() || !cleaned.all { it.isDigit() || it in "+-*/().^" }) return null
            return runCatching { MathParser(cleaned).parse() }.getOrNull()
        }
    }

    private class MathParser(private val s: String) {
        private var pos = -1
        private var ch = 0

        private fun nextChar() {
            pos++
            ch = if (pos < s.length) s[pos].code else -1
        }

        private fun eat(charToEat: Int): Boolean {
            while (ch == ' '.code) nextChar()
            if (ch == charToEat) {
                nextChar()
                return true
            }
            return false
        }

        fun parse(): Double {
            nextChar()
            val x = parseExpression()
            if (pos < s.length) throw IllegalArgumentException("Unexpected char")
            return x
        }

        private fun parseExpression(): Double {
            var x = parseTerm()
            while (true) {
                x = when {
                    eat('+'.code) -> x + parseTerm()
                    eat('-'.code) -> x - parseTerm()
                    else -> return x
                }
            }
        }

        private fun parseTerm(): Double {
            var x = parseFactor()
            while (true) {
                x = when {
                    eat('*'.code) -> x * parseFactor()
                    eat('/'.code) -> {
                        val d = parseFactor()
                        if (d == 0.0) throw ArithmeticException("Divide by zero")
                        x / d
                    }
                    else -> return x
                }
            }
        }

        private fun parseFactor(): Double {
            if (eat('+'.code)) return parseFactor()
            if (eat('-'.code)) return -parseFactor()
            var x: Double
            val startPos = pos
            if (eat('('.code)) {
                x = parseExpression()
                if (!eat(')'.code)) throw IllegalArgumentException("Missing ')'")
            } else if ((ch in '0'.code..'9'.code) || ch == '.'.code) {
                while ((ch in '0'.code..'9'.code) || ch == '.'.code) nextChar()
                x = s.substring(startPos, pos).toDouble()
            } else {
                throw IllegalArgumentException("Unexpected char")
            }
            if (eat('^'.code)) x = x.pow(parseFactor())
            return x
        }
    }
}
