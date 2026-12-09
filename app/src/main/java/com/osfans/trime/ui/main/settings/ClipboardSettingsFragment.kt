/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.preference.Preference
import androidx.preference.PreferenceScreen
import androidx.preference.SwitchPreferenceCompat
import com.osfans.trime.R
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.prefs.PreferenceDelegateFragment
import com.osfans.trime.ui.common.DelegateSection
import com.osfans.trime.ui.common.addDelegateRestoreAll
import com.osfans.trime.ui.common.applyDelegateSections

class ClipboardSettingsFragment : PreferenceDelegateFragment(AppPrefs.defaultInstance().clipboard) {

    override fun onResume() {
        super.onResume()
        evaluateVisibility()
    }

    override fun onPreferenceUiCreated(screen: PreferenceScreen) {
        super.onPreferenceUiCreated(screen)
        screen.findPreference<SwitchPreferenceCompat>("clipboard_screenshot_watch")?.onPreferenceChangeListener =
            Preference.OnPreferenceChangeListener { _, newValue ->
                if (newValue == true && !hasImageReadPermission()) {
                    Toast.makeText(context, R.string.clipboard_screenshot_permission_denied, Toast.LENGTH_SHORT).show()
                    false
                } else {
                    true
                }
            }
        screen.applyDelegateSections(
            listOf(
                DelegateSection(
                    title = "剪贴板监听",
                    subtitle = "监听系统剪贴板、历史条数上限与敏感内容处理",
                    keys = listOf(
                        "clipboard_listening",
                        "clipboard_clipboard_limit",
                        "clipboard_screenshot_watch",
                        "clipboard_mask_sensitive",
                        "clipboard_sensitive_keywords",
                    ),
                ),
                DelegateSection(
                    title = "候选建议与规则",
                    subtitle = "粘贴建议、回贴后返回与剪贴板清洗规则",
                    keys = listOf(
                        "clipboard_suggestion",
                        "clipboard_suggestion_timeout",
                        "clipboard_return_after_paste",
                        "clipboard_clipboard_compare",
                        "clipboard_clipboard_output",
                        "clipboard_extract_rules",
                    ),
                ),
                DelegateSection(
                    title = "云同步",
                    subtitle = "WebDAV 服务器与自动拉取",
                    keys = listOf(
                        "sync_clipboard_enabled",
                        "sync_clipboard_server_type",
                        "sync_clipboard_server_base",
                        "sync_clipboard_username",
                        "sync_clipboard_password",
                        "sync_clipboard_webdav_remote_path",
                        "sync_clipboard_auto_pull",
                        "sync_clipboard_pull_interval_sec",
                    ),
                ),
            ),
        )
        screen.addDelegateRestoreAll()
    }

    private fun hasImageReadPermission(): Boolean {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_IMAGES
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
            ContextCompat.checkSelfPermission(requireContext(), permission) == PackageManager.PERMISSION_GRANTED
    }
}
