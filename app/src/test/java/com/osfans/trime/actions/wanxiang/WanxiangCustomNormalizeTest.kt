// SPDX-FileCopyrightText: 2026 BambooIME contributors
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.actions.wanxiang

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain

/**
 * custom 规范化（WanxiangCustom.normalize）：
 *  - `patch:` 段里的顶格注释不再把段截断，后面的用户子键（__include / translator/dictionary 等）要收回 patch 里；
 *  - 旧缺陷已经写坏的文件（托管块外漂着缩进孤儿）能在下一次写入时自动修好；
 *  - 拼音纠错模块写在 patch 里的块在重写托管块后仍然保留。
 */
class WanxiangCustomNormalizeTest :
    StringSpec({
        fun block(layout: String, pageSize: Int): String = buildString {
            appendLine("# >>> BambooIME managed（这一段由「万象拼音」设置页生成，手改会被覆盖）")
            appendLine("patch:")
            appendLine("  # ── 编码方式（双拼 / 辅助码 / 键位） ──")
            appendLine("  speller/algebra:")
            appendLine("    __patch:")
            appendLine("      - wanxiang_algebra:/pro/小鹤双拼")
            appendLine("      - wanxiang_algebra:/pro/直接辅助")
            appendLine("      - wanxiang_algebra:/$layout")
            appendLine("  menu/page_size: $pageSize")
            append("# <<< BambooIME managed")
        }

        fun topLevelPatches(text: String): Int =
            text.lines().count { it.startsWith("patch:") && it.trim() == "patch:" }

        val userSection = "# ── 以下是你自己的自定义 patch（BambooIME 不会改动） ──"

        // 与手机备份 wanxiang_pro.custom.yaml.bak-legacy-* 同结构：
        // 用户自己写的 patch 里有一个顶格注释，后面跟着 __include 与 ZiDingYi 自建词库的键。
        val legacy =
            """
            # 双拼辅助
            # 2026-12-16 更新
            patch:
              speller/algebra:
                __patch:
                  - wanxiang_algebra:/pro/小鹤双拼
                  - wanxiang_algebra:/pro/直接辅助
                  - wanxiang_algebra:/18jian
              menu/page_size: 6

            #####################导入自定义的配置项#####################
              __include: renwei_wx_zidingyi.yaml:/phrase
              translator/dictionary: ZiDingYi
              translator/prism: ZiDingYi
              user_dict_set/dictionary: ZiDingYi
              user_dict_set/prism: ZiDingYi
            """.trimIndent()

        "旧文件里顶格注释之后的用户子键会被收回 patch（不再裸在顶层）" {
            val out = WanxiangCustom.normalize(legacy, block("26jian", 9))
            topLevelPatches(out) shouldBe 1
            out shouldContain "  __include: renwei_wx_zidingyi.yaml:/phrase"
            out shouldContain "  translator/dictionary: ZiDingYi"
            out shouldContain "  translator/prism: ZiDingYi"
            out shouldContain "  user_dict_set/dictionary: ZiDingYi"
            out shouldContain "  user_dict_set/prism: ZiDingYi"
            out shouldContain "#####################导入自定义的配置项#####################"
            // 这些键必须在 patch 段里（有缩进），不能出现在顶层
            out.lines().none { it == "translator/dictionary: ZiDingYi" || it == "__include: renwei_wx_zidingyi.yaml:/phrase" } shouldBe true
            (out.indexOf("  translator/dictionary: ZiDingYi") > out.indexOf("patch:")) shouldBe true
            // 旧的托管键被新块替换
            out shouldNotContain "menu/page_size: 6"
            out shouldContain "  menu/page_size: 9"
            out shouldNotContain "/18jian"
            // 头部注释留在块外
            out.startsWith("# 双拼辅助\n") shouldBe true
            // 二次规范化结果不变
            WanxiangCustom.normalize(out, block("26jian", 9)) shouldBe out
        }

        "已经规范的文件再次规范化不变" {
            val fresh = "# 由 BambooIME「万象拼音」设置页生成；块外内容会保留，块内每次重写。\n\n" + block("26jian", 9) + "\n"
            WanxiangCustom.normalize(fresh, block("26jian", 9)) shouldBe fresh
        }

        "已经写坏的文件（托管块外漂着缩进子键）再规范化时会收回 patch" {
            val damaged = buildString {
                appendLine("# 由 BambooIME「万象拼音」设置页生成；块外内容会保留，块内每次重写。")
                appendLine()
                append(block("18jian", 6))
                appendLine()
                appendLine("#####################导入自定义的配置项#####################")
                appendLine("  __include: renwei_wx_zidingyi.yaml:/phrase")
                appendLine("  translator/dictionary: ZiDingYi")
                appendLine("  user_dict_set/dictionary: ZiDingYi")
            }
            val out = WanxiangCustom.normalize(damaged, block("26jian", 9))
            topLevelPatches(out) shouldBe 1
            out shouldContain "  __include: renwei_wx_zidingyi.yaml:/phrase"
            out shouldContain "  translator/dictionary: ZiDingYi"
            out shouldContain "  user_dict_set/dictionary: ZiDingYi"
            out.lines().none { it == "translator/dictionary: ZiDingYi" || it == "__include: renwei_wx_zidingyi.yaml:/phrase" } shouldBe true
            out shouldNotContain "menu/page_size: 6"
            out shouldContain "  menu/page_size: 9"
            out shouldNotContain "/18jian"
            WanxiangCustom.normalize(out, block("26jian", 9)) shouldBe out
        }

        "orphanPatchBody 只把没有顶格键领头的缩进内容当作孤儿" {
            WanxiangCustom.orphanPatchBody("customization:\n  distribution_code_name: bambooime\n") shouldBe null
            WanxiangCustom.orphanPatchBody("# 只有注释\n\n") shouldBe null
            (WanxiangCustom.orphanPatchBody("# 注释\n  translator/dictionary: ZiDingYi\n") != null) shouldBe true
        }

        "重写托管块时保留拼音纠错模块写在 patch 里的块" {
            val withCorrection = buildString {
                appendLine("# 由 BambooIME「万象拼音」设置页生成；块外内容会保留，块内每次重写。")
                appendLine("# >>> BambooIME managed（这一段由「万象拼音」设置页生成，手改会被覆盖）")
                appendLine("patch:")
                appendLine("  # >>> bamboo-pinyin-correction")
                appendLine("  \"translator/enable_correction\": true")
                appendLine("  \"translator/correction_neighbors\": \"qwr\"")
                appendLine("  # <<< bamboo-pinyin-correction")
                appendLine("  speller/algebra:")
                appendLine("    __patch:")
                appendLine("      - wanxiang_algebra:/pro/小鹤双拼")
                appendLine("  menu/page_size: 6")
                append("# <<< BambooIME managed")
            }
            val out = WanxiangCustom.normalize(withCorrection, block("26jian", 9))
            topLevelPatches(out) shouldBe 1
            out.lines().count { it.trim() == "# >>> bamboo-pinyin-correction" } shouldBe 1
            out.lines().count { it.trim() == "# <<< bamboo-pinyin-correction" } shouldBe 1
            out shouldContain "  # >>> bamboo-pinyin-correction"
            out shouldContain "  \"translator/enable_correction\": true"
            out shouldContain "  \"translator/correction_neighbors\": \"qwr\""
            out shouldContain "  # <<< bamboo-pinyin-correction"
            out shouldContain "  menu/page_size: 9"
            out shouldNotContain "menu/page_size: 6"
            // 纠错块必须在托管块内（END 之前）
            (out.indexOf("# <<< bamboo-pinyin-correction") < out.indexOf("# <<< BambooIME managed")) shouldBe true
            (out.indexOf("# >>> bamboo-pinyin-correction") > out.indexOf("patch:")) shouldBe true
        }

        "IDS 的 translators 挂接使用 @after last，不写会被 include 合并吞掉的 /+ 键" {
            WanxiangCustom.IDS_ENGINE_LINES.contains(
                "  engine/translators/@after last: ids_reverse_translator",
            ) shouldBe true
            (WanxiangCustom.IDS_ENGINE_LINES.any { it.contains("engine/translators/+") }) shouldBe false
        }

        "多个模块共用 engine/filters/+、filters/+ 时只合并自己的项，外部项不丢也不重复" {
            val ownBlock = buildString {
                appendLine("# >>> BambooIME managed（这一段由「万象拼音」设置页生成，手改会被覆盖）")
                appendLine("patch:")
                appendLine("  engine/translators/@after last: ids_reverse_translator")
                appendLine("  engine/filters/+:")
                appendLine("    - lua_filter@*bamboo_nnlm")
                appendLine("  filters/+:")
                appendLine("    - nnlm_filter@nnlm")
                appendLine("  menu/page_size: 9")
                append("# <<< BambooIME managed")
            }
            val old =
                """
                patch:
                  __include: renwei:/patch
                  engine/translators/+:
                    - external_translator
                    - ids_reverse_translator
                  engine/filters/+:
                    - lua_filter@*bamboo_nnlm
                    - lua_filter@*external_filter
                  filters/+:
                    - nnlm_filter@nnlm
                    - external_legacy_filter
                  menu/page_size: 6
                """.trimIndent()

            val out = WanxiangCustom.normalize(old, ownBlock)
            listOf("engine/translators/+:", "engine/filters/+:", "filters/+:").forEach { key ->
                out.lines().count { it.trim() == key } shouldBe 1
            }
            out.lines().count { it.trim() == "engine/translators/@after last: ids_reverse_translator" } shouldBe 1
            listOf(
                "external_translator",
                "lua_filter@*external_filter",
                "lua_filter@*bamboo_nnlm",
                "external_legacy_filter",
                "nnlm_filter@nnlm",
            ).forEach { item ->
                out.lines().count { it.trim() == "- $item" } shouldBe 1
            }
            // IDS 旧版写在共用 /+ 列表里的自有项要被清掉，只保留新的 @after last 标量。
            out.lines().count { it.trim() == "- ids_reverse_translator" } shouldBe 0
            out shouldContain "__include: renwei:/patch"
            WanxiangCustom.normalize(out, ownBlock) shouldBe out
        }

        "旧版 IDS 独占的 engine/translators/+ 升级到 @after last 后整段移除，不留空键" {
            val ownBlock = buildString {
                appendLine("# >>> BambooIME managed（这一段由「万象拼音」设置页生成，手改会被覆盖）")
                appendLine("patch:")
                appendLine("  engine/translators/@after last: ids_reverse_translator")
                appendLine("  menu/page_size: 9")
                append("# <<< BambooIME managed")
            }
            val old =
                """
                patch:
                  __include: renwei:/patch
                  engine/translators/+:
                    - ids_reverse_translator
                  menu/page_size: 6
                """.trimIndent()

            val out = WanxiangCustom.normalize(old, ownBlock)
            out.lines().count { it.trim() == "engine/translators/@after last: ids_reverse_translator" } shouldBe 1
            out shouldNotContain "engine/translators/+"
            out shouldNotContain "- ids_reverse_translator"
            out shouldContain "__include: renwei:/patch"
            out shouldContain "menu/page_size: 9"
            WanxiangCustom.normalize(out, ownBlock) shouldBe out
        }

        "speller/algebra/+、0+ 里的外部项保留，切回 26 键时只移除九键自有公式" {
            val ownRules = WanxiangCustom.t9AlgebraRules()
            val old = buildString {
                appendLine("patch:")
                appendLine("  speller/algebra/+:")
                ownRules.forEach { appendLine("    - $it") }
                appendLine("    - xform/^ext$/external/")
                appendLine("  speller/algebra/0+:")
                appendLine("    - ${WanxiangCustom.T9_INPUT_METHOD_MARKER}")
                appendLine("    - external_prefix")
            }
            val t9Block = buildString {
                appendLine("# >>> BambooIME managed（这一段由「万象拼音」设置页生成，手改会被覆盖）")
                appendLine("patch:")
                WanxiangCustom.algebraSectionLines(emptyList(), t9 = true).forEach { appendLine(it) }
                append("# <<< BambooIME managed")
            }

            val outT9 = WanxiangCustom.normalize(old, t9Block)
            outT9.lines().count { it.trim() == "speller/algebra/+:" } shouldBe 1
            outT9.lines().count { it.trim() == "speller/algebra/0+:" } shouldBe 1
            outT9 shouldContain "    - xform/^ext$/external/"
            outT9 shouldContain "    - external_prefix"
            WanxiangCustom.normalize(outT9, t9Block) shouldBe outT9

            val out26 = WanxiangCustom.normalize(old, block("26jian", 9))
            out26 shouldNotContain "- ${WanxiangCustom.T9_INPUT_METHOD_MARKER}"
            ownRules.forEach { rule -> out26 shouldNotContain "- $rule" }
            out26 shouldContain "    - xform/^ext$/external/"
            out26 shouldContain "    - external_prefix"
        }

        "用户自定义子键收在托管块外底部，由唯一的一行注释分隔，重复规范化不变" {
            val old =
                """
                # 我自己的配置
                patch:
                  menu/page_size: 6
                  # 自建词库
                  __include: renwei:/patch
                  translator/dictionary: ZiDingYi
                """.trimIndent()

            val out = WanxiangCustom.normalize(old, block("26jian", 9))
            topLevelPatches(out) shouldBe 1
            val managedEnd = out.indexOf("# <<< BambooIME managed")
            val separator = out.indexOf(userSection)
            (managedEnd > out.indexOf("patch:")) shouldBe true
            (separator > managedEnd) shouldBe true
            out.lines().count { it == userSection } shouldBe 1
            // 分隔线在 END 之后，用户子键仍在同一个 patch: 映射里（2 空格缩进）。
            (out.indexOf("  __include: renwei:/patch") > separator) shouldBe true
            (out.indexOf("  translator/dictionary: ZiDingYi") > separator) shouldBe true

            val managed = out.substring(out.indexOf("# >>> BambooIME managed"), managedEnd)
            managed shouldContain "menu/page_size: 9"
            managed shouldNotContain "__include"
            managed shouldNotContain "translator/dictionary"
            val users = out.substring(separator)
            users shouldContain "  # 自建词库\n  __include: renwei:/patch\n  translator/dictionary: ZiDingYi"
            out.startsWith("# 我自己的配置\n") shouldBe true
            WanxiangCustom.normalize(out, block("26jian", 9)) shouldBe out
        }

        "旧布局托管块里的用户子键会被迁出到 END 之后，applySettings 带回的用户子键也不重复" {
            val old = buildString {
                appendLine("# 由 BambooIME「万象拼音」设置页生成；块外内容会保留，块内每次重写。")
                appendLine("# >>> BambooIME managed（这一段由「万象拼音」设置页生成，手改会被覆盖）")
                appendLine("patch:")
                appendLine("  speller/algebra:")
                appendLine("    __patch:")
                appendLine("      - wanxiang_algebra:/26jian")
                appendLine("  menu/page_size: 6")
                appendLine("  # 用户的拼音纠错/DINGYI")
                appendLine("  __include: renwei:/patch")
                appendLine("  translator/dictionary: ZiDingYi")
                appendLine("  user_dict_set/dictionary: ZiDingYi")
                append("# <<< BambooIME managed")
            }
            WanxiangCustom.needsRepairText(old) shouldBe true

            val out = WanxiangCustom.normalize(old, block("26jian", 9))
            topLevelPatches(out) shouldBe 1
            val managedEnd = out.indexOf("# <<< BambooIME managed")
            val separator = out.indexOf(userSection)
            (separator > managedEnd) shouldBe true
            val managed = out.substring(out.indexOf("# >>> BambooIME managed"), managedEnd)
            managed shouldContain "menu/page_size: 9"
            listOf("__include", "translator/dictionary", "user_dict_set/dictionary", "用户的拼音纠错").forEach {
                managed shouldNotContain it
            }
            val users = out.substring(separator)
            users shouldContain "  # 用户的拼音纠错/DINGYI\n  __include: renwei:/patch"
            users shouldContain "  translator/dictionary: ZiDingYi"
            users shouldContain "  user_dict_set/dictionary: ZiDingYi"
            // 迁移后的文件不再被启动自检反复识别为待修。
            WanxiangCustom.needsRepairText(out) shouldBe false
            WanxiangCustom.normalize(out, block("26jian", 9)) shouldBe out

            // 模拟 applySettings：旧 block 中仍夹着用户子键，同时菜单页已改成 9。
            val carried = buildString {
                appendLine("# >>> BambooIME managed（这一段由「万象拼音」设置页生成，手改会被覆盖）")
                appendLine("patch:")
                appendLine("  speller/algebra:")
                appendLine("    __patch:")
                appendLine("      - wanxiang_algebra:/26jian")
                appendLine("  menu/page_size: 9")
                appendLine("  # 用户的拼音纠错/DINGYI")
                appendLine("  __include: renwei:/patch")
                appendLine("  translator/dictionary: ZiDingYi")
                appendLine("  user_dict_set/dictionary: ZiDingYi")
                appendLine("# <<< BambooIME managed")
            }
            val merged = WanxiangCustom.normalize(out, carried)
            topLevelPatches(merged) shouldBe 1
            val mergedEnd = merged.indexOf("# <<< BambooIME managed")
            val mergedUsers = merged.indexOf(userSection)
            (mergedUsers > mergedEnd) shouldBe true
            merged.substring(merged.indexOf("# >>> BambooIME managed"), mergedEnd) shouldNotContain "__include"
            merged.substring(mergedUsers) shouldContain "  __include: renwei:/patch"
            merged.lines().count { it.trim() == "__include: renwei:/patch" } shouldBe 1
            merged.lines().count { it.trim() == "translator/dictionary: ZiDingYi" } shouldBe 1
            // 重复应用同一个携带用户子键的 block 也不重复写用户项。
            WanxiangCustom.normalize(merged, carried) shouldBe merged
        }

        "共用列表与其他模块项留在托管块内，只有用户子键被分到分隔线下方" {
            val ownBlock = buildString {
                appendLine("# >>> BambooIME managed（这一段由「万象拼音」设置页生成，手改会被覆盖）")
                appendLine("patch:")
                appendLine("  engine/filters/+:")
                appendLine("    - lua_filter@*bamboo_nnlm")
                appendLine("  menu/page_size: 9")
                appendLine("# <<< BambooIME managed")
            }
            val old =
                """
                patch:
                  menu/page_size: 6
                  engine/filters/+:
                    - lua_filter@*bamboo_nnlm
                    # 别的模块加的过滤器
                    - lua_filter@*external_filter
                  __include: renwei:/patch
                """.trimIndent()

            val out = WanxiangCustom.normalize(old, ownBlock)
            val managedEnd = out.indexOf("# <<< BambooIME managed")
            val separator = out.indexOf(userSection)
            (separator > managedEnd) shouldBe true
            val managed = out.substring(out.indexOf("# >>> BambooIME managed"), managedEnd)
            managed shouldContain "    # 别的模块加的过滤器"
            managed shouldContain "    - lua_filter@*external_filter"
            managed shouldNotContain "__include"
            out.substring(separator) shouldContain "  __include: renwei:/patch"
            WanxiangCustom.normalize(out, ownBlock) shouldBe out
            WanxiangCustom.needsRepairText(out) shouldBe false
        }

        "用户区多个 include（含字段内嵌 include）留在托管块后，顺序不变且可重复应用" {
            val ownBlock = buildString {
                appendLine("# >>> BambooIME managed（这一段由「万象拼音」设置页生成，手改会被覆盖）")
                appendLine("patch:")
                appendLine("  engine/translators/@after last: ids_reverse_translator")
                appendLine("  menu/page_size: 9")
                append("# <<< BambooIME managed")
            }
            val old =
                """
                patch:
                  engine/translators/+:
                    - ids_reverse_translator
                  menu/page_size: 6
                  __include: renwei:/phrase
                  __include: renwei:/opencc_config
                  __include: renwei:/engine
                  __include: renwei:/key_binder
                  # 自建输入方案（万象）设置
                  quick_symbol_text:
                    __include: renwei:/quick_symbol_text
                  paired_symbols:
                    __include: renwei:/paired_symbols
                  translator/dictionary: ZiDingYi
                """.trimIndent()

            val out = WanxiangCustom.normalize(old, ownBlock)
            topLevelPatches(out) shouldBe 1
            val managedEnd = out.indexOf("# <<< BambooIME managed")
            val separator = out.indexOf(userSection)
            (separator > managedEnd) shouldBe true
            val managed = out.substring(out.indexOf("# >>> BambooIME managed"), managedEnd)
            managed shouldContain "  engine/translators/@after last: ids_reverse_translator"
            managed shouldContain "  menu/page_size: 9"
            managed shouldNotContain "__include"
            managed shouldNotContain "engine/translators/+"
            managed shouldNotContain "- ids_reverse_translator"

            val users = out.substring(separator)
            users shouldContain
                "  __include: renwei:/phrase\n" +
                "  __include: renwei:/opencc_config\n" +
                "  __include: renwei:/engine\n" +
                "  __include: renwei:/key_binder\n" +
                "  # 自建输入方案（万象）设置\n" +
                "  quick_symbol_text:\n" +
                "    __include: renwei:/quick_symbol_text\n" +
                "  paired_symbols:\n" +
                "    __include: renwei:/paired_symbols\n" +
                "  translator/dictionary: ZiDingYi"
            users.split("__include:").size - 1 shouldBe 6
            WanxiangCustom.needsRepairText(out) shouldBe false
            WanxiangCustom.normalize(out, ownBlock) shouldBe out
        }
    })
