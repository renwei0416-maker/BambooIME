package com.osfans.trime.ime.pinyinselector

private val t9KeyMap =
    mapOf(
        '2' to "abc",
        '3' to "def",
        '4' to "ghi",
        '5' to "jkl",
        '6' to "mno",
        '7' to "pqrs",
        '8' to "tuv",
        '9' to "wxyz",
    )

private val key14Map =
    mapOf(
        'q' to "qw",
        'e' to "er",
        't' to "ty",
        'u' to "ui",
        'o' to "op",
        'a' to "as",
        'd' to "df",
        'g' to "gh",
        'j' to "jk",
        'l' to "l",
        'z' to "zx",
        'c' to "cv",
        'b' to "bn",
        'm' to "m",
    )

private val key18Map =
    mapOf(
        'q' to "q",
        'w' to "we",
        'r' to "rt",
        'y' to "y",
        'u' to "u",
        'i' to "io",
        'p' to "p",
        'a' to "a",
        's' to "sd",
        'f' to "fg",
        'h' to "h",
        'j' to "jk",
        'l' to "l",
        'z' to "z",
        'x' to "xc",
        'v' to "v",
        'b' to "bn",
        'm' to "m",
    )

private val key26Map = ('a'..'z').associateWith { it.toString() }


/**
 * 支持侧栏编码转换的双拼方案：只收录打字练习模块 `assets/practice/dp` 里有编码数据的
 * 8 套方案（与 CorrectionPrefs.DOUBLE_SCHEMES 一致）。其它方案（拼音加加 / 乱序17 /
 * 蓝天双拼 / 大牛双拼 / 万象双拼）保持原样，不做转换。
 */
enum class PinyinSelectorScheme(
    val id: String,
    val label: String?,
) {
    FULL("", null),
    ZRM("zrm", "自然码"),
    FLYPY("flypy", "小鹤双拼"),
    SOGOU("sogou", "搜狗双拼"),
    MICROSOFT("microsoft", "微软双拼"),
    ZHINENG_ABC("zhineng_abc", "智能ABC"),
    ZIGUANG("ziguang", "紫光双拼"),
    GUOBIAO("guobiao", "国标双拼"),
    SHOUDAO("shoudao", "首道双拼"),
    ;

    companion object {
        /** 万象「双拼方案」设置项里的名字（[com.osfans.trime.actions.wanxiang.WanxiangPrefs.SCHEMES]）。 */
        fun fromName(name: String?): PinyinSelectorScheme? =
            if (name == null) null else entries.firstOrNull { it.label == name }
    }
}

/**
 * 侧栏/编码区使用的一种「键位 + 双拼方案」组合。
 *
 * 键位基数是 `t9` / `14` / `18` / `26`；后缀是 [PinyinSelectorScheme.id]（全拼没有后缀）。
 */
