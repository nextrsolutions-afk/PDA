package com.example.core.voice

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.ArrayDeque

/**
 * Voice subsystem component identifiers for privacy-safe diagnostics.
 */
enum class VoiceComponent {
    WAKE_SERVICE,
    WAKE_BUS,
    KWS_DETECTOR,
    VOICE_CONTROLLER,
    AUDIO_FOCUS,
    MAIN_ACTIVITY,
    ASSISTANT_VM
}

/**
 * Allowlisted, fixed-vocabulary lifecycle event names.
 * By design, no raw audio, transcripts, spoken text, PII, or credentials can be represented.
 */
enum class VoiceDiagnosticEvent {
    START_REQUESTED,
    STARTED,
    START_REJECTED,
    ALREADY_RUNNING,
    PAUSED,
    RESUMED,
    STOPPED,
    DESTROYED,
    LOCKDOWN_STOP,
    PERMISSION_DENIED,
    PERMISSION_REVOKED,
    ENGINE_UNAVAILABLE,
    ENGINE_ERROR,
    RETRY_SCHEDULED,
    FOCUS_GRANTED,
    FOCUS_DENIED,
    FOCUS_INTERRUPTED,
    ROUTE_CHANGED,
    WAKE_ACCEPTED,
    WAKE_DEDUP_DROPPED,
    WAKE_STALE_DROPPED,
    WAKE_ROUTING_DISABLED,
    WAKE_QUEUED,
    BAL_FALLBACK_NOTIFIED,
    LISTEN_STARTED,
    LISTEN_STOPPED,
    LISTEN_CANCELLED,
    LISTEN_ERROR,
    ON_DEVICE_REQUIRED_BLOCKED,
    TTS_READY,
    TTS_UNAVAILABLE,
    TTS_INIT_TIMEOUT,
    TTS_STARTED,
    TTS_COMPLETED,
    TTS_STOPPED,
    TTS_SUPERSEDED,
    TTS_TIMEOUT,
    TTS_ERROR,
    RELEASED
}

/**
 * Immutable, privacy-safe diagnostic record.
 * Contains only timing, component, event code, normalized state label, and a short bounded
 * diagnostic code. Never stores audio samples, speech transcripts, spoken replies, or PII.
 */
data class VoiceDiagnosticEntry(
    val timestampMillis: Long,
    val component: VoiceComponent,
    val event: VoiceDiagnosticEvent,
    val state: String,
    val detailCode: String = ""
)

/**
 * Thread-safe, bounded in-memory ring buffer recording voice lifecycle transitions for
 * troubleshooting without persisting or exposing user speech content or PII.
 */
object VoiceDiagnostics {
    const val MAX_ENTRIES = 100
    const val MAX_STATE_LENGTH = 32
    const val MAX_DETAIL_CODE_LENGTH = 48

    private val SAFE_TOKEN_REGEX = Regex("[^A-Za-z0-9_.:/-]")
    private val lock = Any()
    private val buffer = ArrayDeque<VoiceDiagnosticEntry>(MAX_ENTRIES)

    private val _entries = MutableStateFlow<List<VoiceDiagnosticEntry>>(emptyList())
    val entries: StateFlow<List<VoiceDiagnosticEntry>> = _entries.asStateFlow()

    @Volatile
    private var clock: () -> Long = { System.currentTimeMillis() }

    /**
     * Records a privacy-safe lifecycle event. [state] and [detailCode] are sanitized to strict
     * token characters and short fixed length limits so free-form text cannot leak through.
     */
    fun record(
        component: VoiceComponent,
        event: VoiceDiagnosticEvent,
        state: String = "",
        detailCode: String = ""
    ) {
        val entry = VoiceDiagnosticEntry(
            timestampMillis = clock(),
            component = component,
            event = event,
            state = sanitizeToken(state, MAX_STATE_LENGTH),
            detailCode = sanitizeToken(detailCode, MAX_DETAIL_CODE_LENGTH)
        )
        val snapshotList = synchronized(lock) {
            while (buffer.size >= MAX_ENTRIES) {
                buffer.removeFirst()
            }
            buffer.addLast(entry)
            buffer.toList()
        }
        _entries.value = snapshotList
    }

    fun snapshot(): List<VoiceDiagnosticEntry> = synchronized(lock) { buffer.toList() }

    fun clear() {
        synchronized(lock) {
            buffer.clear()
        }
        _entries.value = emptyList()
    }

    fun exportSummary(maxLines: Int = 25): String {
        val recent = snapshot().takeLast(maxLines.coerceIn(1, MAX_ENTRIES))
        if (recent.isEmpty()) return "No voice lifecycle events recorded."
        return recent.joinToString("\n") { entry ->
            buildString {
                append(entry.timestampMillis)
                append(" [")
                append(entry.component.name)
                append("] ")
                append(entry.event.name)
                if (entry.state.isNotEmpty()) {
                    append(" state=")
                    append(entry.state)
                }
                if (entry.detailCode.isNotEmpty()) {
                    append(" code=")
                    append(entry.detailCode)
                }
            }
        }
    }

    internal fun setClockForTesting(customClock: () -> Long) {
        clock = customClock
    }

    internal fun resetForTesting() {
        clock = { System.currentTimeMillis() }
        clear()
    }

    /**
     * Restricts diagnostic tags to safe short tokens (alphanumeric plus `_ . : / -`), dropping
     * whitespace, quotes, newlines, and excess length so accidental prose or transcripts cannot be stored.
     */
    internal fun sanitizeToken(raw: String?, maxLength: Int): String {
        if (raw.isNullOrBlank()) return ""
        val trimmed = raw.trim()
        // Reject strings containing spaces or control chars beyond a short identifier:
        // convert non-safe chars to '_' and cap strictly.
        if (trimmed.contains('\n') || trimmed.contains('\r') || trimmed.contains(' ')) {
            return "REDACTED"
        }
        return trimmed
            .replace(SAFE_TOKEN_REGEX, "_")
            .take(maxLength)
    }
}
