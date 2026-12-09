/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.scheme

import android.content.Context
import com.osfans.trime.data.base.DataManager
import com.osfans.trime.data.packaging.SchemaPackageManager
import com.osfans.trime.data.scheme.net.SchemeHostClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.File

/**
 * 首页「方案状态」用的四种结论。
 *
 * 判定只依赖一份事实：包目录里的 `.bamboo-scheme.json`（[SchemeManifest]）。
 * 有它 = 这个包是方案工具拉下来的；没有 = 内置、手动解压或万象直装，无法检测。
 */
sealed class SchemeUpdateStatus {
    /** 没有同步清单：不是方案工具拉的，谈不上「更新」。 */
    object NoManifest : SchemeUpdateStatus()

    /** 远端确实有新的文件或改动。 */
    object HasUpdate : SchemeUpdateStatus()

    /** 远端与上次同步一致。 */
    object UpToDate : SchemeUpdateStatus()

    /** 清单里没有这个包、发布型方案、联网失败等：保持「待检查」。 */
    object Unknown : SchemeUpdateStatus()
}

object SchemeUpdateChecker {
    private const val TTL_MS = 6 * 60 * 60 * 1000L
    private const val CACHE_DIR = ".cache"

    private val json =
        Json {
            ignoreUnknownKeys = true
            prettyPrint = true
        }

    @Serializable
    private data class Cache(
        val checkedAt: Long = 0,
        val repo: String = "",
        val hasUpdate: Boolean = false,
    )

    private fun cacheFile(pkgId: String): File =
        File(File(DataManager.userDataBaseDir, CACHE_DIR), "scheme-update-$pkgId.json")

    private fun readCache(pkgId: String): Cache? {
        val file = cacheFile(pkgId)
        if (!file.isFile) return null
        return runCatching { json.decodeFromString<Cache>(file.readText()) }.getOrNull()
    }

    /** 6 小时内查过就直接用，避免每次进设置页都联网。 */
    fun cached(): SchemeUpdateStatus? {
        val pkg = runCatching { SchemaPackageManager.getActivePackage() }.getOrNull() ?: return null
        val dir = File(DataManager.userDataBaseDir, pkg.id)
        val manifest = SchemeManifestStore.read(dir) ?: return null
        val cache = readCache(pkg.id) ?: return null
        if (cache.repo != manifest.source.repo) return null
        if (System.currentTimeMillis() - cache.checkedAt > TTL_MS) return null
        return if (cache.hasUpdate) SchemeUpdateStatus.HasUpdate else SchemeUpdateStatus.UpToDate
    }

    suspend fun check(context: Context): SchemeUpdateStatus =
        withContext(Dispatchers.IO) {
            val pkg = runCatching { SchemaPackageManager.getActivePackage() }.getOrNull() ?: return@withContext SchemeUpdateStatus.Unknown
            val dir = File(DataManager.userDataBaseDir, pkg.id)
            val manifest = SchemeManifestStore.read(dir) ?: return@withContext SchemeUpdateStatus.NoManifest
            val entry = SchemeCatalog.load(context).firstOrNull { it.id == pkg.id } ?: return@withContext SchemeUpdateStatus.Unknown
            // Release 型（zip 资产）没有 tree 可比，交给包管理页自己判断。
            if (entry.isRelease) return@withContext SchemeUpdateStatus.Unknown
            val remote =
                runCatching {
                    SchemeHostClient().fetchTree(entry.repo, entry.branch, entry.root, entry.filter(), entry.hostEnum())
                }.onFailure { Timber.w(it, "scheme update check: fetch tree failed") }
                    .getOrNull() ?: return@withContext SchemeUpdateStatus.Unknown
            val hasUpdate =
                remote.snapshot.entries.any { (path, entryFile) ->
                    val old = manifest.files[path]
                    old == null || old.sha != entryFile.sha || (old.size > 0 && entryFile.size > 0 && old.size != entryFile.size)
                }
            writeCache(pkg.id, Cache(System.currentTimeMillis(), manifest.source.repo, hasUpdate))
            if (hasUpdate) SchemeUpdateStatus.HasUpdate else SchemeUpdateStatus.UpToDate
        }

    private fun writeCache(
        pkgId: String,
        cache: Cache,
    ) {
        runCatching {
            val file = cacheFile(pkgId)
            file.parentFile?.mkdirs()
            file.writeText(json.encodeToString(cache))
        }.onFailure { Timber.w(it, "scheme update check: write cache failed") }
    }
}
