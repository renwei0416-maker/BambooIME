/*
 * BambooIME — 豆包「免 Key」语音识别客户端（实验性）。
 *
 * 与 [DoubaoSpeechClient]（官方火山引擎 SAUC 接口，需要用户自填 API Key）并列，
 * 这条通道复刻豆包输入法自身的语音链路，因此不需要 Key：
 *
 *   1. 设备注册：POST log-klink.zijieapi.com/service/2/device_register/，
 *      伪装成豆包输入法（com.bytedance.android.doubaoime，aid=401734）+ 随机机型，
 *      拿到 device_id 缓存在本机，下次直接复用；
 *   2. WSS：wss://frontier-audio-ime-ws.doubao.com/ocean/api/v1/ws?aid=401734&device_id=<did>，
 *      手写 protobuf 帧，时序 StartTask -> TaskStarted -> StartSession -> SessionStarted
 *      -> TaskRequest(audio) ... -> 空包 LAST + FinishSession -> SessionFinished；
 *   3. 音频：16 kHz / 单声道 / 16 bit 裸 PCM，20 ms 一帧（640 字节），开口先垫 200 ms 静音，
 *      否则服务端 VAD 会把首字当成噪声吞掉；
 *   4. 结果：result 字段里的 JSON，兼容两种形态（新后端整段累计 / 旧后端按 index 累加分句）。
 *
 * 注意这是非官方、逆向出的通道：豆包随时可能改协议或封设备，因此设计成
 * 「失败就报错，不偷偷回落到官方接口」。所有只读的回调（出字、上屏、收口）与
 * 官方通道完全一致，上层 [com.osfans.trime.link.AsrkbVoiceHoldSessionController] 无感。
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
import com.osfans.trime.BuildConfig
import com.osfans.trime.R
import com.osfans.trime.actions.bamboo.VoiceAi
import com.osfans.trime.actions.bamboo.VoiceComposing
import com.osfans.trime.actions.bamboo.VoiceFinalOnce
import com.osfans.trime.data.base.DataManager
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.util.toast
import java.io.ByteArrayOutputStream
import java.io.File
import java.lang.ref.WeakReference
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject
import timber.log.Timber

object DoubaoFreeSpeechClient {

    private const val WS_URL = "wss://frontier-audio-ime-ws.doubao.com/ocean/api/v1/ws"
    private const val REG_URL = "https://log-klink.zijieapi.com/service/2/device_register/"

    /** 豆包输入法自己在用的应用 Key，随协议固定。 */
    private const val APP_KEY = "OrnqKvSSrs"
    private const val SAMPLE_RATE = 16_000

    /** 20 ms @ 16k/mono/16bit = 640 字节；服务端按该帧长切时间戳。 */
    private const val FRAME_BYTES = 640

    /** 开口先垫 200 ms 静音（10 帧），让服务端 VAD 把首字判为起音。 */
    private const val LEAD_FRAMES = 10

    /** 握手期间最多攒 10 秒音频。 */
    private const val MAX_PREBUFFER = 500

    private const val OK_STATUS = 20000000L
    private const val SILENCE_STATUS = 20000003L
    private const val EMPTY_AUDIO_STATUS = 45000002L

    private const val FIRST = 1
    private const val MIDDLE = 3
    private const val LAST = 9

    private const val CONNECT_TIMEOUT_MS = 8_000L
    private const val REGISTER_TIMEOUT_MS = 10_000L
    private const val FINAL_WAIT_MS = 5_000L
    private const val DRAFT_MIN_INTERVAL_MS = 120L
    private const val AMPLITUDE_MIN_INTERVAL_MS = 30L
    private const val JOIN_TIMEOUT_MS = 15_000L

    private const val PHASE_IDLE = 0
    private const val PHASE_CONNECTING = 1
    private const val PHASE_TASK = 2
    private const val PHASE_SESSION = 3
    private const val PHASE_READY = 4
    private const val PHASE_FINISHING = 5

    /** 伪装机型池：brand, model, Android 版本, API, build, 分辨率, dpi。 */
    private data class PhoneProfile(
        val brand: String,
        val model: String,
        val osVersion: String,
        val osApi: String,
        val build: String,
        val resolution: String,
        val dpi: String,
    ) {
        fun encode(): String = listOf(brand, model, osVersion, osApi, build, resolution, dpi).joinToString("|")

        companion object {
            fun decode(raw: String): PhoneProfile? {
                val parts = raw.split("|")
                if (parts.size != 7) return null
                return PhoneProfile(parts[0], parts[1], parts[2], parts[3], parts[4], parts[5], parts[6])
            }
        }
    }

    private val PHONES = listOf(
        PhoneProfile("google", "Pixel 7 Pro", "16", "36", "BP2A.250605.031.A2", "1080*2340", "420"),
        PhoneProfile("google", "Pixel 8", "15", "35", "AP4A.250205.002", "1080*2400", "420"),
        PhoneProfile("samsung", "SM-S9180", "14", "34", "UP1A.231005.007", "1080*2316", "450"),
        PhoneProfile("Xiaomi", "23127PN0CC", "14", "34", "UKQ1.230804.001", "1200*2670", "440"),
        PhoneProfile("vivo", "V2309A", "14", "34", "UP1A.231005.007", "1260*2800", "480"),
    )

    private val client by lazy {
        OkHttpClient.Builder()
            .pingInterval(20, TimeUnit.SECONDS)
            .build()
    }

    // ---------------------------------------------------------------- 状态

    private val isHolding = AtomicBoolean(false)
    private val sessionId = AtomicInteger(0)
    private val finalOnce = VoiceFinalOnce()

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
    private var lastAmplitudeAt = 0L

    private val textLock = Any()

    /** 旧后端：已定稿分句按 index 累加；[liveDraft] 是当前未定稿的句子。 */
    private val doneSegments = LinkedHashMap<Int, String>()
    private var liveDraft = ""

    /** 新后端：整段累计文本。 */
    private var lastText = ""

    @Volatile
    private var oldFormatSeen = false

    @Volatile
    private var phase = PHASE_IDLE

    @Volatile
    private var stopPending = false

    @Volatile
    private var failed = false

    @Volatile
    private var sessionRid = ""

    @Volatile
    private var sessionDid = ""

    @Volatile
    private var baseSec = 0L

    @Volatile
    private var framesSent = 0

    private val prebuffer = ArrayList<ByteArray>()

    private var carry = ByteArray(0)

    fun isHolding(): Boolean = isHolding.get()

    // ---------------------------------------------------------------- 调试

    private fun dbg(message: String) {
        if (!BuildConfig.BAMBOO_LOG_TO_FILE) return
        Timber.d("doubao-free: %s", message)
        runCatching {
            val dir = DataManager.userDataBaseDir
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, "doubao_free_debug.log")
            if (file.exists() && file.length() > 256 * 1024) file.delete()
            val stamp = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date())
            file.appendText("$stamp $message\n", Charsets.UTF_8)
        }
    }

    // ---------------------------------------------------------------- 入口

    /** 开始一段录音。可由任意线程调用。 */
    fun startHoldSession(service: TrimeInputMethodService) {
        if (!isHolding.compareAndSet(false, true)) return

        serviceRef = WeakReference(service)
        finalOnce.reset()
        acceptDraft = true
        lastDraftAt = 0L
        lastDraftText = ""
        lastAmplitudeAt = 0L
        failed = false
        stopPending = false
        synchronized(textLock) {
            doneSegments.clear()
            liveDraft = ""
            lastText = ""
            oldFormatSeen = false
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

    /** 松手：停止采集，runSession 会把尾巴喂完再发末包。 */
    fun stopHoldSession() {
        if (!isHolding.getAndSet(false)) return
        acceptDraft = false
    }

    /** 硬停止（输入法销毁）：连文本一起丢掉。 */
    fun forceStop() {
        isHolding.set(false)
        acceptDraft = false
        phase = PHASE_IDLE
        stopPending = false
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
        serviceRef = null
    }

    // ---------------------------------------------------------------- 会话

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
            if (myId == sessionId.get()) resetSession(myToken)
            return
        }

        // 1) 设备身份：有缓存就直接用，没有就注册一个（阻塞 HTTP，放在 IO 线程）。
        val device = withContext(Dispatchers.IO) { loadDevice() }
        if (device == null || myId != sessionId.get()) {
            withContext(Dispatchers.Main) {
                service.applicationContext.toast(R.string.doubao_free_register_failed)
                VoiceComposing.endSession(myToken, service.currentInputConnection)
                VoiceOverlayUiBridge.done(myToken)
            }
            if (myId == sessionId.get()) resetSession(myToken)
            return
        }

        val record = openRecord()
        if (record == null) {
            withContext(Dispatchers.Main) {
                service.applicationContext.toast(R.string.doubao_connect_failed)
                VoiceComposing.endSession(myToken, service.currentInputConnection)
                VoiceOverlayUiBridge.done(myToken)
            }
            if (myId == sessionId.get()) resetSession(myToken)
            return
        }
        audioRecord = record

        sessionRid = UUID.randomUUID().toString()
        sessionDid = device.first
        baseSec = System.currentTimeMillis() / 1000
        framesSent = 0
        synchronized(prebuffer) { prebuffer.clear() }
        carry = ByteArray(0)
        phase = PHASE_CONNECTING

        val opened = CompletableDeferred<Boolean>()
        val finished = CompletableDeferred<Unit>()
        val connectError = arrayOfNulls<String>(1)

        val ws = openSocket(record, device.second, opened, connectError, finished, myId, myToken)
        socket = ws

        val connected = withTimeoutOrNull(CONNECT_TIMEOUT_MS) { opened.await() } ?: false
        if (!connected || myId != sessionId.get()) {
            runCatching { ws.cancel() }
            if (socket == ws) socket = null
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
            if (myId == sessionId.get()) resetSession(myToken)
            return
        }

        val pcm = ByteArray(FRAME_BYTES)
        var startedOverlay = false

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
                emitAmplitude(pcm, n, myId, myToken)
                appendAudio(pcm, n)
            }

            // 松手：把积压的整帧喂完，再收尾。
            if (phase == PHASE_READY) {
                finishNow()
            } else {
                // 握手还没完成：等 SessionStarted 到达后在回调里补发并收尾。
                stopPending = true
                emitStateFinished()
            }

            withTimeoutOrNull(FINAL_WAIT_MS) { finished.await() }

            val finalText = currentText().trim()
            val current = myId == sessionId.get() && VoiceComposing.isActive(myToken)
            val claimed = current && finalText.isNotEmpty() && finalOnce.claim()
            if (finalText.isEmpty() && !failed) {
                dbg("session ended without text")
            }
            withContext(Dispatchers.Main) {
                val svc = serviceRef?.get()
                if (current && claimed) {
                    svc?.let { runCatching { VoiceAi.handleFinal(it, finalText, myToken) } }
                } else {
                    val ic = svc?.currentInputConnection
                    if (ic != null) VoiceComposing.endSession(myToken, ic)
                }
                VoiceOverlayUiBridge.done(myToken)
                if (myId == sessionId.get() && previewToken == myToken) {
                    previewToken = 0
                }
            }
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            Timber.e(t, "doubao-free: session failed")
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
            if (myId == sessionId.get()) {
                serviceRef?.get()?.let { VoiceComposing.endSession(myToken, it.currentInputConnection) }
                resetSession(myToken)
            }
        }
    }

    private fun resetSession(token: Int = previewToken) {
        acceptDraft = false
        serviceRef = null
        phase = PHASE_IDLE
        stopPending = false
        if (previewToken == token) previewToken = 0
        if (!isHolding.get()) audioJob = null
    }

    // ---------------------------------------------------------------- 设备注册

    /** @return Pair(deviceId, phoneProfile)；拿不到时返回 null。 */
    private fun loadDevice(): Pair<String, PhoneProfile>? {
        val prefs = AppPrefs.defaultInstance().voiceInput
        val cachedDid = prefs.doubaoFreeDeviceId.getValue().trim()
        val cachedProfile = PhoneProfile.decode(prefs.doubaoFreeDeviceProfile.getValue().trim())
        if (cachedDid.isNotEmpty() && cachedProfile != null) {
            return cachedDid to cachedProfile
        }
        return registerDevice()
    }

    private fun urlEncode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun registerDevice(): Pair<String, PhoneProfile>? {
        val phone = PHONES.random()
        val sec = System.currentTimeMillis() / 1000
        val genTime = "${sec}000"
        val ua = userAgent(phone)
        val cdid = UUID.randomUUID().toString()
        val openudid = UUID.randomUUID().toString().replace("-", "").take(16)
        val clientudid = UUID.randomUUID().toString()

        val base = linkedMapOf(
            "aid" to "401734",
            "app_name" to "oime",
            "channel" to "official",
            "version_code" to "100406010",
            "version_name" to "1.4.6",
            "manifest_version_code" to "100406010",
            "update_version_code" to "100406010",
            "package" to "com.bytedance.android.doubaoime",
            "device_platform" to "android",
            "os" to "android",
            "os_api" to phone.osApi,
            "os_version" to phone.osVersion,
            "device_type" to phone.model,
            "device_brand" to phone.brand,
            "device_model" to phone.model,
            "resolution" to phone.resolution,
            "dpi" to phone.dpi,
            "language" to "zh",
            "timezone" to "8",
            "access" to "wifi",
            "rom" to phone.build,
            "rom_version" to phone.build,
        )

        val query = buildString {
            base.forEach { (k, v) ->
                append(k).append('=').append(urlEncode(v)).append('&')
            }
            append("ssmix=a&_rticket=").append(genTime)
            append("&cdid=").append(cdid)
            append("&ac=wifi")
        }

        // 服务端要求除这四个整数外其余字段都必须是字符串，否则回 device_id=0。
        val intKeys = setOf("device_id", "install_id", "tz_offset", "not_request_sender")
        val header = linkedMapOf<String, Any>().apply {
            base.forEach { (k, v) -> put(k, v) }
            put("device_id", 0)
            put("install_id", 0)
            put("cdid", cdid)
            put("openudid", openudid)
            put("clientudid", clientudid)
            put("region", "CN")
            put("tz_name", "Asia/Shanghai")
            put("tz_offset", 28800)
            put("sim_region", "cn")
            put("carrier_region", "cn")
            put("cpu_abi", "arm64-v8a")
            put("build_serial", "unknown")
            put("not_request_sender", 0)
            put("sig_hash", "")
            put("google_aid", "")
            put("mc", "")
            put("serial_number", "")
        }

        val headerJson = buildString {
            append('{')
            var first = true
            header.forEach { (k, v) ->
                if (!first) append(',')
                first = false
                append('"').append(k).append('"').append(':')
                if (k in intKeys) {
                    append(v.toString())
                } else {
                    append('"').append(escape(v.toString())).append('"')
                }
            }
            append('}')
        }
        val body = """{"magic_tag":"ss_app_log","header":$headerJson,"_gen_time":$genTime}"""

        val request = Request.Builder()
            .url(REG_URL + "?" + query)
            .header("User-Agent", ua)
            .header("Content-Type", "application/json")
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()

        val text = runCatching {
            client.newBuilder().callTimeout(REGISTER_TIMEOUT_MS, TimeUnit.MILLISECONDS).build()
                .newCall(request)
                .execute()
                .use { resp ->
                    if (!resp.isSuccessful) {
                        dbg("device_register HTTP ${resp.code} ${resp.body?.string()?.take(200) ?: ""}")
                        return@use null
                    }
                    resp.body?.string()
                }
        }.getOrElse { err ->
            dbg("device_register failed: ${err.message}")
            null
        } ?: return null

        val did = runCatching {
            val data = JSONObject(text)
            data.optString("device_id_str", "").ifEmpty {
                data.opt("device_id")?.toString().orEmpty()
            }
        }.getOrNull()?.trim().orEmpty()

        if (did.isEmpty() || did == "0") {
            dbg("device_register rejected: ${text.take(200)}")
            return null
        }

        dbg("device_register ok did=${did.take(6)}… phone=${phone.brand} ${phone.model}")
        val prefs = AppPrefs.defaultInstance().voiceInput
        runCatching {
            prefs.doubaoFreeDeviceId.setValue(did)
            prefs.doubaoFreeDeviceProfile.setValue(phone.encode())
        }
        return did to phone
    }

    private fun userAgent(phone: PhoneProfile): String =
        "com.bytedance.android.doubaoime/100406010 (Linux; U; Android ${phone.osVersion}" +
            "; en_US; ${phone.model}; Build/${phone.build}" +
            "; Cronet/TTNetVersion:94cf429a 2025-11-17 QuicVersion:1f89f732 2025-05-08)"

    private fun escape(value: String): String =
        value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r")

    private fun clearDeviceCache() {
        runCatching {
            val prefs = AppPrefs.defaultInstance().voiceInput
            prefs.doubaoFreeDeviceId.setValue("")
            prefs.doubaoFreeDeviceProfile.setValue("")
        }
    }

    // ---------------------------------------------------------------- WebSocket

    private fun openSocket(
        record: AudioRecord,
        phone: PhoneProfile,
        opened: CompletableDeferred<Boolean>,
        connectError: Array<String?>,
        finished: CompletableDeferred<Unit>,
        myId: Int,
        myToken: Int,
    ): WebSocket {
        val url = "$WS_URL?aid=401734&device_id=$sessionDid"
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent(phone))
            .header("proto-version", "v2")
            .header("x-custom-keepalive", "true")
            .build()

        return client.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    dbg("ws open")
                    if (myId != sessionId.get() || !VoiceComposing.isActive(myToken)) return
                    phase = PHASE_TASK
                    if (!opened.isCompleted) opened.complete(true)
                    webSocket.send(requestPb(APP_KEY, "StartTask", null, null, sessionRid, 0).asByteString())
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    if (myId != sessionId.get() || !VoiceComposing.isActive(myToken)) return
                    runCatching { handleBinary(webSocket, bytes.toByteArray(), finished, myId, myToken) }
                        .onFailure {
                            Timber.w(it, "doubao-free: bad frame")
                            if (!opened.isCompleted) {
                                connectError[0] = it.message
                                opened.complete(false)
                            }
                        }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    val detail = buildString {
                        append(t.message ?: t.javaClass.simpleName)
                        response?.code?.takeIf { it != 0 }?.let { append(" [HTTP ").append(it).append(']') }
                    }
                    dbg("ws failure: $detail")
                    if (!opened.isCompleted) {
                        connectError[0] = detail
                        opened.complete(false)
                    }
                    runCatching { finished.complete(Unit) }
                    onTransportClosed(detail, myId, myToken)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    runCatching { finished.complete(Unit) }
                    onTransportClosed("关闭 $code", myId, myToken)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(1000, null)
                }
            },
        )
    }

    /**
     * 连接意外断开：已经识别出文字就直接保底定稿（不丢字），
     * 否则按阶段报错——收尾阶段没字说明服务端没给结果，说话中途断说明连接断了。
     */
    private fun onTransportClosed(detail: String, myId: Int, myToken: Int) {
        if (phase == PHASE_IDLE || failed || myId != sessionId.get() ||
            !VoiceComposing.isActive(myToken)
        ) {
            return
        }
        val recovered = currentText().trim()
        val wasFinishing = phase == PHASE_FINISHING || stopPending
        phase = PHASE_IDLE
        if (recovered.isNotEmpty()) {
            if (!finalOnce.claim()) return
            val svc = serviceRef?.get() ?: return
            svc.lifecycleScope.launch(Dispatchers.Main) {
                if (myId == sessionId.get() && VoiceComposing.isActive(myToken)) {
                    runCatching { VoiceAi.handleFinal(svc, recovered, myToken) }
                    if (previewToken == myToken) previewToken = 0
                } else {
                    VoiceComposing.endSession(myToken, svc.currentInputConnection)
                }
                VoiceOverlayUiBridge.done(myToken)
            }
            return
        }
        if (wasFinishing) {
            fail("豆包没有返回识别结果（$detail）", myId, myToken)
        } else {
            fail("豆包连接断了（$detail）", myId, myToken)
        }
    }

    // ---------------------------------------------------------------- 下行

    private fun handleBinary(
        webSocket: WebSocket,
        data: ByteArray,
        finished: CompletableDeferred<Unit>,
        myId: Int,
        myToken: Int,
    ) {
        if (myId != sessionId.get() || !VoiceComposing.isActive(myToken)) return
        val msg = parsePb(data) ?: return
        val respRid = msg.bytes[8]?.toString(Charsets.UTF_8).orEmpty()
        if (respRid.isNotEmpty() && sessionRid.isNotEmpty() && respRid != sessionRid) return

        val event = msg.bytes[4]?.toString(Charsets.UTF_8).orEmpty()
        val status = msg.varints[5] ?: 0L
        val message = msg.bytes[6]?.toString(Charsets.UTF_8).orEmpty()
        val result = msg.bytes[7]?.toString(Charsets.UTF_8).orEmpty()

        if (event.endsWith("Failed") || (status != 0L && status != OK_STATUS && event.isNotEmpty())) {
            if (status != SILENCE_STATUS && status != EMPTY_AUDIO_STATUS) {
                clearDeviceCache()
            }
            fail("豆包 $event：$message".trim(), myId, myToken)
            runCatching { finished.complete(Unit) }
            return
        }

        // 先吸收结果：有的服务端把最终结果挂在 SessionFinished 上。
        if (result.isNotEmpty()) {
            absorbResult(result, event == "SessionFinished", myId, myToken)
        }

        when (event) {
            "TaskStarted" -> {
                phase = PHASE_SESSION
                val payload = buildString {
                    append("""{"audio_info":{"channel":1,"format":"pcm","sample_rate":$SAMPLE_RATE},""")
                    append(""""enable_punctuation":true,"enable_speech_rejection":true,""")
                    append(""""extra":{"app_name":"oime","cell_compress_rate":8,"did":"$sessionDid",""")
                    append(""""enable_asr_threepass":false,"enable_asr_twopass":true,"input_mode":"stream"}}""")
                }
                webSocket.send(requestPb(APP_KEY, "StartSession", payload.toByteArray(Charsets.UTF_8), null, sessionRid, 0).asByteString())
            }

            "SessionStarted" -> {
                phase = PHASE_READY
                flushPrebuffer(webSocket)
                if (stopPending) finishNow()
            }

            "SessionFinished" -> {
                phase = PHASE_IDLE
                runCatching { finished.complete(Unit) }
            }
        }
    }

    /** 兼容新旧两种结果形态：新后端整段累计；旧后端按 index 累加定稿分句。 */
    private fun absorbResult(result: String, isFinal: Boolean, myId: Int, myToken: Int) {
        val root = runCatching { JSONObject(result) }.getOrNull() ?: return
        val results = root.optJSONArray("results") ?: return
        if (results.length() == 0) return

        var hasIndex = false
        for (i in 0 until results.length()) {
            val r = results.optJSONObject(i) ?: continue
            if (r.has("index") && !r.isNull("index")) {
                hasIndex = true
                break
            }
        }

        if (!hasIndex) {
            val text = results.optJSONObject(0)?.optString("text", "").orEmpty()
            if (text.isEmpty()) return
            synchronized(textLock) { lastText = text }
            if (!isFinal) emitDraft(text, myId, myToken)
            return
        }

        oldFormatSeen = true
        var current = ""
        var currentIdx: Int? = null
        for (i in 0 until results.length()) {
            val r = results.optJSONObject(i) ?: continue
            val text = r.optString("text", "")
            if (text.isEmpty()) continue
            val extra = r.optJSONObject("extra")
            val nonstream = extra?.optBoolean("nonstream_result", false) ?: false
            val interim = r.optBoolean("is_interim", true)
            val vad = r.optBoolean("is_vad_finished", false)
            val definite = nonstream || (!interim && vad)
            val idx = if (r.has("index") && !r.isNull("index")) r.optInt("index") else null
            if (definite) {
                synchronized(textLock) { doneSegments[idx ?: (doneSegments.size + 1)] = text }
            } else {
                current = text
                currentIdx = idx
            }
        }
        synchronized(textLock) { liveDraft = current }
        if (!isFinal) {
            val text = buildOldFormatText(currentIdx)
            if (text.isNotEmpty()) emitDraft(text, myId, myToken)
        }
    }

    private fun buildOldFormatText(currentIdx: Int?): String = synchronized(textLock) {
        val parts = ArrayList<String>()
        doneSegments.keys.sorted().forEach { idx ->
            if (currentIdx == null || idx != currentIdx) {
                doneSegments[idx]?.takeIf { it.isNotEmpty() }?.let { parts.add(it) }
            }
        }
        if (liveDraft.isNotEmpty()) parts.add(liveDraft)
        parts.joinToString("")
    }

    private fun currentText(): String = synchronized(textLock) {
        if (oldFormatSeen) return@synchronized buildOldFormatText(null)
        lastText
    }

    // ---------------------------------------------------------------- 上行

    private fun nextFrameKind(): Int = if (framesSent == 0) FIRST else MIDDLE

    private fun frameTimestamp(index: Int): String {
        val offsetMs = index * 20
        val sec = baseSec + offsetMs / 1000
        val rem = offsetMs % 1000
        return "$sec${"%03d".format(rem)}"
    }

    private fun sendAudioFrame(webSocket: WebSocket, chunk: ByteArray?, kind: Int) {
        val ts = frameTimestamp(framesSent)
        val meta = """{"extra":{},"timestamp_ms":$ts}"""
        val pb = requestPb("", "TaskRequest", meta.toByteArray(Charsets.UTF_8), chunk, sessionRid, kind)
        webSocket.send(pb.asByteString())
        framesSent++
    }

    private fun flushPrebuffer(webSocket: WebSocket) {
        val list: List<ByteArray>
        synchronized(prebuffer) {
            list = ArrayList(prebuffer)
            prebuffer.clear()
        }
        val silence = ByteArray(FRAME_BYTES)
        repeat(LEAD_FRAMES) {
            sendAudioFrame(webSocket, silence, nextFrameKind())
        }
        list.forEach { sendAudioFrame(webSocket, it, nextFrameKind()) }
    }

    private fun appendAudio(pcm: ByteArray, n: Int) {
        carry += pcm.copyOfRange(0, n)
        while (carry.size >= FRAME_BYTES) {
            val frame = carry.copyOfRange(0, FRAME_BYTES)
            carry = carry.copyOfRange(FRAME_BYTES, carry.size)
            val ws = socket ?: return
            if (phase == PHASE_READY) {
                sendAudioFrame(ws, frame, nextFrameKind())
            } else {
                synchronized(prebuffer) {
                    if (prebuffer.size < MAX_PREBUFFER) prebuffer.add(frame)
                }
            }
        }
    }

    private fun finishNow() {
        if (failed || phase == PHASE_FINISHING) return
        val ws = socket ?: return
        phase = PHASE_FINISHING
        stopPending = false
        emitStateFinished()
        // 末尾不足一帧的补零到整帧再发。
        if (carry.isNotEmpty()) {
            var tail = carry
            if (tail.size < FRAME_BYTES) tail += ByteArray(FRAME_BYTES - tail.size)
            sendAudioFrame(ws, tail, nextFrameKind())
            carry = ByteArray(0)
        }
        sendAudioFrame(ws, null, LAST)
        ws.send(requestPb(APP_KEY, "FinishSession", null, null, sessionRid, 0).asByteString())
    }

    private fun emitStateFinished() {
        // 覆盖层自带的「正在收尾」状态：官方通道由服务端事件驱动，这里没有等价物，直接跳过。
    }

    private fun fail(message: String, myId: Int, myToken: Int) {
        if (failed || myId != sessionId.get() || !VoiceComposing.isActive(myToken)) return
        failed = true
        phase = PHASE_IDLE
        stopPending = false
        synchronized(prebuffer) { prebuffer.clear() }
        dbg("fail: $message")
        runCatching { socket?.close(1000, null) }
        socket = null
        val svc = serviceRef?.get() ?: return
        svc.lifecycleScope.launch(Dispatchers.Main) {
            if (myId == sessionId.get() && VoiceComposing.isActive(myToken)) {
                runCatching { VoiceComposing.endSession(myToken, svc.currentInputConnection) }
                runCatching { svc.applicationContext.toast(svc.getString(R.string.doubao_error_fmt, message.take(80))) }
                if (previewToken == myToken) previewToken = 0
            }
            VoiceOverlayUiBridge.done(myToken)
        }
    }

    // ---------------------------------------------------------------- 上屏

    private fun emitDraft(text: String, myId: Int, myToken: Int) {
        if (!acceptDraft || !isHolding.get()) return
        if (text == lastDraftText) return
        val now = SystemClock.uptimeMillis()
        if (now - lastDraftAt < DRAFT_MIN_INTERVAL_MS) return
        lastDraftAt = now
        lastDraftText = text
        val svc = serviceRef?.get() ?: return
        svc.lifecycleScope.launch(Dispatchers.Main) {
            if (myId != sessionId.get() || !VoiceComposing.isActive(myToken)) return@launch
            if (!acceptDraft || !isHolding.get()) return@launch
            VoiceComposing.writePreview(myToken, svc.currentInputConnection, text)
        }
    }

    private fun emitAmplitude(pcm: ByteArray, size: Int, myId: Int, myToken: Int) {
        val now = SystemClock.uptimeMillis()
        if (now - lastAmplitudeAt < AMPLITUDE_MIN_INTERVAL_MS) return
        lastAmplitudeAt = now
        val amp = amplitude(pcm, size)
        val svc = serviceRef?.get() ?: return
        svc.lifecycleScope.launch(Dispatchers.Main) {
            if (myId != sessionId.get() || !VoiceComposing.isActive(myToken)) return@launch
            VoiceOverlayUiBridge.amplitude(myToken, amp)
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

    // ---------------------------------------------------------------- protobuf

    private class PbMessage(
        val varints: Map<Int, Long>,
        val bytes: Map<Int, ByteArray>,
    )

    private fun varint(value: Long): ByteArray {
        val out = ByteArrayOutputStream()
        var n = value
        while (n >= 128) {
            out.write(((n % 128).toInt() or 0x80))
            n /= 128
        }
        out.write(n.toInt())
        return out.toByteArray()
    }

    private fun pbStr(field: Int, value: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(varint((field * 8 + 2).toLong()))
        out.write(varint(value.size.toLong()))
        out.write(value)
        return out.toByteArray()
    }

    private fun pbVarint(field: Int, value: Long): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(varint((field * 8).toLong()))
        out.write(varint(value))
        return out.toByteArray()
    }

    private fun requestPb(
        token: String,
        method: String,
        payload: ByteArray?,
        audio: ByteArray?,
        rid: String,
        frame: Int,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        if (token.isNotEmpty()) out.write(pbStr(2, token.toByteArray(Charsets.UTF_8)))
        out.write(pbStr(3, "ASR".toByteArray(Charsets.UTF_8)))
        out.write(pbStr(5, method.toByteArray(Charsets.UTF_8)))
        if (payload != null && payload.isNotEmpty()) out.write(pbStr(6, payload))
        if (audio != null && audio.isNotEmpty()) out.write(pbStr(7, audio))
        out.write(pbStr(8, rid.toByteArray(Charsets.UTF_8)))
        if (frame != 0) out.write(pbVarint(9, frame.toLong()))
        return out.toByteArray()
    }

    private fun readVarint(data: ByteArray, start: Int): Pair<Long, Int>? {
        var result = 0L
        var shift = 0
        var i = start
        while (i < data.size) {
            val b = data[i].toInt() and 0xff
            i++
            result = result or ((b % 128).toLong() shl shift)
            if (b < 128) return result to i
            shift += 7
            if (shift > 56) return null
        }
        return null
    }

    private fun parsePb(data: ByteArray): PbMessage? {
        val varints = HashMap<Int, Long>()
        val bytes = HashMap<Int, ByteArray>()
        var i = 0
        while (i < data.size) {
            val (key, ni) = readVarint(data, i) ?: return null
            i = ni
            val field = (key shr 3).toInt()
            when ((key and 7L).toInt()) {
                0 -> {
                    val (v, n2) = readVarint(data, i) ?: return null
                    i = n2
                    varints[field] = v
                }
                2 -> {
                    val (len, n2) = readVarint(data, i) ?: return null
                    i = n2
                    val end = (i + len.toInt()).coerceAtMost(data.size)
                    bytes[field] = data.copyOfRange(i, end)
                    i = end
                }
                5 -> i += 4
                1 -> i += 8
                else -> return PbMessage(varints, bytes)
            }
        }
        return PbMessage(varints, bytes)
    }

    // ---------------------------------------------------------------- 音频采集

    @SuppressLint("MissingPermission")
    private fun openRecord(): AudioRecord? {
        val ch = AudioFormat.CHANNEL_IN_MONO
        val fmt = AudioFormat.ENCODING_PCM_16BIT
        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, ch, fmt)
        val bufSize = minBuf.coerceAtLeast(FRAME_BYTES * 8)
        return listOf(
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
        ).firstNotNullOfOrNull { source ->
            runCatching {
                AudioRecord(source, SAMPLE_RATE, ch, fmt, bufSize)
            }.getOrNull()?.takeIf { it.state == AudioRecord.STATE_INITIALIZED }
        }
    }

    private fun ByteArray.asByteString(): ByteString = ByteString.of(*this)
}
