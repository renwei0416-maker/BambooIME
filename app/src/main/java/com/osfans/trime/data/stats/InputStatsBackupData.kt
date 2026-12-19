/*
 * SPDX-FileCopyrightText: 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.stats

import kotlinx.serialization.Serializable

@Serializable
data class InputStatsBackupData(
    val daily: List<InputStatsBackupDaily> = emptyList(),
    val schemas: List<InputStatsBackupSchema> = emptyList(),
    val keyUsage: List<InputStatsBackupKey> = emptyList(),
    val codeUsage: List<InputStatsBackupCode> = emptyList(),
    val speedUsage: List<InputStatsBackupSpeed> = emptyList(),
)

@Serializable
data class InputStatsBackupDaily(
    val day: String,
    val origin: String,
    val dimension: String,
    val bucket: Int,
    val entryCount: Long,
    val charCount: Long,
    val activeMs: Long = 0,
    val timedChars: Long = 0,
)

@Serializable
data class InputStatsBackupSchema(
    val schemaId: String,
    val schemaName: String,
    val entryCount: Long,
    val charCount: Long,
    val lastUsedAt: Long,
)

@Serializable
data class InputStatsBackupKey(
    val day: String,
    val keyId: String,
    val count: Long,
)

@Serializable
data class InputStatsBackupCode(
    val day: String,
    val codingKeys: Long,
    val codingChars: Long,
)

@Serializable
data class InputStatsBackupSpeed(
    val day: String,
    val peakSpeed: Long,
    val keyPresses: Long = 0,
    val keyActiveMs: Long = 0,
)
