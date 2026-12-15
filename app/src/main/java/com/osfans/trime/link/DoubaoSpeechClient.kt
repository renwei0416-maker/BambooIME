/*
 * BambooIME — 豆包（火山引擎）在线语音识别客户端。
 *
 * 这是「可选」的联网引擎：音频会实时发到 openspeech.bytedance.com，用用户自己的
 * API Key 计费。默认推荐离线引擎，开关默认关闭，界面上只有三项（开关 / API Key /
 * 资源档位），协议部分与上游 Zhongzhou-Goose 的 js-voice/doubao-asr.js 一致：
 *
 *   connect（头里 X-Api-Key / X-Api-Resource-Id / X-Api-Request-Id / X-Api-Connect-Id / X-Api-Sequence: -1）
 *     -> START 帧（首帧 JSON：pcm/16k/16bit/mono，bigmodel，enable_itn/ punc，show_utterances，result_type full）
 *     -> AUDIO 帧（gzip 的裸 PCM，每块 100 ms = 3200 字节，长度必须偶数）
 *     -> FINAL 帧（松手：空负载的末包）
 *     -> 回包解码出 utterances：definite 的进定稿、最后一条不定的当草稿，
 *        草稿用 setComposingText 边说边出，松手后整段交给 [VoiceAi] 收口。
 *
 * V3 二进制帧：prefix(4 字节) + 4 字节大端「压缩后长度」+ 压缩后的负载；
 * 回包：byte0 低 4 位 = 头长 / 4，byte1 高 4 位 = 类型、低 4 位 = flags，
 * byte2 低 4 位 = 压缩（0 裸 / 1 gzip），flags bit0 = 带 4 字节序号、bit1 = 末包。
 */
package com.osfans.trime.link

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.osfans.trime.BuildConfig
import com.osfans.trime.R
import com.osfans.trime.actions.bamboo.VoiceAi
import com.osfans.trime.actions.bamboo.VoiceComposing
import com.osfans.trime.data.base.DataManager
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.util.toast
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.lang.ref.WeakReference
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import timber.log.Timber

object DoubaoSpeechClient {

    private const val ENDPOINT = "wss://openspeech.bytedance.com/api/v3/sauc/bigmodel_async"
    private const val SAMPLE_RATE = 16_000

    /** 100 ms 一块：3200 字节，偶数，豆包对奇数长度的包会直接回 55000000。 */
    private const val CHUNK_MS = 100

    private const val CONNECT_TIMEOUT_MS = 8_000L
    private const val FINAL_WAIT_MS = 5_000L
    private const val DRAFT_MIN_INTERVAL_MS = 120L
    private const val JOIN_TIMEOUT_MS = 15_000L

    private val START_PREFIX = byteArrayOf(0x11, 0x10, 0x11, 0x00)
    private val AUDIO_PREFIX = byteArrayOf(0x11, 0x20, 0x01, 0x00)
    private val FINAL_PREFIX = byteArrayOf(0x11, 0x22, 0x00, 0x00)

    /** 最近一次握手的 HTTP 状态码与响应体（只有非 101 时才记录，用来定位 401/403）。 */
    @Volatile
    private var lastHttpCode = 0

    @Volatile
    private var lastHttpBody: String? = null

    private val client by lazy {
        OkHttpClient.Builder()
            .pingInterval(20, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val response = chain.proceed(chain.request())
                // 101 的 body 是 WebSocket 数据流，不能碰；失败时把服务端原话抓下来。
                if (response.code != 101) {
                    lastHttpCode = response.code
                    lastHttpBody = runCatching { response.peekBody(4096).string() }.getOrNull()
                    dbg(
                        "handshake HTTP ${response.code}" +
                            " logid=${response.header("x-tt-logid") ?: "-"}" +
                            " body=${lastHttpBody ?: ""}",
                    )
                }
                response
            }
            .build()
    }

    // ---------------------------------------------------------------- debug

