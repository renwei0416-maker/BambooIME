/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main.settings

import android.os.Bundle
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import com.osfans.trime.R
import com.osfans.trime.data.base.DataManager
import com.osfans.trime.ui.common.BambooCategoryPreference
import com.osfans.trime.ui.common.EnabledDimPreference
import com.osfans.trime.ui.common.PaddingPreferenceFragment
import com.osfans.trime.ui.common.rebuildPreferencesKeepingScroll

/**
 * 「进阶 → 数据迁移」独立设置页。
 *
 * 只有两档位置（已与用户确认）：App 私有的 `filesDir/BambooIME`，或公开的
 * `Documents/BambooIME`。迁移时整个数据文件夹（方案、用户词典、日志、生词本、主题）
 * 一起搬走，另一侧在成功后删除；迁移完成必须重启进程。
 */
class DataMigrationFragment : PaddingPreferenceFragment() {
    override fun onCreatePreferences(
        savedInstanceState: Bundle?,
        rootKey: String?,
    ) {
        rebuildPreferencesKeepingScroll { buildScreen() }
    }

    override fun onResume() {
        super.onResume()
        // 迁移会改 pref；回到本页时刷新路径与可用状态。
        rebuildPreferencesKeepingScroll { buildScreen() }
    }

    private fun buildScreen() {
        val ctx = requireContext()
        val screen = preferenceManager.createPreferenceScreen(ctx)
        preferenceScreen = screen

        // 必须先挂到 screen 再填充：PreferenceCategory 在 attach 前 preferenceManager 为空，
        // 直接 addPreference 会触发 PreferenceGroup 的 NPE（crash-2026-12-10T22-25-28）。
        fun addCategory(title: String, subtitle: String, fill: PreferenceCategory.() -> Unit) {
            val category =
                BambooCategoryPreference(ctx).apply {
                    layoutResource = R.layout.preference_bamboo_category
                    isIconSpaceReserved = false
                    isPersistent = false
                    setTitle(title)
                    setSubtitle(subtitle)
                }
            screen.addPreference(category)
            category.fill()
        }

        addCategory("当前位置", "切换后整个数据文件夹搬移；成功才算完成") {
            addPreference(
                Preference(ctx).apply {
                    isIconSpaceReserved = false
                    isSelectable = false
                    title = UserDataDirUi.modeLabel()
                    summary = UserDataDirUi.currentPath()
                },
            )
            addPreference(
                Preference(ctx).apply {
                    isIconSpaceReserved = false
                    isSelectable = false
                    title = "最近一次迁移"
                    summary = UserDataDirUi.lastMoveRecord(ctx) ?: "暂无记录"
                },
            )
        }

        addCategory("切换存储位置", "目标目录必须是空的；迁移期间键盘不可用") {
            addPreference(
                EnabledDimPreference(ctx).apply {
                    isIconSpaceReserved = false
                    title = "迁移到程序内部目录"
                    summary = buildString {
                        appendLine(DataManager.internalDataDir.absolutePath)
                        append("App 私有存储，卸载 App 会一起删除")
                    }
                    isEnabled = !DataManager.isInternalMode
                    setOnPreferenceClickListener {
                        UserDataDirUi.startMigration(this@DataMigrationFragment, DataManager.internalDataDir) {
                            rebuildPreferencesKeepingScroll { buildScreen() }
                        }
                        true
                    }
                },
            )
            addPreference(
                EnabledDimPreference(ctx).apply {
                    isIconSpaceReserved = false
                    title = "迁移到外部存储目录"
                    summary = buildString {
                        appendLine(UserDataDirUi.externalTarget().absolutePath)
                        append("公开目录，可用系统文件管理器直接备份")
                    }
                    isEnabled = DataManager.isInternalMode
                    setOnPreferenceClickListener {
                        UserDataDirUi.startMigration(this@DataMigrationFragment, UserDataDirUi.externalTarget()) {
                            rebuildPreferencesKeepingScroll { buildScreen() }
                        }
                        true
                    }
                },
            )
        }

        addCategory("浏览与说明", "迁移过程可随时关闭弹窗，但不要强制停止 App") {
            addPreference(
                Preference(ctx).apply {
                    isIconSpaceReserved = false
                    title = "打开数据目录（App 内）"
                    summary = "浏览、打开并编辑文本文件"
                    setOnPreferenceClickListener {
                        UserDataDirUi.openBrowser(this@DataMigrationFragment)
                        true
                    }
                },
            )
            addPreference(
                Preference(ctx).apply {
                    isIconSpaceReserved = false
                    isSelectable = false
                    title = "迁移规则"
                    summary = buildString {
                        appendLine("• 先复制并逐文件校验，成功后才切换设置并删除旧目录。")
                        appendLine("• 中途失败会清理半成品，原目录与数据保持不动。")
                        appendLine("• 完成后必须重启 App；键盘会在下次输入时自动恢复。")
                        append("• 外部模式需要「所有文件访问权限」，否则 App 可能读不到数据目录。")
                    }
                },
            )
        }
    }
}
