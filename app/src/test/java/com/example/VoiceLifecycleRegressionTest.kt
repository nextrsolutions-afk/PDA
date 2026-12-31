package com.example

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import android.os.Looper
import android.os.PowerManager
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.AgentToolRegistry
import com.example.core.ai.AiProvider
import com.example.core.ai.SearchOutcome
import com.example.core.ai.SearchProvider
import com.example.core.ai.StructuredPlanSuggestion
import com.example.core.device.DeviceIntegrationManager
import com.example.core.notifications.ReminderScheduler
import com.example.core.voice.AudioInterruptionEvent
import com.example.core.voice.HelloPdaBus
import com.example.core.voice.HelloPdaWakeService
import com.example.core.voice.LocalKwsEngineBridge
import com.example.core.voice.SherpaOnnxModelFiles
import com.example.core.voice.SherpaOnnxWakeWordDetector
import com.example.core.voice.VoiceAudioFocusManager
import com.example.core.voice.VoiceComponent
import com.example.core.voice.VoiceController
import com.example.core.voice.VoiceDiagnosticEvent
import com.example.core.voice.VoiceDiagnostics
import com.example.core.voice.VoiceFocusMode
import com.example.core.voice.VoiceState
import com.example.core.voice.WakeWordAudioSource
import com.example.core.voice.WakeWordDetectionEvent
import com.example.core.voice.WakeWordDetector
import com.example.core.voice.WakeWordDetectorConfig
import com.example.core.voice.WakeWordDetectorProvider
import com.example.core.voice.WakeWordDetectorState
import com.example.core.voice.WakeWordPhrase
import com.example.data.local.PdaDatabase
import com.example.data.local.entity.ChatMessageEntity
import com.example.data.preferences.AssistantLanguage
import com.example.data.preferences.SearchProviderType
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.AiAndMemoryRepository
import com.example.data.repository.LifeModulesRepository
import com.example.data.repository.ProductivityRepository
import com.example.ui.assistant.AssistantViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.Duration
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

private class RecordingWakeDetector : WakeWordDetector {
    override val engineName: String = "RecordingTestKws"
    private val _state = MutableStateFlow<WakeWordDetectorState>(WakeWordDetectorState.Uninitialized)
    override val state: StateFlow<WakeWordDetectorState> = _state.asStateFlow()
    private val _detections = MutableSharedFlow<WakeWordDetectionEvent>(extraBufferCapacity = 4)
    override val detections: SharedFlow<WakeWordDetectionEvent> = _detections.asSharedFlow()

    val startCount = AtomicInteger(0)
    val pauseCount = AtomicInteger(0)
    val resumeCount = AtomicInteger(0)
    val releaseCount = AtomicInteger(0)
    private var config = WakeWordDetectorConfig()

    override suspend fun initialize(config: WakeWordDetectorConfig): Result<Unit> {
        this.config = config
        _state.value = WakeWordDetectorState.Stopped
        return Result.success(Unit)
    }

    override fun start(): Result<Unit> {
        startCount.incrementAndGet()
        _state.value = WakeWordDetectorState.Listening(config.supportedPhrases)
        return Result.success(Unit)
    }

    override fun pause(reason: String) {
        pauseCount.incrementAndGet()
        _state.value = WakeWordDetectorState.Paused(reason)
    }

    override fun resume(): Result<Unit> {
        resumeCount.incrementAndGet()
        _state.value = WakeWordDetectorState.Listening(config.supportedPhrases)
        return Result.success(Unit)
    }

    override fun stop() {
        _state.value = WakeWordDetectorState.Stopped
    }

    override fun release() {
        releaseCount.incrementAndGet()
        _state.value = WakeWordDetectorState.Stopped
    }

