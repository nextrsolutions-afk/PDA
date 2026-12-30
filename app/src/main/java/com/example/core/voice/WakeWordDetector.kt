package com.example.core.voice

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/**
 * Wake phrases recognized by a local keyword-spotting engine.
 * Short triggers ([PDA], [PD]) carry elevated false-positive risk without a dedicated
 * neural/phonetic acoustic KWS model and must not be simulated with continuous SpeechRecognizer.
 */
enum class WakeWordPhrase(
    val phraseText: String,
    val requiresDedicatedKwsEngine: Boolean
) {
    HELLO_PDA("Hello PDA", requiresDedicatedKwsEngine = false),
    HEY_PDA("Hey PDA", requiresDedicatedKwsEngine = false),
    HI_PDA("Hi PDA", requiresDedicatedKwsEngine = false),
    PDA("PDA", requiresDedicatedKwsEngine = true),
    PD("PD", requiresDedicatedKwsEngine = true)
}

data class WakeWordDetectorConfig(
    val supportedPhrases: Set<WakeWordPhrase> = setOf(
        WakeWordPhrase.HELLO_PDA,
        WakeWordPhrase.HEY_PDA,
        WakeWordPhrase.HI_PDA,
        WakeWordPhrase.PDA,
        WakeWordPhrase.PD
    ),
    val localeTag: String = "en-US",
    val sampleRateHz: Int = 16_000,
    val confidenceThreshold: Float = 0.6f,
    val cooldownMs: Long = 2_000L
)

data class WakeWordDetectionEvent(
    val eventId: String = UUID.randomUUID().toString(),
    val phrase: WakeWordPhrase,
    val trailingCommand: String = "",
    val confidence: Float = 1.0f,
    val timestampMillis: Long = System.currentTimeMillis(),
    val source: String = "local_kws"
) {
    /**
     * Sanitized, length-bounded command payload handed downstream to the intent gate and assistant.
     * Bare wake phrases preserve "Hello PDA" so the existing app shell opens voice input.
     */
    val dispatchCommand: String
        get() = WakeCommandSanitizer.sanitizeCommand(trailingCommand).ifBlank { "Hello PDA" }

    val sanitizedEventId: String
        get() = WakeCommandSanitizer.sanitizeEventId(eventId)

    val dedupKey: String
        get() = "${phrase.name}:${WakeCommandSanitizer.sanitizeCommand(trailingCommand).lowercase()}"
}

/**
 * Shared command/event-ID sanitizer enforcing control-character stripping, whitespace collapsing,
 * and strict length bounds across detector events, [HelloPdaBus], and [MainActivity] intents.
 */
object WakeCommandSanitizer {
    const val MAX_COMMAND_LENGTH = 500
    const val MAX_EVENT_ID_LENGTH = 128

    private val CONTROL_CHAR_REGEX = Regex("[\\u0000-\\u001F\\u007F]+")
    private val WHITESPACE_REGEX = Regex("\\s+")

    fun sanitizeCommand(raw: String?): String {
        if (raw.isNullOrEmpty()) return ""
        return raw
            .replace(CONTROL_CHAR_REGEX, " ")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
            .take(MAX_COMMAND_LENGTH)
    }

    fun sanitizeEventId(raw: String?): String {
        if (raw.isNullOrEmpty()) return ""
        return raw
            .replace(CONTROL_CHAR_REGEX, "")
            .trim()
            .take(MAX_EVENT_ID_LENGTH)
    }

    private val BARE_WAKE_PHRASE_SET = setOf("hello pda", "hey pda", "hi pda", "pda", "pd")
    private val LEADING_WAKE_PREFIX_REGEX = Regex("^(?i)(?:hello|hey|hi)\\s+pda[,:;\\-!\\s]*")

    fun isBareWakePhrase(raw: String?): Boolean {
        val normalized = sanitizeCommand(raw)
            .trimEnd('.', '!', '?', ',', ':', ';')
            .lowercase()
        return normalized in BARE_WAKE_PHRASE_SET
    }

    fun stripLeadingWakePhrase(raw: String?): String {
        val clean = sanitizeCommand(raw)
        if (clean.isEmpty()) return ""
        val stripped = clean.replace(LEADING_WAKE_PREFIX_REGEX, "").trim()
        return if (isBareWakePhrase(clean) || isBareWakePhrase(stripped)) "" else stripped
    }
}

