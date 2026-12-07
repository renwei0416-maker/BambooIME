/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.scheme

/** 应用模式：增量只写变化文件；覆盖先备份再全量重写。 */
enum class SyncMode {
    INCREMENTAL,
    OVERWRITE,
}

/**
 * 一次同步的计划。[removed] 只表示「本地有、远端已无」，P1 不执行删除。
 */
data class SyncPlan(
    val added: List<SchemeEntry>,
    val modified: List<SchemeEntry>,
    val unchanged: List<SchemeEntry>,
    val removed: List<String>,
) {
    val changed: List<SchemeEntry>
        get() = added + modified

    val changedBytes: Long
        get() = changed.sumOf { it.size }

    /** 该模式下实际要写入的文件。覆盖安装连未变化的文件也重写，保证干净副本。 */
    fun writesFor(mode: SyncMode): List<SchemeEntry> = when (mode) {
        SyncMode.INCREMENTAL -> changed
        SyncMode.OVERWRITE -> added + modified + unchanged
    }

    fun writesBytesFor(mode: SyncMode): Long = writesFor(mode).sumOf { it.size }

    val isEmpty: Boolean
        get() = changed.isEmpty()
}

object SchemeSyncPlanner {
    /**
     * 比较远端快照与本地快照（[local] 为 null 表示全新安装）。
     * 两个快照的 [ShaKind] 必须一致，否则无法比较。
     */
    fun plan(remote: SchemeSnapshot, local: SchemeSnapshot?): SyncPlan {
        require(local == null || local.shaKind == remote.shaKind) {
            "快照算法不一致：远端 ${remote.shaKind}，本地 ${local?.shaKind}"
        }
        val added = ArrayList<SchemeEntry>()
        val modified = ArrayList<SchemeEntry>()
        val unchanged = ArrayList<SchemeEntry>()
        for (entry in remote.entries.values.sortedBy { it.path }) {
            val localEntry = local?.entries?.get(entry.path)
            when {
                localEntry == null -> added.add(entry)
                localEntry.size == entry.size && localEntry.sha == entry.sha -> unchanged.add(entry)
                else -> modified.add(entry)
            }
        }
        val removed = if (local == null) {
            emptyList()
        } else {
            local.entries.keys.filter { it !in remote.entries }.sorted()
        }
        return SyncPlan(added, modified, unchanged, removed)
    }
}
