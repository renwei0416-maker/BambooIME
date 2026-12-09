/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main.hub

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import androidx.core.animation.doOnEnd
import com.osfans.trime.ui.common.SettingsMotion
import kotlin.math.roundToInt

/**
 * 设置 Hub 里的开关：墨色胶囊轨道 + 白色圆点，不做任何描边阴影。
 *
 * 与 `SwitchCompat` 外观无关，纯自绘，尺寸 44×26dp，圆点 20dp。
 */
class HubSwitchView
    @JvmOverloads
    constructor(
        context: Context,
        attrs: AttributeSet? = null,
    ) : View(context, attrs) {
    var trackOnColor: Int = 0xFF171A20.toInt()
    var trackOffColor: Int = 0xFFE6E8EE.toInt()
    var thumbColor: Int = 0xFFFFFFFF.toInt()

    /** 0 = 关，1 = 开；绘制时按动画进度插值。 */
    private var progress = 0f

    var checked: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (isLaidOut) {
                animateTo(if (value) 1f else 0f)
            } else {
                progress = if (value) 1f else 0f
                invalidate()
            }
        }

    /** 用户点按时回调（只回调，不二次写 checked，避免递归）。 */
    var onToggled: ((Boolean) -> Unit)? = null

    private val trackPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
    private val thumbPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
    private val trackRect = RectF()

    private fun animateTo(
        target: Float,
        animate: Boolean = true,
    ) {
        if (!animate) {
            progress = target
            invalidate()
            return
        }
        ValueAnimator.ofFloat(progress, target).apply {
            duration = SettingsMotion.SWITCH_MS
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidate()
            }
            doOnEnd { progress = target }
            start()
        }
    }

    override fun onMeasure(
        widthMeasureSpec: Int,
        heightMeasureSpec: Int,
    ) {
        val width = resolveSize(dp(44f), widthMeasureSpec)
        val height = resolveSize(dp(26f), heightMeasureSpec)
        setMeasuredDimension(width, height)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val h = height.toFloat()
        val w = width.toFloat()
        val thumbSize = dp(20f).toFloat()
        val pad = (h - thumbSize) / 2f

        trackPaint.color = blend(trackOffColor, trackOnColor, progress)
        trackRect.set(0f, 0f, w, h)
        canvas.drawRoundRect(trackRect, h / 2f, h / 2f, trackPaint)

        thumbPaint.color = thumbColor
        val left = pad + (w - thumbSize - pad * 2f) * progress
        canvas.drawCircle(left + thumbSize / 2f, h / 2f, thumbSize / 2f, thumbPaint)
    }

    init {
        isClickable = true
        isFocusable = true
        contentDescription = null
    }

    override fun performClick(): Boolean {
        toggle()
        return super.performClick()
    }

    /** 供行点击调用：切换状态并回调。 */
    fun toggle() {
        checked = !checked
        onToggled?.invoke(checked)
    }

    private fun dp(value: Float): Int = (value * resources.displayMetrics.density).roundToInt()

    private fun blend(
        from: Int,
        to: Int,
        ratio: Float,
    ): Int {
        val r = (((from shr 16) and 0xFF) * (1 - ratio) + ((to shr 16) and 0xFF) * ratio).roundToInt()
        val g = (((from shr 8) and 0xFF) * (1 - ratio) + ((to shr 8) and 0xFF) * ratio).roundToInt()
        val b = ((from and 0xFF) * (1 - ratio) + (to and 0xFF) * ratio).roundToInt()
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}
