/*
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.osfans.trime.link

import android.content.Context
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineParaformerModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflinePunctuation
import com.k2fsa.sherpa.onnx.OfflinePunctuationConfig
import com.k2fsa.sherpa.onnx.OfflinePunctuationModelConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import java.io.File
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.OfflineStream
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.infer.SherpaModelPack
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock

/**
 * 「其它多模型」语音方案的离线识别器（Paraformer / SenseVoice / X-ASR）。
 *
 * 只管一件事：**一段 16 kHz 单声道 PCM16 → 文本**。
 * 采集、分段、上屏、日志、回退记账都由 [WxSpeechClient] 的统一管路负责，
 * 这样三种语音方案的输出行为完全一致（同一处 [com.osfans.trime.actions.VoiceAi.handleFinal]）。
 *
 * 模型包由 [SherpaModelPack] 管理（`filesDir/sherpa-models/<id>/`），
 * 具体用哪个模型看设置里的「中文识别模型」——选了哪个就用哪个识别，没有二次复核/定稿。
 *
 * 两个引擎槽位：
 *  * `recognizer` 识别引擎（分段解码、预览）；
 *  * `punctuator` 标点模型（独立、懒加载，与识别引擎无关）。
 *
 * **串行化**：sherpa 的 `OfflineRecognizer` 不是线程安全的，而预览解、分段解、
 * `release()` 可能来自不同线程。过去 `decode()` 没有锁，解码过程中
 * [release] 把 native 句柄放掉就是 use-after-free（键盘进程整个消失的主因）。
 * 现在所有引擎操作都在 [lock] 下串行；[release] 用 `tryLock`，拿不到锁就记一笔
 * 「待释放」，由正在解码的线程收尾时补放——既不会 UAF，也不让主线程等 native。
 */
object MultiModelRecognizer {
    const val SAMPLE_RATE = 16_000

    /** SenseVoice 的语言标记；`auto` 让它自己判中英日韩粤。 */
    private const val SENSE_VOICE_LANGUAGE = "auto"

    /** X-ASR 是 transducer + bpe，文件名写死在这里，缺一个就当作没装全。 */
    private const val XASR_ENCODER = "encoder-epoch-99-avg-1.int8.onnx"
    private const val XASR_DECODER = "decoder-epoch-99-avg-1.onnx"
    private const val XASR_JOINER = "joiner-epoch-99-avg-1.int8.onnx"
    private const val XASR_BPE = "bpe.model"

    /** 所有引擎操作共用的锁（解码 / 加载 / 释放互斥）。 */
    private val lock = ReentrantLock()

    /** 解码期间收到过释放请求：解码线程收尾时补放。 */
    private val releasePending = AtomicBoolean(false)

    @Volatile
    private var recognizer: OfflineRecognizer? = null

    @Volatile
    private var loadedSpecId: String? = null

    /** 正在解码的线程数；空闲释放器据此不当「闲置」处理。 */
    private val decodingThreads = AtomicInteger(0)

    /** 标点模型（懒加载，独立于识别器；未安装时为 null）。 */
    private var punctuator: OfflinePunctuation? = null

    @Volatile
    private var punctLoaded = false

    /** 当前设置选中、且已经装好的模型；没装返回 null。 */
    fun currentSpec(context: Context): SherpaModelPack.Spec? {
        val spec = when (AppPrefs.defaultInstance().voiceInput.multiModelZh.getValue()) {
            AppPrefs.VoiceInput.MultiModelZH.SENSE_VOICE -> SherpaModelPack.SENSE_VOICE
            AppPrefs.VoiceInput.MultiModelZH.X_ASR -> SherpaModelPack.X_ASR
            else -> SherpaModelPack.PARAFORMER
        }
        return if (SherpaModelPack.isInstalled(context, spec.id)) spec else null
    }

    fun isReady(context: Context): Boolean = currentSpec(context) != null

    /** 推理会话是否已经建好（释放后为 false；与 [isReady] 的「模型是否装好」区分）。 */
    fun isLoaded(): Boolean = recognizer != null || punctuator != null

    /** 是否正在解码；空闲释放器必须避开。 */
    fun isBusy(): Boolean = decodingThreads.get() > 0

    /**
     * 确保识别引擎就绪；模型包没装或加载失败返回 false。
     * 换模型（设置里改了识别模型）时会自动重建。
     */
    fun ensure(context: Context): Boolean = locked {
        val spec = currentSpec(context) ?: return@locked false
        if (recognizer != null && loadedSpecId == spec.id) return@locked true
        releaseMain()
        val created = build(context, spec) ?: return@locked false
        recognizer = created
        loadedSpecId = spec.id
        true
    }

    /** 释放全部会话。正在解码时改为「解码结束后补放」，绝不让调用线程等 native。 */
    fun release() {
        if (!lock.tryLock()) {
            releasePending.set(true)
            return
        }
        try {
            releaseLocked()
        } finally {
            lock.unlock()
        }
    }

