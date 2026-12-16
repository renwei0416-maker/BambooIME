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

        "layoutForKeyboard 把多个 26 键皮肤归为同一形态，并忽略非键位键盘" {
            listOf(
                "default",
                "wanxiang_26nodigit",
                "qijian",
                "xiaohe",
                "wanxiang_pro",
            ).forEach { id ->
                WanxiangKeyboard.layoutForKeyboard(id) shouldBe WanxiangPrefs.LAYOUT_26
            }
            WanxiangKeyboard.layoutForKeyboard(" wanxiang_18key ") shouldBe WanxiangPrefs.LAYOUT_18
            WanxiangKeyboard.layoutForKeyboard("wanxiang_14key") shouldBe WanxiangPrefs.LAYOUT_14
            WanxiangKeyboard.layoutForKeyboard("wanxiang_t9") shouldBe WanxiangPrefs.LAYOUT_9
            WanxiangKeyboard.layoutForKeyboard("wanxiang_english") shouldBe null
            WanxiangKeyboard.layoutForKeyboard("number") shouldBe null
        }

        val themeWithEnglish = theme + "wanxiang_english"

        "preferredKeyboardId 以布局偏好为准，旧记忆的 18 键不能压过 26 键偏好" {
            WanxiangKeyboard.preferredKeyboardId("wanxiang", 26, "wanxiang_18key", themeWithEnglish) shouldBe "default"
            WanxiangKeyboard.preferredKeyboardId("wanxiang", 18, "default", themeWithEnglish) shouldBe "wanxiang_18key"
            WanxiangKeyboard.preferredKeyboardId("wanxiang", 14, "wanxiang_t9", themeWithEnglish) shouldBe "wanxiang_14key"
            WanxiangKeyboard.preferredKeyboardId("wanxiang", 9, "", themeWithEnglish) shouldBe "wanxiang_t9"
        }

        "preferredKeyboardId 记忆与布局同形态时保留具体皮肤" {
            WanxiangKeyboard.preferredKeyboardId("wanxiang", 26, "qijian", themeWithEnglish) shouldBe "qijian"
            WanxiangKeyboard.preferredKeyboardId("wanxiang", 18, "wanxiang_18key", themeWithEnglish) shouldBe "wanxiang_18key"
        }

        "preferredKeyboardId 保留英文等非键位键盘，不把英文 26 键键盘当成 26 键布局" {
            listOf(26, 18, 14, 9).forEach { layout ->
                WanxiangKeyboard.preferredKeyboardId(
                    "wanxiang",
                    layout,
                    "wanxiang_english",
                    themeWithEnglish,
                ) shouldBe "wanxiang_english"
            }
            WanxiangKeyboard.preferredKeyboardId("wanxiang_pro", 18, "wanxiang_english", themeWithEnglish) shouldBe
                "wanxiang_english"
        }

        "preferredKeyboardId 记忆已不在主题或不是我们方案时返回 null 或按布局推导" {
            WanxiangKeyboard.preferredKeyboardId("wanxiang", 18, "gone_keyboard", themeWithEnglish) shouldBe
                "wanxiang_18key"
            WanxiangKeyboard.preferredKeyboardId("rime_ice", 18, "wanxiang_18key", themeWithEnglish) shouldBe null
        }

        "layoutChoiceMemory 只在形态不同时改记忆，英文键盘和同形态皮肤都不动" {
            WanxiangKeyboard.layoutChoiceMemory("", 18) shouldBe "wanxiang_18key"
            WanxiangKeyboard.layoutChoiceMemory("wanxiang_18key", 18) shouldBe null
            WanxiangKeyboard.layoutChoiceMemory("qijian", 26) shouldBe null
            WanxiangKeyboard.layoutChoiceMemory("wanxiang_18key", 26) shouldBe "default"
            WanxiangKeyboard.layoutChoiceMemory("wanxiang_english", 18) shouldBe null
            WanxiangKeyboard.layoutChoiceMemory("wanxiang_t9", 14) shouldBe "wanxiang_14key"
        }

        "keyboardIdForLayout 与 keyboardIdOf" {
            WanxiangKeyboard.keyboardIdForLayout(WanxiangPrefs.LAYOUT_9) shouldBe "wanxiang_t9"
            WanxiangKeyboard.keyboardIdForLayout(WanxiangPrefs.LAYOUT_14) shouldBe "wanxiang_14key"
            WanxiangKeyboard.keyboardIdForLayout(WanxiangPrefs.LAYOUT_18) shouldBe "wanxiang_18key"
            WanxiangKeyboard.keyboardIdForLayout(WanxiangPrefs.LAYOUT_26) shouldBe "default"
            WanxiangKeyboard.keyboardIdOf("rime_ice", WanxiangPrefs.LAYOUT_18) shouldBe null
        }
    })
