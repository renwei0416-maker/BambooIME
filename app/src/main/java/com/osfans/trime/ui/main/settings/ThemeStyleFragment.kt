/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main.settings

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.Fragment
import com.osfans.trime.R
import com.osfans.trime.BuildConfig
import com.osfans.trime.data.prefs.ThemeStylePrefs
import com.osfans.trime.data.theme.BambooThemeOverrides
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.content.Context
import com.osfans.trime.ime.keyboard.KeyboardWindow
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.data.theme.ThemeManager
import com.osfans.trime.actions.bamboo.BambooTokens
import com.osfans.trime.ime.keyboard.KeyBehavior
import com.osfans.trime.data.theme.ThemeResourceResolver
import com.osfans.trime.data.theme.model.LabelSpecParser
import com.osfans.trime.data.theme.model.TextKeyboard.TextKey
import com.osfans.trime.data.theme.model.TextKeyboard
import com.osfans.trime.data.theme.model.ColorScheme
import com.osfans.trime.data.theme.model.GeneralStyle
import com.osfans.trime.ui.settings.theme.ColorPickerDialog
import com.osfans.trime.ui.settings.theme.ThemeDraft
import com.osfans.trime.ui.settings.theme.KeyPath
import com.osfans.trime.ui.settings.theme.ThemePreviewView
import com.osfans.trime.ui.settings.theme.LayoutEditor
import com.osfans.trime.ui.settings.theme.LayoutCanvasOverlay
import com.osfans.trime.ui.settings.theme.LayoutOps
import com.osfans.trime.ui.settings.theme.LayoutHistory
import com.osfans.trime.ui.settings.theme.EditorKeyBounds
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.ArrayDeque

/**
 * 主题样式编辑器。
 *
 * 布局是「固定预览 + 可横滑分类页签 + 独立滚动内容区」，不再用 PreferenceFragmentCompat：
 * 那个方案把预览和设置项塞进同一个 RecyclerView，改下面的值时预览会滚出屏幕。
 *
 * 所有改动只写进草稿（[style] / [schemes]），点「应用」才落盘成覆盖层 JSON 并重载主题。
 */
class ThemeStyleFragment : Fragment() {

    private val bgColor = 0xFF15171C.toInt()
    private val textColor = 0xFFE3E6EB.toInt()
    private val subColor = 0xFF8A8F98.toInt()
    private val accentColor = 0xFFE8C87A.toInt()
    private val dividerColor = 0x1FFFFFFF

    /** 「动作」页要展示的六个动作，顺序按用户习惯：单击在最前。 */
    private val ACTIONS = listOf(
        KeyBehavior.CLICK to "单击",
        KeyBehavior.LONG_CLICK to "长按",
        KeyBehavior.SWIPE_UP to "上滑",
        KeyBehavior.SWIPE_DOWN to "下滑",
        KeyBehavior.SWIPE_LEFT to "左滑",
        KeyBehavior.SWIPE_RIGHT to "右滑",
    )

    private lateinit var previewBox: FrameLayout
    private lateinit var preview: ThemePreviewView
    private lateinit var layoutOverlay: LayoutCanvasOverlay
    private lateinit var chipsRow: LinearLayout
    private var titleView: TextView? = null
    private var modeChip: TextView? = null

    /** 下拉覆盖层的宿主（createView 里把整页包了一层 FrameLayout）。 */
    private var overlayHost: FrameLayout? = null
    private var pressedDemo = false
    private val expandedColorGroups = linkedSetOf("基础")
    private lateinit var tabsRow: LinearLayout
    private lateinit var content: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var applyBtn: TextView
    private lateinit var undoBtn: TextView

    private var themeId: String = ""
    private lateinit var style: GeneralStyle
    private var schemes: MutableList<ColorScheme> = mutableListOf()
    private var schemeId: String = ""
    private var keyboardName: String = "default"
    private var tab: Int = 0
    private lateinit var draft: ThemeDraft
    private var selectedKey: KeyPath? = null

    /** 布局页多选（P2）：画布、行卡、属性面板共用。 */
    private val layoutSelection = LinkedHashSet<KeyPath>()

    /** 画布无障碍朗读用：键路径 → 显示文字，渲染布局页时重建。 */
    private var layoutLabels: Map<KeyPath, String> = emptyMap()

    /** 预览区左侧的行数控制（+ / 数字 / −），只在布局页签显示。 */
    private var rowStepper: View? = null
    private var rowCountValue: TextView? = null
    private var rowUndoView: View? = null
    private var rowRedoView: View? = null

    /** 从「按键」页跳到「配色」页时要高亮的色键；渲染一次后清空。 */
    private var highlightColorKey: String? = null

    /** 配色页「详细」模式：每行多显示生效值、来源与引用键数。 */
    private var showColorSource = false
    private var dirty = false
    private var lastY = 0f

    /** true = 预览框高度跟随内容自动调整；用户拖过手柄或双击后就进入手动/恢复自动。 */
    private var previewAutoHeight = true
    private val undoStack = ArrayDeque<Snapshot>()

