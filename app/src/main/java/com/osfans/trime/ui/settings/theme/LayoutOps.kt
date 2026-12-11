/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * 布局操作层（P2）：结构/宽度/行高的**全部**编辑都从这里走。
 *
 * 每个公开方法都做三件事：
 * 1. 从 draft.keyboardOverrides[name] ?: 原始键盘构建 [LayoutDoc]（可变 JSON 文档）；
 * 2. 改文档；
 * 3. 按「键身份 → 旧坐标/新坐标」迁移单键 patch，再把整份键盘写回 draft。
 *
 * 返回 false 表示「没有变化」，调用方据此决定是否记一步撤销。
 * 引擎权重语义见 LayoutEditor.kt 文件头：键宽 = 行内权重，行高 = 整键盘权重，
 * 0 = 自动均分，行内和/总和必须 ≤ 1，否则 Keyboard.kt 整键盘不绘制。
 */
package com.osfans.trime.ui.settings.theme

import com.osfans.trime.data.theme.model.TextKeyboard
import com.osfans.trime.data.theme.model.TextKeyboard.TextKey
import kotlinx.serialization.json.JsonElement
import kotlin.math.abs

class LayoutOps(
    private val draft: ThemeDraft,
    /** 主题原始键盘（不是叠加 patch 后的）。 */
    private val base: TextKeyboard,
) {
    private val keyboardName: String = draft.keyboardName

    // ---------------------------------------------------------------- 文档

    private fun doc(): LayoutDoc {
        val effective = draft.keyboardOverrides[keyboardName] ?: base
        return LayoutDoc.of(keyboardName, base, effective, draft)
    }

    private fun commit(d: LayoutDoc, before: Map<Int, KeyPath>): Boolean {
        val after = d.pathsById()
        val mapping = LinkedHashMap<KeyPath, KeyPath?>()
        before.forEach { (id, old) -> mapping[old] = after[id] }
        if (mapping.isNotEmpty()) draft.remapPatches(mapping)
        val current = draft.keyboardOverrides[keyboardName] ?: base
        draft.keyboardOverrides[keyboardName] = d.toKeyboard(current)
        return true
    }

    private inline fun mutate(block: (LayoutDoc) -> Boolean): Boolean {
        val d = doc()
        val before = d.pathsById()
        if (!block(d)) return false
        return commit(d, before)
    }

    private fun same(a: Float, b: Float): Boolean = abs(a - b) < 0.0001f

    // ---------------------------------------------------------------- 行

    val rowsCount: Int get() = doc().rows.size

    /** 在 [at] 处插入空行：固定行（[fixedRows]）保持比例，其余自动行平分剩余。 */
    fun addRow(at: Int, fixedRows: MutableSet<Int> = linkedSetOf()): Boolean = mutate { d ->
        val index = at.coerceIn(0, d.rows.size)
        d.rows.add(index, LayoutRow(linkedMapOf("height" to 0f, "split" to false), ArrayList()))
        val shifted = fixedRows.map { if (it >= index) it + 1 else it }.toSet()
        fixedRows.clear()
        fixedRows.addAll(shifted)
        val fixedSum = shifted.sumOf { d.rowHeight(d.rows[it]).toDouble() }.toFloat()
        val autos = d.rows.indices.filter { it !in shifted }
        if (autos.isNotEmpty() && fixedSum < 1f) {
            val share = (1f - fixedSum) / autos.size
            autos.forEach { d.rows[it].json["height"] = share }
        }
        true
    }

    fun removeRow(row: Int, fixedRows: MutableSet<Int> = linkedSetOf()): Boolean = mutate { d ->
        if (row !in d.rows.indices) return@mutate false
        d.rows.removeAt(row)
        val shifted = fixedRows.filter { it != row }.map { if (it > row) it - 1 else it }.toSet()
        fixedRows.clear()
        fixedRows.addAll(shifted)
        val fixedSum = shifted.sumOf { d.rowHeight(d.rows[it]).toDouble() }.toFloat()
        val autos = d.rows.indices.filter { it !in shifted }
        if (autos.isNotEmpty() && fixedSum < 1f) {
            val share = (1f - fixedSum) / autos.size
            autos.forEach { d.rows[it].json["height"] = share }
        }
        true
    }

    /** 行高权重（0..1）快照，供 UI 计算「总比例不能超过 100%」的实际上限。 */
    fun rowWeights(): List<Float> {
        val d = doc()
        return d.rows.map { d.rowHeight(it) }
    }

    /**
     * 行高百分比：**手动调过的行（[fixedRows]）保持各自比例不变**，
     * 其余未调过的「自动行」平分剩余比例；超过 100% 时本行最多压到刚好等于 100%。
     * [percent] 为 null/0 = 本行固定为 0（自动行由 [setRowAuto] 处理）。
     */
    fun setRowHeightPercent(row: Int, percent: Float?, fixedRows: Set<Int> = emptySet()): Boolean {
        val d = doc()
        if (row !in d.rows.indices) return false
        val pct = (percent ?: 0f).coerceIn(0f, 100f)
        var newH = if (pct <= 0.5f) 0f else pct / 100f
        val others = d.rows.indices.filter { it != row }
        val fixedOthers = others.filter { it in fixedRows }
        val fixedSum = fixedOthers.sumOf { d.rowHeight(d.rows[it]).toDouble() }.toFloat()
        val maxH = (1f - fixedSum).coerceIn(0f, 1f)
        if (newH > maxH) newH = maxH
        if (same(d.rowHeight(d.rows[row]), newH)) return false
        val before = d.pathsById()
        val remaining = (1f - fixedSum - newH).coerceAtLeast(0f)
        val auto = others.filter { it !in fixedRows && d.rowHeight(d.rows[it]) > 0f }
        if (auto.isNotEmpty()) {
            // 自动行平分剩余空间；固定行一个都不动。
            val share = remaining / auto.size
            auto.forEach { d.rows[it].json["height"] = share }
        }
        d.rows[row].json["height"] = newH
        return commit(d, before)
    }

    /** 把 [row] 变回「自动行」：固定行保持原比例，所有自动行（含本行）平分剩余。 */
    fun setRowAuto(row: Int, fixedRows: Set<Int> = emptySet()): Boolean {
        val d = doc()
        if (row !in d.rows.indices) return false
        val before = d.pathsById()
        val fixedSum = d.rows.indices
            .filter { it != row && it in fixedRows }
            .sumOf { d.rowHeight(d.rows[it]).toDouble() }
            .toFloat()
        val autos = d.rows.indices.filter { it !in fixedRows }
        if (autos.isEmpty()) return false
        val share = (1f - fixedSum).coerceAtLeast(0f) / autos.size
        autos.forEach { d.rows[it].json["height"] = share }
        return commit(d, before)
    }

    // ---------------------------------------------------------------- 键：增删

    /** 按 [startIndex] 依次插入 [keys]（插入顺序 = 点选顺序）。 */
    fun addKeys(row: Int, startIndex: Int, keys: List<TextKey>): Boolean {
        val changed = mutate { d ->
            val target = d.rows.getOrNull(row) ?: return@mutate false
            if (keys.isEmpty()) return@mutate false
            var at = startIndex.coerceIn(0, target.keys.size)
            keys.forEach { key ->
                target.keys.add(at, LayoutKey(listOf(row, at), LayoutDoc.jsonOf(key)))
                at++
            }
            ensureRowVisible(d, target)
            true
        }
        // commit 已把「patch 里的宽度」写进覆盖层，清掉 width patch 不会丢宽度
        if (changed) clearWidthPatches(row)
        return changed
    }

    fun addKey(row: Int, at: Int, key: TextKey): Boolean = addKeys(row, at, listOf(key))

    fun removeKey(row: Int, col: Int): Boolean = mutate { d ->
        val target = d.rows.getOrNull(row) ?: return@mutate false
        if (col !in target.keys.indices) return@mutate false
        target.keys.removeAt(col)
        true
    }

    /** 复制键到右侧，宽度归自动；颜色/字号等 patch 一并复制。 */
    fun duplicateKey(row: Int, col: Int): Boolean {
        val srcPatch = draft.patches[KeyPath(keyboardName, row, col)]?.let { LinkedHashMap(it) }
        val changed = mutate { d ->
            val target = d.rows.getOrNull(row) ?: return@mutate false
            val key = target.keys.getOrNull(col) ?: return@mutate false
            @Suppress("UNCHECKED_CAST")
            val copy = LayoutDoc.deepCopy(key.json) as MutableMap<String, Any?>
            copy["width"] = 0f
            target.keys.add(col + 1, LayoutKey(listOf(row, col + 1), copy))
            ensureRowVisible(d, target)
            true
        }
        if (changed && srcPatch != null) {
            srcPatch.remove("width")
            if (srcPatch.isNotEmpty()) {
                draft.patches[KeyPath(keyboardName, row, col + 1)] = srcPatch
            }
        }
        return changed
    }

    /** 一行里按插入槽移动（目标下标是删除前位置）。 */
    fun moveKeyInline(row: Int, col: Int, targetIndex: Int): Boolean = mutate { d ->
        val target = d.rows.getOrNull(row) ?: return@mutate false
        if (col !in target.keys.indices || targetIndex !in 0..target.keys.size) return@mutate false
        val insertion = targetIndex - if (col < targetIndex) 1 else 0
        if (insertion == col) return@mutate false
        val key = target.keys.removeAt(col)
        target.keys.add(insertion.coerceIn(0, target.keys.size), key)
        true
    }

    /**
     * 拖拽插入：[dstIndex] 是**删除前**的插入槽。（参考 wanxiang LayoutKeyOperations.move，
     * 只借这个下标修正算法，代码重写。）
     */
    fun dropInsert(srcRow: Int, srcCol: Int, dstRow: Int, dstIndex: Int): Boolean {
        val changed = mutate { d ->
            val src = d.rows.getOrNull(srcRow) ?: return@mutate false
            val dst = d.rows.getOrNull(dstRow) ?: return@mutate false
            if (srcCol !in src.keys.indices || dstIndex !in 0..dst.keys.size) return@mutate false
            val insertion = dstIndex - if (srcRow == dstRow && srcCol < dstIndex) 1 else 0
            if (srcRow == dstRow && insertion == srcCol) return@mutate false
            val key = src.keys.removeAt(srcCol)
            dst.keys.add(insertion.coerceIn(0, dst.keys.size), key)
            if (srcRow != dstRow) {
                // 跨行：目标行全部改自动宽度，行高/行元数据留在原行
                dst.keys.forEach { it.json["width"] = 0f }
            }
            true
        }
        if (changed && srcRow != dstRow) clearWidthPatches(dstRow)
        return changed
    }

    /**
     * 拖到另一个键上：内容 + 宽度一起交换；单键 patch 由 [commit] 按「键身份」
     * 自动换位（LayoutDoc.ids 用 IdentityHashMap），这里不要再次搬 patch，否则会搬回去。
     */
    fun swapKeys(srcRow: Int, srcCol: Int, dstRow: Int, dstCol: Int): Boolean {
        if (srcRow == dstRow && srcCol == dstCol) return false
        return mutate { d ->
            val a = d.rows.getOrNull(srcRow)?.keys?.getOrNull(srcCol) ?: return@mutate false
            val b = d.rows.getOrNull(dstRow)?.keys?.getOrNull(dstCol) ?: return@mutate false
            d.rows[srcRow].keys[srcCol] = b
            d.rows[dstRow].keys[dstCol] = a
            true
        }
    }

    // ---------------------------------------------------------------- 键宽

    /** 单键宽度：[percent] 为 null/0 = 自动，否则夹到本行剩余空间。 */
    fun setKeyWidth(row: Int, col: Int, percent: Float?): Boolean {
        val d = doc()
        val before = d.pathsById()
        val target = d.rows.getOrNull(row) ?: return false
        val key = target.keys.getOrNull(col) ?: return false
        val applied = clampWidth(d, target, col, percent)
        if (same(d.width(key), applied / 100f)) return false
        key.json["width"] = applied / 100f
        commit(d, before)
        // 布局页拥有宽度，清掉其它页留下的 width patch，避免它盖住这里的结果
        draft.removeField(KeyPath(keyboardName, row, col), "width")
        return true
    }

    /**
     * 批量设宽：按行分组，同一行内依次夹取；若设完固定宽度和 > 1，
     * 整行等比缩到 1（spec：批量宽度按行内归一化）。
     * 调用方负责先校验「全部在同一行」，这里仍按行分组兜底。
     */
    fun batchSetWidth(paths: Collection<KeyPath>, percent: Float?): Boolean {
        val d = doc()
        val before = d.pathsById()
        var changed = false
        val byRow = paths.filter { it.keyboard == keyboardName }.groupBy { it.row }
        byRow.forEach { (row, list) ->
            val target = d.rows.getOrNull(row) ?: return@forEach
            var rowChanged = false
            list.map { it.column }.filter { it in target.keys.indices }.sorted().forEach { col ->
                val applied = clampWidth(d, target, col, percent)
                if (!same(d.width(target.keys[col]), applied / 100f)) {
                    target.keys[col].json["width"] = applied / 100f
                    changed = true
                    rowChanged = true
                }
            }
            if (rowChanged) normalizeIfNeeded(d, target)
        }
        if (!changed) return false
        commit(d, before)
        paths.filter { it.keyboard == keyboardName }.forEach { draft.removeField(it, "width") }
        return true
    }

    /**
     * 单键高度：[percent] 为行高的百分比，0/空 = 占满整行。
     * 与宽度不同，高度不受行内其它键影响，任何键都可以独立设置。
     */
    fun setKeyHeight(row: Int, col: Int, percent: Float): Boolean {
        val d = doc()
        val before = d.pathsById()
        val key = d.rows.getOrNull(row)?.keys?.getOrNull(col) ?: return false
        val value = normalizeHeightPercent(percent)
        val current = (key.json["height"] as? Number)?.toFloat() ?: 0f
        if (same(current, value)) return false
        if (value <= 0f) key.json.remove("height") else key.json["height"] = value
        commit(d, before)
        draft.removeField(KeyPath(keyboardName, row, col), "height")
        return true
    }

    /** 批量键高：跨行也允许（高度是单键属性，不参与行内权重）。 */
    fun batchSetHeight(paths: Collection<KeyPath>, percent: Float): Boolean {
        val d = doc()
        val before = d.pathsById()
        var changed = false
        val value = normalizeHeightPercent(percent)
        paths.filter { it.keyboard == keyboardName }.forEach { p ->
            val key = d.rows.getOrNull(p.row)?.keys?.getOrNull(p.column) ?: return@forEach
            val current = (key.json["height"] as? Number)?.toFloat() ?: 0f
            if (!same(current, value)) {
                if (value <= 0f) key.json.remove("height") else key.json["height"] = value
                changed = true
            }
        }
        if (!changed) return false
        commit(d, before)
        paths.filter { it.keyboard == keyboardName }.forEach { draft.removeField(it, "height") }
        return true
    }

    private fun normalizeHeightPercent(percent: Float): Float {
        val pct = percent.coerceIn(0f, 100f)
        return if (pct < 0.05f) 0f else pct
    }

    /**
     * 统一字母键大小：所有含字母键的行，每键宽度 = [rowRatio] / 最大键数。
     * 因为每行都是「全部显式宽度且总和 < 1」，引擎会把每行整体水平居中，
     * 行首对齐、字母/功能键同宽一次到位（[includeFunctionKeys] = false 时
     * 只改字母键，功能键仍自动填满剩余宽度，不会居中）。
     */
    fun uniformLetterKeys(rowRatio: Float = 0.94f, includeFunctionKeys: Boolean = true): Boolean {
        val d = doc()
        val before = d.pathsById()
        val targetRows = d.rows.withIndex().filter { (_, row) -> row.keys.any { isLetterKey(it) } }
        if (targetRows.isEmpty()) return false
        val perRow = targetRows.maxOf { (_, row) ->
            row.keys.count { includeFunctionKeys || isLetterKey(it) }
        }
        if (perRow <= 0) return false
        val w = (rowRatio.coerceIn(0.3f, 1f) / perRow).coerceAtLeast(0.0001f)
        var changed = false
        targetRows.forEach { (_, row) ->
            row.keys.forEach { k ->
                val target = if (includeFunctionKeys || isLetterKey(k)) w else 0f
                val cur = d.width(k)
                if (!same(cur, target)) {
                    k.json["width"] = target
                    changed = true
                }
            }
        }
        if (!changed) return false
        commit(d, before)
        targetRows.forEach { (index, _) -> clearWidthPatches(index) }
        return true
    }

    private fun isLetterKey(key: LayoutKey): Boolean {
        val click = (key.json["click"] as? String)?.trim().orEmpty()
        return click.length == 1 && click[0].isLetter()
    }

    /** 整行权重等比缩到总和 1（保持相对比例）。 */
    fun normalizeRow(row: Int): Boolean {
        val changed = mutate { d ->
            val target = d.rows.getOrNull(row) ?: return@mutate false
            val sum = target.keys.sumOf { d.width(it).toDouble() }.toFloat()
            if (sum <= 0f || same(sum, 1f)) return@mutate false
            target.keys.forEach { k ->
                val w = d.width(k)
                if (w > 0f) k.json["width"] = w / sum
            }
            true
        }
        if (changed) clearWidthPatches(row)
        return changed
    }

    /** 均分本行：全部改自动（0）。 */
    fun equalizeRow(row: Int): Boolean {
        val changed = mutate { d ->
            val target = d.rows.getOrNull(row) ?: return@mutate false
            var changed = false
            target.keys.forEach { k ->
                if (d.width(k) > 0f) {
                    k.json["width"] = 0f
                    changed = true
                }
            }
            changed
        }
        if (changed) clearWidthPatches(row)
        return changed
    }

    // ---------------------------------------------------------------- 批量删 / 字段

    fun batchDelete(paths: Collection<KeyPath>): Boolean = mutate { d ->
        var changed = false
        paths.filter { it.keyboard == keyboardName }
            .groupBy { it.row }
            .forEach { (row, list) ->
                val target = d.rows.getOrNull(row) ?: return@forEach
                list.map { it.column }.filter { it in target.keys.indices }
                    .distinct().sortedDescending().forEach { col ->
                        target.keys.removeAt(col)
                        changed = true
                    }
            }
        changed
    }

    /**
     * 写单键字段（label / label_symbol / popup …）。布局页直接改覆盖键盘本身，
     * 同时清掉同名 patch，否则 KEY 页签留下的 patch 会盖住新值。
     */
    fun setKeyField(row: Int, col: Int, field: String, value: JsonElement?): Boolean {
        val d = doc()
        val before = d.pathsById()
        val target = d.rows.getOrNull(row) ?: return false
        val key = target.keys.getOrNull(col) ?: return false
        if (value == null) key.json.remove(field) else key.json[field] = value
        commit(d, before)
        // commit 已把新值写进覆盖层；清掉同名 patch，否则 KEY 页签留下的 patch 会盖住新值
        draft.removeField(KeyPath(keyboardName, row, col), field)
        return true
    }

    // ---------------------------------------------------------------- 键盘级

    /** 键盘高度：dp（0 = 自动/主题默认），写入键盘级字段；上限与滑条一致（400dp）。 */
    fun setKeyboardHeight(percent: Int): Boolean {
        val cur = draft.keyboardOverrides[keyboardName] ?: base
        val v = percent.coerceIn(0, 400)
        if (cur.keyboardHeight == v) return false
        draft.keyboardOverrides[keyboardName] = cur.copy(keyboardHeight = v)
        return true
    }

    fun setGap(horizontal: Boolean, dp: Int): Boolean {
        val cur = draft.keyboardOverrides[keyboardName] ?: base
        val next = if (horizontal) cur.copy(horizontalGap = dp) else cur.copy(verticalGap = dp)
        if (next == cur) return false
        draft.keyboardOverrides[keyboardName] = next
        return true
    }

    /** 清空布局：写空 rows，并丢掉该键盘的单键 patch（与 P1 行为一致）。 */
    fun clearLayout(): Boolean {
        draft.keyboardOverrides[keyboardName] = base.copy(rows = emptyList())
        draft.clearKeyboardPatches(keyboardName)
        return true
    }

    /** 恢复主题原始布局：删掉覆盖键盘与所有单键 patch。 */
    fun restoreOriginal(): Boolean {
        val changed = draft.keyboardOverrides.containsKey(keyboardName) ||
            draft.patches.keys.any { it.keyboard == keyboardName }
        draft.keyboardOverrides.remove(keyboardName)
        draft.clearKeyboardPatches(keyboardName)
        return changed
    }

    // ---------------------------------------------------------------- 内部

    private fun clampWidth(d: LayoutDoc, row: LayoutRow, col: Int, percent: Float?): Float {
        val pct = percent ?: 0f
        val others = row.keys.filterIndexed { i, k -> i != col && d.width(k) > 0f }
            .sumOf { d.width(it).toDouble() }.toFloat()
        val maxPct = (1f - others).coerceIn(0f, 1f) * 100f
        return if (pct <= 0.5f || maxPct < 1f) 0f else pct.coerceIn(1f, maxPct)
    }

    /** 新增键后若本行固定宽度已满，等权重排让新键可见。 */
    private fun ensureRowVisible(d: LayoutDoc, row: LayoutRow) {
        val fixed = row.keys.filter { d.width(it) > 0f }.sumOf { d.width(it).toDouble() }.toFloat()
        if (fixed > 0.99f && row.keys.isNotEmpty()) {
            val w = 1f / row.keys.size
            row.keys.forEach { it.json["width"] = w }
        }
    }

    /**
     * 结构/宽度改动后清掉本行的 width patch：commit 已把合并后的宽度写进覆盖层，
     * 留着 patch 只会让后续改动被旧值盖住。
     */
    private fun clearWidthPatches(row: Int) {
        val keys = draft.keyboardOverrides[keyboardName]?.rows?.getOrNull(row)?.keys ?: return
        for (col in keys.indices) draft.removeField(KeyPath(keyboardName, row, col), "width")
    }

    private fun normalizeIfNeeded(d: LayoutDoc, row: LayoutRow) {
        val fixed = row.keys.filter { d.width(it) > 0f }.sumOf { d.width(it).toDouble() }.toFloat()
        if (fixed > 1f && fixed > 0f) {
            row.keys.forEach { k ->
                val w = d.width(k)
                if (w > 0f) k.json["width"] = w / fixed
            }
        }
    }
}
