/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.bar

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.util.Size
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InlineSuggestion
import android.view.inputmethod.InlineSuggestionsResponse
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.ViewAnimator
import android.widget.inline.InlineContentView
import androidx.annotation.Keep
import androidx.annotation.RequiresApi
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import com.osfans.trime.R
import com.osfans.trime.core.RimeMessage
import com.osfans.trime.data.db.ClipboardHelper
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.prefs.PreferenceDelegate
import com.osfans.trime.data.theme.ColorManager
import com.osfans.trime.data.theme.KeyActionManager
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.ime.bar.ui.AlwaysUi
import com.osfans.trime.ime.bar.ui.CandidateUi
import com.osfans.trime.ime.bar.ui.KeyboardNavBar
import com.osfans.trime.ime.bar.ui.TabUi
import com.osfans.trime.ime.broadcast.InputBroadcastReceiver
import com.osfans.trime.ime.candidates.compact.CompactCandidateDelegate
import com.osfans.trime.ime.candidates.unrolled.window.FlexboxUnrolledCandidateWindow
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.ime.dependency.InputDependencyManager
import com.osfans.trime.ime.keyboard.CommonKeyboardActionListener
import com.osfans.trime.ime.keyboard.KeyBehavior
import com.osfans.trime.ime.keyboard.KeyboardWindow
import com.osfans.trime.ime.switches.SwitchOptionWindow
import com.osfans.trime.ime.window.BoardWindow
import com.osfans.trime.ime.window.BoardWindowManager
import com.osfans.trime.link.AsrkbVoiceHoldSessionController
import com.osfans.trime.util.AppUtils
import com.osfans.trime.util.isLandscape
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.kodein.di.instance
import splitties.dimensions.dp
import splitties.views.dsl.core.add
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.milliseconds

class InputBarDelegate : InputBroadcastReceiver {
    private val di = InputDependencyManager.getInstance().di
    private val context: Context by di.instance()
    private val service: TrimeInputMethodService by di.instance()
    private val theme: Theme by di.instance()
    private val windowManager: BoardWindowManager by di.instance()
    private val commonKeyboardActionListener: CommonKeyboardActionListener by di.instance()
    private val candidate: CompactCandidateDelegate by di.instance()
    private val keyboardWindow: KeyboardWindow by di.instance()

    val themedHeight = theme.generalStyle.run { candidateViewHeight + commentHeight }

    private val prefs = AppPrefs.defaultInstance()

    private val hideQuickBar by prefs.keyboard.hideInputBar

    /** 隐藏工具栏后，工具栏是否被用户点开（展开图标是开关，收起=只留三角）。 */
    private var toolbarExpanded = false

    @Keep
    private val toolbarPrefsChangeListener =
        PreferenceDelegate.OnChangeListener<String> { _, _ ->
            refreshToolbarChrome()
        }

    /** 设置页/面板里拖不透明度滑条时只重画把手，不重排整条工具栏。 */
    @Keep
    private val toolbarAlphaChangeListener =
        PreferenceDelegate.OnChangeListener<Int> { _, _ ->
            refreshHandleAlpha()
        }

    init {
        prefs.keyboard.toolbarHiddenItems.registerOnChangeListener(toolbarPrefsChangeListener)
        prefs.keyboard.toolbarHandleAlpha.registerOnChangeListener(toolbarAlphaChangeListener)
    }

    /**
     * 隐藏工具栏且收起、又没有候选时，条子整块收起（高度为 0，键盘上移到条子原来的位置）；
     * 一旦有候选、或用户点三角展开，条子恢复原高，行为和没开「隐藏工具栏」一样。
     */
    private val collapsedNoCandidates: Boolean
        get() = hideQuickBar && !toolbarExpanded &&
            barStateMachine.currentState == QuickBarStateMachine.State.Always

    private val shouldShowInputBar: Boolean
        get() = !collapsedNoCandidates

    private val clipboardSuggestion by prefs.clipboard.clipboardSuggestion
    private val clipboardMaskSensitive by prefs.clipboard.clipboardMaskSensitive

    private val clipboardSuggestionTimeout by prefs.clipboard.clipboardSuggestionTimeout

    private val asrkbVoiceHoldController by lazy {
        AsrkbVoiceHoldSessionController(
            service = service,
            showOverlay = { keyboardWindow.showAsrkbVoiceOverlay() },
            startWave = { keyboardWindow.startAsrkbVoiceOverlayWave() },
            updateAmplitude = { amplitude -> keyboardWindow.updateAsrkbVoiceOverlayAmplitude(amplitude) },
            hideOverlay = { keyboardWindow.hideAsrkbVoiceOverlay() },
            onSessionFinished = {
                service.postRimeJob { setRuntimeOption("_voice_assist", false) }
            },
            useAidl = { asrkbAidlVoiceInputEnabled },
        )
    }

