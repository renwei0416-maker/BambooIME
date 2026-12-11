package com.osfans.trime.data.storage

import android.content.Context
import com.osfans.trime.data.base.DataManager
import com.osfans.trime.data.prefs.AppPrefs
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * 用户数据目录整体迁移：先复制并逐文件校验，成功后才改写 pref，最后删除源目录。
 *
 * 目录一旦迁移完成需要重启进程才能让键盘/设置页重新打开新位置；这里只负责文件与 pref，
 * 重启提示由 UI 负责。失败时源目录与 pref 保持不变，目标目录里的半成品会被清理。
 */
object UserDataMigration {
    private const val JOURNAL_NAME = ".bamboo-move-journal"
    private const val MARKER_NAME = ".bamboo-move-in-progress"
    private const val MIN_FREE_RESERVE = 1L shl 20

    /** 迁移记录文件名（放在 App 私有 filesDir，迁移本身不受影响）。 */
    const val HISTORY_NAME = "move-history.txt"
    private const val HISTORY_MAX_LINES = 10

    data class Plan(
        val source: File,
        val target: File,
        val bytes: Long,
        val files: Int,
        val error: String? = null,
    ) {
        val ok: Boolean get() = error == null
    }

    private data class Journal(val source: String, val target: String)

    fun plan(source: File, target: File): Plan {
        if (!source.isDirectory) {
            return Plan(source, target, 0, 0, "源目录不存在：${source.absolutePath}")
        }
        val src = runCatching { source.canonicalFile }.getOrElse { return Plan(source, target, 0, 0, "源目录路径无法解析") }
        val dst = runCatching { target.canonicalFile }.getOrElse { return Plan(source, target, 0, 0, "目标路径无法解析") }
        if (src.absolutePath == dst.absolutePath) {
            return Plan(src, dst, 0, 0, "目标目录与当前目录相同")
        }
        if (dst.absolutePath.startsWith(src.absolutePath + File.separator)) {
            return Plan(src, dst, 0, 0, "目标目录不能位于当前数据目录内部")
        }
        if (src.absolutePath.startsWith(dst.absolutePath + File.separator)) {
            return Plan(src, dst, 0, 0, "当前数据目录不能位于目标目录内部")
        }
        if (dst.exists() && !dst.isDirectory) {
            return Plan(src, dst, 0, 0, "目标位置已有同名文件")
        }
        if (dst.isDirectory && dst.list()?.isNotEmpty() == true) {
            return Plan(src, dst, 0, 0, "另一侧数据目录不为空：\n${dst.absolutePath}\n请先备份并清理，再迁移")
        }
        val bytes = dirBytes(src)
        val files = countFiles(src)
        val free = runCatching { dst.absoluteFile.parentFile?.usableSpace ?: 0L }.getOrDefault(0L)
        if (free > 0 && free < bytes + MIN_FREE_RESERVE) {
            return Plan(src, dst, bytes, files, "目标位置剩余空间不足（需要 ${formatBytes(bytes)}）")
        }
        return Plan(src, dst, bytes, files, null)
    }

    /** 迁移成功后需要重启进程；返回是否成功写入 pref。 */
    fun execute(
        context: Context,
        plan: Plan,
        onProgress: (copied: Long, total: Long) -> Unit,
    ): Result<Unit> = runCatching {
        require(plan.ok) { plan.error ?: "迁移计划无效" }
        val source = plan.source
        val target = plan.target
        writeJournal(context, Journal(source.absolutePath, target.absolutePath))
        target.mkdirs()
        File(target, MARKER_NAME).writeText(System.currentTimeMillis().toString())

        val total = plan.bytes
        val copied = AtomicLong(0)
        var sourceFiles = 0
        source.walkTopDown().forEach { file ->
            val relative = file.relativeTo(source).path
            val out = File(target, relative)
            if (file.isDirectory) {
                out.mkdirs()
            } else {
                out.parentFile?.mkdirs()
                FileInputStream(file).use { input ->
                    FileOutputStream(out).use { output ->
                        val buffer = ByteArray(1 shl 16)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            val now = copied.addAndGet(read.toLong())
                            onProgress(now, total)
                        }
                    }
                }
                if (out.length() != file.length()) {
                    throw IllegalStateException("复制校验失败：$relative")
                }
                sourceFiles++
            }
        }
        if (sourceFiles != plan.files) {
            throw IllegalStateException("文件数量校验失败：复制 $sourceFiles / 源 ${plan.files}")
        }

