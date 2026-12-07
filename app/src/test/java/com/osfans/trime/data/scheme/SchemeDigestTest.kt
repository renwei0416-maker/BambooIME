/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.scheme

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import java.io.File
import java.nio.file.Files

class SchemeDigestTest : StringSpec({
    "git blob sha1 与 git hash-object 的输出一致" {
        SchemeDigest.gitBlobSha1("hello\n".toByteArray()) shouldBe
            "ce013625030ba8dba906f756967f9e9ca394464a"
        SchemeDigest.gitBlobSha1(ByteArray(0)) shouldBe
            "e69de29bb2d1d6434b8b29ae775ad8c2e48c5391"
    }

    "空内容也参与 blob 头计算，不是空串哈希" {
        SchemeDigest.gitBlobSha1(ByteArray(0)) shouldBe
            "e69de29bb2d1d6434b8b29ae775ad8c2e48c5391"
    }

    "文件摘要与字节摘要一致，且按 UTF-8 处理中文" {
        val dir = Files.createTempDirectory("digest").toFile()
        val file = File(dir, "a.txt").apply { writeBytes("你好\n".toByteArray()) }

        SchemeDigest.gitBlobSha1(file) shouldBe SchemeDigest.gitBlobSha1("你好\n".toByteArray())
        SchemeDigest.sha256(file) shouldBe SchemeDigest.sha256("你好\n".toByteArray())
    }

    "sha256 为标准小写十六进制" {
        SchemeDigest.sha256("hello\n".toByteArray()) shouldBe
            "5891b5b522d5df086d0ff0b110fbd9d21bb4fc7163af34d08286a2e846f6be03"
    }

    "ShaKind 可从清单 id 还原" {
        ShaKind.fromId("git-sha1") shouldBe ShaKind.GIT_BLOB_SHA1
        ShaKind.fromId("sha256") shouldBe ShaKind.SHA256
        ShaKind.fromId("md5") shouldBe null
        ShaKind.fromId(null) shouldBe null
    }
})
