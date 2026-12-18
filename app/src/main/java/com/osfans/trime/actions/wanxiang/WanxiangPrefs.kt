/*
 * SPDX-FileCopyrightText: 2025 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.actions.wanxiang

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.osfans.trime.BuildConfig

/**
 * 万象拼音方案的用户偏好（独立于设置界面存的文件，只放「要写进 custom 的那几个值」）。
 *
 * 口径：
 *  * **一律以官方默认为默认值**，三套方案（`wanxiang` / `wanxiang_t9` / `wanxiang_pro`）各存一份；
 *  * 辅助码、键盘形态、编码方式仍归「输入方案配置向导」管；
 *  * 旧的全局键（[KEY_PAGE_SIZE] 等）仅用于一次性迁移到按方案的新键。
 */
object WanxiangPrefs {
    private const val SP = "bamboo_wanxiang"
    private lateinit var p: SharedPreferences
    private lateinit var app: Context

    // ---- 布局：26 / 18 / 14 / 9
    const val LAYOUT_26 = 26
    const val LAYOUT_18 = 18
    const val LAYOUT_14 = 14
    const val LAYOUT_9 = 9

    // ---- 编码方式
    const val ENCODE_QUANPIN = "quanpin"
    const val ENCODE_SHUANGPIN = "shuangpin"

    // ---- 编码区显示方式（只影响显示，不改变输入）
    const val CODE_DISPLAY_ORIGINAL = "original"
    const val CODE_DISPLAY_QUANPIN = "quanpin"
    const val CODE_DISPLAY_SHUANGPIN = "shuangpin"
    val CODE_DISPLAYS = listOf(CODE_DISPLAY_ORIGINAL, CODE_DISPLAY_QUANPIN, CODE_DISPLAY_SHUANGPIN)
    val CODE_DISPLAY_LABELS = listOf("原编码", "全拼", "双拼码")

    // ---- 辅助码
    const val AUX_NONE = 0
    const val AUX_DIRECT = 1
    const val AUX_INDIRECT = 2

    // ---- 「打不出字」时那张一次性提示卡的状态（0 未看过 / 1 选了去配置或× / 2 选了自己配置）
    const val HINT_NONE = 0
    const val HINT_DISMISSED = 1
    const val HINT_SELF_CONFIG = 2

    /** 双拼方案（必须是 `wanxiang_algebra.yaml` 里 `pro:` 下的节点名，不含「全拼」）。 */
    val SCHEMES = listOf(
        "小鹤双拼", "自然码", "搜狗双拼", "微软双拼", "智能ABC", "紫光双拼", "拼音加加",
        "国标双拼", "乱序17", "蓝天双拼", "大牛双拼", "首道双拼", "万象双拼",
    )

    /** 模糊音键名（对应 `wanxiang_algebra:/模糊音_<key>`）。 */
    val FUZZY_KEYS = listOf("nl", "ry", "hf", "rl", "kg", "en_eng", "in_ing", "c_ch", "z_zh", "s_sh")
    val FUZZY_LABELS = mapOf(
        "nl" to "n / l", "ry" to "r / l", "hf" to "h / f", "rl" to "r / l 混",
        "kg" to "k / g", "en_eng" to "en / eng", "in_ing" to "in / ing",
        "c_ch" to "c / ch", "z_zh" to "z / zh", "s_sh" to "s / sh",
    )

    private const val KEY_LAYOUT = "layout"
    private const val KEY_AUTO_LAYOUT_SYNC = "auto_layout_sync"
    private const val KEY_RESTORE_KEYBOARD = "restore_keyboard"
    private const val KEY_LAST_KEYBOARD = "last_keyboard"
    private const val KEY_REMEMBER_KEYBOARD = "remember_keyboard_per_schema"

