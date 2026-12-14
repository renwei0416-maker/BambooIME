// SPDX-FileCopyrightText: 2026 BambooIME contributors
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.actions.bamboo

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.widget.TextViewCompat
import com.osfans.trime.actions.handwriting.SymbolPages
import com.osfans.trime.actions.handwriting.SymbolUsage
import com.osfans.trime.actions.ocr.ThemeContrast
import com.osfans.trime.daemon.RimeDaemon
import com.osfans.trime.data.theme.ColorManager
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.ime.keyboard.KeyboardWindow
import com.osfans.trime.ime.window.BoardWindow
import com.osfans.trime.ime.window.BoardWindowManager
import com.osfans.trime.util.BambooLog
import timber.log.Timber

/**
 * 独立符号面板（主题 token `BambooSymbol` / `BambooNumber` 的落点）。
 *
 * 与手写板里的符号面板**共用** [SymbolPages] 的分类与内容、[SymbolUsage] 的常用排序，
 * 但这里不加载手写模型、也没有空格/回车/右侧符号列——整块宽度都用来摆符号。
 *
 * 视觉走「极简扁平」：页签只有文字 + 选中下划线；符号没有卡片底色，
 * 只用列间一条极淡的分隔线排版，配色全部跟随主题，取色失败时回落到深色兜底。
 */
class SymbolPanelWindow : BoardWindow.BarBoardWindow() {
    override val title: String = "符号面板"

    private val service: TrimeInputMethodService
        get() = TrimeInputMethodService.current
            ?: error("symbol panel: IME service is not available")

    private val windowManager: BoardWindowManager
        get() = BoardWindowManager.current
            ?: error("symbol panel: board window manager is not available")

    private var density = 3f

    private var colorBack = 0xFF202420.toInt()
    private var colorKeyBg = 0xFF2B302B.toInt()
    private var colorKeyText = 0xFFF2F0E8.toInt()
    private var colorSub = 0xFF8A8A80.toInt()
    private var colorAccent = 0xFF6FAE8F.toInt()

    private var root: FrameLayout? = null
    private var content: LinearLayout? = null
    private var tabsScroll: HorizontalScrollView? = null
    private var tabsRow: LinearLayout? = null
    private var gridScroll: ScrollView? = null
    private var gridBox: LinearLayout? = null
    private var groupOverlay: View? = null

    private var currentPage = SymbolPages.PAGE_CN
    private var currentGroup = 0

    /** 从 token 进来时要落的页；挂载时消费一次。 */
    private var pendingEntryPage: Int? = null

    override fun onCreateView(): View {
        BambooLog.hw.d("symbolpanel", "onCreateView")
        val created =
            runCatching { buildView() }
                .onFailure {
                    Timber.e(it, "symbol panel: buildView failed")
                    BambooLog.hw.w("symbolpanel", "buildView threw", it)
                }.getOrElse { plainView() }
        root = created
        return created
    }

    override fun onAttached() {
        BambooLog.hw.d("symbolpanel", "onAttached page=$currentPage")
        active = true
        pendingEntryPage?.let {
            currentPage = it
            currentGroup = 0
            pendingEntryPage = null
        }
        // 每次挂上都重新取色：主题可能在别处被换了
        loadColors()
        applyChrome()
        rebuildTabs()
        buildGrid()
    }

    override fun onDetached() {
        BambooLog.hw.d("symbolpanel", "onDetached")
        active = false
        groupOverlay?.let { root?.removeView(it) }
        groupOverlay = null
    }

    override fun toString(): String = "SymbolPanelWindow"

    // ---------------------------------------------------------------- 视图

