/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.theme

import com.osfans.trime.data.theme.model.TextKeyboard
import com.osfans.trime.data.theme.model.TextKeySerializer
import io.kotest.core.spec.style.BehaviorSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain

/**
 * 验证 TextKey.height（行高比例，0=满行）能经过 TextKeySerializer 往返，
 * 且序列化结果包含 height 字段，供 ThemeDraft.patchedKeyboard / 布局页键高使用。
 */
class TextKeyHeightTest :
    BehaviorSpec({
        Given("a TextKey with height = 0.5") {
            When("serialized and deserialized") {
                val key =
                    TextKeyboard.TextKey(
                        label = listOf(TextKeyboard.LabelSegment(text = "A")),
                        height = 0.5f,
                    )
                val json = TextKeySerializer.serializeKey(key)
                val roundTripped = TextKeySerializer.deserializeKey(json)

                Then("the height is written to JSON") {
                    json.toString() shouldContain "\"height\""
                }

                Then("the height survives the round-trip") {
                    roundTripped.height shouldBe 0.5f
                }
            }
        }

        Given("a TextKey without an explicit height") {
            When("serialized and deserialized") {
                val key =
                    TextKeyboard.TextKey(
                        label = listOf(TextKeyboard.LabelSegment(text = "A")),
                    )
                val roundTripped = TextKeySerializer.deserializeKey(TextKeySerializer.serializeKey(key))

                Then("the height stays 0 (fill the row)") {
                    roundTripped.height shouldBe 0f
                }
            }
        }
    })
