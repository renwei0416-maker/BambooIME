/*
 * SPDX-FileCopyrightText: 2026 BambooIME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.osfans.trime.BuildConfig
import com.osfans.trime.data.base.DataManager
import com.osfans.trime.data.theme.ThemeManager
import com.osfans.trime.util.Const
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipInputStream

@Serializable
data class UpdateAsset(
    val name: String = "",
    val size: Long = 0L,
    val sha256: String = "",
    val urls: List<String> = emptyList(),
)

@Serializable
data class UpdateManifest(
    val versionName: String = "",
    val versionCode: Int = 0,
    val publishedAt: String = "",
    val notes: String = "",
    val apk: UpdateAsset? = null,
    val themes: UpdateAsset? = null,
)

/**
 * 检查/下载/安装更新。
 *
 * 设计约束（见 repo\docs\version.json 的字段说明）：
 * - 清单是纯静态 json，主源用 CNB 固定 release「update-manifest」里的 version.json，每次发版覆盖同名资产；
 * - 备源用 GitHub release 的 latest/download/version.json，第三路退回仓库 raw；
 * - 普通用户不需要 token（release 资产与 raw 都是公开直链）；
 * - 只能拉起系统安装器，不做静默安装；
 * - 主题包必须是 zip（app 内只有 ZipInputStream）。
 */
object UpdateCenter {
    /** 主源：GitHub 最新 release 里的 version.json 资产（地址稳定，每次发版覆盖上传） */
    private const val CNB_RELEASE_RAW =
        "https://cnb.cool/renwei.co/BambooIME/-/releases/download/update-manifest/version.json"

    private const val GH_RELEASE_RAW =
        "https://github.com/renwei0416-maker/BambooIME/releases/latest/download/version.json"
    /** 备源：GitHub main 分支 docs/version.json */
    private const val GH_RAW =
        "https://raw.githubusercontent.com/renwei0416-maker/BambooIME/main/docs/version.json"

    const val SOURCE_AUTO = 0
    const val SOURCE_CNB = 1
    const val SOURCE_GITHUB = 2

    private const val PREF = "bamboo_update"
    private const val KEY_AUTO = "auto_check"
    private const val KEY_LAST = "last_check_ms"
    private const val KEY_IGNORE = "ignored_version_code"
    private const val KEY_SOURCE = "source"

