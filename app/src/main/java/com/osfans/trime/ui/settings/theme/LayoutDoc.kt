/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * 布局编辑文档（P2）：把当前键盘的 rows/keys **深拷贝**成 UI 可安全修改的 JSON 结构。
 *
 * 为什么不用 TextKeyboard 直接改：TextKeyboard / TextKey 是不可变数据类，结构编辑
 * （插入、交换、批量删）需要频繁换位；用可变 JSON map 表达「文档」最直观，也和
 * 主题 YAML 的字段名一一对应（width / height / spacer / label / click …）。
 *
 * 约束（与 LAYOUT_EDITOR_SPEC.md §4.1 一致）：
 * - 数值从 YAML 读出来可能是 Int/Long/Double/Float，读取一律 `(as? Number)?.toFloat()`；
 * - 这里拿到的是**未叠加单键 patch 的键盘覆盖**（draft.keyboardOverrides[name]）或主题原始键盘，
 *   避免把 patch 值烘进覆盖层导致「恢复单键字段」失效；宽度显示优先读 patch 里的 width；
 * - [LayoutKey.path] 只是给 UI 展示用的坐标提示，结构变化后以 rows 下标为准（每次操作重建文档）。
 */
package com.osfans.trime.ui.settings.theme

import com.osfans.trime.data.theme.Theme
import com.osfans.trime.data.theme.model.TextKeySerializer
import com.osfans.trime.data.theme.model.TextKeyboard
import com.osfans.trime.data.theme.model.TextKeyboard.TextKey
import com.osfans.trime.data.theme.model.TextKeyboardSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import java.util.IdentityHashMap

/** 一个键：path = [row, col]（提示用），json 是与主题 YAML 同名的字段表。 */
data class LayoutKey(val path: List<Any>, val json: MutableMap<String, Any?>)

/** 一行：json 含 height/split 等行元数据（不含 keys），keys 有序。 */
data class LayoutRow(val json: MutableMap<String, Any?>, val keys: MutableList<LayoutKey>)

