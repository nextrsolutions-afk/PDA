package com.example.core.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Expected on-device model bundle layout for Sherpa-ONNX Zipformer Keyword Spotting (Apache-2.0).
 */
data class SherpaOnnxModelFiles(
    val modelDir: File,
    val encoderFile: File,
    val decoderFile: File,
    val joinerFile: File,
    val tokensFile: File,
    val keywordsFile: File,
    val bpeModelFile: File? = null
)

sealed class WakeWordModelValidationResult {
    data class Valid(val files: SherpaOnnxModelFiles, val totalBytes: Long) : WakeWordModelValidationResult()
    data class Invalid(val reason: String) : WakeWordModelValidationResult()
}

/**
 * Validates an installed Sherpa-ONNX KWS model directory before passing file paths to native code.
 * Checks canonical path containment, required non-empty files, keyword file content, and optional
 * SHA-256 digests. Performs zero network I/O and zero dynamic code loading.
 */
object WakeWordModelValidator {
    private const val MIN_ONNX_BYTES = 16L
    private const val MIN_TEXT_BYTES = 1L

    fun validate(
        modelDir: File,
        expectedSha256: Map<String, String> = emptyMap(),
        encoderName: String = "encoder.onnx",
        decoderName: String = "decoder.onnx",
        joinerName: String = "joiner.onnx",
        tokensName: String = "tokens.txt",
        keywordsName: String = "keywords.txt",
        bpeModelName: String = "bpe.model"
    ): WakeWordModelValidationResult {
        if (!modelDir.exists() || !modelDir.isDirectory) {
            return WakeWordModelValidationResult.Invalid(
                "Wake-word model directory not found: ${modelDir.name}"
            )
        }
        val canonicalRoot = runCatching { modelDir.canonicalFile }.getOrElse {
            return WakeWordModelValidationResult.Invalid("Cannot resolve wake-word model directory.")
        }

        val requiredNames = listOf(encoderName, decoderName, joinerName, tokensName, keywordsName)
        val resolved = LinkedHashMap<String, File>(requiredNames.size)
        var totalBytes = 0L

        for (name in requiredNames) {
            val file = resolveSafely(canonicalRoot, name)
                ?: return WakeWordModelValidationResult.Invalid("Invalid model file path: $name")
            if (!file.exists() || !file.isFile) {
                return WakeWordModelValidationResult.Invalid("Missing required KWS model file: $name")
            }
            val minSize = if (name.endsWith(".onnx", ignoreCase = true)) MIN_ONNX_BYTES else MIN_TEXT_BYTES
            if (file.length() < minSize) {
                return WakeWordModelValidationResult.Invalid("KWS model file appears empty or truncated: $name")
            }
            val expectedHash = expectedSha256[name]?.trim()?.lowercase(Locale.ROOT)
            if (!expectedHash.isNullOrEmpty()) {
                val actualHash = runCatching { sha256Hex(file) }.getOrNull()
                    ?: return WakeWordModelValidationResult.Invalid("Failed to verify checksum for $name")
                if (actualHash != expectedHash) {
                    return WakeWordModelValidationResult.Invalid("SHA-256 checksum mismatch for $name")
                }
            }
            resolved[name] = file
            totalBytes += file.length()
        }

        val keywordsFile = resolved.getValue(keywordsName)
        val hasKeywords = runCatching {
            keywordsFile.useLines { lines -> lines.any { it.trim().isNotEmpty() } }
        }.getOrDefault(false)
        if (!hasKeywords) {
            return WakeWordModelValidationResult.Invalid("KWS keywords file contains no entries: $keywordsName")
        }

        val bpeFile = resolveSafely(canonicalRoot, bpeModelName)?.takeIf { it.isFile && it.length() > 0L }
        if (bpeFile != null) totalBytes += bpeFile.length()

        return WakeWordModelValidationResult.Valid(
            files = SherpaOnnxModelFiles(
                modelDir = canonicalRoot,
                encoderFile = resolved.getValue(encoderName),
                decoderFile = resolved.getValue(decoderName),
                joinerFile = resolved.getValue(joinerName),
                tokensFile = resolved.getValue(tokensName),
                keywordsFile = keywordsFile,
                bpeModelFile = bpeFile
            ),
            totalBytes = totalBytes
        )
    }

