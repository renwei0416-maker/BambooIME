package com.osfans.trime.actions.wanxiang

/**
 * 方案 id + 键盘形态 -> 主题里的键盘 id。
 *
 * 只在我们自己的方案上生效：别的方案（或用户自带包）一律返回 null，绝不插手。
 *
 * 为什么需要它：`KeyboardWindow.smartMatchKeyboard()` 重建键盘时，
 * 只有当「方案 id 恰好等于主题 preset_keyboards 的键名」才会保持，
 * 而 18/14/26 键用的都是同一个方案 `wanxiang`，主题无从区分，
 * 于是每次都会掉回 `default`（26 键）。
 */
object WanxiangKeyboard {

    /** 我们内置/下载包里的方案 id。 */
    private val SCHEMAS = setOf(
        "wanxiang",        // Base 26/18/14 键
        "wanxiang_t9",     // Base 九宫格
        "wanxiang_pro",    // Pro 26/18/14 键
    )

    /** 这个方案归我们管吗。 */
    fun owns(schemaId: String): Boolean = schemaId in SCHEMAS

    /**
     * 该用的键盘 id；不归我们管时返回 null。
     *
     * @param schemaId 当前方案 id
     * @param layout [WanxiangPrefs.layout]
     */
    /** 键盘 id -> 形态（用户手动切换时用来回写 prefs）。 */
    private val LAYOUT_OF_KEYBOARD = mapOf(
        "default" to WanxiangPrefs.LAYOUT_26,
        "wanxiang_26nodigit" to WanxiangPrefs.LAYOUT_26,
        "qijian" to WanxiangPrefs.LAYOUT_26,
        "xiaohe" to WanxiangPrefs.LAYOUT_26,
        "wanxiang_pro" to WanxiangPrefs.LAYOUT_26,
        "wanxiang_18key" to WanxiangPrefs.LAYOUT_18,
        "wanxiang_14key" to WanxiangPrefs.LAYOUT_14,
        "wanxiang_t9" to WanxiangPrefs.LAYOUT_9,
    )

    /** 键盘 id → 键位形态；不是我们的键位键盘（英文/符号等）返回 null。 */
    fun layoutForKeyboard(keyboardId: String): Int? = LAYOUT_OF_KEYBOARD[keyboardId.trim()]

    /** 布局偏好对应的键盘 id；只用于布局推导，不判断方案归属。 */
    fun keyboardIdForLayout(layout: Int): String =
        when (layout) {
            WanxiangPrefs.LAYOUT_18 -> "wanxiang_18key"
            WanxiangPrefs.LAYOUT_14 -> "wanxiang_14key"
            WanxiangPrefs.LAYOUT_9 -> "wanxiang_t9"
            else -> "default"
        }

    /**
     * 纯逻辑：万象方案恢复键盘时该用哪个 id。
     *
     * * `last_keyboard` 是中文键位键盘，且形态与 [layout] 一致 → 保留用户选的具体皮肤；
     * * 形态不一致 → 以 [layout] 为准重新推导（布局偏好是权威，旧记忆不能把布局拽回去，
     *   之前「选了 26 却掉回 18」就是这里无条件信任了 last_keyboard）；
     * * 是非键位键盘（`wanxiang_english` 等英文键盘）→ 原样保留：18/14/9 键的中英切换
     *   本来就是切到英文 26 键键盘上，它表示「英文模式」而不是「选了 26 键布局」，
     *   不能拿 [layout] 覆盖，也不能因此把布局偏好改成 26；
     * * 没记过、已不在主题里 → 按 [layout] 推导。
     */
    fun preferredKeyboardId(
        schemaId: String,
        layout: Int,
        lastKeyboard: String,
        available: Collection<String>,
    ): String? {
        if (!owns(schemaId)) return null
        val remembered = usableKeyboardId(lastKeyboard, available)
        if (remembered != null) {
            val rememberedLayout = layoutForKeyboard(remembered)
            if (rememberedLayout == null || rememberedLayout == layout) return remembered
        }
        return keyboardIdOf(schemaId, layout)
    }

    /**
     * 向导里新选布局后，`last_keyboard` 记忆应改成什么（返回 null 表示不用改）。
     *
     * 记忆为英文等非键位键盘时不动：它表示英文模式，不是布局；同布局的具体皮肤也不改。
     */
    fun layoutChoiceMemory(currentLastKeyboard: String, layout: Int): String? {
        val current = currentLastKeyboard.trim()
        if (current.isNotEmpty()) {
            val currentLayout = layoutForKeyboard(current)
            if (currentLayout == null || currentLayout == layout) return null
        }
        return keyboardIdForLayout(layout)
    }

