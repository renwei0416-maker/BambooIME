/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * 布局页（P2）的页面/键库/属性面板。只负责「画界面 + 收集用户意图」，
 * 所有数据改动都经 [LayoutOps] 走一步撤销（host.runOp）。
 * 画布本身仍是共享的 ThemePreviewView + LayoutCanvasOverlay，由宿主页签控制显示。
 */
package com.osfans.trime.ui.main.settings

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.osfans.trime.data.theme.ThemeManager
import com.osfans.trime.data.theme.model.TextKeyboard
import com.osfans.trime.data.theme.model.TextKeyboard.TextKey
import com.osfans.trime.ime.keyboard.KeyBehavior
import com.osfans.trime.ui.common.SettingsTokens
import com.osfans.trime.ui.common.SettingsTokensResolver
import com.osfans.trime.ui.settings.theme.KeyPath
import com.osfans.trime.ui.settings.theme.LayoutEditor
import com.osfans.trime.ui.settings.theme.LayoutOps
import com.osfans.trime.ui.settings.theme.ThemeDraft
import com.osfans.trime.ui.settings.theme.ThemePreviewView
import kotlinx.serialization.json.JsonPrimitive

class LayoutTabController(
    private val ctx: Context,
    private val host: Host,
) {
    interface Host {
        val draft: ThemeDraft
        val keyboardName: String
        var selectedKey: KeyPath?
        val selection: LinkedHashSet<KeyPath>
        val content: LinearLayout

        fun dp(v: Int): Int
        fun fmt(v: Float): String
        fun toast(msg: String)
        fun keyboardNames(): List<String>
        fun keyboardLabel(name: String): String
        fun originalKeyboard(name: String): TextKeyboard?
        fun layoutBase(): TextKeyboard?
        fun layoutEditor(): LayoutEditor?
        fun runOp(block: (LayoutOps) -> Boolean)
        fun rowWeights(): List<Float>
        fun pickKeyboard()
        fun keyChipLabel(key: TextKey): String
        fun keyTextRowFor(path: KeyPath, field: String, title: String): View
        fun openKeyTabFor(path: KeyPath)
        fun confirmRestore()
        fun confirmClear()
        fun applySelection(paths: Collection<KeyPath>)
        fun clearSelection()
        fun refreshPreview()
    }

    private val tokens: SettingsTokens = SettingsTokensResolver.resolve(ctx)
    private val selection: LinkedHashSet<KeyPath> get() = host.selection

    /** 手动调过行高的行 = 固定行，之后调别的行不再动它；其余自动行平分剩余。 */
    private val pinnedRows = linkedSetOf<Int>()

    /** 切键盘/撤销/恢复后固定行失效，重新从「全自动」开始。 */
    fun clearRowPins() {
        pinnedRows.clear()
    }

    // ---------------------------------------------------------------- 页面

    fun render(editor: LayoutEditor) {
        val c = host.content
        if (editor.rows.isEmpty()) {
            c.addView(title("布局为空"))
            c.addView(hint("这个键盘没有任何行。先加一行，再往行里加键；或恢复主题原始布局。"))
            c.addView(
                chipRow(
                    listOf(
                        "＋ 加一行" to { host.runOp { it.addRow(0, pinnedRows) } },
                        "恢复原始布局" to { host.confirmRestore() },
                    ),
                ),
            )
            return
        }

        // 键盘选择 + 间隙
        c.addView(plainRow("编辑键盘：" + host.keyboardLabel(host.keyboardName) + " ›") { host.pickKeyboard() })
        val curKb = host.draft.keyboardOverride ?: host.layoutBase()
        if (curKb != null) {
            c.addView(
                percentEditor("键盘高度（0 = 自动/主题默认）", curKb.keyboardHeight.toFloat(), 0f, 400f, zeroLabel = "自动", unit = "dp") { v ->
                    host.runOp { it.setKeyboardHeight(Math.round(v)) }
                },
            )
            c.addView(
                percentEditor("键盘水平间隙（0 = 跟随样式）", curKb.horizontalGap.toFloat(), 0f, 20f, zeroLabel = "0", unit = "dp") { v ->
                    host.runOp { it.setGap(true, Math.round(v)) }
                },
            )
            c.addView(
                percentEditor("键盘垂直间隙（0 = 跟随样式）", curKb.verticalGap.toFloat(), 0f, 20f, zeroLabel = "0", unit = "dp") { v ->
                    host.runOp { it.setGap(false, Math.round(v)) }
                },
            )
        }

        c.addView(
            chipRow(
                listOf(
                    "＋ 加一行" to { host.runOp { it.addRow(editor.rows.size, pinnedRows) } },
                    "统一字母键…" to { showUniformLetterDialog() },
                    "恢复原始布局" to { host.confirmRestore() },
                    "清空布局" to { host.confirmClear() },
                ),
            ),
        )

        layoutWarnings(editor).forEach { c.addView(warning(it)) }

        val selected = selection
        when {
            selected.size == 1 -> renderSinglePanel(editor, selected.first())
            selected.size > 1 -> renderBatchPanel(editor, selected)
            else -> c.addView(hint("在预览里单击键选中（可多选），长按拖动，拖到两键之间插入、拖到另一个键上交换。每行右边的「＋」在行尾加键。改完点右上角「应用」才生效。"))
        }

        // 行列表
        editor.rows.forEachIndexed { rowIndex, row ->
            c.addView(
                title(
                    "第 ${rowIndex + 1} 行 · ${row.keys.size} 个键 · " +
                        "行高 " + if (editor.isAutoHeight(row)) "自动" else host.fmt(editor.rowHeightPercent(row)) + "%",
                ),
            )
            if (row.keys.isEmpty()) {
                c.addView(hint("空行：引擎会跳过这一行，但行高仍然占位。"))
            } else {
                val chips = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(host.dp(12), host.dp(2), host.dp(12), host.dp(2))
                }
                row.keys.forEachIndexed { keyIndex, key ->
                    val path = KeyPath(host.keyboardName, rowIndex, keyIndex)
                    chips.addView(
                        chip(host.keyChipLabel(key), selection.contains(path)) {
                            host.applySelection(listOf(path))
                        },
                        chipParams(),
                    )
                }
                c.addView(scroll(chips))
            }
            c.addView(
                chipRow(
                    listOf(
                        "＋ 键" to { chooseAddPanel(rowIndex) },
                        "本行全选" to {
                            host.applySelection((0 until row.keys.size).map { KeyPath(host.keyboardName, rowIndex, it) })
                        },
                        "上方插行" to { host.runOp { it.addRow(rowIndex, pinnedRows) } },
                        "下方插行" to { host.runOp { it.addRow(rowIndex + 1, pinnedRows) } },
                        "均分本行" to { host.runOp { it.equalizeRow(rowIndex) } },
                        "删除行" to {
                            if (editor.rows.size <= 1) host.toast("至少保留一行；可以清空这一行的键") else host.runOp { it.removeRow(rowIndex, pinnedRows) }
                        },
                    ),
                ),
            )
            c.addView(rowHeightEditor(rowIndex, editor))
            c.addView(divider())
        }
    }

    // ---------------------------------------------------------------- 属性面板

    private fun renderSinglePanel(editor: LayoutEditor, path: KeyPath) {
        if (path.keyboard != host.keyboardName) return
        val row = editor.rows.getOrNull(path.row) ?: return
        val key = row.keys.getOrNull(path.column) ?: return
        val c = host.content
        c.addView(title("选中的键：第 ${path.row + 1} 行 · 第 ${path.column + 1} 键（${host.keyChipLabel(key)}）"))
        val fixedSum = editor.rowFixedPercent(row)
        c.addView(
            hint(
                "宽度：" + if (editor.isAutoWidth(key)) "自动均分" else host.fmt(editor.widthPercentOf(key)) + "%" +
                    "；本行已固定 " + host.fmt(fixedSum) + "%。同一行固定宽度合计超过 100% 时引擎会整键盘不绘制。" +
                    "高度为行高的百分比，100% = 占满整行。",
            ),
        )
        c.addView(
            percentEditor(
                "宽度",
                if (editor.isAutoWidth(key)) 0f else editor.widthPercentOf(key),
                1f,
                100f,
                zeroLabel = "自动",
            ) { pct ->
                host.runOp { it.setKeyWidth(path.row, path.column, if (pct <= 0.05f) 0f else pct) }
            },
        )
        c.addView(
            chipRow(
                listOf(
                    "自动宽度" to { host.runOp { it.setKeyWidth(path.row, path.column, 0f) } },
                    "左移" to {
                        if (path.column > 0) host.runOp { it.moveKeyInline(path.row, path.column, path.column - 1) }
                    },
                    "右移" to {
                        if (path.column < row.keys.size - 1) host.runOp { it.moveKeyInline(path.row, path.column, path.column + 1) }
                    },
                    "复制" to { host.runOp { it.duplicateKey(path.row, path.column) } },
                    "删除键" to { host.runOp { it.removeKey(path.row, path.column) } },
                ),
            ),
        )
        c.addView(
            percentEditor("高度", key.height, 10f, 100f, zeroLabel = "满行") { pct ->
                host.runOp { it.setKeyHeight(path.row, path.column, if (pct <= 0.05f) 0f else pct) }
            },
        )
        c.addView(chipRow(listOf("满行高度" to { host.runOp { it.setKeyHeight(path.row, path.column, 0f) } })))
        c.addView(host.keyTextRowFor(path, "label", "显示文字"))
        c.addView(host.keyTextRowFor(path, "ascii_label", "英文/上档文字"))
        c.addView(
            plainRow("长按动作：" + longClickOf(key).ifBlank { "继承" } + " ›") {
                editLongClick(path, longClickOf(key))
            },
        )
        c.addView(plainRow("更多属性（字号/颜色/上档…）›") { host.openKeyTabFor(path) })
        c.addView(divider())
    }

    private fun renderBatchPanel(editor: LayoutEditor, paths: LinkedHashSet<KeyPath>) {
        val c = host.content
        c.addView(title("已选 ${paths.size} 个键"))
        c.addView(hint("批次宽度只能在同一行内统一调整（引擎按行内权重分配）；高度是单键属性，跨行也可以统一。"))
        val sameRow = paths.map { it.row }.distinct().size == 1
        var width = 10f
        var height = 0f
        paths.firstOrNull()?.let { p ->
            editor.rows.getOrNull(p.row)?.keys?.getOrNull(p.column)?.let { k ->
                if (k.width > 0f) width = k.width * 100f
                height = k.height
            }
        }
        c.addView(
            percentEditor("统一宽度", width, 1f, 100f, zeroLabel = "自动", enabled = sameRow) { pct ->
                if (sameRow) host.runOp { it.batchSetWidth(paths, if (pct <= 0.05f) 0f else pct) }
            },
        )
        if (!sameRow) c.addView(hint("这些键不在同一行，宽度调整不可用；可分别选中同一行的键再调。"))
        c.addView(
            percentEditor("统一高度", height, 10f, 100f, zeroLabel = "满行") { pct ->
                host.runOp { it.batchSetHeight(paths, if (pct <= 0.05f) 0f else pct) }
            },
        )
        c.addView(
            chipRow(
                listOf(
                    "自动宽度" to { host.runOp { it.batchSetWidth(paths, 0f) } },
                    "满行高度" to { host.runOp { it.batchSetHeight(paths, 0f) } },
                    "批量删除" to { confirmBatchDelete(paths) },
                    "清空选择" to { host.clearSelection() },
                ),
            ),
        )
        c.addView(
            hint(
                if (sameRow) {
                    "宽度按行内权重分配，超过剩余空间会自动夹取；「自动宽度」= 全部均分。"
                } else {
                    "宽度已禁用；高度和删除仍可对全部已选键生效。"
                },
            ),
        )
        c.addView(divider())
    }

    private fun confirmBatchDelete(paths: Collection<KeyPath>) {
        AlertDialog.Builder(ctx)
            .setTitle("删除 ${paths.size} 个键")
            .setMessage("从布局里删掉这些键（可撤销）。")
            .setPositiveButton("删除") { _, _ -> host.runOp { it.batchDelete(paths) } }
            .setNegativeButton("取消", null)
            .show()
    }

    // ---------------------------------------------------------------- 单键字段

    private fun longClickOf(key: TextKey): String =
        runCatching { key.behaviors[KeyBehavior.LONG_CLICK] }.getOrNull().orEmpty()

    private fun editLongClick(path: KeyPath, current: String) {
        val input = EditText(ctx).apply {
            setText(current)
            hint = "留空 = 继承；例：Space / BackSpace / Escape / Shift_L"
            setTextColor(tokens.textPrimary)
            setHintTextColor(tokens.textSecondary)
            setPadding(host.dp(16), host.dp(8), host.dp(16), host.dp(8))
        }
        AlertDialog.Builder(ctx)
            .setTitle("长按动作（发送的 key 名）")
            .setView(input)
            .setPositiveButton("确定") { _, _ ->
                val text = input.text.toString().trim()
                if (text == current) return@setPositiveButton
                host.runOp { it.setKeyField(path.row, path.column, "long_click", if (text.isEmpty()) null else JsonPrimitive(text)) }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    // ---------------------------------------------------------------- 键库

    private data class Item(val id: String, val label: String, val click: String, val key: TextKey)

    private data class Group(val name: String, val items: List<Item>)

    /** 键库字母区当前是否以大写显示（只影响显示，click 输出不变）。 */
    private var paletteUpper = false

    /** 行右侧「＋ 键」/画布右缘「＋」：先选从键库挑，还是从原布局画布点选。 */
    fun chooseAddPanel(rowIndex: Int) {
        AlertDialog.Builder(ctx)
            .setTitle("添加键")
            .setItems(arrayOf("从键库选择", "从原布局点选")) { _, which ->
                if (which == 0) openPalette(rowIndex, null) else openOriginalPicker(rowIndex, null)
            }
            .show()
    }

    fun openPalette(rowIndex: Int, insertAt: Int?) {
        val editor = host.layoutEditor() ?: return
        val row = editor.rows.getOrNull(rowIndex) ?: return
        val groups = buildGroups()
        // 新键继承原布局同类型键的样式（颜色/边框/字号等），避免“裸键”脱离主题。
        val templates = paletteTemplates(row.keys)
        val picked = LinkedHashMap<String, Item>()
        val rowSize = row.keys.size
        val positions = (0..rowSize).map { if (it == rowSize) "行尾" else "第 ${it + 1} 键前" }
        var startIndex = (insertAt ?: rowSize).coerceIn(0, rowSize)
        var dialogRef: AlertDialog? = null
        var addButton: TextView? = null

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(tokens.card, 18f)
            setPadding(host.dp(14), host.dp(12), host.dp(14), host.dp(10))
        }
        val header = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(
            TextView(ctx).apply {
                text = "键库"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setTextColor(tokens.textPrimary)
                typeface = android.graphics.Typeface.DEFAULT_BOLD
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        val count = TextView(ctx).apply {
            text = "已选 0"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(tokens.accent)
            gravity = Gravity.END
        }
        header.addView(count)
        root.addView(header)

        // 插入位置
        val posRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        posRow.addView(
            TextView(ctx).apply {
                text = "插入位置"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(tokens.textSecondary)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        val posText = TextView(ctx).apply {
            text = "${positions[startIndex]} ▾"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(tokens.textPrimary)
            gravity = Gravity.CENTER
            setPadding(host.dp(12), host.dp(8), host.dp(12), host.dp(8))
            background = rounded(tokens.chip, 10f)
        }
        posText.setOnClickListener {
            AlertDialog.Builder(ctx)
                .setTitle("插入位置")
                .setSingleChoiceItems(positions.toTypedArray(), startIndex) { dialog, which ->
                    startIndex = which.coerceIn(0, rowSize)
                    posText.text = "${positions[startIndex]} ▾"
                    dialog.dismiss()
                }
                .show()
        }
        posRow.addView(posText, LinearLayout.LayoutParams(host.dp(150), ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(posRow)

        // 搜索
        val search = EditText(ctx).apply {
            hint = "搜索键名 / 动作"
            setHintTextColor(tokens.textSecondary)
            setTextColor(tokens.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setSingleLine()
            setPadding(host.dp(10), host.dp(6), host.dp(10), host.dp(6))
            background = rounded(tokens.chip, 10f)
        }
        root.addView(
            search,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = host.dp(8)
            },
        )

        val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(0, host.dp(4), 0, 0) }
        root.addView(
            ScrollView(ctx).apply { addView(list) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, host.dp(360)),
        )

        fun matches(item: Item, q: String): Boolean =
            q.isEmpty() || item.label.lowercase().contains(q) || item.click.lowercase().contains(q)

        fun refreshFooter() {
            count.text = "已选 ${picked.size}"
            addButton?.apply {
                text = "添加 ${picked.size}"
                isEnabled = picked.size > 0
                alpha = if (picked.size > 0) 1f else 0.45f
            }
        }

        var rebuild: () -> Unit = {}

        fun chipView(item: Item, display: String = item.label): View {
            val holder = FrameLayout(ctx)
            val tv = TextView(ctx).apply {
                text = display
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                gravity = Gravity.CENTER
                setPadding(host.dp(10), host.dp(6), host.dp(10), host.dp(6))
            }
            holder.addView(tv)
            val badge = TextView(ctx).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
                setTextColor(tokens.onPill)
                gravity = Gravity.CENTER
                background = rounded(tokens.accent, 8f)
                visibility = View.GONE
            }
            val badgeSize = host.dp(16)
            holder.addView(
                badge,
                FrameLayout.LayoutParams(badgeSize, badgeSize).apply { gravity = Gravity.TOP or Gravity.END },
            )
            val idx = picked.keys.indexOf(item.id)
            val on = idx >= 0
            tv.setTextColor(if (on) tokens.onPill else tokens.textPrimary)
            tv.background = GradientDrawable().apply {
                cornerRadius = host.dp(12).toFloat()
                setColor(if (on) tokens.accent else tokens.chip)
                if (!on) setStroke(host.dp(1), tokens.divider)
            }
            if (on) {
                badge.text = (idx + 1).toString()
                badge.visibility = View.VISIBLE
            }
            holder.setOnClickListener {
                if (picked.containsKey(item.id)) picked.remove(item.id) else picked[item.id] = item
                rebuild()
            }
            return holder
        }

        val rebuildFn: () -> Unit = {
            list.removeAllViews()
            val q = search.text.toString().trim().lowercase()
            groups.forEach { group ->
                val visible = group.items.filter { matches(it, q) }
                if (visible.isEmpty()) return@forEach
                list.addView(
                    TextView(ctx).apply {
                        text = group.name
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        setTextColor(tokens.textSecondary)
                        setPadding(0, host.dp(8), 0, host.dp(2))
                    },
                )
                if (group.name == "字母" && q.isEmpty()) {
                    val case = TextView(ctx).apply {
                        text = if (paletteUpper) "Aa 大写（点击切小写）" else "Aa 小写（点击切大写）"
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        setTextColor(if (paletteUpper) tokens.onPill else tokens.textSecondary)
                        gravity = Gravity.CENTER
                        setPadding(host.dp(8), host.dp(3), host.dp(8), host.dp(3))
                        background = rounded(if (paletteUpper) tokens.accent else tokens.chip, 8f)
                        setOnClickListener {
                            paletteUpper = !paletteUpper
                            rebuild()
                        }
                    }
                    list.addView(
                        case,
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply { bottomMargin = host.dp(3) },
                    )
                    // 字母固定按 QWERTY 三行居中；大小写只影响显示，click 仍是原字符
                    listOf("qwertyuiop", "asdfghjkl", "zxcvbnm").forEach { chars ->
                        val line = LinearLayout(ctx).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER
                        }
                        chars.forEach { ch ->
                            val item = group.items.firstOrNull { it.click == ch.toString() }
                            if (item != null) {
                                val display = if (paletteUpper) ch.uppercase() else ch.toString()
                                line.addView(
                                    chipView(item, display),
                                    LinearLayout.LayoutParams(host.dp(30), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                                        marginStart = host.dp(2)
                                        marginEnd = host.dp(2)
                                        bottomMargin = host.dp(3)
                                    },
                                )
                            }
                        }
                        list.addView(
                            line,
                            LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                            ),
                        )
                    }
                } else {
                    visible.chunked(5).forEach { rowItems ->
                        val line = LinearLayout(ctx).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER
                        }
                        rowItems.forEach { item ->
                            line.addView(
                                chipView(item),
                                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                                    marginEnd = host.dp(4)
                                    bottomMargin = host.dp(4)
                                },
                            )
                        }
                        repeat(5 - rowItems.size) {
                            line.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
                        }
                        list.addView(
                            line,
                            LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                            ),
                        )
                    }
                }
            }
            refreshFooter()
        }
        rebuild = rebuildFn

        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = rebuild()
        })

        val footer = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, host.dp(8), 0, 0)
        }
        fun action(text: String, onClick: () -> Unit): TextView = TextView(ctx).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(tokens.accent)
            setPadding(host.dp(8), host.dp(8), host.dp(8), host.dp(8))
            setOnClickListener { onClick() }
        }
        footer.addView(
            action("全选") {
                val q = search.text.toString().trim().lowercase()
                groups.flatMap { it.items }.filter { matches(it, q) }.forEach { item ->
                    if (!picked.containsKey(item.id)) picked[item.id] = item
                }
                rebuild()
            },
        )
        footer.addView(action("清空") { picked.clear(); rebuild() })
        footer.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
        footer.addView(action("取消") { dialogRef?.dismiss() })
        val add = TextView(ctx).apply {
            text = "添加 0"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(tokens.onPill)
            gravity = Gravity.CENTER
            setPadding(host.dp(14), host.dp(8), host.dp(14), host.dp(8))
            background = rounded(tokens.accent, 12f)
            isEnabled = false
            alpha = 0.45f
            setOnClickListener {
                if (picked.isEmpty()) return@setOnClickListener
                val at = startIndex.coerceIn(0, rowSize)
                host.runOp { ops ->
                    ops.addKeys(rowIndex, at, picked.values.map { stylePaletteKey(it.key, templates).copy(width = 0f) })
                }
                dialogRef?.dismiss()
            }
        }
        addButton = add
        footer.addView(
            add,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = host.dp(6)
            },
        )
        root.addView(footer)

        rebuild()

        val dialog = AlertDialog.Builder(ctx).setView(root).create()
        dialogRef = dialog
        dialog.setOnShowListener {
            dialog.window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                setLayout(
                    (ctx.resources.displayMetrics.widthPixels * 0.94f).toInt(),
                    WindowManager.LayoutParams.WRAP_CONTENT,
                )
                addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setDimAmount(0.5f)
            }
        }
        dialog.show()
    }

    private fun buildGroups(): List<Group> {
        fun simple(label: String, key: TextKey, click: String = key.click) = Item("k:$label:$click", label, click, key)
        val letters = ('a'..'z').map { simple(it.toString(), LayoutEditor.simpleKey(it.toString())) }
        val digits = "1234567890".map { simple(it.toString(), LayoutEditor.simpleKey(it.toString())) }
        val symbols = listOf(
            "," to ",", "." to ".", "?" to "?", "!" to "!", "-" to "-", "/" to "/",
            ":" to ":", ";" to ";", "'" to "'", "\"" to "\"", "(" to "(", ")" to ")",
            "[" to "[", "]" to "]", "{" to "{", "}" to "}", "@" to "@", "#" to "#",
            "$" to "$", "%" to "%", "&" to "&", "*" to "*", "+" to "+", "=" to "=",
            "_" to "_", "|" to "|", "~" to "~", "`" to "`", "\\" to "\\", "<" to "<", ">" to ">",
        ).map { (label, click) -> simple(label, LayoutEditor.simpleKey(click), click) }
        val funcs = listOf(
            "空格" to "space", "退格" to "BackSpace", "回车" to "Return",
            "Shift" to "Shift_L", "Ctrl" to "Control_L", "Esc" to "Escape",
            "Tab" to "Tab", "大写" to "Caps_Lock", "Del" to "Delete",
            "←" to "Left", "→" to "Right", "↑" to "Up", "↓" to "Down",
        ).map { (label, click) -> simple(label, LayoutEditor.simpleKey(click, label), click) }
        val spacer = Item("spacer", "空白", "", LayoutEditor.simpleKey("").copy(spacer = true))
        return listOf(
            Group("字母", letters),
            Group("数字", digits),
            Group("符号", symbols),
            Group("功能键", funcs),
            Group("空白", listOf(spacer)),
            Group("本主题其它键盘", collectOtherKeys()),
        )
    }

    private fun collectOtherKeys(): List<Item> {
        val out = LinkedHashMap<String, Item>()
        ThemeManager.keyboardNames.forEach { name ->
            if (name == host.keyboardName) return@forEach
            val kb = runCatching { ThemeManager.getKeyboard(name) }.getOrNull() ?: return@forEach
            kb.rows.forEach { row ->
                row.keys.forEach { k ->
                    if (k.spacer || k.dynamic.isNotBlank() || k.click.isBlank()) return@forEach
                    if (!out.containsKey(k.click)) {
                        out[k.click] = Item("other:${k.click}", labelOf(k), k.click, k.copy(width = 0f))
                    }
                }
            }
        }
        return out.values.take(60).toList()
    }

    private fun labelOf(k: TextKey): String = when {
        k.spacer -> "空白"
        k.label.isNotEmpty() -> k.label.joinToString("") { it.text }.ifBlank { k.click }
        k.click.isNotBlank() -> k.click
        else -> "?"
    }

    /**
     * 键库新键的样式模板：从当前键盘的**主题原始布局**里按类型取第一个同类型键，
     * 取不到时用目标行现有键兜底。只借视觉字段，动作/标签仍用键库项自己的。
     */
    private fun paletteTemplates(rowKeys: List<TextKey>): Map<String, TextKey> {
        val pool = ArrayList<TextKey>()
        val original = host.originalKeyboard(host.keyboardName) ?: host.layoutBase()
        original?.rows?.forEach { row -> row.keys.forEach { if (!it.spacer) pool.add(it) } }
        rowKeys.forEach { if (!it.spacer) pool.add(it) }
        fun pick(pred: (TextKey) -> Boolean): TextKey? = pool.firstOrNull(pred)
        val templates = LinkedHashMap<String, TextKey>()
        pick { it.click.length == 1 && it.click[0].isLetter() }?.let { templates["letter"] = it }
        pick { it.click.length == 1 && it.click[0].isDigit() }?.let { templates["digit"] = it }
        pick { it.click.length == 1 && !it.click[0].isLetterOrDigit() }?.let { templates["symbol"] = it }
        pick { it.click.equals("space", ignoreCase = true) }?.let { templates["space"] = it }
        pick { it.click.length > 1 && !it.click.equals("space", ignoreCase = true) }
            ?.let { templates["function"] = it }
        return templates
    }

    private fun paletteKindOf(click: String): String = when {
        click.length == 1 && click[0].isLetter() -> "letter"
        click.length == 1 && click[0].isDigit() -> "digit"
        click.length == 1 -> "symbol"
        click.equals("space", ignoreCase = true) -> "space"
        else -> "function"
    }

    /**
     * 给键库里的裸键套上主题同类型键的配色/边框/字号等视觉字段。
     * 自带样式的键（“本主题其它键盘”分组）原样保留。
     */
    private fun stylePaletteKey(src: TextKey, templates: Map<String, TextKey>): TextKey {
        if (src.spacer) return src
        if (src.keyBackColor.isNotBlank() || src.keyTextColor.isNotBlank()) return src
        val t = templates[paletteKindOf(src.click)] ?: templates["function"] ?: return src
        return t.copy(
            width = src.width,
            height = src.height,
            label = src.label,
            asciiLabel = src.asciiLabel,
            labelSymbol = src.labelSymbol,
            hint = src.hint,
            click = src.click,
            popup = src.popup,
            dynamic = src.dynamic,
            behaviors = src.behaviors,
        )
    }

    // ---------------------------------------------------------------- 精确尺寸 / 校验 / 原布局

    private fun fmtPct(v: Float): String =
        if (kotlin.math.abs(v - Math.round(v)) < 0.05f) Math.round(v).toString() else String.format("%.1f", v)

    private fun hideIme(v: View) {
        val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager ?: return
        imm.hideSoftInputFromWindow(v.windowToken, 0)
    }

    /**
     * 百分比编辑器：滑条 + 数字框双向同步。0（数字框留空且 [zeroLabel] 非空）= 自动。
     * 滑条松手、数字框失焦/回车时各提交一次；值没变时 LayoutOps 返回 false，不会多记撤销。
     */
    private fun percentEditor(
        name: String,
        initial: Float,
        min: Float,
        max: Float,
        zeroLabel: String? = null,
        enabled: Boolean = true,
        unit: String = "%",
        prefix: View? = null,
        onChange: (Float) -> Unit,
    ): View {
        val wrap = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(host.dp(16), host.dp(2), host.dp(16), host.dp(2))
        }
        val head = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(
            TextView(ctx).apply {
                text = name
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(tokens.textPrimary)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        if (prefix != null) {
            head.addView(
                prefix,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { marginEnd = host.dp(6) },
            )
        }
        val edit = EditText(ctx).apply {
            setText(if (initial <= 0f) "" else fmtPct(initial))
            hint = zeroLabel.orEmpty()
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            imeOptions = EditorInfo.IME_ACTION_DONE
            setSingleLine(true)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(tokens.textPrimary)
            setHintTextColor(tokens.textSecondary)
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            background = rounded(tokens.chip, 8f)
            setPadding(host.dp(8), host.dp(4), host.dp(8), host.dp(4))
            isEnabled = enabled
        }
        head.addView(
            edit,
            LinearLayout.LayoutParams(host.dp(62), host.dp(34)).apply { marginEnd = host.dp(4) },
        )
        head.addView(
            TextView(ctx).apply {
                text = unit
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(tokens.textSecondary)
            },
        )
        wrap.addView(head)

        val steps = ((max - min) * 10f).toInt().coerceAtLeast(1)
        val bar = SeekBar(ctx).apply {
            this.max = steps
            progress = (((initial.coerceIn(min, max) - min) * 10f).toInt()).coerceIn(0, steps)
            isEnabled = enabled
        }
        var value = initial.coerceIn(min, max)
        var applying = false

        fun commit(v: Float) {
            if (!enabled) return
            onChange(v)
        }

        fun pushFromEdit() {
            if (applying) return
            val text = edit.text.toString().trim()
            if (text.isEmpty()) {
                if (zeroLabel != null) {
                    value = 0f
                    bar.progress = 0
                    commit(0f)
                }
                return
            }
            val v = text.toFloatOrNull() ?: return
            val c = v.coerceIn(min, max)
            value = c
            applying = true
            edit.setText(fmtPct(c))
            edit.setSelection(edit.length())
            bar.progress = (((c - min) * 10f).toInt()).coerceIn(0, steps)
            applying = false
            commit(c)
        }

        bar.setOnSeekBarChangeListener(
            object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(b: SeekBar, progress: Int, fromUser: Boolean) {
                    if (!fromUser || applying) return
                    value = min + progress / 10f
                    edit.setText(fmtPct(value))
                    edit.setSelection(edit.length())
                }

                override fun onStartTrackingTouch(b: SeekBar) = Unit

                override fun onStopTrackingTouch(b: SeekBar) = commit(value)
            },
        )
        edit.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                pushFromEdit()
                hideIme(edit)
                true
            } else {
                false
            }
        }
        edit.setOnFocusChangeListener { _, hasFocus -> if (!hasFocus) pushFromEdit() }
        wrap.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, host.dp(26)))
        return wrap
    }

    private fun rowHeightEditor(rowIndex: Int, editor: LayoutEditor): View {
        val row = editor.rows.getOrNull(rowIndex) ?: return View(ctx)
        val auto = rowIndex !in pinnedRows
        val cur = editor.rowHeightPercent(row).coerceAtLeast(1f)
        val wrap = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        wrap.addView(
            percentEditor(
                "行高（整键盘占比）",
                cur,
                1f,
                100f,
                zeroLabel = null,
                prefix = toggleChip("自动", auto) {
                    pinnedRows.remove(rowIndex)
                    host.runOp { it.setRowAuto(rowIndex, pinnedRows) }
                },
            ) { pct ->
                val applied = clampRowPercent(rowIndex, pct)
                pinnedRows.add(rowIndex)
                host.runOp { it.setRowHeightPercent(rowIndex, applied, pinnedRows) }
            },
        )
        return wrap
    }

    /** 手动行高上限 = 100% − 其它固定行之和；超出时提示并压到上限。 */
    private fun clampRowPercent(rowIndex: Int, pct: Float): Float {
        val weights = host.rowWeights()
        val fixedSum = pinnedRows
            .filter { it != rowIndex }
            .sumOf { (weights.getOrNull(it) ?: 0f).toDouble() }
            .toFloat()
        val maxPct = ((1f - fixedSum) * 100f).coerceIn(0f, 100f)
        if (pct > maxPct + 0.05f) {
            host.toast("总比例已超过 100%，本行最多调到 ${host.fmt(maxPct)}%")
            return maxPct
        }
        return pct
    }

    private fun toggleChip(text: String, selected: Boolean, onClick: () -> Unit): TextView =
        TextView(ctx).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(if (selected) tokens.onPill else tokens.textSecondary)
            gravity = Gravity.CENTER
            setPadding(host.dp(8), host.dp(4), host.dp(8), host.dp(4))
            background = rounded(if (selected) tokens.accent else tokens.chip, 8f)
            setOnClickListener { onClick() }
        }

    private fun layoutWarnings(editor: LayoutEditor): List<String> {
        val out = ArrayList<String>()
        editor.rows.forEachIndexed { index, row ->
            if (row.keys.isEmpty()) {
                out.add("第 ${index + 1} 行是空行：引擎跳过，但行高仍占位。")
                return@forEachIndexed
            }
            val fixed = row.keys.filter { it.width > 0f }.sumOf { it.width * 100.0 }
            if (fixed > 100.001) {
                out.add("第 ${index + 1} 行固定宽度合计 " + host.fmt(fixed.toFloat()) + "% > 100%，引擎会整键盘不绘制。")
            }
        }
        val heights = editor.rows.indices.filter { !editor.isAutoHeight(editor.rows[it]) }
            .sumOf { editor.rowHeightPercent(editor.rows[it]).toDouble() }
        if (heights > 100.001) {
            out.add("所有行固定高度合计 " + host.fmt(heights.toFloat()) + "% > 100%，键盘可能不显示。")
        }
        return out
    }

    private fun warning(text: String): TextView = TextView(ctx).apply {
        this.text = "⚠ " + text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        setTextColor(tokens.warning)
        setPadding(host.dp(16), host.dp(4), host.dp(16), host.dp(4))
    }

    private fun showUniformLetterDialog() {
        val wrap = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(host.dp(20), host.dp(8), host.dp(20), host.dp(4))
        }
        wrap.addView(
            TextView(ctx).apply {
                text = "字母键统一宽度并整行居中：每行字母键总宽 = 行宽 × 比例，引擎会自动把整行居中；数字/功能键吃掉剩余空间。"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(tokens.textSecondary)
                setPadding(0, 0, 0, host.dp(6))
            },
        )
        var ratio = 94f
        val label = TextView(ctx).apply {
            text = "字母键行宽：94%"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(tokens.textPrimary)
        }
        val bar = SeekBar(ctx).apply {
            max = 55
            progress = 44 // 50%..105% 中取 94%
        }
        bar.setOnSeekBarChangeListener(
            object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(b: SeekBar, progress: Int, fromUser: Boolean) {
                    ratio = 50f + progress
                    label.text = "字母键行宽：" + Math.round(ratio) + "%"
                }

                override fun onStartTrackingTouch(b: SeekBar) = Unit

                override fun onStopTrackingTouch(b: SeekBar) = Unit
            },
        )
        val check = CheckBox(ctx).apply {
            text = "同时缩小功能键（Shift / 回车 / 删除等）"
            isChecked = true
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(tokens.textPrimary)
        }
        wrap.addView(label)
        wrap.addView(bar)
        wrap.addView(check)
        AlertDialog.Builder(ctx)
            .setTitle("统一字母键大小")
            .setView(wrap)
            .setPositiveButton("应用") { _, _ ->
                host.runOp { it.uniformLetterKeys(ratio / 100f, check.isChecked) }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /**
     * 从原布局点选键：只读渲染主题原始 [TextKeyboard]，点键切换选中（右上角显示序号），
     * 按点选顺序插入。添加时整份 JSON 深拷贝，保留颜色/字号/长按/上档等全部属性。
     */
    private fun openOriginalPicker(rowIndex: Int, insertAt: Int?) {
        val rowSize = host.layoutEditor()?.rows?.getOrNull(rowIndex)?.keys?.size ?: 0
        val names = host.keyboardNames().ifEmpty { listOf(host.keyboardName) }
        var keyword = if (host.keyboardName in names) host.keyboardName else names.first()
        var keyboard = host.originalKeyboard(keyword)
        if (keyboard == null) {
            host.toast("没有找到「${host.keyboardLabel(keyword)}」的原始布局，无法从这里取键")
        }
        val picked = LinkedHashMap<KeyPath, TextKey>()

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(host.dp(12), host.dp(6), host.dp(12), host.dp(4))
            setBackgroundColor(tokens.background)
        }
        val kbRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        kbRow.addView(
            TextView(ctx).apply {
                text = "来源键盘"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(tokens.textSecondary)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        val kbSpinner = Spinner(ctx).apply {
            adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_item, names.map { host.keyboardLabel(it) }).apply {
                setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
            setSelection(names.indexOf(keyword).coerceAtLeast(0))
        }
        kbRow.addView(kbSpinner, LinearLayout.LayoutParams(host.dp(190), ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(kbRow)

        val preview = ThemePreviewView(ctx).apply {
            layoutMode = true
            mode = ThemePreviewView.Mode.FIT
            setDraft(host.draft)
            if (keyboard != null) setPickerKeyboard(keyword, keyboard)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, host.dp(300))
        }
        root.addView(preview)

        val chips = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val chipsScroll = HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            addView(chips)
        }
        root.addView(chipsScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        fun refreshChips() {
            chips.removeAllViews()
            if (picked.isEmpty()) {
                chips.addView(
                    TextView(ctx).apply {
                        text = "点原布局里的键选择，可多选；按点选顺序插入。"
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        setTextColor(tokens.textSecondary)
                        setPadding(host.dp(4), host.dp(4), host.dp(4), host.dp(4))
                    },
                )
            } else {
                picked.entries.forEachIndexed { index, (_, key) ->
                    chips.addView(
                        chip("${index + 1} ${host.keyChipLabel(key)}", true) {},
                        chipParams(),
                    )
                }
            }
            preview.pickerBadges = picked.keys.mapIndexed { index, path -> path to index + 1 }.toMap()
        }

        preview.onLayoutKeyTapped = { path ->
            val key = keyboard?.rows?.getOrNull(path.row)?.keys?.getOrNull(path.column)
            if (key == null || key.spacer) {
                host.toast("这个位置是空白")
            } else if (picked.remove(path) == null) {
                picked[path] = key
            }
            refreshChips()
        }
        refreshChips()

        val posRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, host.dp(4), 0, 0)
        }
        posRow.addView(
            TextView(ctx).apply {
                text = "插入到"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(tokens.textSecondary)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        val entries = (0..rowSize).map { if (it == rowSize) "行尾" else "第 ${it + 1} 键前" }
        val posSpinner = Spinner(ctx).apply {
            adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_item, entries).apply {
                setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
            setSelection((insertAt ?: rowSize).coerceIn(0, rowSize))
        }
        posRow.addView(posSpinner, LinearLayout.LayoutParams(host.dp(150), ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(posRow)

        val keepWidth = CheckBox(ctx).apply {
            text = "保留原键宽度（默认不保留，按当前行权重均分）"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(tokens.textPrimary)
        }
        root.addView(keepWidth)

        kbSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                keyword = names[position]
                keyboard = host.originalKeyboard(keyword)
                picked.clear()
                val kb = keyboard
                if (kb != null) {
                    preview.setPickerKeyboard(keyword, kb)
                } else {
                    host.toast("「${host.keyboardLabel(keyword)}」没有原始布局可读")
                }
                refreshChips()
            }

            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
        }

        val dialog = AlertDialog.Builder(ctx)
            .setTitle("从原布局取键（可多选）")
            .setView(root)
            .setNegativeButton("取消", null)
            .setPositiveButton("添加", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (picked.isEmpty()) {
                    host.toast("先点选要添加的键")
                    return@setOnClickListener
                }
                val keys = picked.values.map { k -> if (keepWidth.isChecked) k else k.copy(width = 0f) }
                host.runOp { it.addKeys(rowIndex, posSpinner.selectedItemPosition, keys) }
                dialog.dismiss()
            }
        }
        dialog.show()
        dialog.window?.setLayout(
            (ctx.resources.displayMetrics.widthPixels * 0.96f).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
        )
    }

    // ---------------------------------------------------------------- 小控件

    private fun title(text: String): TextView = TextView(ctx).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setTextColor(tokens.accent)
        typeface = android.graphics.Typeface.DEFAULT_BOLD
        setPadding(host.dp(16), host.dp(12), host.dp(16), host.dp(2))
    }

    private fun hint(text: String): TextView = TextView(ctx).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        setTextColor(tokens.textSecondary)
        setPadding(host.dp(16), 0, host.dp(16), host.dp(6))
    }

    private fun chip(text: String, on: Boolean, onClick: () -> Unit): TextView = TextView(ctx).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        setTextColor(if (on) tokens.onPill else tokens.textPrimary)
        background = GradientDrawable().apply {
            cornerRadius = host.dp(13).toFloat()
            setColor(if (on) tokens.accent else tokens.chip)
            if (!on) setStroke(host.dp(1), tokens.divider)
        }
        gravity = Gravity.CENTER
        setPadding(host.dp(11), host.dp(5), host.dp(11), host.dp(5))
        setOnClickListener { onClick() }
    }

    private fun chipParams(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = host.dp(6)
            bottomMargin = host.dp(2)
        }

    private fun chipRow(items: List<Pair<String, () -> Unit>>): View {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(host.dp(12), host.dp(4), host.dp(12), host.dp(4))
        }
        items.forEach { (text, action) -> row.addView(chip(text, false, action), chipParams()) }
        return scroll(row)
    }

    private fun scroll(inner: View): HorizontalScrollView = HorizontalScrollView(ctx).apply {
        isHorizontalScrollBarEnabled = false
        addView(inner)
    }

    private fun plainRow(text: String, onClick: () -> Unit): View {
        val line = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(host.dp(16), 0, host.dp(16), 0)
            minimumHeight = host.dp(46)
        }
        line.addView(
            TextView(ctx).apply {
                this.text = text
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(tokens.accent)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        line.setOnClickListener { onClick() }
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(line, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(divider())
        }
    }

    private fun divider(): View = View(ctx).apply {
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, host.dp(1)).apply {
            marginStart = host.dp(16)
            marginEnd = host.dp(16)
        }
        setBackgroundColor(tokens.divider)
    }

    private fun rounded(color: Int, radiusDp: Float): GradientDrawable = GradientDrawable().apply {
        cornerRadius = host.dp(radiusDp.toInt()).toFloat()
        setColor(color)
    }
}
