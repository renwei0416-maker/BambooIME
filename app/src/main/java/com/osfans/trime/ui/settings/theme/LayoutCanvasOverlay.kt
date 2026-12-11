/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * 布局画布手势层（P2 重写，交互参考 wanxiang-ime 的 KeyboardCanvasOverlay，
 * 只借手势/插入线/无障碍结构，代码重新实现）：
 *
 * - 单击键 = 切换选中；单击空白 = 清空选择；双击 = 让属性面板聚焦该键；
 * - 长按键 = 选中该键（若未选中）+ 进入拖动 + 震动反馈 + 禁止父容器拦截；
 * - 拖动中：手指在某个键矩形内 = 高亮交换目标；否则按「最近行 + 行内第一个
 *   中心 x 大于手指的键」算插入槽并画插入线；
 * - 松手：交换目标存在 → onSwap；否则 onMove；移出画布 / ACTION_CANCEL /
 *   ACTION_POINTER_DOWN → 取消；
 * - 每行右侧保留 P1 的「＋」按钮（在该行末尾加键）。
 *
 * 几何全部来自 ThemePreviewView 绘制后缓存的 rect（lastKeyRects / displayedKeyPaths /
 * lastRowBands / lastRowIndices），这里不重算缩放和留白。
 */
package com.osfans.trime.ui.settings.theme

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.customview.widget.ExploreByTouchHelper
import com.osfans.trime.ui.common.SettingsTokens
import com.osfans.trime.ui.common.SettingsTokensResolver
import kotlin.math.abs
import kotlin.math.hypot

/** 画布上一个键的几何 + 展示信息，由 Fragment 提供 boundsProvider。 */
data class EditorKeyBounds(
    val path: KeyPath,
    val rect: RectF,
    val label: String,
) {
    val row: Int get() = path.row
    val column: Int get() = path.column
}

class LayoutCanvasOverlay(context: Context) : View(context) {
    /** 预览视图；几何与行带都从它取。 */
    var target: ThemePreviewView? = null

    /** 键边界来源；Fragment 每次渲染重建（含 label）。 */
    var boundsProvider: (() -> List<EditorKeyBounds>)? = null

    /** 当前选中集合（Fragment 维护，覆盖层只负责画）。 */
    var selected: Set<KeyPath> = emptySet()
        set(value) {
            field = value
            invalidate()
        }

    var tokens: SettingsTokens = SettingsTokensResolver.resolve(context)
        set(value) {
            field = value
            selectionPaint.color = value.accent
            swapFillPaint.color = value.accent
            insertPaint.color = insertRed
            ghostPaint.color = value.accent
            invalidate()
        }

    // ---------------------------------------------------------------- 回调

    var onToggleSelect: ((KeyPath) -> Unit)? = null
    var onSelectOnly: ((KeyPath) -> Unit)? = null
    var onClearSelection: (() -> Unit)? = null
    var onShowInspector: ((KeyPath) -> Unit)? = null
    var onMove: ((src: KeyPath, dstRow: Int, dstIndex: Int) -> Unit)? = null
    var onSwap: ((src: KeyPath, dst: KeyPath) -> Unit)? = null
    /** P1 保留：该行右侧「＋」→ 打开键库。 */
    var onAddKey: ((row: Int) -> Unit)? = null

    // ---------------------------------------------------------------- 画笔

    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val plusRadius = dp(13f)

    /** 距键左右边缘小于该值时视为「插在键缝」，否则视为「拖到键上交换」。 */
    private val insertEdge = dp(7f)

    /** 插入槽颜色固定用红色，和交换高亮（主题色）区分开。 */
    private val insertRed = 0xFFE5484D.toInt()

