// SPDX-License-Identifier: GPL-3.0-only
/*
 * 打字练习设置页。
 *
 * 只放三件事：总开关、双拼方案、辅助码方案。
 * 双拼与辅助码**完全独立**（可以小鹤双拼 + 自然码辅码），所以这里没有「跟随」概念。
 */

package com.osfans.trime.ui.main.settings

import android.os.Bundle
import androidx.appcompat.app.AlertDialog
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.SwitchPreferenceCompat
import com.osfans.trime.actions.practice.PracticeGate
import com.osfans.trime.actions.practice.PracticeOption
import com.osfans.trime.actions.practice.PracticePrefs
import com.osfans.trime.actions.practice.PracticeRepository
import com.osfans.trime.ui.common.PaddingPreferenceFragment
import com.osfans.trime.ui.common.rebuildPreferencesKeepingScroll

class PracticeSettingsFragment : PaddingPreferenceFragment() {

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        rebuildScreen()
    }

    /** 其它入口（功能面板格子、练习条「退出」）改了开关后，回到本页要把开关拨回来。 */
    private val prefWatcher: (String) -> Unit = {
        runCatching {
            (preferenceScreen.findPreference("practice_enabled") as? SwitchPreferenceCompat)
                ?.isChecked = PracticePrefs.enabled
        }
    }

    override fun onResume() {
        super.onResume()
        PracticePrefs.init(requireContext())
        prefWatcher("resume")
        PracticePrefs.addWatcher(prefWatcher)
    }

    override fun onPause() {
        PracticePrefs.removeWatcher(prefWatcher)
        super.onPause()
    }

    private fun rebuildScreen() {
        PracticePrefs.init(requireContext())
        rebuildPreferencesKeepingScroll { buildScreen() }
    }

    private fun buildScreen() {
        val dpOptions = PracticeRepository.dpOptions(requireContext())
        val auxOptions = PracticeRepository.auxOptions(requireContext())
        preferenceScreen = preferenceManager.createPreferenceScreen(requireContext()).apply {
            addPreference(category("练习"))

            addPreference(SwitchPreferenceCompat(requireContext()).apply {
                key = "practice_enabled"
                title = "打字练习"
                summary = "键盘上方显示练习条；练习期间按下的字母只用于答题，不会上屏"
                isIconSpaceReserved = false
                // 不让 framework 自己写默认 SP、也不让它自己改 UI 值：
                // 唯一真值是 PracticePrefs.enabled，界面状态由 prefWatcher 回写。
                isPersistent = false
                isChecked = PracticePrefs.enabled
                setOnPreferenceChangeListener { _, _ ->
                    PracticeGate.dispatch(PracticeGate.Action.TOGGLE_ENABLED, requireContext())
                    false
                }
            })

            addPreference(Preference(requireContext()).apply {
                key = "practice_scheme"
                title = "双拼方案"
                summary = label(dpOptions, PracticePrefs.scheme)
                isIconSpaceReserved = false
                setOnPreferenceClickListener {
                    pick("双拼方案", dpOptions, PracticePrefs.scheme) { id ->
                        PracticePrefs.scheme = id
                        PracticeGate.dispatch(PracticeGate.Action.RELOAD, requireContext())
                        rebuildScreen()
                    }
                    true
                }
            })

            addPreference(Preference(requireContext()).apply {
                key = "practice_aux_variant"
                title = "辅助码方案"
                summary = label(auxOptions, PracticePrefs.auxVariant)
                isIconSpaceReserved = false
                setOnPreferenceClickListener {
                    pick("辅助码方案", auxOptions, PracticePrefs.auxVariant) { id ->
                        PracticePrefs.auxVariant = id
                        PracticeGate.dispatch(PracticeGate.Action.RELOAD, requireContext())
                        rebuildScreen()
                    }
                    true
                }
            })
        }
    }

    private fun label(options: List<PracticeOption>, id: String): String =
        options.firstOrNull { it.id == id }?.let { displayOf(it) }
            ?: options.firstOrNull()?.let { displayOf(it) }
            ?: id

    private fun displayOf(o: PracticeOption): String = o.title

    private fun pick(
        title: String,
        options: List<PracticeOption>,
        current: String,
        onPick: (String) -> Unit,
    ) {
        val checked = options.indexOfFirst { it.id == current }.coerceAtLeast(0)
        AlertDialog.Builder(requireContext())
            .setTitle(title)
            .setSingleChoiceItems(options.map { displayOf(it) }.toTypedArray(), checked) { dialog, which ->
                dialog.dismiss()
                onPick(options[which].id)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun category(title: String): PreferenceCategory = PreferenceCategory(requireContext()).apply {
        this.title = title
        isIconSpaceReserved = false
    }
}
