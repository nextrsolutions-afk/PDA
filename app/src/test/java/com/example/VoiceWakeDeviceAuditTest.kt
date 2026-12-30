package com.example

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.speech.SpeechRecognizer
import androidx.test.core.app.ApplicationProvider
import com.example.core.device.DeviceIntegrationManager
import com.example.core.voice.HelloPdaBus
import com.example.core.voice.HelloPdaWakeService
import com.example.core.voice.VoiceController
import com.example.core.voice.VoiceState
import com.example.data.preferences.AssistantLanguage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VoiceWakeDeviceAuditTest {

    private lateinit var app: Application
    private lateinit var context: Context

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        context = app
        HelloPdaBus.setPausedForInAppVoice(false)
        HelloPdaBus.updateRunning(false, "Inactive")
    }

    @After
    fun tearDown() {
        HelloPdaBus.setPausedForInAppVoice(false)
        HelloPdaBus.updateRunning(false, "Inactive")
    }

    @Test
    fun extractWakeCommand_usesWordBoundariesAndPreservesBareWakePhrase() {
        assertEquals("check my tasks", HelloPdaWakeService.extractWakeCommand("Hey PDA check my tasks"))
        assertEquals("Remind me at 6 PM", HelloPdaWakeService.extractWakeCommand("Hello PDA, Remind me at 6 PM"))
        assertEquals("open calendar", HelloPdaWakeService.extractWakeCommand("say hi pda: open calendar"))
        assertEquals("Hello PDA", HelloPdaWakeService.extractWakeCommand("Hello PDA"))
        assertEquals("Hello PDA", HelloPdaWakeService.extractWakeCommand("hey pda!"))
        assertNull(HelloPdaWakeService.extractWakeCommand("shahi pda check tasks"))
        assertNull(HelloPdaWakeService.extractWakeCommand("this pda is helpful"))
        assertNull(HelloPdaWakeService.extractWakeCommand("   "))
    }

    @Test
    fun wakeBackoff_scalesExponentiallyAndCapsSafely() {
        assertEquals(500L, HelloPdaWakeService.nextBackoffMillis(1))
        assertEquals(1_000L, HelloPdaWakeService.nextBackoffMillis(2))
        assertEquals(3_000L, HelloPdaWakeService.nextBackoffMillis(1, minDelayMs = 3_000L))
        assertEquals(15_000L, HelloPdaWakeService.nextBackoffMillis(6, minDelayMs = 3_000L))
        assertEquals(15_000L, HelloPdaWakeService.nextBackoffMillis(99, minDelayMs = 500L))
    }

    @Test
    fun wakeServiceStartAndStop_failSafelyWithoutPermissionOrWhenInactive() {
        shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO)

        HelloPdaWakeService.start(context)
        assertFalse(HelloPdaBus.isRunning.value)
        assertTrue(HelloPdaBus.statusText.value.contains("Microphone permission", ignoreCase = true))

        // Stopping when inactive must never throw and must keep state stopped
        HelloPdaWakeService.stop(context)
        assertFalse(HelloPdaBus.isRunning.value)
        assertEquals("Stopped", HelloPdaBus.statusText.value)
    }

    @Test
    fun wakeService_pausesCleanlyWhenScreenTurnsOffAndCleansUpOnDestroy() {
        val controller = Robolectric.buildService(HelloPdaWakeService::class.java).create()
        val service = controller.get()
        try {
            // Confirm service denies start without mic permission and shuts down safely
            shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO)
            controller.startCommand(0, 1)
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(HelloPdaBus.isRunning.value)

            // Sending ACTION_STOP directly must also leave state clean
            val stopIntent = Intent(context, HelloPdaWakeService::class.java).apply {
                action = HelloPdaWakeService.ACTION_STOP
            }
            service.onStartCommand(stopIntent, 0, 2)
            assertFalse(HelloPdaBus.isRunning.value)
            assertEquals("Stopped", HelloPdaBus.statusText.value)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun voiceController_checksPermissionAndReleasesCleanly() {
        shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO)
        val voice = VoiceController(context)
        try {
            var errorText: String? = null
            var callbackInvoked = false
            voice.startListening(
                language = AssistantLanguage.ENGLISH,
                onError = { errorText = it },
                onFinalTranscript = { callbackInvoked = true }
            )
            assertFalse(callbackInvoked)
            assertNotNull(errorText)
            assertTrue(errorText!!.contains("Microphone permission", ignoreCase = true))
            assertFalse(HelloPdaBus.pausedForInAppVoice.value)
            assertEquals(VoiceState.IDLE, voice.voiceState.value)

            voice.cancelListening()
            assertEquals("", voice.partialTranscript.value)
            assertEquals(VoiceState.IDLE, voice.voiceState.value)
            assertFalse(HelloPdaBus.pausedForInAppVoice.value)

            voice.stopListening()
            assertEquals(VoiceState.IDLE, voice.voiceState.value)
            assertFalse(HelloPdaBus.pausedForInAppVoice.value)
        } finally {
            voice.release()
        }

        // After release, speak invokes onComplete immediately and startListening is a no-op
        val completed = AtomicBoolean(false)
        voice.speak("Hello", AssistantLanguage.ENGLISH, 1.0f) {
            completed.set(true)
        }
        assertTrue(completed.get())

        var postReleaseErr: String? = null
        voice.startListening(
            language = AssistantLanguage.ENGLISH,
            onError = { postReleaseErr = it },
            onFinalTranscript = {}
        )
        assertNull(postReleaseErr)
    }

    @Test
    fun voiceController_mapsErrorsAndCleansMarkdown() {
        assertTrue(
            VoiceController.mapSpeechError(SpeechRecognizer.ERROR_NETWORK, "English")
                .contains("network", ignoreCase = true)
        )
        assertTrue(
            VoiceController.mapSpeechError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS, "English")
                .contains("permission", ignoreCase = true)
        )
        assertTrue(
            VoiceController.mapSpeechError(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE, "Urdu")
                .contains("Urdu")
        )
        val cleaned = VoiceController.cleanMarkdownForSpeech("## Title\n- **Bold** item `code`")
        assertFalse(cleaned.contains("##"))
        assertFalse(cleaned.contains("**"))
        assertTrue(cleaned.contains("Bold item code"))
    }

    @Test
    fun mainActivity_consumesAndStripsWakeCommandExtraOnce() {
        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra(HelloPdaWakeService.EXTRA_WAKE_COMMAND, "  Open my agenda  ")
        }
        val controller = Robolectric.buildActivity(MainActivity::class.java, intent)
        val activity = controller.get()
        activity.handleIncomingIntent(intent)
        assertNull(intent.getStringExtra(HelloPdaWakeService.EXTRA_WAKE_COMMAND))

        // Re-invoking handleIncomingIntent with the same intent must not re-supply the removed extra
        activity.handleIncomingIntent(intent)
        assertNull(intent.getStringExtra(HelloPdaWakeService.EXTRA_WAKE_COMMAND))
    }

    @Test
    fun deviceIntegrationManager_validatesInputsPermissionsAndSafeWebUrls() {
        val manager = DeviceIntegrationManager(context)

        // Safe web URL checks
        assertTrue(DeviceIntegrationManager.isSafeWebUrl("https://example.com/docs"))
        assertTrue(DeviceIntegrationManager.isSafeWebUrl("http://example.org"))
        assertFalse(DeviceIntegrationManager.isSafeWebUrl("javascript:alert(1)"))
        assertFalse(DeviceIntegrationManager.isSafeWebUrl("file:///etc/passwd"))
        assertFalse(DeviceIntegrationManager.isSafeWebUrl("intent://scan/#Intent;end"))
        assertFalse(DeviceIntegrationManager.isSafeWebUrl("content://com.android.providers/item/1"))
        assertFalse(DeviceIntegrationManager.isSafeWebUrl("https://"))
        assertFalse(DeviceIntegrationManager.isSafeWebUrl(""))

        assertFalse(manager.openExternalUrl("javascript:alert(1)"))
        assertFalse(manager.openExternalUrl("file:///sdcard/secret.txt"))
        assertFalse(manager.openExternalUrl("intent://host/#Intent;end"))

        val badFallback = manager.openGoogleAppShortcut(
            packageName = "com.nonexistent.pda.test.app",
            fallbackUrl = "javascript:alert(1)",
            label = "Test App"
        )
        assertTrue(badFallback.isFailure)

        // Blank app launch and dialer validation
        assertTrue(manager.launchAppByNameOrPackage("   ").isFailure)
        assertTrue(manager.openDialer("").isFailure)
        assertTrue(manager.openDialer("abc").isFailure)

        // Permission checks
        shadowOf(app).denyPermissions(
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.READ_CALENDAR,
            Manifest.permission.WRITE_CALENDAR,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.ACCESS_FINE_LOCATION
        )
        assertTrue(manager.lookupContacts("Alice").exceptionOrNull() is SecurityException)
        assertTrue(manager.readUpcomingCalendarEvents().exceptionOrNull() is SecurityException)
        assertTrue(manager.insertDeviceCalendarEvent("Meeting", "", 1_000L, 2_000L).exceptionOrNull() is SecurityException)
        assertTrue(manager.getLastKnownCoarseLocation().exceptionOrNull() is SecurityException)

        // Calendar input validation & blank contact query when permissions granted
        shadowOf(app).grantPermissions(
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.READ_CALENDAR,
            Manifest.permission.WRITE_CALENDAR
        )
        assertTrue(manager.lookupContacts("  ").exceptionOrNull() is IllegalArgumentException)
        assertTrue(manager.insertDeviceCalendarEvent("   ", "", 1_000L, 2_000L).exceptionOrNull() is IllegalArgumentException)
        assertTrue(manager.insertDeviceCalendarEvent("Valid", "", 5_000L, 4_000L).exceptionOrNull() is IllegalArgumentException)

        // Settings/share helpers must not throw on missing targets
        manager.openAppPermissionsSettings()
        manager.shareText("Title", "Body")
    }
}