class PinyinSelectorLayout private constructor(
    val keyName: String,
    val scheme: PinyinSelectorScheme,
    private val keyMap: Map<Char, String>,
) {
    /** 键位基数：`t9` / `14` / `18` / `26`。 */
    val baseKey: String = keyName.substringBefore('_')

    val isT9Style: Boolean
        get() = keyMap === t9KeyMap

    val isFullKeyboard: Boolean
        get() = keyMap === key26Map

    val keyArray: CharArray by lazy {
        CharArray(128) { idx -> idx.toChar() }.also { arr ->
            for ((key, letters) in keyMap) {
                for (c in letters) {
                    arr[c.code] = key
                }
            }
        }
    }

    /** T9 键位下某个数字键的键面字母（`'8'` → `"tuv"`）；其它键位返回 null。 */
    fun t9KeyLetters(digit: Char): String? = if (isT9Style) keyMap[digit] else null

    val pinyinMap: Map<String, List<String>> by lazy {
        buildMap<String, MutableList<String>> {
            for (pinyin in PinyinSelectorPinYin.allPinyin) {
                for (code in PinyinSelectorPinYin.keyCodesOf(pinyin, this@PinyinSelectorLayout)) {
                    val mapped = String(code.map { keyArray[it.code] }.toCharArray())
                    getOrPut(mapped) { mutableListOf() }.add(pinyin)
                }
            }
        }
    }

    fun isPinyinKeyChar(c: Char): Boolean = c in keyMap

    fun physicalCodeOf(pinyin: String): String? = PinyinSelectorPinYin.keyCodeOf(pinyin, this)?.let { code ->
        String(code.map { keyArray[it.code] }.toCharArray())
    }

    fun codeMatchingPhysical(pinyin: String, physical: String): String? = PinyinSelectorPinYin.keyCodesOf(pinyin, this).firstOrNull { code ->
        String(code.map { keyArray[it.code] }.toCharArray()) == physical
    }

    fun withScheme(scheme: PinyinSelectorScheme): PinyinSelectorLayout = forKeys(baseKey, scheme)

    companion object {
        private val keyMaps: Map<String, Map<Char, String>> =
            linkedMapOf(
                "t9" to t9KeyMap,
                "14" to key14Map,
                "18" to key18Map,
                "26" to key26Map,
            )

        val entries: List<PinyinSelectorLayout> =
            buildList {
                for ((base, keyMap) in keyMaps) add(PinyinSelectorLayout(base, PinyinSelectorScheme.FULL, keyMap))
                for (scheme in PinyinSelectorScheme.entries) {
                    if (scheme == PinyinSelectorScheme.FULL) continue
                    for ((base, keyMap) in keyMaps) {
                        add(PinyinSelectorLayout("${base}_${scheme.id}", scheme, keyMap))
                    }
                }
            }

        private val layoutsByKey: Map<String, PinyinSelectorLayout> = entries.associateBy { it.keyName }

        val T9: PinyinSelectorLayout get() = layoutsByKey.getValue("t9")
        val KEY14: PinyinSelectorLayout get() = layoutsByKey.getValue("14")
        val KEY18: PinyinSelectorLayout get() = layoutsByKey.getValue("18")
        val KEY26: PinyinSelectorLayout get() = layoutsByKey.getValue("26")
        val T9_ZRM: PinyinSelectorLayout get() = forKeys("t9", PinyinSelectorScheme.ZRM)
        val T9_FLYPY: PinyinSelectorLayout get() = forKeys("t9", PinyinSelectorScheme.FLYPY)
        val KEY14_ZRM: PinyinSelectorLayout get() = forKeys("14", PinyinSelectorScheme.ZRM)
        val KEY14_FLYPY: PinyinSelectorLayout get() = forKeys("14", PinyinSelectorScheme.FLYPY)
        val KEY18_ZRM: PinyinSelectorLayout get() = forKeys("18", PinyinSelectorScheme.ZRM)
        val KEY18_FLYPY: PinyinSelectorLayout get() = forKeys("18", PinyinSelectorScheme.FLYPY)

        fun fromKey(name: String?): PinyinSelectorLayout = layoutsByKey[name] ?: T9

        fun forKeys(
            base: String,
            scheme: PinyinSelectorScheme,
        ): PinyinSelectorLayout {
            val name = if (scheme == PinyinSelectorScheme.FULL) base else "${base}_${scheme.id}"
            return layoutsByKey[name] ?: T9
        }
    }
}

