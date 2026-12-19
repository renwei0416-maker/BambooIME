package com.osfans.trime.ime.pinyinselector

import com.osfans.trime.actions.wanxiang.WanxiangKeyboard
import com.osfans.trime.actions.wanxiang.WanxiangPrefs
import com.osfans.trime.actions.wanxiang.WANXIANG_SCHEMA_PRO_26
import com.osfans.trime.core.RimeApi
import com.osfans.trime.daemon.RimeDaemon
import com.osfans.trime.ime.keyboard.KeyboardWindow

/** 运行时读取当前方案与万象偏好，得到侧栏/编码区应使用的布局。 */
object PinyinSelector {
    /** Rime 运行时选项：打开后 `super_comment_preedit.lua` 用候选 comment 的拼音改写 preedit。 */
    const val FULL_PINYIN_OPTION = "full_pinyin"

    /** 侧栏键盘主题的 T9 键位名（PinyinSelectorLayout.keyName 的前缀）。 */
    const val T9_BASE_KEY = "t9"

    /** 编码区「全拼 / 双拼码」显示转换可用的键位基数：T9、14 键、18 键。 */
    val DISPLAY_BASE_KEYS: Set<String> = setOf(T9_BASE_KEY, "14", "18")

    /** 左侧按键组合选择器可用的键位基数：目前只有 T9（14/18 的侧栏选择器暂不做）。 */
    val SELECTOR_BASE_KEYS: Set<String> = setOf(T9_BASE_KEY)

    /**
     * 万象 Base/Pro + 双拼方案时，侧栏接管方案与状态。
     * 官方万象 T9 方案、全拼编码以及其它输入法方案都保持原有行为。
     */
    fun isManaged(): Boolean =
        runCatching {
            PinyinSelectorLayoutResolver.isWanxiangBaseOrPro(RimeDaemon.currentSchemaId) &&
                WanxiangPrefs.encode == WanxiangPrefs.ENCODE_SHUANGPIN &&
                PinyinSelectorScheme.fromName(WanxiangPrefs.scheme) != null
        }.getOrDefault(false)

    /** 侧栏控制器用：按当前活动方案与「编码方式 / 双拼方案」动态决定布局。 */
    fun resolve(base: PinyinSelectorLayout): PinyinSelectorLayout =
        runCatching {
            PinyinSelectorLayoutResolver.resolve(
                base,
                RimeDaemon.currentSchemaId,
                WanxiangPrefs.encode,
                WanxiangPrefs.scheme,
            )
        }.getOrDefault(base)

    /**
     * 万象键位形态 → 键位基数；不是万象键位键盘时返回 null。
     *
     * 18/14 键是万象自己的「布局形态」（键盘 id 为 `wanxiang_18key` / `wanxiang_14key`），
     * 它们不是侧栏（T9）键盘，所以不能只看 `Keyboard.isSidebarMode`：那样 18/14 会被
     * 当成 26 键，`full_pinyin` 不开启、编码区就会显示 Rime 原始键面字母（如 lw/mw）。
     */
    internal fun baseKeyForLayout(layout: Int?): String? =
        when (layout) {
            WanxiangPrefs.LAYOUT_9 -> T9_BASE_KEY
            WanxiangPrefs.LAYOUT_14 -> "14"
            WanxiangPrefs.LAYOUT_18 -> "18"
            WanxiangPrefs.LAYOUT_26 -> "26"
            else -> null
        }

    /**
     * 当前键盘的键位基数：优先按活动键盘 id 的万象布局形态判定（26/18/14/9 键），
     * 不是万象键位键盘时再退回侧栏配置，普通 26 键键盘按 26 键算。
     */
    fun currentBaseKey(): String =
        runCatching {
            baseKeyForLayout(KeyboardWindow.instance?.currentId?.let { WanxiangKeyboard.layoutForKeyboard(it) })
                ?: run {
                    val keyboard = KeyboardWindow.currentKeyboard
                    if (keyboard.isSidebarMode) keyboard.sidebarLayout.baseKey else "26"
                }
        }.getOrDefault("26")

    /**
     * 编码区「全拼 / 双拼码」显示转换的生效条件；满足时返回显示档位，否则 null。
     *
     * 仅：万象 Base 或 Pro + 双拼编码 + 已支持的 8 套双拼方案之一 + T9/14/18 键位 + 非「原编码」。
     * 「原编码」模式、全拼编码、26 键位、官方 wanxiang_t9 与其它方案都不启用。
     */
    fun displayCodeDisplayMode(
        schemaId: String?,
        encode: String?,
        codeDisplay: String?,
        schemeName: String?,
        baseKey: String?,
    ): CodeDisplayMode? {
        val mode = CodeDisplayMode.fromPref(codeDisplay)
        if (mode == CodeDisplayMode.ORIGINAL) return null
        if (!PinyinSelectorLayoutResolver.isWanxiangBaseOrPro(schemaId)) return null
        if (encode != WanxiangPrefs.ENCODE_SHUANGPIN) return null
        if (PinyinSelectorScheme.fromName(schemeName) == null) return null
        if (baseKey !in DISPLAY_BASE_KEYS) return null
        return mode
    }

