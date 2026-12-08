/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.theme

import android.content.Context
import com.osfans.trime.data.base.DataManager
import timber.log.Timber
import java.io.File
import java.io.IOException

/**
 * 把「出厂主题」从 APK 资产铺到用户主题目录。
 *
 * 为什么不用 `assets/themes/`：
 * 那条通道会被 `DataManager.sync` 按校验和自动同步进**应用私有**的 `themesDir`，
 * 于是同一个 id 会在「私有目录（内置）」和「用户目录（自己装的）」各存一份，
 * 而 `ThemeManager.getAllThemes()` 是把两个目录直接相加、不按 id 去重 ——
 * 主题列表里就会出现两条同名主题（点哪条都是用户那份生效）。
 *
 * 所以内置资产放 `assets/bamboo-themes/`（不进 sync 清单），由这里管理：
 *
 * 1. [ensure]（启动）：先比对 APK 内 `bamboo-themes/VERSION` 与上次铺开的版本，
 *    版本变了就整体覆盖一次（升级 APK 后主题修复能自动生效，不必手动「释放内置主题」）；
 *    版本没变时按主题判断 —— 某套主题在用户目录里不完整（缺 `.lua` 或缺 `lib/<目录>/`）
 *    就把这套补齐；已经完整的主题一律不动，老用户手改过的主题不会被悄悄改掉。
 * 2. [releaseAll]（设置页「释放内置主题」）：无条件覆盖这 5 套主题与全部内置字体，
 *    用于「我想回到出厂状态」。只覆盖同名文件，绝不删除用户目录里我们没有的文件，
 *    也不碰用户自建主题。任何一步失败都直接抛出，由调用方提示「释放异常」。
 *
 * 唯一例外：首次运行会把默认主题设为出厂主题（见 [adoptDefaultThemeOnce]），
 * 且只在「用户从没选过主题」时做一次。
 */
object BambooThemeSeed {
    private const val ASSET_ROOT = "bamboo-themes"
    private const val THEME_DIR = "themes"
    private const val FONT_DIR = "fonts"

    /** 每套主题私有的键位库目录名（`lib/<目录>/`）。 */
    private const val LIB_DIR = "lib"

    /** 整套主题共用的背景图目录（backgrounds/<主题子目录>/ 下的键帽图，如 Gmk）。 */
    private const val BACKGROUND_DIR = "backgrounds"

    private const val ADOPTED = ".bamboo-theme-default"

    /** 出厂主题（= 文件名去掉 `.lua`）。 */
    const val THEME_ID = "Gboard"

    /**
     * 主题 id -> 资产里 `lib/` 下的目录名。
     *
     * 两套命名从拆分 `lib/<id>/` 起就不一致（`ChucaiJiannuan` 是 `cjn`、
     * `NekoCatppuccin` 是 `neko`），而 `assets.list()` 又大小写敏感，
     * 所以必须显式映射，不能拿 id 直接拼路径。
     */
    private val LIB_DIR_NAMES = mapOf(
        "ChucaiJiannuan" to "cjn",
        "CreamGarden" to "cg",
        "CuteRabbit" to "cr",
        "DevPalettes" to "dev",
        "Gboard" to "gboard",
        "Gmk" to "gmk",
        "NekoCatppuccin" to "neko",
    )

    /** 内置的全部主题 id。新增/删除内置主题时只需改这里与 [LIB_DIR_NAMES]。 */
    val BUNDLED_THEME_IDS = LIB_DIR_NAMES.keys.toList()

    /**
     * 已下线的内置主题：用户目录里可能还留着旧版本拷贝（`ensureInner` 只补不删），
     * 升级后要主动清掉，否则主题列表里会残留一个已经不再维护的条目。
     */
    private val RETIRED_THEME_LIB_DIRS = mapOf(
        "Typewriter" to "tw",
    )

    /** 上游 `ThemePrefs.selectedTheme` 的默认值，等于「用户从没选过主题」。 */
    private const val UPSTREAM_DEFAULT_THEME = "catppuccin"

    /** 记录已铺开的主题资产版本，APK 内 `bamboo-themes/VERSION` 变化时整体覆盖一次。 */
    private const val SEED_PREFS = "bamboo_theme_seed"
    private const val KEY_ASSET_VERSION = "assets_version"
    private const val VERSION_ASSET = "$ASSET_ROOT/VERSION"

    fun ensure(context: Context) {
        runCatching { ensureFreshAssets(context) }
            .onFailure { Timber.w(it, "BambooThemeSeed: 铺设出厂主题失败") }
    }

    /**
     * APK 带的新版主题资产（`VERSION` 变化）落地后，老用户不需要再手动点「释放内置主题」：
     * 版本不同就整体覆盖一次，并记下新版本号。
     */
    private fun ensureFreshAssets(context: Context) {
        val prefs = context.getSharedPreferences(SEED_PREFS, Context.MODE_PRIVATE)
        val bundled = readAssetVersion(context)
        val installed = prefs.getString(KEY_ASSET_VERSION, null)
        if (bundled.isNullOrBlank() || bundled == installed) {
            ensureInner(context)
            return
        }
        releaseAll(context)
        prefs.edit().putString(KEY_ASSET_VERSION, bundled).apply()
        Timber.d("BambooThemeSeed: 主题资产 %s -> %s，已整体覆盖", installed, bundled)
    }

