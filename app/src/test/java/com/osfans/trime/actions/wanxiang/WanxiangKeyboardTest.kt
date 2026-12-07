// SPDX-FileCopyrightText: 2026 BambooIME contributors
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.actions.wanxiang

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/**
 * 「按方案记住键盘布局」的纯逻辑层：只测过滤规则与「主题里还在不在」。
 *
 * 真正的 SharedPreferences 存取依赖 Android，放在真机 / 集成里验；
 * 这里不需要 Robolectric。
 */
class WanxiangKeyboardTest :
    StringSpec({
        val theme = setOf("default", "wanxiang_t9", "wanxiang_18key", "qijian", "xiaohe")

        "isRememberable rejects empty and relative ids" {
            WanxiangKeyboard.isRememberable("") shouldBe false
            WanxiangKeyboard.isRememberable("   ") shouldBe false
            WanxiangKeyboard.isRememberable(".previous") shouldBe false
            WanxiangKeyboard.isRememberable(".ascii") shouldBe false
        }

        "isRememberable rejects transient keyboards" {
            WanxiangKeyboard.isRememberable("number") shouldBe false
            WanxiangKeyboard.isRememberable("settings") shouldBe false
            WanxiangKeyboard.isRememberable("editor") shouldBe false
            WanxiangKeyboard.isRememberable("calculator") shouldBe false
        }

        "isRememberable accepts real keyboard ids and ignores surrounding spaces" {
            WanxiangKeyboard.isRememberable("wanxiang_t9") shouldBe true
            WanxiangKeyboard.isRememberable("  qijian ") shouldBe true
        }

        "usableKeyboardId returns the remembered id when the theme still has it" {
            WanxiangKeyboard.usableKeyboardId("wanxiang_18key", theme) shouldBe "wanxiang_18key"
        }

        "usableKeyboardId trims the stored value" {
            WanxiangKeyboard.usableKeyboardId(" xiaohe\n", theme) shouldBe "xiaohe"
        }

        "usableKeyboardId returns null when the theme no longer has that keyboard" {
            WanxiangKeyboard.usableKeyboardId("wanxiang_14key", theme) shouldBe null
        }

        "usableKeyboardId returns null for empty, relative or transient stored values" {
            WanxiangKeyboard.usableKeyboardId("", theme) shouldBe null
            WanxiangKeyboard.usableKeyboardId(".previous", theme) shouldBe null
            WanxiangKeyboard.usableKeyboardId("number", theme) shouldBe null
        }
    })
