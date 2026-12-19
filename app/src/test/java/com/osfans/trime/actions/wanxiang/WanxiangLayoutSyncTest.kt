// SPDX-FileCopyrightText: 2026 BambooIME contributors
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.actions.wanxiang

import com.osfans.trime.actions.canUseTargetedDeploy
import com.osfans.trime.data.packaging.SchemaPackStore
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import java.io.File
import java.nio.file.Files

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

        "手动拷入的目录按目录里的主方案文件识别，不依赖内置包 id" {
            val dir = Files.createTempDirectory("wanxiang-manual-pkg-").toFile()
            try {
                WanxiangCustom.schemaIdInDir(dir) shouldBe WanxiangCustom.SCHEMA_BASE_26
                File(dir, "${WanxiangCustom.SCHEMA_PRO_26}.schema.yaml").writeText("")
                WanxiangCustom.schemaIdInDir(dir) shouldBe WanxiangCustom.SCHEMA_PRO_26
            } finally {
                dir.deleteRecursively()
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
                    "derive/^(.*)$/\\U$1/",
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

        "旧版九键把字母全转成数字、没有 derive 标记，不算当前格式（会触发重写）" {
            val oldT9 = """
                patch:
                  speller/algebra/+:
                    - xlit/abcdefghijklmnopqrstuvwxyz/22233344455566677778889999/
                    - xlit/ABCDEFGHIJKLMNOPQRSTUVWXYZ/22233344455566677778889999/
                    - ${WanxiangCustom.T9_ALGEBRA_MARKER}
                  speller/algebra/0+:
                    - ${WanxiangCustom.T9_INPUT_METHOD_MARKER}
                """.trimIndent()
            WanxiangCustom.hasT9AlgebraSection(oldT9) shouldBe true
            WanxiangCustom.hasT9InputMethodMarker(oldT9) shouldBe true
            WanxiangCustom.hasT9CodeMarker(oldT9) shouldBe false
            WanxiangCustom.hasT9CodeMarker(null) shouldBe false
            WanxiangCustom.hasT9CodeMarker("") shouldBe false

            val currentT9 = """
                patch:
                  speller/algebra/+:
                    - erase/.*\d.*/
                    - ${WanxiangCustom.T9_CODE_MARKER}
                    - xlit/ABCDEFGHIJKLMNOPQRSTUVWXYZ/22233344455566677778889999/
                    - ${WanxiangCustom.T9_ALGEBRA_MARKER}
                  speller/algebra/0+:
                    - ${WanxiangCustom.T9_INPUT_METHOD_MARKER}
                """.trimIndent()
            WanxiangCustom.hasT9CodeMarker(currentT9) shouldBe true
            WanxiangCustom.hasT9CodeMarker(
                """
                    patch:
                      speller/algebra/+:
                        - ${WanxiangCustom.T9_CODE_MARKER}
                    $begin
                    - ${WanxiangCustom.T9_ALGEBRA_MARKER}
                    $end
                """.trimIndent(),
            ) shouldBe false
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

        "面板 T9/Base/Pro 胶囊各落到对应方案包，其它方案不猜包" {
            // 胶囊绑定的三个常量就是面板要切的三个 schema
            KeyPanelWindow.SCHEMA_T9 shouldBe WanxiangCustom.SCHEMA_BASE_T9
            KeyPanelWindow.SCHEMA_BASE shouldBe WanxiangCustom.SCHEMA_BASE_26
            KeyPanelWindow.SCHEMA_PRO shouldBe WanxiangCustom.SCHEMA_PRO_26

            panelSchemaPackage(KeyPanelWindow.SCHEMA_T9) shouldBe SchemaPackStore.BASE_ID
            panelSchemaPackage(KeyPanelWindow.SCHEMA_BASE) shouldBe SchemaPackStore.BASE_ID
            panelSchemaPackage(KeyPanelWindow.SCHEMA_PRO) shouldBe SchemaPackStore.PRO_ID

            listOf(
                "wanxiang_english",
                "wanxiang_abbrev",
                "wanxiang_t9i",
                "wanxiang_pro_t9",
                "",
            ).forEach { schema ->
                panelSchemaPackage(schema) shouldBe null
            }
        }

        "面板只按包目录里是否存在同名源文件放行切换，不要求安装器 manifest" {
            val dir = java.nio.file.Files.createTempDirectory("bamboo-panel-schema").toFile()
            try {
                // 只有应用安装器写的 manifest，没有同名方案源文件：不放行
                java.io.File(dir, "pkg-manifest.json").writeText("{}")
                isPanelSchemaDeployed(dir, WanxiangCustom.SCHEMA_BASE_T9) shouldBe false

                // 名字必须精确：只有 wanxiang.schema.yaml 不会让 wanxiang_t9 / Pro 可用
                java.io.File(dir, "wanxiang.schema.yaml").writeText("schema:\n  schema_id: wanxiang\n")
                isPanelSchemaDeployed(dir, WanxiangCustom.SCHEMA_BASE_26) shouldBe true
                isPanelSchemaDeployed(dir, WanxiangCustom.SCHEMA_BASE_T9) shouldBe false
                isPanelSchemaDeployed(dir, WanxiangCustom.SCHEMA_PRO_26) shouldBe false

                java.io.File(dir, "wanxiang_t9.schema.yaml").writeText("schema:\n  schema_id: wanxiang_t9\n")
                isPanelSchemaDeployed(dir, WanxiangCustom.SCHEMA_BASE_T9) shouldBe true

                // 用户自己拷贝的包没有 pkg-manifest.json，只要有同名源文件就放行
                val manual = java.io.File(dir, SchemaPackStore.PRO_ID).apply { mkdirs() }
                java.io.File(manual, "wanxiang_pro.schema.yaml").apply {
                    writeText("schema:\n  schema_id: wanxiang_pro\n")
                    isFile shouldBe true
                }
                java.io.File(manual, "pkg-manifest.json").isFile shouldBe false
                isPanelSchemaDeployed(manual, WanxiangCustom.SCHEMA_PRO_26) shouldBe true

                // 包目录不存在时也不放行
                isPanelSchemaDeployed(
                    java.io.File(dir, "no-such-package"),
                    WanxiangCustom.SCHEMA_BASE_26,
                ) shouldBe false

                // 未部署只提示，不进入追加/写盘/重启路径
                SCHEMA_NOT_DEPLOYED_TOAST shouldBe "未部署该方案"
                SCHEMA_LIST_WRITE_FAILED_TOAST shouldBe "写入方案列表失败"
                SCHEMA_SWITCH_FAILED_TOAST shouldBe "切换失败，稍后再试"
                // 通过校验、真正开始切换时提示「方案正在切换」
                SCHEMA_SWITCHING_TOAST shouldBe "方案正在切换"
            } finally {
                dir.deleteRecursively()
            }
        }

        "面板切换未启用的方案时追加启用，保留其它已启用项且不重复" {
            // 对齐设置页「方案包管理」：未启用 → 追加到现有列表，而不是覆盖成只剩目标
            schemasAfterEnabling(emptyList(), WanxiangCustom.SCHEMA_BASE_T9) shouldBe
                listOf(WanxiangCustom.SCHEMA_BASE_T9)
            schemasAfterEnabling(
                listOf(WanxiangCustom.SCHEMA_BASE_26),
                WanxiangCustom.SCHEMA_BASE_T9,
            ) shouldBe
                listOf(WanxiangCustom.SCHEMA_BASE_26, WanxiangCustom.SCHEMA_BASE_T9)
            schemasAfterEnabling(
                listOf(
                    WanxiangCustom.SCHEMA_BASE_26,
                    WanxiangCustom.SCHEMA_BASE_T9,
                    WanxiangCustom.SCHEMA_PRO_26,
                ),
                WanxiangCustom.SCHEMA_BASE_26,
            ) shouldBe
                listOf(
                    WanxiangCustom.SCHEMA_BASE_26,
                    WanxiangCustom.SCHEMA_BASE_T9,
                    WanxiangCustom.SCHEMA_PRO_26,
                )

            // 已启用：原样返回，不重复追加
            schemasAfterEnabling(
                listOf(WanxiangCustom.SCHEMA_BASE_26, WanxiangCustom.SCHEMA_BASE_T9),
                WanxiangCustom.SCHEMA_BASE_T9,
            ) shouldBe listOf(WanxiangCustom.SCHEMA_BASE_26, WanxiangCustom.SCHEMA_BASE_T9)

            // 反过来切回 Base 也不丢 T9；重复项收敛但顺序不变
            schemasAfterEnabling(
                listOf(WanxiangCustom.SCHEMA_BASE_T9, WanxiangCustom.SCHEMA_BASE_T9),
                WanxiangCustom.SCHEMA_BASE_26,
            ) shouldBe
                listOf(WanxiangCustom.SCHEMA_BASE_T9, WanxiangCustom.SCHEMA_BASE_26)
            schemasAfterEnabling(
                listOf(WanxiangCustom.SCHEMA_PRO_26),
                WanxiangCustom.SCHEMA_BASE_T9,
            ) shouldBe
                listOf(WanxiangCustom.SCHEMA_PRO_26, WanxiangCustom.SCHEMA_BASE_T9)
        }

        "胶囊切方案：只有自动切换布局开启且目标是 Base/Pro 主方案才同步转写" {
            // 自动同步关闭：只切方案，任何目标都不碰转写
            shouldSyncLayoutOnSchemaSwitch(false, WanxiangCustom.SCHEMA_BASE_26) shouldBe false
            shouldSyncLayoutOnSchemaSwitch(false, WanxiangCustom.SCHEMA_PRO_26) shouldBe false
            shouldSyncLayoutOnSchemaSwitch(false, WanxiangCustom.SCHEMA_BASE_T9) shouldBe false

            // 开启：Base/Pro 主方案要同步；官方 T9 与非万象方案一律不碰
            shouldSyncLayoutOnSchemaSwitch(true, WanxiangCustom.SCHEMA_BASE_26) shouldBe true
            shouldSyncLayoutOnSchemaSwitch(true, WanxiangCustom.SCHEMA_PRO_26) shouldBe true
            shouldSyncLayoutOnSchemaSwitch(true, WanxiangCustom.SCHEMA_BASE_T9) shouldBe false
            shouldSyncLayoutOnSchemaSwitch(true, "luna_pinyin") shouldBe false
            shouldSyncLayoutOnSchemaSwitch(true, "wanxiang_t9_custom") shouldBe false
        }

        "胶囊切方案后的布局动作：跨包预写随重启部署，同包切完再部署一次" {
            // 关开关：纯切换，不预写也不补部署
            schemaSwitchLayoutFlow(false, WanxiangCustom.SCHEMA_BASE_26, samePackage = true) shouldBe
                SchemaSwitchLayoutFlow.NONE
            schemaSwitchLayoutFlow(false, WanxiangCustom.SCHEMA_PRO_26, samePackage = false) shouldBe
                SchemaSwitchLayoutFlow.NONE

            // 官方 T9 不是自动转写目标：即使自动同步开着也纯切换（Pro → T9 的跨包同理）
            schemaSwitchLayoutFlow(true, WanxiangCustom.SCHEMA_BASE_T9, samePackage = true) shouldBe
                SchemaSwitchLayoutFlow.NONE
            schemaSwitchLayoutFlow(true, WanxiangCustom.SCHEMA_BASE_T9, samePackage = false) shouldBe
                SchemaSwitchLayoutFlow.NONE

            // 同包（T9→Base、切到当前活动包里的 Pro）：selectSchema 不重启引擎，切完要部署/重载
            schemaSwitchLayoutFlow(true, WanxiangCustom.SCHEMA_BASE_26, samePackage = true) shouldBe
                SchemaSwitchLayoutFlow.DEPLOY_AFTER_SWITCH
            schemaSwitchLayoutFlow(true, WanxiangCustom.SCHEMA_PRO_26, samePackage = true) shouldBe
                SchemaSwitchLayoutFlow.DEPLOY_AFTER_SWITCH

            // 跨包（Base↔Pro）：切之前预写，随 switchPackage 重启的增量部署生效，不再额外部署
            schemaSwitchLayoutFlow(true, WanxiangCustom.SCHEMA_BASE_26, samePackage = false) shouldBe
                SchemaSwitchLayoutFlow.PREWRITE_BEFORE_SWITCH
            schemaSwitchLayoutFlow(true, WanxiangCustom.SCHEMA_PRO_26, samePackage = false) shouldBe
                SchemaSwitchLayoutFlow.PREWRITE_BEFORE_SWITCH
        }

        "布局同步目标跟着活动方案文件夹，Base/Pro 语义由 live schema 决定" {
            val dir = java.nio.file.Files.createTempDirectory("bamboo-layout-sync").toFile()
            try {
                java.io.File(dir, "wanxiang_pro.schema.yaml")
                    .writeText("schema:\n  schema_id: wanxiang_pro\n")
                val pro =
                    resolveLayoutSyncTarget(WanxiangCustom.SCHEMA_PRO_26, "my-wanxiang", dir)
                pro shouldBe
                    LayoutSyncTarget(
                        packageId = "my-wanxiang",
                        dir = dir,
                        schemaId = WanxiangCustom.SCHEMA_PRO_26,
                        pro = true,
                    )
                WanxiangCustom.customFileInDir(pro!!.dir, pro.schemaId) shouldBe
                    java.io.File(dir, "wanxiang_pro.custom.yaml")

                // 自定义文件夹里的 wanxiang 是 Base 语义，不会因为目录名不是 wanxiang-base 就变成 Pro
                java.io.File(dir, "wanxiang.schema.yaml")
                    .writeText("schema:\n  schema_id: wanxiang\n")
                resolveLayoutSyncTarget(WanxiangCustom.SCHEMA_BASE_26, "my-wanxiang", dir) shouldBe
                    LayoutSyncTarget(
                        packageId = "my-wanxiang",
                        dir = dir,
                        schemaId = WanxiangCustom.SCHEMA_BASE_26,
                        pro = false,
                    )

                // 不属于万象 Base/Pro 主方案的 live schema：即使目录里有同名文件也跳过
                java.io.File(dir, "wanxiang_t9.schema.yaml")
                    .writeText("schema:\n  schema_id: wanxiang_t9\n")
                resolveLayoutSyncTarget(WanxiangCustom.SCHEMA_BASE_T9, "my-wanxiang", dir) shouldBe null
                resolveLayoutSyncTarget("wanxiang_english", "my-wanxiang", dir) shouldBe null
                resolveLayoutSyncTarget("", "my-wanxiang", dir) shouldBe null

                // 活动包为空、目录里没有 live 方案源文件：跳过，不回退写内置包
                resolveLayoutSyncTarget(WanxiangCustom.SCHEMA_PRO_26, "", dir) shouldBe null
                resolveLayoutSyncTarget(
                    WanxiangCustom.SCHEMA_PRO_26,
                    "my-wanxiang",
                    java.io.File(dir, "empty"),
                ) shouldBe null
            } finally {
                dir.deleteRecursively()
            }
        }

        "自定义活动包同样满足定向部署前提" {
            canUseTargetedDeploy(
                currentSchemaId = WanxiangCustom.SCHEMA_PRO_26,
                targetSchemaId = WanxiangCustom.SCHEMA_PRO_26,
                activePackageId = "my-wanxiang",
                targetPackageId = "my-wanxiang",
            ) shouldBe true
        }

        "自定义文件夹里按目录 + schemaId 读取实际布局、辅助码缺失和九键格式" {
            val dir = java.nio.file.Files.createTempDirectory("bamboo-layout-read").toFile()
            try {
                WanxiangCustom.appliedLayoutInDir(dir, WanxiangCustom.SCHEMA_PRO_26) shouldBe null
                val proFile = WanxiangCustom.customFileInDir(dir, WanxiangCustom.SCHEMA_PRO_26)
                proFile.writeText(
                    """
                    $begin
                    patch:
                      speller/algebra:
                        __patch:
                          - wanxiang_algebra:/pro/全拼
                          - wanxiang_algebra:/pro/直接辅助
                          - wanxiang_algebra:/26jian
                    $end
                    """.trimIndent(),
                )
                WanxiangCustom.appliedLayoutInDir(dir, WanxiangCustom.SCHEMA_PRO_26) shouldBe
                    WanxiangPrefs.LAYOUT_26
                WanxiangCustom.isProAuxMissingInDir(dir, WanxiangCustom.SCHEMA_PRO_26) shouldBe false

                proFile.writeText(
                    """
                    $begin
                    patch:
                      speller/algebra:
                        __patch:
                          - wanxiang_algebra:/pro/全拼
                          - wanxiang_algebra:/18jian
                    $end
                    """.trimIndent(),
                )
                WanxiangCustom.appliedLayoutInDir(dir, WanxiangCustom.SCHEMA_PRO_26) shouldBe
                    WanxiangPrefs.LAYOUT_18
                WanxiangCustom.isProAuxMissingInDir(dir, WanxiangCustom.SCHEMA_PRO_26) shouldBe true

                val baseFile = WanxiangCustom.customFileInDir(dir, WanxiangCustom.SCHEMA_BASE_26)
                baseFile.writeText(
                    """
                    $begin
                    patch:
                      speller/algebra/+:
                        - erase/.*\d.*/
                        - ${WanxiangCustom.T9_CODE_MARKER}
                        - ${WanxiangCustom.T9_ALGEBRA_MARKER}
                      speller/algebra/0+:
                        - ${WanxiangCustom.T9_INPUT_METHOD_MARKER}
                    $end
                    """.trimIndent(),
                )
                WanxiangCustom.appliedLayoutInDir(dir, WanxiangCustom.SCHEMA_BASE_26) shouldBe
                    WanxiangPrefs.LAYOUT_9
                WanxiangCustom.isT9FormatCurrentInDir(dir, WanxiangCustom.SCHEMA_BASE_26) shouldBe true

                // 旧版九键把字面公式塞进 __patch：布局能读成 9，但不算当前格式，要重写升级
                baseFile.writeText(
                    """
                    $begin
                    patch:
                      speller/algebra:
                        __patch:
                          - ${WanxiangCustom.T9_ALGEBRA_MARKER}
                      speller/algebra/+:
                        - ${WanxiangCustom.T9_ALGEBRA_MARKER}
                    $end
                    """.trimIndent(),
                )
                WanxiangCustom.appliedLayoutInDir(dir, WanxiangCustom.SCHEMA_BASE_26) shouldBe
                    WanxiangPrefs.LAYOUT_9
                WanxiangCustom.isT9FormatCurrentInDir(dir, WanxiangCustom.SCHEMA_BASE_26) shouldBe false
            } finally {
                dir.deleteRecursively()
            }
        }

        "按是否 Pro 生成 algebra 节点，不再依赖目录或包名" {
            WanxiangCustom.algebraNodes(
                pro = true,
                fuzzy = setOf("nl"),
                encode = WanxiangPrefs.ENCODE_QUANPIN,
                scheme = "小鹤双拼",
                aux = WanxiangPrefs.AUX_INDIRECT,
                layout = WanxiangPrefs.LAYOUT_18,
            ) shouldBe
                listOf(
                    "wanxiang_algebra:/模糊音_nl",
                    "wanxiang_algebra:/pro/全拼",
                    "wanxiang_algebra:/pro/间接辅助",
                    "wanxiang_algebra:/18jian",
                )
            WanxiangCustom.algebraNodes(
                pro = false,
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
    })
