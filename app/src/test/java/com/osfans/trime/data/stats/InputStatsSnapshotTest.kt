/*
 * SPDX-FileCopyrightText: 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.stats

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe

class InputStatsSnapshotTest :
    StringSpec({
        "calculates keyboard speed from active time and timed characters" {
            val snapshot =
                InputStatsSnapshot.build(
                    daily =
                    listOf(
                        InputStatsDailyEntity(
                            day = "2026-11-01",
                            origin = InputStats.ORIGIN_RIME,
                            dimension = "luna_pinyin",
                            bucket = 2,
                            entryCount = 2,
                            charCount = 4,
                            activeMs = 5_000,
                            timedChars = 3,
                        ),
                        InputStatsDailyEntity(
                            day = "2026-11-01",
                            origin = InputStats.ORIGIN_RIME,
                            dimension = "luna_pinyin",
                            bucket = 1,
                            entryCount = 1,
                            charCount = 2,
                            activeMs = 5_000,
                            timedChars = 2,
                        ),
                    ),
                    schemas = emptyList(),
                    today = "2026-11-01",
                )

            snapshot.keyboardActiveMs shouldBe 10_000
            snapshot.keyboardTimedChars shouldBe 5
            snapshot.keyboardSpeedCharsPerMinute shouldBe 30.0
        }

        "returns null speed without active typing time" {
            val snapshot =
                InputStatsSnapshot.build(
                    daily =
                    listOf(
                        InputStatsDailyEntity(
                            day = "2026-11-01",
                            origin = InputStats.ORIGIN_RIME,
                            dimension = "luna_pinyin",
                            bucket = 1,
                            entryCount = 1,
                            charCount = 1,
                        ),
                    ),
                    schemas = emptyList(),
                    today = "2026-11-01",
                )

            snapshot.keyboardSpeedCharsPerMinute shouldBe null
        }

        "ignores voice rows when calculating keyboard speed" {
            val snapshot =
                InputStatsSnapshot.build(
                    daily =
                    listOf(
                        InputStatsDailyEntity(
                            day = "2026-11-01",
                            origin = InputStats.LEGACY_ORIGIN_VOICE_BUILTIN,
                            dimension = InputStats.LEGACY_ORIGIN_VOICE_BUILTIN,
                            bucket = 2,
                            entryCount = 1,
                            charCount = 2,
                            activeMs = 5_000,
                            timedChars = 2,
                        ),
                    ),
                    schemas = emptyList(),
                    today = "2026-11-01",
                )

            snapshot.keyboardSpeedCharsPerMinute shouldBe null
        }

        "merges every voice source into one unsegmented total" {
            val snapshot =
                InputStatsSnapshot.build(
                    daily =
                    listOf(
                        voiceRow("2026-12-20", InputStats.ORIGIN_VOICE, entries = 2, chars = 5),
                        voiceRow("2026-12-20", InputStats.LEGACY_ORIGIN_VOICE_BUILTIN, entries = 1, chars = 3),
                        voiceRow("2026-12-20", InputStats.LEGACY_ORIGIN_VOICE_AIDL, entries = 2, chars = 4),
                        voiceRow("2026-12-19", InputStats.ORIGIN_VOICE, entries = 1, chars = 2),
                    ),
                    schemas = emptyList(),
                    today = "2026-12-20",
                )

            snapshot.keyboard shouldBe InputStatsTotals()
            snapshot.voice shouldBe InputStatsTotals(entries = 6, chars = 14)
            snapshot.voiceToday shouldBe InputStatsTotals(entries = 5, chars = 12)
            snapshot.totalEntries shouldBe 6
            snapshot.totalChars shouldBe 14
            snapshot.todayEntries shouldBe 5
            snapshot.todayChars shouldBe 12
            snapshot.keyboardSpeedCharsPerMinute shouldBe null

            val week = snapshot.summary(InputStatsRange.LAST_7_DAYS)
            week.voice shouldBe InputStatsTotals(entries = 6, chars = 14)
            week.entries shouldBe 6
            week.chars shouldBe 14
            val todayPoint = week.days.first { it.day == "2026-12-20" }
            todayPoint.voiceEntries shouldBe 5
            todayPoint.voiceChars shouldBe 12
        }

        "aggregates peak speed and keystroke speed into period summaries" {
            val snapshot =
                InputStatsSnapshot.build(
                    daily =
                    listOf(
                        rimeRow("2026-11-04", entries = 1, chars = 2, bucket = 2),
                        rimeRow("2026-11-10", entries = 1, chars = 2, bucket = 2),
                    ),
                    schemas = emptyList(),
                    today = "2026-11-10",
                    speedUsage =
                    listOf(
                        InputStatsSpeedEntity("2026-11-03", 120, 100, 10_000),
                        InputStatsSpeedEntity("2026-11-04", 80, 10, 2_000),
                        InputStatsSpeedEntity("2026-11-10", 150, 30, 3_000),
                    ),
                )

            val week = snapshot.summary(InputStatsRange.LAST_7_DAYS)
            week.peakSpeedCharsPerMinute shouldBe 150
            week.keyActivityPresses shouldBe 40
            week.keyActivityMs shouldBe 5_000
            week.keystrokesPerSecond shouldBe 8.0

            val month = snapshot.summary(InputStatsRange.LAST_30_DAYS)
            month.peakSpeedCharsPerMinute shouldBe 150
            month.keyActivityPresses shouldBe 140
            month.keyActivityMs shouldBe 15_000
            month.keystrokesPerSecond shouldBe 140_000.0 / 15_000

            val all = snapshot.summary(InputStatsRange.ALL)
            all.days.first().day shouldBe "2026-11-03"
            all.peakSpeedCharsPerMinute shouldBe 150
        }

        "aggregates key usage and code length into bounded period summaries" {
            val snapshot =
                InputStatsSnapshot.build(
                    daily =
                    listOf(
                        rimeRow("2026-11-04", entries = 1, chars = 2, bucket = 2),
                        rimeRow("2026-11-10", entries = 2, chars = 3, bucket = 1),
                        InputStatsDailyEntity(
                            day = "2026-11-10",
                            origin = InputStats.LEGACY_ORIGIN_VOICE_AIDL,
                            dimension = InputStats.LEGACY_ORIGIN_VOICE_AIDL,
                            bucket = 3,
                            entryCount = 1,
                            charCount = 4,
                        ),
                    ),
                    schemas = emptyList(),
                    today = "2026-11-10",
                    keyUsage =
                    listOf(
                        InputStatsKeyEntity("2026-11-03", "a", 100),
                        InputStatsKeyEntity("2026-11-04", "a", 5),
                        InputStatsKeyEntity("2026-11-10", "a", 2),
                        InputStatsKeyEntity("2026-11-10", "space", 3),
                    ),
                    codeUsage =
                    listOf(
                        InputStatsCodeEntity("2026-11-03", codingKeys = 99, codingChars = 9),
                        InputStatsCodeEntity("2026-11-04", codingKeys = 10, codingChars = 5),
                        InputStatsCodeEntity("2026-11-10", codingKeys = 4, codingChars = 4),
                    ),
                )

            snapshot.keyPresses shouldBe 110
            snapshot.codeKeys shouldBe 113
            snapshot.codeChars shouldBe 18

            val week = snapshot.summary(InputStatsRange.LAST_7_DAYS)
            week.days shouldHaveSize 7
            week.days.first().day shouldBe "2026-11-04"
            week.days.last().day shouldBe "2026-11-10"
            week.keyUsage shouldBe mapOf("a" to 7L, "space" to 3L)
            week.keyPresses shouldBe 10
            week.codeKeys shouldBe 14
            week.codeChars shouldBe 9
            week.codeLength shouldBe 14.0 / 9.0
            week.entries shouldBe 4
            week.chars shouldBe 9
            week.keyboard shouldBe InputStatsTotals(entries = 3, chars = 5)
            week.voice shouldBe InputStatsTotals(entries = 1, chars = 4)
            week.activeDays shouldBe 2
            week.chart shouldHaveSize 7
            week.chart.all { it.granularity == InputStatsChartGranularity.DAY } shouldBe true

            val month = snapshot.summary(InputStatsRange.LAST_30_DAYS)
            month.days shouldHaveSize 30
            month.codeKeys shouldBe 113
            month.keyUsage["a"] shouldBe 107

            val all = snapshot.summary(InputStatsRange.ALL)
            all.days shouldHaveSize 8
            all.days.first().day shouldBe "2026-11-03"
            all.entries shouldBe 4
            all.chars shouldBe 9
        }

        "returns zero-filled windows when no statistics exist" {
            val snapshot =
                InputStatsSnapshot.build(
                    daily = emptyList(),
                    schemas = emptyList(),
                    today = "2026-11-10",
                )

            val week = snapshot.summary(InputStatsRange.LAST_7_DAYS)
            week.days shouldHaveSize 7
            week.chart shouldHaveSize 7
            week.entries shouldBe 0
            week.keyPresses shouldBe 0
            week.codeLength shouldBe null
            week.speedCharsPerMinute shouldBe null
            week.peakSpeedCharsPerMinute shouldBe null
            week.keystrokesPerSecond shouldBe null
            snapshot.summary(InputStatsRange.ALL).days shouldHaveSize 1
        }

        "compresses long all-time charts by month and then by year" {
            val months =
                InputStatsSnapshot.build(
                    daily =
                    listOf(
                        rimeRow("2026-01-05", entries = 2, chars = 4, bucket = 2),
                        rimeRow("2026-02-06", entries = 3, chars = 5, bucket = 1),
                        rimeRow("2026-03-07", entries = 4, chars = 6, bucket = 1),
                    ),
                    schemas = emptyList(),
                    today = "2026-03-31",
                ).summary(InputStatsRange.ALL).chart

            months.map { it.key } shouldBe listOf("2026-01", "2026-02", "2026-03")
            months.map { it.entries } shouldBe listOf(2L, 3L, 4L)
            months.all { it.granularity == InputStatsChartGranularity.MONTH } shouldBe true

            val years =
                InputStatsSnapshot.build(
                    daily =
                    listOf(
                        rimeRow("2024-12-01", entries = 1, chars = 1, bucket = 1),
                        rimeRow("2025-01-01", entries = 2, chars = 2, bucket = 1),
                        rimeRow("2026-01-01", entries = 3, chars = 3, bucket = 1),
                    ),
                    schemas = emptyList(),
                    today = "2026-12-31",
                ).summary(InputStatsRange.ALL).chart

            years.map { it.key } shouldBe listOf("2024", "2025", "2026")
            years.map { it.entries } shouldBe listOf(1L, 2L, 3L)
            years.all { it.granularity == InputStatsChartGranularity.YEAR } shouldBe true
        }
    })

private fun rimeRow(
    day: String,
    entries: Long,
    chars: Long,
    bucket: Int,
    activeMs: Long = 0,
    timedChars: Long = 0,
) = InputStatsDailyEntity(
    day = day,
    origin = InputStats.ORIGIN_RIME,
    dimension = "luna_pinyin",
    bucket = bucket,
    entryCount = entries,
    charCount = chars,
    activeMs = activeMs,
    timedChars = timedChars,
)

private fun voiceRow(
    day: String,
    origin: String,
    entries: Long,
    chars: Long,
    bucket: Int = 2,
) = InputStatsDailyEntity(
    day = day,
    origin = origin,
    dimension = origin,
    bucket = bucket,
    entryCount = entries,
    charCount = chars,
)
