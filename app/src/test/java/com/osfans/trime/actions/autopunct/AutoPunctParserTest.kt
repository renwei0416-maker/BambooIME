// SPDX-FileCopyrightText: 2026 BambooIME contributors
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.actions.autopunct

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/**
 * 「自动标点」的纯本地判定：手打断句符号照常触发；字数兜底必须显式开启。
 */
class AutoPunctParserTest :
    StringSpec({
        "没打标点时，fallbackHanzi=0（关闭字号兜底）不触发" {
            AutoPunctParser.findSegment(
                before = "你好吗",
                justCommitted = "吗",
                enders = AutoPunctPrefs.DEFAULT_ENDERS,
                minHanzi = 2,
                maxHanzi = 200,
                fallbackHanzi = 0,
            ) shouldBe null
        }

        "没打标点时，开启字数兜底且攒够字数就触发" {
            val segment =
                AutoPunctParser.findSegment(
                    before = "你好吗",
                    justCommitted = "吗",
                    enders = AutoPunctPrefs.DEFAULT_ENDERS,
                    minHanzi = 2,
                    maxHanzi = 200,
                    fallbackHanzi = 3,
                )
            segment?.fallback shouldBe true
            segment?.text shouldBe "你好吗"
        }

        "没打标点时，字数不够不触发" {
            AutoPunctParser.findSegment(
                before = "你好",
                justCommitted = "好",
                enders = AutoPunctPrefs.DEFAULT_ENDERS,
                minHanzi = 2,
                maxHanzi = 200,
                fallbackHanzi = 3,
            ) shouldBe null
        }

        "手打断句符号时始终触发，与字数兜底开关无关" {
            val segment =
                AutoPunctParser.findSegment(
                    before = "你好。",
                    justCommitted = "。",
                    enders = AutoPunctPrefs.DEFAULT_ENDERS,
                    minHanzi = 2,
                    maxHanzi = 200,
                    fallbackHanzi = 0,
                )
            segment?.fallback shouldBe false
            segment?.text shouldBe "你好"
            segment?.lastEnder shouldBe "。"
        }
    })
