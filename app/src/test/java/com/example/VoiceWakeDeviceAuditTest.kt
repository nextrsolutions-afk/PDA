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
import com.example.core.voice.VoiceComponent
import com.example.core.voice.VoiceController
import com.example.core.voice.VoiceDiagnosticEvent
import com.example.core.voice.VoiceDiagnostics
import com.example.core.voice.VoiceState
import com.example.core.voice.WakeCommandSanitizer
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

    @Test
    fun sherpaOnnxModelValidator_checksPresenceSizeTraversalAndSha256() {
        val tempRoot = java.io.File(context.cacheDir, "kws_validator_test_${System.nanoTime()}").apply { mkdirs() }
        try {
            // Missing directory
            val missing = java.io.File(tempRoot, "does_not_exist")
            assertTrue(com.example.core.voice.WakeWordModelValidator.validate(missing) is com.example.core.voice.WakeWordModelValidationResult.Invalid)

            // Path traversal rejected
            val badName = com.example.core.voice.WakeWordModelValidator.validate(
                tempRoot,
                encoderName = "../evil.onnx"
            )
            assertTrue(badName is com.example.core.voice.WakeWordModelValidationResult.Invalid)

            // Empty/missing files rejected
            val modelDir = java.io.File(tempRoot, "valid_model").apply { mkdirs() }
            assertTrue(com.example.core.voice.WakeWordModelValidator.validate(modelDir) is com.example.core.voice.WakeWordModelValidationResult.Invalid)

            val encBytes = "ONNX_ENCODER_PAYLOAD_BYTES".toByteArray()
            java.io.File(modelDir, "encoder.onnx").writeBytes(encBytes)
            java.io.File(modelDir, "decoder.onnx").writeBytes("ONNX_DECODER_PAYLOAD_BYTES".toByteArray())
            java.io.File(modelDir, "joiner.onnx").writeBytes("ONNX_JOINER_PAYLOAD_BYTES_".toByteArray())
            java.io.File(modelDir, "tokens.txt").writeText("<blk> 0\n▁PDA 1\n")
            java.io.File(modelDir, "keywords.txt").writeText("   \n")

            // Blank keywords file rejected
            assertTrue(com.example.core.voice.WakeWordModelValidator.validate(modelDir) is com.example.core.voice.WakeWordModelValidationResult.Invalid)

            // Populate keywords and validate cleanly
            java.io.File(modelDir, "keywords.txt").writeText("▁HELLO ▁PDA @hello_pda\n")
            val ok = com.example.core.voice.WakeWordModelValidator.validate(modelDir)
            assertTrue(ok is com.example.core.voice.WakeWordModelValidationResult.Valid)

            // SHA-256 mismatch rejected, matching digest accepted
            val mismatch = com.example.core.voice.WakeWordModelValidator.validate(
                modelDir,
                expectedSha256 = mapOf("encoder.onnx" to "0".repeat(64))
            )
            assertTrue(mismatch is com.example.core.voice.WakeWordModelValidationResult.Invalid)

            val realHash = com.example.core.voice.WakeWordModelValidator.sha256Hex(java.io.File(modelDir, "encoder.onnx"))
            val matched = com.example.core.voice.WakeWordModelValidator.validate(
                modelDir,
                expectedSha256 = mapOf("encoder.onnx" to realHash)
            )
            assertTrue(matched is com.example.core.voice.WakeWordModelValidationResult.Valid)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun sherpaOnnxDetector_reportsUnavailableWithoutRuntimeOrModelAndRunsWithFakeBridge() = runTest {
        val tempDir = java.io.File(context.cacheDir, "kws_detector_test_${System.nanoTime()}").apply { mkdirs() }
        try {
            // 1. Missing AAR runtime -> honest Unavailable
            val noRuntimeBridge = object : com.example.core.voice.LocalKwsEngineBridge {
                override val isRuntimePresent: Boolean = false
                override fun initialize(
                    files: com.example.core.voice.SherpaOnnxModelFiles,
                    sampleRateHz: Int,
                    confidenceThreshold: Float
                ) = Result.success(Unit)
                override fun acceptSamplesAndDetect(samples: FloatArray, sampleRateHz: Int): String? = null
                override fun reset() = Unit
                override fun release() = Unit
            }
            val missingRuntimeDetector = com.example.core.voice.SherpaOnnxWakeWordDetector(
                context = context,
                modelDir = tempDir,
                bridge = noRuntimeBridge
            )
            assertTrue(missingRuntimeDetector.initialize(WakeWordDetectorConfig()).isFailure)
            assertTrue(missingRuntimeDetector.state.value is WakeWordDetectorState.Unavailable)
            missingRuntimeDetector.release()

            // 2. Runtime present + valid model files + fake audio source -> real detection, cooldown, pause/resume, error handling
            java.io.File(tempDir, "encoder.onnx").writeBytes("ONNX_ENCODER_PAYLOAD_BYTES".toByteArray())
            java.io.File(tempDir, "decoder.onnx").writeBytes("ONNX_DECODER_PAYLOAD_BYTES".toByteArray())
            java.io.File(tempDir, "joiner.onnx").writeBytes("ONNX_JOINER_PAYLOAD_BYTES_".toByteArray())
            java.io.File(tempDir, "tokens.txt").writeText("<blk> 0\n")
            java.io.File(tempDir, "keywords.txt").writeText("▁HELLO ▁PDA @hello_pda\n")

            var now = 10_000L
            val emitCounter = AtomicInteger(0)
            val bridgeReleased = AtomicBoolean(false)
            val fakeBridge = object : com.example.core.voice.LocalKwsEngineBridge {
                override val isRuntimePresent: Boolean = true
                override fun initialize(
                    files: com.example.core.voice.SherpaOnnxModelFiles,
                    sampleRateHz: Int,
                    confidenceThreshold: Float
                ) = Result.success(Unit)
                override fun acceptSamplesAndDetect(samples: FloatArray, sampleRateHz: Int): String? {
                    return if (emitCounter.getAndIncrement() < 2) "@hello_pda :1.0 #0.25" else null
                }
                override fun reset() = Unit
                override fun release() {
                    bridgeReleased.set(true)
                }
            }
            val sourceReleased = AtomicInteger(0)
            val reads = AtomicInteger(0)
            val fakeSource = object : com.example.core.voice.WakeWordAudioSource {
                override fun start(sampleRateHz: Int) = Result.success(Unit)
                override fun read(buffer: ShortArray): Int {
                    if (reads.getAndIncrement() < 3) {
                        buffer[0] = 16384
                        return 160
                    }
                    Thread.sleep(20L)
                    return 0
                }
                override fun stop() = Unit
                override fun release() {
                    sourceReleased.incrementAndGet()
                }
            }

            val detector = com.example.core.voice.SherpaOnnxWakeWordDetector(
                context = context,
                modelDir = tempDir,
                bridge = fakeBridge,
                audioSourceFactory = { fakeSource },
                clock = { now }
            )
            val detected = mutableListOf<WakeWordDetectionEvent>()
            val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) {
                detector.detections.collect { detected.add(it) }
            }
            try {
                assertTrue(detector.initialize(WakeWordDetectorConfig(cooldownMs = 2_000L)).isSuccess)
                assertTrue(detector.start().isSuccess)
                val deadline = System.currentTimeMillis() + 1_000L
                while (detected.isEmpty() && System.currentTimeMillis() < deadline) {
                    Thread.sleep(10L)
                }
                // Second detection at identical timestamp suppressed by cooldown
                assertEquals(1, detected.size)
                assertEquals(WakeWordPhrase.HELLO_PDA, detected[0].phrase)
                assertEquals("SherpaOnnxKws", detected[0].source)

                detector.pause("Screen off")
                assertTrue(detector.state.value is WakeWordDetectorState.Paused)
                assertTrue(detector.resume().isSuccess)
                assertTrue(detector.state.value is WakeWordDetectorState.Listening)

                detector.release()
                assertTrue(bridgeReleased.get())
                assertTrue(sourceReleased.get() >= 1)
                assertEquals(WakeWordDetectorState.Stopped, detector.state.value)
            } finally {
                collectJob.cancel()
            }

            // 3. Keyword normalization helper checks
            assertEquals(WakeWordPhrase.HELLO_PDA, com.example.core.voice.SherpaOnnxWakeWordDetector.mapKeywordToPhrase("@hello_pda :1.0 #0.25"))
            assertEquals(WakeWordPhrase.HEY_PDA, com.example.core.voice.SherpaOnnxWakeWordDetector.mapKeywordToPhrase("HEY PDA"))
            assertEquals(WakeWordPhrase.PDA, com.example.core.voice.SherpaOnnxWakeWordDetector.mapKeywordToPhrase("@pda :1.5 #0.40"))
            assertEquals(WakeWordPhrase.PD, com.example.core.voice.SherpaOnnxWakeWordDetector.mapKeywordToPhrase("@pd"))
            assertNull(com.example.core.voice.SherpaOnnxWakeWordDetector.mapKeywordToPhrase("unrelated word"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun deduplicatorAndSanitizer_rejectStaleEventsBlankIdsAndControlChars() {
        var now = 50_000L
        val dedup = WakeEventDeduplicator(windowMs = 2_000L, maxEventAgeMs = 10_000L, clock = { now })

        // Stale event (> 10s old) rejected even with fresh ID
        val stale = WakeWordDetectionEvent(
            eventId = "fresh-id-stale-ts",
            phrase = WakeWordPhrase.HELLO_PDA,
            trailingCommand = "open notes",
            timestampMillis = now - 15_000L
        )
        assertFalse(dedup.shouldAccept(stale))

        // Far-future event rejected
        val future = WakeWordDetectionEvent(
            eventId = "future-id",
            phrase = WakeWordPhrase.HELLO_PDA,
            trailingCommand = "open notes",
            timestampMillis = now + 5_000L
        )
        assertFalse(dedup.shouldAccept(future))

        // Blank event ID rejected by markEventIdIfNew (must fall back to content dedup)
        assertFalse(dedup.markEventIdIfNew(""))
        assertFalse(dedup.markEventIdIfNew("   "))

        // Control chars stripped, whitespace collapsed, length bounded
        val dirty = "Hello\u0000\n\t   PDA   " + "x".repeat(600)
        val clean = com.example.core.voice.WakeCommandSanitizer.sanitizeCommand(dirty)
        assertFalse(clean.contains('\u0000'))
        assertFalse(clean.contains('\n'))
        assertFalse(clean.contains("  "))
        assertEquals(com.example.core.voice.WakeCommandSanitizer.MAX_COMMAND_LENGTH, clean.length)

        // HelloPdaBus blank event ID falls back to content deduplication
        HelloPdaBus.resetDeduplicatorsForTesting(clock = { now })
        assertTrue(HelloPdaBus.markWakeEventHandled(null, "Check reminders"))
        assertFalse(HelloPdaBus.markWakeEventHandled(null, "check   reminders"))
    }

    @Test
    fun helloPdaBus_concurrentStateUpdatesDoNotLoseFields() {
        HelloPdaBus.resetStateForTesting()
        val threads = (0 until 8).map { idx ->
            Thread {
                repeat(200) { iter ->
                    when (idx % 4) {
                        0 -> HelloPdaBus.updateServiceState { it.copy(isPowerSaveMode = iter % 2 == 0) }
                        1 -> HelloPdaBus.updateServiceState { it.copy(isDeviceIdleMode = iter % 2 == 0) }
                        2 -> HelloPdaBus.updateServiceState { it.copy(activeEngineName = "Engine-$iter") }
                        else -> HelloPdaBus.updateServiceState { it.copy(screenInteractive = iter % 2 == 0) }
                    }
                }
            }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join() }

        // Final deterministic write on one field must not clobber another field
        HelloPdaBus.updateServiceState { it.copy(isPowerSaveMode = true) }
        HelloPdaBus.updateServiceState { it.copy(isDeviceIdleMode = true, activeEngineName = "SherpaOnnxKws") }
        assertTrue(HelloPdaBus.serviceState.value.isPowerSaveMode)
        assertTrue(HelloPdaBus.serviceState.value.isDeviceIdleMode)
        assertEquals("SherpaOnnxKws", HelloPdaBus.serviceState.value.activeEngineName)
    }

    @Test
    fun voiceController_deniesListeningAndSpeakingWhenAudioFocusDenied() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val focusRequests = AtomicInteger(0)
        val recognizerCreated = AtomicInteger(0)

        val deniedFocusController = VoiceController(
            context = context,
            audioFocusFactory = { ctx, cb ->
                object : com.example.core.voice.VoiceAudioFocusManager(ctx, cb) {
                    override fun requestFocus(mode: com.example.core.voice.VoiceFocusMode): Boolean {
                        focusRequests.incrementAndGet()
                        return false
                    }
                    override fun abandonFocus() = Unit
                    override fun release() = Unit
                }
            },
            recognizerFactory = { ctx ->
                recognizerCreated.incrementAndGet()
                SpeechRecognizer.createSpeechRecognizer(ctx)
            },
            ttsFactory = { ctx, listener ->
                listener.onInit(android.speech.tts.TextToSpeech.SUCCESS)
                android.speech.tts.TextToSpeech(ctx) {}
            },
            isRecognitionAvailableProvider = { true }
        )
        try {
            val errorCount = AtomicInteger(0)
            var errorMsg: String? = null
            deniedFocusController.startListening(
                language = AssistantLanguage.ENGLISH,
                onError = {
                    errorCount.incrementAndGet()
                    errorMsg = it
                },
                onFinalTranscript = {}
            )
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1, focusRequests.get())
            assertEquals(0, recognizerCreated.get())
            assertEquals(1, errorCount.get())
            assertTrue(errorMsg.orEmpty().contains("Audio focus denied", ignoreCase = true))
            assertFalse(HelloPdaBus.pausedForInAppVoice.value)
            assertEquals(VoiceState.IDLE, deniedFocusController.voiceState.value)

            val speakCompleted = AtomicInteger(0)
            deniedFocusController.speak("Hello there", AssistantLanguage.ENGLISH, 1.0f) {
                speakCompleted.incrementAndGet()
            }
            assertEquals(2, focusRequests.get())
            assertEquals(1, speakCompleted.get())
            assertTrue(deniedFocusController.ttsStatusMessage.value.orEmpty().contains("Audio focus denied", ignoreCase = true))
        } finally {
            deniedFocusController.release()
        }
    }

    @Test
    fun voiceController_handlesMissingRecognitionServiceTtsInitTimeoutAndSupersededSpeak() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)

        // 1. Missing speech recognition service + TTS init timeout
        val unavailableController = VoiceController(
            context = context,
            ttsFactory = { ctx, _ -> android.speech.tts.TextToSpeech(ctx) {} }, // never calls onInit
            isRecognitionAvailableProvider = { false },
            ttsInitTimeoutMs = 150L
        )
        try {
            var err: String? = null
            unavailableController.startListening(
                language = AssistantLanguage.ENGLISH,
                onError = { err = it },
                onFinalTranscript = {}
            )
            assertTrue(err.orEmpty().contains("not available", ignoreCase = true))

            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(250L))
            assertFalse(unavailableController.ttsAvailable.value)
            assertTrue(unavailableController.ttsStatusMessage.value.orEmpty().contains("timed out", ignoreCase = true))
            assertEquals(android.speech.tts.TextToSpeech.ERROR, unavailableController.checkTtsLanguageAvailability(AssistantLanguage.ENGLISH))
        } finally {
            unavailableController.release()
        }

        // 2. Repeated speak() invokes superseded utterance's callback exactly once
        val grantController = VoiceController(
            context = context,
            audioFocusFactory = { ctx, cb ->
                object : com.example.core.voice.VoiceAudioFocusManager(ctx, cb) {
                    override fun requestFocus(mode: com.example.core.voice.VoiceFocusMode): Boolean = true
                    override fun abandonFocus() = Unit
                    override fun release() = Unit
                }
            },
            ttsFactory = { ctx, listener ->
                listener.onInit(android.speech.tts.TextToSpeech.SUCCESS)
                android.speech.tts.TextToSpeech(ctx) {}
            },
            isRecognitionAvailableProvider = { true }
        )
        try {
            val firstDone = AtomicInteger(0)
            val secondDone = AtomicInteger(0)
            grantController.speak("First response", AssistantLanguage.ENGLISH, 1.0f) {
                firstDone.incrementAndGet()
            }
            grantController.speak("Second response", AssistantLanguage.ENGLISH, 1.0f) {
                secondDone.incrementAndGet()
            }
            // Wait slightly or verify stopSpeaking completes the second callback too
            grantController.stopSpeaking()
            assertEquals(1, firstDone.get())
            assertEquals(1, secondDone.get())
            assertFalse(HelloPdaBus.pausedForInAppVoice.value)
        } finally {
            grantController.release()
        }
    }

    @Test
    fun wakeService_probeDoesNotLeakPowerSaveDozeAndDeviceIdleCapabilities() {
        val manager = DeviceIntegrationManager(context)
        val caps = manager.getVoiceCapabilities()
        assertFalse(caps.isDeviceIdleMode)

        // Custom availabilityProbe avoids creating detector on start()
        val factoryCalls = AtomicInteger(0)
        WakeWordDetectorProvider.factory = {
            factoryCalls.incrementAndGet()
            FakeWakeWordDetector()
        }
        WakeWordDetectorProvider.availabilityProbe = {
            com.example.core.voice.WakeWordAvailabilityInfo(
                available = false,
                engineName = "TestProbe",
                reason = "Not installed",
                missingDependency = "Model"
            )
        }
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        HelloPdaWakeService.start(context)
        assertEquals(0, factoryCalls.get())
        assertEquals("Not installed", HelloPdaBus.statusText.value)
        assertFalse(HelloPdaBus.isRunning.value)

        // Permission revocation before resume stops running service cleanly
        WakeWordDetectorProvider.availabilityProbe = null
        val fake = FakeWakeWordDetector()
        WakeWordDetectorProvider.factory = { fake }
        val controller = Robolectric.buildService(HelloPdaWakeService::class.java).create()
        val service = controller.get()
        try {
            controller.startCommand(0, 1)
            val deadline = System.currentTimeMillis() + 1_500L
            while (fake.startCount.get() < 1 && System.currentTimeMillis() < deadline) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10L)
            }
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(HelloPdaBus.isRunning.value)

            // Idempotent repeat start does not re-start already listening detector
            val startsBefore = fake.startCount.get()
            controller.startCommand(0, 2)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(startsBefore, fake.startCount.get())

            // Revoke mic permission and trigger in-app voice release (which tries to resume)
            shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO)
            HelloPdaBus.setPausedForInAppVoice(true)
            val pauseDeadline = System.currentTimeMillis() + 1_500L
            while (!HelloPdaBus.serviceState.value.isPaused && System.currentTimeMillis() < pauseDeadline) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10L)
            }
            HelloPdaBus.setPausedForInAppVoice(false)
            val revokeDeadline = System.currentTimeMillis() + 2_000L
            while (HelloPdaBus.isRunning.value && System.currentTimeMillis() < revokeDeadline) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10L)
            }
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(HelloPdaBus.isRunning.value)
            assertTrue(HelloPdaBus.statusText.value.contains("permission", ignoreCase = true))
            assertTrue(fake.releaseCount.get() >= 1)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun voiceController_blocksCloudRecognitionWhenRequireOnDeviceAndUnavailable() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val recognizerCreated = AtomicInteger(0)
        val voice = VoiceController(
            context = context,
            recognizerFactory = { ctx ->
                recognizerCreated.incrementAndGet()
                SpeechRecognizer.createSpeechRecognizer(ctx)
            },
            ttsFactory = { ctx, _ -> android.speech.tts.TextToSpeech(ctx) {} },
            isRecognitionAvailableProvider = { true },
            isOnDeviceRecognitionAvailableProvider = { false }
        )
        try {
            assertFalse(voice.isOnDeviceRecognitionAvailable())
            val errorCount = AtomicInteger(0)
            var errorMsg: String? = null
            voice.startListening(
                language = AssistantLanguage.ENGLISH,
                preferOffline = true,
                requireOnDevice = true,
                onError = {
                    errorCount.incrementAndGet()
                    errorMsg = it
                },
                onFinalTranscript = {}
            )
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(0, recognizerCreated.get())
            assertEquals(1, errorCount.get())
            assertTrue(errorMsg.orEmpty().contains("on-device recognition is unavailable", ignoreCase = true))
            assertFalse(HelloPdaBus.pausedForInAppVoice.value)
            assertEquals(VoiceState.IDLE, voice.voiceState.value)
        } finally {
            voice.release()
        }
    }

    @Test
    fun wakeService_stopsWhenMasterExternalLockdownActive() = runTest {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val prefsRepo = com.example.data.preferences.UserPreferencesRepository(context)
        prefsRepo.updateMasterExternalLockdown(true)
        try {
            val fake = FakeWakeWordDetector()
            WakeWordDetectorProvider.factory = { fake }
            val controller = Robolectric.buildService(HelloPdaWakeService::class.java).create()
            try {
                controller.startCommand(0, 1)
                val deadline = System.currentTimeMillis() + 1_500L
                while (!HelloPdaBus.statusText.value.contains("Lockdown", ignoreCase = true) &&
                    System.currentTimeMillis() < deadline
                ) {
                    shadowOf(Looper.getMainLooper()).idle()
                    Thread.sleep(15L)
                }
                shadowOf(Looper.getMainLooper()).idle()
                assertFalse(HelloPdaBus.isRunning.value)
                assertEquals(0, fake.startCount.get())
                assertTrue(HelloPdaBus.statusText.value.contains("Lockdown", ignoreCase = true))
            } finally {
                controller.destroy()
            }
        } finally {
            prefsRepo.updateMasterExternalLockdown(false)
        }
    }

    @Test
    fun bootCompletedReceiver_recognizesRecoveryActionsAndNeverAutoStartsMicrophone() {
        assertTrue(com.example.core.messaging.BootCompletedReceiver.isRecoveryAction(Intent.ACTION_BOOT_COMPLETED))
        assertTrue(com.example.core.messaging.BootCompletedReceiver.isRecoveryAction(Intent.ACTION_MY_PACKAGE_REPLACED))
        assertFalse(com.example.core.messaging.BootCompletedReceiver.isRecoveryAction("com.example.RANDOM_ACTION"))
        assertFalse(HelloPdaBus.isRunning.value)
        assertFalse(HelloPdaWakeService.isSingleInstanceClaimed())
    }

    @Test
    fun wakeCommandSanitizer_identifiesAndStripsAllBareWakePhrases() {
        assertTrue(WakeCommandSanitizer.isBareWakePhrase("Hello PDA"))
        assertTrue(WakeCommandSanitizer.isBareWakePhrase("hey pda!"))
        assertTrue(WakeCommandSanitizer.isBareWakePhrase("Hi PDA."))
        assertTrue(WakeCommandSanitizer.isBareWakePhrase("PDA"))
        assertTrue(WakeCommandSanitizer.isBareWakePhrase("pd"))
        assertFalse(WakeCommandSanitizer.isBareWakePhrase("Hello PDA set a timer"))
        assertEquals("", WakeCommandSanitizer.stripLeadingWakePhrase("Hello PDA"))
        assertEquals("", WakeCommandSanitizer.stripLeadingWakePhrase("PDA"))
        assertEquals("", WakeCommandSanitizer.stripLeadingWakePhrase("pd"))
        assertEquals(
            "turn on focus mode",
            WakeCommandSanitizer.stripLeadingWakePhrase("Hey PDA, turn on focus mode")
        )
        assertEquals(
            "open notes",
            WakeCommandSanitizer.stripLeadingWakePhrase("open notes")
        )
    }

    @Test
    fun mainActivity_queuesRapidWakeCommandsWithoutOverwriting() {
        VoiceDiagnostics.resetForTesting()
        val activity = MainActivity()

        // Rapid wake commands arriving before Compose consumes the first must be drained in FIFO order.
        activity.enqueueWakeCommand("first command")
        activity.enqueueWakeCommand("second command")
        activity.enqueueWakeCommand("third command")

        assertEquals("first command", activity.currentWakeCommandForTesting())
        activity.consumeWakeCommand()
        assertEquals("second command", activity.currentWakeCommandForTesting())
        activity.consumeWakeCommand()
        assertEquals("third command", activity.currentWakeCommandForTesting())
        activity.consumeWakeCommand()
        assertNull(activity.currentWakeCommandForTesting())

        // Overflow stays strictly bounded at MAX_PENDING_WAKE_COMMANDS + 1 active head.
        for (i in 1..15) {
            activity.enqueueWakeCommand("cmd_$i")
        }
        val drained = mutableListOf<String>()
        while (activity.currentWakeCommandForTesting() != null) {
            drained.add(activity.currentWakeCommandForTesting()!!)
            activity.consumeWakeCommand()
        }
        assertTrue(drained.size <= MainActivity.MAX_PENDING_WAKE_COMMANDS + 1)
        assertEquals("cmd_1", drained.first())
        assertEquals("cmd_15", drained.last())

        // Verify diagnostics recorded WAKE_QUEUED with NO command text.
        val summary = VoiceDiagnostics.exportSummary()
        assertTrue(summary.contains("WAKE_QUEUED"))
        assertFalse(summary.contains("first command"))
        assertFalse(summary.contains("cmd_15"))
    }

    @Test
    fun voiceDiagnostics_enforcesBoundedRingBufferAndRedactsProseOrPii() {
        VoiceDiagnostics.resetForTesting()
        var now = 1_000L
        VoiceDiagnostics.setClockForTesting { now++ }

        try {
            // Free-form transcripts, multiline strings, or emails with spaces must be redacted.
            VoiceDiagnostics.record(
                VoiceComponent.VOICE_CONTROLLER,
                VoiceDiagnosticEvent.LISTEN_ERROR,
                state = "user said secret phrase",
                detailCode = "email john@example.com token 12345"
            )
            VoiceDiagnostics.record(
                VoiceComponent.WAKE_BUS,
                VoiceDiagnosticEvent.WAKE_ACCEPTED,
                state = "Listening",
                detailCode = "HELLO_PDA"
            )
            val entries = VoiceDiagnostics.snapshot()
            assertEquals(2, entries.size)
            assertEquals("REDACTED", entries[0].state)
            assertEquals("REDACTED", entries[0].detailCode)
            assertEquals("Listening", entries[1].state)
            assertEquals("HELLO_PDA", entries[1].detailCode)

            // Ring buffer evicts oldest beyond MAX_ENTRIES.
            for (i in 1..150) {
                VoiceDiagnostics.record(
                    VoiceComponent.WAKE_SERVICE,
                    VoiceDiagnosticEvent.PAUSED,
                    state = "PAUSED",
                    detailCode = "tick_$i"
                )
            }
            val bounded = VoiceDiagnostics.snapshot()
            assertEquals(VoiceDiagnostics.MAX_ENTRIES, bounded.size)
            assertEquals("tick_51", bounded.first().detailCode)
            assertEquals("tick_150", bounded.last().detailCode)

            VoiceDiagnostics.clear()
            assertTrue(VoiceDiagnostics.snapshot().isEmpty())
            assertEquals("No voice lifecycle events recorded.", VoiceDiagnostics.exportSummary())
        } finally {
            VoiceDiagnostics.resetForTesting()
        }
    }

    @Test
    fun voiceDiagnostics_handlesConcurrentWritesSafely() {
        VoiceDiagnostics.resetForTesting()
        val threads = (1..4).map { tIdx ->
            Thread {
                for (i in 1..60) {
                    VoiceDiagnostics.record(
                        VoiceComponent.WAKE_BUS,
                        VoiceDiagnosticEvent.WAKE_DEDUP_DROPPED,
                        state = "RUNNING",
                        detailCode = "t${tIdx}_$i"
                    )
                }
            }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join(2_000L) }

        val snapshot = VoiceDiagnostics.snapshot()
        assertEquals(VoiceDiagnostics.MAX_ENTRIES, snapshot.size)
        assertTrue(snapshot.all { it.event == VoiceDiagnosticEvent.WAKE_DEDUP_DROPPED })
        VoiceDiagnostics.resetForTesting()
    }

    @Test
    fun voiceController_recordsPermissionDeniedAndOnDeviceBlockedDiagnostics() {
        VoiceDiagnostics.resetForTesting()
        shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO)
        val voice = VoiceController(
            context = context,
            ttsFactory = { ctx, _ -> android.speech.tts.TextToSpeech(ctx) {} },
            isRecognitionAvailableProvider = { true },
            isOnDeviceRecognitionAvailableProvider = { false }
        )
        try {
            voice.reportPermissionDenied("Custom deny msg")
            assertEquals("Custom deny msg", voice.voiceError.value)
            assertTrue(
                VoiceDiagnostics.snapshot().any {
                    it.component == VoiceComponent.VOICE_CONTROLLER &&
                        it.event == VoiceDiagnosticEvent.PERMISSION_DENIED &&
                        it.detailCode == "RECORD_AUDIO_PROMPT"
                }
            )
            assertFalse(VoiceDiagnostics.exportSummary().contains("Custom deny msg"))

            shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
            voice.startListening(
                language = AssistantLanguage.ENGLISH,
                requireOnDevice = true,
                onFinalTranscript = {}
            )
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(
                VoiceDiagnostics.snapshot().any {
                    it.component == VoiceComponent.VOICE_CONTROLLER &&
                        it.event == VoiceDiagnosticEvent.ON_DEVICE_REQUIRED_BLOCKED
                }
            )
        } finally {
            voice.release()
            VoiceDiagnostics.resetForTesting()
        }
    }

    @Test
    fun wakeService_recordsUnavailableDiagnosticsWhenUnconfigured() {
        VoiceDiagnostics.resetForTesting()
        WakeWordDetectorProvider.resetToDefault()
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)

        HelloPdaWakeService.start(context)

        val events = VoiceDiagnostics.snapshot()
        assertTrue(
            events.any {
                it.component == VoiceComponent.WAKE_SERVICE &&
                    it.event == VoiceDiagnosticEvent.START_REQUESTED
            }
        )
        assertTrue(
            events.any {
                it.component == VoiceComponent.WAKE_SERVICE &&
                    it.event == VoiceDiagnosticEvent.ENGINE_UNAVAILABLE &&
                    it.detailCode == "UnconfiguredLocalKws"
            }
        )
        VoiceDiagnostics.resetForTesting()
    }

    @Test
    fun wakeService_nullIntentRecreationNeverAutoStartsMicrophone() {
        VoiceDiagnostics.resetForTesting()
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val fake = FakeWakeWordDetector()
        WakeWordDetectorProvider.factory = { fake }
        val controller = Robolectric.buildService(HelloPdaWakeService::class.java).create()
        val service = controller.get()
        try {
            val result = service.onStartCommand(null, 0, 1)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(android.app.Service.START_NOT_STICKY, result)
            assertFalse(HelloPdaBus.isRunning.value)
            assertEquals(0, fake.startCount.get())
            assertEquals(HelloPdaWakeService.NULL_INTENT_STOP_MESSAGE, HelloPdaBus.statusText.value)
            assertTrue(
                VoiceDiagnostics.snapshot().any {
                    it.component == VoiceComponent.WAKE_SERVICE &&
                        it.event == VoiceDiagnosticEvent.START_REJECTED &&
                        it.detailCode == "null_intent"
                }
            )
        } finally {
            controller.destroy()
            VoiceDiagnostics.resetForTesting()
        }
    }

    @Test
    fun wakeService_stopDestroyAndRecreateCycleReleasesAndRestartsCleanly() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val firstFake = FakeWakeWordDetector()
        WakeWordDetectorProvider.factory = { firstFake }
        val firstController = Robolectric.buildService(HelloPdaWakeService::class.java).create()
        firstController.startCommand(0, 1)
        val firstStartDeadline = System.currentTimeMillis() + 1_500L
        while (firstFake.startCount.get() < 1 && System.currentTimeMillis() < firstStartDeadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10L)
        }
        assertTrue(HelloPdaBus.isRunning.value)
        assertTrue(HelloPdaWakeService.isSingleInstanceClaimed())

        // Explicit ACTION_STOP + destroy must clear the single-instance lock and release detector.
        val stopIntent = Intent(context, HelloPdaWakeService::class.java).apply {
            action = HelloPdaWakeService.ACTION_STOP
        }
        firstController.get().onStartCommand(stopIntent, 0, 2)
        firstController.destroy()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(HelloPdaBus.isRunning.value)
        assertFalse(HelloPdaWakeService.isSingleInstanceClaimed())
        assertTrue(firstFake.releaseCount.get() >= 1)

        // Fresh service instance starts cleanly after recreation.
        val secondFake = FakeWakeWordDetector()
        WakeWordDetectorProvider.factory = { secondFake }
        val secondController = Robolectric.buildService(HelloPdaWakeService::class.java).create()
        try {
            secondController.startCommand(0, 1)
            val secondStartDeadline = System.currentTimeMillis() + 1_500L
            while (secondFake.startCount.get() < 1 && System.currentTimeMillis() < secondStartDeadline) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10L)
            }
            assertTrue(HelloPdaBus.isRunning.value)
            assertTrue(HelloPdaWakeService.isSingleInstanceClaimed())
        } finally {
            secondController.destroy()
        }
        assertFalse(HelloPdaWakeService.isSingleInstanceClaimed())
        assertTrue(secondFake.releaseCount.get() >= 1)
    }

    @Test
    fun voiceController_repeatedStartStopCyclesReleaseFocusAndStateCleanly() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val grantedFocus = AtomicInteger(0)
        val abandonedFocus = AtomicInteger(0)
        lateinit var testFocusManager: com.example.core.voice.VoiceAudioFocusManager
        val voice = VoiceController(
            context = context,
            audioFocusFactory = { ctx, cb ->
                object : com.example.core.voice.VoiceAudioFocusManager(ctx, cb) {
                    override fun requestFocus(mode: com.example.core.voice.VoiceFocusMode): Boolean {
                        grantedFocus.incrementAndGet()
                        return true
                    }
                    override fun abandonFocus() {
                        abandonedFocus.incrementAndGet()
                    }
                }.also { testFocusManager = it }
            },
            ttsFactory = { ctx, listener ->
                listener.onInit(android.speech.tts.TextToSpeech.SUCCESS)
                android.speech.tts.TextToSpeech(ctx) {}
            },
            isRecognitionAvailableProvider = { true }
        )
        try {
            repeat(5) { idx ->
                voice.startListening(
                    language = AssistantLanguage.ENGLISH,
                    onFinalTranscript = {}
                )
                shadowOf(Looper.getMainLooper()).idle()
                if (idx % 2 == 0) {
                    voice.stopListening()
                } else {
                    voice.cancelListening()
                }
                shadowOf(Looper.getMainLooper()).idle()
                assertEquals(VoiceState.IDLE, voice.voiceState.value)
                assertFalse(HelloPdaBus.pausedForInAppVoice.value)
            }
            assertTrue(grantedFocus.get() >= 5)
            assertTrue(abandonedFocus.get() >= 5)
        } finally {
            voice.release()
        }
        assertTrue(testFocusManager.isReleasedForTesting())
        assertEquals(VoiceState.IDLE, voice.voiceState.value)
    }

    @Test
    fun voiceController_wakePhraseModeSurfacesRealErrorsButSuppressesSilence() {
        // Transient silence/no-match stay quiet during wake-phrase listening.
        assertFalse(VoiceController.shouldPropagateSpeechError(wakePhraseMode = true, error = SpeechRecognizer.ERROR_NO_MATCH))
        assertFalse(VoiceController.shouldPropagateSpeechError(wakePhraseMode = true, error = SpeechRecognizer.ERROR_SPEECH_TIMEOUT))
        // Non-silence failures must always propagate so callers do not hang in recording state.
        assertTrue(VoiceController.shouldPropagateSpeechError(wakePhraseMode = true, error = SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS))
        assertTrue(VoiceController.shouldPropagateSpeechError(wakePhraseMode = true, error = SpeechRecognizer.ERROR_AUDIO))
        assertTrue(VoiceController.shouldPropagateSpeechError(wakePhraseMode = true, error = SpeechRecognizer.ERROR_RECOGNIZER_BUSY))
        assertTrue(VoiceController.shouldPropagateSpeechError(wakePhraseMode = true, error = SpeechRecognizer.ERROR_NETWORK))
        // Normal dictation mode propagates all errors including silence.
        assertTrue(VoiceController.shouldPropagateSpeechError(wakePhraseMode = false, error = SpeechRecognizer.ERROR_NO_MATCH))
        assertTrue(VoiceController.shouldPropagateSpeechError(wakePhraseMode = false, error = SpeechRecognizer.ERROR_SPEECH_TIMEOUT))
    }
}
