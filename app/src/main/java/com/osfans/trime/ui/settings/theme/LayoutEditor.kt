/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * 布局编辑模型：把 TextKeyboard.rows 变成可增删的「行/键」结构。
 *
 * 引擎语义（见 ime/keyboard/Keyboard.kt:264-355）：
 * - 键 width 是**本行内的权重** 0..1，行内已定义权重和必须 ≤ 1，0 = 均分剩余；
 * - 行 height 是**整键盘高度内的权重** 0..1，同样 ≤ 1，0 = 均分剩余；
 * - spacer 只占宽度不显示。
 *
 * 所以编辑时永远只写 0 或「百分比 / 100」，并在 [setWidthPercent] /
 * [setRowHeightPercent] 里保证和 ≤ 1，避免写出会让引擎 `return@run`（整键盘不画）的值。
 */
package com.osfans.trime.ui.settings.theme

import com.osfans.trime.data.theme.model.KeyboardRow
import com.osfans.trime.data.theme.model.TextKeyboard
import com.osfans.trime.data.theme.model.TextKeyboard.TextKey
import java.util.IdentityHashMap

class LayoutEditor(
    val keyboardName: String,
    private val base: TextKeyboard,
) {
    class Row(
        var height: Float,
        var split: Boolean,
        val keys: MutableList<TextKey>,
    )

    val rows = mutableListOf<Row>()

    /** 键的稳定身份：结构编辑常会 copy 出新的 TextKey，靠它把 patch 跟着「同一个键」迁移。 */
    private val keyIds = IdentityHashMap<TextKey, Int>()
    private var nextKeyId = 0

    init {
        base.rows.forEach { r ->
            rows.add(Row(r.height, r.split, r.keys.toMutableList()))
        }
        rows.forEach { row -> row.keys.forEach { keyIds[it] = nextKeyId++ } }
    }

    fun isEmpty(): Boolean = rows.isEmpty()

    fun keyCount(): Int = rows.sumOf { it.keys.size }

    /**
     * 键身份 → 当前坐标。
     * 结构编辑前后各取一次，就能得到「旧坐标 → 新坐标」并迁移单键 patch。
     */
    fun pathsById(): Map<Int, KeyPath> {
        val map = LinkedHashMap<Int, KeyPath>()
        rows.forEachIndexed { r, row ->
            row.keys.forEachIndexed { c, key ->
                if (!key.spacer) keyIds[key]?.let { map[it] = KeyPath(keyboardName, r, c) }
            }
        }
        return map
    }

    fun toKeyboard(): TextKeyboard = base.copy(
        rows = rows.map { row ->
            KeyboardRow(
                height = row.height,
                split = row.split,
                keys = row.keys.toList(),
            )
        },
    )

    // ------------------------------------------------------------------ 行

    fun addRow(at: Int): Row {
        val row = Row(0f, false, mutableListOf())
        rows.add(at.coerceIn(0, rows.size), row)
        // 已有行都是固定高度且已占满 100% 时，新行（0 = 自动）会分到 0 像素而不可见；
        // 这时把所有行改成等分，保证新行看得见。比例被重排是可以接受的，用户可再调。
        val sum = rows.sumOf { it.height.toDouble() }.toFloat()
        if (sum > 0.99f) {
            val w = 1f / rows.size
            rows.forEach { it.height = w }
        }
        return row
    }

    fun removeRow(at: Int) {
        rows.removeAt(at)
    }

    // ------------------------------------------------------------------ 键

    fun addKey(row: Int, at: Int, key: TextKey) {
        val r = rows.getOrNull(row) ?: return
        r.keys.add(at.coerceIn(0, r.keys.size), key)
        if (keyIds[key] == null) keyIds[key] = nextKeyId++
        // 本行固定宽度已占满 100% 时，新键（0 = 自动）宽度会是 0；等权重排让新键可见。
        val fixed = r.keys.filter { it.width > 0f }.sumOf { it.width.toDouble() }.toFloat()
        if (fixed > 0.99f) {
            val w = 1f / r.keys.size
            for (i in r.keys.indices) {
                val old = r.keys[i]
                val copy = old.copy(width = w)
                keyIds[old]?.let { keyIds[copy] = it }
                r.keys[i] = copy
            }
        }
    }

    fun removeKey(row: Int, key: Int) {
        rows.getOrNull(row)?.keys?.removeAt(key)
    }

    fun moveKey(row: Int, key: Int, delta: Int): Boolean {
        val keys = rows.getOrNull(row)?.keys ?: return false
        val to = key + delta
        if (key !in keys.indices || to !in keys.indices) return false
        val tmp = keys[key]
        keys[key] = keys[to]
        keys[to] = tmp
        return true
    }

    fun moveKeyToRow(fromRow: Int, fromKey: Int, toRow: Int, toKey: Int): Boolean {
        val from = rows.getOrNull(fromRow)?.keys ?: return false
        if (fromKey !in from.indices) return false
        val to = rows.getOrNull(toRow)?.keys ?: return false
        val key = from.removeAt(fromKey)
        to.add(toKey.coerceIn(0, to.size), key)
        return true
    }

    // ------------------------------------------------------------------ 权重

    fun isAutoWidth(key: TextKey): Boolean = key.width <= 0f

    fun widthPercentOf(key: TextKey): Float = if (key.width <= 0f) 0f else key.width * 100f

    /** 本行已固定宽度之和（百分比）。 */
    fun rowFixedPercent(row: Row): Float =
        row.keys.filter { it.width > 0f }.sumOf { it.width.toDouble() }.toFloat() * 100f

    /**
     * 设置键宽百分比（0 = 自动均分）。
     * 返回实际生效的百分比：若与其它固定键相加超过 100%，会被夹到剩余空间。
     */
    fun setWidthPercent(rowIndex: Int, keyIndex: Int, percent: Float): Float {
        val row = rows.getOrNull(rowIndex) ?: return 0f
        val key = row.keys.getOrNull(keyIndex) ?: return 0f
        val others = row.keys.filterIndexed { i, k -> i != keyIndex && k.width > 0f }
            .sumOf { it.width.toDouble() }.toFloat()
        val maxPct = ((1f - others).coerceIn(0f, 1f)) * 100f
        // 必须 min<=max，否则 coerceIn 会抛异常（例如本行已 99% 固定时没有空间）
        val applied = if (percent <= 0.5f || maxPct < 1f) 0f else percent.coerceIn(1f, maxPct)
        val newKey = key.copy(width = applied / 100f)
        keyIds[key]?.let { keyIds[newKey] = it }
        row.keys[keyIndex] = newKey
        return applied
    }

    fun isAutoHeight(row: Row): Boolean = row.height <= 0f

    fun rowHeightPercent(row: Row): Float = if (row.height <= 0f) 0f else row.height * 100f

    /** 其它行已固定高度之和（百分比）。 */
    fun otherRowsFixedPercent(rowIndex: Int): Float =
        rows.filterIndexed { i, r -> i != rowIndex && r.height > 0f }
            .sumOf { it.height.toDouble() }.toFloat() * 100f

    /** 设置行高百分比（0 = 自动均分），夹到剩余空间。 */
    fun setRowHeightPercent(rowIndex: Int, percent: Float): Float {
        val row = rows.getOrNull(rowIndex) ?: return 0f
        val others = otherRowsFixedPercent(rowIndex)
        val maxPct = (1f - others).coerceIn(0f, 1f) * 100f
        val applied = if (percent <= 0.5f || maxPct < 1f) 0f else percent.coerceIn(1f, maxPct)
        row.height = applied / 100f
        return applied
    }

    companion object {
        /** 从主题键盘建一个默认占位键（只写 click，样式全继承）。 */
        fun simpleKey(click: String, label: String = ""): TextKey = TextKey(
            click = click,
            label = if (label.isEmpty()) {
                emptyList()
            } else {
                listOf(TextKeyboard.LabelSegment(text = label))
            },
        )
    }
}
