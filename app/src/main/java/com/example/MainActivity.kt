package com.example

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import androidx.fragment.app.FragmentActivity
import com.example.core.ai.configureAppCheck
import com.example.core.integrations.OAuthCallbackBus
import com.example.core.voice.HelloPdaBus
import com.example.core.voice.HelloPdaWakeService
import com.example.ui.PdaApp

data class IncomingSharedContent(
    val id: Long = System.nanoTime(),
    val text: String? = null,
    val streamUris: List<Uri> = emptyList(),
    val mimeType: String? = null
)

class MainActivity : FragmentActivity() {
    private val wakeQueueLock = Any()
    private val pendingWakeCommands = java.util.ArrayDeque<String>(MAX_PENDING_WAKE_COMMANDS)
    private val wakeCommandState = mutableStateOf<String?>(null)
    private val incomingShareState = mutableStateOf<IncomingSharedContent?>(null)
    private var appContainer: PdaAppContainer? = null

    internal fun enqueueWakeCommand(command: String) {
        val clean = com.example.core.voice.WakeCommandSanitizer.sanitizeCommand(command)
        if (clean.isEmpty()) return
        val nextHead: String? = synchronized(wakeQueueLock) {
            if (wakeCommandState.value == null && pendingWakeCommands.isEmpty()) {
                wakeCommandState.value = clean
                clean
            } else {
                if (pendingWakeCommands.size >= MAX_PENDING_WAKE_COMMANDS) {
                    pendingWakeCommands.removeFirst()
                }
                pendingWakeCommands.addLast(clean)
                wakeCommandState.value
            }
        }
        com.example.core.voice.VoiceDiagnostics.record(
            com.example.core.voice.VoiceComponent.MAIN_ACTIVITY,
            com.example.core.voice.VoiceDiagnosticEvent.WAKE_QUEUED,
            state = if (nextHead != null) "PENDING" else "IDLE",
            detailCode = if (com.example.core.voice.WakeCommandSanitizer.isBareWakePhrase(clean)) "bare_wake" else "command"
        )
    }

    internal fun consumeWakeCommand() {
        synchronized(wakeQueueLock) {
            wakeCommandState.value = if (pendingWakeCommands.isNotEmpty()) {
                pendingWakeCommands.removeFirst()
            } else {
                null
            }
        }
    }

    internal fun currentWakeCommandForTesting(): String? = wakeCommandState.value

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure Firebase App Check with launch intent BEFORE UI or ViewModels.
        configureAppCheck(this, intent)
        if (savedInstanceState == null) {
            handleIncomingIntent(intent)
        }

        // STEP 2: Enable edge-to-edge layout and render PDA UI.
        enableEdgeToEdge()
        val container = (application as PdaApplication).container
        appContainer = container
        setContent {
            PdaApp(
                container = container,
                externalWakeCommand = wakeCommandState.value,
                onConsumeExternalWakeCommand = { consumeWakeCommand() },
                incomingSharedContent = incomingShareState.value,
                onConsumeIncomingShare = { incomingShareState.value = null }
            )
        }
    }

    override fun onResume() {
        super.onResume()
        appContainer?.securityCenterManager?.refreshSnapshot()
    }

    override fun onStop() {
        super.onStop()
        appContainer?.securityCenterManager?.onAppBackgrounded()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    internal fun handleIncomingIntent(incoming: Intent?) {
        if (incoming == null) return
        val eventId = com.example.core.voice.WakeCommandSanitizer.sanitizeEventId(
            incoming.getStringExtra(HelloPdaWakeService.EXTRA_WAKE_EVENT_ID)
        )
        val cmd = com.example.core.voice.WakeCommandSanitizer.sanitizeCommand(
            incoming.getStringExtra(HelloPdaWakeService.EXTRA_WAKE_COMMAND)
        )
        if (cmd.isNotEmpty()) {
            if (HelloPdaBus.markWakeEventHandled(eventId.ifEmpty { null }, cmd)) {
                enqueueWakeCommand(cmd)
            }
            incoming.removeExtra(HelloPdaWakeService.EXTRA_WAKE_COMMAND)
            incoming.removeExtra(HelloPdaWakeService.EXTRA_WAKE_EVENT_ID)
        } else if (eventId.isNotEmpty()) {
            incoming.removeExtra(HelloPdaWakeService.EXTRA_WAKE_EVENT_ID)
        }
        val data = incoming.data
        if (data?.scheme == "com.nextr.pda") {
            OAuthCallbackBus.postRedirectUri(data)
        }
        val action = incoming.action
        if (action == Intent.ACTION_SEND || action == Intent.ACTION_SEND_MULTIPLE) {
            val subject = incoming.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty().trim()
            val singleText = incoming.getStringExtra(Intent.EXTRA_TEXT).orEmpty().trim()
            val multiText = incoming.getStringArrayListExtra(Intent.EXTRA_TEXT)
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                .orEmpty()
            val combinedText = (listOf(subject, singleText) + multiText)
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString("\n")
                .takeIf { it.isNotBlank() }

            val uris: List<Uri> = if (action == Intent.ACTION_SEND) {
                val singleUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    incoming.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    incoming.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                listOfNotNull(singleUri)
            } else {
                val list = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    incoming.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    incoming.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                }
                list.orEmpty()
            }

            if (combinedText != null || uris.isNotEmpty()) {
                incomingShareState.value = IncomingSharedContent(
                    text = combinedText,
                    streamUris = uris,
                    mimeType = incoming.type
                )
            }
        }
    }

    companion object {
        internal const val MAX_PENDING_WAKE_COMMANDS = 8
    }
}
