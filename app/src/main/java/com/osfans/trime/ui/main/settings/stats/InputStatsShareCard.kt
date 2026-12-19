/*
 * SPDX-FileCopyrightText: 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main.settings.stats

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import com.osfans.trime.data.stats.InputStatsChartGranularity
import com.osfans.trime.data.stats.InputStatsPeriodSummary
import com.osfans.trime.data.stats.InputStatsRange
import com.osfans.trime.data.stats.InputStatsSnapshot
import com.osfans.trime.ui.common.SettingsTokens
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * Renders a fixed 1080 x 1440 summary card. Everything is painted directly to a
 * Canvas so the exported picture never depends on the user's current font scale
 * or screen width. The card intentionally omits typed content and schema names.
 */
internal object InputStatsShareCard {
    const val WIDTH = 1080
    const val HEIGHT = 1440

    private const val PAPER = 0xFFF2F5F7.toInt()
    private const val CARD = 0xFFFFFFFF.toInt()
    private const val INK = 0xFF17212B.toInt()
    private const val SECONDARY = 0xFF687787.toInt()
    private const val BORDER = 0xFFE3E9EE.toInt()
    private const val TRACK = 0xFFE8EEF2.toInt()
    private const val BASE = 0xFF121A22.toInt()
    private const val AXIS = 0xFF8794A0.toInt()

    private val regular: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    private val medium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val shortDayFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("M/d", Locale.getDefault())
    private val monthFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("yy/MM", Locale.US)

    /** Plain text version for the clipboard; never includes input content. */
    fun buildText(
        snapshot: InputStatsSnapshot,
        summary: InputStatsPeriodSummary,
    ): String = InputStatsShareText.build(snapshot, summary)

    fun render(
        tokens: SettingsTokens,
        snapshot: InputStatsSnapshot,
        summary: InputStatsPeriodSummary,
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(PAPER)
        val accent = tokens.accent
        val palette = intArrayOf(
            accent,
            0xFF2B948A.toInt(),
            0xFFD09335.toInt(),
            0xFFD76A5B.toInt(),
            0xFF7B7FD6.toInt(),
        )

        val margin = 52f
        val hero = RectF(margin, 48f, WIDTH - margin, 332f)
        drawHero(canvas, hero, tokens, summary, snapshot)

        val kpiTop = 344f
        val kpiHeight = 94f
        val gapX = 14f
        val gapY = 10f
        val cardWidth = (WIDTH - margin * 2f - gapX * 2f) / 3f
        val metrics = listOf(
            Triple("平均速度", summary.speedCharsPerMinute?.let { if (it >= 10_000) StatsUi.compact(it.toLong()) else StatsUi.decimal(it, 1) } ?: "—", "字/分"),
            Triple("最高速度", summary.peakSpeedCharsPerMinute?.let { StatsUi.number(it) } ?: "—", "字/分"),
            Triple("击键速度", summary.keystrokesPerSecond?.let { StatsUi.decimal(it, 2) } ?: "—", "次/秒"),
            Triple("平均码长", summary.codeLength?.let { StatsUi.decimal(it, 2) } ?: "—", "键/字"),
            Triple("按键次数", StatsUi.compact(summary.keyPresses), "次"),
            Triple("活跃天数", summary.activeDays.toString(), "天"),
        )
        metrics.forEachIndexed { index, metric ->
            val row = index / 3
            val column = index % 3
            val left = margin + column * (cardWidth + gapX)
            val top = kpiTop + row * (kpiHeight + gapY)
            val rect = RectF(left, top, left + cardWidth, top + kpiHeight)
            drawCard(canvas, rect, 24f)
            drawText(canvas, metric.first, left + 22f, top + 23f, textPaint(18f, SECONDARY, medium))
            drawMetricValue(canvas, metric.second, metric.third, left + 22f, top + 59f, cardWidth - 44f)
        }

        val trend = RectF(margin, 556f, WIDTH - margin, 884f)
        drawTrend(canvas, trend, tokens, summary)

        val lowerTop = 902f
        val lowerHeight = 432f
        val distributionWidth = 376f
        val distribution = RectF(margin, lowerTop, margin + distributionWidth, lowerTop + lowerHeight)
        val heat = RectF(distribution.right + 16f, lowerTop, WIDTH - margin, lowerTop + lowerHeight)
        drawDistribution(canvas, distribution, palette, summary)
        drawHeatmap(canvas, heat, tokens, summary)

        drawText(canvas, "BambooIME · 输入报告", margin, 1380f, textPaint(18.5f, SECONDARY, medium))
        val privacy = "仅统计本机 · 不记录输入内容"
        val privacyPaint = textPaint(18f, SECONDARY, regular, Paint.Align.RIGHT)
        drawText(canvas, privacy, WIDTH - margin, 1380f, privacyPaint)
        return bitmap
    }