sealed class WakeWordDetectorState {
    data object Uninitialized : WakeWordDetectorState()
    data object Initializing : WakeWordDetectorState()
    data class Listening(val phrases: Set<WakeWordPhrase>) : WakeWordDetectorState()
    data class Paused(val reason: String) : WakeWordDetectorState()
    data class Unavailable(
        val reason: String,
        val missingDependency: String
    ) : WakeWordDetectorState()
    data class Error(
        val message: String,
        val recoverable: Boolean
    ) : WakeWordDetectorState()
    data object Stopped : WakeWordDetectorState()
}

data class WakeWordAvailabilityInfo(
    val available: Boolean,
    val engineName: String,
    val reason: String? = null,
    val missingDependency: String? = null
)

/**
 * Abstraction for a local, low-power wake-word detection engine.
 * Implementations must operate locally without launching an endless Android SpeechRecognizer loop.
 */
interface WakeWordDetector {
    val engineName: String
    val state: StateFlow<WakeWordDetectorState>
    val detections: SharedFlow<WakeWordDetectionEvent>

    suspend fun initialize(config: WakeWordDetectorConfig): Result<Unit>
    fun start(): Result<Unit>
    fun pause(reason: String)
    fun resume(): Result<Unit>
    fun stop()
    fun release()
}

/**
 * Honest default implementation used when no local KWS native library and trained acoustic model
 * (for "PDA" / "PD" / "Hello PDA") are bundled in the project.
 *
 * It never fakes detections and never falls back to a continuous SpeechRecognizer restart loop.
 */
class UnconfiguredLocalWakeWordDetector : WakeWordDetector {
    override val engineName: String = "UnconfiguredLocalKws"

    private val _state = MutableStateFlow<WakeWordDetectorState>(WakeWordDetectorState.Uninitialized)
    override val state: StateFlow<WakeWordDetectorState> = _state.asStateFlow()

    private val _detections = MutableSharedFlow<WakeWordDetectionEvent>(extraBufferCapacity = 4)
    override val detections: SharedFlow<WakeWordDetectionEvent> = _detections.asSharedFlow()

    override suspend fun initialize(config: WakeWordDetectorConfig): Result<Unit> {
        _state.value = WakeWordDetectorState.Unavailable(
            reason = UNAVAILABLE_REASON,
            missingDependency = MISSING_DEPENDENCY_SUMMARY
        )
        return Result.failure(IllegalStateException(UNAVAILABLE_REASON))
    }

    override fun start(): Result<Unit> {
        val unavailable = WakeWordDetectorState.Unavailable(
            reason = UNAVAILABLE_REASON,
            missingDependency = MISSING_DEPENDENCY_SUMMARY
        )
        _state.value = unavailable
        return Result.failure(IllegalStateException(unavailable.reason))
    }

    override fun pause(reason: String) {
        if (_state.value !is WakeWordDetectorState.Unavailable) {
            _state.value = WakeWordDetectorState.Paused(reason)
        }
    }

    override fun resume(): Result<Unit> = start()

    override fun stop() {
        if (_state.value !is WakeWordDetectorState.Unavailable) {
            _state.value = WakeWordDetectorState.Stopped
        }
    }

    override fun release() {
        _state.value = WakeWordDetectorState.Stopped
    }

    companion object {
        const val MISSING_DEPENDENCY_SUMMARY =
            "Bundle the official Apache-2.0 Sherpa-ONNX Android AAR (com.k2fsa.sherpa.onnx.KeywordSpotter) " +
                "plus an English KWS Zipformer model (e.g., sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01) " +
                "with tokenized keywords.txt for \"HELLO PDA\", \"HEY PDA\", \"PDA\", and \"PD\", then wire " +
                "SherpaOnnxWakeWordDetector via WakeWordDetectorProvider.factory."

        const val UNAVAILABLE_REASON =
            "Background wake-word detection unavailable: no local acoustic wake-word engine/model is bundled. " +
                "Use tap-to-talk in the assistant instead of continuous SpeechRecognizer polling."
    }
}

/**
 * Injection seam allowing a real local KWS engine (such as [SherpaOnnxWakeWordDetector])
 * or deterministic test fake to be supplied to [HelloPdaWakeService] without modifying UI or ViewModel layers.
 */
object WakeWordDetectorProvider {
    @Volatile
    var factory: () -> WakeWordDetector = { UnconfiguredLocalWakeWordDetector() }

    /**
     * Optional non-allocating availability probe so [HelloPdaWakeService.start] can fail fast
     * without constructing and leaking a stateful detector instance.
     */
    @Volatile
    var availabilityProbe: (() -> WakeWordAvailabilityInfo)? = null

