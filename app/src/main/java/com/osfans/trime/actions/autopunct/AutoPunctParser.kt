/*
 * SPDX-FileCopyrightText: 2026 BambooIME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.actions.autopunct

/**
 * 「自动标点」的纯本地判定：只回答一个问题 —— 光标前这段文字要不要交给标点模型。
 *
 * 这里不碰 InputConnection、不碰协程，便于单独推理与后续加测试。
 */
object AutoPunctParser {
    /** 句子被替换掉的那一段。 */
    data class Segment(
        /** 交给模型的文本，也是要被替换掉的原文（已去掉首部空白）。 */
        val text: String,
        /** text 的 UTF-16 长度，用于改写前的回读校验。 */
        val charCount: Int,
        /** text 的码点数，用于 deleteSurroundingText 与回退记账。 */
        val codePoints: Int,
    )

    private val CLOSING =
        charArrayOf(
            '”', '’', '〞', '"', '」', '』', '】', '》', '〉',
            '）', ')', '］', ']', '｝', '}',
        )

    fun isHanzi(codePoint: Int): Boolean =
        codePoint in 0x3400..0x4DBF ||
            codePoint in 0x4E00..0x9FFF ||
            codePoint in 0xF900..0xFAFF ||
            codePoint in 0x20000..0x3FFFF

    fun hanziCount(text: CharSequence): Int {
        var i = 0
        var n = 0
        while (i < text.length) {
            val cp = Character.codePointAt(text, i)
            if (isHanzi(cp)) n++
            i += Character.charCount(cp)
        }
        return n
    }

    /**
     * @param before 光标前的文本（调用方已限制长度）
     * @param justCommitted 本次刚上屏的文本
     * @return 需要处理的一段；null 表示这次不归我们管
     */
    fun findSegment(
        before: String,
        justCommitted: String,
        enders: Set<String>,
        minHanzi: Int,
        maxHanzi: Int,
        fallbackHanzi: Int,
    ): Segment? {
        if (before.isEmpty()) return null
        val marks = enders.filter { it.isNotEmpty() }
        if (marks.isEmpty()) return null
        val single = marks.filter { it.length == 1 }.map { it[0] }

        var end = before.length
        while (end > 0 && before[end - 1].isWhitespace()) end--
        if (end <= 0) return null

        // 句尾的引号、右括号属于这句话，往前吞掉再找段界
        var i = end - 1
        while (i >= 0 && before[i] in CLOSING) i--

        var start = 0
        while (i >= 0) {
            if (before[i] in single) {
                start = i + 1
                break
            }
            i--
        }
        while (start < end && before[start].isWhitespace()) start++
        if (start >= end) return null

        var text = before.substring(start, end)
        if (hanziCount(text) > maxHanzi) text = tailByHanzi(text, maxHanzi)

        val hanzi = hanziCount(text)
        if (hanzi < minHanzi) return null
        if (!mostlyHanzi(text)) return null

        val hitByCommitted = justCommitted.isNotEmpty() && justCommitted.any { it in single }
        if (!hitByCommitted) {
            if (fallbackHanzi <= 0 || hanzi < fallbackHanzi) return null
        }

        return Segment(text, text.length, text.codePointCount(0, text.length))
    }

    private fun tailByHanzi(text: String, max: Int): String {
        var i = text.length
        var n = 0
        while (i > 0) {
            val cp = Character.codePointBefore(text, i)
            val w = Character.charCount(cp)
            if (isHanzi(cp)) {
                n++
                if (n >= max) return text.substring(i - w)
            }
            i -= w
        }
        return text
    }

    /** 汉字占「非空白字符」的一半以上才处理，避免整段英文/数字被送模型。 */
    private fun mostlyHanzi(text: String): Boolean {
        var total = 0
        var hanzi = 0
        var i = 0
        while (i < text.length) {
            val cp = Character.codePointAt(text, i)
            if (!Character.isWhitespace(cp)) {
                total++
                if (isHanzi(cp)) hanzi++
            }
            i += Character.charCount(cp)
        }
        return total > 0 && hanzi * 2 >= total
    }
}
