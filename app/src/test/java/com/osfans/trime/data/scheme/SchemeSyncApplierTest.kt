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
import java.io.IOException
import java.nio.file.Files

private fun newPackage(): File {
    val dir = Files.createTempDirectory("scheme-pkg").toFile()
    dir.resolve("default.yaml").writeText("old\n")
    dir.resolve("cn_dicts").mkdirs()
    dir.resolve("cn_dicts/base.dict.yaml").writeText("base\n")
    return dir
}

class SchemeSyncApplierTest : StringSpec({
    "覆盖安装先备份现有目录" {
        val pkg = newPackage()
        val applier = SchemeSyncApplier(pkg)

        applier.prepare(SyncMode.OVERWRITE)

        applier.packageDir.resolve("default.yaml").readText() shouldBe "old\n"
        val backup = applier.packageDir.listFiles()!!.first { it.name.startsWith(".backup-") }
        File(backup, "default.yaml").readText() shouldBe "old\n"
        File(backup, "cn_dicts/base.dict.yaml").isFile shouldBe true
        applier.packageDir.resolve(SchemeSyncApplier.STAGING_DIR).isDirectory shouldBe true
        applier.finish()
        applier.packageDir.resolve(SchemeSyncApplier.STAGING_DIR).exists() shouldBe false
    }

    "增量安装只写传入的文件，并原子替换目标" {
        val pkg = newPackage()
        val staged = Files.createTempDirectory("scheme-staged").toFile()
        staged.resolve("default.yaml").writeText("new\n")
        staged.resolve("extra").mkdirs()
        staged.resolve("extra/add.yaml").writeText("add\n")

        val result = SchemeSyncApplier(pkg).applyFromStaged(
            sourceRoot = staged,
            entries = listOf(
                SchemeEntry("default.yaml", 4, ""),
                SchemeEntry("extra/add.yaml", 4, ""),
            ),
            mode = SyncMode.INCREMENTAL,
        )

        result.failures shouldBe emptyList()
        result.written shouldContainExactly listOf("default.yaml", "extra/add.yaml")
        result.backupDir shouldBe null
        pkg.resolve("default.yaml").readText() shouldBe "new\n"
        pkg.resolve("extra/add.yaml").readText() shouldBe "add\n"
        pkg.resolve(SchemeSyncApplier.STAGING_DIR).exists() shouldBe false
    }

    "解压目录缺文件时记入失败但继续处理其它文件" {
        val pkg = newPackage()
        val staged = Files.createTempDirectory("scheme-staged-missing").toFile()
        staged.resolve("present.yaml").writeText("ok\n")

        val result = SchemeSyncApplier(pkg).applyFromStaged(
            sourceRoot = staged,
            entries = listOf(
                SchemeEntry("missing.yaml", 1, ""),
                SchemeEntry("present.yaml", 3, ""),
            ),
            mode = SyncMode.INCREMENTAL,
        )

        result.failures.map { it.path } shouldContainExactly listOf("missing.yaml")
        result.written shouldContainExactly listOf("present.yaml")
        pkg.resolve("present.yaml").isFile shouldBe true
    }

    "git 源校验摘要，失败文件收集起来且不落盘" {
        val pkg = newPackage()
        val good = "good\n".toByteArray()
        val goodEntry = SchemeEntry("good.yaml", good.size.toLong(), SchemeDigest.gitBlobSha1(good))
        val badEntry = SchemeEntry("bad.yaml", 4, "0".repeat(40))

        val result = SchemeSyncApplier(pkg).applyFromGit(
            entries = listOf(goodEntry, badEntry),
            kept = 7,
            kind = ShaKind.GIT_BLOB_SHA1,
            mode = SyncMode.INCREMENTAL,
            download = { entry, target ->
                target.writeBytes(if (entry.path == "good.yaml") good else "bad\n".toByteArray())
            },
        )

        result.kept shouldBe 7
        result.written shouldContainExactly listOf("good.yaml")
        result.failures.map { it.path } shouldContainExactly listOf("bad.yaml")
        pkg.resolve("good.yaml").readText() shouldBe "good\n"
        pkg.resolve("bad.yaml").exists() shouldBe false
        pkg.resolve(SchemeSyncApplier.STAGING_DIR).exists() shouldBe false
    }

    "大小不符时不进入提交" {
        val pkg = Files.createTempDirectory("scheme-pkg-size").toFile()
        val staged = Files.createTempFile("scheme-file", ".yaml").toFile()

        shouldThrow<IOException> {
            SchemeSyncApplier(pkg).checkFile(staged, SchemeEntry("x.yaml", 999, ""), null)
        }
    }

    "进度回调按文件数推进" {
        val pkg = Files.createTempDirectory("scheme-pkg-progress").toFile()
        val staged = Files.createTempDirectory("scheme-staged-progress").toFile()
        staged.resolve("a.yaml").writeText("a\n")
        staged.resolve("b.yaml").writeText("b\n")
        val seen = ArrayList<Pair<Int, Int>>()

        SchemeSyncApplier(pkg).applyFromStaged(
            sourceRoot = staged,
            entries = listOf(SchemeEntry("a.yaml", 2, ""), SchemeEntry("b.yaml", 2, "")),
            mode = SyncMode.INCREMENTAL,
            onProgress = { seen.add(it.done to it.total) },
        )

        seen shouldContainExactly listOf(1 to 2, 2 to 2)
    }

    "copyTree 跳过备份目录与临时目录，避免备份套备份" {
        val source = Files.createTempDirectory("scheme-copy-src").toFile()
        source.resolve("a.yaml").writeText("a\n")
        source.resolve(".backup-old").mkdirs()
        source.resolve(".backup-old/b.yaml").writeText("b\n")
        source.resolve(".staging").mkdirs()
        source.resolve(".staging/c.yaml").writeText("c\n")
        val dest = Files.createTempDirectory("scheme-copy-dst").toFile().resolve("copied")

        SchemeSyncApplier.copyTree(source, dest)

        dest.resolve("a.yaml").isFile shouldBe true
        dest.resolve(".backup-old").exists() shouldBe false
        dest.resolve(".staging").exists() shouldBe false
        dest.isDirectory shouldNotBe false
    }
})
