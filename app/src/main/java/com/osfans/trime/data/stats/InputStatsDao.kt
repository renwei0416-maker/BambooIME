/*
 * SPDX-FileCopyrightText: 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.stats

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface InputStatsDao {
    @Query("SELECT * FROM stats_daily")
    fun observeDailyStats(): Flow<List<InputStatsDailyEntity>>

    @Query("SELECT * FROM schema_usage ORDER BY char_count DESC, last_used_at DESC")
    fun observeSchemaUsage(): Flow<List<InputStatsSchemaEntity>>

    @Query("SELECT * FROM stats_keys ORDER BY day, key_id")
    fun observeKeyUsage(): Flow<List<InputStatsKeyEntity>>

    @Query("SELECT * FROM stats_code_daily ORDER BY day")
    fun observeCodeUsage(): Flow<List<InputStatsCodeEntity>>

    @Query("SELECT * FROM stats_speed_daily ORDER BY day")
    fun observeSpeedUsage(): Flow<List<InputStatsSpeedEntity>>

    @Query("SELECT * FROM stats_daily")
    suspend fun getAllDaily(): List<InputStatsDailyEntity>

    @Query("SELECT * FROM schema_usage")
    suspend fun getAllSchemas(): List<InputStatsSchemaEntity>

    @Query("SELECT * FROM stats_keys")
    suspend fun getAllKeys(): List<InputStatsKeyEntity>

    @Query("SELECT * FROM stats_code_daily")
    suspend fun getAllCodeUsage(): List<InputStatsCodeEntity>

    @Query("SELECT * FROM stats_speed_daily")
    suspend fun getAllSpeedUsage(): List<InputStatsSpeedEntity>

    @Query(
        """
        UPDATE stats_daily
        SET entry_count = entry_count + :entryCount,
            char_count = char_count + :charCount,
            active_ms = active_ms + :activeMs,
            timed_chars = timed_chars + :timedChars
        WHERE day = :day
          AND origin = :origin
          AND dimension = :dimension
          AND bucket = :bucket
        """,
    )
    suspend fun updateDaily(
        day: String,
        origin: String,
        dimension: String,
        bucket: Int,
        entryCount: Long,
        charCount: Long,
        activeMs: Long,
        timedChars: Long,
    ): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertDaily(entity: InputStatsDailyEntity): Long

    @Query(
        """
        UPDATE schema_usage
        SET schema_name = :schemaName,
            entry_count = entry_count + :entryCount,
            char_count = char_count + :charCount,
            last_used_at = MAX(last_used_at, :lastUsedAt)
        WHERE schema_id = :schemaId
        """,
    )
    suspend fun updateSchema(
        schemaId: String,
        schemaName: String,
        entryCount: Long,
        charCount: Long,
        lastUsedAt: Long,
    ): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSchema(entity: InputStatsSchemaEntity): Long

    @Query(
        """
        UPDATE stats_keys
        SET count = count + :count
        WHERE day = :day AND key_id = :keyId
        """,
    )
    suspend fun updateKey(
        day: String,
        keyId: String,
        count: Long,
    ): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertKey(entity: InputStatsKeyEntity): Long

    @Query(
        """
        UPDATE stats_code_daily
        SET coding_keys = coding_keys + :codingKeys,
            coding_chars = coding_chars + :codingChars
        WHERE day = :day
        """,
    )
    suspend fun updateCodeUsage(
        day: String,
        codingKeys: Long,
        codingChars: Long,
    ): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertCodeUsage(entity: InputStatsCodeEntity): Long

    @Query(
        """
        UPDATE stats_speed_daily
        SET peak_speed = MAX(peak_speed, :peakSpeed),
            key_presses = key_presses + :keyPresses,
            key_active_ms = key_active_ms + :keyActiveMs
        WHERE day = :day
        """,
    )
    suspend fun updateSpeedUsage(
        day: String,
        peakSpeed: Long,
        keyPresses: Long,
        keyActiveMs: Long,
    ): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSpeedUsage(entity: InputStatsSpeedEntity): Long

    @Query("DELETE FROM stats_daily")
    suspend fun deleteAllDaily()

    @Query("DELETE FROM schema_usage")
    suspend fun deleteAllSchemas()

    @Query("DELETE FROM stats_keys")
    suspend fun deleteAllKeys()

    @Query("DELETE FROM stats_code_daily")
    suspend fun deleteAllCodeUsage()

    @Query("DELETE FROM stats_speed_daily")
    suspend fun deleteAllSpeedUsage()
}
