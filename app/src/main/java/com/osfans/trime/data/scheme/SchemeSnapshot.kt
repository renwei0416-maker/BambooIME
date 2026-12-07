/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.scheme

import java.io.File

/** 一个文件的同步信息，[path] 相对方案包根，使用 `/` 分隔。 */
data class SchemeEntry(
    val path: String,
    val size: Long,
    val sha: String,
)

/**
 * 某一时刻一组文件的快照：远端快照来自 tree API 或 Release zip，本地快照来自包目录。
 * 只有同一 [shaKind] 的快照才能互相比较。
 */
data class SchemeSnapshot(
    val shaKind: ShaKind,
    val entries: Map<String, SchemeEntry>,
) {
    val totalBytes: Long
        get() = entries.values.sumOf { it.size }

    companion object {
        /**
         * 遍历 [root] 生成快照，只保留过滤器允许的文件。
         *
         * 文件读取量可能达到数百 MB，调用方应放到 IO 线程并展示进度。
         */
        fun fromDirectory(
            root: File,
            shaKind: ShaKind,
            filter: SchemeFilter = SchemeFilter(),
            onProgress: ((doneBytes: Long, totalBytes: Long) -> Unit)? = null,
            checkActive: () -> Unit = {},
        ): SchemeSnapshot {
            val files = ArrayList<Pair<File, String>>()
            root.walkTopDown()
                .onEnter {
                    checkActive()
                    it == root || !it.name.startsWith(".")
                }
                .forEach { file ->
                    if (!file.isFile) return@forEach
                    val relative = file.relativeTo(root).invariantSeparatorsPath
                    if (filter.keep(relative)) files.add(file to relative)
                }
            files.sortBy { it.second }
            val total = files.sumOf { it.first.length() }
            var done = 0L
            val entries = LinkedHashMap<String, SchemeEntry>(files.size)
            for ((file, relative) in files) {
                checkActive()
                val size = file.length()
                entries[relative] = SchemeEntry(relative, size, SchemeDigest.of(file, shaKind))
                done += size
                onProgress?.invoke(done, total)
            }
            return SchemeSnapshot(shaKind, entries)
        }

        fun of(shaKind: ShaKind, vararg entries: SchemeEntry): SchemeSnapshot =
            SchemeSnapshot(shaKind, entries.associateBy { it.path })
    }
}
