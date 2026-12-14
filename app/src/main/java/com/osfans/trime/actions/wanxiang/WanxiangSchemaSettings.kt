/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.actions.wanxiang

const val WANXIANG_SCHEMA_BASE_26 = "wanxiang"
const val WANXIANG_SCHEMA_BASE_T9 = "wanxiang_t9"
const val WANXIANG_SCHEMA_PRO_26 = "wanxiang_pro"

/**
 * 单个万象方案的页面设置。三套方案（`wanxiang` / `wanxiang_t9` / `wanxiang_pro`）各存一份，
 * 互不串值；值等于官方默认值时不会写进 custom。
 */
data class WanxiangSchemaSettings(
    val pageSize: Int = WanxiangSchemaDefaults.PAGE_SIZE,
    val autoFrequency: Boolean = true,
    val contextualSuggestions: Boolean = false,
    val fuzzy: Set<String> = emptySet(),
    val tipsKey: String = WanxiangSchemaDefaults.TIPS_KEY,
    val reverseKey: String = WanxiangSchemaDefaults.REVERSE_KEY,
    val quickSymbolTrigger: String = WanxiangSchemaDefaults.QUICK_SYMBOL_TRIGGER,
    val quickSymbols: Map<String, String> = WanxiangSchemaDefaults.QUICK_SYMBOLS,
    val partialCommitEnabled: Boolean = WanxiangSchemaDefaults.PARTIAL_COMMIT_ENABLED,
    val firstKey: String = WanxiangSchemaDefaults.FIRST_KEY,
    val lastKey: String = WanxiangSchemaDefaults.LAST_KEY,
)

object WanxiangSchemaDefaults {
    const val PAGE_SIZE = 6
    const val CONTEXTUAL_SUGGESTIONS = false
    const val TIPS_KEY = "comma"
    const val REVERSE_KEY = "`"
    const val QUICK_SYMBOL_TRIGGER = "^([a-z])/$"
    const val QUICK_SYMBOL_TRIGGER_SYMBOL = "/"
    const val PARTIAL_COMMIT_ENABLED = true
    const val FIRST_KEY = "["
    const val LAST_KEY = "]"

    private const val QUICK_SYMBOL_TRIGGER_PREFIX = "^([a-z])"

    /** 用户输入的单个符号 → Rime 键名。设置页只让用户敲符号，避免记 `comma` 这类名字。 */
    private val TIPS_KEY_NAMES: Map<String, String> = linkedMapOf(
        "," to "comma",
        "." to "period",
        ";" to "semicolon",
        ":" to "colon",
        "/" to "slash",
        "\\" to "backslash",
        "`" to "grave",
        "[" to "bracketleft",
        "]" to "bracketright",
        "-" to "minus",
        "=" to "equal",
        "'" to "apostrophe",
        "\"" to "quotedbl",
        "!" to "exclam",
        "@" to "at",
        "#" to "numbersign",
        "$" to "dollar",
        "%" to "percent",
        "^" to "asciicircum",
        "&" to "ampersand",
        "*" to "asterisk",
        "(" to "parenleft",
        ")" to "parenright",
        "_" to "underscore",
        "+" to "plus",
        "{" to "braceleft",
        "}" to "braceright",
        "|" to "bar",
        "<" to "less",
        ">" to "greater",
        "?" to "question",
        "~" to "asciitilde",
        "，" to "comma",
        "。" to "period",
        "；" to "semicolon",
        "：" to "colon",
        "？" to "question",
        "！" to "exclam",
        "（" to "parenleft",
        "）" to "parenright",
        "【" to "bracketleft",
        "】" to "bracketright",
    )

    private val REGEX_META = setOf('\\', '.', '^', '$', '*', '+', '?', '(', ')', '[', ']', '{', '}', '|')

    /** Rime 键名 → 界面显示的符号；不认识的键名原样显示。 */
    fun tipsSymbol(name: String): String =
        TIPS_KEY_NAMES.entries.firstOrNull { it.value == name }?.key ?: name

