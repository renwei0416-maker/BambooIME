/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.scheme

import java.io.File

/**
 * 「方案检测修复」的数据模型。
 *
 * 检测与修复分别在 [SchemeChecker] 与 [SchemeRepair] 里实现；这里只放双方共享的结构，
 * 单测可以直接构造报告，不必依赖 Android。
 */
object SchemeHealth {
    /** 严重程度，顺序即报告里的排序依据。 */
    enum class Severity(val label: String) {
        FATAL("致命"),
        ERROR("错误"),
        WARNING("警告"),
        INFO("提示"),
    }

    /** 修复动作的类型。 */
    enum class FixKind {
        /** 生成 default.yaml（文件不存在时）。 */
        CREATE_DEFAULT,

        /** 把 schema 补进已有的 schema_list。 */
        APPEND_TO_LIST,

        /** 从 schema_list 里删掉不存在的项。 */
        REMOVE_FROM_LIST,

        /** 去掉文件开头的 UTF-8 BOM。 */
        REMOVE_BOM,
    }

    /** 参与 schema_list 的 schema：id 缺失时用文件名兜底。 */
    data class SchemaRef(val id: String, val file: File) {
        val fileName: String get() = file.name
    }

    /**
     * 一条修复动作。
     *
     * [schemas] 在 [FixKind.CREATE_DEFAULT]、[FixKind.APPEND_TO_LIST] 里表示要写入的 schema，
     * 在 [FixKind.REMOVE_FROM_LIST] 里只用到 id，[FixKind.REMOVE_BOM] 用不到。
     */
    data class Fix(
        val kind: FixKind,
        val target: File,
        val schemas: List<SchemaRef> = emptyList(),
    ) {
        fun withSchemas(selected: List<SchemaRef>): Fix = copy(schemas = selected)
    }

    /** 一条检测结果。[fix] 非空表示这一条可以自动修。 */
    data class Item(
        val severity: Severity,
        val message: String,
        val file: File? = null,
        val fix: Fix? = null,
    )

    /** 检测结论。 */
    enum class Status(val label: String) {
        HEALTHY("可用"),
        REPAIRABLE("可修复"),
        BROKEN("不可用"),
    }

    data class Report(
        val requestedDir: File,
        val root: File?,
        val schemas: List<SchemaRef>,
        val items: List<Item>,
    ) {
        val fixes: List<Fix> get() = items.mapNotNull { it.fix }.distinct()

        val status: Status
            get() = when {
                root == null -> Status.BROKEN
                items.any { it.severity == Severity.FATAL } -> if (fixes.isEmpty()) Status.BROKEN else Status.REPAIRABLE
                items.any { it.severity == Severity.ERROR } -> if (fixes.isEmpty()) Status.BROKEN else Status.REPAIRABLE
                fixes.isNotEmpty() -> Status.REPAIRABLE
                else -> Status.HEALTHY
            }

        fun count(severity: Severity): Int = items.count { it.severity == severity }
    }
}
