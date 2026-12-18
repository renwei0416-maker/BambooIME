// SPDX-FileCopyrightText: 2015 - 2024 Rime community
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.ime.keyboard

import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import androidx.annotation.Keep
import androidx.core.content.ContextCompat
import com.osfans.trime.actions.wanxiang.WanxiangCustom
import com.osfans.trime.actions.wanxiang.WanxiangKeyboard
import com.osfans.trime.actions.wanxiang.WanxiangLayoutSync
import com.osfans.trime.actions.wanxiang.WanxiangPrefs
import com.osfans.trime.R
import com.osfans.trime.core.RimeMessage
import com.osfans.trime.core.SchemaItem
import com.osfans.trime.daemon.RimeDaemon
import com.osfans.trime.daemon.RimeSession
import com.osfans.trime.data.packaging.SchemaPackageManager
import com.osfans.trime.data.packaging.SchemaPackStore
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.prefs.PreferenceDelegate
import com.osfans.trime.data.soundeffect.SoundEffectManager
import com.osfans.trime.data.theme.KeyActionManager
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.data.theme.ThemeManager
import com.osfans.trime.data.theme.model.TextKeyboard
import com.osfans.trime.ime.bar.InputBarDelegate
import com.osfans.trime.ime.broadcast.EnterKeyDisplayDelegate
import com.osfans.trime.ime.broadcast.InputBroadcastReceiver
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.ime.dynamic.DynamicController
import com.osfans.trime.ime.keyboard.KeyboardPrefs.isLandscapeMode
import com.osfans.trime.ime.popup.PopupDelegate
import com.osfans.trime.ime.pinyinselector.PinyinSelectorController
import com.osfans.trime.ime.pinyinselector.PinyinSelector
import com.osfans.trime.ime.window.BoardWindow
import com.osfans.trime.ime.window.ResidentWindow
import com.osfans.trime.util.isLandscape
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.kodein.di.instance
import splitties.dimensions.dp
import splitties.views.dsl.core.add
import splitties.views.dsl.core.frameLayout
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import timber.log.Timber
import com.osfans.trime.util.BambooLog

