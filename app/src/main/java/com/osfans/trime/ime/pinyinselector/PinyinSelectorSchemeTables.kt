package com.osfans.trime.ime.pinyinselector

// 本文件由 tools/gen_sidebar_scheme_tables.py 生成，请勿手动修改。
// 数据来源：app/src/main/assets/practice/dp/*.json（打字练习模块的 8 套双拼数据）。
// 声母 / 韵母 / 零声母从练习数据推导；练习数据未覆盖的 van / vn / ii 与零声母 ei / eng
// 按同方案规则补齐。只覆盖有练习数据的 8 套方案（与 CorrectionPrefs.DOUBLE_SCHEMES 一致），
// 其它方案（拼音加加 / 乱序17 / 蓝天 / 大牛 / 万象双拼）保持原样，不做编码转换。

/** 一个双拼方案的编码表（不含全拼）。zero 为零声母整音节 → 主码。 */
internal class DoublePinyinTable(
    val initials: Map<String, Char>,
    val finals: Map<String, Char>,
    val zero: Map<String, String>,
    /** j/q/x/y 后的单韵母 u 是否用 ü（v）键（ju 与 bu 的韵母键不同时为 true）。 */
    val jqxyUmlaut: Boolean,
)

internal object PinyinSelectorSchemeTables {

    /** 自然码（zrm）。 */
    val ZRM = DoublePinyinTable(
        initials = mapOf("b" to 'b', "c" to 'c', "ch" to 'i', "d" to 'd', "f" to 'f', "g" to 'g', "h" to 'h', "j" to 'j', "k" to 'k', "l" to 'l', "m" to 'm', "n" to 'n', "p" to 'p', "q" to 'q', "r" to 'r', "s" to 's', "sh" to 'u', "t" to 't', "w" to 'w', "x" to 'x', "y" to 'y', "z" to 'z', "zh" to 'v'),
        finals = mapOf("a" to 'a', "ai" to 'l', "an" to 'j', "ang" to 'h', "ao" to 'k', "e" to 'e', "ei" to 'z', "en" to 'f', "eng" to 'g', "i" to 'i', "ia" to 'w', "ian" to 'm', "iang" to 'd', "iao" to 'c', "ie" to 'x', "ii" to 'i', "in" to 'n', "ing" to 'y', "iong" to 's', "iu" to 'q', "o" to 'o', "ong" to 's', "ou" to 'b', "u" to 'u', "ua" to 'w', "uai" to 'y', "uan" to 'r', "uang" to 'd', "ue" to 't', "ui" to 'v', "un" to 'p', "uo" to 'o', "v" to 'v', "van" to 'r', "ve" to 't', "vn" to 'p'),
        zero = mapOf("a" to "aa", "ai" to "al", "an" to "aj", "ang" to "ah", "ao" to "ak", "e" to "ee", "ei" to "ez", "en" to "ef", "eng" to "eg", "er" to "er", "o" to "oo", "ou" to "ob"),
        jqxyUmlaut = false,
    )

    /** 小鹤双拼（flypy）。 */
    val FLYPY = DoublePinyinTable(
        initials = mapOf("b" to 'b', "c" to 'c', "ch" to 'i', "d" to 'd', "f" to 'f', "g" to 'g', "h" to 'h', "j" to 'j', "k" to 'k', "l" to 'l', "m" to 'm', "n" to 'n', "p" to 'p', "q" to 'q', "r" to 'r', "s" to 's', "sh" to 'u', "t" to 't', "w" to 'w', "x" to 'x', "y" to 'y', "z" to 'z', "zh" to 'v'),
        finals = mapOf("a" to 'a', "ai" to 'd', "an" to 'j', "ang" to 'h', "ao" to 'c', "e" to 'e', "ei" to 'w', "en" to 'f', "eng" to 'g', "i" to 'i', "ia" to 'x', "ian" to 'm', "iang" to 'l', "iao" to 'n', "ie" to 'p', "ii" to 'i', "in" to 'b', "ing" to 'k', "iong" to 's', "iu" to 'q', "o" to 'o', "ong" to 's', "ou" to 'z', "u" to 'u', "ua" to 'x', "uai" to 'k', "uan" to 'r', "uang" to 'l', "ue" to 't', "ui" to 'v', "un" to 'y', "uo" to 'o', "v" to 'v', "van" to 'r', "ve" to 't', "vn" to 'y'),
        zero = mapOf("a" to "aa", "ai" to "ad", "an" to "aj", "ang" to "ah", "ao" to "ac", "e" to "ee", "ei" to "ew", "en" to "ef", "eng" to "eg", "er" to "er", "o" to "oo", "ou" to "oz"),
        jqxyUmlaut = false,
    )

