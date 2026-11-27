/*
 * SPDX-FileCopyrightText: 2026 BambooIME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main.settings

import android.os.Bundle
import androidx.navigation.fragment.findNavController
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceScreen
import com.osfans.trime.R
import com.osfans.trime.ui.common.PaddingPreferenceFragment
import com.osfans.trime.ui.common.rebuildPreferencesKeepingScroll
import com.osfans.trime.ui.main.NavigationRoute
import com.osfans.trime.util.addPreference
import com.osfans.trime.util.navigateWithAnim

/**
 * 「输入增强」设置页。
 *
 * 这一页只放入口，具体设置在两个子页里：
 * - 候选重排（长句用神经网络模型重排）
 * - 成对符号自动补全（打左半边自动补右半边）
 */
class InputEnhanceFragment : PaddingPreferenceFragment() {
    override fun onCreatePreferences(
        savedInstanceState: Bundle?,
        rootKey: String?,
    ) {
        rebuildScreen()
    }

    private fun rebuildScreen() {
        rebuildPreferencesKeepingScroll { buildScreen() }
    }

    private fun buildScreen() {
        preferenceScreen =
            preferenceManager.createPreferenceScreen(requireContext()).apply {
                addCategory("长句与候选") {
                    addPreference(
                        "候选重排",
                        "长句重排 · 会增加能耗",
                        R.drawable.ic_baseline_tune_24,
                    ) { findNavController().navigateWithAnim(NavigationRoute.Nnlm) }
                }

                addCategory("符号与标点") {
                    addPreference(
                        "成对符号自动补全",
                        "打左半边自动补右半边，光标停在中间",
                        R.drawable.ic_baseline_text_fields_24,
                    ) { findNavController().navigateWithAnim(NavigationRoute.AutoPair) }

                    addPreference(
                        "自动标点",
                        "每写完一句自动补标点 · 需要标点模型（约 72 MB）",
                        R.drawable.ic_baseline_text_fields_24,
                    ) { findNavController().navigateWithAnim(NavigationRoute.AutoPunctPage) }
                }
            }
    }

    private fun PreferenceScreen.addCategory(
        title: String,
        block: PreferenceCategory.() -> Unit,
    ) {
        val category =
            BambooCategoryPreference(requireContext()).apply {
                layoutResource = R.layout.preference_bamboo_category
                isIconSpaceReserved = false
                isPersistent = false
                key = title
                setTitle(title)
                setSubtitle(null)
            }
        addPreference(category)
        category.block()
    }
}