    private val plusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xE6E8C87A.toInt()
        style = Paint.Style.FILL
    }
    private val plusStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x9910131A.toInt()
        style = Paint.Style.STROKE
        strokeWidth = dp(1.5f)
    }
    private val plusText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF10131A.toInt()
        textAlign = Paint.Align.CENTER
        textSize = dp(18f)
        typeface = Typeface.DEFAULT_BOLD
    }
    private val selectionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2f)
        color = tokens.accent
    }
    private val insertPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(3.5f)
        strokeCap = Paint.Cap.ROUND
        color = insertRed
    }
    private val swapFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = tokens.accent
    }
    private val swapStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2f)
        color = tokens.accent
    }
    private val rowDimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = tokens.accent
    }
    private val ghostPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = tokens.accent
    }

    // ---------------------------------------------------------------- 状态

    private var downKey: KeyPath? = null
    private var downX = 0f
    private var downY = 0f

    private var dragging = false
    private var dragSrc: KeyPath? = null
    private var dragStartRow = -1
    private var fingerX = 0f
    private var fingerY = 0f

    private var swapTarget: KeyPath? = null
    private var insertRow = -1
    private var insertIndex = -1
    private var insertX = 0f

    private var plusRow = -1
    private var plusMoved = false

    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            if (dragging) return true
            val key = hitKey(e.x, e.y)
            if (key != null) onToggleSelect?.invoke(key) else onClearSelection?.invoke()
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            val key = hitKey(e.x, e.y) ?: downKey ?: return false
            onShowInspector?.invoke(key)
            return true
        }

        override fun onLongPress(e: MotionEvent) {
            val key = hitKey(e.x, e.y) ?: return
            startDrag(key, e.x, e.y)
        }
    })

    private val a11yHelper = object : ExploreByTouchHelper(this) {
        override fun getVirtualViewAt(x: Float, y: Float): Int {
            val keys = visibleBounds()
            keys.forEachIndexed { index, bounds ->
                if (bounds.rect.contains(x, y)) return index
            }
            return HOST_ID
        }

        override fun getVisibleVirtualViews(virtualViewIds: MutableList<Int>) {
            if (!isShown) return
            visibleBounds().forEachIndexed { index, _ -> virtualViewIds.add(index) }
        }

        override fun onPopulateNodeForVirtualView(virtualViewId: Int, node: AccessibilityNodeInfoCompat) {
            val bounds = visibleBounds().getOrNull(virtualViewId)
            if (bounds == null) {
                node.contentDescription = "空白区域"
                node.setBoundsInParent(Rect(0, 0, 1, 1))
                return
            }
            val label = bounds.label.ifBlank { "按键" }
            node.contentDescription = "第${bounds.row + 1}行第${bounds.column + 1}键，$label"
            node.isClickable = true
            node.addAction(AccessibilityNodeInfoCompat.ACTION_CLICK)
            val rect = Rect()
            bounds.rect.round(rect)
            node.setBoundsInParent(rect)
        }

        override fun onPerformActionForVirtualView(
            virtualViewId: Int,
            action: Int,
            arguments: Bundle?,
        ): Boolean {
            if (action != AccessibilityNodeInfoCompat.ACTION_CLICK) return false
            val bounds = visibleBounds().getOrNull(virtualViewId) ?: return false
            onToggleSelect?.invoke(bounds.path)
            return true
        }
    }

    init {
        setWillNotDraw(false)
        isClickable = true
        isFocusable = true
        ViewCompat.setAccessibilityDelegate(this, a11yHelper)
    }

    private fun dp(v: Float): Float = v * density

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // 右缘「＋」列加入系统手势排除区，防止点按被返回手势吞掉。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            systemGestureExclusionRects = listOf(Rect(w - dp(60f).toInt(), 0, w, h))
        }
    }

    private fun visibleBounds(): List<EditorKeyBounds> =
        if (isShown) boundsProvider?.invoke().orEmpty() else emptyList()

    // ---------------------------------------------------------------- 触摸

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                downKey = hitKey(event.x, event.y)
                plusRow = hitPlus(event.x, event.y)
                plusMoved = false
                if (plusRow >= 0) {
                    gestureDetector.onTouchEvent(event)
                    return true
                }
                return gestureDetector.onTouchEvent(event) || true
            }

            MotionEvent.ACTION_MOVE -> {
                gestureDetector.onTouchEvent(event)
                if (plusRow >= 0) {
                    if (hypot(event.x - downX, event.y - downY) > touchSlop) plusMoved = true
                    return true
                }
                if (dragging) {
                    fingerX = event.x
                    fingerY = event.y
                    updateDragTarget(event.x, event.y)
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (plusRow >= 0) {
                    if (!plusMoved) {
                        onAddKey?.invoke(plusRow)
                        performClick()
                    }
                    plusRow = -1
                    downKey = null
                    return true
                }
                gestureDetector.onTouchEvent(event)
                if (dragging) finishDrag(event.x, event.y)
                downKey = null
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                gestureDetector.onTouchEvent(event)
                cancelDrag()
                plusRow = -1
                downKey = null
                return true
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                cancelDrag()
                return true
            }
        }
        return true
    }

    override fun dispatchHoverEvent(event: MotionEvent): Boolean =
        a11yHelper.dispatchHoverEvent(event) || super.dispatchHoverEvent(event)

    // ---------------------------------------------------------------- 命中

    private fun hitKey(x: Float, y: Float): KeyPath? {
        visibleBounds().forEach { bounds ->
            if (bounds.rect.contains(x, y)) return bounds.path
        }
        return null
    }

    /** 「＋」离右缘留 34dp，避开系统手势返回区，避免点按被系统吞掉。 */
    private fun plusCenter(band: RectF): FloatArray =
        floatArrayOf(width - dp(34f) + dp(10f), band.centerY())

    private fun hitPlus(x: Float, y: Float): Int {
        val preview = target ?: return -1
        if (dragging) return -1
        // 只按圆点命中（比绘制半径略大），避免整条竖带吞掉最右键的点选。
        preview.lastRowBands.forEachIndexed { index, band ->
            val center = plusCenter(band)
            if (hypot(x - center[0], y - center[1]) <= plusRadius * 1.25f) {
                return preview.lastRowIndices.getOrNull(index) ?: -1
            }
        }
        return -1
    }

    // ---------------------------------------------------------------- 拖动

    private fun startDrag(path: KeyPath, x: Float, y: Float) {
        if (selected.none { it == path }) onSelectOnly?.invoke(path)
        dragging = true
        dragSrc = path
        dragStartRow = path.row
        fingerX = x
        fingerY = y
        swapTarget = null
        insertRow = -1
        insertIndex = -1
        parent?.requestDisallowInterceptTouchEvent(true)
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        invalidate()
    }

    private fun cancelDrag() {
        if (!dragging) return
        dragging = false
        dragSrc = null
        dragStartRow = -1
        swapTarget = null
        insertRow = -1
        insertIndex = -1
        parent?.requestDisallowInterceptTouchEvent(false)
        invalidate()
    }

    private fun finishDrag(x: Float, y: Float) {
        val src = dragSrc
        val swap = swapTarget
        val row = insertRow
        val index = insertIndex
        val inside = x >= 0f && y >= 0f && x <= width && y <= height
        cancelDrag()
        if (src == null || !inside) return
        if (swap != null) {
            onSwap?.invoke(src, swap)
        } else if (row >= 0 && index >= 0) {
            onMove?.invoke(src, row, index)
        }
    }

    /**
     * 更新落点：靠近键缝/行首/行尾（或空白、空行）→ 插入槽，画红色插入线；
     * 落在键中心区域（离左右边缘都超过 [insertEdge]）→ 交换目标。
     * 这样拖到键中间是替换，拖到两个键之间/行两端是插入，两者共存。
     */
    private fun updateDragTarget(x: Float, y: Float) {
        swapTarget = null
        insertRow = -1
        insertIndex = -1
        if (x < 0f || y < 0f || x > width || y > height) return

        val preview = target ?: return
        val bounds = visibleBounds()
        val src = dragSrc ?: return

        var bandIndex = -1
        var bestDistance = Float.MAX_VALUE
        preview.lastRowBands.forEachIndexed { index, band ->
            val d = abs(y - band.centerY())
            if (d < bestDistance) {
                bestDistance = d
                bandIndex = index
            }
        }
        if (bandIndex < 0) return
        val row = preview.lastRowIndices.getOrNull(bandIndex) ?: return
        val band = preview.lastRowBands[bandIndex]
        val rowKeys = bounds.filter { it.row == row }.sortedBy { it.column }

        val under = bounds.firstOrNull { it.rect.contains(x, y) }
        if (under != null && under.path != src) {
            val edge = minOf(x - under.rect.left, under.rect.right - x)
            if (edge > insertEdge) {
                swapTarget = under.path
                return
            }
        }

        insertRow = row
        if (rowKeys.isEmpty()) {
            insertIndex = 0
            insertX = band.left + dp(2f)
            return
        }
        if (under != null && under.row == row) {
            val before = x < under.rect.centerX()
            insertIndex = rowKeys.indexOfFirst { it.path == under.path }.let {
                if (it < 0) 0 else if (before) it else it + 1
            }
            insertX = if (before) under.rect.left else under.rect.right
            return
        }
        val first = rowKeys.indexOfFirst { it.rect.centerX() > x }
        insertIndex = if (first < 0) rowKeys.size else first
        insertX = if (first < 0) rowKeys.last().rect.right else rowKeys[first].rect.left
    }

    // ---------------------------------------------------------------- 绘制

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val preview = target ?: return
        if (!isShown) return

        if (!dragging) {
            preview.lastRowBands.forEach { band ->
                val center = plusCenter(band)
                canvas.drawCircle(center[0], center[1], plusRadius, plusPaint)
                canvas.drawCircle(center[0], center[1], plusRadius, plusStroke)
                val baseline = center[1] - (plusText.ascent() + plusText.descent()) / 2f
                canvas.drawText("+", center[0], baseline, plusText)
            }
        }

        val bounds = boundsProvider?.invoke().orEmpty()
        // 选中描边
        selectionPaint.alpha = if (dragging) 140 else 255
        bounds.forEach { b ->
            if (selected.any { it == b.path }) {
                canvas.drawRoundRect(b.rect, dp(6f), dp(6f), selectionPaint)
            }
        }

        if (!dragging) return

        val src = dragSrc
        if (src != null) {
            preview.lastRowBands.forEachIndexed { index, band ->
                if (preview.lastRowIndices.getOrNull(index) == dragStartRow) {
                    rowDimPaint.alpha = 28
                    canvas.drawRect(band, rowDimPaint)
                }
            }
        }

        val swap = swapTarget
        if (swap != null) {
            bounds.firstOrNull { it.path == swap }?.let { target ->
                swapFillPaint.alpha = 64
                canvas.drawRoundRect(target.rect, dp(6f), dp(6f), swapFillPaint)
                canvas.drawRoundRect(target.rect, dp(6f), dp(6f), swapStrokePaint)
            }
            return
        }

        if (insertRow >= 0 && insertIndex >= 0) {
            val band = preview.lastRowBands.firstOrNull { b ->
                preview.lastRowIndices.getOrNull(preview.lastRowBands.indexOf(b)) == insertRow
            }
            if (band != null) {
                canvas.drawLine(insertX, band.top + dp(3f), insertX, band.bottom - dp(3f), insertPaint)
            }
        }

        ghostPaint.alpha = 70
        canvas.drawCircle(fingerX, fingerY, dp(12f), ghostPaint)
    }

    // ---------------------------------------------------------------- 测量

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // 不能简单 setMeasuredDimension(measuredWidth...)；WRAP_CONTENT 的父容器会被撑高。
        setMeasuredDimension(
            getDefaultSize(suggestedMinimumWidth, widthMeasureSpec),
            resolveSize(suggestedMinimumHeight, heightMeasureSpec),
        )
    }
}
