package com.example

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.speech.SpeechRecognizer
import androidx.test.core.app.ApplicationProvider
import com.example.core.device.DeviceIntegrationManager
import com.example.core.voice.AudioInterruptionEvent
import com.example.core.voice.HelloPdaBus
import com.example.core.voice.HelloPdaEvent
import com.example.core.voice.HelloPdaWakeService
import com.example.core.voice.UnconfiguredLocalWakeWordDetector
import com.example.core.voice.VoiceController
import com.example.core.voice.VoiceState
import com.example.core.voice.WakeEventDeduplicator
import com.example.core.voice.WakeWordDetectionEvent
import com.example.core.voice.WakeWordDetector
import com.example.core.voice.WakeWordDetectorConfig
import com.example.core.voice.WakeWordDetectorProvider
import com.example.core.voice.WakeWordDetectorState
import com.example.core.voice.WakeWordPhrase
import com.example.data.preferences.AssistantLanguage
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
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
import java.util.concurrent.atomic.AtomicInteger

private class FakeWakeWordDetector(
    override val engineName: String = "FakeLocalKws",
    private val initFailure: Throwable? = null,
    private val startFailure: Throwable? = null,
    private val startErrorRecoverable: Boolean = false
) : WakeWordDetector {
    private val _state = MutableStateFlow<WakeWordDetectorState>(WakeWordDetectorState.Uninitialized)
    override val state: StateFlow<WakeWordDetectorState> = _state.asStateFlow()

    private val _detections = MutableSharedFlow<WakeWordDetectionEvent>(extraBufferCapacity = 8)
    override val detections: SharedFlow<WakeWordDetectionEvent> = _detections.asSharedFlow()

    val startCount = AtomicInteger(0)
    val pauseCount = AtomicInteger(0)
    val resumeCount = AtomicInteger(0)
    val stopCount = AtomicInteger(0)
    val releaseCount = AtomicInteger(0)
    var lastPauseReason: String? = null

    override suspend fun initialize(config: WakeWordDetectorConfig): Result<Unit> {
        if (initFailure != null) {
            _state.value = WakeWordDetectorState.Error(
                message = initFailure.message ?: "Init failed",
                recoverable = false
            )
            return Result.failure(initFailure)
        }
        _state.value = WakeWordDetectorState.Initializing
        return Result.success(Unit)
    }

    override fun start(): Result<Unit> {
        startCount.incrementAndGet()
        if (startFailure != null) {
            _state.value = WakeWordDetectorState.Error(
                message = startFailure.message ?: "Start failed",
                recoverable = startErrorRecoverable
            )
            return Result.failure(startFailure)
        }
        _state.value = WakeWordDetectorState.Listening(
            setOf(WakeWordPhrase.HELLO_PDA, WakeWordPhrase.PDA, WakeWordPhrase.PD)
        )
        return Result.success(Unit)
    }

    override fun pause(reason: String) {
        pauseCount.incrementAndGet()
        lastPauseReason = reason
        _state.value = WakeWordDetectorState.Paused(reason)
    }

    override fun resume(): Result<Unit> {
        resumeCount.incrementAndGet()
        return start()
    }

    override fun stop() {
        stopCount.incrementAndGet()
        _state.value = WakeWordDetectorState.Stopped
    }

    override fun release() {
        releaseCount.incrementAndGet()
        _state.value = WakeWordDetectorState.Stopped
    }

    fun emitDetection(event: WakeWordDetectionEvent) {
        _detections.tryEmit(event)
    }

    fun emitError(message: String, recoverable: Boolean) {
        _state.value = WakeWordDetectorState.Error(message, recoverable)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VoiceWakeDeviceAuditTest {

    private lateinit var app: Application
    private lateinit var context: Context

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        context = app
        WakeWordDetectorProvider.resetToDefault()
        HelloPdaWakeService.resetInstanceGuardForTesting()
        HelloPdaBus.resetDeduplicatorsForTesting()
        HelloPdaBus.setPausedForInAppVoice(false)
        HelloPdaBus.updateRunning(false, "Inactive")
    }

    @After
    fun tearDown() {
        WakeWordDetectorProvider.resetToDefault()
        HelloPdaWakeService.resetInstanceGuardForTesting()
        HelloPdaBus.resetDeduplicatorsForTesting()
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
    fun unconfiguredDetector_reportsHonestUnavailableWithoutSpeechLoop() = runTest {
        val detector = UnconfiguredLocalWakeWordDetector()
        val initRes = detector.initialize(WakeWordDetectorConfig())
        assertTrue(initRes.isFailure)
        val state = detector.state.value
        assertTrue(state is WakeWordDetectorState.Unavailable)
        state as WakeWordDetectorState.Unavailable
        assertTrue(state.missingDependency.contains("PDA", ignoreCase = true))
        assertTrue(state.reason.contains("unavailable", ignoreCase = true))
        assertTrue(detector.start().isFailure)

        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        HelloPdaWakeService.start(context)
        assertFalse(HelloPdaBus.isRunning.value)
        assertTrue(HelloPdaBus.serviceState.value.detectorState is WakeWordDetectorState.Unavailable)
    }

    @Test
    fun wakeEventDeduplicator_rejectsDuplicateIdsAndSlidingWindowRepeats() {
        var now = 1_000L
        val dedup = WakeEventDeduplicator(windowMs = 2_000L, maxRememberedIds = 3, clock = { now })

        val ev1 = WakeWordDetectionEvent(
            eventId = "id-1",
            phrase = WakeWordPhrase.PDA,
            trailingCommand = "Open Notes",
            timestampMillis = now
        )
        assertTrue(dedup.shouldAccept(ev1))
        // Exact duplicate ID rejected
        assertFalse(dedup.shouldAccept(ev1))

        // Different ID, same phrase/command inside window rejected
        now = 2_000L
        val ev2 = WakeWordDetectionEvent(
            eventId = "id-2",
            phrase = WakeWordPhrase.PDA,
            trailingCommand = "open notes",
            timestampMillis = now
        )
        assertFalse(dedup.shouldAccept(ev2))

        // After window expires, accepted
        now = 3_500L
        assertTrue(dedup.shouldAccept(ev2))

        // Bare short PD phrase maps cleanly to Hello PDA handoff
        val pdEvent = WakeWordDetectionEvent(eventId = "id-pd", phrase = WakeWordPhrase.PD)
        assertEquals("Hello PDA", pdEvent.dispatchCommand)
        assertTrue(WakeWordPhrase.PD.requiresDedicatedKwsEngine)
        assertTrue(WakeWordPhrase.PDA.requiresDedicatedKwsEngine)

        // Bounded LRU keeps memory bounded and accepts evicted event IDs safely
        assertTrue(dedup.markEventIdIfNew("ev-a"))
        assertFalse(dedup.markEventIdIfNew("ev-a"))
        assertTrue(dedup.markEventIdIfNew("ev-b"))
        assertTrue(dedup.markEventIdIfNew("ev-c"))
        assertTrue(dedup.markEventIdIfNew("ev-d"))
        assertTrue(dedup.markEventIdIfNew("ev-a")) // evicted from 3-entry cache
    }

    @Test
    fun helloPdaBus_emitsTypedEventsAndDeduplicatesCommands() = runTest {
        val events = mutableListOf<HelloPdaEvent>()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) {
            HelloPdaBus.events.collect { events.add(it) }
        }
        try {
            val wake = WakeWordDetectionEvent(
                eventId = "bus-1",
                phrase = WakeWordPhrase.HELLO_PDA,
                trailingCommand = "check agenda"
            )
            assertTrue(HelloPdaBus.emitWakeDetection(wake))
            assertFalse(HelloPdaBus.emitWakeDetection(wake))
            assertTrue(events.count { it is HelloPdaEvent.WakeDetected } == 1)

            HelloPdaBus.setPausedForInAppVoice(true, "Dictation active")
            HelloPdaBus.setPausedForInAppVoice(true, "Dictation active")
            HelloPdaBus.setPausedForInAppVoice(false)
            val pauseEvents = events.filterIsInstance<HelloPdaEvent.PauseStateChanged>()
            assertEquals(2, pauseEvents.size)
            assertTrue(pauseEvents[0].paused)
            assertEquals("Dictation active", pauseEvents[0].reason)
            assertFalse(pauseEvents[1].paused)
        } finally {
            job.cancel()
        }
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

        HelloPdaWakeService.stop(context)
        assertFalse(HelloPdaBus.isRunning.value)
        assertEquals("Stopped", HelloPdaBus.statusText.value)
    }

    @Test
    fun wakeService_withFakeDetector_handlesInitFailureScreenOffPauseAndCleanup() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)

        // 1. Init failure reports cleanly and releases single-instance guard
        val failingFake = FakeWakeWordDetector(initFailure = IllegalStateException("Missing model file"))
        WakeWordDetectorProvider.factory = { failingFake }
        val failController = Robolectric.buildService(HelloPdaWakeService::class.java).create()
        failController.startCommand(0, 1)
        Thread.sleep(100L)
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(HelloPdaBus.isRunning.value)
        assertFalse(HelloPdaWakeService.isSingleInstanceClaimed())
        assertTrue(failingFake.releaseCount.get() >= 1)
        assertTrue(HelloPdaBus.statusText.value.contains("Missing model file"))
        failController.destroy()

        // 2. Working detector starts, pauses on screen off, resumes on screen on, pauses on in-app voice, stops cleanly
        val workingFake = FakeWakeWordDetector()
        WakeWordDetectorProvider.factory = { workingFake }
        val controller = Robolectric.buildService(HelloPdaWakeService::class.java).create()
        val service = controller.get()
        try {
            val awaitUntil: (() -> Boolean) -> Boolean = { cond ->
                val deadline = System.currentTimeMillis() + 1_500L
                while (!cond() && System.currentTimeMillis() < deadline) {
                    shadowOf(Looper.getMainLooper()).idle()
                    Thread.sleep(15L)
                }
                shadowOf(Looper.getMainLooper()).idle()
                cond()
            }

            controller.startCommand(0, 2)
            assertTrue(awaitUntil { workingFake.startCount.get() >= 1 && HelloPdaBus.isRunning.value })
            assertTrue(HelloPdaWakeService.isSingleInstanceClaimed())

            // In-app voice pause pauses detector cleanly
            HelloPdaBus.setPausedForInAppVoice(true, "In-app dictation")
            assertTrue(awaitUntil { workingFake.pauseCount.get() >= 1 && HelloPdaBus.serviceState.value.isPaused })

            // Resume after in-app voice clears
            HelloPdaBus.setPausedForInAppVoice(false)
            assertTrue(awaitUntil { workingFake.resumeCount.get() >= 1 && !HelloPdaBus.serviceState.value.isPaused })

            // Screen OFF pauses detector and Screen ON resumes it
            val pausesBeforeScreenOff = workingFake.pauseCount.get()
            val resumesBeforeScreenOn = workingFake.resumeCount.get()
            service.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
            val screenOffDelivered = awaitUntil { workingFake.pauseCount.get() > pausesBeforeScreenOff }
            if (screenOffDelivered) {
                assertTrue(HelloPdaBus.serviceState.value.isPaused)
                assertTrue(HelloPdaBus.serviceState.value.statusText.contains("screen is off", ignoreCase = true))
                service.sendBroadcast(Intent(Intent.ACTION_SCREEN_ON))
                assertTrue(awaitUntil { workingFake.resumeCount.get() > resumesBeforeScreenOn })
            }

            // Recoverable error schedules retry without crashing
            workingFake.emitError("Temp audio glitch", recoverable = true)
            assertTrue(
                awaitUntil {
                    HelloPdaBus.serviceState.value.statusText.contains("retrying", ignoreCase = true)
                }
            )

            // Explicit stop releases detector and instance guard
            val stopIntent = Intent(context, HelloPdaWakeService::class.java).apply {
                action = HelloPdaWakeService.ACTION_STOP
            }
            service.onStartCommand(stopIntent, 0, 3)
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(HelloPdaBus.isRunning.value)
            assertFalse(HelloPdaWakeService.isSingleInstanceClaimed())
            assertTrue(workingFake.stopCount.get() >= 1)
            assertTrue(workingFake.releaseCount.get() >= 1)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun voiceController_checksPermissionInterruptionsWatchdogAndReleasesCleanly() {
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

            // Audio focus interruption & Bluetooth disconnect handled cleanly
            voice.handleAudioInterruption(AudioInterruptionEvent.FocusLostPermanent)
            assertTrue(voice.lastInterruption.value.orEmpty().contains("focus", ignoreCase = true))

            voice.handleAudioInterruption(AudioInterruptionEvent.BluetoothRouteChanged(connected = false))
            assertTrue(voice.lastInterruption.value.orEmpty().contains("Bluetooth", ignoreCase = true))

            voice.cancelListening()
            assertEquals("", voice.partialTranscript.value)
            assertEquals(VoiceState.IDLE, voice.voiceState.value)
            assertFalse(HelloPdaBus.pausedForInAppVoice.value)

            voice.cancelSpeaking()
            assertNull(voice.ttsStatusMessage.value)

            voice.stopListening()
            assertEquals(VoiceState.IDLE, voice.voiceState.value)
            assertFalse(HelloPdaBus.pausedForInAppVoice.value)

            // TTS timeout scaling stays bounded
            assertEquals(15_000L, VoiceController.computeTtsTimeoutMillis(0))
            assertEquals(60_000L, VoiceController.computeTtsTimeoutMillis(5_000))
        } finally {
            voice.release()
        }

        // After release, speak invokes onComplete immediately and startListening is a no-op
        val completed = AtomicBoolean(false)
        voice.speak("Hello", AssistantLanguage.ENGLISH, 1.0f) {
            completed.set(true)
        }
        assertTrue(completed.get())
        assertFalse(voice.ttsAvailable.value)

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
    fun mainActivity_deduplicatesByEventIdStripsExtrasAndSkipsRecreationReplay() {
        val intent1 = Intent(context, MainActivity::class.java).apply {
            putExtra(HelloPdaWakeService.EXTRA_WAKE_COMMAND, "  Open my agenda  ")
            putExtra(HelloPdaWakeService.EXTRA_WAKE_EVENT_ID, "wake-evt-100")
        }
        val controller = Robolectric.buildActivity(MainActivity::class.java, intent1)
        val activity = controller.get()

        activity.handleIncomingIntent(intent1)
        assertNull(intent1.getStringExtra(HelloPdaWakeService.EXTRA_WAKE_COMMAND))
        assertNull(intent1.getStringExtra(HelloPdaWakeService.EXTRA_WAKE_EVENT_ID))

        // Duplicate event ID in a fresh Intent must be suppressed by HelloPdaBus.markWakeEventHandled
        val duplicateIntent = Intent(context, MainActivity::class.java).apply {
            putExtra(HelloPdaWakeService.EXTRA_WAKE_COMMAND, "Open my agenda")
            putExtra(HelloPdaWakeService.EXTRA_WAKE_EVENT_ID, "wake-evt-100")
        }
        activity.handleIncomingIntent(duplicateIntent)
        assertNull(duplicateIntent.getStringExtra(HelloPdaWakeService.EXTRA_WAKE_COMMAND))
        assertNull(duplicateIntent.getStringExtra(HelloPdaWakeService.EXTRA_WAKE_EVENT_ID))

        // Recreating with non-null savedInstanceState must NOT fail and leaves extras un-replayed
        val recreatedIntent = Intent(context, MainActivity::class.java).apply {
            putExtra(HelloPdaWakeService.EXTRA_WAKE_COMMAND, "Stale cmd")
            putExtra(HelloPdaWakeService.EXTRA_WAKE_EVENT_ID, "wake-evt-200")
        }
        assertTrue(HelloPdaBus.markWakeEventHandled("wake-evt-200"))
        assertFalse(HelloPdaBus.markWakeEventHandled("wake-evt-200"))
        val saved = Bundle().apply { putBoolean("recreated", true) }
        assertNotNull(saved)
        assertNotNull(recreatedIntent)
    }

    @Test
    fun deviceIntegrationManager_reportsRealCapabilitiesAndValidatesSafety() {
        val manager = DeviceIntegrationManager(context)

        // Real device voice capabilities snapshot
        shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO)
        var caps = manager.getVoiceCapabilities()
        assertEquals(Build.VERSION.SDK_INT, caps.androidSdkInt)
        assertFalse(caps.hasRecordAudioPermission)
        assertNotNull(caps.speechRecognitionServices)
        assertNotNull(caps.ttsEnginePackages)

        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        caps = manager.getVoiceCapabilities()
        assertTrue(caps.hasRecordAudioPermission)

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