    private fun resolveSafely(canonicalRoot: File, fileName: String): File? {
        if (fileName.isBlank() || fileName.contains("..") || fileName.contains('/') || fileName.contains('\\')) {
            return null
        }
        val candidate = runCatching { File(canonicalRoot, fileName).canonicalFile }.getOrNull() ?: return null
        val rootPath = canonicalRoot.path + File.separator
        return if (candidate.path.startsWith(rootPath)) candidate else null
    }

    internal fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(8 * 1024)
        file.inputStream().use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

/**
 * Pure Kotlin bridge to a local Sherpa-ONNX `KeywordSpotter` engine instance so
 * [SherpaOnnxWakeWordDetector] can run both with the bundled Sherpa-ONNX Android AAR
 * and with deterministic fakes in JVM/Robolectric tests.
 */
interface LocalKwsEngineBridge {
    val isRuntimePresent: Boolean
    fun initialize(files: SherpaOnnxModelFiles, sampleRateHz: Int, confidenceThreshold: Float): Result<Unit>
    fun acceptSamplesAndDetect(samples: FloatArray, sampleRateHz: Int): String?
    fun reset()
    fun release()
}

/**
 * Classpath-only reflective binding to `com.k2fsa.sherpa.onnx.KeywordSpotter`.
 *
 * Play Policy Compliance: NEVER loads `.so`, `.jar`, or `.dex` files dynamically from disk or
 * the network. It only succeeds when the integrator bundles the official Apache-2.0 Sherpa-ONNX
 * Android AAR directly inside the APK/AAB.
 */
class ReflectiveSherpaOnnxKwsBridge : LocalKwsEngineBridge {
    override val isRuntimePresent: Boolean
        get() = runCatching {
            Class.forName(CLASS_KEYWORD_SPOTTER)
            true
        }.getOrDefault(false)

    private var spotterInstance: Any? = null
    private var streamInstance: Any? = null

    override fun initialize(
        files: SherpaOnnxModelFiles,
        sampleRateHz: Int,
        confidenceThreshold: Float
    ): Result<Unit> = runCatching {
        release()
        val transducerCls = Class.forName(CLASS_ONLINE_TRANSDUCER_CONFIG)
        val modelCls = Class.forName(CLASS_ONLINE_MODEL_CONFIG)
        val featCls = Class.forName(CLASS_FEATURE_CONFIG)
        val kwsConfigCls = Class.forName(CLASS_KEYWORD_SPOTTER_CONFIG)
        val spotterCls = Class.forName(CLASS_KEYWORD_SPOTTER)

        val transducer = transducerCls.getDeclaredConstructor().newInstance().apply {
            setStringProp(this, "setEncoder", files.encoderFile.absolutePath)
            setStringProp(this, "setDecoder", files.decoderFile.absolutePath)
            setStringProp(this, "setJoiner", files.joinerFile.absolutePath)
        }
        val modelConfig = modelCls.getDeclaredConstructor().newInstance().apply {
            modelCls.methods.firstOrNull { it.name == "setTransducer" && it.parameterTypes.size == 1 }
                ?.invoke(this, transducer)
            setStringProp(this, "setTokens", files.tokensFile.absolutePath)
            setStringProp(this, "setProvider", "cpu")
            modelCls.methods.firstOrNull { it.name == "setNumThreads" && it.parameterTypes.size == 1 }
                ?.invoke(this, 2)
            modelCls.methods.firstOrNull { it.name == "setDebug" && it.parameterTypes.size == 1 }
                ?.invoke(this, false)
        }
        val featConfig = featCls.getDeclaredConstructor().newInstance().apply {
            featCls.methods.firstOrNull { it.name == "setSampleRate" && it.parameterTypes.size == 1 }
                ?.invoke(this, sampleRateHz)
            featCls.methods.firstOrNull { it.name == "setFeatureDim" && it.parameterTypes.size == 1 }
                ?.invoke(this, DEFAULT_FEATURE_DIM)
        }
        val kwsConfig = kwsConfigCls.getDeclaredConstructor().newInstance().apply {
            kwsConfigCls.methods.firstOrNull { it.name == "setFeatConfig" && it.parameterTypes.size == 1 }
                ?.invoke(this, featConfig)
            kwsConfigCls.methods.firstOrNull { it.name == "setModelConfig" && it.parameterTypes.size == 1 }
                ?.invoke(this, modelConfig)
            setStringProp(this, "setKeywordsFile", files.keywordsFile.absolutePath)
            kwsConfigCls.methods.firstOrNull { it.name == "setKeywordsThreshold" && it.parameterTypes.size == 1 }
                ?.invoke(this, confidenceThreshold.coerceIn(0.05f, 0.99f))
        }

        val spotterCtor = spotterCls.constructors.firstOrNull { ctor ->
            ctor.parameterTypes.size == 2 && ctor.parameterTypes[1] == kwsConfigCls
        } ?: spotterCls.constructors.firstOrNull { ctor ->
            ctor.parameterTypes.size == 1 && ctor.parameterTypes[0] == kwsConfigCls
        } ?: throw IllegalStateException("Unsupported Sherpa-ONNX KeywordSpotter constructor signature.")

        val spotter = if (spotterCtor.parameterTypes.size == 2) {
            spotterCtor.newInstance(null, kwsConfig)
        } else {
            spotterCtor.newInstance(kwsConfig)
        }
        val createStream = spotterCls.getMethod("createStream")
        val stream = createStream.invoke(spotter)
            ?: throw IllegalStateException("Sherpa-ONNX createStream() returned null.")

        spotterInstance = spotter
        streamInstance = stream
    }

