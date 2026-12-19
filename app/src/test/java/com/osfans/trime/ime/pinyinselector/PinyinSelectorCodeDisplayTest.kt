// SPDX-FileCopyrightText: 2015 - 2026 Rime community
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.ime.pinyinselector

import com.osfans.trime.actions.wanxiang.WANXIANG_SCHEMA_BASE_26
import com.osfans.trime.actions.wanxiang.WANXIANG_SCHEMA_PRO_26
import com.osfans.trime.actions.wanxiang.WanxiangPrefs
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
class PinyinSelectorCodeDisplayTest :
    StringSpec({

        "all practice double pinyin schemes are known" {
            val practiceSchemes =
                setOf("自然码", "小鹤双拼", "搜狗双拼", "微软双拼", "智能ABC", "紫光双拼", "国标双拼", "首道双拼")
            val labels = PinyinSelectorScheme.entries.filter { it != PinyinSelectorScheme.FULL }.map { it.label }
            labels.toSet() shouldBe practiceSchemes
            for (name in practiceSchemes) {
                PinyinSelectorScheme.fromName(name) shouldNotBe null
            }
            PinyinSelectorScheme.fromName(null) shouldBe null
            PinyinSelectorScheme.fromName("不存在的方案") shouldBe null
            // 打字练习模块里没有编码数据的方案（如万象双拼）保持原样，不做转换。
            PinyinSelectorScheme.fromName("万象双拼") shouldBe null
        }

        "every double pinyin scheme has a layout for each key base" {
            for (scheme in PinyinSelectorScheme.entries) {
                if (scheme == PinyinSelectorScheme.FULL) continue
                for (base in listOf("t9", "14", "18", "26")) {
                    val layout = PinyinSelectorLayout.forKeys(base, scheme)
                    layout.baseKey shouldBe base
                    layout.scheme shouldBe scheme
                    layout.keyName shouldBe "${base}_${scheme.id}"
                    layout.physicalCodeOf("han") shouldNotBe null
                    layout.physicalCodeOf("zhuang") shouldNotBe null
                }
            }
        }

        "double pinyin layouts encode practice-table codes" {
            val flypy = PinyinSelectorLayout.forKeys("26", PinyinSelectorScheme.FLYPY)
            PinyinSelectorPinYin.keyCodesOf("han", flypy) shouldBe listOf("hj")
            PinyinSelectorPinYin.keyCodesOf("an", flypy) shouldBe listOf("aj", "an")
            PinyinSelectorPinYin.keyCodesOf("ju", flypy) shouldBe listOf("ju")
            PinyinSelectorPinYin.keyCodesOf("jue", flypy) shouldBe listOf("jt")
            flypy.physicalCodeOf("an") shouldBe "aj"
            PinyinSelectorLayout.forKeys("t9", PinyinSelectorScheme.FLYPY).physicalCodeOf("a") shouldBe "22"
        }

        "t9 layout expands digits to scheme syllables" {
            val layout = PinyinSelectorLayout.forKeys("t9", PinyinSelectorScheme.FLYPY)
            val candidates = PinyinSelectorPinYin.possibleCombinations("22", layout)
            candidates shouldContain "a"
            val han = PinyinSelectorPinYin.possibleCombinations("45", layout)
            han shouldContain "han"
        }

        "layout resolver follows active schema and preferences" {
            val base = PinyinSelectorLayout.KEY14
            PinyinSelectorLayoutResolver.resolve(base, WANXIANG_SCHEMA_BASE_26, WanxiangPrefs.ENCODE_SHUANGPIN, "小鹤双拼").keyName shouldBe
                "14_flypy"
            PinyinSelectorLayoutResolver.resolve(base, WANXIANG_SCHEMA_PRO_26, WanxiangPrefs.ENCODE_SHUANGPIN, "首道双拼").keyName shouldBe
                "14_shoudao"

            // 官方万象 T9、非万象方案、全拼编码、未知方案（以及练习模块未收录的万象双拼）都保持原样。
            PinyinSelectorLayoutResolver.resolve(base, "wanxiang_t9", WanxiangPrefs.ENCODE_SHUANGPIN, "小鹤双拼") shouldBe
                base
            PinyinSelectorLayoutResolver.resolve(base, "luna_pinyin", WanxiangPrefs.ENCODE_SHUANGPIN, "小鹤双拼") shouldBe
                base
            PinyinSelectorLayoutResolver.resolve(base, null, WanxiangPrefs.ENCODE_SHUANGPIN, "小鹤双拼") shouldBe base
            PinyinSelectorLayoutResolver.resolve(base, WANXIANG_SCHEMA_BASE_26, WanxiangPrefs.ENCODE_QUANPIN, "小鹤双拼") shouldBe
                base
            PinyinSelectorLayoutResolver.resolve(base, WANXIANG_SCHEMA_BASE_26, WanxiangPrefs.ENCODE_SHUANGPIN, "未知方案") shouldBe
                base
            PinyinSelectorLayoutResolver.resolve(base, WANXIANG_SCHEMA_BASE_26, WanxiangPrefs.ENCODE_SHUANGPIN, "万象双拼") shouldBe
                base
        }

        "code display mode parses stored preference values" {
            CodeDisplayMode.fromPref(WanxiangPrefs.CODE_DISPLAY_ORIGINAL) shouldBe CodeDisplayMode.ORIGINAL
            CodeDisplayMode.fromPref(WanxiangPrefs.CODE_DISPLAY_QUANPIN) shouldBe CodeDisplayMode.QUANPIN
            CodeDisplayMode.fromPref(WanxiangPrefs.CODE_DISPLAY_SHUANGPIN) shouldBe CodeDisplayMode.SHUANGPIN
            CodeDisplayMode.fromPref(null) shouldBe CodeDisplayMode.ORIGINAL
            CodeDisplayMode.fromPref("other") shouldBe CodeDisplayMode.ORIGINAL
        }

        "code display and full_pinyin cover wanxiang base/pro shuangpin t9/14/18 and non-original display" {
            // 开启：Base / Pro + 双拼 + 已支持的方案 + T9/14/18 键位 + 全拼或双拼码显示。
            PinyinSelector.shouldEnableFullPinyin(
                WANXIANG_SCHEMA_BASE_26, WanxiangPrefs.ENCODE_SHUANGPIN, WanxiangPrefs.CODE_DISPLAY_QUANPIN, "小鹤双拼", "t9",
            ) shouldBe true
            PinyinSelector.shouldEnableFullPinyin(
                WANXIANG_SCHEMA_PRO_26, WanxiangPrefs.ENCODE_SHUANGPIN, WanxiangPrefs.CODE_DISPLAY_SHUANGPIN, "自然码", "t9",
            ) shouldBe true
            // 14/18 键：编码区三档显示也生效（左侧按键组合选择器仍只在 T9 做，见下）。
            for (base in listOf("14", "18")) {
                for (mode in listOf(WanxiangPrefs.CODE_DISPLAY_QUANPIN, WanxiangPrefs.CODE_DISPLAY_SHUANGPIN)) {
                    PinyinSelector.displayCodeDisplayMode(
                        WANXIANG_SCHEMA_BASE_26, WanxiangPrefs.ENCODE_SHUANGPIN, mode, "小鹤双拼", base,
                    ) shouldBe CodeDisplayMode.fromPref(mode)
                    PinyinSelector.shouldEnableFullPinyin(
                        WANXIANG_SCHEMA_PRO_26, WanxiangPrefs.ENCODE_SHUANGPIN, mode, "自然码", base,
                    ) shouldBe true
                }
            }
            PinyinSelector.displayCodeDisplayMode(
                WANXIANG_SCHEMA_BASE_26, WanxiangPrefs.ENCODE_SHUANGPIN, WanxiangPrefs.CODE_DISPLAY_QUANPIN, "小鹤双拼", "t9",
            ) shouldBe CodeDisplayMode.QUANPIN
            PinyinSelector.displayCodeDisplayMode(
                WANXIANG_SCHEMA_BASE_26, WanxiangPrefs.ENCODE_SHUANGPIN, WanxiangPrefs.CODE_DISPLAY_SHUANGPIN, "小鹤双拼", "14",
            ) shouldBe CodeDisplayMode.SHUANGPIN

            // 不开启：原编码（默认）、全拼编码、26 键位、官方 wanxiang_t9、非万象方案、未知双拼方案。
            PinyinSelector.shouldEnableFullPinyin(
                WANXIANG_SCHEMA_BASE_26, WanxiangPrefs.ENCODE_SHUANGPIN, WanxiangPrefs.CODE_DISPLAY_ORIGINAL, "小鹤双拼", "t9",
            ) shouldBe false
            PinyinSelector.displayCodeDisplayMode(
                WANXIANG_SCHEMA_BASE_26, WanxiangPrefs.ENCODE_SHUANGPIN, WanxiangPrefs.CODE_DISPLAY_ORIGINAL, "小鹤双拼", "14",
            ) shouldBe null
            PinyinSelector.shouldEnableFullPinyin(
                WANXIANG_SCHEMA_BASE_26, WanxiangPrefs.ENCODE_QUANPIN, WanxiangPrefs.CODE_DISPLAY_QUANPIN, "小鹤双拼", "t9",
            ) shouldBe false
            PinyinSelector.shouldEnableFullPinyin(
                WANXIANG_SCHEMA_BASE_26, WanxiangPrefs.ENCODE_QUANPIN, WanxiangPrefs.CODE_DISPLAY_SHUANGPIN, "小鹤双拼", "18",
            ) shouldBe false
            PinyinSelector.shouldEnableFullPinyin(
                WANXIANG_SCHEMA_BASE_26, WanxiangPrefs.ENCODE_SHUANGPIN, WanxiangPrefs.CODE_DISPLAY_SHUANGPIN, "小鹤双拼", "26",
            ) shouldBe false
            PinyinSelector.shouldEnableFullPinyin(
                "wanxiang_t9", WanxiangPrefs.ENCODE_SHUANGPIN, WanxiangPrefs.CODE_DISPLAY_SHUANGPIN, "小鹤双拼", "t9",
            ) shouldBe false
            PinyinSelector.shouldEnableFullPinyin(
                "wanxiang_26", WanxiangPrefs.ENCODE_SHUANGPIN, WanxiangPrefs.CODE_DISPLAY_SHUANGPIN, "小鹤双拼", "t9",
            ) shouldBe false
            PinyinSelector.shouldEnableFullPinyin(
                null, WanxiangPrefs.ENCODE_SHUANGPIN, WanxiangPrefs.CODE_DISPLAY_SHUANGPIN, "小鹤双拼", "t9",
            ) shouldBe false
            PinyinSelector.shouldEnableFullPinyin(
                WANXIANG_SCHEMA_BASE_26, WanxiangPrefs.ENCODE_SHUANGPIN, WanxiangPrefs.CODE_DISPLAY_SHUANGPIN, "万象双拼", "t9",
            ) shouldBe false
            PinyinSelector.shouldEnableFullPinyin(
                WANXIANG_SCHEMA_BASE_26, WanxiangPrefs.ENCODE_SHUANGPIN, WanxiangPrefs.CODE_DISPLAY_QUANPIN, null, "t9",
            ) shouldBe false
            // 14/18 键的左侧按键组合选择器本轮不做：只有 T9 在 SELECTOR_BASE_KEYS 里。
            PinyinSelector.SELECTOR_BASE_KEYS shouldBe setOf("t9")
            PinyinSelector.DISPLAY_BASE_KEYS shouldBe setOf("t9", "14", "18")
        }

        "pro double pinyin code display uses metadata while base and full pinyin keep conversion" {
            for (base in listOf("t9", "14", "18")) {
                PinyinSelector.shouldUseSourcePreedit(
                    WANXIANG_SCHEMA_PRO_26, WanxiangPrefs.ENCODE_SHUANGPIN,
                    WanxiangPrefs.CODE_DISPLAY_SHUANGPIN, "小鹤双拼", base,
                ) shouldBe true
                PinyinSelector.shouldUseSourcePreedit(
                    WANXIANG_SCHEMA_PRO_26, WanxiangPrefs.ENCODE_SHUANGPIN,
                    WanxiangPrefs.CODE_DISPLAY_QUANPIN, "小鹤双拼", base,
                ) shouldBe false
                PinyinSelector.shouldUseSourcePreedit(
                    WANXIANG_SCHEMA_BASE_26, WanxiangPrefs.ENCODE_SHUANGPIN,
                    WanxiangPrefs.CODE_DISPLAY_SHUANGPIN, "小鹤双拼", base,
                ) shouldBe false
            }
            // 不进入编码显示转换的场景保持原有链路。
            PinyinSelector.shouldUseSourcePreedit(
                WANXIANG_SCHEMA_PRO_26, WanxiangPrefs.ENCODE_SHUANGPIN,
                WanxiangPrefs.CODE_DISPLAY_ORIGINAL, "小鹤双拼", "t9",
            ) shouldBe false
            PinyinSelector.shouldUseSourcePreedit(
                WANXIANG_SCHEMA_PRO_26, WanxiangPrefs.ENCODE_SHUANGPIN,
                WanxiangPrefs.CODE_DISPLAY_SHUANGPIN, "小鹤双拼", "26",
            ) shouldBe false
            PinyinSelector.shouldUseSourcePreedit(
                "wanxiang_t9", WanxiangPrefs.ENCODE_SHUANGPIN,
                WanxiangPrefs.CODE_DISPLAY_SHUANGPIN, "小鹤双拼", "t9",
            ) shouldBe false
        }

        "original and full pinyin display show the accurate preedit as-is" {
            val layout = PinyinSelectorLayout.forKeys("t9", PinyinSelectorScheme.ZRM)
            for (mode in listOf(CodeDisplayMode.ORIGINAL, CodeDisplayMode.QUANPIN)) {
                val conversion = PinyinSelectorPreedit.convert("shu ru", layout, mode)
                conversion.text shouldBe "shu ru"
                conversion.mapOffset(0) shouldBe 0
                conversion.mapOffset(3) shouldBe 3
                conversion.mapOffset(6) shouldBe 6
            }
            // 「原编码」的 raw 是物理码时也原样显示，不做任何转换。
            val original = PinyinSelectorPreedit.convert("748 78", layout, CodeDisplayMode.ORIGINAL)
            original.text shouldBe "748 78"
            original.mapOffset(4) shouldBe 4
            // 「全拼」的输入已经是准确全拼（full_pinyin 生成的 preedit），不猜也不改。
            PinyinSelectorPreedit.convert("shuang", layout, CodeDisplayMode.QUANPIN).text shouldBe "shuang"
            val empty = PinyinSelectorPreedit.convert("", layout, CodeDisplayMode.SHUANGPIN)
            empty.text shouldBe ""
            empty.mapOffset(0) shouldBe 0
        }

        "double pinyin display converts accurate syllables into scheme codes and remaps offsets" {
            val flypy = PinyinSelectorLayout.forKeys("t9", PinyinSelectorScheme.FLYPY)
            val conversion = PinyinSelectorPreedit.convert("shu ru", flypy, CodeDisplayMode.SHUANGPIN)
            conversion.text shouldBe "uu ru"
            // raw: s h u ␠ r u   ->  u u ␠ r u
            conversion.mapOffset(0) shouldBe 0
            conversion.mapOffset(1) shouldBe 0
            conversion.mapOffset(2) shouldBe 1
            conversion.mapOffset(3) shouldBe 2
            conversion.mapOffset(4) shouldBe 3
            conversion.mapOffset(5) shouldBe 4
            conversion.mapOffset(6) shouldBe 5

            val zrm = PinyinSelectorLayout.forKeys("18", PinyinSelectorScheme.ZRM)
            PinyinSelectorPreedit.convert("shuang", zrm, CodeDisplayMode.SHUANGPIN).text shouldBe "ud"
            PinyinSelectorPreedit.convert("zhuang", zrm, CodeDisplayMode.SHUANGPIN).text shouldBe "vd"

            val zrmT9 = PinyinSelectorLayout.forKeys("t9", PinyinSelectorScheme.ZRM)
            PinyinSelectorPreedit.convert("shuang", zrmT9, CodeDisplayMode.SHUANGPIN).text shouldBe "ud"
            // 8 套方案的「双拼码」输出都是该方案的两键码，且带声调/ü 的拼音按规范形查表。
            for (scheme in PinyinSelectorScheme.entries) {
                if (scheme == PinyinSelectorScheme.FULL) continue
                val layout = PinyinSelectorLayout.forKeys("t9", scheme)
                val out = PinyinSelectorPreedit.convert("han", layout, CodeDisplayMode.SHUANGPIN).text
                out shouldBe PinyinSelectorPinYin.keyCodeOf("han", layout)
                PinyinSelectorPreedit.convert("lü", layout, CodeDisplayMode.SHUANGPIN).text shouldBe
                    PinyinSelectorPinYin.keyCodeOf("lv", layout)
            }
        }

        "double pinyin display leaves chinese, digits, punctuation and separators untouched" {
            val flypy = PinyinSelectorLayout.forKeys("t9", PinyinSelectorScheme.FLYPY)
            val raw = "shu 你 2 han!"
            val conversion = PinyinSelectorPreedit.convert(raw, flypy, CodeDisplayMode.SHUANGPIN)
            conversion.text shouldBe "uu 你 2 hj!"
            conversion.mapOffset(3) shouldBe 2 // after shu
            conversion.mapOffset(4) shouldBe 3 // 你 unchanged
            conversion.mapOffset(8) shouldBe 7 // start of han
            conversion.mapOffset(11) shouldBe 9 // after han
            conversion.mapOffset(12) shouldBe 10
        }

        "unknown or non syllable text is never guessed" {
            val zrm = PinyinSelectorLayout.forKeys("t9", PinyinSelectorScheme.ZRM)
            // 不在 378 音节表里的字母串原样保留，不做贪心切分。
            PinyinSelectorPreedit.convert("xyz", zrm, CodeDisplayMode.SHUANGPIN).text shouldBe "xyz"
            PinyinSelectorPreedit.convert("shur", zrm, CodeDisplayMode.SHUANGPIN).text shouldBe "shur"
            // 中文/数字不转换。
            PinyinSelectorPreedit.convert("你2", zrm, CodeDisplayMode.SHUANGPIN).text shouldBe "你2"
        }

        "pinyin normalization maps umlaut and strips tones" {
            PinyinSelectorPreedit.normalizePinyin("Lü") shouldBe "lv"
            PinyinSelectorPreedit.normalizePinyin("lǜ") shouldBe "lv"
            PinyinSelectorPreedit.normalizePinyin("lu:") shouldBe "lv"
            PinyinSelectorPreedit.normalizePinyin("shuāng") shouldBe "shuang"
        }

        "wanxiang base key follows the active keyboard layout form" {
            // 18/14 键是万象自己的键位形态，不是侧栏（T9）键盘：不能因为 isSidebarMode=false 就当成 26 键。
            PinyinSelector.baseKeyForLayout(WanxiangPrefs.LAYOUT_9) shouldBe "t9"
            PinyinSelector.baseKeyForLayout(WanxiangPrefs.LAYOUT_14) shouldBe "14"
            PinyinSelector.baseKeyForLayout(WanxiangPrefs.LAYOUT_18) shouldBe "18"
            PinyinSelector.baseKeyForLayout(WanxiangPrefs.LAYOUT_26) shouldBe "26"
            // 不是万象键位形态的键盘：交给原有侧栏判定，不在这里硬编码。
            PinyinSelector.baseKeyForLayout(null) shouldBe null
            PinyinSelector.baseKeyForLayout(123) shouldBe null
        }

        "18 and 14 key layouts convert pinyin with the scheme tables" {
            // 用户实测：18 键万象双拼（小鹤）的 full_pinyin preedit 是「wei le shen me」，
            // 双拼码模式要让编码区显示小鹤键位码，而不是原键面字母（lw / mw）。
            val flypy18 = PinyinSelectorLayout.forKeys("18", PinyinSelectorScheme.FLYPY)
            PinyinSelectorPreedit.convert("wei le shen me", flypy18, CodeDisplayMode.SHUANGPIN).text shouldBe
                "ww le uf me"
            // 全拼模式原样返回准确的全拼 preedit。
            PinyinSelectorPreedit.convert("wei le shen me", flypy18, CodeDisplayMode.QUANPIN).text shouldBe
                "wei le shen me"
            // 14 键同样走方案表，与键位形态（18/14/26）无关。
            val zrm14 = PinyinSelectorLayout.forKeys("14", PinyinSelectorScheme.ZRM)
            PinyinSelectorPreedit.convert("wei le shen me", zrm14, CodeDisplayMode.SHUANGPIN).text shouldBe
                PinyinSelectorPinYin.keyCodesOf("wei", zrm14).first() + " le uf me"
        }

        "t9 backspace truncates the converted code by typed digit count" {
            // 用户实测：T9 万象 Base/Pro 双拼，原始输入 83639474（shen me yi si），
            // 删一位后 Rime 候选未变、full_pinyin preedit 仍是完整拼音，但编码区应逐位缩短。
            val zrmT9 = PinyinSelectorLayout.forKeys("t9", PinyinSelectorScheme.ZRM)
            PinyinSelectorPreedit.convert("shen me yi si", zrmT9, CodeDisplayMode.SHUANGPIN, "83639474").text shouldBe
                "uf me yi si"
            PinyinSelectorPreedit.convert("shen me yi si", zrmT9, CodeDisplayMode.SHUANGPIN, "8363947").text shouldBe
                "uf me yi s"
            PinyinSelectorPreedit.convert("shen me yi si", zrmT9, CodeDisplayMode.SHUANGPIN, "836394").text shouldBe
                "uf me yi"
            PinyinSelectorPreedit.convert("shen me yi si", zrmT9, CodeDisplayMode.SHUANGPIN, "8363").text shouldBe
                "uf me"
            PinyinSelectorPreedit.convert("shen me yi si", zrmT9, CodeDisplayMode.SHUANGPIN, "83").text shouldBe
                "uf"
            PinyinSelectorPreedit.convert("shen me yi si", zrmT9, CodeDisplayMode.SHUANGPIN, "8").text shouldBe
                "u"
        }

        "t9 truncation keeps preedit separators and works in full pinyin mode" {
            val zrmT9 = PinyinSelectorLayout.forKeys("t9", PinyinSelectorScheme.ZRM)
            // 原始输入里的分段符不计入数字；显示仍沿用 preedit 的分隔符。
            PinyinSelectorPreedit.convert("shen me yi si", zrmT9, CodeDisplayMode.SHUANGPIN, "83'63'94'74").text shouldBe
                "uf me yi si"
            PinyinSelectorPreedit.convert("shen me yi si", zrmT9, CodeDisplayMode.SHUANGPIN, "83'63'94'7").text shouldBe
                "uf me yi s"
            // 全拼模式：完整音节原样，截断所在音节按比例保留前缀。
            PinyinSelectorPreedit.convert("shen me yi si", zrmT9, CodeDisplayMode.QUANPIN, "8363947").text shouldBe
                "shen me yi s"
            PinyinSelectorPreedit.convert("shen me yi si", zrmT9, CodeDisplayMode.QUANPIN, "83").text shouldBe
                "shen m"
            PinyinSelectorPreedit.convert("shen me yi si", zrmT9, CodeDisplayMode.QUANPIN, "8").text shouldBe
                "sh"
            // 原编码模式不做任何转换（显示 Rime 自己的 preedit）。
            PinyinSelectorPreedit.convert("shen me yi si", zrmT9, CodeDisplayMode.ORIGINAL, "8363947").text shouldBe
                "shen me yi si"
        }

        "t9 truncation maps offsets to the shortened text" {
            val zrmT9 = PinyinSelectorLayout.forKeys("t9", PinyinSelectorScheme.ZRM)
            val conversion =
                PinyinSelectorPreedit.convert("shen me yi si", zrmT9, CodeDisplayMode.SHUANGPIN, "8363947")
            // 显示 "uf me yi s"：原始偏移 0..3 → "uf"，4 → 空格，5..6 → "me"，…… 11..13 → 末尾 "s"。
            conversion.text shouldBe "uf me yi s"
            conversion.mapOffset(0) shouldBe 0
            conversion.mapOffset(1) shouldBe 0
            conversion.mapOffset(3) shouldBe 1
            conversion.mapOffset(4) shouldBe 2
            conversion.mapOffset(5) shouldBe 3
            conversion.mapOffset(10) shouldBe 8
            conversion.mapOffset(11) shouldBe 9
            conversion.mapOffset(12) shouldBe 9
            conversion.mapOffset(13) shouldBe 10
        }

        "t9 truncation only applies to pure digit raw input" {
            val zrmT9 = PinyinSelectorLayout.forKeys("t9", PinyinSelectorScheme.ZRM)
            // 侧栏点选过组合后原始输入混入字母：保留选择栈行为，不按数字截断。
            val selected =
                PinyinSelectorPreedit.convert("shen me yi si", zrmT9, CodeDisplayMode.SHUANGPIN, "vdme9474")
            selected.text shouldBe
                PinyinSelectorPreedit.convert("shen me yi si", zrmT9, CodeDisplayMode.SHUANGPIN).text
            selected.text shouldBe "uf me yi si"
            // 没有原始输入（或原始输入不是纯数字）时维持原逻辑。
            PinyinSelectorPreedit.convert("shen me yi si", zrmT9, CodeDisplayMode.SHUANGPIN, "").text shouldBe
                "uf me yi si"
            PinyinSelectorPreedit.convert("shen me yi si", zrmT9, CodeDisplayMode.SHUANGPIN, "abc").text shouldBe
                "uf me yi si"
            // 原始输入数字比 preedit 的音节总码长还多（尾巴还没反映到 preedit）：不截断。
            PinyinSelectorPreedit.convert("shen me yi si", zrmT9, CodeDisplayMode.SHUANGPIN, "836394741").text shouldBe
                "uf me yi si"
        }

        "18 and 14 key layouts truncate converted code by typed key letters" {
            // 用户实测：18/14 键万象双拼，只输入 a（零声母整音节「啊」）却显示 aa，退格也不缩短；
            // ufmea（什么啊）回退后仍显示 ufmeaa。原始输入是键位字母，应按已输入字母数截断。
            val flypy18 = PinyinSelectorLayout.forKeys("18", PinyinSelectorScheme.FLYPY)
            PinyinSelectorPreedit.convert("a", flypy18, CodeDisplayMode.SHUANGPIN, "a").text shouldBe "a"
            PinyinSelectorPreedit.convert("a", flypy18, CodeDisplayMode.SHUANGPIN, "aa").text shouldBe "aa"
            PinyinSelectorPreedit.convert("shen me a", flypy18, CodeDisplayMode.SHUANGPIN, "ufmea").text shouldBe
                "uf me a"
            PinyinSelectorPreedit.convert("shen me a", flypy18, CodeDisplayMode.SHUANGPIN, "ufmeaa").text shouldBe
                "uf me aa"
            PinyinSelectorPreedit.convert("shen me a", flypy18, CodeDisplayMode.SHUANGPIN, "ufme").text shouldBe
                "uf me"
            // 同一个根因：e / o 等零声母整音节的方案码也是两位，单字母输入同样要按已输入键数显示。
            PinyinSelectorPreedit.convert("e", flypy18, CodeDisplayMode.SHUANGPIN, "e").text shouldBe "e"
            PinyinSelectorPreedit.convert("o", flypy18, CodeDisplayMode.SHUANGPIN, "o").text shouldBe "o"
            // preedit 仍是完整音节时，按已输入字母数逐位缩短（含音节中间的回退）。
            PinyinSelectorPreedit.convert("wei le shen me", flypy18, CodeDisplayMode.SHUANGPIN, "wwleuf").text shouldBe
                "ww le uf"
            PinyinSelectorPreedit.convert("wei le shen me", flypy18, CodeDisplayMode.SHUANGPIN, "wwleu").text shouldBe
                "ww le u"
            PinyinSelectorPreedit.convert("wei le shen me", flypy18, CodeDisplayMode.SHUANGPIN, "ww").text shouldBe
                "ww"
            PinyinSelectorPreedit.convert("wei le shen me", flypy18, CodeDisplayMode.SHUANGPIN, "wwleufme").text shouldBe
                "ww le uf me"
            // 已输入字母比 preedit 能显示的还多（尾巴还没反映到 preedit）：维持整段转换。
            PinyinSelectorPreedit.convert("wei le shen me", flypy18, CodeDisplayMode.SHUANGPIN, "wwleufmea").text shouldBe
                "ww le uf me"

            val zrm14 = PinyinSelectorLayout.forKeys("14", PinyinSelectorScheme.ZRM)
            PinyinSelectorPreedit.convert("e", zrm14, CodeDisplayMode.SHUANGPIN, "e").text shouldBe "e"
            PinyinSelectorPreedit.convert("o", zrm14, CodeDisplayMode.SHUANGPIN, "o").text shouldBe "o"
            PinyinSelectorPreedit.convert("shen me o", zrm14, CodeDisplayMode.SHUANGPIN, "ufmeo").text shouldBe
                "uf me o"
            // 自然码的 wei 主码是 wz（小鹤是 ww），同样按已输入字母数截断。
            PinyinSelectorPreedit.convert("wei le shen me", zrm14, CodeDisplayMode.SHUANGPIN, "wzleuf").text shouldBe
                "wz le uf"
        }

        "18 and 14 key truncation maps offsets to the shortened text" {
            val flypy18 = PinyinSelectorLayout.forKeys("18", PinyinSelectorScheme.FLYPY)
            val conversion =
                PinyinSelectorPreedit.convert("shen me a", flypy18, CodeDisplayMode.SHUANGPIN, "ufmea")
            conversion.text shouldBe "uf me a"
            // raw: s h e n ␠ m e ␠ a  →  u f ␠ m e ␠ a
            conversion.mapOffset(0) shouldBe 0
            conversion.mapOffset(1) shouldBe 0
            conversion.mapOffset(3) shouldBe 1
            conversion.mapOffset(4) shouldBe 2
            conversion.mapOffset(5) shouldBe 3
            conversion.mapOffset(6) shouldBe 4
            conversion.mapOffset(7) shouldBe 5
            conversion.mapOffset(8) shouldBe 6
            conversion.mapOffset(9) shouldBe 7
        }

        "18 and 14 key layouts mirror typed letters for lua initial abbreviations" {
            // Lua 对单字母简码（按 u 匹配 sh 开头音节等）会输出 sh/zh/ch 这类无法按整音节查表的
            // 片段：显示已输入的那个键位字母，而不是把声母串（两位）显示出来。
            val flypy18 = PinyinSelectorLayout.forKeys("18", PinyinSelectorScheme.FLYPY)
            PinyinSelectorPreedit.convert("sh", flypy18, CodeDisplayMode.SHUANGPIN, "u").text shouldBe "u"
            PinyinSelectorPreedit.convert("shen me sh", flypy18, CodeDisplayMode.SHUANGPIN, "ufmeu").text shouldBe
                "uf me u"
        }

        "18 and 14 key layouts ignore raw input that is not key letters and keep other display modes" {
            val flypy18 = PinyinSelectorLayout.forKeys("18", PinyinSelectorScheme.FLYPY)
            val zrm14 = PinyinSelectorLayout.forKeys("14", PinyinSelectorScheme.ZRM)
            // 没有原始输入、数字或混入其它字符时不截断，维持整段转换。
            PinyinSelectorPreedit.convert("wei le shen me", flypy18, CodeDisplayMode.SHUANGPIN, "").text shouldBe
                "ww le uf me"
            PinyinSelectorPreedit.convert("wei le shen me", flypy18, CodeDisplayMode.SHUANGPIN, "wwleuf1").text shouldBe
                "ww le uf me"
            PinyinSelectorPreedit.convert("wei le shen me", zrm14, CodeDisplayMode.SHUANGPIN, "8363").text shouldBe
                PinyinSelectorPreedit.convert("wei le shen me", zrm14, CodeDisplayMode.SHUANGPIN).text
            // 原始输入里的分段符不计入已输入字母数。
            PinyinSelectorPreedit.convert("wei le shen me", flypy18, CodeDisplayMode.SHUANGPIN, "ww'le'uf").text shouldBe
                "ww le uf"
            // 全拼与原编码模式不按原始输入截断。
            PinyinSelectorPreedit.convert("shen me a", flypy18, CodeDisplayMode.QUANPIN, "ufmea").text shouldBe
                "shen me a"
            PinyinSelectorPreedit.convert("shen me a", flypy18, CodeDisplayMode.ORIGINAL, "ufmea").text shouldBe
                "shen me a"
        }
    })
