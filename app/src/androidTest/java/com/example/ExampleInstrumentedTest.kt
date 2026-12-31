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
 * MainActivity hosts Compose content that can keep the main looper busy while
 * the first frame is being composed. ActivityMonitor lets this test observe
 * the Activity lifecycle without requiring the UI thread to become idle.
 */
@RunWith(AndroidJUnit4::class)
class ExampleInstrumentedTest {

    @Test
    fun launchesMainActivityAndAttachesItsWindow() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val targetContext = instrumentation.targetContext
        val monitor = instrumentation.addMonitor(MainActivity::class.java.name, null, false)
        val launchIntent = Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        var activity: MainActivity? = null

        try {
            instrumentation.runOnMainSync {
                targetContext.startActivity(launchIntent)
            }

            activity = instrumentation.waitForMonitorWithTimeout(monitor, 30_000L)
                as? MainActivity

            assertNotNull("Launcher Activity should start", activity)
            val launchedActivity = requireNotNull(activity)
            assertNotNull("Launcher Activity should create a window", launchedActivity.window)
            assertTrue(
                "Launcher Activity window should be attached after launch",
                launchedActivity.window.decorView.isAttachedToWindow
            )
            assertTrue("Launcher Activity should remain active", !launchedActivity.isFinishing)
        } finally {
            activity?.let { launchedActivity ->
                instrumentation.runOnMainSync { launchedActivity.finish() }
            }
            instrumentation.removeMonitor(monitor)
        }
    }
}
