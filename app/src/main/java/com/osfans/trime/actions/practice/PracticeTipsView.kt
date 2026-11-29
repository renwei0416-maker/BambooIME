/*
 * SPDX-FileCopyrightText: 2025 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.actions.practice

import android.content.Context
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.text.TextUtils
import com.osfans.trime.data.theme.ColorManager
import com.osfans.trime.data.theme.ThemeManager
import com.osfans.trime.ime.core.TrimeInputMethodService
import timber.log.Timber

/**
 * 键盘上方的练习条（`PreeditUi` 的真实子 View，不是浮层）。
 *
 * 结构固定三行，**格子数恒为 2**（双拼 2 码 / 辅助码 2 码），所以切换模式不需要重建布局：
 *
 * ```
 * [ 汉字 拼音 ]                         [ 字频第 N ][ 辅助开关 ]
 * [ 提示区(左,按需) ]  [ 码格 ][ 码格 ]              ← 同一水平带，提示区出现不改变条高
 * [ 提示 ][ 下一个 ][ 按字频 ][ 退出 ]
 * ```
 *
 * 刷新只有一条路：`PracticeGate.notifyChanged()` → [refresh]。
 * 只有「从隐藏变可见」才做一次 `GONE → 一帧 → VISIBLE`（IME 输入区高度是系统缓存的，
 * 长高时若不重走一次显隐，窗口不会重算，表现成「要收起再弹出」）。
 */
class PracticeTipsView(context: Context) : LinearLayout(context) {
    private val listener: () -> Unit = { post { runCatching { refresh() } } }

    private val hanziBox: LinearLayout
    private val hanziLine = FrameLayout(context)
    private val hanziText: TextView
    private val pinyinText: TextView

    private val rightLine: LinearLayout
    private val progressView: TextView
    private val modeSwitch: TextView

    private val row2: FrameLayout
    private val hintPanel: LinearLayout
    private val hintLine1: TextView
    private val hintLine2: TextView
    private val boxRow: LinearLayout
    private val boxViews = ArrayList<TextView>(2)

    private val btnRow: LinearLayout
    private val btnHint: TextView
    private val btnNext: TextView
    private val btnOrder: TextView
    private val btnExit: TextView

    /** 竖屏＝3 行；横屏＝2 行（汉字与码格同行），由 [applyStructure] 决定。 */
    private var land = false
    private var scale = 1f
    private var reshowPending = false

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL

