// SPDX-FileCopyrightText: 2026 BambooIME contributors
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.data.packaging

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain

/**
 * default.custom.yaml 里 schema_list 的合并：
 *  - `patch:` 段里的顶格注释不能把段截断（否则已有 schema_list 识别不到、又插一份）；
 *  - schema_list 列表中间 / 段中的注释也不能截断列表（否则旧列表项残留成重复项）。
 */
class PackageSchemaListTest :
    StringSpec({
        val block = "  schema_list:\n    - schema: wanxiang\n    - schema: wanxiang_t9\n"

        fun schemaListCount(text: String): Int =
            text.lines().count { it.trimStart().startsWith("schema_list:") }

        "已有 schema_list 位于顶格注释之后时原地替换，不产生第二个 schema_list" {
            val old = "patch:\n  custom_key: 1\n# 用户注释\n  schema_list:\n    - schema: old_one\n  other: 2\n"
            val out = PackageSchemaList.withSchemaList(old, block)
            schemaListCount(out) shouldBe 1
            out shouldContain "  schema_list:\n    - schema: wanxiang\n    - schema: wanxiang_t9\n"
            out shouldNotContain "old_one"
            out shouldContain "  custom_key: 1"
            out shouldContain "# 用户注释"
            out shouldContain "  other: 2"
            // 再次写入结果不变
            PackageSchemaList.withSchemaList(out, block) shouldBe out
        }

        "schema_list 列表中间出现顶格注释时不提前截断（旧列表项不能残留）" {
            val old =
                "patch:\n  custom_key: 1\n  schema_list:\n    # 列表注释\n    - schema: old_one\n" +
                    "# 段中顶格注释\n    - schema: old_two\n  other: 2\n"
            val out = PackageSchemaList.withSchemaList(old, block)
            schemaListCount(out) shouldBe 1
            out shouldNotContain "old_one"
            out shouldNotContain "old_two"
            out shouldContain "    - schema: wanxiang_t9"
            out shouldContain "  custom_key: 1"
            out shouldContain "  other: 2"
        }

        "没有 patch 的旧文件补一个 patch: 段并保留原内容" {
            val old = "customization:\n  distribution_code_name: bambooime\n"
            val out = PackageSchemaList.withSchemaList(old, block)
            out shouldBe "patch:\n" + block + old
        }

        "顶格注释开头的旧文件写入两次都只有一份 schema_list，注释保留" {
            val old = "patch:\n# 用户自建的说明\n  schema_list:\n    - schema: old\n"
            val first = PackageSchemaList.withSchemaList(old, block)
            val second = PackageSchemaList.withSchemaList(first, block)
            schemaListCount(first) shouldBe 1
            schemaListCount(second) shouldBe 1
            first shouldNotContain "old"
            first shouldContain "# 用户自建的说明"
            first shouldContain "    - schema: wanxiang\n    - schema: wanxiang_t9"
            second shouldBe first
        }

        "空的 patch: {} 也能写入，已有其他 patch 键保留" {
            val old = "patch: {}\n"
            val out = PackageSchemaList.withSchemaList(old, block)
            out shouldBe "patch:\n$block"
        }

        "从 default.custom 的文本里读出已启用方案，供向导追加时保留其他方案" {
            val text =
                """
                patch:
                  schema_list:
                    - schema: wanxiang
                    - schema: "wanxiang_t9" # 九键
                  "schema_list/@next": {}
                customization:
                  distribution: bambooime
                """.trimIndent()
            PackageSchemaList.schemaIdsInText(text) shouldBe listOf("wanxiang", "wanxiang_t9")
            PackageSchemaList.schemaIdsInText("patch: {}\n") shouldBe emptyList()
        }
    })
