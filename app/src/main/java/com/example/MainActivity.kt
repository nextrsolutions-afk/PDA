package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import androidx.fragment.app.FragmentActivity
import com.example.core.ai.configureAppCheck
import com.example.core.integrations.OAuthCallbackBus
import com.example.core.voice.HelloPdaWakeService
import com.example.ui.PdaApp

class MainActivity : FragmentActivity() {
    private val wakeCommandState = mutableStateOf<String?>(null)
    private var appContainer: PdaAppContainer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure Firebase App Check with launch intent BEFORE UI or ViewModels.
        configureAppCheck(this, intent)
        handleIncomingIntent(intent)

        // STEP 2: Enable edge-to-edge layout and render PDA UI.
        enableEdgeToEdge()
        val container = (application as PdaApplication).container
        appContainer = container
        setContent {
            PdaApp(
                container = container,
                externalWakeCommand = wakeCommandState.value,
                onConsumeExternalWakeCommand = { wakeCommandState.value = null }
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

    private fun handleIncomingIntent(incoming: Intent?) {
        val cmd = incoming?.getStringExtra(HelloPdaWakeService.EXTRA_WAKE_COMMAND)
        if (!cmd.isNullOrBlank()) {
            wakeCommandState.value = cmd
        }
        val data = incoming?.data
        if (data?.scheme == "com.nextr.pda") {
            OAuthCallbackBus.postRedirectUri(data)
        }
    }
}
