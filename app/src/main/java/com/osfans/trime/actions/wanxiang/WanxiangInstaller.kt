/*
 * SPDX-FileCopyrightText: 2025 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.actions.wanxiang

import com.osfans.trime.data.packaging.SchemaPackStore
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber

/**
 * 方案包下载 + 解包安装。
 *
 * 两条铁律：
 *  1. **整包覆盖**：官方各变体清单一致，换变体就是从 zip 里重写同名文件；
 *  2. **`custom/` 与 `*.custom.yaml` 一律不装** —— 那是官方给的示例/初始配置，
 *     真正的配置由 `WanxiangCustom` 写，装进来会互相打架。
 */
object WanxiangInstaller {

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(90, java.util.concurrent.TimeUnit.SECONDS)
            .writeTimeout(90, java.util.concurrent.TimeUnit.SECONDS)
            .callTimeout(0, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }

    /** 下载到 [cacheDir]，回调 (已下载, 总长)。总长未知时为 0。 */
    suspend fun download(
        url: String,
        dest: File,
        onProgress: (Long, Long) -> Unit,
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val resp = client.newCall(Request.Builder().url(url).build()).execute()
            if (!resp.isSuccessful) {
                Timber.w("wanxiang: HTTP ${resp.code} for $url")
                return@withContext false
            }
            // 对象存储走 chunked 时 body 的长度是 -1，但 header 里通常还有，
            // 拿不到就只能显示「已下载多少」，别显示假百分比。
            val total = resp.body?.contentLength()?.takeIf { it > 0 }
                ?: resp.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0 }
                ?: 0L
            dest.parentFile?.mkdirs()
            var done = 0L
            var lastNotify = 0L
            resp.body!!.byteStream().use { input ->
                FileOutputStream(dest).use { out ->
                    val buf = ByteArray(1 shl 16)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (done - lastNotify > 262144 || done == total) {
                            lastNotify = done
                            onProgress(done, total)
                        }
                    }
                }
            }
            if (done > 0 && done != lastNotify) onProgress(done, total)
            dest.length() > 0
        } catch (ce: CancellationException) {
            // 取消（返回/停止）：删掉半截文件并继续向上抛，让调用方知道是取消而不是失败
            dest.delete()
            throw ce
        } catch (e: Throwable) {
            dest.delete()
            Timber.w(e, "wanxiang: download failed")
            false
        }
    }

    /**
     * 把 zip 解到 [dir]（覆盖同名文件，跳过 `custom/`）。
     *
     * @return 写了多少个文件；0 表示失败。
     */
    suspend fun install(
        zip: File,
        dir: File,
        variantId: String,
        onProgress: (String) -> Unit = {},
    ): Int = withContext(Dispatchers.IO) {
        var count = 0
        runCatching {
            ZipInputStream(zip.inputStream().buffered()).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val name = entry.name.replace('\\', '/')
                    if (entry.isDirectory) continue
                    if (name.startsWith("custom/") || name.endsWith(".custom.yaml")) {
                        Timber.d("wanxiang: skip $name")
                        continue
                    }
                    if (name.contains("..")) continue
                    val out = File(dir, name)
                    out.parentFile?.mkdirs()
                    FileOutputStream(out).use { fos -> zis.copyTo(fos) }
                    count++
                    if (count % 8 == 0) onProgress(name)
                }
            }
            if (count > 0) {
                SchemaPackStore.writeManifest(
                    dir = dir,
                    pkgId = SchemaPackStore.PRO_ID,
                    stamp = SchemaPackStore.currentStamp(),
                    files = count,
                    variantId = variantId,
                )
            }
        }.onFailure { Timber.w(it, "wanxiang: unzip failed") }
        count
    }
}
