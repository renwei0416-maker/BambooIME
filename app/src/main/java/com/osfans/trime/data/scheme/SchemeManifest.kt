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

/** 清单里的同步来源。 */
@Serializable
data class SchemeManifestSource(
    val type: String = "git",
    val host: String = "github.com",
    val repo: String = "",
    val branch: String = "",
    val root: String = "",
    val tag: String = "",
    val asset: String = "",
)

@Serializable
data class SchemeManifestFile(
    val size: Long = 0,
    val sha: String = "",
)

/**
 * 每个方案包目录根部的 `.bamboo-scheme.json`：只记录「同步事实」，
 * 供下次比对和「这个包从哪来」的展示，不记录 UI 状态。
 */
@Serializable
data class SchemeManifest(
    val version: Int = VERSION,
    val source: SchemeManifestSource = SchemeManifestSource(),
    val shaKind: String = ShaKind.GIT_BLOB_SHA1.id,
    val lastCommit: String = "",
    val updatedAt: String = "",
    val files: Map<String, SchemeManifestFile> = emptyMap(),
) {
    companion object {
        const val VERSION = 1
    }
}

object SchemeManifestStore {
    const val FILE_NAME = ".bamboo-scheme.json"

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
    }

    fun read(packageDir: File): SchemeManifest? {
        val file = File(packageDir, FILE_NAME)
        if (!file.isFile) return null
        return try {
            json.decodeFromString<SchemeManifest>(file.readText())
        } catch (e: Exception) {
            Timber.w(e, "读取方案清单失败：${file.absolutePath}")
            null
        }
    }

    /** 写入清单；先写临时文件再改名，避免断电留下半个 JSON。 */
    fun write(packageDir: File, manifest: SchemeManifest): Boolean {
        val file = File(packageDir, FILE_NAME)
        val temp = File(packageDir, "$FILE_NAME.tmp")
        return try {
            if (!packageDir.exists() && !packageDir.mkdirs()) return false
            temp.writeText(json.encodeToString(manifest))
            if (!temp.renameTo(file)) {
                temp.copyTo(file, overwrite = true)
                temp.delete()
            }
            true
        } catch (e: Exception) {
            Timber.w(e, "写入方案清单失败：${file.absolutePath}")
            temp.delete()
            false
        }
    }

    /** 由快照生成清单，[files] 传实际确认在位的路径（失败文件会被剔除）。 */
    fun build(
        source: SchemeManifestSource,
        snapshot: SchemeSnapshot,
        lastCommit: String = "",
        files: Set<String> = snapshot.entries.keys,
    ): SchemeManifest = SchemeManifest(
        source = source,
        shaKind = snapshot.shaKind.id,
        lastCommit = lastCommit,
        updatedAt = now(),
        files = snapshot.entries
            .filterKeys { it in files }
            .mapValues { (_, entry) -> SchemeManifestFile(entry.size, entry.sha) },
    )

    private fun now(): String {
        val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        format.timeZone = TimeZone.getTimeZone("UTC")
        return format.format(Date())
    }
}