    /** 搜狗双拼（sogou）。 */
    val SOGOU = DoublePinyinTable(
        initials = mapOf("b" to 'b', "c" to 'c', "ch" to 'i', "d" to 'd', "f" to 'f', "g" to 'g', "h" to 'h', "j" to 'j', "k" to 'k', "l" to 'l', "m" to 'm', "n" to 'n', "p" to 'p', "q" to 'q', "r" to 'r', "s" to 's', "sh" to 'u', "t" to 't', "w" to 'w', "x" to 'x', "y" to 'y', "z" to 'z', "zh" to 'v'),
        finals = mapOf("a" to 'a', "ai" to 'l', "an" to 'j', "ang" to 'h', "ao" to 'k', "e" to 'e', "ei" to 'z', "en" to 'f', "eng" to 'g', "i" to 'i', "ia" to 'w', "ian" to 'm', "iang" to 'd', "iao" to 'c', "ie" to 'x', "ii" to 'i', "in" to 'n', "ing" to 'i', "iong" to 's', "iu" to 'q', "o" to 'o', "ong" to 's', "ou" to 'b', "u" to 'u', "ua" to 'w', "uai" to 'y', "uan" to 'r', "uang" to 'd', "ue" to 't', "ui" to 'v', "un" to 'p', "uo" to 'o', "v" to 'y', "van" to 'r', "ve" to 't', "vn" to 'p'),
        zero = mapOf("a" to "oa", "ai" to "ol", "an" to "oj", "ang" to "oh", "ao" to "ok", "e" to "oe", "ei" to "oz", "en" to "of", "eng" to "og", "er" to "or", "o" to "oo", "ou" to "ob"),
        jqxyUmlaut = true,
    )

    /** 微软双拼（mspy）。 */
    val MICROSOFT = DoublePinyinTable(
        initials = mapOf("b" to 'b', "c" to 'c', "ch" to 'i', "d" to 'd', "f" to 'f', "g" to 'g', "h" to 'h', "j" to 'j', "k" to 'k', "l" to 'l', "m" to 'm', "n" to 'n', "p" to 'p', "q" to 'q', "r" to 'r', "s" to 's', "sh" to 'u', "t" to 't', "w" to 'w', "x" to 'x', "y" to 'y', "z" to 'z', "zh" to 'v'),
        finals = mapOf("a" to 'a', "ai" to 'l', "an" to 'j', "ang" to 'h', "ao" to 'k', "e" to 'e', "ei" to 'z', "en" to 'f', "eng" to 'g', "i" to 'i', "ia" to 'w', "ian" to 'm', "iang" to 'd', "iao" to 'c', "ie" to 'x', "ii" to 'i', "in" to 'n', "ing" to 'i', "iong" to 's', "iu" to 'q', "o" to 'o', "ong" to 's', "ou" to 'b', "u" to 'u', "ua" to 'w', "uai" to 'y', "uan" to 'r', "uang" to 'd', "ue" to 'v', "ui" to 'v', "un" to 'p', "uo" to 'o', "v" to 'y', "van" to 'r', "ve" to 'v', "vn" to 'p'),
        zero = mapOf("a" to "oa", "ai" to "ol", "an" to "oj", "ang" to "oh", "ao" to "ok", "e" to "oe", "ei" to "oz", "en" to "of", "eng" to "og", "er" to "or", "o" to "oo", "ou" to "ob"),
        jqxyUmlaut = true,
    )

    /** 智能ABC（znabc）。 */
    val ZHINENG_ABC = DoublePinyinTable(
        initials = mapOf("b" to 'b', "c" to 'c', "ch" to 'e', "d" to 'd', "f" to 'f', "g" to 'g', "h" to 'h', "j" to 'j', "k" to 'k', "l" to 'l', "m" to 'm', "n" to 'n', "p" to 'p', "q" to 'q', "r" to 'r', "s" to 's', "sh" to 'v', "t" to 't', "w" to 'w', "x" to 'x', "y" to 'y', "z" to 'z', "zh" to 'a'),
        finals = mapOf("a" to 'a', "ai" to 'l', "an" to 'j', "ang" to 'h', "ao" to 'k', "e" to 'e', "ei" to 'q', "en" to 'f', "eng" to 'g', "i" to 'i', "ia" to 'd', "ian" to 'w', "iang" to 't', "iao" to 'z', "ie" to 'x', "ii" to 'i', "in" to 'c', "ing" to 'y', "iong" to 's', "iu" to 'r', "o" to 'o', "ong" to 's', "ou" to 'b', "u" to 'u', "ua" to 'd', "uai" to 'c', "uan" to 'p', "uang" to 't', "ue" to 'm', "ui" to 'm', "un" to 'n', "uo" to 'o', "v" to 'v', "van" to 'p', "ve" to 'm', "vn" to 'n'),
        zero = mapOf("a" to "oa", "ai" to "ol", "an" to "oj", "ang" to "oh", "ao" to "ok", "e" to "oe", "ei" to "oq", "en" to "of", "eng" to "og", "er" to "or", "o" to "oo", "ou" to "ob"),
        jqxyUmlaut = false,
    )

