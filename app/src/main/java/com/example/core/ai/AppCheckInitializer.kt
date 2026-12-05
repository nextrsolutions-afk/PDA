package com.example.core.ai

import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.firebase.FirebaseApp

private const val TAG = "AppCheckInit"

fun configureAppCheck(context: Context, intent: Intent?) {
    try {
        val firebaseApp = if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context)
        } else {
            runCatching { FirebaseApp.getInstance() }.getOrNull()
        }

        if (firebaseApp == null) {
            Log.w(TAG, "Default FirebaseApp is not configured (google-services.json missing); skipping App Check.")
            return
        }

        AppCheckPlatformInstaller.install(context, firebaseApp, intent)
    } catch (e: Exception) {
        Log.e(TAG, "Failed to initialize Firebase App Check", e)
    }
}
