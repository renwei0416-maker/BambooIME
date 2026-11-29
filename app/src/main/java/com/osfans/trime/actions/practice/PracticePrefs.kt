/*
 * SPDX-FileCopyrightText: 2025 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.actions.practice

import android.content.Context
import android.content.SharedPreferences
import com.osfans.trime.TrimeApplication
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 双拼及辅助码练习的偏好。
 *
 * 刻意用独立的 SharedPreferences 文件，避免动巨大的 AppPrefs；
 * 三个字段都是「练习自己的」状态，关掉开关后不影响任何打字行为。
 */
object PracticePrefs {
    private const val SP_NAME = "bamboo_practice"
    private const val KEY_ENABLED = "practice_enabled"
    private const val KEY_SCHEME = "practice_scheme"
    private const val KEY_MODE = "practice_mode"
    private const val KEY_AUX = "practice_aux_variant"
    private const val KEY_SHOW_HINT = "practice_show_hint"
    private const val KEY_ORDER = "practice_order"

    /** 任何页面改了这些键，都通知订阅者（设置页 / 功能面板据此实时同步）。 */
    private val WATCHED_KEYS = setOf(KEY_ENABLED, KEY_SCHEME, KEY_MODE, KEY_AUX, KEY_SHOW_HINT, KEY_ORDER)

    const val MODE_DP = "dp"
    const val MODE_AUX = "aux"

    const val SCHEME_FLYPY = "flypy"
    const val AUX_FLYPY = "flypy"

    /** 出题顺序：[ORDER_FREQ] 按字频从高到低；[ORDER_RANDOM] 随机。 */
    const val ORDER_FREQ = "freq"
    const val ORDER_RANDOM = "random"

    private var sp: SharedPreferences? = null

    fun init(context: Context) {
        sp = context.getSharedPreferences(SP_NAME, Context.MODE_PRIVATE)
    }

    private fun p(): SharedPreferences? =
        sp ?: runCatching {
            TrimeApplication.getInstance().getSharedPreferences(SP_NAME, Context.MODE_PRIVATE)
        }.getOrNull()?.also { sp = it }

    private val watchers = CopyOnWriteArrayList<(String) -> Unit>()
    private var spWatcher: SharedPreferences.OnSharedPreferenceChangeListener? = null

    /** 订阅练习偏好变更；回调在 SharedPreferences 的线程上触发，UI 侧请自行 post 到主线程。 */
    fun addWatcher(watcher: (String) -> Unit) {
        if (!watchers.contains(watcher)) watchers.add(watcher)
        attachSpWatcher()
    }

    fun removeWatcher(watcher: (String) -> Unit) {
        watchers.remove(watcher)
    }

    private fun attachSpWatcher() {
        if (spWatcher != null) return
        val prefs = p() ?: return
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key !in WATCHED_KEYS) return@OnSharedPreferenceChangeListener
            watchers.forEach { runCatching { it(key) } }
        }
        runCatching { prefs.registerOnSharedPreferenceChangeListener(listener) }
            .onSuccess { spWatcher = listener }
    }

    var enabled: Boolean
        get() = p()?.getBoolean(KEY_ENABLED, false) ?: false
        set(value) {
            p()?.edit()?.putBoolean(KEY_ENABLED, value)?.apply()
        }

    /** 双拼方案 slug，与 assets/practice/dp/<slug>.json 对应。 */
    var scheme: String
        get() = p()?.getString(KEY_SCHEME, SCHEME_FLYPY) ?: SCHEME_FLYPY
        set(value) {
            p()?.edit()?.putString(KEY_SCHEME, value)?.apply()
        }

    /** [MODE_DP] 只练双拼；[MODE_AUX] 双拼 + 辅助码。 */
    var mode: String
        get() = p()?.getString(KEY_MODE, MODE_DP) ?: MODE_DP
        set(value) {
            p()?.edit()?.putString(KEY_MODE, value)?.apply()
        }

    /** 辅助码变体 slug，与 assets/practice/auxcode/<slug>.json 对应。 */
    var auxVariant: String
        get() = p()?.getString(KEY_AUX, AUX_FLYPY) ?: AUX_FLYPY
        set(value) {
            p()?.edit()?.putString(KEY_AUX, value)?.apply()
        }

    /**
     * 是否常驻显示提示（题目下方直接给出该字的双拼码 / 全部辅助码）。
     *
     * 默认关：先自己按，按不出来再点「提示」。
     */
    var showHint: Boolean
        get() = p()?.getBoolean(KEY_SHOW_HINT, false) ?: false
        set(value) {
            p()?.edit()?.putBoolean(KEY_SHOW_HINT, value)?.apply()
        }

    /** 出题顺序，默认按字频（第 1 题是最常用字）。 */
    var order: String
        get() = p()?.getString(KEY_ORDER, ORDER_FREQ) ?: ORDER_FREQ
        set(value) {
            p()?.edit()?.putString(KEY_ORDER, value)?.apply()
        }

    val isAuxMode: Boolean get() = mode == MODE_AUX
}
