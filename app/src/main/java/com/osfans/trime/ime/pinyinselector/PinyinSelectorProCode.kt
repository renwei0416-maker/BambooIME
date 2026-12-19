package com.osfans.trime.ime.pinyinselector

/**
 * 万象 Pro 的只读显示转换。
 *
 * Rime 在过滤器跑之前保留「原始键位 \u001f 初始注释」：初始注释逐音节给出真实
 * 拼音与辅助码，原始键位保留用户实际敲下的键数。两者对齐后，按当前双拼方案
 * 逐音节重建显示：
 * - 每个完整音节显示方案码；还没敲完的音节只显示已敲的码位；
 * - 超过方案码长度的键属于辅助码，紧贴在码后显示，下一音节前留一个空格；
 * - 原始键位少一位（退格）时，显示就少一位，不会把后续字母补回来。
 */
internal object PinyinSelectorProCode {
    const val METADATA_SEPARATOR: Char = '\u001f'

    private data class RawGroup(val start: Int, val end: Int)

    private data class CommentSyllable(val pinyin: String, val aux: String)

    fun convert(payload: String, layout: PinyinSelectorLayout): PinyinSelectorPreeditConversion? {
        if (layout.scheme == PinyinSelectorScheme.FULL) return null
        val separator = payload.indexOf(METADATA_SEPARATOR)
        if (separator <= 0 || separator == payload.lastIndex) return null
        val raw = payload.substring(0, separator)
        val comment = payload.substring(separator + 1)
        val groups = rawGroups(raw)
        val syllables = commentSyllables(comment)
        if (groups.isEmpty() || groups.size != syllables.size) return null

        val out = StringBuilder()
        val offsets = IntArray(payload.length + 1)
        var rawPos = 0
        for ((index, group) in groups.withIndex()) {
            while (rawPos < group.start) offsets[rawPos++] = out.length
            if (index > 0) out.append(' ')
            val syllable = syllables[index]
            val code = PinyinSelectorPinYin.keyCodeOf(syllable.pinyin, layout) ?: return null
            if (code.isEmpty()) return null
            val typed = group.end - group.start
            val codeKeys = minOf(typed, code.length)
            for (consumed in 0 until typed) {
                offsets[group.start + consumed] = out.length
                val displayed =
                    if (consumed < codeKeys) {
                        code[consumed]
                    } else {
                        val auxIndex = consumed - codeKeys
                        if (auxIndex < syllable.aux.length) {
                            syllable.aux[auxIndex]
                        } else {
                            raw[group.start + consumed].lowercaseChar()
                        }
                    }
                out.append(displayed)
            }
            rawPos = group.end
        }
        while (rawPos < raw.length) offsets[rawPos++] = out.length
        offsets[separator] = out.length
        for (index in separator + 1..payload.length) offsets[index] = out.length
        offsets[payload.length] = out.length
        return PinyinSelectorPreeditConversion(out.toString(), offsets)
    }

    private fun rawGroups(raw: String): List<RawGroup> {
        val groups = ArrayList<RawGroup>()
        var index = 0
        while (index < raw.length) {
            if (!raw[index].isAsciiKey()) {
                index++
                continue
            }
            val start = index
            while (index < raw.length && raw[index].isAsciiKey()) index++
            groups.add(RawGroup(start, index))
        }
        return groups
    }

    private fun Char.isAsciiKey(): Boolean = this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9'

    private fun commentSyllables(comment: String): List<CommentSyllable> {
        val result = ArrayList<CommentSyllable>()
        for (part in comment.trim().split(Regex("[\\s']+"))) {
            if (part.isEmpty()) continue
            val pinyin = PinyinSelectorPreedit.normalizePinyin(part.substringBefore(';'))
            if (pinyin.isEmpty()) return emptyList()
            val aux = part.substringAfter(';', "").filter { it in 'a'..'z' || it in 'A'..'Z' }.lowercase()
            result.add(CommentSyllable(pinyin, aux))
        }
        return result
    }
}
