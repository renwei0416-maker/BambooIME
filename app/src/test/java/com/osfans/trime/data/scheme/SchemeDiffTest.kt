/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.scheme

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe

class SchemeDiffTest : StringSpec({
    fun remote(vararg entries: SchemeEntry) = entries.toList()

    "远端新增、同路径同大小同 sha、大小或 sha 变化、仅本地都能区分" {
        val diff = SchemeDiff.compute(
            remote(
                SchemeEntry("new.yaml", 10, "a"),
                SchemeEntry("same.yaml", 20, "b"),
                SchemeEntry("size.yaml", 30, "c"),
                SchemeEntry("sha.yaml", 40, "d"),
            ),
            mapOf(
                "same.yaml" to SchemeEntry("same.yaml", 20, "b"),
                "size.yaml" to SchemeEntry("size.yaml", 31, "c"),
                "sha.yaml" to SchemeEntry("sha.yaml", 40, "old"),
                "only-local.yaml" to SchemeEntry("only-local.yaml", 50, "e"),
            ),
        )

        diff.map { it.path to it.status } shouldContainExactly listOf(
            "new.yaml" to DiffStatus.ADDED,
            "sha.yaml" to DiffStatus.MODIFIED,
            "size.yaml" to DiffStatus.MODIFIED,
            "same.yaml" to DiffStatus.UNCHANGED,
            "only-local.yaml" to DiffStatus.LOCAL_ONLY,
        )
    }

    "本地为空时全部是新增" {
        val diff = SchemeDiff.compute(
            remote(SchemeEntry("default.yaml", 1, "x"), SchemeEntry("a.schema.yaml", 2, "y")),
            local = null,
        )

        diff.all { it.status == DiffStatus.ADDED } shouldBe true
        diff.map { it.path } shouldContainExactly listOf("a.schema.yaml", "default.yaml")
    }

    "sha 为空串时只比大小" {
        val diff = SchemeDiff.compute(
            remote(SchemeEntry("same.yaml", 10, ""), SchemeEntry("bigger.yaml", 10, "")),
            mapOf(
                "same.yaml" to SchemeEntry("same.yaml", 10, ""),
                // 字节不同但大小相同、sha 都没算出来时按未变化处理，避免解压未完成时误报。
                "bigger.yaml" to SchemeEntry("bigger.yaml", 10, ""),
            ),
        )

        diff.map { it.status } shouldContainExactly listOf(DiffStatus.UNCHANGED, DiffStatus.UNCHANGED)
    }

    "状态排序稳定：新增 → 修改 → 未变化 → 仅本地" {
        val diff = SchemeDiff.compute(
            remote(SchemeEntry("b.yaml", 1, "1"), SchemeEntry("a.yaml", 1, "2")),
            mapOf("b.yaml" to SchemeEntry("b.yaml", 2, "x")),
        )

        diff.map { it.status } shouldContainExactly listOf(DiffStatus.ADDED, DiffStatus.MODIFIED)
    }
})
