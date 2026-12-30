package com.example

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Emulator smoke coverage for the installed debug application.
 *
 * This test deliberately exercises the real launcher Activity rather than only
 * asserting that the instrumentation process can read its own package name.
 */
@RunWith(AndroidJUnit4::class)
class ExampleInstrumentedTest {

    @Test
    fun launchesMainActivityAndAttachesItsWindow() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val launchIntent = Intent(
            instrumentation.targetContext,
            MainActivity::class.java
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        val activity = instrumentation.startActivitySync(launchIntent) as MainActivity
        try {
            instrumentation.waitForIdleSync()

            assertNotNull("Launcher Activity should create a window", activity.window)
            assertTrue(
                "Launcher Activity window should be attached after launch",
                activity.window.decorView.isAttachedToWindow
            )
            assertTrue("Launcher Activity should remain active", !activity.isFinishing)
        } finally {
            activity.runOnUiThread { activity.finish() }
            instrumentation.waitForIdleSync()
        }
    }
}
