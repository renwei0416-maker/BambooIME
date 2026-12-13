/*
 * SPDX-FileCopyrightText: 2026 BambooIME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.prefs

import android.content.Context
import android.content.SharedPreferences

/**
 * 「拼音纠错」偏好。
 *
 * 这里只存意图（各项开关、强度、全拼/双拼），真正生效的规则由
 * [com.osfans.trime.actions.correction.CorrectionManager] 在用户点「应用并部署」时
 * 写进当前方案的 `<schema>.custom.yaml`，再重启 Rime 部署。
 *
 * 机制与 CyIME 对齐：邻键 / 顺序两类容错各自一个开关，
 * 强度是 5 档的 `correction_lead_bias`（自然对数，越大越"不抢第一"）。
 */
object CorrectionPrefs {
    private const val FILE = "pinyin_correction"

    const val MODE_AUTO = "auto"
    const val MODE_FULL = "full"
    const val MODE_DOUBLE = "double"

    /** 与 `assets/practice/dp` 里的 8 套双拼一致。 */
    val DOUBLE_SCHEMES: Map<String, String> = linkedMapOf(
        "flypy" to "小鹤双拼",
        "zrm" to "自然码",
        "sogou" to "搜狗双拼",
        "mspy" to "微软双拼",
        "znabc" to "智能ABC",
        "ziguang" to "紫光双拼",
        "gbpy" to "国标双拼",
        "sdpy" to "首道双拼",
    )

    /** 与 CyIME「邻键纠错强度」一致的 5 档，值是写进引擎的自然对数。 */
    val LEAD_BIAS_LEVELS: Map<String, Double> = linkedMapOf(
        "不抢第一" to 99.0,
        "很保守" to 4.6,
        "保守" to 2.3,
        "标准" to 1.5,
        "积极" to -2.3,
    )

    private const val DEFAULT_LEAD_INDEX = 2

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean("enabled", false)

    fun setEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("enabled", value).apply()
    }

    fun mode(context: Context): String = prefs(context).getString("mode", MODE_AUTO) ?: MODE_AUTO

    fun setMode(context: Context, value: String) {
        prefs(context).edit().putString("mode", value).apply()
    }

    fun doubleScheme(context: Context): String =
        prefs(context).getString("double_scheme", "flypy") ?: "flypy"

    fun setDoubleScheme(context: Context, value: String) {
        prefs(context).edit().putString("double_scheme", value).apply()
    }

    /** 邻键纠错：全拼/双拼共用的邻键替换总开关。默认开。 */
    fun neighborsEnabled(context: Context): Boolean =
        prefs(context).getBoolean("neighbors", true)

    fun setNeighborsEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("neighbors", value).apply()
    }

    /** 顺序纠错：两个字母打反（shenem -> 什么）。默认开。 */
    fun transposition(context: Context): Boolean =
        prefs(context).getBoolean("transposition", true)

    fun setTransposition(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("transposition", value).apply()
    }

    /** 顺序纠错收紧度：0 宽松 / 1 标准 / 2 严格，对应引擎的 `correction_transpose_level`。 */
    val TRANSPOSE_LEVELS: Map<String, Int> = linkedMapOf(
        "宽松" to 0,
        "标准" to 1,
        "严格" to 2,
    )

    fun transposeLevel(context: Context): Int =
        prefs(context).getInt("transpose_level", 1).coerceIn(0, TRANSPOSE_LEVELS.size - 1)

    fun setTransposeLevel(context: Context, value: Int) {
        prefs(context).edit().putInt("transpose_level", value.coerceIn(0, TRANSPOSE_LEVELS.size - 1)).apply()
    }

    /** 0..4 对应 [LEAD_BIAS_LEVELS] 的顺序。 */
    fun leadLevel(context: Context): Int =
        prefs(context).getInt("lead_level", DEFAULT_LEAD_INDEX)

    fun setLeadLevel(context: Context, value: Int) {
        prefs(context).edit().putInt("lead_level", value).apply()
    }

    fun leadBias(context: Context): Double =
        LEAD_BIAS_LEVELS.values.elementAtOrNull(leadLevel(context)) ?: 2.3

    /** 最近一次写入过的方案，避免重复部署同一个方案。 */
    fun appliedSchema(context: Context): String? =
        prefs(context).getString("applied_schema", null)

    fun markApplied(context: Context, schemaId: String) {
        prefs(context).edit().putString("applied_schema", schemaId).apply()
    }
}
