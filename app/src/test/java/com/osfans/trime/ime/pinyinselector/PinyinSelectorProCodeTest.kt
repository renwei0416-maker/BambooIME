// SPDX-FileCopyrightText: 2015 - 2026 Rime community
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.ime.pinyinselector

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

class PinyinSelectorProCodeTest :
    StringSpec({

        "rebuilds pro double pinyin codes and aux from original keys and comments" {
            val zrm = PinyinSelectorLayout.forKeys("26", PinyinSelectorScheme.ZRM)
            val payload = "ufr me yil si\u001fshén;r me yì;l sī"
            val out = PinyinSelectorProCode.convert(payload, zrm)!!
            out.text shouldBe "ufr me yil si"
            out.mapOffset(0) shouldBe 0
            out.mapOffset(4) shouldBe 4
            out.mapOffset(7) shouldBe 7
        }

        "pro aux is separated from pinyin but stays attached to its syllable" {
            val flypy = PinyinSelectorLayout.forKeys("14", PinyinSelectorScheme.FLYPY)
            val payload = "ufr me yil si\u001fshén;r me yì;l sī"
            val expected =
                listOf("shen" to "r", "me" to "", "yi" to "l", "si" to "").joinToString(" ") {
                    (pinyin, aux) -> PinyinSelectorPinYin.keyCodeOf(pinyin, flypy) + aux
                }
            PinyinSelectorProCode.convert(payload, flypy)!!.text shouldBe expected
        }

        "t9 metadata follows typed digit count and truncates one key at a time" {
            val zrm = PinyinSelectorLayout.forKeys("t9", PinyinSelectorScheme.ZRM)
            val full = "837 63 947 74\u001fshén;r me yì;l sī"
            PinyinSelectorProCode.convert(full, zrm)!!.text shouldBe "ufr me yil si"
            val back1 = "837 63 947 7\u001fshén;r me yì;l sī"
            PinyinSelectorProCode.convert(back1, zrm)!!.text shouldBe "ufr me yil s"
            val backAux = "837 63 94\u001fshén;r me yì"
            PinyinSelectorProCode.convert(backAux, zrm)!!.text shouldBe "ufr me yi"
            val partial = "837 63 9\u001fshén;r me yì"
            PinyinSelectorProCode.convert(partial, zrm)!!.text shouldBe "ufr me y"
        }

        "malformed metadata falls back instead of guessing a display" {
            val zrm = PinyinSelectorLayout.forKeys("18", PinyinSelectorScheme.ZRM)
            PinyinSelectorProCode.convert("ufrme\u001fshén;r me yì;l sī", zrm) shouldBe null
            PinyinSelectorProCode.convert("ufr me\u001fshén;r", zrm) shouldBe null
            PinyinSelectorProCode.convert("uf\u001f", zrm) shouldBe null
            PinyinSelectorProCode.convert("uf\u001f纠错", zrm) shouldBe null
            PinyinSelectorProCode.convert("ufr\u001fshén;r me", zrm) shouldBe null
        }
    })
