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

class CustomSourceStoreTest : StringSpec({
    fun newStoreFile(): File =
        File(Files.createTempDirectory("custom-sources").toFile(), CustomSourceStore.FILE_NAME)

    val sample = CustomSchemeSource(
        id = "my-scheme",
        name = "我的方案",
        host = "gitee.com",
        repo = "someone/rime-scheme",
        branch = "main",
        root = "scheme",
        schemaList = listOf("abc"),
        note = "测试",
    )

    "写入后能完整读回" {
        val file = newStoreFile()
        CustomSourceStore.write(listOf(sample), file) shouldBe true

        val loaded = CustomSourceStore.read(file)
        loaded.size shouldBe 1
        loaded.first().id shouldBe "my-scheme"
        loaded.first().name shouldBe "我的方案"
        loaded.first().host shouldBe "gitee.com"
        loaded.first().repo shouldBe "someone/rime-scheme"
        loaded.first().branch shouldBe "main"
        loaded.first().root shouldBe "scheme"
        loaded.first().schemaList shouldContainExactly listOf("abc")
    }

    "文件不存在或内容损坏时返回空列表" {
        CustomSourceStore.read(newStoreFile()) shouldBe emptyList()

        val broken = newStoreFile()
        broken.parentFile.mkdirs()
        broken.writeText("not json")
        CustomSourceStore.read(broken) shouldBe emptyList()
    }

    "同一仓库同一根只添加一次" {
        val file = newStoreFile()
        CustomSourceStore.add(sample, file) shouldBe true
        CustomSourceStore.add(sample.copy(id = "another-id"), file) shouldBe false
        CustomSourceStore.read(file).size shouldBe 1
    }

    "同仓库不同根可以并存" {
        val file = newStoreFile()
        CustomSourceStore.add(sample, file) shouldBe true
        CustomSourceStore.add(sample.copy(id = "other-root", root = "other"), file) shouldBe true
        CustomSourceStore.read(file).map { it.root } shouldContainExactly listOf("scheme", "other")
    }

    "按 id 删除" {
        val file = newStoreFile()
        CustomSourceStore.add(sample, file)
        CustomSourceStore.add(sample.copy(id = "keep", repo = "someone/other"), file)

        CustomSourceStore.remove(sample, file) shouldBe true
        CustomSourceStore.read(file) shouldContainExactly listOf(sample.copy(id = "keep", repo = "someone/other"))
    }

    "转成清单条目时复用安装流程" {
        val entry = sample.toCatalogEntry()
        entry.id shouldBe "my-scheme"
        entry.name shouldBe "我的方案"
        entry.hostEnum() shouldBe SchemeHost.GITEE
        entry.type shouldBe "git"
        entry.isRelease shouldBe false
        entry.gitSource().root shouldBe "scheme"
    }
})
