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
        "wanxiang_18key" to WanxiangPrefs.LAYOUT_18,
        "wanxiang_14key" to WanxiangPrefs.LAYOUT_14,
        "wanxiang_t9" to WanxiangPrefs.LAYOUT_9,
    )

    /**
     * 用户主动切到某个键盘后，把形态记进 prefs。
     *
     * 不这样的话，prefs 里永远是他上次在设置页选的那个，
     * 「进输入框恢复键盘」就会把他手动切的键盘拽回去。
     */
    fun rememberLayout(keyboardId: String) {
        if (!WanxiangPrefs.isReady()) return
        val layout = LAYOUT_OF_KEYBOARD[keyboardId] ?: return
        if (WanxiangPrefs.layout == layout) return
        WanxiangPrefs.layout = layout
        com.osfans.trime.util.BambooLog.wx.d("restore", "remember layout=$layout by $keyboardId")
    }

    /** 借用型键盘：切过去只是临时用一下（打数字/符号/计算），不记。 */
    private val TRANSIENT = setOf("number", "settings", "editor", "calculator")

    /**
     * 临时键盘（设置与导航 / 数字 / 编辑器 / 计算器）不该被当成「上次用的键盘」恢复。
     * 例如用户是在「设置与导航」键盘里点「设置」去做部署的，恢复时不能把设置面板当目标键盘。
     */
    fun isTransient(keyboardId: String): Boolean = keyboardId in TRANSIENT

    /** 用户主动切到某个键盘后记下来；借用型键盘、相对指令、空 id 不记。 */
    fun rememberKeyboard(keyboardId: String) {
        if (!WanxiangPrefs.isReady()) return
        val id = keyboardId.trim()
        if (id.isEmpty() || id.startsWith(".") || id in TRANSIENT) return
        if (WanxiangPrefs.lastKeyboard == id) return
        WanxiangPrefs.lastKeyboard = id
        com.osfans.trime.util.BambooLog.wx.d("restore", "remember keyboard=$id")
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
        return when (layout) {
            WanxiangPrefs.LAYOUT_18 -> "wanxiang_18key"
            WanxiangPrefs.LAYOUT_14 -> "wanxiang_14key"
            WanxiangPrefs.LAYOUT_9 -> "wanxiang_t9"
            else -> "default"
        }
    }
}
