/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.composition

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

class PreeditOffsetTest :
    StringSpec({
        "ascii offset stays put" {
            "ni'hao".alignToCodePointBoundary(2) shouldBe 2
            "ni'hao".alignToCodePointBoundary(5) shouldBe 5
        }

        "supplementary plane character aligns to low surrogate" {
            // a + U+1F600（占 UTF-16 两个码元：索引 1、2）+ b
            val text = "a\uD83D\uDE00b"
            // 偏移 2 落在代理对中间，向前对齐到 1，避免 setSpan / subSequence 切出半个字符
            text.alignToCodePointBoundary(2) shouldBe 1
            // 对齐后 span 范围合法：selStart = 1、selEnd = align(2)=1，coerceAtLeast 后相等
            val selStart = text.alignToCodePointBoundary(1)
            val selEnd = text.alignToCodePointBoundary(2).coerceAtLeast(selStart)
            selEnd shouldBe selStart
        }

        "boundaries are clamped" {
            "abc".alignToCodePointBoundary(99) shouldBe 3
            "abc".alignToCodePointBoundary(-1) shouldBe 0
        }
    })
