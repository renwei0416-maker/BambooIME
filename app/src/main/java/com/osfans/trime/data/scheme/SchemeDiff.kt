/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.scheme

/** 对比页里一行文件的状态。 */
enum class DiffStatus(val label: String) {
    /** 本地没有，远端/包内有。 */
    ADDED("新增"),

    /** 两边都有，但内容（或大小）不同。 */
    MODIFIED("有更新"),

    /** 两边都有且一致。 */
    UNCHANGED("未变化"),

    /** 本地有，远端/包内没有；本次不会删除，只提示。 */
    LOCAL_ONLY("仅本地"),
}

/** 对比页的一行：相对路径、大小与状态。 */
data class SchemeDiffItem(
    val path: String,
    val size: Long,
    val status: DiffStatus,
)

/**
 * 逐路径比较远端（仓库 tree / Release zip）与本地快照。
 *
 * Release zip 条目由 [SchemeZip.listEntries] 流式计算 SHA-256；[SchemeEntry.sha] 为空串时
 * 才退化为只按大小判断，兼容尚未提供摘要的旧数据。
 */
object SchemeDiff {

    fun compute(
        remote: Collection<SchemeEntry>,
        local: Map<String, SchemeEntry>?,
    ): List<SchemeDiffItem> {
        val rows = ArrayList<SchemeDiffItem>(remote.size)
        val remotePaths = HashSet<String>()
        remote.forEach { entry ->
            remotePaths += entry.path
            val localEntry = local?.get(entry.path)
            val status = when {
                localEntry == null -> DiffStatus.ADDED
                localEntry.size == entry.size &&
                    (entry.sha.isEmpty() || localEntry.sha == entry.sha) -> DiffStatus.UNCHANGED
                else -> DiffStatus.MODIFIED
            }
            rows += SchemeDiffItem(entry.path, entry.size, status)
        }
        if (local != null) {
            local.values.forEach { entry ->
                if (entry.path !in remotePaths) {
                    rows += SchemeDiffItem(entry.path, entry.size, DiffStatus.LOCAL_ONLY)
                }
            }
        }
        // 先列变化（新增、有更新），再列未变化与仅本地，方便一眼看到要写什么。
        return rows.sortedWith(compareBy({ STATUS_ORDER[it.status] }, { it.path }))
    }

    private val STATUS_ORDER = mapOf(
        DiffStatus.ADDED to 0,
        DiffStatus.MODIFIED to 1,
        DiffStatus.UNCHANGED to 2,
        DiffStatus.LOCAL_ONLY to 3,
    )
}