    /** 按方案存键盘 id：`keyboard_by_schema_<schemaId>`，与万象的 last_keyboard 互不影响。 */
    private const val KEY_KEYBOARD_BY_SCHEMA = "keyboard_by_schema_"
    private const val KEY_PANEL_LONG_PRESS = "panel_long_press"
    private const val KEY_PANEL_ACTIONS = "panel_actions"
    private const val KEY_ENCODE = "encode"
    private const val KEY_SCHEME = "scheme"
    private const val KEY_CODE_DISPLAY = "code_display"
    private const val KEY_AUX = "aux"
    private const val KEY_PAGE_SIZE = "page_size"
    private const val KEY_USER_DICT = "user_dict"
    private const val KEY_CONTEXTUAL = "contextual"
    private const val KEY_FUZZY = "fuzzy"
    private const val KEY_WIZARD_DONE = "wizard_done"
    private const val KEY_WIZARD_AUTO_SHOWN = "wizard_auto_shown"
    private const val KEY_HINT_STATE = "first_run_hint"
    private const val KEY_HINT_STAMP = "first_run_hint_stamp"
    private const val KEY_APPLIED = "applied_signature"
    private const val KEY_DOWNLOAD_BASE = "download_base"
    private const val KEY_HIDE_NUMBER_ROW = "hide_number_row"

    private const val KEY_T9_PAGE_SIZE = "t9_page_size"
    private const val KEY_T9_USER_DICT = "t9_user_dict"
    private const val KEY_T9_CONTEXTUAL = "t9_contextual"

    fun init(context: Context) {
        if (::p.isInitialized) return
        app = context.applicationContext
        p = app.getSharedPreferences(SP, Context.MODE_PRIVATE)
    }

    /** 初始化完成没有。引擎线程回调里用，没初始化就什么都别做。 */
    fun isReady(): Boolean = ::p.isInitialized

    private fun ready(): SharedPreferences {
        // 兜底：正常路径是 Rime 启动时 init；但「没给存储权限 → Rime 没起来 → 用户直接进万象页」
        // 这条路上没人 init，以前会直接 check 失败崩掉，这里补一次懒初始化。
        if (!::p.isInitialized) init(com.osfans.trime.TrimeApplication.getInstance())
        return p
    }

    /** 整份快照。向导用它做「取消了就还原」。 */
    fun snapshotAll(): Map<String, *> = HashMap(ready().all)

    /** 用快照整体覆盖（清空后写回）。 */
    fun restoreAll(map: Map<String, *>) {
        ready().edit {
            clear()
            map.forEach { (k, v) ->
                when (v) {
                    is String -> putString(k, v)
                    is Int -> putInt(k, v)
                    is Long -> putLong(k, v)
                    is Float -> putFloat(k, v)
                    is Boolean -> putBoolean(k, v)
                    is Set<*> -> putStringSet(k, v.map { it.toString() }.toSet())
                }
            }
        }
    }

    var layout: Int
        get() = ready().getInt(KEY_LAYOUT, LAYOUT_26)
        // commit 同步落盘：切换键盘后马上会触发部署/重启，崩溃或进程被杀时 apply 的异步写入会丢
        set(v) = ready().edit(commit = true) { putInt(KEY_LAYOUT, v) }

    /** 切到不同键位布局时自动改写 Base/Pro 主方案的转写并部署（默认关）。 */
    var autoLayoutSync: Boolean
        get() = ready().getBoolean(KEY_AUTO_LAYOUT_SYNC, false)
        set(v) = ready().edit { putBoolean(KEY_AUTO_LAYOUT_SYNC, v) }

    /**
     * 进输入框时是否按 [layout] 把键盘形态恢复回来（默认开）。
     *
     * 关掉之后完全不管键盘，用户手动切了就保持手动的。
     */
    var restoreKeyboard: Boolean
        get() = ready().getBoolean(KEY_RESTORE_KEYBOARD, true)
        set(v) = ready().edit { putBoolean(KEY_RESTORE_KEYBOARD, v) }

    /**
     * 用户上次主动切的键盘 id（`default` / `qijian` / `xiaohe` / `wanxiang_*` …）。
     *
     * 主题里所有键盘都是 `lock = false`，[com.osfans.trime.ime.keyboard.KeyboardWindow]
     * 重建时只会回落 `default`，所以自己记一份；空串表示「没记过」。
     */
    var lastKeyboard: String
        get() = ready().getString(KEY_LAST_KEYBOARD, "").orEmpty()
        // 同 layout：用户切完键盘可能立刻部署/崩溃，必须同步落盘
        set(v) = ready().edit(commit = true) { putString(KEY_LAST_KEYBOARD, v) }

    /**
     * 是否按方案分别记住用户手动切的键盘（默认开）。
     *
     * 万象三套方案一直走 [layout] / [lastKeyboard]；开关只决定「其它方案」要不要用
     * 按方案的通用表 —— 开着时每个方案各记各的，切方案不串味。
     */
    var rememberKeyboardPerSchema: Boolean
        get() = ready().getBoolean(KEY_REMEMBER_KEYBOARD, true)
        set(v) = ready().edit { putBoolean(KEY_REMEMBER_KEYBOARD, v) }

