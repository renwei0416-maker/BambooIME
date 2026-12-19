/*
 * SPDX-FileCopyrightText: 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main.settings.stats

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.view.View
import com.osfans.trime.data.stats.InputStatsChartGranularity
import com.osfans.trime.data.stats.InputStatsChartSlot
import com.osfans.trime.data.stats.InputStatsKeys
import com.osfans.trime.ui.common.SettingsTokens
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Deep graphite hero with a restrained accent halo and concentric report rings. */
internal class StatsHeroDrawable(
    private val radiusPx: Float,
    private val startColor: Int,
    private val endColor: Int,
    private val glowColor: Int,
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var drawAlpha = 255

    override fun draw(canvas: Canvas) {
        if (bounds.isEmpty) return
        val rect = RectF(bounds)
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        val clip = Path().apply {
            addRoundRect(rect, radiusPx, radiusPx, Path.Direction.CW)
        }
        canvas.save()
        canvas.clipPath(clip)

        paint.style = Paint.Style.FILL
        paint.alpha = drawAlpha
        paint.shader = LinearGradient(
            bounds.left.toFloat(),
            bounds.top.toFloat(),
            bounds.right.toFloat(),
            bounds.bottom.toFloat(),
            startColor,
            endColor,
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(rect, paint)

        paint.shader = null
        paint.color = StatsUi.withAlpha(glowColor, 0.22f)
        canvas.drawCircle(bounds.right - w * 0.11f, bounds.top + h * 0.02f, h * 0.92f, paint)

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = radiusPx * 0.075f
        paint.color = StatsUi.withAlpha(glowColor, 0.26f)
        canvas.drawCircle(bounds.right - w * 0.13f, bounds.top + h * 0.36f, h * 0.60f, paint)
        paint.color = StatsUi.withAlpha(glowColor, 0.14f)
        canvas.drawCircle(bounds.right - w * 0.13f, bounds.top + h * 0.36f, h * 0.96f, paint)

        paint.style = Paint.Style.FILL
        paint.color = StatsUi.withAlpha(glowColor, 0.30f)
        val dot = radiusPx * 0.12f
        for (row in 0..2) {
            for (col in 0..3) {
                val x = bounds.right - w * 0.26f + col * dot * 4.0f
                val y = bounds.top + h * 0.18f + row * dot * 4.0f
                canvas.drawCircle(x, y, dot * (1f - row * 0.15f), paint)
            }
        }
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) {
        drawAlpha = alpha.coerceIn(0, 255)
        invalidateSelf()
    }

    override fun getAlpha(): Int = drawAlpha

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/** Rounded, quiet column chart used for the daily / monthly / yearly input trend. */
internal class InputStatsTrendChartView(
    context: Context,
    private val tokens: SettingsTokens,
) : View(context) {
    private val density = resources.displayMetrics.density
    private val scaledDensity = resources.displayMetrics.scaledDensity
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        isSubpixelText = true
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        isSubpixelText = true
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    private val mediumPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        isSubpixelText = true
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val barRect = RectF()
    private var slots: List<InputStatsChartSlot> = emptyList()

    init {
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    fun setData(value: List<InputStatsChartSlot>) {
        slots = value
        val total = value.sumOf { it.chars }
        contentDescription = "输入趋势柱状图，${value.size} 个数据点，合计 ${StatsUi.number(total)} 字"
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val values = slots.map { it.chars }
        if (slots.isEmpty() || values.all { it <= 0L }) {
            drawEmpty(canvas, w, h)
            return
        }

        val left = 30f * density
        val right = w - 4f * density
        val top = 13f * density
        val bottom = h - 19f * density
        val plotHeight = (bottom - top).coerceAtLeast(1f)
        val maxValue = values.maxOrNull()?.coerceAtLeast(1L) ?: 1L
        val axisMax = niceCeil(maxValue)

        textPaint.textSize = 8.3f * scaledDensity
        textPaint.color = tokens.textSecondary
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = density
        for (step in 0..2) {
            val y = bottom - plotHeight * step / 2f
            paint.color = if (step == 0) StatsUi.withAlpha(tokens.divider, 0.95f) else StatsUi.withAlpha(tokens.divider, 0.62f)
            canvas.drawLine(left, y, right, y, paint)
        }
        paint.style = Paint.Style.FILL

        textPaint.textAlign = Paint.Align.RIGHT
        val baseline = textPaint.fontMetrics
        for (step in 0..2) {
            val y = bottom - plotHeight * step / 2f
            val label = StatsUi.compact(axisMax * step / 2L)
            canvas.drawText(label, left - 5f * density, y - (baseline.ascent + baseline.descent) / 2f, textPaint)
        }

        val count = slots.size.toFloat()
        val slotWidth = (right - left) / count
        val barWidth = min(17f * density, slotWidth * 0.58f)
        val radius = min(4.5f * density, barWidth / 2f)
        val gradientHi = StatsUi.mix(tokens.accent, Color.WHITE, 0.32f)
        for (index in slots.indices) {
            val value = slots[index].chars
            if (value <= 0L) continue
            val barHeight = plotHeight * (value.toDouble() / axisMax.toDouble()).toFloat()
            if (barHeight < 1f) continue
            val centerX = left + slotWidth * (index + 0.5f)
            barRect.set(centerX - barWidth / 2f, bottom - barHeight, centerX + barWidth / 2f, bottom)
            paint.shader = LinearGradient(
                0f,
                barRect.top,
                0f,
                barRect.bottom,
                gradientHi,
                tokens.accent,
                Shader.TileMode.CLAMP,
            )
            paint.color = tokens.accent
            paint.style = Paint.Style.FILL
            canvas.drawRoundRect(barRect, radius, radius, paint)
            // Square off the rounded bottom so every bar sits on the same baseline.
            canvas.drawRect(barRect.left, barRect.bottom - radius, barRect.right, barRect.bottom, paint)
            paint.shader = null
        }

        textPaint.textAlign = Paint.Align.CENTER
        textPaint.color = tokens.textSecondary
        textPaint.textSize = 8.3f * scaledDensity
        val labelIndices = labelIndices(slots.size)
        for (index in labelIndices) {
            val centerX = left + slotWidth * (index + 0.5f)
            canvas.drawText(formatSlotLabel(slots[index]), centerX, h - 4f * density, textPaint)
        }
    }

    private fun drawEmpty(
        canvas: Canvas,
        w: Float,
        h: Float,
    ) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = density
        paint.color = StatsUi.withAlpha(tokens.divider, 0.8f)
        canvas.drawLine(4f * density, h - 7f * density, w - 4f * density, h - 7f * density, paint)
        paint.style = Paint.Style.FILL
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.color = tokens.textSecondary
        textPaint.textSize = 10.2f * scaledDensity
        val metrics = textPaint.fontMetrics
        val baseline = h * 0.49f - (metrics.ascent + metrics.descent) / 2f
        canvas.drawText("记录输入后，这里会出现趋势", w / 2f, baseline, textPaint)
    }

    private fun labelIndices(count: Int): List<Int> {
        if (count <= 0) return emptyList()
        if (count <= 7) return (0 until count).toList()
        val step = max(1, (count + 4) / 5)
        val result = linkedSetOf<Int>()
        var index = 0
        while (index < count) {
            result += index
            index += step
        }
        result += count - 1
        return result.toList()
    }

    private fun formatSlotLabel(slot: InputStatsChartSlot): String = when (slot.granularity) {
        InputStatsChartGranularity.DAY ->
            runCatching { LocalDate.parse(slot.key).format(DAY_LABEL) }.getOrDefault(slot.key)

        InputStatsChartGranularity.MONTH ->
            runCatching { YearMonth.parse(slot.key).format(MONTH_LABEL) }.getOrDefault(slot.key)

        InputStatsChartGranularity.YEAR -> slot.key
    }

    private fun niceCeil(value: Long): Long {
        if (value <= 5L) return value
        var magnitude = 1L
        while (value / (magnitude * 10L) > 0L && magnitude < 1_000_000_000L) magnitude *= 10L
        val fraction = value.toDouble() / magnitude
        val nice = when {
            fraction <= 1.0 -> 1L
            fraction <= 2.0 -> 2L
            fraction <= 5.0 -> 5L
            else -> 10L
        }
        return (nice * magnitude).coerceAtLeast(value)
    }

    private companion object {
        val DAY_LABEL: DateTimeFormatter = DateTimeFormatter.ofPattern("M/d", Locale.getDefault())
        val MONTH_LABEL: DateTimeFormatter = DateTimeFormatter.ofPattern("yy/MM", Locale.US)
    }
}

internal data class DonutSegment(
    val value: Long,
    val color: Int,
)

/** Compact ring chart with a two-line centre label. */
internal class InputStatsDonutView(
    context: Context,
    tokens: SettingsTokens,
) : View(context) {
    private val density = resources.displayMetrics.density
    private val scaledDensity = resources.displayMetrics.scaledDensity
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isSubpixelText = true }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        isSubpixelText = true
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textAlign = Paint.Align.CENTER
        color = tokens.textPrimary
    }
    private val captionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        isSubpixelText = true
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        textAlign = Paint.Align.CENTER
        color = tokens.textSecondary
    }
    private val trackColor = tokens.chip
    private var segments: List<DonutSegment> = emptyList()
    private var centerValue = "0"
    private var centerCaption = "次提交"

    init {
        isFocusable = false
    }

    fun setData(
        value: List<DonutSegment>,
        valueText: String,
        caption: String,
    ) {
        segments = value
        centerValue = valueText
        centerCaption = caption
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cx = w / 2f
        val cy = h / 2f
        val size = min(w, h)
        val stroke = size * 0.125f
        val radius = (size - stroke) / 2f - 1f
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.BUTT
        paint.strokeWidth = stroke
        paint.color = trackColor
        canvas.drawCircle(cx, cy, radius, paint)

        val visible = segments.filter { it.value > 0L }
        val total = visible.sumOf { it.value }
        if (total > 0L) {
            val gap = if (visible.size > 1) 2.4f else 0f
            var startAngle = -90f
            for (segment in segments) {
                if (segment.value <= 0L) continue
                val sweep = 360f * segment.value / total
                if (sweep > gap + 0.4f) {
                    paint.color = segment.color
                    canvas.drawArc(
                        cx - radius,
                        cy - radius,
                        cx + radius,
                        cy + radius,
                        startAngle + gap / 2f,
                        sweep - gap,
                        false,
                        paint,
                    )
                }
                startAngle += sweep
            }
        }

        paint.style = Paint.Style.FILL
        valuePaint.textSize = 17f * scaledDensity
        captionPaint.textSize = 9.2f * scaledDensity
        canvas.drawText(centerValue, cx, cy + 1.5f * density, valuePaint)
        canvas.drawText(centerCaption, cx, cy + 15f * density, captionPaint)
    }
}

