/*
 * SPDX-FileCopyrightText: 2025 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.actions.practice

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber

/**
 * 一道练习题。
 *
 * - [hanzi] 要打的字；[pinyin] 带调拼音（给人看）；[plain] 无调拼音（键的一部分）
 * - [dp] 双拼码（2 码），[aux] 该字全部合法辅助码（可能有多个，任一命中即算对）
 * - [split] 字形拆分（按辅助码方案各不同；多拆分用「｜」连接，如 `日疋｜日龰`）
 */
data class PracticeEntry(
    val hanzi: String,
    val pinyin: String,
    val plain: String,
    /** 双拼码：主码在前；零声母 2 键音节会有第二个「全拼」写法（如 `["aj","an"]`）。 */
    val dp: List<String>,
    val aux: List<String>,
    val split: String = "",
) {
    /** 双拼模式：主码（展示与逐格着色用）。 */
    val dpCode: String get() = dp.firstOrNull().orEmpty()

    /**
     * 辅助码模式：只要 2 码，**不再与双拼码绑定**。
     *
     * 多组辅码时这里取第一组（展示用）；判定见 [accept]——任一组打对都算对。
     */
    val auxCode: String get() = aux.firstOrNull() ?: dpCode

    /** 辅助码模式下与已输入前缀匹配的那一组（找不到就退回第一组）。 */
    fun bestAux(typed: String): String =
        aux.firstOrNull { it.startsWith(typed) } ?: aux.firstOrNull() ?: dpCode

    /** 双拼模式下与已输入前缀匹配的那一码（找不到就退回主码）。 */
    fun bestDp(typed: String): String =
        dp.firstOrNull { it.startsWith(typed) } ?: dpCode

    /** 双拼的次码（零声母 2 键音节才有），用于提示「或 an」。 */
    val dpAlts: List<String> get() = if (dp.size > 1) dp.drop(1) else emptyList()

    /** 双拼比 2 码；辅助码**等于任一组**辅码就算对。 */
    fun accept(typed: String, needAux: Boolean): Boolean =
        if (needAux) aux.any { it == typed } else dp.any { it == typed }

    /** 还可能是正确答案的前缀（用于「继续打字」判定）。 */
    fun prefixOk(typed: String, needAux: Boolean): Boolean =
        if (needAux) aux.any { it.startsWith(typed) } else dp.any { it.startsWith(typed) }
}

/**
 * 练习题库：从 assets 读三张表并拼成题目列表。
 *
 * 数据由 `tools/practice/gen_practice_data.py` 生成：
 * - `practice/zh_core.json` 字频前 2000（含汉字 / 带调拼音 / 无调拼音 / 权重 / 名次）
 * - `practice/dp/<scheme>.json`  `"汉字|无调拼音" -> 双拼码`
 * - `practice/auxcode/<variant>.json` `"汉字|无调拼音" -> [辅助码…]`
 * - `practice/splits/<variant>.json` `"汉字" -> 拆分`（按辅助码方案各一份，多拆分用「｜」）
 */
/** 一个可选方案：id、给人看的名字、是否已逐字校验过。 */
data class PracticeOption(val id: String, val title: String, val verified: Boolean)

object PracticeRepository {
    private const val DIR = "practice"

    private val cache = HashMap<String, List<PracticeEntry>>()

    /**
     * 双拼方案清单。
     *
     * 不写死：扫 `assets/practice/dp/` 里实际存在的 json，名字取 `meta.json` 的 `schemes.<id>.name`，
     * 生成器以后多出方案，设置页会自动多出一项。
     */
    fun dpOptions(context: Context): List<PracticeOption> = options(context, "dp", "schemes", DP_ORDER)

    /**
     * 辅助码方案清单（同时决定「拆分」用哪一份）。
     *
     * 扫 `assets/practice/splits/`，名字取 `meta.json` 的 `aux.<id>.name`。
     */
    fun auxOptions(context: Context): List<PracticeOption> = options(context, "splits", "aux", AUX_ORDER)

    private fun options(
        context: Context,
        sub: String,
        metaKey: String,
        order: List<String>,
    ): List<PracticeOption> {
        val section = runCatching {
            JSONObject(read(context, "$DIR/meta.json")).optJSONObject(metaKey)
        }.getOrNull()
        return idsOf(context, sub, order).map { id ->
            val obj = section?.optJSONObject(id)
            PracticeOption(
                id = id,
                title = obj?.optString("name").orEmpty().ifEmpty { id },
                verified = obj?.optBoolean("verified", false) ?: false,
            )
        }
    }