    private val asrkbAidlVoiceInputEnabled by prefs.voiceInput.asrkbAidlVoiceInputEnabled

    private var clipboardTimeoutJob: Job? = null

    private var isClipboardFresh: Boolean = false
    private var isInlineSuggestionPresent: Boolean = false

    @Keep
    private val onClipboardUpdateListener = ClipboardHelper.OnClipboardUpdateListener {
        if (!clipboardSuggestion) return@OnClipboardUpdateListener
        val dismissedUri = service.lastDismissedUri
        if (dismissedUri != null && it.text == dismissedUri) {
            service.lastDismissedUri = null
            return@OnClipboardUpdateListener
        }
        service.lifecycleScope.launch {
            alwaysUi.clipboardUi.updateClipboardContent(it)
            if (it.text.isEmpty()) {
                isClipboardFresh = false
            } else {
                isClipboardFresh = true
                launchClipboardTimeoutJob()
            }
            evalAlwaysUiState()
        }
    }

    private fun launchClipboardTimeoutJob() {
        clipboardTimeoutJob?.cancel()
        val timeout = clipboardSuggestionTimeout * 1000L
        if (timeout < 0L) return
        clipboardTimeoutJob = service.lifecycleScope.launch {
            delay(timeout.milliseconds)
            isClipboardFresh = false
            clipboardTimeoutJob = null
            evalAlwaysUiState()
        }
    }

    private fun evalAlwaysUiState() {
        val newState =
            when {
                isClipboardFresh -> AlwaysUi.State.Clipboard
                isInlineSuggestionPresent -> AlwaysUi.State.InlineSuggestion
                else -> AlwaysUi.State.Toolbar
            }
        if (newState == alwaysUi.currentState) return
        alwaysUi.updateState(newState)
    }

    private val swipeDownHideKeyboardCallback: ((KeyBehavior) -> Unit) = { d ->
        if (d == KeyBehavior.SWIPE_DOWN) {
            service.requestHideSelf(0)
        }
    }

    private val alwaysUi: AlwaysUi by lazy {
        AlwaysUi(context, theme) { action ->
            if (action.isNotEmpty()) {
                onToolBarAction(action)
            } else {
                windowManager.attachWindow(SwitchOptionWindow())
            }
        }.apply {
            hideKeyboardButton.apply {
                setOnClickListener { service.requestHideSelf(0) }
                onSwipe = swipeDownHideKeyboardCallback
            }
            clipboardUi.suggestionView.apply {
                setOnClickListener {
                    val bean = clipboardUi.currentBean
                    bean?.let {
                        if (it.isUriEntry() && it.type.startsWith("image/")) {
                            val uri = it.text.toUri()
                            service.commitImage(uri, it.type, updateClipboard = false)
                        } else {
                            val content = it.text
                            content.let { text -> service.commitText(text) }
                        }
                    }
                    dismissClipboardSuggestion()
                }
                setOnLongClickListener {
                    ClipboardHelper.lastBean?.let {
                        AppUtils.launchClipEdit(context, it.id)
                    }
                    true
                }
            }
            clipboardUi.dismiss.setOnClickListener {
                dismissClipboardSuggestion()
            }
        }
    }

    private fun dismissClipboardSuggestion() {
        service.lastDismissedUri = ClipboardHelper.lastBean?.text
        clipboardTimeoutJob?.cancel()
        clipboardTimeoutJob = null
        isClipboardFresh = false
        evalAlwaysUiState()
    }

    private val candidateUi by lazy {
        CandidateUi(context, theme, candidate.view).apply {
            unrollButton.apply {
                onSwipe = swipeDownHideKeyboardCallback
            }
        }
    }

    private val tabUi by lazy {
        TabUi(context, theme)
    }

    val navBar by lazy {
        KeyboardNavBar(
            context,
            theme,
            tabUi,
            onAttach = { barStateMachine.push(QuickBarStateMachine.TransitionEvent.BarBoardWindowAttached) },
            onDetach = { barStateMachine.push(QuickBarStateMachine.TransitionEvent.WindowDetached) },
        )
    }

    private val barStateMachine =
        QuickBarStateMachine.new {
            switchUiByState(it)
        }