class KeyboardWindow :
    BoardWindow.NoBarBoardWindow(),
    ResidentWindow,
    InputBroadcastReceiver {
    private val service: TrimeInputMethodService by di.instance()
    private val theme: Theme by di.instance()
    private val rime: RimeSession by di.instance()
    private val commonKeyboardActionListener: CommonKeyboardActionListener by di.instance()
    private val popup: PopupDelegate by di.instance()
    private val enterKeyDisplay: EnterKeyDisplayDelegate by di.instance()
    private val inputBarDelegate: InputBarDelegate by di.instance()

    private val cursorCapsMode: Int
        get() =
            service.currentInputEditorInfo.run {
                if (inputType != InputType.TYPE_NULL) {
                    service.currentInputConnection?.getCursorCapsMode(inputType) ?: 0
                } else {
                    0
                }
            }

    private val _currentKeyboardHeight =
        MutableSharedFlow<Int>(
            replay = 1,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )

    val currentKeyboardHeight = _currentKeyboardHeight.asSharedFlow()

    private lateinit var keyboardView: FrameLayout

    companion object : ResidentWindow.Key {
        /**
         * 最近一次挂上的键盘窗口。
         *
         * 给「键盘与方案」面板用：那里需要调 [switchKeyboard]，但 `by di.instance()` 拿到的是
         * `LazyDelegate`，且缓存的是**建类那一刻**的依赖世代（换主题后失效过）。挂载时记一份，
         * 面板直接读，既是最新的、也不用碰依赖注入。
         */
        @Volatile
        var instance: KeyboardWindow? = null
            private set

        lateinit var currentKeyboard: Keyboard
        var sidebarController: PinyinSelectorController? = null
            private set
        var dynamicController: DynamicController? = null
            private set
    }

    private var sidebarController: PinyinSelectorController? = null
    private var dynamicController: DynamicController? = null

    override val key: ResidentWindow.Key
        get() = KeyboardWindow

    private val appPrefs = AppPrefs.defaultInstance()
    private val internalPrefs = appPrefs.internal
    private val expandKeypressAreaPref = appPrefs.keyboard.expandKeypressArea
    private val presetKeyboardIds get() = ThemeManager.keyboardNames
    private var initializeKeyboardId = internalPrefs.initializeKeyboardId.getValue()
    private val keyboardSourceMap = mutableMapOf<String, String>()
    private var currentKeyboardId = ""
    private var lastKeyboardId = ""
    private var lastLockKeyboardId = ""
    private var tempAsciiMode: Boolean? = null

    /** 这次输入是不是普通文本：数字 / 电话 / 日期 / 密码框为 false，切方案时不能用记忆覆盖它们。 */
    private var plainTextInput = true
    private val cachedKeyboards = mutableMapOf<String, Pair<Keyboard, KeyboardView>>()

    /** 本进程内「方案 -> 用户这次选的键盘」：面板点完立刻收起时，prefs 还没轮到读也照样能恢复。 */
    private val chosenKeyboardBySchema = mutableMapOf<String, String>()
    private val currentKeyboard: Keyboard? get() = cachedKeyboards[currentKeyboardId]?.first
    internal val currentKeyboardView: KeyboardView? get() = cachedKeyboards[currentKeyboardId]?.second

    /** 当前键盘 id：键盘与方案面板要标出「现在用的是哪个」。 */
    val currentId: String get() = currentKeyboardId

    /** 主题里注册的键盘 id：面板判断某个键盘在当前主题里存不存在。 */
    val presetIds: Collection<String> get() = presetKeyboardIds

    private val keyboardActionListener = commonKeyboardActionListener.listener

    @Keep
    private val onExpandKeypressAreaChangeListener =
        PreferenceDelegate.OnChangeListener<Boolean> { _, _ ->
            refreshKeyboards(true)
        }

    private val onKeyboardViewLayoutChangeListener =
        View.OnLayoutChangeListener { v, left, _, right, _, _, _, _, _ ->
            val width = right - left
            if (width > 0 && KeyboardPending.allowedWidth != width) {
                val isPortrait = !context.resources.configuration.isLandscape()
                KeyboardPending.lastIsPortrait = isPortrait
                KeyboardPending.containerWidth = width
                KeyboardPending.allowedWidth = width
                v.post { refreshKeyboards() }
            }
        }

    override fun onCreateView(): View {
        keyboardView = context.frameLayout(R.id.keyboard_view)
        keyboardView.addOnLayoutChangeListener(onKeyboardViewLayoutChangeListener)

        restoreKeyboardSourceMap()
        // 键盘恢复优先级（B+D 方案，见 docs/KEYBOARD_RESTORE_ORDER.md）：
        //   ① 主题里显式选中的键盘：preset_keys.lua 的 select = "<id>" → rime 选项 _keyboard_<id>
        //   ② 记忆里的键盘ID —— 跳过 settings / number / editor / calculator 这些临时键盘
        //   ②b 非万象方案：这个方案下用户上次手动切的键盘（「每个方案记住键盘布局」开关）
        //   ③ ".default"：交给 evalKeyboard → smartMatchKeyboard，先按「方案名 = 键盘名」命中
        //      （主题里 wanxiang / wanxiang_t9 / wanxiang_pro 都有同名键盘），再退到主题默认布局
        // 注意：不再在 onAttached 里按 WanxiangPrefs.layout 强切，避免三套记忆互相覆盖。
        val targetKeyboardId = themeSelectedKeyboardId()
            ?: wanxiangKeyboardIdOrNull()
            ?: rememberedKeyboardForSchema()
            ?: initializeKeyboardId.takeIf {
                it.isNotEmpty() && !WanxiangKeyboard.isTransient(it) && presetKeyboardIds.contains(it)
            }
            ?: ".default"

        attachKeyboard(evalKeyboard(targetKeyboardId))
        return keyboardView
    }

    private fun selectKeyboardConfig(name: String): TextKeyboard? {
        val config = ThemeManager.getKeyboard(name) ?: ThemeManager.getKeyboard("default")
        val importPreset = config?.importPreset
        if (!importPreset.isNullOrEmpty()) {
            return selectKeyboardConfig(importPreset)
        }
        return config
    }

    private fun getKeyboardConfig(name: String): TextKeyboard? {
        val cached = resolvedConfigCache[name]
        if (cached != null) return cached
        val config = selectKeyboardConfig(name)
        resolvedConfigCache[name] = config
        return config
    }

    private val resolvedConfigCache = mutableMapOf<String, TextKeyboard?>()

    /** 重新按当前 id 建一次键盘（改了影响高度的偏好后调用）。 */
    fun reloadCurrentKeyboard() {
        // 必须先清掉 cachedKeyboards 里的旧对象再 attach：attachKeyboard 会复用 currentKeyboard，
        // 复用旧的 heightScale 就白改了，表现为「点了开关要切一次键盘才生效」。
        runCatching { refreshKeyboards(false) }
            .onFailure { Timber.w(it, "reloadCurrentKeyboard failed") }
    }

    /**
     * 重发一次输入区高度。
     * [useUnscaled] = true 用未缩放原高：面板（手写板 / 拍照识字 / 功能面板）盖满输入区，
     * 高度直接取自这里，若沿用「隐藏数字行」缩放后的值，面板会跟着变矮。
     */
    internal fun emitHeight(useUnscaled: Boolean) {
        val kb = currentKeyboard ?: return
        val base =
            if (useUnscaled) {
                // 面板（功能面板 / 手写板 / 拍照识字）按「主题基准高」兜底：
                // 九宫等单独配了 keyboard_height 的矮键盘不会把面板一起压扁。
                maxOf(kb.keyboardHeightUnscaled, themeBaseHeight())
            } else {
                kb.keyboardHeight
            }
        _currentKeyboardHeight.tryEmit(base + (currentKeyboardView?.bottomShadowExtent ?: 0))
    }

    /** 主题 style 的基准键区高度（px），横屏时取横屏覆盖值。 */
    private fun themeBaseHeight(): Int {
        var height = theme.generalStyle.keyboardHeight
        if (context.isLandscapeMode()) {
            val land = theme.generalStyle.keyboardHeightLand
            if (land > 0) height = land
        }
        return context.dp(height)
    }

    private fun attachKeyboard(target: String) {
        currentKeyboardId = target
        lastKeyboardId = target

        val rawConfig = getKeyboardConfig(target)
        SoundEffectManager.applyLayoutSoundTheme(rawConfig?.soundTheme.orEmpty())
        // 「键盘与方案」面板里的「数字行」开关：首行是纯数字就丢掉，并按行数比缩总高
        val hider = NumberRowHider.apply(rawConfig, WanxiangPrefs.hideNumberRow)
        if (hider.scale != 1f) {
            Timber.i(
                "hide number row: rows %d -> %d, scale %.3f",
                rawConfig?.rows?.size ?: 0, hider.config?.rows?.size ?: 0, hider.scale,
            )
        }
        val keyboard =
            currentKeyboard ?: Keyboard(context, theme, hider.config, heightScale = hider.scale)

        val newSidebarController =
            if (keyboard.isSidebarMode) {
                sidebarController?.destroy()
                sidebarController?.clear()
                PinyinSelectorController(
                    rime,
                    keyboard.sidebarLayout,
                    layoutProvider = { PinyinSelector.resolve(keyboard.sidebarLayout) },
                    physicalWriteBack = { PinyinSelector.isManaged() },
                    codeDisplayModeProvider = { PinyinSelector.selectorCodeDisplayMode() },
                    inputLocked = { RimeDaemon.isInputLocked },
                ).also { sidebarController = it }
            } else {
                sidebarController?.destroy()
                sidebarController?.clear()
                sidebarController = null
                null
            }
        KeyboardWindow.sidebarController = newSidebarController

        val newDynamicController =
            if (dynamicController == null) {
                DynamicController(rime) { switchKeyboard(it) }.also {
                    it.originalKeyboard = keyboard.dynamicOriginal
                    it.isDynamicMode = keyboard.isDynamicMode
                    dynamicController = it
                    Timber.d("dynamic controller created: original=${it.originalKeyboard}, mode=${it.isDynamicMode}")
                }
            } else {
                dynamicController!!.apply {
                    originalKeyboard = keyboard.dynamicOriginal
                    isDynamicMode = keyboard.isDynamicMode
                }
                Timber.d("dynamic controller reused: original=${dynamicController!!.originalKeyboard}, mode=${dynamicController!!.isDynamicMode}")
                dynamicController
            }
        KeyboardWindow.dynamicController = newDynamicController

        val view = currentKeyboardView ?: KeyboardView(
            context,
            theme,
            keyboard,
            popup,
            service,
            keyboardActionListener,
            enterKeyDisplay,
            newSidebarController,
        )

        // 切换键盘会重建 KeyboardView，而 showKeySymbols/showKeyHints 这两个实例字段
        // 只在 Rime 选项「变化」时才会被改写；新建的 view 必须在这里按当前选项
        // 重新初始化一次，否则下滑/左滑隐藏的符号、助记会在切键盘或进出面板后重现。
        // 选项读取走缓存：部署/重启期间主线程不能同步等 rime-main。
        view.showKeySymbols = !RimeDaemon.runtimeOption("_hide_key_symbol")
        view.showKeyHints = !RimeDaemon.runtimeOption("_hide_key_hint")

        if (currentKeyboard == null) {
            cachedKeyboards[target] = keyboard to view
            keyboard.lastAsciiMode = keyboard.asciiMode
        } else if (keyboard.isSidebarMode) {
            view.updateSidebarController(newSidebarController)
        }

        keyboard.also {
            _currentKeyboardHeight.tryEmit(it.keyboardHeight + view.bottomShadowExtent)
            if (it.isLock) lastLockKeyboardId = target
            dispatchCapsState(it::setShifted)

            val currentMode = rime.run { statusCached }.isAsciiMode
            val targetMode = if (it.resetAsciiMode) it.asciiMode else it.lastAsciiMode

            if (currentMode != targetMode) {
                service.postRimeJob {
                    commitComposition()
                    setRuntimeOption("ascii_mode", targetMode)
                }
            }

            KeyboardWindow.currentKeyboard = it
            service.postRimeJob {
                runCatching { PinyinSelector.syncRuntimeOption(this) }
                    .onFailure { Timber.w(it, "sync full_pinyin runtime option failed") }
            }
        }

        view.let {
            keyboardView.apply {
                removeAllViews()
                if (rawConfig?.navbar == true) {
                    inputBarDelegate.navBar.attach(
                        title = rawConfig?.name ?: target,
                        onCloseClick = { service.requestHideSelf(0) },
                        onBackClick = { switchKeyboard(".previous") },
                    )
                } else {
                    inputBarDelegate.navBar.detach()
                }
                add(it, lParams(matchParent, matchParent))
            }
        }
    }

    /**
     * 用户主动切键盘后，把选择写回 prefs。
     *
     * 万象三套方案沿用 layout + last_keyboard：`smartMatchKeyboard()` 认不出 18/14/26 键的
     * 区别（都是同一个方案 id），所以每次重建都会掉回 default，这里在它之后再补一次；
     * 其它方案（rime-ice / 自建）没有这层对应关系，改走「按方案记忆」的通用表。
     */
    private fun rememberKeyboardChoice(keyboardId: String) {
        // 部署/重启期间只切键面：不记录 last_keyboard / 按方案记忆 / 布局偏好，
        // 部署结束后由恢复逻辑按部署前最后一次有效选择恢复。
        if (RimeDaemon.isDeploying) return
        val schemaId = runCatching { rime.run { statusCached }.schemaId }.getOrNull().orEmpty()
        if (schemaId.isEmpty()) return
        // 万象三套方案沿用 layout + last_keyboard；其它方案（rime-ice / 自建）走按方案的通用表
        if (!WanxiangKeyboard.owns(schemaId)) {
            if (WanxiangKeyboard.isRememberable(keyboardId) && presetKeyboardIds.contains(keyboardId)) {
                chosenKeyboardBySchema[schemaId] = keyboardId
            }
            WanxiangKeyboard.rememberKeyboardFor(schemaId, keyboardId)
            return
        }
        WanxiangKeyboard.rememberKeyboard(keyboardId)
    }

    /**
     * 按设置里记的形态算出该用哪个键盘；不该干预时返回 null。
     *
     * 注意：这里只做计算、不切换，调用方自行决定在哪一步切，
     * 避免「先切默认、再纠正」造成两次异步切换互相覆盖（26/18 来回跳的根因）。
     */
    private fun wanxiangKeyboardIdOrNull(): String? {
        if (!WanxiangPrefs.isReady() || !WanxiangPrefs.restoreKeyboard) return null
        val live = runCatching { rime.run { statusCached }.schemaId }.getOrNull().orEmpty()
        // 启动 / 部署期间 rime 还没报告当前方案：激活包是万象包时按它的主方案恢复，
        // 否则键盘会停在旧记忆（例如上次的 18 键）里，直到方案加载完才跳回来。
        val schemaId = live.ifEmpty { wanxiangFallbackSchemaId() }
        // 只在我们自己的方案上生效。last_keyboard 是万象的全局记录，非万象方案（rime-ice / 自建）
        // 如果也读它，就会被拽回万象上次用的键盘 —— 表现就是「怎么切都回到默认 26 键」。
        if (schemaId.isEmpty() || !WanxiangKeyboard.owns(schemaId)) return null
        val target = WanxiangKeyboard.preferredKeyboardId(
            schemaId = schemaId,
            layout = WanxiangPrefs.layout,
            lastKeyboard = WanxiangPrefs.lastKeyboard,
            available = presetKeyboardIds,
        ) ?: return null
        if (target !in presetKeyboardIds) {
            // 主题里没有这个 id 时，既不能「什么都不做」（调用方会退回 .default），
            // 也不能让调用方去猜 —— 直接保持当前键盘，避免 26/T9 之间来回跳。
            BambooLog.wx.d(
                "restore",
                "fallback: $target not in theme (${presetKeyboardIds.size} ids), keep $currentKeyboardId",
            )
            return currentKeyboardId.takeIf { it in presetKeyboardIds }
        }
        return target
    }

    /**
     * 当前激活包是万象包时，用它默认的主方案 id；
     * 只在 rime 尚未报告当前方案（启动 / 部署中）时给恢复逻辑兜底。
     */
    private fun wanxiangFallbackSchemaId(): String {
        val pkg = runCatching { SchemaPackageManager.activePackageId }.getOrNull().orEmpty()
        return when (pkg) {
            SchemaPackStore.BASE_ID -> WanxiangCustom.SCHEMA_BASE_26
            SchemaPackStore.PRO_ID -> WanxiangCustom.SCHEMA_PRO_26
            else -> ""
        }
    }

    /**
     * 非万象方案：这个方案下用户上次手动切的键盘；没有记过 / 不该干预时返回 null。
     *
     * 万象方案由 [wanxiangKeyboardIdOrNull] 按 layout / last_keyboard 恢复，这里主动让开，
     * 避免两套记忆互相覆盖。
     */
    private fun rememberedKeyboardForSchema(): String? {
        // 只受「每个方案记住键盘布局」控制：万象那套有自己的开关（restore_keyboard），
        // 这里再串一次会让用户开了新开关却什么都不发生。
        if (!WanxiangPrefs.isReady() || !WanxiangPrefs.rememberKeyboardPerSchema) return null
        val schemaId = runCatching { rime.run { statusCached }.schemaId }.getOrNull() ?: return null
        if (schemaId.isEmpty() || WanxiangKeyboard.owns(schemaId)) return null
        // 先看本进程里这次刚选的（面板点完立刻收起时 prefs 还没被读到也不至于丢），再看 prefs。
        chosenKeyboardBySchema[schemaId]?.takeIf { it in presetKeyboardIds }?.let { return it }
        return WanxiangKeyboard.rememberedKeyboardFor(schemaId, presetKeyboardIds)
    }

    /**
     * 主题里显式选中的键盘。
     *
     * 主题 preset_keys.lua 里 `select = "<键盘id>"` 会打开 rime 运行时选项 `_keyboard_<id>`；
     * 这里据此还原。返回 null 表示主题没有选中任何键盘（或选项已被部署/重启重置）。
     */
    private fun themeSelectedKeyboardId(): String? {
        for (id in presetKeyboardIds) {
            if (id == "default" || id.startsWith(".")) continue
            val option = "_keyboard_$id"
            val enabled = RimeDaemon.runtimeOption(option)
            if (enabled) return id
        }
        return null
    }

    private fun smartMatchKeyboard(): String {
        themeSelectedKeyboardId()?.let { return it }

        // 主题的布局中包含方案id，直接采用
        val currentSchema = rime.run { statusCached }.schemaId
        if (presetKeyboardIds.contains(currentSchema)) {
            return currentSchema
        }
        val alphabet = rime.run { schemaCached }.alphabet
        val layout =
            when {
                alphabet.all { it.isLetter() } -> "qwerty"

                // 包含 26 个字母
                alphabet.all { it.isLetter() || ",./;".any(it::equals) } -> "qwerty_"

                // 包含 26 个字母和,./;
                alphabet.all { it.isLetterOrDigit() } -> "qwerty0"

                // 包含 26 个字母和数字键
                else -> "default"
            }
        return if (presetKeyboardIds.contains(layout)) layout else "default"
    }

    private fun persistKeyboardSourceMap() {
        val serialized = keyboardSourceMap.entries
            .joinToString(",") { "${it.key}:${it.value}" }
        internalPrefs.previousKeyboardIds.setValue(serialized)
    }

    private fun restoreKeyboardSourceMap() {
        val serialized = internalPrefs.previousKeyboardIds.getValue()
        serialized.takeIf { it.isNotEmpty() }?.split(",")
            ?.mapNotNull { entry ->
                entry.split(":").takeIf { it.size == 2 }?.let { (target, source) ->
                    target to source
                }?.takeIf { (target, source) ->
                    target in presetKeyboardIds && source in presetKeyboardIds
                }
            }?.toMap(keyboardSourceMap)
    }

    private fun evalKeyboard(id: String): String {
        val currentIdx = presetKeyboardIds.indexOfFirst { currentKeyboardId == it }
        val dot =
            when (id) {
                ".default" -> smartMatchKeyboard()

                ".prior" -> presetKeyboardIds.getOrNull(currentIdx - 1) ?: currentKeyboardId

                ".next" -> presetKeyboardIds.getOrNull(currentIdx + 1) ?: currentKeyboardId

                ".last" -> lastKeyboardId

                ".previous" -> keyboardSourceMap[currentKeyboardId] ?: currentKeyboardId

                ".last_lock" -> lastLockKeyboardId

                ".ascii" -> {
                    var ascii = currentKeyboard?.asciiKeyboard
                    if (ascii.isNullOrEmpty()) {
                        ascii = lastLockKeyboardId
                    }
                    if (presetKeyboardIds.contains(ascii)) ascii else currentKeyboardId
                }

                else -> {
                    id.ifEmpty {
                        if (currentKeyboard?.isLock == true) currentKeyboardId else lastLockKeyboardId
                    }
                }
            }
        var final = dot.ifEmpty { smartMatchKeyboard() }

        // 主题里的「返回」键大多写死回主题默认键盘（26 键）。用户在「键盘与方案」里选过
        // 别的布局（例如 18 键）时，从数字 / 符号面板返回不能悄悄把他换回默认布局。
        // keyboardSourceMap 记着「当前这个面板是从哪个键盘进来的」，此时以用户的选择为准。
        val sourceKeyboard = keyboardSourceMap[currentKeyboardId]
        // 显式 id（用户在面板里点的、动作里写死的键盘名）一律以调用方为准。
        // 只有 "." 点命令 / 空串这类「没指定具体键盘」的调用，才允许用
        // keyboardSourceMap 回退到「进面板之前的那个键盘」。
        // 否则点 T9 时 smartMatchKeyboard() 恰好也返回 wanxiang_t9，
        // 会被误判成「主题默认键盘」而改回上一个键盘（表现为点了没反应）。
        val explicitId = id.isNotEmpty() && !id.startsWith(".")
        if (
            !explicitId &&
            !sourceKeyboard.isNullOrEmpty() &&
            sourceKeyboard != final &&
            final == smartMatchKeyboard() &&
            presetKeyboardIds.contains(sourceKeyboard)
        ) {
            final = sourceKeyboard
        }

        // 记忆最终键盘ID（排除横屏键盘）
        if (!RimeDaemon.isDeploying && final != currentKeyboardId) {
            internalPrefs.initializeKeyboardId.setValue(final)
        }

        // 切换到横屏布局
        if (service.isLandscapeMode()) {
            val landscape =
                ThemeManager.getKeyboard(final)?.landscapeKeyboard ?: ""
            if (landscape.isNotEmpty() && presetKeyboardIds.contains(landscape)) final = landscape
        }
        return final
    }

    private fun refreshSidebarForReopen() {
        sidebarController?.destroy()
        sidebarController?.clear()
        val currentLayout = currentKeyboard!!.sidebarLayout
        val newController =
            PinyinSelectorController(
                rime,
                currentLayout,
                layoutProvider = { PinyinSelector.resolve(currentLayout) },
                physicalWriteBack = { PinyinSelector.isManaged() },
                codeDisplayModeProvider = { PinyinSelector.selectorCodeDisplayMode() },
                inputLocked = { RimeDaemon.isInputLocked },
            ).also { sidebarController = it }
        KeyboardWindow.sidebarController = newController
        currentKeyboardView?.updateSidebarController(newController)
    }

    /**
     * 切键盘。
     *
     * @param fromUser 用户主动选择时记录键盘记忆
     * @param syncWanxiangLayout 仅「键盘与方案」面板里点布局键盘时为 true：
     *   写回布局偏好，并在 Base/Pro 主方案下重写转写并部署（自动恢复/主题选项/方案更新都不触发）
     */
    fun switchKeyboard(
        to: String,
        fromUser: Boolean = false,
        syncWanxiangLayout: Boolean = false,
    ) {
        val target = evalKeyboard(to)
        // 计算器键盘：打开临时选项 _bamboo_calc，让 native 引擎把面板送来的
        // 算式字符写进输入缓冲并直算；切到任何别的键盘立即关掉。
        // 选项以 "_" 开头，不会写进用户配置，切换方案时由 librime 自动清理。
        // 异步投递到 rime-main：rime-main 正在重启/部署时，主线程不能同步等它（切键盘卡顿的根因）。
        service.postRimeJob {
            runCatching { setRuntimeOption("_bamboo_calc", target == "calculator") }
                .onFailure { Timber.w(it, "切换计算器模式失败: $target") }
        }
        ContextCompat.getMainExecutor(service).execute {
            // 用户主动切换时先写回键盘记忆；只有面板入口才继续触发布局转写同步。
            if (fromUser) rememberKeyboardChoice(target)
            if (syncWanxiangLayout && !RimeDaemon.isDeploying) {
                WanxiangLayoutSync.onPanelLayoutSelected(RimeDaemon.currentSchemaId, target)
            }
            if (cachedKeyboards.containsKey(target)) {
                if (target == currentKeyboardId) {
                    if (currentKeyboard?.isSidebarMode == true) {
                        refreshSidebarForReopen()
                    }
                    if (dynamicController == null) {
                        val newController = DynamicController(rime) { switchKeyboard(it) }
                        newController.originalKeyboard = currentKeyboard!!.dynamicOriginal
                        newController.isDynamicMode = currentKeyboard!!.isDynamicMode
                        dynamicController = newController
                        KeyboardWindow.dynamicController = newController
                    }
                    return@execute
                }
            }
            // 保存上一个键盘ID，用于来源键盘回退（如果不是返回类操作且不是重新弹出则记录）
            if (!RimeDaemon.isDeploying && to.isNotEmpty() && to !in setOf(".previous", ".last_lock") && !WanxiangKeyboard.isTransient(currentKeyboardId)) {
                keyboardSourceMap[target] = currentKeyboardId
                persistKeyboardSourceMap()
            }
            val currentConfig = getKeyboardConfig(currentKeyboardId)
            val targetConfig = getKeyboardConfig(target)
            if (currentConfig != null && targetConfig != null &&
                currentConfig.isStructurallyIdenticalTo(targetConfig)
            ) {
                cachedKeyboards.remove(currentKeyboardId)?.let { kv ->
                    cachedKeyboards[target] = kv
                }
                currentKeyboardId = target
                lastKeyboardId = target
                currentKeyboard?.refreshKeyBehaviors(targetConfig)
                currentKeyboardView?.invalidateAllKeys()
                SoundEffectManager.applyLayoutSoundTheme(targetConfig.soundTheme)
                return@execute
            }
            cachedKeyboards.remove(target)
            currentKeyboardView?.onDetach()
            currentKeyboard?.lastAsciiMode = rime.run { statusCached }.isAsciiMode
            attachKeyboard(target)
        }
        Timber.d("Switched to keyboard: $target")
    }

    fun refreshKeyboards(isAll: Boolean = false) {
        val id = currentKeyboardId.ifEmpty { return }
        currentKeyboardView?.onDetach()
        currentKeyboard?.lastAsciiMode = rime.run { statusCached }.isAsciiMode
        if (isAll) {
            cachedKeyboards.clear()
            resolvedConfigCache.clear()
        } else {
            cachedKeyboards.remove(id)
        }
        attachKeyboard(id)
    }

    fun invalidateAllCachedKeyColors() {
        cachedKeyboards.values.forEach { (kbd, view) ->
            kbd.invalidateAllKeyColors()
            view.invalidateAllKeys()
        }
    }

    fun showAsrkbVoiceOverlay() {
        currentKeyboardView?.showVoiceOverlay()
    }

    fun hideAsrkbVoiceOverlay() {
        currentKeyboardView?.hideVoiceOverlay()
    }

    fun startAsrkbVoiceOverlayWave() {
        currentKeyboardView?.startVoiceOverlayWave()
    }

    fun updateAsrkbVoiceOverlayAmplitude(amplitude: Float) {
        currentKeyboardView?.updateVoiceOverlayAmplitude(amplitude)
    }

    override fun onStartInput(info: EditorInfo) {
        val targetKeyboard =
            when (info.imeOptions and EditorInfo.IME_FLAG_FORCE_ASCII) {
                EditorInfo.IME_FLAG_FORCE_ASCII -> ".ascii"

                else -> {
                    when (info.inputType and InputType.TYPE_MASK_CLASS) {
                        InputType.TYPE_CLASS_NUMBER,
                        InputType.TYPE_CLASS_PHONE,
                        InputType.TYPE_CLASS_DATETIME,
                        -> "number"

                        InputType.TYPE_CLASS_TEXT -> {
                            when (info.inputType and InputType.TYPE_MASK_VARIATION) {
                                InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
                                InputType.TYPE_TEXT_VARIATION_PASSWORD,
                                InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
                                InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
                                InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
                                -> ".ascii"

                                else -> ""
                            }
                        }

                        else -> ""
                    }
                }
            }
        // 我们自己的方案下，直接把「设置里记的形态」当成目标，避免先切 default 再纠正；
        // 其它方案按「这个方案上次手动切的键盘」恢复，但只对普通文本输入生效 ——
        // 数字 / 电话 / 日期 / 密码框仍按输入类型强制切，不能被键盘记忆覆盖。
        plainTextInput = targetKeyboard.isEmpty()
        val wanxiangTarget = wanxiangKeyboardIdOrNull()
        val effectiveTarget =
            when {
                wanxiangTarget != null -> wanxiangTarget
                targetKeyboard.isEmpty() -> rememberedKeyboardForSchema() ?: ""
                else -> targetKeyboard
            }
        switchKeyboard(effectiveTarget)
        val isAsciiMode = rime.run { statusCached }.isAsciiMode
        if (targetKeyboard == ".ascii" || targetKeyboard == "number") {
            if (tempAsciiMode == null) {
                tempAsciiMode = isAsciiMode
            }
            if (!isAsciiMode) {
                service.postRimeJob { setRuntimeOption("ascii_mode", true) }
            }
        } else {
            tempAsciiMode?.let { saved ->
                if (isAsciiMode != saved) {
                    service.postRimeJob { setRuntimeOption("ascii_mode", saved) }
                }
                tempAsciiMode = null
            } ?: currentKeyboard?.let {
                if (theme.generalStyle.resetAsciiModeOnFocusChange) {
                    val targetMode = if (it.resetAsciiMode) it.asciiMode else it.lastAsciiMode
                    if (isAsciiMode != targetMode) {
                        service.postRimeJob { setRuntimeOption("ascii_mode", targetMode) }
                    }
                }
            }
        }
    }

    private fun dispatchCapsState(setShift: (Boolean, Boolean) -> Unit) {
        val status = rime.run { statusCached }
        // TODO: 启用自动首句大写后，点击方向键时，保持Shift锁定状态功能将无法生效
        if (theme.generalStyle.autoCaps && status.isAsciiMode && currentKeyboardView?.isCapsOn == false) {
            setShift(false, cursorCapsMode != 0)
        }
    }

    override fun onKeyAppearanceUpdate(composing: Boolean, menu: Boolean, paging: Boolean) {
        if (!rime.run { statusCached }.isAsciiMode) {
            currentKeyboard?.appearanceStateKeys?.forEach { key ->
                currentKeyboardView?.invalidateKeyByIndex(key.index)
            }
        }
    }

    override fun onSelectionUpdate(
        start: Int,
        end: Int,
    ) {
        dispatchCapsState { on, shifted ->
            currentKeyboard?.setShifted(on, shifted)?.let { if (it) currentKeyboardView?.invalidateAllKeys() }
        }
    }

    override fun onRimeSchemaUpdated(schema: SchemaItem) {
        // 方案变化只根据记忆/输入类型恢复键盘，不主动改转写、不部署（转写只在面板切布局时同步）。
        // 算不出目标键盘时保持原样。以前这里硬切 ".default"，它会和 onAttached 里的
        // restoreWanxiangKeyboard() 互相覆盖，表现为「切不到 / 两个键盘来回跳」。
        // 非万象方案换到一个记过键盘的方案时，这里补一次（只限普通文本框，
        // 数字 / 密码框仍由 onStartInput 按输入类型强制切）。
        val target = wanxiangKeyboardIdOrNull()
            ?: rememberedKeyboardForSchema().takeIf { plainTextInput }
            ?: return
        switchKeyboard(target)
    }

    override fun onRimeOptionUpdated(value: RimeMessage.OptionMessage.Data) {
        val option = value.option
        // 中英切换键随 ascii_mode 换键帽图：先同步 Keyboard 上的状态，末尾 invalidateAllKeys() 统一重绘
        if (option == "ascii_mode") {
            currentKeyboard?.lastAsciiMode = value.value
        }
        when {
            option.startsWith("_keyboard_") -> {
                val target = option.removePrefix("_keyboard_")
                if (target.isNotEmpty()) {
                    switchKeyboard(target)
                }
            }

            option.startsWith("_key_") -> {
                val what = option.removePrefix("_key_")
                if (what.isNotEmpty() && value.value) {
                    commonKeyboardActionListener
                        .listener
                        .onAction(KeyActionManager.getAction(what))
                }
            }

            option == "_hide_key_symbol" -> {
                currentKeyboardView?.showKeySymbols = !value.value
            }

            option == "_hide_key_hint" -> {
                currentKeyboardView?.showKeyHints = !value.value
            }
        }
        currentKeyboardView?.invalidateAllKeys()
    }

    override fun onAttached() {
        instance = this
        expandKeypressAreaPref.registerOnChangeListener(onExpandKeypressAreaChangeListener)
        if (sidebarController == null && currentKeyboard?.isSidebarMode == true) {
            val currentLayout = currentKeyboard!!.sidebarLayout
            val newController =
                PinyinSelectorController(
                    rime,
                    currentLayout,
                    layoutProvider = { PinyinSelector.resolve(currentLayout) },
                    physicalWriteBack = { PinyinSelector.isManaged() },
                    codeDisplayModeProvider = { PinyinSelector.selectorCodeDisplayMode() },
                    inputLocked = { RimeDaemon.isInputLocked },
                )
            sidebarController = newController
            KeyboardWindow.sidebarController = newController
            currentKeyboardView?.updateSidebarController(newController)
        }
        if (dynamicController == null) {
            val newController = DynamicController(rime) { switchKeyboard(it) }
            newController.originalKeyboard = currentKeyboard!!.dynamicOriginal
            newController.isDynamicMode = currentKeyboard!!.isDynamicMode
            dynamicController = newController
            KeyboardWindow.dynamicController = newController
            Timber.d("dynamic controller recreated in onAttached: original=${newController.originalKeyboard}, mode=${newController.isDynamicMode}")
        }
        val config = getKeyboardConfig(currentKeyboardId)
        if (config?.navbar == true) {
            inputBarDelegate.navBar.attach(
                title = config.name,
                onCloseClick = { service.requestHideSelf(0) },
                onBackClick = { switchKeyboard(".previous") },
            )
        }
        // 这里不再按 WanxiangPrefs.layout 强行切键盘（D：只认一个来源）。
        // 键盘变化只发生在这三处：
        //   · 用户手动切（switchKeyboard fromUser = true）
        //   · 主题 select 选项变化（onRimeOptionUpdated 的 _keyboard_* 分支）
        //   · 方案真的变了（onRimeSchemaUpdated）
        // 旧的 restoreWanxiangKeyboard() 会和 onCreateView 的恢复顺序互相覆盖，
        // 表现为「26 键 ↔ 设置与导航」来回跳、始终落不到 T9。
    }

    override fun onDetached() {
        expandKeypressAreaPref.unregisterOnChangeListener(onExpandKeypressAreaChangeListener)
        inputBarDelegate.navBar.detach()
        dynamicController?.reset()
        currentKeyboardView?.onDetach()
        inputBarDelegate.stopAsrkbVoiceFromToolbar()
    }

    fun setHorizontalGapScale(scale: Float) {
        val target = scale.coerceIn(0.5f, 1f)
        currentKeyboard?.let {
            if (kotlin.math.abs(it.horizontalGapScale - target) < 0.01f) return
            it.horizontalGapScale = target
        }
        refreshKeyboards()
    }
}
