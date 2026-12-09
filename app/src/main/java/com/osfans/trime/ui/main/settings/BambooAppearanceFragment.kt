/*
 * SPDX-FileCopyrightText: 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main.settings

import android.content.DialogInterface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.preference.PreferenceScreen
import com.osfans.trime.data.prefs.AppearancePrefs
import com.osfans.trime.ui.common.BambooDialogs
import com.osfans.trime.ui.common.SettingsPaletteResolver
import com.osfans.trime.ui.common.rebuildPreferencesKeepingScroll

/**
 * 「外观」：设置界面是否跟随键盘主题配色。
 *
 * 只影响设置界面本身，键盘配色仍由主题决定。
 */
class BambooAppearanceFragment : BambooActionBaseFragment() {
    override fun onCreatePreferences(
        savedInstanceState: Bundle?,
        rootKey: String?,
    ) {
        preferenceScreen = preferenceManager.createPreferenceScreen(requireContext()).also {
            buildScreen(it)
        }
    }

    private fun buildScreen(screen: PreferenceScreen) {
        screen.addBambooCategory(
            "设置页外观",
            "打开后底色、卡片、文字与强调色一起从键盘主题派生；关掉则用固定配色",
        ) {
            addSwitch(
                "跟随键盘主题配色",
                if (AppearancePrefs.followTheme) {
                    "开＝整页配色（底色、卡片、文字、强调色）跟随键盘主题，对比度不够时自动兜底"
                } else {
                    "关（默认）＝固定石墨·雾蓝配色，不随键盘主题变化"
                },
                AppearancePrefs.followTheme,
            ) { checked ->
                AppearancePrefs.followTheme = checked
                // 窗口底色与工具栏在 Activity 创建时刷一次，开关后重建才能一起换掉
                requireActivity().recreate()
            }
            addValue(
                "配色",
                describeMode(),
                if (AppearancePrefs.followTheme) {
                    "跟随键盘主题时深浅由主题决定，关掉上一项才可改"
                } else {
                    "跟随系统 / 固定浅色 / 固定深色"
                },
                visible = !AppearancePrefs.followTheme,
            ) {
                chooseMode()
            }
        }

        screen.addValue(
            "检查当前取色",
            "",
            "看每个颜色取自主题哪个键、对比度多少，以及哪里做了兜底",
        ) {
            showInspectDialog()
        }

        val plan =
            linkedMapOf(
                "跟随键盘主题配色" to ("关" to { AppearancePrefs.followTheme = false }),
                "配色" to ("深色" to { AppearancePrefs.forceMode = AppearancePrefs.MODE_DARK }),
            )
        screen.attachRestores(plan)
        screen.addRestoreAll(plan, "只重置本页：跟随开关与配色；其他设置不受影响。")
    }

    /** 恢复默认后配色会变，得让 Activity 重建一次才能把工具栏与窗口底色一起换掉。 */
    override fun rebuild() {
        requireActivity().recreate()
    }

    private fun describeMode(): String =
        when (AppearancePrefs.forceMode) {
            AppearancePrefs.MODE_LIGHT -> "浅色"
            AppearancePrefs.MODE_DARK -> "深色（默认）"
            else -> "跟随系统"
        }

    private fun chooseMode() {
        val modes =
            arrayOf(
                AppearancePrefs.MODE_THEME to "跟随系统",
                AppearancePrefs.MODE_LIGHT to "浅色",
                AppearancePrefs.MODE_DARK to "深色",
            )
        val labels = modes.map { it.second }
        val checked = modes.indexOfFirst { it.first == AppearancePrefs.forceMode }.coerceAtLeast(0)
        BambooDialogs.choose(requireContext(), "配色", labels, checked) { which ->
            AppearancePrefs.forceMode = modes[which].first
            requireActivity().recreate()
        }
    }

    private fun showInspectDialog() {
        val context = requireContext()
        val palette = SettingsPaletteResolver.resolve(context)
        val density = resources.displayMetrics.density

        fun dp(value: Int) = (value * density).toInt()

        val container =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(12), dp(20), 0)
            }
        container.addView(
            TextView(context).apply {
                text =
                    if (palette.followTheme) {
                        "跟随键盘主题：开"
                    } else {
                        "跟随键盘主题：关（强制${if (palette.isDark) "深" else "浅"}色）"
                    }
                setTextColor(palette.textPrimary)
                textSize = 14f
                setPadding(0, 0, 0, dp(8))
            },
        )
        for (role in palette.roles) {
            val row =
                LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(4), 0, dp(4))
                }
            row.addView(
                View(context).apply {
                    setBackgroundColor(role.color)
                    layoutParams =
                        LinearLayout.LayoutParams(dp(18), dp(18)).apply {
                            marginEnd = dp(10)
                        }
                },
            )
            row.addView(
                TextView(context).apply {
                    text =
                        buildString {
                            append("${role.name}  #%06X".format(role.color and 0xFFFFFF))
                            append("　对比度 %.2f".format(role.contrast))
                            append("\n来源：${role.source}")
                            if (role.note.isNotEmpty()) append("（${role.note}）")
                        }
                    setTextColor(palette.textSecondary)
                    textSize = 12f
                },
            )
            container.addView(row)
        }

        val card = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        card.addView(container)
        BambooDialogs.message(context, "当前取色", card)
    }

    private fun refresh() {
        val host = activity
        if (host != null) {
            // 工具栏与窗口底色挂在 Activity 上，重建一次最省事
            host.recreate()
            return
        }
        rebuildPreferencesKeepingScroll {
            preferenceScreen.removeAll()
            buildScreen(preferenceScreen)
        }
    }
}