    override fun acceptSamplesAndDetect(samples: FloatArray, sampleRateHz: Int): String? {
        val spotter = spotterInstance ?: return null
        val stream = streamInstance ?: return null
        val streamCls = stream.javaClass
        val spotterCls = spotter.javaClass

        streamCls.getMethod("acceptWaveform", FloatArray::class.java, Int::class.javaPrimitiveType)
            .invoke(stream, samples, sampleRateHz)

        val isReadyMethod = spotterCls.getMethod("isReady", streamCls)
        val decodeMethod = spotterCls.getMethod("decode", streamCls)
        val getResultMethod = spotterCls.getMethod("getResult", streamCls)
        val resetMethod = spotterCls.getMethod("reset", streamCls)

        var detected: String? = null
        while (isReadyMethod.invoke(spotter, stream) == true) {
            decodeMethod.invoke(spotter, stream)
            val resultObj = getResultMethod.invoke(spotter, stream) ?: continue
            val keyword = resultObj.javaClass.methods
                .firstOrNull { it.name == "getKeyword" && it.parameterTypes.size == 0 }
                ?.invoke(resultObj) as? String
            if (!keyword.isNullOrBlank()) {
                detected = keyword.trim()
                resetMethod.invoke(spotter, stream)
                break
            }
        }
        return detected
    }

    override fun reset() {
        val spotter = spotterInstance ?: return
        val stream = streamInstance ?: return
        runCatching {
            spotter.javaClass.getMethod("reset", stream.javaClass).invoke(spotter, stream)
        }
    }

    override fun release() {
        val stream = streamInstance
        val spotter = spotterInstance
        streamInstance = null
        spotterInstance = null
        runCatching { stream?.javaClass?.methods?.firstOrNull { it.name == "release" }?.invoke(stream) }
        runCatching { spotter?.javaClass?.methods?.firstOrNull { it.name == "release" }?.invoke(spotter) }
    }

    private fun setStringProp(target: Any, setterName: String, value: String) {
        val method = target.javaClass.methods.firstOrNull {
            it.name == setterName && it.parameterTypes.size == 1 && it.parameterTypes[0] == String::class.java
        } ?: throw IllegalStateException("Missing setter $setterName on ${target.javaClass.name}")
        method.invoke(target, value)
    }

