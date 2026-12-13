/*
 * SPDX-FileCopyrightText: 2026 BambooIME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main.settings

import com.osfans.trime.ui.common.BambooCategoryPreference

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
 * 这一页只放入口。板块顺序按用户要求固定为：
 * 1. 自定义短语（本页唯一一个独立板块，放最上面）
 * 2. 符号与标点（成对符号自动补全、自动标点）
 * 3. 候选重排（长句用神经网络模型重排，放最下面）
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
                addCategory("自定义短语") {
                    addPreference(
                        "自定义短语",
                        "输入编码直接出短语 · 可导入导出",
                        R.drawable.ic_baseline_text_fields_24,
                    ) { findNavController().navigateWithAnim(NavigationRoute.Phrase) }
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

                addCategory("拼音纠错") {
                    addPreference(
                        "拼音纠错",
                        "按真实键盘容错 · 邻近、反序、多/少一个键",
                        R.drawable.ic_baseline_tune_24,
                    ) { findNavController().navigateWithAnim(NavigationRoute.PinyinCorrection) }
                }

                addCategory("候选重排") {
                    addPreference(
                        "候选重排",
                        "长句重排 · 会增加能耗",
                        R.drawable.ic_baseline_tune_24,
                    ) { findNavController().navigateWithAnim(NavigationRoute.Nnlm) }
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