    internal fun create(): WakeWordDetector = factory()

    internal fun probeAvailability(): WakeWordAvailabilityInfo {
        availabilityProbe?.let { return it() }
        val probe = factory()
        return try {
            if (probe is UnconfiguredLocalWakeWordDetector) {
                WakeWordAvailabilityInfo(
                    available = false,
                    engineName = probe.engineName,
                    reason = UnconfiguredLocalWakeWordDetector.UNAVAILABLE_REASON,
                    missingDependency = UnconfiguredLocalWakeWordDetector.MISSING_DEPENDENCY_SUMMARY
                )
            } else {
                WakeWordAvailabilityInfo(
                    available = true,
                    engineName = probe.engineName
                )
            }
        } finally {
            runCatching { probe.release() }
        }
    }

    internal fun resetToDefault() {
        factory = { UnconfiguredLocalWakeWordDetector() }
        availabilityProbe = null
    }
}

/**
 * Bounded, thread-safe deduplicator preventing repeated or stale wake events from triggering
 * duplicate launches, assistant calls, or intent replays.
 */
class WakeEventDeduplicator(
    private val windowMs: Long = 2_500L,
    private val maxEventAgeMs: Long = DEFAULT_MAX_EVENT_AGE_MS,
    private val maxRememberedIds: Int = 128,
    private val maxRememberedKeys: Int = 64,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private val lock = Any()
    private val seenEventIds = object : LinkedHashMap<String, Long>(maxRememberedIds, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean =
            size > maxRememberedIds
    }
    private val seenContentKeys = object : LinkedHashMap<String, Long>(maxRememberedKeys, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean =
            size > maxRememberedKeys
    }

    /**
     * Returns true if [event] should be accepted, false if it is stale (older than [maxEventAgeMs]
     * or excessively far in the future), has a duplicate event ID, or repeats the same normalized
     * phrase/command inside [windowMs].
     */
    fun shouldAccept(event: WakeWordDetectionEvent): Boolean = synchronized(lock) {
        val now = clock()
        if (maxEventAgeMs > 0L && event.timestampMillis > 0L) {
            val ageMs = now - event.timestampMillis
            if (ageMs > maxEventAgeMs || ageMs < -MAX_FUTURE_SKEW_MS) {
                return false
            }
        }
        val cleanId = event.sanitizedEventId
        if (cleanId.isNotEmpty() && seenEventIds.containsKey(cleanId)) {
            return false
        }
        val key = event.dedupKey
        val previousAt = seenContentKeys[key]
        if (previousAt != null && (now - previousAt) in 0 until windowMs) {
            return false
        }
        if (cleanId.isNotEmpty()) {
            seenEventIds[cleanId] = now
        }
        seenContentKeys[key] = now
        true
    }

    /**
     * Checks and records a raw command string using the sliding time window.
     */
    fun shouldAcceptCommand(command: String): Boolean = synchronized(lock) {
        val normalized = WakeCommandSanitizer.sanitizeCommand(command).lowercase()
        if (normalized.isEmpty()) return false
        val now = clock()
        val previousAt = seenContentKeys["CMD:$normalized"]
        if (previousAt != null && (now - previousAt) in 0 until windowMs) {
            return false
        }
        seenContentKeys["CMD:$normalized"] = now
        true
    }

    /**
     * Marks an external event ID (such as an Activity intent extra) as already handled.
     * Returns true the first time this non-blank ID is seen, false on duplicates.
     * Blank IDs return false so callers fall back to content-based deduplication instead of
     * unconditionally bypassing duplicate protection.
     */
    fun markEventIdIfNew(eventId: String): Boolean = synchronized(lock) {
        val clean = WakeCommandSanitizer.sanitizeEventId(eventId)
        if (clean.isEmpty()) return false
        if (seenEventIds.containsKey(clean)) return false
        seenEventIds[clean] = clock()
        true
    }

    fun hasSeenEventId(eventId: String): Boolean = synchronized(lock) {
        val clean = WakeCommandSanitizer.sanitizeEventId(eventId)
        if (clean.isEmpty()) return false
        seenEventIds.containsKey(clean)
    }

    fun clear() = synchronized(lock) {
        seenEventIds.clear()
        seenContentKeys.clear()
    }

    companion object {
        const val DEFAULT_MAX_EVENT_AGE_MS = 10_000L
        const val MAX_FUTURE_SKEW_MS = 2_000L
    }
}
