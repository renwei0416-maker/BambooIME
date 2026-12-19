/*
 * SPDX-FileCopyrightText: 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.stats

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(
    tableName = "stats_daily",
    primaryKeys = ["day", "origin", "dimension", "bucket"],
)
data class InputStatsDailyEntity(
    @ColumnInfo(name = "day")
    val day: String,
    @ColumnInfo(name = "origin")
    val origin: String,
    @ColumnInfo(name = "dimension")
    val dimension: String,
    @ColumnInfo(name = "bucket")
    val bucket: Int,
    @ColumnInfo(name = "entry_count")
    val entryCount: Long,
    @ColumnInfo(name = "char_count")
    val charCount: Long,
    @ColumnInfo(name = "active_ms", defaultValue = "0")
    val activeMs: Long = 0,
    @ColumnInfo(name = "timed_chars", defaultValue = "0")
    val timedChars: Long = 0,
)

@Entity(tableName = "schema_usage")
data class InputStatsSchemaEntity(
    @PrimaryKey
    @ColumnInfo(name = "schema_id")
    val schemaId: String,
    @ColumnInfo(name = "schema_name")
    val schemaName: String,
    @ColumnInfo(name = "entry_count")
    val entryCount: Long,
    @ColumnInfo(name = "char_count")
    val charCount: Long,
    @ColumnInfo(name = "last_used_at")
    val lastUsedAt: Long,
)

@Entity(
    tableName = "stats_keys",
    primaryKeys = ["day", "key_id"],
)
data class InputStatsKeyEntity(
    @ColumnInfo(name = "day")
    val day: String,
    @ColumnInfo(name = "key_id")
    val keyId: String,
    @ColumnInfo(name = "count")
    val count: Long,
)

@Entity(tableName = "stats_code_daily")
data class InputStatsCodeEntity(
    @PrimaryKey
    @ColumnInfo(name = "day")
    val day: String,
    @ColumnInfo(name = "coding_keys")
    val codingKeys: Long,
    @ColumnInfo(name = "coding_chars")
    val codingChars: Long,
)

@Entity(tableName = "stats_speed_daily")
data class InputStatsSpeedEntity(
    @PrimaryKey
    @ColumnInfo(name = "day")
    val day: String,
    @ColumnInfo(name = "peak_speed")
    val peakSpeed: Long,
    @ColumnInfo(name = "key_presses")
    val keyPresses: Long,
    @ColumnInfo(name = "key_active_ms")
    val keyActiveMs: Long,
)
