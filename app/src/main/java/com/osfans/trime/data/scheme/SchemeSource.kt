/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.scheme

/** 远端数据源：只负责产出「远端快照」，不关心本地状态。 */
sealed class SchemeSource {
    abstract val host: String
    abstract val repo: String

    /** GitHub/Gitee 仓库：按 tree API 取文件列表，按 raw 地址逐个下载。 */
    data class GitRepo(
        override val host: String = "github.com",
        override val repo: String,
        val branch: String,
        val root: String = "",
    ) : SchemeSource()

    /** Release 资产：下载 zip，解压后找方案根。 */
    data class ReleaseAsset(
        override val host: String = "github.com",
        override val repo: String,
        val tag: String,
        val assetName: String,
        val downloadUrl: String = "",
    ) : SchemeSource()

    fun toManifestSource(): SchemeManifestSource = when (this) {
        is GitRepo -> SchemeManifestSource(
            type = "git",
            host = host,
            repo = repo,
            branch = branch,
            root = root,
        )
        is ReleaseAsset -> SchemeManifestSource(
            type = "release",
            host = host,
            repo = repo,
            tag = tag,
            asset = assetName,
        )
    }
}
