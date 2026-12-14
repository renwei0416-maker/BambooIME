/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.scheme

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File
import java.nio.file.Files

class SchemeCheckerTest : StringSpec({
    fun tempDir(): File = Files.createTempDirectory("scheme-checker").toFile()

    fun File.write(name: String, content: ByteArray): File = File(this, name).apply {
        parentFile?.mkdirs()
        writeBytes(content)
    }

    fun File.write(name: String, content: String): File = write(name, content.toByteArray(Charsets.UTF_8))

    /** 键为「文件名#yaml键」，值为 nativeParseYaml 风格 JSON 文本。 */
    fun parserOf(values: Map<String, String>) = { file: File, key: String ->
        values["${file.name}#$key"]
    }

    "缺少 default.yaml 时判为可修复，并给出生成修复" {
        val dir = tempDir()
        dir.write("拼音.schema.yaml", "schema_id: 拼音")
        dir.write("五笔.schema.yaml", "schema_id: 五笔")
        val report = SchemeChecker.check(dir) { _, _ -> null }

        report.root shouldBe dir
        report.status shouldBe SchemeHealth.Status.REPAIRABLE
        report.schemas.map { it.id } shouldBe listOf("五笔", "拼音")
        val item = report.items.firstOrNull { it.message.contains("default.yaml") && it.message.contains("缺少") }
        item shouldNotBe null
        item!!.severity shouldBe SchemeHealth.Severity.FATAL
        val fix = item.fix!!
        fix.kind shouldBe SchemeHealth.FixKind.CREATE_DEFAULT
        fix.schemas.map { it.id } shouldBe listOf("五笔", "拼音")
    }

    "schema_list 缺项生成追加修复，失效项生成移除修复" {
        val dir = tempDir()
        dir.write("拼音.schema.yaml", "schema_id: 拼音")
        dir.write("五笔.schema.yaml", "schema_id: 五笔")
        val default = dir.write(
            "default.yaml",
            """
            # 方案列表
            schema_list:
              - schema: 拼音
              - schema: 失效
            """.trimIndent(),
        )
        val values = mapOf(
            "default.yaml#schema_list" to """[{"schema":"拼音"},{"schema":"失效"}]""",
        )
        val report = SchemeChecker.check(dir, parserOf(values))

        report.status shouldBe SchemeHealth.Status.REPAIRABLE
        val append = report.items.first { it.message.contains("没列进") }.fix!!
        append.kind shouldBe SchemeHealth.FixKind.APPEND_TO_LIST
        append.schemas.map { it.id } shouldBe listOf("五笔")
        val remove = report.items.first { it.message.contains("不存在") }.fix!!
        remove.kind shouldBe SchemeHealth.FixKind.REMOVE_FROM_LIST
        remove.schemas.map { it.id } shouldBe listOf("失效")
    }

    "schema 放在子目录时报错" {
        val dir = tempDir()
        dir.write("拼音.schema.yaml", "schema_id: 拼音")
        dir.write("default.yaml", "schema_list:\n  - schema: 拼音\n")
        dir.write("sub/其他.schema.yaml", "schema_id: 其他")
        val values = mapOf("default.yaml#schema_list" to """[{"schema":"拼音"}]""")
        val report = SchemeChecker.check(dir, parserOf(values))

        report.items.any { it.severity == SchemeHealth.Severity.ERROR && it.message.contains("子目录") } shouldBe true
    }

    "schema_id 与文件名不一致给警告，缺失时回退文件名" {
        val dir = tempDir()
        dir.write("a.schema.yaml", "schema_id: 别的名字")
        dir.write("c.schema.yaml", "schema_id: c")
        dir.write("default.yaml", "schema_list:\n  - schema: a\n  - schema: c\n")
        val values = mapOf(
            "a.schema.yaml#schema_id" to "\"别的名字\"",
            "c.schema.yaml#schema_id" to "\"c\"",
            "default.yaml#schema_list" to """[{"schema":"a"},{"schema":"c"}]""",
        )
        val report = SchemeChecker.check(dir, parserOf(values))

        report.schemas.map { it.id } shouldBe listOf("别的名字", "c")
        report.items.any { it.message.contains("不一致") } shouldBe true
    }

    "词典缺失报错误，BOM 报警告并给出移除修复" {
        val dir = tempDir()
        dir.write("拼音.schema.yaml", "schema_id: 拼音")
        val bomSchema = File(dir, "bom.schema.yaml")
        bomSchema.writeBytes(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "schema_id: bom\n".toByteArray())
        dir.write("default.yaml", "schema_list:\n  - schema: 拼音\n  - schema: bom\n")
        val values = mapOf(
            "拼音.schema.yaml#translator.dictionary" to "\"cn_dicts/base\"",
            "default.yaml#schema_list" to """[{"schema":"拼音"},{"schema":"bom"}]""",
        )
        val report = SchemeChecker.check(dir, parserOf(values))

        report.items.any { it.severity == SchemeHealth.Severity.ERROR && it.message.contains("词典文件缺失") } shouldBe true
        val bom = report.items.first { it.fix?.kind == SchemeHealth.FixKind.REMOVE_BOM }
        bom.severity shouldBe SchemeHealth.Severity.WARNING
        bom.file?.name shouldBe "bom.schema.yaml"
    }

    "修复计划合并同一文件的增删，应用后备份并写盘" {
        val dir = tempDir()
        dir.write("拼音.schema.yaml", "schema_id: 拼音")
        dir.write("五笔.schema.yaml", "schema_id: 五笔")
        val original = "schema_list:\r\n  - schema: 拼音\r\n  - schema: 失效\r\n"
        dir.write("default.yaml", original)
        val plan = SchemeRepair.plan(
            dir,
            listOf(
                SchemeHealth.Fix(SchemeHealth.FixKind.REMOVE_FROM_LIST, File(dir, "default.yaml"), listOf(SchemeHealth.SchemaRef("失效", File(dir, "default.yaml")))),
                SchemeHealth.Fix(SchemeHealth.FixKind.APPEND_TO_LIST, File(dir, "default.yaml"), listOf(SchemeHealth.SchemaRef("五笔", File(dir, "五笔.schema.yaml")))),
            ),
        )

        plan.changes.size shouldBe 1
        val result = SchemeRepair.apply(plan)
        result.failures shouldBe emptyList()
        result.written.size shouldBe 1
        val text = File(dir, "default.yaml").readText()
        text shouldContain "拼音"
        text shouldContain "五笔"
        text shouldNotContain "失效"
        text shouldContain "\r\n"
        result.backupDir shouldNotBe null
        File(result.backupDir, "default.yaml").readText() shouldBe original
    }

    "没有 default.yaml 时生成整份文件" {
        val dir = tempDir()
        dir.write("拼音.schema.yaml", "schema_id: 拼音")
        dir.write("五笔.schema.yaml", "schema_id: 五笔")
        val plan = SchemeRepair.plan(
            dir,
            listOf(
                SchemeHealth.Fix(
                    SchemeHealth.FixKind.CREATE_DEFAULT,
                    File(dir, "default.yaml"),
                    listOf(SchemeHealth.SchemaRef("五笔", File(dir, "五笔.schema.yaml")), SchemeHealth.SchemaRef("拼音", File(dir, "拼音.schema.yaml"))),
                ),
            ),
        )

        SchemeRepair.apply(plan)
        val text = File(dir, "default.yaml").readText()
        text shouldContain "config_version:"
        text shouldContain "schema_list:"
        text shouldContain "- schema: 五笔"
        text shouldContain "- schema: 拼音"
    }

    "没有 schema_list 时把整块追加到文末" {
        val text = SchemeRepair.patchSchemaList("# 别的配置\nkey: value\n", emptyList(), listOf("拼音"))
        text shouldContain "schema_list:"
        text shouldContain "- schema: 拼音"
        text shouldContain "# 别的配置"
    }

    "自动定位方案根目录" {
        val outer = tempDir()
        outer.write("方案/拼音.schema.yaml", "schema_id: 拼音")
        val report = SchemeChecker.check(outer) { _, _ -> null }

        report.root?.name shouldBe "方案"
        report.items.any { it.severity == SchemeHealth.Severity.INFO && it.message.contains("子目录") } shouldBe true
        report.root shouldNotBe null
    }

    "完全找不到方案文件时判为不可用" {
        val dir = tempDir()
        dir.write("readme.txt", "hi")
        val report = SchemeChecker.check(dir) { _, _ -> null }

        report.status shouldBe SchemeHealth.Status.BROKEN
        report.root shouldBe null
        report.items.any { it.severity == SchemeHealth.Severity.FATAL } shouldBe true
    }

    "没有问题时判为可用" {
        val dir = tempDir()
        dir.write("拼音.schema.yaml", "schema_id: 拼音")
        dir.write("拼音.dict.yaml", "name: 拼音")
        dir.write("default.yaml", "schema_list:\n  - schema: 拼音\n")
        val values = mapOf(
            "拼音.schema.yaml#schema_id" to "\"拼音\"",
            "拼音.schema.yaml#translator.dictionary" to "\"拼音\"",
            "default.yaml#schema_list" to """[{"schema":"拼音"}]""",
        )
        val report = SchemeChecker.check(dir, parserOf(values))

        report.status shouldBe SchemeHealth.Status.HEALTHY
        report.items.none { it.severity != SchemeHealth.Severity.INFO } shouldBe true
    }

    "schema_id 位于 schema 段下时也能读到" {
        val dir = tempDir()
        dir.write("liuli3.schema.yaml", "schema:\n  schema_id: liuli3\n")
        dir.write("luna_pinyin.schema.yaml", "schema:\n  schema_id: luna_pinyin\n")
        val values = mapOf(
            "liuli3.schema.yaml#schema.schema_id" to "\"liuli3\"",
            "luna_pinyin.schema.yaml#schema.schema_id" to "\"luna_pinyin\"",
        )
        val report = SchemeChecker.check(dir, parserOf(values))

        report.schemas.map { it.id } shouldBe listOf("liuli3", "luna_pinyin")
        report.items.none { it.message.contains("schema_id") } shouldBe true
    }

    "解析器返回字面量 null 时回退文件名，不把 null 写进列表" {
        val dir = tempDir()
        dir.write("三定版.schema.yaml", "schema:\n  schema_id: liuli3\n")
        val report = SchemeChecker.check(dir) { _, _ -> "null" }

        report.schemas.map { it.id } shouldBe listOf("三定版")
        val create = report.items.first { it.fix?.kind == SchemeHealth.FixKind.CREATE_DEFAULT }.fix!!
        create.schemas.map { it.id } shouldBe listOf("三定版")
    }

    "schema_list 里的字面量 null 项会被当作失效项移除" {
        val dir = tempDir()
        dir.write("liuli3.schema.yaml", "schema:\n  schema_id: liuli3\n")
        dir.write("default.yaml", "config_version: \"1.0\"\nschema_list:\n  - schema: null\n")
        val values = mapOf(
            "liuli3.schema.yaml#schema.schema_id" to "\"liuli3\"",
            "default.yaml#schema_list" to """[{"schema":null}]""",
        )
        val report = SchemeChecker.check(dir, parserOf(values))

        val remove = report.items.first { it.fix?.kind == SchemeHealth.FixKind.REMOVE_FROM_LIST }.fix!!
        remove.schemas.map { it.id } shouldBe listOf("null")
        val append = report.items.first { it.fix?.kind == SchemeHealth.FixKind.APPEND_TO_LIST }.fix!!
        append.schemas.map { it.id } shouldBe listOf("liuli3")

        val plan = SchemeRepair.plan(dir, listOf(remove, append))
        val text = String(plan.changes.single().content)
        text shouldNotContain "- schema: null"
        text shouldContain "- schema: liuli3"
    }

    "引用检查接入检测：shared 里的 preset 不误报，空 custom schema_list 给警告" {
        val dir = tempDir()
        dir.write("a.schema.yaml", "schema:\n  schema_id: a\n")
        dir.write("default.yaml", "schema_list:\n  - schema: a\n")
        dir.write("default.custom.yaml", "patch:\n  schema_list: []\n")
        val shared = tempDir()
        shared.write("symbols.yaml", "x")
        val values = mapOf(
            "a.schema.yaml#schema.schema_id" to "\"a\"",
            "a.schema.yaml#" to """{"schema":{"schema_id":"a"},"punctuator":{"import_preset":"symbols"}}""",
            "default.yaml#schema_list" to """[{"schema":"a"}]""",
            "default.custom.yaml#patch" to """{"schema_list":[]}""",
        )
        val report = SchemeChecker.check(dir, parserOf(values), shared)

        report.items.none { it.message.contains("import_preset") } shouldBe true
        report.items.any { it.severity == SchemeHealth.Severity.WARNING && it.message.contains("patch.schema_list") } shouldBe true
    }

    "引用检查在 shared 缺少 preset 时报错" {
        val dir = tempDir()
        dir.write("a.schema.yaml", "schema:\n  schema_id: a\n")
        dir.write("default.yaml", "schema_list:\n  - schema: a\n")
        val values = mapOf(
            "a.schema.yaml#schema.schema_id" to "\"a\"",
            "a.schema.yaml#" to """{"schema":{"schema_id":"a"},"punctuator":{"import_preset":"symbols"}}""",
            "default.yaml#schema_list" to """[{"schema":"a"}]""",
        )
        val report = SchemeChecker.check(dir, parserOf(values), tempDir())

        report.items.any { it.severity == SchemeHealth.Severity.ERROR && it.message.contains("symbols.yaml") } shouldBe true
    }

    "schema_id 缺失时报错" {
        val dir = tempDir()
        dir.write("a.schema.yaml", "")
        dir.write("default.yaml", "schema_list:\n  - schema: a\n")
        val values = mapOf("default.yaml#schema_list" to """[{"schema":"a"}]""")
        val report = SchemeChecker.check(dir, parserOf(values))

        report.items.any { it.severity == SchemeHealth.Severity.ERROR && it.message.contains("schema_id") } shouldBe true
    }

    "包内缺少 default.yaml 但内置共享默认存在时不再报缺 default" {
        val dir = tempDir()
        dir.write("a.schema.yaml", "schema:\n  schema_id: a\n")
        val shared = tempDir()
        shared.write("default.yaml", "config_version: \"0.16.minimal\"\nschema_list: []\n")
        val values = mapOf("a.schema.yaml#schema.schema_id" to "\"a\"")
        val report = SchemeChecker.check(dir, parserOf(values), shared)

        report.status shouldBe SchemeHealth.Status.HEALTHY
        report.items.none { it.message.contains("缺少 default.yaml") } shouldBe true
        report.fixes.none { it.kind == SchemeHealth.FixKind.CREATE_DEFAULT } shouldBe true
        report.items.any { it.severity == SchemeHealth.Severity.INFO && it.message.contains("共享默认") } shouldBe true
    }

    "缺失的 schema 依赖只给警告，不判为不可用" {
        val dir = tempDir()
        dir.write("a.schema.yaml", "schema:\n  schema_id: a\n  dependencies: [luna_quanpin]\n")
        dir.write("default.yaml", "schema_list:\n  - schema: a\n")
        val values = mapOf(
            "a.schema.yaml#schema.schema_id" to "\"a\"",
            "a.schema.yaml#" to """{"schema":{"schema_id":"a","dependencies":["luna_quanpin"]}}""",
            "default.yaml#schema_list" to """[{"schema":"a"}]""",
        )
        val report = SchemeChecker.check(dir, parserOf(values))

        report.status shouldBe SchemeHealth.Status.HEALTHY
        report.items.any {
            it.severity == SchemeHealth.Severity.WARNING && it.message.contains("luna_quanpin.schema.yaml")
        } shouldBe true
    }

    "未启用方案的问题不影响整包可用状态" {
        val dir = tempDir()
        dir.write("a.schema.yaml", "schema:\n  schema_id: a\n")
        dir.write("b.schema.yaml", "schema:\n  schema_id: b\n")
        dir.write("default.yaml", "schema_list:\n  - schema: a\n")
        dir.write("default.custom.yaml", "patch:\n  schema_list:\n    - schema: a\n")
        val values = mapOf(
            "a.schema.yaml#schema.schema_id" to "\"a\"",
            "a.schema.yaml#" to """{"schema":{"schema_id":"a"}}""",
            "b.schema.yaml#schema.schema_id" to "\"b\"",
            "b.schema.yaml#" to """{"schema":{"schema_id":"b"},"punctuator":{"import_preset":"symbols"}}""",
            "default.yaml#schema_list" to """[{"schema":"a"}]""",
            "default.custom.yaml#patch" to """{"schema_list":[{"schema":"a"}]}""",
        )
        val report = SchemeChecker.check(dir, parserOf(values), tempDir())

        report.status shouldBe SchemeHealth.Status.HEALTHY
        report.items.none {
            it.severity == SchemeHealth.Severity.ERROR && it.message.contains("symbols")
        } shouldBe true
    }

    "启用列表以 default.custom.yaml 的 patch.schema_list 为准" {
        val dir = tempDir()
        dir.write("a.schema.yaml", "schema:\n  schema_id: a\n")
        dir.write("b.schema.yaml", "schema:\n  schema_id: b\n")
        dir.write("default.yaml", "schema_list:\n  - schema: a\n")
        dir.write("default.custom.yaml", "patch:\n  schema_list:\n    - schema: b\n")
        val values = mapOf(
            "a.schema.yaml#schema.schema_id" to "\"a\"",
            "a.schema.yaml#" to """{"schema":{"schema_id":"a"},"punctuator":{"import_preset":"symbols"}}""",
            "b.schema.yaml#schema.schema_id" to "\"b\"",
            "b.schema.yaml#" to """{"schema":{"schema_id":"b"}}""",
            "default.yaml#schema_list" to """[{"schema":"a"}]""",
            "default.custom.yaml#patch" to """{"schema_list":[{"schema":"b"}]}""",
        )
        val report = SchemeChecker.check(dir, parserOf(values), tempDir())

        report.status shouldBe SchemeHealth.Status.HEALTHY
        report.items.none { it.message.contains("symbols") } shouldBe true
    }

    "无包内 default.yaml 时按 default.custom 的 schema_list 启用方案并检查引用" {
        val dir = tempDir()
        dir.write("a.schema.yaml", "schema:\n  schema_id: a\n")
        dir.write("b.schema.yaml", "schema:\n  schema_id: b\n")
        dir.write("default.custom.yaml", "patch:\n  schema_list:\n    - schema: a\n")
        val shared = tempDir()
        shared.write("default.yaml", "schema_list: []\n")
        val values = mapOf(
            "a.schema.yaml#schema.schema_id" to "\"a\"",
            "a.schema.yaml#" to """{"schema":{"schema_id":"a"}}""",
            "b.schema.yaml#schema.schema_id" to "\"b\"",
            "b.schema.yaml#" to """{"schema":{"schema_id":"b"},"punctuator":{"import_preset":"symbols"}}""",
            "default.custom.yaml#patch" to """{"schema_list":[{"schema":"a"}]}""",
        )
        val report = SchemeChecker.check(dir, parserOf(values), shared)

        report.status shouldBe SchemeHealth.Status.HEALTHY
        report.items.any { it.severity == SchemeHealth.Severity.INFO && it.message.contains("共享默认") } shouldBe true
        report.items.none { it.message.contains("symbols") } shouldBe true
    }

    "词库文件的 import_tables 缺项时报错误" {
        val dir = tempDir()
        dir.write("a.schema.yaml", "schema:\n  schema_id: a\n")
        dir.write("base.dict.yaml", "name: base\nimport_tables:\n  - missing_table\n")
        dir.write("default.yaml", "schema_list:\n  - schema: a\n")
        val values = mapOf(
            "a.schema.yaml#schema.schema_id" to "\"a\"",
            "a.schema.yaml#translator.dictionary" to "\"base\"",
            "base.dict.yaml#import_tables" to """["missing_table"]""",
            "default.yaml#schema_list" to """[{"schema":"a"}]""",
        )
        val report = SchemeChecker.check(dir, parserOf(values))

        report.status shouldBe SchemeHealth.Status.BROKEN
        report.items.any {
            it.severity == SchemeHealth.Severity.ERROR && it.message.contains("missing_table")
        } shouldBe true
    }
})
