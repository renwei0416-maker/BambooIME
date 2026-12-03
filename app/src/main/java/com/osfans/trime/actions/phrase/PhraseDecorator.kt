/*
 * SPDX-FileCopyrightText: 2026 BambooIME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.actions.phrase

import com.osfans.trime.core.CandidateProto
import com.osfans.trime.core.Rime
import com.osfans.trime.core.RimeMessage
import timber.log.Timber

/**
 * 把命中的自定义短语插到候选列表最前面（只插第一条/前几条，不碰 rime 自己的候选）。
 *
 * 两种命中规则：rime 自己有候选时只认完整编码；rime 一条候选都出不来时按编码前缀匹配，
 * 免得非音节编码（`abk`、`tbbz`、单字母）的候选区一直空着。
 *
 * 这是「纯程序」方案的核心：rime 引擎、方案、词典、部署一律不动，只在候选消息进 UI
 * 之前加一层装饰。没启用、没命中、不是第一页时**原样返回同一个对象**，行为与不加这个
 * 模块完全一致。
 *
 * 因为展示位置整体前移了 N 条，所有「按位置选/高亮」的入口都要用这里的映射：
 * - 显示下标 `d < N`：短语，由 [com.osfans.trime.core.Rime] 直接上屏；
 * - 显示下标 `d >= N`：rime 自己的第 `d - N` 条。
 */
object PhraseDecorator {
    private const val TAG = "phrase"

    /** 当前消息里插了几条（0 = 没插，所有映射都退化成原样）。 */
    @Volatile
    var injectedCount: Int = 0
        private set

    /** 插入的短语文本，按显示顺序。 */
    @Volatile
    private var injectedTexts: List<String> = emptyList()

    /** UI 上当前高亮的是哪一个**显示下标**（-1 表示没有）。 */
    @Volatile
    private var uiHighlight: Int = -1

    private var currentInput: String = ""
    private var lastOriginEmpty: Boolean? = null
    private var lastNativeHighlight: Int = -1
    private var hits: List<PhraseEntry> = emptyList()

    /** 消息装饰入口；任何异常都原样放行，绝不让输入法崩。 */
    fun decorate(msg: RimeMessage<*>): RimeMessage<*> =
        try {
            if (!PhrasePrefs.enabled) {
                clear()
                msg
            } else {
                decorateUnsafe(msg)
            }
        } catch (t: Throwable) {
            Timber.e(t, "$TAG: decorate failed")
            clear()
            msg
        }

    private fun decorateUnsafe(msg: RimeMessage<*>): RimeMessage<*> =
        when (msg) {
            is RimeMessage.CandidateMenuMessage -> decorateMenu(msg)
            is RimeMessage.CandidateListMessage -> decorateList(msg)
            is RimeMessage.CommitTextMessage -> {
                // 只要已经有一次上屏，之前的短语状态就作废，避免残留的显示下标误伤下一段输入。
                clear()
                msg
            }
            else -> msg
        }

    private fun decorateMenu(msg: RimeMessage.CandidateMenuMessage): RimeMessage<*> {
        val data = msg.data
        refreshHits(data.candidates.size)
        if (hits.isEmpty() || data.pageNumber != 0) {
            clearInjected()
            return msg
        }
        val merged = mergeCandidates(hits, data.candidates)
        val highlight = mapHighlight(data.highlightedCandidateIndex, hits.size)
        injectedCount = hits.size
        injectedTexts = hits.map { it.text }
        return RimeMessage.CandidateMenuMessage(
            data.copy(candidates = merged, highlightedCandidateIndex = highlight),
        )
    }

    private fun decorateList(msg: RimeMessage.CandidateListMessage): RimeMessage<*> {
        val data = msg.data
        refreshHits(data.candidates.size)
        if (hits.isEmpty()) {
            clearInjected()
            return msg
        }
        val merged = mergeCandidates(hits, data.candidates)
        val highlight = mapHighlight(data.highlighted, hits.size)
        injectedCount = hits.size
        injectedTexts = hits.map { it.text }
        return RimeMessage.CandidateListMessage(
            data.copy(candidates = merged, highlighted = highlight),
        )
    }