    /** 某个方案下用户手动切的键盘 id；没记过返回空串。 */
    fun keyboardOfSchema(schemaId: String): String {
        if (schemaId.isEmpty()) return ""
        return ready().getString(KEY_KEYBOARD_BY_SCHEMA + schemaId, "").orEmpty()
    }

    /** 记下某个方案下用户手动切的键盘 id（只在 [rememberKeyboardPerSchema] 开着时由调用方写）。 */
    fun rememberKeyboardOfSchema(
        schemaId: String,
        keyboardId: String,
    ) {
        if (schemaId.isEmpty() || keyboardId.isEmpty()) return
        ready().edit(commit = true) { putString(KEY_KEYBOARD_BY_SCHEMA + schemaId, keyboardId) }
    }

    /** 长按切换键是否打开我们的「键盘与方案」面板（默认开）。 */
    var panelOnLongPress: Boolean
        get() = ready().getBoolean(KEY_PANEL_LONG_PRESS, true)
        set(v) = ready().edit { putBoolean(KEY_PANEL_LONG_PRESS, v) }

    /** 面板里是否显示「手写 / 拍照 / AI / 剪贴板」这一行（默认开）。 */
    var panelShowActions: Boolean
        get() = ready().getBoolean(KEY_PANEL_ACTIONS, true)
        set(v) = ready().edit { putBoolean(KEY_PANEL_ACTIONS, v) }

    var encode: String
        get() = ready().getString(KEY_ENCODE, ENCODE_QUANPIN).orEmpty()
        set(v) = ready().edit { putString(KEY_ENCODE, v) }

    var scheme: String
        get() = ready().getString(KEY_SCHEME, SCHEMES.first()).orEmpty()
        set(v) = ready().edit { putString(KEY_SCHEME, v) }

    /** 编码区显示方式：原编码（默认，保持现有行为）/ 全拼 / 双拼码。 */
    var codeDisplay: String
        get() {
            val saved = ready().getString(KEY_CODE_DISPLAY, CODE_DISPLAY_ORIGINAL).orEmpty()
            return if (saved in CODE_DISPLAYS) saved else CODE_DISPLAY_ORIGINAL
        }
        set(v) = ready().edit {
            putString(KEY_CODE_DISPLAY, if (v in CODE_DISPLAYS) v else CODE_DISPLAY_ORIGINAL)
        }

    var aux: Int
        get() = ready().getInt(KEY_AUX, AUX_NONE)
        set(v) = ready().edit { putInt(KEY_AUX, v) }

    var pageSize: Int
        get() = ready().getInt(KEY_PAGE_SIZE, 6).coerceIn(3, 6)
        set(v) = ready().edit { putInt(KEY_PAGE_SIZE, v.coerceIn(3, 6)) }

    /** 用户词典/自动调频。官方默认 false，这里也默认 false。 */
    var userDict: Boolean
        get() = ready().getBoolean(KEY_USER_DICT, false)
        set(v) = ready().edit { putBoolean(KEY_USER_DICT, v) }

    /** 智能调频（上下文预测）。官方默认 false。 */
    var contextual: Boolean
        get() = ready().getBoolean(KEY_CONTEXTUAL, false)
        set(v) = ready().edit { putBoolean(KEY_CONTEXTUAL, v) }

    var fuzzy: Set<String>
        get() = ready().getStringSet(KEY_FUZZY, emptySet()).orEmpty().toSet()
        set(v) = ready().edit { putStringSet(KEY_FUZZY, v) }

    var wizardDone: Boolean
        get() = ready().getBoolean(KEY_WIZARD_DONE, false)
        set(v) = ready().edit { putBoolean(KEY_WIZARD_DONE, v) }

    /** 首次打开设置时是否已经自动弹过「输入方案配置向导」（弹过或跳过都为 true，不再骚扰）。 */
    var wizardAutoShown: Boolean
        get() = ready().getBoolean(KEY_WIZARD_AUTO_SHOWN, false)
        set(v) = ready().edit { putBoolean(KEY_WIZARD_AUTO_SHOWN, v) }

