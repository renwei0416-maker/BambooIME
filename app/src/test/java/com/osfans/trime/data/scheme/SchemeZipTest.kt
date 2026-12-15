/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.scheme

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

private fun writeZip(file: File, entries: Map<String, String>) {
    ZipOutputStream(file.outputStream()).use { out ->
        for ((name, content) in entries) {
            out.putNextEntry(ZipEntry(name))
            out.write(content.toByteArray())
            out.closeEntry()
        }
    }
}

class SchemeZipTest : StringSpec({
    val base = Files.createTempDirectory("scheme-zip").toFile()

    "解压后剥掉唯一顶层包装目录" {
        val zip = File(base, "pkg.zip")
        writeZip(
            zip,
            mapOf(
                "rime-x/default.yaml" to "schema_list: []\n",
                "rime-x/demo.schema.yaml" to "schema:\n  schema_id: demo\n",
                "rime-x/cn_dicts/base.dict.yaml" to "name: base\n",
            ),
        )
        val dest = File(base, "out-1")
        val result = SchemeZip.extract(zip, dest)

        result.strippedPrefix shouldBe "rime-x"
        result.fileCount shouldBe 3
        result.contentRoot.name shouldBe "rime-x"
        File(result.contentRoot, "demo.schema.yaml").isFile shouldBe true
    }

    "没有包装目录时内容根就是解压根" {
        val zip = File(base, "flat.zip")
        writeZip(zip, mapOf("default.yaml" to "a: 1\n", "demo.schema.yaml" to "b: 2\n"))
        val dest = File(base, "out-2")
        val result = SchemeZip.extract(zip, dest)

        result.strippedPrefix shouldBe ""
        result.contentRoot.absolutePath shouldBe dest.absolutePath
    }

    "listEntries 流式计算 SHA-256，并能识别同大小但内容不同的文件" {
        val zip = File(base, "version.zip")
        writeZip(
            zip,
            mapOf(
                "rime-x/version.txt" to "18.2.1\n",
                "rime-x/demo.schema.yaml" to "schema:\n  schema_id: demo\n",
            ),
        )
        val entries = SchemeZip.listEntries(zip)

        entries.map { it.path } shouldContainExactly listOf("demo.schema.yaml", "version.txt")
        val version = entries.first { it.path == "version.txt" }
        version.size shouldBe 7L
        version.sha shouldBe SchemeDigest.sha256("18.2.1\n".toByteArray())

        // 本地版本同为 7 字节但内容不同：有了远端 SHA-256 后不能再按大小误判为未变化。
        val local = SchemeSnapshot.of(
            ShaKind.SHA256,
            SchemeEntry("version.txt", 7, SchemeDigest.sha256("18.3.9\n".toByteArray())),
        )
        val diff = SchemeDiff.compute(
            entries.map { SchemeEntry(it.path, it.size, it.sha) },
            local.entries,
        )
        diff.first { it.path == "version.txt" }.status shouldBe DiffStatus.MODIFIED
    }

    "拒绝带 .. 的压缩条目（zip slip）" {
        val zip = File(base, "evil.zip")
        writeZip(zip, mapOf("../evil.txt" to "bad"))
        shouldThrow<SchemeZip.UnsafeEntryException> {
            SchemeZip.extract(zip, File(base, "out-3"))
        }
    }

    "拒绝带盘符的压缩条目" {
        val zip = File(base, "evil-drive.zip")
        writeZip(zip, mapOf("C:/evil.txt" to "bad"))
        shouldThrow<SchemeZip.UnsafeEntryException> {
            SchemeZip.extract(zip, File(base, "out-4"))
        }
    }

    "isSchemeRoot 要求有 schema，default.yaml 可缺省" {
        val dir = File(base, "root-check").apply { mkdirs() }
        dir.resolve("default.yaml").writeText("a: 1\n")
        SchemeZip.isSchemeRoot(dir) shouldBe false
        dir.resolve("demo.schema.yaml").writeText("b: 2\n")
        SchemeZip.isSchemeRoot(dir) shouldBe true
        dir.resolve("default.yaml").delete()
        SchemeZip.isSchemeRoot(dir) shouldBe true
    }

    "findSchemeRoot 找最浅的方案根" {
        val parent = File(base, "nested").apply { mkdirs() }
        val inner = File(parent, "outer/inner").apply { mkdirs() }
        inner.resolve("default.yaml").writeText("a: 1\n")
        inner.resolve("demo.schema.yaml").writeText("b: 2\n")

        val found = SchemeZip.findSchemeRoot(parent)
        found shouldNotBe null
        found!!.name shouldBe "inner"
    }
})
