/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.scheme

import android.content.SharedPreferences
import androidx.core.content.edit
import com.osfans.trime.util.appContext

/**
 * GitHub 下载镜像（加速前缀）。
 *
 * 镜像站点把原始 URL 拼在路径后面，例如
 * `https://ghfast.top/https://raw.githubusercontent.com/owner/repo/main/a.yaml`。
 * 下载时先试镜像、失败再回退原始地址；Gitee 不走镜像。
 */
object SchemeMirror {
    private const val PREFS = "scheme_library"
    private const val KEY_ENABLED = "mirror_enabled"

    /** 顺序即尝试顺序，排在前面的优先。 */
    val DEFAULT_PREFIXES = listOf(
        "https://ghfast.top/",
        "https://gh-proxy.com/",
    )

    /** 需要套镜像的候选地址：开启时 = 各镜像 + 原始地址，关闭时 = 原始地址。 */
    fun candidates(url: String, enabled: Boolean, prefixes: List<String> = DEFAULT_PREFIXES): List<String> {
        val plain = url.trim()
        if (plain.isEmpty()) return emptyList()
        if (!enabled) return listOf(plain)
        val mirrored = prefixes.map { it.trim() + plain }.filter { it != plain }
        return (mirrored + plain).distinct()
    }

    fun isEnabled(): Boolean = prefs().getBoolean(KEY_ENABLED, true)

    fun setEnabled(enabled: Boolean) {
        prefs().edit { putBoolean(KEY_ENABLED, enabled) }
    }

    private fun prefs(): SharedPreferences = appContext.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
}