    companion object {
        private const val CLASS_KEYWORD_SPOTTER = "com.k2fsa.sherpa.onnx.KeywordSpotter"
        private const val CLASS_KEYWORD_SPOTTER_CONFIG = "com.k2fsa.sherpa.onnx.KeywordSpotterConfig"
        private const val CLASS_ONLINE_MODEL_CONFIG = "com.k2fsa.sherpa.onnx.OnlineModelConfig"
        private const val CLASS_ONLINE_TRANSDUCER_CONFIG = "com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig"
        private const val CLASS_FEATURE_CONFIG = "com.k2fsa.sherpa.onnx.FeatureConfig"
        private const val DEFAULT_FEATURE_DIM = 80
    }
}

/**
 * Abstraction for local 16 kHz mono PCM16 microphone capture.
 */
interface WakeWordAudioSource {
    fun start(sampleRateHz: Int): Result<Unit>
    fun read(buffer: ShortArray): Int
    fun stop()
    fun release()
}

class AndroidAudioRecordSource(private val context: Context) : WakeWordAudioSource {
    private val appContext = context.applicationContext
    private var audioRecord: AudioRecord? = null

    @SuppressLint("MissingPermission")
    override fun start(sampleRateHz: Int): Result<Unit> = runCatching {
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            throw SecurityException("RECORD_AUDIO permission is required for local wake-word listening.")
        }
        release()
        val channelConfig = AudioFormat.CHANNEL_IN_MONO
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val minBuf = AudioRecord.getMinBufferSize(sampleRateHz, channelConfig, encoding)
        if (minBuf == AudioRecord.ERROR || minBuf == AudioRecord.ERROR_BAD_VALUE || minBuf <= 0) {
            throw IllegalStateException("Microphone does not support ${sampleRateHz}Hz mono PCM16.")
        }
        val bufferBytes = maxOf(minBuf * 2, sampleRateHz / 5 * 2)
        val record = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            sampleRateHz,
            channelConfig,
            encoding,
            bufferBytes
        )
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { record.release() }
            throw IllegalStateException("AudioRecord failed to initialize on this device.")
        }
        record.startRecording()
        if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            runCatching { record.stop() }
            runCatching { record.release() }
            throw IllegalStateException("AudioRecord did not enter recording state (microphone busy?).")
        }
        audioRecord = record
    }

    override fun read(buffer: ShortArray): Int {
        val record = audioRecord ?: return -1
        return record.read(buffer, 0, buffer.size)
    }

    override fun stop() {
        runCatching { audioRecord?.stop() }
    }

    override fun release() {
        val current = audioRecord
        audioRecord = null
        runCatching { current?.stop() }
        runCatching { current?.release() }
    }
}

/**
 * Production-ready offline wake-word detector adapter for Sherpa-ONNX KWS (Apache-2.0).
 *
 * Audio stays strictly on-device inside [WakeWordAudioSource] -> [LocalKwsEngineBridge].
 * Never sends microphone audio to the network and never fakes detections. When either the
 * Sherpa-ONNX Android AAR or the validated ONNX model files are missing, transitions honestly
 * to [WakeWordDetectorState.Unavailable] with explicit setup details.
 */