class LayoutDoc(
    val keyboardName: String,
    /** 主题原始键盘，仅作 copy 基座 / 恢复默认用，不直接修改。 */
    val original: TextKeyboard,
    val rows: MutableList<LayoutRow>,
) {
    /**
     * 键的稳定身份：patch 迁移靠「同一个键换到新坐标」而不是对象相等。
     * 用 IdentityHashMap，因为换位时 map 引用不变、复制时是全新 map（= 新键）。
     */
    private val ids = IdentityHashMap<MutableMap<String, Any?>, Int>()
    private var nextId = 0

    /** 键身份 → 当前坐标；结构编辑前后各取一次即可得到旧→新映射。 */
    fun pathsById(): Map<Int, KeyPath> {
        val out = LinkedHashMap<Int, KeyPath>()
        rows.forEachIndexed { r, row ->
            row.keys.forEachIndexed { c, key ->
                val id = ids.getOrPut(key.json) { nextId++ }
                out[id] = KeyPath(keyboardName, r, c)
            }
        }
        return out
    }

    fun keyAt(row: Int, col: Int): LayoutKey? = rows.getOrNull(row)?.keys?.getOrNull(col)

    fun rowHeight(docRow: LayoutRow): Float = (docRow.json["height"] as? Number)?.toFloat() ?: 0f

    // ---------------------------------------------------------------- 显示辅助

    fun isSpacer(key: LayoutKey): Boolean = (key.json["spacer"] as? Boolean) == true

    /** 键宽（0..1）。执行中的 LayoutDoc 已把 patch width 合进来。 */
    fun width(key: LayoutKey): Float = (key.json["width"] as? Number)?.toFloat() ?: 0f

    fun widthPercent(key: LayoutKey): Float = width(key) * 100f

    fun labelOf(key: LayoutKey): String {
        if (isSpacer(key)) return "空白"
        val segs = key.json["label"] as? List<*>
        val text = segs?.joinToString("") { seg ->
            ((seg as? Map<*, *>)?.get("text") as? String).orEmpty()
        }.orEmpty()
        if (text.isNotEmpty()) return text
        val click = (key.json["click"] as? String).orEmpty()
        return click.ifEmpty { "?" }
    }

    /** 本行已固定宽度之和（百分比）。 */
    fun fixedPercent(docRow: LayoutRow): Float =
        docRow.keys.filter { width(it) > 0f }.sumOf { width(it).toDouble() }.toFloat() * 100f

    // ---------------------------------------------------------------- 回写

    /**
     * 把文档 rows 解码回 TextKeyboard。键盘级字段（gap / padding / split 设置等）
     * 沿用 [base]，只有 rows 来自文档，避免丢失本页没编辑过的属性。
     */
    fun toKeyboard(base: TextKeyboard): TextKeyboard {
        val rowsJson = JsonArray(
            rows.map { row ->
                JsonObject(
                    mapOf(
                        "height" to JsonPrimitive(rowHeight(row).toDouble()),
                        "split" to JsonPrimitive((row.json["split"] as? Boolean) ?: false),
                        "keys" to JsonArray(
                            row.keys.map { key ->
                                JsonObject(key.json.mapValues { (_, v) -> toJsonValue(v) })
                            },
                        ),
                    ),
                )
            },
        )
        val decoded = Theme.json.decodeFromJsonElement(
            TextKeyboardSerializer,
            JsonObject(mapOf("rows" to rowsJson)),
        )
        return base.copy(rows = decoded.rows)
    }

    companion object {
        /**
         * 从「主题原始键盘 + 当前覆盖键盘 + 草稿」构建文档。
         *
         * [effective] 传 `draft.keyboardOverrides[name] ?: original`（未叠 patch），
         * 宽度优先取 patch 里的 width，这样画布/面板看到的宽度和预览一致。
         */
        fun of(
            name: String,
            original: TextKeyboard,
            effective: TextKeyboard,
            draft: ThemeDraft,
        ): LayoutDoc {
            val root = runCatching {
                Theme.json.encodeToJsonElement(TextKeyboardSerializer, effective).jsonObject
            }.getOrNull()
            val rowsJson = root?.get("rows")?.jsonArray ?: JsonArray(emptyList())
            val rows = ArrayList<LayoutRow>(rowsJson.size)
            rowsJson.forEachIndexed { r, rowEl ->
                val rowObj = rowEl.jsonObject
                val rowMap = rowObj.toAnyMap()
                rowMap.remove("keys")
                val keysJson = rowObj["keys"]?.jsonArray ?: JsonArray(emptyList())
                val keys = ArrayList<LayoutKey>(keysJson.size)
                keysJson.forEachIndexed { c, keyEl ->
                    val keyMap = keyEl.jsonObject.toAnyMap()
                    val path = KeyPath(name, r, c)
                    // 补丁里的宽度优先（与 ThemeDraft.patchedKeyboardFor 的语义一致）
                    val patchWidth = (draft.rawField(path, "width") as? JsonPrimitive)?.floatOrNull
                    if (patchWidth != null) keyMap["width"] = patchWidth
                    keys.add(LayoutKey(listOf(r, c), keyMap))
                }
                rows.add(LayoutRow(rowMap, keys))
            }
            return LayoutDoc(name, original, rows)
        }

        /** 新建键（TextKey 模板）→ 文档字段表。 */
        fun jsonOf(key: TextKey): MutableMap<String, Any?> =
            Theme.json.encodeToJsonElement(TextKeySerializer, key).jsonObject.toAnyMap()

        /** JsonObject → 可变 Any? 字段表（不经 unchecked cast）。 */
        private fun JsonObject.toAnyMap(): MutableMap<String, Any?> {
            val out = LinkedHashMap<String, Any?>()
            for ((k, v) in this) out[k] = v.toAnyValue()
            return out
        }

        /** 递归深拷贝：map/list 都换成新容器，避免两个键共享可变子结构。 */
        fun deepCopy(value: Any?): Any? = when (value) {
            is Map<*, *> -> {
                val out = LinkedHashMap<String, Any?>()
                value.forEach { (k, v) -> out[k.toString()] = deepCopy(v) }
                out
            }

            is List<*> -> {
                val out = ArrayList<Any?>(value.size)
                value.forEach { out.add(deepCopy(it)) }
                out
            }

            else -> value
        }

        /** Any?（JSON 形状）→ JsonElement。 */
        fun toJsonValue(value: Any?): JsonElement = when (value) {
            null -> JsonNull
            is JsonElement -> value
            is Boolean -> JsonPrimitive(value)
            is Number -> JsonPrimitive(value)
            is String -> JsonPrimitive(value)
            is Map<*, *> -> JsonObject(
                value.entries.associate { (k, v) -> k.toString() to toJsonValue(v) },
            )

            is List<*> -> JsonArray(value.map { toJsonValue(it) })
            else -> JsonPrimitive(value.toString())
        }

        /** JsonElement → Any?（JSON 形状），数字尽量保留整数形态，避免 100 变 100.0。 */
        private fun JsonElement.toAnyValue(): Any? = when (this) {
            // JsonNull 是 JsonPrimitive 的子类，必须先判空，否则会变成字符串 "null"
            JsonNull -> null

            is JsonObject -> {
                val out = LinkedHashMap<String, Any?>()
                for ((k, v) in this) out[k] = v.toAnyValue()
                out
            }

            is JsonArray -> {
                val out = ArrayList<Any?>(size)
                for (item in this) out.add(item.toAnyValue())
                out
            }

            is JsonPrimitive -> when {
                isString -> content
                booleanOrNull != null -> booleanOrNull
                longOrNull != null -> longOrNull
                else -> floatOrNull ?: doubleOrNullOrContent()
            }
        }

        private fun JsonPrimitive.doubleOrNullOrContent(): Any =
            runCatching { content.toDouble() }.getOrNull() ?: content
    }
}
