package com.osfans.trime.ime.pinyinselector

import android.view.KeyEvent
import com.osfans.trime.core.RimeMessage
import com.osfans.trime.daemon.RimeSession
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class PinyinSelectorController(
    private val rime: RimeSession,
    private val baseLayout: PinyinSelectorLayout,
    private val layoutProvider: (() -> PinyinSelectorLayout)? = null,
    private val physicalWriteBack: (() -> Boolean)? = null,
    /**
     * 万象 Base/Pro 双拼 + T9 + 非「原编码」时返回当前显示档位（QUANPIN / SHUANGPIN）；
     * 此时左侧栏改为「按键组合」模型（列出当前数字键组的合法双拼组合与单键）；
     * 返回 null 时保持原有侧栏模型（原编码 / 官方方案 / 非 T9）。
     */
    private val codeDisplayModeProvider: (() -> CodeDisplayMode?)? = null,
    /**
     * 面板切换/引擎部署期间为 true：左侧栏的同步读取（[rime.run] 会阻塞调用线程等 rime-main）
     * 直接跳过，选择/退格也不接管，避免主线程卡在部署中的引擎上。
     */
    private val inputLocked: () -> Boolean = { false },
) {
    data class PinYinToken(
        val pos: Int,
        val raw: String,
        val pinYin: String,
        val display: String = pinYin,
    )

    enum class Behavior {
        NONE,
        NORMAL,
        SEGMENT,
        SELECT_PINYIN,
        SELECT_CANDIDATE,
        PASSTHROUGH,
    }

    private val inputQueue = ArrayDeque<String>()
    private val selectedQueue = ArrayDeque<PinYinToken>()
    private val behaviorQueue = ArrayDeque<Behavior>()

    /**
     * 「非原编码」按键组合模型里的一次选择：raw 里从 [pos] 开始的原始数字串 [digits]
     * 被等长的方案码 [code] 替换。
     *
     * 按选择先后压栈：退格就是撤销最近一次选择——把 [code] 换回 [digits] 并重新列出该组选项；
     * 栈空后，退格才交还给 Rime 逐字删除编码。
     */
    private data class ComboSelection(val pos: Int, val digits: String, val code: String)

    private val comboSelections = ArrayDeque<ComboSelection>()

    var onCandidatesChanged: ((List<PinYinToken>) -> Unit)? = null

    private var cachedInputString = ""
    private var expectedRaw = ""

    var stateVersion = 0
        private set

    @Volatile
    private var pendingRawSets = 0
    private var messageJob: Job? = null

    companion object {
        const val SEGMENT_KEY_CHAR = '\''
        const val SEGMENT_KEY_CHAR_ALIAS = '1'

        /** T9 键位里承载拼音字母的数字键（1 是分词键，0 不参与拼音取键）。 */
        private const val T9_DIGITS = "23456789"
    }

    private fun currentLayout(): PinyinSelectorLayout = layoutProvider?.invoke() ?: baseLayout

    init {
        messageJob = rime.lifecycleScope.launch {
            rime.run { messageFlow }.collect { message ->
                when (message) {
                    is RimeMessage.CommitTextMessage -> {
                        val text = message.data.text
                        if (!text.isNullOrEmpty()) {
                            clear()
                        }
                    }

                    else -> {}
                }
            }
        }
    }

    fun destroy() {
        messageJob?.cancel()
        messageJob = null
    }

    fun onKeyChar(char: String) {
        if (char.length != 1) return
        val layout = currentLayout()
        stateVersion++
        val c = char[0]
        if (c == SEGMENT_KEY_CHAR_ALIAS && layout.isT9Style) {
            if (!addSegmentToModel()) {
                // Keep the literal alias in the model so it mirrors Rime's raw input.
                inputQueue.add(char)
                cachedInputString += char
                behaviorQueue.add(Behavior.PASSTHROUGH)
            }
            expectedRaw += c
            fireCandidatesChanged()
            return
        }
        inputQueue.add(char)
        cachedInputString += char
        behaviorQueue.add(
            if (layout.isPinyinKeyChar(c)) Behavior.NORMAL else Behavior.PASSTHROUGH,
        )
        expectedRaw += char
        fireCandidatesChanged()
    }

    /**
     * Called after Rime processed a key, so the sidebar model follows any raw
     * input changes made by Rime or other processors (e.g. ids-reverse).
     */
    fun onRimeInputChanged(
        raw: String,
        version: Int = stateVersion,
    ) {
        if (version != stateVersion) return
        if (pendingRawSets > 0) return
        if (raw == expectedRaw) return
        resyncFromRaw(raw)
        fireCandidatesChanged()
    }

    fun onBackspace(): Boolean {
        if (inputLocked()) return false
        if (accurateMode() != null) {
            // 退格先撤销最近一次按键组合选择：把该组的方案码恢复成原始数字串，
            // 左侧栏随之重新列出这一组的选项。没有可撤销的选择时返回 false，
            // 交还给 Rime 按普通退格逐字删除编码。
            return undoComboSelection()
        }
        if (behaviorQueue.isEmpty()) {
            return false
        }
        val layout = currentLayout()
        syncWithRime()
        if (behaviorQueue.isEmpty()) {
            return false
        }
        if (behaviorQueue.last() == Behavior.PASSTHROUGH) {
            // This character did not come from the sidebar's own pinyin model.
            // Let Rime apply its own backspace semantics, e.g. ids-reverse may
            // remove a whole component instead of a single character.
            removeLastOptimistically()
            return false
        }

        var modified = false
        when (val behavior = behaviorQueue.removeLast()) {
            Behavior.SELECT_PINYIN -> {
                if (selectedQueue.isNotEmpty()) {
                    val lastSelected = selectedQueue.last()
                    val code = writtenCode(layout, lastSelected.pinYin, lastSelected.raw)
                    if (!expectedRaw.contains(code)) {
                        behaviorQueue.addLast(behavior)
                        return false
                    }
                    selectedQueue.removeLast()
                    modified = true
                }
            }

            Behavior.SELECT_CANDIDATE -> {
            }

            else -> {
                if (inputQueue.isNotEmpty()) {
                    inputQueue.removeLast()
                    cachedInputString = cachedInputString.dropLast(1)
                    modified = true
                }
            }
        }
        if (modified) {
            stateVersion++
            fireCandidatesChanged()
        }
        return modified
    }

    fun onSegmentKey(): Boolean {
        if (accurateMode() != null) {
            // 让 Rime 自己处理手动分隔符（preedit 会以 ' 保留），侧栏只跟随。
            return false
        }
        if (!addSegmentToModel()) {
            return true
        }
        expectedRaw += SEGMENT_KEY_CHAR
        fireCandidatesChanged()
        return false
    }

    fun isSegmentKeyCode(keyEventCode: Int): Boolean = keyEventCode == KeyEvent.KEYCODE_APOSTROPHE

    fun onSelectPinyin(
        pos: Int,
        raw: String,
        pinYin: String,
    ) {
        if (inputLocked()) return
        if (accurateMode() != null) {
            selectCombo(pos, raw, pinYin)
            return
        }
        val resynced = syncWithRime()
        val token =
            if (resynced) {
                computeCandidates().firstOrNull { it.pinYin == pinYin && it.raw == raw }
                    ?: run {
                        fireCandidatesChanged()
                        return
                    }
            } else {
                PinYinToken(pos, raw, pinYin)
            }
        stateVersion++
        selectedQueue.add(token)
        behaviorQueue.add(Behavior.SELECT_PINYIN)
        updateRimeInput()
        fireCandidatesChanged()
    }

    fun computeCandidates(): List<PinYinToken> {
        if (accurateMode() != null) return comboChoices()
        if (inputQueue.isEmpty()) return emptyList()
        val layout = currentLayout()
        val position = nextSequencePosition(layout)
        if (position >= cachedInputString.length) return emptyList()
        val sequence = cachedInputString.substring(position)
        return PinyinSelectorPinYin.possibleCombinations(sequence, layout).mapNotNull { pinYin ->
            val code = layout.physicalCodeOf(pinYin) ?: return@mapNotNull null
            var raw = sequence.substring(0, minOf(code.length, sequence.length))
            if (sequence.getOrNull(code.length) == SEGMENT_KEY_CHAR) {
                raw += SEGMENT_KEY_CHAR.toString()
            }
            PinYinToken(position, raw, pinYin, display = PinyinSelectorPinYin.displayPinyin(pinYin))
        }
    }

    fun buildRimeInput(): String {
        val input = cachedInputString
        if (selectedQueue.isEmpty()) return input
        val layout = currentLayout()
        val first = selectedQueue.first()
        val last = selectedQueue.last()
        val start = first.pos
        val end = last.pos + last.raw.length
        if (start < 0 || end > input.length) return input
        val result = StringBuilder().append(input.substring(0, start))
        var cursor = start
        val rawTail = input.substring(end)
        var trailingSeparator = false
        for ((index, token) in selectedQueue.withIndex()) {
            if (token.pos > cursor) {
                result.append(input.substring(cursor, token.pos))
            }
            val rawEnd = token.pos + token.raw.length
            if (rawEnd <= input.length && input.regionMatches(
                    token.pos,
                    token.raw,
                    0,
                    token.raw.length,
                )
            ) {
                result.append(writtenCode(layout, token.pinYin, token.raw))
                val separatorNeeded =
                    layout.scheme == PinyinSelectorScheme.FULL ||
                        token.raw.endsWith(SEGMENT_KEY_CHAR.toString())
                if (index == selectedQueue.lastIndex && rawTail.isNotEmpty() && rawTail.all { !it.isLowerCase() }) {
                    trailingSeparator = separatorNeeded
                } else if (separatorNeeded) {
                    result.append(SEGMENT_KEY_CHAR)
                }
            } else {
                result.append(input.substring(token.pos, rawEnd))
            }
            cursor = rawEnd
        }
        result.append(input.substring(end))
        if (trailingSeparator) {
            result.append(SEGMENT_KEY_CHAR)
        }
        return result.toString()
    }

    /**
     * 写回 Rime 的编码。
     *
     * 万象 Base/Pro 双拼的布局转写以键盘上的物理码为准，所以接管时写回物理码
     * （T9 是数字串，14/18 键是键位字母）；其它方案沿用方案码字母。
     */
    private fun writtenCode(layout: PinyinSelectorLayout, pinYin: String, raw: String): String {
        if (physicalWriteBack?.invoke() == true) {
            val physical = raw.removeSuffix(SEGMENT_KEY_CHAR.toString())
            val code = layout.codeMatchingPhysical(pinYin, physical)
            val mapped = code?.let { String(it.map { c -> layout.keyArray[c.code] }.toCharArray()) }
            return mapped ?: layout.physicalCodeOf(pinYin) ?: pinYin
        }
        return layout.codeMatchingPhysical(pinYin, raw)
            ?: PinyinSelectorPinYin.keyCodeOf(pinYin, layout)
            ?: pinYin
    }

    fun updateRimeInput() {
        val input = buildRimeInput()
        expectedRaw = input
        pendingRawSets++
        val job =
            rime.lifecycleScope.launch {
                rime.runOnReady {
                    setRawInput(input)
                }
            }
        job.invokeOnCompletion { pendingRawSets-- }
    }

    fun clear() {
        stateVersion++
        inputQueue.clear()
        selectedQueue.clear()
        behaviorQueue.clear()
        comboSelections.clear()
        cachedInputString = ""
        expectedRaw = ""
        fireCandidatesChanged()
    }

    private fun accurateMode(): CodeDisplayMode? =
        codeDisplayModeProvider?.invoke()?.takeIf { it != CodeDisplayMode.ORIGINAL }

    /**
     * 「非原编码」侧栏模式（万象 Base/Pro 双拼 + T9）：左栏列出当前数字键组「还能怎么选」。
     *
     * 从 raw 里第一个还没提交的数字键开始取前 1~2 个数字：
     * - 两个数字：先列两者键面字母笛卡尔积里、属于该方案合法双拼音节的 2 字母码
     *   （按 d1 字母顺序、每个 d1 字母内按 d2 字母顺序），再列只消费第 1 个数字的单键；
     * - 只剩一个数字：只列该键面字母。
     * 点击后该组数字被替换为所选字母码，下一个还没提交的数字就是新的组首；
     * 左栏同一时刻只显示这一组，选完才推进到下一组。
     */
    private fun comboChoices(): List<PinYinToken> {
        val layout = currentLayout()
        if (!layout.isT9Style) return emptyList()
        val input = cachedInputString
        val pos = input.indexOfFirst { it in T9_DIGITS }
        if (pos < 0) return emptyList()
        val firstLetters = layout.t9KeyLetters(input[pos]) ?: return emptyList()
        val secondLetters = input.getOrNull(pos + 1)?.let { layout.t9KeyLetters(it) }
        val result = ArrayList<PinYinToken>()
        if (secondLetters != null) {
            val valid = PinyinSelectorPinYin.validTwoKeyCodes(layout)
            for (first in firstLetters) {
                for (second in secondLetters) {
                    val code = "$first$second"
                    if (code in valid) {
                        result.add(PinYinToken(pos, input.substring(pos, pos + 2), code))
                    }
                }
            }
        }
        for (letter in firstLetters) {
            result.add(PinYinToken(pos, input[pos].toString(), letter.toString()))
        }
        return result
    }

    /**
     * 点击某个按键组合：把 raw 里这一组的数字（2 位 = 双拼组合，1 位 = 单键）
     * 替换为所选字母码，其余已提交的字母与还没处理的数字都留在原处，
     * 再用 setRawInput 写回 Rime，随后左栏按剩余数字重新分组。
     */
    private fun selectCombo(
        pos: Int,
        raw: String,
        code: String,
    ) {
        val token = comboChoices().firstOrNull { it.pos == pos && it.raw == raw && it.pinYin == code }
        if (token == null) {
            // 残留的旧 token（raw 或方案已变）不写回，只按当前 raw 刷新候选。
            fireCandidatesChanged()
            return
        }
        val input = cachedInputString
        if (pos < 0 || raw.isEmpty() || pos + raw.length > input.length) return
        val newRaw = input.substring(0, pos) + code + input.substring(pos + raw.length)
        if (newRaw == input) {
            fireCandidatesChanged()
            return
        }
        stateVersion++
        cachedInputString = newRaw
        expectedRaw = newRaw
        if (raw.all { it in T9_DIGITS } && code.length == raw.length) {
            comboSelections.addLast(ComboSelection(pos, raw, code))
        }
        pendingRawSets++
        val job =
            rime.lifecycleScope.launch {
                rime.runOnReady {
                    setRawInput(newRaw)
                }
            }
        job.invokeOnCompletion { pendingRawSets-- }
        fireCandidatesChanged()
    }

    /**
     * 「非原编码」按键组合模型下的退格：撤销最近一次选择。
     *
     * 每次点击左侧栏都把「哪一段数字被换成了什么码」压栈；退格按栈序撤回：
     * 把该段方案码换回原始数字串（其余已选/未选内容原样保留），左侧栏重新列出这一组选项。
     * 返回 true 表示这次退格已被接管，调用方会调用 [updateRimeInput] 把恢复后的 raw 写回 Rime；
     * 栈空时返回 false，让 Rime 走普通退格逐字删除编码。
     */
    private fun undoComboSelection(): Boolean {
        while (comboSelections.isNotEmpty()) {
            val selection = comboSelections.removeLast()
            val input = cachedInputString
            val start = selection.pos
            val end = start + selection.code.length
            if (start < 0 || end > input.length) continue
            if (!input.regionMatches(start, selection.code, 0, selection.code.length)) continue
            val restored = input.substring(0, start) + selection.digits + input.substring(end)
            stateVersion++
            cachedInputString = restored
            expectedRaw = restored
            fireCandidatesChanged()
            return true
        }
        return false
    }

    private fun syncWithRime(): Boolean {
        if (pendingRawSets > 0) return false
        if (inputLocked()) return false
        val actual = runCatching { rime.run { getRawInput() } }.getOrNull() ?: return false
        if (actual == expectedRaw) return false
        resyncFromRaw(actual)
        fireCandidatesChanged()
        return true
    }

    private fun resyncFromRaw(raw: String) {
        stateVersion++
        inputQueue.clear()
        selectedQueue.clear()
        behaviorQueue.clear()
        comboSelections.clear()
        cachedInputString = raw
        for (c in raw) {
            inputQueue.add(c.toString())
            behaviorQueue.add(Behavior.PASSTHROUGH)
        }
        expectedRaw = raw
    }

    private fun removeLastOptimistically() {
        stateVersion++
        behaviorQueue.removeLast()
        inputQueue.removeLast()
        cachedInputString = cachedInputString.dropLast(1)
        if (expectedRaw.isNotEmpty()) {
            expectedRaw = expectedRaw.dropLast(1)
        }
        fireCandidatesChanged()
    }

    private fun addSegmentToModel(): Boolean {
        if (inputQueue.isEmpty()) return false
        if (behaviorQueue.lastOrNull() == Behavior.SEGMENT) return false
        if (!hasUnselectedCode(currentLayout())) return false
        stateVersion++
        inputQueue.add(SEGMENT_KEY_CHAR.toString())
        cachedInputString += SEGMENT_KEY_CHAR.toString()
        behaviorQueue.add(Behavior.SEGMENT)
        return true
    }

    private fun hasUnselectedCode(layout: PinyinSelectorLayout): Boolean = cachedInputString.indices.any { idx ->
        layout.isPinyinKeyChar(cachedInputString[idx]) && !isSelected(idx)
    }

    private fun fireCandidatesChanged() {
        onCandidatesChanged?.invoke(computeCandidates())
    }

    private fun nextSequencePosition(layout: PinyinSelectorLayout): Int {
        var pos = 0
        while (pos < cachedInputString.length) {
            if (isSelected(pos)) {
                pos++
                continue
            }
            if (layout.isPinyinKeyChar(cachedInputString[pos])) {
                return pos
            }
            pos++
        }
        return pos
    }

    private fun isSelected(pos: Int): Boolean = selectedQueue.any {
        pos >= it.pos && pos < it.pos + it.raw.length
    }
}