    private fun buildView(): FrameLayout {
        density = context.resources.displayMetrics.density
        // 先取色再搭视图：页签/网格/底栏在 onAttached 里重建时已经带着主题色
        loadColors()
        val outer = FrameLayout(context)
        val column =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(8), dp(4), dp(8), dp(2))
            }

        // 页签条：横向可滑，页签本身只有文字 + 选中下划线
        tabsRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        tabsScroll =
            HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
                addView(tabsRow, FrameLayout.LayoutParams(WRAP_CONTENT, MATCH_PARENT))
            }
        column.addView(tabsScroll, LinearLayout.LayoutParams(MATCH_PARENT, dp(32)))
        column.addView(divider(colorSub, 0x44), LinearLayout.LayoutParams(MATCH_PARENT, dp(1)))

        // 符号网格：整块可上下滑，长分类（中文/英文）靠滚动看全
        gridBox = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        gridScroll =
            ScrollView(context).apply {
                isFillViewport = true
                overScrollMode = View.OVER_SCROLL_NEVER
                addView(gridBox, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }
        column.addView(
            gridScroll,
            LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { topMargin = dp(2) },
        )

        // 底栏按用户要求去掉：「收起面板」不再占一行，整块高度都留给符号区，
        // 关闭面板用顶栏返回箭头 / 返回键即可。

        outer.addView(column, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        content = column
        applyChrome()
        return outer
    }

    /** 极简兜底：取色/构建整体失败时也要能退出。 */
    private fun plainView(): FrameLayout =
        FrameLayout(context).apply {
            setPadding(dp(10), dp(10), dp(10), dp(10))
            addView(
                TextView(context).apply {
                    text = "符号面板没能画出来"
                    setTextColor(0xFFF2F0E8.toInt())
                    textSize = 14f
                },
                FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT),
            )
            addView(
                TextView(context).apply {
                    text = "返回键盘"
                    textSize = 13f
                    setTextColor(0xFFF2F0E8.toInt())
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                    background =
                        GradientDrawable().apply {
                            setColor(0xFF2B302B.toInt())
                            cornerRadius = dp(8).toFloat()
                        }
                    setOnClickListener { leaveToKeyboard() }
                },
                FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                    gravity = Gravity.BOTTOM or Gravity.END
                },
            )
        }

    private fun loadColors() {
        fun color(key: String, fallback: Int): Int =
            runCatching { ColorManager.getColorOr(key, fallback) }
                .onFailure { Timber.w(it, "symbol panel: color '$key' unavailable") }
                .getOrDefault(fallback)

        colorBack = color("back_color", 0xFF202420.toInt())
        colorKeyBg = color("key_back_color", 0xFF2B302B.toInt())
        colorKeyText = ThemeContrast.readableOn(colorBack, color("key_text_color", 0xFFF2F0E8.toInt()))
        colorSub =
            ThemeContrast.readableOn(
                colorBack,
                color("key_symbol_color", 0xFF8A8A80.toInt()),
                ThemeContrast.MIN_SUB,
            )
        // 下划线在面板底上要看得出来，拉不开对比度就换成文字色
        colorAccent =
            ThemeContrast.distinctFrom(colorBack, color("hilited_key_back_color", 0xFF6FAE8F.toInt()), 1.6)
    }

    private fun applyChrome() {
        content?.background =
            GradientDrawable().apply {
                setColor(colorBack)
                cornerRadius = dp(12).toFloat()
            }
        root?.clipToOutline = true
    }

    // ---------------------------------------------------------------- 页签

    private fun rebuildTabs() {
        val row = tabsRow ?: return
        row.removeAllViews()
        SymbolPages.PAGES.forEachIndexed { i, page ->
            val selected = i == currentPage
            val group = page.groups.getOrNull(if (selected) currentGroup else 0)
            val label =
                if (selected && currentGroup > 0 && group != null) {
                    "${page.title}·${group.name}"
                } else {
                    page.title
                }
            val tab =
                makeTab(
                    label = label,
                    selected = selected,
                    hasArrow = page.groups.size > 1,
                    arrowDesc = "${page.title}的子分类",
                    onTab = { gotoPage(i, 0) },
                    onArrow = { anchor -> showGroupPopup(i, anchor) },
                )
            if (i == SymbolPages.PAGE_FAVORITE) {
                tab.setOnLongClickListener {
                    confirmClearFavorites()
                    true
                }
            }
            row.addView(
                tab,
                LinearLayout.LayoutParams(WRAP_CONTENT, MATCH_PARENT).apply {
                    setMargins(dp(2), 0, dp(2), 0)
                },
            )
        }
        tabsScroll?.post {
            val target = tabsRow?.getChildAt(currentPage) ?: return@post
            val scrollView = tabsScroll ?: return@post
            val scroll = (target.left - (scrollView.width - target.width) / 2).coerceAtLeast(0)
            scrollView.smoothScrollTo(scroll, 0)
        }
    }

    /** 一个页签：文字（+ 可选下拉箭头）+ 选中下划线。 */
    private fun makeTab(
        label: String,
        selected: Boolean,
        hasArrow: Boolean,
        arrowDesc: String,
        onTab: () -> Unit,
        onArrow: (View) -> Unit,
    ): LinearLayout {
        val text =
            TextView(context).apply {
                this.text = label
                textSize = 14f
                includeFontPadding = false
                gravity = Gravity.CENTER
                setTextColor(if (selected) colorKeyText else colorSub)
                setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
                setPadding(dp(8), 0, if (hasArrow) dp(2) else dp(8), 0)
                setOnClickListener { onTab() }
            }
        val line =
            View(context).apply {
                setBackgroundColor(colorAccent)
                visibility = if (selected) View.VISIBLE else View.INVISIBLE
            }
        val inner =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(text, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
                if (hasArrow) {
                    addView(
                        TextView(context).apply {
                            this.text = "▾"
                            textSize = 12f
                            includeFontPadding = false
                            gravity = Gravity.CENTER
                            setTextColor(if (selected) colorKeyText else colorSub)
                            setPadding(dp(1), 0, dp(4), 0)
                            contentDescription = arrowDesc
                            setOnClickListener { onArrow(this) }
                        },
                        LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT),
                    )
                }
            }
        // 外层 tab 用 wrap_content：给文字行留出高度，下划线贴底；
        // 之前这里用了 weight=1 的 0 高度，页签被压成 0 高，只剩底下那条选中线可见。
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(5), 0, 0)
            isClickable = false
            addView(inner, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            addView(line, LinearLayout.LayoutParams(MATCH_PARENT, dp(2)))
        }
    }

    private fun gotoPage(
        page: Int,
        group: Int,
    ) {
        currentPage = page
        currentGroup = group
        hideGroupPopup()
        rebuildTabs()
        buildGrid()
    }

    // ---------------------------------------------------------------- 网格

    private fun buildGrid() {
        val box = gridBox ?: return
        box.removeAllViews()
        val page = SymbolPages.PAGES.getOrNull(currentPage) ?: return

        // 「常用」页：运行时按上屏次数取，首次是空的，给一句说明而不是留一片空面板
        val items =
            if (currentPage == SymbolPages.PAGE_FAVORITE) {
                runCatching { SymbolUsage.favorites() }.getOrDefault(emptyList())
            } else {
                page.groups.getOrNull(currentGroup)?.items ?: page.items
            }

        if (items.isEmpty()) {
            box.addView(
                TextView(context).apply {
                    text = "还没有常用记录\n点选符号后，用得多的会自动排到这里"
                    textSize = 13f
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    setTextColor(colorSub)
                    setPadding(0, dp(16), 0, 0)
                },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
            )
            return
        }

        val columns = page.columns.coerceIn(1, 8)
        val rowH = dp(46)
        var row: LinearLayout? = null
        var inRow = 0
        for (item in items) {
            if (inRow == 0) {
                row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                box.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, rowH))
            }
            if (inRow > 0) {
                // 列间那条极淡的分隔线：只在格子之间画，行与行之间不画
                row!!.addView(divider(colorSub, 0x26), LinearLayout.LayoutParams(dp(1), MATCH_PARENT))
            }
            row!!.addView(cell(item), LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
            inRow++
            if (inRow == columns) inRow = 0
        }
        // 最后一行补空位，保证格子等宽
        if (inRow != 0 && row != null) {
            while (inRow < columns) {
                row.addView(divider(colorSub, 0x26), LinearLayout.LayoutParams(dp(1), MATCH_PARENT))
                row.addView(View(context), LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
                inRow++
            }
        }
    }

    private fun cell(text: String): TextView =
        TextView(context).apply {
            this.text = text
            gravity = Gravity.CENTER
            includeFontPadding = false
            setTextColor(colorKeyText)
            textSize = 20f
            background = pressBackground()
            isClickable = true
            isFocusable = true
            // 长串（邮箱后缀、颜文字）自动缩字，绝不裁掉
            TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                this,
                8,
                20,
                1,
                TypedValue.COMPLEX_UNIT_SP,
            )
            setOnClickListener {
                BambooLog.hw.d("symbolpanel", "tap \"$text\" page=$currentPage")
                commit(text)
            }
        }

    private fun pressBackground(): StateListDrawable {
        fun fill(alpha: Int): GradientDrawable =
            GradientDrawable().apply {
                setColor(Color.argb(alpha, Color.red(colorAccent), Color.green(colorAccent), Color.blue(colorAccent)))
                cornerRadius = dp(6).toFloat()
            }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), fill(0x33))
            addState(intArrayOf(), fill(0x00))
        }
    }

    private fun divider(
        color: Int,
        alpha: Int,
    ): View =
        View(context).apply {
            setBackgroundColor(Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color)))
        }

    // ---------------------------------------------------------------- 子分类下拉

    private fun showGroupPopup(
        page: Int,
        anchor: View,
    ) {
        val data = SymbolPages.PAGES.getOrNull(page) ?: return
        if (data.groups.size <= 1) return
        hideGroupPopup()
        val host = root ?: return

        val names = data.groups.map { it.name }

        val scrim =
            FrameLayout(context).apply {
                setBackgroundColor(0x66000000)
                isClickable = true
                setOnClickListener { hideGroupPopup() }
            }

        val list =
            ListView(context).apply {
                isVerticalScrollBarEnabled = true
                dividerHeight = dp(1)
                divider = ColorDrawable(Color.argb(0x33, Color.red(colorSub), Color.green(colorSub), Color.blue(colorSub)))
                setBackgroundColor(colorKeyBg)
                minimumWidth = dp(88)
                setPadding(dp(10), 0, dp(10), 0)
            }
        list.adapter =
            object : BaseAdapter() {
                override fun getCount(): Int = names.size

                override fun getItem(position: Int): Any = names[position]

                override fun getItemId(position: Int): Long = position.toLong()

                override fun getView(
                    position: Int,
                    convertView: View?,
                    parent: ViewGroup,
                ): View {
                    val tv =
                        (convertView as? TextView) ?: TextView(context).apply {
                            textSize = 15f
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(dp(14), 0, dp(14), 0)
                            layoutParams = AbsListView.LayoutParams(WRAP_CONTENT, dp(44))
                        }
                    val selected = position == currentGroup
                    tv.text = if (selected) "✓ ${names[position]}" else names[position]
                    tv.setTextColor(if (selected) colorAccent else colorKeyText)
                    tv.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
                    tv.setOnClickListener { gotoPage(page, position) }
                    return tv
                }
            }

        val itemH = dp(44)
        val tabsBottom = (tabsScroll?.bottom ?: dp(40)) + dp(1)
        val room = (host.height - tabsBottom - dp(6)).coerceAtLeast(dp(120))
        val wanted = names.size * itemH + dp(2)
        val height = minOf(wanted, dp(252), room)

        val paint = Paint().apply { textSize = dp(15).toFloat() }
        val widest = names.maxOf { paint.measureText(it) }
        val checkW = paint.measureText("✓ ")
        val width = (widest + checkW + dp(28)).toInt().coerceIn(dp(88), dp(220))

        val anchorPos = IntArray(2)
        anchor.getLocationInWindow(anchorPos)
        val hostPos = IntArray(2)
        host.getLocationInWindow(hostPos)
        val anchorCenter = anchorPos[0] - hostPos[0] + anchor.width / 2
        val maxLeft = (host.width - width - dp(2)).coerceAtLeast(dp(2))
        val left = (anchorCenter - width / 2).coerceIn(dp(2), maxLeft)

        scrim.addView(
            list,
            FrameLayout.LayoutParams(width, height).apply {
                gravity = Gravity.TOP or Gravity.START
                topMargin = tabsBottom
                leftMargin = left
            },
        )
        host.addView(scrim, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        groupOverlay = scrim
    }

    private fun hideGroupPopup() {
        groupOverlay?.let { root?.removeView(it) }
        groupOverlay = null
    }

    // ---------------------------------------------------------------- 行为

    private fun confirmClearFavorites() {
        if (runCatching { SymbolUsage.favorites() }.getOrDefault(emptyList()).isEmpty()) {
            toast("常用记录已经是空的")
            return
        }
        runCatching {
            android.app.AlertDialog.Builder(context)
                .setTitle("清空常用记录？")
                .setMessage("会清掉所有符号的上屏次数，「常用」页的排序会回到默认。")
                .setPositiveButton("清空") { _, _ ->
                    SymbolUsage.clear()
                    if (currentPage == SymbolPages.PAGE_FAVORITE) buildGrid()
                    toast("已清空常用记录")
                }
                .setNegativeButton("取消", null)
                .show()
        }.onFailure {
            Timber.w(it, "symbol panel: clear dialog failed")
            toast("打不开确认框，长按再试一次")
        }
    }

    private fun commit(text: String) {
        if (text.isEmpty()) return
        if (service.currentInputConnection == null) {
            toast("输入框已断开，点一下输入框再试")
            return
        }
        runCatching { SymbolUsage.record(text) }
        service.commitText(text)
    }

    private fun leaveToKeyboard() {
        hideGroupPopup()
        active = false
        runCatching { windowManager.attachWindow(KeyboardWindow) }
            .onFailure { Timber.w(it, "symbol panel: back failed") }
    }

    /** token 进来：落页 + 挂载（已在面板上就只切页）。 */
    fun openFromToken(token: String) {
        val page = entryPageOf(token)
        BambooLog.hw.d("symbolpanel", "open token=$token page=$page")
        if (windowManager.isAttached(this)) {
            pendingEntryPage = null
            gotoPage(page, 0)
        } else {
            pendingEntryPage = page
            runCatching { windowManager.attachWindow(this) }
                .onFailure { Timber.w(it, "symbol panel: attach failed") }
        }
    }

    private fun toast(msg: String) {
        runCatching { Toast.makeText(context, msg, Toast.LENGTH_SHORT).show() }
            .onFailure { Timber.w(it, "symbol panel: toast failed") }
    }

    private fun dp(v: Int): Int = (v * density).toInt()

    companion object {
        /** 主题 preset 里写的文本（`click = "BambooSymbol"`）。 */
        const val TOKEN_SYMBOL = "BambooSymbol"

        /** `click = "BambooNumber"`。 */
        const val TOKEN_NUMBER = "BambooNumber"

        /** `click = "BambooEmoji"`（BambooIME 4.1.4 起）：打开符号面板并停在「表情」页。 */
        const val TOKEN_EMOJI = "BambooEmoji"

        fun isToken(text: String): Boolean =
            text.equals(TOKEN_SYMBOL, ignoreCase = true) ||
                text.equals(TOKEN_NUMBER, ignoreCase = true) ||
                text.equals(TOKEN_EMOJI, ignoreCase = true)

        /** 数字 token 进「数字」页；表情 token 进「表情」页；符号 token 按当前中英状态进「中文」/「英文」页。 */
        fun entryPageOf(token: String): Int =
            when {
                token.equals(TOKEN_NUMBER, ignoreCase = true) -> SymbolPages.PAGE_NUMBER
                token.equals(TOKEN_EMOJI, ignoreCase = true) -> SymbolPages.PAGE_EMOJI
                runCatching { RimeDaemon.isAsciiMode }.getOrDefault(false) -> SymbolPages.PAGE_EN
                else -> SymbolPages.PAGE_CN
            }

        val instance: SymbolPanelWindow by lazy { SymbolPanelWindow() }

        @Volatile
        var active: Boolean = false
            private set
    }
}
