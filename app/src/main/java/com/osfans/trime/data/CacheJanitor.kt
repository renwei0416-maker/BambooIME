/*
 * SPDX-FileCopyrightText: 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File

/**
 * 缓存目录里下载残留的清理器。
 *
 * 之前「更新 App / 下载模型」中途返回或主动停止时，半截文件会留在 cacheDir：sherpa 每次下载都用
 * 唯一文件名，取消一次就多一个半截 zip。各下载点现在会自己删（见 UpdateCenter/SherpaModelPack/
 * NnlmModelPack/WanxiangInstaller/CacheJanitor 的配套改动），这里兜底清历史遗留：
 * 启动时跑一次，只删 7 天前的 sherpa_* 半截 zip、*.tmp、*.part，不碰新下载和正在使用的文件。
 */
object CacheJanitor {
    private const val RETENTION_MS = 7L * 24 * 60 * 60 * 1000

    suspend fun purgeStale(context: Context) = withContext(Dispatchers.IO) {
        val cutoff = System.currentTimeMillis() - RETENTION_MS
        var removed = 0
        context.cacheDir.listFiles()?.forEach { f ->
            if (!f.isFile) return@forEach
            val isDownloadTemp = f.name.startsWith("sherpa_") ||
                f.name.endsWith(".tmp") ||
                f.name.endsWith(".part")
            if (isDownloadTemp && f.lastModified() < cutoff) {
                if (f.delete()) removed++
            }
        }
        if (removed > 0) {
            Timber.i("CacheJanitor: 清理了 %d 个下载残留", removed)
        }
    }
}