    val unrollButtonStateMachine =
        UnrollButtonStateMachine.new {
            when (it) {
                UnrollButtonStateMachine.State.ClickToAttachWindow -> {
                    setUnrollButtonToAttach()
                    setUnrollButtonEnabled(true)
                }

                UnrollButtonStateMachine.State.ClickToDetachWindow -> {
                    setUnrollButtonToDetach()
                    setUnrollButtonEnabled(true)
                }

                UnrollButtonStateMachine.State.Hidden -> {
                    setUnrollButtonEnabled(false)
                }
            }
        }

    private fun setUnrollButtonToAttach() {
        candidateUi.unrollButton.setOnClickListener {
            windowManager.attachWindow(FlexboxUnrolledCandidateWindow())
        }
        candidateUi.unrollButton.setIcon(R.drawable.ic_baseline_expand_more_24)
    }

    private fun setUnrollButtonToDetach() {
        candidateUi.unrollButton.setOnClickListener {
            windowManager.attachWindow(KeyboardWindow)
        }
        candidateUi.unrollButton.setIcon(R.drawable.ic_baseline_expand_less_24)
    }

    private fun setUnrollButtonEnabled(enabled: Boolean) {
        candidateUi.unrollButton.visibility = if (enabled) View.VISIBLE else View.INVISIBLE
    }

    override fun onCandidateListUpdate(data: RimeMessage.CandidateListMessage.Data) {
        barStateMachine.push(
            QuickBarStateMachine.TransitionEvent.CandidatesUpdated,
            QuickBarStateMachine.BooleanKey.CandidateEmpty to data.candidates.isEmpty(),
        )
    }

    /**
     * 工具条收起时的展开入口只剩 20dp 把手（[expandHandle]）：
     * 三角那一套在 vc144 按用户要求删掉了，避免两个入口抢窗口上沿那条带子。
     */
    private fun toolbarPageIndex(): Int =
        if (hideQuickBar && !toolbarExpanded) COLLAPSED_PAGE_INDEX else QuickBarStateMachine.State.Always.ordinal

