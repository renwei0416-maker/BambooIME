/*
 * SPDX-FileCopyrightText: 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.stats

import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

data class InputStatsTotals(
    val entries: Long = 0,
    val chars: Long = 0,
) {
    operator fun plus(other: InputStatsTotals) = InputStatsTotals(
        entries = entries + other.entries,
        chars = chars + other.chars,
    )
}

data class InputStatsDayPoint(
    val day: String,
    val entries: Long = 0,
    val chars: Long = 0,
    val keyboardEntries: Long = 0,
    val keyboardChars: Long = 0,
    val keyboardActiveMs: Long = 0,
    val keyboardTimedChars: Long = 0,
    val voiceEntries: Long = 0,
    val voiceChars: Long = 0,
    val bucketEntries: Map<Int, Long> = emptyMap(),
    val bucketChars: Map<Int, Long> = emptyMap(),
)

data class InputStatsKeyDay(
    val day: String,
    val counts: Map<String, Long> = emptyMap(),
)

data class InputStatsCodeDay(
    val day: String,
    val codingKeys: Long = 0,
    val codingChars: Long = 0,
)

data class InputStatsSpeedDay(
    val day: String,
    val peakSpeed: Long = 0,
    val keyPresses: Long = 0,
    val keyActiveMs: Long = 0,
)

enum class InputStatsRange(val days: Int?) {
    LAST_7_DAYS(7),
    LAST_30_DAYS(30),
    ALL(null),
}

enum class InputStatsChartGranularity {
    DAY,
    MONTH,
    YEAR,
}

data class InputStatsChartSlot(
    val key: String,
    val entries: Long = 0,
    val chars: Long = 0,
    val granularity: InputStatsChartGranularity = InputStatsChartGranularity.DAY,
)

data class InputStatsPeriodSummary(
    val range: InputStatsRange,
    val days: List<InputStatsDayPoint> = emptyList(),
    val buckets: Map<Int, InputStatsTotals> = emptyMap(),
    val keyUsage: Map<String, Long> = emptyMap(),
    val codeKeys: Long = 0,
    val codeChars: Long = 0,
    val chars: Long = 0,
    val entries: Long = 0,
    val keyboard: InputStatsTotals = InputStatsTotals(),
    val voice: InputStatsTotals = InputStatsTotals(),
    val keyboardActiveMs: Long = 0,
    val keyboardTimedChars: Long = 0,
    val peakSpeed: Long = 0,
    val keyActivityPresses: Long = 0,
    val keyActivityMs: Long = 0,
    val activeDays: Int = 0,
    val chart: List<InputStatsChartSlot> = emptyList(),
) {
    val speedCharsPerMinute: Double?
        get() = if (keyboardActiveMs > 0L) keyboardTimedChars * 60_000.0 / keyboardActiveMs else null

    /**
     * Coding keystrokes per committed Han character. Spaces, Enter, Shift,
     * candidate taps, voice input and Backspace are deliberately excluded.
     */
    val codeLength: Double?
        get() = if (codeChars > 0L) codeKeys.toDouble() / codeChars else null

    val keyPresses: Long
        get() = keyUsage.values.sum()

    /** Highest daily peak speed in characters per minute, or null without samples. */
    val peakSpeedCharsPerMinute: Long?
        get() = peakSpeed.takeIf { it > 0L }

    /** Effective keyboard keystrokes per active second. */
    val keystrokesPerSecond: Double?
        get() = if (keyActivityMs > 0L) keyActivityPresses * 1_000.0 / keyActivityMs else null
}

