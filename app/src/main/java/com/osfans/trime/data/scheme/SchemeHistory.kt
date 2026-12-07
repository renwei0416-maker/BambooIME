/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.scheme

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * 一次同步的历史记录，写在方案目录根部的 `.bamboo-history.json` 里。
 *
 * 记录「从哪拉、拉了哪些、用了哪种覆盖方式、有没有失败」，供工具页展示，
 * 不参与同步比对（比对只认 [SchemeManifest]）。
 */
@Serializable
data class SchemeHistoryRecord(
    val time: String = "",
    val host: String = "github.com",
    val repo: String = "",
    val branch: String = "",
    val root: String = "",
    val tag: String = "",
    val asset: String = "",
    val commit: String = "",
    val mode: String = "",
    val disposition: String = "",
    val written: Int = 0,
    val added: Int = 0,
    val modified: Int = 0,
    val deleted: Int = 0,
    val bytes: Long = 0,
    val failures: Int = 0,
    val backupName: String = "",
) {
    /** 例：`rime-frost@master · 12-07 10:20`。 */
    val label: String
        get() {
            val repoPart = if (repo.isNotEmpty()) repo.substringAfter('/') else "未知"
            val ref = tag.ifEmpty { branch.ifEmpty { commit.take(7) } }
            return "$repoPart@$ref"
        }
}

object SchemeHistoryStore {
    const val FILE_NAME = ".bamboo-history.json"

    /** 最多保留的条数，超出时丢弃最旧的。 */
    const val MAX_RECORDS = 30

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
    }

    fun read(packageDir: File): List<SchemeHistoryRecord> {
        val file = File(packageDir, FILE_NAME)
        if (!file.isFile) return emptyList()
        return try {
            json.decodeFromString<List<SchemeHistoryRecord>>(file.readText())
        } catch (e: Exception) {
            Timber.w(e, "读取同步历史失败：${file.absolutePath}")
            emptyList()
        }
    }

    /** 追加一条记录（最新的在最前），超过上限时截断。 */
    fun append(packageDir: File, record: SchemeHistoryRecord): Boolean {
        val records = ArrayList(read(packageDir))
        records.add(0, record)
        while (records.size > MAX_RECORDS) records.removeAt(records.lastIndex)
        return write(packageDir, records)
    }

    fun clear(packageDir: File) {
        File(packageDir, FILE_NAME).delete()
    }

    fun write(packageDir: File, records: List<SchemeHistoryRecord>): Boolean {
        val file = File(packageDir, FILE_NAME)
        val temp = File(packageDir, "$FILE_NAME.tmp")
        return try {
            if (!packageDir.exists() && !packageDir.mkdirs()) return false
            temp.writeText(json.encodeToString(records))
            if (!temp.renameTo(file)) {
                temp.copyTo(file, overwrite = true)
                temp.delete()
            }
            true
        } catch (e: Exception) {
            Timber.w(e, "写入同步历史失败：${file.absolutePath}")
            temp.delete()
            false
        }
    }

    /** 生成一条带当前时间的记录。 */
    fun newRecord(): SchemeHistoryRecord = SchemeHistoryRecord(time = now())

    private fun now(): String {
        val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        format.timeZone = TimeZone.getTimeZone("UTC")
        return format.format(Date())
    }
}
