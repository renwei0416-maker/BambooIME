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

class SchemeSyncDeleteTest : StringSpec({
    fun newPackage(): File {
        val dir = Files.createTempDirectory("scheme-del-pkg").toFile()
        dir.resolve("default.yaml").writeText("v\n")
        dir.resolve("cn_dicts").mkdirs()
        dir.resolve("cn_dicts/base.dict.yaml").writeText("base\n")
        dir.resolve("stale.txt").writeText("stale\n")
        return dir
    }

    "未知大小（-1）时跳过大小校验" {
        val pkg = newPackage()
        val file = pkg.resolve("default.yaml")
        val entry = SchemeEntry("default.yaml", -1L, "")

        SchemeSyncApplier(pkg).checkFile(file, entry, null)
        file.length() shouldBe 2L
    }

    "大小已知时仍然严格校验" {
        val pkg = newPackage()
        shouldThrow<IOException> {
            SchemeSyncApplier(pkg).checkFile(pkg.resolve("default.yaml"), SchemeEntry("default.yaml", 99L, ""), null)
        }
    }

    "applyFromGit 可以删除远端已删文件并记录" {
        val pkg = newPackage()
        val result = SchemeSyncApplier(pkg).applyFromGit(
            entries = emptyList(),
            kept = 0,
            kind = ShaKind.GIT_BLOB_SHA1,
            mode = SyncMode.INCREMENTAL,
            download = { _, _ -> },
            deleted = listOf("stale.txt"),
        )

        result.deleted shouldContainExactly listOf("stale.txt")
        result.failures shouldBe emptyList()
        pkg.resolve("stale.txt").exists() shouldBe false
        pkg.resolve("default.yaml").isFile shouldBe true
    }

    "删除不存在的文件不报错也不记录" {
        val pkg = newPackage()
        val result = SchemeSyncApplier(pkg).applyFromGit(
            entries = emptyList(),
            kept = 0,
            kind = ShaKind.GIT_BLOB_SHA1,
            mode = SyncMode.INCREMENTAL,
            download = { _, _ -> },
            deleted = listOf("missing.txt"),
        )

        result.deleted shouldBe emptyList()
        result.failures shouldBe emptyList()
    }

    "deleteRelative 拒绝越界与备份目录" {
        val pkg = newPackage()
        val applier = SchemeSyncApplier(pkg)

        shouldThrow<IOException> { applier.deleteRelative("../outside.yaml") }
        shouldThrow<IOException> { applier.deleteRelative("/etc/passwd") }
        shouldThrow<IOException> { applier.deleteRelative(".backup-20260101-000000/a.yaml") }
        shouldThrow<IOException> { applier.deleteRelative(".staging/a.yaml") }
        shouldThrow<IOException> { applier.deleteRelative("a//b") }
        applier.deleteRelative("missing.yaml") shouldBe false
    }

    "deleteRelative 可以删除嵌套文件并保留目录" {
        val pkg = newPackage()
        val applier = SchemeSyncApplier(pkg)

        applier.deleteRelative("cn_dicts/base.dict.yaml") shouldBe true

        pkg.resolve("cn_dicts/base.dict.yaml").exists() shouldBe false
        pkg.resolve("cn_dicts").isDirectory shouldBe true
    }
})
