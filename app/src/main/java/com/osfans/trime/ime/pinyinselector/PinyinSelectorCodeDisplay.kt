package com.osfans.trime.ime.pinyinselector

import com.osfans.trime.actions.wanxiang.WANXIANG_SCHEMA_BASE_26
import com.osfans.trime.actions.wanxiang.WANXIANG_SCHEMA_PRO_26
import com.osfans.trime.actions.wanxiang.WanxiangPrefs
import java.text.Normalizer

/** 编码区显示方式：原编码 / 全拼 / 双拼码。 */
enum class CodeDisplayMode {
    ORIGINAL,
    QUANPIN,
    SHUANGPIN,
    ;

    companion object {
        fun fromPref(value: String?): CodeDisplayMode =
            when (value) {
                WanxiangPrefs.CODE_DISPLAY_QUANPIN -> QUANPIN
                WanxiangPrefs.CODE_DISPLAY_SHUANGPIN -> SHUANGPIN
                else -> ORIGINAL
            }
    }
}

/**
 * 决定侧栏/编码区用哪种「键位 + 双拼方案」。
 *
 * 只对万象 Base（主方案）与万象 Pro 生效；官方 `wanxiang_t9` 和其它方案保持原样。
 * 纯 JVM 可测：方案 id、编码方式、方案名由调用方传入。
 */
object PinyinSelectorLayoutResolver {
    fun isWanxiangBaseOrPro(schemaId: String?): Boolean =
        schemaId == WANXIANG_SCHEMA_BASE_26 || schemaId == WANXIANG_SCHEMA_PRO_26

    fun resolve(
        base: PinyinSelectorLayout,
        schemaId: String?,
        encode: String?,
        schemeName: String?,
    ): PinyinSelectorLayout {
        if (!isWanxiangBaseOrPro(schemaId)) return base
        if (encode != WanxiangPrefs.ENCODE_SHUANGPIN) return base
        val scheme = PinyinSelectorScheme.fromName(schemeName) ?: return base
        return base.withScheme(scheme)
    }
}

/** 编码区显示转换结果：显示文本 + 原始 UTF-16 偏移 → 显示偏移。 */
internal class PinyinSelectorPreeditConversion(
    val text: String,
    private val offsets: IntArray,
) {
    fun mapOffset(rawOffset: Int): Int = offsets[rawOffset.coerceIn(0, offsets.lastIndex)]
}

/**
 * 编码区显示转换。
 *
 * 显示模式为「全拼 / 双拼码」时，应用会在运行时打开 Rime 的 `full_pinyin`：
 * Rime 内置的 `super_comment_preedit.lua` 用候选 comment 的拼音改写候选 preedit，
 * 因此读到的 preedit 已经是**准确**的全拼音节（音节之间以空格或 `'` 分隔）。
 * 应用不再从按键串猜测拼音：
 * - [CodeDisplayMode.QUANPIN] 与 [CodeDisplayMode.ORIGINAL] 原样显示（identity）；
 * - [CodeDisplayMode.SHUANGPIN] 只把 preedit 里的 ASCII 小写音节日转换成当前双拼方案的方案码，
 *   汉字、数字、标点与分隔符原样保留，偏移按音节长度等比映射。
 *
 * 截断特例：[convert] 额外接收 Rime 的原始输入 [rawInput]，在 preedit 仍给出完整音节时
 * 按已输入的键数截断显示，否则退格后编码区不会逐位缩短：
 * - T9：原始输入是纯数字串（可含分段符），每个数字对应方案码的一位字母；但自定义的
 *   Base/Pro T9 方案不在 Lua 的 `SCHEME_CAPABILITIES` 里，Lua 会把整个音节按全拼 preedit
 *   输出，删掉一位数字时 preedit 仍是完整拼音。侧栏点选过组合后原始输入里会混入字母，
 *   此时不做截断，保留选择栈行为。
 * - 18/14 键：原始输入是方案键位字母（可含分段符），每个字母对应方案码的一位。Rime/Lua
 *   给出的单字母简码（尤其 a/e/o 这类零声母整音节，方案码却是两位）会被方案表整体展开，
 *   只按一个键就会显示两位码、退格也不缩短；因此按已输入字母数截断。
 */
