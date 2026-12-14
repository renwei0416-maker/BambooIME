// SPDX-FileCopyrightText: 2026 BambooIME contributors
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.actions.wanxiang

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe

class WanxiangSchemaSettingsTest :
    StringSpec({
        val schemas = listOf(
            WANXIANG_SCHEMA_BASE_26,
            WANXIANG_SCHEMA_BASE_T9,
            WANXIANG_SCHEMA_PRO_26,
        )

        "custom 文件名按 schema 区分，未知方案报错" {
            WanxiangPatch.customFileName(WANXIANG_SCHEMA_BASE_26) shouldBe "wanxiang.custom.yaml"
            WanxiangPatch.customFileName(WANXIANG_SCHEMA_BASE_T9) shouldBe "wanxiang_t9.custom.yaml"
            WanxiangPatch.customFileName(WANXIANG_SCHEMA_PRO_26) shouldBe "wanxiang_pro.custom.yaml"
            shouldThrow<IllegalStateException> {
                WanxiangPatch.customFileName("rime_ice")
            }
        }

        "三套方案默认值都不写 patch" {
            schemas.forEach { schemaId ->
                WanxiangPatch.settingsLines(
                    schemaId,
                    WanxiangSchemaDefaults.defaults(schemaId),
                ).shouldBeEmpty()
            }
        }

        "自动调频默认值：Base/九键开，Pro 关，偏离默认才写" {
            WanxiangSchemaDefaults.autoFrequencyDefault(WANXIANG_SCHEMA_BASE_26) shouldBe true
            WanxiangSchemaDefaults.autoFrequencyDefault(WANXIANG_SCHEMA_BASE_T9) shouldBe true
            WanxiangSchemaDefaults.autoFrequencyDefault(WANXIANG_SCHEMA_PRO_26) shouldBe false

            WanxiangPatch.settingsLines(
                WANXIANG_SCHEMA_BASE_26,
                WanxiangSchemaDefaults.defaults(WANXIANG_SCHEMA_BASE_26).copy(autoFrequency = false),
            ) shouldBe listOf("  translator/enable_user_dict: false")

            WanxiangPatch.settingsLines(
                WANXIANG_SCHEMA_PRO_26,
                WanxiangSchemaDefaults.defaults(WANXIANG_SCHEMA_PRO_26).copy(autoFrequency = true),
            ) shouldBe listOf("  translator/enable_user_dict: true")
        }

        "Base 26 的进阶设置按需写行" {
            val defaults = WanxiangSchemaDefaults.defaults(WANXIANG_SCHEMA_BASE_26)
            val settings = defaults.copy(
                pageSize = 5,
                contextualSuggestions = true,
                tipsKey = "period",
                reverseKey = "/",
                quickSymbolTrigger = WanxiangSchemaDefaults.quickSymbolTriggerRegex("x"),
                quickSymbols = defaults.quickSymbols + ("q" to "重复"),
                partialCommitEnabled = false,
                firstKey = ",",
                lastKey = ".",
            )
            WanxiangPatch.settingsLines(WANXIANG_SCHEMA_BASE_26, settings) shouldBe listOf(
                "  menu/page_size: 5",
                "  translator/contextual_suggestions: true",
                "  super_tips/tips_key: \"period\"",
                "  wanxiang_lookup/key: \"/\"",
                "  wanxiang_reverse/prefix: \"/\"",
                "  quick_symbol_text/trigger: \"^([a-z])x$\"",
                "  quick_symbol_text/symkey/q: \"重复\"",
                "  partial_commit/control_digits: false",
                "  partial_commit/first_key: \",\"",
                "  partial_commit/last_key: \".\"",
            )
        }

        "九键忽略模糊音、快速符号、以词定字，也不写 reverse/prefix" {
            val defaults = WanxiangSchemaDefaults.defaults(WANXIANG_SCHEMA_BASE_T9)
            val settings = defaults.copy(
                fuzzy = setOf("nl", "z_zh"),
                tipsKey = "period",
                reverseKey = "/",
                quickSymbolTrigger = WanxiangSchemaDefaults.quickSymbolTriggerRegex("x"),
                quickSymbols = defaults.quickSymbols + ("q" to "重复"),
                partialCommitEnabled = false,
                firstKey = ",",
                lastKey = ".",
            )
            WanxiangSchemaDefaults.normalize(WANXIANG_SCHEMA_BASE_T9, settings).fuzzy
                .shouldBeEmpty()
            WanxiangPatch.fuzzyAlgebraNodes(WANXIANG_SCHEMA_BASE_T9, setOf("nl")).shouldBeEmpty()
            WanxiangPatch.settingsLines(WANXIANG_SCHEMA_BASE_T9, settings) shouldBe listOf(
                "  super_tips/tips_key: \"period\"",
                "  wanxiang_lookup/key: \"/\"",
            )
        }

        "模糊音节点按固定顺序输出" {
            WanxiangPatch.fuzzyAlgebraNodes(
                WANXIANG_SCHEMA_BASE_26,
                setOf("z_zh", "nl", "s_sh"),
            ) shouldBe listOf(
                "wanxiang_algebra:/模糊音_nl",
                "wanxiang_algebra:/模糊音_z_zh",
                "wanxiang_algebra:/模糊音_s_sh",
            )
        }

        "快速符号多行文本往返保留 Tab、反斜杠和中文" {
            val defaults = WanxiangSchemaDefaults.defaults(WANXIANG_SCHEMA_BASE_26)
            val settings = defaults.copy(
                quickSymbols = defaults.quickSymbols + mapOf(
                    "q" to "a\\b",
                    "w" to "文字",
                    "t" to "\t",
                ),
            )
            val text = WanxiangSchemaDefaults.formatQuickSymbols(settings)
            text.contains("t=\\t") shouldBe true
            text.contains("q=a\\\\b") shouldBe true
            WanxiangSchemaDefaults.parseQuickSymbols(text) shouldBe settings.quickSymbols
        }

        "快速符号多行文本省略某行沿用该字母默认" {
            val parsed = WanxiangSchemaDefaults.parseQuickSymbols("q=新的\n\nw=？\n")
            parsed shouldBe (WanxiangSchemaDefaults.QUICK_SYMBOLS + mapOf("q" to "新的"))
        }

        "快速符号多行文本拒绝错误格式" {
            WanxiangSchemaDefaults.parseQuickSymbols("q") shouldBe null
            WanxiangSchemaDefaults.parseQuickSymbols("=x") shouldBe null
            WanxiangSchemaDefaults.parseQuickSymbols("1=x") shouldBe null
            WanxiangSchemaDefaults.parseQuickSymbols("q=") shouldBe null
            WanxiangSchemaDefaults.parseQuickSymbols("q=x\nq=y") shouldBe null
        }

        "提示触发键显示符号并映射回 Rime 键名" {
            WanxiangSchemaDefaults.tipsSymbol("comma") shouldBe ","
            WanxiangSchemaDefaults.tipsSymbol("period") shouldBe "."
            WanxiangSchemaDefaults.tipsSymbol("slash") shouldBe "/"
            WanxiangSchemaDefaults.tipsKeyName(",") shouldBe "comma"
            WanxiangSchemaDefaults.tipsKeyName(".") shouldBe "period"
            WanxiangSchemaDefaults.tipsKeyName("`") shouldBe "grave"
            WanxiangSchemaDefaults.tipsKeyName("period") shouldBe null
            WanxiangSchemaDefaults.tipsKeyName("。") shouldBe "period"
            WanxiangSchemaDefaults.tipsKeyName("，") shouldBe "comma"
        }

        "快速符号触发符由单个符号补全完整正则并转义元字符" {
            WanxiangSchemaDefaults.quickSymbolTriggerRegex("/") shouldBe "^([a-z])/$"
            WanxiangSchemaDefaults.quickSymbolTriggerRegex(".") shouldBe "^([a-z])\\.$"
            WanxiangSchemaDefaults.quickSymbolTriggerRegex("\\") shouldBe "^([a-z])\\\\$"
            WanxiangSchemaDefaults.quickSymbolTriggerSymbol("^([a-z])/$") shouldBe "/"
            WanxiangSchemaDefaults.quickSymbolTriggerSymbol("^([a-z])\\.$") shouldBe "."
            WanxiangSchemaDefaults.quickSymbolTriggerSymbol("^([a-z])\\\\$") shouldBe "\\"
            WanxiangSchemaDefaults.quickSymbolTriggerSymbol("不合格式") shouldBe "/"
        }

        "yamlQuote 转义反斜杠和 Tab" {
            WanxiangPatch.yamlQuote("a\\b\t") shouldBe "\"a\\\\b\\t\""
        }
    })
