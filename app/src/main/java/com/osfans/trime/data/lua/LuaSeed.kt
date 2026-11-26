package com.osfans.trime.data.lua

import android.content.Context
import com.osfans.trime.data.base.DataManager
import java.io.File
import timber.log.Timber

/**
 * 把内置的 lua 脚本铺到 librime-lua 会搜索的目录里。
 *
 * librime-lua 的 `package.path` 同时包含 `user_dir/lua/?.lua` 与
 * `shared_dir/lua/?.lua`（见 `librime-lua/src/modules.cc`），
 * 所以两处都放一份，切方案包（user_dir 变成 `<base>/<packageId>`）也不会丢。
 *
 * 只写自己这一个文件，不碰用户自建的 lua。
 *
 * 另外记录一份 [report]，让设置页能显示「设备上这份脚本多大、是否刚被覆盖」，
 * 用来区分「装错包」与「脚本没生效」。
 */
object LuaSeed {
    private const val ASSET = "lua/bamboo_nnlm.lua"
    private const val NAME = "bamboo_nnlm.lua"

    /** 设备上实际使用的那份（shared 目录，切包也命中）。 */
    fun installedFile(context: Context): File =
        File(runCatching { DataManager.sharedDataDir }.getOrNull() ?: context.filesDir, "lua/$NAME")

    /** APK 里这份脚本的字节数。 */
    fun expectedBytes(context: Context): Long =
        runCatching { context.assets.open(ASSET).use { it.readBytes().size.toLong() } }.getOrDefault(-1L)

    /** 上次 [ensure] 的结果，多行；空串表示还没跑过。 */
    @Volatile
    var report: String = ""
        private set

    fun ensure(context: Context) {
        val bytes = runCatching {
            context.assets.open(ASSET).use { it.readBytes() }
        }.getOrNull() ?: run {
            Timber.w("LuaSeed: asset %s 不存在", ASSET)
            report = "内置脚本缺失：$ASSET"
            return
        }
        val targets = listOfNotNull(
            runCatching { DataManager.userDataDir }.getOrNull(),
            runCatching { DataManager.sharedDataDir }.getOrNull(),
        )
        val lines = mutableListOf<String>()
        targets.distinct().forEach { base ->
            runCatching {
                val dir = File(base, "lua")
                if (!dir.isDirectory) dir.mkdirs()
                val file = File(dir, NAME)
                val same = file.isFile && file.length() == bytes.size.toLong() &&
                    file.readBytes().contentEquals(bytes)
                if (!same) {
                    file.writeBytes(bytes)
                    Timber.d("LuaSeed: 写入 %s (%d 字节)", file.absolutePath, bytes.size)
                } else {
                    Timber.d("LuaSeed: 已是同一份 %s (%d 字节)", file.absolutePath, bytes.size)
                }
                lines += (if (same) "未变 " else "写入 ") + file.absolutePath + " " + bytes.size + "B"
            }.onFailure {
                Timber.w(it, "LuaSeed: 写入失败 %s", base)
                lines += "失败 " + base + " " + (it.message ?: it.javaClass.simpleName)
            }
        }
        report = lines.joinToString("\n")
    }
}
