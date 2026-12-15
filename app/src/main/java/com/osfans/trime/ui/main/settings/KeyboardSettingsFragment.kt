/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main.settings

import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import androidx.preference.PreferenceScreen
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.prefs.PreferenceDelegateFragment
import com.osfans.trime.ui.common.DelegateSection
import com.osfans.trime.ui.common.addDelegateRestoreAll
import com.osfans.trime.ui.common.applyDelegateSections
import kotlinx.coroutines.launch

class KeyboardSettingsFragment : PreferenceDelegateFragment(AppPrefs.defaultInstance().keyboard) {

    override fun onPreferenceUiCreated(screen: PreferenceScreen) {
        screen.findPreference<Preference>("custom_sound_effect_name")?.apply {
            setOnPreferenceClickListener {
                lifecycleScope.launch {
                    SoundEffectPickerDialog.build(lifecycleScope, requireContext())
                        .show()
                }
                true
            }
        }
        screen.applyDelegateSections(
            listOf(
                DelegateSection(
                    title = "键盘布局",
                    subtitle = "横屏键盘形态、悬浮键盘与空格键拆分",
                    keys = listOf(
                        "keyboard_landscape_mode",
                        "auto_float_landscape",
                        "floating_sync_input",
                        "floating_sync_input_font_size",
                        "floating_sync_input_position",
                        "keyboard_split_space",
                    ),
                ),
                DelegateSection(
                    title = "按键外观与反馈",
                    subtitle = "光标、候选栏、音效、振动、语音与按键气泡",
                    keys = listOf(
                        "use_soft_cursor",
                        "hide_input_bar",
                        "toolbar_handle_alpha",
                        "sound_on_keypress",
                        "sound_volume",
                        "custom_sound_effect_enabled",
                        "custom_sound_effect_name",
                        "vibrate_on_key_press",
                        "vibrate_on_key_release",
                        "vibrate_on_key_repeat",
                        "vibration_duration",
                        "vibration_amplitude",
                        "speak_on_keypress",
                        "speak_on_commit",
                        "show_key_popup",
                        "expand_keypress_area",
                    ),
                ),
                DelegateSection(
                    title = "手势与按键时序",
                    subtitle = "滑动手势的阈值与长按、双击、连发的时间",
                    keys = listOf(
                        "key_swipe_travel",
                        "key_swipe_velocity",
                        "key_long_press_timeout",
                        "key_repeat_interval",
                        "key_double_tap_timeout",
                        "key_slide_step_size",
                    ),
                ),
                DelegateSection(
                    title = "组合键与候选栏",
                    subtitle = "横排候选与 Ctrl/Shift 组合键的行为",
                    keys = listOf(
                        "horizontal_candidate_mode",
                        "max_span_count",
                        "hook_ctrl_a",
                        "hook_ctrl_cv",
                        "hook_ctrl_lr",
                        "hook_ctrl_zy",
                        "hook_shift_space",
                        "hook_shift_num",
                        "hook_shift_symbol",
                        "hook_shift_arrow",
                    ),
                ),
            ),
        )
        bindHandleAlphaVisibility(screen)
        bindSyncInputVisibility(screen)
        screen.addDelegateRestoreAll()
    }

    /**
     * 「隐藏输入工具栏」与「把手不透明度」两行联动：开关打开才展开滑条，
     * 开关关闭时整行收起；设置页与输入法里的「工具栏设置」共用同一份偏好。
     */
    private var hideBarPrefs: android.content.SharedPreferences? = null
    private var handleAlphaPref: Preference? = null
    private val hideBarListener =
        android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == AppPrefs.Keyboard.HIDE_INPUT_BAR) {
                handleAlphaPref?.isVisible = AppPrefs.defaultInstance().keyboard.hideInputBar.getValue()
            }
        }

    private fun bindHandleAlphaVisibility(screen: PreferenceScreen) {
        handleAlphaPref = screen.findPreference("toolbar_handle_alpha")
        handleAlphaPref?.isVisible = AppPrefs.defaultInstance().keyboard.hideInputBar.getValue()
        val sp = screen.sharedPreferences ?: return
        hideBarPrefs = sp
        sp.registerOnSharedPreferenceChangeListener(hideBarListener)
    }

    /**
     * 「悬浮同步输入框」的字号和位置两行只在开关打开时显示。
     */
    private var syncInputPrefs: android.content.SharedPreferences? = null
    private var syncInputFontSizePref: Preference? = null
    private var syncInputPositionPref: Preference? = null
    private val syncInputListener =
        android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == AppPrefs.Keyboard.FLOATING_SYNC_INPUT) {
                val visible = AppPrefs.defaultInstance().keyboard.floatingSyncInput.getValue()
                syncInputFontSizePref?.isVisible = visible
                syncInputPositionPref?.isVisible = visible
            }
        }

    private fun bindSyncInputVisibility(screen: PreferenceScreen) {
        val visible = AppPrefs.defaultInstance().keyboard.floatingSyncInput.getValue()
        syncInputFontSizePref = screen.findPreference("floating_sync_input_font_size")
        syncInputPositionPref = screen.findPreference("floating_sync_input_position")
        syncInputFontSizePref?.isVisible = visible
        syncInputPositionPref?.isVisible = visible
        val sp = screen.sharedPreferences ?: return
        syncInputPrefs = sp
        sp.registerOnSharedPreferenceChangeListener(syncInputListener)
    }

    override fun onDestroyView() {
        hideBarPrefs?.unregisterOnSharedPreferenceChangeListener(hideBarListener)
        hideBarPrefs = null
        handleAlphaPref = null
        syncInputPrefs?.unregisterOnSharedPreferenceChangeListener(syncInputListener)
        syncInputPrefs = null
        syncInputFontSizePref = null
        syncInputPositionPref = null
        super.onDestroyView()
    }
}