object PinyinSelectorPinYin {
    val allPinyin =
        setOf(
            "a", "ai", "an", "ang", "ao",
            "b", "ba", "bai", "ban", "bang", "bao", "bei", "ben", "beng", "bi",
            "bian", "biang", "biao", "bie", "bin", "bing", "bo", "bu",
            "c", "ca", "cai", "can", "cang", "cao", "ce", "cen", "ceng", "cha",
            "chai", "chan", "chang", "chao", "che", "chen", "cheng", "chi", "chong", "chou",
            "chu", "chua", "chuai", "chuan", "chuang", "chui", "chun", "chuo", "ci", "cian",
            "ciang", "ciao", "cie", "cii", "cin", "cing", "ciu", "cong", "cou", "cu",
            "cuan", "cui", "cun", "cuo", "cv", "cvan", "cve", "cvn",
            "d", "da", "dai", "dan", "dang", "dao", "de", "dei", "den", "deng",
            "di", "dia", "dian", "diao", "die", "ding", "diu", "dong", "dou", "du",
            "duan", "dui", "dun", "duo",
            "e", "ei", "en", "eng", "er",
            "f", "fa", "fan", "fang", "fei", "fen", "feng", "fiao", "fo", "fou",
            "fu",
            "g", "ga", "gai", "gan", "gang", "gao", "ge", "gei", "gen", "geng",
            "gong", "gou", "gu", "gua", "guai", "guan", "guang", "gui", "gun", "guo",
            "h", "ha", "hai", "han", "hang", "hao", "he", "hei", "hen", "heng",
            "hong", "hou", "hu", "hua", "huai", "huan", "huang", "hui", "hun", "huo",
            "i",
            "j", "ji", "jia", "jian", "jiang", "jiao", "jie", "jin", "jing", "jiong",
            "jiu", "ju", "juan", "jue", "jun",
            "k", "ka", "kai", "kan", "kang", "kao", "ke", "kei", "ken", "keng",
            "kong", "kou", "ku", "kua", "kuai", "kuan", "kuang", "kui", "kun", "kuo",
            "l", "la", "lai", "lan", "lang", "lao", "le", "lei", "leng", "li",
            "lia", "lian", "liang", "liao", "lie", "lin", "ling", "liu", "lo", "long",
            "lou", "lu", "luan", "lun", "luo", "lv", "lve",
            "m", "ma", "mai", "man", "mang", "mao", "me", "mei", "men", "meng",
            "mi", "mian", "miao", "mie", "min", "ming", "miu", "mo", "mou", "mu",
            "n", "na", "nai", "nan", "nang", "nao", "ne", "nei", "nen", "neng",
            "ni", "nian", "niang", "niao", "nie", "nin", "ning", "niu", "nong", "nou",
            "nu", "nuan", "nun", "nuo", "nv", "nve",
            "o", "ou",
            "p", "pa", "pai", "pan", "pang", "pao", "pei", "pen", "peng", "pi",
            "pian", "piao", "pie", "pin", "ping", "po", "pou", "pu",
            "q", "qi", "qia", "qian", "qiang", "qiao", "qie", "qin", "qing", "qiong",
            "qiu", "qu", "quan", "que", "qun",
            "r", "ran", "rang", "rao", "re", "ren", "reng", "ri", "rong", "rou",
            "ru", "rua", "ruan", "rui", "run", "ruo",
            "s", "sa", "sai", "san", "sang", "sao", "se", "sen", "seng", "sha",
            "shai", "shan", "shang", "shao", "she", "shei", "shen", "sheng", "shi", "shou",
            "shu", "shua", "shuai", "shuan", "shuang", "shui", "shun", "shuo", "si", "sian",
            "siang", "siao", "sie", "sii", "sin", "sing", "siu", "song", "sou", "su",
            "suan", "sui", "sun", "suo", "sv", "svan", "sve", "svn",
            "t", "ta", "tai", "tan", "tang", "tao", "te", "tei", "teng", "ti",
            "tian", "tiao", "tie", "ting", "tong", "tou", "tu", "tuan", "tui", "tun",
            "tuo",
            "u",
            "v",
            "w", "wa", "wai", "wan", "wang", "wei", "wen", "weng", "wo", "wu",
            "x", "xi", "xia", "xian", "xiang", "xiao", "xie", "xin", "xing", "xiong",
            "xiu", "xu", "xuan", "xue", "xun",
            "y", "ya", "yan", "yang", "yao", "ye", "yi", "yin", "ying", "yo",
            "yong", "you", "yu", "yuan", "yue", "yun",
            "z", "za", "zai", "zan", "zang", "zao", "ze", "zei", "zen", "zeng",
            "zha", "zhai", "zhan", "zhang", "zhao", "zhe", "zhei", "zhen", "zheng", "zhi",
            "zhong", "zhou", "zhu", "zhua", "zhuai", "zhuan", "zhuang", "zhui", "zhun", "zhuo",
            "zi", "zian", "ziang", "ziao", "zie", "zii", "zin", "zing", "ziu", "zong",
            "zou", "zu", "zuan", "zui", "zun", "zuo", "zv", "zvan", "zve", "zvn",
        )

    internal fun keyCodeOf(pinyin: String, layout: PinyinSelectorLayout): String? =
        keyCodesOf(pinyin, layout).firstOrNull()

    /** 零声母且全拼恰好两键的音节：可以打方案码，也可以直接打全拼（如小鹤 aj / an）。 */
    private val zeroAltPinyin = setOf("ai", "ei", "ao", "ou", "an", "en", "er")

    internal fun keyCodesOf(pinyin: String, layout: PinyinSelectorLayout): List<String> {
        val scheme = layout.scheme
        if (scheme == PinyinSelectorScheme.FULL) return listOf(pinyin)
        val primary = doublePinyinCode(pinyin, scheme) ?: return emptyList()
        val alt = if (pinyin in zeroAltPinyin && primary != pinyin) pinyin else null
        return if (alt != null) listOf(primary, alt) else listOf(primary)
    }

    private val twoKeyCodeCache = HashMap<PinyinSelectorLayout, Set<String>>()

