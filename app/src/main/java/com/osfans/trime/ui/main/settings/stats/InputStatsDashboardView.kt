/*
 * SPDX-FileCopyrightText: 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main.settings.stats

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.osfans.trime.data.stats.InputStatsPeriodSummary
import com.osfans.trime.data.stats.InputStatsRange
import com.osfans.trime.data.stats.InputStatsSnapshot
import com.osfans.trime.ui.common.SettingsTokens
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The input-report page. Built from native views only: no Compose runtime is part
 * of the settings shell, and a handful of custom Canvas primitives keeps the
 * report crisp and fast on low-end devices.
 */
internal class InputStatsDashboardView(
    context: Context,
    private val tokens: SettingsTokens,
) : ScrollView(context) {
    var onRangeSelected: ((InputStatsRange) -> Unit)? = null
    var onShareRequested: ((InputStatsSnapshot, InputStatsPeriodSummary) -> Unit)? = null
    var onCopyRequested: ((InputStatsPeriodSummary) -> Unit)? = null
    var onClearRequested: (() -> Unit)? = null

    private var selectedRange = InputStatsRange.LAST_7_DAYS
    private var snapshot: InputStatsSnapshot? = null
    private var summary: InputStatsPeriodSummary? = null

    private val density = resources.displayMetrics.density
    private val rangeButtons = linkedMapOf<InputStatsRange, TextView>()
    private val metricValues = linkedMapOf<String, Pair<TextView, TextView>>()
    private val legendRows = mutableListOf<LegendRow>()

    private val heroPeriod = textView(11f, Color.WHITE, medium = true)
    private val todayChip = textView(9.8f, Color.WHITE, medium = true)
    private val heroNumber = textView(30f, Color.WHITE, medium = true)
    private val heroSub = textView(10.6f, StatsUi.withAlpha(Color.WHITE, 0.62f))
    private val heroKeyboard = textView(15f, Color.WHITE, medium = true)
    private val heroVoice = textView(15f, Color.WHITE, medium = true)
    private val trendTotal = textView(10.2f, tokens.textSecondary)
    private val trendChart = InputStatsTrendChartView(context, tokens)
    private val donut = InputStatsDonutView(context, tokens)
    private val heatTotal = textView(10.2f, tokens.textSecondary)
    private val heatmap = InputStatsHeatmapView(context, tokens)
    private val schemaContainer = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val schemaFootnote = textView(9.8f, tokens.textSecondary)

    private val accentPalette = intArrayOf(
        tokens.accent,
        0xFF2B948A.toInt(),
        0xFFD09335.toInt(),
        0xFFD76A5B.toInt(),
        0xFF7B7FD6.toInt(),
    )

    init {
        isFillViewport = true
        overScrollMode = OVER_SCROLL_NEVER
        setBackgroundColor(tokens.background)
        clipToPadding = false
        setPadding(0, 0, 0, 0)
        addView(
            buildContent(),
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT),
        )
        applyRangeStyles()
    }

    /** Replaces both the raw snapshot and its currently visible range summary. */
    fun show(
        snapshot: InputStatsSnapshot,
        summary: InputStatsPeriodSummary,
    ) {
        this.snapshot = snapshot
        this.summary = summary
        if (selectedRange != summary.range) {
            selectedRange = summary.range
            applyRangeStyles()
        }

        val anyActivity = summary.entries > 0L || summary.chars > 0L
        heroPeriod.text = "${periodLabel(summary.range)} · 输入概览"
        heroSub.text = "${StatsUi.number(summary.entries)} 次输入 · ${summary.activeDays} 个活跃日"
        heroKeyboard.text = "${StatsUi.number(summary.keyboard.chars)} 字"
        heroVoice.text = "${StatsUi.number(summary.voice.chars)} 字"
        todayChip.text = "今日 ${StatsUi.number(snapshot.todayChars)} 字"
        setHeroNumber(if (anyActivity) StatsUi.number(summary.chars) else "0")

        setMetric("avg", summary.speedCharsPerMinute?.let { StatsUi.decimal(it, 1) } ?: "—", "字/分")
        setMetric("peak", summary.peakSpeedCharsPerMinute?.let { StatsUi.number(it) } ?: "—", "字/分")
        setMetric("rate", summary.keystrokesPerSecond?.let { StatsUi.decimal(it, 2) } ?: "—", "次/秒")
        setMetric("code", summary.codeLength?.let { StatsUi.decimal(it, 2) } ?: "—", "键/字")
        setMetric("keys", StatsUi.number(summary.keyPresses), "次")
        setMetric("days", summary.activeDays.toString(), "天")

        trendTotal.text = "共 ${StatsUi.compact(summary.chars)} 字"
        trendChart.setData(summary.chart)

        updateDonut(summary)
        heatTotal.text = "按键 ${StatsUi.number(summary.keyPresses)} 次"
        heatmap.setCounts(summary.keyUsage)
        updateSchemas(snapshot)
    }

    fun selectRange(range: InputStatsRange) {
        if (selectedRange == range) return
        selectedRange = range
        applyRangeStyles()
        onRangeSelected?.invoke(range)
    }

    /** Restores the selected range without notifying the host fragment. */
    fun setSelectedRange(range: InputStatsRange) {
        if (selectedRange == range) return
        selectedRange = range
        applyRangeStyles()
    }

    private fun buildContent(): View {
        val side = StatsUi.dp(context, 18f)
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(tokens.background)
            setPadding(side, StatsUi.dp(context, 12f), side, StatsUi.dp(context, 28f))
        }
        addTo(root, buildHeader(), top = 0f)
        addTo(root, buildRangeControl(), top = 12f)
        addTo(root, buildHero(), top = 12f)
        addTo(root, buildMetricGrid(), top = 12f)
        addTo(root, buildFootnote(), top = 6f)
        addTo(root, buildTrendCard(), top = 12f)
        addTo(root, buildDistributionCard(), top = 10f)
        addTo(root, buildHeatmapCard(), top = 10f)
        addTo(root, buildSchemasCard(), top = 10f)
        addTo(root, buildActions(), top = 14f)
        return root
    }

    private fun buildHeader(): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titles = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val title = textView(21f, tokens.textPrimary, medium = true).apply {
            text = "输入报告"
            letterSpacing = -0.01f
        }
        val subtitle = textView(10.4f, tokens.textSecondary).apply {
            text = "看见每一次敲击的节奏"
        }
        titles.addView(title)
        titles.addView(subtitle, linearParams(top = 2f))
        row.addView(titles, linearParams(width = 0, weight = 1f))

        val badge = textView(9.4f, tokens.textSecondary, medium = true).apply {
            text = "仅本机统计"
            gravity = Gravity.CENTER
            setPadding(StatsUi.dp(context, 10f), StatsUi.dp(context, 5f), StatsUi.dp(context, 10f), StatsUi.dp(context, 5f))
            background = StatsUi.rounded(tokens.chip, StatsUi.dpF(context, 99f))
        }
        row.addView(badge, linearParams(width = ViewGroup.LayoutParams.WRAP_CONTENT))
        return row
    }

    private fun buildRangeControl(): View {
        val group = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            background = StatsUi.rounded(tokens.chip, StatsUi.dpF(context, 14f))
            setPadding(StatsUi.dp(context, 3f), StatsUi.dp(context, 3f), StatsUi.dp(context, 3f), StatsUi.dp(context, 3f))
        }
        InputStatsRange.entries.forEach { range ->
            val button = textView(11.3f, tokens.textSecondary, medium = true).apply {
                text = periodLabel(range)
                gravity = Gravity.CENTER
                setPadding(0, StatsUi.dp(context, 7f), 0, StatsUi.dp(context, 7f))
                isClickable = true
                isFocusable = true
                setOnClickListener { selectRange(range) }
            }
            group.addView(button, linearParams(width = 0, height = ViewGroup.LayoutParams.WRAP_CONTENT, weight = 1f))
            rangeButtons[range] = button
        }
        return group
    }

    private fun applyRangeStyles() {
        rangeButtons.forEach { (range, button) ->
            val active = range == selectedRange
            button.setTextColor(if (active) tokens.onPill else tokens.textSecondary)
            button.background = if (active) {
                StatsUi.rounded(tokens.pill, StatsUi.dpF(context, 11f))
            } else {
                null
            }
            button.isSelected = active
        }
    }

    private fun buildHero(): View {
        val start = Color.rgb(17, 24, 32)
        val end = StatsUi.mix(Color.rgb(24, 40, 45), tokens.accent, 0.12f)
        val glow = StatsUi.mix(tokens.accent, Color.WHITE, 0.28f)
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = StatsHeroDrawable(StatsUi.dpF(context, 18f), start, end, glow)
            setPadding(StatsUi.dp(context, 16f), StatsUi.dp(context, 13f), StatsUi.dp(context, 16f), StatsUi.dp(context, 13f))
            clipToOutline = true
        }

        val top = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(heroPeriod, linearParams(width = 0, weight = 1f))
        todayChip.gravity = Gravity.CENTER
        todayChip.setPadding(StatsUi.dp(context, 8f), StatsUi.dp(context, 4f), StatsUi.dp(context, 8f), StatsUi.dp(context, 4f))
        todayChip.background = StatsUi.rounded(StatsUi.withAlpha(Color.WHITE, 0.11f), StatsUi.dpF(context, 99f))
        top.addView(todayChip, linearParams(width = ViewGroup.LayoutParams.WRAP_CONTENT))
        card.addView(top)

        card.addView(heroNumber, linearParams(top = 3f))
        card.addView(heroSub, linearParams(top = 1f))

        val divider = View(context).apply { setBackgroundColor(StatsUi.withAlpha(Color.WHITE, 0.12f)) }
        card.addView(divider, linearParams(height = StatsUi.dp(context, 1f), top = 9f, bottom = 8f))

        val bottom = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        bottom.addView(buildHeroColumn("键盘输入", heroKeyboard), linearParams(width = 0, weight = 1f))
        bottom.addView(buildHeroColumn("语音输入", heroVoice), linearParams(width = 0, weight = 1f))
        card.addView(bottom)
        return card
    }

    private fun buildHeroColumn(
        label: String,
        value: TextView,
    ): View {
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val caption = textView(9.4f, StatsUi.withAlpha(Color.WHITE, 0.55f)).apply { text = label }
        col.addView(caption)
        value.setPadding(0, StatsUi.dp(context, 2f), 0, 0)
        col.addView(value)
        return col
    }

    private fun setHeroNumber(value: String) {
        val suffix = " 字"
        val span = SpannableString(value + suffix)
        span.setSpan(
            AbsoluteSizeSpan(StatsUi.sp(context, 15f).toInt()),
            value.length,
            span.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
        )
        span.setSpan(
            ForegroundColorSpan(StatsUi.withAlpha(Color.WHITE, 0.66f)),
            value.length,
            span.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
        )
        heroNumber.text = span
    }

    private fun buildMetricGrid(): View {
        val grid = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val first = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            weightSum = 3f
        }
        first.addView(metricCard("avg", "平均速度", "字/分"), linearParams(width = 0, weight = 1f))
        first.addView(metricCard("peak", "最高速度", "字/分"), linearParams(width = 0, weight = 1f, left = 7f))
        first.addView(metricCard("rate", "击键速度", "次/秒"), linearParams(width = 0, weight = 1f, left = 7f))
        grid.addView(first)

        val second = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            weightSum = 3f
        }
        second.addView(metricCard("code", "平均码长", "键/字"), linearParams(width = 0, weight = 1f, top = 7f))
        second.addView(metricCard("keys", "按键次数", "次"), linearParams(width = 0, weight = 1f, left = 7f, top = 7f))
        second.addView(metricCard("days", "活跃天数", "天"), linearParams(width = 0, weight = 1f, left = 7f, top = 7f))
        grid.addView(second)
        return grid
    }

    private fun metricCard(
        key: String,
        label: String,
        unit: String,
    ): View {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBackground()
            setPadding(StatsUi.dp(context, 10f), StatsUi.dp(context, 9f), StatsUi.dp(context, 8f), StatsUi.dp(context, 9f))
        }
        val caption = textView(9.8f, tokens.textSecondary, medium = true).apply {
            text = label
            letterSpacing = 0.01f
        }
        card.addView(caption)
        val value = textView(18f, tokens.textPrimary, medium = true).apply {
            text = "—"
            isSingleLine = true
        }
        val unitText = textView(8.8f, tokens.textSecondary).apply {
            text = unit
            isSingleLine = true
        }
        card.addView(value, linearParams(top = 1f))
        card.addView(unitText, linearParams(top = 1f))
        metricValues[key] = value to unitText
        return card
    }

    private fun setMetric(
        key: String,
        value: String,
        unit: String,
    ) {
        val pair = metricValues[key] ?: return
        pair.first.text = value
        pair.second.text = unit
    }

    private fun buildFootnote(): View = textView(9.3f, tokens.textSecondary).apply {
        text =
            "均速沿用提交间隔；最高速度取 10 秒内上屏 ≥5 字时的字数×6；击键速度 = 有效击键 ÷ 活跃秒数（不含语音）。\n" +
            "码长只计编码按键，空格、回车、退格、选字、切屏与语音不算；历史输入不补算。"
        setLineSpacing(0f, 1.08f)
    }

    private fun buildTrendCard(): View {
        val card = cardContainer()
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(sectionTitle("输入趋势"), linearParams(width = 0, weight = 1f))
        header.addView(trendTotal, linearParams(width = ViewGroup.LayoutParams.WRAP_CONTENT))
        card.addView(header)
        trendChart.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            StatsUi.dp(context, 142f),
        ).apply { topMargin = StatsUi.dp(context, 7f) }
        card.addView(trendChart)
        return card
    }

    private fun buildDistributionCard(): View {
        val card = cardContainer()
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(sectionTitle("输入分布"), linearParams(width = 0, weight = 1f))
        header.addView(
            textView(9.8f, tokens.textSecondary).apply { text = "按提交次数" },
            linearParams(width = ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        card.addView(header)

        val body = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        donut.layoutParams = LinearLayout.LayoutParams(StatsUi.dp(context, 106f), StatsUi.dp(context, 106f))
        body.addView(donut)
        val legend = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(StatsUi.dp(context, 14f), 0, 0, 0)
        }
        val labels = arrayOf("单字", "两字", "三字", "四字", "四字以上")
        for (index in labels.indices) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val dot = View(context).apply {
                background = StatsUi.rounded(accentPalette[index], StatsUi.dpF(context, 99f))
            }
            row.addView(dot, linearParams(width = StatsUi.dp(context, 7f), height = StatsUi.dp(context, 7f)))
            val label = textView(10.4f, tokens.textSecondary).apply { text = labels[index] }
            row.addView(label, linearParams(left = 6f, width = 0, weight = 1f))
            val value = textView(10f, tokens.textPrimary, medium = true).apply { gravity = Gravity.END }
            row.addView(value, linearParams(width = ViewGroup.LayoutParams.WRAP_CONTENT))
            legend.addView(
                row,
                linearParams(height = StatsUi.dp(context, 19f), top = if (index == 0) 0f else 2f),
            )
            legendRows += LegendRow(label, value)
        }
        body.addView(legend, linearParams(width = 0, weight = 1f))
        card.addView(body, linearParams(top = 9f))
        return card
    }

    private fun updateDonut(summary: InputStatsPeriodSummary) {
        val total = summary.entries
        val values = (1..5).map { summary.buckets[it]?.entries ?: 0L }
        donut.setData(
            values.mapIndexed { index, value -> DonutSegment(value, accentPalette[index]) },
            StatsUi.compact(total),
            "次提交",
        )
        legendRows.forEachIndexed { index, row ->
            val value = values[index]
            row.label.text = listOf("单字", "两字", "三字", "四字", "四字以上")[index]
            row.value.text = "${StatsUi.percent(value, total)} · ${StatsUi.compact(value)}"
        }
    }

    private fun buildHeatmapCard(): View {
        val card = cardContainer()
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(sectionTitle("按键热力"), linearParams(width = 0, weight = 1f))
        header.addView(heatTotal, linearParams(width = ViewGroup.LayoutParams.WRAP_CONTENT))
        card.addView(header)
        card.addView(
            textView(9.8f, tokens.textSecondary).apply {
                text = "统一 QWERTY 逻辑键 · 按键占比，数字为占全部按键的百分比"
            },
            linearParams(top = 3f),
        )
        heatmap.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            StatsUi.dp(context, 139f),
        ).apply { topMargin = StatsUi.dp(context, 9f) }
        card.addView(heatmap)
        return card
    }

    private fun buildSchemasCard(): View {
        val card = cardContainer()
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(sectionTitle("方案使用"), linearParams(width = 0, weight = 1f))
        header.addView(
            textView(9.8f, tokens.textSecondary).apply { text = "全部时间" },
            linearParams(width = ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        card.addView(header)
        schemaContainer.orientation = LinearLayout.VERTICAL
        card.addView(schemaContainer, linearParams(top = 8f))
        schemaFootnote.setTextColor(tokens.textSecondary)
        schemaFootnote.textSize = 9.8f
        schemaFootnote.typeface = regularTypeface
        schemaFootnote.visibility = View.GONE
        card.addView(schemaFootnote, linearParams(top = 4f))
        return card
    }

    private fun updateSchemas(snapshot: InputStatsSnapshot) {
        schemaContainer.removeAllViews()
        val ranked = snapshot.schemas
            .filter { it.entryCount > 0L || it.charCount > 0L }
            .sortedWith(
                compareByDescending<com.osfans.trime.data.stats.InputStatsSchemaEntity> { it.entryCount }
                    .thenByDescending { it.charCount }
                    .thenByDescending { it.lastUsedAt },
            )
        if (ranked.isEmpty()) {
            schemaContainer.addView(
                textView(10.8f, tokens.textSecondary).apply {
                    text = "使用输入方案后，这里会显示你的常用方案。"
                    setPadding(0, StatsUi.dp(context, 3f), 0, StatsUi.dp(context, 3f))
                },
            )
            schemaFootnote.visibility = View.GONE
            return
        }
        val top = ranked.take(3)
        val maxEntries = ranked.maxOf { it.entryCount }.coerceAtLeast(1L)
        top.forEachIndexed { index, schema ->
            if (index > 0) {
                val divider = View(context).apply { setBackgroundColor(StatsUi.withAlpha(tokens.divider, 0.55f)) }
                schemaContainer.addView(divider, linearParams(height = StatsUi.dp(context, 1f), top = 8f, bottom = 8f))
            }
            val block = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            val line = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val name = textView(11.6f, tokens.textPrimary, medium = true).apply {
                text = schema.schemaName.ifBlank { schema.schemaId }
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            line.addView(name, linearParams(width = 0, weight = 1f))
            val details = buildString {
                append(StatsUi.number(schema.entryCount))
                append(" 次")
                if (schema.lastUsedAt > 0L) {
                    append(" · ")
                    append(formatLastUsed(schema.lastUsedAt))
                }
            }
            line.addView(
                textView(9.6f, tokens.textSecondary).apply {
                    text = details
                    gravity = Gravity.END
                    maxLines = 1
                },
                linearParams(width = ViewGroup.LayoutParams.WRAP_CONTENT, left = 10f),
            )
            block.addView(line)
            val meter = StatsMeterView(context).apply {
                setMeter(
                    schema.entryCount.toFloat() / maxEntries.toFloat(),
                    StatsUi.withAlpha(tokens.chip, 0.9f),
                    tokens.accent,
                )
            }
            block.addView(
                meter,
                linearParams(height = StatsUi.dp(context, 4f), top = 7f),
            )
            schemaContainer.addView(block)
        }
        val omitted = ranked.size - top.size
        if (omitted > 0) {
            schemaFootnote.text = "另有 $omitted 个方案 · 仅展示使用最多的前 3 个"
            schemaFootnote.visibility = View.VISIBLE
        } else {
            schemaFootnote.visibility = View.GONE
        }
    }

    private fun buildActions(): View {
        val wrapper = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val share = actionButton("分享统计图", primary = true).apply {
            setOnClickListener {
                val currentSnapshot = snapshot ?: return@setOnClickListener
                val currentSummary = summary ?: return@setOnClickListener
                onShareRequested?.invoke(currentSnapshot, currentSummary)
            }
        }
        val copy = actionButton("复制摘要", primary = false).apply {
            setOnClickListener {
                summary?.let { onCopyRequested?.invoke(it) }
            }
        }
        row.addView(share, linearParams(width = 0, weight = 1.2f))
        row.addView(copy, linearParams(width = 0, weight = 1f, left = 9f))
        wrapper.addView(row)

        val clear = textView(10.6f, tokens.danger, medium = true).apply {
            text = "清空统计数据"
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setPadding(0, StatsUi.dp(context, 12f), 0, StatsUi.dp(context, 6f))
            setOnClickListener { onClearRequested?.invoke() }
        }
        wrapper.addView(clear, linearParams(width = ViewGroup.LayoutParams.MATCH_PARENT, top = 2f))

        val privacy = textView(9.3f, tokens.textSecondary).apply {
            text = "数据仅保存在本机，不记录输入内容。"
            gravity = Gravity.CENTER
        }
        wrapper.addView(privacy, linearParams(width = ViewGroup.LayoutParams.MATCH_PARENT, top = 2f))
        return wrapper
    }

    private fun actionButton(
        label: String,
        primary: Boolean,
    ): TextView = textView(12f, if (primary) tokens.onPill else tokens.textPrimary, medium = true).apply {
        text = label
        gravity = Gravity.CENTER
        setPadding(0, StatsUi.dp(context, 11f), 0, StatsUi.dp(context, 11f))
        background = StatsUi.rounded(if (primary) tokens.pill else tokens.chip, StatsUi.dpF(context, 13f))
        isClickable = true
        isFocusable = true
    }

    private fun cardContainer(): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = cardBackground()
        setPadding(StatsUi.dp(context, 15f), StatsUi.dp(context, 13f), StatsUi.dp(context, 15f), StatsUi.dp(context, 13f))
    }

    private fun cardBackground() = StatsUi.rounded(
        tokens.card,
        StatsUi.dpF(context, 16f),
        StatsUi.withAlpha(tokens.divider, 0.72f),
        StatsUi.dp(context, 1f),
    )

    private fun sectionTitle(label: String): TextView = textView(13.5f, tokens.textPrimary, medium = true).apply {
        text = label
    }

    private val regularTypeface: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    private val mediumTypeface: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    private fun textView(
        sizeSp: Float,
        color: Int,
        medium: Boolean = false,
    ): TextView = TextView(context).apply {
        textSize = sizeSp
        setTextColor(color)
        includeFontPadding = false
        typeface = if (medium) mediumTypeface else regularTypeface
    }

    private fun addTo(
        parent: LinearLayout,
        child: View,
        top: Float = 0f,
        bottom: Float = 0f,
    ) {
        parent.addView(child, linearParams(top = top, bottom = bottom))
    }

    private fun linearParams(
        width: Int = ViewGroup.LayoutParams.MATCH_PARENT,
        height: Int = ViewGroup.LayoutParams.WRAP_CONTENT,
        left: Float = 0f,
        top: Float = 0f,
        right: Float = 0f,
        bottom: Float = 0f,
        weight: Float = 0f,
    ): LinearLayout.LayoutParams = LinearLayout.LayoutParams(width, height, weight).apply {
        leftMargin = StatsUi.dp(context, left)
        topMargin = StatsUi.dp(context, top)
        rightMargin = StatsUi.dp(context, right)
        bottomMargin = StatsUi.dp(context, bottom)
    }

    private fun periodLabel(range: InputStatsRange): String = when (range) {
        InputStatsRange.LAST_7_DAYS -> "近 7 天"
        InputStatsRange.LAST_30_DAYS -> "近 30 天"
        InputStatsRange.ALL -> "全部"
    }

    private fun formatLastUsed(timestamp: Long): String = runCatching {
        Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault()).toLocalDate().format(LAST_USED)
    }.getOrDefault("")

    private data class LegendRow(
        val label: TextView,
        val value: TextView,
    )

    private companion object {
        val LAST_USED: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd", Locale.getDefault())
    }
}
