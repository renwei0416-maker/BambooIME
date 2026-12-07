/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.scheme

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe

class SchemeSelectionTest : StringSpec({
    val entries = listOf(
        SchemeEntry("default.yaml", 10, "a1"),
        SchemeEntry("aaa/bbb/ccc/ttt.yaml", 20, "a2"),
        SchemeEntry("aaa/bbb/ccc/ppp/x.yaml", 30, "a3"),
        SchemeEntry("aaa/bbb/ccc/ppp/y.yaml", 40, "a4"),
    )

    "构建目录树：顶层有 default.yaml 与 aaa 目录" {
        val tree = SchemeSelection.buildTree(entries)
        tree.isDir shouldBe true
        tree.fileCount shouldBe 4
        tree.totalBytes shouldBe 100L
        tree.children.map { it.name } shouldContainExactly listOf("aaa", "default.yaml")
        val aaa = tree.children.first { it.isDir }
        aaa.path shouldBe "aaa"
        aaa.fileCount shouldBe 3
    }

    "A 模式：保持仓库相对路径" {
        val selected = setOf("aaa/bbb/ccc/ttt.yaml", "aaa/bbb/ccc/ppp/x.yaml")
        val result = SchemeSelection.mapPaths(selected, Placement.REPO_PATH)
        result.mapping["aaa/bbb/ccc/ttt.yaml"] shouldBe "aaa/bbb/ccc/ttt.yaml"
        result.mapping["aaa/bbb/ccc/ppp/x.yaml"] shouldBe "aaa/bbb/ccc/ppp/x.yaml"
        result.hasConflicts shouldBe false
    }

    "B 模式：丢掉祖先路径，保留选中目录自己的名字" {
        val selected = setOf("aaa/bbb/ccc/ttt.yaml")
        val result = SchemeSelection.mapPaths(selected, Placement.FLAT)
        result.mapping["aaa/bbb/ccc/ttt.yaml"] shouldBe "ttt.yaml"

        val pickedDir = setOf("aaa/bbb/ccc/ttt.yaml", "aaa/bbb/ccc/ppp/x.yaml", "aaa/bbb/ccc/ppp/y.yaml")
        val withDir = SchemeSelection.mapPaths(
            pickedDir,
            Placement.FLAT,
            checkedDirs = setOf("aaa/bbb/ccc/ppp"),
        )
        withDir.mapping["aaa/bbb/ccc/ttt.yaml"] shouldBe "ttt.yaml"
        withDir.mapping["aaa/bbb/ccc/ppp/x.yaml"] shouldBe "ppp/x.yaml"
        withDir.mapping["aaa/bbb/ccc/ppp/y.yaml"] shouldBe "ppp/y.yaml"
    }

    "B 模式：不同目录下的同名文件会记为冲突" {
        val same = listOf(
            SchemeEntry("aaa/a.yaml", 1, "s1"),
            SchemeEntry("bbb/a.yaml", 2, "s2"),
        )
        val selected = same.map { it.path }.toSet()
        val result = SchemeSelection.mapPaths(selected, Placement.FLAT)
        result.hasConflicts shouldBe true
        result.conflicts["a.yaml"] shouldContainExactly listOf("aaa/a.yaml", "bbb/a.yaml")
        result.uniqueMapping().size shouldBe 1
    }

    "默认勾选：增量只选新增与修改" {
        val plan = SyncPlan(
            added = listOf(SchemeEntry("new.yaml", 1, "n")),
            modified = listOf(SchemeEntry("mod.yaml", 2, "m")),
            unchanged = listOf(SchemeEntry("same.yaml", 3, "s")),
            removed = listOf("gone.yaml"),
        )
        SchemeSelection.defaultSelection(plan) shouldContainExactly listOf("new.yaml", "mod.yaml")
    }

    "方案树节点统计子树大小" {
        val tree = SchemeSelection.buildTree(entries)
        val dir = tree.children.first { it.isDir }
        val ppp = dir.children.first { it.isDir }.children.first { it.isDir }.children
            .first { it.isDir }
        ppp.name shouldBe "ppp"
        ppp.fileCount shouldBe 2
        ppp.totalBytes shouldBe 70L
        ppp.children shouldNotBe emptyList<SchemeNode>()
    }
})