    /** 界面输入的单个符号 → Rime 键名；不支持的符号返回 null。 */
    fun tipsKeyName(symbol: String): String? = TIPS_KEY_NAMES[symbol]

    /** 把设置页里的单个符号补成官方格式的完整触发正则，并转义正则元字符。 */
    fun quickSymbolTriggerRegex(symbol: String): String = buildString {
        append(QUICK_SYMBOL_TRIGGER_PREFIX)
        symbol.forEach { c ->
            if (c in REGEX_META) append('\\')
            append(c)
        }
        append('$')
    }

    /** 从存储的完整触发正则里取回单个符号；不是官方前缀格式时退回默认 `/`。 */
    fun quickSymbolTriggerSymbol(trigger: String): String {
        if (!trigger.startsWith(QUICK_SYMBOL_TRIGGER_PREFIX) || !trigger.endsWith("$")) {
            return QUICK_SYMBOL_TRIGGER_SYMBOL
        }
        val body = trigger.substring(
            QUICK_SYMBOL_TRIGGER_PREFIX.length,
            trigger.length - 1,
        )
        if (body.isEmpty()) return QUICK_SYMBOL_TRIGGER_SYMBOL
        val symbol = if (body.length == 2 && body[0] == '\\') body.substring(1) else body
        return if (symbol.length == 1) symbol else QUICK_SYMBOL_TRIGGER_SYMBOL
    }

    val QUICK_SYMBOL_LETTERS = listOf(
        "q", "w", "e", "r", "t", "y", "u", "i", "o", "p",
        "a", "s", "d", "f", "g", "h", "j", "k", "l",
        "z", "x", "c", "v", "b", "n", "m",
    )

    /** 官方 Base/Pro `quick_symbol_text/symkey` 默认值。`t` 是真实的 Tab 字符。 */
    val QUICK_SYMBOLS: Map<String, String> = linkedMapOf(
        "q" to "repeat", "w" to "？", "e" to "（", "r" to "）", "t" to "\t",
        "y" to "·", "u" to "『", "i" to "』", "o" to "〖", "p" to "〗",
        "a" to "！", "s" to "……", "d" to "、", "f" to "“", "g" to "”",
        "h" to "‘", "j" to "’", "k" to "【", "l" to "】",
        "z" to "。”", "x" to "？”", "c" to "！”", "v" to "——",
        "b" to "%", "n" to "《", "m" to "》",
    )

    /** Base 26 与九键官方默认 `enable_user_dict: true`，Pro 主 translator 默认关闭。 */
    fun autoFrequencyDefault(schemaId: String): Boolean = schemaId != WANXIANG_SCHEMA_PRO_26

    fun supportsFuzzy(schemaId: String): Boolean = schemaId != WANXIANG_SCHEMA_BASE_T9

    fun supportsQuickSymbols(schemaId: String): Boolean = schemaId != WANXIANG_SCHEMA_BASE_T9

    fun supportsPartialCommit(schemaId: String): Boolean = schemaId != WANXIANG_SCHEMA_BASE_T9

    fun defaults(schemaId: String): WanxiangSchemaSettings = WanxiangSchemaSettings(
        autoFrequency = autoFrequencyDefault(schemaId),
        quickSymbols = QUICK_SYMBOLS,
    )

    /** 把 26 项快速符号映射排成设置页多行编辑框里的文本：每行 `字母=内容`，Tab/反斜杠转义。 */
    fun formatQuickSymbols(settings: WanxiangSchemaSettings): String =
        QUICK_SYMBOL_LETTERS.joinToString("\n") { letter ->
            val value = settings.quickSymbols[letter] ?: QUICK_SYMBOLS.getValue(letter)
            "$letter=${escapeQuickSymbol(value)}"
        }

