/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.scheme

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import java.io.File
import java.nio.file.Files

class SchemeReferenceCheckTest : StringSpec({
    fun tempDir(): File = Files.createTempDirectory("scheme-ref").toFile()

    fun File.write(name: String, content: String = "x"): File = File(this, name).apply {
        parentFile?.mkdirs()
        writeText(content)
    }

    /** 键为「文件名#yaml键」，值为 nativeParseYaml 风格 JSON 文本。 */
    fun parserOf(values: Map<String, String>) = { file: File, key: String ->
        values["${file.name}#$key"]
    }

    "dependencies 缺失时给警告，shared 里有则通过" {
        val dir = tempDir()
        val schema = dir.write("a.schema.yaml")
        val shared = tempDir()
        val values = mapOf(
            "a.schema.yaml#" to """{"schema":{"schema_id":"a","dependencies":["melt_eng","radical_pinyin"]}}""",
        )

        val missing = SchemeReferenceCheck.check(dir, listOf(schema), shared, parserOf(values))
        missing.shouldHaveSize(1)
        missing.single().severity shouldBe SchemeHealth.Severity.WARNING
        missing.single().message shouldContain "melt_eng.schema.yaml"

        shared.write("melt_eng.schema.yaml")
        shared.write("radical_pinyin.schema.yaml")
        SchemeReferenceCheck.check(dir, listOf(schema), shared, parserOf(values)).size shouldBe 0
    }

    "import_preset 引用的 preset 缺失时报错，包根或 shared 有则通过" {
        val dir = tempDir()
        val schema = dir.write("a.schema.yaml")
        val shared = tempDir()
        val values = mapOf(
            "a.schema.yaml#" to """{"punctuator":{"import_preset":"symbols"},"key_binder":{"import_preset":"default"}}""",
        )

        val issues = SchemeReferenceCheck.check(dir, listOf(schema), shared, parserOf(values))
        issues.any { it.severity == SchemeHealth.Severity.ERROR && it.message.contains("symbols.yaml") } shouldBe true
        issues.any { it.severity == SchemeHealth.Severity.ERROR && it.message.contains("default.yaml") } shouldBe true

        shared.write("symbols.yaml")
        dir.write("default.yaml")
        SchemeReferenceCheck.check(dir, listOf(schema), shared, parserOf(values)).size shouldBe 0
    }

    "__patch 外部配置引用缺失时报错，本地路径不误报" {
        val dir = tempDir()
        val schema = dir.write("a.schema.yaml")
        val values = mapOf(
            "a.schema.yaml#" to """{"speller":{"algebra":{"__patch":["pinyin:/abbreviation","local/node"]}}}""",
        )

        val issues = SchemeReferenceCheck.check(dir, listOf(schema), null, parserOf(values))
        issues.shouldHaveSize(1)
        issues.single().severity shouldBe SchemeHealth.Severity.ERROR
        issues.single().message shouldContain "pinyin.yaml"

        dir.write("pinyin.yaml")
        SchemeReferenceCheck.check(dir, listOf(schema), null, parserOf(values)).size shouldBe 0
    }

    "opencc_config 缺失时给警告，opencc 目录里有则通过" {
        val dir = tempDir()
        val schema = dir.write("a.schema.yaml")
        val values = mapOf(
            "a.schema.yaml#" to """{"simplifier":{"opencc_config":"emoji.json"}}""",
        )

        val issues = SchemeReferenceCheck.check(dir, listOf(schema), null, parserOf(values))
        issues.shouldHaveSize(1)
        issues.single().severity shouldBe SchemeHealth.Severity.WARNING
        issues.single().message shouldContain "emoji.json"

        dir.write("opencc/emoji.json", "{}")
        SchemeReferenceCheck.check(dir, listOf(schema), null, parserOf(values)).size shouldBe 0
    }

    "lua 组件模块缺失时给警告，全局函数写法不误报" {
        val dir = tempDir()
        val schema = dir.write("a.schema.yaml")
        val values = mapOf(
            "a.schema.yaml#" to
                """{"engine":{"filters":["lua_filter@*wanxiang.charset_filter@ns","lua_filter@corrector"]}}""",
        )

        val issues = SchemeReferenceCheck.check(dir, listOf(schema), null, parserOf(values))
        issues.shouldHaveSize(1)
        issues.single().severity shouldBe SchemeHealth.Severity.WARNING
        issues.single().message shouldContain "lua/wanxiang/charset_filter.lua"

        dir.write("lua/wanxiang/charset_filter.lua")
        SchemeReferenceCheck.check(dir, listOf(schema), null, parserOf(values)).size shouldBe 0
    }

    "配置段存在但 engine 没有对应组件时给警告" {
        val dir = tempDir()
        val schema = dir.write("a.schema.yaml")
        val values = mapOf(
            "a.schema.yaml#" to """{"punctuator":{"half_shape":{}},"engine":{"processors":["punct"]}}""",
        )

        val issues = SchemeReferenceCheck.check(dir, listOf(schema), null, parserOf(values))
        issues.any { it.severity == SchemeHealth.Severity.WARNING && it.message.contains("punctuator") } shouldBe true
    }

    "解析器返回整份文档以外的值时静默跳过" {
        val dir = tempDir()
        val schema = dir.write("a.schema.yaml")
        val values = mapOf(
            "a.schema.yaml#" to "null",
        )

        SchemeReferenceCheck.check(dir, listOf(schema), null, parserOf(values)).size shouldBe 0
    }
})
