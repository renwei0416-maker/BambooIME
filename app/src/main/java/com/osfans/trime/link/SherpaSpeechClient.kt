/*
 * SPDX-FileCopyrightText: 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.link

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.k2fsa.sherpa.onnx.QnnConfig
import com.osfans.trime.R
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.stats.InputStatsRepository
import com.osfans.trime.data.stats.InputStatsVoiceSource
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.actions.bamboo.VoiceAi
import com.osfans.trime.actions.bamboo.VoiceComposing
import com.osfans.trime.util.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.osfans.trime.util.memory.IdleReclaimer
import com.osfans.trime.util.memory.MemoryProbe
import com.osfans.trime.data.prefs.MemoryPrefs
import timber.log.Timber
import java.lang.ref.WeakReference
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration.Companion.milliseconds

object SherpaSpeechClient {
    @Volatile
    var onHoldingChanged: ((Boolean) -> Unit)? = null

    private val recognizerRef = AtomicReference<OnlineRecognizer?>(null)
    private val currentStreamRef = AtomicReference<OnlineStream?>(null)

    private data class EngineConfig(
        val sensitivity: Int,
        val backend: VoiceBackend,
    )

    @Volatile
    private var lastEngineConfig: EngineConfig? = null

    @Volatile
    private var engineWasReloaded = false

    private val isHolding = AtomicBoolean(false)

    /** 每次按住 +1；用于拒绝上一轮还在收尾的协程写预览/提交/释放新会话的流。 */
    private val sessionSeq = java.util.concurrent.atomic.AtomicInteger(0)

    /** 当前这一轮语音在 VoiceComposing 里的会话令牌。 */
    @Volatile
    private var previewToken: Int = 0

    private var audioJob: Job? = null
    private var audioRecord: AudioRecord? = null

    @Volatile
    private var serviceRef: WeakReference<TrimeInputMethodService>? = null
    private val initLock = Any()
    private val audioLock = Any()
    private var isFirstInit = true

    private const val SAMPLE_RATE = 16000
    private const val NOISE_THRESHOLD = 0.02f
    private const val PARTIAL_EMIT_MIN_INTERVAL_MS = 120L
    private const val CPU_NUM_THREADS = 2

    @Volatile
    private var lastEmitUptimeMs: Long = 0L

    @Volatile
    private var lastEmittedText: String? = null

    @Volatile
    private var lastRawText: String? = null

    @Volatile
    private var cpuFallbackNotified = false

    /**
     * Eagerly initialize the engine right after a model download/import so QNN
     * context binaries are generated (and the original .so model libs removed) or
     * the CPU model is validated. Best-effort: returns false (and keeps the model)
     * when the engine cannot be initialized — an active holding session, a missing
     * model for the selected backend, or an unsupported device. The lazy init on
     * next use will retry.
     */
    suspend fun initializeAfterInstall(): Boolean {
        if (isHolding.get()) return false
        synchronized(initLock) {
            try {
                recognizerRef.getAndSet(null)?.release()
            } catch (_: Throwable) {}
            lastEngineConfig = null
            engineWasReloaded = false
        }
        return withContext(Dispatchers.IO) {
            if (!VoiceModelManager.checkModelFiles()) return@withContext false
            if (!VoiceNativeManager.loadNativeLibs()) return@withContext false
            initEngineIfNeeded()
        }
    }

    private fun initEngineIfNeeded(): Boolean {
        synchronized(initLock) {
            val preferred = VoiceBackendSelector.preferred()
            val modelFiles = VoiceModelManager.resolveActiveModelFiles()

            val sensitivity = readEngineConfig().sensitivity
            val desiredConfig = EngineConfig(sensitivity, modelFiles?.backend ?: preferred)

            if (recognizerRef.get() != null && desiredConfig == lastEngineConfig) return true

            if (recognizerRef.get() != null) {
                Timber.i("Engine config changed ($lastEngineConfig -> $desiredConfig), releasing old recognizer")
                try {
                    recognizerRef.getAndSet(null)?.release()
                } catch (_: Throwable) {}
                engineWasReloaded = true
            }

            if (modelFiles == null) {
                Timber.e("Sherpa init aborted: no usable voice model for backend=$preferred")
                engineWasReloaded = false
                return false
            }

            return try {
                var voiceMb = 0
                val app = serviceRef?.get()?.applicationContext
                if (app == null) {
                    when (modelFiles.backend) {
                        VoiceBackend.QNN -> initQnnEngine(modelFiles, sensitivity)
                        VoiceBackend.CPU -> initCpuEngine(modelFiles, sensitivity)
                    }
                } else {
                    voiceMb =
                        MemoryProbe.measureDeltaMb(app) {
                            when (modelFiles.backend) {
                                VoiceBackend.QNN -> initQnnEngine(modelFiles, sensitivity)
                                VoiceBackend.CPU -> initCpuEngine(modelFiles, sensitivity)
                            }
                        }
                    MemoryPrefs.setMeasuredMb("voice", voiceMb)
                }
                lastEngineConfig = desiredConfig
                Timber.i("Sherpa-onnx online ASR engine initialized (variant=${modelFiles.backend})")
                true
            } catch (e: Throwable) {
                engineWasReloaded = false
                Timber.e(e, "Sherpa engine init crashed (variant=${modelFiles.backend})")
                if (modelFiles.backend == VoiceBackend.QNN) {
                    VoiceBackendSelector.markQnnBroken(e)
                    val cpuFiles = VoiceModelManager.resolveModelFiles(VoiceBackend.CPU)
                    if (cpuFiles != null) {
                        try {
                            initCpuEngine(cpuFiles, sensitivity)
                            lastEngineConfig = EngineConfig(sensitivity, VoiceBackend.CPU)
                            Timber.i("Sherpa-onnx online ASR engine initialized (variant=CPU fallback)")
                            return true
                        } catch (cpuError: Throwable) {
                            Timber.e(cpuError, "CPU fallback engine init crashed")
                        }
                    } else {
                        Timber.w("QNN init failed and no CPU model is installed")
                    }
                }
                false
            }
        }
    }

    private fun initQnnEngine(
        modelFiles: VoiceModelManager.ModelFiles,
        sensitivity: Int,
    ) {
        val transducerConfig =
            OnlineTransducerModelConfig(
                encoder = modelFiles.encoder.absolutePath,
                decoder = modelFiles.decoder.absolutePath,
                joiner = modelFiles.joiner.absolutePath,
                qnnConfig = QnnConfig(
                    backendLib = "libQnnHtp.so",
                    systemLib = "libQnnSystem.so",
                    contextBinary = modelFiles.qnnContextBinary,
                ),
            )

        val modelConfig =
            OnlineModelConfig(
                transducer = transducerConfig,
                tokens = modelFiles.tokens.absolutePath,
                numThreads = 1,
                provider = "qnn",
                modelType = "zipformer",
                debug = false,
                modelingUnit = "",
                bpeVocab = "",
            )

        val config =
            OnlineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
                modelConfig = modelConfig,
                decodingMethod = "greedy_search",
                maxActivePaths = sensitivity,
                enableEndpoint = false,
            )

        val encoderPath = modelFiles.encoder.absolutePath
        val binReadyBefore = VoiceModelManager.hasContextBinaries()
        Timber.i("Creating OnlineRecognizer: encoder=$encoderPath, variant=qnn-lib")
        recognizerRef.set(OnlineRecognizer(null, config))

        val binReadyNow = VoiceModelManager.hasContextBinaries()
        if (binReadyNow && !binReadyBefore) {
            // Context binaries were just generated from the .so model libs this
            // run. The recognizer still holds the .so via dlopen, which keeps the
            // files busy until process exit — release it first, delete the .so,
            // then recreate the recognizer from the context binaries (fast path).
            try {
                recognizerRef.getAndSet(null)?.release()
            } catch (_: Throwable) {}
            if (VoiceModelManager.deleteModelLibsIfContextBinaryReady()) {
                Timber.i("QNN context binaries ready; removed original model libs (.so)")
            }
            recognizerRef.set(OnlineRecognizer(null, config))
        } else if (binReadyBefore) {
            // Recognizer loaded straight from the context binaries, so the .so
            // model libs are not held by this process — delete them right away.
            if (VoiceModelManager.deleteModelLibsIfContextBinaryReady()) {
                Timber.i("Removed original model libs (.so) after engine init")
            }
        }
    }

    private fun initCpuEngine(
        modelFiles: VoiceModelManager.ModelFiles,
        sensitivity: Int,
    ) {
        val modelConfig =
            OnlineModelConfig(
                transducer = OnlineTransducerModelConfig(
                    encoder = modelFiles.encoder.absolutePath,
                    decoder = modelFiles.decoder.absolutePath,
                    joiner = modelFiles.joiner.absolutePath,
                ),
                tokens = modelFiles.tokens.absolutePath,
                numThreads = CPU_NUM_THREADS,
                provider = "cpu",
                modelType = "zipformer2",
                debug = false,
                modelingUnit = "",
                bpeVocab = "",
            )

        val config =
            OnlineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
                modelConfig = modelConfig,
                decodingMethod = "greedy_search",
                maxActivePaths = sensitivity,
                enableEndpoint = false,
            )

        Timber.i("Creating OnlineRecognizer: encoder=${modelFiles.encoder.absolutePath}, variant=cpu")
        recognizerRef.set(OnlineRecognizer(null, config))
    }

    fun startHoldSession(service: TrimeInputMethodService) {
        if (!isHolding.compareAndSet(false, true)) return
        IdleReclaimer.touch("voice")
        invokeHoldingChanged(true)

        serviceRef = WeakReference(service)
        lastEmitUptimeMs = 0L
        lastEmittedText = null
        lastRawText = null

        // 新会话开始：旧会话立即作废并取消，避免两轮协程共享 currentStreamRef/serviceRef。
        val mySession = sessionSeq.incrementAndGet()
        val myToken = VoiceComposing.beginSession()
        previewToken = myToken
        VoiceOverlayUiBridge.bindSession(myToken)
        val previousJob = audioJob
        audioJob = null
        previousJob?.cancel()

        if (!VoiceModelManager.checkModelFiles()) {
            service.toast(service.getString(R.string.voice_model_not_initialized))
            VoiceOverlayUiBridge.done(myToken)
            resetStateDirectly(myToken)
            return
        }

        service.lifecycleScope.launch {
            val initWasFirst = isFirstInit
            val currentSensitivity = readEngineConfig().sensitivity

            if (lastEngineConfig != null && currentSensitivity != lastEngineConfig?.sensitivity) {
                service.toast(service.getString(R.string.voice_engine_reloading))
            }

            val startTime = System.currentTimeMillis()
            val initSuccess = withContext(Dispatchers.IO) {
                VoiceNativeManager.loadNativeLibs()
                initEngineIfNeeded()
            }
            val elapsed = System.currentTimeMillis() - startTime

            if (initSuccess && initWasFirst) {
                isFirstInit = false
                service.toast(service.getString(R.string.voice_engine_loaded, elapsed))
            }

            if (initSuccess && engineWasReloaded) {
                engineWasReloaded = false
                service.toast(service.getString(R.string.voice_engine_reloaded, elapsed))
            }

            if (initSuccess &&
                lastEngineConfig?.backend == VoiceBackend.CPU &&
                VoiceBackendSelector.isQnnBroken() &&
                !cpuFallbackNotified
            ) {
                cpuFallbackNotified = true
                service.toast(service.getString(R.string.voice_qnn_fallback_cpu_toast))
            }

            if (mySession != sessionSeq.get()) return@launch
            if (initSuccess) {
                val engine = recognizerRef.get()
                if (isHolding.get() && engine != null) {
                    try {
                        synchronized(audioLock) {
                            val newStream = engine.createStream()
                            currentStreamRef.set(newStream)
                        }
                        startAudioStreaming(service, mySession, myToken)
                    } catch (t: Throwable) {
                        Timber.e(t, "Failed to create inference stream")
                        cancelSession(myToken)
                    }
                }
            } else {
                service.toast(service.getString(R.string.voice_engine_init_failed))
                cancelSession(myToken)
            }
        }
    }

    fun stopHoldSession() {
        if (!isHolding.compareAndSet(true, false)) return
        invokeHoldingChanged(false)
        // 保留时长从「这次用完」开始算，而不是从引擎加载那一刻算。
        IdleReclaimer.touch("voice")
        val job = audioJob
        audioJob = null
        if (job == null) {
            val token = previewToken
            serviceRef?.get()?.let { svc ->
                VoiceComposing.endSession(token, svc.currentInputConnection)
            }
            VoiceOverlayUiBridge.done(token)
            clearServiceRef()
        }
    }

    fun forceStop() {
        val wasHolding = isHolding.compareAndSet(true, false)
        if (!wasHolding) return
        invokeHoldingChanged(false)
        IdleReclaimer.touch("voice")
        sessionSeq.incrementAndGet()
        val token = previewToken
        previewToken = 0
        serviceRef?.get()?.let { svc ->
            runCatching { VoiceComposing.endSession(token, svc.currentInputConnection) }
        }
        VoiceOverlayUiBridge.done(token)
        audioJob?.cancel()
        audioJob = null
        clearServiceRef()
    }

    /** 引擎是否还在内存里（与「正在按住说话」无关，用来显示持有状态）。 */
    fun isEngineLoaded(): Boolean = recognizerRef.get() != null

    /** Release the cached recognizer so the next session re-initializes the engine. */
    fun resetEngine() {
        releaseEngine(resetQnnState = true)
    }

    /**
     * Release the cached recognizer under memory pressure without re-enabling QNN
     * if it was already known to be broken.
     */
    fun releaseEngineForMemoryPressure() {
        releaseEngine(resetQnnState = false)
    }

    private fun releaseEngine(resetQnnState: Boolean) {
        synchronized(initLock) {
            try {
                recognizerRef.getAndSet(null)?.release()
            } catch (_: Throwable) {}
            lastEngineConfig = null
            engineWasReloaded = false
            cpuFallbackNotified = false
            if (resetQnnState) {
                VoiceBackendSelector.reset()
            }
        }
    }

    private fun startAudioStreaming(
        service: TrimeInputMethodService,
        mySession: Int,
        myToken: Int,
    ) {
        if (
            ContextCompat.checkSelfPermission(
                service,
                Manifest.permission.RECORD_AUDIO,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            val intent =
                Intent(service, MicPermissionActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            runCatching { service.startActivity(intent) }
            VoiceOverlayUiBridge.done(myToken)
            resetStateDirectly(myToken)
            return
        }

        audioJob =
            service.lifecycleScope.launch(Dispatchers.IO) {
                var rec: AudioRecord? = null
                try {
                    val ch = AudioFormat.CHANNEL_IN_MONO
                    val fmt = AudioFormat.ENCODING_PCM_16BIT
                    val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, ch, fmt)

                    val chunkMs = AppPrefs.defaultInstance().voiceInput.voiceChunkSize.getValue().ms
                    val chunkSamples = SAMPLE_RATE * chunkMs / 1000
                    val chunkBytes = chunkSamples * 2

                    val bufSize = minBuf.coerceAtLeast(chunkBytes * 2)

                    rec =
                        listOf(
                            MediaRecorder.AudioSource.MIC,
                            MediaRecorder.AudioSource.VOICE_RECOGNITION,
                        ).firstNotNullOfOrNull { source ->
                            runCatching {
                                AudioRecord(source, SAMPLE_RATE, ch, fmt, bufSize)
                            }.getOrNull()?.takeIf { it.state == AudioRecord.STATE_INITIALIZED }
                        }
                    if (rec == null) {
                        Timber.e("Failed to create AudioRecord instance")
                        return@launch
                    }

                    audioRecord = rec
                    rec.startRecording()

                    val chunk = ByteArray(chunkBytes)
                    var notifiedRecordingStarted = false

                    var loopCounter = 0L

                    while (isActive && isHolding.get() && mySession == sessionSeq.get() && rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        val n =
                            try {
                                rec.read(chunk, 0, chunk.size)
                            } catch (_: Throwable) {
                                -1
                            }
                        if (n < 0) break
                        if (n == 0) {
                            delay(10.milliseconds)
                            continue
                        }

                        if (!notifiedRecordingStarted) {
                            notifiedRecordingStarted = true
                            withContext(Dispatchers.Main) {
                                VoiceOverlayUiBridge.recordingStarted(myToken)
                            }
                        }

                        val sampleCount = n / 2
                        val shortChunk = ShortArray(sampleCount)
                        ByteBuffer.wrap(chunk, 0, n)
                            .order(ByteOrder.LITTLE_ENDIAN)
                            .asShortBuffer()
                            .get(shortChunk)

                        val amp = calculateAmplitude(chunk, n)
                        val isCurrentFrameSpeech = amp >= NOISE_THRESHOLD
                        val floatChunk = FloatArray(sampleCount)

                        for (i in 0 until sampleCount) {
                            floatChunk[i] = shortChunk[i] / 32768.0f
                        }

                        var rawText: String? = null

                        synchronized(audioLock) {
                            val engine = recognizerRef.get()
                            val stream = currentStreamRef.get()

                            if (engine != null && stream != null) {
                                stream.acceptWaveform(floatChunk, SAMPLE_RATE)

                                var loops = 0
                                while (engine.isReady(stream) && loops < 64) {
                                    engine.decode(stream)
                                    loops++
                                }

                                val resultObj = engine.getResult(stream)
                                if (resultObj.text.isNotBlank()) {
                                    rawText = resultObj.text
                                }
                            }
                        }

                        if (!rawText.isNullOrBlank() && rawText != lastRawText) {
                            lastRawText = rawText
                            val now = SystemClock.uptimeMillis()
                            if ((now - lastEmitUptimeMs) >= PARTIAL_EMIT_MIN_INTERVAL_MS) {
                                val normalized = normalizeCjkSpacing(rawText)
                                if (normalized.isNotEmpty() && normalized != lastEmittedText) {
                                    lastEmittedText = normalized
                                    lastEmitUptimeMs = now
                                    withContext(Dispatchers.Main) {
                                        if (isHolding.get() && mySession == sessionSeq.get()) {
                                            serviceRef?.get()?.let { svc ->
                                                VoiceComposing.writePreview(
                                                    myToken,
                                                    svc.currentInputConnection,
                                                    normalized,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        withContext(Dispatchers.Main) {
                            VoiceOverlayUiBridge.amplitude(myToken, amp)
                        }
                        loopCounter++

                        delay(5.milliseconds)
                    }

                    var finalText: String? = null

                    synchronized(audioLock) {
                        val engine = recognizerRef.get()
                        val stream = currentStreamRef.get()

                        if (engine != null && stream != null) {
                            try {
                                val tailSamples = ((SAMPLE_RATE * chunkMs / 1000)).coerceAtLeast(1)
                                val tail = FloatArray(tailSamples)
                                stream.acceptWaveform(tail, SAMPLE_RATE)
                                stream.inputFinished()

                                val startUptimeMs = SystemClock.uptimeMillis()
                                val maxUptimeMs = startUptimeMs + 2500L
                                var loops = 0
                                while (loops < 512 && SystemClock.uptimeMillis() < maxUptimeMs) {
                                    if (!engine.isReady(stream)) break
                                    engine.decode(stream)
                                    loops++
                                }

                                val finalResult = engine.getResult(stream)
                                if (finalResult.text.isNotBlank()) {
                                    finalText = normalizeCjkSpacing(finalResult.text)
                                }
                            } catch (e: Throwable) {
                                Timber.e(e, "Final decode failed")
                            }
                        }
                    }

                    val final = finalText
                    val stillCurrent = mySession == sessionSeq.get() && VoiceComposing.isActive(myToken)
                    if (stillCurrent && !final.isNullOrBlank()) {
                        InputStatsRepository.recordVoice(final, InputStatsVoiceSource.BUILTIN)
                    }
                    withContext(Dispatchers.Main) {
                        val svc = serviceRef?.get()
                        if (stillCurrent && !final.isNullOrBlank()) {
                            // 上屏与「要不要发给 AI」都交给 VoiceAi 收口，
                            // 这里不再自己 setComposingText。
                            svc?.let { VoiceAi.handleFinal(it, final, myToken) }
                        } else {
                            svc?.let { VoiceComposing.endSession(myToken, it.currentInputConnection) }
                        }
                        VoiceOverlayUiBridge.done(myToken)
                        if (mySession == sessionSeq.get()) {
                            clearServiceRef()
                        }
                    }
                } catch (t: Throwable) {
                    if (t is CancellationException) {
                        withContext(Dispatchers.Main) {
                            serviceRef?.get()?.let { VoiceComposing.endSession(myToken, it.currentInputConnection) }
                            VoiceOverlayUiBridge.done(myToken)
                        }
                    } else {
                        Timber.e(t, "Audio recording / inference failed")
                        withContext(Dispatchers.Main) {
                            serviceRef?.get()?.let {
                                VoiceComposing.endSession(myToken, it.currentInputConnection)
                                if (mySession == sessionSeq.get()) {
                                    service.toast(it.getString(R.string.asrkb_err_audio_record_failed))
                                }
                            }
                            VoiceOverlayUiBridge.done(myToken)
                        }
                    }
                } finally {
                    try {
                        rec?.stop()
                        rec?.release()
                    } catch (_: Throwable) {}
                    if (audioRecord == rec) {
                        audioRecord = null
                    }
                    if (mySession == sessionSeq.get()) {
                        synchronized(audioLock) {
                            try {
                                currentStreamRef.getAndSet(null)?.release()
                            } catch (_: Throwable) {}
                        }
                    }
                }
            }
    }

    fun isHolding(): Boolean = isHolding.get()

    private fun readEngineConfig(): EngineConfig {
        val prefs = AppPrefs.defaultInstance().voiceInput
        return EngineConfig(
            sensitivity = prefs.voiceSensitivity.getValue()
                .coerceIn(1, 10),
            backend = VoiceBackendSelector.preferred(),
        )
    }

    private fun cancelSession(token: Int) {
        isHolding.set(false)
        sessionSeq.incrementAndGet()
        audioJob?.cancel()
        audioJob = null
        VoiceOverlayUiBridge.done(token)
        resetStateDirectly(token)
    }

    private fun resetStateDirectly(token: Int = previewToken) {
        isHolding.set(false)
        invokeHoldingChanged(false)
        synchronized(audioLock) {
            try {
                currentStreamRef.getAndSet(null)?.release()
            } catch (_: Throwable) {}
        }
        serviceRef?.get()?.let { VoiceComposing.endSession(token, it.currentInputConnection) }
        clearServiceRef()
    }

    private fun invokeHoldingChanged(holding: Boolean) {
        val listener = onHoldingChanged ?: return
        runCatching { listener.invoke(holding) }
            .onFailure { Timber.w(it, "onHoldingChanged failed") }
    }

    private fun clearServiceRef() {
        serviceRef?.clear()
        serviceRef = null
    }

    private fun normalizeCjkSpacing(text: String): String {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return trimmed
        val chars = trimmed.toCharArray()
        val out = StringBuilder(trimmed.length)
        var i = 0
        while (i < chars.size) {
            val ch = chars[i]
            if (ch.isWhitespace()) {
                val prev = out.lastOrNull()
                var j = i + 1
                while (j < chars.size && chars[j].isWhitespace()) {
                    j++
                }
                val next = chars.getOrNull(j)
                val dropCjkSpace = prev != null &&
                    next != null &&
                    isCjkOrCjkPunct(prev) &&
                    isCjkOrCjkPunct(next)
                val dropBeforeAsciiPunct = next != null &&
                    next in ".,!?;:%)]}"
                if (!dropCjkSpace && !dropBeforeAsciiPunct) {
                    var k = i
                    while (k < j) {
                        out.append(chars[k])
                        k++
                    }
                }
                i = j
                continue
            }
            out.append(ch)
            i++
        }
        return out.toString()
    }

    private fun isCjkOrCjkPunct(ch: Char): Boolean = ch in '\u3400'..'\u4DBF' ||
        ch in '\u4E00'..'\u9FFF' ||
        ch in '\uF900'..'\uFAFF' ||
        ch in '！'..'～' ||
        ch in '\u3000'..'\u303F' ||
        ch in '\uFF00'..'\uFFEF' ||
        ch in '\uFE30'..'\uFE4F'

    private fun calculateAmplitude(buffer: ByteArray, size: Int): Float {
        var max = 0
        for (i in 0 until size step 2) {
            if (i + 1 >= size) break
            val sample = (buffer[i + 1].toInt() shl 8) or (buffer[i].toInt() and 0xFF)
            val absSample = kotlin.math.abs(sample)
            if (absSample > max) max = absSample
        }
        return max.toFloat() / 32768f
    }
}
