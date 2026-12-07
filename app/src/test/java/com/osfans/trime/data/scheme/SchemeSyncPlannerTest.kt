/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.scheme

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe

class SchemeSyncPlannerTest : StringSpec({
    val kind = ShaKind.GIT_BLOB_SHA1

    fun remote(vararg entries: SchemeEntry) = SchemeSnapshot.of(kind, *entries)

    "全新安装时所有文件都是新增" {
        val plan = SchemeSyncPlanner.plan(
            remote(
                SchemeEntry("default.yaml", 10, "a"),
                SchemeEntry("cn_dicts/base.dict.yaml", 20, "b"),
            ),
            local = null,
        )

        plan.added.map { it.path } shouldContainExactly listOf("cn_dicts/base.dict.yaml", "default.yaml")
        plan.modified shouldBe emptyList()
        plan.removed shouldBe emptyList()
        plan.isEmpty shouldBe false
        plan.changedBytes shouldBe 30
    }

    "大小或 sha 变化都算修改" {
        val plan = SchemeSyncPlanner.plan(
            remote(
                SchemeEntry("same.yaml", 1, "x"),
                SchemeEntry("size.yaml", 2, "y"),
                SchemeEntry("sha.yaml", 3, "z"),
            ),
            SchemeSnapshot.of(
                kind,
                SchemeEntry("same.yaml", 1, "x"),
                SchemeEntry("size.yaml", 99, "y"),
                SchemeEntry("sha.yaml", 3, "old"),
            ),
        )

        plan.unchanged.map { it.path } shouldContainExactly listOf("same.yaml")
        plan.modified.map { it.path } shouldContainExactly listOf("sha.yaml", "size.yaml")
        plan.added shouldBe emptyList()
    }

    "本地多出的文件记为 removed，但本类不负责删除" {
        val plan = SchemeSyncPlanner.plan(
            remote(SchemeEntry("a.yaml", 1, "a")),
            SchemeSnapshot.of(kind, SchemeEntry("a.yaml", 1, "a"), SchemeEntry("gone.yaml", 2, "b")),
        )

        plan.removed shouldContainExactly listOf("gone.yaml")
    }

    "两个快照算法不同直接拒绝比较" {
        shouldThrow<IllegalArgumentException> {
            SchemeSyncPlanner.plan(
                SchemeSnapshot.of(ShaKind.SHA256, SchemeEntry("a.yaml", 1, "a")),
                SchemeSnapshot.of(kind, SchemeEntry("a.yaml", 1, "a")),
            )
        }
    }

    "增量只写变化文件，覆盖写全部文件" {
        val plan = SchemeSyncPlanner.plan(
            remote(SchemeEntry("a.yaml", 1, "a"), SchemeEntry("b.yaml", 2, "b")),
            SchemeSnapshot.of(kind, SchemeEntry("a.yaml", 1, "a")),
        )

        plan.writesFor(SyncMode.INCREMENTAL).map { it.path } shouldContainExactly listOf("b.yaml")
        plan.writesFor(SyncMode.OVERWRITE).map { it.path }.sorted() shouldContainExactly listOf("a.yaml", "b.yaml")
        plan.writesBytesFor(SyncMode.INCREMENTAL) shouldBe 2
        plan.writesBytesFor(SyncMode.OVERWRITE) shouldBe 3
    }

    "没有变化时 plan 为空" {
        val snapshot = remote(SchemeEntry("a.yaml", 1, "a"))
        val plan = SchemeSyncPlanner.plan(snapshot, snapshot)
        plan.isEmpty shouldBe true
        plan.writesFor(SyncMode.INCREMENTAL) shouldBe emptyList()
        plan.writesFor(SyncMode.OVERWRITE).size shouldBe 1
    }
})
