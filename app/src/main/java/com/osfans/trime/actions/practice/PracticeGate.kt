/*
 * SPDX-FileCopyrightText: 2025 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.actions.practice

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import com.osfans.trime.ime.core.TrimeInputMethodService
import timber.log.Timber

/**
 * 练习门禁 + **唯一状态源**。
 *
 * 以前模式、开关、出题顺序分散在面板与设置页各自读写，导致「点了不变、要收起再弹出」。
 * 现在所有改动都必须走 [dispatch]：改状态 → [notifyChanged] → 面板只做一次 render。
 *
 * 调用点（唯一）：`CommonKeyboardActionListener.onKey` 的 `postKeyJob` 里，
 * 在 `BambooActions.handleKey` 之前。返回 true ＝已被练习吃掉，
 * 调用方要把 `shouldReleaseKey` 置 true 并 `return@postKeyJob`，
 * 这样编码既不会进 Rime 组合，也不会被回放上屏。
 */
object PracticeGate {
    /** 面板/设置页能发起的动作。 */
    enum class Action {
        /** 开关（功能面板的格子、设置页 switch 都发这个）。 */
        TOGGLE_ENABLED,

        /** 双击/点「切换」：双拼 ⇄ 辅助码。 */
        TOGGLE_MODE,

        /** 换出题顺序：按字频 ⇄ 随机。 */
        TOGGLE_ORDER,

        /** 下一题。 */
        NEXT,

        /** 显示/隐藏提示。 */
        TOGGLE_HINT,

        /** 退出练习。 */
        EXIT,

        /** 换双拼方案或辅助码方案后重载题库。 */
        RELOAD,
    }

    @Volatile
    var session: PracticeSession? = null
        private set

    /** 状态版本号：任何让面板外观变化的操作都会 +1。 */
    @Volatile
    var revision: Int = 0
        private set

    /** 上次同步时看到的开关值，null 表示还没同步过。 */
    private var lastEnabled: Boolean? = null

    /** 刷新回调；练习条、设置页各自注册，互不覆盖。 */
    private val listeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

    val isRunning: Boolean get() = session != null

    private val mainHandler = Handler(Looper.getMainLooper())

    /** 答对后自动出下一题的定时器（放这里，UI 重建也不会丢）。 */
    private var autoNext: Runnable? = null

    fun bind(onChanged: () -> Unit) {
        if (!listeners.contains(onChanged)) listeners.add(onChanged)
    }

    fun unbind() {
        listeners.clear()
    }

    /** 只移除自己注册的那个回调，别顺手把别人的也清了。 */
    fun unbind(onChanged: () -> Unit) {
        listeners.remove(onChanged)
    }

    // ------------------------------------------------------------------ 动作

    /**
     * 所有状态改动的唯一入口。
     *
     * 返回 true 表示状态确实变了（调用方通常不需要判断，仅便于记录）。
     */
    fun dispatch(action: Action, context: Context? = null): Boolean {
        val ctx = context ?: TrimeInputMethodService.current
        return when (action) {
            Action.TOGGLE_ENABLED -> {
                PracticePrefs.enabled = !PracticePrefs.enabled
                lastEnabled = PracticePrefs.enabled
                if (PracticePrefs.enabled) startOrKeep(ctx) else stopInternal()
                notifyChanged()
                true
            }

            Action.EXIT -> {
                PracticePrefs.enabled = false
                lastEnabled = false
                stopInternal()
                notifyChanged()
                true
            }

            Action.TOGGLE_MODE -> {
                // 先算目标值再落盘，避免「写完 pref 又去读 pref」这种二次读导致的状态漂移。
                // 当前模式以 session 为准（pref 只作新建 session 的初值）。
                val cur = session?.auxMode ?: PracticePrefs.isAuxMode
                val next = !cur
                PracticePrefs.mode = if (next) PracticePrefs.MODE_AUX else PracticePrefs.MODE_DP
                // 换模式＝换答案来源，题库不用重载；但当前这题要重置输入。
                val s = session
                if (s == null) {
                    startOrKeep(ctx)
                } else {
                    s.forceAuxMode(next)
                }
                Timber.d(
                    "practice: TOGGLE_MODE cur=%s next=%s pref=%s session=%s",
                    cur, next, PracticePrefs.mode, session?.auxMode
                )
                notifyChanged()
                true
            }

            Action.TOGGLE_ORDER -> {
                PracticePrefs.order =
                    if (PracticePrefs.order == PracticePrefs.ORDER_FREQ) {
                        PracticePrefs.ORDER_RANDOM
                    } else {
                        PracticePrefs.ORDER_FREQ
                    }
                session?.setOrder(PracticePrefs.order)
                notifyChanged()
                true
            }

            Action.NEXT -> {
                session?.next()
                notifyChanged()
                true
            }

            Action.TOGGLE_HINT -> {
                session?.toggleHint()
                notifyChanged()
                true
            }

            Action.RELOAD -> {
                if (PracticePrefs.enabled) startOrKeep(ctx) else stopInternal()
                notifyChanged()
                true
            }
        }
    }

