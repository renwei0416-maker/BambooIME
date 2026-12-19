// SPDX-FileCopyrightText: 2015 - 2024 Rime community
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.data.base

import android.content.res.AssetManager
import android.os.Build
import android.os.Environment
import com.osfans.trime.BuildConfig
import com.osfans.trime.data.packaging.CustomWriteLock
import com.osfans.trime.data.packaging.SchemaPackageManager
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.util.FileUtils
import com.osfans.trime.util.ResourceUtils
import com.osfans.trime.util.appContext
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.File
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

object DataManager {

    private const val DEFAULT_CUSTOM_FILE_NAME = "default.custom.yaml"

    private const val DATA_CHECKSUMS_NAME = "checksums.json"

    /** 内置共享 Rime 资源（default.yaml、symbols.yaml、opencc/ 等）在 assets 里的目录。 */
    private const val SHARED_ASSET_DIR = "rime-shared"

    private const val SCHEMA_LIST_CUSTOM_PATCH = """
      patch:
        schema_list: []
    """

    private val lock = ReentrantLock()

    private val json by lazy { Json }

    private fun deserializeDataChecksums(raw: String): DataChecksums = json.decodeFromString<DataChecksums>(raw)

    // If Android version supports direct boot, we put the hierarchy in device encrypted storage
    // instead of credential encrypted storage so that data can be accessed before user unlock
    private val dataDir: File =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            Timber.d("Using device protected storage")
            appContext.createDeviceProtectedStorageContext().dataDir
        } else {
            File(appContext.applicationInfo.dataDir)
        }

    private fun AssetManager.dataChecksums(): DataChecksums = open(DATA_CHECKSUMS_NAME)
        .bufferedReader()
        .use { it.readText() }
        .let { deserializeDataChecksums(it) }

    private val prefs by lazy { AppPrefs.defaultInstance() }

    val defaultDataDir = File(Environment.getExternalStorageDirectory(), "Documents/BambooIME${if (BuildConfig.DEBUG) "Debug" else ""}")

    /** App 私有存储里的数据目录（内部模式）；debug 与正式包各用一份。 */
    val internalDataDir = File(appContext.filesDir, "BambooIME${if (BuildConfig.DEBUG) "Debug" else ""}")

    /** 当前数据目录是否在 App 私有存储（内部模式）。
     *
     * 注意 `/data/data/…` 与 `/data/user/0/…` 是同一目录的两种写法（软链接），
     * 必须按 canonical 路径比较，否则迁移后会被误判成外部模式。
     */
    val isInternalMode: Boolean
        get() {
            val path = canonicalPath(userDataBaseDir)
            val root = canonicalPath(internalDataDir)
            return path == root || path.startsWith(root + File.separator)
        }

    /** 外部模式下记住的路径（未自定义过即默认 Documents/BambooIME）。
     *
     * 旧版本可能把内部路径误写进这个 pref，此时回落到默认外部目录，避免「外部位置」
     * 显示成内部目录。
     */
    val externalTargetDir: File
        get() {
            val raw = prefs.profile.userDataExternalDir.getValue().takeIf { it.isNotBlank() }
            val candidate = raw?.let(::File) ?: return defaultDataDir
            val internal = canonicalPath(internalDataDir)
            val path = canonicalPath(candidate)
            return if (path == internal || path.startsWith(internal + File.separator)) defaultDataDir else candidate
        }

    private fun canonicalPath(file: File): String =
        runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)

    internal val externalFilesDir: File
        get() = appContext.getExternalFilesDir(null)!!

    val themesDir = File(externalFilesDir, "themes").also { it.mkdirs() }

    val userThemesDir get() = File(userDataBaseDir, "themes").also { it.mkdirs() }

    val sharedDataDir
        get() = File(userDataBaseDir, "shared").also { it.mkdirs() }

    val voiceDataDir = File(externalFilesDir, "voice").also { it.mkdirs() }

    val userDataBaseDir
        get() =
            (prefs.profile.userDataDir.getValue().takeIf { it.isNotBlank() }?.let(::File) ?: defaultDataDir)
                .also { it.mkdirs() }

    val userDataDir: File
        get() {
            val pkgId = SchemaPackageManager.activePackageId
            if (pkgId.isEmpty()) return sharedDataDir
            return File(userDataBaseDir, pkgId).also { it.mkdirs() }
        }

    val prebuiltDataDir get() = File(sharedDataDir, "build")
    val stagingDir get() = File(userDataDir, "build")

    fun sync() = lock.withLock {
        Timber.d("DataManager.sync() called")

        val oldChecksumsFile = File(dataDir, DATA_CHECKSUMS_NAME)
        val oldChecksums =
            oldChecksumsFile
                .runCatching { deserializeDataChecksums(bufferedReader().use { it.readText() }) }
                .getOrElse { DataChecksums("", emptyMap()) }

        val newChecksums = appContext.assets.dataChecksums()

        val diffs = DataDiff.diff(oldChecksums, newChecksums).sortedByDescending { it.ordinal }
        Timber.d("DataManager.sync: ${diffs.size} diffs to apply")
        diffs.forEach {
            Timber.d("DataManager.sync diff: $it")
            when (it) {
                is DataDiff.CreateFile,
                is DataDiff.UpdateFile,
                -> {
                    val destPath = externalFilesDir.resolve(it.path).absolutePath
                    ResourceUtils.copyFile(it.path, destPath)
                }

                is DataDiff.DeleteDir,
                is DataDiff.DeleteFile,
                -> FileUtils.delete(externalFilesDir.resolve(it.path)).getOrThrow()
            }
        }

        ResourceUtils.copyFile(DATA_CHECKSUMS_NAME, dataDir.resolve(DATA_CHECKSUMS_NAME).absolutePath)

        Timber.d("DataManager.sync: sharedDataDir=$sharedDataDir")
        seedSharedDefaults()
        sharedDataDir.listFiles()?.forEach { f ->
            Timber.d("DataManager.sync: sharedDataDir file: ${f.name} (dir=${f.isDirectory})")
        }

        SchemaPackageManager.discoverPackages().forEach { pkg ->
            val userPkgDir = File(userDataBaseDir, pkg.id)
            val custom = userPkgDir.resolve(DEFAULT_CUSTOM_FILE_NAME)
            // 方案启用、万象设置、拼音纠错共用同一批 custom 文件；首次生成也不能绕开锁。
            CustomWriteLock.withLock {
                if (!custom.exists()) {
                    userPkgDir.mkdirs()
                    if (custom.createNewFile()) {
                        custom.writeText(SCHEMA_LIST_CUSTOM_PATCH.trimIndent())
                    }
                }
            }
        }

        Timber.d("Synced!")
    }

    /**
     * 把内置共享 Rime 资源写给 librime 的 shared_data_dir。
     *
     * 包括 `default.yaml`、`symbols.yaml` 以及 `opencc/` 下的 OpenCC 配置与词典。
     * 方案包自带同名文件时仍优先使用包内文件；这里只覆盖与内置资源字节不同的
     * 文件，用户自己的 `default.custom.yaml` 不受影响。
     */
    private fun seedSharedDefaults() {
        seedSharedAssets(SHARED_ASSET_DIR, sharedDataDir)
    }

    private fun seedSharedAssets(assetDir: String, targetDir: File) {
        val entries = runCatching { appContext.assets.list(assetDir) }.getOrNull().orEmpty()
        if (entries.isEmpty()) {
            Timber.w("DataManager.sync: 共享资产目录缺失或为空 %s", assetDir)
            return
        }
        for (name in entries) {
            val childAsset = "$assetDir/$name"
            val childEntries = runCatching { appContext.assets.list(childAsset) }.getOrNull().orEmpty()
            if (childEntries.isNotEmpty()) {
                seedSharedAssets(childAsset, File(targetDir, name))
                continue
            }
            val bytes = runCatching {
                appContext.assets.open(childAsset).use { it.readBytes() }
            }.getOrNull()
            if (bytes == null) {
                Timber.w("DataManager.sync: 共享资产缺失 %s", childAsset)
                continue
            }
            val target = File(targetDir, name)
            val same = target.isFile && target.length() == bytes.size.toLong() &&
                runCatching { target.readBytes().contentEquals(bytes) }.getOrDefault(false)
            if (!same) {
                target.parentFile?.mkdirs()
                target.writeBytes(bytes)
                Timber.d("DataManager.sync: 写入共享默认 %s (%d 字节)", target.absolutePath, bytes.size)
            }
        }
    }
}
