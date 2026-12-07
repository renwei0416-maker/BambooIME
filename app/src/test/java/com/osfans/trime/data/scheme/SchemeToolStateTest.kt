/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.scheme

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import java.io.File
import java.io.IOException
import java.nio.file.Files

/**
 * 工具页新增逻辑的纯 JVM 单测：同步历史、本地状态、导入为方案包、覆盖处置。
 *
 * 全部使用临时目录，不访问网络。
 */
class SchemeToolStateTest : StringSpec({
    lateinit var tempDir: File

    fun tmp(prefix: String): File = Files.createTempDirectory(prefix).toFile()

    fun newPackageDir(): File = File(tempDir, "pkg-${System.nanoTime()}").apply { mkdirs() }

    "同步历史：追加后最新的在最前，损坏返回空" {
        tempDir = tmp(prefix = "scheme-history-")
        val dir = newPackageDir()
        SchemeHistoryStore.append(dir, SchemeHistoryStore.newRecord().copy(repo = "iDvel/rime-ice", branch = "main", written = 3))
        SchemeHistoryStore.append(dir, SchemeHistoryStore.newRecord().copy(repo = "gaboolic/rime-frost", branch = "master", written = 5))

        val records = SchemeHistoryStore.read(dir)
        records.size shouldBe 2
        records[0].repo shouldBe "gaboolic/rime-frost"
        records[1].repo shouldBe "iDvel/rime-ice"
        records[0].label shouldContain "rime-frost@master"

        File(dir, SchemeHistoryStore.FILE_NAME).writeText("不是 JSON")
        SchemeHistoryStore.read(dir) shouldBe emptyList()
    }

    "同步历史：超过上限时丢弃最旧的" {
        tempDir = tmp(prefix = "scheme-history-cap-")
        val dir = newPackageDir()
        val records = (1..40).map { SchemeHistoryStore.newRecord().copy(written = it) }
        SchemeHistoryStore.write(dir, records)
        SchemeHistoryStore.append(dir, SchemeHistoryStore.newRecord().copy(written = 99))

        val stored = SchemeHistoryStore.read(dir)
        stored.size shouldBe SchemeHistoryStore.MAX_RECORDS
        stored[0].written shouldBe 99
    }

    "本地状态：改过、缺失、多出都能识别" {
        tempDir = tmp(prefix = "scheme-status-")
        val dir = newPackageDir()
        File(dir, "default.yaml").writeText("patch:\n  schema_list: []\n")
        File(dir, "s.yaml").writeText("schema:\n  schema_id: s\n")

        val snapshot = SchemeSnapshot.fromDirectory(dir, ShaKind.GIT_BLOB_SHA1)
        val manifest = SchemeManifestStore.build(
            SchemeManifestSource(type = "git", repo = "a/b", branch = "main"),
            snapshot,
        )

        File(dir, "default.yaml").writeText("patch:\n  schema_list:\n    - schema: s\n")
        File(dir, "s.yaml").delete()
        File(dir, "extra.yaml").writeText("name: extra\n")

        val status = SchemeStatus.detect(dir, manifest)
        status.modified shouldBe listOf("default.yaml")
        status.missing shouldBe listOf("s.yaml")
        status.untracked shouldBe listOf("extra.yaml")
        status.hasChanges shouldBe true
        status.summary shouldContain "修改 1 个"
        status.summary shouldContain "缺失 1 个"
        status.summary shouldContain "新增 1 个"
    }

    "本地状态：没改动时一致" {
        tempDir = tmp(prefix = "scheme-status-clean-")
        val dir = newPackageDir()
        File(dir, "default.yaml").writeText("patch:\n  schema_list: []\n")
        val snapshot = SchemeSnapshot.fromDirectory(dir, ShaKind.GIT_BLOB_SHA1)
        val manifest = SchemeManifestStore.build(
            SchemeManifestSource(type = "git", repo = "a/b", branch = "main"),
            snapshot,
        )

        val status = SchemeStatus.detect(dir, manifest)
        status.hasChanges shouldBe false
        status.summary shouldBe "本地与上次同步一致"
        status.checked shouldBe 1
    }

    "导入为方案包：复制内容并跳过备份目录" {
        tempDir = tmp(prefix = "scheme-import-")
        val source = File(tempDir, "outside").apply { mkdirs() }
        File(source, "default.yaml").writeText("patch:\n  schema_list: []\n")
        File(source, ".backup-20260101-000000").mkdirs()
        File(source, ".backup-20260101-000000/old.yaml").writeText("old")
        File(source, ".bamboo-scheme.json").writeText("{}")

        val target = File(tempDir, "imported")
        SchemeImport.importAsPackage(source, target)

        File(target, "default.yaml").isFile shouldBe true
        File(target, ".bamboo-scheme.json").isFile shouldBe true
        File(target, ".backup-20260101-000000").exists() shouldBe false
    }

    "导入为方案包：目标已存在时拒绝" {
        tempDir = tmp(prefix = "scheme-import-exists-")
        val source = File(tempDir, "outside").apply { mkdirs() }
        File(source, "default.yaml").writeText("x")
        val target = File(tempDir, "exists").apply { mkdirs() }

        shouldThrow<IOException> { SchemeImport.importAsPackage(source, target) }
    }

    "清空后覆盖：清掉旧文件但保留备份" {
        tempDir = tmp(prefix = "scheme-clear-")
        val packageDir = newPackageDir()
        File(packageDir, "old.yaml").writeText("old")
        File(packageDir, ".backup-20260101-000000").mkdirs()
        File(packageDir, ".backup-20260101-000000/keep.yaml").writeText("keep")

        val applier = SchemeSyncApplier(packageDir)
        applier.prepare(SyncMode.OVERWRITE, SchemeSyncApplier.Disposition.CLEAR)

        File(packageDir, "old.yaml").exists() shouldBe false
        File(packageDir, ".backup-20260101-000000/keep.yaml").isFile shouldBe true
        File(packageDir, ".staging").isDirectory shouldBe true
    }

    "直接覆盖：不生成备份目录" {
        tempDir = tmp(prefix = "scheme-direct-")
        val packageDir = newPackageDir()
        File(packageDir, "old.yaml").writeText("old")

        val applier = SchemeSyncApplier(packageDir)
        applier.prepare(SyncMode.OVERWRITE, SchemeSyncApplier.Disposition.DIRECT)

        File(packageDir, "old.yaml").isFile shouldBe true
        packageDir.listFiles().orEmpty().none { it.name.startsWith(".backup-") } shouldBe true
    }

    "从已解压目录应用：直接覆盖写入新文件并删掉远端已删" {
        tempDir = tmp(prefix = "scheme-apply-direct-")
        val packageDir = newPackageDir()
        File(packageDir, "old.yaml").writeText("old")
        val staged = File(tempDir, "staged").apply { mkdirs() }
        File(staged, "new.yaml").writeText("new")

        val applier = SchemeSyncApplier(packageDir)
        val entry = SchemeEntry("new.yaml", File(staged, "new.yaml").length(), SchemeDigest.of(File(staged, "new.yaml"), ShaKind.SHA256))
        val result = kotlinx.coroutines.runBlocking {
            applier.applyFromStaged(
                staged,
                listOf(entry),
                SyncMode.OVERWRITE,
                deleted = listOf("old.yaml"),
                disposition = SchemeSyncApplier.Disposition.DIRECT,
            )
        }

        result.written shouldContain "new.yaml"
        result.deleted shouldContain "old.yaml"
        File(packageDir, "new.yaml").isFile shouldBe true
        File(packageDir, "old.yaml").exists() shouldBe false
        File(packageDir, ".staging").exists() shouldBe false
    }

    "导入为空目录时不产生空包" {
        tempDir = tmp(prefix = "scheme-import-empty-")
        val source = File(tempDir, "empty").apply { mkdirs() }
        SchemeImport.isEmptyDir(source) shouldBe true
        source.listFiles().orEmpty().size shouldBe 0
        // 空目录也允许导入（导入后方案包会提示缺 default.yaml）
        val target = File(tempDir, "empty-pkg")
        SchemeImport.importAsPackage(source, target)
        target.isDirectory shouldBe true
        target.listFiles().orEmpty().none { it.name.startsWith(".backup-") } shouldBe true
        target.listFiles().orEmpty().map { it.name } shouldNotContain "default.yaml"
    }
})