    /** 首次「打不出字」提示卡的状态，见 `HINT_*`。非 0 即不再弹。 */
    var hintState: Int
        get() {
            val saved = ready().getInt(KEY_HINT_STATE, HINT_NONE)
            if (saved == HINT_NONE) return HINT_NONE
            // debug 包：装了新版本就当成没提示过，方便反复测试这条提示
            if (BuildConfig.DEBUG) {
                val stamp = ready().getString(KEY_HINT_STAMP, "").orEmpty()
                if (stamp != hintStamp()) return HINT_NONE
            }
            return saved
        }
        set(v) = ready().edit {
            putInt(KEY_HINT_STATE, v)
            putString(KEY_HINT_STAMP, hintStamp())
        }

    /**
     * 方案包下载源前缀（可换国内镜像）。
     *
     * 空 = 用官方 GitHub；填了就按 `<前缀>/<文件名>` 拼。
     */
    var downloadBase: String
        get() = ready().getString(KEY_DOWNLOAD_BASE, "").orEmpty()
        set(v) = ready().edit { putString(KEY_DOWNLOAD_BASE, v.trim()) }

    /** 上次「应用并部署」时的状态指纹；与 [signature] 不等即表示「有未应用的改动」。 */
    var appliedSignature: String
        get() = ready().getString(KEY_APPLIED, "").orEmpty()
        set(v) = ready().edit { putString(KEY_APPLIED, v) }

    var t9PageSize: Int
        get() = ready().getInt(KEY_T9_PAGE_SIZE, 6).coerceIn(3, 6)
        set(v) = ready().edit { putInt(KEY_T9_PAGE_SIZE, v.coerceIn(3, 9)) }

    var t9UserDict: Boolean
        get() = ready().getBoolean(KEY_T9_USER_DICT, true)
        set(v) = ready().edit { putBoolean(KEY_T9_USER_DICT, v) }

    var t9Contextual: Boolean
        get() = ready().getBoolean(KEY_T9_CONTEXTUAL, false)
        set(v) = ready().edit { putBoolean(KEY_T9_CONTEXTUAL, v) }

    // ---- 按方案保存的设置（首屏 + 进阶），三套方案各一份
    private val SCHEMA_IDS = listOf(
        WANXIANG_SCHEMA_BASE_26,
        WANXIANG_SCHEMA_BASE_T9,
        WANXIANG_SCHEMA_PRO_26,
    )

    private fun schemaKey(schemaId: String, field: String): String = "schema_${schemaId}_$field"

    /** 旧全局键第一次迁移到某个方案；迁移完打标记，之后只读写按方案的新键。 */
    private fun ensureSchemaMigrated(schemaId: String) {
        val sp = ready()
        val marker = schemaKey(schemaId, "initialized")
        if (sp.getBoolean(marker, false)) return
        fun legacyInt(key: String, default: Int): Int = if (sp.contains(key)) sp.getInt(key, default) else default
        fun legacyBool(key: String, default: Boolean): Boolean = if (sp.contains(key)) sp.getBoolean(key, default) else default
        val editor = sp.edit()
        when (schemaId) {
            WANXIANG_SCHEMA_BASE_T9 -> {
                editor.putInt(schemaKey(schemaId, "page_size"), legacyInt(KEY_T9_PAGE_SIZE, 6).coerceIn(3, 6))
                editor.putBoolean(schemaKey(schemaId, "auto_frequency"), legacyBool(KEY_T9_USER_DICT, true))
                editor.putBoolean(schemaKey(schemaId, "contextual"), legacyBool(KEY_T9_CONTEXTUAL, false))
            }
            else -> {
                editor.putInt(schemaKey(schemaId, "page_size"), legacyInt(KEY_PAGE_SIZE, 6).coerceIn(3, 6))
                editor.putBoolean(
                    schemaKey(schemaId, "auto_frequency"),
                    legacyBool(KEY_USER_DICT, WanxiangSchemaDefaults.autoFrequencyDefault(schemaId)),
                )
                editor.putBoolean(schemaKey(schemaId, "contextual"), legacyBool(KEY_CONTEXTUAL, false))
                editor.putStringSet(
                    schemaKey(schemaId, "fuzzy"),
                    sp.getStringSet(KEY_FUZZY, emptySet())?.toSet() ?: emptySet(),
                )
            }
        }
        editor.putBoolean(marker, true).apply()
    }

