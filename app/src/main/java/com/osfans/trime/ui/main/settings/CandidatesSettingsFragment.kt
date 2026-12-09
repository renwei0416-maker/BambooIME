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

class CandidatesSettingsFragment : PreferenceDelegateFragment(AppPrefs.defaultInstance().candidates) {
    override fun onPreferenceUiCreated(screen: PreferenceScreen) {
        super.onPreferenceUiCreated(screen)
        screen.applyDelegateSections(
            listOf(
                DelegateSection(
                    title = "候选窗显示",
                    subtitle = "候选窗的开关、排布方向与横屏时是否隐藏",
                    keys = listOf(
                        "show_candidates_window",
                        "candidates_layout",
                        "candidates_window_position",
                        "disable_window_on_landscape",
                        "reverse_vertical_candidates",
                    ),
                ),
            ),
        )
        screen.addDelegateRestoreAll()
    }
}
