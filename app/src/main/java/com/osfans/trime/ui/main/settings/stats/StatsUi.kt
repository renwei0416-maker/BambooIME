/*
 * SPDX-FileCopyrightText: 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main.settings.stats

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.pow

/** Small, dependency-free helpers shared by the input report views and its share card. */
internal object StatsUi {
    fun dp(context: Context, value: Float): Int = (value * context.resources.displayMetrics.density + 0.5f).toInt()

    fun dpF(context: Context, value: Float): Float = value * context.resources.displayMetrics.density

    fun sp(context: Context, value: Float): Float = value * context.resources.displayMetrics.scaledDensity

    fun number(value: Long): String = NumberFormat.getIntegerInstance().format(value)

    fun decimal(value: Double, digits: Int = 1): String = String.format(Locale.US, "%.${digits}f", value)

    fun percent(part: Long, total: Long): String {
        if (total <= 0L) return "0%"
        val value = part * 100.0 / total
        return when {
            value > 0.0 && value < 0.1 -> "<0.1%"
            value >= 99.95 -> "100%"
            else -> String.format(Locale.US, "%.1f%%", value)
        }
    }

    /** Compact number for axes and narrow cards: 1.2K / 3.4M / 1.2B. */
    fun compact(value: Long): String {
        if (value < 0L) return "0"
        val abs = value.toDouble()
        return when {
            abs >= 1_000_000_000.0 -> "${trim(abs / 1_000_000_000.0)}B"
            abs >= 1_000_000.0 -> "${trim(abs / 1_000_000.0)}M"
            abs >= 1_000.0 -> "${trim(abs / 1_000.0)}K"
            else -> value.toString()
        }
    }

    private fun trim(value: Double): String = if (value >= 100.0) String.format(Locale.US, "%.0f", value) else String.format(Locale.US, "%.1f", value)

    fun rounded(
        color: Int,
        radiusPx: Float,
        strokeColor: Int? = null,
        strokeWidthPx: Int = 0,
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(color)
        cornerRadius = radiusPx
        if (strokeColor != null && strokeWidthPx > 0) {
            setStroke(strokeWidthPx, strokeColor)
        }
    }

    fun withAlpha(color: Int, fraction: Float): Int {
        val alpha = (Color.alpha(color) * fraction.coerceIn(0f, 1f) + 0.5f).toInt()
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))
    }

    fun mix(
        from: Int,
        to: Int,
        fraction: Float,
    ): Int {
        val t = fraction.coerceIn(0f, 1f)
        fun channel(a: Int, b: Int) = (a + (b - a) * t + 0.5f).toInt().coerceIn(0, 255)
        return Color.argb(
            channel(Color.alpha(from), Color.alpha(to)),
            channel(Color.red(from), Color.red(to)),
            channel(Color.green(from), Color.green(to)),
            channel(Color.blue(from), Color.blue(to)),
        )
    }

    /** WCAG relative luminance. Used to keep labels readable on accent-colored cells. */
    fun luminance(color: Int): Double {
        fun linear(channel: Int): Double {
            val value = channel / 255.0
            return if (value <= 0.04045) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * linear(Color.red(color)) +
            0.7152 * linear(Color.green(color)) +
            0.0722 * linear(Color.blue(color))
    }

    fun contrastText(background: Int): Int {
        val l = luminance(background)
        val withWhite = 1.05 / (l + 0.05)
        val withInk = (l + 0.05) / (luminance(0xFF12161D.toInt()) + 0.05)
        return if (withWhite >= withInk) Color.WHITE else 0xFF12161D.toInt()
    }
}