    /** 最近一次（静默或主动）检查到「有更新」的清单，供设置首页放绿点。 */
    private const val KEY_PENDING = "pending_manifest"
    private const val KEY_PENDING_AT = "pending_manifest_at_ms"
    private const val PENDING_TTL_MS = 24 * 60 * 60 * 1000L

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val client by lazy {
        OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private fun sp(context: Context) = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun isAutoCheck(context: Context): Boolean = sp(context).getBoolean(KEY_AUTO, true)

    fun setAutoCheck(context: Context, value: Boolean) {
        sp(context).edit().putBoolean(KEY_AUTO, value).apply()
    }

    fun source(context: Context): Int = sp(context).getInt(KEY_SOURCE, SOURCE_AUTO)

    fun setSource(context: Context, value: Int) {
        sp(context).edit().putInt(KEY_SOURCE, value).apply()
    }

    fun ignoredVersionCode(context: Context): Int = sp(context).getInt(KEY_IGNORE, 0)

    fun ignore(context: Context, versionCode: Int) {
        sp(context).edit().putInt(KEY_IGNORE, versionCode).apply()
    }

    fun currentVersionCode(): Int = BuildConfig.VERSION_CODE

    fun currentVersionName(): String = Const.VERSION_NAME

    /** 有更新且没被忽略。 */
    fun hasUpdate(context: Context, manifest: UpdateManifest): Boolean {
        if (manifest.versionCode > 0) {
            return manifest.versionCode > currentVersionCode() &&
                manifest.versionCode != ignoredVersionCode(context)
        }
        // 清单没写 versionCode 时退化为版本名字符串比较
        val latest = manifest.versionName.trim()
        return latest.isNotEmpty() && latest != currentVersionName().trim()
    }

    private fun urls(context: Context, cnb: String, github: String, fallback: String = ""): List<String> = when (source(context)) {
        SOURCE_CNB -> listOf(cnb)
        SOURCE_GITHUB -> listOf(github)
        else -> listOf(cnb, github)
    }

    private fun manifestUrls(context: Context) = urls(context, CNB_RELEASE_RAW, GH_RELEASE_RAW, GH_RAW)

    suspend fun fetchManifest(context: Context): Result<UpdateManifest> = withContext(Dispatchers.IO) {
        val errors = StringBuilder()
        for (url in manifestUrls(context)) {
            val result = runCatching {
                val request = Request.Builder().url(url).header("Accept", "application/json").build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) error("HTTP ${response.code}")
                    val body = response.body?.string().orEmpty()
                    if (body.isBlank()) error("空响应")
                    json.decodeFromString<UpdateManifest>(body)
                }
            }
            result.onSuccess {
                sp(context).edit().putLong(KEY_LAST, System.currentTimeMillis()).apply()
                return@withContext Result.success(it)
            }.onFailure {
                errors.append(url.substringBefore("/-/").substringBefore("/main")).append(": ")
                    .append(it.message).append('\n')
            }
        }
        Result.failure(IllegalStateException(errors.toString().trim().ifEmpty { "没有可用的更新源" }))
    }

    /** 启动时静默检查：返回带更新的清单，没有则 null。 */
    suspend fun silentCheck(context: Context): UpdateManifest? {
        if (!isAutoCheck(context)) return null
        val manifest = fetchManifest(context).getOrNull() ?: return null
        val update = manifest.takeIf { hasUpdate(context, it) }
        rememberPending(context, update)
        return update
    }

    /** 上次检查到、且仍未被忽略/未被覆盖的更新清单；超过 TTL 视为过期。 */
    fun cachedUpdate(context: Context): UpdateManifest? {
        val raw = sp(context).getString(KEY_PENDING, null) ?: return null
        val at = sp(context).getLong(KEY_PENDING_AT, 0L)
        if (at <= 0L || System.currentTimeMillis() - at > PENDING_TTL_MS) return null
        val manifest = runCatching { json.decodeFromString(UpdateManifest.serializer(), raw) }.getOrNull() ?: return null
        return manifest.takeIf { hasUpdate(context, it) }
    }

    /**
     * 设置首页用：读缓存并顺带做一次限频刷新。
     *
     * 6 小时内查过就直接回缓存，避免每次进设置页都联网；返回 null 表示没有可见更新。
     */
    suspend fun refreshUpdateCache(
        context: Context,
        minIntervalMs: Long = 6 * 60 * 60 * 1000L,
    ): UpdateManifest? {
        val last = sp(context).getLong(KEY_LAST, 0L)
        if (last > 0L && System.currentTimeMillis() - last < minIntervalMs) return cachedUpdate(context)
        val manifest = fetchManifest(context).getOrNull() ?: return cachedUpdate(context)
        val update = manifest.takeIf { hasUpdate(context, it) }
        rememberPending(context, update)
        return update
    }

    private fun rememberPending(
        context: Context,
        manifest: UpdateManifest?,
    ) {
        sp(context).edit()
            .putString(KEY_PENDING, manifest?.let { json.encodeToString(UpdateManifest.serializer(), it) })
            .putLong(KEY_PENDING_AT, System.currentTimeMillis())
            .apply()
    }

    suspend fun download(
        context: Context,
        asset: UpdateAsset,
        targetName: String,
        onProgress: (Int) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        var lastError: Throwable? = null
        for (url in asset.urls.ifEmpty { urls(context, "", "") }) {
            if (url.isBlank()) continue
            // 先写 .part，校验通过再改名：取消/失败时删掉半截文件，不在缓存里留坏包
            val target = File(context.cacheDir, targetName)
            val part = File(target.parentFile, "${target.name}.part")
            var lastPercent = -1
            try {
                val request = Request.Builder().url(url).build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) error("HTTP ${response.code}")
                    val body = response.body ?: error("空响应")
                    val total = body.contentLength().takeIf { it > 0 } ?: asset.size
                    body.byteStream().use { input ->
                        part.outputStream().use { output ->
                            val buffer = ByteArray(256 * 1024)
                            var copied = 0L
                            while (true) {
                                val n = input.read(buffer)
                                if (n <= 0) break
                                output.write(buffer, 0, n)
                                copied += n
                                if (total > 0) {
                                    val percent = ((copied * 100) / total).toInt().coerceIn(0, 100)
                                    // 只在百分比变化时回到主线程通知，避免 RecyclerView 在 IO 线程被通知、界面不刷新
                                    if (percent != lastPercent) {
                                        lastPercent = percent
                                        withContext(Dispatchers.Main.immediate) { onProgress(percent) }
                                    }
                                }
                            }
                        }
                    }
                }
                if (asset.size > 0 && part.length() != asset.size) {
                    error("大小不符：${part.length()} != ${asset.size}")
                }
                if (asset.sha256.isNotBlank()) {
                    val actual = sha256(part)
                    if (!actual.equals(asset.sha256, ignoreCase = true)) {
                        error("sha256 不符：$actual")
                    }
                }
                if (target.exists()) target.delete()
                if (!part.renameTo(target)) {
                    part.copyTo(target, overwrite = true)
                    part.delete()
                }
                Timber.i("Update: downloaded %s -> %s", url, target.absolutePath)
                return@withContext target
            } catch (ce: CancellationException) {
                part.delete()
                throw ce
            } catch (t: Throwable) {
                part.delete()
                Timber.w(t, "Update: download failed from %s", url)
                lastError = t
            }
        }
        throw lastError ?: IllegalStateException("下载失败")
    }

    fun installApk(context: Context, apk: File) {
        val authority = "${context.packageName}.fileprovider"
        val uri: Uri = FileProvider.getUriForFile(context, authority, apk)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    /** 解 zip 到用户主题目录；返回解出的文件数。 */
    suspend fun installThemes(
        context: Context,
        zip: File,
        onProgress: (Int) -> Unit,
    ): Int = withContext(Dispatchers.IO) {
        val root = DataManager.userThemesDir
        root.mkdirs()
        val totalEntries = runCatching {
            ZipInputStream(zip.inputStream()).use { input ->
                var count = 0
                while (true) {
                    val entry = input.nextEntry ?: break
                    if (!entry.isDirectory) count++
                }
                count
            }
        }.getOrDefault(0)
        var written = 0
        var lastPercent = -1
        ZipInputStream(zip.inputStream()).use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                val entry = input.nextEntry ?: break
                if (entry.isDirectory) continue
                var name = entry.name.replace('\\', '/')
                // 主题包可能是 themes/xxx.lua 这种带前缀的，剥掉顶层 themes/
                if (name.startsWith("themes/")) name = name.removePrefix("themes/")
                if (name.isBlank() || name.contains("..")) continue
                val target = File(root, name)
                target.parentFile?.mkdirs()
                target.outputStream().use { output ->
                    while (true) {
                        val n = input.read(buffer)
                        if (n <= 0) break
                        output.write(buffer, 0, n)
                    }
                }
                written++
                if (totalEntries > 0) {
                    val percent = ((written * 100) / totalEntries).coerceIn(0, 100)
                    if (percent != lastPercent) {
                        lastPercent = percent
                        withContext(Dispatchers.Main.immediate) { onProgress(percent) }
                    }
                }
            }
        }
        // 重新加载当前主题，让新文件立刻生效
        val currentId = runCatching { ThemeManager.prefs.selectedTheme.getValue() }.getOrNull()
        if (!currentId.isNullOrBlank()) {
            runCatching { ThemeManager.selectTheme(currentId, forceReload = true) }
        }
        Timber.i("Update: themes installed, %d files", written)
        written
    }

    fun themeZipName(manifest: UpdateManifest): String =
        manifest.themes?.name?.takeIf { it.isNotBlank() } ?: "themes-${manifest.versionName}.zip"

    fun apkFileName(manifest: UpdateManifest): String =
        manifest.apk?.name?.takeIf { it.isNotBlank() } ?: "bamboo-${manifest.versionName}.apk"

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n <= 0) break
                digest.update(buffer, 0, n)
            }
        }
        val bytes = digest.digest()
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) sb.append("%02x".format(b))
        return sb.toString()
    }
}