    /**
     * 写 logcat，同时追加到数据目录下的 doubao_debug.log，方便直接把文件发出来。
     *
     * 与 [com.osfans.trime.link.WxAsrLog] 保持同一道门：正式包（BAMBOO_LOG_TO_FILE=false）
     * 既不写文件也不打 logcat，避免用户目录里留下带 Key 掩码和服务端返回体的日志。
     */
    private fun dbg(message: String) {
        if (!BuildConfig.BAMBOO_LOG_TO_FILE) return
        Timber.d("doubao: %s", message)
        runCatching {
            val dir = DataManager.userDataBaseDir
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, "doubao_debug.log")
            if (file.exists() && file.length() > 256 * 1024) file.delete()
            val stamp = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date())
            file.appendText("$stamp $message\n", Charsets.UTF_8)
        }
    }

    /** 只露出 Key 的头尾和长度：能看出是不是贴断了/多了空格，又不至于把 Key 写进日志。 */
    private fun maskKey(key: String): String = when {
        key.isEmpty() -> "(空)"
        key.length <= 10 -> "len=${key.length}"
        else -> "${key.take(6)}…${key.takeLast(4)} len=${key.length}"
    }

    private val isHolding = AtomicBoolean(false)
    private val sessionId = AtomicInteger(0)

    @Volatile
    private var audioJob: Job? = null

    @Volatile
    private var audioRecord: AudioRecord? = null

    @Volatile
    private var serviceRef: WeakReference<TrimeInputMethodService>? = null

    @Volatile
    private var socket: WebSocket? = null

    /** 松手后不再往输入框刷草稿，避免定稿之后还冒出预览。 */
    @Volatile
    private var acceptDraft = false

    /** 当前这一轮语音在 VoiceComposing 里的会话令牌。 */
    @Volatile
    private var previewToken: Int = 0

    private var lastDraftAt = 0L
    private var lastDraftText = ""

    private val textLock = Any()

    /** 已定稿的句子：key = start:end（没有时间戳就用序号），value = 文本。 */
    private val definiteParts = LinkedHashMap<String, String>()
    private var liveDraft = ""

    fun isHolding(): Boolean = isHolding.get()

    /** Starts recording for one utterance. Safe to call from any thread. */
    fun startHoldSession(service: TrimeInputMethodService) {
        val prefs = AppPrefs.defaultInstance().voiceInput
        if (prefs.doubaoApiKey.getValue().isBlank()) {
            dbg("start: API Key 为空，已拦截")
            service.applicationContext.toast(R.string.doubao_api_key_missing)
            VoiceOverlayUiBridge.finishUnbound()
            return
        }
        if (!isHolding.compareAndSet(false, true)) return

        lastHttpCode = 0
        lastHttpBody = null
        dbg("start: key=${maskKey(prefs.doubaoApiKey.getValue().trim())} resource=${prefs.doubaoResourceId.getValue().resourceId}")

        serviceRef = WeakReference(service)
        acceptDraft = true
        lastDraftAt = 0L
        lastDraftText = ""
        synchronized(textLock) {
            definiteParts.clear()
            liveDraft = ""
        }

        val myId = sessionId.incrementAndGet()
        val myToken = VoiceComposing.beginSession()
        previewToken = myToken
        VoiceOverlayUiBridge.bindSession(myToken)
        val previous = audioJob
        audioJob = service.lifecycleScope.launch(Dispatchers.IO) {
            if (withTimeoutOrNull(JOIN_TIMEOUT_MS) { previous?.join() } == null) {
                previous?.cancel()
            }
            if (myId != sessionId.get()) return@launch
            runSession(service, myId, myToken)
        }
    }

    /** Button released: 停止采集，runSession 会把尾巴喂完再发末包。 */
    fun stopHoldSession() {
        if (!isHolding.getAndSet(false)) return
        acceptDraft = false
    }

    /** Hard stop (IME destroyed): drop the text as well. */
    fun forceStop() {
        isHolding.set(false)
        acceptDraft = false
        sessionId.incrementAndGet()
        val token = previewToken
        previewToken = 0
        serviceRef?.get()?.let { svc ->
            runCatching {
                if (token != 0) {
                    VoiceComposing.endSession(token, svc.currentInputConnection)
                } else {
                    VoiceComposing.cancelActive(svc.currentInputConnection)
                }
            }
        }
        VoiceOverlayUiBridge.done(token)
        runCatching { socket?.cancel() }
        socket = null
        audioRecord?.let { rec -> runCatching { rec.stop() } }
        runCatching { audioJob?.cancel() }
        audioJob = null
        clearServiceRef()
    }

    // ---------------------------------------------------------------- session

    @SuppressLint("MissingPermission")
    private suspend fun runSession(service: TrimeInputMethodService, myId: Int, myToken: Int) {
        if (ContextCompat.checkSelfPermission(service, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            withContext(Dispatchers.Main) {
                runCatching {
                    service.startActivity(
                        Intent(service, MicPermissionActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
                VoiceComposing.endSession(myToken, service.currentInputConnection)
                VoiceOverlayUiBridge.done(myToken)
            }
            if (myId == sessionId.get()) resetSession()
            return
        }

        val chunkSamples = SAMPLE_RATE * CHUNK_MS / 1000
        val chunkBytes = chunkSamples * 2

        val record = openRecord(chunkBytes)
        if (record == null) {
            withContext(Dispatchers.Main) {
                service.applicationContext.toast(R.string.doubao_connect_failed)
                VoiceComposing.endSession(myToken, service.currentInputConnection)
                VoiceOverlayUiBridge.done(myToken)
            }
            if (myId == sessionId.get()) resetSession()
            return
        }
        audioRecord = record

        val opened = CompletableDeferred<Boolean>()
        val connectError = arrayOfNulls<String>(1)
        val finalFrame = CompletableDeferred<Unit>()

        val ws = openSocket(service, opened, connectError, finalFrame, myId)
        socket = ws

        val connected = withTimeoutOrNull(CONNECT_TIMEOUT_MS) { opened.await() } ?: false
        if (!connected) {
            ws.cancel()
            socket = null
            withContext(Dispatchers.Main) {
                val detail = connectError[0]
                val msg = if (detail.isNullOrBlank()) {
                    service.getString(R.string.doubao_connect_failed)
                } else {
                    service.getString(R.string.doubao_error_fmt, detail.take(70))
                }
                dbg("toast: $msg")
                service.applicationContext.toast(msg)
                VoiceComposing.endSession(myToken, service.currentInputConnection)
                VoiceOverlayUiBridge.done(myToken)
            }
            runCatching {
                record.stop()
                record.release()
            }
            audioRecord = null
            if (myId == sessionId.get()) resetSession()
            return
        }

        ws.send(startFrame().asByteString())

        val pcm = ByteArray(chunkBytes)
        var startedOverlay = false
        var capturedSamples = 0L

        try {
            record.startRecording()
            while (currentCoroutineContext().isActive && isHolding.get() && myId == sessionId.get()) {
                val n = try {
                    record.read(pcm, 0, pcm.size)
                } catch (_: Throwable) {
                    -1
                }
                if (n < 0) break
                if (n == 0) {
                    delay(10)
                    continue
                }
                if (!startedOverlay) {
                    startedOverlay = true
                    withContext(Dispatchers.Main) {
                        VoiceOverlayUiBridge.recordingStarted(myToken)
                    }
                }
                capturedSamples += n
                // 豆包要求包长为 16 bit 整数倍：奇数时扔掉最后半个样本。
                val sendable = n - (n and 1)
                if (sendable > 0) {
                    ws.send(audioFrame(pcm, sendable).asByteString())
                }
                val amp = amplitude(pcm, sendable)
                withContext(Dispatchers.Main) {
                    VoiceOverlayUiBridge.amplitude(myToken, amp)
                }
            }

            // 松手：补一包 100 ms 静音把尾巴喂完整，再发末包。
            if (capturedSamples > 0) {
                ws.send(audioFrame(ByteArray(chunkBytes), chunkBytes).asByteString())
            }
            ws.send(endFrame().asByteString())

            withTimeoutOrNull(FINAL_WAIT_MS) { finalFrame.await() }

            val finalText = currentText().trim()
            val current = myId == sessionId.get() && VoiceComposing.isActive(myToken)
            withContext(Dispatchers.Main) {
                val svc = serviceRef?.get()
                if (current) {
                    if (finalText.isNotEmpty()) {
                        svc?.let { runCatching { VoiceAi.handleFinal(it, finalText, myToken) } }
                    } else {
                        svc?.let { VoiceComposing.endSession(myToken, it.currentInputConnection) }
                    }
                } else {
                    svc?.let { VoiceComposing.endSession(myToken, it.currentInputConnection) }
                }
                VoiceOverlayUiBridge.done(myToken)
                if (myId == sessionId.get() && previewToken == myToken) {
                    previewToken = 0
                }
            }
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            Timber.e(t, "doubao: session failed")
            withContext(Dispatchers.Main) {
                serviceRef?.get()?.let { VoiceComposing.endSession(myToken, it.currentInputConnection) }
                VoiceOverlayUiBridge.done(myToken)
            }
        } finally {
            runCatching {
                record.stop()
                record.release()
            }
            if (audioRecord == record) audioRecord = null
            runCatching { ws.close(1000, null) }
            if (socket == ws) socket = null
            if (myId == sessionId.get()) resetSession()
        }
    }

    private fun resetSession() {
        acceptDraft = false
        clearServiceRef()
        if (!isHolding.get()) audioJob = null
    }

    private fun clearServiceRef() {
        serviceRef = null
    }

    private fun openSocket(
        service: TrimeInputMethodService,
        opened: CompletableDeferred<Boolean>,
        connectError: Array<String?>,
        finalFrame: CompletableDeferred<Unit>,
        myId: Int,
    ): WebSocket {
        val prefs = AppPrefs.defaultInstance().voiceInput
        val apiKey = prefs.doubaoApiKey.getValue().trim()
        val resourceId = prefs.doubaoResourceId.getValue().resourceId

        val request = Request.Builder()
            .url(ENDPOINT)
            .header("X-Api-Key", apiKey)
            .header("X-Api-Resource-Id", resourceId)
            .header("X-Api-Request-Id", UUID.randomUUID().toString())
            .header("X-Api-Connect-Id", UUID.randomUUID().toString())
            .header("X-Api-Sequence", "-1")
            .build()

        return client.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    dbg("open: 握手成功 101")
                    if (!opened.isCompleted) opened.complete(true)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (myId != sessionId.get()) return
                    handlePayload(text, isLast = false, finalFrame)
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    if (myId != sessionId.get()) return
                    runCatching { handleBinary(bytes.toByteArray(), finalFrame) }
                        .onFailure {
                            Timber.w(it, "doubao: bad frame")
                            if (!opened.isCompleted) {
                                connectError[0] = it.message
                                opened.complete(false)
                            }
                        }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    val code = response?.code?.takeIf { it != 0 } ?: lastHttpCode
                    val body = (lastHttpBody
                        ?: runCatching { response?.peekBody(4096)?.string() }.getOrNull())
                        ?.trim()
                        ?.takeIf { it.isNotEmpty() }
                    val detail = buildString {
                        append(t.message ?: t.javaClass.simpleName)
                        if (code != 0) append(" [HTTP ").append(code).append(']')
                        if (body != null) append(' ').append(body.take(200))
                    }
                    dbg("connect failed: $detail")
                    if (!opened.isCompleted) {
                        connectError[0] = detail
                        opened.complete(false)
                    }
                    runCatching { finalFrame.complete(Unit) }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    // 服务端收尾后关连接：末包可能永远等不到，直接放行。
                    runCatching { finalFrame.complete(Unit) }
                }
            },
        )
    }

    // ---------------------------------------------------------------- frames

    private fun gzip(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(data) }
        return out.toByteArray()
    }

    private fun gunzip(data: ByteArray): ByteArray =
        GZIPInputStream(data.inputStream()).use { it.readBytes() }

    /** prefix + 4 字节大端压缩长度 + 压缩负载。 */
    private fun frame(prefix: ByteArray, payload: ByteArray): ByteArray {
        val body = gzip(payload)
        val out = ByteArrayOutputStream(prefix.size + 4 + body.size)
        out.write(prefix)
        out.write(
            byteArrayOf(
                (body.size ushr 24).toByte(),
                (body.size ushr 16).toByte(),
                (body.size ushr 8).toByte(),
                body.size.toByte(),
            ),
        )
        out.write(body)
        return out.toByteArray()
    }

    private fun startFrame(): ByteArray {
        val request = JSONObject()
        request.put("model_name", "bigmodel")
        request.put("enable_itn", true)
        request.put("enable_punc", true)
        request.put("show_utterances", true)
        request.put("result_type", "full")

        val audio = JSONObject()
        audio.put("format", "pcm")
        audio.put("rate", SAMPLE_RATE)
        audio.put("bits", 16)
        audio.put("channel", 1)
        audio.put("codec", "raw")

        val user = JSONObject()
        user.put("uid", "bambooime")

        val root = JSONObject()
        root.put("user", user)
        root.put("audio", audio)
        root.put("request", request)
        return frame(START_PREFIX, root.toString().toByteArray(Charsets.UTF_8))
    }

    private fun ByteArray.asByteString(): ByteString = ByteString.of(*this)

    private fun audioFrame(pcm: ByteArray, length: Int): ByteArray {
        val payload = if (length == pcm.size) pcm else pcm.copyOf(length)
        return frame(AUDIO_PREFIX, payload)
    }

    private fun endFrame(): ByteArray = frame(FINAL_PREFIX, ByteArray(0))

    // ---------------------------------------------------------------- receive

    private fun handleBinary(bytes: ByteArray, finalFrame: CompletableDeferred<Unit>) {
        if (bytes.size < 4) return
        val headerBytes = (bytes[0].toInt() and 0x0f) * 4
        if (headerBytes < 4 || headerBytes > bytes.size) return
        val type = (bytes[1].toInt() shr 4) and 0x0f
        val flags = bytes[1].toInt() and 0x0f
        val compression = bytes[2].toInt() and 0x0f
        var offset = headerBytes
        if (flags and 0x01 != 0) {
            if (bytes.size < offset + 4) return
            offset += 4
        }

        if (type == 0x0f) {
            if (bytes.size < offset + 8) return
            val code = readInt32(bytes, offset)
            offset += 4
            val size = readInt32(bytes, offset)
            offset += 4
            val message = decodePayload(bytes, offset, size, compression)
            val detail = runCatching {
                val obj = JsonParser.parseString(message).asJsonObject
                obj.get("message")?.asString ?: message
            }.getOrDefault(message)
            onError("$code: $detail")
            return
        }
        if (type != 0x09 && type != 0x0b) return
        if (bytes.size < offset + 4) return
        val size = readInt32(bytes, offset)
        offset += 4
        if (size <= 0 || bytes.size < offset + size) return
        val payload = decodePayload(bytes, offset, size, compression)
        if (payload.isBlank()) return
        val isLast = (flags and 0x02) != 0
        handlePayload(payload, isLast, finalFrame)
    }

    private fun decodePayload(bytes: ByteArray, offset: Int, size: Int, compression: Int): String {
        val raw = if (size == bytes.size - offset) {
            bytes.copyOfRange(offset, bytes.size)
        } else {
            bytes.copyOfRange(offset, (offset + size).coerceAtMost(bytes.size))
        }
        return when (compression) {
            0x01 -> String(gunzip(raw), Charsets.UTF_8)
            0x00 -> String(raw, Charsets.UTF_8)
            else -> ""
        }
    }

    private fun readInt32(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xff) shl 24) or
            ((bytes[offset + 1].toInt() and 0xff) shl 16) or
            ((bytes[offset + 2].toInt() and 0xff) shl 8) or
            (bytes[offset + 3].toInt() and 0xff)

    private fun handlePayload(payload: String, isLast: Boolean, finalFrame: CompletableDeferred<Unit>) {
        val root = runCatching { JsonParser.parseString(payload) }.getOrNull() ?: run {
            if (isLast) runCatching { finalFrame.complete(Unit) }
            return
        }
        if (!root.isJsonObject) {
            if (isLast) runCatching { finalFrame.complete(Unit) }
            return
        }
        val obj = root.asJsonObject

        // 业务错误：code 非 0/1000/1002
        val code = obj.get("code")?.takeIf { it.isJsonPrimitive }?.asInt ?: 0
        if (code != 0 && code != 1000 && code != 1002) {
            val message = obj.get("message")?.takeIf { it.isJsonPrimitive }?.asString ?: "Doubao ASR failed"
            onError("$code: $message")
            if (isLast) runCatching { finalFrame.complete(Unit) }
            return
        }

        val utterances = ArrayList<Utterance>()
        collectUtterances(obj, utterances)
        if (utterances.isNotEmpty()) {
            synchronized(textLock) {
                var draft = ""
                utterances.forEachIndexed { index, u ->
                    if (u.definite) {
                        definiteParts[u.key(index)] = u.text
                    } else {
                        draft = u.text
                    }
                }
                liveDraft = draft
            }
        } else {
            val text = extractText(obj).trim()
            if (text.isNotEmpty()) {
                synchronized(textLock) {
                    definiteParts["__fallback"] = text
                    liveDraft = ""
                }
            }
        }

        if (isLast) {
            runCatching { finalFrame.complete(Unit) }
            return
        }
        val draftText = currentText()
        if (draftText.isNotEmpty()) maybeEmitDraft(draftText)
    }

    private data class Utterance(
        val text: String,
        val definite: Boolean,
        val start: String,
        val end: String,
    ) {
        fun key(index: Int): String =
            if (start.isNotEmpty() || end.isNotEmpty()) "$start:$end" else "#$index:$text"
    }

    private fun collectUtterances(value: JsonElement, out: MutableList<Utterance>) {
        if (!value.isJsonObject) {
            if (value.isJsonArray) value.asJsonArray.forEach { collectUtterances(it, out) }
            return
        }
        val obj = value.asJsonObject
        obj.get("payload_msg")?.let { collectUtterances(it, out) }
        appendUtterances(obj.get("utterances"), out)
        obj.get("result")?.let { result ->
            if (result.isJsonArray) {
                result.asJsonArray.forEach { el ->
                    appendUtterances((el as? JsonObject)?.get("utterances"), out)
                }
            } else if (result.isJsonObject) {
                appendUtterances(result.asJsonObject.get("utterances"), out)
            }
        }
        obj.get("results")?.let { results ->
            if (results.isJsonArray) {
                results.asJsonArray.forEach { el ->
                    appendUtterances((el as? JsonObject)?.get("utterances"), out)
                }
            }
        }
    }

    private fun appendUtterances(items: JsonElement?, out: MutableList<Utterance>) {
        val array: JsonArray = items?.takeIf { it.isJsonArray }?.asJsonArray ?: return
        array.forEach { item ->
            if (!item.isJsonObject) return@forEach
            val obj = item.asJsonObject
            val text = obj.get("text")?.takeIf { it.isJsonPrimitive }?.asString
                ?: obj.get("utterance")?.takeIf { it.isJsonPrimitive }?.asString
                ?: ""
            if (text.isBlank()) return@forEach
            out.add(
                Utterance(
                    text = text.trim(),
                    definite = obj.get("definite")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: false,
                    start = firstPresent(obj, "start_time", "startTime", "start"),
                    end = firstPresent(obj, "end_time", "endTime", "end"),
                ),
            )
        }
    }

    private fun firstPresent(obj: JsonObject, vararg keys: String): String {
        for (key in keys) {
            val e = obj.get(key) ?: continue
            if (e.isJsonPrimitive) return e.asString
        }
        return ""
    }

    private fun extractText(obj: JsonObject): String {
        obj.get("text")?.takeIf { it.isJsonPrimitive && it.asString.isNotBlank() }?.let { return it.asString }
        obj.get("payload_msg")?.takeIf { it.isJsonObject }?.let { return extractText(it.asJsonObject) }
        return ""
    }

    private fun currentText(): String = synchronized(textLock) {
        joinTexts(definiteParts.values + listOfNotNull(liveDraft.ifEmpty { null }))
    }

    private fun joinTexts(parts: Collection<String>): String {
        val sb = StringBuilder()
        parts.forEach { raw ->
            val text = raw.trim()
            if (text.isEmpty()) return@forEach
            if (sb.isNotEmpty() && needsSpace(sb.last(), text.first())) sb.append(' ')
            sb.append(text)
        }
        return sb.toString()
    }

    private fun needsSpace(previous: Char, next: Char): Boolean {
        val noSpaceBefore = "，。！？、；：,.!?;:)]}）】》"
        val noSpaceAfter = "([{（【《"
        if (previous.isWhitespace() || next.isWhitespace()) return false
        if (next in noSpaceBefore || previous in noSpaceAfter) return false
        return !isCjk(previous) && !isCjk(next)
    }

    private fun isCjk(ch: Char): Boolean =
        ch.code in 0x2e80..0x9fff || ch.code in 0xf900..0xfaff ||
            ch.code in 0x3040..0x30ff || ch.code in 0xac00..0xd7af

    private fun maybeEmitDraft(text: String) {
        if (!acceptDraft || !isHolding.get()) return
        if (text == lastDraftText) return
        val now = SystemClock.uptimeMillis()
        if (now - lastDraftAt < DRAFT_MIN_INTERVAL_MS) return
        lastDraftAt = now
        lastDraftText = text
        val draftSession = sessionId.get()
        val svc = serviceRef?.get() ?: return
        svc.lifecycleScope.launch(Dispatchers.Main) {
            if (draftSession != sessionId.get() || !acceptDraft || !isHolding.get()) return@launch
            val token = previewToken
            if (token != 0) {
                VoiceComposing.writePreview(token, svc.currentInputConnection, text)
            }
        }
    }

    private fun onError(detail: String) {
        val svc = serviceRef?.get() ?: return
        dbg("service error: $detail")
        svc.lifecycleScope.launch(Dispatchers.Main) {
            runCatching { svc.applicationContext.toast(svc.getString(R.string.doubao_error_fmt, detail)) }
        }
    }

    // ---------------------------------------------------------------- audio

    @SuppressLint("MissingPermission")
    private fun openRecord(chunkBytes: Int): AudioRecord? {
        val ch = AudioFormat.CHANNEL_IN_MONO
        val fmt = AudioFormat.ENCODING_PCM_16BIT
        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, ch, fmt)
        val bufSize = minBuf.coerceAtLeast(chunkBytes * 2)
        return listOf(
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
        ).firstNotNullOfOrNull { source ->
            runCatching {
                AudioRecord(source, SAMPLE_RATE, ch, fmt, bufSize)
            }.getOrNull()?.takeIf { it.state == AudioRecord.STATE_INITIALIZED }
        }
    }

    private fun amplitude(buffer: ByteArray, size: Int): Float {
        if (size <= 1) return 0f
        var sum = 0.0
        var i = 0
        while (i + 1 < size) {
            val s = ((buffer[i].toInt() and 0xff) or (buffer[i + 1].toInt() shl 8)).toShort().toInt()
            sum += (s.toDouble() * s)
            i += 2
        }
        val samples = size / 2
        if (samples == 0) return 0f
        val rms = kotlin.math.sqrt(sum / samples)
        return (rms / 32768.0).toFloat().coerceIn(0f, 1f)
    }
}