    private fun readAssetVersion(context: Context): String? =
        runCatching {
            context.assets.open(VERSION_ASSET).bufferedReader().use { it.readText() }.trim()
        }.getOrNull()

    /**
     * 无条件覆盖：把 6 套内置主题（`.lua` + `lib/<目录>/`）与全部内置字体写回用户目录。
     *
     * 失败即抛 [IOException]，不吞、不计数。
     */
    fun releaseAll(context: Context) {
        val themesDir = DataManager.userThemesDir
        val fontsDir = File(DataManager.userDataBaseDir, "$THEME_DIR/$FONT_DIR")
        BUNDLED_THEME_IDS.forEach { id ->
            val libDirName = LIB_DIR_NAMES.getValue(id)
            copyFile(context, "$ASSET_ROOT/$THEME_DIR/$id.lua", File(themesDir, "$id.lua"), overwrite = true)
            copyTree(context, "$ASSET_ROOT/$LIB_DIR/$libDirName", File(themesDir, "$LIB_DIR/$libDirName"), overwrite = true)
        }
        cleanupRetiredThemes(themesDir)
        copyTree(context, "$ASSET_ROOT/$FONT_DIR", fontsDir, overwrite = true)
        copyTree(context, "$ASSET_ROOT/$BACKGROUND_DIR", File(themesDir, BACKGROUND_DIR), overwrite = true)
        Timber.d("BambooThemeSeed: 已全部覆盖")
    }

    private fun ensureInner(context: Context) {
        val themesDir = DataManager.userThemesDir
        val fontsDir = File(DataManager.userDataBaseDir, "$THEME_DIR/$FONT_DIR")

        BUNDLED_THEME_IDS.forEach { id ->
            val libDirName = LIB_DIR_NAMES.getValue(id)
            val lua = File(themesDir, "$id.lua")
            val lib = File(themesDir, "$LIB_DIR/$libDirName")
            if (lua.exists() && lib.isDirectory) return@forEach
            copyFile(context, "$ASSET_ROOT/$THEME_DIR/$id.lua", lua, overwrite = false)
            copyTree(context, "$ASSET_ROOT/$LIB_DIR/$libDirName", lib, overwrite = false)
        }
        cleanupRetiredThemes(themesDir)
        copyTree(context, "$ASSET_ROOT/$FONT_DIR", fontsDir, overwrite = false)
        copyTree(context, "$ASSET_ROOT/$BACKGROUND_DIR", File(themesDir, BACKGROUND_DIR), overwrite = false)

        adoptDefaultThemeOnce(themesDir)
    }

    /** 删除已下线内置主题在用户目录里的旧副本（主题 lua + 私有 lib 目录）。 */
    private fun cleanupRetiredThemes(themesDir: File) {
        RETIRED_THEME_LIB_DIRS.forEach { (id, libDirName) ->
            runCatching { File(themesDir, "$id.lua").delete() }
            runCatching { File(themesDir, "$LIB_DIR/$libDirName").deleteRecursively() }
        }
    }

    /** 复制单个资产；[overwrite] 为 false 时「目标已存在且非空」就跳过。 */
    private fun copyFile(context: Context, assetPath: String, dest: File, overwrite: Boolean) {
        if (!overwrite && dest.exists() && dest.length() > 0L) return
        try {
            context.assets.open(assetPath).use { input ->
                dest.parentFile?.mkdirs()
                dest.outputStream().use { output -> input.copyTo(output) }
            }
        } catch (e: IOException) {
            throw IOException("$assetPath -> ${dest.absolutePath}", e)
        }
    }

    /** 递归复制资产目录（`assets.list` 对文件返回空数组，故与 [copyFile] 合流）。 */
    private fun copyTree(context: Context, assetPath: String, dest: File, overwrite: Boolean) {
        val children = context.assets.list(assetPath) ?: throw IOException("资产目录不存在：$assetPath")
        if (children.isEmpty()) {
            copyFile(context, assetPath, dest, overwrite)
            return
        }
        dest.mkdirs()
        children.forEach { name ->
            copyTree(context, "$assetPath/$name", File(dest, name), overwrite)
        }
    }

    /**
     * 首次运行把默认主题设为出厂主题（Gboard）。
     *
     * 只在「用户从没选过主题」（偏好值仍是上游默认 `catppuccin`）时改一次，
     * 之后用户自己换主题不会被我们再抢回来。不改上游 `ThemePrefs` 的默认值，
     * 因为那是上游文件；这里只是替用户点一次「选择主题」。
     */
    private fun adoptDefaultThemeOnce(themesDir: File) {
        val adopted = File(themesDir, ADOPTED)
        if (adopted.exists()) return

        val prefs = ThemeManager.prefs
        val current = runCatching { prefs.selectedTheme.getValue() }.getOrNull()
        if (current == null || current == UPSTREAM_DEFAULT_THEME) {
            runCatching {
                prefs.selectedTheme.setValue(THEME_ID)
                Timber.d("BambooThemeSeed: 默认主题 -> $THEME_ID")
            }.onFailure { Timber.w(it, "BambooThemeSeed: 设置默认主题失败") }
        }
        runCatching { adopted.writeText(THEME_ID) }
    }
}
