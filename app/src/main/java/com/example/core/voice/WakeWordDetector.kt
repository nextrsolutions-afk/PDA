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
     * Normalized command payload handed downstream to the intent gate and assistant.
     * Bare wake phrases preserve "Hello PDA" so the existing app shell opens voice input.
     */
    val dispatchCommand: String
        get() = trailingCommand.trim().ifBlank { "Hello PDA" }

    val dedupKey: String
        get() = "${phrase.name}:${trailingCommand.trim().lowercase()}"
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
            "Bundle an offline KWS engine + acoustic model for \"PDA\"/\"PD\"/\"Hello PDA\" " +
                "(e.g., Sherpa-ONNX KWS AAR + .onnx keyword model, openWakeWord ONNX runtime + model, " +
                "or licensed Picovoice Porcupine SDK + AccessKey + .ppn models) and register it via " +
                "WakeWordDetectorProvider.factory."

        const val UNAVAILABLE_REASON =
            "Background wake-word detection unavailable: no local acoustic wake-word engine/model is bundled. " +
                "Use tap-to-talk in the assistant instead of continuous SpeechRecognizer polling."
    }
}

/**
 * Injection seam allowing a real local KWS engine or deterministic test fake to be supplied
 * to [HelloPdaWakeService] without modifying UI or ViewModel layers.
 */
object WakeWordDetectorProvider {
    @Volatile
    var factory: () -> WakeWordDetector = { UnconfiguredLocalWakeWordDetector() }

    internal fun create(): WakeWordDetector = factory()

    internal fun resetToDefault() {
        factory = { UnconfiguredLocalWakeWordDetector() }
    }
}

/**
 * Bounded, thread-safe deduplicator preventing repeated wake events from triggering
 * duplicate launches, assistant calls, or intent replays.
 */
class WakeEventDeduplicator(
    private val windowMs: Long = 2_500L,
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
     * Returns true if [event] should be accepted, false if it is a duplicate event ID
     * or repeats the same normalized phrase/command inside [windowMs].
     */
    fun shouldAccept(event: WakeWordDetectionEvent): Boolean = synchronized(lock) {
        val now = clock()
        if (event.eventId.isNotBlank() && seenEventIds.containsKey(event.eventId)) {
            return false
        }
        val key = event.dedupKey
        val previousAt = seenContentKeys[key]
        if (previousAt != null && (now - previousAt) in 0 until windowMs) {
            return false
        }
        if (event.eventId.isNotBlank()) {
            seenEventIds[event.eventId] = now
        }
        seenContentKeys[key] = now
        true
    }

    /**
     * Checks and records a raw command string using the sliding time window.
     */
    fun shouldAcceptCommand(command: String): Boolean = synchronized(lock) {
        val normalized = command.trim().lowercase()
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
     * Returns true the first time this ID is seen, false on duplicates.
     */
    fun markEventIdIfNew(eventId: String): Boolean = synchronized(lock) {
        val clean = eventId.trim()
        if (clean.isEmpty()) return true
        if (seenEventIds.containsKey(clean)) return false
        seenEventIds[clean] = clock()
        true
    }

    fun clear() = synchronized(lock) {
        seenEventIds.clear()
        seenContentKeys.clear()
    }
}
