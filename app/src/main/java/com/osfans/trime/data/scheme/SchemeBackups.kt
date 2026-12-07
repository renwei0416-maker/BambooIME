/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.scheme

import java.io.File
import java.io.IOException

/**
 * 覆盖安装留下的 `.backup-yyyyMMdd-HHmmss[-n]` 目录的浏览与恢复。
 *
 * 恢复是「先备份当前状态，再把备份内容覆盖回去」，不是删除后重装：
 * 用户自定义的 `default.custom.yaml` 等文件仍在，只是被备份版本覆盖。
 */
object SchemeBackups {
    const val PREFIX = ".backup-"

    data class Backup(
        val dir: File,
        val name: String,
        val time: Long,
        val fileCount: Int,
        val bytes: Long,
    )

    /** 列出包目录下的备份，按时间从新到旧。 */
    fun list(packageDir: File): List<Backup> {
        if (!packageDir.isDirectory) return emptyList()
        return packageDir.listFiles()
            .orEmpty()
            .filter { it.isDirectory && it.name.startsWith(PREFIX) }
            .map { dir ->
                val files = dir.walkTopDown().filter { it.isFile }.toList()
                Backup(dir, dir.name, dir.lastModified(), files.size, files.sumOf { it.length() })
            }.sortedByDescending { it.time }
    }

    /**
     * 把 [backup] 的内容覆盖回包目录。
     * @return 恢复前自动保存的当前状态备份（包目录为空时为 null）
     */
    fun restore(packageDir: File, backup: File): File? {
        if (!packageDir.isDirectory) throw IOException("方案目录不存在：${packageDir.absolutePath}")
        if (!backup.isDirectory || backup.name.startsWith(PREFIX).not()) {
            throw IOException("不是合法的备份目录：${backup.name}")
        }
        if (backup.parentFile?.canonicalFile != packageDir.canonicalFile) {
            throw IOException("备份目录不在方案目录内：${backup.absolutePath}")
        }
        val before = SchemeSyncApplier(packageDir).backup()
        SchemeSyncApplier.copyTree(backup, packageDir)
        return before
    }

    /** 删除一个备份目录；只允许包目录下、以 [PREFIX] 开头的目录。 */
    fun delete(packageDir: File, backup: File): Boolean {
        if (!backup.isDirectory) return false
        if (!backup.name.startsWith(PREFIX)) throw IOException("不是合法的备份目录：${backup.name}")
        if (backup.parentFile?.canonicalFile != packageDir.canonicalFile) {
            throw IOException("备份目录不在方案目录内：${backup.absolutePath}")
        }
        return backup.deleteRecursively()
    }
}
