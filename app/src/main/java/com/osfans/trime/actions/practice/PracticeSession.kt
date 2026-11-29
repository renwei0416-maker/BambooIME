/*
 * SPDX-FileCopyrightText: 2025 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.actions.practice

import android.content.Context
import timber.log.Timber
import kotlin.random.Random

/**
 * 一次练习会话：出题、收键、逐位判定、提示、统计。
 *
 * 刻意不碰 Rime / 编辑框：练习期间按下的字母全部在这里消费掉。
 */
class PracticeSession(
    private val entries: List<PracticeEntry>,
    private val needAux: Boolean,
    order: String = PracticePrefs.ORDER_FREQ,
) {
    /** 出题顺序：[PracticePrefs.ORDER_FREQ] 按字频顺序推进；[PracticePrefs.ORDER_RANDOM] 随机。 */
    var order: String = order
        private set

    /** 按字频时的游标（每次 next() 前进一格）。 */
    private var seqCursor = 0

    /**
     * 错题队列：题号 -> 还差几次连对。
     *
     * 取题时取最早入队的一个并把它移到队尾，这样同一个字不会连着出现两次，
     * 而是穿插在别的字之间复习；连对够 [REVIEW_NEEDED] 次就出队，不再出现。
     */
    private val review = LinkedHashMap<Int, Int>()

    /** 当前这道题是否来自错题队列。 */
    var isReviewing: Boolean = false
        private set

    /** 错题复习时还差几次连对（供界面显示）。 */
    var reviewLeft: Int = 0
        private set

    /** 错题队列长度（调试/显示用）。 */
    val reviewSize: Int get() = review.size
    enum class State { EMPTY, TYPING, CORRECT, WRONG }

    var index: Int = -1
        private set

    var entry: PracticeEntry? = null
        private set

    var typed: String = ""
        private set

    var state: State = State.EMPTY
        private set

    var hintOn: Boolean = false
        private set

    var total: Int = 0
        private set

    var correct: Int = 0
        private set

    /** 期望码：双拼模式 2 码；辅助码模式 dp + 第一个辅助码（仅展示用）。 */
    val expectLength: Int get() = if (entry == null) 0 else 2

    val isEmpty: Boolean get() = entries.isEmpty()

    fun next() {
        if (entries.isEmpty()) {
            state = State.EMPTY
            return
        }
        // 不做错题重练：答错只标红、停在原地；答对由 PracticeGate 自动跳下一题。
        index = if (order == PracticePrefs.ORDER_FREQ) {
            val i = seqCursor % entries.size
            seqCursor++
            i
        } else {
            Random.nextInt(entries.size)
        }
        isReviewing = false
        reviewLeft = 0
        entry = entries[index]
        typed = ""
        state = State.TYPING
        total++
    }

    /** 双拼 / 辅码模式；切换时由 [setAuxMode] 同步，判定与显示必须用同一份。 */
    var auxMode: Boolean = needAux
        private set

    /** 胶囊切换模式时调用：同步判定用的模式并清空当前输入。 */
    fun setAuxMode(aux: Boolean) {
        if (auxMode == aux) return
        auxMode = aux
        resetTyping()
    }

    /** 胶囊切换用：无条件同步（不吃 setAuxMode 的「值相同就返回」短路）。 */
    fun forceAuxMode(aux: Boolean) {
        auxMode = aux
        resetTyping()
    }

    /** 换模式/换方案后清空当前题的输入（答案来源变了）。 */
    fun resetTyping() {
        typed = ""
        state = if (entry == null) State.EMPTY else State.TYPING
    }

    /** 收一个字符；返回是否被消费（非 [a-z] 一律不消费，交给键盘原流程）。 */
    fun input(ch: Char): Boolean {
        val e = entry ?: return false
        val c = ch.lowercaseChar()
        if (c !in 'a'..'z') return false
        if (typed.length >= 2) return true

        val next = typed + c
        typed = next

        if (e.accept(next, auxMode)) {
            val wasCorrect = state == State.CORRECT
            state = State.CORRECT
            correct++
            if (!wasCorrect) onCorrect()
        } else if (e.prefixOk(next, auxMode)) {
            state = State.TYPING
        } else {
            val wasWrong = state == State.WRONG
            state = State.WRONG
            if (!wasWrong) onWrong()
        }
        return true
    }

    /** 答对：不再做错题重练，什么都不用记。 */
    private fun onCorrect() = Unit

    /** 答错：只标红，不重练、不入队。 */
    private fun onWrong() = Unit

    /** 退格只删练习输入；返回是否消费。 */
    fun backspace(): Boolean {
        if (typed.isEmpty()) return false
        typed = typed.dropLast(1)
        val e = entry
        state = when {
            e == null -> State.EMPTY
            typed.isEmpty() -> State.TYPING
            e.accept(typed, auxMode) -> State.CORRECT
            e.prefixOk(typed, auxMode) -> State.TYPING
            else -> State.WRONG
        }
        return true
    }

    fun toggleHint() {
        hintOn = !hintOn
    }

    /** 逐位状态：0 未输入、1 正确、2 错误。 */
    fun charState(pos: Int): Int {
        val e = entry ?: return 0
        val want = if (auxMode) e.bestAux(typed) else e.bestDp(typed)
        if (pos >= typed.length) return 0
        return if (pos < want.length && typed[pos] == want[pos]) 1 else 2
    }

    /** 切换出题顺序：下一次 [next] 起生效，不打断当前题。 */
    fun setOrder(newOrder: String) {
        order = newOrder
    }

    /** 正确码（不含多组辅码的分支）。 */
    fun wantedCode(): String = entry?.let { if (auxMode) it.bestAux(typed) else it.bestDp(typed) } ?: ""

    /** 双拼次码（零声母 2 键音节的「全拼」写法），提示里显示「或 an」；辅助码模式无。 */
    fun altCodes(): List<String> = if (auxMode) emptyList() else (entry?.dpAlts ?: emptyList())

    /** 该字全部合法辅助码，用于提示（多组要全列，用户任一组都算对）。 */
    fun allAuxCodes(): List<String> = entry?.aux ?: emptyList()

    companion object {
        /** 错题要连对几次才出队。 */
        private const val REVIEW_NEEDED = 2

        /** 错题队列上限，超了丢最早的，避免越练越多。 */
        private const val REVIEW_LIMIT = 200

        fun create(context: Context): PracticeSession? {
            if (!PracticePrefs.enabled) return null
            val list = PracticeRepository.entries(context)
            if (list.isEmpty()) {
                Timber.w("practice: no entries for scheme=${PracticePrefs.scheme}")
                return null
            }
            return PracticeSession(list, PracticePrefs.isAuxMode, PracticePrefs.order).also { it.next() }
        }
    }
}