    /** assets 目录里真实存在的 `<id>.json`；[order] 里列过的排前面，其余按字母序补在后面。 */
    private fun idsOf(context: Context, sub: String, order: List<String>): List<String> {
        val found = runCatching {
            context.assets.list("$DIR/$sub")?.toList().orEmpty()
        }.getOrDefault(emptyList())
            .filter { it.endsWith(".json") }
            .map { it.removeSuffix(".json") }
            .toSet()
        if (found.isEmpty()) return order // 资源读不到时退回固定顺序，避免页面空掉
        return order.filter { it in found } + found.filter { it !in order }.sorted()
    }

    fun entries(
        context: Context,
        scheme: String = PracticePrefs.scheme,
        auxVariant: String = PracticePrefs.auxVariant,
        needAux: Boolean = PracticePrefs.isAuxMode,
    ): List<PracticeEntry> {
        val key = "$scheme|$auxVariant|$needAux"
        cache[key]?.let { return it }
        val list = runCatching { load(context, scheme, auxVariant, needAux) }
            .onFailure { Timber.w(it, "practice: load failed") }
            .getOrDefault(emptyList())
        cache[key] = list
        Timber.d("practice: loaded ${list.size} entries scheme=$scheme aux=$auxVariant needAux=$needAux")
        return list
    }

    fun clear() = cache.clear()

    private fun load(
        context: Context,
        scheme: String,
        auxVariant: String,
        @Suppress("UNUSED_PARAMETER") needAux: Boolean,
    ): List<PracticeEntry> {
        val core = JSONArray(read(context, "$DIR/zh_core.json"))
        val dpMap = readObject(context, "$DIR/dp/$scheme.json")
        // 辅码必须**总是**加载：胶囊可以在运行时切模式，若此时 aux 为空，判定（accept）永远 false，
        // 而着色（bestAux 兜底 dpCode）却会变绿 → 表现为「格子绿了但不跳下一题」。
        val auxMap = readObject(context, "$DIR/auxcode/$auxVariant.json")
        // 拆分随辅助码方案不同（小鹤 / 自然码 …），只按 variant 取，不按双拼方案取
        val splitMap = readObject(context, "$DIR/splits/$auxVariant.json")

        val out = ArrayList<PracticeEntry>(core.length())
        for (i in 0 until core.length()) {
            val obj = core.optJSONObject(i) ?: continue
            val hanzi = obj.optString("h")
            val pinyin = obj.optString("p")
            val plain = obj.optString("pn")
            if (hanzi.isEmpty() || plain.isEmpty()) continue
            val key = "$hanzi|$plain"
            val dp = dpCodes(dpMap, key)
            if (dp.isEmpty()) continue
            val aux = ArrayList<String>()
            val arr = auxMap.optJSONArray(key)
            if (arr != null) {
                for (k in 0 until arr.length()) {
                    val a = arr.optString(k)
                    if (a.isNotEmpty()) aux.add(a)
                }
            }
            out.add(PracticeEntry(hanzi, pinyin, plain, dp, aux, splitMap.optString(hanzi)))
        }
        return out
    }

    /**
     * 双拼码：单码存字符串、多码存数组（零声母 2 键音节有「方案码 + 全拼」两种写法）。
     *
     * 只收长度 2 的码；数组里第一个是主码。
     */
    private fun dpCodes(map: JSONObject, key: String): List<String> {
        val arr = map.optJSONArray(key)
        if (arr != null) {
            val out = ArrayList<String>(arr.length())
            for (i in 0 until arr.length()) {
                val v = arr.optString(i)
                if (v.length == 2) out.add(v)
            }
            return out
        }
        val one = map.optString(key)
        return if (one.length == 2) listOf(one) else emptyList()
    }

    private fun read(context: Context, path: String): String =
        context.assets.open(path).bufferedReader().use { it.readText() }

    private fun readObject(context: Context, path: String): JSONObject =
        runCatching { JSONObject(read(context, path)) }.getOrDefault(JSONObject())

    /** 界面里的默认先后顺序（跟生成器里 SCHEMES / AUX_IDS 一致，别随手改）。 */
    private val DP_ORDER = listOf("flypy", "zrm", "sogou", "mspy", "znabc", "ziguang", "gbpy", "sdpy")
    private val AUX_ORDER =
        listOf("flypy", "zrm", "wx", "shouyou", "shyplus", "tiger", "moqi", "wubi", "hanxin")
}
