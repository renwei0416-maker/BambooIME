package com.osfans.trime.link

/**
 * 语音覆盖层 UI 桥接：
 * - 键盘侧注册回调以更新/关闭覆盖层；
 * - 各语音客户端在会话开始/结束时绑定并携带自己的会话令牌；
 * - 旧会话的迟到回调（onDone/onAmplitude/onRecordingStarted）在令牌不匹配时被忽略，
 *   不会清掉或覆盖新会话的覆盖层状态。
 */
object VoiceOverlayUiBridge {
    @Volatile var onRecordingStarted: (() -> Unit)? = null

    @Volatile var onAmplitude: ((Float) -> Unit)? = null

    @Volatile var onDone: (() -> Unit)? = null

    @Volatile
    private var sessionToken: Int = 0

    /** 客户端开始语音会话时把自己持有的会话令牌绑定到 UI 桥上。 */
    fun bindSession(token: Int) {
        sessionToken = token
    }

    fun recordingStarted(token: Int) {
        if (token == sessionToken) {
            runCatching { onRecordingStarted?.invoke() }
        }
    }

    fun amplitude(
        token: Int,
        value: Float,
    ) {
        if (token == sessionToken) {
            runCatching { onAmplitude?.invoke(value) }
        }
    }

    /**
     * 会话正常/异常收尾：只有当前绑定的会话令牌能触发 onDone，随后清空回调。
     * 旧会话迟到的 done 不会影响新会话。
     */
    fun done(token: Int) {
        if (token == 0 || token != sessionToken) return
        runCatching { onDone?.invoke() }
        clear()
    }

    /** 仅在 [token] 仍是当前 UI 会话时清掉它的令牌和回调。 */
    fun clear(token: Int) {
        if (token != 0 && token == sessionToken) clear()
    }

    /**
     * 会话还没建立令牌就同步失败（例如未配置 Key）时使用：
     * 此刻处于主线程 start 调用中，不会和新会话交叠。
     */
    fun finishUnbound() {
        runCatching { onDone?.invoke() }
        clear()
    }

    fun clear() {
        sessionToken = 0
        onRecordingStarted = null
        onAmplitude = null
        onDone = null
    }
}