    fun settingsFor(schemaId: String): WanxiangSchemaSettings {
        ensureSchemaMigrated(schemaId)
        val sp = ready()
        val d = WanxiangSchemaDefaults.defaults(schemaId)
        fun str(field: String, default: String): String = sp.getString(schemaKey(schemaId, field), default) ?: default
        val symbols = WanxiangSchemaDefaults.QUICK_SYMBOL_LETTERS.associateWith { letter ->
            val default = WanxiangSchemaDefaults.QUICK_SYMBOLS.getValue(letter)
            sp.getString(schemaKey(schemaId, "quick_sym_$letter"), default) ?: default
        }
        return WanxiangSchemaDefaults.normalize(
            schemaId,
            WanxiangSchemaSettings(
                pageSize = sp.getInt(schemaKey(schemaId, "page_size"), d.pageSize),
                autoFrequency = sp.getBoolean(schemaKey(schemaId, "auto_frequency"), d.autoFrequency),
                contextualSuggestions = sp.getBoolean(schemaKey(schemaId, "contextual"), d.contextualSuggestions),
                fuzzy = if (WanxiangSchemaDefaults.supportsFuzzy(schemaId)) {
                    sp.getStringSet(schemaKey(schemaId, "fuzzy"), d.fuzzy)?.toSet() ?: emptySet()
                } else {
                    emptySet()
                },
                tipsKey = str("tips_key", d.tipsKey),
                reverseKey = str("reverse_key", d.reverseKey),
                quickSymbolTrigger = str("quick_trigger", d.quickSymbolTrigger),
                quickSymbols = symbols,
                partialCommitEnabled = sp.getBoolean(
                    schemaKey(schemaId, "partial_commit"),
                    d.partialCommitEnabled,
                ),
                firstKey = str("first_key", d.firstKey),
                lastKey = str("last_key", d.lastKey),
            ),
        )
    }

    fun saveSettings(schemaId: String, settings: WanxiangSchemaSettings) {
        ensureSchemaMigrated(schemaId)
        val v = WanxiangSchemaDefaults.normalize(schemaId, settings)
        ready().edit {
            putInt(schemaKey(schemaId, "page_size"), v.pageSize)
            putBoolean(schemaKey(schemaId, "auto_frequency"), v.autoFrequency)
            putBoolean(schemaKey(schemaId, "contextual"), v.contextualSuggestions)
            putStringSet(schemaKey(schemaId, "fuzzy"), v.fuzzy)
            putString(schemaKey(schemaId, "tips_key"), v.tipsKey)
            putString(schemaKey(schemaId, "reverse_key"), v.reverseKey)
            putString(schemaKey(schemaId, "quick_trigger"), v.quickSymbolTrigger)
            WanxiangSchemaDefaults.QUICK_SYMBOL_LETTERS.forEach { letter ->
                putString(
                    schemaKey(schemaId, "quick_sym_$letter"),
                    v.quickSymbols[letter] ?: WanxiangSchemaDefaults.QUICK_SYMBOLS.getValue(letter),
                )
            }
            putBoolean(schemaKey(schemaId, "partial_commit"), v.partialCommitEnabled)
            putString(schemaKey(schemaId, "first_key"), v.firstKey)
            putString(schemaKey(schemaId, "last_key"), v.lastKey)
        }
    }

    fun updateSettings(
        schemaId: String,
        transform: (WanxiangSchemaSettings) -> WanxiangSchemaSettings,
    ): WanxiangSchemaSettings {
        val updated = WanxiangSchemaDefaults.normalize(schemaId, transform(settingsFor(schemaId)))
        saveSettings(schemaId, updated)
        return updated
    }

    fun settingsSignature(
        schemaId: String,
        settings: WanxiangSchemaSettings = settingsFor(schemaId),
    ): String = WanxiangPatch.signature(schemaId, settings)

    fun appliedSignatureOf(schemaId: String): String =
        ready().getString(schemaKey(schemaId, "applied_signature"), "").orEmpty()

    fun markApplied(
        schemaId: String,
        settings: WanxiangSchemaSettings = settingsFor(schemaId),
    ) {
        ready().edit {
            putString(schemaKey(schemaId, "applied_signature"), settingsSignature(schemaId, settings))
        }
    }

    fun hasPendingChanges(schemaId: String): Boolean {
        val settings = settingsFor(schemaId)
        val applied = appliedSignatureOf(schemaId)
        if (applied.isNotEmpty()) return applied != settingsSignature(schemaId, settings)
        return WanxiangSchemaDefaults.normalize(schemaId, settings) != WanxiangSchemaDefaults.defaults(schemaId)
    }

