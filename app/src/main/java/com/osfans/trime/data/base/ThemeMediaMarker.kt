/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.base

import timber.log.Timber
import java.io.File

/** 写入媒体扫描忽略标记，避免相册与音乐类应用展示用户主题素材。 */
internal object ThemeMediaMarker {
    private const val FILE_NAME = ".nomedia"

    /** 确保目录和空的 `.nomedia` 存在；已有标记不会被覆盖。 */
    fun ensure(directory: File): File {
        directory.mkdirs()
        runCatching { File(directory, FILE_NAME).createNewFile() }
            .onFailure { Timber.w(it, "ThemeMediaMarker: failed to create %s in %s", FILE_NAME, directory.absolutePath) }
        return directory
    }
}