        val prefs = AppPrefs.defaultInstance().profile
        // 用 commit 同步落盘，而不是 setValue() 的 apply：紧接着就要删除源目录，
        // 如果 pref 还停在内存队列里，用户点「立即重启」killProcess 后就会指向已删除的目标。
        val canonicalTarget = runCatching { target.canonicalPath }.getOrDefault(target.absolutePath)
        val internalRoot = runCatching { DataManager.internalDataDir.canonicalPath }
            .getOrDefault(DataManager.internalDataDir.absolutePath)
        val editor = prefs.userDataDir.sharedPreferences.edit()
            .putString(AppPrefs.Profile.USER_DATA_DIR, canonicalTarget)
        // 只有目标确实在外部存储时才记成外部位置；目标在 App 私有存储时保留上一次的外部路径。
        // 用 canonical 比较，避免 /data/data 与 /data/user/0 的写法差异把内部当成外部。
        if (canonicalTarget != internalRoot && !canonicalTarget.startsWith(internalRoot + File.separator)) {
            editor.putString(AppPrefs.Profile.USER_DATA_EXTERNAL_DIR, canonicalTarget)
        }
        if (!editor.commit()) {
            throw IllegalStateException("写入数据目录设置失败")
        }

        File(target, MARKER_NAME).delete()
        runCatching { source.deleteRecursively() }
        deleteJournal(context)
        appendHistory(context, "成功：${source.absolutePath} → ${target.absolutePath}")
        Unit
    }.onFailure {
        appendHistory(context, "失败：${plan.source.absolutePath} → ${plan.target.absolutePath}（${it.message ?: "未知错误"}）")
        // 半成品清理：只有 pref 还没指向目标、且目标里有我们写的标记文件时才删。
        // 否则会误删用户空文件夹里的内容，或在 pref 已切换后把唯一可用的数据删掉。
        val current = runCatching { AppPrefs.defaultInstance().profile.userDataDir.getValue() }.getOrNull()
        if (current != null &&
            runCatching { File(current).canonicalPath }.getOrDefault(current) !=
            runCatching { plan.target.canonicalPath }.getOrDefault(plan.target.absolutePath) &&
            plan.target.isDirectory &&
            File(plan.target, MARKER_NAME).exists()
        ) {
            runCatching { plan.target.deleteRecursively() }
        }
        // 保留 journal：commit 可能「写盘失败但内存已更新」，此时只有下次启动的
        // recoverIfNeeded 能按磁盘上的 pref 判断该保留哪一侧；清理成功与否都由它收尾。
    }

    /** App 启动时处理上次中断的迁移：以 pref 为准，删掉不该保留的一侧。 */
    fun recoverIfNeeded(context: Context) {
        val journal = readJournal(context) ?: return
        val source = File(journal.source)
        val target = File(journal.target)
        // pref 读不到时不要猜：保留 journal 和两侧目录，下次启动再收尾。
        val pref = runCatching { AppPrefs.defaultInstance().profile.userDataDir.getValue() }.getOrNull()
            ?: return
        // 同样是 canonical 比较：旧版本可能把内部目录写成 /data/data/…（与 /data/user/0/… 同一目录）。
        val prefPath = runCatching { File(pref).canonicalPath }.getOrDefault(pref)
        val targetPath = runCatching { target.canonicalPath }.getOrDefault(target.absolutePath)
        if (prefPath == targetPath) {
            if (!target.isDirectory) {
                // 目标已被删除（用户手动清理等）：源目录是仅剩的数据，把 pref 退回源，绝不删源。
                if (source.isDirectory) {
                    runCatching {
                        AppPrefs.defaultInstance().profile.userDataDir.sharedPreferences.edit()
                            .putString(AppPrefs.Profile.USER_DATA_DIR, source.absolutePath)
                            .commit()
                    }
                }
            } else {
                // 复制已完成、pref 已改；只剩删源目录与残留标记。
                File(target, MARKER_NAME).delete()
                val srcPath = runCatching { source.canonicalPath }.getOrDefault(source.absolutePath)
                if (source.isDirectory && srcPath != targetPath) {
                    runCatching { source.deleteRecursively() }
                }
            }
        } else if (File(target, MARKER_NAME).exists()) {
            // 复制中途失败，源仍有效：清理目标半成品。
            runCatching { target.deleteRecursively() }
        }
        deleteJournal(context)
    }

    /**
     * 启动时修正历史路径写法（不移动任何文件）。
     *
     * 旧版本把内部目录写成了 `/data/data/…`，而 `DataManager.internalDataDir` 用的是
     * `/data/user/0/…`（两者是同一目录的软链接）。字符串比较失败会让 App 误判为外部模式，
     * 并且迁移成功时还会把这个内部路径误记成「外部位置」。这里统一改成 canonical 写法，
     * 同时把误记成内部路径的「外部位置」恢复成默认的 Documents/BambooIME。
     */
    fun normalizePrefs(context: Context) {
        val profile = AppPrefs.defaultInstance().profile
        val raw = profile.userDataDir.getValue()
        if (raw.isBlank()) return
        val current = File(raw)
        if (!current.isDirectory) return
        val internal = runCatching { DataManager.internalDataDir.canonicalPath }.getOrNull() ?: return
        val currentPath = runCatching { current.canonicalPath }.getOrNull() ?: return
        val inInternal = currentPath == internal || currentPath.startsWith(internal + File.separator)

        val externalRaw = profile.userDataExternalDir.getValue()
        val externalPath = externalRaw.takeIf { it.isNotBlank() }?.let { runCatching { File(it).canonicalPath }.getOrNull() }
        val externalIsInternal = externalPath != null &&
            (externalPath == internal || externalPath.startsWith(internal + File.separator))

        if (!inInternal && !externalIsInternal) return

        val editor = profile.userDataDir.sharedPreferences.edit()
        var changed = false
        if (raw != currentPath) {
            editor.putString(AppPrefs.Profile.USER_DATA_DIR, currentPath)
            changed = true
        }
        if (externalIsInternal) {
            val fallback = runCatching { DataManager.defaultDataDir.canonicalPath }
                .getOrDefault(DataManager.defaultDataDir.absolutePath)
            editor.putString(AppPrefs.Profile.USER_DATA_EXTERNAL_DIR, fallback)
            changed = true
        }
        if (changed) {
            editor.commit()
            appendHistory(context, "修正路径写法：$raw → $currentPath")
        }
    }

    fun formatBytes(bytes: Long): String {
        var value = bytes.toDouble()
        val units = listOf("B", "KB", "MB", "GB")
        var index = 0
        while (value >= 1024 && index < units.lastIndex) {
            value /= 1024
            index++
        }
        return if (index == 0) "${value.toLong()} ${units[index]}" else String.format("%.1f %s", value, units[index])
    }

    private fun dirBytes(dir: File): Long {
        var total = 0L
        dir.walkTopDown().forEach { if (it.isFile) total += it.length() }
        return total
    }

    private fun countFiles(dir: File): Int = dir.walkTopDown().count { it.isFile }

    private fun journalFile(context: Context) = File(context.filesDir, JOURNAL_NAME)

    /** 追加一行迁移记录，只保留最近 [HISTORY_MAX_LINES] 行。 */
    private fun appendHistory(context: Context, line: String) {
        runCatching {
            val file = journalFile(context).parentFile?.let { File(it, HISTORY_NAME) } ?: return
            val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
            val lines = (file.takeIf { it.isFile }?.readLines().orEmpty() + "$stamp $line")
                .takeLast(HISTORY_MAX_LINES)
            file.writeText(lines.joinToString("\n") + "\n")
        }
    }

    private fun writeJournal(context: Context, journal: Journal) {
        journalFile(context).writeText("{\"source\":\"${journal.source.replace("\\", "\\\\")}\",\"target\":\"${journal.target.replace("\\", "\\\\")}\"}")
    }

    private fun readJournal(context: Context): Journal? = runCatching {
        val text = journalFile(context).readText()
        val source = Regex("\"source\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(text)?.groupValues?.get(1)?.replace("\\\\", "\\")
        val target = Regex("\"target\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(text)?.groupValues?.get(1)?.replace("\\\\", "\\")
        if (source.isNullOrEmpty() || target.isNullOrEmpty()) null else Journal(source, target)
    }.getOrNull()

    private fun deleteJournal(context: Context) {
        runCatching { journalFile(context).delete() }
    }
}
