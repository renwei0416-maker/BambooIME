/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.scheme

import timber.log.Timber
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 把 [SchemeChecker] 给出的修复动作落盘。
 *
 * 原则与方案拉取一致：先生成变更计划给用户预览，写之前把原文件备份到
 * `.backup-检测修复-时间戳/`，写入用同目录临时文件 rename，失败回退复制。
 * 只改 `default.yaml` 与 BOM，不删用户文件、不动菜单/开关等其它配置。
 */
object SchemeRepair {
    enum class Action { CREATE, REPLACE, STRIP_BOM }

    /** 一个待写文件；[preview] 给预览对话框直接显示。 */
    data class Change(
        val file: File,
        val action: Action,
        val content: ByteArray,
        val preview: String,
    )

    data class Plan(val root: File, val changes: List<Change>) {
        val isEmpty: Boolean get() = changes.isEmpty()
    }

    data class Result(
        val backupDir: File?,
        val written: List<File>,
        val failures: List<String>,
    )

    /** 把用户勾选的修复整理成文件级变更：同一文件的追加/删除合并成一次写入。 */
    fun plan(root: File, fixes: List<SchemeHealth.Fix>): Plan {
        val changes = mutableListOf<Change>()
        fixes.groupBy { it.target }.forEach { (file, group) ->
            val create = group.firstOrNull { it.kind == SchemeHealth.FixKind.CREATE_DEFAULT }
            if (create != null) {
                val ids = create.schemas.map { it.id }.filter { it.isNotBlank() }.distinct()
                val text = buildDefaultYaml(ids)
                changes += Change(file, if (file.isFile) Action.REPLACE else Action.CREATE, text.toByteArray(), text)
                return@forEach
            }
            val stripBom = group.firstOrNull { it.kind == SchemeHealth.FixKind.REMOVE_BOM }
            if (stripBom != null) {
                val stripped = stripBom(file)
                if (stripped != null) {
                    changes += Change(
                        file,
                        Action.STRIP_BOM,
                        stripped,
                        "去掉文件开头的 UTF-8 BOM",
                    )
                }
                return@forEach
            }
            val removeIds = group.filter { it.kind == SchemeHealth.FixKind.REMOVE_FROM_LIST }
                .flatMap { fix -> fix.schemas.map { it.id } }
                .distinct()
            val appendIds = group.filter { it.kind == SchemeHealth.FixKind.APPEND_TO_LIST }
                .flatMap { fix -> fix.schemas.map { it.id } }
                .distinct()
            if (removeIds.isEmpty() && appendIds.isEmpty()) return@forEach
            val text = if (file.isFile) file.readText() else ""
            val patched = patchSchemaList(text, removeIds, appendIds)
            changes += Change(file, Action.REPLACE, patched.toByteArray(), patched)
        }
        return Plan(root, changes)
    }

    /** 写盘；返回实际写入的文件、备份目录与失败项。 */
    fun apply(plan: Plan): Result {
        val failures = mutableListOf<String>()
        val written = mutableListOf<File>()
        val needsBackup = plan.changes.any { it.action != Action.CREATE }
        val backupDir = if (needsBackup) {
            val dir = File(
                plan.root,
                ".backup-检测修复-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()),
            )
            dir.mkdirs()
            dir
        } else {
            null
        }
        plan.changes.forEach { change ->
            try {
                val file = change.file
                file.parentFile?.mkdirs()
                if (backupDir != null && file.isFile) {
                    file.copyTo(File(backupDir, file.name), overwrite = true)
                }
                val tmp = File(file.parentFile, file.name + ".tmp")
                tmp.writeBytes(change.content)
                if (!tmp.renameTo(file)) {
                    file.delete()
                    tmp.copyTo(file, overwrite = true)
                    tmp.delete()
                }
                written += file
            } catch (e: Exception) {
                Timber.w(e, "方案修复写入失败：${change.file}")
                failures += "${change.file.name}：${e.message ?: "写入失败"}"
            }
        }
        if (written.isEmpty() && backupDir != null) backupDir.deleteRecursively()
        return Result(
            backupDir = backupDir?.takeIf { it.isDirectory && it.listFiles()?.isNotEmpty() == true },
            written = written,
            failures = failures,
        )
    }

    /** 生成最小可用的 default.yaml：只写 config_version 与用户勾选的 schema_list。 */
    internal fun buildDefaultYaml(ids: List<String>): String = buildString {
        appendLine("# 由 BambooIME「方案检测修复」生成")
        appendLine("# 只补齐 Rime 加载方案所需的最小结构，方案自身的 menu、switches 等配置没有复制")
        appendLine("config_version: \"1.0\"")
        appendLine("schema_list:")
        ids.forEach { id -> appendLine("  - schema: $id") }
    }

    /**
     * 在已有文本上删掉失效的 schema 项、追加缺失的 schema 项。
     *
     * 只改 `schema_list:` 这一段，行尾换行风格（LF/CRLF）保持原样。
     */
    internal fun patchSchemaList(text: String, removeIds: List<String>, appendIds: List<String>): String {
        val eol = if (text.contains("\r\n")) "\r\n" else "\n"
        val lines = text.split("\n").map { it.trimEnd('\r') }.toMutableList()
        val keyIndex = lines.indexOfFirst { it.trimStart().startsWith("schema_list:") }
        if (keyIndex < 0) {
            val block = buildString {
                append("schema_list:")
                appendIds.forEach { id ->
                    append(eol)
                    append("  - schema: ")
                    append(id)
                }
            }
            val base = text.trimEnd('\r', '\n')
            return if (base.isEmpty()) block + eol else base + eol + block + eol
        }

        // 处理 `schema_list: []` 这种单行空列表。
        val inline = lines[keyIndex].substringAfter("schema_list:").trim()
        if (inline == "[]" || inline == "~") {
            lines[keyIndex] = lines[keyIndex].substringBefore("schema_list:") + "schema_list:"
        }

        var end = keyIndex + 1
        while (end < lines.size) {
            val raw = lines[end]
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) {
                end++
                continue
            }
            if (raw.startsWith(" ") || raw.startsWith("\t") || raw.startsWith("-")) {
                end++
                continue
            }
            break
        }
        val block = lines.subList(keyIndex + 1, end).toList()
        val itemIndent = block.firstOrNull { it.trimStart().startsWith("-") }
            ?.substringBefore('-')
            ?: "  "
        val preserved = block.filterNot { line -> idOfListItem(line) in removeIds }
        val added = appendIds.map { id -> "$itemIndent- schema: $id" }
        lines.subList(keyIndex + 1, end).clear()
        lines.addAll(keyIndex + 1, preserved + added)
        return lines.joinToString(eol)
    }

    /** 从 `- schema: id` / `- name: id` / `- id` 里取出 id。 */
    private fun idOfListItem(line: String): String? {
        val raw = line.trim()
        return when {
            raw.startsWith("- schema:") -> raw.removePrefix("- schema:").trim().trim('"', '\'')
            raw.startsWith("- name:") -> raw.removePrefix("- name:").trim().trim('"', '\'')
            raw.startsWith("-") && !raw.contains(':') -> raw.removePrefix("-").trim().trim('"', '\'')
            else -> null
        }
    }

    private fun stripBom(file: File): ByteArray? {
        if (!SchemeChecker.hasUtf8Bom(file)) return null
        val bytes = file.readBytes()
        return bytes.copyOfRange(3, bytes.size)
    }
}
