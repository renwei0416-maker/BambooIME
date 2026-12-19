// SPDX-FileCopyrightText: 2025 BambooIME
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.actions.wanxiang

import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.widget.TextViewCompat
import com.mikepenz.iconics.IconicsDrawable
import com.mikepenz.iconics.utils.sizePx
import com.osfans.trime.TrimeApplication
import com.osfans.trime.actions.bamboo.AiPanelWindow
import com.osfans.trime.actions.bamboo.SymbolPanelWindow
import com.osfans.trime.actions.glossary.GlossaryPrefs
import com.osfans.trime.actions.handwriting.HandwritingWindow
import com.osfans.trime.actions.ocr.OcrWindow
import com.osfans.trime.actions.phrase.PhrasePrefs
import com.osfans.trime.actions.ocr.ThemeContrast
import com.osfans.trime.actions.practice.PracticeGate
import com.osfans.trime.actions.practice.PracticePrefs
import com.osfans.trime.data.packaging.PackageSchemaList
import com.osfans.trime.data.packaging.PackageStateManager
import com.osfans.trime.data.packaging.SchemaPackageManager
import com.osfans.trime.data.packaging.SchemaPackStore
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.theme.ColorManager
import com.osfans.trime.data.theme.ThemeManager
import com.osfans.trime.daemon.RimeDaemon
import com.osfans.trime.ime.bar.ToolbarItems
import com.osfans.trime.ime.clipboard.ClipboardWindow
import com.osfans.trime.actions.shot.ShotActions
import com.osfans.trime.actions.shot.ShotBallOverlay
import com.osfans.trime.actions.shot.ShotBallPrefs
import com.osfans.trime.actions.shot.ShotService
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.ime.keyboard.KeyboardWindow
import com.osfans.trime.ime.window.BoardWindow
import com.osfans.trime.ime.window.BoardWindowManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * 键盘与方案面板（主题 token `BambooKeyPanel`，也可由「长按切换键」打开）。
 *
 * 为什么不用主题自带的切换弹窗：
 *  * 那个弹窗一格只能发一个按键动作，**跑不了我们的代码**——切不了方案、写不了
 *    [WanxiangPrefs.layout]、也没法显示状态；
 *  * 它固定 5 列、只能放一段文字或一个图标，一屏放不下所有入口。
 *
 * 这个面板一屏 4 列 × 3 行放完所有入口，点击一次把该做的事一起做完：
 * 切键盘 + 回写形态（[KeyboardWindow.switchKeyboard] 的 fromUser 分支会回写）、
 * 需要时切方案、然后收起回键盘。
 */
class KeyPanelWindow : BoardWindow.BarBoardWindow() {
    // 要顶栏（← 返回键盘）；没有这层时主题那颗齿轮会留在原位，用户会以为返回不了。
    override val title: String = "功能面板"
    private val service: TrimeInputMethodService
        get() = TrimeInputMethodService.current
            ?: error("key panel: IME service is not available")

    private val windowManager: BoardWindowManager
        get() = BoardWindowManager.current
            ?: error("key panel: board window manager is not available")

    /** 最近挂上的键盘窗口（挂载时记一份，见 [KeyboardWindow.Companion.instance]）。 */
    private fun keyboard(): KeyboardWindow? = KeyboardWindow.instance

    private var density = 3f
    private var rootView: View? = null
    private var bodyBox: LinearLayout? = null
    private var statusView: TextView? = null
    private var t9Tab: TextView? = null
    private var baseTab: TextView? = null
    private var proTab: TextView? = null

    private var colorBack = 0xFF202420.toInt()
    private var colorKeyBg = 0xFF2B302B.toInt()
    private var colorKeyText = 0xFFF2F0E8.toInt()
    private var colorSub = 0xFF8A8A80.toInt()
    private var colorAccent = 0xFF6FAE8F.toInt()

    /** 串行化面板切换时的 schema_list 读-改-写（见 [switchSchema]）。 */
    private val schemaSwitchMutex = Mutex()