    /**
     * 短语在前、rime 候选在后；和短语文本完全相同的 rime 候选去掉（避免同一条出现两次）。
     *
     * rime 一条候选都没有时也照样只放短语：`abk`、`abl`、`tbbz` 这类不是合法音节/简拼的
     * 编码按拼音本来就解析不出候选，此时短语就是唯一候选，不应该因为它「孤零零」而不显示。
     */
    private fun mergeCandidates(
        injected: List<PhraseEntry>,
        origin: Array<CandidateProto>,
    ): Array<CandidateProto> {
        val texts = injected.mapTo(HashSet()) { it.text }
        val kept = origin.filter { it.text !in texts }
        return injected.map { CandidateProto(text = it.text, comment = "自定", type = "phrase", label = "") }
            .toTypedArray() + kept
    }

    /**
     * 按当前输入重算命中。规则：
     * - rime 自己有候选（[originCount] > 0）：只认**完整编码**（`abk` 才出「奥比克」），
     *   避免前缀匹配和 rime 自己的候选抢位置；
     * - rime 一条候选都出不来：按**编码前缀**匹配，`ab` 就能看到 `abk` 的短语（最多 9 条），
     *   否则这种非音节编码的候选区会一直是空的。
     *
     * 缓存键带上「有无候选」，同一输入在两种状态之间切换时会重算。
     */
    private fun refreshHits(originCount: Int) {
        val input = readInput()
        val originEmpty = originCount == 0
        if (input == currentInput && originEmpty == lastOriginEmpty) return
        currentInput = input
        lastOriginEmpty = originEmpty
        hits = if (originEmpty) PhraseStore.lookupPrefix(input) else PhraseStore.lookup(input)
        uiHighlight = 0
        lastNativeHighlight = -1
    }

    private fun readInput(): String =
        runCatching { Rime.getRimeContext().input }.getOrDefault("")

    private fun clearInjected() {
        injectedCount = 0
        injectedTexts = emptyList()
    }

    /**
     * rime 自己移动了高亮（例如硬件方向键、翻页）时按 `native + N` 换算；
     * 没有移动时保持 UI 自己的高亮。
     */
    private fun mapHighlight(native: Int, n: Int): Int {
        if (lastNativeHighlight < 0) {
            lastNativeHighlight = native
            uiHighlight = 0
            return 0
        }
        if (native != lastNativeHighlight) {
            lastNativeHighlight = native
            uiHighlight = if (native < 0) 0 else native + n
        }
        return uiHighlight.coerceAtLeast(0)
    }

    /** 现在是否真的有一批短语插在候选里（开关关掉或已清空时一律为 false）。 */
    fun isActive(): Boolean = PhrasePrefs.enabled && injectedCount > 0

    /** UI 层要求移动高亮：返回是否被短语区接住（true = 不要传给 rime）。 */
    fun onHighlightRequested(displayIndex: Int): Boolean {
        val n = injectedCount
        if (n <= 0 || displayIndex < 0) return false
        uiHighlight = displayIndex
        if (displayIndex < n) return true
        lastNativeHighlight = displayIndex - n
        return false
    }

    /** 当前 UI 高亮的显示下标（供空格/回车判断「是不是要上屏短语」）。 */
    fun highlighted(): Int = if (injectedCount > 0) uiHighlight else -1

    fun phraseTextAt(displayIndex: Int): String? = injectedTexts.getOrNull(displayIndex)

    fun clear() {
        clearInjected()
        uiHighlight = -1
        currentInput = ""
        lastOriginEmpty = null
        lastNativeHighlight = -1
        hits = emptyList()
    }
}
