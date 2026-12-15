/*
 * Minimal external AIDL client to link with BiBi Keyboard (asr-keyboard)
 * via raw Binder transact calls (push PCM mode).
 */

package com.osfans.trime.link

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.osfans.trime.R
import com.osfans.trime.data.stats.InputStatsRepository
import com.osfans.trime.data.stats.InputStatsVoiceSource
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.actions.bamboo.VoiceAi
import com.osfans.trime.actions.bamboo.VoiceComposing
import com.osfans.trime.util.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import timber.log.Timber
import kotlin.math.max
import kotlin.time.Duration.Companion.milliseconds

object AsrkbSpeechClient {
    @Volatile
    var onHoldingChanged: ((Boolean) -> Unit)? = null

    private var bound = false
    private var connection: ServiceConnection? = null
    private var remote: IBinder? = null
    private var callbackBinder: IBinder? = null

    @Volatile
    private var sessionId: Int = -1
    private var currentState: Int = STATE_IDLE

    @Volatile
    private var holding: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            val listener = onHoldingChanged ?: return
            runCatching { listener.invoke(value) }
                .onFailure { Timber.w(it, "onHoldingChanged failed") }
        }
    private var ctxRef: TrimeInputMethodService? = null
    private var audioJob: Job? = null
    private var audioRecord: AudioRecord? = null
    private var hasPcmFrame: Boolean = false

    /** 本会话的预览令牌（[VoiceComposing.beginSession] 返回）；0 表示当前没有会话。 */
    @Volatile
    private var previewToken: Int = 0

    /** finish 发出后外部服务迟迟不回调 final/error 时的兜底超时。 */
    private var finalizeTimeoutJob: Job? = null

    fun startHoldSession(service: TrimeInputMethodService) {
        if (bound && remote != null && sessionId > 0) {
            if (!holding) {
                Timber.w("Reset stale session before starting new hold (state=$currentState)")
                unbind(clearUi = false)
            } else {
                return
            }
        }

        ctxRef = service
        holding = true
        hasPcmFrame = false
        val myToken = VoiceComposing.beginSession()
        previewToken = myToken
        VoiceOverlayUiBridge.bindSession(myToken)

        val conn =
            object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                    if (previewToken != myToken || !holding) {
                        Timber.w("Stale/stopped connection callback ignored")
                        return
                    }
                    val ctx = ctxRef ?: return
                    try {
                        val b = binder ?: throw IllegalStateException("no binder")
                        remote = b

                        val cbBinder =
                            object : Binder() {
                                override fun onTransact(
                                    code: Int,
                                    data: Parcel,
                                    reply: Parcel?,
                                    flags: Int,
                                ): Boolean = try {
                                    when (code) {
                                        CB_ON_STATE -> {
                                            data.enforceInterface(DESCRIPTOR_CB)
                                            val sid = data.readInt()
                                            val s = data.readInt()
                                            data.readString()
                                            if (sid == sessionId && previewToken == myToken) {
                                                currentState = s
                                            }
                                            reply?.writeNoException()
                                            true
                                        }

                                        CB_ON_PARTIAL -> {
                                            data.enforceInterface(DESCRIPTOR_CB)
                                            val sid = data.readInt()
                                            val text = data.readString() ?: ""
                                            if (sid == sessionId && previewToken == myToken) {
                                                ctx.lifecycleScope.launch(Dispatchers.Main) {
                                                    if (sid == sessionId && previewToken == myToken) {
                                                        VoiceComposing.writePreview(
                                                            myToken,
                                                            ctx.currentInputConnection,
                                                            text,
                                                        )
                                                    }
                                                }
                                            }
                                            reply?.writeNoException()
                                            true
                                        }

                                        CB_ON_FINAL -> {
                                            data.enforceInterface(DESCRIPTOR_CB)
                                            val sid = data.readInt()
                                            val text = data.readString() ?: ""
                                            if (sid == sessionId && previewToken == myToken) {
                                                if (text.isNotBlank()) {
                                                    InputStatsRepository.recordVoice(text, InputStatsVoiceSource.AIDL)
                                                }
                                                ctx.lifecycleScope.launch(Dispatchers.Main) {
                                                    if (sid == sessionId && previewToken == myToken) {
                                                        // 上屏与「要不要发给 AI」都交给 VoiceAi 收口
                                                        VoiceAi.handleFinal(ctx, text, myToken)
                                                        unbind()
                                                    }
                                                }
                                            }
                                            reply?.writeNoException()
                                            true
                                        }

                                        CB_ON_ERROR -> {
                                            data.enforceInterface(DESCRIPTOR_CB)
                                            val sid = data.readInt()
                                            val codeVal = data.readInt()
                                            val msg = data.readString()
                                            if (sid == sessionId && previewToken == myToken) {
                                                ctx.lifecycleScope.launch(Dispatchers.Main) {
                                                    if (sid == sessionId && previewToken == myToken) {
                                                        VoiceComposing.endSession(
                                                            myToken,
                                                            ctx.currentInputConnection,
                                                        )
                                                        toast(ctx, mapCallbackError(ctx, codeVal, msg))
                                                        unbind()
                                                    }
                                                }
                                            }
                                            reply?.writeNoException()
                                            true
                                        }

                                        CB_ON_AMPLITUDE -> {
                                            data.enforceInterface(DESCRIPTOR_CB)
                                            data.readInt()
                                            val amp = data.readFloat()
                                            runCatching {
                                                VoiceOverlayUiBridge.amplitude(myToken, amp)
                                            }
                                            reply?.writeNoException()
                                            true
                                        }

                                        INTERFACE_TRANSACTION -> {
                                            reply?.writeString(DESCRIPTOR_CB)
                                            true
                                        }

                                        else -> super.onTransact(code, data, reply, flags)
                                    }
                                } catch (t: Throwable) {
                                    Timber.w(t, "callback transact handle failed (code=$code)")
                                    false
                                }
                            }
                        callbackBinder = cbBinder

                        val data = Parcel.obtain()
                        val reply = Parcel.obtain()
                        var sid = -999
                        try {
                            data.writeInterfaceToken(DESCRIPTOR_SVC)
                            // push PCM mode: presence=0 means no SpeechConfig; server follows its current settings
                            data.writeInt(0)
                            data.writeStrongBinder(cbBinder)
                            b.transact(TRANSACTION_START_PCM_SESSION, data, reply, 0)
                            reply.readException()
                            sid = reply.readInt()
                        } finally {
                            try {
                                data.recycle()
                            } catch (t: Throwable) {
                                Timber.w(t, "data.recycle failed")
                            }
                            try {
                                reply.recycle()
                            } catch (t: Throwable) {
                                Timber.w(t, "reply.recycle failed")
                            }
                        }

                        if (previewToken != myToken) {
                            // 等待 start 期间会话已被取消/替换，不要覆盖新会话状态。
                            // transact 的 data/reply 不能为 null，这里补发一次带接口令牌的 cancel。
                            val cancelData = Parcel.obtain()
                            val cancelReply = Parcel.obtain()
                            runCatching {
                                cancelData.writeInterfaceToken(DESCRIPTOR_SVC)
                                cancelData.writeInt(if (sid > 0) sid else -1)
                                b.transact(TRANSACTION_CANCEL_SESSION, cancelData, cancelReply, 0)
                            }.onFailure { Timber.w(it, "cancel stale start failed") }
                            runCatching { cancelData.recycle() }
                            runCatching { cancelReply.recycle() }
                            return
                        }
                        if (sid <= 0) {
                            toast(ctx, mapStartError(ctx, sid))
                            unbind()
                        } else {
                            sessionId = sid
                            currentState = STATE_RECORDING
                            startAudioStreaming(ctx, myToken)
                        }
                    } catch (t: Throwable) {
                        Timber.w(t, "bind/start failed")
                        if (previewToken == myToken) {
                            toast(ctx, ctx.getString(R.string.asrkb_err_connect_failed))
                            unbind()
                        }
                    }
                }

                override fun onServiceDisconnected(name: ComponentName?) {
                    if (previewToken == myToken) {
                        unbind()
                    }
                }
            }

        connection = conn
        val candidates =
            listOf(
                ComponentName("com.brycewg.asrkb.pro", "com.brycewg.asrkb.api.ExternalSpeechService"),
                ComponentName("com.brycewg.asrkb", "com.brycewg.asrkb.api.ExternalSpeechService"),
            )
        for (c in candidates) {
            val intent = Intent().apply { component = c }
            try {
                bound = service.bindService(intent, conn, Context.BIND_AUTO_CREATE)
                if (bound) break
            } catch (t: Throwable) {
                Timber.d(t, "bind attempt failed: ${c.packageName}")
            }
        }
        if (!bound) {
            toast(service, service.getString(R.string.asrkb_err_service_not_found))
            unbind()
        }
    }

    fun stopHoldSession() {
        if (!holding) return
        holding = false
        val token = previewToken

        when (currentState) {
            STATE_RECORDING, STATE_PROCESSING -> if (hasPcmFrame) {
                finishPcmSession()
                armFinalizeTimeout(token)
            } else {
                cancelAndUnbind()
            }
            else -> cancelAndUnbind()
        }
    }

    fun isHolding(): Boolean = holding

    /** 硬停止（输入法窗口收起）：连预览一起清掉。 */
    fun forceStop() {
        if (!holding && sessionId <= 0 && remote == null && previewToken == 0) return
        holding = false
        cancelSession()
        val token = previewToken
        ctxRef?.let { ctx ->
            runCatching { VoiceComposing.endSession(token, ctx.currentInputConnection) }
        }
        unbind()
    }

    private fun cancelAndUnbind() {
        cancelSession()
        val token = previewToken
        ctxRef?.let { ctx ->
            runCatching { VoiceComposing.endSession(token, ctx.currentInputConnection) }
        }
        unbind()
    }

    /**
     * finish 已经发出，但如果外部服务异常/被杀而永不回调 final/error，会话会一直挂着，
     * 预览记录也会残留到下一次按住说话。这里加硬超时兜底：超时后撤回本会话预览并收尾。
     */
    private fun armFinalizeTimeout(token: Int) {
        val ctx = ctxRef ?: return
        if (token == 0 || previewToken != token) return
        finalizeTimeoutJob?.cancel()
        finalizeTimeoutJob =
            ctx.lifecycleScope.launch(Dispatchers.Main) {
                delay(FINALIZE_TIMEOUT_MS)
                if (previewToken != token || sessionId <= 0) return@launch
                Timber.w("asrkb: final callback timeout after %dms", FINALIZE_TIMEOUT_MS)
                cancelAndUnbind()
            }
    }

    private fun unbind(clearUi: Boolean = true) {
        finalizeTimeoutJob?.cancel()
        finalizeTimeoutJob = null
        val token = previewToken
        ctxRef?.let { ctx ->
            if (token != 0) {
                runCatching { VoiceComposing.endSession(token, ctx.currentInputConnection) }
            }
        }
        if (clearUi) {
            VoiceOverlayUiBridge.done(token)
        } else {
            VoiceOverlayUiBridge.clear(token)
        }
        callbackBinder = null
        val ctx = ctxRef
        stopAudioStreaming()

        val conn = connection
        if (bound && conn != null && ctx != null) {
            try {
                ctx.unbindService(conn)
            } catch (t: Throwable) {
                Timber.w(t, "unbindService failed")
            }
        }

        bound = false
        connection = null
        remote = null
        sessionId = -1
        currentState = STATE_IDLE
        holding = false
        ctxRef = null
        hasPcmFrame = false
        previewToken = 0
    }

    private fun finishPcmSession() {
        val b = remote ?: return
        val sid = sessionId
        if (sid <= 0) return

        stopAudioStreaming()

        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(DESCRIPTOR_SVC)
            data.writeInt(sid)
            b.transact(TRANSACTION_FINISH_PCM, data, reply, 0)
            reply.readException()
        } catch (t: Throwable) {
            Timber.w(t, "finishPcmSession failed")
            cancelAndUnbind()
        } finally {
            try {
                data.recycle()
            } catch (t: Throwable) {
                Timber.w(t, "data.recycle failed")
            }
            try {
                reply.recycle()
            } catch (t: Throwable) {
                Timber.w(t, "reply.recycle failed")
            }
        }
    }

    private fun cancelSession() {
        val b = remote ?: return
        val sid = sessionId
        if (sid <= 0) return

        stopAudioStreaming()

        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(DESCRIPTOR_SVC)
            data.writeInt(sid)
            b.transact(TRANSACTION_CANCEL_SESSION, data, reply, 0)
            reply.readException()
        } catch (t: Throwable) {
            Timber.w(t, "cancelSession failed")
        } finally {
            try {
                data.recycle()
            } catch (t: Throwable) {
                Timber.w(t, "data.recycle failed")
            }
            try {
                reply.recycle()
            } catch (t: Throwable) {
                Timber.w(t, "reply.recycle failed")
            }
        }
    }

    private fun startAudioStreaming(
        service: TrimeInputMethodService,
        token: Int,
    ) {
        stopAudioStreaming()

        val permGranted =
            ContextCompat.checkSelfPermission(service, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        if (!permGranted) {
            val intent =
                Intent(service, MicPermissionActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            try {
                service.startActivity(intent)
            } catch (t: Throwable) {
                Timber.w(t, "Failed to start MicPermissionActivity")
                toast(service, service.getString(R.string.asrkb_client_need_mic_permission))
            }
            unbind()
            return
        }

        audioJob =
            service.lifecycleScope.launch(Dispatchers.IO) {
                val sr = 16000
                val ch = AudioFormat.CHANNEL_IN_MONO
                val fmt = AudioFormat.ENCODING_PCM_16BIT
                val minBuf = AudioRecord.getMinBufferSize(sr, ch, fmt)
                val bytesPerSample = 2
                val chunkBytes = (sr * 200 / 1000) * bytesPerSample
                val bufSize = max(minBuf, chunkBytes * 2)

                fun createAudioRecord(source: Int): AudioRecord? {
                    val rec =
                        try {
                            AudioRecord(
                                source,
                                sr,
                                ch,
                                fmt,
                                bufSize,
                            )
                        } catch (t: Throwable) {
                            Timber.w(t, "AudioRecord construct failed (source=$source)")
                            null
                        }
                    if (rec == null) return null
                    if (rec.state != AudioRecord.STATE_INITIALIZED) {
                        Timber.w("AudioRecord not initialized (source=$source, state=${rec.state})")
                        runCatching { rec.release() }
                        return null
                    }
                    return rec
                }

                fun toastAndUnbind() {
                    service.lifecycleScope.launch {
                        if (previewToken != token) return@launch
                        toast(service, service.getString(R.string.asrkb_err_audio_record_failed))
                        unbind()
                    }
                }

                var usedSource = MediaRecorder.AudioSource.VOICE_RECOGNITION
                var rec = createAudioRecord(usedSource) ?: run {
                    usedSource = MediaRecorder.AudioSource.MIC
                    createAudioRecord(usedSource)
                }
                if (rec == null) {
                    toastAndUnbind()
                    return@launch
                }

                audioRecord = rec
                try {
                    rec.startRecording()
                } catch (t: Throwable) {
                    if (usedSource == MediaRecorder.AudioSource.MIC) {
                        Timber.e(t, "AudioRecord MIC failed")
                        toastAndUnbind()
                        return@launch
                    }

                    Timber.w(t, "AudioRecord start failed, fallback MIC")
                    runCatching { rec.release() }.onFailure { e ->
                        Timber.w(e, "AudioRecord release failed")
                    }

                    usedSource = MediaRecorder.AudioSource.MIC
                    val micRec = createAudioRecord(usedSource)
                    if (micRec == null) {
                        toastAndUnbind()
                        return@launch
                    }
                    audioRecord = micRec
                    rec = micRec
                    try {
                        rec.startRecording()
                    } catch (e: Throwable) {
                        Timber.e(e, "AudioRecord MIC failed")
                        toastAndUnbind()
                        return@launch
                    }
                }

                val chunk = ByteArray(chunkBytes)
                var notifiedRecordingStarted = false
                while (true) {
                    if (previewToken != token || sessionId <= 0 || remote == null) break
                    val n =
                        try {
                            audioRecord?.read(chunk, 0, chunk.size) ?: -1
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
                        VoiceOverlayUiBridge.recordingStarted(token)
                    }
                    writePcmFrame(chunk, n, sr, 1)
                }
            }
    }

    private fun stopAudioStreaming() {
        try {
            audioJob?.cancel()
        } catch (t: Throwable) {
            Timber.w(t, "audioJob.cancel failed")
        } finally {
            audioJob = null
        }

        val rec = audioRecord
        if (rec != null) {
            try {
                rec.stop()
            } catch (t: Throwable) {
                Timber.w(t, "AudioRecord stop failed")
            }
            try {
                rec.release()
            } catch (t: Throwable) {
                Timber.w(t, "AudioRecord release failed")
            }
            audioRecord = null
        }
    }

    private fun writePcmFrame(buf: ByteArray, len: Int, sr: Int, ch: Int) {
        val b = remote ?: return
        val sid = sessionId
        if (sid <= 0) return
        if (len > 0) hasPcmFrame = true

        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(DESCRIPTOR_SVC)
            data.writeInt(sid)
            if (len == buf.size) {
                data.writeByteArray(buf)
            } else {
                data.writeByteArray(buf.copyOf(len))
            }
            data.writeInt(sr)
            data.writeInt(ch)
            b.transact(TRANSACTION_WRITE_PCM, data, reply, 0)
            reply.readException()
        } catch (t: Throwable) {
            Timber.w(t, "writePcm transact failed")
        } finally {
            try {
                data.recycle()
            } catch (t: Throwable) {
                Timber.w(t, "data.recycle failed")
            }
            try {
                reply.recycle()
            } catch (t: Throwable) {
                Timber.w(t, "reply.recycle failed")
            }
        }
    }

    private fun toast(ctx: Context, msg: String) {
        try {
            ContextCompat.getMainExecutor(ctx).execute {
                ctx.toast(msg)
            }
        } catch (t: Throwable) {
            Timber.w(t, "Toast failed")
        }
    }

    private fun mapStartError(ctx: Context, code: Int): String = when (code) {
        -2 -> ctx.getString(R.string.asrkb_err_busy)
        -3 -> ctx.getString(R.string.asrkb_err_feature_disabled)
        -5 -> ctx.getString(R.string.asrkb_err_unsupported)
        else -> ctx.getString(R.string.asrkb_err_start_failed_with_code, code)
    }

    private fun mapCallbackError(ctx: Context, code: Int, msg: String?): String = when (code) {
        403 -> ctx.getString(R.string.asrkb_err_feature_disabled)
        else -> ctx.getString(R.string.asrkb_err_service_error_with_code, code)
    }.let { base ->
        if (msg.isNullOrBlank()) base else "$base: $msg"
    }

    private const val DESCRIPTOR_SVC = "com.brycewg.asrkb.aidl.IExternalSpeechService"
    private const val TRANSACTION_CANCEL_SESSION = IBinder.FIRST_CALL_TRANSACTION + 2
    private const val TRANSACTION_START_PCM_SESSION = IBinder.FIRST_CALL_TRANSACTION + 6
    private const val TRANSACTION_WRITE_PCM = IBinder.FIRST_CALL_TRANSACTION + 7
    private const val TRANSACTION_FINISH_PCM = IBinder.FIRST_CALL_TRANSACTION + 8

    private const val DESCRIPTOR_CB = "com.brycewg.asrkb.aidl.ISpeechCallback"
    private const val CB_ON_STATE = IBinder.FIRST_CALL_TRANSACTION + 0
    private const val CB_ON_PARTIAL = IBinder.FIRST_CALL_TRANSACTION + 1
    private const val CB_ON_FINAL = IBinder.FIRST_CALL_TRANSACTION + 2
    private const val CB_ON_ERROR = IBinder.FIRST_CALL_TRANSACTION + 3
    private const val CB_ON_AMPLITUDE = IBinder.FIRST_CALL_TRANSACTION + 4

    private const val STATE_IDLE = 0
    private const val STATE_RECORDING = 1
    private const val STATE_PROCESSING = 2

    /** finish 发出后等待外部服务 final/error 回调的硬超时。 */
    private const val FINALIZE_TIMEOUT_MS = 15_000L
}