    /** 紫光双拼（ziguang）。 */
    val ZIGUANG = DoublePinyinTable(
        initials = mapOf("b" to 'b', "c" to 'c', "ch" to 'a', "d" to 'd', "f" to 'f', "g" to 'g', "h" to 'h', "j" to 'j', "k" to 'k', "l" to 'l', "m" to 'm', "n" to 'n', "p" to 'p', "q" to 'q', "r" to 'r', "s" to 's', "sh" to 'i', "t" to 't', "w" to 'w', "x" to 'x', "y" to 'y', "z" to 'z', "zh" to 'u'),
        finals = mapOf("a" to 'a', "ai" to 'p', "an" to 'r', "ang" to 's', "ao" to 'q', "e" to 'e', "ei" to 'k', "en" to 'w', "eng" to 't', "i" to 'i', "ia" to 'x', "ian" to 'f', "iang" to 'g', "iao" to 'b', "ie" to 'd', "ii" to 'i', "in" to 'y', "ing" to 'i', "iong" to 'h', "iu" to 'j', "o" to 'o', "ong" to 'h', "ou" to 'z', "u" to 'u', "ua" to 'x', "uai" to 'y', "uan" to 'l', "uang" to 'g', "ue" to 'n', "ui" to 'n', "un" to 'm', "uo" to 'o', "v" to 'v', "van" to 'l', "ve" to 'n', "vn" to 'm'),
        zero = mapOf("a" to "oa", "ai" to "op", "an" to "or", "ang" to "os", "ao" to "oq", "e" to "oe", "ei" to "ok", "en" to "ow", "eng" to "ot", "er" to "oj", "o" to "oo", "ou" to "oz"),
        jqxyUmlaut = true,
    )

    /** 国标双拼（gbpy）。 */
    val GUOBIAO = DoublePinyinTable(
        initials = mapOf("b" to 'b', "c" to 'c', "ch" to 'i', "d" to 'd', "f" to 'f', "g" to 'g', "h" to 'h', "j" to 'j', "k" to 'k', "l" to 'l', "m" to 'm', "n" to 'n', "p" to 'p', "q" to 'q', "r" to 'r', "s" to 's', "sh" to 'u', "t" to 't', "w" to 'w', "x" to 'x', "y" to 'y', "z" to 'z', "zh" to 'v'),
        finals = mapOf("a" to 'a', "ai" to 'k', "an" to 'f', "ang" to 'g', "ao" to 'c', "e" to 'e', "ei" to 'b', "en" to 'r', "eng" to 'h', "i" to 'i', "ia" to 'q', "ian" to 'd', "iang" to 'n', "iao" to 'm', "ie" to 't', "ii" to 'i', "in" to 'l', "ing" to 'j', "iong" to 's', "iu" to 'y', "o" to 'o', "ong" to 's', "ou" to 'p', "u" to 'u', "ua" to 'q', "uai" to 'y', "uan" to 'w', "uang" to 'n', "ue" to 'x', "ui" to 'v', "un" to 'z', "uo" to 'o', "v" to 'v', "van" to 'w', "ve" to 'x', "vn" to 'z'),
        zero = mapOf("a" to "aa", "ai" to "ak", "an" to "af", "ang" to "ag", "ao" to "ac", "e" to "ee", "ei" to "eb", "en" to "er", "eng" to "eh", "er" to "er", "o" to "oo", "ou" to "op"),
        jqxyUmlaut = true,
    )

    /** 首道双拼（sdpy）。 */
    val SHOUDAO = DoublePinyinTable(
        initials = mapOf("b" to 'b', "c" to 'c', "ch" to 'i', "d" to 'd', "f" to 'f', "g" to 'g', "h" to 'h', "j" to 'j', "k" to 'k', "l" to 'l', "m" to 'm', "n" to 'n', "p" to 'p', "q" to 'q', "r" to 'r', "s" to 's', "sh" to 'e', "t" to 't', "w" to 'w', "x" to 'x', "y" to 'y', "z" to 'z', "zh" to 'v'),
        finals = mapOf("a" to 'a', "ai" to 'l', "an" to 'j', "ang" to 'y', "ao" to 'd', "e" to 'e', "ei" to 'm', "en" to 'k', "eng" to 'f', "i" to 'i', "ia" to 'k', "ian" to 'n', "iang" to 'x', "iao" to 'p', "ie" to 'r', "ii" to 'i', "in" to 'c', "ing" to 'g', "iong" to 'h', "iu" to 'q', "o" to 'o', "ong" to 'h', "ou" to 's', "u" to 'u', "ua" to 'w', "uai" to 'g', "uan" to 't', "uang" to 'x', "ue" to 'l', "ui" to 'v', "un" to 'z', "uo" to 'o', "v" to 'v', "van" to 't', "ve" to 'b', "vn" to 'z'),
        zero = mapOf("a" to "aa", "ai" to "ai", "an" to "aj", "ang" to "an", "ao" to "ad", "e" to "ue", "ei" to "ei", "en" to "en", "eng" to "en", "er" to "er", "o" to "oo", "ou" to "ou"),
        jqxyUmlaut = true,
    )
}
