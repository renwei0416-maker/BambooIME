/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.scheme

import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/**
 * Release 资产（zip）的安全解压与方案根探测。
 *
 * 安全措施：拒绝绝对路径、`..`、盘符；每个目标文件必须落在解压根之内。
 * 这里不解压符号链接（条目内容按普通文件写出），所以不会因链接逃逸。
 *
 * 支持两步走：先 [listEntries] 只读目录并流式计算 SHA-256（不落盘）让用户挑文件，再
 * [extractSelected] 只解压勾选的文件；[extract] 保留给「整包释放」的旧路径。
 */
object SchemeZip {
    class UnsafeEntryException(path: String) : Exception("压缩包包含不安全的条目：$path")

    /** 包内一个文件：路径已相对内容根、剥掉唯一顶层包装目录，用 `/` 分隔；[sha] 为内容 SHA-256。 */
    data class ZipEntryInfo(val path: String, val size: Long, val sha: String)

    /** 解压结果。[contentRoot] 在剥掉「唯一顶层包装目录」后指向内容根。 */
    data class ExtractResult(
        val contentRoot: File,
        val strippedPrefix: String,
        val fileCount: Int,
        val totalBytes: Long,
    )

    /**
     * 只读压缩包的文件列表，不解压到磁盘；读取条目内容流计算 SHA-256，供与本地目录比对。
     *
     * @param filter 按内容根相对路径过滤（与快照用同一套规则）
     */
    fun listEntries(zip: File, filter: SchemeFilter = SchemeFilter()): List<ZipEntryInfo> {
        if (!zip.isFile) throw IOException("压缩包不存在：${zip.absolutePath}")
        ZipFile(zip).use { archive ->
            val names = collectFileNames(archive)
            val prefix = detectPrefix(names)
            val result = LinkedHashMap<String, ZipEntryInfo>()
            names.forEach { raw ->
                val relative = stripPrefix(raw, prefix)
                if (relative.isEmpty() || !filter.keep(relative)) return@forEach
                val entry = archive.getEntry(raw) ?: return@forEach
                val size = entry.size.takeIf { it >= 0 } ?: 0L
                val sha = archive.getInputStream(entry).use { SchemeDigest.sha256(it) }
                result[relative] = ZipEntryInfo(relative, size, sha)
            }
            return result.values.sortedBy { it.path }
        }
    }

    /**
     * 解压全部文件。
     *
     * @param checkActive 每个条目写出前调用；协程取消时抛 [kotlinx.coroutines.CancellationException] 可立刻停下
     */
    fun extract(zip: File, destDir: File, checkActive: () -> Unit = {}): ExtractResult {
        if (!zip.isFile) throw IOException("压缩包不存在：${zip.absolutePath}")
        if (destDir.exists() && !destDir.deleteRecursively()) {
            throw IOException("无法清理解压目录：${destDir.absolutePath}")
        }
        if (!destDir.mkdirs()) throw IOException("无法创建解压目录：${destDir.absolutePath}")

        val canonicalDest = destDir.canonicalFile
        var fileCount = 0
        var totalBytes = 0L
        ZipFile(zip).use { archive ->
            val entries = archive.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                val name = entry.name.replace('\\', '/')
                if (name.endsWith('/')) continue
                checkActive()
                val target = safeTarget(canonicalDest, name, entry.name)
                target.parentFile?.mkdirs()
                archive.getInputStream(entry).use { input ->
                    target.outputStream().buffered().use { output -> copyWithCheck(input, output, checkActive) }
                }
                fileCount++
                totalBytes += target.length()
            }
        }