    fun emitDetection(event: WakeWordDetectionEvent) {
        _detections.tryEmit(event)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VoiceLifecycleRegressionTest {

    private lateinit var app: Application
    private lateinit var context: Context

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        context = app
        WakeWordDetectorProvider.resetToDefault()
        HelloPdaWakeService.resetInstanceGuardForTesting()
        HelloPdaBus.resetDeduplicatorsForTesting()
        HelloPdaBus.resetStateForTesting()
        VoiceDiagnostics.resetForTesting()
    }

    @After
    fun tearDown() {
        WakeWordDetectorProvider.resetToDefault()
        HelloPdaWakeService.resetInstanceGuardForTesting()
        HelloPdaBus.resetDeduplicatorsForTesting()
        HelloPdaBus.resetStateForTesting()
        VoiceDiagnostics.resetForTesting()
    }

    @Test
    fun audioFocusManager_transitionsOnLossTransientDuckAndGain() {
        val events = mutableListOf<AudioInterruptionEvent>()
        val manager = VoiceAudioFocusManager(context) { events.add(it) }
        try {
            assertTrue(manager.requestFocus(VoiceFocusMode.LISTENING))
            assertTrue(manager.isFocusHeld())

            // Can duck keeps focus held.
            manager.dispatchFocusChangeForTesting(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
            assertTrue(manager.isFocusHeld())
            assertEquals(AudioInterruptionEvent.FocusLostCanDuck, events.last())

            // Transient loss drops focusHeld until regain.
            manager.dispatchFocusChangeForTesting(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
            assertFalse(manager.isFocusHeld())
            assertEquals(AudioInterruptionEvent.FocusLostTransient, events.last())

            manager.dispatchFocusChangeForTesting(AudioManager.AUDIOFOCUS_GAIN)
            assertTrue(manager.isFocusHeld())
            assertEquals(AudioInterruptionEvent.FocusGained, events.last())

            // Permanent loss clears held focus.
            manager.dispatchFocusChangeForTesting(AudioManager.AUDIOFOCUS_LOSS)
            assertFalse(manager.isFocusHeld())
            assertEquals(AudioInterruptionEvent.FocusLostPermanent, events.last())
        } finally {
            manager.release()
        }

        // Post-release callbacks must be suppressed.
        val countAfterRelease = events.size
        manager.dispatchFocusChangeForTesting(AudioManager.AUDIOFOCUS_GAIN)
        assertEquals(countAfterRelease, events.size)
        assertFalse(manager.isFocusHeld())
        assertTrue(manager.isReleasedForTesting())
    }

    @Test
    fun audioFocusManager_routeMonitoringDoesNotStealFocusAndSuppressesAfterRelease() {
        val events = mutableListOf<AudioInterruptionEvent>()
        val manager = VoiceAudioFocusManager(context) { events.add(it) }
        try {
            manager.startRouteMonitoring()
            assertFalse(manager.isFocusHeld())

            context.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(events.contains(AudioInterruptionEvent.AudioBecomingNoisy))
        } finally {
            manager.release()
        }

        val countAfterRelease = events.size
        context.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(countAfterRelease, events.size)
    }

    @Test
    fun voiceController_ttsUtteranceWatchdogTimesOutSafelyAndRecordsDiagnostic() {
        val abandoned = AtomicInteger(0)
        val completed = AtomicInteger(0)
        val voice = VoiceController(
            context = context,
            audioFocusFactory = { ctx, cb ->
                object : VoiceAudioFocusManager(ctx, cb) {
                    override fun requestFocus(mode: VoiceFocusMode): Boolean = true
                    override fun abandonFocus() {
                        abandoned.incrementAndGet()
                    }
                    override fun release() = Unit
                }
            },
            ttsFactory = { ctx, listener ->
                val hungTts = object : TextToSpeech(ctx, {}) {
                    override fun setLanguage(loc: Locale?): Int = TextToSpeech.LANG_AVAILABLE
                    override fun setSpeechRate(speechRate: Float): Int = TextToSpeech.SUCCESS
                    override fun setPitch(pitch: Float): Int = TextToSpeech.SUCCESS
                    override fun speak(
                        text: CharSequence?,
                        queueMode: Int,
                        params: Bundle?,
                        utteranceId: String?
                    ): Int = TextToSpeech.SUCCESS
                    override fun stop(): Int = TextToSpeech.SUCCESS
                    override fun shutdown() = Unit
                }
                listener.onInit(TextToSpeech.SUCCESS)
                hungTts
            },
            isRecognitionAvailableProvider = { true }
        )
        try {
            assertTrue(voice.ttsAvailable.value)
            voice.speak("Testing watchdog timeout", AssistantLanguage.ENGLISH, 1.0f) {
                completed.incrementAndGet()
            }
            assertEquals(VoiceState.SPEAKING, voice.voiceState.value)

            // Advance main looper past TTS_MIN_TIMEOUT_MS (15s) to fire real utterance watchdog.
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(16))

            assertEquals(1, completed.get())
            assertEquals(VoiceState.IDLE, voice.voiceState.value)
            assertTrue(abandoned.get() >= 1)
            assertTrue(voice.ttsStatusMessage.value.orEmpty().contains("timed out", ignoreCase = true))
            assertTrue(
                VoiceDiagnostics.snapshot().any {
                    it.component == VoiceComponent.VOICE_CONTROLLER &&
                        it.event == VoiceDiagnosticEvent.TTS_TIMEOUT
                }
            )
        } finally {
            voice.release()
        }
    }

    @Test
    fun voiceController_repeatLastResponseAndStopSpeakingCompleteCleanly() {
        val voice = VoiceController(
            context = context,
            audioFocusFactory = { ctx, cb ->
                object : VoiceAudioFocusManager(ctx, cb) {
                    override fun requestFocus(mode: VoiceFocusMode): Boolean = true
                    override fun abandonFocus() = Unit
                    override fun release() = Unit
                }
            },
            ttsFactory = { ctx, listener ->
                listener.onInit(TextToSpeech.SUCCESS)
                TextToSpeech(ctx) {}
            },
            isRecognitionAvailableProvider = { true }
        )
        try {
            // Nothing spoken yet -> repeat returns false.
            assertFalse(voice.repeatLastResponse(AssistantLanguage.ENGLISH, 1.0f))

            val firstDone = AtomicInteger(0)
            voice.speak("PDA ready for voice testing.", AssistantLanguage.ENGLISH, 1.0f) {
                firstDone.incrementAndGet()
            }
            assertEquals(VoiceState.SPEAKING, voice.voiceState.value)

            // Stopping clears active state and finishes pending callback once.
            voice.stopSpeaking()
            assertEquals(1, firstDone.get())
            assertEquals(VoiceState.IDLE, voice.voiceState.value)

            // Repeat replays the last spoken sanitized text.
            assertTrue(voice.repeatLastResponse(AssistantLanguage.ENGLISH, 1.1f))
            assertEquals(VoiceState.SPEAKING, voice.voiceState.value)

            voice.stopSpeaking()
            assertEquals(VoiceState.IDLE, voice.voiceState.value)
        } finally {
            voice.release()
        }

        // Calling speak after release must complete immediately and never re-enter SPEAKING.
        val postReleaseDone = AtomicInteger(0)
        voice.speak("Should not speak", AssistantLanguage.ENGLISH, 1.0f) {
            postReleaseDone.incrementAndGet()
        }
        assertEquals(1, postReleaseDone.get())
        assertEquals(VoiceState.IDLE, voice.voiceState.value)
    }

    @Test
    fun assistantViewModel_respectsDisabledRoutingDeduplicatesAndCleansUpOnCleared() = runTest {
        val db = Room.inMemoryDatabaseBuilder(context, PdaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val prodRepo = ProductivityRepository(db.productivityDao())
        val lifeRepo = LifeModulesRepository(db.lifeModulesDao())
        val aiRepo = AiAndMemoryRepository(db.aiAndMemoryDao())
        val prefsRepo = UserPreferencesRepository(context)
        val deviceManager = DeviceIntegrationManager(context)
        val reminderScheduler = ReminderScheduler(context)
        val fakeSearch = object : SearchProvider {
            override suspend fun search(query: String, providerType: SearchProviderType): SearchOutcome =
                SearchOutcome.Error("Not used")
        }
        val toolRegistry = AgentToolRegistry(
            productivityRepo = prodRepo,
            lifeModulesRepo = lifeRepo,
            aiMemoryRepo = aiRepo,
            searchProvider = fakeSearch,
            deviceManager = deviceManager,
            reminderScheduler = reminderScheduler,
            preferencesRepo = prefsRepo
        )
        val aiCallCount = AtomicInteger(0)
        val fakeAi = object : AiProvider {
            override val providerName: String = "FakeTestAi"
            override suspend fun streamConversation(
                history: List<ChatMessageEntity>,
                userMessage: String,
                systemInstructionText: String,
                onPartialText: (String) -> Unit
            ): String {
                aiCallCount.incrementAndGet()
                return "ok"
            }
            override suspend fun generateWeeklyPlan(
                userPrompt: String,
                systemContext: String
            ): StructuredPlanSuggestion = StructuredPlanSuggestion("Plan", emptyList())
        }
        val voice = VoiceController(
            context = context,
            ttsFactory = { ctx, _ -> TextToSpeech(ctx) {} },
            isRecognitionAvailableProvider = { false }
        )
        val vm = AssistantViewModel(
            appContext = context,
            aiProvider = fakeAi,
            toolRegistry = toolRegistry,
            aiMemoryRepo = aiRepo,
            productivityRepo = prodRepo,
            lifeModulesRepo = lifeRepo,
            preferencesRepo = prefsRepo,
            voiceController = voice,
            deviceManager = deviceManager
        )
        try {
            // 1. Disabled routing must drop wake commands even with no active uiState subscriber.
            prefsRepo.updateVoiceCommandRoutingEnabled(false)
            vm.handleWakeCommand("Hello PDA check my tasks")
            val disableDeadline = System.currentTimeMillis() + 1_500L
            while (
                VoiceDiagnostics.snapshot().none {
                    it.component == VoiceComponent.ASSISTANT_VM &&
                        it.event == VoiceDiagnosticEvent.WAKE_ROUTING_DISABLED
                } && System.currentTimeMillis() < disableDeadline
            ) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10L)
            }
            assertTrue(
                VoiceDiagnostics.snapshot().any {
                    it.component == VoiceComponent.ASSISTANT_VM &&
                        it.event == VoiceDiagnosticEvent.WAKE_ROUTING_DISABLED
                }
            )
            assertEquals(0, aiCallCount.get())

            // 2. Bare wake phrases must never be dispatched as chat prompts.
            prefsRepo.updateVoiceCommandRoutingEnabled(true)
            vm.handleWakeCommand("PDA")
            vm.handleWakeCommand("Hey PDA")
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(0, aiCallCount.get())

            // 3. Duplicate rapid commands are suppressed inside AssistantViewModel.
            vm.handleWakeCommand("Hello PDA summarize today")
            vm.handleWakeCommand("Hello PDA summarize today")
            val dedupDeadline = System.currentTimeMillis() + 1_500L
            while (
                VoiceDiagnostics.snapshot().none {
                    it.component == VoiceComponent.ASSISTANT_VM &&
                        it.event == VoiceDiagnosticEvent.WAKE_DEDUP_DROPPED
                } && System.currentTimeMillis() < dedupDeadline
            ) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10L)
            }
            assertTrue(
                VoiceDiagnostics.snapshot().any {
                    it.component == VoiceComponent.ASSISTANT_VM &&
                        it.event == VoiceDiagnosticEvent.WAKE_DEDUP_DROPPED
                }
            )

            // 4. stopVoiceConversation & onCleared reset voice state cleanly without crashing.
            vm.stopVoiceConversation()
            assertFalse(vm.isVoiceConversationActiveForTesting())
            assertEquals(VoiceState.IDLE, voice.voiceState.value)

            vm.clearForTesting()
            assertFalse(vm.isVoiceConversationActiveForTesting())
            assertEquals(VoiceState.IDLE, voice.voiceState.value)
        } finally {
            voice.release()
            db.close()
        }
    }

    @Test
    fun wakeService_powerSaveAndDozeTransitionsPauseResumeAndUpdateStatus() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val shadowPm = shadowOf(pm)
        shadowPm.setIsInteractive(true)
        shadowPm.setIsPowerSaveMode(false)
        shadowPm.setIsDeviceIdleMode(false)

        val detector = RecordingWakeDetector()
        WakeWordDetectorProvider.factory = { detector }
        val controller = Robolectric.buildService(HelloPdaWakeService::class.java).create()
        try {
            controller.startCommand(0, 1)
            val startDeadline = System.currentTimeMillis() + 1_500L
            while (detector.startCount.get() < 1 && System.currentTimeMillis() < startDeadline) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10L)
            }
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(HelloPdaBus.isRunning.value)

            // Entering Battery Saver keeps listener running but surfaces Battery Saver status.
            shadowPm.setIsPowerSaveMode(true)
            context.sendBroadcast(Intent(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(HelloPdaBus.serviceState.value.isPowerSaveMode)
            assertTrue(HelloPdaBus.statusText.value.contains("Battery Saver", ignoreCase = true))

            // Entering Doze pauses the detector; exiting Doze resumes it cleanly.
            shadowPm.setIsDeviceIdleMode(true)
            context.sendBroadcast(Intent(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED))
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(HelloPdaBus.serviceState.value.isPaused)
            assertTrue(detector.pauseCount.get() >= 1)

            shadowPm.setIsDeviceIdleMode(false)
            shadowPm.setIsPowerSaveMode(false)
            context.sendBroadcast(Intent(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED))
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(HelloPdaBus.serviceState.value.isPaused)
            assertTrue(detector.resumeCount.get() >= 1)
        } finally {
            controller.destroy()
        }
        assertFalse(HelloPdaBus.isRunning.value)
        assertTrue(detector.releaseCount.get() >= 1)
    }

    @Test
    fun wakeService_preservesUnavailableStateAndEngineNameAcrossOnDestroy() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val unavailableDetector = object : WakeWordDetector {
            override val engineName: String = "UnavailableTestEngine"
            private val _state = MutableStateFlow<WakeWordDetectorState>(WakeWordDetectorState.Uninitialized)
            override val state: StateFlow<WakeWordDetectorState> = _state.asStateFlow()
            private val _detections = MutableSharedFlow<WakeWordDetectionEvent>(extraBufferCapacity = 2)
            override val detections: SharedFlow<WakeWordDetectionEvent> = _detections.asSharedFlow()

            override suspend fun initialize(config: WakeWordDetectorConfig): Result<Unit> {
                _state.value = WakeWordDetectorState.Unavailable(
                    reason = "Model missing for test",
                    missingDependency = "test-model"
                )
                return Result.failure(IllegalStateException("Model missing for test"))
            }
            override fun start(): Result<Unit> = Result.failure(IllegalStateException("Unavailable"))
            override fun pause(reason: String) = Unit
            override fun resume(): Result<Unit> = start()
            override fun stop() = Unit
            override fun release() {
                _state.value = WakeWordDetectorState.Stopped
            }
        }
        WakeWordDetectorProvider.factory = { unavailableDetector }
        val controller = Robolectric.buildService(HelloPdaWakeService::class.java).create()
        controller.startCommand(0, 1)
        val deadline = System.currentTimeMillis() + 1_500L
        while (HelloPdaBus.serviceState.value.activeEngineName != "UnavailableTestEngine" &&
            System.currentTimeMillis() < deadline
        ) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10L)
        }
        shadowOf(Looper.getMainLooper()).idle()
        controller.destroy()
        shadowOf(Looper.getMainLooper()).idle()

        val finalState = HelloPdaBus.serviceState.value
        assertFalse(finalState.isRunning)
        assertTrue(finalState.detectorState is WakeWordDetectorState.Unavailable)
        assertEquals("UnavailableTestEngine", finalState.activeEngineName)
    }

    @Test
    fun wakeService_reattachesObserverWhenReusingDetectorAcrossRestartGeneration() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        shadowOf(pm).setIsInteractive(true)
        shadowOf(pm).setIsPowerSaveMode(false)
        shadowOf(pm).setIsDeviceIdleMode(false)

        val detector = RecordingWakeDetector()
        WakeWordDetectorProvider.factory = { detector }
        val controller = Robolectric.buildService(HelloPdaWakeService::class.java).create()
        try {
            // First start initializes and attaches observer for generation 1.
            controller.startCommand(0, 1)
            val d1 = System.currentTimeMillis() + 1_500L
            while (detector.startCount.get() < 1 && System.currentTimeMillis() < d1) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10L)
            }
            assertEquals(1, detector.startCount.get())

            // Pause detector so a second startCommand is NOT skipped by the Listening guard
            // and increments startGeneration while reusing the same detector instance.
            detector.pause("test pause")
            shadowOf(Looper.getMainLooper()).idle()

            controller.startCommand(0, 2)
            val d2 = System.currentTimeMillis() + 1_500L
            while (detector.startCount.get() < 2 && System.currentTimeMillis() < d2) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10L)
            }
            assertEquals(2, detector.startCount.get())

            detector.emitDetection(
                WakeWordDetectionEvent(
                    eventId = "gen2-event",
                    phrase = WakeWordPhrase.HELLO_PDA,
                    trailingCommand = "open calendar",
                    timestampMillis = System.currentTimeMillis()
                )
            )
            val d3 = System.currentTimeMillis() + 1_500L
            while (
                VoiceDiagnostics.snapshot().none {
                    it.component == VoiceComponent.WAKE_BUS &&
                        it.event == VoiceDiagnosticEvent.WAKE_ACCEPTED
                } && System.currentTimeMillis() < d3
            ) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10L)
            }
            assertTrue(
                VoiceDiagnostics.snapshot().any {
                    it.component == VoiceComponent.WAKE_BUS &&
                        it.event == VoiceDiagnosticEvent.WAKE_ACCEPTED
                }
            )
            assertTrue(HelloPdaBus.lastHeardPhrase.value.contains("open calendar"))
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun voiceController_focusLossBeforeReadyForSpeechCancelsListening() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        var capturedFocusCb: ((AudioInterruptionEvent) -> Unit)? = null
        val abandoned = AtomicInteger(0)
        val voice = VoiceController(
            context = context,
            audioFocusFactory = { ctx, cb ->
                capturedFocusCb = cb
                object : VoiceAudioFocusManager(ctx, cb) {
                    override fun requestFocus(mode: VoiceFocusMode): Boolean = true
                    override fun abandonFocus() {
                        abandoned.incrementAndGet()
                    }
                    override fun release() = Unit
                }
            },
            recognizerFactory = { ctx -> SpeechRecognizer.createSpeechRecognizer(ctx) },
            ttsFactory = { ctx, _ -> TextToSpeech(ctx) {} },
            isRecognitionAvailableProvider = { true }
        )
        try {
            voice.startListening(
                language = AssistantLanguage.ENGLISH,
                onFinalTranscript = {}
            )
            shadowOf(Looper.getMainLooper()).idle()
            // State is still IDLE because onReadyForSpeech() has not fired yet.
            assertEquals(VoiceState.IDLE, voice.voiceState.value)
            assertTrue(HelloPdaBus.pausedForInAppVoice.value)

            capturedFocusCb?.invoke(AudioInterruptionEvent.FocusLostTransient)
            shadowOf(Looper.getMainLooper()).idle()

            assertFalse(HelloPdaBus.pausedForInAppVoice.value)
            assertTrue(abandoned.get() >= 1)
            assertTrue(voice.voiceError.value.orEmpty().contains("focus", ignoreCase = true))
            assertTrue(
                VoiceDiagnostics.snapshot().any {
                    it.component == VoiceComponent.VOICE_CONTROLLER &&
                        it.event == VoiceDiagnosticEvent.LISTEN_CANCELLED
                }
            )
        } finally {
            voice.release()
        }
    }

    @Test
    fun voiceController_speakCancelsActiveListeningSessionBeforeTts() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val focusModes = mutableListOf<VoiceFocusMode>()
        val voice = VoiceController(
            context = context,
            audioFocusFactory = { ctx, cb ->
                object : VoiceAudioFocusManager(ctx, cb) {
                    override fun requestFocus(mode: VoiceFocusMode): Boolean {
                        focusModes.add(mode)
                        return true
                    }
                    override fun abandonFocus() = Unit
                    override fun release() = Unit
                }
            },
            recognizerFactory = { ctx -> SpeechRecognizer.createSpeechRecognizer(ctx) },
            ttsFactory = { ctx, listener ->
                val tts = object : TextToSpeech(ctx, {}) {
                    override fun setLanguage(loc: Locale?): Int = TextToSpeech.LANG_AVAILABLE
                    override fun setSpeechRate(speechRate: Float): Int = TextToSpeech.SUCCESS
                    override fun setPitch(pitch: Float): Int = TextToSpeech.SUCCESS
                    override fun speak(
                        text: CharSequence?,
                        queueMode: Int,
                        params: Bundle?,
                        utteranceId: String?
                    ): Int = TextToSpeech.SUCCESS
                    override fun stop(): Int = TextToSpeech.SUCCESS
                    override fun shutdown() = Unit
                }
                listener.onInit(TextToSpeech.SUCCESS)
                tts
            },
            isRecognitionAvailableProvider = { true }
        )
        try {
            voice.startListening(language = AssistantLanguage.ENGLISH, onFinalTranscript = {})
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(listOf(VoiceFocusMode.LISTENING), focusModes)

            voice.speak("Switching to speech.", AssistantLanguage.ENGLISH, 1.0f)
            shadowOf(Looper.getMainLooper()).idle()

            assertEquals(VoiceState.SPEAKING, voice.voiceState.value)
            assertEquals(listOf(VoiceFocusMode.LISTENING, VoiceFocusMode.SPEAKING), focusModes)
            assertTrue(
                VoiceDiagnostics.snapshot().any {
                    it.component == VoiceComponent.VOICE_CONTROLLER &&
                        it.event == VoiceDiagnosticEvent.LISTEN_CANCELLED
                }
            )
            voice.stopSpeaking()
        } finally {
            voice.release()
        }
    }

    @Test
    fun sherpaOnnxDetector_acceptsFirstDetectionAtZeroTimestampAndEnforcesCooldown() = runTest {
        val modelDir = File(context.cacheDir, "sherpa_zero_clock_test").apply {
            deleteRecursively()
            mkdirs()
            File(this, "encoder.onnx").writeBytes(ByteArray(32) { 1 })
            File(this, "decoder.onnx").writeBytes(ByteArray(32) { 2 })
            File(this, "joiner.onnx").writeBytes(ByteArray(32) { 3 })
            File(this, "tokens.txt").writeText("h 0\n")
            File(this, "keywords.txt").writeText("@hello_pda :1.0 #0.25\n")
        }
        val fakeClock = AtomicLong(0L)
        val detectCallCount = AtomicInteger(0)
        val detectedEvents = java.util.Collections.synchronizedList(mutableListOf<WakeWordDetectionEvent>())
        val bridge = object : LocalKwsEngineBridge {
            override val isRuntimePresent: Boolean = true
            override fun initialize(
                files: SherpaOnnxModelFiles,
                sampleRateHz: Int,
                confidenceThreshold: Float
            ): Result<Unit> = Result.success(Unit)
            override fun acceptSamplesAndDetect(samples: FloatArray, sampleRateHz: Int): String? {
                return when (detectCallCount.incrementAndGet()) {
                    1 -> "@hello_pda" // at t=0L -> must be accepted!
                    2 -> "@hello_pda" // at t=500L -> inside 2000ms cooldown, must be dropped!
                    3 -> {
                        fakeClock.set(2_500L)
                        "@hello_pda" // at t=2500L -> past cooldown, must be accepted!
                    }
                    else -> null
                }
            }
            override fun reset() = Unit
            override fun release() = Unit
        }
        val reads = AtomicInteger(0)
        val audioSource = object : WakeWordAudioSource {
            override fun start(sampleRateHz: Int): Result<Unit> = Result.success(Unit)
            override fun read(buffer: ShortArray): Int {
                return when (reads.incrementAndGet()) {
                    1 -> 160
                    2 -> {
                        fakeClock.set(500L)
                        160
                    }
                    3 -> 160
                    else -> {
                        Thread.sleep(15L)
                        0
                    }
                }
            }
            override fun stop() = Unit
            override fun release() = Unit
        }
        val detector = SherpaOnnxWakeWordDetector(
            context = context,
            modelDir = modelDir,
            bridge = bridge,
            audioSourceFactory = { audioSource },
            clock = { fakeClock.get() }
        )
        try {
            val initRes = detector.initialize(WakeWordDetectorConfig(cooldownMs = 2_000L))
            assertTrue(initRes.isSuccess)
            val collector = kotlinx.coroutines.CoroutineScope(
                kotlinx.coroutines.Dispatchers.Unconfined
            ).launch {
                detector.detections.collect { detectedEvents.add(it) }
            }
            assertTrue(detector.start().isSuccess)
            val deadline = System.currentTimeMillis() + 2_000L
            while (detectedEvents.size < 2 && System.currentTimeMillis() < deadline) {
                Thread.sleep(15L)
            }
            collector.cancel()
            assertEquals(2, detectedEvents.size)
            assertEquals(0L, detectedEvents[0].timestampMillis)
            assertEquals(2_500L, detectedEvents[1].timestampMillis)
        } finally {
            detector.release()
            modelDir.deleteRecursively()
        }
    }
}
