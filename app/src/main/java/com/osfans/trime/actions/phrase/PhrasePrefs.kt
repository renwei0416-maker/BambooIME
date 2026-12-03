/*
 * SPDX-FileCopyrightText: 2026 BambooIME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.actions.phrase

import android.content.Context
import android.content.SharedPreferences
import com.osfans.trime.TrimeApplication

/**
 * 「自定义短语」的开关（独立 SharedPreferences：`bamboo_phrase`）。
 *
 * 与词库/方案完全解耦：改完立即生效，不用部署、不用重启输入法。
 */
object PhrasePrefs {
    private const val FILE = "bamboo_phrase"

    private var sp: SharedPreferences? = null

    fun init(context: Context) {
        if (sp == null) {
            sp = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        }
    }

    private fun p(): SharedPreferences =
        sp ?: TrimeApplication.getInstance()
            .getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .also { sp = it }

    /** 总开关。默认打开；关着的时候候选链路一个字节都不变。 */
    var enabled: Boolean
        get() = p().getBoolean("enabled", true)
        set(value) = p().edit().putBoolean("enabled", value).apply()
}