    private var exportJsonContent: String = ""
    private val exportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            val ok = writeToUri(uri, exportJsonContent)
            toast(if (ok) "已导出补丁" else "导出失败")
        }
    }

    /** 导入补丁：选文件后走 [applyPatchFrom]。 */
    private val importLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) applyPatchFrom(uri)
    }

    private data class Snapshot(
        val style: GeneralStyle,
        val schemes: List<ColorScheme>,
        val patches: Map<KeyPath, Map<String, kotlinx.serialization.json.JsonElement?>>,
        val overrides: Map<String, TextKeyboard> = emptyMap(),
    )

    /**
     * 页签顺序：键盘、布局、配色、按键靠前，其余在后。
     * 序号一律走 [Tabs] 常量，禁止再写裸数字——否则挪页签必错位。
     */
    private val tabs = listOf(
        "键盘", "布局", "配色", "按键", "动作", "候选栏", "预编辑", "气泡", "工具栏", "液态键盘", "高级",
    )

    private object Tabs {
        const val KEYBOARD = 0
        const val LAYOUT = 1
        const val COLORS = 2
        const val KEY = 3
        const val ACTIONS = 4
        const val CANDIDATE = 5
        const val PREEDIT = 6
        const val POPUP = 7
        const val TOOLBAR = 8
        const val LIQUID = 9
    }

    private companion object {
        const val OVERLAY_TAG = "theme_style_picker_overlay"
        const val SCOPE_ROW = 0
        const val SCOPE_LETTERS = 1
        const val SCOPE_FUNCS = 2
        const val SCOPE_ALL = 3
    }

    private val keyboardLabels = mapOf(
        "default" to "26键",
        "wanxiang_18key" to "18键",
        "wanxiang_14key" to "14键",
        "wanxiang_t9" to "9键",
        "wanxiang_pro" to "Pro",
        "xiaohe" to "小鹤",
        "qijian" to "七键",
        "wanxiang_english" to "英文",
        "number" to "数字",
        "editor" to "编辑",
        "calculator" to "计算",
        "settings" to "设置",
    )

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        val root = inflater.inflate(R.layout.fragment_bamboo_theme_style, container, false)
        // 包一层 FrameLayout：下拉覆盖层（遮罩+列表）要能盖在整页之上
        val host = FrameLayout(inflater.context)
        host.addView(
            root,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        overlayHost = host
        return host
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        view.setBackgroundColor(bgColor)

        previewBox = view.findViewById(R.id.theme_style_preview_box)
        preview = view.findViewById(R.id.theme_style_preview)
        chipsRow = view.findViewById(R.id.theme_style_chips)
        titleView = view.findViewById(R.id.theme_style_title)
        tabsRow = view.findViewById(R.id.theme_style_tabs)
        content = view.findViewById(R.id.theme_style_content)
        scroll = view.findViewById(R.id.theme_style_scroll)
        applyBtn = view.findViewById(R.id.theme_style_apply)
        undoBtn = view.findViewById(R.id.theme_style_undo)
        modeChip = view.findViewById(R.id.theme_style_mode)
        view.findViewById<TextView>(R.id.theme_style_test)?.setOnClickListener {
            showInputTestDialog()
        }

        view.findViewById<View>(R.id.theme_style_back)?.setOnClickListener {
            requireActivity().onBackPressedDispatcher.onBackPressed()
        }

        loadState()
        setupPreviewBox(view)
        setupActions(view)
        setupTabs()
        rebuildChips()
        renderTab(Tabs.KEYBOARD, keepScroll = false)
        refreshPreview()
    }

    override fun onResume() {
        super.onResume()
        applyEditingChrome(hidden = true)
    }

    override fun onPause() {
        applyEditingChrome(hidden = false)
        super.onPause()
    }

    /**
     * 主题编辑页全屏：隐藏 Activity 顶栏和状态栏，把整页高度让给预览；
     * 页面里只保留「主题名」行最左侧的返回箭头。离开本页时在 [onPause] 恢复。
     */
    private fun applyEditingChrome(hidden: Boolean) {
        val act = activity ?: return
        act.findViewById<View>(R.id.mainToolbar)?.visibility = if (hidden) View.GONE else View.VISIBLE
        val window = act.window ?: return
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        if (hidden) {
            controller.hide(WindowInsetsCompat.Type.statusBars())
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } else {
            controller.show(WindowInsetsCompat.Type.statusBars())
        }
    }

    private fun loadState() {
        // 主题 id 只有 ThemePrefs 知道（Theme 对象里没有 id 字段）；配色不匹配的问题已在预览侧用「传 scheme 对象」修掉
        themeId = runCatching { ThemeManager.prefs.selectedTheme.getValue() }.getOrDefault("catppuccin")
        val active = ThemeManager.activeTheme
        style = active.generalStyle
        schemes = active.colorSchemes.toMutableList()
        schemeId = schemes.firstOrNull()?.id ?: "default"
        keyboardName = pickDefaultKeyboard()
        draft = ThemeDraft(themeId, style, schemes, schemeId, keyboardName)
        layoutHistory = LayoutHistory(draft, keyboardName)
        selectedKey = null
        layoutSelection.clear()
        undoStack.clear()
        dirty = false
    }

    private fun pickDefaultKeyboard(): String {
        val names = ThemeManager.keyboardNames
        for (candidate in listOf("default", "wanxiang_18key", "wanxiang_t9")) {
            if (names.contains(candidate)) return candidate
        }
        return names.firstOrNull() ?: "default"
    }

    // ---------------------------------------------------------------- 预览区

    @SuppressLint("ClickableViewAccessibility")
    private fun setupPreviewBox(root: View) {
        val saved = ThemeStylePrefs.previewHeight
        applyPreviewHeight(saved)
        preview.mode = if (ThemeStylePrefs.previewMode == 1) {
            ThemePreviewView.Mode.CROP
        } else {
            ThemePreviewView.Mode.FIT
        }

        preview.onKeyTapped = { path ->
            selectedKey = path
            renderTab(Tabs.KEY, keepScroll = false)
        }

        // 布局画布：只在「布局」页签显示，盖在预览上负责选中/拖拽与每行的「＋」
        layoutOverlay = LayoutCanvasOverlay(requireContext()).apply {
            target = preview
            visibility = View.GONE
            boundsProvider = { layoutKeyBounds() }
            onToggleSelect = { path ->
                if (!layoutSelection.add(path)) layoutSelection.remove(path)
                selectedKey = layoutSelection.lastOrNull()
                syncLayoutSelection()
                renderTab(Tabs.LAYOUT, keepScroll = true)
            }
            onSelectOnly = { path ->
                layoutSelection.clear()
                layoutSelection.add(path)
                selectedKey = path
                syncLayoutSelection()
                renderTab(Tabs.LAYOUT, keepScroll = true)
            }
            onClearSelection = {
                layoutSelection.clear()
                selectedKey = null
                syncLayoutSelection()
                renderTab(Tabs.LAYOUT, keepScroll = true)
            }
            onShowInspector = { path ->
                if (!layoutSelection.contains(path)) {
                    layoutSelection.clear()
                    layoutSelection.add(path)
                }
                selectedKey = path
                syncLayoutSelection()
                renderTab(Tabs.LAYOUT, keepScroll = true)
            }
            onMove = { src, dstRow, dstIndex -> moveLayoutKey(src, dstRow, dstIndex) }
            onSwap = { src, dst -> swapLayoutKeys(src, dst) }
            onAddKey = { row ->
                layoutController().chooseAddPanel(row)
            }
        }
        previewBox.addView(
            layoutOverlay,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        // 行数控制加在画布之后，保证它盖在画布上仍可点击
        setupRowStepper()

        preview.onLayoutKeyTapped = { path ->
            selectedKey = path
            layoutSelection.clear()
            layoutSelection.add(path)
            syncLayoutSelection()
            renderTab(Tabs.LAYOUT, keepScroll = true)
        }
        preview.onGeometryChanged = { layoutOverlay.invalidate() }

        val handle = root.findViewById<FrameLayout>(R.id.theme_style_handle)
        val detector = GestureDetector(
            requireContext(),
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDoubleTap(e: MotionEvent): Boolean {
                    // 双击 = 回到「自动跟随内容」
                    previewAutoHeight = true
                    syncPreviewHeightToContent()
                    return true
                }
            },
        )
        handle.setOnTouchListener { _, ev ->
            detector.onTouchEvent(ev)
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> lastY = ev.rawY
                MotionEvent.ACTION_MOVE -> {
                    val delta = ((ev.rawY - lastY) / resources.displayMetrics.density).toInt()
                    if (delta != 0) {
                        setPreviewHeight(currentPreviewDp() - delta)
                        lastY = ev.rawY
                    }
                }

                MotionEvent.ACTION_UP -> ThemeStylePrefs.previewHeight = currentPreviewDp()
            }
            true
        }
    }

    /** 预览区左侧的行数控制：＋ 从底部追加、数字框直接改行数、－ 从底部删除（可删到 0 行）。 */
    private fun setupRowStepper() {
        val ctx = requireContext()
        val rail = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(0xCC0B0D10.toInt())
                setStroke(dp(1), 0x33FFFFFF)
            }
            // 子项已是 26dp 定宽；左右再留 2dp padding 会让 26dp 的子项超出 22dp 可用宽，
            // 被父布局右侧裁掉 2dp，＋/数字/− 整体偏右且贴边。左右 padding 归零让三行严格居中对齐。
            setPadding(0, dp(4), 0, dp(4))
        }
        fun stepButton(text: String, onClick: () -> Unit): TextView = TextView(ctx).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTextColor(textColor)
            gravity = Gravity.CENTER
            setOnClickListener { onClick() }
        }
        val plus = stepButton("＋") { runLayoutOp { it.addRow(it.rowsCount) } }
        // U+2212 减号：比全角「－」短，居中后不再像一条长横。
        val minus = stepButton("\u2212") { requestRemoveBottomRow() }
        val value = TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(textColor)
            gravity = Gravity.CENTER
            setSingleLine(true)
            setPadding(0, dp(2), 0, dp(2))
        }
        rowCountValue = value
        fun arrowButton(iconRes: Int, onClick: () -> Unit): ImageView = ImageView(ctx).apply {
            setImageResource(iconRes)
            setColorFilter(textColor)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(5), dp(5), dp(5), dp(5))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xCC0B0D10.toInt())
                setStroke(dp(1), 0x33FFFFFF)
            }
            setOnClickListener { onClick() }
        }
        // 与每行右侧圆形「＋」同尺寸：直径 26dp（plusRadius = 13dp），图标居中。
        val undoBtn = arrowButton(R.drawable.ic_baseline_undo_24) { undo() }
        val redoBtn = arrowButton(R.drawable.ic_baseline_redo_24) { redoLayout() }
        rowUndoView = undoBtn
        rowRedoView = redoBtn
        rail.addView(plus, LinearLayout.LayoutParams(dp(26), dp(30)))
        rail.addView(value, LinearLayout.LayoutParams(dp(26), dp(28)))
        rail.addView(minus, LinearLayout.LayoutParams(dp(26), dp(30)))
        // 行数块与撤销/重做分成两组：撤销、重做是两个独立圆形按钮，竖排在行数块下方。
        val column = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        column.addView(rail, LinearLayout.LayoutParams(dp(26), ViewGroup.LayoutParams.WRAP_CONTENT))
        column.addView(
            View(ctx),
            LinearLayout.LayoutParams(1, dp(10)),
        )
        column.addView(undoBtn, LinearLayout.LayoutParams(dp(26), dp(26)))
        column.addView(
            View(ctx),
            LinearLayout.LayoutParams(1, dp(8)),
        )
        column.addView(redoBtn, LinearLayout.LayoutParams(dp(26), dp(26)))
        rowStepper = column
        previewBox.addView(
            column,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                // 行数块 + 撤销/重做作为一组，整体在预览区垂直居中。
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                marginStart = dp(4)
            },
        )
        updateRowCountLabel()
        updateActionState()
    }

    private fun updateRowCountLabel() {
        rowStepper?.visibility = if (tab == Tabs.LAYOUT) View.VISIBLE else View.GONE
        rowCountValue?.text = (layoutEditor()?.rows?.size ?: 0).toString()
    }

    private fun setLayoutRowCount(target: Int) {
        val editor = layoutEditor() ?: return
        val current = editor.rows.size
        if (target == current) {
            updateRowCountLabel()
            return
        }
        if (target > current) {
            runLayoutOp { ops ->
                repeat(target - current) { ops.addRow(ops.rowsCount) }
                true
            }
            updateRowCountLabel()
            return
        }
        val remove = current - target
        AlertDialog.Builder(requireContext())
            .setTitle("删除行")
            .setMessage("将从底部删除 $remove 行；这些行里的键会一起删除，可用右上角「撤销」恢复。")
            .setPositiveButton("删除") { _, _ ->
                runLayoutOp { ops ->
                    repeat(remove) { ops.removeRow(ops.rowsCount - 1) }
                    true
                }
                updateRowCountLabel()
            }
            .setNegativeButton("取消") { _, _ -> updateRowCountLabel() }
            .show()
    }

    private fun requestRemoveBottomRow() {
        val editor = layoutEditor() ?: return
        if (editor.rows.isEmpty()) {
            toast("已经是 0 行")
            return
        }
        setLayoutRowCount(editor.rows.size - 1)
    }

    private fun currentPreviewDp(): Int =
        (previewBox.layoutParams.height / resources.displayMetrics.density).toInt()

    /** 手动拖动/双击：记下高度并进入「手动」模式，之后不再自动跟随内容。 */
    private fun setPreviewHeight(dpValue: Int) {
        previewAutoHeight = false
        applyPreviewHeight(dpValue)
    }

    private fun applyPreviewHeight(dpValue: Int) {
        val v = dpValue.coerceIn(96, 420)
        if (previewBox.layoutParams.height == dp(v)) return
        previewBox.layoutParams = previewBox.layoutParams.apply { height = dp(v) }
        previewBox.requestLayout()
        ThemeStylePrefs.previewHeight = v
    }

    /** 按预览内容的真实高度撑开预览框（方案 A：最高 420dp，超出裁剪）。 */
    private fun syncPreviewHeightToContent() {
        if (!previewAutoHeight) return
        preview.post {
            val need = preview.neededHeightDp()
            if (need > 0) applyPreviewHeight(need)
        }
    }

    /** 弹一个输入框，点进去即可唤起真实输入法键盘，用于不退出设置页检查应用后的实际效果。 */
    private fun showInputTestDialog() {
        val ctx = requireContext()
        val input = EditText(ctx).apply {
            hint = "点这里让真实键盘升起来"
            setSingleLine(false)
            minLines = 2
            gravity = Gravity.TOP or Gravity.START
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        val dialog = AlertDialog.Builder(ctx)
            .setTitle("真实键盘预览")
            .setView(input)
            .setPositiveButton("关闭", null)
            .create()
        dialog.setOnShowListener {
            input.requestFocus()
            dialog.window?.setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or
                    WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE,
            )
            val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
        }
        dialog.show()
    }

    private fun rebuildChips() {
        chipsRow.removeAllViews()

        // ① 键盘：一个带 ▾ 的下拉页签，标题显示「键盘 · 当前」
        val kbNames = ThemeManager.keyboardNames.ifEmpty { listOf("default") }
            .sortedBy { keyboardOrder(it) }
        chipsRow.addView(
            dropdownChip("键盘", keyboardLabels[keyboardName] ?: keyboardName) {
                showPickerOverlay(
                    "选择键盘",
                    kbNames.map { PickerItem(keyboardLabels[it] ?: it, it == keyboardName) },
                ) { index ->
                    val name = kbNames.getOrNull(index) ?: return@showPickerOverlay
                    keyboardName = name
                    draft.keyboardName = name
                    layoutHistory = LayoutHistory(draft, name)
                    layoutTabController?.clearRowPins()
                    ThemeStylePrefs.previewKeyboard = name
                    selectedKey = null
                    layoutSelection.clear()
                    rebuildChips()
                    refreshPreview()
                    if (tab == Tabs.LAYOUT) renderTab(Tabs.LAYOUT, keepScroll = false)
                }
            },
            chipParams(),
        )

        // ② 配色：单独一个带 ▾ 的下拉页签
        val schemeIds = schemes.map { it.id }
        chipsRow.addView(
            dropdownChip("配色", schemeId) {
                showPickerOverlay(
                    "选择配色",
                    schemeIds.map { PickerItem(it, it == schemeId) },
                ) { index ->
                    val id = schemeIds.getOrNull(index) ?: return@showPickerOverlay
                    schemeId = id
                    ThemeStylePrefs.previewScheme = id
                    rebuildChips()
                    renderTab(tab)
                    refreshPreview()
                }
            },
            chipParams(),
        )

        // ③ 等比 / 1:1：固定在最右的独立按钮（不在 chipsRow 里，见布局）
        val crop = preview.mode == ThemePreviewView.Mode.CROP
        modeChip?.let { chipView ->
            chipView.text = if (crop) "1:1" else "等比"
            chipView.setTextColor(if (crop) 0xFF1B1207.toInt() else textColor)
            chipView.background = if (crop) {
                GradientDrawable().apply {
                    cornerRadius = dp(13).toFloat()
                    setColor(accentColor)
                }
            } else {
                requireContext().getDrawable(R.drawable.bg_theme_style_chip)
            }
            chipView.setOnClickListener {
                val nowCrop = preview.mode == ThemePreviewView.Mode.CROP
                preview.mode = if (nowCrop) ThemePreviewView.Mode.FIT else ThemePreviewView.Mode.CROP
                ThemeStylePrefs.previewMode = if (nowCrop) 0 else 1
                rebuildChips()
            }
        }
    }

    private data class PickerItem(val label: String, val selected: Boolean)

    /** 带 ▾ 的下拉页签：左边「组名 · 当前值」，右边 ▾，两处都可点。 */
    private fun dropdownChip(group: String, value: String, onOpen: () -> Unit): LinearLayout =
        LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = requireContext().getDrawable(R.drawable.bg_theme_style_chip)
            // 高度与「等比」按钮一致：靠内容 + 上下 5dp 撑起来，而不是写死高度
            setPadding(dp(11), dp(5), dp(2), dp(5))
            addView(
                TextView(requireContext()).apply {
                    text = "$group · $value"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTextColor(textColor)
                    includeFontPadding = false
                    setOnClickListener { onOpen() }
                },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
            addView(
                TextView(requireContext()).apply {
                    text = "▾"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTextColor(textColor)
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    setPadding(dp(6), 0, dp(8), 0)
                    setOnClickListener { onOpen() }
                },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }

    /**
     * 下拉覆盖层：半透明遮罩 + 居中列表（与符号面板的子分类下拉同一种手感）。
     * 点遮罩或选中某一项后自动移除。
     */
    private fun showPickerOverlay(
        title: String,
        items: List<PickerItem>,
        onPick: (Int) -> Unit,
    ) {
        val host = overlayHost ?: return
        // 只允许一层
        for (i in host.childCount - 1 downTo 0) {
            val child = host.getChildAt(i)
            if (child.tag == OVERLAY_TAG) host.removeViewAt(i)
        }
        if (items.isEmpty()) return

        val ctx = requireContext()
        val scrim = FrameLayout(ctx).apply {
            tag = OVERLAY_TAG
            setBackgroundColor(0x99000000.toInt())
            isClickable = true
            setOnClickListener { host.removeView(this) }
        }

        val rowH = dp(42)
        val headerH = dp(28)
        // 自适应：宽度用最宽那行文字算（上下限夹紧），高度按条目数、最多占屏高 45%
        val textPaint = android.text.TextPaint().apply {
            textSize = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP,
                14f,
                resources.displayMetrics,
            )
        }
        val widest = items.maxOf { textPaint.measureText(if (it.selected) "✓ ${it.label}" else "   ${it.label}") }
        val titlePaint = android.text.TextPaint().apply {
            textSize = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP,
                11f,
                resources.displayMetrics,
            )
        }
        val widestTitle = titlePaint.measureText(title)
        val panelW = (maxOf(widest, widestTitle) + dp(36)).toInt().coerceIn(dp(132), dp(260))
        val maxList = (resources.displayMetrics.heightPixels * 0.45f).toInt() - headerH
        val contentH = (items.size * rowH).coerceAtMost(maxList)

        val panel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(0xF0202429.toInt())
            }
            setPadding(0, dp(4), 0, dp(4))
        }
        panel.addView(
            TextView(ctx).apply {
                text = title
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(subColor)
                includeFontPadding = false
                setPadding(dp(16), dp(4), dp(16), dp(6))
            },
            LinearLayout.LayoutParams(
                panelW,
                headerH,
            ),
        )

        val listBox = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(panelW, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        items.forEachIndexed { index, item ->
            listBox.addView(
                TextView(ctx).apply {
                    text = if (item.selected) "✓ ${item.label}" else "   ${item.label}"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setTextColor(if (item.selected) accentColor else textColor)
                    setTypeface(null, if (item.selected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                    gravity = Gravity.CENTER_VERTICAL
                    includeFontPadding = false
                    setPadding(dp(16), 0, dp(16), 0)
                    setOnClickListener {
                        host.removeView(scrim)
                        onPick(index)
                    }
                },
                LinearLayout.LayoutParams(panelW, rowH),
            )
        }
        val listScroll = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = true
            addView(
                listBox,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
        panel.addView(
            listScroll,
            LinearLayout.LayoutParams(panelW, contentH),
        )

        scrim.addView(
            panel,
            FrameLayout.LayoutParams(
                panelW,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                gravity = Gravity.CENTER
            },
        )
        host.addView(
            scrim,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
    }

    private fun keyboardOrder(name: String): Int =
        keyboardLabels.keys.indexOf(name).let { if (it < 0) 99 else it }

    private fun chip(text: String, on: Boolean, onClick: () -> Unit): TextView =
        TextView(requireContext()).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(if (on) 0xFF1B1207.toInt() else textColor)
            background = if (on) {
                GradientDrawable().apply {
                    cornerRadius = dp(13).toFloat()
                    setColor(accentColor)
                }
            } else {
                requireContext().getDrawable(R.drawable.bg_theme_style_chip)
            }
            gravity = Gravity.CENTER
            setPadding(dp(11), dp(5), dp(11), dp(5))
            this.text = text
            setOnClickListener { onClick() }
        }

    private fun chipParams(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { marginEnd = dp(6) }

    // ---------------------------------------------------------------- 顶部动作

    private fun setupActions(root: View) {
        applyBtn.setOnClickListener { applyOverrides() }
        undoBtn.setOnClickListener { undo() }
        root.findViewById<TextView>(R.id.theme_style_more).setOnClickListener { showMoreMenu() }
        updateActionState()
    }

    private fun updateActionState() {
        applyBtn.alpha = if (dirty) 1f else 0.45f
        val canUndo = if (tab == Tabs.LAYOUT) layoutHistory?.canUndo == true else undoStack.isNotEmpty()
        undoBtn.alpha = if (canUndo) 1f else 0.45f
        rowUndoView?.alpha = if (canUndo) 1f else 0.45f
        rowRedoView?.alpha = if (tab == Tabs.LAYOUT && layoutHistory?.canRedo == true) 1f else 0.45f
    }

    private fun showMoreMenu() {
        val items = arrayOf("恢复主题出厂样式", "导出我的改动（.json）", "导入我的改动（.json）")
        android.app.AlertDialog.Builder(requireContext())
            .setTitle("更多")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> confirmResetFactory()
                    1 -> exportPatch()
                    else -> pickPatchToImport()
                }
            }
            .show()
    }

    private fun confirmResetFactory() {
        android.app.AlertDialog.Builder(requireContext())
            .setTitle("恢复主题出厂样式")
            .setMessage("会删掉这个主题的所有自定义（$themeId），恢复成主题自带的样子。")
            .setPositiveButton("恢复") { _, _ ->
                BambooThemeOverrides.clear(themeId)
                ThemeManager.selectTheme(themeId, forceReload = true)
                loadState()
                rebuildChips()
                renderTab(tab)
                refreshPreview()
                updateActionState()
                toast("已恢复出厂样式")
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /**
     * 导出「我的改动」为补丁 .json。
     *
     * 只打包覆盖层（`bamboo/theme-overrides/<主题id>.json`）里那些改过的字段。
     * 不导出完整主题：主题的 `preset_keyboards` 在加载时已被 `ThemeManager` 抽走
     * （`ThemeManager.kt:163-188`），导出的完整主题只会是个没有键盘的空壳，
     * 放进 `themes/` 也不会显示出键盘，因此不提供完整主题导出。
     */
    private fun exportPatch() {
        val ov = BambooThemeOverrides.read(themeId)
        if (ov == null || ov.isEmpty()) {
            toast("这个主题还没有任何改动，没有可导出的内容")
            return
        }
        val active = ThemeManager.activeTheme
        val stamp = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
            .format(java.util.Date())
        val wrapper = buildJsonObject {
            put("_format", JsonPrimitive("bamboo-theme-patch"))
            put("version", JsonPrimitive(1))
            put("themeId", JsonPrimitive(themeId))
            put("themeName", JsonPrimitive(active.name))
            put("createdAt", JsonPrimitive(stamp))
            put("appVersion", JsonPrimitive(BuildConfig.BUILD_VERSION_NAME))
            put("patch", ov)
        }
        exportJsonContent = Theme.json.encodeToString(JsonElement.serializer(), wrapper)
        exportLauncher.launch("$themeId.bamboo-patch.json")
    }

    /** 选一个补丁 .json；只接受 themeId 与当前主题完全一致的补丁。 */
    private fun pickPatchToImport() {
        runCatching { importLauncher.launch(arrayOf("application/json", "*/*")) }
            .onFailure { toast("无法打开文件选择器") }
    }

    /** 校验格式 → 校验主题 id 完全一致 → 与已有改动深合并 → 重载主题。 */
    private fun applyPatchFrom(uri: Uri) {
        val text = runCatching {
            requireContext().contentResolver.openInputStream(uri)?.use {
                it.readBytes().toString(Charsets.UTF_8)
            }
        }.getOrNull()
        if (text.isNullOrBlank()) {
            toast("读取失败")
            return
        }
        val root = runCatching { Theme.json.parseToJsonElement(text) as? JsonObject }.getOrNull()
        if (root == null) {
            toast("不是有效的 JSON 文件")
            return
        }
        if (jstr(root["_format"]) != "bamboo-theme-patch") {
            toast("不是本编辑器导出的补丁文件")
            return
        }
        val fileTheme = jstr(root["themeId"])
        if (fileTheme != themeId) {
            val fileThemeName = jstr(root["themeName"]).ifBlank { fileTheme }
            toast("这是「$fileThemeName」的补丁，与当前主题「${ThemeManager.activeTheme.name}」不一致，已取消")
            return
        }
        val patch = root["patch"] as? JsonObject
        if (patch == null || patch.isEmpty()) {
            toast("补丁里没有可用的内容")
            return
        }
        val existing = BambooThemeOverrides.read(themeId) ?: JsonObject(emptyMap())
        val merged = BambooThemeOverrides.merge(existing, patch)
        if (!BambooThemeOverrides.write(themeId, merged)) {
            toast("写入失败")
            return
        }
        ThemeManager.selectTheme(themeId, forceReload = true)
        loadState()
        rebuildChips()
        renderTab(tab, keepScroll = false)
        refreshPreview()
        updateActionState()
        toast("已导入并应用")
    }

    /** 从 JSON 里安全取字符串（非字符串/缺省判空）。 */
    private fun jstr(e: JsonElement?): String =
        (e as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()

    private fun writeToUri(uri: Uri, content: String): Boolean = runCatching {
        val out = requireContext().contentResolver.openOutputStream(uri) ?: return false
        out.use { it.write(content.toByteArray(Charsets.UTF_8)) }
        true
    }.getOrDefault(false)

    // ---------------------------------------------------------------- 页签

    private fun setupTabs() {
        tabsRow.removeAllViews()
        tabs.forEachIndexed { index, title ->
            val tv = TextView(requireContext()).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                gravity = Gravity.CENTER
                setPadding(dp(14), 0, dp(14), 0)
                text = title
                setOnClickListener {
                    if (tab != index) renderTab(index, keepScroll = false)
                }
            }
            tabsRow.addView(
                tv,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
        }
        paintTabs()
    }

    private fun paintTabs() {
        for (i in 0 until tabsRow.childCount) {
            val tv = tabsRow.getChildAt(i) as TextView
            val on = i == tab
            tv.setTextColor(if (on) accentColor else subColor)
            tv.typeface = if (on) {
                android.graphics.Typeface.DEFAULT_BOLD
            } else {
                android.graphics.Typeface.DEFAULT
            }
            tv.background = if (on) {
                GradientDrawable().apply {
                    cornerRadius = dp(8).toFloat()
                    setColor(0x1AE8C87A)
                }
            } else {
                null
            }
        }
    }

    /**
     * 重画某个页签。
     * [keepScroll] 默认 true：改色/改数值后停在原来那一行；
     * 切页签、切模式、首次进入时传 false，回到顶部。
     */
    private fun renderTab(index: Int, keepScroll: Boolean = true) {
        val savedScroll = if (keepScroll) scroll.scrollY else 0
        tab = index
        paintTabs()
        content.removeAllViews()
        when (index) {
            Tabs.KEYBOARD -> renderKeyboardAll()
            Tabs.LAYOUT -> renderLayoutTab()
            Tabs.COLORS -> renderColors()
            Tabs.KEY -> renderKeyTab()
            Tabs.ACTIONS -> renderActions()
            Tabs.CANDIDATE -> renderCandidateAll()
            Tabs.PREEDIT -> renderPreedit()
            Tabs.POPUP -> renderBubble()
            Tabs.TOOLBAR -> renderToolbarTab()
            Tabs.LIQUID -> renderLiquidTab()
            else -> renderAdvanced()
        }
        val layoutTab = index == Tabs.LAYOUT
        preview.layoutMode = layoutTab
        if (::layoutOverlay.isInitialized) {
            layoutOverlay.visibility = if (layoutTab) View.VISIBLE else View.GONE
            if (layoutTab) {
                layoutOverlay.bringToFront()
                rowStepper?.bringToFront()
            }
        }
        updateRowCountLabel()
        scroll.scrollTo(0, savedScroll)
        // 重排后子视图尚未测量，直接 scrollTo 可能被夹回 0；布局完成后再补一次
        scroll.post { scroll.scrollTo(0, savedScroll) }
        // 布局页看 layoutHistory，其它页签看 undoStack；切页签后按钮状态要跟着变
        updateActionState()
    }

    // ---------------------------------------------------------------- 配色

    private fun renderColors() {
        val scheme = schemes.firstOrNull { it.id == schemeId } ?: schemes.firstOrNull()
        if (scheme == null) {
            content.addView(hint("这个主题没有配色表"))
            return
        }
        content.addView(sectionTitle("配色 · ${scheme.id}"))
        content.addView(
            hint(
                "共 ${colorGroups().sumOf { it.second.size }} 个颜色键，按用途分成 " +
                    "${colorGroups().size} 组；括号里 ← 后面是「没设置时跟谁」，只改当前这套配色。" +
                        "注意：自带显式底色的键（调色板主题的字母键）不受这里的「按键底色」影响，" +
                        "可在「按键」页一键清除。",
            ),
        )

        val actions = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16), dp(2), dp(16), dp(8))
        }
        actions.addView(
            chip("全部展开", false) {
                colorGroups().forEach { (g, _) -> expandedColorGroups.add(g) }
                renderTab(Tabs.COLORS)
            },
            chipParams(),
        )
        actions.addView(
            chip("全部折叠", false) {
                expandedColorGroups.clear()
                renderTab(Tabs.COLORS)
            },
            chipParams(),
        )
        actions.addView(
            chip(if (showColorSource) "简略" else "详细", showColorSource) {
                showColorSource = !showColorSource
                renderTab(Tabs.COLORS)
            },
            chipParams(),
        )
        content.addView(actions, rowParams())

        for ((group, items) in colorGroups()) {
            val open = group in expandedColorGroups
            val mark = if (open) "▾" else "▸"
            content.addView(plainRow("$mark $group（${items.size}）") {
                if (open) expandedColorGroups.remove(group) else expandedColorGroups.add(group)
                renderTab(Tabs.COLORS)
            }, rowParams())
            if (!open) continue
            for (item in items) {
                val key = item.first
                val label = item.second
                val fallback = item.third
                val title = if (fallback.isEmpty()) label else "$label（←$fallback）"
                val subtitle =
                    if (!showColorSource) {
                        null
                    } else {
                        val refs = keyRefCount(key)
                        buildString {
                            append("生效 ")
                            append(hexColor(draftResolver()?.getColor(key) ?: 0))
                            append(" · ")
                            append(colorSource(key))
                            if (refs > 0) {
                                append(" · ")
                                append(refs)
                                append(" 个键引用它")
                            }
                        }
                    }
                val colorRowView = colorRow(
                    title = title,
                    color = parseColor(scheme.colors[key]),
                    subtitle = subtitle,
                    onPick = { picked ->
                        val colors = LinkedHashMap(scheme.colors)
                        colors[key] = "0x" + String.format("%08x", picked)
                        replaceScheme(scheme.copy(colors = colors))
                        renderTab(Tabs.COLORS)
                        refreshPreview()
                    },
                    onReset = {
                        resetColorField(key)
                        renderTab(Tabs.COLORS)
                        refreshPreview()
                    },
                    bulkField = key.takeIf { it in bulkKeyFields },
                )
                content.addView(colorRowView, rowParams())
                if (key == highlightColorKey) {
                    colorRowView.setBackgroundColor(0x33E8C87A)
                    colorRowView.post {
                        scroll.smoothScrollTo(0, (colorRowView.top - dp(120)).coerceAtLeast(0))
                    }
                }
            }
        }

        // 主题自定义色：本主题 colors 里不在语义清单内的键（如 biankuang / gnbiankuang / gaoliang）。
        val standardKeys = colorGroups().flatMap { g -> g.second.map { it.first } }.toSet()
        val customKeys =
            scheme.colors.keys
                .filterNot { it in standardKeys }
                .sortedByDescending { keyRefCount(it) }
        if (customKeys.isNotEmpty()) {
            content.addView(sectionTitle("主题自定义色（${customKeys.size}）"))
            content.addView(
                hint(
                    "这套主题自己的颜色键：键模板会直接引用它们，所以改语义键常常看不到变化。" +
                        "打开右上角「详细」可看到真实键名与被多少个键引用。",
                ),
            )
            customKeys.forEach { key ->
                val refs = if (showColorSource) keyRefCount(key) else 0
                val subtitle =
                    if (showColorSource) {
                        buildString {
                            append(key)
                            if (refs > 0) {
                                append(" · ")
                                append(refs)
                                append(" 个键引用")
                            }
                        }
                    } else {
                        null
                    }
                content.addView(
                    colorRow(
                        title = customColorLabel(key),
                        color = parseColor(scheme.colors[key]),
                        subtitle = subtitle,
                        onPick = { picked ->
                            val colors = LinkedHashMap(scheme.colors)
                            colors[key] = "0x" + String.format("%08x", picked)
                            replaceScheme(scheme.copy(colors = colors))
                            renderTab(Tabs.COLORS)
                            refreshPreview()
                        },
                        onReset = {
                            resetColorField(key)
                            renderTab(Tabs.COLORS)
                            refreshPreview()
                        },
                    ),
                )
            }
        }

        highlightColorKey = null
        content.addView(sectionTitle("删除自定义颜色"))
        content.addView(
            plainRow("清除本套配色里的所有「非标准」颜色键") {
                val standard = colorGroups().flatMap { g -> g.second.map { it.first } }.toSet()
                val colors = LinkedHashMap(scheme.colors.filterKeys { it in standard })
                replaceScheme(scheme.copy(colors = colors))
                dirty = true
                updateActionState()
                renderTab(Tabs.COLORS)
                toast("已清理，共保留 ${colors.size} 个标准键")
            },
            rowParams(),
        )
    }

    /** 这个颜色键「没设置时的来源」：本主题自定义 / 默认取 X / 内置默认。 */
    private fun colorSource(key: String): String {
        val scheme = schemes.firstOrNull { it.id == schemeId } ?: return "内置默认"
        if (scheme.colors.containsKey(key)) return "本主题自定义"
        var cur = key
        repeat(8) {
            val next = ThemeResourceResolver.BuiltinFallbackColors[cur] ?: return "内置默认"
            if (scheme.colors.containsKey(next)) return "默认取 $next"
            cur = next
        }
        return "内置默认"
    }

    /** 当前键盘里有多少个键把该颜色键写死引用（`key_back_color = "xxx"` 这类）。 */
    private fun keyRefCount(colorKey: String): Int =
        runCatching {
            val kb = ThemeManager.getKeyboard(keyboardName) ?: return 0
            kb.rows.sumOf { row ->
                row.keys.count { k ->
                    k.keyBackColor == colorKey ||
                        k.keyTextColor == colorKey ||
                        k.keySymbolColor == colorKey ||
                        k.keyBorderColor == colorKey ||
                        k.hlKeyBackColor == colorKey
                }
            }
        }.getOrDefault(0)

    /** 配色分组：组名 → [(键, 显示名, 回退目标)]。回退目标来自 `theme-dsl.lua` 的 SchemeColors 注释。 */
    private fun colorGroups(): List<Pair<String, List<Triple<String, String, String>>>> = listOf(
        "基础（键盘本体）" to listOf(
            Triple("keyboard_background", "键盘底板色", "keyboard_back_color"),
            Triple("key_back_color", "按键底色", "back_color"),
            Triple("key_text_color", "按键文字", "candidate_text_color"),
            Triple("key_symbol_color", "按键符号", "comment_text_color"),
            Triple("key_border_color", "按键描边", "border_color"),
            Triple("key_shadow_color", "按键阴影", "shadow_color"),
            Triple("hilited_key_back_color", "按下底色", "hilited_candidate_back_color"),
            Triple("hilited_key_text_color", "按下文字", "hilited_candidate_text_color"),
            Triple("hilited_key_symbol_color", "按下符号", "hilited_comment_text_color"),
            Triple("long_text_back_color", "长文本背景", "back_color"),
            Triple("long_text_color", "长文本文字", "text_color"),
            Triple("text_color", "正文文字", ""),
            Triple("border_color", "描边色", "back_color"),
            Triple("shadow_color", "阴影色", "border_color"),
        ),
        "窗口" to listOf(
            Triple("back_color", "窗口根底色", ""),
            Triple("root_background", "根背景图", "back_color"),
            Triple("text_back_color", "编码区背景", "back_color"),
            Triple("keyboard_back_color", "键盘视图底色（备用）", "border_color"),
        ),
        "候选栏" to listOf(
            Triple("candidate_text_color", "候选文字", "text_color"),
            Triple("comment_text_color", "注释文字", "candidate_text_color"),
            Triple("label_color", "候选序号", "candidate_text_color"),
            Triple("candidate_background", "候选栏背景图", "back_color"),
            Triple("candidate_border_color", "候选边框", "border_color"),
            Triple("candidate_separator_color", "候选分隔线", "border_color"),
            Triple("candidate_separator_color_unrolled", "候选分隔线(单行)", "candidate_separator_color"),
            Triple("hilited_text_color", "编码高亮文字", "text_color"),
            Triple("hilited_back_color", "编码高亮背景", "back_color"),
            Triple("hilited_candidate_text_color", "首选词文字", "hilited_text_color"),
            Triple("hilited_candidate_back_color", "首选词背景", "hilited_back_color"),
            Triple("hilited_candidate_button_color", "候选按钮高亮", "hilited_candidate_back_color"),
            Triple("hilited_label_color", "首选词序号", "hilited_candidate_text_color"),
            Triple("hilited_comment_text_color", "首选词注释", "comment_text_color"),
        ),
        "开关按键" to listOf(
            Triple("on_key_back_color", "开启-底色", "back_color"),
            Triple("on_key_text_color", "开启-文字", "key_text_color"),
            Triple("on_key_symbol_color", "开启-符号", "key_symbol_color"),
            Triple("off_key_back_color", "关闭-底色", "key_back_color"),
            Triple("off_key_text_color", "关闭-文字", "key_text_color"),
            Triple("off_key_symbol_color", "关闭-符号", "key_symbol_color"),
            Triple("hilited_on_key_back_color", "按下开启-底色", "hilited_key_back_color"),
            Triple("hilited_on_key_text_color", "按下开启-文字", "hilited_key_text_color"),
            Triple("hilited_on_key_symbol_color", "按下开启-符号", "hilited_key_symbol_color"),
            Triple("hilited_off_key_back_color", "按下关闭-底色", "hilited_key_back_color"),
            Triple("hilited_off_key_text_color", "按下关闭-文字", "hilited_key_text_color"),
            Triple("hilited_off_key_symbol_color", "按下关闭-符号", "hilited_key_symbol_color"),
        ),
        "气泡与预览" to listOf(
            Triple("popup_back_color", "气泡底色", "key_back_color"),
            Triple("popup_text_color", "气泡文字", "key_text_color"),
            Triple("hilited_popup_back_color", "气泡选中底色", "hilited_key_back_color"),
            Triple("hilited_popup_text_color", "气泡选中文字", "hilited_key_text_color"),
            Triple("preview_back_color", "长按预览底色", "key_back_color"),
            Triple("preview_text_color", "长按预览文字", "key_text_color"),
            Triple("hilited_preview_back_color", "预览选中底色", "hilited_key_back_color"),
            Triple("hilited_preview_text_color", "预览选中文字", "hilited_key_text_color"),
        ),
        "液态键盘" to listOf(
            Triple("liquid_keyboard_background", "面板背景", "back_color"),
            Triple("liquid_keyboard_board", "面板底板", "keyboard_back_color"),
            Triple("liquid_keyboard_divider_color", "面板分隔线", "border_color"),
        ),
        "侧栏(T9)" to listOf(
            Triple("sidebar_back_color", "侧栏底色", "key_back_color"),
            Triple("sidebar_hilited_back_color", "侧栏选中底色", "hilited_key_back_color"),
            Triple("sidebar_text_color", "侧栏文字", "key_text_color"),
            Triple("sidebar_border_color", "侧栏描边", "key_border_color"),
            Triple("sidebar_spacing_color", "侧栏间隙", "border_color"),
        ),
        "剪贴板" to listOf(
            Triple("clipboard_category_back_color", "分类标签底色", "back_color"),
            Triple("clipboard_category_selected_back_color", "分类选中底色", "hilited_candidate_back_color"),
            Triple("clipboard_category_selected_text_color", "分类选中文字", "hilited_candidate_text_color"),
            Triple("clipboard_entry_back_color", "条目底色", "key_back_color"),
            Triple("hilited_clipboard_entry_back_color", "条目选中底色", "hilited_key_back_color"),
            Triple("clipboard_checkbox_color", "多选框颜色", "key_text_color"),
        ),
        "其它" to listOf(
            Triple("highlight_color", "高亮底色(非标准)", ""),
        ),
    )

    private fun replaceScheme(scheme: ColorScheme) {
        val i = schemes.indexOfFirst { it.id == scheme.id }
        if (i >= 0) schemes[i] = scheme
    }

    // ---------------------------------------------------------------- 键盘尺寸

    private fun renderKeyboard() {
        content.addView(sectionTitle("键盘尺寸"))
        content.addView(sliderRow("键盘高度", style.keyboardHeight.toFloat(), 180f, 360f, 1f, "dp") {
            style = style.copy(keyboardHeight = it.toInt())
            onChange()
        })
        content.addView(sliderRow("两侧留白", style.keyboardPadding.toFloat(), 0f, 20f, 1f, "dp") {
            style = style.copy(keyboardPadding = it.toInt())
            onChange()
        })
        content.addView(sliderRow("顶部留白", style.keyboardPaddingTop.toFloat(), 0f, 24f, 1f, "dp") {
            style = style.copy(keyboardPaddingTop = it.toInt())
            onChange()
        })
        content.addView(sliderRow("底部留白", style.keyboardPaddingBottom.toFloat(), 0f, 40f, 1f, "dp") {
            style = style.copy(keyboardPaddingBottom = it.toInt())
            onChange()
        })
        content.addView(sliderRow("横向间距", style.horizontalGap.toFloat(), 0f, 16f, 1f, "dp") {
            style = style.copy(horizontalGap = it.toInt())
            onChange()
        })
        content.addView(sliderRow("纵向间距", style.verticalGap.toFloat(), 0f, 16f, 1f, "dp") {
            style = style.copy(verticalGap = it.toInt())
            onChange()
        })
        content.addView(sliderRow("按键圆角", style.roundCorner, 0f, 24f, 0.5f, "dp") {
            style = style.copy(roundCorner = it)
            onChange()
        })
        content.addView(sliderRow("按键描边", style.keyBorder.toFloat(), 0f, 6f, 1f, "dp") {
            style = style.copy(keyBorder = it.toInt())
            onChange()
        })
    }

    // ---------------------------------------------------------------- 字号

    // ---------------------------------------------------------------- 候选栏

    private fun renderCandidate() {
        content.addView(sectionTitle("候选栏"))
        content.addView(sliderRow("候选栏高度", style.candidateViewHeight.toFloat(), 20f, 56f, 1f, "dp") {
            style = style.copy(candidateViewHeight = it.toInt())
            onChange()
        })
        content.addView(sliderRow("候选间距", style.candidateSpacing, 0f, 24f, 0.5f, "dp") {
            style = style.copy(candidateSpacing = it)
            onChange()
        })
        content.addView(sliderRow("候选圆角", style.candidateCornerRadius, 0f, 16f, 0.5f, "dp") {
            style = style.copy(candidateCornerRadius = it)
            onChange()
        })
        content.addView(sliderRow("候选描边", style.candidateBorder.toFloat(), 0f, 4f, 1f, "dp") {
            style = style.copy(candidateBorder = it.toInt())
            onChange()
        })
        content.addView(sliderRow("候选字号", style.fonts.candidate_size, 8f, 28f, 1f, "sp") {
            style = style.copy(fonts = style.fonts.copy(candidate_size = it))
            onChange()
        })
    }

    // ---------------------------------------------------------------- 阴影

    private fun renderShadow() {
        content.addView(sectionTitle("阴影"))
        content.addView(hint("阴影大小 0 就是关掉；方向可多选。"))
        content.addView(sliderRow("阴影大小", style.keyShadowRadius, 0f, 12f, 0.5f, "dp") {
            style = style.copy(keyShadowRadius = it)
            onChange()
        })

        val dirs = listOf("up" to "上", "down" to "下", "left" to "左", "right" to "右")
        content.addView(
            multiChipsRow("阴影方向", dirs, style.keyShadowDirection.toSet()) { picked ->
                style = style.copy(
                    keyShadowDirection = dirs.map { it.first }.filter { it in picked },
                )
                onChange()
            },
        )

        val scheme = schemes.firstOrNull { it.id == schemeId } ?: schemes.firstOrNull()
        content.addView(
            colorRow("阴影颜色", parseColor(scheme?.colors?.get("shadow_color"))) { picked ->
                if (scheme != null) {
                    val colors = LinkedHashMap(scheme.colors)
                    colors["shadow_color"] = "0x" + String.format("%08x", picked)
                    replaceScheme(scheme.copy(colors = colors))
                    renderTab(tab)
                    refreshPreview()
                }
            },
        )
    }

    // ---------------------------------------------------------------- 行控件

    private fun rowParams(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )

    private fun sectionTitle(text: String): TextView = TextView(requireContext()).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setTextColor(accentColor)
        typeface = android.graphics.Typeface.DEFAULT_BOLD
        setPadding(dp(16), dp(12), dp(16), dp(2))
    }

    private fun hint(text: String): TextView = TextView(requireContext()).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        setTextColor(subColor)
        setPadding(dp(16), 0, dp(16), dp(6))
    }

    /** 主题自定义色键的显示名；没有约定名的回退成键本身。 */
    private fun customColorLabel(key: String): String = when (key) {
        "biankuang" -> "边框色"
        "gnbiankuang" -> "功能键边框色"
        "gaoliang" -> "按下高亮色"
        "dipai" -> "三排背景色"
        "gongneng" -> "功能键颜色"
        "shuzi" -> "数字行颜色"
        "yipai" -> "第一排颜色"
        "erpai" -> "第二排颜色"
        "sanpai" -> "第三排颜色"
        "sipai" -> "第四排颜色"
        "enter" -> "回车键颜色"
        "space" -> "空格键颜色"
        else -> if (key.startsWith("zmu_")) "字母 ${key.removePrefix("zmu_").uppercase()} 底色" else key
    }

    /**
     * 颜色行。
     *
     * 参数顺序注意：[onPick] 必须留在最后——现有调用大量使用尾随 lambda
     * `colorRow(title, color) { picked -> ... }`，尾随 lambda 只会绑定到最后一个参数。
     * [onReset] / [bulkField] 为 null 时不画任何额外按钮，行为与加这俩参数之前完全一致。
     */
    private fun colorRow(
        title: String,
        color: Int?,
        subtitle: String? = null,
        /** 非 null 时行尾出现 ↺：把这一个颜色键恢复成当前主题里的原值。 */
        onReset: (() -> Unit)? = null,
        /** 非 null 时行首出现 ▤：把这个颜色一次写进一批键（只有键级字段才支持）。 */
        bulkField: String? = null,
        onPick: (Int) -> Unit,
    ): View {
        val line = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), 0, dp(16), 0)
            minimumHeight = dp(44)
        }
        val nameBox =
            LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams =
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
        val name = TextView(requireContext()).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(textColor)
        }
        nameBox.addView(name)
        if (!subtitle.isNullOrEmpty()) {
            nameBox.addView(
                TextView(requireContext()).apply {
                    text = subtitle
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    setTextColor(subColor)
                },
            )
        }
        val value = TextView(requireContext()).apply {
            text = color?.let { String.format("#%08X", it) } ?: "未设置"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(subColor)
            gravity = Gravity.END
            setPadding(0, 0, dp(10), 0)
        }
        val swatch = View(requireContext()).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(7).toFloat()
                setColor(color ?: 0x33FFFFFF)
                setStroke(dp(1), 0x44FFFFFF)
            }
        }
        if (bulkField != null) {
            line.addView(
                TextView(requireContext()).apply {
                    text = "▤"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setTextColor(accentColor)
                    gravity = Gravity.CENTER
                    setPadding(0, 0, dp(10), 0)
                    setOnClickListener { bulkColorDialog(bulkField, title) }
                },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
        }
        line.addView(nameBox)
        line.addView(
            value,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        line.addView(swatch, LinearLayout.LayoutParams(dp(30), dp(30)))
        if (onReset != null) {
            line.addView(
                TextView(requireContext()).apply {
                    text = "↺"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    setTextColor(subColor)
                    gravity = Gravity.CENTER
                    setPadding(dp(10), 0, 0, 0)
                    setOnClickListener {
                        pushUndo()
                        onReset()
                        dirty = true
                        updateActionState()
                    }
                },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
        }
        line.setOnClickListener {
            ColorPickerDialog.show(requireContext(), title, color ?: 0xFF000000.toInt()) { picked ->
                pushUndo()
                onPick(picked)
                dirty = true
                updateActionState()
            }
        }
        return LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            addView(line, rowParams())
            addView(divider())
        }
    }

    /** 能直接写进单个键的配色字段；只有这些键的配色行才显示 ▤。 */
    private val bulkKeyFields =
        setOf("key_back_color", "key_text_color", "key_symbol_color", "hilited_key_back_color")

    /**
     * 配色页的 ↺：把这个颜色键恢复成**当前主题里的原值**。
     *
     * 草稿里的 schemes 是副本、没有「覆盖层」概念，所以不能靠删字段复位，
     * 必须从 [ThemeManager.activeTheme] 的原配色里把值抄回来；原本没有这个键就删掉，
     * 让它重新走「没设置时跟谁」的回退链。
     */
    private fun resetColorField(key: String) {
        val scheme = draft.currentScheme() ?: return
        val orig = ThemeManager.activeTheme.colorSchemes.firstOrNull { it.id == scheme.id }
        val origValue = orig?.colors?.get(key)
        val colors = LinkedHashMap(scheme.colors)
        if (origValue == null) colors.remove(key) else colors[key] = origValue
        replaceScheme(scheme.copy(colors = colors))
    }

    /** 配色行左侧 ▤：选范围 → 选颜色 → 一次写进这些键（写的是单键覆盖，不是整套配色）。 */
    private fun bulkColorDialog(field: String, title: String) {
        val scopes = arrayOf("本键盘全部键", "本键盘字母键", "本键盘功能键")
        androidx.appcompat.app.AlertDialog.Builder(requireContext())
            .setTitle("$title · 批量写入")
            .setItems(scopes) { _, which ->
                val scope = when (which) {
                    1 -> SCOPE_LETTERS
                    2 -> SCOPE_FUNCS
                    else -> SCOPE_ALL
                }
                val targets = keysInScope(scope)
                if (targets.isEmpty()) {
                    toast("这个范围里没有可改的键")
                    return@setItems
                }
                val modes = arrayOf("自定义颜色…", "引用配色里的色键…")
                androidx.appcompat.app.AlertDialog.Builder(requireContext())
                    .setTitle("$title · $field")
                    .setItems(modes) { _, m ->
                        if (m == 0) {
                            ColorPickerDialog.show(
                                requireContext(),
                                "$title · $field",
                                0xFF33363B.toInt(),
                            ) { picked ->
                                applyBulkKeepColorTab(targets, field, "0x" + String.format("%08x", picked))
                            }
                        } else {
                            val keys = schemeNow()?.colors?.keys?.sorted() ?: emptyList()
                            if (keys.isEmpty()) {
                                toast("当前配色没有可引用的色键")
                                return@setItems
                            }
                            androidx.appcompat.app.AlertDialog.Builder(requireContext())
                                .setTitle("选一个色键")
                                .setItems(keys.toTypedArray()) { _, i ->
                                    applyBulkKeepColorTab(targets, field, keys[i])
                                }
                                .show()
                        }
                    }
                    .show()
            }
            .show()
    }

    /**
     * 与按键页的 applyBatch 语义相同，但**留在配色页**（applyBatch 会 renderTab(Tabs.KEY)）。
     * 不改 applyBatch，避免影响已完成的行为。
     */
    private fun applyBulkKeepColorTab(targets: List<KeyPath>, field: String, value: String) {
        pushUndo()
        for (p in targets) draft.setField(p, field, JsonPrimitive(value))
        dirty = true
        updateActionState()
        renderTab(Tabs.COLORS)
        refreshPreview()
        toast("已写入 ${targets.size} 个键的 $field")
    }

    private fun divider(): View = View(requireContext()).apply {
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(1),
        ).apply {
            marginStart = dp(16)
            marginEnd = dp(16)
        }
        setBackgroundColor(dividerColor)
    }

    /**
     * 每个滑块「第一次渲染时的值」= 当前主题里的原值，键是「页签|标题」。
     *
     * 这样 58 个滑块调用点一个都不用改、也不用反射猜字段名；只要某行在页面上
     * 渲染过一次，原点就固定，之后怎么拖都能退回去。换草稿（切主题/重新加载）即清空。
     */
    private val sliderOrigin = HashMap<String, Float>()
    private var sliderOriginForDraft: ThemeDraft? = null

    private fun sliderRow(
        title: String,
        value: Float,
        min: Float,
        max: Float,
        step: Float,
        unit: String,
        onChange: (Float) -> Unit,
    ): View {
        val wrap = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(6), dp(16), dp(2))
        }
        val head = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val name = TextView(requireContext()).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(textColor)
        }
        val valView = TextView(requireContext()).apply {
            text = fmt(value) + unit
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(accentColor)
            gravity = Gravity.END
        }
        head.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(
            valView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        wrap.addView(head)

        val steps = (((max - min) / step).toInt()).coerceAtLeast(1)
        val bar = SeekBar(requireContext()).apply {
            this.max = steps
            progress = (((value - min) / step).toInt()).coerceIn(0, steps)
        }
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val v = min + progress * step
                valView.text = fmt(v) + unit
                onChange(v)
            }

            override fun onStartTrackingTouch(bar: SeekBar) {
                pushUndo()
            }

            override fun onStopTrackingTouch(bar: SeekBar) {
                dirty = true
                updateActionState()
            }
        })
        wrap.addView(
            bar,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(26)),
        )

        // ↺：回到这个滑块第一次渲染时的值（＝打开编辑器时的主题原值）。
        if (sliderOriginForDraft !== draft) {
            sliderOrigin.clear()
            sliderOriginForDraft = draft
        }
        val origin = sliderOrigin.getOrPut("$tab|$title") { value }
        head.addView(
            TextView(requireContext()).apply {
                text = "↺"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setTextColor(subColor)
                gravity = Gravity.CENTER
                setPadding(dp(10), 0, 0, 0)
                setOnClickListener {
                    val cur = min + bar.progress * step
                    if (kotlin.math.abs(cur - origin) < step / 2f) {
                        toast("已经是原值")
                        return@setOnClickListener
                    }
                    pushUndo()
                    bar.progress = (((origin - min) / step).toInt()).coerceIn(0, steps)
                    valView.text = fmt(origin) + unit
                    onChange(origin)
                    dirty = true
                    updateActionState()
                }
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        return LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            addView(wrap, rowParams())
            addView(divider())
        }
    }

    private fun multiChipsRow(
        title: String,
        options: List<Pair<String, String>>,
        selected: Set<String>,
        onChange: (Set<String>) -> Unit,
    ): View {
        val wrap = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        wrap.addView(
            TextView(requireContext()).apply {
                text = title
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(textColor)
            },
        )
        val row = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, 0)
        }
        val state = selected.toMutableSet()
        for ((key, label) in options) {
            val on = key in state
            val tv = TextView(requireContext()).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(if (on) 0xFF1B1207.toInt() else textColor)
                gravity = Gravity.CENTER
                setPadding(dp(14), dp(5), dp(14), dp(5))
                background = if (on) {
                    GradientDrawable().apply {
                        cornerRadius = dp(13).toFloat()
                        setColor(accentColor)
                    }
                } else {
                    requireContext().getDrawable(R.drawable.bg_theme_style_chip)
                }
                setOnClickListener {
                    pushUndo()
                    if (state.contains(key)) state.remove(key) else state.add(key)
                    dirty = true
                    updateActionState()
                    onChange(state.toSet())
                    renderTab(tab)
                    refreshPreview()
                }
            }
            row.addView(tv, chipParams())
        }
        wrap.addView(row)
        return LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            addView(wrap, rowParams())
            addView(divider())
        }
    }

    // ---------------------------------------------------------------- 单键

    /** 可批量解除的按键级颜色字段：field -> 中文名。 */
    private val KEY_COLOR_FIELDS = listOf(
        "key_back_color" to "底色",
        "key_text_color" to "文字色",
        "key_symbol_color" to "符号色",
        "key_border_color" to "描边色",
        "hilited_key_back_color" to "按下底色",
        "hilited_key_text_color" to "按下文字色",
        "hilited_key_symbol_color" to "按下符号色",
    )

    /** 读一个键在某颜色字段上的自带值；没写就返回 null。 */
    private fun ownKeyColorOf(k: TextKeyboard.TextKey, field: String): String? {
        val v =
            when (field) {
                "key_back_color" -> k.keyBackColor
                "key_text_color" -> k.keyTextColor
                "key_symbol_color" -> k.keySymbolColor
                "key_border_color" -> k.keyBorderColor
                "hilited_key_back_color" -> k.hlKeyBackColor
                "hilited_key_text_color" -> k.hlKeyTextColor
                "hilited_key_symbol_color" -> k.hlKeySymbolColor
                else -> null
            }
        return v?.takeIf { it.isNotEmpty() }
    }

    /** 字母键：click 是单个 a–z。这类键的底色常来自字母调色板，批量解除会丢掉配色差异。 */
    private fun isLetterKey(k: TextKeyboard.TextKey): Boolean {
        val c = k.click
        return c.length == 1 && c[0].lowercaseChar() in 'a'..'z'
    }

    /** 本键盘里写了该颜色字段的键有几个；[keepLetters] 为真时跳过字母键。 */
    private fun countKeyFieldOverrides(field: String, keepLetters: Boolean = false): Int {
        val raw = ThemeManager.getKeyboard(keyboardName) ?: return 0
        return raw.rows.sumOf { row ->
            row.keys.count { k ->
                ownKeyColorOf(k, field) != null && !(keepLetters && isLetterKey(k))
            }
        }
    }

    /** 删掉这些键的该颜色字段，让它们回到「跟随配色」。 */
    private fun clearKeyFieldOverrides(field: String, keepLetters: Boolean = false): Int {
        val raw = ThemeManager.getKeyboard(keyboardName) ?: return 0
        pushUndo()
        var cleared = 0
        raw.rows.forEachIndexed { r, row ->
            row.keys.forEachIndexed { c, key ->
                if (ownKeyColorOf(key, field) != null && !(keepLetters && isLetterKey(key))) {
                    draft.setField(KeyPath(keyboardName, r, c), field, null)
                    cleared++
                }
            }
        }
        if (cleared > 0) onChange()
        return cleared
    }

    /** 批量解除按键自带颜色；底色额外提供「保留字母键」一档。 */
    /** 可批量解除的按键级字号字段：field -> 中文名。 */
    private val KEY_SIZE_FIELDS = listOf(
        "key_text_size" to "按键文字字号",
        "symbol_text_size" to "符号字号",
        "hint_text_size" to "提示字号",
    )

    /** 该键自己写的字号；没写则返回 null。 */
    private fun ownKeySizeOf(k: TextKeyboard.TextKey, field: String): Float? {
        val v = when (field) {
            "key_text_size" -> k.keyTextSize
            "symbol_text_size" -> k.symbolTextSize
            "hint_text_size" -> k.hintTextSize
            else -> 0f
        }
        return v.takeIf { it > 0f }
    }

    /** 本键盘里写了该字号字段的键有几个；[keepLetters] 为真时跳过字母键。 */
    private fun countKeySizeOverrides(field: String, keepLetters: Boolean = false): Int {
        val raw = ThemeManager.getKeyboard(keyboardName) ?: return 0
        return raw.rows.sumOf { row ->
            row.keys.count { k -> ownKeySizeOf(k, field) != null && !(keepLetters && isLetterKey(k)) }
        }
    }

    /** 删掉这些键的该字号字段，让它们回到全局字号。 */
    private fun clearKeySizeOverrides(field: String, keepLetters: Boolean = false): Int {
        val raw = ThemeManager.getKeyboard(keyboardName) ?: return 0
        pushUndo()
        var cleared = 0
        raw.rows.forEachIndexed { r, row ->
            row.keys.forEachIndexed { c, key ->
                if (ownKeySizeOf(key, field) != null && !(keepLetters && isLetterKey(key))) {
                    draft.setField(KeyPath(keyboardName, r, c), field, null)
                    cleared++
                }
            }
        }
        if (cleared > 0) onChange()
        return cleared
    }

    /** 弹出“解除哪些字号”选单；每项可选直接解除或保留字母键。 */
    private fun showDecoupleSizeDialog() {
        val groups = KEY_SIZE_FIELDS.map { it.first to countKeySizeOverrides(it.first) }.filter { it.second > 0 }
        if (groups.isEmpty()) {
            toast("本键盘没有按键自带字号")
            return
        }
        val labels = groups
            .map { (f, n) -> KEY_SIZE_FIELDS.first { it.first == f }.second + " · $n 处" }
            .toTypedArray()
        AlertDialog.Builder(requireContext())
            .setTitle("解除哪些字号？（解除后跟随全局字号）")
            .setItems(labels) { _, which ->
                val field = groups[which].first
                val n = clearKeySizeOverrides(field)
                renderTab(tab)
                toast("已解除 $n 处")
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /**
     * 该键该字号字段的**当前有效值**：草稿补丁优先，没有补丁才回退键盘自带值。
     *
     * 必须和写入端（[batchNumberRow] 的 onApply 写 draft）用同一份数据，
     * 否则拖完重建页面会从键盘原始 JSON 读回旧值，滑块弹回默认。
     */
    private fun effectiveKeySizeOf(path: KeyPath, k: TextKeyboard.TextKey, field: String): Float? {
        if (draft.hasField(path, field)) {
            val el = draft.rawField(path, field) ?: return null
            return (el as? JsonPrimitive)?.content?.toFloatOrNull()?.takeIf { it > 0f }
        }
        return ownKeySizeOf(k, field)
    }

    /**
     * 本键盘按键字号的**原始档位**：主题/键盘 JSON 里写死的原值 -> 该值的所有键路径。
     *
     * 分组只用原始值、不读草稿：拖动一档后，即使两个档位变成同一个字号，它们仍是两行、
     * 各管各的键，不会在重建时合并、重排或消失（用户要求「记录原始字号对应哪些按键」）。
     * 行的当前值另由 [effectiveKeySizeOf] 提供。
     */
    private fun sizeGroups(field: String): List<Pair<Float, List<KeyPath>>> {
        val raw = ThemeManager.getKeyboard(keyboardName) ?: return emptyList()
        val map = LinkedHashMap<Float, MutableList<KeyPath>>()
        raw.rows.forEachIndexed { r, row ->
            row.keys.forEachIndexed { c, key ->
                val v = ownKeySizeOf(key, field)
                if (v != null) map.getOrPut(v) { mutableListOf() }.add(KeyPath(keyboardName, r, c))
            }
        }
        return map.entries.map { it.key to it.value.toList() }.sortedBy { it.first }
    }

    private fun showDecoupleDialog() {
        val items = ArrayList<Triple<String, Boolean, Int>>()
        KEY_COLOR_FIELDS.forEach { (field, _) ->
            val all = countKeyFieldOverrides(field)
            if (all == 0) return@forEach
            if (field == "key_back_color") {
                val kept = countKeyFieldOverrides(field, keepLetters = true)
                if (kept in 1 until all) items.add(Triple(field, true, kept))
                items.add(Triple(field, false, all))
            } else if (field == "key_border_color" || field == "key_text_color") {
                val kept = countKeyFieldOverrides(field, keepLetters = true)
                if (kept in 1 until all) items.add(Triple(field, true, kept))
                items.add(Triple(field, false, all))
            } else {
                items.add(Triple(field, false, all))
            }
        }
        if (items.isEmpty()) {
            toast("本键盘没有自带的按键颜色")
            return
        }
        val labels =
            (
                items.map { (field, keepLetters, count) ->
                    val name = KEY_COLOR_FIELDS.first { it.first == field }.second
                    if (keepLetters) "$name（保留字母键 A–Z） · $count 处" else "$name · $count 处"
                } + "全部一起解除 · ${items.sumOf { it.third }} 处"
            ).toTypedArray()
        AlertDialog.Builder(requireContext())
            .setTitle("解除哪些颜色？（解除后跟随配色，可撤销）")
            .setItems(labels) { _, which ->
                val cleared =
                    if (which < items.size) {
                        val (field, keepLetters, _) = items[which]
                        clearKeyFieldOverrides(field, keepLetters)
                    } else {
                        items.sumOf { (field, keepLetters, _) -> clearKeyFieldOverrides(field, keepLetters) }
                    }
                renderTab(Tabs.KEY)
                toast("已解除 $cleared 处，改为跟随配色")
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun renderKeyTab() {
        content.addView(sectionTitle("按键"))
        // 键自带的颜色值会盖过配色里的同名项，这里提供批量解除的入口
        val fieldOverrides =
            KEY_COLOR_FIELDS
                .map { it.first to countKeyFieldOverrides(it.first) }
                .filter { it.second > 0 }
        content.addView(
            hint(
                if (fieldOverrides.isNotEmpty()) {
                    "本键盘有 ${fieldOverrides.sumOf { it.second }} 处按键自带显式颜色（调色板类主题的字母键就是），" +
                        "它们不跟随配色里的同名项。"
                } else {
                    "本键盘所有键都跟随配色，改一次全部一起变。"
                },
            ),
        )
        if (fieldOverrides.isNotEmpty()) {
            content.addView(
                plainRow("批量解除按键自带颜色 · 共 ${fieldOverrides.sumOf { it.second }} 处") {
                    showDecoupleDialog()
                },
                rowParams(),
            )
        }
        val sizeOverrides =
            KEY_SIZE_FIELDS
                .map { it.first to countKeySizeOverrides(it.first) }
                .filter { it.second > 0 }
        if (sizeOverrides.isNotEmpty()) {
            content.addView(
                plainRow("批量解除按键自带字号 · 共 ${sizeOverrides.sumOf { it.second }} 处") {
                    showDecoupleSizeDialog()
                },
                rowParams(),
            )
        }
        val path = selectedKey
        if (path == null) {
            content.addView(hint("点上面预览里的一个键，这里显示它所有可配置项；每项右边的 ↺ 恢复「继承」。"))
            return
        }
        val tk = ThemeManager.getKeyboard(path.keyboard)
            ?.rows?.getOrNull(path.row)?.keys?.getOrNull(path.column)
        content.addView(
            hint(
                (keyboardLabels[path.keyboard] ?: path.keyboard) +
                    " › 第 " + (path.row + 1) + " 行 › 第 " + (path.column + 1) + " 键",
            ),
        )
        if (tk != null) {
            val info = StringBuilder()
            info.append("click = ").append(tk.click.ifEmpty { "无" })
            if (tk.spacer) info.append("\n这是占位键（spacer），只占宽度不显示")
            val pop = runCatching { tk.popup }.getOrNull()
            if (!pop.isNullOrEmpty()) info.append("\n长按弹出 = ").append(pop.joinToString(" / "))
            info.append("\n气泡尺寸 = ")
                .append(style.popupKeyHeight).append(" × ")
                .append(style.popupWidth).append("（气泡区 ")
                .append(style.popupHeight).append("，圆角 ")
                .append(style.roundCorner).append("，间距 ")
                .append(style.horizontalGap).append("）")
            content.addView(hint(info.toString()))
        }

        content.addView(sectionTitle("文字"))
        content.addView(
            hint(
                "「显示文字」只在中文状态生效，「英文态显示」只在英文状态生效；留空 = 继承" +
                    "（显示按键本身的字符）。写下的文字会原样显示（中文态不再自动转大写），" +
                    "两者都只改显示，不改触发的按键。",
            ),
        )
        content.addView(keyTextRow("显示文字", path, "label", tk), rowParams())
        content.addView(keyTextRow("英文态显示", path, "ascii_label", tk), rowParams())

        content.addView(sectionTitle("颜色"))
        content.addView(hint("「继承」= 不写这个字段，跟着整套配色走；改成固定值后，整套配色再变它不会跟着变。"))
        for ((label, field) in keyColorFields()) {
            content.addView(keyColorRow(label, path, field), rowParams())
        }

        content.addView(sectionTitle("字号（sp，继承 = 跟随全局）"))
        for ((label, field) in keySizeFields()) {
            content.addView(keyNumberRow(label, path, field, 6f, 40f, 0.5f), rowParams())
        }

        content.addView(sectionTitle("位置微调（dp）"))
        for ((label, field) in keyOffsetFields()) {
            content.addView(keyNumberRow(label, path, field, -20f, 20f, 0.5f), rowParams())
        }

        content.addView(sectionTitle("形状"))
        content.addView(keyNumberRow("按键圆角", path, "round_corner", 0f, 24f, 1f, allowInherit = true), rowParams())
        content.addView(keyNumberRow("描边宽度", path, "key_border", 0f, 6f, 1f, allowInherit = true), rowParams())

        content.addView(sectionTitle("阴影"))
        content.addView(hint("半径要 > 0 且方向不为空才会画阴影；留空 = 继承键盘设置。"))
        content.addView(keyNumberRow("阴影半径", path, "key_shadow_radius", 0f, 16f, 1f), rowParams())
        content.addView(keyRawRow("阴影方向", path, "key_shadow_direction", "如 right,down 或 up"), rowParams())

        content.addView(sectionTitle("按范围批量改色"))
        content.addView(
            hint(
                "一次给同一范围内的所有键写同一个颜色。写的是键盘里的字面值（等于这些键各自" +
                    "「不再继承」），预览立刻可见，切配色也不会变。",
            ),
        )
        content.addView(batchRow("整行（第 " + (path.row + 1) + " 行）", SCOPE_ROW), rowParams())
        content.addView(batchRow("本键盘所有字母键", SCOPE_LETTERS), rowParams())
        content.addView(batchRow("本键盘所有功能键", SCOPE_FUNCS), rowParams())
        content.addView(batchRow("本键盘全部键", SCOPE_ALL), rowParams())
        content.addView(
            plainRow("清除本键盘所有按键的覆盖") {
                pushUndo()
                draft.patches.keys.filter { it.keyboard == keyboardName }.forEach { draft.clearAll(it) }
                onChange()
                renderTab(Tabs.KEY)
                toast("已清空本键盘的按键覆盖")
            },
            rowParams(),
        )

        content.addView(
            plainRow("清除这个键的全部覆盖") {
                pushUndo()
                draft.clearAll(path)
                onChange()
                renderTab(Tabs.KEY)
            },
            rowParams(),
        )
    }

    private fun keyColorFields(): List<Pair<String, String>> = listOf(
        "底色" to "key_back_color",
        "文字色" to "key_text_color",
        "符号色" to "key_symbol_color",
        "描边色" to "key_border_color",
        "按下底色" to "hilited_key_back_color",
        "按下文字色" to "hilited_key_text_color",
        "按下符号色" to "hilited_key_symbol_color",
    )

    private fun keySizeFields(): List<Pair<String, String>> = listOf(
        "文字字号" to "key_text_size",
        "符号字号" to "symbol_text_size",
        "提示字号" to "hint_text_size",
    )

    private fun keyOffsetFields(): List<Pair<String, String>> = listOf(
        "文字 X" to "key_text_offset_x",
        "文字 Y" to "key_text_offset_y",
        "上档 X" to "key_symbol_offset_x",
        "上档 Y" to "key_symbol_offset_y",
        "提示 X" to "key_hint_offset_x",
        "提示 Y" to "key_hint_offset_y",
    )

    /** 本键盘里符合范围的非 spacer 键。 */
    private fun keysInScope(scope: Int): List<KeyPath> {
        val kb = ThemeManager.getKeyboard(keyboardName) ?: return emptyList()
        val out = ArrayList<KeyPath>()
        kb.rows.forEachIndexed { rowIndex, row ->
            row.keys.forEachIndexed { colIndex, key ->
                if (key.spacer) return@forEachIndexed
                val click = runCatching { key.click }.getOrDefault("")
                val isLetter = click.length == 1 && click[0] in 'a'..'z'
                val take = when (scope) {
                    SCOPE_ROW -> selectedKey?.row == rowIndex
                    SCOPE_LETTERS -> isLetter
                    SCOPE_FUNCS -> !isLetter
                    else -> true
                }
                if (take) out.add(KeyPath(keyboardName, rowIndex, colIndex))
            }
        }
        return out
    }

    private fun batchRow(title: String, scope: Int): View {
        val targets = keysInScope(scope)
        val shown = if (targets.isEmpty()) "没有可改的键" else "${targets.size} 个键"
        return fieldRow(title, shown, null, onRestore = null) {
            if (targets.isEmpty()) {
                toast("这个范围里没有可改的键")
                return@fieldRow
            }
            val fields = arrayOf("按键底色", "按键文字色", "按下底色", "按键符号色")
            val jsonFields = arrayOf("key_back_color", "key_text_color", "hilited_key_back_color", "key_symbol_color")
            androidx.appcompat.app.AlertDialog.Builder(requireContext())
                .setTitle("$title · 改哪个颜色")
                .setItems(fields) { _, fi -> pickBatchColor(title, targets, jsonFields[fi]) }
                .show()
        }
    }

    private fun pickBatchColor(title: String, targets: List<KeyPath>, field: String) {
        val items = arrayOf("自定义颜色…", "引用配色里的色键…")
        androidx.appcompat.app.AlertDialog.Builder(requireContext())
            .setTitle("$title · $field")
            .setItems(items) { _, which ->
                if (which == 0) {
                    ColorPickerDialog.show(requireContext(), "$title · $field", 0xFF33363B.toInt()) { picked ->
                        applyBatch(targets, field, "0x" + String.format("%08x", picked))
                    }
                } else {
                    val keys = schemeNow()?.colors?.keys?.sorted() ?: emptyList()
                    if (keys.isEmpty()) {
                        toast("当前配色没有可引用的色键")
                        return@setItems
                    }
                    androidx.appcompat.app.AlertDialog.Builder(requireContext())
                        .setTitle("选一个色键")
                        .setItems(keys.toTypedArray()) { _, i -> applyBatch(targets, field, keys[i]) }
                        .show()
                }
            }
            .show()
    }

    private fun applyBatch(targets: List<KeyPath>, field: String, value: String) {
        pushUndo()
        for (p in targets) draft.setField(p, field, JsonPrimitive(value))
        onChange()
        renderTab(Tabs.KEY)
        toast("已写入 ${targets.size} 个键的 $field")
    }

    /**
     * 「动作」页：一个键的单击 / 长按 / 上滑 / 下滑 / 左滑 / 右滑。
     *
     * 动作值存在 `TextKey.behaviors`（序列化名 = 枚举名小写），主题 JSON 里
     * 就是 `click` / `long_click` / `swipe_up` … 这些 snake_case 字段。
     * 这里只读写「当前键自己写的那一份」，不动 preset_keys。
     */
    private fun renderActions() {
        val path = selectedKey
        val tk = path?.let {
            ThemeManager.getKeyboard(it.keyboard)?.rows?.getOrNull(it.row)?.keys?.getOrNull(it.column)
        }
        if (path == null || tk == null) {
            content.addView(sectionTitle("动作"))
            content.addView(
                hint("先在预览里点一个键，再回来这里改它的动作。"),
            )
            return
        }

        val keyboardLabel = keyboardLabels[path.keyboard] ?: path.keyboard
        content.addView(sectionTitle("动作"))
        content.addView(
            hint("$keyboardLabel › 第 ${path.row + 1} 行 › 第 ${path.column + 1} 键"),
        )
        if (tk.spacer) {
            content.addView(hint("这是占位空格键（spacer），改动作没有意义。"))
            return
        }

        content.addView(
            hint(
                "留空 = 不定义。可填三种：① preset_keys 里的键名（如 BackSpace、Info）；" +
                    "② 发按键的键码（如 a、space）；③ 苍竹动作（如 BambooRevert、BambooAbout，必须用 text 语义才会生效）。",
            ),
        )

        ACTIONS.forEach { (behavior, label) ->
            val field = behavior.name.lowercase()
            val own = rawText(path, field)
            val effective = tk.behaviors[behavior].orEmpty()
            val shown = when {
                own != null && own.isNotEmpty() -> own
                effective.isNotEmpty() -> "继承：$effective"
                else -> "继承（未定义）"
            }
            content.addView(
                fieldRow(
                    title = label,
                    value = shown,
                    swatch = null,
                    restoreEnabled = own != null,
                    onRestore = {
                        if (own != null) {
                            pushUndo()
                            draft.removeField(path, field)
                            onChange()
                            renderTab(Tabs.ACTIONS)
                        }
                    },
                ) {
                    showActionPicker(path, field, label, own ?: "")
                },
            )
            content.addView(divider())
        }

        // ---- 长按弹窗（popup）----
        // popup 与 long_click 是两套机制：长按有 long_click 就执行动作，
        // 没有才会弹出这个列表。列表项是纯字符串，命中 preset_keys 名字才等于「命令」。
        val popupItems = popupItemsOf(path, tk)
        val popupOverridden = draft.rawField(path, "popup") != null
        content.addView(
            LinearLayout(requireContext()).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    sectionTitle("长按弹窗"),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                )
                addView(
                    TextView(requireContext()).apply {
                        text = "↺"
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                        setTextColor(
                            if (popupOverridden) subColor else (subColor and 0x00FFFFFF) or 0x66000000,
                        )
                        setPadding(0, dp(12), dp(16), dp(2))
                        if (popupOverridden) {
                            setOnClickListener {
                                pushUndo()
                                draft.removeField(path, "popup")
                                onChange()
                                renderTab(Tabs.ACTIONS)
                            }
                        }
                    },
                )
            },
        )
        content.addView(
            hint(
                "长按这个键弹出的候选列表，共 ${popupItems.size} 项。" +
                    "每项是一条字符串：普通文字，或 preset_keys 里的键名（如 BaiduSearch、ZiTools）。" +
                    "行尾 ↺ 删掉这一项；标题右侧 ↺ 把整套还原成主题默认。",
            ),
        )
        popupItems.forEachIndexed { index, item ->
            content.addView(
                popupRow(
                    title = "${index + 1}. ${popupItemLabel(item)}　·　${popupItemTypeName(item)}",
                    canRestore = true,
                    onClick = { showPopupItemEditor(path, index, item) },
                    onRestore = {
                        val next = popupItems.toMutableList()
                        next.removeAt(index)
                        writePopupItems(path, next)
                    },
                ),
            )
        }
        content.addView(plainRow("+ 添加一项") { showPopupItemEditor(path, popupItems.size, "") })
    }

    private fun showActionPicker(path: KeyPath, field: String, label: String, current: String) {
        val presetKeys = runCatching { ThemeManager.activeTheme.presetKeys.keys.sorted() }
            .getOrDefault(emptyList())
        val options = ArrayList<String>()
        val values = ArrayList<String?>()
        options.add("（清空：不定义）")
        values.add(null)
        BambooTokens.fixed.forEach { token ->
            options.add("苍竹动作：$token")
            values.add(token)
        }
        presetKeys.forEach { name ->
            options.add("预设键：$name")
            values.add(name)
        }

        AlertDialog.Builder(requireContext())
            .setTitle("$label：选一个动作")
            .setItems(options.toTypedArray()) { _, which ->
                val picked = values[which]
                pushUndo()
                if (picked.isNullOrEmpty()) {
                    draft.removeField(path, field)
                } else {
                    draft.setField(path, field, JsonPrimitive(picked))
                }
                onChange()
                renderTab(Tabs.ACTIONS)
            }
            .setNeutralButton("手填…") { _, _ ->
                val input = EditText(requireContext()).apply {
                    setText(current)
                    setHint("例如 BambooRevert / BackSpace / a")
                    setSingleLine()
                    setPadding(dp(20), dp(12), dp(20), dp(12))
                }
                AlertDialog.Builder(requireContext())
                    .setTitle("$label：手填动作")
                    .setView(input)
                    .setPositiveButton("确定") { _, _ ->
                        val text = input.text?.toString()?.trim().orEmpty()
                        pushUndo()
                        if (text.isEmpty()) {
                            draft.removeField(path, field)
                        } else {
                            draft.setField(path, field, JsonPrimitive(text))
                        }
                        onChange()
                        renderTab(Tabs.ACTIONS)
                    }
                    .setNegativeButton("取消", null)
                    .show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun rawText(path: KeyPath, field: String): String? =
        draft.rawField(path, field)?.let { el ->
            runCatching { el.toString().trim('"') }.getOrNull()
        }

    /** 取键盘里的原始键对象（编辑弹窗里要用）。 */
    private fun keyOf(path: KeyPath): TextKey? =
        ThemeManager.getKeyboard(path.keyboard)?.rows?.getOrNull(path.row)?.keys?.getOrNull(path.column)

    /** 当前键的 popup 列表：草稿里有覆盖就用覆盖，否则用主题原值。 */
    private fun popupItemsOf(path: KeyPath, tk: TextKey?): List<String> {
        val raw = draft.rawField(path, "popup")
        if (raw is JsonArray) {
            return raw.mapNotNull { (it as? JsonPrimitive)?.content?.takeIf { text -> text.isNotEmpty() } }
        }
        return tk?.popup ?: emptyList()
    }

    private fun presetOfPopupItem(item: String) =
        runCatching { ThemeManager.activeTheme.presetKeys[item] }.getOrNull()

    /** popup 项显示成什么字：预设键优先 popupLabel，其次 label；图标名就退回原名。 */
    private fun popupItemLabel(item: String): String {
        val preset = presetOfPopupItem(item) ?: return item
        // PresetKey.label 是 LabelSegment 列表（不是字符串），这里只用 popupLabel 兜底到键名。
        val label = preset.popupLabel.ifEmpty { item }
        return if (label.startsWith("ic@")) item else label
    }

    private fun popupItemTypeName(item: String): String {
        val preset = presetOfPopupItem(item) ?: return "字符"
        return if (preset.command == "run") "命令（预设键 $item）" else "预设键 $item"
    }

    private fun writePopupItems(path: KeyPath, items: List<String>) {
        pushUndo()
        if (items.isEmpty()) {
            draft.removeField(path, "popup")
        } else {
            draft.setField(path, "popup", JsonArray(items.map { JsonPrimitive(it) }))
        }
        onChange()
        renderTab(Tabs.ACTIONS)
    }

    /** 编辑一条 popup：手填文字，或直接选 preset_keys 里的键名。 */
    private fun showPopupItemEditor(path: KeyPath, index: Int, current: String) {
        val presets = runCatching { ThemeManager.activeTheme.presetKeys.keys.sorted() }.getOrDefault(emptyList())
        val options = ArrayList<String>()
        val values = ArrayList<String>()
        options.add("手填文字…")
        values.add("")
        presets.forEach {
            options.add("预设键：$it")
            values.add(it)
        }
        val items = popupItemsOf(path, keyOf(path)).toMutableList()
        val builder = AlertDialog.Builder(requireContext())
            .setTitle(if (current.isEmpty()) "添加一项" else "第 ${index + 1} 项：${popupItemLabel(current)}")
            .setItems(options.toTypedArray()) { _, which ->
                val picked = values.getOrNull(which).orEmpty()
                if (picked.isEmpty()) {
                    editPopupText(path, index, current)
                } else {
                    if (index < items.size) items[index] = picked else items.add(picked)
                    writePopupItems(path, items)
                }
            }
            .setNegativeButton("取消", null)
        if (current.isNotEmpty()) {
            builder.setNeutralButton("删除") { _, _ ->
                if (index < items.size) items.removeAt(index)
                writePopupItems(path, items)
            }
        }
        builder.show()
    }

    private fun editPopupText(path: KeyPath, index: Int, prefill: String) {
        val input = EditText(requireContext()).apply {
            setText(prefill)
            setHint("文字，或预设键名（如 BaiduSearch）")
            setSingleLine()
            setPadding(dp(20), dp(12), dp(20), dp(12))
        }
        AlertDialog.Builder(requireContext())
            .setTitle(if (prefill.isEmpty()) "添加一项" else "第 ${index + 1} 项")
            .setView(input)
            .setPositiveButton("确定") { _, _ ->
                val text = input.text?.toString()?.trim().orEmpty()
                if (text.isEmpty()) {
                    toast("不能为空")
                } else {
                    val items = popupItemsOf(path, keyOf(path)).toMutableList()
                    if (index < items.size) items[index] = text else items.add(text)
                    writePopupItems(path, items)
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /**
     * 该键在键盘 JSON 里**本来就写着**的颜色值（通常是 zmu_q 这类色键名）。
     * 调色板主题的键会自己指定底色，这里必须能读出来，
     * 否则按键页会把「用专属变量」误显示成「继承」。
     */
    private fun ownColorValue(path: KeyPath, field: String): String? {
        val tk = ThemeManager.getKeyboard(path.keyboard)
            ?.rows?.getOrNull(path.row)?.keys?.getOrNull(path.column) ?: return null
        val v = when (field) {
            "key_back_color" -> tk.keyBackColor
            "key_text_color" -> tk.keyTextColor
            "key_symbol_color" -> tk.keySymbolColor
            "key_border_color" -> tk.keyBorderColor
            "hilited_key_back_color" -> tk.hlKeyBackColor
            "hilited_key_text_color" -> tk.hlKeyTextColor
            "hilited_key_symbol_color" -> tk.hlKeySymbolColor
            else -> ""
        }
        return v.takeIf { it.isNotEmpty() }
    }

    private fun hexColor(c: Int?): String = c?.let { String.format("#%08X", it) } ?: ""

    private fun keyColorRow(title: String, path: KeyPath, field: String): View {
        val raw = rawText(path, field)
        val patched = draft.hasField(path, field)
        val own = ownColorValue(path, field)
        // 三层优先级：自定义 > 键自带变量 > 跟随配色
        val custom = if (patched && !raw.isNullOrEmpty()) {
            runCatching { parseColor(raw) }.getOrNull()
        } else {
            null
        }
        val inherited = !patched && own == null
        val sourceKey = field
        val resolverNow = runCatching { draftResolver() }.getOrNull()
        val effective = custom
            ?: own?.let { runCatching { resolverNow?.getColor(it) }.getOrNull() }
            ?: runCatching { resolverNow?.getColor(sourceKey) }.getOrNull()
        val valueText = when {
            custom != null -> hexColor(custom) + "（自定义）"
            patched -> "跟随配色 · $sourceKey " + hexColor(effective)
            own != null -> "自带 $own " + hexColor(effective) + "（来自键盘）"
            else -> "跟随配色 · $sourceKey " + hexColor(effective)
        }
        return fieldRow(
            title = title,
            value = valueText,
            swatch = effective,
            swatchDashed = inherited,
            // ↺ = 撤销本行的改动，回到键盘原本的值（可能是 zmu_q 这类色键）
            onRestore = {
                pushUndo()
                draft.removeField(path, field)
                onChange()
                renderTab(Tabs.KEY)
            },
            onValueClick = if (inherited) ({ jumpToColorKey(sourceKey) }) else null,
            // 下面 onClick 的菜单第一项始终是「跟随配色」，用来把自带变量或自定义值清掉
            onClick = {
                // 已经是自定义颜色 → 点整行直接开取色器，不再多一层弹窗
                if (custom != null) {
                    ColorPickerDialog.show(requireContext(), title, custom) { picked ->
                        pushUndo()
                        draft.setField(path, field, JsonPrimitive("0x" + String.format("%08x", picked)))
                        onChange()
                        renderTab(Tabs.KEY)
                    }
                } else {
                    val items = arrayOf(
                        if (own != null) "跟随配色（不用这个键自带的 $own）" else "继承（跟随整套配色）",
                        "指定配色里的色键…",
                        "自定义颜色…",
                    )
                    androidx.appcompat.app.AlertDialog.Builder(requireContext())
                        .setTitle(title)
                        .setItems(items) { _, which ->
                            when (which) {
                                0 -> {
                                    pushUndo()
                                    // null = 从键盘 JSON 里删掉这个字段 → 真正回落到配色
                                    draft.setField(path, field, null)
                                    onChange()
                                    renderTab(Tabs.KEY)
                                }

                                1 -> {
                                    val scheme = schemeNow()
                                    val keys = scheme?.colors?.keys?.sorted() ?: emptyList()
                                    if (keys.isEmpty()) {
                                        toast("当前配色没有可引用的色键")
                                        return@setItems
                                    }
                                    androidx.appcompat.app.AlertDialog.Builder(requireContext())
                                        .setTitle("选一个色键")
                                        .setItems(keys.toTypedArray()) { _, i ->
                                            pushUndo()
                                            draft.setField(path, field, JsonPrimitive(keys[i]))
                                            onChange()
                                            renderTab(Tabs.KEY)
                                        }
                                        .show()
                                }

                                else -> {
                                    ColorPickerDialog.show(
                                        requireContext(),
                                        title,
                                        effective ?: 0xFF000000.toInt(),
                                    ) { picked ->
                                        pushUndo()
                                        draft.setField(path, field, JsonPrimitive("0x" + String.format("%08x", picked)))
                                        onChange()
                                        renderTab(Tabs.KEY)
                                    }
                                }
                            }
                        }
                        .show()
                }
            },
        )
    }

    /** 字符串字段的行编辑器（留空 = 继承）。 */
    private fun keyRawRow(title: String, path: KeyPath, field: String, placeholder: String): View {
        val raw = rawText(path, field)
        return fieldRow(
            title = title,
            value = raw ?: "继承",
            swatch = null,
            onRestore = {
                pushUndo()
                draft.removeField(path, field)
                onChange()
                renderTab(Tabs.KEY)
            },
        ) {
            val input = android.widget.EditText(requireContext()).apply {
                setText(raw ?: "")
                hint = "留空 = 继承（$placeholder）"
                setPadding(dp(20), dp(12), dp(20), dp(12))
            }
            androidx.appcompat.app.AlertDialog.Builder(requireContext())
                .setTitle(title)
                .setView(input)
                .setPositiveButton("确定") { _, _ ->
                    val text = input.text.toString().trim()
                    pushUndo()
                    if (text.isEmpty()) {
                        draft.removeField(path, field)
                    } else {
                        draft.setField(path, field, JsonPrimitive(text))
                    }
                    onChange()
                    renderTab(Tabs.KEY)
                }
                .setNegativeButton("取消", null)
                .show()
        }
    }

    /**
     * 显示文字的行编辑器：写 label / ascii_label，留空 = 继承（显示按键原本的字符）。
     *
     * 只改显示、不改 click；原字段的分段带样式时保留第一段的样式，只替换文字。
     */
    private fun keyTextRow(title: String, path: KeyPath, field: String, tk: TextKey?, afterTab: Int = Tabs.KEY): View {
        val raw = draft.rawField(path, field)
        val rawSegs = raw?.let {
            runCatching { LabelSpecParser.parseElement(it, field, allowString = true) }.getOrNull()
        }.orEmpty()
        val themeSegs = when (field) {
            "label" -> tk?.label.orEmpty()
            "ascii_label" -> tk?.asciiLabel.orEmpty()
            else -> emptyList()
        }
        val sourceSegs = if (raw != null) rawSegs else themeSegs
        // 已经改过就读补丁里的文字，没改过就读这个键当前实际会显示的文字
        val current = if (raw != null) rawSegs.joinToString("") { it.text } else keyShownText(tk, field, path.keyboard)
        // 布局页的编辑也走 LayoutHistory，保证「撤销」能回退布局里的文字改动；
        // 其它页签仍用旧的通用 Snapshot 栈。
        fun recordEdit(desc: String, block: () -> Unit) {
            val history = layoutHistory
            if (afterTab == Tabs.LAYOUT && history != null) {
                history.edit(desc) { block(); true }
            } else {
                pushUndo()
                block()
            }
        }
        return fieldRow(
            title = title,
            value = current.ifEmpty { "继承" },
            swatch = null,
            onRestore = {
                if (draft.hasField(path, field)) {
                    recordEdit("恢复$title") { draft.removeField(path, field) }
                    onChange()
                    renderTab(afterTab)
                } else {
                    toast("已经是继承")
                }
            },
        ) {
            val input = EditText(requireContext()).apply {
                setText(current)
                hint = "留空 = 继承（当前显示「$current」）"
                setPadding(dp(20), dp(12), dp(20), dp(12))
            }
            AlertDialog.Builder(requireContext())
                .setTitle(title)
                .setView(input)
                .setPositiveButton("确定") { _, _ ->
                    val text = input.text.toString().trim()
                    // 原样确认继承下来的显示时不必写补丁，免得无意义地覆盖主题
                    if (raw == null && text == current) {
                        toast("没有变化")
                        return@setPositiveButton
                    }
                    recordEdit("修改$title") {
                        if (text.isEmpty()) {
                            draft.removeField(path, field)
                        } else {
                            // 必须写成 JsonObject：TextKeySerializer 解析 label/ascii_label 时
                            // allowString=false，裸字符串会抛异常并被 ThemeDraft 的 runCatching 吞掉，
                            // 表现就是「行值变了、预览和真键盘都没变」。
                            // 原分段带样式时保留第一段的颜色/缩放/粗细/对齐，只替换文字。
                            val seg = sourceSegs.firstOrNull()
                            draft.setField(
                                path, field,
                                buildJsonObject {
                                    put("text", JsonPrimitive(text))
                                    seg?.color?.let { put("color", JsonPrimitive(it)) }
                                    seg?.scale?.let { put("scale", JsonPrimitive(it)) }
                                    if (seg?.bold == true) put("bold", JsonPrimitive(true))
                                    seg?.align?.let { put("align", JsonPrimitive(it.name.lowercase())) }
                                    seg?.valign?.let { put("valign", JsonPrimitive(it.name.lowercase())) }
                                },
                            )
                        }
                    }
                    onChange()
                    renderTab(afterTab)
                }
                .setNegativeButton("取消", null)
                .show()
        }
    }

    /**
     * 该键在对应状态下实际显示的文字，优先级与 Key.getLabelSegments() 对齐：
     * 主题自带的 label / ascii_label → 英文态先退到 label → preset_keys 的动作标签 → click 本身。
     * 中文态且键盘声明 label_transform=uppercase 时，动作通道的单字会被转成大写。
     */
    private fun keyShownText(tk: TextKey?, field: String, keyboardName: String): String {
        if (tk == null) return ""
        val ascii = field == "ascii_label"
        val own = (if (ascii) tk.asciiLabel else tk.label).joinToString("") { it.text }
        if (own.isNotEmpty()) return own
        if (ascii) {
            // 英文态没有 ascii_label 时会退到中文 label
            tk.label.joinToString("") { it.text }.takeIf { it.isNotEmpty() }?.let { return it }
        }
        val click = tk.click.orEmpty().trim()
        if (click.isEmpty()) return ""
        val preset = ThemeManager.activeTheme.presetKeys[click]
        val presetText = (if (ascii) preset?.asciiLabel else preset?.label).orEmpty().joinToString("") { it.text }
        val text = presetText.ifEmpty { click }
        // 大写变换只作用于动作标签的单字，layout 层显式写的 label 不经过它
        if (!ascii && text.length == 1 &&
            ThemeManager.getKeyboard(keyboardName)?.labelTransform == TextKeyboard.LabelTransform.UPPERCASE
        ) {
            return text.uppercase()
        }
        return text
    }

    /**
     * 按键自带字号的档位滑块：与 sliderRow 同一套排版，拖动结束后把该档所有键一起写成新值。
     *
     * [onReset] 不为 null 时显示 ↺；它的语义是「恢复这些键在主题里的原始字号」，
     * 由调用方按原始键盘逐键写回（有原值写原值、没有则删掉覆盖），
     * 不能用「打开编辑器时的显示值」当原点——那正是之前点了没反应的原因。
     */
    private fun batchNumberRow(
        title: String,
        value: Float,
        min: Float,
        max: Float,
        step: Float,
        origin: Float? = null,
        onReset: (() -> Unit)? = null,
        onApply: (Float) -> Unit,
    ): View {
        val wrap = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(6), dp(16), dp(2))
        }
        val head = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val name = TextView(requireContext()).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(textColor)
        }
        val valView = TextView(requireContext()).apply {
            // 标题保留「原始字号」这一档的身份；当前值在右侧，改动后用 → 标出。
            text = if (origin != null && value != origin) "→ ${fmt(value)}" else fmt(value)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(accentColor)
            gravity = Gravity.END
        }
        head.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(
            valView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        wrap.addView(head)

        val steps = (((max - min) / step).toInt()).coerceAtLeast(1)
        var pending = value
        val bar = SeekBar(requireContext()).apply {
            this.max = steps
            progress = (((value - min) / step).toInt()).coerceIn(0, steps)
        }
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                pending = min + progress * step
                valView.text = if (origin != null && pending != origin) "→ ${fmt(pending)}" else fmt(pending)
            }

            override fun onStartTrackingTouch(bar: SeekBar) = Unit

            override fun onStopTrackingTouch(bar: SeekBar) {
                if (pending != value) onApply(pending)
            }
        })
        wrap.addView(
            bar,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(26)),
        )

        // ↺：把这些键恢复成主题原始字号（调用方逐键写回，见 onReset 说明）。
        if (onReset != null) {
            head.addView(
                TextView(requireContext()).apply {
                    text = "↺"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    setTextColor(subColor)
                    gravity = Gravity.CENTER
                    setPadding(dp(10), 0, 0, 0)
                    setOnClickListener { onReset() }
                },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
        }
        return LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            addView(wrap, rowParams())
            addView(divider())
        }
    }

    private fun keyNumberRow(
        title: String,
        path: KeyPath,
        field: String,
        min: Float,
        max: Float,
        step: Float,
        allowInherit: Boolean = true,
    ): View {
        val raw = rawText(path, field)
        val shown = if (raw.isNullOrEmpty() || raw == "-1" || raw == "-1.0") {
            if (allowInherit) "继承" else "0"
        } else {
            raw
        }
        return fieldRow(title, shown, null, onRestore = if (allowInherit) {
            {
                pushUndo()
                draft.clearField(path, field)
                onChange()
                renderTab(Tabs.KEY)
            }
        } else {
            null
        }) {
            val input = android.widget.EditText(requireContext()).apply {
                setText(if (shown == "继承") "" else shown)
                hint = "留空 = 继承"
                setPadding(dp(20), dp(12), dp(20), dp(12))
            }
            androidx.appcompat.app.AlertDialog.Builder(requireContext())
                .setTitle(title)
                .setView(input)
                .setPositiveButton("确定") { _, _ ->
                    val text = input.text.toString().trim()
                    pushUndo()
                    if (text.isEmpty()) {
                        draft.clearField(path, field)
                    } else {
                        val v = text.toFloatOrNull()
                        if (v == null) {
                            toast("请输入数字")
                            return@setPositiveButton
                        }
                        val clamped = v.coerceIn(min, max)
                        draft.setField(
                            path, field,
                            JsonPrimitive(if (clamped % (step * 10) == 0f) clamped.toInt() else clamped),
                        )
                    }
                    onChange()
                    renderTab(Tabs.KEY)
                }
                .setNegativeButton("取消", null)
                .show()
        }
    }

    /** 通用「标题 + 值 + ↺」行。 */
    private fun fieldRow(
        title: String,
        value: String,
        swatch: Int?,
        onRestore: (() -> Unit)?,
        swatchDashed: Boolean = false,
        restoreEnabled: Boolean = true,
        onValueClick: (() -> Unit)? = null,
        onClick: () -> Unit,
    ): View {
        val line = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), 0, dp(16), 0)
            minimumHeight = dp(44)
        }
        line.addView(
            TextView(requireContext()).apply {
                text = title
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(textColor)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        line.addView(
            TextView(requireContext()).apply {
                text = value
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(if (onValueClick != null) 0xFF8AB4F8.toInt() else subColor)
                gravity = Gravity.END
                setPadding(0, 0, dp(10), 0)
                if (onValueClick != null) {
                    setOnClickListener { onValueClick() }
                }
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        if (swatch != null) {
            line.addView(
                View(requireContext()).apply {
                    background = GradientDrawable().apply {
                        cornerRadius = dp(7).toFloat()
                        setColor(swatch)
                        // 继承来的颜色用虚线框：一眼能看出「它不是这个键自己的」
                        if (swatchDashed) {
                            setStroke(dp(1), 0xCCFFFFFF.toInt(), dp(3).toFloat(), dp(2).toFloat())
                        } else {
                            setStroke(dp(1), 0x44FFFFFF)
                        }
                    }
                },
                LinearLayout.LayoutParams(dp(28), dp(28)),
            )
        }
        if (onRestore != null) {
            line.addView(
                TextView(requireContext()).apply {
                    text = "↺"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    setTextColor(
                        if (restoreEnabled) subColor else (subColor and 0x00FFFFFF) or 0x66000000,
                    )
                    gravity = Gravity.CENTER
                    setPadding(dp(10), 0, 0, 0)
                    if (restoreEnabled) {
                        setOnClickListener { onRestore() }
                    }
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT),
            )
        }
        line.setOnClickListener { onClick() }
        return LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            addView(line, rowParams())
            addView(divider())
        }
    }

    private fun plainRow(title: String, onClick: () -> Unit): View {
        val line = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), 0, dp(16), 0)
            minimumHeight = dp(46)
        }
        line.addView(
            TextView(requireContext()).apply {
                text = title
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(0xFFE0857A.toInt())
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        line.setOnClickListener { onClick() }
        return LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            addView(line, rowParams())
            addView(divider())
        }
    }

    /** popup 列表行：左边点进去改，右边 ↺ 删掉这一项。 */
    private fun popupRow(
        title: String,
        canRestore: Boolean,
        onClick: () -> Unit,
        onRestore: () -> Unit,
    ): View {
        val line = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), 0, dp(16), 0)
            minimumHeight = dp(46)
        }
        line.addView(
            TextView(requireContext()).apply {
                text = title
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(0xFFE0857A.toInt())
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        line.addView(
            TextView(requireContext()).apply {
                text = "↺"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTextColor(if (canRestore) subColor else (subColor and 0x00FFFFFF) or 0x66000000)
                setPadding(dp(12), 0, 0, 0)
                if (canRestore) setOnClickListener { onRestore() }
            },
        )
        line.setOnClickListener { onClick() }
        return LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            addView(line, rowParams())
            addView(divider())
        }
    }

    private fun schemeNow(): com.osfans.trime.data.theme.model.ColorScheme? =
        schemes.firstOrNull { it.id == schemeId } ?: schemes.firstOrNull()

    /** 用草稿主题+当前配色建一个取色器，拿「这个键实际会显示成什么颜色」。 */
    private fun draftResolver(): com.osfans.trime.data.theme.ThemeResourceResolver? = runCatching {
        val base = ThemeManager.activeTheme
        val theme = base.copy(generalStyle = style, colorSchemes = schemes.toList())
        val scheme = schemeNow() ?: com.osfans.trime.data.theme.model.ColorScheme("default", emptyMap())
        com.osfans.trime.data.theme.ThemeResourceResolver(theme, scheme)
    }.getOrNull()

    /** 跳到「配色」页并高亮某个色键（按键页「继承」的来源）。 */
    private fun jumpToColorKey(colorKey: String) {
        val group = colorGroups().firstOrNull { g -> g.second.any { it.first == colorKey } }
        if (group == null) {
            toast("配色里没有 $colorKey 这一项")
            return
        }
        expandedColorGroups.add(group.first)
        highlightColorKey = colorKey
        renderTab(Tabs.COLORS)
        toast("改 $colorKey 会同时影响所有继承它的按键")
    }

    // ---------------------------------------------------------------- 布局

    private fun layoutBase(): TextKeyboard? = runCatching { ThemeManager.getKeyboard(keyboardName) }.getOrNull()

    private fun layoutEditor(): LayoutEditor? {
        val base = layoutBase() ?: return null
        return LayoutEditor(keyboardName, draft.keyboardOverride ?: base)
    }

    private fun keyChipLabel(k: TextKey): String = when {
        k.spacer -> "空白"
        k.label.isNotEmpty() -> k.label.joinToString("") { it.text }.ifBlank { k.click }
        k.click.isNotBlank() -> k.click
        else -> "?"
    }

    // ---------------------------------------------------------------- 布局页控制器（P2）

    private var layoutTabController: LayoutTabController? = null

    /** 布局页专属撤销栈（S5）：只记录本键盘的布局/patch，不碰配色等其它页签。 */
    private var layoutHistory: LayoutHistory? = null

    private fun patchedKey(path: KeyPath): TextKey? {
        val base = layoutBase() ?: return null
        return runCatching {
            draft.patchedKeyboard(base).rows.getOrNull(path.row)?.keys?.getOrNull(path.column)
        }.getOrNull()
    }

    private fun showLayoutKeyboardPicker() {
        val kbNames = ThemeManager.keyboardNames.ifEmpty { listOf("default") }.sortedBy { keyboardOrder(it) }
        showPickerOverlay(
            "选择键盘",
            kbNames.map { PickerItem(keyboardLabels[it] ?: it, it == keyboardName) },
        ) { index ->
            val name = kbNames.getOrNull(index) ?: return@showPickerOverlay
            keyboardName = name
            draft.keyboardName = name
            layoutHistory = LayoutHistory(draft, name)
            layoutTabController?.clearRowPins()
            ThemeStylePrefs.previewKeyboard = name
            selectedKey = null
            layoutSelection.clear()
            rebuildChips()
            refreshPreview()
            renderTab(Tabs.LAYOUT, keepScroll = false)
        }
    }

    private fun layoutController(): LayoutTabController = layoutTabController ?: LayoutTabController(
        requireContext(),
        object : LayoutTabController.Host {
            override val draft: ThemeDraft get() = this@ThemeStyleFragment.draft
            override val keyboardName: String get() = this@ThemeStyleFragment.keyboardName
            override var selectedKey: KeyPath?
                get() = this@ThemeStyleFragment.selectedKey
                set(value) { this@ThemeStyleFragment.selectedKey = value }
            override val selection: LinkedHashSet<KeyPath> get() = layoutSelection
            override val content: LinearLayout get() = this@ThemeStyleFragment.content

            override fun dp(v: Int): Int = this@ThemeStyleFragment.dp(v)
            override fun fmt(v: Float): String = this@ThemeStyleFragment.fmt(v)
            override fun toast(msg: String) = this@ThemeStyleFragment.toast(msg)
            override fun keyboardNames(): List<String> =
                ThemeManager.keyboardNames.ifEmpty { listOf("default") }.sortedBy { keyboardOrder(it) }
            override fun keyboardLabel(name: String): String = keyboardLabels[name] ?: name
            override fun layoutBase(): TextKeyboard? = this@ThemeStyleFragment.layoutBase()
            override fun originalKeyboard(name: String): TextKeyboard? =
                // 主题加载时 preset_keyboards 被摘到 keyboardJsons 并把字段清空，
                // 这里必须读原始键盘仓库，不能读 activeTheme.presetKeyboards（恒空）。
                runCatching { ThemeManager.getKeyboard(name) }.getOrNull()
            override fun layoutEditor(): LayoutEditor? = this@ThemeStyleFragment.layoutEditor()
            override fun runOp(block: (LayoutOps) -> Boolean) = runLayoutOp(block)
        override fun rowWeights(): List<Float> = layoutOps()?.rowWeights() ?: emptyList()
            override fun pickKeyboard() = showLayoutKeyboardPicker()
            override fun keyChipLabel(key: TextKey): String = this@ThemeStyleFragment.keyChipLabel(key)
            override fun keyTextRowFor(path: KeyPath, field: String, title: String): View =
                keyTextRow(title, path, field, patchedKey(path), Tabs.LAYOUT)
            override fun openKeyTabFor(path: KeyPath) {
                selectedKey = path
                renderTab(Tabs.KEY, keepScroll = false)
            }
            override fun confirmRestore() = confirmRestoreLayout()
            override fun confirmClear() = confirmClearLayout()
            override fun applySelection(paths: Collection<KeyPath>) {
                layoutSelection.clear()
                layoutSelection.addAll(paths)
                selectedKey = paths.lastOrNull()
                syncLayoutSelection()
                renderTab(Tabs.LAYOUT, keepScroll = true)
            }
            override fun clearSelection() {
                layoutSelection.clear()
                selectedKey = null
                syncLayoutSelection()
                renderTab(Tabs.LAYOUT, keepScroll = true)
            }
            override fun refreshPreview() = this@ThemeStyleFragment.refreshPreview()
        },
    ).also { layoutTabController = it }

    // ---------------------------------------------------------------- 布局页多选/画布（P2）

    /** 画布键边界：几何取预览缓存的 rect，label 取本次渲染算好的表。 */
    private fun layoutKeyBounds(): List<EditorKeyBounds> {
        val paths = preview.displayedKeyPaths
        val rects = preview.lastKeyRects
        val count = minOf(paths.size, rects.size)
        val normal = (0 until count).map { index ->
            EditorKeyBounds(paths[index], rects[index], layoutLabels[paths[index]].orEmpty())
        }
        // 空白键（spacer）不在 displayedKeyPaths 里，单独补上，让它们也能被选中、调宽度。
        val spacers = preview.lastSpacerRects.map { (path, rect) ->
            EditorKeyBounds(path, rect, "空白")
        }
        return normal + spacers
    }

    private fun syncLayoutSelection() {
        layoutOverlay.selected = layoutSelection.toSet()
        preview.selectedKey = selectedKey
        preview.invalidate()
        layoutOverlay.invalidate()
    }

    private fun buildLayoutLabels(editor: LayoutEditor): Map<KeyPath, String> {
        val out = HashMap<KeyPath, String>()
        editor.rows.forEachIndexed { r, row ->
            row.keys.forEachIndexed { c, key ->
                out[KeyPath(keyboardName, r, c)] = keyShownText(key, "label", keyboardName)
            }
        }
        return out
    }

    private fun layoutOps(): LayoutOps? {
        val base = layoutBase() ?: return null
        return LayoutOps(draft, base)
    }

    /** 拖拽/交换落点统一入口：LayoutHistory 一步快照 + 重建。 */
    private fun runLayoutOp(block: (LayoutOps) -> Boolean) {
        val ops = layoutOps() ?: return
        val history = layoutHistory ?: return
        if (!history.edit("布局编辑") { block(ops) }) return
        // 不动选中状态：调宽度/高度/间隙后要停在原来的键上，面板不跳走。
        // 结构变化（拖拽/交换）由调用方先清选中，避免坐标错位。
        dirty = true
        updateActionState()
        refreshPreview()
        renderTab(Tabs.LAYOUT, keepScroll = true)
    }

    private fun moveLayoutKey(src: KeyPath, dstRow: Int, dstIndex: Int) {
        if (src.keyboard != keyboardName) return
        layoutSelection.clear()
        selectedKey = null
        runLayoutOp { it.dropInsert(src.row, src.column, dstRow, dstIndex) }
    }

    private fun swapLayoutKeys(src: KeyPath, dst: KeyPath) {
        if (src.keyboard != keyboardName || dst.keyboard != keyboardName) return
        layoutSelection.clear()
        selectedKey = null
        runLayoutOp { it.swapKeys(src.row, src.column, dst.row, dst.column) }
    }

    private fun renderLayoutTab() {
        val editor = layoutEditor()
        content.addView(sectionTitle("布局编辑 · " + (keyboardLabels[keyboardName] ?: keyboardName)))
        if (editor == null) {
            content.addView(hint("这个主题没有可编辑的键盘数据。"))
            return
        }
        layoutLabels = buildLayoutLabels(editor)
        // 结构改动后旧坐标可能失效，直接清掉，避免面板显示到错误的键
        layoutSelection.removeAll { path ->
            path.keyboard != keyboardName ||
                path.row !in editor.rows.indices ||
                path.column !in editor.rows[path.row].keys.indices
        }
        if (selectedKey != null && !layoutSelection.contains(selectedKey)) {
            selectedKey = layoutSelection.lastOrNull()
        }
        syncLayoutSelection()
        if (layoutBase()?.dynamicMode == true) {
            content.addView(hint("这个键盘是 dynamic（动态生成行）；这里的结构改动会覆盖动态布局，请谨慎。"))
        }
        layoutController().render(editor)
    }

    private fun confirmRestoreLayout() {
        AlertDialog.Builder(requireContext())
            .setTitle("恢复原始布局")
            .setMessage("把「" + (keyboardLabels[keyboardName] ?: keyboardName) + "」恢复成主题自带的行列；" +
                "这个键盘的单键覆盖（颜色/字号等）也会一起清除。")
            .setPositiveButton("恢复") { _, _ ->
                runLayoutOp { it.restoreOriginal() }
                layoutTabController?.clearRowPins()
                toast("已恢复原始布局")
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun confirmClearLayout() {
        AlertDialog.Builder(requireContext())
            .setTitle("清空布局")
            .setMessage("会删掉这个键盘的所有行（可用撤销回来，或「恢复原始布局」）。")
            .setPositiveButton("清空") { _, _ ->
                runLayoutOp { it.clearLayout() }
                layoutTabController?.clearRowPins()
                toast("布局已清空；点「＋ 加一行」重新开始")
            }
            .setNegativeButton("取消", null)
            .show()
    }

    // ---------------------------------------------------------------- 数据流

    private fun onChange() {
        dirty = true
        updateActionState()
        refreshPreview()
    }

    private fun refreshPreview() {
        draft.style = style
        draft.schemes.clear()
        draft.schemes.addAll(schemes)
        draft.schemeId = schemeId
        draft.keyboardName = keyboardName
        if (pressedDemo) preview.selectedKey = preview.selectedKey else preview.selectedKey = selectedKey
        // 先丢掉旧键盘，让 setDraft 一定走到 rebuild，否则改色后预览不会重算
        preview.invalidateKeyboard()
        preview.setDraft(draft)
        syncPreviewHeightToContent()
        titleView?.text = themeId + " · " + schemeId
        preview.post { titleView?.text = themeId + " · " + preview.colorSummary() }
    }

    private fun pushUndo() {
        if (undoStack.size >= 40) undoStack.removeFirst()
        undoStack.addLast(
            Snapshot(
                style, schemes.toList(),
                draft.patches.mapValues { LinkedHashMap(it.value) },
                LinkedHashMap(draft.keyboardOverrides),
            ),
        )
        updateActionState()
    }

    private fun undo() {
        if (tab == Tabs.LAYOUT) {
            val history = layoutHistory ?: return
            if (!history.undo()) {
                toast("布局页没有可撤销的改动")
                return
            }
            layoutTabController?.clearRowPins()
            dirty = true
            updateActionState()
            refreshPreview()
            renderTab(Tabs.LAYOUT, keepScroll = true)
            return
        }
        val snap = undoStack.pollLast() ?: return
        style = snap.style
        schemes = snap.schemes.toMutableList()
        draft.patches.clear()
        snap.patches.forEach { (k, v) -> draft.patches[k] = LinkedHashMap(v) }
        draft.keyboardOverrides.clear()
        draft.keyboardOverrides.putAll(snap.overrides)
        dirty = true
        updateActionState()
        renderTab(tab)
        refreshPreview()
    }

    private fun redoLayout() {
        if (tab != Tabs.LAYOUT) return
        val history = layoutHistory ?: return
        if (!history.redo()) {
            toast("布局页没有可重做的改动")
            return
        }
        layoutTabController?.clearRowPins()
        dirty = true
        updateActionState()
        refreshPreview()
        renderTab(Tabs.LAYOUT, keepScroll = true)
    }

    private fun applyOverrides() {
        val styleJson = Theme.json.encodeToJsonElement(GeneralStyle.serializer(), style)
        val schemesJson = JsonArray(
            schemes.map { Theme.json.encodeToJsonElement(ColorScheme.serializer(), it) },
        )
        val obj = buildJsonObject {
            put("style", styleJson)
            put("preset_color_schemes", schemesJson)
            // 所有动过的键盘（布局结构 + 单键覆盖）一起写，避免切过键盘后丢改动
            val kbNames = linkedSetOf<String>()
            kbNames.addAll(draft.keyboardOverrides.keys)
            draft.patches.keys.forEach { kbNames.add(it.keyboard) }
            val kbMap = LinkedHashMap<String, JsonElement>()
            for (name in kbNames) {
                val baseKb = runCatching { ThemeManager.getKeyboard(name) }.getOrNull() ?: continue
                draft.keyboardJsonFor(name, baseKb)?.let { kbMap[name] = it }
            }
            if (kbMap.isNotEmpty()) {
                put("preset_keyboards", JsonObject(kbMap))
            }
            // 界面模块（preedit / sync_input / window / tool_bar / candidates_tool / liquid_keyboard）
            for ((moduleName, moduleJson) in moduleDrafts) {
                put(moduleName, moduleJson)
            }
        }
        if (!BambooThemeOverrides.write(themeId, obj)) {
            toast("写入失败，检查存储权限")
            return
        }
        ThemeManager.selectTheme(themeId, forceReload = true)
        // 元素尺寸（字号/朆角等）是编译进 Keyboard 对象的，
        // 主题重载不会重建它；这里主动重建一次，否则要切键盘才生效。
        runCatching { KeyboardWindow.instance?.refreshKeyboards(isAll = true) }
        dirty = false
        undoStack.clear()
        // 布局页的历史跨「应用」保留：应用后再撤销/重做只改预览，落盘要再次应用。
        layoutHistory?.markSaved()
        layoutTabController?.clearRowPins()
        updateActionState()
        toast("已应用，键盘已更新")
    }

    // ---------------------------------------------------------------- 键盘（样式全字段）

    private fun renderKeyboardAll() {
        renderKeyboard()
        content.addView(sectionTitle("横屏"))
        content.addView(
            sliderRow("横屏键盘高度", style.keyboardHeightLand.toFloat(), 120f, 360f, 1f, "dp") {
                style = style.copy(keyboardHeightLand = it.toInt())
                onChange()
            },
        )
        content.addView(
            sliderRow("横屏左右边距", style.keyboardPaddingLand.toFloat(), 0f, 20f, 1f, "dp") {
                style = style.copy(keyboardPaddingLand = it.toInt())
                onChange()
            },
        )
        content.addView(
            sliderRow("横屏底部边距", style.keyboardPaddingLandBottom.toFloat(), 0f, 40f, 1f, "dp") {
                style = style.copy(keyboardPaddingLandBottom = it.toInt())
                onChange()
            },
        )
        content.addView(
            sliderRow("面板内容内缩", style.contentPadding.toFloat(), 0f, 40f, 1f, "dp") {
                style = style.copy(contentPadding = it.toInt())
                onChange()
            },
        )
        content.addView(hint("「面板内容内缩」用于图片背景的透明边框，普通主题保持 0。"))

        renderShadow()

        content.addView(sectionTitle("按键字号"))
        content.addView(hint("单位 sp。0 = 跟随「按键文字」。"))
        val f = style.fonts
        content.addView(
            sliderRow("按键文字", f.key_size, 10f, 34f, 0.5f, "sp") {
                style = style.copy(fonts = style.fonts.copy(key_size = it))
                onChange()
            },
        )
        content.addView(
            sliderRow("长按文字", f.key_long_size, 8f, 30f, 0.5f, "sp") {
                style = style.copy(fonts = style.fonts.copy(key_long_size = it))
                onChange()
            },
        )
        content.addView(
            sliderRow("副标签", f.label_size, 0f, 30f, 0.5f, "sp") {
                style = style.copy(fonts = style.fonts.copy(label_size = it))
                onChange()
            },
        )
        content.addView(
            sliderRow("上滑符号", f.symbol_size, 0f, 20f, 0.5f, "sp") {
                style = style.copy(fonts = style.fonts.copy(symbol_size = it))
                onChange()
            },
        )
        content.addView(
            sliderRow("下滑提示", f.hint_size, 0f, 22f, 0.5f, "sp") {
                style = style.copy(fonts = style.fonts.copy(hint_size = it))
                onChange()
            },
        )

        val sizeTiers = sizeGroups("key_text_size")
        content.addView(sectionTitle("本主题字号档位"))
        if (sizeTiers.isEmpty()) {
            content.addView(
                hint("这套主题没有给按键单独写字号，上面的全局字号就是全部按键的字号。"),
            )
        } else {
            content.addView(
                hint(
                    "这套主题把字号写在每个键上，上面的全局字号对它们无效。" +
                        "这里按主题**原始**字号分档，一档对应固定的一批键；拖动只改这一档的键，" +
                        "即使两档拖成同一个值也仍是两行、不会合并或重排。",
                ),
            )
            for ((tierValue, paths) in sizeTiers) {
                // 行身份用原始档位；滑条起始值用草稿里的当前有效值（没改过就是原始值）。
                val current = paths.firstNotNullOfOrNull { p ->
                    keyOf(p)?.let { k -> effectiveKeySizeOf(p, k, "key_text_size") }
                } ?: tierValue
                content.addView(
                    batchNumberRow(
                        "字号 ${tierValue.toInt()}（${paths.size} 个键）",
                        current,
                        8f,
                        56f,
                        1f,
                        origin = tierValue,
                        onReset = {
                            pushUndo()
                            for (p in paths) {
                                val orig = keyOf(p)?.let { ownKeySizeOf(it, "key_text_size") }
                                if (orig == null) {
                                    draft.removeField(p, "key_text_size")
                                } else {
                                    draft.setField(p, "key_text_size", JsonPrimitive(orig))
                                }
                            }
                            onChange()
                            renderTab(tab)
                        },
                    ) { nv ->
                        pushUndo()
                        for (p in paths) draft.setField(p, "key_text_size", JsonPrimitive(nv))
                        onChange()
                        // 不重建页面：拖动结束后只更新数据与预览，行集合和位置保持不动。
                    },
                )
            }
            content.addView(
                hint("「长标签字号」只作用于长度 > 1 的纯文本标签；主题里的 key_long_text_size 当前不被读取。"),
            )
        }

        content.addView(sectionTitle("文字与图标位置微调"))
        content.addView(hint("正数向右/向下；一般只在主题本身没对齐时才需要动。"))
        content.addView(
            sliderRow("按键文字 X", style.keyTextOffsetX, -20f, 20f, 1f, "dp") {
                style = style.copy(keyTextOffsetX = it)
                onChange()
            },
        )
        content.addView(
            sliderRow("按键文字 Y", style.keyTextOffsetY, -20f, 20f, 1f, "dp") {
                style = style.copy(keyTextOffsetY = it)
                onChange()
            },
        )
        content.addView(
            sliderRow("符号 X", style.keySymbolOffsetX, -20f, 20f, 1f, "dp") {
                style = style.copy(keySymbolOffsetX = it)
                onChange()
            },
        )
        content.addView(
            sliderRow("符号 Y", style.keySymbolOffsetY, -20f, 20f, 1f, "dp") {
                style = style.copy(keySymbolOffsetY = it)
                onChange()
            },
        )
        content.addView(
            sliderRow("提示 X", style.keyHintOffsetX, -20f, 20f, 1f, "dp") {
                style = style.copy(keyHintOffsetX = it)
                onChange()
            },
        )
        content.addView(
            sliderRow("提示 Y", style.keyHintOffsetY, -20f, 20f, 1f, "dp") {
                style = style.copy(keyHintOffsetY = it)
                onChange()
            },
        )
        content.addView(
            sliderRow("按下位移 X", style.keyPressOffsetX, -10f, 10f, 1f, "dp") {
                style = style.copy(keyPressOffsetX = it)
                onChange()
            },
        )
        content.addView(
            sliderRow("按下位移 Y", style.keyPressOffsetY, -10f, 10f, 1f, "dp") {
                style = style.copy(keyPressOffsetY = it)
                onChange()
            },
        )
    }

    // ---------------------------------------------------------------- 候选栏（含注释）

    private fun renderCandidateAll() {
        renderCandidate()
        content.addView(
            sliderRow("候选项内边距", style.candidatePadding.toFloat(), 0f, 24f, 1f, "dp") {
                style = style.copy(candidatePadding = it.toInt())
                onChange()
            },
        )
        content.addView(
            sliderRow("候选间距", style.candidateSpacing, 0f, 24f, 1f, "dp") {
                style = style.copy(candidateSpacing = it)
                onChange()
            },
        )
        content.addView(
            sliderRow("候选文字垂直偏移", style.candidateTextVerticalBias, 0f, 1f, 0.05f, "") {
                style = style.copy(candidateTextVerticalBias = it)
                onChange()
            },
        )
        content.addView(
            sliderRow("候选边框粗细", style.candidateBorder.toFloat(), 0f, 6f, 1f, "dp") {
                style = style.copy(candidateBorder = it.toInt())
                onChange()
            },
        )
        content.addView(
            sliderRow("候选项圆角", style.candidateCornerRadius, 0f, 24f, 0.5f, "dp") {
                style = style.copy(candidateCornerRadius = it)
                onChange()
            },
        )
        content.addView(
            sliderRow("候选边框圆角", style.candidateBorderRound, 0f, 24f, 0.5f, "dp") {
                style = style.copy(candidateBorderRound = it)
                onChange()
            },
        )
        content.addView(
            multiChipsRow(
                "显示候选序号",
                listOf("on" to "显示", "off" to "不显示"),
                if (style.candidateLabel) setOf("on") else setOf("off"),
            ) { picked ->
                style = style.copy(candidateLabel = "on" in picked)
                onChange()
            },
        )

        content.addView(sectionTitle("注释 / 释义"))
        content.addView(
            sliderRow("注释区高度", style.commentHeight.toFloat(), 0f, 40f, 1f, "dp") {
                style = style.copy(commentHeight = it.toInt())
                onChange()
            },
        )
        content.addView(
            multiChipsRow(
                "注释位置",
                listOf("RIGHT" to "右侧", "TOP" to "上方", "OVERLAY" to "叠加"),
                setOf(
                    when (style.commentPosition.name.uppercase()) {
                        "TOP" -> "TOP"
                        "OVERLAY" -> "OVERLAY"
                        else -> "RIGHT"
                    },
                ),
            ) { picked ->
                val v = picked.firstOrNull() ?: "RIGHT"
                style = style.copy(
                    commentPosition = com.osfans.trime.data.theme.model.GeneralStyle.CommentPosition.valueOf(v),
                )
                onChange()
            },
        )
        content.addView(
            sliderRow("注释垂直偏移", style.commentVerticalBias, 0f, 1f, 0.05f, "") {
                style = style.copy(commentVerticalBias = it)
                onChange()
            },
        )
        content.addView(
            sliderRow("候选序号字号", style.fonts.candidate_label_size, 0f, 24f, 0.5f, "sp") {
                style = style.copy(fonts = style.fonts.copy(candidate_label_size = it))
                onChange()
            },
        )
        content.addView(
            sliderRow("注释字号", style.fonts.comment_size, 6f, 22f, 0.5f, "sp") {
                style = style.copy(fonts = style.fonts.copy(comment_size = it))
                onChange()
            },
        )
    }

    // ---------------------------------------------------------------- 预编辑区 / 同步输入框（模块）

    private fun renderPreedit() {
        content.addView(sectionTitle("预编辑区"))
        content.addView(hint("输入框上方那行编码区的样式。这些字段属于主题的 preedit 模块，点「应用」后生效。"))
        content.addView(moduleSliderRow("preedit", "horizontal_padding", "左右内边距", 0f, 32f, 1f, "dp", 8f))
        content.addView(moduleSliderRow("preedit", "alpha", "不透明度", 0.1f, 1f, 0.05f, "", 0.8f))
        content.addView(moduleSliderRow("preedit", "top_end_radius", "上方圆角", 0f, 32f, 1f, "dp", 0f))
        content.addView(moduleSliderRow("preedit", "foreground.font_size", "字号", 10f, 30f, 0.5f, "sp", 16f))

        content.addView(sectionTitle("悬浮同步输入框"))
        content.addView(hint("外接键盘「同步输入框」用的那条悬浮输入条。"))
        content.addView(moduleSliderRow("sync_input", "font_size", "字号", 10f, 30f, 0.5f, "sp", 16f))
        content.addView(moduleSliderRow("sync_input", "corner_radius", "圆角", 0f, 24f, 1f, "dp", 8f))
        content.addView(moduleSliderRow("sync_input", "horizontal_padding", "左右内边距", 0f, 32f, 1f, "dp", 8f))
        content.addView(moduleSliderRow("sync_input", "vertical_padding", "上下内边距", 0f, 24f, 1f, "dp", 6f))
        content.addView(moduleSliderRow("sync_input", "alpha", "不透明度", 0.1f, 1f, 0.05f, "", 0.8f))
        content.addView(moduleSliderRow("sync_input", "max_height", "最大高度（0=不限制）", 0f, 400f, 10f, "dp", 0f))
    }

    // ---------------------------------------------------------------- 气泡 / 候选窗口

    private fun renderBubble() {
        content.addView(sectionTitle("按键气泡"))
        content.addView(hint("长按按键时弹出来的那个提示框。"))
        content.addView(
            sliderRow("气泡宽度", style.popupWidth.toFloat(), 20f, 90f, 1f, "dp") {
                style = style.copy(popupWidth = it.toInt())
                onChange()
            },
        )
        content.addView(
            sliderRow("气泡高度", style.popupHeight.toFloat(), 20f, 90f, 1f, "dp") {
                style = style.copy(popupHeight = it.toInt())
                onChange()
            },
        )
        content.addView(
            sliderRow("气泡按键高", style.popupKeyHeight.toFloat(), 20f, 90f, 1f, "dp") {
                style = style.copy(popupKeyHeight = it.toInt())
                onChange()
            },
        )
        content.addView(
            sliderRow("气泡底部边距", style.popupBottomMargin.toFloat(), 0f, 40f, 1f, "dp") {
                style = style.copy(popupBottomMargin = it.toInt())
                onChange()
            },
        )
        content.addView(
            sliderRow("气泡字号", style.fonts.popup_size, 0f, 30f, 0.5f, "sp") {
                style = style.copy(fonts = style.fonts.copy(popup_size = it))
                onChange()
            },
        )

        content.addView(sectionTitle("候选窗口"))
        content.addView(hint("悬浮候选窗口（不是候选栏）的四周边距与字号；window 模块。"))
        content.addView(moduleSliderRow("window", "insets.vertical", "上下外距", 0f, 40f, 1f, "dp", 4f))
        content.addView(moduleSliderRow("window", "insets.horizontal", "左右外距", 0f, 40f, 1f, "dp", 4f))
        content.addView(moduleSliderRow("window", "item_padding.vertical", "项上下内距", 0f, 24f, 1f, "dp", 2f))
        content.addView(moduleSliderRow("window", "item_padding.horizontal", "项左右内距", 0f, 24f, 1f, "dp", 4f))
        content.addView(moduleSliderRow("window", "min_width", "最小宽度", 0f, 400f, 4f, "dp", 0f))
        content.addView(moduleSliderRow("window", "corner_radius", "圆角", 0f, 32f, 1f, "dp", 0f))
        content.addView(moduleSliderRow("window", "border", "边框粗细", 0f, 8f, 1f, "dp", 0f))
        content.addView(moduleSliderRow("window", "alpha", "不透明度", 0.1f, 1f, 0.05f, "", 1f))
        content.addView(moduleSliderRow("window", "foreground.text_font_size", "候选字号", 8f, 32f, 0.5f, "sp", 20f))
        content.addView(moduleSliderRow("window", "foreground.comment_font_size", "注释字号", 6f, 24f, 0.5f, "sp", 20f))
        content.addView(moduleSliderRow("window", "foreground.label_font_size", "序号字号", 6f, 24f, 0.5f, "sp", 20f))
    }

    // ---------------------------------------------------------------- 工具栏 / 候选工具栏

    private fun renderToolbarTab() {
        content.addView(sectionTitle("工具栏"))
        content.addView(hint("键盘上方那条工具条；按钮列表（buttons）是数组，这里只调样式，增删按钮请改主题文件。"))
        content.addView(moduleTextRow("tool_bar", "back_style", "返回按钮图标"))
        content.addView(moduleSliderRow("tool_bar", "primary_button.background.corner_radius", "主按钮圆角", 0f, 32f, 1f, "dp", 10f))
        content.addView(moduleSliderRow("tool_bar", "primary_button.background.vertical_inset", "主按钮上下内缩", 0f, 16f, 1f, "dp", 4f))
        content.addView(moduleSliderRow("tool_bar", "primary_button.background.horizontal_inset", "主按钮左右内缩", 0f, 16f, 1f, "dp", 4f))
        content.addView(moduleSliderRow("tool_bar", "primary_button.foreground.font_size", "主按钮字号", 8f, 30f, 0.5f, "sp", 18f))
        content.addView(moduleSliderRow("tool_bar", "primary_button.foreground.padding", "主按钮内边距", 0f, 16f, 1f, "dp", 4f))
        content.addView(moduleColorRow("tool_bar", "primary_button.foreground.normal", "主按钮图标色"))

        content.addView(sectionTitle("候选工具栏"))
        content.addView(hint("候选栏右侧那排小按钮；主题里没有这个模块时保持默认。"))
        content.addView(moduleSliderRow("candidates_tool", "nav_width", "导航条宽度", 0f, 120f, 1f, "dp", 44f))
        content.addView(moduleSliderRow("candidates_tool", "popup_width", "弹出宽度", 0f, 240f, 2f, "dp", 0f))
        content.addView(moduleSliderRow("candidates_tool", "popup_text_size", "弹出字号", 8f, 24f, 0.5f, "sp", 14f))
        content.addView(moduleColorRow("candidates_tool", "popup_text_color", "弹出文字色"))
        content.addView(moduleColorRow("candidates_tool", "popup_background_color", "弹出背景色"))
        content.addView(moduleColorRow("candidates_tool", "separator_color", "分隔线颜色"))
    }

    // ---------------------------------------------------------------- 液态键盘

    private fun renderLiquidTab() {
        content.addView(sectionTitle("液态键盘（符号面板）"))
        content.addView(hint("就是左侧「符号」按钮打开的那个网格面板的尺寸。"))
        content.addView(moduleSliderRow("liquid_keyboard", "columns", "列数", 3f, 9f, 1f, "", 6f))
        content.addView(moduleSliderRow("liquid_keyboard", "rows", "行数", 2f, 8f, 1f, "", 5f))
        content.addView(moduleSliderRow("liquid_keyboard", "bottom_padding", "底部边距", 0f, 40f, 1f, "dp", 0f))
        content.addView(hint("面板列表（keyboards）里每一项是「单页/符号/分页/历史/变长」之一，增删页签请改主题文件。"))
    }

    // ---------------------------------------------------------------- 高级（其它样式）

    private fun renderAdvanced() {
        content.addView(sectionTitle("行为开关"))
        content.addView(
            multiChipsRow(
                "自动句首大写",
                listOf("on" to "开", "off" to "关"),
                if (style.autoCaps) setOf("on") else setOf("off"),
            ) { picked ->
                style = style.copy(autoCaps = "on" in picked)
                onChange()
            },
        )
        content.addView(
            multiChipsRow(
                "切换焦点时重置英文模式",
                listOf("on" to "开", "off" to "关"),
                if (style.resetAsciiModeOnFocusChange) setOf("on") else setOf("off"),
            ) { picked ->
                style = style.copy(resetAsciiModeOnFocusChange = "on" in picked)
                onChange()
            },
        )
        content.addView(
            multiChipsRow(
                "回车键文字模式",
                listOf("0" to "不显示", "1" to "仅动作名", "2" to "优先", "3" to "回退"),
                setOf(style.enterLabelMode.coerceIn(0, 3).toString()),
            ) { picked ->
                val v = picked.firstOrNull()?.toIntOrNull() ?: 1
                style = style.copy(enterLabelMode = v)
                onChange()
            },
        )

        content.addView(sectionTitle("回车键文案"))
        content.addView(hint("上面模式选「不显示」时这里无效。"))
        val el = style.enterLabel
        content.addView(moduleTextRow("__enter_label__", "send", "发送（send）", el.send))
        content.addView(moduleTextRow("__enter_label__", "search", "搜索（search）", el.search))
        content.addView(moduleTextRow("__enter_label__", "default", "默认（default）", el.default))

        content.addView(sectionTitle("侧栏与其它"))
        content.addView(
            sliderRow("侧栏圆角（-1 跟随按键圆角）", style.sidebarRoundCorner, -1f, 32f, 1f, "dp") {
                style = style.copy(sidebarRoundCorner = it)
                onChange()
            },
        )
        content.addView(moduleTextRow("__style__", "background_folder", "背景图子目录"))
        content.addView(moduleTextRow("__style__", "font_list", "字体列表（逗号分隔）"))

        content.addView(sectionTitle("其它字号"))
        val f = style.fonts
        content.addView(
            sliderRow("剪贴板分类字号", f.clipboard_category_size, 8f, 24f, 0.5f, "sp") {
                style = style.copy(fonts = style.fonts.copy(clipboard_category_size = it))
                onChange()
            },
        )
        content.addView(
            sliderRow("剪贴板字号", f.clipboard_size, 8f, 24f, 0.5f, "sp") {
                style = style.copy(fonts = style.fonts.copy(clipboard_size = it))
                onChange()
            },
        )
        content.addView(
            sliderRow("侧栏字号（-1 跟随按键）", f.sidebar_size, -1f, 34f, 0.5f, "sp") {
                style = style.copy(fonts = style.fonts.copy(sidebar_size = it))
                onChange()
            },
        )
        content.addView(
            sliderRow("液态键盘页签字号（-1 跟随候选）", f.liquid_tabs_size, -1f, 34f, 0.5f, "sp") {
                style = style.copy(fonts = style.fonts.copy(liquid_tabs_size = it))
                onChange()
            },
        )
    }

    // ---------------------------------------------------------------- 模块字段读写（preedit / sync_input / window / tool_bar / candidates_tool / liquid_keyboard）

    private var themeRootCache: JsonObject? = null
    private val moduleDrafts = LinkedHashMap<String, JsonObject>()

    private fun themeRoot(): JsonObject {
        themeRootCache?.let { return it }
        val j = runCatching {
            Theme.json.encodeToJsonElement(Theme.serializer(), ThemeManager.activeTheme).jsonObject
        }.getOrNull() ?: JsonObject(emptyMap())
        themeRootCache = j
        return j
    }

    private fun moduleOf(name: String): JsonObject =
        moduleDrafts[name] ?: (themeRoot()[name] as? JsonObject) ?: JsonObject(emptyMap())

    private fun digJson(obj: JsonObject?, path: String): JsonElement? {
        var cur: JsonElement? = obj
        for (seg in path.split('.')) {
            cur = (cur as? JsonObject)?.get(seg) ?: return null
        }
        return cur
    }

    private fun moduleText(name: String, path: String): String {
        if (name == "__style__") {
            return when (path) {
                "background_folder" -> style.backgroundFolder
                "font_list" -> style.fonts.font_list.joinToString(",")
                else -> ""
            }
        }
        if (name == "__enter_label__") {
            val el = style.enterLabel
            return when (path) {
                "send" -> el.send
                "search" -> el.search
                else -> el.default
            }
        }
        return (digJson(moduleOf(name), path) as? JsonPrimitive)?.content ?: ""
    }

    private fun moduleNum(name: String, path: String, def: Float): Float =
        (digJson(moduleOf(name), path) as? JsonPrimitive)?.content?.toFloatOrNull() ?: def

    private fun moduleSet(name: String, path: String, value: JsonElement) {
        val root = moduleOf(name)
        val parts = path.split('.')
        fun build(depth: Int, node: JsonObject): JsonObject {
            val key = parts[depth]
            val next: JsonElement = if (depth == parts.size - 1) {
                value
            } else {
                build(depth + 1, (node[key] as? JsonObject) ?: JsonObject(emptyMap()))
            }
            return JsonObject(node.toMutableMap().also { it[key] = next })
        }
        moduleDrafts[name] = build(0, root)
    }

    private fun moduleSliderRow(
        name: String,
        path: String,
        title: String,
        min: Float,
        max: Float,
        step: Float,
        unit: String,
        def: Float,
    ): View = sliderRow(title, moduleNum(name, path, def), min, max, step, unit) { v ->
        val integral = v % 1f == 0f
        moduleSet(name, path, JsonPrimitive(if (integral) v.toInt() else v))
        dirty = true
        updateActionState()
    }

    private fun moduleColorRow(name: String, path: String, title: String): View =
        colorRow(title, parseColor(moduleText(name, path))) { picked ->
            moduleSet(name, path, JsonPrimitive("0x" + String.format("%08x", picked)))
            dirty = true
            updateActionState()
        }

    private fun moduleTextRow(name: String, path: String, title: String, preset: String? = null): View {
        val wrap = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        wrap.addView(
            TextView(requireContext()).apply {
                text = title
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(textColor)
            },
        )
        val valueView = TextView(requireContext()).apply {
            text = (preset ?: moduleText(name, path)).ifEmpty { "（未设置）" }
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(accentColor)
            setPadding(0, dp(4), 0, 0)
        }
        wrap.addView(valueView)
        wrap.setOnClickListener {
            val edit = android.widget.EditText(requireContext()).apply {
                setText(preset ?: moduleText(name, path))
                setSelection(text.length)
            }
            AlertDialog.Builder(requireContext())
                .setTitle(title)
                .setView(edit)
                .setPositiveButton("确定") { _, _ ->
                    val v = edit.text.toString()
                    when (name) {
                        "__style__" -> {
                            style = when (path) {
                                "background_folder" -> style.copy(backgroundFolder = v)
                                "font_list" -> style.copy(
                                    fonts = style.fonts.copy(
                                        font_list = v.split(',').map { it.trim() }.filter { it.isNotEmpty() },
                                    ),
                                )
                                else -> style
                            }
                            onChange()
                        }

                        "__enter_label__" -> {
                            val el = style.enterLabel
                            style = style.copy(
                                enterLabel = when (path) {
                                    "send" -> el.copy(send = v)
                                    "search" -> el.copy(search = v)
                                    else -> el.copy(default = v)
                                },
                            )
                            onChange()
                        }

                        else -> {
                            moduleSet(name, path, JsonPrimitive(v))
                            dirty = true
                            updateActionState()
                        }
                    }
                    renderTab(tab)
                }
                .setNegativeButton("取消", null)
                .show()
        }
        return LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            addView(wrap, rowParams())
            addView(divider())
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun fmt(v: Float): String =
        if (v % 1f == 0f) v.toInt().toString() else String.format("%.1f", v)

    private fun toast(msg: String) = Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show()

    private fun parseColor(raw: String?): Int? {
        raw ?: return null
        val s = raw.trim()
        if (s.isEmpty()) return null
        return runCatching {
            when {
                s.startsWith("0x", true) -> {
                    val hex = s.substring(2)
                    if (hex.length >= 8) {
                        hex.substring(0, 8).toLong(16).toInt()
                    } else {
                        0xFF000000.toInt() or hex.toLong(16).toInt()
                    }
                }

                s.startsWith("#") -> Color.parseColor(s)
                else -> null
            }
        }.getOrNull()
    }
}