    /** 从设置页/键盘动作开启练习。题库为空时返回 false。 */
    fun start(context: Context): Boolean = startOrKeep(context)

    /** 关掉练习（保留开关状态由调用方决定）。 */
    fun stop() {
        stopInternal()
        notifyChanged()
    }

    /** 兼容旧调用：按开关状态同步一次。 */
    fun syncFromPrefs(context: Context?) {
        val want = PracticePrefs.enabled
        if (lastEnabled == want && (!want || session != null)) return
        lastEnabled = want
        if (want) startOrKeep(context) else stopInternal()
        notifyChanged()
    }

    /** 换方案后重新载入题库。 */
    fun restart(context: Context?) {
        if (PracticePrefs.enabled) startOrKeep(context) else stopInternal()
        notifyChanged()
    }

    fun next() {
        session?.next()
        notifyChanged()
    }

    fun hint() {
        session?.toggleHint()
        notifyChanged()
    }

    /**
     * 键盘按键入口。
     *
     * @return true 表示练习消费掉了这个按键。返回 true ＝练习消费掉了，不要交给 Rime。
     */
    fun handleKey(
        service: TrimeInputMethodService,
        keyEventCode: Int,
        metaState: Int,
    ): Boolean {
        val s = session ?: return false
        // 界面还没准备好题目时不要吞键，否则会卡在「打不了字也没界面」的死状态
        if (s.entry == null) return false

        if (keyEventCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z) {
            val ch = (keyEventCode - KeyEvent.KEYCODE_A + 'a'.code).toChar()
            val consumed = s.input(ch)
            Timber.d("practice: ch=$ch typed=${s.typed} state=${s.state} consumed=$consumed")
            if (s.state == PracticeSession.State.CORRECT) scheduleAutoNext(s)
            notifyChanged()
            return consumed
        }

        // 退格：只删练习输入；练习输入为空时也吃掉，避免删到正文
        if (keyEventCode == KeyEvent.KEYCODE_DEL) {
            s.backspace()
            notifyChanged()
            return true
        }

        // 空格/回车：练习中直接吃掉，否则会走 Rime 上屏或换行
        if (keyEventCode == KeyEvent.KEYCODE_SPACE || keyEventCode == KeyEvent.KEYCODE_ENTER) {
            return true
        }

        return false
    }

    // ------------------------------------------------------------------ 内部

    private fun startOrKeep(context: Context?): Boolean {
        val ctx = context ?: return session != null
        runCatching { PracticePrefs.init(ctx) }
        var s = PracticeSession.create(ctx)
        if (s == null) {
            // 题库没加载出来（通常是方案数据缺失）：先回退到已验证的小鹤方案重试一次
            Timber.w("practice: create session failed, retry with flypy")
            if (PracticePrefs.scheme != PracticePrefs.SCHEME_FLYPY ||
                PracticePrefs.auxVariant != PracticePrefs.AUX_FLYPY
            ) {
                runCatching { PracticePrefs.scheme = PracticePrefs.SCHEME_FLYPY }
                runCatching { PracticePrefs.auxVariant = PracticePrefs.AUX_FLYPY }
                s = PracticeSession.create(ctx)
            }
            if (s == null) {
                session = null
                runCatching {
                    android.widget.Toast.makeText(
                        ctx,
                        "题库加载失败：请到 设置 → 打字练习 里换回小鹤方案",
                        android.widget.Toast.LENGTH_LONG,
                    ).show()
                }
                return false
            }
        }
        cancelAutoNext()
        session = s
        return true
    }

    private fun stopInternal() {
        cancelAutoNext()
        session = null
    }

    private fun scheduleAutoNext(s: PracticeSession) {
        cancelAutoNext()
        val r = Runnable {
            autoNext = null
            if (session === s) {
                session?.next()
                notifyChanged()
            }
        }
        autoNext = r
        mainHandler.postDelayed(r, AUTO_NEXT_MS)
    }

    private fun cancelAutoNext() {
        autoNext?.let { mainHandler.removeCallbacks(it) }
        autoNext = null
    }

    private fun notifyChanged() {
        revision++
        listeners.forEach { l ->
            runCatching { l.invoke() }.onFailure { Timber.w(it, "practice: notify failed") }
        }
    }

    private const val AUTO_NEXT_MS = 300L
}
