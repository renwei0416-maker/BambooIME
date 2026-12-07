/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.scheme

import java.io.File
import java.io.IOException

/**
 * 把「其它目录」里拉好的方案导入成能被输入法发现的方案包。
 *
 * 输入法只认 `userDataBaseDir/<包id>` 下的目录，所以外部目录拉完后需要复制进来。
 */
object SchemeImport {
    /**
     * 复制 [source] 到 [target]；[target] 必须不存在。
     *
     * 默认跳过 `.backup-*` 备份（体积大，且通常从外部目录导入时不需要），
     * 保留 `.bamboo-scheme.json` 与 `.bamboo-history.json` 以便继续增量拉取。
     */
    fun importAsPackage(
        source: File,
        target: File,
        includeBackups: Boolean = false,
    ): File {
        if (!source.isDirectory) throw IOException("源目录不存在：${source.absolutePath}")
        if (target.exists()) throw IOException("目标目录已存在：${target.absolutePath}")
        if (!target.mkdirs()) throw IOException("无法创建目录：${target.absolutePath}")

        val files = source.walkTopDown()
            .onEnter {
                val name = it.name
                it == source ||
                    (name != SchemeSyncApplier.STAGING_DIR &&
                        (includeBackups || !name.startsWith(".backup-")))
            }
            .filter { it.isFile }
            .toList()
        files.forEach { file ->
            val relative = file.relativeTo(source).invariantSeparatorsPath
            val dest = File(target, relative)
            dest.parentFile?.mkdirs()
            file.copyTo(dest, overwrite = true)
        }
        return target
    }

    /** 目标目录内是否已经有内容（忽略备份与清单文件）。 */
    fun isEmptyDir(dir: File): Boolean {
        if (!dir.isDirectory) return true
        return dir.listFiles().orEmpty().none { child ->
            !child.isDirectory || child.listFiles().orEmpty().isNotEmpty()
        }
    }
}
