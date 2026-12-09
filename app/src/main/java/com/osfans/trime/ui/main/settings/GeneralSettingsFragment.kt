/*
 * SPDX-FileCopyrightText: 2015 - 2024 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main.settings

import androidx.preference.PreferenceScreen
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.prefs.PreferenceDelegateFragment
import com.osfans.trime.ui.common.DelegateSection
import com.osfans.trime.ui.common.addDelegateRestoreAll
import com.osfans.trime.ui.common.applyDelegateSections

class GeneralSettingsFragment : PreferenceDelegateFragment(AppPrefs.defaultInstance().general) {
    override fun onPreferenceUiCreated(screen: PreferenceScreen) {
        super.onPreferenceUiCreated(screen)
        screen.applyDelegateSections(
            listOf(
                DelegateSection(
                    title = "输入习惯与显示",
                    subtitle = "行内预编辑、符号切换提示、行内候选与输入统计",
                    keys = listOf(
                        "inline_preedit_mode",
                        "ascii_switch_tips",
                        "inline_suggestions",
                        "input_statistics",
                    ),
                ),
            ),
        )
        screen.addDelegateRestoreAll()
    }
}
