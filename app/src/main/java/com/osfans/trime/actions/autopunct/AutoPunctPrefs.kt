/*
 * SPDX-FileCopyrightText: 2026 BambooIME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.actions.autopunct

import android.content.Context
import android.content.SharedPreferences
import com.osfans.trime.TrimeApplication

/**
 * 「自动标点」的偏好。独立一个 SP 文件，和别的功能互不影响。
 */
object AutoPunctPrefs {
    private const val FILE = "bamboo_autopunct"
    private const val K_ENABLED = "enabled"
    private const val K_ENDERS = "enders"
    private const val K_FALLBACK = "fallback_hanzi"
    private const val K_FALLBACK_ENABLED = "fallback_enabled"
    private const val K_MIN = "min_hanzi"
    private const val K_MAX = "max_hanzi"

    /** 默认段界：句末标点 + 换行。 */
    val DEFAULT_ENDERS: Set<String> = linkedSetOf("。", "？", "！", "?", "!", "\n")

    /** 「≥N 汉字无标点」兜底的默认值。 */
    const val DEFAULT_FALLBACK_HANZI = 60

    private var sp: SharedPreferences? = null

    fun init(context: Context) {
        sp = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    }

    private fun p(): SharedPreferences {
        sp?.let { return it }
        val ctx = TrimeApplication.getInstance()
        return ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).also { sp = it }
    }

    var enabled: Boolean
        get() = p().getBoolean(K_ENABLED, false)
        set(value) {
            p().edit().putBoolean(K_ENABLED, value).apply()
        }

    var enders: Set<String>
        get() = p().getStringSet(K_ENDERS, null)?.toSet() ?: DEFAULT_ENDERS
        set(value) {
            p().edit().putStringSet(K_ENDERS, value).apply()
        }

    /** 0 = 关闭「≥N 汉字无标点」兜底。 */
    var fallbackHanzi: Int
        get() = p().getInt(K_FALLBACK, DEFAULT_FALLBACK_HANZI)
        set(value) {
            p().edit().putInt(K_FALLBACK, value).apply()
        }

    /**
     * 「≥N 汉字无标点」兜底开关，默认关闭。
     *
     * 关闭时只在用户手打断句符号（或刚上屏的文本里带断句符号）时补标点；
     * 打开后才按 [fallbackHanzi] 的字数自动补。
     */
    var fallbackEnabled: Boolean
        get() = p().getBoolean(K_FALLBACK_ENABLED, false)
        set(value) {
            p().edit().putBoolean(K_FALLBACK_ENABLED, value).apply()
        }

    var minHanzi: Int
        get() = p().getInt(K_MIN, 2)
        set(value) {
            p().edit().putInt(K_MIN, value).apply()
        }

    var maxHanzi: Int
        get() = p().getInt(K_MAX, 200)
        set(value) {
            p().edit().putInt(K_MAX, value).apply()
        }
}
