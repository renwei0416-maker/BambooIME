/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.scheme

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import java.io.File
import java.io.IOException
import java.nio.file.Files

private fun newPackageDir(): File {
    val dir = Files.createTempDirectory("scheme-backup-pkg").toFile()
    dir.resolve("default.yaml").writeText("current\n")
    dir.resolve("cn_dicts").mkdirs()
    dir.resolve("cn_dicts/base.dict.yaml").writeText("current\n")
    return dir
}

private fun newBackup(parent: File, name: String, stamp: Long): File {
    val dir = File(parent, name)
    dir.mkdirs()
    dir.resolve("default.yaml").writeText("backup\n")
    dir.resolve("cn_dicts").mkdirs()
    dir.resolve("cn_dicts/base.dict.yaml").writeText("backup\n")
    dir.mkdirs()
    dir.resolve("extra-kept.yaml").writeText("extra\n")
    dir.setLastModified(stamp)
    return dir
}

class SchemeBackupsTest : StringSpec({
    "列出备份并按时间倒序" {
        val pkg = newPackageDir()
        newBackup(pkg, ".backup-20260101-000000", 1_000L)
        newBackup(pkg, ".backup-20260202-000000", 2_000L)
        pkg.resolve("normal-dir").mkdirs()

        val backups = SchemeBackups.list(pkg)

        backups.map { it.name } shouldContainExactly listOf(".backup-20260202-000000", ".backup-20260101-000000")
        backups.first().fileCount shouldBe 3
    }

    "目录不存在时返回空列表" {
        val dir = File(Files.createTempDirectory("scheme-backup-none").toFile(), "missing")
        SchemeBackups.list(dir) shouldBe emptyList()
    }

    "恢复会先备份当前状态再覆盖" {
        val pkg = newPackageDir()
        val backup = newBackup(pkg, ".backup-20260101-000000", 1_000L)

        SchemeBackups.restore(pkg, backup)

        pkg.resolve("default.yaml").readText() shouldBe "backup\n"
        pkg.resolve("extra-kept.yaml").isFile shouldBe true
    }

    "恢复返回的 pre-restore 备份包含原内容" {
        val pkg = newPackageDir()
        val backup = newBackup(pkg, ".backup-20260101-000000", 1_000L)

        val before = SchemeBackups.restore(pkg, backup)

        before?.exists() shouldBe true
        File(before, "default.yaml").readText() shouldBe "current\n"
        File(before, "cn_dicts/base.dict.yaml").readText() shouldBe "current\n"
    }

    "备份目录不在方案目录内或名字不合法时拒绝恢复" {
        val pkg = newPackageDir()
        val outside = newBackup(Files.createTempDirectory("scheme-backup-out").toFile(), ".backup-x", 1L)
        shouldThrow<IOException> { SchemeBackups.restore(pkg, outside) }

        val plainDir = File(pkg, "not-a-backup").apply { mkdirs() }
        shouldThrow<IOException> { SchemeBackups.restore(pkg, plainDir) }
    }

    "删除备份有前缀与路径校验" {
        val pkg = newPackageDir()
        val backup = newBackup(pkg, ".backup-20260101-000000", 1_000L)

        SchemeBackups.delete(pkg, backup) shouldBe true
        backup.exists() shouldBe false

        val outside = File(Files.createTempDirectory("scheme-backup-del").toFile(), ".backup-y")
        outside.mkdirs()
        shouldThrow<IOException> { SchemeBackups.delete(pkg, outside) }

        val plainDir = File(pkg, "plain").apply { mkdirs() }
        shouldThrow<IOException> { SchemeBackups.delete(pkg, plainDir) }
    }
})