    override fun onCreateView(): View {
        val created =
            runCatching { buildView() }
                .onFailure { Timber.e(it, "key panel: buildView failed") }
                .getOrElse { plainView() }
        // 外面套一层 FrameLayout：面板内的「工具栏设置」弹窗要能盖在整块面板上，
        // 又不必新建 Activity/对话框（输入法窗口里起对话框容易被系统键盘抢焦点）。
        rootView =
            FrameLayout(context).apply {
                addView(created, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            }
        return rootView!!
    }

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    /** 面板开着时别人改了练习开关，这里跟着重建一次格子状态。 */
    private val panelPrefWatcher: (String) -> Unit = {
        if (active) mainHandler.post { runCatching { rebuild() } }
    }

    override fun onAttached() {
        active = true
        rebuild()
        runCatching { PracticePrefs.addWatcher(panelPrefWatcher) }
    }

    override fun onDetached() {
        active = false
        runCatching { PracticePrefs.removeWatcher(panelPrefWatcher) }
    }

    override fun toString(): String = "KeyPanelWindow"

    // ---------------------------------------------------------------- 视图

    private fun buildView(): View {
        density = context.resources.displayMetrics.density
        val gap = dp(4)

        fun color(key: String, fallback: Int): Int =
            runCatching { ColorManager.getColorOr(key, fallback) }
                .onFailure { Timber.w(it, "key panel: color '$key' unavailable") }
                .getOrDefault(fallback)

        colorBack = color("back_color", 0xFF202420.toInt())
        // 按钮底色：主题 key_back_color；低对比度主题下与面板底色太接近，按反差自动调深/调亮
        colorKeyBg =
            ThemeContrast.distinctFrom(
                colorBack,
                color("key_back_color", 0xFF2B302B.toInt()),
            )
        colorKeyText =
            ThemeContrast.readableOn(colorKeyBg, color("key_text_color", 0xFFF2F0E8.toInt()))
        colorSub =
            ThemeContrast.readableOn(
                colorBack,
                color("key_symbol_color", 0xFF8A8A80.toInt()),
                ThemeContrast.MIN_SUB,
            )
        colorAccent = color("hilited_key_back_color", 0xFF6FAE8F.toInt())

        val root =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(gap, gap, gap, gap)
                background =
                    GradientDrawable().apply {
                        setColor(colorBack)
                        cornerRadius = dp(12).toFloat()
                    }
                clipToOutline = true
            }

        // 顶部：标题 + 当前状态 + Base/Pro 胶囊 + 收起
        val header =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), 0, 0, 0)
            }
        header.addView(
            TextView(context).apply {
                text = "键盘与方案"
                setTextColor(colorKeyText)
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                includeFontPadding = false
            },
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT),
        )
        statusView =
            TextView(context).apply {
                textSize = 10f
                includeFontPadding = false
                setTextColor(colorSub)
                ellipsize = TextUtils.TruncateAt.END
                maxLines = 1
                setPadding(dp(6), 0, dp(4), 0)
            }
        header.addView(statusView, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))

        // T9/Base/Pro 三段胶囊：点哪段就把**当前方案**切过去，不写任何偏好参数
        val capsule =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                background =
                    GradientDrawable().apply {
                        setColor(colorKeyBg)
                        cornerRadius = dp(8).toFloat()
                    }
                setPadding(dp(2), dp(2), dp(2), dp(2))
                clipToOutline = true
            }
        t9Tab = capsuleTab("T9") { switchSchema(SCHEMA_T9) }
        baseTab = capsuleTab("Base") { switchSchema(SCHEMA_BASE) }
        proTab = capsuleTab("Pro") { switchSchema(SCHEMA_PRO) }
        capsule.addView(t9Tab, LinearLayout.LayoutParams(dp(34), dp(24)))
        capsule.addView(baseTab, LinearLayout.LayoutParams(dp(40), dp(24)))
        capsule.addView(proTab, LinearLayout.LayoutParams(dp(34), dp(24)))
        header.addView(
            capsule,
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(4) },
        )

        root.addView(header, LinearLayout.LayoutParams(MATCH_PARENT, dp(34)))

        // 主区：4 列 × 3 行，正常一屏放得下；以后加东西再往上滑，不用改布局
        bodyBox = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val scroll =
            ScrollView(context).apply {
                isFillViewport = true
                overScrollMode = View.OVER_SCROLL_NEVER
                addView(bodyBox, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }
        root.addView(
            scroll,
            LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { topMargin = dp(2) },
        )

        // 底部「收起」：不占整行，宽度取 1/3 行宽、高度 29dp，居中。
        root.addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
                addView(
                    bottomBar("收起") { leaveToKeyboard() },
                    LinearLayout.LayoutParams(0, dp(29), 1f),
                )
                addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            },
            LinearLayout.LayoutParams(MATCH_PARENT, dp(29)).apply { topMargin = dp(6) },
        )
        return root
    }

    private fun plainView(): View =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = GradientDrawable().apply { setColor(0xFF202420.toInt()) }
            addView(
                TextView(context).apply {
                    text = "面板没能画出来，点下面回键盘"
                    setTextColor(0xFFF2F0E8.toInt())
                    textSize = 14f
                },
                LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f),
            )
            addView(
                smallButton("返回键盘") { leaveToKeyboard() },
                LinearLayout.LayoutParams(MATCH_PARENT, dp(34)),
            )
        }

    private data class Cell(
        val id: String,
        val title: String,
        val sub: String,
        val icon: String,
        val kind: Kind,
        /** 键盘格子放 keyboardId，功能格子放动作名。 */
        val arg: String = "",
    )

    private enum class Kind { KEYBOARD, ACTION }

    private fun rebuild() {
        val box = bodyBox ?: return
        // 状态行读**真实状态**，不用偏好拼：当前键盘取自 KeyboardWindow，
        // 当前方案取自引擎，用户自己的方案（rime_ice / luna_pinyin 等）也照实显示。
        val currentKb = keyboard()?.currentId.orEmpty()
        val currentSchema = RimeDaemon.currentSchemaId
        statusView?.text = buildString {
            append(keyboardLabel(currentKb))
            append(" · ")
            append(currentSchema.ifEmpty { "未选方案" })
        }
        // 标签是否可用与切换入口同源：只看包目录里有没有对应方案文件，不要求 manifest，
        // 避免用户自己拷入的 Base/Pro 包出现“能切但标签仍显示未就绪”。
        val baseDir = SchemaPackStore.dir(SchemaPackStore.BASE_ID)
        val proDir = SchemaPackStore.dir(SchemaPackStore.PRO_ID)
        t9Tab?.let {
            styleTab(it, currentSchema == SCHEMA_T9, isPanelSchemaDeployed(baseDir, SCHEMA_T9))
        }
        baseTab?.let {
            styleTab(it, currentSchema == SCHEMA_BASE, isPanelSchemaDeployed(baseDir, SCHEMA_BASE))
        }
        proTab?.let {
            styleTab(it, currentSchema == SCHEMA_PRO, isPanelSchemaDeployed(proDir, SCHEMA_PRO))
        }

        runCatching { PracticePrefs.init(context) }
        box.removeAllViews()
        val current = keyboard()?.currentId.orEmpty()

        val row1 =
            listOf(
                Cell("k26", "26 键", "", "cmd_keyboard", Kind.KEYBOARD, "default"),
                Cell(
                    "k26n",
                    "26 键",
                    "无数字行",
                    "cmd_keyboard",
                    Kind.KEYBOARD,
                    "wanxiang_26nodigit",
                ),
                Cell("kt9", "九宫格", "T9", "cmd_dialpad", Kind.KEYBOARD, "wanxiang_t9"),
                Cell("k18", "18 键", "/18jian", "cmd_keyboard", Kind.KEYBOARD, "wanxiang_18key"),
                Cell("k14", "14 键", "/14jian", "cmd_keyboard", Kind.KEYBOARD, "wanxiang_14key"),
            )
        val row2 =
            listOf(
                Cell("kqj", "四排七键", "", "cmd_view_grid", Kind.KEYBOARD, "qijian"),
                Cell("kxh", "小鹤", "", "cmd_bird", Kind.KEYBOARD, "xiaohe"),
                Cell("ken", "English", "", "cmd_alphabetical_variant", Kind.KEYBOARD, "wanxiang_english"),
                Cell("asym", "符号", "", "cmd_symbol", Kind.ACTION, "symbol"),
            )
        val row3 =
            listOf(
                Cell("ahw", "手写", "", "cmd_draw", Kind.ACTION, "handwriting"),
                Cell("aocr", "拍照", "", "cmd_camera", Kind.ACTION, "ocr"),
                Cell("aai", "功能模式", "", "cmd_robot", Kind.ACTION, "ai"),
                Cell("aclip", "剪贴板", "", "cmd_clipboard_text", Kind.ACTION, "clipboard"),
                Cell("ashot", "截图", "", "cmd_monitor_screenshot", Kind.ACTION, "shot"),
            Cell(
                "anumrow",
                "数字行",
                if (WanxiangPrefs.hideNumberRow) "已隐藏" else "显示中",
                "cmd_numeric",
                Kind.ACTION,
                "num_row",
            ),
                Cell("ashotball", "截图浮球", if (ShotBallPrefs.enabled) "已开启" else "", "cmd_monitor_screenshot", Kind.ACTION, "shot_ball"),
                Cell(
                    "apractice",
                    "打字练习",
                    if (PracticePrefs.enabled) "已开启" else "",
                    "cmd_pencil",
                    Kind.ACTION,
                    "practice",
                ),
                Cell("aphrase", "添加短语", "", "cmd_plus", Kind.ACTION, "phrase_add"),
                Cell("atoolbar", "工具栏设置", "", "cmd_dots_horizontal", Kind.ACTION, "toolbar_settings"),
            )

        // 每行最多 4 个：多了自动换行，绝不挤成 5 个一行
        for (chunk in (row1 + row2 + if (WanxiangPrefs.panelShowActions) row3 else emptyList()).chunked(COLUMNS)) {
            addRow(box, chunk, current)
        }
    }

    private fun addRow(
        box: LinearLayout,
        cells: List<Cell>,
        current: String,
    ) {
        val row =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
            }
        for (cell in cells) {
            row.addView(
                cellView(cell, (cell.kind == Kind.KEYBOARD && kbCellActive(cell.arg, current)) ||
                    (cell.arg == "practice" && PracticePrefs.enabled)),
                LinearLayout.LayoutParams(0, dp(58), 1f).apply {
                    setMargins(dp(2), dp(2), dp(2), dp(2))
                },
            )
        }
        // 末尾不足 4 个时补占位，保证每格都是 1/4 宽 —— 否则最后一行只有一个格子会被拉成整行宽
        repeat(COLUMNS - cells.size) {
            row.addView(
                View(context),
                LinearLayout.LayoutParams(0, dp(58), 1f).apply {
                    setMargins(dp(2), dp(2), dp(2), dp(2))
                },
            )
        }
        box.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    private fun cellView(
        item: Cell,
        active: Boolean,
    ): View {
        val cell =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                setPadding(dp(2), dp(3), dp(2), dp(3))
                background =
                    GradientDrawable().apply {
                        setColor(if (active) colorAccent else colorKeyBg)
                        cornerRadius = dp(9).toFloat()
                    }
            }

        // 一行「图标 + 名字 + 勾」：勾放右侧，当前项一眼可见
        val top =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
        val iconView =
            ImageView(context).apply {
                val drawable =
                    runCatching {
                        IconicsDrawable(context, item.icon).apply {
                            sizePx = dp(20)
                            colorFilter =
                                PorterDuffColorFilter(
                                    if (active) colorBack else colorKeyText,
                                    PorterDuff.Mode.SRC_IN,
                                )
                        }
                    }.getOrNull()
                if (drawable != null) setImageDrawable(drawable) else visibility = View.GONE
            }
        top.addView(iconView, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(3) })
        top.addView(
            TextView(context).apply {
                text = item.title
                textSize = 12f
                gravity = Gravity.CENTER
                includeFontPadding = false
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(if (active) colorBack else colorKeyText)
                TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                    this, 8, 12, 1, TypedValue.COMPLEX_UNIT_SP,
                )
            },
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT),
        )
        if (active) {
            top.addView(
                TextView(context).apply {
                    text = "✓"
                    textSize = 12f
                    includeFontPadding = false
                    setTextColor(colorBack)
                },
                LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(2) },
            )
        }
        cell.addView(top, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))

        if (item.sub.isNotEmpty()) {
            cell.addView(
                TextView(context).apply {
                    text = item.sub
                    textSize = 9f
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    maxLines = 1
                    setTextColor(if (active) colorBack else colorSub)
                },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
            )
        }

        cell.setOnClickListener { onTapped(item) }
        return cell
    }

    private fun onTapped(item: Cell) {
        when (item.kind) {
            Kind.KEYBOARD -> {
                val target = item.arg
                if (isPanelSwitchBlocked(RimeDaemon.isDeploying, WanxiangLayoutSync.isSwitching)) {
                    toast(LAYOUT_SWITCH_BUSY_TOAST)
                    return
                }
                if (keyboard()?.presetIds?.contains(target) != true) {
                    toast("当前主题里没有这个键盘")
                    return
                }
                // 点键盘格：先切 id，再把键盘挂上去。
                // 以前只 switchKeyboard 不 attach —— 面板还在屏幕上时代码「切了」，屏幕却没变。
                // 只有面板里点布局键盘才触发转写 patch 与部署。
                runCatching {
                    KeyboardWindow.instance?.switchKeyboard(
                        target,
                        fromUser = true,
                        syncWanxiangLayout = true,
                    )
                }
                    .onFailure { Timber.w(it, "key panel: switchKeyboard failed") }
                active = false
                runCatching { windowManager.attachWindow(KeyboardWindow) }
                    .onFailure { Timber.w(it, "key panel: attach keyboard failed") }
            }
            Kind.ACTION -> {
                when (item.arg) {
                    "symbol" -> SymbolPanelWindow.instance.openFromToken(SymbolPanelWindow.TOKEN_SYMBOL)
                    "handwriting" -> windowManager.attachWindow(HandwritingWindow.instance)
                    "ocr" -> windowManager.attachWindow(OcrWindow.instance)
                    "ai" -> windowManager.attachWindow(AiPanelWindow.instance)
                    "clipboard" -> windowManager.attachWindow(ClipboardWindow())
                    "num_row" -> {
                        val want = !WanxiangPrefs.hideNumberRow
                        WanxiangPrefs.hideNumberRow = want
                        rebuild()
                        KeyboardWindow.instance?.reloadCurrentKeyboard()
                        toast(if (want) "已隐藏数字行" else "已显示数字行")
                    }
                    "shot_ball" -> {
                        val ctx = service ?: return
                        if (!ShotService.isGranted(ctx)) {
                            toast("截图浮球需要无障碍权限：设置 → 辅助功能 → 无障碍 → 已下载的服务 → BambooIME → 打开「截图」")
                            ShotActions.openAccessibilitySettings(ctx)
                            return
                        }
                        val want = !ShotBallPrefs.enabled
                        ShotBallPrefs.enabled = want
                        if (want) ShotBallOverlay.show() else ShotBallOverlay.hide()
                        toast(if (want) "截图浮球已开启" else "截图浮球已关闭")
                        rebuild()
                    }
                    "shot" -> {
                        // 截图是独立功能：先离开面板并收起键盘，由 ShotActions 负责抓屏与显示框选界面
                        leaveToKeyboard()
                        ShotActions.start(service)
                    }
                    "glossary" -> {
                        GlossaryPrefs.enabled = !GlossaryPrefs.enabled
                        toast(if (GlossaryPrefs.enabled) "已开启外语学习" else "已关闭外语学习")
                        rebuild()
                    }
                    "practice" -> {
                        PracticeGate.dispatch(PracticeGate.Action.TOGGLE_ENABLED, context)
                        toast(if (PracticePrefs.enabled) "打字练习已开启" else "打字练习已关闭")
                        rebuild()
                    }
                    "phrase_add" -> {
                        // 关掉过短语的，点这里顺手打开：用户此刻的意图就是「加一条」
                        if (!PhrasePrefs.enabled) {
                            PhrasePrefs.enabled = true
                            toast("已自动打开自定义短语")
                        }
                        // 输入法窗口不能给自己打字，所以用一个透明对话框主题的 Activity，
                        // 由系统把「我们的键盘」发给它——中文候选、英文、数字都是原生行为。
                        leaveToKeyboard()
                        context.startActivity(com.osfans.trime.ui.main.PhraseEditActivity.intent(context, newTask = true))
                    }
                    "toolbar_settings" -> openToolbarSettings()
                    else -> toast("还没接这个入口")
                }
            }
        }
    }

    /**
     * 切**当前方案**（不是切偏好）。
     *
     * 对齐设置页「方案包管理」的 useSchema：目标没启用就把它**追加**进该包的
     * `schema_list`（保留其它已启用方案），再 `selectSchema`；同包直接切，只有跨包
     * （Base ↔ Pro）才走 `switchPackage` 重启一次引擎。这里不部署、不覆盖方案列表、
     * 也不做任何方案快照恢复。
     * 编码方式/键盘形态/辅助码一律不写：那些归「输入方案配置向导」，这里只切当前用哪个方案。
     * 包目录里没有目标 `<schema>.schema.yaml` 时只提示「未部署该方案」，不写盘不重启；
     * 是否有应用安装器写入的 `pkg-manifest.json` 不影响切换资格。
     *
     * 「自动切换布局」开启时，切到 Base/Pro 主方案后键盘仍是现在用的布局类别，所以先按全局
     * 当前布局把目标方案的转写对齐（见 [WanxiangLayoutSync.prepareLayoutForSchemaSwitch]）：
     * 跨包预写、随 `switchPackage` 重启的增量部署一并生效；同包切完再定向部署/重载一次。
     * 官方 T9 与非万象方案不同步转写；方案偏好（全拼/双拼/辅助码）在这里一律不改。
     */
    private fun switchSchema(schema: String) {
        if (isPanelSwitchBlocked(RimeDaemon.isDeploying, WanxiangLayoutSync.isSwitching)) {
            toast(LAYOUT_SWITCH_BUSY_TOAST)
            return
        }
        if (RimeDaemon.currentSchemaId == schema) {
            toast("当前就是这个方案")
            return
        }
        val pkg = panelSchemaPackage(schema)
        if (pkg == null || !isPanelSchemaDeployed(SchemaPackStore.dir(pkg), schema)) {
            toast(SCHEMA_NOT_DEPLOYED_TOAST)
            return
        }
        // 切方案连同随后的布局同步/部署视为一次「切换中」：期间面板的布局键盘与胶囊都禁用。
        if (!WanxiangLayoutSync.tryBeginPanelSwitch()) {
            toast(LAYOUT_SWITCH_BUSY_TOAST)
            return
        }
        // 只有确实要切换（已通过忙碌/当前相同/未部署校验并占住切换状态）才提示。
        toast(SCHEMA_SWITCHING_TOAST)
        TrimeApplication.getInstance().coroutineScope.launch {
            try {
                // 读-追加-写要在同一把锁里：快速连点两个胶囊时不能各读旧列表再互相覆盖。
                val enabled = withContext(Dispatchers.IO) {
                    schemaSwitchMutex.withLock {
                        val current = PackageSchemaList.read(pkg)
                        val wanted = schemasAfterEnabling(current, schema)
                        if (wanted == current) true else PackageSchemaList.write(pkg, wanted)
                    }
                }
                if (!enabled) {
                    toast(SCHEMA_LIST_WRITE_FAILED_TOAST)
                    return@launch
                }
                val ime = TrimeInputMethodService.current
                if (ime == null) {
                    toast(SCHEMA_SWITCH_FAILED_TOAST)
                    return@launch
                }
                val crossPackage = SchemaPackageManager.activePackageId != pkg
                // 跨包：预写后的文件随 switchPackage 重启触发的增量部署一并编译。
                // 同包：selectSchema 不重启引擎，返回 DEPLOY_AFTER_SWITCH，切完再部署/重载。
                val layoutFlow =
                    WanxiangLayoutSync.prepareLayoutForSchemaSwitch(
                        packageId = pkg,
                        targetSchemaId = schema,
                        samePackage = !crossPackage,
                    )
                // postRimeJob 在 rime-main 线程执行，只切方案；布局部署要等它结束再到外面做：
                // 共享部署锁持有者可能正在等 rime-main，不能反过来在 rime-main 里等这把锁。
                var switched = false
                val job = ime.postRimeJob {
                    var ok = true
                    try {
                        // 同包只切当前方案，不重启引擎；跨包（Base ↔ Pro）才 switchPackage 重启一次。
                        // Rime.switchPackage 内部吞掉异常并返回 false，不能只看有没有抛异常。
                        if (SchemaPackageManager.activePackageId != pkg && !switchPackage(pkg)) {
                            ok = false
                        }
                        if (ok) {
                            selectSchema(schema)
                            PackageStateManager.updateSchemaAndTheme(
                                pkg,
                                lastSchemaId = schema,
                                lastThemeId = ThemeManager.prefs.selectedTheme.getValue(),
                            )
                        }
                    } catch (e: Exception) {
                        ok = false
                        Timber.w(e, "key panel: switch schema failed")
                    }
                    switched = ok
                }
                job.join()
                if (switched && layoutFlow == SchemaSwitchLayoutFlow.DEPLOY_AFTER_SWITCH) {
                    val deployed =
                        runCatching {
                            WanxiangLayoutSync.deployAfterSchemaSwitch(pkg, schema)
                        }.onFailure {
                            Timber.w(it, "key panel: layout deploy after schema switch failed")
                        }.getOrDefault(false)
                    if (!deployed) {
                        Timber.w(
                            "key panel: layout for schema %s was not deployed after switching",
                            schema,
                        )
                    }
                }
                mainHandler.post {
                    if (switched) rebuild() else toast(SCHEMA_SWITCH_FAILED_TOAST)
                }
            } finally {
                WanxiangLayoutSync.endPanelSwitch()
            }
        }
    }

    // ------------------------------------------------------------ 工具栏设置弹窗

    private var toolbarSettingsOverlay: View? = null

    private val overlayTag = "toolbar_settings_overlay"

    private fun openToolbarSettings() {
        val host = rootView as? FrameLayout
        if (host == null) {
            toast("工具栏设置打不开：面板还没画出来")
            return
        }
        // 旧实现用「有引用就 return」防重入：面板窗口重挂过一次后，引用还指着已经不在屏幕上的旧层，
        // 于是第二次点击静默失败（没有弹窗也没有 toast）。现在每次打开都先清残留、再重建。
        for (i in host.childCount - 1 downTo 0) {
            if (host.getChildAt(i).tag == overlayTag) host.removeViewAt(i)
        }
        toolbarSettingsOverlay = null
        val overlay =
            runCatching { buildToolbarSettings() }
                .onFailure {
                    Timber.e(it, "key panel: build toolbar settings failed")
                    toast("工具栏设置打开失败")
                }
                .getOrNull()
                ?: return
        overlay.tag = overlayTag
        toolbarSettingsOverlay = overlay
        overlay.addOnAttachStateChangeListener(
            object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    AppPrefs.keepInputViewAlive = true
                }

                override fun onViewDetachedFromWindow(v: View) {
                    AppPrefs.keepInputViewAlive = false
                }
            },
        )
        host.addView(overlay, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    private fun closeToolbarSettings() {
        val overlay = toolbarSettingsOverlay
        toolbarSettingsOverlay = null
        (overlay?.parent as? FrameLayout)?.removeView(overlay)
    }

    /** 工具栏设置里改完立刻让顶栏生效（不重建输入视图，避免键盘跳动/面板被关掉）。 */
    private fun refreshToolbarBar() {
        runCatching { service.currentInputView?.refreshToolbarChrome() }
            .onFailure { Timber.w(it, "key panel: refresh toolbar failed") }
    }

    private fun buildToolbarSettings(): View {
        val ctx = context
        val dim =
            FrameLayout(ctx).apply {
                setBackgroundColor(0xB3000000.toInt())
                isClickable = true
                isFocusable = true
            }
        val card =
            LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(10), dp(14), dp(10))
                background =
                    GradientDrawable().apply {
                        setColor(colorBack)
                        cornerRadius = dp(14).toFloat()
                        setStroke(dp(1), 0x33FFFFFF)
                    }
            }

        val header =
            LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
        header.addView(
            TextView(ctx).apply {
                text = "工具栏设置"
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                includeFontPadding = false
                setTextColor(colorKeyText)
            },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
        )
        header.addView(
            smallButton("完成") { closeToolbarSettings() },
            LinearLayout.LayoutParams(WRAP_CONTENT, dp(28)),
        )
        card.addView(header, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val body = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        // 1. 隐藏工具栏
        val hideRow =
            LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(10), 0, dp(10))
            }
        val hideText = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        hideText.addView(
            TextView(ctx).apply {
                text = "隐藏工具栏"
                textSize = 13f
                includeFontPadding = false
                setTextColor(colorKeyText)
            },
        )
        hideText.addView(
            TextView(ctx).apply {
                text = "只收起按钮、键盘高度不变；键盘上沿会出现一个把手，点它展开"
                textSize = 10f
                includeFontPadding = false
                setTextColor(colorSub)
            },
        )
        hideRow.addView(hideText, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        hideRow.addView(
            toggleSwitch(ToolbarItems.hideToolbar()) { hidden ->
                ToolbarItems.setHideToolbar(hidden)
                refreshToolbarBar()
            },
        )
        body.addView(hideRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        body.addView(divider())

        // 2. 键盘上沿 20dp 把手的不透明度（隐藏工具栏后唯一的展开入口）
        val handleAlphaRow =
            handleAlphaRow(ToolbarItems.handleAlpha()) { percent ->
                ToolbarItems.setHandleAlpha(percent)
                runCatching { service.currentInputView?.refreshHandleAlpha() }
                    .onFailure { Timber.w(it, "key panel: refresh handle alpha failed") }
            }
        body.addView(handleAlphaRow)
        body.addView(divider())

        // 3. 工具条显示项
        body.addView(
            TextView(ctx).apply {
                text = "工具栏显示项"
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                includeFontPadding = false
                setTextColor(colorKeyText)
                setPadding(0, dp(8), 0, dp(4))
            },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
        )
        val items = ToolbarItems.items(ThemeManager.activeTheme)
        if (items.isEmpty()) {
            body.addView(
                TextView(ctx).apply {
                    text = "当前主题没有可配置的工具条按钮"
                    textSize = 11f
                    includeFontPadding = false
                    setTextColor(colorSub)
                    setPadding(0, dp(4), 0, dp(4))
                },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
            )
        } else {
            items.forEach { body.addView(toolbarItemRow(it)) }
        }
        body.addView(
            TextView(ctx).apply {
                text = "取消勾选的按钮不会显示在工具条上；改完立即生效。"
                textSize = 10f
                includeFontPadding = false
                setTextColor(colorSub)
                setPadding(0, dp(8), 0, 0)
            },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
        )

        val scroll =
            ScrollView(ctx).apply {
                isFillViewport = true
                overScrollMode = View.OVER_SCROLL_NEVER
                addView(body, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }
        card.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        dim.addView(
            card,
            FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT).apply {
                setMargins(dp(8), dp(8), dp(8), dp(8))
            },
        )
        return dim
    }

    private fun divider(): View =
        View(context).apply {
            setBackgroundColor(0x2EFFFFFF)
            layoutParams =
                LinearLayout.LayoutParams(MATCH_PARENT, dp(1)).apply {
                    topMargin = dp(6)
                    bottomMargin = dp(6)
                }
        }

    /**
     * 两段式选择行：标题 + 说明 + 固定配色的滑动块。
     *
     * 配色写死、不取主题——旧 pill 用 colorKeyBg/colorAccent，某些主题下和卡片底色几乎同色，
     * 看不出当前选中哪一项。
     */
    private fun segmentedSettingsRow(
        title: String,
        summary: String,
        labels: List<String>,
        initialIndex: Int,
        onPick: (Int) -> Unit,
    ): View {
        val row =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(8), 0, dp(8))
            }
        val head =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
        head.addView(
            TextView(context).apply {
                text = title
                textSize = 13f
                includeFontPadding = false
                setTextColor(colorKeyText)
            },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
        )
        head.addView(
            SegmentedBlock(labels, initialIndex) { index -> onPick(index) },
            LinearLayout.LayoutParams(dp(96), dp(28)),
        )
        row.addView(head, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        row.addView(
            TextView(context).apply {
                text = summary
                textSize = 10f
                includeFontPadding = false
                setTextColor(colorSub)
                setPadding(0, dp(2), 0, 0)
            },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
        )
        return row
    }

    /** 「把手」不透明度滑条：0–100%，拖动即时改把手 alpha，不重建输入视图。 */
    private fun handleAlphaRow(
        initial: Int,
        onChange: (Int) -> Unit,
    ): View {
        val row =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, 0, 0, dp(4))
            }
        val head =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
        head.addView(
            TextView(context).apply {
                text = "把手不透明度"
                textSize = 12f
                includeFontPadding = false
                setTextColor(colorKeyText)
            },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
        )
        val value =
            TextView(context).apply {
                text = "$initial%"
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                includeFontPadding = false
                setTextColor(0xFF2F6B3F.toInt())
            }
        head.addView(value)
        row.addView(head, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        val bar =
            SeekBar(context).apply {
                max = 100
                progress = initial.coerceIn(0, 100)
                progressTintList = ColorStateList.valueOf(0xFF2F6B3F.toInt())
                progressBackgroundTintList = ColorStateList.valueOf(0xFF3A403A.toInt())
                thumbTintList = ColorStateList.valueOf(0xFFF7F7F7.toInt())
                setPadding(0, dp(2), 0, 0)
            }
        bar.setOnSeekBarChangeListener(
            object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(
                    seekBar: SeekBar,
                    progress: Int,
                    fromUser: Boolean,
                ) {
                    value.text = "$progress%"
                    if (fromUser) onChange(progress)
                }

                override fun onStartTrackingTouch(seekBar: SeekBar) {}

                override fun onStopTrackingTouch(seekBar: SeekBar) {}
            },
        )
        row.addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        return row
    }

    /**
     * 紧凑两段式滑动块（放在设置标题同一行右侧，96×28dp）。
     *
     * 全自绘而不是用子 View：子 View 宽度要等 layout 后才知道，首帧会是一片空白，
     * 用户报「刚进设置框看不到状态、点一下才显示」正是这个问题；自绘在 onDraw 里
     * 直接按当前 width/height 画轨道、滑块和两段文字，任何一帧都是完整状态。
     *
     * 配色固定（不随主题）：轨道 #2A2F2B、描边 #5E665E、滑块墨绿 #2F6B3F、
     * 选中字 #F2F7F2、未选中字 #E6ECE6。
     */
    private inner class SegmentedBlock(
        labels: List<String>,
        initialIndex: Int,
        private val onPick: (Int) -> Unit,
    ) : View(context) {
        private val labelList = labels.toList()
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val strokePaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = dp(1).toFloat()
                color = 0xFF5E665E.toInt()
            }
        private val textPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textAlign = Paint.Align.CENTER
                typeface = Typeface.DEFAULT_BOLD
                textSize = dp(11).toFloat()
            }
        private val trackRect = RectF()
        private val sliderRect = RectF()
        private var index = initialIndex.coerceIn(0, labelList.size - 1)

        init {
            isClickable = true
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val pad = dp(2).toFloat()
            val radius = (h - pad * 2) / 2f
            fillPaint.color = 0xFF2A2F2B.toInt()
            trackRect.set(0f, 0f, w, h)
            canvas.drawRoundRect(trackRect, radius, radius, fillPaint)
            canvas.drawRoundRect(trackRect, radius, radius, strokePaint)

            val segW = (w - pad * 2) / labelList.size.coerceAtLeast(1)
            sliderRect.set(pad + segW * index, pad, pad + segW * (index + 1), h - pad)
            fillPaint.color = 0xFF2F6B3F.toInt()
            canvas.drawRoundRect(sliderRect, radius, radius, fillPaint)

            val baseline = h / 2f - (textPaint.ascent() + textPaint.descent()) / 2f
            labelList.forEachIndexed { i, label ->
                textPaint.color = if (i == index) 0xFFF2F7F2.toInt() else 0xFFE6ECE6.toInt()
                canvas.drawText(label, pad + segW * (i + 0.5f), baseline, textPaint)
            }
        }

        private fun select(i: Int) {
            val next = i.coerceIn(0, labelList.size - 1)
            if (next == index) return
            index = next
            invalidate()
            onPick(index)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (labelList.size < 2) return super.onTouchEvent(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN,
                MotionEvent.ACTION_MOVE,
                -> {
                    val pad = dp(2).toFloat()
                    val per = (width - pad * 2) / labelList.size
                    if (per > 0f) select(((event.x - pad) / per).toInt())
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    performClick()
                    return true
                }
                MotionEvent.ACTION_CANCEL -> return true
                else -> return super.onTouchEvent(event)
            }
        }

        override fun performClick(): Boolean {
            super.performClick()
            return true
        }
    }

    /**
     * 开关：开启时整块绿色底、圆球落在右侧；关闭时深灰底 + 描边、圆球在左侧。
     *
     * 圆球位置用 translationX 而不是改 gravity——改 LayoutParams 不会自动重排，
     * 只有下一次整表 layout 才会跳过去，表现为「颜色变了、圆球不动」。
     */
    private fun toggleSwitch(
        initial: Boolean,
        onChange: (Boolean) -> Unit,
    ): View {
        val trackW = dp(46)
        val trackH = dp(26)
        val knobSize = dp(20)
        val inset = dp(3)
        val track = FrameLayout(context)
        val trackBg = GradientDrawable()
        val knob =
            View(context).apply {
                layoutParams =
                    FrameLayout.LayoutParams(knobSize, knobSize).apply {
                        gravity = Gravity.START or Gravity.CENTER_VERTICAL
                        leftMargin = inset
                    }
                background =
                    GradientDrawable().apply {
                        setColor(0xFFF7F7F7.toInt())
                        cornerRadius = knobSize / 2f
                    }
            }
        fun apply(checked: Boolean) {
            // 开启：整块墨绿底；关闭：深灰底。两者和面板底色都有明显对比。
            trackBg.setColor(if (checked) 0xFF2F6B3F.toInt() else 0xFF50564F.toInt())
            trackBg.cornerRadius = trackH / 2f
            trackBg.setStroke(dp(1), if (checked) 0xFF1E4A2A.toInt() else 0xFF7A817A.toInt())
            track.background = trackBg
            knob.translationX = if (checked) (trackW - knobSize - inset * 2).toFloat() else 0f
        }
        track.addView(knob)
        track.layoutParams = LinearLayout.LayoutParams(trackW, trackH)
        track.isClickable = true
        var checked = initial
        apply(checked)
        track.setOnClickListener {
            checked = !checked
            apply(checked)
            onChange(checked)
        }
        return track
    }

    private fun toolbarItemRow(item: ToolbarItems.Item): View {
        val row =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                setPadding(dp(2), dp(6), dp(2), dp(6))
            }
        val iconView = ImageView(context)
        val drawable = toolbarIcon(item.iconStyle) ?: toolbarIcon(fallbackIconOf(item))
        if (drawable != null) {
            iconView.setImageDrawable(drawable)
            row.addView(iconView, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(8) })
        } else {
            // 主题没给这个按钮配图标（文字/字体样式），用首字当图标，别再让整行「只有名字」。
            row.addView(
                TextView(context).apply {
                    text = item.label.take(1)
                    textSize = 11f
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    setTextColor(colorKeyText)
                    background =
                        GradientDrawable().apply {
                            cornerRadius = dp(5).toFloat()
                            setColor(0x1FFFFFFF)
                            setStroke(dp(1), 0x33FFFFFF)
                        }
                },
                LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(8) },
            )
        }
        val textCol =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
            }
        textCol.addView(
            TextView(context).apply {
                text = item.label
                textSize = 12f
                includeFontPadding = false
                setTextColor(colorKeyText)
            },
        )
        // 附上原始 action：主题里两个按钮重名时，靠它区分谁是谁。
        textCol.addView(
            TextView(context).apply {
                text = item.key
                textSize = 8f
                includeFontPadding = false
                setTextColor(colorSub)
                maxLines = 1
            },
        )
        row.addView(textCol, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val check =
            TextView(context).apply {
                textSize = 11f
                gravity = Gravity.CENTER
                includeFontPadding = false
            }
        row.addView(check, LinearLayout.LayoutParams(dp(20), dp(20)))
        fun applyCheck() {
            val shown = !ToolbarItems.isHidden(item.key)
            check.text = if (shown) "✓" else ""
            check.setTextColor(colorBack)
            check.background =
                GradientDrawable().apply {
                    cornerRadius = dp(5).toFloat()
                    setColor(if (shown) colorAccent else 0x00000000)
                    setStroke(dp(1), if (shown) colorAccent else colorSub)
                }
        }
        applyCheck()
        row.setOnClickListener {
            ToolbarItems.setHidden(item.key, !ToolbarItems.isHidden(item.key))
            applyCheck()
            refreshToolbarBar()
        }
        return row
    }

    /** 主题没给图标时按功能补一个内置图标（cmd_* 都要选字体里真实存在的名字）。 */
    private fun fallbackIconOf(item: ToolbarItems.Item): String {
        val label = item.label
        val key = item.key.lowercase()
        return when {
            label.contains("语音") || key.contains("voice") -> "ic@cmd_microphone"
            label.contains("伸缩") || key.contains("resize") -> "ic@cmd_arrow_expand"
            label.contains("悬浮") || key.contains("float") -> "ic@cmd_open_in_new"
            label.contains("输入法") || key.contains("switch") -> "ic@cmd_swap_horizontal"
            label.contains("主题") || key.contains("theme") -> "ic@cmd_palette"
            label.contains("键盘") || key.contains("keyboard") -> "ic@cmd_keyboard"
            label.contains("设置") || key.contains("settings") -> "ic@cmd_cog"
            label.contains("剪贴") || key.contains("clip") -> "ic@cmd_clipboard_text"
            label.contains("符号") || key.contains("symbol") -> "ic@cmd_symbol"
            label.contains("表情") || key.contains("emoji") || key.contains("emoticon") -> "ic@cmd_emoticon_outline"
            label.contains("撤销") || key.contains("undo") -> "ic@cmd_undo"
            label.contains("重做") || key.contains("redo") -> "ic@cmd_redo"
            label.contains("回车") || label.contains("换行") || key.contains("enter") || key.contains("return") -> "ic@cmd_keyboard_return"
            label.contains("退格") || label.contains("删除") || key.contains("backspace") -> "ic@cmd_backspace"
            label.contains("空格") || key.contains("space") -> "ic@cmd_keyboard_space"
            label.contains("隐藏") || key.contains("hide") -> "ic@cmd_keyboard_close"
            label.contains("计算器") || key.contains("calc") -> "ic@cmd_calculator"
            label.contains("截图") || key.contains("shot") -> "ic@cmd_monitor_screenshot"
            label.contains("手写") || key.contains("draw") -> "ic@cmd_draw"
            else -> ""
        }
    }

    private fun toolbarIcon(style: String): Drawable? =
        runCatching {
            val raw = style.removePrefix("ic@")
            require(raw.isNotEmpty())
            val name = if (raw.startsWith("cmd")) raw else "cmd_$raw"
            IconicsDrawable(context, name).apply {
                sizePx = dp(20)
                colorFilter = PorterDuffColorFilter(colorKeyText, PorterDuff.Mode.SRC_IN)
            }
        }.getOrNull()

    private fun styleTab(
        tab: TextView,
        selected: Boolean,
        installed: Boolean,
    ) {
        tab.setTextColor(
            when {
                !installed -> colorSub
                selected -> colorBack
                else -> colorKeyText
            },
        )
        tab.background =
            GradientDrawable().apply {
                setColor(
                    when {
                        selected -> colorAccent
                        else -> colorKeyBg
                    },
                )
                cornerRadius = dp(6).toFloat()
            }
        tab.alpha = if (installed) 1f else 0.5f
    }

    private fun capsuleTab(
        label: String,
        onTap: () -> Unit,
    ): TextView =
        TextView(context).apply {
            text = label
            textSize = 11f
            gravity = Gravity.CENTER
            includeFontPadding = false
            isClickable = true
            setOnClickListener { onTap() }
        }

    /** 键盘 id → 显示名；认不出就直接显示 id，绝不假装成我们的键盘。 */
    /**
     * 键盘格子是否算「当前选中」。
     *
     * 26 键在主题里有两种合法 id：`default`（主题默认键盘）与 `wanxiang`
     * （方案名同名键盘，B+D 之后主方案 `wanxiang` 会解析成这个 id）。
     * 两者是同一个 45 键布局，打勾时互认，避免「顶栏显示 wanxiang、26 键却没打勾」。
     */
    private fun kbCellActive(arg: String, current: String): Boolean =
        arg == current ||
            (arg == "default" && current == "wanxiang") ||
            (arg == "wanxiang" && current == "default")

    private fun keyboardLabel(id: String): String =
        when (id) {
            "" -> "未显示键盘"
            "default", "wanxiang" -> "26 键"
            "wanxiang_26nodigit" -> "26 键·无数字行"
            "wanxiang_t9" -> "九宫格"
            "wanxiang_18key" -> "18 键"
            "wanxiang_14key" -> "14 键"
            "qijian" -> "四排七键"
            "xiaohe" -> "小鹤"
            "wanxiang_english" -> "English"
            else -> id
        }

    private fun toast(msg: String) {
        runCatching { Toast.makeText(context, msg, Toast.LENGTH_SHORT).show() }
            .onFailure { Timber.w(it, "key panel: toast failed") }
    }

    /** 底部动作条：酒红底、居中、图标在左文字在右。 */
    private fun bottomBar(
        label: String,
        onClick: () -> Unit,
    ): View =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            background =
                GradientDrawable().apply {
                    setColor(0xFF8E3B30.toInt())
                    cornerRadius = dp(9).toFloat()
                }
            addView(
                ImageView(context).apply {
                    val d =
                        runCatching {
                            IconicsDrawable(context, "cmd_chevron_down").apply {
                                sizePx = dp(18)
                                colorFilter = PorterDuffColorFilter(0xFFF6F2EA.toInt(), PorterDuff.Mode.SRC_IN)
                            }
                        }.getOrNull()
                    if (d != null) setImageDrawable(d) else visibility = View.GONE
                },
                LinearLayout.LayoutParams(dp(18), dp(18)),
            )
            addView(
                TextView(context).apply {
                    text = label
                    setTextColor(0xFFF6F2EA.toInt())
                    textSize = 13f
                    includeFontPadding = false
                    setPadding(dp(6), 0, 0, 0)
                },
                LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT),
            )
            setOnClickListener { onClick() }
        }

    private fun smallButton(
        label: String,
        onTap: () -> Unit,
    ): TextView =
        TextView(context).apply {
            text = label
            textSize = 11f
            gravity = Gravity.CENTER
            includeFontPadding = false
            setTextColor(colorKeyText)
            setPadding(dp(9), 0, dp(9), 0)
            background =
                GradientDrawable().apply {
                    setColor(colorKeyBg)
                    cornerRadius = dp(8).toFloat()
                }
            isClickable = true
            setOnClickListener { onTap() }
        }

    private fun leaveToKeyboard() {
        active = false
        // 返回上一层（没有上一层就回键盘），由 BoardWindowManager 统一处理
        runCatching { windowManager.attachWindow(KeyboardWindow) }
            .onFailure { Timber.w(it, "key panel: back failed") }
    }

    private fun dp(v: Int): Int = (v * density).toInt()

    companion object {
        /** 主题 preset 里写的文本（`text = "BambooKeyPanel"`）。 */
        const val TOKEN = "BambooKeyPanel"

        /** 每行最多几格（多了自动换行）。 */
        const val COLUMNS = 4

        /** 当前方案（三个官方方案 id）。 */
        const val SCHEMA_T9 = "wanxiang_t9"
        const val SCHEMA_BASE = "wanxiang"
        const val SCHEMA_PRO = "wanxiang_pro"

        fun isToken(text: String): Boolean = text.equals(TOKEN, ignoreCase = true)

        val instance: KeyPanelWindow by lazy { KeyPanelWindow() }

        /** 面板是否「开着」——窗口重建后靠它把面板接回来。 */
        @Volatile
        var active: Boolean = false
            private set

        fun markInactive() {
            active = false
        }

        /** 由「长按切换键」调用：把面板挂到键盘区。 */
        fun open() {
            val wm = BoardWindowManager.current ?: return
            if (wm.isAttached(instance)) return
            runCatching { wm.attachWindow(instance) }
                .onFailure { Timber.w(it, "key panel: open failed") }
        }
    }

}