    /** 当前状态的可比较指纹（不含「上次应用」本身）。 */
    fun signature(): String = buildString {
        append(layout).append('|').append(encode).append('|').append(scheme).append('|')
        append(aux).append('|')
        SCHEMA_IDS.forEach { append(WanxiangPatch.signature(it, settingsFor(it))).append('|') }
        append(hideNumberRow)
    }

    fun hasPendingChanges(): Boolean = signature() != appliedSignature

    /**
     * debug 包用「本次安装时间」当戳，release 用版本号。
     * 这样同一个版本号下反复出新包，装一次就能重测一次提示。
     */
    private fun hintStamp(): String {
        if (!BuildConfig.DEBUG) return BuildConfig.BUILD_VERSION_NAME
        return runCatching {
            app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime.toString()
        }.getOrDefault(BuildConfig.BUILD_VERSION_NAME)
    }

    /** 把「首次提示卡」状态清掉：切回键盘会再弹一次。 */
    fun resetHint() {
        ready().edit { remove(KEY_HINT_STATE); remove(KEY_HINT_STAMP) }
    }

    /**
     * 把某个方案在「万象拼音」设置页的全部设置（首屏 + 进阶）恢复成官方默认。
     *
     * 编码方式、键盘形态、辅助码都归「输入方案配置向导」管，这里一个都不碰。
     */
    fun resetSettings(schemaId: String) {
        saveSettings(schemaId, WanxiangSchemaDefaults.defaults(schemaId))
    }

    /** 旧名字保留：恢复 Base 26 的方案设置默认。 */
    fun resetScopeDefaults() {
        resetSettings(WANXIANG_SCHEMA_BASE_26)
    }

    /** 向导每次进来只把「键盘形态 / 编码 / 双拼方案 / 辅助码」重置成初始值，不动已保存的方案设置。 */
    fun resetWizardDefaults() {
        ready().edit {
            putInt(KEY_LAYOUT, LAYOUT_26)
            putString(KEY_ENCODE, ENCODE_QUANPIN)
            putString(KEY_SCHEME, SCHEMES.first())
            putString(KEY_CODE_DISPLAY, CODE_DISPLAY_ORIGINAL)
            putInt(KEY_AUX, AUX_NONE)
        }
    }

    /**
     * 隐藏键盘最上面那行纯数字键（默认关）。
     *
     * 开了之后键盘会按「剩余行数 / 原来行数」真的变矮，而不是让剩下的行各自变高；
     * 数字行上的长按/上滑符号会一起消失（用符号面板打）。
     */
    var hideNumberRow: Boolean
        get() = ready().getBoolean(KEY_HIDE_NUMBER_ROW, false)
        set(value) = ready().edit { putBoolean(KEY_HIDE_NUMBER_ROW, value) }

    fun resetToDefaults() {
        // 按方案记忆的键盘表键名都带前缀，先取快照再逐条删
        val perSchemaKeys = ready().all.keys.filter { it.startsWith(KEY_KEYBOARD_BY_SCHEMA) }
        ready().edit {
            putInt(KEY_LAYOUT, LAYOUT_26)
            putBoolean(KEY_AUTO_LAYOUT_SYNC, false)
            putBoolean(KEY_RESTORE_KEYBOARD, true)
            putString(KEY_LAST_KEYBOARD, "")
            putBoolean(KEY_REMEMBER_KEYBOARD, true)
            perSchemaKeys.forEach { remove(it) }
            putString(KEY_ENCODE, ENCODE_QUANPIN)
            putString(KEY_SCHEME, SCHEMES.first())
            putInt(KEY_AUX, AUX_NONE)
            putInt(KEY_PAGE_SIZE, 6)
            putBoolean(KEY_USER_DICT, false)
            putBoolean(KEY_CONTEXTUAL, false)
            putStringSet(KEY_FUZZY, emptySet())
            putInt(KEY_T9_PAGE_SIZE, 6)
            putBoolean(KEY_T9_USER_DICT, true)
            putBoolean(KEY_T9_CONTEXTUAL, false)
            putBoolean(KEY_HIDE_NUMBER_ROW, false)
        }
        SCHEMA_IDS.forEach { schemaId ->
            saveSettings(schemaId, WanxiangSchemaDefaults.defaults(schemaId))
        }
    }
}
