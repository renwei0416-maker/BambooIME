/*
 * SPDX-FileCopyrightText: 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.stats

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class InputStatsBackupDataTest :
    StringSpec({
        "round trips through JSON" {
            val data =
                InputStatsBackupData(
                    daily =
                    listOf(
                        InputStatsBackupDaily(
                            day = "2026-11-01",
                            origin = InputStats.ORIGIN_RIME,
                            dimension = "luna_pinyin",
                            bucket = 2,
                            entryCount = 3,
                            charCount = 6,
                            activeMs = 5_000,
                            timedChars = 4,
                        ),
                    ),
                    schemas =
                    listOf(
                        InputStatsBackupSchema(
                            schemaId = "luna_pinyin",
                            schemaName = "Luna Pinyin",
                            entryCount = 3,
                            charCount = 6,
                            lastUsedAt = 1_760_000_000_000,
                        ),
                    ),
                    keyUsage =
                    listOf(
                        InputStatsBackupKey(
                            day = "2026-11-01",
                            keyId = "a",
                            count = 4,
                        ),
                    ),
                    codeUsage =
                    listOf(
                        InputStatsBackupCode(
                            day = "2026-11-01",
                            codingKeys = 12,
                            codingChars = 6,
                        ),
                    ),
                    speedUsage =
                    listOf(
                        InputStatsBackupSpeed(
                            day = "2026-11-01",
                            peakSpeed = 126,
                            keyPresses = 38,
                            keyActiveMs = 7_600,
                        ),
                    ),
                )

            val json = Json { encodeDefaults = true }
            val encoded = json.encodeToString(data)
            json.decodeFromString<InputStatsBackupData>(encoded) shouldBe data
        }

        "keeps key usage when decoding backups from older versions" {
            val legacyJson =
                """
                {
                  "daily": [],
                  "schemas": []
                }
                """.trimIndent()

            val decoded =
                Json { ignoreUnknownKeys = true }
                    .decodeFromString<InputStatsBackupData>(legacyJson)

            decoded.daily shouldBe emptyList()
            decoded.schemas shouldBe emptyList()
            decoded.keyUsage shouldBe emptyList()
            decoded.codeUsage shouldBe emptyList()
            decoded.speedUsage shouldBe emptyList()
        }
    })