    /** 向导选择布局时调用：让键盘记忆与布局偏好保持一致（英文键盘记忆保持不动）。 */
    fun rememberLayoutChoice(layout: Int) {
        if (!WanxiangPrefs.isReady()) return
        val next = layoutChoiceMemory(WanxiangPrefs.lastKeyboard, layout) ?: return
        WanxiangPrefs.lastKeyboard = next
        com.osfans.trime.util.BambooLog.wx.d("restore", "layout choice=$layout -> keyboard=$next")
    }

    /** 借用型键盘：切过去只是临时用一下（打数字/符号/计算），不记。 */
    private val TRANSIENT = setOf("number", "settings", "editor", "calculator")

    /**
     * 临时键盘（设置与导航 / 数字 / 编辑器 / 计算器）不该被当成「上次用的键盘」恢复。
     * 例如用户是在「设置与导航」键盘里点「设置」去做部署的，恢复时不能把设置面板当目标键盘。
     */
    fun isTransient(keyboardId: String): Boolean = keyboardId in TRANSIENT

    /**
     * 这个 id 能不能算「用户真实选过的键盘」：空 id、`.` 开头的相对指令
     * （`.previous` / `.ascii` …）、借用型键盘都不算 —— 它们只是此刻临时借用一下。
     */
    fun isRememberable(keyboardId: String): Boolean {
        val id = keyboardId.trim()
        return id.isNotEmpty() && !id.startsWith(".") && id !in TRANSIENT
    }

    /** 用户主动切到某个键盘后记下来；借用型键盘、相对指令、空 id 不记。 */
    fun rememberKeyboard(keyboardId: String) {
        if (!WanxiangPrefs.isReady()) return
        val id = keyboardId.trim()
        if (!isRememberable(id)) return
        if (WanxiangPrefs.lastKeyboard == id) return
        WanxiangPrefs.lastKeyboard = id
        com.osfans.trime.util.BambooLog.wx.d("restore", "remember keyboard=$id")
    }

    /**
     * 非万象方案：用户主动切到某个键盘后，按方案记下来（万象仍走 [rememberKeyboard]）。
     *
     * 为什么需要：rime-ice / 自建方案没有「方案名 = 键盘名」的对应关系，
     * 主题也无从知道用户切过 18 键 / 九宫格，下次进输入框只能回落 `default`。
     */
    fun rememberKeyboardFor(
        schemaId: String,
        keyboardId: String,
    ) {
        if (!WanxiangPrefs.isReady()) return
        if (!WanxiangPrefs.rememberKeyboardPerSchema) return
        if (schemaId.isEmpty()) return
        val id = keyboardId.trim()
        if (!isRememberable(id)) return
        WanxiangPrefs.rememberKeyboardOfSchema(schemaId, id)
        com.osfans.trime.util.BambooLog.wx.d("restore", "remember keyboard=$id for schema=$schemaId")
    }

    /**
     * 纯逻辑：一条按方案记忆的键盘 id 还能不能用。
     *
     * 空 / 相对指令 / 借用型键盘都不行；主题里已经删掉的键盘（不在 [available]）也不行。
     * 抽出来是为了能脱离 Android 的 SharedPreferences 直接测。
     */
    fun usableKeyboardId(
        stored: String,
        available: Collection<String>,
    ): String? {
        val id = stored.trim()
        if (!isRememberable(id)) return null
        return id.takeIf { it in available }
    }

    /** 某个方案下记住的键盘；没有记过 / 关掉了按方案记忆 / 已不在主题里时返回 null。 */
    fun rememberedKeyboardFor(
        schemaId: String,
        available: Collection<String>,
    ): String? {
        if (!WanxiangPrefs.isReady()) return null
        if (!WanxiangPrefs.rememberKeyboardPerSchema) return null
        return usableKeyboardId(WanxiangPrefs.keyboardOfSchema(schemaId), available)
    }

    /** 上次记住的键盘；不在主题里（换主题/删布局）就返回 null。 */
    fun rememberedKeyboard(available: Collection<String>): String? {
        if (!WanxiangPrefs.isReady()) return null
        val id = WanxiangPrefs.lastKeyboard
        if (id.isEmpty() || id in TRANSIENT) return null
        return if (id in available) id else null
    }

    fun keyboardIdOf(schemaId: String, layout: Int): String? {
        if (!owns(schemaId)) return null
        return keyboardIdForLayout(layout)
    }
}