    /**
     * 解析设置页多行文本；格式不对返回 null，空行忽略，省略的字母沿用官方默认。
     * 每行必须是 `字母=内容`，字母限定 a-z 且不能重复，内容不能为空。
     */
    fun parseQuickSymbols(text: String): Map<String, String>? {
        val result = LinkedHashMap<String, String>()
        QUICK_SYMBOL_LETTERS.forEach { letter ->
            result[letter] = QUICK_SYMBOLS.getValue(letter)
        }
        val seen = mutableSetOf<String>()
        text.lines().forEach { raw ->
            val line = raw.trimEnd('\r')
            if (line.isBlank()) return@forEach
            val eq = line.indexOf('=')
            if (eq <= 0) return null
            val letter = line.substring(0, eq).trim().lowercase()
            if (letter !in QUICK_SYMBOL_LETTERS) return null
            if (!seen.add(letter)) return null
            val value = unescapeQuickSymbol(line.substring(eq + 1))
            if (value.isEmpty()) return null
            result[letter] = value
        }
        return result
    }

    private fun escapeQuickSymbol(value: String): String = buildString {
        value.forEach { c ->
            when (c) {
                '\\' -> append("\\\\")
                '\t' -> append("\\t")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                else -> append(c)
            }
        }
    }

    private fun unescapeQuickSymbol(text: String): String = buildString {
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '\\' && i + 1 < text.length) {
                when (val next = text[i + 1]) {
                    't' -> {
                        append('\t')
                        i += 2
                    }
                    'n' -> {
                        append('\n')
                        i += 2
                    }
                    'r' -> {
                        append('\r')
                        i += 2
                    }
                    '\\' -> {
                        append('\\')
                        i += 2
                    }
                    else -> {
                        append(c)
                        append(next)
                        i += 2
                    }
                }
            } else {
                append(c)
                i += 1
            }
        }
    }

    fun normalize(schemaId: String, settings: WanxiangSchemaSettings): WanxiangSchemaSettings {
        val symbols = QUICK_SYMBOL_LETTERS.associateWith { letter ->
            settings.quickSymbols[letter] ?: QUICK_SYMBOLS.getValue(letter)
        }
        return settings.copy(
            pageSize = settings.pageSize.coerceIn(3, 6),
            fuzzy = if (supportsFuzzy(schemaId)) {
                settings.fuzzy.filterTo(LinkedHashSet()) { it in WanxiangPrefs.FUZZY_KEYS }
            } else {
                emptySet()
            },
            tipsKey = settings.tipsKey.ifBlank { TIPS_KEY },
            reverseKey = settings.reverseKey.ifEmpty { REVERSE_KEY },
            quickSymbolTrigger = quickSymbolTriggerRegex(
                quickSymbolTriggerSymbol(settings.quickSymbolTrigger),
            ),
            quickSymbols = symbols,
            firstKey = settings.firstKey.ifEmpty { FIRST_KEY },
            lastKey = settings.lastKey.ifEmpty { LAST_KEY },
        )
    }
}

/**
 * 纯函数部分：文件名映射、YAML 写入行、设置指纹。方便单元测试，不依赖 Android。
 */
object WanxiangPatch {
    const val BASE_26_CUSTOM = "wanxiang.custom.yaml"
    const val BASE_T9_CUSTOM = "wanxiang_t9.custom.yaml"
    const val PRO_26_CUSTOM = "wanxiang_pro.custom.yaml"

    fun customFileName(schemaId: String): String = when (schemaId) {
        WANXIANG_SCHEMA_BASE_26 -> BASE_26_CUSTOM
        WANXIANG_SCHEMA_BASE_T9 -> BASE_T9_CUSTOM
        WANXIANG_SCHEMA_PRO_26 -> PRO_26_CUSTOM
        else -> error("wanxiang: unknown schemaId=$schemaId")
    }

