package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.example.core.ai.configureAppCheck
import com.example.ui.PdaApp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure Firebase App Check with launch intent BEFORE UI or ViewModels.
        configureAppCheck(this, intent)

        // STEP 2: Enable edge-to-edge layout and render PDA UI.
        enableEdgeToEdge()
        val container = (application as PdaApplication).container
        setContent {
            PdaApp(container = container)
        }
    }
}