    private fun drawHero(
        canvas: Canvas,
        rect: RectF,
        tokens: SettingsTokens,
        summary: InputStatsPeriodSummary,
        snapshot: InputStatsSnapshot,
    ) {
        val glow = StatsUi.mix(tokens.accent, Color.WHITE, 0.45f)
        val end = StatsUi.mix(Color.rgb(22, 39, 44), tokens.accent, 0.15f)
        val clip = Path().apply { addRoundRect(rect, 38f, 38f, Path.Direction.CW) }
        canvas.save()
        canvas.clipPath(clip)

        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            shader = LinearGradient(
                rect.left,
                rect.top,
                rect.right,
                rect.bottom,
                Color.rgb(15, 22, 30),
                end,
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(rect, fill)

        val decor = Paint(Paint.ANTI_ALIAS_FLAG)
        decor.style = Paint.Style.FILL
        decor.color = StatsUi.withAlpha(glow, 0.07f)
        canvas.drawCircle(rect.right - 88f, rect.top + 58f, 244f, decor)
        decor.style = Paint.Style.STROKE
        decor.strokeWidth = 4f
        decor.color = StatsUi.withAlpha(glow, 0.27f)
        canvas.drawCircle(rect.right - 88f, rect.top + 58f, 164f, decor)
        decor.color = StatsUi.withAlpha(glow, 0.14f)
        canvas.drawCircle(rect.right - 88f, rect.top + 58f, 246f, decor)
        decor.color = StatsUi.withAlpha(glow, 0.09f)
        canvas.drawCircle(rect.right - 88f, rect.top + 58f, 330f, decor)
        canvas.restore()

        val brand = textPaint(21f, StatsUi.withAlpha(Color.WHITE, 0.66f), medium).apply { letterSpacing = 0.075f }
        drawText(canvas, "BAMBOOIME  /  INPUT REPORT", rect.left + 34f, rect.top + 49f, brand)

        val period = periodLabel(summary.range)
        val periodPaint = textPaint(20.5f, Color.WHITE, medium)
        val pillTextWidth = periodPaint.measureText(period)
        val pillRight = rect.right - 32f
        val pillLeft = pillRight - pillTextWidth - 38f
        val pill = RectF(pillLeft, rect.top + 29f, pillRight, rect.top + 69f)
        drawFill(canvas, pill, StatsUi.withAlpha(Color.WHITE, 0.10f), 20f)
        drawText(canvas, period, pill.centerX(), pill.centerY() + 7f, periodPaint.apply { textAlign = Paint.Align.CENTER })

        drawText(canvas, "本期输入字数", rect.left + 34f, rect.top + 119f, textPaint(22f, StatsUi.withAlpha(Color.WHITE, 0.60f), medium))
        val number = StatsUi.number(summary.chars)
        val numberPaint = textPaint(86f, Color.WHITE, medium)
        while (numberPaint.measureText(number) > 740f && numberPaint.textSize > 52f) {
            numberPaint.textSize -= 2f
        }
        val baseline = rect.top + 208f
        drawText(canvas, number, rect.left + 34f, baseline, numberPaint)
        val suffixX = rect.left + 34f + numberPaint.measureText(number) + 12f
        drawText(canvas, "字", suffixX, baseline, textPaint(29f, StatsUi.withAlpha(Color.WHITE, 0.64f), medium))

        val divider = RectF(rect.left + 34f, rect.top + 232f, rect.right - 34f, rect.top + 233.2f)
        drawFill(canvas, divider, StatsUi.withAlpha(Color.WHITE, 0.12f), 0.6f)
        drawText(
            canvas,
            "${StatsUi.number(summary.entries)} 次输入 · ${summary.activeDays} 个活跃日",
            rect.left + 34f,
            rect.top + 268f,
            textPaint(21.5f, StatsUi.withAlpha(Color.WHITE, 0.68f), regular),
        )
        drawText(
            canvas,
            "今日 ${StatsUi.number(snapshot.todayChars)} 字",
            rect.right - 34f,
            rect.top + 268f,
            textPaint(21.5f, StatsUi.withAlpha(Color.WHITE, 0.68f), medium, Paint.Align.RIGHT),
        )
    }

    private fun drawMetricValue(
        canvas: Canvas,
        value: String,
        unit: String,
        x: Float,
        baseline: Float,
        maxWidth: Float,
    ) {
        val valuePaint = textPaint(32f, INK, medium)
        val unitPaint = textPaint(17f, SECONDARY, regular)
        while (valuePaint.measureText(value) > maxWidth && valuePaint.textSize > 21f) {
            valuePaint.textSize -= 1f
        }
        drawText(canvas, value, x, baseline, valuePaint)
        drawText(canvas, unit, x, baseline + 25f, unitPaint)
    }

    private fun drawTrend(
        canvas: Canvas,
        rect: RectF,
        tokens: SettingsTokens,
        summary: InputStatsPeriodSummary,
    ) {
        drawCard(canvas, rect, 30f)
        drawText(canvas, "输入趋势", rect.left + 32f, rect.top + 51f, textPaint(26f, INK, medium))
        drawText(
            canvas,
            "共 ${StatsUi.compact(summary.chars)} 字",
            rect.right - 32f,
            rect.top + 50f,
            textPaint(20f, SECONDARY, regular, Paint.Align.RIGHT),
        )

        val slots = summary.chart
        val plotLeft = rect.left + 82f
        val plotRight = rect.right - 32f
        val plotTop = rect.top + 90f
        val plotBottom = rect.bottom - 52f
        val plotHeight = plotBottom - plotTop
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.4f
        for (step in 0..2) {
            paint.color = if (step == 0) TRACK else StatsUi.withAlpha(TRACK, 0.72f)
            val y = plotBottom - plotHeight * step / 2f
            canvas.drawLine(plotLeft, y, plotRight, y, paint)
        }

        val values = slots.map { it.chars }
        val maxValue = values.maxOrNull() ?: 0L
        val axisPaint = textPaint(17.5f, AXIS, regular, Paint.Align.RIGHT)
        if (maxValue <= 0L) {
            paint.style = Paint.Style.FILL
            val empty = textPaint(21f, SECONDARY, regular, Paint.Align.CENTER)
            drawText(canvas, "记录输入后，这里会出现趋势", (plotLeft + plotRight) / 2f, plotTop + plotHeight / 2f + 7f, empty)
        } else {
            val axisMax = niceCeil(maxValue)
            for (step in 0..2) {
                val label = StatsUi.compact(axisMax * step / 2L)
                val y = plotBottom - plotHeight * step / 2f
                drawText(canvas, label, plotLeft - 12f, y - 2f + 16f, axisPaint)
            }
            val count = slots.size
            val slotWidth = (plotRight - plotLeft) / count
            val barWidth = min(46f, slotWidth * 0.56f)
            val radius = min(8f, barWidth / 2f)
            val barRect = RectF()
            val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            barPaint.style = Paint.Style.FILL
            for (index in slots.indices) {
                val value = slots[index].chars
                if (value <= 0L) continue
                val centerX = plotLeft + slotWidth * (index + 0.5f)
                val height = max(3f, plotHeight * (value.toDouble() / axisMax.toDouble()).toFloat())
                barRect.set(centerX - barWidth / 2f, plotBottom - height, centerX + barWidth / 2f, plotBottom)
                barPaint.shader = LinearGradient(
                    0f,
                    barRect.top,
                    0f,
                    barRect.bottom,
                    StatsUi.mix(tokens.accent, Color.WHITE, 0.38f),
                    tokens.accent,
                    Shader.TileMode.CLAMP,
                )
                canvas.drawRoundRect(barRect, radius, radius, barPaint)
                canvas.drawRect(barRect.left, barRect.bottom - radius, barRect.right, barRect.bottom, barPaint)
                barPaint.shader = null
            }
        }

        val labelPaint = textPaint(17.5f, AXIS, regular, Paint.Align.CENTER)
        if (slots.isNotEmpty()) {
            val count = slots.size
            val slotWidth = (plotRight - plotLeft) / count
            val indices = labelIndices(count)
            for (index in indices) {
                val label = formatSlotLabel(slots[index].granularity, slots[index].key)
                drawText(canvas, label, plotLeft + slotWidth * (index + 0.5f), rect.bottom - 17f, labelPaint)
            }
        }
    }

    private fun drawDistribution(
        canvas: Canvas,
        rect: RectF,
        palette: IntArray,
        summary: InputStatsPeriodSummary,
    ) {
        drawCard(canvas, rect, 30f)
        drawText(canvas, "输入分布", rect.left + 26f, rect.top + 45f, textPaint(26f, INK, medium))
        drawText(canvas, "按提交次数", rect.left + 26f, rect.top + 73f, textPaint(17.5f, SECONDARY, regular))

        val values = (1..5).map { summary.buckets[it]?.entries ?: 0L }
        val total = summary.entries
        val cx = rect.centerX()
        val cy = rect.top + 183f
        val radius = 67f
        val stroke = 27f
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = stroke
            strokeCap = Paint.Cap.BUTT
            color = TRACK
        }
        canvas.drawCircle(cx, cy, radius, ring)
        val visible = values.count { it > 0L }
        if (total > 0L && visible > 0) {
            val gap = if (visible > 1) 2.5f else 0f
            var start = -90f
            values.forEachIndexed { index, value ->
                if (value <= 0L) return@forEachIndexed
                val sweep = 360f * value / total
                if (sweep > gap + 0.3f) {
                    ring.color = palette[index]
                    canvas.drawArc(
                        cx - radius,
                        cy - radius,
                        cx + radius,
                        cy + radius,
                        start + gap / 2f,
                        sweep - gap,
                        false,
                        ring,
                    )
                }
                start += sweep
            }
        }
        val centerValue = textPaint(35f, INK, medium, Paint.Align.CENTER)
        drawText(canvas, StatsUi.compact(total), cx, cy + 3f, centerValue)
        drawText(canvas, "次提交", cx, cy + 27f, textPaint(16.5f, SECONDARY, regular, Paint.Align.CENTER))

        val labels = arrayOf("单字", "两字", "三字", "四字", "四字以上")
        val labelPaint = textPaint(18.5f, SECONDARY, regular)
        val valuePaint = textPaint(18f, INK, medium, Paint.Align.RIGHT)
        values.forEachIndexed { index, value ->
            val baseline = rect.top + 298f + index * 24.5f
            val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette[index] }
            canvas.drawCircle(rect.left + 30f, baseline - 6.5f, 4.5f, dot)
            drawText(canvas, labels[index], rect.left + 44f, baseline, labelPaint)
            drawText(
                canvas,
                "${StatsUi.percent(value, total)} · ${StatsUi.compact(value)}",
                rect.right - 26f,
                baseline,
                valuePaint,
            )
        }
    }

    private fun drawHeatmap(
        canvas: Canvas,
        rect: RectF,
        tokens: SettingsTokens,
        summary: InputStatsPeriodSummary,
    ) {
        drawCard(canvas, rect, 30f)
        drawText(canvas, "按键热力", rect.left + 26f, rect.top + 45f, textPaint(26f, INK, medium))
        drawText(
            canvas,
            "统一 QWERTY 逻辑键 · 按键占比，数字为占全部按键的百分比",
            rect.left + 26f,
            rect.top + 73f,
            textPaint(17.5f, SECONDARY, regular),
        )
        val bounds = RectF(rect.left + 26f, rect.top + 90f, rect.right - 26f, rect.top + 340f)
        StatsHeatmapPainter.draw(
            canvas = canvas,
            bounds = bounds,
            counts = summary.keyUsage,
            baseColor = 0xFFEDF1F5.toInt(),
            accentColor = tokens.accent,
            secondaryTextColor = 0xFF7D8B98.toInt(),
            keyGap = 7f,
            rowGap = 7f,
            singleLabelPx = 27f,
            functionLabelPx = 18f,
            cornerPx = 11f,
        )
        drawText(
            canvas,
            "按键 ${StatsUi.number(summary.keyPresses)} 次",
            rect.left + 26f,
            rect.top + 371f,
            textPaint(22f, INK, medium),
        )
        drawText(
            canvas,
            "空格等功能键计入按键次数；码长不含这些按键",
            rect.left + 26f,
            rect.top + 402f,
            textPaint(17.5f, SECONDARY, regular),
        )
    }

    private fun drawCard(
        canvas: Canvas,
        rect: RectF,
        radius: Float,
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = CARD
        }
        canvas.drawRoundRect(rect, radius, radius, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.2f
        paint.color = BORDER
        canvas.drawRoundRect(rect, radius, radius, paint)
    }

    private fun drawFill(
        canvas: Canvas,
        rect: RectF,
        color: Int,
        radius: Float,
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            this.color = color
        }
        if (radius > 0f) {
            canvas.drawRoundRect(rect, radius, radius, paint)
        } else {
            canvas.drawRect(rect, paint)
        }
    }

    private fun drawText(
        canvas: Canvas,
        text: String,
        x: Float,
        y: Float,
        paint: TextPaint,
    ) {
        canvas.drawText(text, x, y, paint)
    }

    private fun textPaint(
        sizePx: Float,
        color: Int,
        typeface: Typeface,
        align: Paint.Align = Paint.Align.LEFT,
    ): TextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sizePx
        this.color = color
        this.typeface = typeface
        this.textAlign = align
        isSubpixelText = true
    }

    private fun periodLabel(range: InputStatsRange): String = when (range) {
        InputStatsRange.LAST_7_DAYS -> "近 7 天"
        InputStatsRange.LAST_30_DAYS -> "近 30 天"
        InputStatsRange.ALL -> "全部时间"
    }

    private fun formatSlotLabel(
        granularity: InputStatsChartGranularity,
        key: String,
    ): String = when (granularity) {
        InputStatsChartGranularity.DAY -> runCatching { LocalDate.parse(key).format(shortDayFormatter) }.getOrDefault(key)
        InputStatsChartGranularity.MONTH -> runCatching { YearMonth.parse(key).format(monthFormatter) }.getOrDefault(key)
        InputStatsChartGranularity.YEAR -> key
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
}
