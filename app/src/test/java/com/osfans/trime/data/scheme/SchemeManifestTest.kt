/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.scheme

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import java.io.File
import java.nio.file.Files

class SchemeManifestTest : StringSpec({
    val snapshot = SchemeSnapshot.of(
        ShaKind.GIT_BLOB_SHA1,
        SchemeEntry("default.yaml", 3, "aaa"),
        SchemeEntry("cn_dicts/base.dict.yaml", 5, "bbb"),
    )
    val source = SchemeSource.GitRepo(repo = "iDvel/rime-ice", branch = "main").toManifestSource()

    "由快照生成清单" {
        val manifest = SchemeManifestStore.build(source, snapshot, lastCommit = "abc123")

        manifest.version shouldBe SchemeManifest.VERSION
        manifest.shaKind shouldBe "git-sha1"
        manifest.lastCommit shouldBe "abc123"
        manifest.updatedAt.isNotBlank() shouldBe true
        manifest.source.repo shouldBe "iDvel/rime-ice"
        manifest.source.branch shouldBe "main"
        manifest.files.keys shouldBe setOf("default.yaml", "cn_dicts/base.dict.yaml")
        manifest.files.getValue("cn_dicts/base.dict.yaml").size shouldBe 5
    }

    "可以只记录实际在位的文件" {
        val manifest = SchemeManifestStore.build(source, snapshot, files = setOf("default.yaml"))
        manifest.files.keys shouldBe setOf("default.yaml")
    }

    "写入后可原样读回" {
        val dir = Files.createTempDirectory("scheme-manifest").toFile()
        val manifest = SchemeManifestStore.build(source, snapshot, lastCommit = "abc123")

        SchemeManifestStore.write(dir, manifest) shouldBe true
        File(dir, SchemeManifestStore.FILE_NAME).isFile shouldBe true

        val read = SchemeManifestStore.read(dir)
        read shouldNotBe null
        read!! shouldBe manifest
    }

    "目录不存在时写入会创建目录" {
        val dir = Files.createTempDirectory("scheme-manifest-new").toFile().resolve("nested")
        SchemeManifestStore.write(dir, SchemeManifestStore.build(source, snapshot)) shouldBe true
        dir.isDirectory shouldBe true
    }

    "清单缺失或损坏时返回 null" {
        val dir = Files.createTempDirectory("scheme-manifest-bad").toFile()
        SchemeManifestStore.read(dir) shouldBe null

        File(dir, SchemeManifestStore.FILE_NAME).writeText("{ 不是合法 JSON")
        SchemeManifestStore.read(dir) shouldBe null
    }
})
