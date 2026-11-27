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
        /** 这次是「没打标点、攒够 N 个字」的兜底触发（调用方据此节流）。 */
        val fallback: Boolean = false,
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

        // 先把光标前那串「句尾符号」剥出来：右引号/右括号 + 段界字符。
        // 注意：刚打完「。」时这一串就是它自己，若不先剥掉，下面的 while 会立刻命中
        // 并算出 start == end，导致「打标点永远不触发、只有攒够 N 字兜底才生效」。
        var tailStart = end
        var sawEnder = false
        while (tailStart > 0) {
            val c = before[tailStart - 1]
            if (c in CLOSING) {
                tailStart--
                continue
            }
            if (c in single) {
                sawEnder = true
                tailStart--
                continue
            }
            break
        }

        // 再往前找上一个段界，它之后就是这一段的开头
        var start = 0
        var i = tailStart - 1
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

        // 命中条件：光标前正好结束了一句（本次上屏带了段界字符）；
        // 否则只有「攒够 fallbackHanzi 个汉字还没打过标点」才兜底补一次。
        val hitByEnder =
            sawEnder || (justCommitted.isNotEmpty() && justCommitted.any { it in single })
        if (!hitByEnder) {
            if (fallbackHanzi <= 0 || hanzi < fallbackHanzi) return null
        }

        return Segment(
            text = text,
            charCount = text.length,
            codePoints = text.codePointCount(0, text.length),
            fallback = !hitByEnder,
        )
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
