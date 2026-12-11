/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main.settings

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.Spinner
import android.widget.TextView
import com.osfans.trime.R
import com.osfans.trime.ui.common.SettingsTokens
import kotlin.math.pow

/**
 * 方案工具页的运行时配色。
 *
 * 布局 `fragment_scheme_tool.xml` 不再写任何颜色，只留 tag
 * （card / section / text / sub / input / segment / primary / secondary / chip / row /
 * divider / overlayCard / scrim）。这里按 [com.osfans.trime.ui.common.SettingsTokensResolver]
 * 解析出的 tokens 统一上色：「跟随键盘主题配色」开着时与键盘主题一致，关着时与默认设置页
 * 的深/浅色一致；圆角、描边也与设置页卡片对齐。
 */
class SchemeToolStyle(
    private val context: Context,
    val tokens: SettingsTokens,
) {
    private val density = context.resources.displayMetrics.density

    /** 实心强调色按钮上的文字/图标色：按强调色亮度选深或浅。 */
    val onAccent: Int =
        if (luminance(tokens.accent) > 0.55f) 0xFF10131A.toInt() else 0xFFFFFFFF.toInt()

    private fun dp(value: Float): Int = (value * density).toInt()

    /** 设置页卡片：卡片底 + 12dp 圆角，不描边（见 SettingsCardDecoration）。 */
    fun card(radiusDp: Float = 12f): Drawable =
        GradientDrawable().apply {
            setColor(tokens.card)
            cornerRadius = radiusDp * density
        }

    fun overlayCard(): Drawable =
        GradientDrawable().apply {
            setColor(tokens.card)
            cornerRadius = 18f * density
            setStroke(dp(1f), tokens.divider)
        }

    fun scrim(): Drawable =
        GradientDrawable().apply {
            setColor(withAlpha(tokens.background, 0.86f))
        }

    fun input(): Drawable =
        GradientDrawable().apply {
            setColor(tokens.background)
            cornerRadius = 12f * density
            setStroke(dp(1f), tokens.divider)
        }

    fun chip(): Drawable =
        GradientDrawable().apply {
            setColor(tokens.chip)
            cornerRadius = 9f * density
        }

    fun primary(): Drawable {
        val pressed = if (tokens.isDark) blend(tokens.accent, 0xFFFFFFFF.toInt(), 0.18f) else blend(tokens.accent, 0xFF000000.toInt(), 0.18f)
        return stateDrawable(checked = pressed, normal = tokens.accent, radiusDp = 12f)
    }

    fun secondary(): Drawable {
        val pressed = blend(tokens.chip, tokens.textPrimary, 0.08f)
        return stateDrawable(checked = pressed, normal = tokens.chip, radiusDp = 12f, stroke = tokens.divider)
    }

    /** 分段选择（RadioButton）：选中＝强调色实心，未选＝卡片底 + 描边。 */
    fun segment(): Drawable =
        StateListDrawable().apply {
            addState(
                intArrayOf(android.R.attr.state_checked),
                GradientDrawable().apply {
                    setColor(tokens.accent)
                    cornerRadius = 10f * density
                },
            )
            addState(
                intArrayOf(),
                GradientDrawable().apply {
                    setColor(tokens.card)
                    cornerRadius = 10f * density
                    setStroke(dp(1f), tokens.divider)
                },
            )
        }

    fun segmentText(): ColorStateList =
        ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(onAccent, tokens.textSecondary),
        )

    /** 工具区普通行：按下时浅底，其余透明。 */
    fun row(): Drawable =
        StateListDrawable().apply {
            addState(
                intArrayOf(android.R.attr.state_pressed),
                GradientDrawable().apply {
                    setColor(blend(tokens.card, tokens.textPrimary, 0.07f))
                    cornerRadius = 10f * density
                },
            )
            addState(
                intArrayOf(),
                GradientDrawable().apply {
                    setColor(0x00000000)
                    cornerRadius = 10f * density
                },
            )
        }

    /** 已建好的控件按 tag 重新上色（onViewCreated / onResume 各一次）。 */
    fun applyTo(root: View) {
        root.setBackgroundColor(tokens.background)
        applyTags(root)
        root.findViewById<ProgressBar>(R.id.busyBar)?.apply {
            progressTintList = ColorStateList.valueOf(tokens.accent)
            progressBackgroundTintList = ColorStateList.valueOf(blend(tokens.card, tokens.textPrimary, 0.10f))
        }
        root.findViewById<Spinner>(R.id.schemeSpinner)?.setPopupBackgroundDrawable(card())
    }

    /** 只按 tag 上色、不动底色：给代码里新建的一行/一个按钮单独套样式。 */
    fun applyTags(view: View) {
        when (view.tag as? String) {
            TAG_CARD -> view.background = card()
            TAG_OVERLAY -> view.background = overlayCard()
            TAG_SCRIM -> view.background = scrim()
            TAG_SECTION -> (view as? TextView)?.setTextColor(tokens.textSecondary)
            TAG_TEXT -> (view as? TextView)?.setTextColor(tokens.textPrimary)
            TAG_SUB -> (view as? TextView)?.setTextColor(tokens.textSecondary)
            TAG_INPUT -> {
                view.background = input()
                (view as? EditText)?.let {
                    it.setTextColor(tokens.textPrimary)
                    it.setHintTextColor(tokens.textSecondary)
                }
            }
            TAG_SEGMENT -> {
                view.background = segment()
                (view as? TextView)?.setTextColor(segmentText())
            }
            TAG_PRIMARY -> {
                view.background = primary()
                (view as? TextView)?.setTextColor(onAccent)
                syncEnabledAlpha(view)
            }
            TAG_SECONDARY -> {
                view.background = secondary()
                (view as? TextView)?.setTextColor(tokens.textPrimary)
                syncEnabledAlpha(view)
            }
            TAG_CHIP -> view.background = chip()
            TAG_ROW -> view.background = row()
            TAG_DIVIDER -> view.setBackgroundColor(tokens.divider)
        }
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) applyTags(view.getChildAt(index))
        }
    }

    /** 按钮 enabled 变化后同步透明度（禁用态看起来不能点）。 */
    fun syncEnabledAlpha(view: View) {
        view.alpha = if (view.isEnabled) 1f else 0.45f
    }

    private fun stateDrawable(
        checked: Int,
        normal: Int,
        radiusDp: Float,
        stroke: Int? = null,
    ): Drawable =
        StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), shape(checked, radiusDp, stroke))
            addState(intArrayOf(), shape(normal, radiusDp, stroke))
        }

    private fun shape(
        fill: Int,
        radiusDp: Float,
        stroke: Int?,
    ): Drawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = radiusDp * density
            if (stroke != null) setStroke(dp(1f), stroke)
        }

    companion object {
        const val TAG_CARD = "card"
        const val TAG_OVERLAY = "overlayCard"
        const val TAG_SCRIM = "scrim"
        const val TAG_SECTION = "section"
        const val TAG_TEXT = "text"
        const val TAG_SUB = "sub"
        const val TAG_INPUT = "input"
        const val TAG_SEGMENT = "segment"
        const val TAG_PRIMARY = "primary"
        const val TAG_SECONDARY = "secondary"
        const val TAG_CHIP = "chip"
        const val TAG_ROW = "row"
        const val TAG_DIVIDER = "divider"

        fun withAlpha(color: Int, alpha: Float): Int {
            val a = (alpha.coerceIn(0f, 1f) * 255).toInt()
            return (color and 0x00FFFFFF) or (a shl 24)
        }

        fun blend(base: Int, tint: Int, ratio: Float): Int {
            val r = ratio.coerceIn(0f, 1f)
            fun mix(a: Int, b: Int) = (a + (b - a) * r).toInt().coerceIn(0, 255)
            val red = mix((base shr 16) and 0xFF, (tint shr 16) and 0xFF)
            val green = mix((base shr 8) and 0xFF, (tint shr 8) and 0xFF)
            val blue = mix(base and 0xFF, tint and 0xFF)
            return (0xFF shl 24) or (red shl 16) or (green shl 8) or blue
        }

        fun luminance(color: Int): Float {
            fun channel(value: Int): Float {
                val s = value / 255f
                return if (s <= 0.03928f) s / 12.92f else ((s + 0.055f) / 1.055f).pow(2.4f)
            }
            return 0.2126f * channel((color shr 16) and 0xFF) +
                0.7152f * channel((color shr 8) and 0xFF) +
                0.0722f * channel(color and 0xFF)
        }
    }
}
