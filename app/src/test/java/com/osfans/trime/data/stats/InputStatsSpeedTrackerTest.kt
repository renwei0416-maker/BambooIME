/*
 * SPDX-FileCopyrightText: 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.stats

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

class InputStatsSpeedTrackerTest :
    StringSpec({
        val day = "2026-12-20"
        val key = InputStatsKeys.KeySample("a", isCodeKey = true)

        "requires five Han characters in ten seconds and reports six times the window" {
            val tracker = InputStatsSpeedTracker()

            tracker.recordKey(key, 1_000, day)
            tracker.recordCommit(2, 2_000, day)?.peakSpeed shouldBe 0
            tracker.recordKey(key, 3_000, day)
            tracker.recordCommit(3, 4_000, day)?.peakSpeed shouldBe 30
            tracker.recordKey(key, 11_900, day)

            // The first commit falls outside the window; 3 + 4 = 7 chars remain.
            tracker.recordCommit(4, 12_001, day)?.peakSpeed shouldBe 42
        }

        "includes commits exactly at the ten second boundary" {
            val tracker = InputStatsSpeedTracker()

            tracker.recordCommit(2, 2_000, day)
            tracker.recordCommit(3, 4_000, day)
            tracker.recordCommit(4, 12_000, day)?.peakSpeed shouldBe 54
            tracker.recordCommit(1, 12_001, day)?.peakSpeed shouldBe 48
        }

        "counts effective keys and active intervals but excludes voice and long pauses" {
            val tracker = InputStatsSpeedTracker()
            val space = InputStatsKeys.KeySample("space", isCodeKey = false)
            val voice = InputStatsKeys.KeySample("voice", isCodeKey = false)

            tracker.recordKey(key, 1_000, day)?.keyPresses shouldBe 1
            tracker.recordKey(space, 1_200, day)?.keyActiveMs shouldBe 200
            tracker.recordKey(voice, 1_400, day) shouldBe null
            tracker.recordKey(key, 1_900, day)?.keyActiveMs shouldBe 700

            val commit = tracker.recordCommit(1, 2_500, day)
            commit?.keyActiveMs shouldBe 600
            commit?.peakSpeed shouldBe 0

            // After a commit the previous key interval is closed.
            tracker.recordKey(key, 15_000, day)?.keyActiveMs shouldBe 0
            tracker.recordCommit(1, 26_000, day) shouldBe null
        }

        "counts punctuation key presses without adding them to code length" {
            val tracker = InputStatsSpeedTracker()
            val punctuation = InputStatsKeys.classify(0, "！")

            punctuation shouldBe InputStatsKeys.KeySample("punct", isCodeKey = false)
            tracker.recordKey(key, 1_000, day)?.keyPresses shouldBe 1
            tracker.recordKey(punctuation!!, 1_400, day)?.apply {
                keyPresses shouldBe 1
                keyActiveMs shouldBe 400
            }
        }

        "reset clears both the peak window and key activity state" {
            val tracker = InputStatsSpeedTracker()

            tracker.recordCommit(5, 1_000, day)?.peakSpeed shouldBe 30
            tracker.recordKey(key, 1_500, day)
            tracker.reset()
            tracker.recordCommit(5, 2_000, day)?.peakSpeed shouldBe 30
            tracker.recordKey(key, 2_100, day)?.keyActiveMs shouldBe 0
        }
    })