    /**
     * 给整句补标点。标点模型未安装 / 出错时返回 null（调用方退回「只保留」）。
     * CT-Transformer 是字符级分词，只需要 model.int8.onnx。
     */
    fun punctuate(context: Context, text: String): String? = locked {
        val body = text.trim()
        if (body.isEmpty()) return@locked null
        val dir = SherpaModelPack.installedDir(context, SherpaModelPack.PUNCT_ZH_EN.id)
            ?: return@locked null
        if (!punctLoaded) {
            val model = File(dir, SherpaModelPack.PUNCT_ZH_EN.primaryFile)
            if (!model.isFile) return@locked null
            val config = OfflinePunctuationConfig(
                model = OfflinePunctuationModelConfig(
                    ctTransformer = model.absolutePath,
                    numThreads = 1,
                    provider = "cpu",
                ),
            )
            val created = runCatching { OfflinePunctuation(null, config) }.getOrNull()
                ?: return@locked null
            punctuator = created
            punctLoaded = true
        }
        val engine = punctuator ?: return@locked null
        runCatching { engine.addPunctuation(body) }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    /** 一段完整语音 → 文本；失败或无模型时返回空串（调用方按「这段没结果」处理）。 */
    fun decode(segment: ShortArray): String = locked {
        decodingThreads.incrementAndGet()
        try {
            val engine = recognizer ?: return@locked ""
            decodeWith(engine, segment)
        } finally {
            decodingThreads.decrementAndGet()
        }
    }

    // ------------------------------------------------------------- 内部

    /**
     * 持锁执行；退出时如果解码期间有人请求过释放，就地补放。
     * 所有触碰 native 引擎的入口都必须走这里。
     */
    private inline fun <T> locked(block: () -> T): T {
        lock.lock()
        try {
            return block()
        } finally {
            lock.unlock()
            drainPendingRelease()
        }
    }

    private fun drainPendingRelease() {
        if (!releasePending.compareAndSet(true, false)) return
        if (!lock.tryLock()) {
            // 又有别的线程在解码了：留到它收尾时再放。
            releasePending.set(true)
            return
        }
        try {
            releaseLocked()
        } finally {
            lock.unlock()
        }
    }

    /** 调用方必须持锁。 */
    private fun releaseLocked() {
        runCatching { punctuator?.release() }
        punctuator = null
        punctLoaded = false
        releaseMain()
    }

    /** 按型号建一个 native 会话；文件不全 / 加载失败返回 null。 */
    private fun build(context: Context, spec: SherpaModelPack.Spec): OfflineRecognizer? {
        val dir = SherpaModelPack.installedDir(context, spec.id) ?: return null
        val tokens = File(dir, "tokens.txt")
        if (!tokens.isFile) return null

        val modelConfig = when (spec.id) {
            SherpaModelPack.PARAFORMER.id -> {
                val model = File(dir, spec.primaryFile)
                if (!model.isFile) return null
                OfflineModelConfig(
                    paraformer = OfflineParaformerModelConfig(model = model.absolutePath),
                    tokens = tokens.absolutePath,
                    numThreads = 2,
                    provider = "cpu",
                    modelType = "paraformer",
                )
            }

            SherpaModelPack.SENSE_VOICE.id -> {
                val model = File(dir, spec.primaryFile)
                if (!model.isFile) return null
                OfflineModelConfig(
                    senseVoice = OfflineSenseVoiceModelConfig(
                        model = model.absolutePath,
                        language = SENSE_VOICE_LANGUAGE,
                        useInverseTextNormalization = true,
                    ),
                    tokens = tokens.absolutePath,
                    numThreads = 2,
                    provider = "cpu",
                    modelType = "sense_voice",
                )
            }

            // X-ASR：离线 transducer（bpe），文件名固定；缺一个文件就当没装全。
            SherpaModelPack.X_ASR.id -> {
                val encoder = File(dir, XASR_ENCODER)
                val decoder = File(dir, XASR_DECODER)
                val joiner = File(dir, XASR_JOINER)
                val bpe = File(dir, XASR_BPE)
                if (!encoder.isFile || !decoder.isFile || !joiner.isFile || !bpe.isFile) {
                    return null
                }
                OfflineModelConfig(
                    transducer = OfflineTransducerModelConfig(
                        encoder = encoder.absolutePath,
                        decoder = decoder.absolutePath,
                        joiner = joiner.absolutePath,
                    ),
                    tokens = tokens.absolutePath,
                    bpeVocab = bpe.absolutePath,
                    modelingUnit = "bpe",
                    numThreads = 2,
                    provider = "cpu",
                    modelType = "transducer",
                )
            }

            else -> return null
        }

        val config = OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
            modelConfig = modelConfig,
        )
        return runCatching { OfflineRecognizer(null, config) }.getOrNull()
    }

    private fun decodeWith(engine: OfflineRecognizer, segment: ShortArray): String {
        if (segment.size < SAMPLE_RATE / 5) return ""
        var stream: OfflineStream? = null
        return try {
            val samples = FloatArray(segment.size) { segment[it] / 32768.0f }
            stream = engine.createStream()
            stream.acceptWaveform(samples, SAMPLE_RATE)
            engine.decode(stream)
            engine.getResult(stream).text.trim()
        } catch (_: Throwable) {
            ""
        } finally {
            runCatching { stream?.release() }
        }
    }

    /** 调用方必须持锁。 */
    private fun releaseMain() {
        runCatching { recognizer?.release() }
        recognizer = null
        loadedSpecId = null
    }
}