        val (contentRoot, strippedPrefix) = detectContentRoot(destDir)
        return ExtractResult(contentRoot, strippedPrefix, fileCount, totalBytes)
    }

    /**
     * 只解压勾选的文件：先剥掉唯一顶层包装目录，再按 [destOf] 映射落到 [destDir] 下。
     *
     * 这样挑取器里的 A/B（保持包内路径 / 直接释放到目标）在解压时一次完成，
     * 后续写入直接按目标相对路径复制，不需要再做一次搬迁。
     */
    fun extractSelected(
        zip: File,
        destDir: File,
        selected: Set<String>,
        destOf: (String) -> String = { it },
        checkActive: () -> Unit = {},
    ): ExtractResult {
        if (!zip.isFile) throw IOException("压缩包不存在：${zip.absolutePath}")
        if (destDir.exists() && !destDir.deleteRecursively()) {
            throw IOException("无法清理解压目录：${destDir.absolutePath}")
        }
        if (!destDir.mkdirs()) throw IOException("无法创建解压目录：${destDir.absolutePath}")

        val canonicalDest = destDir.canonicalFile
        var fileCount = 0
        var totalBytes = 0L
        ZipFile(zip).use { archive ->
            val names = collectFileNames(archive)
            val prefix = detectPrefix(names)
            names.forEach { raw ->
                val relative = stripPrefix(raw, prefix)
                if (relative.isEmpty() || relative !in selected) return@forEach
                checkActive()
                val destPath = destOf(relative).trim('/')
                if (destPath.isEmpty()) return@forEach
                val entry = archive.getEntry(raw) ?: return@forEach
                val target = safeTarget(canonicalDest, destPath, raw)
                target.parentFile?.mkdirs()
                archive.getInputStream(entry).use { input ->
                    target.outputStream().buffered().use { output -> copyWithCheck(input, output, checkActive) }
                }
                fileCount++
                totalBytes += target.length()
            }
        }
        return ExtractResult(destDir, "", fileCount, totalBytes)
    }

    /** 目录里有至少一个 `*.schema.yaml` 就算方案根；缺 `default.yaml` 时由内置共享默认兜底。 */
    fun isSchemeRoot(dir: File): Boolean {
        if (!dir.isDirectory) return false
        return dir.listFiles()?.any { it.isFile && it.name.endsWith(".schema.yaml") } == true
    }

    /** 广度优先找最浅的方案根，最多向下 [maxDepth] 层。 */
    fun findSchemeRoot(dir: File, maxDepth: Int = 3): File? {
        var level = listOf(dir)
        repeat(maxDepth + 1) {
            level.firstOrNull { isSchemeRoot(it) }?.let { return it }
            level = level.flatMap { candidate ->
                candidate.listFiles()
                    ?.filter { it.isDirectory && !it.name.startsWith(".") }
                    .orEmpty()
            }
        }
        return null
    }

    /** 列出压缩包内的文件条目（已把反斜杠换成 `/`，跳过目录条目）。 */
    private fun collectFileNames(archive: ZipFile): List<String> {
        val names = ArrayList<String>()
        val entries = archive.entries()
        while (entries.hasMoreElements()) {
            val entry = entries.nextElement()
            val name = entry.name.replace('\\', '/')
            if (name.endsWith('/') || entry.isDirectory) continue
            names += name
        }
        return names
    }

    /** 所有文件都在同一个顶层目录下时返回该目录名，否则返回空串（不剥包装目录）。 */
    private fun detectPrefix(names: List<String>): String {
        if (names.isEmpty()) return ""
        val firstSegments = names.mapTo(HashSet()) { it.substringBefore('/') }
        if (firstSegments.size != 1) return ""
        // 根目录直接有文件（name 里没有 `/`）时不能剥。
        return if (names.all { it.contains('/') }) firstSegments.first() else ""
    }

    private fun stripPrefix(name: String, prefix: String): String =
        if (prefix.isEmpty()) name else name.removePrefix("$prefix/")

    /** 解压后目录只有一个子目录且其下有 `*.schema.yaml` 时，把它当作内容根。 */
    private fun detectContentRoot(destDir: File): Pair<File, String> {
        val children = destDir.listFiles()
        if (children != null && children.size == 1 && children[0].isDirectory &&
            children[0].listFiles()?.any { it.isFile && it.name.endsWith(".schema.yaml") } == true
        ) {
            return children[0] to children[0].name
        }
        return destDir to ""
    }

    /** 把相对路径解析成解压根内的目标文件，拒绝绝对路径、盘符与 `..` 越界。 */
    private fun safeTarget(canonicalDest: File, relative: String, rawName: String): File {
        val normalized = relative.replace('\\', '/')
        if (normalized.startsWith("/") || normalized.contains(':')) throw UnsafeEntryException(rawName)
        if (normalized.split('/').any { it == ".." || it == "." || it.isEmpty() }) {
            throw UnsafeEntryException(rawName)
        }
        val target = File(canonicalDest, normalized)
        val targetPath = target.canonicalPath
        if (targetPath != canonicalDest.path &&
            !targetPath.startsWith(canonicalDest.path + File.separator)
        ) {
            throw UnsafeEntryException(rawName)
        }
        return target
    }

    /** 64KB 一段复制，每段都检查取消，避免大文件解压时点取消没反应。 */
    private fun copyWithCheck(
        input: java.io.InputStream,
        output: java.io.OutputStream,
        checkActive: () -> Unit,
    ) {
        val buffer = ByteArray(64 * 1024)
        while (true) {
            checkActive()
            val read = input.read(buffer)
            if (read < 0) break
            output.write(buffer, 0, read)
        }
    }
}
