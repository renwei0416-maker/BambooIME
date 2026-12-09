/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.scheme

import java.io.File

/**
 * 本地文件相对上次同步基线的变化。
 *
 * 只回答一个问题：**拉取过的文件有没有被改/丢**。本地多出来的文件（rime 运行期
 * 生成的 userdb、日志等）不参与判断，避免把无关文件误报成「本地有改动」。
 *
 * - [modified]：清单里有、本地也在，但大小或摘要变了（用户手改过）
 * - [missing]：清单里有、本地没了
 */
data class LocalStatus(
    val checked: Int = 0,
    val modified: List<String> = emptyList(),
    val missing: List<String> = emptyList(),
) {
    val hasChanges: Boolean
        get() = modified.isNotEmpty() || missing.isNotEmpty()

    /** 给 UI 用的一句话摘要。 */
    val summary: String
        get() =
            when {
                !hasChanges -> "本地与上次同步一致"
                else ->
                    buildString {
                        if (modified.isNotEmpty()) append("修改 ${modified.size} 个")
                        if (missing.isNotEmpty()) {
                            if (isNotEmpty()) append(" · ")
                            append("缺失 ${missing.size} 个")
                        }
                    }
            }
}

object SchemeStatus {
    /**
     * 把 [manifest] 记录的基线与本地文件逐项比对。
     *
     * 先用大小快速判断，大小一致才算摘要。大方案（数百 MB）会比较慢，
     * 调用方应放到 IO 线程并显示进度。
     */
    fun detect(
        packageDir: File,
        manifest: SchemeManifest,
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

        return LocalStatus(
            checked = paths.size,
            modified = modified.sorted(),
            missing = missing.sorted(),
        )
    }
}
