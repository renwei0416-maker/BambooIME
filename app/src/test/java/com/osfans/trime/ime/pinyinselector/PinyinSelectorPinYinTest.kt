// SPDX-FileCopyrightText: 2015 - 2026 Rime community
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.ime.pinyinselector

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe

class PinyinSelectorPinYinTest :
    StringSpec({

        "layouts parse from key names" {
            PinyinSelectorLayout.fromKey("t9") shouldBe PinyinSelectorLayout.T9
            PinyinSelectorLayout.fromKey("14") shouldBe PinyinSelectorLayout.KEY14
            PinyinSelectorLayout.fromKey("18") shouldBe PinyinSelectorLayout.KEY18
            PinyinSelectorLayout.fromKey("t9_zrm") shouldBe PinyinSelectorLayout.T9_ZRM
            PinyinSelectorLayout.fromKey("t9_flypy") shouldBe PinyinSelectorLayout.T9_FLYPY
            PinyinSelectorLayout.fromKey("14_zrm") shouldBe PinyinSelectorLayout.KEY14_ZRM
            PinyinSelectorLayout.fromKey("14_flypy") shouldBe PinyinSelectorLayout.KEY14_FLYPY
            PinyinSelectorLayout.fromKey("18_zrm") shouldBe PinyinSelectorLayout.KEY18_ZRM
            PinyinSelectorLayout.fromKey("18_flypy") shouldBe PinyinSelectorLayout.KEY18_FLYPY
            PinyinSelectorLayout.fromKey("unknown") shouldBe PinyinSelectorLayout.T9
            PinyinSelectorLayout.fromKey(null) shouldBe PinyinSelectorLayout.T9
        }

        "t9 layout maps letters to digit keys" {
            PinyinSelectorLayout.T9.keyArray['a'.code] shouldBe '2'
            PinyinSelectorLayout.T9.keyArray['h'.code] shouldBe '4'
            PinyinSelectorLayout.T9.keyArray['s'.code] shouldBe '7'
            PinyinSelectorLayout.T9.keyArray['z'.code] shouldBe '9'
        }

        "key14 layout maps letters to keys" {
            PinyinSelectorLayout.KEY14.keyArray['w'.code] shouldBe 'q'
            PinyinSelectorLayout.KEY14.keyArray['n'.code] shouldBe 'b'
            PinyinSelectorLayout.KEY14.keyArray['i'.code] shouldBe 'u'
        }

        "key18 layout maps letters to keys" {
            PinyinSelectorLayout.KEY18.keyArray['e'.code] shouldBe 'w'
            PinyinSelectorLayout.KEY18.keyArray['o'.code] shouldBe 'i'
            PinyinSelectorLayout.KEY18.keyArray['n'.code] shouldBe 'b'
        }

        "t9 full pinyin expands digit sequence" {
            val candidates = PinyinSelectorPinYin.possibleCombinations("2", PinyinSelectorLayout.T9)
            candidates shouldContain "a"
            candidates shouldContain "b"
            candidates shouldContain "c"

            val twoKeys = PinyinSelectorPinYin.possibleCombinations("26", PinyinSelectorLayout.T9)
            twoKeys shouldContain "an"
            twoKeys shouldContain "bo"
        }

        "key14 full pinyin expands letter sequence" {
            val candidates = PinyinSelectorPinYin.possibleCombinations("gab", PinyinSelectorLayout.KEY14)
            candidates shouldContain "han"

            val li = PinyinSelectorPinYin.possibleCombinations("lu", PinyinSelectorLayout.KEY14)
            li shouldContain "li"
        }

        "key18 full pinyin expands letter sequence" {
            val candidates = PinyinSelectorPinYin.possibleCombinations("hab", PinyinSelectorLayout.KEY18)
            candidates shouldContain "han"
        }

        "t9_zrm double pinyin" {
            val liu = PinyinSelectorPinYin.possibleCombinations("57", PinyinSelectorLayout.T9_ZRM)
            liu shouldContain "liu"

            val zhan = PinyinSelectorPinYin.possibleCombinations("85", PinyinSelectorLayout.T9_ZRM)
            zhan shouldContain "zhan"

            val an = PinyinSelectorPinYin.possibleCombinations("26", PinyinSelectorLayout.T9_ZRM)
            an shouldContain "an"
        }

        "t9_flypy double pinyin" {
            val liu = PinyinSelectorPinYin.possibleCombinations("57", PinyinSelectorLayout.T9_FLYPY)
            liu shouldContain "liu"

            val shuang = PinyinSelectorPinYin.possibleCombinations("85", PinyinSelectorLayout.T9_FLYPY)
            shuang shouldContain "shuang"
        }

        "key14_zrm double pinyin" {
            val shuang = PinyinSelectorPinYin.possibleCombinations("ud", PinyinSelectorLayout.KEY14_ZRM)
            shuang shouldContain "shuang"
        }

        "key14_flypy double pinyin" {
            val yue = PinyinSelectorPinYin.possibleCombinations("yt", PinyinSelectorLayout.KEY14_FLYPY)
            yue shouldContain "yue"
        }

        "key18_zrm double pinyin" {
            val zhuan = PinyinSelectorPinYin.possibleCombinations("vr", PinyinSelectorLayout.KEY18_ZRM)
            zhuan shouldContain "zhuan"
        }

        "key18_flypy double pinyin" {
            val xiong = PinyinSelectorPinYin.possibleCombinations("xs", PinyinSelectorLayout.KEY18_FLYPY)
            xiong shouldContain "xiong"

            val er = PinyinSelectorPinYin.possibleCombinations("er", PinyinSelectorLayout.KEY18_FLYPY)
            er shouldContain "er"
        }

        "physical code of pinyin matches the sequence used to select it" {
            PinyinSelectorLayout.T9.physicalCodeOf("han") shouldBe "426"
            PinyinSelectorLayout.KEY14.physicalCodeOf("han") shouldBe "gab"
            PinyinSelectorLayout.KEY18.physicalCodeOf("han") shouldBe "hab"
            PinyinSelectorLayout.T9_ZRM.physicalCodeOf("liu") shouldBe "57"
            PinyinSelectorLayout.T9_ZRM.physicalCodeOf("a") shouldBe "22"
            PinyinSelectorLayout.KEY14_FLYPY.physicalCodeOf("yue") shouldBe "tt"
            PinyinSelectorLayout.KEY18_FLYPY.physicalCodeOf("shuang") shouldBe "ul"
        }

        "every pinyin syllable maps to a key code in each layout" {
            for (layout in PinyinSelectorLayout.entries) {
                val covered = layout.pinyinMap.values.flatten().toSet()
                covered shouldBe PinyinSelectorPinYin.allPinyin
            }
        }

        "double pinyin schemes follow the practice-table codes" {
            fun codes(pinyin: String, scheme: PinyinSelectorScheme): List<String> =
                PinyinSelectorPinYin.keyCodesOf(pinyin, PinyinSelectorLayout.forKeys("26", scheme))

            // 声母键位不是标准的方案：智能 ABC / 紫光 / 首道。
            codes("zhi", PinyinSelectorScheme.ZHINENG_ABC) shouldBe listOf("ai")
            codes("chi", PinyinSelectorScheme.ZHINENG_ABC) shouldBe listOf("ei")
            codes("shi", PinyinSelectorScheme.ZHINENG_ABC) shouldBe listOf("vi")
            codes("zhi", PinyinSelectorScheme.ZIGUANG) shouldBe listOf("ui")
            codes("shi", PinyinSelectorScheme.ZIGUANG) shouldBe listOf("ii")
            codes("zhuang", PinyinSelectorScheme.SHOUDAO) shouldBe listOf("vx")
            codes("shuang", PinyinSelectorScheme.SHOUDAO) shouldBe listOf("ex")

            // j/q/x/y 后的单韵母 u：小鹤/自然码/智能ABC 用 u 键，搜狗/微软/紫光/国标/首道用 ü 键。
            codes("ju", PinyinSelectorScheme.FLYPY) shouldBe listOf("ju")
            codes("ju", PinyinSelectorScheme.ZRM) shouldBe listOf("ju")
            codes("ju", PinyinSelectorScheme.ZHINENG_ABC) shouldBe listOf("ju")
            codes("ju", PinyinSelectorScheme.SOGOU) shouldBe listOf("jy")
            codes("ju", PinyinSelectorScheme.MICROSOFT) shouldBe listOf("jy")
            codes("ju", PinyinSelectorScheme.ZIGUANG) shouldBe listOf("jv")
            codes("ju", PinyinSelectorScheme.GUOBIAO) shouldBe listOf("jv")
            codes("ju", PinyinSelectorScheme.SHOUDAO) shouldBe listOf("jv")

            // üe 在首道里 jue 与 lve 不同键。
            codes("jue", PinyinSelectorScheme.SHOUDAO) shouldBe listOf("jl")
            codes("lve", PinyinSelectorScheme.SHOUDAO) shouldBe listOf("lb")
            codes("lve", PinyinSelectorScheme.MICROSOFT) shouldBe listOf("lv")
            codes("lve", PinyinSelectorScheme.FLYPY) shouldBe listOf("lt")

            // 练习数据没覆盖的韵母（van / vn / ii）按 uan / un / i 补齐。
            codes("zvan", PinyinSelectorScheme.FLYPY) shouldBe listOf("zr")
            codes("zvn", PinyinSelectorScheme.FLYPY) shouldBe listOf("zy")
            codes("zii", PinyinSelectorScheme.FLYPY) shouldBe listOf("zi")

            // 零声母：方案主码 + 两键全拼备选。
            codes("an", PinyinSelectorScheme.FLYPY) shouldBe listOf("aj", "an")
            codes("en", PinyinSelectorScheme.GUOBIAO) shouldBe listOf("er", "en")
            codes("ei", PinyinSelectorScheme.ZRM) shouldBe listOf("ez", "ei")
            codes("er", PinyinSelectorScheme.SOGOU) shouldBe listOf("or", "er")
            codes("er", PinyinSelectorScheme.ZIGUANG) shouldBe listOf("oj", "er")
            codes("ei", PinyinSelectorScheme.SHOUDAO) shouldBe listOf("ei")
            codes("eng", PinyinSelectorScheme.SHOUDAO) shouldBe listOf("en")

            // 万象双拼已不再支持（只保留练习数据里的 8 套方案）。
            PinyinSelectorScheme.fromName("万象双拼") shouldBe null
        }

        "double pinyin layouts map single-letter abbreviations" {
            val singleLetters = PinyinSelectorPinYin.allPinyin.filter { it.length == 1 }
            for (layout in PinyinSelectorLayout.entries.filter { it.scheme != PinyinSelectorScheme.FULL }) {
                for (pinyin in singleLetters) {
                    layout.physicalCodeOf(pinyin) shouldNotBe null
                }
            }
        }

        "double pinyin single-key input shows single-letter abbreviations" {
            val flypyKey2 = PinyinSelectorPinYin.possibleCombinations("2", PinyinSelectorLayout.T9_FLYPY)
            flypyKey2 shouldContain "b"
            flypyKey2 shouldContain "c"
            flypyKey2 shouldNotContain "a"

            val key18B = PinyinSelectorPinYin.possibleCombinations("b", PinyinSelectorLayout.KEY18_FLYPY)
            key18B shouldContain "b"
            key18B shouldContain "n"
        }

        "valid two-key codes cover every syllable code of each scheme" {
            for (layout in PinyinSelectorLayout.entries.filter { it.isT9Style && it.scheme != PinyinSelectorScheme.FULL }) {
                val expected =
                    PinyinSelectorPinYin.allPinyin
                        .flatMap { PinyinSelectorPinYin.keyCodesOf(it, layout) }
                        .filter { it.length == 2 }
                        .toSet()
                PinyinSelectorPinYin.validTwoKeyCodes(layout) shouldBe expected
                // 练习数据里没有的合法音节也要覆盖到（shai / zhai / nen / zhen）。
                PinyinSelectorPinYin.validTwoKeyCodes(PinyinSelectorLayout.T9_FLYPY) shouldContain "ud"
                PinyinSelectorPinYin.validTwoKeyCodes(PinyinSelectorLayout.T9_FLYPY) shouldContain "vd"
                PinyinSelectorPinYin.validTwoKeyCodes(PinyinSelectorLayout.T9_FLYPY) shouldContain "nf"
                PinyinSelectorPinYin.validTwoKeyCodes(PinyinSelectorLayout.T9_FLYPY) shouldContain "vf"
                PinyinSelectorPinYin.validTwoKeyCodes(PinyinSelectorLayout.T9_FLYPY) shouldContain "an"
                PinyinSelectorPinYin.validTwoKeyCodes(PinyinSelectorLayout.T9_FLYPY) shouldContain "dm"
            }
        }

        "t9 key letters come from the digit key map" {
            PinyinSelectorLayout.T9_FLYPY.t9KeyLetters('8') shouldBe "tuv"
            PinyinSelectorLayout.T9_FLYPY.t9KeyLetters('3') shouldBe "def"
            PinyinSelectorLayout.T9_FLYPY.t9KeyLetters('1') shouldBe null
            PinyinSelectorLayout.KEY26.t9KeyLetters('8') shouldBe null
        }
    })