    /**
     * 某布局下所有音节的合法两字母编码（双拼方案码，以及零声母音节的全拼写法），
     * 用于「非原编码」侧栏的按键组合候选：只列得出合法音节的组合，不猜读音。
     */
    internal fun validTwoKeyCodes(layout: PinyinSelectorLayout): Set<String> =
        twoKeyCodeCache.getOrPut(layout) {
            if (layout.scheme == PinyinSelectorScheme.FULL) {
                emptySet()
            } else {
                val result = HashSet<String>()
                for (pinyin in allPinyin) {
                    for (code in keyCodesOf(pinyin, layout)) {
                        if (code.length == 2 && code[0] in 'a'..'z' && code[1] in 'a'..'z') result.add(code)
                    }
                }
                result
            }
        }

    private fun doublePinyinCode(pinyin: String, scheme: PinyinSelectorScheme): String? {
        val table = tableOf(scheme) ?: return null
        table.zero[pinyin]?.let { return it }
        // 单字母缩写（b/c/m/n 以及 i/u/v 等）直接使用单键编码。
        if (pinyin.length == 1) return pinyin
        val initial =
            when {
                pinyin.startsWith("zh") -> "zh"
                pinyin.startsWith("ch") -> "ch"
                pinyin.startsWith("sh") -> "sh"
                else -> pinyin.take(1)
            }
        val initialKey = table.initials[initial] ?: return null
        val rest = pinyin.removePrefix(initial)
        if (rest.isEmpty()) return null
        val finalKey = tableFinalKey(rest, initial, table) ?: return null
        return "$initialKey$finalKey"
    }

    private fun tableOf(scheme: PinyinSelectorScheme): DoublePinyinTable? = when (scheme) {
        PinyinSelectorScheme.ZRM -> PinyinSelectorSchemeTables.ZRM
        PinyinSelectorScheme.FLYPY -> PinyinSelectorSchemeTables.FLYPY
        PinyinSelectorScheme.SOGOU -> PinyinSelectorSchemeTables.SOGOU
        PinyinSelectorScheme.MICROSOFT -> PinyinSelectorSchemeTables.MICROSOFT
        PinyinSelectorScheme.ZHINENG_ABC -> PinyinSelectorSchemeTables.ZHINENG_ABC
        PinyinSelectorScheme.ZIGUANG -> PinyinSelectorSchemeTables.ZIGUANG
        PinyinSelectorScheme.GUOBIAO -> PinyinSelectorSchemeTables.GUOBIAO
        PinyinSelectorScheme.SHOUDAO -> PinyinSelectorSchemeTables.SHOUDAO
        PinyinSelectorScheme.FULL -> null
    }

    /**
     * 韵母键。j/q/x/y 后的单韵母 u 在部分方案（搜狗、微软、紫光、国标、首道）里使用 ü 键；
     * 其余韵母在所有方案里直接按书写形式查表。
     */
    private fun tableFinalKey(rest: String, initial: String, table: DoublePinyinTable): Char? {
        if (table.jqxyUmlaut && rest == "u" && initial.first() in "jqxy") {
            return table.finals["v"] ?: table.finals[rest]
        }
        return table.finals[rest]
    }

    private val searchCaches = HashMap<PinyinSelectorLayout, LinkedHashMap<String, List<String>>>()

    fun possibleCombinations(sequence: String?, layout: PinyinSelectorLayout): List<String> {
        if (sequence.isNullOrBlank()) return emptyList()

        val cache =
            searchCaches.getOrPut(layout) {
                object : LinkedHashMap<String, List<String>>(16, 0.75f, true) {
                    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<String>>): Boolean = size > 32
                }
            }
        cache[sequence]?.let { return it }

        val len = minOf(sequence.length, 6)
        val numChars = CharArray(len)
        for (i in 0 until len) {
            val c = sequence[i]
            numChars[i] = if (c.code < 128) layout.keyArray[c.code] else c
        }
        val numString = String(numChars)

        val result = mutableListOf<String>()
        for (length in numString.length downTo 1) {
            layout.pinyinMap[numString.substring(0, length)]?.let { result.addAll(it) }
        }

        cache[sequence] = result
        return result
    }

    internal fun displayPinyin(pinyin: String): String {
        if ('v' !in pinyin) return pinyin
        return when (pinyin.first()) {
            in "jqxy" -> pinyin.replace('v', 'u')
            in "nlzcs" -> pinyin.replace('v', 'ü')
            else -> pinyin
        }
    }
}