internal object PinyinSelectorPreedit {
    fun convert(
        raw: String,
        layout: PinyinSelectorLayout,
        mode: CodeDisplayMode,
        rawInput: String = "",
    ): PinyinSelectorPreeditConversion {
        if (mode == CodeDisplayMode.ORIGINAL || raw.isEmpty()) return identity(raw)
        // T9：原始输入是纯数字时，按已输入数字数截断显示的方案码/全拼。
        if (layout.isT9Style) {
            val typedDigits = countT9Digits(rawInput)
            if (typedDigits != null) {
                convertT9(raw, layout, mode, typedDigits)?.let { return it }
            }
        } else if (mode == CodeDisplayMode.SHUANGPIN) {
            // 18/14 键：原始输入是键位字母（即方案码本身）。preedit 里的单字母简码（a/e/o 等
            // 零声母整音节）会被方案表整体展开成两位码，按已输入字母数截断后才会随退格缩短。
            val typedLetters = typedSchemeLetters(rawInput)
            if (typedLetters != null) {
                convertByTypedLetters(raw, layout, typedLetters)?.let { return it }
            }
        }
        if (mode != CodeDisplayMode.SHUANGPIN) return identity(raw)
        val out = StringBuilder()
        val offsets = IntArray(raw.length + 1)
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c !in 'a'..'z' && c != 'ü') {
                offsets[i] = out.length
                out.append(c)
                i++
                continue
            }
            var end = i
            while (end < raw.length && (raw[end] in 'a'..'z' || raw[end] == 'ü')) end++
            val outStart = out.length
            val code = PinyinSelectorPinYin.keyCodeOf(normalizePinyin(raw.substring(i, end)), layout)
            if (code.isNullOrEmpty()) {
                for (k in i until end) offsets[k] = out.length
                out.append(raw, i, end)
            } else {
                out.append(code)
                val len = end - i
                for (k in 0..len) offsets[i + k] = outStart + k * code.length / len
            }
            i = end
        }
        offsets[raw.length] = out.length
        return PinyinSelectorPreeditConversion(out.toString(), offsets)
    }

    /**
     * 纯 T9 原始输入里的数字键个数；含字母或其它字符时返回 null（不截断）。
     *
     * `'` 与 `1` 是分段键（`1` 是 `'` 的别名），不计入已输入数字；空格容错跳过。
     */
    private fun countT9Digits(rawInput: String): Int? {
        if (rawInput.isEmpty()) return null
        var count = 0
        for (c in rawInput) {
            when (c) {
                in '2'..'9' -> count++
                '\'', '1', ' ' -> Unit
                else -> return null
            }
        }
        return count.takeIf { it > 0 }
    }

    /**
     * T9 下按已输入数字数截断 preedit。返回 null 表示不需要截断（例如 preedit 无法完整解析
     * 成方案码，或已输入数字足以显示所有完整音节），交由普通转换处理。
     *
     * 每个完整音节消耗该音节方案码长度个数字（双拼通常 2 位）；截断所在音节只显示已输入的
     * 那部分方案码（[CodeDisplayMode.SHUANGPIN]）或按比例截取的全拼前缀（[CodeDisplayMode.QUANPIN]）。
     */
    private fun convertT9(
        raw: String,
        layout: PinyinSelectorLayout,
        mode: CodeDisplayMode,
        typedDigits: Int,
    ): PinyinSelectorPreeditConversion? {
        var totalCodeLength = 0
        var scan = 0
        while (scan < raw.length) {
            val c = raw[scan]
            if (!isPinyinLetter(c)) {
                scan++
                continue
            }
            var end = scan
            while (end < raw.length && isPinyinLetter(raw[end])) end++
            val code = PinyinSelectorPinYin.keyCodeOf(normalizePinyin(raw.substring(scan, end)), layout)
            if (code.isNullOrEmpty()) return null
            totalCodeLength += code.length
            scan = end
        }
        if (totalCodeLength == 0 || typedDigits >= totalCodeLength) return null

        val out = StringBuilder()
        val offsets = IntArray(raw.length + 1)
        val pendingSeparators = ArrayList<Pair<Int, Char>>()
        fun flushSeparators() {
            for ((index, ch) in pendingSeparators) {
                offsets[index] = out.length
                out.append(ch)
            }
            pendingSeparators.clear()
        }

        var remaining = typedDigits
        var cut = false
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (!isPinyinLetter(c)) {
                if (!cut) pendingSeparators.add(i to c)
                i++
                continue
            }
            var end = i
            while (end < raw.length && isPinyinLetter(raw[end])) end++
            if (cut) {
                for (k in i until end) offsets[k] = out.length
                i = end
                continue
            }
            val run = raw.substring(i, end)
            val code = PinyinSelectorPinYin.keyCodeOf(normalizePinyin(run), layout) ?: return null
            if (remaining >= code.length) {
                flushSeparators()
                val outStart = out.length
                val emitted = if (mode == CodeDisplayMode.SHUANGPIN) code else run
                out.append(emitted)
                for (k in i until end) offsets[k] = outStart + (k - i) * emitted.length / (end - i)
                remaining -= code.length
            } else {
                val emitted =
                    if (mode == CodeDisplayMode.SHUANGPIN) {
                        code.take(remaining)
                    } else {
                        val length = ((run.length * remaining + code.length - 1) / code.length).coerceAtLeast(1)
                        run.take(length)
                }
                if (emitted.isNotEmpty()) {
                    flushSeparators()
                    val outStart = out.length
                    out.append(emitted)
                    for (k in i until end) {
                        offsets[k] = (outStart + (k - i) * emitted.length / (end - i)).coerceAtMost(outStart + emitted.length)
                    }
                } else {
                    for (k in i until end) offsets[k] = out.length
                }
                remaining = 0
                cut = true
            }
            i = end
        }
        offsets[raw.length] = out.length
        return PinyinSelectorPreeditConversion(out.toString(), offsets)
    }

    /**
     * 18/14 键的原始输入是已输入的方案键位字母，可能夹有 Rime 自动插入的分段符。
     * 只接受纯小写字母（`'` 与空格不计，也不计入键数）；含其它字符时返回 null（不截断）。
     */
    private fun typedSchemeLetters(rawInput: String): List<Char>? {
        if (rawInput.isEmpty()) return null
        val letters = ArrayList<Char>(rawInput.length)
        for (c in rawInput) {
            when (c) {
                in 'a'..'z' -> letters.add(c)
                '\'', ' ' -> Unit
                else -> return null
            }
        }
        return letters.takeIf { it.isNotEmpty() }
    }

    /**
     * 18/14 键双拼码显示：按已输入字母数截断 preedit 展开后的方案码。
     * 返回 null 表示不需要截断（已输入字母比 preedit 能显示的还多，或 preedit 无法对齐），
     * 交由普通转换处理。
     *
     * 每个完整音节消耗该音节方案码长度的字母；截断所在音节只显示已输入的那部分方案码。
     * Lua 对单字母简码（如 `u` 对应 sh 开头音节）会改写出 `sh` 这类无法按整音节查表的片段，
     * 它没有可展开的完整码：按每个片段消耗 1 个已输入字母原样显示（`sh` → 已输入的 `u`），
     * 其它查不到码的片段按片段长度消耗已输入字母。
     */
    private fun convertByTypedLetters(
        raw: String,
        layout: PinyinSelectorLayout,
        typedLetters: List<Char>,
    ): PinyinSelectorPreeditConversion? {
        val out = StringBuilder()
        val offsets = IntArray(raw.length + 1)
        val pendingSeparators = ArrayList<Pair<Int, Char>>()
        fun flushSeparators() {
            for ((index, ch) in pendingSeparators) {
                offsets[index] = out.length
                out.append(ch)
            }
            pendingSeparators.clear()
        }

        var consumed = 0
        var cut = false
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (!isPinyinLetter(c)) {
                if (!cut) pendingSeparators.add(i to c)
                i++
                continue
            }
            var end = i
            while (end < raw.length && isPinyinLetter(raw[end])) end++
            if (cut) {
                for (k in i until end) offsets[k] = out.length
                i = end
                continue
            }
            val run = raw.substring(i, end)
            val code = PinyinSelectorPinYin.keyCodeOf(normalizePinyin(run), layout)
            val remaining = typedLetters.size - consumed
            val emitted: String
            if (!code.isNullOrEmpty()) {
                if (code.length <= remaining) {
                    emitted = code
                    consumed += code.length
                } else {
                    emitted = code.take(remaining)
                    consumed = typedLetters.size
                    cut = true
                }
            } else {
                val need = if (run == "zh" || run == "ch" || run == "sh") 1 else run.length
                emitted =
                    if (need <= remaining) {
                        typedLetters.subList(consumed, consumed + need).joinToString("")
                    } else {
                        typedLetters.drop(consumed).joinToString("")
                    }
                consumed += emitted.length
                if (need > remaining) cut = true
            }
            if (emitted.isNotEmpty()) {
                flushSeparators()
                val outStart = out.length
                out.append(emitted)
                for (k in i until end) {
                    offsets[k] =
                        (outStart + (k - i) * emitted.length / (end - i))
                            .coerceAtMost(outStart + emitted.length)
                }
            } else {
                for (k in i until end) offsets[k] = out.length
            }
            i = end
        }
        // 已输入字母比 preedit 能显示的还多（尾巴还没反映到 preedit）：不截断。
        if (consumed < typedLetters.size) return null
        offsets[raw.length] = out.length
        return PinyinSelectorPreeditConversion(out.toString(), offsets)
    }

    private fun isPinyinLetter(c: Char): Boolean = c in 'a'..'z' || c == 'ü'

    fun normalizePinyin(pinyin: String): String {
        val mapped = pinyin.lowercase().replace("u:", "v").replace('ü', 'v')
        // 兼容分解式写法（u + 组合分音符），统一成 v 后再去掉残留的组合音标。
        return Normalizer.normalize(mapped, Normalizer.Form.NFD)
            .replace("u\u0308", "v")
            .replace(Regex("\\p{Mn}+"), "")
            .filter { it in 'a'..'z' }
    }


    private fun identity(raw: String): PinyinSelectorPreeditConversion = PinyinSelectorPreeditConversion(raw, IntArray(raw.length + 1) { it })
}
