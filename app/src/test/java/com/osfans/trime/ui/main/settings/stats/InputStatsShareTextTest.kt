/*
 * SPDX-FileCopyrightText: 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main.settings.stats

import com.osfans.trime.data.stats.InputStats
import com.osfans.trime.data.stats.InputStatsCodeEntity
import com.osfans.trime.data.stats.InputStatsDailyEntity
import com.osfans.trime.data.stats.InputStatsKeyEntity
import com.osfans.trime.data.stats.InputStatsRange
import com.osfans.trime.data.stats.InputStatsSnapshot
import com.osfans.trime.data.stats.InputStatsSpeedEntity
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain

class InputStatsShareTextTest :
    StringSpec({
        "includes core metrics, top keys and the code-length definition" {
            val snapshot =
                InputStatsSnapshot.build(
                    daily =
                    listOf(
                        InputStatsDailyEntity(
                            day = "2026-12-19",
                            origin = InputStats.ORIGIN_RIME,
                            dimension = "private-schema-name",
                            bucket = 2,
                            entryCount = 2,
                            charCount = 5,
                            activeMs = 30_000,
                            timedChars = 5,
                        ),
                    ),
                    schemas = emptyList(),
                    today = "2026-12-19",
                    keyUsage =
                    listOf(
                        InputStatsKeyEntity("2026-12-19", "a", 7),
                        InputStatsKeyEntity("2026-12-19", "space", 3),
                        InputStatsKeyEntity("2026-12-19", "enter", 1),
                    ),
                    codeUsage = listOf(InputStatsCodeEntity("2026-12-19", codingKeys = 10, codingChars = 5)),
                    speedUsage =
                    listOf(
                        InputStatsSpeedEntity(day = "2026-12-19", peakSpeed = 90, keyPresses = 5, keyActiveMs = 2_500),
                    ),
                )

            val text = InputStatsShareText.build(snapshot, snapshot.summary(InputStatsRange.LAST_7_DAYS))

            text shouldBe
                listOf(
                    "BambooIME 输入报告 · 近 7 天",
                    "统计区间：2026.12.13 – 2026.12.19",
                    "",
                    "输入字数：5 字",
                    "提交次数：2 次",
                    "平均速度：10.0 字/分",
                    "最高速度：90 字/分",
                    "击键速度：2.00 次/秒",
                    "平均码长：2.00 键/字",
                    "按键次数：11 次",
                    "活跃天数：1 天",
                    "键盘：5 字 / 2 次",
                    "语音输入：0 字 / 0 次",
                    "高频按键：A 7 次、空格 3 次、↵ 1 次",
                    "击键速度 = 有效击键 ÷ 活跃秒数（不含语音）；最高速度取 10 秒内上屏 ≥5 字时的字数×6。",
                    "平均码长 = 编码按键 ÷ 提交汉字；不含空格、回车、退格、选字、切屏与语音输入。",
                    "今日输入：5 字 · 数据仅保存在本机，不记录输入内容。",
                ).joinToString("\n")
            text shouldNotContain "private-schema-name"
        }

        "reports missing speed and code length as dashes" {
            val snapshot =
                InputStatsSnapshot.build(
                    daily = emptyList(),
                    schemas = emptyList(),
                    today = "2026-12-19",
                )

            val text = InputStatsShareText.build(snapshot, snapshot.summary(InputStatsRange.LAST_7_DAYS))

            text shouldContain "平均速度：—"
            text shouldContain "最高速度：—"
            text shouldContain "击键速度：—"
            text shouldContain "平均码长：—"
            text shouldContain "统计区间：2026.12.13 – 2026.12.19"
            text shouldContain "今日输入：0 字"
        }

        "combines all voice sources into one total without engine labels" {
            val snapshot =
                InputStatsSnapshot.build(
                    daily =
                    listOf(
                        InputStatsDailyEntity(
                            day = "2026-12-19",
                            origin = InputStats.ORIGIN_VOICE,
                            dimension = InputStats.ORIGIN_VOICE,
                            bucket = 2,
                            entryCount = 2,
                            charCount = 5,
                        ),
                        InputStatsDailyEntity(
                            day = "2026-12-19",
                            origin = InputStats.LEGACY_ORIGIN_VOICE_BUILTIN,
                            dimension = InputStats.LEGACY_ORIGIN_VOICE_BUILTIN,
                            bucket = 1,
                            entryCount = 1,
                            charCount = 2,
                        ),
                        InputStatsDailyEntity(
                            day = "2026-12-19",
                            origin = InputStats.LEGACY_ORIGIN_VOICE_AIDL,
                            dimension = InputStats.LEGACY_ORIGIN_VOICE_AIDL,
                            bucket = 2,
                            entryCount = 1,
                            charCount = 3,
                        ),
                    ),
                    schemas = emptyList(),
                    today = "2026-12-19",
                )

            val text = InputStatsShareText.build(snapshot, snapshot.summary(InputStatsRange.LAST_7_DAYS))

            text shouldContain "输入字数：10 字"
            text shouldContain "提交次数：4 次"
            text shouldContain "语音输入：10 字 / 4 次"
            text shouldNotContain "语音（内置）"
            text shouldNotContain "语音（AIDL）"
        }
    })
