/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main

import android.os.Bundle
import androidx.fragment.app.activityViewModels
import androidx.preference.Preference
import com.osfans.trime.R
import com.osfans.trime.ui.common.BambooCategoryPreference
import com.osfans.trime.ui.common.BambooClick
import com.osfans.trime.ui.common.BambooDialogs
import com.osfans.trime.ui.common.PaddingPreferenceFragment
import com.osfans.trime.util.AppUtils
import com.osfans.trime.util.Logcat

class DeveloperFragment : PaddingPreferenceFragment() {
    private val viewModel: MainViewModel by activityViewModels()

    override fun onCreatePreferences(
        savedInstanceState: Bundle?,
        rootKey: String?,
    ) {
        val context = preferenceManager.context
        val screen = preferenceManager.createPreferenceScreen(context)
        screen.addPreference(
            BambooCategoryPreference(context).apply {
                layoutResource = R.layout.preference_bamboo_category
                isIconSpaceReserved = false
                isPersistent = false
                setTitle("开发者工具")
                setSubtitle("实时日志用于排查问题；清空会删除本机已记录内容")
            },
        )
        screen.addPreference(
            BambooClick(context).apply {
                setTitle(R.string.real_time_logs)
                isIconSpaceReserved = false
                setOnPreferenceClickListener {
                    AppUtils.launchLogActivity(context)
                    true
                }
            },
        )
        screen.addPreference(
            BambooClick(context).apply {
                setTitle(R.string.real_time_logs_clear)
                isIconSpaceReserved = false
                setOnPreferenceClickListener {
                    BambooDialogs.confirm(
                        context = context,
                        title = context.getString(R.string.real_time_logs_clear),
                        message = context.getString(R.string.real_time_logs_confirm),
                        onConfirm = { Logcat.Companion.default.clearLog() },
                    )
                    true
                }
            },
        )
        preferenceScreen = screen
    }

    override fun onResume() {
        super.onResume()
        viewModel.disableTopOptionsMenu()
    }
}
