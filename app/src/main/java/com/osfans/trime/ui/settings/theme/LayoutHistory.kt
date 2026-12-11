/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * 布局页专属撤销历史（P2）：
 * - 一步操作一条快照，拖动/批量只是一步；
 * - 快照同时包含「本键盘覆盖布局」与「本键盘单键 patch」，否则撤销结构改动会丢颜色/字号；
 * - 不记录选中态、不记录其它键盘/其它页签的改动；
 * - 上限 30 条。
 *
 * 布局页的撤销栈与其它页签的旧 Snapshot 栈分开：布局页只撤销布局，
 * 不会把配色页的修改一起回滚。
 */
package com.osfans.trime.ui.settings.theme

import com.osfans.trime.data.theme.Theme
import com.osfans.trime.data.theme.model.TextKeyboardSerializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

class LayoutHistory(
    private val draft: ThemeDraft,
    private val keyboardName: String,
    private val limit: Int = 30,
) {
    private data class Entry(val snapshot: String, val description: String)

    private val entries = ArrayDeque<Entry>()
    private val redoEntries = ArrayDeque<Entry>()

    /** 最近一次「已保存」时的快照，只用于 isDirty()。 */
    private var savedSnapshot: String = capture()

    val canUndo: Boolean get() = entries.isNotEmpty()

    val canRedo: Boolean get() = redoEntries.isNotEmpty()

    val undoDescription: String? get() = entries.lastOrNull()?.description

    /** 记录一次编辑：block 返回「文档确实变了」；没变则不入栈。 */
    fun edit(description: String, block: () -> Boolean): Boolean {
        val before = capture()
        val changed = block()
        val after = capture()
        if (after == before) return false
        entries.addLast(Entry(before, description))
        while (entries.size > limit) entries.removeFirst()
        // 新编辑作废重做链
        redoEntries.clear()
        return true
    }

    fun undo(): Boolean {
        val entry = entries.lastOrNull() ?: return false
        val current = capture()
        // 先确认快照能还原再出栈；否则快照损坏会白丢一步历史且无法重做。
        if (!restore(entry.snapshot)) return false
        entries.removeLast()
        redoEntries.addLast(Entry(current, entry.description))
        return true
    }

    fun redo(): Boolean {
        val entry = redoEntries.lastOrNull() ?: return false
        val current = capture()
        if (!restore(entry.snapshot)) return false
        redoEntries.removeLast()
        entries.addLast(Entry(current, entry.description))
        return true
    }

    fun markSaved() {
        savedSnapshot = capture()
    }

    fun isDirty(): Boolean = capture() != savedSnapshot

    fun clear() {
        entries.clear()
        redoEntries.clear()
        markSaved()
    }

    // ---------------------------------------------------------------- 快照

    private fun capture(): String {
        val root = buildJsonObject {
            put("v", 1)
            val override = draft.keyboardOverrides[keyboardName]
            if (override != null) {
                val encoded = runCatching {
                    Theme.json.encodeToJsonElement(TextKeyboardSerializer, override)
                }.getOrNull()
                if (encoded != null) put("override", encoded)
            }
            put(
                "patches",
                buildJsonArray {
                    draft.patches.forEach { (path, fields) ->
                        if (path.keyboard != keyboardName) return@forEach
                        add(
                            buildJsonObject {
                                put("r", path.row)
                                put("c", path.column)
                                put(
                                    "f",
                                    buildJsonObject {
                                        fields.forEach { (key, value) ->
                                            put(key, value ?: JsonNull)
                                        }
                                    },
                                )
                            },
                        )
                    }
                },
            )
        }
        return Theme.json.encodeToString(JsonElement.serializer(), root)
    }

    private fun restore(snapshot: String): Boolean {
        val root = runCatching {
            Theme.json.parseToJsonElement(snapshot).jsonObject
        }.getOrNull() ?: return false

        val overrideElement = root["override"]
        if (overrideElement != null && overrideElement !is JsonNull) {
            val decoded = runCatching {
                Theme.json.decodeFromJsonElement(TextKeyboardSerializer, overrideElement)
            }.getOrNull()
            if (decoded != null) draft.keyboardOverrides[keyboardName] = decoded
        } else {
            draft.keyboardOverrides.remove(keyboardName)
        }

        draft.clearKeyboardPatches(keyboardName)
        root["patches"]?.jsonArray?.forEach { element ->
            val obj = element as? JsonObject ?: return@forEach
            val row = (obj["r"] as? JsonPrimitive)?.intOrNull ?: return@forEach
            val column = (obj["c"] as? JsonPrimitive)?.intOrNull ?: return@forEach
            val fields = linkedMapOf<String, JsonElement?>()
            obj["f"]?.jsonObject?.forEach { (key, value) ->
                fields[key] = if (value is JsonNull) null else value
            }
            draft.patches[KeyPath(keyboardName, row, column)] = fields
        }
        return true
    }
}