data class InputStatsSnapshot(
    val keyboard: InputStatsTotals = InputStatsTotals(),
    val keyboardToday: InputStatsTotals = InputStatsTotals(),
    val buckets: Map<Int, InputStatsTotals> = emptyMap(),
    val voice: InputStatsTotals = InputStatsTotals(),
    val voiceToday: InputStatsTotals = InputStatsTotals(),
    val schemas: List<InputStatsSchemaEntity> = emptyList(),
    val activeDays: Int = 0,
    val keyboardActiveMs: Long = 0,
    val keyboardTimedChars: Long = 0,
    val days: List<InputStatsDayPoint> = emptyList(),
    val keyDays: List<InputStatsKeyDay> = emptyList(),
    val codeDays: List<InputStatsCodeDay> = emptyList(),
    val speedDays: List<InputStatsSpeedDay> = emptyList(),
    val today: String = "",
) {
    val keyboardSpeedCharsPerMinute: Double?
        get() = if (keyboardActiveMs > 0L) {
            keyboardTimedChars * 60_000.0 / keyboardActiveMs
        } else {
            null
        }

    val totalEntries: Long
        get() = keyboard.entries + voice.entries

    val totalChars: Long
        get() = keyboard.chars + voice.chars

    val todayEntries: Long
        get() = keyboardToday.entries + voiceToday.entries

    val todayChars: Long
        get() = keyboardToday.chars + voiceToday.chars

    val codeKeys: Long
        get() = codeDays.sumOf { it.codingKeys }

    val codeChars: Long
        get() = codeDays.sumOf { it.codingChars }

    val codeLength: Double?
        get() = if (codeChars > 0L) codeKeys.toDouble() / codeChars else null

    val keyPresses: Long
        get() = keyDays.sumOf { day -> day.counts.values.sum() }

    fun summary(range: InputStatsRange): InputStatsPeriodSummary {
        val todayDate = parseDate(today)
        val firstDailyDay = days.mapNotNull { parseDate(it.day) }.minOrNull()
        val lastDailyDay = days.mapNotNull { parseDate(it.day) }.maxOrNull()
        val firstMetricDay = sequenceOf(
            firstDailyDay,
            keyDays.mapNotNull { parseDate(it.day) }.minOrNull(),
            codeDays.mapNotNull { parseDate(it.day) }.minOrNull(),
            speedDays.mapNotNull { parseDate(it.day) }.minOrNull(),
        ).filterNotNull().minOrNull()
        val lastMetricDay = sequenceOf(
            lastDailyDay,
            keyDays.mapNotNull { parseDate(it.day) }.maxOrNull(),
            codeDays.mapNotNull { parseDate(it.day) }.maxOrNull(),
            speedDays.mapNotNull { parseDate(it.day) }.maxOrNull(),
        ).filterNotNull().maxOrNull()
        val referenceEnd = todayDate ?: lastMetricDay ?: LocalDate.now()
        val endDate = listOfNotNull(referenceEnd, lastMetricDay).maxOrNull() ?: referenceEnd
        val startDate = if (range.days != null) {
            val windowEnd = todayDate ?: lastDailyDay ?: endDate
            windowEnd.minusDays((range.days - 1).toLong())
        } else {
            firstMetricDay ?: firstDailyDay ?: endDate
        }
        val actualEnd = if (range.days != null) todayDate ?: lastDailyDay ?: endDate else endDate

        val byDay = days.associateBy { it.day }
        val allSlots = ArrayList<InputStatsDayPoint>()
        var cursor = startDate
        while (!cursor.isAfter(actualEnd)) {
            val day = cursor.toString()
            allSlots += byDay[day] ?: InputStatsDayPoint(day)
            cursor = cursor.plusDays(1)
        }

        var keyboard = InputStatsTotals()
        var voice = InputStatsTotals()
        var chars = 0L
        var entries = 0L
        var keyboardActiveMs = 0L
        var keyboardTimedChars = 0L
        val buckets = linkedMapOf<Int, InputStatsTotals>()
        allSlots.forEach { day ->
            chars += day.chars
            entries += day.entries
            keyboard += InputStatsTotals(day.keyboardEntries, day.keyboardChars)
            voice += InputStatsTotals(day.voiceEntries, day.voiceChars)
            keyboardActiveMs += day.keyboardActiveMs
            keyboardTimedChars += day.keyboardTimedChars
            day.bucketEntries.forEach { (bucket, count) ->
                val current = buckets[bucket] ?: InputStatsTotals()
                buckets[bucket] = current.copy(entries = current.entries + count)
            }
            day.bucketChars.forEach { (bucket, count) ->
                val current = buckets[bucket] ?: InputStatsTotals()
                buckets[bucket] = current.copy(chars = current.chars + count)
            }
        }

        val keyUsage = linkedMapOf<String, Long>()
        keyDays.forEach { day ->
            val date = parseDate(day.day) ?: return@forEach
            if (date.isBefore(startDate) || date.isAfter(actualEnd)) return@forEach
            day.counts.forEach { (keyId, count) ->
                keyUsage[keyId] = (keyUsage[keyId] ?: 0L) + count
            }
        }

        var codeKeys = 0L
        var codeChars = 0L
        codeDays.forEach { day ->
            val date = parseDate(day.day) ?: return@forEach
            if (date.isBefore(startDate) || date.isAfter(actualEnd)) return@forEach
            codeKeys += day.codingKeys
            codeChars += day.codingChars
        }

        var peakSpeed = 0L
        var keyActivityPresses = 0L
        var keyActivityMs = 0L
        speedDays.forEach { day ->
            val date = parseDate(day.day) ?: return@forEach
            if (date.isBefore(startDate) || date.isAfter(actualEnd)) return@forEach
            peakSpeed = maxOf(peakSpeed, day.peakSpeed)
            keyActivityPresses += day.keyPresses
            keyActivityMs += day.keyActiveMs
        }

        val spanDays = ChronoUnit.DAYS.between(startDate, actualEnd) + 1
        val chart = if (range == InputStatsRange.ALL && spanDays > 31) {
            val months = linkedMapOf<YearMonth, LongArray>()
            allSlots.forEach { day ->
                val date = parseDate(day.day) ?: return@forEach
                val bucket = months.getOrPut(YearMonth.from(date)) { longArrayOf(0, 0) }
                bucket[0] += day.entries
                bucket[1] += day.chars
            }
            if (months.size > 24) {
                val years = linkedMapOf<String, LongArray>()
                months.forEach { (month, totals) ->
                    val bucket = years.getOrPut(month.year.toString()) { longArrayOf(0, 0) }
                    bucket[0] += totals[0]
                    bucket[1] += totals[1]
                }
                years.map { (year, totals) ->
                    InputStatsChartSlot(
                        key = year,
                        entries = totals[0],
                        chars = totals[1],
                        granularity = InputStatsChartGranularity.YEAR,
                    )
                }
            } else {
                months.map { (month, totals) ->
                    InputStatsChartSlot(
                        key = month.toString(),
                        entries = totals[0],
                        chars = totals[1],
                        granularity = InputStatsChartGranularity.MONTH,
                    )
                }
            }
        } else {
            allSlots.map {
                InputStatsChartSlot(
                    key = it.day,
                    entries = it.entries,
                    chars = it.chars,
                )
            }
        }

        return InputStatsPeriodSummary(
            range = range,
            days = allSlots,
            buckets = buckets.toMap(),
            keyUsage = keyUsage,
            codeKeys = codeKeys,
            codeChars = codeChars,
            chars = chars,
            entries = entries,
            keyboard = keyboard,
            voice = voice,
            keyboardActiveMs = keyboardActiveMs,
            keyboardTimedChars = keyboardTimedChars,
            peakSpeed = peakSpeed,
            keyActivityPresses = keyActivityPresses,
            keyActivityMs = keyActivityMs,
            activeDays = allSlots.count { it.entries > 0L || it.chars > 0L },
            chart = chart,
        )
    }

    companion object {
        fun build(
            daily: List<InputStatsDailyEntity>,
            schemas: List<InputStatsSchemaEntity>,
            today: String,
            keyUsage: List<InputStatsKeyEntity> = emptyList(),
            codeUsage: List<InputStatsCodeEntity> = emptyList(),
            speedUsage: List<InputStatsSpeedEntity> = emptyList(),
        ): InputStatsSnapshot {
            var keyboard = InputStatsTotals()
            var keyboardToday = InputStatsTotals()
            var voice = InputStatsTotals()
            var voiceToday = InputStatsTotals()
            var keyboardActiveMs = 0L
            var keyboardTimedChars = 0L
            val buckets = mutableMapOf<Int, InputStatsTotals>()
            val activeDays = mutableSetOf<String>()
            val dayBuilders = sortedMapOf<String, DayBuilder>()

            daily.forEach { row ->
                val totals = InputStatsTotals(row.entryCount, row.charCount)
                activeDays += row.day
                val day = dayBuilders.getOrPut(row.day) { DayBuilder(row.day) }
                day.entries += row.entryCount
                day.chars += row.charCount
                when (row.origin) {
                    InputStats.ORIGIN_RIME -> {
                        keyboard += totals
                        keyboardActiveMs += row.activeMs
                        keyboardTimedChars += row.timedChars
                        day.keyboardEntries += row.entryCount
                        day.keyboardChars += row.charCount
                        day.keyboardActiveMs += row.activeMs
                        day.keyboardTimedChars += row.timedChars
                        day.bucketEntries[row.bucket] = (day.bucketEntries[row.bucket] ?: 0L) + row.entryCount
                        day.bucketChars[row.bucket] = (day.bucketChars[row.bucket] ?: 0L) + row.charCount
                        if (row.day == today) {
                            keyboardToday += totals
                        }
                        buckets[row.bucket] = (buckets[row.bucket] ?: InputStatsTotals()) + totals
                    }

                    InputStats.ORIGIN_VOICE,
                    InputStats.LEGACY_ORIGIN_VOICE_BUILTIN,
                    InputStats.LEGACY_ORIGIN_VOICE_AIDL,
                    -> {
                        voice += totals
                        day.voiceEntries += row.entryCount
                        day.voiceChars += row.charCount
                        if (row.day == today) {
                            voiceToday += totals
                        }
                    }
                }
            }

            val keyDays = sortedMapOf<String, MutableMap<String, Long>>()
            keyUsage.forEach { row ->
                if (row.count > 0L) {
                    val counts = keyDays.getOrPut(row.day) { linkedMapOf() }
                    counts[row.keyId] = (counts[row.keyId] ?: 0L) + row.count
                }
            }
            val codeByDay = sortedMapOf<String, LongArray>()
            codeUsage.forEach { row ->
                val totals = codeByDay.getOrPut(row.day) { longArrayOf(0, 0) }
                totals[0] += row.codingKeys
                totals[1] += row.codingChars
            }
            val speedByDay = sortedMapOf<String, LongArray>()
            speedUsage.forEach { row ->
                val totals = speedByDay.getOrPut(row.day) { longArrayOf(0, 0, 0) }
                totals[0] = maxOf(totals[0], row.peakSpeed)
                totals[1] += row.keyPresses
                totals[2] += row.keyActiveMs
            }

            return InputStatsSnapshot(
                keyboard = keyboard,
                keyboardToday = keyboardToday,
                buckets = buckets,
                voice = voice,
                voiceToday = voiceToday,
                schemas = schemas,
                activeDays = activeDays.size,
                keyboardActiveMs = keyboardActiveMs,
                keyboardTimedChars = keyboardTimedChars,
                days = dayBuilders.values.map { it.build() },
                keyDays = keyDays.map { (day, counts) -> InputStatsKeyDay(day, counts.toMap()) },
                codeDays = codeByDay.map { (day, totals) ->
                    InputStatsCodeDay(day = day, codingKeys = totals[0], codingChars = totals[1])
                },
                speedDays = speedByDay
                    .filterValues { totals -> totals.any { it > 0L } }
                    .map { (day, totals) ->
                        InputStatsSpeedDay(
                            day = day,
                            peakSpeed = totals[0],
                            keyPresses = totals[1],
                            keyActiveMs = totals[2],
                        )
                    },
                today = today,
            )
        }

        private fun parseDate(value: String): LocalDate? = runCatching { LocalDate.parse(value) }.getOrNull()

        private class DayBuilder(
            val day: String,
        ) {
            var entries = 0L
            var chars = 0L
            var keyboardEntries = 0L
            var keyboardChars = 0L
            var keyboardActiveMs = 0L
            var keyboardTimedChars = 0L
            var voiceEntries = 0L
            var voiceChars = 0L
            val bucketEntries = mutableMapOf<Int, Long>()
            val bucketChars = mutableMapOf<Int, Long>()

            fun build() = InputStatsDayPoint(
                day = day,
                entries = entries,
                chars = chars,
                keyboardEntries = keyboardEntries,
                keyboardChars = keyboardChars,
                keyboardActiveMs = keyboardActiveMs,
                keyboardTimedChars = keyboardTimedChars,
                voiceEntries = voiceEntries,
                voiceChars = voiceChars,
                bucketEntries = bucketEntries.toMap(),
                bucketChars = bucketChars.toMap(),
            )
        }
    }
}
