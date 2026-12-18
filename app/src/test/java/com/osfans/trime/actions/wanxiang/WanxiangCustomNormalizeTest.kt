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
    })