        // ---------- 第一行：汉字 + 右上（进度 / 辅助开关）
        hanziBox = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER
        }
        hanziText = label("好", 40f, true)
        pinyinText = label("hǎo", 14f, false)
        hanziBox.addView(hanziText)
        hanziBox.addView(pinyinText)

        progressView = label("字频·1", 12f, false).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        modeSwitch = label("双拼", 12f, true).apply {
            isClickable = true
            gravity = Gravity.CENTER
            setOnClickListener {
                // 只发指令：PracticeGate 会改状态并 notifyChanged()，监听里统一 refresh()。
                // 之前这里再调一次 refresh()，会和监听触发的刷新抢同一个「隐藏→显示」窗口，
                // 表现为「有时能切、有时不生效」。
                PracticeGate.dispatch(PracticeGate.Action.TOGGLE_MODE)
            }
        }
        rightLine = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.END
            addView(modeSwitch)
            addView(
                progressView,
                LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dpx(4f).toInt() },
            )
        }

        // ---------- 第二行：左侧提示区 + 码格
        hintLine1 = label("", 12f, false).apply { gravity = Gravity.START }
        hintLine2 = label("", 12f, false).apply { gravity = Gravity.START }
        hintPanel = LinearLayout(context).apply {
            orientation = VERTICAL
            visibility = GONE
            addView(hintLine1)
            addView(hintLine2)
        }
        boxRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER
        }
        repeat(2) {
            val box = label("_", 20f, true).apply {
                gravity = Gravity.CENTER
                background = boxBackground(0)
            }
            boxViews.add(box)
            boxRow.addView(box)
        }
        row2 = FrameLayout(context).apply {
            addView(boxRow, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER))
            addView(hintPanel, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.START or Gravity.CENTER_VERTICAL))
        }

        // ---------- 第三行：四个按钮
        btnHint = button("提示") { PracticeGate.dispatch(PracticeGate.Action.TOGGLE_HINT) }
        btnNext = button("下一个") { PracticeGate.dispatch(PracticeGate.Action.NEXT) }
        btnOrder = button("按字频") { PracticeGate.dispatch(PracticeGate.Action.TOGGLE_ORDER) }
        btnExit = button("退出") { PracticeGate.dispatch(PracticeGate.Action.EXIT) }
        btnRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            addView(btnHint)
            addView(btnNext)
            addView(btnOrder)
            addView(btnExit)
        }

        applyStructure()
        applyStyle()
    }

    // ---------------------------------------------------------------- 生命周期

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        PracticeGate.bind(listener)
        post { runCatching { refresh() } }
    }

    override fun onDetachedFromWindow() {
        PracticeGate.unbind(listener)
        super.onDetachedFromWindow()
    }

    // ---------------------------------------------------------------- 布局

    private fun applyStructure() {
        removeAllViews()
        // 汉字/胶囊这一行会被竖屏复用，换向时先把它们从旧父容器摘掉，否则 addView 会报已有 parent。
        hanziLine.removeAllViews()
        gravity = Gravity.CENTER_HORIZONTAL
        if (land) {
            // 横屏：汉字与码格同一行，省掉一行高度
            val top = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            top.addView(hanziBox, LinearLayout.LayoutParams(WRAP, WRAP))
            top.addView(row2, LinearLayout.LayoutParams(0, WRAP, 1f))
            top.addView(rightLine, LinearLayout.LayoutParams(WRAP, WRAP))
            addView(top, LinearLayout.LayoutParams(MATCH, WRAP))
        } else {
            // 汉字行与右上角信息（胶囊 + 字频）同一行，胶囊贴条右上角。
            hanziLine.addView(hanziBox, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
            hanziLine.addView(
                rightLine,
                FrameLayout.LayoutParams(WRAP, WRAP, Gravity.END or Gravity.TOP).apply {
                    topMargin = dpx(5f).toInt()
                    marginEnd = dpx(12f).toInt()
                },
            )
            addView(
                hanziLine,
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dpx(28f).toInt() },
            )
            // 码格区吃掉「汉字以下、按钮以上」的剩余高度并居中。
            val boxArea = FrameLayout(context).apply {
                addView(row2, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER))
            }
            addView(boxArea, LinearLayout.LayoutParams(MATCH, 0, 1f))
        }
        addView(btnRow, LinearLayout.LayoutParams(MATCH, WRAP))
        applyScale()
    }

    private fun applyScale() {
        val dm = resources.displayMetrics
        val screenH = dm.heightPixels / dm.density
        val base = if (land) 110f else 188f
        val raw = computeHeightPx() / (base * dm.density).coerceAtLeast(1f)
        scale = raw.coerceIn(if (land) 0.50f else 0.62f, if (land) 0.90f else 1.00f)
        val s = scale

        hanziText.setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(if (land) 26f else 34f) * s)
        pinyinText.setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(12f) * s)
        progressView.setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(12f) * s)
        progressView.maxWidth = (dpx(88f) * s).toInt()

        modeSwitch.setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(16.8f) * s)
        modeSwitch.setPadding(
            (dpx(8.4f) * s).toInt(), (dpx(2.8f) * s).toInt(),
            (dpx(8.4f) * s).toInt(), (dpx(2.8f) * s).toInt(),
        )
        // 胶囊宽度写成固定值：minWidth/minEms 都只是测量下界，父容器给的 AT_MOST 不够时
        // 仍会把字裁掉；直接给 LinearLayout.LayoutParams(width, WRAP) 才不受父宽影响。
        modeSwitch.isSingleLine = true
        modeSwitch.ellipsize = null
        val chipText = maxOf(
            modeSwitch.paint.measureText("双拼练习"),
            modeSwitch.paint.measureText("辅码练习"),
        )
        modeSwitch.layoutParams = LinearLayout.LayoutParams(
            (chipText + dpx(8.4f) * 2f).toInt(),
            LinearLayout.LayoutParams.WRAP_CONTENT,
        )
        (hintPanel.layoutParams as? FrameLayout.LayoutParams)?.let {
            it.marginStart = (dpx(8f) * s).toInt()
        }
        (hanziLine.layoutParams as? LinearLayout.LayoutParams)?.let {
            it.topMargin = (dpx(28f) * s).toInt()
        }
        (rightLine.layoutParams as? FrameLayout.LayoutParams)?.let {
            it.marginEnd = dpx(12f).toInt()
            it.topMargin = dpx(5f).toInt()
        }
        hintLine1.maxWidth = (dpx(120f) * s).toInt()
        hintLine2.maxWidth = (dpx(120f) * s).toInt()

        val boxW = dpx(25f) * s
        val boxH = dpx(38f) * s
        boxViews.forEach { v ->
            v.layoutParams = LinearLayout.LayoutParams(boxW.toInt(), boxH.toInt()).apply {
                marginStart = (dpx(4f) * s).toInt()
                marginEnd = (dpx(4f) * s).toInt()
            }
            v.setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(20f) * s)
        }

        hanziBox.setPadding(
            (dpx(14f) * s).toInt(), (dpx(8f) * s).toInt(),
            (dpx(14f) * s).toInt(), (dpx(8f) * s).toInt(),
        )

        hintLine1.setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(12f) * s)
        hintLine2.setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(12f) * s)

        listOf(btnHint, btnNext, btnOrder, btnExit).forEach { b ->
            b.layoutParams = LinearLayout.LayoutParams(0, (dpx(36f) * s).toInt(), 1f).apply {
                marginStart = (dpx(3f) * s).toInt()
                marginEnd = (dpx(3f) * s).toInt()
            }
            b.setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(13f) * s)
        }
        requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = computeHeightPx()
        // 必须让 LinearLayout 自己测量子 View：三层行是靠 weight 分配高度的，
        // 只 setMeasuredDimension 会让所有子 View 停在 0 高（表现为"有条高度但全空"）。
        super.onMeasure(
            MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY),
        )
        setMeasuredDimension(w, h)
    }

    /**
     * 条高：真正的约束是「屏高 − 键盘 − 系统栏 − 输入区保留」，
     * 比例只是上限（大屏时不让它太高）。
     */
    private fun computeHeightPx(): Int {
        val dm = resources.displayMetrics
        val screenH = dm.heightPixels.toFloat()
        val kb = runCatching {
            ThemeManager.activeTheme.generalStyle.keyboardHeight.toFloat() * dm.density
        }.getOrDefault(0f).let { if (it > 0f) it else screenH * 0.36f }
        val reserve = dpx(if (land) 40f else 100f)
        val limit = screenH * 0.26f
        val avail = screenH - kb - dpx(96f) - reserve
        return maxOf(dpx(96f), minOf(limit, avail)).toInt()
    }

    // ---------------------------------------------------------------- 渲染

    fun refresh() {
        val s = PracticeGate.session
        val enabled = PracticePrefs.enabled
        if (!enabled || s == null) {
            clearContent()
            if (visibility != GONE) {
                visibility = GONE
                requestLayout()
                parent?.requestLayout()
            }
            return
        }
        render(s)
        if (visibility != VISIBLE) {
            // IME 的输入区高度是系统缓存的：长高时必须重走一次「隐藏→显示」才会重算
            if (!reshowPending) {
                reshowPending = true
                visibility = GONE
                postDelayed({
                    reshowPending = false
                    visibility = VISIBLE
                    requestLayout()
                    parent?.requestLayout()
                    runCatching { TrimeInputMethodService.current?.updateInputViewShown() }
                }, RESHOW_DELAY_MS)
            }
        } else {
            requestLayout()
        }
    }

    /** 条要收起时，先把内容清空，避免下次显示时闪一眼旧题。 */
    private fun clearContent() {
        hanziText.text = ""
        pinyinText.text = ""
        pinyinText.visibility = GONE
        progressView.text = ""
        hintPanel.visibility = GONE
        boxViews.forEach { v ->
            v.text = "_"
            v.background = boxBackground(0)
            v.setTextColor(colorOnSurface())
        }
    }

    private fun render(s: PracticeSession) {
        val e = s.entry
        if (e == null) {
            hanziText.text = "—"
            pinyinText.text = ""
            pinyinText.visibility = GONE
            progressView.text = "暂无题目"
            hintPanel.visibility = GONE
            boxViews.forEach { v ->
                v.text = "_"
                v.background = boxBackground(0)
                v.setTextColor(colorOnSurface())
            }
            return
        }
        hanziText.text = e.hanzi
        pinyinText.text = e?.pinyin ?: ""
        hanziText.visibility = VISIBLE
        pinyinText.visibility = if (e == null) GONE else VISIBLE

        progressView.text = "字频第 ${s.index + 1}"

        // 判定与显示同源：一律用 session 的模式。
        // 以前这里读 PracticePrefs.isAuxMode，一旦 pref 与 session 分叉，
        // 就会出现「胶囊文字切了、格子/提示没切」。
        val want = if (s.auxMode) s.wantedCode() else (e?.dpCode ?: "")
        boxViews.forEachIndexed { i, v ->
            v.text = if (i < s.typed.length) s.typed[i].toString() else "_"
            v.background = boxBackground(s.charState(i))
            v.setTextColor(if (i < s.typed.length) COLOR_ON_ACCENT else colorOnSurface())
        }

        // 提示区：双拼模式只给双拼码；辅助码模式给全部辅码 + 拆分（不显示双拼码）
        if (s.hintOn) {
            if (s.auxMode) {
                hintLine1.text = "辅码　" + (s.allAuxCodes().takeIf { it.isNotEmpty() }?.joinToString("｜") ?: want)
                hintLine2.text = "拆分　" + (e?.split?.ifEmpty { "—" } ?: "—")
            } else {
                // 零声母 2 键音节有两种打法：主码后补「或 an」，避免用户以为只有一种
            val alts = s.altCodes()
            hintLine1.text = "双拼　" + want + (if (alts.isEmpty()) "" else "（或 " + alts.joinToString("、") + "）")
                hintLine2.text = "拆分　" + (e?.split?.ifEmpty { "—" } ?: "—")
            }
            hintPanel.visibility = VISIBLE
        } else {
            hintPanel.visibility = GONE
        }

        // 显示与答题判定必须同一份真值：用 session 的 auxMode，而不是再读一次 pref。
        val aux = s.auxMode
        Timber.d(
            "practice: render aux=%s want=%s typed=%s box0=%s",
            aux, want, s.typed, boxViews.firstOrNull()?.text
        )
        // 按钮文字 = 点它会切到的模式（双拼时显示「辅码练习」）。
        modeSwitch.text = if (aux) "双拼练习" else "辅码练习"
        modeSwitch.setTextColor(if (aux) COLOR_ON_ACCENT else colorOnSurface())
        modeSwitch.background = chipBackground(aux)
        // 同上：显示「点它会切到的顺序」而不是当前顺序。
        btnOrder.text = if (PracticePrefs.order == PracticePrefs.ORDER_FREQ) "随机抽" else "按字频"
        btnNext.isEnabled = true
    }

    fun applyStyle() {
        val fill = runCatching {
            val base = ColorManager.getColor("text_back_color")
            val alpha = ((base ushr 24) and 0xFF) * 92 / 100
            (base and 0x00FFFFFF) or (alpha shl 24)
        }.getOrDefault(0xE6202124.toInt())
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dpx(10f)
        }
        // 子 View 是直角的，不裁剪就会盖住圆角，看着像「锯齿」。
        clipToOutline = true
        hanziBox.background = android.graphics.drawable.GradientDrawable().apply {
            setColor(colorSurface())
            cornerRadius = dpx(8f)
            setStroke(maxOf(1, dpx(1f).toInt()), withAlpha(colorOnSurface(), 0x3D))
        }
        hanziText.setTextColor(colorOnSurface())
        pinyinText.setTextColor(colorMuted())
        progressView.setTextColor(colorMuted())
        // 优先跟随 session；session 还没建时才退回 pref，避免把 render() 设好的胶囊覆盖回去。
        val aux = PracticeGate.session?.auxMode ?: PracticePrefs.isAuxMode
        modeSwitch.setTextColor(if (aux) COLOR_ON_ACCENT else colorOnSurface())
        modeSwitch.background = chipBackground(aux)
        hintLine1.setTextColor(colorMuted())
        hintLine2.setTextColor(colorMuted())
        listOf(btnHint, btnNext, btnOrder, btnExit).forEach { b ->
            // 浅色主题下按钮底与条底几乎同色，必须给一圈描边才看得出是按钮。
            b.background = android.graphics.drawable.GradientDrawable().apply {
                setColor(colorSurface())
                cornerRadius = dpx(10f)
                setStroke(maxOf(1, dpx(1f).toInt()), withAlpha(colorOnSurface(), 0x3D))
            }
            b.setTextColor(colorOnSurface())
        }
        Timber.d("practice: applyStyle")
    }

    // ---------------------------------------------------------------- 小工具

    private fun label(text: String, size: Float, bold: Boolean): TextView =
        TextView(context).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_PX, spx(size))
            gravity = Gravity.CENTER
            includeFontPadding = false
            if (bold) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }

    private fun button(text: String, onClick: () -> Unit): TextView =
        label(text, 13f, false).apply {
            isClickable = true
            setOnClickListener { onClick() }
        }

    private fun chipBackground(active: Boolean): android.graphics.drawable.GradientDrawable =
        android.graphics.drawable.GradientDrawable().apply {
            setColor(if (active) colorAccent() else colorSurface())
            cornerRadius = dpx(9f)
            if (!active) setStroke(maxOf(1, dpx(1f).toInt()), withAlpha(colorOnSurface(), 0x3D))
        }

    /** 码格底：未输入＝带描边的空框（浅色主题也看得见），已输入＝实心绿/红。 */
    private fun boxBackground(state: Int): android.graphics.drawable.GradientDrawable =
        android.graphics.drawable.GradientDrawable().apply {
            setColor(
                when (state) {
                    1 -> COLOR_OK
                    2 -> COLOR_BAD
                    else -> colorSurface()
                },
            )
            if (state != 1 && state != 2) {
                setStroke(maxOf(1, dpx(1f).toInt()), withAlpha(colorOnSurface(), 0x3D))
            }
        }

    private fun withAlpha(color: Int, alpha: Int): Int = (color and 0x00FFFFFF) or (alpha shl 24)

    private fun colorAccent(): Int = runCatching {
        ColorManager.getColor("hilited_key_back_color")
    }.getOrDefault(0xFF7FB39A.toInt())

    private fun colorSurface(): Int = runCatching {
        ColorManager.getColor("key_back_color")
    }.getOrDefault(0x33FFFFFF)

    private fun colorOnSurface(): Int = runCatching {
        ColorManager.getColor("key_text_color")
    }.getOrDefault(0xFFFFFFFF.toInt())

    private fun colorMuted(): Int = runCatching {
        ColorManager.getColor("key_symbol_color")
    }.getOrDefault(0x99FFFFFF.toInt())

    private fun dpx(v: Float): Float = v * resources.displayMetrics.density
    private fun spx(v: Float): Float = v * resources.displayMetrics.scaledDensity

    private companion object {
        private val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        private const val RESHOW_DELAY_MS = 60L
        private const val COLOR_OK = 0xFF1E8E3E.toInt()
        private const val COLOR_BAD = 0xFFD93025.toInt()
        private const val COLOR_ON_ACCENT = 0xFFFFFFFF.toInt()
    }
}