/** Shared logical-QWERTY renderer used by the report page and the exported card. */
internal object StatsHeatmapPainter {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isSubpixelText = true }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        isSubpixelText = true
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textAlign = Paint.Align.CENTER
    }
    private val rect = RectF()

    fun draw(
        canvas: Canvas,
        bounds: RectF,
        counts: Map<String, Long>,
        baseColor: Int,
        accentColor: Int,
        secondaryTextColor: Int,
        keyGap: Float,
        rowGap: Float,
        singleLabelPx: Float,
        functionLabelPx: Float,
        cornerPx: Float,
    ) {
        val rows = InputStatsKeys.heatmapRows
        if (rows.isEmpty() || bounds.width() <= 0f || bounds.height() <= 0f) return
        val rowHeight = (bounds.height() - rowGap * (rows.size - 1)) / rows.size
        val shownCounts = counts.filterKeys { it in InputStatsKeys.heatmapIds }
        val maxCount = shownCounts.values.maxOrNull() ?: 0L
        val totalCount = shownCounts.values.sum()
        val maxUnits = rows.maxOf { row -> row.sumOf { it.weight.toDouble() }.toFloat() }
        val unitWidth = (bounds.width() - keyGap * (maxUnits - 1f)) / maxUnits
        val percentBasePx = minOf(singleLabelPx * 0.66f, functionLabelPx * 1.08f)
        labelPaint.textSize = percentBasePx
        val percentTextPx = minOf(
            percentBasePx,
            percentBasePx * unitWidth * 0.88f / labelPaint.measureText("100.0").coerceAtLeast(1f),
        )
        var y = bounds.top
        for (row in rows) {
            val totalWeight = row.sumOf { it.weight.toDouble() }.toFloat()
            val rowWidth = totalWeight * unitWidth + keyGap * (row.size - 1)
            var x = bounds.left + (bounds.width() - rowWidth) / 2f
            for (cap in row) {
                val keyWidth = unitWidth * cap.weight
                val count = counts[cap.id] ?: 0L
                val fill = if (count > 0L && maxCount > 0L) {
                    val strength = sqrt(count.toDouble() / maxCount).toFloat()
                    StatsUi.mix(baseColor, accentColor, 0.14f + 0.78f * strength)
                } else {
                    baseColor
                }
                paint.style = Paint.Style.FILL
                paint.color = fill
                rect.set(x, y, x + keyWidth, y + rowHeight)
                canvas.drawRoundRect(rect, cornerPx, cornerPx, paint)

                labelPaint.color = if (count > 0L) StatsUi.contrastText(fill) else secondaryTextColor
                val single = cap.id.length == 1
                labelPaint.textSize = if (single) singleLabelPx else functionLabelPx
                val labelMetrics = labelPaint.fontMetrics
                labelPaint.textSize = percentTextPx
                val percentMetrics = labelPaint.fontMetrics
                val lineGap = percentTextPx * 0.10f
                val blockHeight =
                    (labelMetrics.descent - labelMetrics.ascent) +
                        (percentMetrics.descent - percentMetrics.ascent) + lineGap
                val blockTop = y + (rowHeight - blockHeight) / 2f
                val labelBaseline = blockTop - labelMetrics.ascent
                val percentBaseline = labelBaseline + labelMetrics.descent + lineGap - percentMetrics.ascent
                labelPaint.textSize = if (single) singleLabelPx else functionLabelPx
                canvas.drawText(cap.label, x + keyWidth / 2f, labelBaseline, labelPaint)
                labelPaint.textSize = percentTextPx
                canvas.drawText(
                    InputStatsKeys.percentText(count, totalCount),
                    x + keyWidth / 2f,
                    percentBaseline,
                    labelPaint,
                )
                x += keyWidth + keyGap
            }
            y += rowHeight + rowGap
        }
    }
}

