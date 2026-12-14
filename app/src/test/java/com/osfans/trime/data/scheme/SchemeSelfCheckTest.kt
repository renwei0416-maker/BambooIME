/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.scheme

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import java.io.File
import java.nio.file.Files

private fun pkg(vararg dictFiles: String): File {
    val dir = Files.createTempDirectory("scheme-selfcheck").toFile()
    dir.resolve("demo.schema.yaml").writeText(
        """
        schema:
          schema_id: demo
        translator:
          dictionary: cn_dicts/base
          import_tables:
            - cn_dicts/extra
            - table: cn_dicts/third
        """.trimIndent(),
    )
    for (path in dictFiles) {
        dir.resolve(path).apply { parentFile?.mkdirs() }.writeText("name: x\n")
    }
    return dir
}

class SchemeSelfCheckTest : StringSpec({
    val parse: (File, String) -> String = { file, key ->
        when (key) {
            "translator.dictionary" -> "\"cn_dicts/base\""
            "translator.import_tables" -> "[\"cn_dicts/extra\", {\"table\":\"cn_dicts/third\"}]"
            else -> ""
        }
    }

    "词库文件齐全时通过" {
        val dir = pkg(
            "cn_dicts/base.dict.yaml",
            "cn_dicts/extra.dict.yaml",
            "cn_dicts/third.txt",
        )

        val result = SchemeSelfCheck.check(dir, parse)
        result.checkedSchemas shouldBe 1
        result.isClean shouldBe true
        result.missing shouldBe emptyList()
    }

    "缺词库时逐个列出 schema 与引用" {
        val dir = pkg("cn_dicts/base.dict.yaml")

        val result = SchemeSelfCheck.check(dir, parse)
        result.isClean shouldBe false
        result.missing.map { it.schemaId } shouldContainExactly listOf("demo", "demo")
        result.missing.map { it.dictionary } shouldContainExactly listOf("cn_dicts/extra", "cn_dicts/third")
    }

    "引用写成完整文件名时也能识别" {
        val dir = pkg("cn_dicts/base.dict.yaml", "cn_dicts/extra.dict.yaml", "cn_dicts/third.txt")
        val fullNameParse: (File, String) -> String = { _, key ->
            when (key) {
                "translator.dictionary" -> "\"cn_dicts/base.dict.yaml\""
                "translator.import_tables" -> "[]"
                else -> ""
            }
        }
        SchemeSelfCheck.check(dir, fullNameParse).isClean shouldBe true
    }

    "解析失败或没有 schema 时不做判断" {
        val noSchema = Files.createTempDirectory("scheme-selfcheck-empty").toFile()
        val none = SchemeSelfCheck.check(noSchema, parse)
        none.checkedSchemas shouldBe 0
        none.isClean shouldBe true
    }

    "词库文件自身的 import_tables 缺失时递归查出" {
        val dir = Files.createTempDirectory("scheme-selfcheck-nested").toFile()
        dir.resolve("demo.schema.yaml").writeText("schema:\n  schema_id: demo\n")
        dir.resolve("cn_dicts/base.dict.yaml").apply { parentFile?.mkdirs() }
            .writeText("name: base\nimport_tables:\n  - cn_dicts/missing\n")
        val nestedParse: (File, String) -> String = { file, key ->
            when {
                key == "translator.dictionary" -> "\"cn_dicts/base\""
                key == "translator.import_tables" -> "[]"
                key == "import_tables" && file.name == "base.dict.yaml" ->
                    "[\"cn_dicts/missing\"]"
                else -> ""
            }
        }

        val result = SchemeSelfCheck.check(dir, nestedParse)
        result.checkedSchemas shouldBe 1
        result.missing.map { it.schemaId } shouldContainExactly listOf("demo")
        result.missing.map { it.dictionary } shouldContainExactly listOf("cn_dicts/missing")
    }

    "可以只检查指定的 schema 文件" {
        val dir = pkg("cn_dicts/base.dict.yaml", "cn_dicts/extra.dict.yaml", "cn_dicts/third.txt")
        dir.resolve("other.schema.yaml").writeText("schema:\n  schema_id: other\n")
        val onlyDemo = SchemeSelfCheck.check(dir, parse, listOf(File(dir, "demo.schema.yaml")))

        onlyDemo.checkedSchemas shouldBe 1
        onlyDemo.isClean shouldBe true
    }
})
