/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.scheme

import java.io.File

/**
 * 本地文件相对上次同步基线的变化。
 *
 * - [modified]：清单里有、本地也在，但大小或摘要变了（用户手改过）
 * - [missing]：清单里有、本地没了
 * - [untracked]：本地多出来的、清单里没有的文件（比如用户自己放进去的词库）
 */
data class LocalStatus(
    val checked: Int = 0,
    val modified: List<String> = emptyList(),
    val missing: List<String> = emptyList(),
    val untracked: List<String> = emptyList(),
) {
    val hasChanges: Boolean
        get() = modified.isNotEmpty() || missing.isNotEmpty() || untracked.isNotEmpty()

    /** 给 UI 用的一句话摘要。 */
    val summary: String
        get() = when {
            !hasChanges -> "本地与上次同步一致"
            else -> buildString {
                if (modified.isNotEmpty()) append("修改 ${modified.size} 个")
                if (missing.isNotEmpty()) {
                    if (isNotEmpty()) append(" · ")
                    append("缺失 ${missing.size} 个")
                }
                if (untracked.isNotEmpty()) {
                    if (isNotEmpty()) append(" · ")
                    append("新增 ${untracked.size} 个")
                }
            }
        }
}

object SchemeStatus {
    /**
     * 把 [manifest] 记录的基线与本地目录逐文件比对。
     *
     * 先用大小快速判断，大小一致才算摘要；大方案（数百 MB）会比较慢，
     * 调用方应放到 IO 线程并显示进度。
     */
    fun detect(
        packageDir: File,
        manifest: SchemeManifest,
        filter: SchemeFilter = SchemeFilter(),
        onProgress: ((done: Int, total: Int) -> Unit)? = null,
    ): LocalStatus {
        val kind = ShaKind.fromId(manifest.shaKind) ?: ShaKind.GIT_BLOB_SHA1
        val paths = manifest.files.keys.sorted()
        val modified = ArrayList<String>()
        val missing = ArrayList<String>()
        for ((index, path) in paths.withIndex()) {
            val file = File(packageDir, path)
            if (!file.isFile) {
                missing.add(path)
            } else {
                val expected = manifest.files.getValue(path)
                if (expected.size >= 0 && file.length() != expected.size) {
                    modified.add(path)
                } else if (SchemeDigest.of(file, kind) != expected.sha) {
                    modified.add(path)
                }
            }
            onProgress?.invoke(index + 1, paths.size)
        }

        val untracked = ArrayList<String>()
        if (packageDir.isDirectory) {
            packageDir.walkTopDown()
                .onEnter {
                    it == packageDir || (!it.name.startsWith(".") && it.name != SchemeSyncApplier.STAGING_DIR)
                }
                .filter { it.isFile }
                .forEach { file ->
                    val relative = file.relativeTo(packageDir).invariantSeparatorsPath
                    if (relative !in manifest.files && filter.keep(relative)) untracked.add(relative)
                }
        }
        untracked.sort()

        return LocalStatus(
            checked = paths.size,
            modified = modified.sorted(),
            missing = missing.sorted(),
            untracked = untracked,
        )
    }
}