    /**
     * 是否需要打开 Rime 的 `full_pinyin` 运行时选项。
     *
     * 条件同 [displayCodeDisplayMode]：万象 Base/Pro + 双拼 + 已支持的方案 + T9/14/18 键位 + 非「原编码」。
     * 「原编码」模式、全拼编码、26 键位、官方 wanxiang_t9 与其它方案都不打开。
     */
    fun shouldEnableFullPinyin(
        schemaId: String?,
        encode: String?,
        codeDisplay: String?,
        schemeName: String?,
        baseKey: String?,
    ): Boolean = displayCodeDisplayMode(schemaId, encode, codeDisplay, schemeName, baseKey) != null

    /**
     * Pro 的「全拼 / 双拼码」显示改用 Rime 在 Lua 改写前保存的原始键位 preedit，
     * 这样 T9/14/18 上仍显示真实双拼键与辅助码分组；Base 继续走方案码转换。
     */
    fun shouldUseSourcePreedit(
        schemaId: String?,
        encode: String?,
        codeDisplay: String?,
        schemeName: String?,
        baseKey: String?,
    ): Boolean =
        schemaId == WANXIANG_SCHEMA_PRO_26 &&
            displayCodeDisplayMode(schemaId, encode, codeDisplay, schemeName, baseKey) ==
            CodeDisplayMode.SHUANGPIN

    fun useSourcePreedit(schemeName: String? = WanxiangPrefs.scheme): Boolean =
        runCatching {
            shouldUseSourcePreedit(
                RimeDaemon.currentSchemaId,
                WanxiangPrefs.encode,
                WanxiangPrefs.codeDisplay,
                schemeName,
                currentBaseKey(),
            )
        }.getOrDefault(false)

    /**
     * 左侧栏「按键组合」选择器用的显示档位；只在 T9 键位下启用。
     *
     * 14/18 键的左侧选择器暂不做，返回 null 时控制器保持原有侧栏模型（不接管）。
     */
    fun selectorCodeDisplayMode(schemeName: String? = WanxiangPrefs.scheme): CodeDisplayMode? {
        val baseKey = runCatching { currentBaseKey() }.getOrNull() ?: return null
        if (baseKey !in SELECTOR_BASE_KEYS) return null
        return runCatching {
            displayCodeDisplayMode(
                RimeDaemon.currentSchemaId,
                WanxiangPrefs.encode,
                WanxiangPrefs.codeDisplay,
                schemeName,
                baseKey,
            )
        }.getOrNull()
    }

    /** 编码区显示档位（全拼 / 双拼码）；不满足条件时返回 null（保持原链路）。 */
    fun preeditCodeDisplayMode(schemeName: String? = WanxiangPrefs.scheme): CodeDisplayMode? =
        runCatching {
            displayCodeDisplayMode(
                RimeDaemon.currentSchemaId,
                WanxiangPrefs.encode,
                WanxiangPrefs.codeDisplay,
                schemeName,
                currentBaseKey(),
            )
        }.getOrNull()

    /**
     * 按当前状态打开 / 关闭 `full_pinyin` 运行时选项。
     *
     * 该选项是 Rime 会话状态，切换方案 / 重建会话后会被重置，所以每次屏幕附着、
     * 切换键盘、切换设置和方案消息到来时都应调用一次。
     */
    suspend fun syncRuntimeOption(api: RimeApi) {
        val want =
            runCatching {
                shouldEnableFullPinyin(
                    RimeDaemon.currentSchemaId,
                    WanxiangPrefs.encode,
                    WanxiangPrefs.codeDisplay,
                    WanxiangPrefs.scheme,
                    currentBaseKey(),
                )
            }.getOrDefault(false)
        runCatching {
            if (api.getRuntimeOption(FULL_PINYIN_OPTION) != want) {
                api.setRuntimeOption(FULL_PINYIN_OPTION, want)
            }
        }
    }

    /**
     * 编码区需要按显示模式转换时返回当前布局，否则返回 null（保持原样）。
     *
     * 只处理万象 Base/Pro + 双拼 + T9/14/18 键位 + 非「原编码」；官方万象 T9 与非万象方案不转换。
     */
    fun preeditLayout(): PinyinSelectorLayout? {
        if (preeditCodeDisplayMode() == null) return null
        val scheme = PinyinSelectorScheme.fromName(WanxiangPrefs.scheme) ?: return null
        return PinyinSelectorLayout.forKeys(currentBaseKey(), scheme)
    }
}