class SherpaOnnxWakeWordDetector(
    private val context: Context,
    private val modelDir: File = defaultModelDirectory(context),
    private val expectedSha256: Map<String, String> = emptyMap(),
    private val bridge: LocalKwsEngineBridge = ReflectiveSherpaOnnxKwsBridge(),
    private val audioSourceFactory: (Context) -> WakeWordAudioSource = { AndroidAudioRecordSource(it) },
    private val clock: () -> Long = { System.currentTimeMillis() }
) : WakeWordDetector {

    override val engineName: String = "SherpaOnnxKws"

    private val lock = Any()
    private val bridgeLock = Any()
    private val _state = MutableStateFlow<WakeWordDetectorState>(WakeWordDetectorState.Uninitialized)
    override val state: StateFlow<WakeWordDetectorState> = _state.asStateFlow()

    private val _detections = MutableSharedFlow<WakeWordDetectionEvent>(extraBufferCapacity = 8)
    override val detections: SharedFlow<WakeWordDetectionEvent> = _detections.asSharedFlow()

    private var activeConfig = WakeWordDetectorConfig()
    private var validatedFiles: SherpaOnnxModelFiles? = null
    private var initialized = false
    private var released = false
    private var audioSource: WakeWordAudioSource? = null
    private var captureThread: Thread? = null
    private val captureRunning = AtomicBoolean(false)
    private var hasTriggered = false
    private var lastTriggerAtMs = 0L

    override suspend fun initialize(config: WakeWordDetectorConfig): Result<Unit> {
        synchronized(lock) {
            if (released) {
                return Result.failure(IllegalStateException("Wake-word detector has been released."))
            }
            activeConfig = config
            _state.value = WakeWordDetectorState.Initializing
        }

        if (!bridge.isRuntimePresent) {
            val reason = "Sherpa-ONNX runtime AAR is not bundled in this build."
            synchronized(lock) {
                initialized = false
                _state.value = WakeWordDetectorState.Unavailable(
                    reason = reason,
                    missingDependency = REQUIRED_AAR_COORDINATE
                )
            }
            return Result.failure(IllegalStateException(reason))
        }

        val validation = WakeWordModelValidator.validate(modelDir, expectedSha256)
        if (validation is WakeWordModelValidationResult.Invalid) {
            synchronized(lock) {
                initialized = false
                _state.value = WakeWordDetectorState.Unavailable(
                    reason = validation.reason,
                    missingDependency = RECOMMENDED_MODEL_ID
                )
            }
            return Result.failure(IllegalStateException(validation.reason))
        }
        val files = (validation as WakeWordModelValidationResult.Valid).files
        val initRes = synchronized(bridgeLock) {
            bridge.initialize(files, config.sampleRateHz, config.confidenceThreshold)
        }
        if (initRes.isFailure) {
            val msg = initRes.exceptionOrNull()?.message ?: "Failed to initialize Sherpa-ONNX KWS model."
            synchronized(lock) {
                initialized = false
                _state.value = WakeWordDetectorState.Error(msg, recoverable = false)
            }
            return Result.failure(IllegalStateException(msg, initRes.exceptionOrNull()))
        }

        synchronized(lock) {
            if (released) {
                synchronized(bridgeLock) { runCatching { bridge.release() } }
                return Result.failure(IllegalStateException("Wake-word detector was released during initialization."))
            }
            validatedFiles = files
            initialized = true
            _state.value = WakeWordDetectorState.Stopped
        }
        return Result.success(Unit)
    }

    override fun start(): Result<Unit> {
        synchronized(lock) {
            if (released) {
                return Result.failure(IllegalStateException("Wake-word detector has been released."))
            }
            if (!initialized || validatedFiles == null) {
                val unavailable = (_state.value as? WakeWordDetectorState.Unavailable)
                    ?: WakeWordDetectorState.Unavailable(
                        reason = "Sherpa-ONNX KWS is not initialized with a valid model.",
                        missingDependency = "$REQUIRED_AAR_COORDINATE + $RECOMMENDED_MODEL_ID"
                    )
                _state.value = unavailable
                return Result.failure(IllegalStateException(unavailable.reason))
            }
            if (captureRunning.get()) {
                return Result.success(Unit)
            }

            val source = audioSourceFactory(context.applicationContext)
            val startRes = source.start(activeConfig.sampleRateHz)
            if (startRes.isFailure) {
                val err = startRes.exceptionOrNull()
                val msg = err?.message ?: "Unable to start local microphone capture."
                val recoverable = err !is SecurityException
                runCatching { source.release() }
                _state.value = WakeWordDetectorState.Error(msg, recoverable = recoverable)
                return Result.failure(IllegalStateException(msg, err))
            }

            audioSource = source
            captureRunning.set(true)
            synchronized(bridgeLock) { bridge.reset() }
            _state.value = WakeWordDetectorState.Listening(activeConfig.supportedPhrases)

            val sampleRate = activeConfig.sampleRateHz
            val cooldownMs = activeConfig.cooldownMs
            val allowedPhrases = activeConfig.supportedPhrases
            val worker = Thread({
                runCaptureLoop(source, sampleRate, cooldownMs, allowedPhrases)
            }, "pda-sherpa-kws")
            worker.isDaemon = true
            captureThread = worker
            worker.start()
            VoiceDiagnostics.record(
                VoiceComponent.KWS_DETECTOR,
                VoiceDiagnosticEvent.STARTED,
                state = "LISTENING",
                detailCode = engineName
            )
        }
        return Result.success(Unit)
    }

    private fun runCaptureLoop(
        source: WakeWordAudioSource,
        sampleRateHz: Int,
        cooldownMs: Long,
        allowedPhrases: Set<WakeWordPhrase>
    ) {
        val pcmBuffer = ShortArray(DEFAULT_FRAME_SAMPLES)
        val floatBuffer = FloatArray(DEFAULT_FRAME_SAMPLES)
        try {
            while (captureRunning.get() && !Thread.currentThread().isInterrupted) {
                val read = source.read(pcmBuffer)
                if (read > 0) {
                    val input = if (read == floatBuffer.size) {
                        for (i in 0 until read) {
                            floatBuffer[i] = pcmBuffer[i] / 32768.0f
                        }
                        floatBuffer
                    } else {
                        FloatArray(read) { i -> pcmBuffer[i] / 32768.0f }
                    }
                    val keyword = synchronized(bridgeLock) {
                        if (!captureRunning.get() || released) null
                        else bridge.acceptSamplesAndDetect(input, sampleRateHz)
                    }
                    if (!keyword.isNullOrBlank()) {
                        val phrase = mapKeywordToPhrase(keyword)
                        if (phrase != null && phrase in allowedPhrases) {
                            val now = clock()
                            val withinCooldown = synchronized(lock) {
                                if (hasTriggered && (now - lastTriggerAtMs in 0 until cooldownMs)) {
                                    true
                                } else {
                                    hasTriggered = true
                                    lastTriggerAtMs = now
                                    false
                                }
                            }
                            if (!withinCooldown) {
                                _detections.tryEmit(
                                    WakeWordDetectionEvent(
                                        phrase = phrase,
                                        trailingCommand = "",
                                        confidence = activeConfig.confidenceThreshold,
                                        timestampMillis = now,
                                        source = engineName
                                    )
                                )
                            }
                        }
                    }
                } else if (read < 0) {
                    if (captureRunning.get()) {
                        VoiceDiagnostics.record(
                            VoiceComponent.KWS_DETECTOR,
                            VoiceDiagnosticEvent.ENGINE_ERROR,
                            state = "ERROR",
                            detailCode = "pcm_read_$read"
                        )
                        _state.value = WakeWordDetectorState.Error(
                            message = "Microphone read error ($read).",
                            recoverable = true
                        )
                    }
                    break
                }
            }
        } catch (se: SecurityException) {
            if (captureRunning.get()) {
                VoiceDiagnostics.record(
                    VoiceComponent.KWS_DETECTOR,
                    VoiceDiagnosticEvent.PERMISSION_REVOKED,
                    state = "ERROR",
                    detailCode = "security_exception"
                )
                _state.value = WakeWordDetectorState.Error(
                    message = se.message ?: "Microphone permission revoked.",
                    recoverable = false
                )
            }
        } catch (t: Throwable) {
            if (captureRunning.get()) {
                VoiceDiagnostics.record(
                    VoiceComponent.KWS_DETECTOR,
                    VoiceDiagnosticEvent.ENGINE_ERROR,
                    state = "ERROR",
                    detailCode = t.javaClass.simpleName
                )
                _state.value = WakeWordDetectorState.Error(
                    message = t.message ?: "Local wake-word processing error.",
                    recoverable = true
                )
            }
        } finally {
            captureRunning.set(false)
            runCatching { source.stop() }
            runCatching { source.release() }
            synchronized(lock) {
                if (audioSource === source) {
                    audioSource = null
                }
            }
        }
    }

    override fun pause(reason: String) {
        stopCaptureInternal()
        synchronized(lock) {
            if (!released && initialized) {
                _state.value = WakeWordDetectorState.Paused(reason)
                VoiceDiagnostics.record(
                    VoiceComponent.KWS_DETECTOR,
                    VoiceDiagnosticEvent.PAUSED,
                    state = "PAUSED",
                    detailCode = engineName
                )
            }
        }
    }

    override fun resume(): Result<Unit> = start()

    override fun stop() {
        stopCaptureInternal()
        synchronized(lock) {
            if (!released && _state.value !is WakeWordDetectorState.Unavailable) {
                _state.value = WakeWordDetectorState.Stopped
                VoiceDiagnostics.record(
                    VoiceComponent.KWS_DETECTOR,
                    VoiceDiagnosticEvent.STOPPED,
                    state = "STOPPED",
                    detailCode = engineName
                )
            }
        }
    }

    override fun release() {
        stopCaptureInternal()
        synchronized(lock) {
            released = true
            initialized = false
            validatedFiles = null
            synchronized(bridgeLock) { runCatching { bridge.release() } }
            _state.value = WakeWordDetectorState.Stopped
            VoiceDiagnostics.record(
                VoiceComponent.KWS_DETECTOR,
                VoiceDiagnosticEvent.RELEASED,
                state = "STOPPED",
                detailCode = engineName
            )
        }
    }

    private fun stopCaptureInternal() {
        captureRunning.set(false)
        val source: WakeWordAudioSource?
        val worker: Thread?
        synchronized(lock) {
            source = audioSource
            audioSource = null
            worker = captureThread
            captureThread = null
        }
        runCatching { source?.stop() }
        worker?.interrupt()
        if (worker != null && worker !== Thread.currentThread()) {
            runCatching { worker.join(500L) }
        }
        runCatching { source?.release() }
    }

    companion object {
        const val MODEL_DIR_NAME = "sherpa_onnx_kws"
        const val REQUIRED_AAR_COORDINATE =
            "com.github.k2-fsa:sherpa-onnx (JitPack / official GitHub Release AAR, Apache-2.0, minSdk 21+, arm64-v8a)"
        const val RECOMMENDED_MODEL_ID =
            "sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01 (Apache-2.0, ~3.3M params)"
        private const val DEFAULT_FRAME_SAMPLES = 1_600 // 100 ms @ 16 kHz

        /**
         * Raw keyword definitions to convert via `sherpa-onnx-cli text2token --tokens-type bpe`
         * against the model's `tokens.txt` and `bpe.model`. Note that short acronyms (`PDA`/`PD`)
         * carry elevated false-positive risk without higher per-keyword thresholds.
         */
        val RECOMMENDED_RAW_KEYWORDS: List<String> = listOf(
            "@hello_pda :1.0 #0.25",
            "@hey_pda :1.0 #0.25",
            "@hi_pda :1.0 #0.25",
            "@pda :1.5 #0.40",
            "@pd :1.8 #0.50"
        )

        fun defaultModelDirectory(context: Context): File =
            File(context.applicationContext.filesDir, MODEL_DIR_NAME)

        internal fun mapKeywordToPhrase(rawKeyword: String): WakeWordPhrase? {
            val normalized = rawKeyword
                .trim()
                .removePrefix("@")
                .substringBefore(':')
                .substringBefore('#')
                .replace('_', ' ')
                .replace(Regex("\\s+"), " ")
                .trim()
                .lowercase(Locale.ROOT)
            return when (normalized) {
                "hello pda" -> WakeWordPhrase.HELLO_PDA
                "hey pda" -> WakeWordPhrase.HEY_PDA
                "hi pda" -> WakeWordPhrase.HI_PDA
                "pda" -> WakeWordPhrase.PDA
                "pd" -> WakeWordPhrase.PD
                else -> null
            }
        }
    }
}
