/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.scheme

import android.content.Context
import com.osfans.trime.data.base.DataManager
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.File

/** 内置清单里的一项，字段含义见 `docs/scheme-sync-design.md` §7。 */
@Serializable
data class SchemeCatalogEntry(
    val id: String,
    val name: String = "",
    val host: String = SchemeCatalogEntry.HOST,
    val repo: String = "",
    val branch: String = "",
    val type: String = "git",
    val root: String = "",
    val exclude: List<String> = emptyList(),
    val synthesizeDefault: Boolean = false,
    val schemaList: List<String> = emptyList(),
    val release: String = "auto",
    val estSize: Long = 0,
    val note: String = "",
) {
    val isRelease: Boolean
        get() = type == "release"

    fun hostEnum(): SchemeHost = SchemeHost.of(host)

    fun filter(): SchemeFilter = SchemeFilter(exclude)

    fun gitSource(): SchemeSource.GitRepo =
        SchemeSource.GitRepo(host = host, repo = repo, branch = branch, root = root)

    fun packageDir(): File = File(DataManager.userDataBaseDir, id)

    companion object {
        const val HOST = "github.com"
    }
}

/**
 * 方案清单：APK assets 里的兜底清单 + 可远程刷新的本地缓存。
 *
 * 远程刷新只做「下载并校验 JSON 后写缓存」，本轮不自动联网，入口在方案库页面。
 */
object SchemeCatalog {
    const val ASSET_NAME = "scheme-catalog.json"

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    @Serializable
    private data class CatalogFile(
        val version: Int = 1,
        val updatedAt: String = "",
        val schemes: List<SchemeCatalogEntry> = emptyList(),
    )

    fun parse(text: String): List<SchemeCatalogEntry> =
        json.decodeFromString<CatalogFile>(text).schemes

    fun bundled(context: Context): List<SchemeCatalogEntry> = runCatching {
        context.assets.open(ASSET_NAME).bufferedReader().use { parse(it.readText()) }
    }.getOrElse {
        Timber.e(it, "读取内置方案清单失败")
        emptyList()
    }

    fun cacheFile(): File = File(DataManager.userDataBaseDir, ".cache/$ASSET_NAME")

    fun cached(context: Context): List<SchemeCatalogEntry>? {
        val file = cacheFile()
        if (!file.isFile) return null
        return runCatching { parse(file.readText()) }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    /** 缓存优先，缺省回落到 APK 内置清单。 */
    fun load(context: Context): List<SchemeCatalogEntry> =
        cached(context) ?: bundled(context)

    /** 校验并写入缓存；解析失败或条目为空时不写。 */
    fun saveCache(text: String): Boolean {
        val entries = runCatching { parse(text) }.getOrNull() ?: return false
        if (entries.isEmpty()) return false
        val file = cacheFile()
        val temp = File(file.parentFile, "${file.name}.tmp")
        return try {
            file.parentFile?.mkdirs()
            temp.writeText(text)
            if (!temp.renameTo(file)) {
                temp.copyTo(file, overwrite = true)
                temp.delete()
            }
            true
        } catch (e: Exception) {
            Timber.w(e, "写入方案清单缓存失败")
            temp.delete()
            false
        }
    }
}
