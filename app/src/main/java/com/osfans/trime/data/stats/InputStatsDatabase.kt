/*
 * SPDX-FileCopyrightText: 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.stats

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        InputStatsDailyEntity::class,
        InputStatsSchemaEntity::class,
        InputStatsKeyEntity::class,
        InputStatsCodeEntity::class,
        InputStatsSpeedEntity::class,
    ],
    version = 5,
)
abstract class InputStatsDatabase : RoomDatabase() {
    abstract fun inputStatsDao(): InputStatsDao

    companion object {
        private const val DATABASE_NAME = "input_stats.db"

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE stats_daily ADD COLUMN active_ms INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE stats_daily ADD COLUMN timed_chars INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `stats_keys` (
                        `day` TEXT NOT NULL,
                        `key_id` TEXT NOT NULL,
                        `count` INTEGER NOT NULL,
                        PRIMARY KEY(`day`, `key_id`)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `stats_code_daily` (
                        `day` TEXT NOT NULL,
                        `coding_keys` INTEGER NOT NULL,
                        `coding_chars` INTEGER NOT NULL,
                        PRIMARY KEY(`day`)
                    )
                    """.trimIndent(),
                )
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `stats_speed_daily` (
                        `day` TEXT NOT NULL,
                        `peak_speed` INTEGER NOT NULL,
                        `key_presses` INTEGER NOT NULL,
                        `key_active_ms` INTEGER NOT NULL,
                        PRIMARY KEY(`day`)
                    )
                    """.trimIndent(),
                )
            }
        }

        /**
         * 4.2.2 counted virtual coding keys but missed physical-key input, so old
         * code-length rows have an unusably low numerator. A historical row cannot
         * be split into physical/virtual keys, so reset only code-length usage once;
         * word/schema/key history is kept.
         */
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DELETE FROM stats_code_daily")
            }
        }

        @Volatile
        private var instance: InputStatsDatabase? = null

        fun get(context: Context): InputStatsDatabase = instance ?: synchronized(this) {
            instance ?: Room
                .databaseBuilder(context.applicationContext, InputStatsDatabase::class.java, DATABASE_NAME)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                .fallbackToDestructiveMigration(true)
                .build()
                .also { instance = it }
        }
    }
}
