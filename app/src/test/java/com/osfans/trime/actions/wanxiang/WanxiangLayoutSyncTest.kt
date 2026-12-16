// SPDX-FileCopyrightText: 2026 BambooIME contributors
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.actions.wanxiang

import com.osfans.trime.data.packaging.SchemaPackStore
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/**
 * 键位转写同步的纯逻辑：方案 id 不再随 9 键变化、9jian 节点齐全、能从 custom 读回实际布局。
 */
class WanxiangLayoutSyncTest :
    StringSpec({
        val begin = "# >>> BambooIME managed（这一段由「万象拼音」设置页生成，手改会被覆盖）"
        val end = "# <<< BambooIME managed"

        "Base/Pro 的 26/18/14/9 键都落到各自主方案，不再用布局决定方案 id" {
            listOf(
                WanxiangPrefs.LAYOUT_26,
                WanxiangPrefs.LAYOUT_18,
                WanxiangPrefs.LAYOUT_14,
                WanxiangPrefs.LAYOUT_9,
            ).forEach { layout ->
                WanxiangCustom.schemaOf(SchemaPackStore.BASE_ID, layout) shouldBe WanxiangCustom.SCHEMA_BASE_26
                WanxiangCustom.schemaOf(SchemaPackStore.PRO_ID, layout) shouldBe WanxiangCustom.SCHEMA_PRO_26
            }
        }

        "26/18/14 生成引用节点，九键改为字面公式走 speller/algebra/+" {
            WanxiangCustom.layoutAlgebraNodes(WanxiangPrefs.LAYOUT_26) shouldBe
                listOf("wanxiang_algebra:/26jian")
            WanxiangCustom.layoutAlgebraNodes(WanxiangPrefs.LAYOUT_18) shouldBe
                listOf("wanxiang_algebra:/18jian")
            WanxiangCustom.layoutAlgebraNodes(WanxiangPrefs.LAYOUT_14) shouldBe
                listOf("wanxiang_algebra:/14jian")
            WanxiangCustom.layoutAlgebraNodes(WanxiangPrefs.LAYOUT_9) shouldBe emptyList()
            WanxiangCustom.t9AlgebraRules() shouldBe
                listOf(
                    "erase/.*\\d.*/",
                    "xform/◯/;/",
                    "xlit/;/4/",
                    "xform|/||",
                    "xlit/abcdefghijklmnopqrstuvwxyz/22233344455566677778889999/",
                    "xlit/ABCDEFGHIJKLMNOPQRSTUVWXYZ/22233344455566677778889999/",
                    WanxiangCustom.T9_ALGEBRA_MARKER,
                )
        }

        "九键字面公式写在 speller/algebra/+，并用 speller/algebra/0+ 前置 Lua 输入法标记" {
            val lines =
                WanxiangCustom.algebraSectionLines(
                    listOf("wanxiang_algebra:/9jian"),
                    t9 = true,
                )
            lines shouldBe
                buildList {
                    add("  speller/algebra:")
                    add("    __patch:")
                    add("      - wanxiang_algebra:/9jian")
                    add("  speller/algebra/+:")
                    WanxiangCustom.t9AlgebraRules().forEach { add("    - $it") }
                    add("  speller/algebra/0+:")
                    add("    - ${WanxiangCustom.T9_INPUT_METHOD_MARKER}")
                }
        }

        "hasT9AlgebraSection 只认 speller/algebra/+ 段，旧版 __patch 不生效" {
            val oldFormat = """
                patch:
                  speller/algebra:
                    __patch:
                      - erase/.*\d.*/
                      - xform/⓽//
                """.trimIndent()
            WanxiangCustom.hasT9AlgebraSection(oldFormat) shouldBe false
            val newFormat = """
                patch:
                  speller/algebra:
                    __patch:
                      - wanxiang_algebra:/9jian
                  speller/algebra/+:
                    - erase/.*\d.*/
                    - xform/⓽//
                """.trimIndent()
            WanxiangCustom.hasT9AlgebraSection(newFormat) shouldBe true
            WanxiangCustom.hasT9AlgebraSection(
                """
                    patch:
                      speller/algebra/+:
                        - xform/⓽//
                    $begin
                    $end
                """.trimIndent(),
            ) shouldBe false
            WanxiangCustom.hasT9AlgebraSection(null) shouldBe false
            WanxiangCustom.hasT9AlgebraSection("") shouldBe false
        }

        "hasT9InputMethodMarker 要求 speller/algebra/0+ 下的第一个列表项是 xform/ⅱ//" {
            val current = """
                patch:
                  speller/algebra/+:
                    - xform/⓽//
                  speller/algebra/0+:
                    - xform/ⅱ//
                """.trimIndent()
            WanxiangCustom.hasT9InputMethodMarker(current) shouldBe true
            WanxiangCustom.hasT9InputMethodMarker(
                """
                    patch:
                      speller/algebra/+:
                        - xform/⓽//
                """.trimIndent(),
            ) shouldBe false
            WanxiangCustom.hasT9InputMethodMarker(
                """
                    patch:
                      speller/algebra/+:
                        - xform/ⅱ//
                """.trimIndent(),
            ) shouldBe false
            WanxiangCustom.hasT9InputMethodMarker(
                """
                    patch:
                      speller/algebra/0+:
                        - xform/⓽//
                """.trimIndent(),
            ) shouldBe false
            WanxiangCustom.hasT9InputMethodMarker(
                """
                    patch:
                      speller/algebra/0+:
                        # 输入法类型标记
                        - xform/ⅱ//
                """.trimIndent(),
            ) shouldBe true
            WanxiangCustom.hasT9InputMethodMarker(
                """
                    patch:
                      speller/algebra/0+:
                        - xform/ⅱ//
                    $begin
                    $end
                """.trimIndent(),
            ) shouldBe false
            WanxiangCustom.hasT9InputMethodMarker(null) shouldBe false
            WanxiangCustom.hasT9InputMethodMarker("") shouldBe false
        }

        "旧版九键配置（只有 speller/algebra/+、没有 /0+ 标记）不算新格式" {
            val old = """
                patch:
                  speller/algebra/+:
                    - erase/.*\d.*/
                    - xform/⓽//
                """.trimIndent()
            WanxiangCustom.hasT9AlgebraSection(old) shouldBe true
            WanxiangCustom.hasT9InputMethodMarker(old) shouldBe false
            val current =
                """
                    patch:
                      speller/algebra/+:
                        - erase/.*\d.*/
                        - xform/⓽//
                      speller/algebra/0+:
                        - xform/ⅱ//
                """.trimIndent()
            WanxiangCustom.hasT9AlgebraSection(current) shouldBe true
            WanxiangCustom.hasT9InputMethodMarker(current) shouldBe true
        }

        "九键补数字 initials，官方 wanxiang_t9 不补" {
            WanxiangCustom.needsT9Initials(WanxiangCustom.SCHEMA_BASE_26, WanxiangPrefs.LAYOUT_9) shouldBe true
            WanxiangCustom.needsT9Initials(WanxiangCustom.SCHEMA_PRO_26, WanxiangPrefs.LAYOUT_9) shouldBe true
            WanxiangCustom.needsT9Initials(WanxiangCustom.SCHEMA_BASE_26, WanxiangPrefs.LAYOUT_26) shouldBe false
            WanxiangCustom.needsT9Initials(WanxiangCustom.SCHEMA_BASE_T9, WanxiangPrefs.LAYOUT_9) shouldBe false
            WanxiangCustom.T9_INITIALS.endsWith("9876543210/") shouldBe true
            WanxiangCustom.T9_INITIALS.startsWith("zyxwvutsrqponmlkjihgfedcba") shouldBe true
        }

        "layoutOfCustomText 取托管块里最后一个布局节点，忽略注释和块外旧节点" {
            val text = """
                patch:
                  speller/algebra:
                    - wanxiang_algebra:/9jian
                  $begin
                  # - wanxiang_algebra:/14jian
                  - wanxiang_algebra:/18jian
                  - wanxiang_algebra:/26jian
                  $end
            """.trimIndent()
            WanxiangCustom.layoutOfCustomText(text) shouldBe WanxiangPrefs.LAYOUT_26
        }

        "layoutOfCustomText 没有托管块时读全文，旧 9jian 不算已升级九键" {
            WanxiangCustom.layoutOfCustomText(
                "patch:\n  speller/algebra:\n    - wanxiang_algebra:/9jian\n",
            ) shouldBe null
            WanxiangCustom.layoutOfCustomText(
                "patch:\n  speller/algebra:\n    # - wanxiang_algebra:/14jian\n",
            ) shouldBe null
            WanxiangCustom.layoutOfCustomText(null) shouldBe null
            WanxiangCustom.layoutOfCustomText("") shouldBe null
        }

        "layoutOfCustomText 用九键标记识别新生成的九键转写" {
            val text = """
                patch:
                  speller/algebra:
                    - erase/.*\d.*/
                    - xform/⓽//
                """.trimIndent()
            WanxiangCustom.layoutOfCustomText(text) shouldBe WanxiangPrefs.LAYOUT_9
        }

        "只有布局变化或九键旧格式才重写部署" {
            needsLayoutRewrite(applied = 26, desired = 26, staleT9 = false) shouldBe false
            needsLayoutRewrite(applied = 26, desired = 18, staleT9 = false) shouldBe true
            needsLayoutRewrite(applied = 9, desired = 9, staleT9 = false) shouldBe false
            needsLayoutRewrite(applied = 9, desired = 9, staleT9 = true) shouldBe true
            needsLayoutRewrite(applied = 26, desired = 26, staleT9 = false, missingProAux = true) shouldBe true
        }

        "自动路径不写回布局偏好，只有用户主动切换才允许返回布局" {
            keyboardLayoutForPreference(fromUser = false, layout = WanxiangPrefs.LAYOUT_26) shouldBe null
            keyboardLayoutForPreference(fromUser = false, layout = WanxiangPrefs.LAYOUT_9) shouldBe null
            keyboardLayoutForPreference(fromUser = true, layout = WanxiangPrefs.LAYOUT_26) shouldBe 26
            keyboardLayoutForPreference(fromUser = true, layout = WanxiangPrefs.LAYOUT_18) shouldBe 18
            keyboardLayoutForPreference(fromUser = true, layout = WanxiangPrefs.LAYOUT_14) shouldBe 14
            keyboardLayoutForPreference(fromUser = true, layout = WanxiangPrefs.LAYOUT_9) shouldBe 9
        }

        "Pro 辅助码为“不用”时沿用现有节点，没有可沿用的才默认直接辅助" {
            WanxiangCustom.effectiveProAux(WanxiangPrefs.AUX_DIRECT, null) shouldBe WanxiangPrefs.AUX_DIRECT
            WanxiangCustom.effectiveProAux(WanxiangPrefs.AUX_INDIRECT, null) shouldBe WanxiangPrefs.AUX_INDIRECT
            WanxiangCustom.effectiveProAux(WanxiangPrefs.AUX_NONE, null) shouldBe WanxiangPrefs.AUX_DIRECT
            val direct =
                "patch:\n  speller/algebra:\n    __patch:\n      - wanxiang_algebra:/pro/直接辅助\n"
            val indirect =
                "patch:\n  speller/algebra:\n    __patch:\n      - wanxiang_algebra:/pro/间接辅助\n"
            WanxiangCustom.effectiveProAux(WanxiangPrefs.AUX_NONE, direct) shouldBe WanxiangPrefs.AUX_DIRECT
            WanxiangCustom.effectiveProAux(WanxiangPrefs.AUX_NONE, indirect) shouldBe WanxiangPrefs.AUX_INDIRECT
            // 显式选择优先于现有 custom
            WanxiangCustom.effectiveProAux(WanxiangPrefs.AUX_DIRECT, indirect) shouldBe WanxiangPrefs.AUX_DIRECT
            WanxiangCustom.effectiveProAux(WanxiangPrefs.AUX_INDIRECT, direct) shouldBe WanxiangPrefs.AUX_INDIRECT
        }

        "auxOfCustomText 只读托管块里的非注释节点" {
            val text = """
                patch:
                  speller/algebra:
                    __patch:
                      - wanxiang_algebra:/pro/直接辅助
                $begin
                patch:
                  speller/algebra:
                    __patch:
                      # - wanxiang_algebra:/pro/直接辅助
                      - wanxiang_algebra:/pro/间接辅助
                $end
            """.trimIndent()
            WanxiangCustom.auxOfCustomText(text) shouldBe WanxiangPrefs.AUX_INDIRECT
            WanxiangCustom.auxOfCustomText(
                """
                    $begin
                    patch:
                      speller/algebra:
                        __patch:
                          - wanxiang_algebra:/pro/直接辅助
                    $end
                """.trimIndent(),
            ) shouldBe WanxiangPrefs.AUX_DIRECT
            WanxiangCustom.auxOfCustomText(
                """
                    $begin
                    patch:
                      speller/algebra:
                        __patch:
                          # - wanxiang_algebra:/pro/直接辅助
                          - wanxiang_algebra:/pro/小鹤双拼
                    $end
                """.trimIndent(),
            ) shouldBe null
            WanxiangCustom.auxOfCustomText(null) shouldBe null
        }

        "Pro 托管块缺辅助码时能被识别为需要修复" {
            val missing = """
                $begin
                patch:
                  speller/algebra:
                    __patch:
                      - wanxiang_algebra:/pro/小鹤双拼
                $end
            """.trimIndent()
            val present = """
                $begin
                patch:
                  speller/algebra:
                    __patch:
                      - wanxiang_algebra:/pro/直接辅助
                $end
            """.trimIndent()
            WanxiangCustom.proAuxMissingInCustomText(missing) shouldBe true
            WanxiangCustom.proAuxMissingInCustomText(present) shouldBe false
            WanxiangCustom.proAuxMissingInCustomText("patch:\n  menu/page_size: 6\n") shouldBe false
            WanxiangCustom.proAuxMissingInCustomText(null) shouldBe false
        }

        "Pro 所有布局都保留辅助码，Base 不会误加" {
            WanxiangCustom.algebraNodes(
                pkgId = SchemaPackStore.PRO_ID,
                fuzzy = emptySet(),
                encode = WanxiangPrefs.ENCODE_QUANPIN,
                scheme = "小鹤双拼",
                aux = WanxiangPrefs.AUX_NONE,
                layout = WanxiangPrefs.LAYOUT_26,
            ) shouldBe
                listOf(
                    "wanxiang_algebra:/pro/全拼",
                    "wanxiang_algebra:/pro/直接辅助",
                    "wanxiang_algebra:/26jian",
                )
            WanxiangCustom.algebraNodes(
                pkgId = SchemaPackStore.PRO_ID,
                fuzzy = emptySet(),
                encode = WanxiangPrefs.ENCODE_QUANPIN,
                scheme = "小鹤双拼",
                aux = WanxiangPrefs.AUX_NONE,
                layout = WanxiangPrefs.LAYOUT_9,
            ) shouldBe
                listOf(
                    "wanxiang_algebra:/pro/全拼",
                    "wanxiang_algebra:/pro/直接辅助",
                )
            WanxiangCustom.algebraNodes(
                pkgId = SchemaPackStore.PRO_ID,
                fuzzy = emptySet(),
                encode = WanxiangPrefs.ENCODE_QUANPIN,
                scheme = "小鹤双拼",
                aux = WanxiangPrefs.AUX_INDIRECT,
                layout = WanxiangPrefs.LAYOUT_14,
            ) shouldBe
                listOf(
                    "wanxiang_algebra:/pro/全拼",
                    "wanxiang_algebra:/pro/间接辅助",
                    "wanxiang_algebra:/14jian",
                )
            WanxiangCustom.algebraNodes(
                pkgId = SchemaPackStore.BASE_ID,
                fuzzy = emptySet(),
                encode = WanxiangPrefs.ENCODE_QUANPIN,
                scheme = "小鹤双拼",
                aux = WanxiangPrefs.AUX_NONE,
                layout = WanxiangPrefs.LAYOUT_26,
            ) shouldBe
                listOf(
                    "wanxiang_algebra:/base/全拼",
                    "wanxiang_algebra:/26jian",
                )
        }

        "部署/重启期间不跑布局同步" {
            shouldRunLayoutSync(
                deploying = true,
                autoLayoutSync = true,
                liveSchemaId = WanxiangCustom.SCHEMA_BASE_26,
            ) shouldBe false
            shouldRunLayoutSync(
                deploying = true,
                autoLayoutSync = true,
                liveSchemaId = WanxiangCustom.SCHEMA_PRO_26,
            ) shouldBe false
            shouldRunLayoutSync(
                deploying = false,
                autoLayoutSync = false,
                liveSchemaId = WanxiangCustom.SCHEMA_BASE_26,
            ) shouldBe false
        }

        "仅自动同步开启且当前是万象主方案时跑布局同步" {
            shouldRunLayoutSync(
                deploying = false,
                autoLayoutSync = true,
                liveSchemaId = WanxiangCustom.SCHEMA_BASE_26,
            ) shouldBe true
            shouldRunLayoutSync(
                deploying = false,
                autoLayoutSync = true,
                liveSchemaId = WanxiangCustom.SCHEMA_PRO_26,
            ) shouldBe true
            shouldRunLayoutSync(
                deploying = false,
                autoLayoutSync = true,
                liveSchemaId = WanxiangCustom.SCHEMA_BASE_T9,
            ) shouldBe false
            shouldRunLayoutSync(
                deploying = false,
                autoLayoutSync = true,
                liveSchemaId = "wanxiang_english",
            ) shouldBe false
            shouldRunLayoutSync(
                deploying = false,
                autoLayoutSync = true,
                liveSchemaId = "",
            ) shouldBe false
        }

        "只有用户主动切到另一布局类别且确实重写时才弹「正在切换布局」" {
            layoutSwitchStartNotice(fromUser = true, needsRewrite = true) shouldBe LAYOUT_SWITCH_START_NOTICE
            layoutSwitchStartNotice(fromUser = true, needsRewrite = false) shouldBe null
            layoutSwitchStartNotice(fromUser = false, needsRewrite = true) shouldBe null
            layoutSwitchStartNotice(fromUser = false, needsRewrite = false) shouldBe null
            LAYOUT_SWITCH_START_NOTICE shouldBe "正在切换布局"
            LAYOUT_SWITCH_DONE_TOAST shouldBe "布局切换部署完成"
        }

        "面板切换在部署期间或上一次布局切换未完时都被拦截" {
            isPanelSwitchBlocked(deploying = true, layoutSwitching = false) shouldBe true
            isPanelSwitchBlocked(deploying = false, layoutSwitching = true) shouldBe true
            isPanelSwitchBlocked(deploying = true, layoutSwitching = true) shouldBe true
            isPanelSwitchBlocked(deploying = false, layoutSwitching = false) shouldBe false
            LAYOUT_SWITCH_BUSY_TOAST shouldBe "上一次布局切换正在部署"
        }

        "定向部署要求当前方案与活动包都匹配" {
            canUseTargetedDeploy(
                currentSchemaId = WanxiangCustom.SCHEMA_BASE_26,
                targetSchemaId = WanxiangCustom.SCHEMA_BASE_26,
                activePackageId = SchemaPackStore.BASE_ID,
                targetPackageId = SchemaPackStore.BASE_ID,
            ) shouldBe true
            canUseTargetedDeploy(
                currentSchemaId = WanxiangCustom.SCHEMA_PRO_26,
                targetSchemaId = WanxiangCustom.SCHEMA_PRO_26,
                activePackageId = SchemaPackStore.PRO_ID,
                targetPackageId = SchemaPackStore.PRO_ID,
            ) shouldBe true
            canUseTargetedDeploy(
                currentSchemaId = WanxiangCustom.SCHEMA_PRO_26,
                targetSchemaId = WanxiangCustom.SCHEMA_BASE_26,
                activePackageId = SchemaPackStore.PRO_ID,
                targetPackageId = SchemaPackStore.BASE_ID,
            ) shouldBe false
            canUseTargetedDeploy(
                currentSchemaId = WanxiangCustom.SCHEMA_BASE_26,
                targetSchemaId = WanxiangCustom.SCHEMA_BASE_26,
                activePackageId = SchemaPackStore.BASE_ID,
                targetPackageId = SchemaPackStore.PRO_ID,
            ) shouldBe false
            canUseTargetedDeploy(
                currentSchemaId = "",
                targetSchemaId = WanxiangCustom.SCHEMA_BASE_26,
                activePackageId = SchemaPackStore.BASE_ID,
                targetPackageId = SchemaPackStore.BASE_ID,
            ) shouldBe false
        }

        "定向部署读取包目录下与方案同名的源文件" {
            val dir = java.io.File("/data/user/0/com.bambooime.debug/files/rime/wanxiang-base")
            schemaSourceFile(dir, WanxiangCustom.SCHEMA_BASE_26) shouldBe
                java.io.File(dir, "${WanxiangCustom.SCHEMA_BASE_26}.schema.yaml")
            schemaSourceFile(dir, "wanxiang").name shouldBe "wanxiang.schema.yaml"
        }
    })