    fun yamlQuote(value: String): String = buildString {
        append('"')
        value.forEach { c ->
            when (c) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c.code < 0x20) {
                    append("\\u").append(c.code.toString(16).padStart(4, '0'))
                } else {
                    append(c)
                }
            }
        }
        append('"')
    }

    /**
     * 只输出与官方默认不同的设置行（不含 fuzzy，fuzzy 写进 `speller/algebra` 的节点）。
     * 每行已缩进两格，与 `patch:` 下的子键同级。
     */
    fun settingsLines(schemaId: String, raw: WanxiangSchemaSettings): List<String> {
        val s = WanxiangSchemaDefaults.normalize(schemaId, raw)
        val lines = mutableListOf<String>()
        if (s.pageSize != WanxiangSchemaDefaults.PAGE_SIZE) {
            lines += "  menu/page_size: ${s.pageSize}"
        }
        if (s.autoFrequency != WanxiangSchemaDefaults.autoFrequencyDefault(schemaId)) {
            lines += "  translator/enable_user_dict: ${s.autoFrequency}"
        }
        if (s.contextualSuggestions != WanxiangSchemaDefaults.CONTEXTUAL_SUGGESTIONS) {
            lines += "  translator/contextual_suggestions: ${s.contextualSuggestions}"
        }
        if (s.tipsKey != WanxiangSchemaDefaults.TIPS_KEY) {
            lines += "  super_tips/tips_key: ${yamlQuote(s.tipsKey)}"
        }
        if (s.reverseKey != WanxiangSchemaDefaults.REVERSE_KEY) {
            lines += "  wanxiang_lookup/key: ${yamlQuote(s.reverseKey)}"
            if (schemaId != WANXIANG_SCHEMA_BASE_T9) {
                lines += "  wanxiang_reverse/prefix: ${yamlQuote(s.reverseKey)}"
            }
        }
        if (WanxiangSchemaDefaults.supportsQuickSymbols(schemaId)) {
            if (s.quickSymbolTrigger != WanxiangSchemaDefaults.QUICK_SYMBOL_TRIGGER) {
                lines += "  quick_symbol_text/trigger: ${yamlQuote(s.quickSymbolTrigger)}"
            }
            WanxiangSchemaDefaults.QUICK_SYMBOL_LETTERS.forEach { letter ->
                val value = s.quickSymbols[letter] ?: WanxiangSchemaDefaults.QUICK_SYMBOLS.getValue(letter)
                if (value != WanxiangSchemaDefaults.QUICK_SYMBOLS.getValue(letter)) {
                    lines += "  quick_symbol_text/symkey/$letter: ${yamlQuote(value)}"
                }
            }
        }
        if (WanxiangSchemaDefaults.supportsPartialCommit(schemaId)) {
            if (s.partialCommitEnabled != WanxiangSchemaDefaults.PARTIAL_COMMIT_ENABLED) {
                lines += "  partial_commit/control_digits: ${s.partialCommitEnabled}"
            }
            if (s.firstKey != WanxiangSchemaDefaults.FIRST_KEY) {
                lines += "  partial_commit/first_key: ${yamlQuote(s.firstKey)}"
            }
            if (s.lastKey != WanxiangSchemaDefaults.LAST_KEY) {
                lines += "  partial_commit/last_key: ${yamlQuote(s.lastKey)}"
            }
        }
        return lines
    }

    fun fuzzyAlgebraNodes(schemaId: String, fuzzy: Set<String>): List<String> {
        if (!WanxiangSchemaDefaults.supportsFuzzy(schemaId)) return emptyList()
        return WanxiangPrefs.FUZZY_KEYS
            .filter { fuzzy.contains(it) }
            .map { "wanxiang_algebra:/模糊音_$it" }
    }

    fun signature(schemaId: String, raw: WanxiangSchemaSettings): String {
        val s = WanxiangSchemaDefaults.normalize(schemaId, raw)
        val symbols = WanxiangSchemaDefaults.QUICK_SYMBOL_LETTERS
            .joinToString(",") { "$it=${s.quickSymbols[it].orEmpty()}" }
        return listOf(
            schemaId,
            s.pageSize.toString(),
            s.autoFrequency.toString(),
            s.contextualSuggestions.toString(),
            s.fuzzy.sorted().joinToString(","),
            s.tipsKey,
            s.reverseKey,
            s.quickSymbolTrigger,
            symbols,
            s.partialCommitEnabled.toString(),
            s.firstKey,
            s.lastKey,
        ).joinToString("|")
    }
}
