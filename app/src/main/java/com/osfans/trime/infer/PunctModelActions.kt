/*
 * SPDX-FileCopyrightText: 2026 BambooIME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.infer

import android.content.Context
import android.net.Uri

/**
 * 「标点模型」的唯一入口。
 *
 * 语音输入页和「自动标点」页都通过这里操作，指向同一份文件
 * （`filesDir/sherpa-models/punct_zh_en_int8`）—— 谁先下载，另一边立刻识别成
 * 「已安装」，不会各下一份。
 */
object PunctModelActions {
    private const val MB = 1024L * 1024L

    val spec: SherpaModelPack.Spec get() = SherpaModelPack.PUNCT_ZH_EN

    fun isInstalled(context: Context): Boolean = SherpaModelPack.isInstalled(context, spec.id)

    /** 已安装占用的字节数；未安装返回 0。 */
    fun installedBytes(context: Context): Long {
        val dir = SherpaModelPack.installedDir(context, spec.id) ?: return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    /** 设置页那一行摘要，语音页与自动标点页共用同一句文案。 */
    fun summary(context: Context): String {
        if (!isInstalled(context)) return "未安装 · 约 ${mb(spec.bytes)} MB"
        val used = installedBytes(context)
        return if (used > 0L) "已安装 · ${mb(used)} MB" else "已安装"
    }

    suspend fun download(
        context: Context,
        onProgress: (Float, String) -> Unit = { _, _ -> },
    ): Boolean = SherpaModelPack.downloadAndInstall(context, spec, onProgress)

    suspend fun importFrom(
        context: Context,
        uri: Uri,
        onProgress: (Float, String) -> Unit = { _, _ -> },
    ): Boolean = SherpaModelPack.installFromUri(context, spec, uri, onProgress)

    fun delete(context: Context): Boolean = SherpaModelPack.delete(context, spec.id)

    private fun mb(bytes: Long): Long = if (bytes <= 0L) 0L else (bytes + MB / 2) / MB
}
