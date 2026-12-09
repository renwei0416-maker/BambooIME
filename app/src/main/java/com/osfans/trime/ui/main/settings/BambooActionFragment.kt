/*
 * SPDX-FileCopyrightText: 2025 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main.settings

import android.os.Bundle
import androidx.preference.PreferenceScreen
import com.osfans.trime.actions.bamboo.BambooPrefs

/**
 * 「回退」设置页：在拼写框打触发码，把刚上屏的字删掉。
 * 扩展总开关在「扩展」Tab 顶部公共卡里，AI 相关设置已拆到独立的「AI 助手」页。
 */
class BambooActionFragment : BambooActionBaseFragment() {
    override fun onCreatePreferences(
        savedInstanceState: Bundle?,
        rootKey: String?,
    ) {
        preferenceScreen = preferenceManager.createPreferenceScreen(requireContext()).apply {
            val plan = restorePlan()

            addBambooCategory("回退", "在拼写框打触发码，把刚上屏的字删掉") {
                addSwitch("启用回退", "在拼写框输入触发码后，删掉最近一次上屏的内容", BambooPrefs.revertEnabled) {
                    BambooPrefs.revertEnabled = it
                }
                addValue(
                    "回退触发码",
                    BambooPrefs.revertTriggersRaw.ifEmpty { "未设置" },
                    "多个用逗号分隔，末位字符是终结键",
                ) {
                    editText("回退触发码", BambooPrefs.revertTriggersRaw, hint = "例如 qq/ 或 qq/,ss;") {
                        BambooPrefs.revertTriggersRaw = it
                        rebuild()
                    }
                }
                addValue("一次最多删除的字符数", BambooPrefs.revertMaxCodePoints.toString(), "单次最多删掉的字数") {
                    editText("最多删除字符数", BambooPrefs.revertMaxCodePoints.toString(), numeric = true) {
                        it.toIntOrNull()?.let { n -> BambooPrefs.revertMaxCodePoints = n }
                        rebuild()
                    }
                }
            }

            attachRestores(plan)
            addRestoreAll(plan, "只重置回退页的三项；AI 与扩展总开关不受影响。")
        }
    }

    private fun restorePlan(): Map<String, Pair<String, () -> Unit>> =
        linkedMapOf(
            "启用回退" to ("开" to { BambooPrefs.revertEnabled = true }),
            "回退触发码" to (BambooPrefs.DEFAULT_REVERT_TRIGGERS to {
                BambooPrefs.revertTriggersRaw = BambooPrefs.DEFAULT_REVERT_TRIGGERS
            }),
            "一次最多删除的字符数" to (BambooPrefs.DEFAULT_MAX_DELETE.toString() to {
                BambooPrefs.revertMaxCodePoints = BambooPrefs.DEFAULT_MAX_DELETE
            }),
        )
}
