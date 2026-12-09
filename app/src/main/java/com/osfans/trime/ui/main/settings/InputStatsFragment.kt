/*
 * SPDX-FileCopyrightText: 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main.settings

import android.os.Bundle
import android.view.View
import androidx.annotation.StringRes
import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceScreen
import com.osfans.trime.R
import com.osfans.trime.data.stats.InputStatsRepository
import com.osfans.trime.data.stats.InputStatsSnapshot
import com.osfans.trime.data.stats.InputStatsTotals
import com.osfans.trime.ui.common.BambooCategoryPreference
import com.osfans.trime.ui.common.PaddingPreferenceFragment
import com.osfans.trime.ui.common.confirmDialog
import com.osfans.trime.util.formatDateTime
import com.osfans.trime.util.toast
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale

class InputStatsFragment : PaddingPreferenceFragment() {
    private val numberFormat = NumberFormat.getIntegerInstance()

    private var keyboardTotalPref: Preference? = null
    private var keyboardTodayPref: Preference? = null
    private var keyboardSpeedPref: Preference? = null
    private var activeDaysPref: Preference? = null
    private val bucketPrefs = mutableMapOf<Int, Preference>()
    private var voiceBuiltinPref: Preference? = null
    private var voiceAidlPref: Preference? = null
    private lateinit var schemaCategory: PreferenceCategory

    override fun onCreatePreferences(
        savedInstanceState: Bundle?,
        rootKey: String?,
    ) {
        preferenceScreen = preferenceManager.createPreferenceScreen(requireContext()).apply {
            addBambooCategory(getString(R.string.stats_keyboard_category), "总输入量、今日输入、速度与活跃天数") {
                isIconSpaceReserved = false
                keyboardTotalPref = addStatPreference(R.string.stats_input_total)
                keyboardTodayPref = addStatPreference(R.string.stats_today_input)
                keyboardSpeedPref = addStatPreference(R.string.stats_speed)
                activeDaysPref = addStatPreference(R.string.stats_active_days)
            }

            addBambooCategory(getString(R.string.stats_length_category), "单字到五字以上各档的输入分布") {
                isIconSpaceReserved = false
                bucketPrefs[1] = addStatPreference(R.string.stats_bucket_single)
                bucketPrefs[2] = addStatPreference(R.string.stats_bucket_two)
                bucketPrefs[3] = addStatPreference(R.string.stats_bucket_three)
                bucketPrefs[4] = addStatPreference(R.string.stats_bucket_four)
                bucketPrefs[5] = addStatPreference(R.string.stats_bucket_more)
            }

            addBambooCategory(getString(R.string.stats_voice_category), "内置语音与 AIDL 语音的累计和今日统计") {
                isIconSpaceReserved = false
                voiceBuiltinPref = addStatPreference(R.string.stats_voice_builtin)
                voiceAidlPref = addStatPreference(R.string.stats_voice_aidl)
            }

            schemaCategory =
                BambooCategoryPreference(requireContext()).apply {
                    layoutResource = R.layout.preference_bamboo_category
                    setTitle(R.string.stats_schema_category)
                    setSubtitle("各方案的使用次数、字数与最近使用时间")
                    isIconSpaceReserved = false
                    isPersistent = false
                }
            addPreference(schemaCategory)

            addBambooCategory(getString(R.string.stats_data_category), "清空已记录的输入统计数据") {
                isIconSpaceReserved = false
                addPreference(
                    Preference(requireContext()).apply {
                        isIconSpaceReserved = false
                        isSingleLineTitle = false
                        setTitle(R.string.stats_clear)
                        setSummary(R.string.stats_clear_summary)
                        setOnPreferenceClickListener {
                            requireContext().confirmDialog(
                                title = R.string.stats_clear,
                                message = R.string.stats_clear_confirm,
                                onConfirm = {
                                    InputStatsRepository.clear()
                                    requireContext().toast(R.string.stats_cleared)
                                },
                            )
                            true
                        }
                    },
                )
            }
        }
    }

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)
        InputStatsRepository.flushAsync()
        viewLifecycleOwner.lifecycleScope.launch {
            InputStatsRepository.observeSnapshot().collect { snapshot ->
                render(snapshot)
            }
        }
    }

    private fun PreferenceGroup.addStatPreference(
        @StringRes title: Int,
    ): Preference = Preference(context).apply {
        isIconSpaceReserved = false
        isSelectable = false
        isEnabled = false
        setShouldDisableView(false)
        isSingleLineTitle = false
        setTitle(title)
        setSummary(R.string.stats_empty_value)
    }.also { addPreference(it) }

    private fun render(snapshot: InputStatsSnapshot) {
        keyboardTotalPref?.summary = getString(
            R.string.stats_input_total_summary,
            formatNumber(snapshot.keyboard.chars),
            formatNumber(snapshot.keyboard.entries),
        )
        keyboardTodayPref?.summary = getString(
            R.string.stats_input_total_summary,
            formatNumber(snapshot.keyboardToday.chars),
            formatNumber(snapshot.keyboardToday.entries),
        )
        keyboardSpeedPref?.summary = snapshot.keyboardSpeedCharsPerMinute?.let { speed ->
            getString(
                R.string.stats_speed_value,
                String.format(Locale.getDefault(), "%.1f", speed),
            )
        } ?: getString(R.string.stats_empty_value)
        activeDaysPref?.summary = getString(
            R.string.stats_days_value,
            formatNumber(snapshot.activeDays.toLong()),
        )

        for (bucket in 1..5) {
            val totals = snapshot.buckets[bucket] ?: InputStatsTotals()
            bucketPrefs[bucket]?.summary = getString(
                R.string.stats_bucket_summary,
                formatNumber(totals.chars),
                formatNumber(totals.entries),
                formatPercent(totals.chars, snapshot.keyboard.chars),
            )
        }

        voiceBuiltinPref?.summary = formatVoiceSummary(
            totals = snapshot.voiceBuiltin,
            today = snapshot.voiceBuiltinToday,
        )
        voiceAidlPref?.summary = formatVoiceSummary(
            totals = snapshot.voiceAidl,
            today = snapshot.voiceAidlToday,
        )

        renderSchemas(snapshot)
    }

    private fun formatVoiceSummary(
        totals: InputStatsTotals,
        today: InputStatsTotals,
    ): String = getString(
        R.string.stats_voice_summary,
        formatNumber(totals.entries),
        formatNumber(totals.chars),
        formatNumber(today.entries),
        formatNumber(today.chars),
    )

    private fun renderSchemas(snapshot: InputStatsSnapshot) {
        schemaCategory.removeAll()
        if (snapshot.schemas.isEmpty()) {
            schemaCategory.addPreference(
                Preference(requireContext()).apply {
                    isIconSpaceReserved = false
                    isSelectable = false
                    isEnabled = false
                    setShouldDisableView(false)
                    isSingleLineTitle = false
                    setTitle(R.string.stats_no_schema_data)
                },
            )
            return
        }
        snapshot.schemas.forEach { schema ->
            schemaCategory.addPreference(
                Preference(requireContext()).apply {
                    isIconSpaceReserved = false
                    isSelectable = false
                    isEnabled = false
                    setShouldDisableView(false)
                    isSingleLineTitle = false
                    title = schema.schemaName.ifBlank { schema.schemaId }
                    summary = getString(
                        R.string.stats_schema_summary,
                        formatNumber(schema.entryCount),
                        formatNumber(schema.charCount),
                        formatDateTime(schema.lastUsedAt),
                    )
                },
            )
        }
    }

    private fun formatNumber(value: Long): String = numberFormat.format(value)

    private fun formatPercent(
        part: Long,
        total: Long,
    ): String {
        if (total <= 0L) return "0.00"
        return String.format(Locale.getDefault(), "%.2f", part * 100.0 / total)
    }

    private fun PreferenceScreen.addBambooCategory(
        title: String,
        subtitle: String,
        block: PreferenceCategory.() -> Unit,
    ) {
        val category =
            BambooCategoryPreference(requireContext()).apply {
                layoutResource = R.layout.preference_bamboo_category
                isIconSpaceReserved = false
                isPersistent = false
                setTitle(title)
                setSubtitle(subtitle)
            }
        addPreference(category)
        category.block()
    }
}
