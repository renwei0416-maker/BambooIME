/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.scheme

import java.net.URLEncoder

/**
 * 方案源主机：决定 API 地址与 raw 下载地址。
 *
 * - GitHub：`api.github.com` + `raw.githubusercontent.com`
 * - Gitee：`gitee.com/api/v5` + `gitee.com/{owner}/{repo}/raw/{ref}/{path}`
 *
 * 两个主机的 git tree 返回结构一致（都是 git 对象树），所以快照/比对逻辑可以复用。
 */
enum class SchemeHost(
    val id: String,
    val displayName: String,
    val apiBase: String,
) {
    GITHUB("github.com", "GitHub", "https://api.github.com"),
    GITEE("gitee.com", "Gitee", "https://gitee.com/api/v5"),
    ;

    fun repoUrl(ownerRepo: String): String = "$apiBase/repos/$ownerRepo"

    fun branchesUrl(ownerRepo: String): String = "${repoUrl(ownerRepo)}/branches"

    fun treeUrl(ownerRepo: String, ref: String): String =
        "${repoUrl(ownerRepo)}/git/trees/${encodeSegment(ref)}?recursive=1"

    fun releasesUrl(ownerRepo: String, perPage: Int): String =
        "${repoUrl(ownerRepo)}/releases?per_page=$perPage"

    /** 固定版本的 raw 文件地址；[path] 允许带子目录，逐段编码。 */
    fun rawUrl(ownerRepo: String, ref: String, path: String): String {
        val encodedPath = path.split('/').filter { it.isNotEmpty() }.joinToString("/") { encodeSegment(it) }
        val encodedRef = encodeSegment(ref)
        return when (this) {
            GITHUB -> "https://raw.githubusercontent.com/$ownerRepo/$encodedRef/$encodedPath"
            GITEE -> "https://gitee.com/$ownerRepo/raw/$encodedRef/$encodedPath"
        }
    }

    /** 镜像前缀只能套在 GitHub 的绝对地址上；Gitee 不走镜像。 */
    val mirrorable: Boolean
        get() = this == GITHUB

    companion object {
        fun of(value: String?): SchemeHost {
            val text = value?.trim()?.lowercase().orEmpty()
            return values().firstOrNull { it.id == text || it.name.equals(text, ignoreCase = true) } ?: GITHUB
        }

        /** 从用户输入（URL 或 `owner/repo`）里识别主机，默认 GitHub。 */
        fun detect(input: String): SchemeHost {
            val text = input.lowercase()
            return when {
                text.contains("gitee.com") -> GITEE
                else -> GITHUB
            }
        }

        private fun encodeSegment(value: String): String =
            URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    }
}