/** In-app heatmap. All layouts share one logical QWERTY key space. */
internal class InputStatsHeatmapView(
    context: Context,
    private val tokens: SettingsTokens,
) : View(context) {
    private val density = resources.displayMetrics.density
    private val scaledDensity = resources.displayMetrics.scaledDensity
    private val bounds = RectF()
    private var counts: Map<String, Long> = emptyMap()

    init {
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    fun setCounts(value: Map<String, Long>) {
        counts = value
        contentDescription = "按键热力图，共 ${StatsUi.number(value.values.sum())} 次按键"
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        bounds.set(0f, 0f, width.toFloat(), height.toFloat())
        StatsHeatmapPainter.draw(
            canvas = canvas,
            bounds = bounds,
            counts = counts,
            baseColor = tokens.chip,
            accentColor = tokens.accent,
            secondaryTextColor = tokens.textSecondary,
            keyGap = 4f * density,
            rowGap = 6f * density,
            singleLabelPx = 11.2f * scaledDensity,
            functionLabelPx = 9.2f * scaledDensity,
            cornerPx = 6f * density,
        )
    }
}

/** Tiny rounded usage bar used by the schema ranking. */
internal class StatsMeterView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var fraction = 0f
    private var trackColor = Color.TRANSPARENT
    private var fillColor = Color.TRANSPARENT
    private val rect = RectF()

    fun setMeter(
        value: Float,
        track: Int,
        fill: Int,
    ) {
        fraction = value.coerceIn(0f, 1f)
        trackColor = track
        fillColor = fill
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val radius = h / 2f
        paint.color = trackColor
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, radius, radius, paint)
        if (fraction <= 0f) return
        paint.color = fillColor
        val fillWidth = min(w, max(h, w * fraction))
        rect.set(0f, 0f, fillWidth, h)
        canvas.drawRoundRect(rect, radius, radius, paint)
    }
}
