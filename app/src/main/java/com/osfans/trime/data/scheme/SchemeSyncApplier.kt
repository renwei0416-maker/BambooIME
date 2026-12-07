/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.scheme

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException

/**
 * 把远端文件落到方案包目录：临时文件 → 校验 → 原子改名。
 *
 * 所有写入都先落在 `<包目录>/.staging/`（隐藏目录，会被 [SchemeFilter] 排除），
 * 校验通过后才移到目标位置，避免半成品文件被 rime 读到。
 * 覆盖安装会先把现有内容整体复制到 `<包目录>/.backup-yyyyMMdd-HHmmss/`。
 */
class SchemeSyncApplier(
    val packageDir: File,
) {
    data class Failure(val path: String, val message: String)

    data class Result(
        val written: List<String>,
        val kept: Int,
        val failures: List<Failure>,
        val backupDir: File?,
        val deleted: List<String> = emptyList(),
    )

    data class Progress(
        val done: Int,
        val total: Int,
        val path: String,
    )

    /** 覆盖写入前对现有内容的处置方式。 */
    enum class Disposition {
        /** 先整目录复制到 `.backup-时间戳/`，再写入。 */
        BACKUP,

        /** 直接写入，不备份。 */
        DIRECT,

        /** 清空目录后再写入（保留 `.backup-*` 备份）。 */
        CLEAR,
    }

    private var stagingDir: File? = null
    private var backupDir: File? = null

    private val staging: File
        get() = stagingDir ?: File(packageDir, STAGING_DIR).also { stagingDir = it }

    /**
     * 按模式准备目录与备份。
     *
     * 覆盖模式下 [disposition] 决定旧内容怎么处理：备份 / 直接写 / 清空。
     */
    fun prepare(mode: SyncMode, disposition: Disposition = Disposition.BACKUP) {
        if (!packageDir.exists() && !packageDir.mkdirs()) {
            throw IOException("无法创建方案目录：${packageDir.absolutePath}")
        }
        if (mode == SyncMode.OVERWRITE) {
            when (disposition) {
                Disposition.BACKUP -> backup()
                Disposition.DIRECT -> {}
                Disposition.CLEAR -> clearKeepingBackups()
            }
        }
        val dir = staging
        if (dir.exists()) dir.deleteRecursively()
        if (!dir.mkdirs()) throw IOException("无法创建临时目录：${dir.absolutePath}")
    }

    /** 清空方案目录内容（保留 `.backup-*` 备份与临时目录），返回删除的条目数。 */
    fun clearKeepingBackups(): Int {
        if (!packageDir.isDirectory) return 0
        var removed = 0
        packageDir.listFiles()?.forEach { child ->
            val name = child.name
            if (name.startsWith(".backup-") || name == STAGING_DIR) return@forEach
            if (child.deleteRecursively()) removed++
        }
        return removed
    }

    /** 覆盖安装前的整目录备份；目录为空或不存在时返回 null。 */
    fun backup(): File? {
        if (!packageDir.isDirectory) return null
        val hasFiles = packageDir.walkTopDown()
            .onEnter { it == packageDir || (!it.name.startsWith(".backup-") && it.name != STAGING_DIR) }
            .any { it.isFile }
        if (!hasFiles) return null

        val base = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        var dir = File(packageDir, ".backup-$base")
        var suffix = 1
        while (dir.exists()) {
            dir = File(packageDir, ".backup-$base-${suffix++}")
        }
        copyTree(packageDir, dir)
        backupDir = dir
        return dir
    }

    /**
     * 从已解压的 Release 目录复制勾选的文件；[sourceRoot] 是方案根。
     * 失败文件收集到结果里，不中断整轮。
     */
    suspend fun applyFromStaged(
        sourceRoot: File,
        entries: List<SchemeEntry>,
        mode: SyncMode,
        onProgress: (Progress) -> Unit = {},
        deleted: List<String> = emptyList(),
        disposition: Disposition = Disposition.BACKUP,
    ): Result = apply(
        entries = entries,
        mode = mode,
        kept = 0,
        onProgress = onProgress,
        download = { entry, target ->
            val source = File(sourceRoot, entry.path)
            if (!source.isFile) throw IOException("解压目录里缺少文件：${entry.path}")
            source.copyTo(target, overwrite = true)
        },
        deleted = deleted,
        disposition = disposition,
    )

    /**
     * Git 源：由调用方注入下载动作，本类只负责校验、提交与失败收集。
     * 下载内容必须写入 [target]，大小与 sha 由本类校验。
     */
    suspend fun applyFromGit(
        entries: List<SchemeEntry>,
        kept: Int,
        kind: ShaKind,
        mode: SyncMode,
        download: suspend (SchemeEntry, File) -> Unit,
        onProgress: (Progress) -> Unit = {},
        deleted: List<String> = emptyList(),
        disposition: Disposition = Disposition.BACKUP,
    ): Result = apply(
        entries = entries,
        mode = mode,
        kept = kept,
        onProgress = onProgress,
        verifyKind = kind,
        download = download,
        deleted = deleted,
        disposition = disposition,
    )

    private suspend fun apply(
        entries: List<SchemeEntry>,
        mode: SyncMode,
        kept: Int,
        onProgress: (Progress) -> Unit,
        verifyKind: ShaKind? = null,
        download: suspend (SchemeEntry, File) -> Unit,
        deleted: List<String> = emptyList(),
        disposition: Disposition = Disposition.BACKUP,
    ): Result = run {
        prepare(mode, disposition)
        val written = ArrayList<String>(entries.size)
        val failures = ArrayList<Failure>()
        for ((index, entry) in entries.withIndex()) {
            try {
                val target = File(staging, entry.path)
                target.parentFile?.mkdirs()
                download(entry, target)
                checkFile(target, entry, verifyKind)
                commit(target, entry.path)
                written.add(entry.path)
            } catch (e: CancellationException) {
                finish()
                throw e
            } catch (e: Exception) {
                failures.add(Failure(entry.path, e.message ?: e.javaClass.simpleName))
            }
            onProgress(Progress(index + 1, entries.size, entry.path))
        }
        val deletedOk = ArrayList<String>(deleted.size)
        for (path in deleted) {
            try {
                if (deleteRelative(path)) deletedOk.add(path)
            } catch (e: CancellationException) {
                finish()
                throw e
            } catch (e: Exception) {
                failures.add(Failure(path, e.message ?: e.javaClass.simpleName))
            }
        }
        finish()
        Result(written, kept, failures, backupDir, deletedOk)
    }

    /** 删除包目录内的一个相对路径文件（拒绝越界与备份/临时目录）。 */
    fun deleteRelative(relativePath: String): Boolean {
        val raw = relativePath.trim()
        if (raw.isEmpty() || raw.startsWith("/") || raw.startsWith("\\") || raw.contains(':')) {
            throw IOException("非法的相对路径：$relativePath")
        }
        val relative = raw.replace('\\', '/')
        val parts = relative.split('/')
        if (parts.any { it.isEmpty() || it == ".." || it == "." }) {
            throw IOException("非法的相对路径：$relativePath")
        }
        if (parts.first().startsWith(".backup-") || parts.first() == STAGING_DIR) {
            throw IOException("拒绝删除备份或临时目录：$relativePath")
        }
        val target = File(packageDir, relative)
        val rootPath = packageDir.canonicalFile.toPath()
        if (!target.canonicalFile.toPath().startsWith(rootPath)) {
            throw IOException("路径越界：$relativePath")
        }
        if (!target.exists()) return false
        return target.delete()
    }

    /** 校验下载/复制出的文件大小与摘要，[kind] 为 null 时只校验大小；size 未知（小于 0）时跳过大小校验。 */
    fun checkFile(file: File, entry: SchemeEntry, kind: ShaKind?) {
        if (!file.isFile) throw IOException("文件未生成")
        if (entry.size >= 0 && file.length() != entry.size) {
            throw IOException("大小不符（期望 ${entry.size}，实际 ${file.length()}）")
        }
        if (kind != null) {
            val actual = SchemeDigest.of(file, kind)
            if (actual != entry.sha) throw IOException("校验失败（sha 不一致）")
        }
    }

    /** 把暂存文件移到包目录内的目标路径。 */
    fun commit(staged: File, relativePath: String) {
        val target = File(packageDir, relativePath)
        target.parentFile?.mkdirs()
        try {
            Files.move(staged.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (e: Exception) {
            // 跨文件系统或部分 Android 实现不支持 move 时回退到复制
            if (!staged.copyTo(target, overwrite = true).exists()) {
                throw IOException("无法写入 ${target.absolutePath}", e)
            }
            staged.delete()
        }
    }

    /** 清理临时目录；失败文件也会被删除，避免混入下一轮。 */
    fun finish() {
        stagingDir?.deleteRecursively()
        stagingDir = null
    }

    companion object {
        const val STAGING_DIR = ".staging"

        /** 复制目录树，跳过备份目录与临时目录。 */
        fun copyTree(
            source: File,
            dest: File,
            onProgress: ((done: Int, total: Int) -> Unit)? = null,
        ) {
            val files = source.walkTopDown()
                .onEnter { it == source || (!it.name.startsWith(".backup-") && it.name != STAGING_DIR) }
                .filter { it.isFile }
                .toList()
            if (!dest.exists() && !dest.mkdirs()) throw IOException("无法创建备份目录：${dest.absolutePath}")
            for ((index, file) in files.withIndex()) {
                val relative = file.relativeTo(source).invariantSeparatorsPath
                val target = File(dest, relative)
                target.parentFile?.mkdirs()
                file.copyTo(target, overwrite = true)
                onProgress?.invoke(index + 1, files.size)
            }
        }
    }
}
