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
 * 有同步清单 = 这个包是方案工具拉下来的；没有 = 内置、手动解压或万象直装，无法检测。
 *
 * 判定口径与「检查更新」的 diff 弹窗保持一致：拿远端快照和**本地实际文件**按同一套
 * 摘要算法重算后比对，而不是拿清单里记的 sha 去比。这样弹窗显示「新增 0 / 修改 0」
 * 时，状态也不会再说「有新版本」。
 */
sealed class SchemeUpdateStatus {
    /** 没有同步清单：不是方案工具拉的，谈不上「更新」。 */
    object NoManifest : SchemeUpdateStatus()

    /** 远端确实有新的文件或改动。 */
    object HasUpdate : SchemeUpdateStatus()

    /** 远端与上次同步一致。 */
    object UpToDate : SchemeUpdateStatus()

    /** 清单里没有这个包、联网失败等：保持「待检查」。 */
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

    /** 刚同步完就清缓存，首页和方案工具的徽标立刻按新内容判定，不再显示旧的「有新版本」。 */
    fun invalidate() {
        val pkg = runCatching { SchemaPackageManager.getActivePackage() }.getOrNull() ?: return
        cacheFile(pkg.id).delete()
    }

    suspend fun check(context: Context): SchemeUpdateStatus =
        withContext(Dispatchers.IO) {
            val pkg = runCatching { SchemaPackageManager.getActivePackage() }.getOrNull() ?: return@withContext SchemeUpdateStatus.Unknown
            val dir = File(DataManager.userDataBaseDir, pkg.id)
            val manifest = SchemeManifestStore.read(dir) ?: return@withContext SchemeUpdateStatus.NoManifest
            val entry = SchemeCatalog.load(context).firstOrNull { it.id == pkg.id } ?: return@withContext SchemeUpdateStatus.Unknown
            val client = SchemeHostClient()
            // 发布型（含通过 Release 包装的 git 条目）没有可按文件比对的 tree，按最新 release tag 判定。
            val hasUpdate =
                if (entry.isRelease || manifest.source.type == "release") {
                    checkRelease(client, entry, manifest)
                } else {
                    checkTree(client, entry, dir)
                } ?: return@withContext SchemeUpdateStatus.Unknown
            writeCache(pkg.id, Cache(System.currentTimeMillis(), manifest.source.repo, hasUpdate))
            if (hasUpdate) SchemeUpdateStatus.HasUpdate else SchemeUpdateStatus.UpToDate
        }

    /** 远端 tree 与本地实际文件比对；与「检查更新」弹窗完全同一套算法。 */
    private suspend fun checkTree(
        client: SchemeHostClient,
        entry: SchemeCatalogEntry,
        dir: File,
    ): Boolean? {
        val remote =
            runCatching {
                client.fetchTree(entry.repo, entry.branch, entry.root, entry.filter(), entry.hostEnum())
            }.onFailure { Timber.w(it, "scheme update check: fetch tree failed") }
                .getOrNull() ?: return null
        val local = if (dir.isDirectory) {
            runCatching {
                SchemeSnapshot.fromDirectory(dir, remote.snapshot.shaKind, entry.filter())
            }.onFailure { Timber.w(it, "scheme update check: snapshot local failed") }
                .getOrNull()
        } else {
            null
        }
        val plan = SchemeSyncPlanner.plan(remote.snapshot, local)
        return plan.added.isNotEmpty() || plan.modified.isNotEmpty()
    }

    /** 最新 release tag 与清单里记录的 tag 不同即视为有更新；没记录过 tag 时保持「待检查」。 */
    private suspend fun checkRelease(
        client: SchemeHostClient,
        entry: SchemeCatalogEntry,
        manifest: SchemeManifest,
    ): Boolean? {
        val currentTag = manifest.source.tag
        if (currentTag.isEmpty()) return null
        val latest =
            runCatching { client.listReleases(entry.repo, perPage = 1, host = entry.hostEnum()).firstOrNull() }
                .onFailure { Timber.w(it, "scheme update check: list releases failed") }
                .getOrNull() ?: return null
        return latest.tag != currentTag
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