    /**
     * 20dp 常驻把手：键盘上沿一条整宽的手指条，条子收起时出现，点一下展开。
     *
     * 画法：横条本身**始终透明**（不画任何底色），只在正中画一个向上的 ▲
     * （「往上拉」的暗示），不再画两条横线；▲ 固定纯黑、不取主题色，
     * 浓淡由「把手不透明度」滑条控制：0 = 完全消失，100 = 完全不透明，中间线性。
     * 它与三角二选一，由「工具栏设置」的「唤起方式」单选决定。
     */
    private val expandHandle: View by lazy {
        // 固定纯黑，不再取主题色：用户反馈主题取色不可控（暗底白字、亮底黑字都会
        // 在某些主题下看不清），统一用黑色色值，浓淡只由「把手不透明度」滑条决定。
        val ink = 0xFF000000.toInt()
        object : View(context) {
            private val trianglePaint =
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                }
            private val trianglePath = Path()

            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                val w = width.toFloat()
                val h = height.toFloat()
                if (w <= 0f || h <= 0f) return
                // 横条透明，只画一个向上的 ▲，浓淡随滑条（0 全隐、100 全不透明）。
                val alpha = (255 * (ToolbarItems.handleAlpha() / 100f)).toInt()
                trianglePaint.color = Color.argb(alpha, Color.red(ink), Color.green(ink), Color.blue(ink))

                val halfTriangle = context.dp(9).toFloat()
                val triangleTop = h * 0.28f
                val triangleBottom = h * 0.72f
                trianglePath.reset()
                trianglePath.moveTo(w / 2f, triangleTop)
                trianglePath.lineTo(w / 2f - halfTriangle, triangleBottom)
                trianglePath.lineTo(w / 2f + halfTriangle, triangleBottom)
                trianglePath.close()
                canvas.drawPath(trianglePath, trianglePaint)
            }
        }.apply {
            tag = "toolbar_expand_handle"
            isClickable = true
            isFocusable = true
            contentDescription = context.getString(R.string.toolbar_settings_title)
            setOnClickListener { expandToolbar() }
        }
    }

    /**
     * 把收起的工具栏展开（20dp 把手触发）。
     * 显隐改变后由 [applyBarVisibility] 调 `updateInputViewShown()` 让系统重算触摸区。
     */
    fun expandToolbar() {
        if (toolbarExpanded) return
        toolbarExpanded = true
        applyToolbarPage()
        runCatching { service.updateInputViewShown() }
    }

    /** 20dp 把手当前是否可见（决定窗口上沿那条保留带要不要并进触摸区）。 */
    val isToolbarHandleVisible: Boolean
        get() = expandStrip.visibility == View.VISIBLE

    /**
     * 独立于工具栏的唤起条；由 [com.osfans.trime.ime.core.InputView] 放在键盘区上沿
     * 之外（窗口因此比键盘高带子高度），条子收起时才出现。
     *
     * vc144 起条子里只剩整宽的 20dp 把手（[expandHandle]），三角入口已删除。
     */
    val expandStrip: FrameLayout by lazy {
        FrameLayout(context).apply {
            visibility = View.GONE
            addView(
                expandHandle,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    context.dp(20),
                ).apply {
                    gravity = Gravity.BOTTOM
                },
            )
        }
    }

    private fun switchUiByState(state: QuickBarStateMachine.State) {
        val index = when (state) {
            QuickBarStateMachine.State.Always -> toolbarPageIndex()
            else -> state.ordinal
        }
        val page = viewPages.getChildAt(index)
        if (viewPages.displayedChild != index) {
            if (page != tabUi.root) {
                tabUi.setBackButtonOnClickListener { }
                tabUi.setTitle("")
                tabUi.removeExternal()
            }
            viewPages.displayedChild = index
        }
        updateVisibility()
    }

    /** 展开/收起、偏好变更后重算「显示按钮页还是空条页」。 */
    private fun applyToolbarPage() {
        if (barStateMachine.currentState != QuickBarStateMachine.State.Always) {
            updateVisibility()
            return
        }
        val index = toolbarPageIndex()
        if (viewPages.displayedChild != index) viewPages.displayedChild = index
        updateVisibility()
    }

    /** 「工具栏设置」改过隐藏项/停靠侧后立即生效。 */
    fun refreshToolbarChrome() {
        alwaysUi.refreshToolbarButtons()
        updateVisibility()
        applyToolbarPage()
    }

    /** 只刷新把手整体不透明度（设置里拖滑条时用，避免整页重排）。 */
    fun refreshHandleAlpha() {
        expandHandle.invalidate()
    }

    private val barBackground: Drawable? by lazy {
        ColorManager.getDecorDrawable(
            "candidate_background",
            "candidate_border_color",
            context.dp(theme.generalStyle.candidateBorder),
            context.dp(theme.generalStyle.candidateBorderRound),
        )
    }

    private val viewPages by lazy {
        ViewAnimator(context).apply {
            background = barBackground
            add(alwaysUi.root, lParams(matchParent, matchParent))
            add(candidateUi.root, lParams(matchParent, matchParent))
            add(tabUi.root, lParams(matchParent, matchParent))
            add(FrameLayout(context), lParams(matchParent, matchParent))
            displayedChild = toolbarPageIndex()

            evalAlwaysUiState()
            ClipboardHelper.addOnUpdateListener(onClipboardUpdateListener)

            addOnAttachStateChangeListener(
                object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(v: View) {}

                    override fun onViewDetachedFromWindow(v: View) {
                        ClipboardHelper.removeOnUpdateListener(onClipboardUpdateListener)
                    }
                },
            )
        }
    }

    /**
     * [view] 的引用。构造 [view] 的过程中不能回头读 `view`（lazy 重入会无限递归、
     * 直接把 InputView 构造撑爆，输入法就起不来），所以这里留一个先赋值的后门。
     */
    private var barView: FrameLayout? = null

    val view: FrameLayout by lazy {
        FrameLayout(context).apply {
            addView(
                viewPages,
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
            )
            barView = this
            applyBarVisibility(this)
        }
    }

    /** 外部（候选更新、展开/收起、面板里改设置）触发的显隐刷新。 */
    fun updateVisibility() {
        barView?.let { applyBarVisibility(it) }
        // 条子高度变了（GONE ⇄ VISIBLE），让键盘按新高度重新量一次。
        keyboardWindow.currentKeyboardView?.requestLayout()
    }

    private var lastBandHeightDp = -1

    /**
     * 同步工具栏、键盘上沿带子（20dp 把手）以及对应的触摸区。
     *
     * 带子挂在窗口键盘区之外，系统默认触摸区（`TOUCHABLE_INSETS_VISIBLE`）只盖到键盘顶，
     * 不重新通知的话带子上的点击会穿透给下面 App。显隐/高度一变就调
     * `updateInputViewShown()`——它才会触发 `onComputeInsets()` 重算；
     * `requestApplyInsets()` 不会（PreeditUi.syncTouchable 同理）。
     */
    private fun applyBarVisibility(bar: View) {
        bar.visibility = if (shouldShowInputBar) View.VISIBLE else View.GONE
        val stripVisible = collapsedNoCandidates
        expandHandle.visibility = if (stripVisible) View.VISIBLE else View.GONE
        expandHandle.invalidate()
        expandStrip.visibility = if (stripVisible) View.VISIBLE else View.GONE
        val bandHeight = if (stripVisible) BAND_HEIGHT_HANDLE_ONLY_DP else 0
        if (bandHeight != lastBandHeightDp) {
            lastBandHeightDp = bandHeight
            runCatching { service.updateInputViewShown() }
        }
    }

    override fun onStartInput(info: EditorInfo) {
        toolbarExpanded = false
        evalAlwaysUiState()
        applyToolbarPage()
    }

    override fun onWindowAttached(window: BoardWindow) {
        if (window is BoardWindow.BarBoardWindow) {
            tabUi.setTitle(window.title)
            window.onCreateBarView()?.let { tabUi.addExternal(it, window.showTitle) }
            tabUi.setBackButtonOnClickListener {
                windowManager.attachWindow(KeyboardWindow)
            }
            barStateMachine.push(QuickBarStateMachine.TransitionEvent.BarBoardWindowAttached)
        }
    }

    override fun onWindowDetached(window: BoardWindow) {
        barStateMachine.push(QuickBarStateMachine.TransitionEvent.WindowDetached)
    }

    private val suggestionSize by lazy {
        Size(ViewGroup.LayoutParams.WRAP_CONTENT, context.dp(themedHeight))
    }

    private val directExecutor by lazy {
        Executor { it.run() }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    fun handleInlineSuggestions(response: InlineSuggestionsResponse): Boolean {
        val suggestions = response.inlineSuggestions
        if (suggestions.isEmpty()) {
            isInlineSuggestionPresent = false
            return true
        }
        var pinned: InlineSuggestion? = null
        val scrollable = mutableListOf<InlineSuggestion>()
        var extraPinnedCount = 0
        suggestions.forEach {
            if (it.info.isPinned) {
                if (pinned == null) {
                    pinned = it
                } else {
                    scrollable.add(extraPinnedCount++, it)
                }
            } else {
                scrollable.add(it)
            }
        }
        service.lifecycleScope.launch {
            alwaysUi.inlineSuggestionsUi.setPinnedView(
                pinned?.let { inflateInlineContentView(it) },
            )
        }
        service.lifecycleScope.launch {
            val views = scrollable.map { s ->
                service.lifecycleScope.async {
                    inflateInlineContentView(s)
                }
            }.awaitAll()
            alwaysUi.inlineSuggestionsUi.setScrollableViews(views)
        }
        isInlineSuggestionPresent = true
        evalAlwaysUiState()
        return true
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private suspend fun inflateInlineContentView(suggestion: InlineSuggestion): InlineContentView? = suspendCancellableCoroutine { c ->
        // callback view might be null
        suggestion.inflate(context, suggestionSize, directExecutor) { v ->
            c.resume(v)
        }
    }

    override fun onRimeOptionUpdated(value: RimeMessage.OptionMessage.Data) {
        alwaysUi.updateButtonsStyle()
        if (value.option == "_voice_assist") {
            if (value.value) {
                asrkbVoiceHoldController.start()
            } else {
                asrkbVoiceHoldController.stop()
            }
        }
    }

    /** 工具条按钮入口：与点击虚拟键盘工具条上的按钮走同一条分发路径。 */
    fun onToolBarAction(action: String) {
        if (action.isEmpty()) return
        commonKeyboardActionListener.listener.onAction(KeyActionManager.getAction(action))
    }

    private fun startAsrkbVoiceFromToolbar() {
        asrkbVoiceHoldController.start()
    }

    internal fun stopAsrkbVoiceFromToolbar() {
        asrkbVoiceHoldController.stop()
    }

    fun startVoiceHoldSession() {
        asrkbVoiceHoldController.start()
    }

    private companion object {
        /** ViewAnimator 第 4 页：隐藏工具栏时的空条页（20dp 把手是浮层，不占页）。 */
        const val COLLAPSED_PAGE_INDEX = 3

        /** 带子高度：只剩 20dp 把手，收起时 20dp，否则 0。 */
        const val BAND_HEIGHT_HANDLE_ONLY_DP = 20

        /** 主题没给 candidate_text_color 时的兜底灰色（0xFF888888）。 */
        val UNKNOWN_COLOR = 0xFF888888.toInt()
    }
}
