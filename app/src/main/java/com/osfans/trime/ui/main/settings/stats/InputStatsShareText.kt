/*
 * SPDX-FileCopyrightText: 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main.settings.stats

import com.osfans.trime.data.stats.InputStatsKeys
import com.osfans.trime.data.stats.InputStatsPeriodSummary
import com.osfans.trime.data.stats.InputStatsRange
import com.osfans.trime.data.stats.InputStatsSnapshot
import java.text.NumberFormat
import java.util.Locale

/** Pure-Kotlin text for the clipboard and share-sheet caption. Easy to unit test. */
internal object InputStatsShareText {
    fun build(
        snapshot: InputStatsSnapshot,
        summary: InputStatsPeriodSummary,
    ): String {
        val labels = InputStatsKeys.heatmapRows.flatten().associate { it.id to it.label }
        val topKeys = summary.keyUsage.entries
            .sortedByDescending { it.value }
            .take(5)
            .joinToString("、") { (id, count) -> "${labels[id] ?: id} ${number(count)} 次" }
        val lines = mutableListOf(
            "BambooIME 输入报告 · ${periodLabel(summary.range)}",
            "统计区间：${rangeText(summary)}",
            "",
            "输入字数：${number(summary.chars)} 字",
            "提交次数：${number(summary.entries)} 次",
            "平均速度：${summary.speedCharsPerMinute?.let { "${decimal(it, 1)} 字/分" } ?: "—"}",
            "最高速度：${summary.peakSpeedCharsPerMinute?.let { "${number(it)} 字/分" } ?: "—"}",
            "击键速度：${summary.keystrokesPerSecond?.let { "${decimal(it, 2)} 次/秒" } ?: "—"}",
            "平均码长：${summary.codeLength?.let { "${decimal(it, 2)} 键/字" } ?: "—"}",
            "按键次数：${number(summary.keyPresses)} 次",
            "活跃天数：${summary.activeDays} 天",
            "键盘：${number(summary.keyboard.chars)} 字 / ${number(summary.keyboard.entries)} 次",
            "语音输入：${number(summary.voice.chars)} 字 / ${number(summary.voice.entries)} 次",
        )
        if (topKeys.isNotBlank()) lines += "高频按键：$topKeys"
        lines += "击键速度 = 有效击键 ÷ 活跃秒数（不含语音）；最高速度取 10 秒内上屏 ≥5 字时的字数×6。"
        lines += "平均码长 = 编码按键 ÷ 提交汉字；不含空格、回车、退格、选字、切屏与语音输入。"
        lines += "今日输入：${number(snapshot.todayChars)} 字 · 数据仅保存在本机，不记录输入内容。"
        return lines.joinToString("\n")
    }

    private fun rangeText(summary: InputStatsPeriodSummary): String {
        if (summary.days.isEmpty()) return periodLabel(summary.range)
        val first = summary.days.first().day.replace("-", ".")
        val last = summary.days.last().day.replace("-", ".")
        return if (first == last) first else "$first – $last"
    }

    private fun periodLabel(range: InputStatsRange): String = when (range) {
        InputStatsRange.LAST_7_DAYS -> "近 7 天"
        InputStatsRange.LAST_30_DAYS -> "近 30 天"
        InputStatsRange.ALL -> "全部时间"
    }

    private fun number(value: Long): String = NumberFormat.getIntegerInstance(Locale.getDefault()).format(value)

    private fun decimal(
        value: Double,
        digits: Int,
    ): String = String.format(Locale.US, "%.${digits}f", value)
}
