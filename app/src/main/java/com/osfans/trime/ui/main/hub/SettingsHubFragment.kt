/*
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.osfans.trime.ui.main.hub

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.MarginLayoutParams
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.util.TypedValue
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.annotation.DrawableRes
import androidx.core.view.WindowCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import androidx.navigation.NavDestination.Companion.hasRoute
import com.osfans.trime.BuildConfig
import com.osfans.trime.actions.bamboo.BambooPrefs
import com.osfans.trime.actions.wanxiang.WanxiangPrefs
import com.osfans.trime.R
import com.osfans.trime.data.packaging.SchemaPackageManager
import com.osfans.trime.data.scheme.SchemeUpdateChecker
import com.osfans.trime.data.scheme.SchemeUpdateStatus
import com.osfans.trime.data.prefs.AppearancePrefs
import com.osfans.trime.data.theme.BambooThemeSeed
import com.osfans.trime.data.theme.ThemeManager
import com.osfans.trime.ui.common.SettingsDimens
import com.osfans.trime.ui.common.SettingsMotion
import com.osfans.trime.ui.common.SettingsTokens
import com.osfans.trime.ui.common.SettingsTokensResolver
import com.osfans.trime.ui.common.SettingsType
import com.osfans.trime.ui.common.confirmDialog
import com.osfans.trime.ui.main.MainViewModel
import com.osfans.trime.ui.main.NavigationRoute
import com.osfans.trime.ui.texteditor.FileBrowserActivity
import com.osfans.trime.update.UpdateCenter
import com.osfans.trime.util.navigateWithAnim
import com.osfans.trime.util.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import timber.log.Timber

/**
 * 设置首页（P0 外壳）。
 *
 * 5 个一级 Tab：首页 / 输入 / 外观 / 扩展 / 进阶。Tab 本身只是入口目录，
 * 任何设置项仍留在原来的独立设置页里，这里只做导航 + 概览。
 */
class SettingsHubFragment : Fragment() {
    private val viewModel: MainViewModel by activityViewModels()

    private lateinit var tokens: SettingsTokens
    private lateinit var tabBar: LinearLayout
    private lateinit var content: FrameLayout
    private lateinit var tabViews: List<TextView>
    private var selected: HubTab = HubTab.HOME

    /** 已加载到当前输入方案（名称、id），避免每次切 Tab 都查询引擎。 */
    private var schemeTitle: String? = null

    /** 是否已拿到「方案名 + 方案 id」的完整结果；false 时由 [loadScheme] 定时重试。 */
    private var schemeResolved = false
    private var schemeRetries = 0

    private val backCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            selectTab(HubTab.HOME, animate = false)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        selected = HubTab.values().getOrElse(savedInstanceState?.getInt(KEY_TAB) ?: 0) { HubTab.HOME }
    }

    override fun onCreateView(
        inflater: android.view.LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        tokens = SettingsTokensResolver.resolve(requireContext())
        val context = requireContext()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(tokens.background)
        }

        tabBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = rounded(tokens.chip, dp(SettingsDimens.TAB_RADIUS_DP))
        }
        root.addView(
            tabBar,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(SettingsDimens.TAB_HEIGHT_DP),
            ).apply {
                marginStart = dp(SettingsDimens.SIDE_DP)
                marginEnd = dp(SettingsDimens.SIDE_DP)
                topMargin = dp(6f)
                bottomMargin = dp(10f)
            },
        )

        content = FrameLayout(context)
        root.addView(
            content,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
        )

        return root
    }

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, backCallback)
        styleWindow()
        buildTabs()
        selectTab(selected, animate = false)
        viewModel.topOptionsMenu.value = true
        if (savedInstanceState == null) maybeAutoOpenWizard()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_TAB, selected.ordinal)
    }

    override fun onResume() {
        super.onResume()
        // 迁移后重启时 rime 可能还在重新部署，首次解析会拿到空方案；每次回到设置页都重新识别一次。
        loadScheme(force = true)
    }

    private fun styleWindow() {
        runCatching {
            val window = requireActivity().window
            WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = !tokens.isDark
            window.setBackgroundDrawable(ColorDrawable(tokens.background))
        }
    }

    // ---------------------------------------------------------------- tabs

    private fun buildTabs() {
        tabBar.removeAllViews()
        val context = requireContext()
        tabViews =
            HubTab.values().map { tab ->
                TextView(context).apply {
                    text = tab.label
                    gravity = Gravity.CENTER
                    isSingleLine = true
                    setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    setOnClickListener {
                        if (tab != selected) selectTab(tab, animate = true)
                    }
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                    tabBar.addView(this)
                }
            }
        paintTabs()
    }

    private fun paintTabs() {
        HubTab.values().forEachIndexed { index, tab ->
            val view = tabViews[index]
            val on = tab == selected
            view.background = if (on) rounded(tokens.pill, dp(SettingsDimens.TAB_RADIUS_DP)) else null
            view.setTextColor(if (on) tokens.onPill else tokens.textSecondary)
            view.alpha = if (on) 1f else 0.92f
        }
    }

    private fun selectTab(
        tab: HubTab,
        animate: Boolean,
    ) {
        selected = tab
        if (::tabViews.isInitialized) paintTabs()
        backCallback.isEnabled = tab != HubTab.HOME
        val page =
            when (tab) {
                HubTab.HOME -> buildHome()
                HubTab.KEYBOARD -> buildDirectory(KEYBOARD_HEADER, keyboardGroups())
                HubTab.APPEARANCE -> buildDirectory(APPEARANCE_HEADER, appearanceGroups(), buildSettingsAppearanceLead())
                HubTab.EXTENSION -> buildDirectory(EXTENSION_HEADER, extensionGroups(), buildExtensionMasterLead())
                HubTab.SYSTEM -> buildDirectory(SYSTEM_HEADER, systemGroups())
            }
        content.removeAllViews()
        content.addView(page, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        if (animate) {
            page.alpha = 0f
            page.translationY = dp(SettingsMotion.TAB_SHIFT_DP).toFloat()
            page.animate().alpha(1f).translationY(0f).setDuration(SettingsMotion.TAB_FADE_MS).start()
        }
    }

    // ---------------------------------------------------------------- home

    private fun buildHome(): View {
        val scroll = scrollHost()
        val column = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }

        column.addView(buildGuideBanner())
        column.addView(buildHeroCard(), withTopMargin(dp(14f)))
        column.addView(buildQuickGrid(), withTopMargin(dp(10f)))

        val inputCard = section(column, "输入")
        rowEntry(inputCard, ENTRY_INPUT_HABITS, divider = false)
        rowEntry(inputCard, ENTRY_CANDIDATES, divider = true)
        rowEntry(inputCard, ENTRY_SOUND, divider = true)

        val extCard = section(column, "扩展")
        rowEntry(extCard, ENTRY_AI, divider = false)
        rowEntry(extCard, ENTRY_REVERT, divider = true)
        rowEntry(extCard, ENTRY_GLOSSARY, divider = true)
        rowEntry(extCard, ENTRY_WANXIANG, divider = true)

        column.addView(buildFooter(), withTopMargin(dp(26f)))

        scroll.addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return scroll
    }

    private fun buildGuideBanner(): View {
        val context = requireContext()
        val tint = blend(tokens.card, tokens.accent, 0.10f)
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(tint, dp(SettingsDimens.CARD_RADIUS_DP))
            setPadding(dp(14f), dp(10f), dp(12f), dp(10f))
        }
        card.addView(
            iconView(R.drawable.ic_baseline_tune_24, 18f, tokens.accent),
            LinearLayout.LayoutParams(dp(18f), dp(18f)).apply { marginEnd = dp(10f) },
        )
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        column.addView(labelView("输入方案配置向导", 13.5f, tokens.textPrimary, bold = true))
        column.addView(labelView("按需设置你的输入方案和键盘布局", 11.5f, tokens.textSecondary))
        card.addView(column, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val action =
            labelView("去配置 ›", 12f, tokens.onPill, bold = true).apply {
                gravity = Gravity.CENTER
                background = rounded(tokens.pill, dp(999f))
                setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
            }
        card.addView(action)
        card.setOnClickListener { navigate(NavigationRoute.WanxiangSetup) }
        return card
    }

    private fun buildHeroCard(): View {
        val context = requireContext()
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background =
                GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    setColor(blend(tokens.card, tokens.accent, 0.10f))
                    cornerRadius = dp(SettingsDimens.CARD_RADIUS_DP).toFloat()
                    setStroke(dp(1f), Color.argb(64, Color.red(tokens.accent), Color.green(tokens.accent), Color.blue(tokens.accent)))
                }
            setPadding(dp(SettingsDimens.CARD_PADDING_DP), dp(13f), dp(SettingsDimens.CARD_PADDING_DP), dp(13f))
            clipToOutline = true
        }
        val captionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        captionRow.addView(
            View(context).apply {
                background =
                    GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(tokens.success)
                    }
            },
            LinearLayout.LayoutParams(dp(8f), dp(8f)).apply { marginEnd = dp(6f) },
        )
        captionRow.addView(
            labelView("正在使用", 11.5f, tokens.textSecondary),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        captionRow.addView(labelView("点击更改方案", 11.5f, tokens.textSecondary))
        card.addView(captionRow)
        val head = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = labelView(schemeTitle ?: "正在读取输入方案…", 19f, tokens.textPrimary, bold = true)
        head.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(chevron())
        card.addView(head, withTopMargin(dp(3f)))
        schemeTitleView = title

        val meta = labelView(folderLine(), 11.5f, tokens.textSecondary)
        card.addView(meta, withTopMargin(dp(2f)))
        schemeMetaView = meta

        val cells = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        cells.addView(themeCell(), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        cells.addView(
            View(context).apply { setBackgroundColor(tokens.divider) },
            LinearLayout.LayoutParams(dp(1f), dp(26f)).apply { marginEnd = dp(12f) },
        )
        cells.addView(statusCell(), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(cells, withTopMargin(dp(10f)))

        card.setOnClickListener { navigate(NavigationRoute.PackageList) }
        loadScheme()
        loadStatus()
        return card
    }

    private var schemeTitleView: TextView? = null
    private var schemeMetaView: TextView? = null

    private fun themeCell(): View {
        val context = requireContext()
        val cell = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        cell.addView(labelView("主题", 11.5f, tokens.textSecondary))
        val valueRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        valueRow.addView(labelView(themeName(), 13.5f, tokens.textPrimary, bold = true))
        valueRow.addView(colorDots(), withStartMargin(dp(8f)))
        cell.addView(valueRow, withTopMargin(dp(2f)))
        return cell
    }

    private var statusValueView: TextView? = null

    /** 方案状态格：这个包是不是方案工具拉的、远端有没有更新。 */
    private fun statusCell(): View {
        val context = requireContext()
        val cell = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        cell.addView(labelView("方案状态", 11.5f, tokens.textSecondary))
        val value = labelView("读取中…", 13.5f, tokens.textSecondary, bold = true)
        cell.addView(value, withTopMargin(dp(2f)))
        statusValueView = value
        return cell
    }

    private fun loadStatus() {
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val cached = withContext(Dispatchers.IO) { runCatching { SchemeUpdateChecker.cached() }.getOrNull() }
            if (cached != null) renderStatus(cached)
            val fresh =
                withContext(Dispatchers.IO) {
                    runCatching { SchemeUpdateChecker.check(appContext) }
                        .onFailure { Timber.w(it, "settings hub: scheme update check failed") }
                        .getOrNull()
                }
            if (fresh != null && isAdded) renderStatus(fresh)
        }
    }

    private fun renderStatus(status: SchemeUpdateStatus) {
        val view = statusValueView ?: return
        val hasUpdate = status is SchemeUpdateStatus.HasUpdate
        view.text =
            when (status) {
                SchemeUpdateStatus.NoManifest -> "未通过方案工具拉取"
                SchemeUpdateStatus.HasUpdate -> "有新版本可用"
                SchemeUpdateStatus.UpToDate -> "已是最新"
                else -> "待检查"
            }
        view.setTextColor(if (hasUpdate) tokens.accent else tokens.textSecondary)
    }

    private fun colorDots(): View {
        val context = requireContext()
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val schemes = runCatching { ThemeManager.activeTheme.colorSchemes }.getOrDefault(emptyList())
        val selectedScheme = runCatching { ThemeManager.prefs.normalModeColor.getValue() }.getOrNull()
        if (schemes.isEmpty()) {
            row.addView(dot(tokens.accent, selected = false))
            row.addView(dot(tokens.chip, selected = false), withStartMargin(dp(4f)))
            return row
        }
        schemes.take(4).forEachIndexed { index, scheme ->
            val color =
                runCatching {
                    Color.parseColor(scheme.colors["key_back_color"] ?: scheme.colors["back_color"] ?: scheme.colors.values.first())
                }.getOrDefault(tokens.chip)
            row.addView(
                dot(color, selected = scheme.id == selectedScheme),
                withStartMargin(if (index == 0) 0 else dp(4f)),
            )
        }
        return row
    }

    private fun dot(
        color: Int,
        selected: Boolean,
    ): View {
        val size = dp(9f)
        return View(requireContext()).apply {
            background =
                GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(color)
                    if (selected) {
                        setStroke(dp(1.2f), tokens.textPrimary)
                    }
                }
            layoutParams = LinearLayout.LayoutParams(size, size)
        }
    }

    private fun buildQuickGrid(): View {
        val context = requireContext()
        val grid = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        grid.addView(
            quickRow(
                quickCell(
                    R.drawable.ic_baseline_keyboard_24,
                    "虚拟键盘",
                    "${layoutName()} · 已启用",
                ) { navigate(NavigationRoute.VirtualKeyboard) },
                quickCell(
                    R.drawable.ic_baseline_color_lens_24,
                    "主题",
                    "${themeName()} · ${modeSummary()}",
                ) { navigate(NavigationRoute.Theme) },
            ),
        )
        grid.addView(
            quickRow(
                quickCell(R.drawable.ic_baseline_book_24, "用户词典", "导入与启用") { navigate(NavigationRoute.UserDict) },
                quickCell(R.drawable.ic_baseline_download_24, "方案工具", "检查更新与拉取") { navigate(NavigationRoute.SchemeTool) },
            ),
            withTopMargin(dp(SettingsDimens.GRID_GAP_DP)),
        )
        grid.addView(
            quickRow(
                quickCell(R.drawable.ic_baseline_share_24, "配置与同步", "导出、导入与 WebDAV") { navigate(NavigationRoute.Profile) },
                updateQuickCell(),
            ),
            withTopMargin(dp(SettingsDimens.GRID_GAP_DP)),
        )
        loadAppUpdate()
        grid.addView(
            quickRow(
                quickCell(R.drawable.ic_baseline_refresh_reversed_24, "释放内置主题", "覆盖同名主题") { releaseBundledThemes() },
                quickCell(R.drawable.ic_baseline_file_document_edit_outline_24, "文本编辑器", "编辑配置与主题") { openTextEditor() },
            ),
            withTopMargin(dp(SettingsDimens.GRID_GAP_DP)),
        )
        return grid
    }

    private fun openTextEditor() {
        runCatching {
            startActivity(Intent(requireContext(), FileBrowserActivity::class.java))
        }.onFailure { Timber.w(it, "settings hub: open text editor failed") }
    }

    private fun releaseBundledThemes() {
        val appContext = requireContext().applicationContext
        requireContext().confirmDialog(
            R.string.release_bundled_themes_title,
            R.string.release_bundled_themes_message,
        ) {
            lifecycleScope.launch {
                val released = withContext(Dispatchers.IO) {
                    runCatching { BambooThemeSeed.releaseAll(appContext) }
                        .onFailure { Timber.w(it, "settings hub: release bundled themes failed") }
                        .isSuccess
                }
                if (!released) {
                    requireContext().toast(R.string.release_bundled_themes_failed)
                    return@launch
                }
                val current = runCatching { ThemeManager.prefs.selectedTheme.getValue() }.getOrNull()
                if (current != null && current in BambooThemeSeed.BUNDLED_THEME_IDS) {
                    withContext(Dispatchers.IO) {
                        runCatching { ThemeManager.selectTheme(current, true) }
                            .onFailure { Timber.w(it, "settings hub: reload theme failed") }
                    }
                }
                requireContext().toast(R.string.release_bundled_themes_done)
            }
        }
    }

    private fun quickRow(vararg cells: View): LinearLayout {
        val row = LinearLayout(requireContext()).apply { orientation = LinearLayout.HORIZONTAL }
        cells.forEachIndexed { index, cell ->
            row.addView(
                cell,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = if (index == 0) 0 else dp(SettingsDimens.GRID_GAP_DP)
                },
            )
        }
        return row
    }

    private fun quickCell(
        @DrawableRes icon: Int,
        title: String,
        summary: String,
        onClick: () -> Unit,
    ): View {
        val context = requireContext()
        val cell = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ripple(tokens.card, dp(SettingsDimens.CARD_RADIUS_DP))
            setPadding(dp(14f), dp(12f), dp(12f), dp(12f))
            clipToOutline = true
            setOnClickListener { onClick() }
        }
        cell.addView(iconView(icon, 20f, tokens.textPrimary), LinearLayout.LayoutParams(dp(20f), dp(20f)).apply { marginEnd = dp(10f) })
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        column.addView(
            labelView(title, SettingsType.LABEL_SP, tokens.textPrimary, bold = true).apply {
                maxLines = 1
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    setAutoSizeTextTypeUniformWithConfiguration(
                        10,
                        SettingsType.LABEL_SP.toInt(),
                        1,
                        TypedValue.COMPLEX_UNIT_SP,
                    )
                }
            },
        )
        column.addView(
            labelView(summary, SettingsType.SUMMARY_SP, tokens.textSecondary).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            },
        )
        cell.addView(column, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        cell.addView(chevron())
        cell.minimumHeight = dp(54f)
        return cell
    }

    private var updateDotView: View? = null

    /** 「更新」格子：左上角留一个绿点，检测到新版本时显示。 */
    private fun updateQuickCell(): View {
        val context = requireContext()
        val cell =
            quickCell(R.drawable.ic_baseline_refresh_reversed_24, "更新", "检查新版本") {
                navigate(NavigationRoute.Update)
            }
        val wrap = FrameLayout(context)
        wrap.addView(cell, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val dot =
            View(context).apply {
                background =
                    GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(tokens.success)
                    }
                visibility = View.GONE
            }
        wrap.addView(
            dot,
            FrameLayout.LayoutParams(dp(7f), dp(7f)).apply {
                gravity = Gravity.TOP or Gravity.START
                topMargin = dp(7f)
                marginStart = dp(7f)
            },
        )
        updateDotView = dot
        return wrap
    }

    private fun loadAppUpdate() {
        val appContext = requireContext().applicationContext
        val cached = runCatching { UpdateCenter.cachedUpdate(appContext) }.getOrNull()
        renderAppUpdate(cached != null)
        lifecycleScope.launch {
            val fresh =
                withContext(Dispatchers.IO) {
                    runCatching { UpdateCenter.refreshUpdateCache(appContext) }
                        .onFailure { Timber.w(it, "settings hub: app update check failed") }
                        .getOrNull()
                }
            if (isAdded) renderAppUpdate(fresh != null)
        }
    }

    private fun renderAppUpdate(hasUpdate: Boolean) {
        updateDotView?.isVisible = hasUpdate
    }

    private fun buildFooter(): View {
        val text = "BambooIME ${BuildConfig.VERSION_NAME} · 设置页 v2"
        return labelView(text, SettingsType.FOOTER_SP, tokens.textSecondary).apply {
            gravity = Gravity.CENTER
            alpha = 0.7f
        }
    }

    // ---------------------------------------------------------------- directory tabs

    private fun buildSettingsAppearanceLead(): View {
        val card = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(tokens.card, dp(SettingsDimens.CARD_RADIUS_DP))
            clipToOutline = true
        }
        switchRow(
            card,
            "跟随键盘主题配色",
            "开＝取键盘主题配色；关＝按下面的深色模式取石墨配色",
            AppearancePrefs.followTheme,
            divider = false,
        ) { on ->
            AppearancePrefs.followTheme = on
            refreshSettingsAppearance()
        }
        rowEntry(
            card,
            HubEntry("深色模式", modeSummary(), R.drawable.ic_baseline_tune_24, onClick = { chooseForceMode() }),
            divider = true,
        )
        rowEntry(
            card,
            HubEntry("检查取色与恢复默认", "当前色值、对比度与本页恢复", R.drawable.ic_baseline_search_24, NavigationRoute.BambooAppearance),
            divider = true,
        )
        return leadSection("设置页外观", card)
    }

    private fun buildExtensionMasterLead(): View {
        val card = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(tokens.card, dp(SettingsDimens.CARD_RADIUS_DP))
            clipToOutline = true
        }
        switchRow(
            card,
            "启用苍竹增强",
            "回退、AI 助手、外语学习、按键动作等扩展的总开关",
            BambooPrefs.enabled,
            divider = false,
        ) { on -> BambooPrefs.enabled = on }
        return leadSection("公共开关", card)
    }

    private fun leadSection(
        title: String,
        card: View,
    ): View =
        LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            addView(
                labelView(title, SettingsType.CATEGORY_SP, tokens.textSecondary).apply {
                    setPadding(dp(4f), dp(20f), dp(4f), dp(8f))
                },
            )
            addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

    private fun switchRow(
        card: LinearLayout,
        title: String,
        summary: String,
        checked: Boolean,
        divider: Boolean = true,
        onChange: (Boolean) -> Unit,
    ) {
        if (divider) card.addView(insetHairline())
        val context = requireContext()
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(SettingsDimens.ROW_MIN_HEIGHT_DP)
            background = ripple(tokens.card, 0)
            setPadding(dp(SettingsDimens.ROW_PADDING_H_DP), dp(10f), dp(14f), dp(10f))
        }
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        column.addView(labelView(title, SettingsType.LABEL_SP, tokens.textPrimary))
        if (summary.isNotEmpty()) {
            column.addView(labelView(summary, SettingsType.SUMMARY_SP, tokens.textSecondary), withTopMargin(dp(1f)))
        }
        row.addView(column, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val toggle = HubSwitchView(context).apply {
            trackOnColor = tokens.pill
            trackOffColor = tokens.chip
            thumbColor = tokens.onPill
            this.checked = checked
            onToggled = onChange
        }
        row.addView(toggle)
        row.setOnClickListener { toggle.toggle() }
        card.addView(row)
    }

    private fun chooseForceMode() {
        val labels = arrayOf("跟随系统", "浅色", "深色")
        AlertDialog
            .Builder(requireContext())
            .setTitle("深色模式")
            .setSingleChoiceItems(labels, AppearancePrefs.forceMode.coerceIn(0, 2)) { dialog, which ->
                AppearancePrefs.forceMode = which
                dialog.dismiss()
                refreshSettingsAppearance()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun refreshSettingsAppearance() {
        runCatching { requireActivity().recreate() }
            .onFailure { Timber.w(it, "settings hub: recreate for appearance failed") }
    }

    private fun buildDirectory(
        header: String,
        groups: List<HubGroup>,
        lead: View? = null,
    ): View {
        val scroll = scrollHost()
        val column = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        column.addView(labelView(header, SettingsType.SUMMARY_SP, tokens.textSecondary).apply { setPadding(dp(4f), dp(2f), dp(4f), 0) })
        lead?.let { column.addView(it) }
        groups.forEach { group ->
            val card = section(column, group.title)
            group.entries.forEachIndexed { index, entry ->
                rowEntry(card, entry, divider = index > 0)
            }
        }
        column.addView(buildFooter(), withTopMargin(dp(26f)))
        scroll.addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return scroll
    }

    // ---------------------------------------------------------------- builders

    private fun scrollHost(): ScrollView =
        ScrollView(requireContext()).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            clipToPadding = false
            setPadding(dp(SettingsDimens.SIDE_DP), dp(2f), dp(SettingsDimens.SIDE_DP), dp(28f))
        }

    private fun section(
        container: LinearLayout,
        title: String,
    ): LinearLayout {
        container.addView(
            labelView(title, SettingsType.CATEGORY_SP, tokens.textSecondary).apply {
                setPadding(dp(4f), dp(20f), dp(4f), dp(8f))
            },
        )
        val card = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(tokens.card, dp(SettingsDimens.CARD_RADIUS_DP))
            clipToOutline = true
        }
        container.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return card
    }

    private fun rowEntry(
        card: LinearLayout,
        entry: HubEntry,
        divider: Boolean,
    ) {
        if (divider) card.addView(insetHairline())
        val context = requireContext()
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(SettingsDimens.ROW_MIN_HEIGHT_DP)
            background = ripple(tokens.card, 0)
            setPadding(dp(SettingsDimens.ROW_PADDING_H_DP), dp(10f), dp(14f), dp(10f))
            setOnClickListener {
                entry.onClick?.invoke()
                entry.route?.let { navigate(it) }
            }
        }
        row.addView(iconView(entry.icon, SettingsDimens.ICON_SIZE_DP, tokens.textPrimary), LinearLayout.LayoutParams(dp(SettingsDimens.ICON_SIZE_DP), dp(SettingsDimens.ICON_SIZE_DP)).apply { marginEnd = dp(12f) })
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        column.addView(labelView(entry.title, SettingsType.LABEL_SP, tokens.textPrimary))
        if (entry.summary.isNotEmpty()) {
            column.addView(labelView(entry.summary, SettingsType.SUMMARY_SP, tokens.textSecondary), withTopMargin(dp(1f)))
        }
        row.addView(column, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(chevron())
        card.addView(row)
    }

    private fun labelView(
        text: String,
        sizeSp: Float,
        color: Int,
        bold: Boolean = false,
    ): TextView =
        TextView(requireContext()).apply {
            this.text = text
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, sizeSp)
            setTextColor(color)
            includeFontPadding = false
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            isSingleLine = sizeSp <= 13f
            ellipsize = android.text.TextUtils.TruncateAt.END
        }

    private fun chip(
        text: String,
        background: Int = tokens.chip,
    ): TextView =
        labelView(text, 11f, tokens.textSecondary).apply {
            this.background = rounded(background, dp(999f))
            setPadding(dp(9f), dp(4f), dp(9f), dp(4f))
            isSingleLine = true
        }

    private fun iconView(
        @DrawableRes icon: Int,
        sizeDp: Float,
        tint: Int,
    ): ImageView =
        ImageView(requireContext()).apply {
            setImageResource(icon)
            imageTintList = ColorStateList.valueOf(tint)
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        }

    private fun chevron(): ImageView =
        ImageView(requireContext()).apply {
            setImageResource(R.drawable.ic_baseline_keyboard_arrow_right_24)
            imageTintList = ColorStateList.valueOf(tokens.textSecondary)
            alpha = 0.55f
            layoutParams = LinearLayout.LayoutParams(dp(16f), dp(16f))
        }

    private fun hairline(): View =
        View(requireContext()).apply {
            setBackgroundColor(tokens.divider)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1f))
        }

    private fun insetHairline(): View =
        View(requireContext()).apply {
            setBackgroundColor(tokens.divider)
            layoutParams =
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1f)).apply {
                    marginStart = dp(SettingsDimens.ROW_PADDING_H_DP + SettingsDimens.ICON_SIZE_DP + 12f)
                }
        }

    private fun withTopMargin(px: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = px
        }

    private fun withStartMargin(px: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = px
        }

    private fun rounded(
        color: Int,
        radiusPx: Int,
    ): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(color)
            cornerRadius = radiusPx.toFloat()
        }

    private fun ripple(
        color: Int,
        radiusPx: Int,
    ): RippleDrawable =
        RippleDrawable(
            ColorStateList.valueOf(blend(color, tokens.textPrimary, 0.08f)),
            rounded(color, radiusPx),
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(Color.WHITE)
                cornerRadius = radiusPx.toFloat()
            },
        )

    private fun blend(
        base: Int,
        over: Int,
        ratio: Float,
    ): Int {
        val a = (base shr 24) and 0xFF
        val r = (((base shr 16) and 0xFF) * (1 - ratio) + ((over shr 16) and 0xFF) * ratio).roundToInt()
        val g = (((base shr 8) and 0xFF) * (1 - ratio) + ((over shr 8) and 0xFF) * ratio).roundToInt()
        val b = ((base and 0xFF) * (1 - ratio) + (over and 0xFF) * ratio).roundToInt()
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun dp(value: Float): Int = (value * resources.displayMetrics.density).roundToInt()

    /**
     * 首次安装、从未配置过方案包时，打开设置自动进一次「输入方案配置向导」。
     * 弹过一次（含用户返回跳过）就永久不再自动弹，避免每次进设置都被打断。
     */
    private fun maybeAutoOpenWizard() {
        runCatching {
            if (WanxiangPrefs.wizardDone || WanxiangPrefs.wizardAutoShown) return@runCatching
            if (SchemaPackageManager.activePackageId.isNotEmpty()) return@runCatching
            WanxiangPrefs.wizardAutoShown = true
            view?.post {
                if (!isAdded) return@post
                if (findNavController().currentDestination?.hasRoute<NavigationRoute.Main>() != true) return@post
                navigate(NavigationRoute.WanxiangSetup)
            }
        }.onFailure { Timber.w(it, "settings hub: auto open wizard failed") }
    }

    private fun navigate(route: NavigationRoute) {
        runCatching { findNavController().navigateWithAnim(route) }
            .onFailure { Timber.w(it, "settings hub: navigate ${route::class.simpleName} failed") }
    }

    // ---------------------------------------------------------------- data

    /**
     * 解析「正在使用」的方案名。
     *
     * 迁移后重启的那一刻 rime 还在部署，`availableSchemata()` 为空、`selectedSchemaId()` 也可能是空；
     * 旧实现只解析一次并永久缓存（`if (schemeTitle != null) return`），空结果会一直留着，只能杀进程重启。
     * 现在：① 解析不到时先用方案包 id 兜底，不出现空标题；② 没拿到完整结果就每 1.5s 重试（最多 6 次），
     * 部署完成后自动替换；③ 每次回到设置页（onResume）强制刷新，切换方案后也能立即更新。
     */
    private fun loadScheme(force: Boolean = false) {
        if (!isAdded || view == null) return
        if (schemeResolved && !force) return
        viewLifecycleOwner.lifecycleScope.launch {
            val result =
                runCatching {
                    viewModel.rime.runOnReady {
                        val id = selectedSchemaId()
                        val name = availableSchemata().firstOrNull { it.id == id }?.name?.takeIf { it.isNotBlank() }
                        val text =
                            when {
                                id.isNotBlank() && name != null -> "$name · $id"
                                id.isNotBlank() -> id
                                else -> packageId()
                            }
                        text to (id.isNotBlank() && availableSchemata().isNotEmpty())
                    }
                }.getOrNull()
            if (!isAdded) return@launch
            val text = result?.first?.takeIf { it.isNotBlank() } ?: packageId()
            val fully = result?.second == true
            schemeTitle = text
            schemeResolved = fully
            schemeTitleView?.text = text
            schemeMetaView?.text = folderLine()
            if (!fully && schemeRetries < SCHEME_MAX_RETRIES) {
                schemeRetries++
                view?.postDelayed({ loadScheme(force = true) }, SCHEME_RETRY_DELAY_MS)
            }
        }
    }

    private fun folderLine(): String {
        val pkg = packageId()
        val layout = layoutName()
        return "方案包 $pkg · $layout"
    }

    private fun packageId(): String = runCatching { SchemaPackageManager.activePackageId }.getOrDefault("base")

    private fun themeName(): String =
        runCatching {
            val selected = ThemeManager.prefs.selectedTheme.getValue()
            ThemeManager.getAllThemes().firstOrNull { it.configId == selected }?.name ?: selected
        }.getOrDefault("默认主题")

    private fun modeSummary(): String {
        if (runCatching { AppearancePrefs.followTheme }.getOrDefault(false)) return "跟随键盘主题"
        return when (runCatching { AppearancePrefs.forceMode }.getOrDefault(0)) {
            AppearancePrefs.MODE_LIGHT -> "浅色"
            AppearancePrefs.MODE_DARK -> "深色"
            else -> "跟随系统"
        }
    }

    private fun layoutName(): String {
        val raw = runCatching { ThemeManager.prefs.keyboardLayout.getValue() }.getOrDefault("")
        if (raw.isBlank()) return "默认布局"
        return when {
            raw.contains("26") -> "26 键"
            raw.contains("18") -> "18 键"
            raw.contains("9") -> "9 键"
            else -> raw
        }
    }

    // ---------------------------------------------------------------- models

    private enum class HubTab(
        val label: String,
    ) {
        HOME("首页"),
        KEYBOARD("输入"),
        APPEARANCE("外观"),
        EXTENSION("扩展"),
        SYSTEM("进阶"),
    }

    private data class HubEntry(
        val title: String,
        val summary: String,
        @DrawableRes val icon: Int,
        val route: NavigationRoute? = null,
        val onClick: (() -> Unit)? = null,
    )

    private data class HubGroup(
        val title: String,
        val entries: List<HubEntry>,
    )

    // ---------------------------------------------------------------- content data

    private fun keyboardGroups(): List<HubGroup> =
        listOf(
            HubGroup(
                "布局",
                listOf(
                    HubEntry("虚拟键盘", "键盘布局与候选栏", R.drawable.ic_baseline_keyboard_24, NavigationRoute.VirtualKeyboard),
                    HubEntry("常规", "输入习惯与默认配置", R.drawable.ic_baseline_tune_24, NavigationRoute.General),
                    HubEntry("候选窗口", "候选数量与排序", R.drawable.ic_baseline_list_alt_24, NavigationRoute.CandidatesWindow),
                    HubEntry("候选重排", "n-gram 候选排序", R.drawable.ic_baseline_view_comfy_24, NavigationRoute.Nnlm),
                    HubEntry("成对符号自动补全", "自动补全另一半括号", R.drawable.ic_baseline_regex_24, NavigationRoute.AutoPair),
                    HubEntry("自动标点", "空格与换行的标点行为", R.drawable.ic_baseline_text_fields_24, NavigationRoute.AutoPunctPage),
                    HubEntry("自定义短语", "快捷输入与联想", R.drawable.ic_baseline_snippet_folder_24, NavigationRoute.Phrase),
                    HubEntry("输入增强", "组合与上屏的细节调整", R.drawable.ic_baseline_star_24, NavigationRoute.InputEnhance),
                ),
            ),
            HubGroup(
                "声音与设备",
                listOf(
                    HubEntry("语音输入", "语音识别与接口", R.drawable.ic_baseline_mic_24, NavigationRoute.VoiceInput),
                    HubEntry("外接键盘", "硬件键盘映射", R.drawable.ic_baseline_keyboard_tab_24, NavigationRoute.HardwareKeyboard),
                    HubEntry("输入统计", "输入速度与字数", R.drawable.ic_baseline_bar_chart_24, NavigationRoute.InputStats),
                ),
            ),
            HubGroup(
                "其它",
                listOf(
                    HubEntry("剪贴板", "历史记录与候选", R.drawable.ic_baseline_content_paste_24, NavigationRoute.Clipboard),
                    HubEntry("手写", "手写识别", R.drawable.ic_baseline_edit_24, NavigationRoute.Handwriting),
                    HubEntry("拍照识字", "OCR 识别", R.drawable.ic_baseline_image_24, NavigationRoute.OcrSettings),
                    HubEntry("截图", "截图与取色", R.drawable.ic_baseline_photo_camera_24, NavigationRoute.ShotSettings),
                ),
            ),
        )

    private fun appearanceGroups(): List<HubGroup> =
        listOf(
            HubGroup(
                "主题",
                listOf(
                    HubEntry("键盘样式", "${themeName()} · ${modeSummary()}", R.drawable.ic_baseline_color_lens_24, NavigationRoute.Theme),
                    HubEntry("主题编辑", "配色与外观细节", R.drawable.ic_baseline_edit_24, NavigationRoute.ThemeStyle),
                ),
            ),
        )

    private fun extensionGroups(): List<HubGroup> =
        listOf(
            HubGroup(
                "AI 与输入辅助",
                listOf(
                    HubEntry("AI 助手", "服务、模式与提示词", R.drawable.ic_baseline_star_24, NavigationRoute.BambooAi),
                    HubEntry("回退", "触发码与单次删除字数", R.drawable.ic_baseline_undo_24, NavigationRoute.BambooAction),
                    HubEntry("外语学习", "生词本与复习", R.drawable.ic_baseline_language_24, NavigationRoute.Glossary),
                    HubEntry("打字练习", "跟打与键位练习", R.drawable.ic_baseline_keyboard_24, NavigationRoute.Practice),
                    HubEntry("文曲星", "词典查询", R.drawable.ic_baseline_book_24, NavigationRoute.Wenquxing),
                    HubEntry("语音发 AI", "语音转写后发送", R.drawable.ic_baseline_mic_24, NavigationRoute.VoiceAi),
                    HubEntry("部件反查", "按部件查字", R.drawable.ic_baseline_search_24, NavigationRoute.IdsReverse),
                ),
            ),
            HubGroup(
                "按键与面板",
                listOf(
                    HubEntry("按键动作调用", "自定义按键动作", R.drawable.ic_baseline_floating_toggle_24, NavigationRoute.BambooTokens),
                    HubEntry("其它扩展功能设置", "侧栏与快捷面板", R.drawable.ic_baseline_view_comfy_24, NavigationRoute.PanelQuick),
                ),
            ),
        )

    private fun systemGroups(): List<HubGroup> =
        listOf(
            HubGroup(
                "方案",
                listOf(
                    HubEntry("万象拼音", "方案包与键盘布局", R.drawable.ic_baseline_settings_24, NavigationRoute.Wanxiang),
                    HubEntry("输入方案配置向导", "万象拼音 · 五笔、郑码，按步骤配置", R.drawable.ic_baseline_tune_24, NavigationRoute.WanxiangSetup),
                    HubEntry("方案", "启用与切换输入方案", R.drawable.ic_baseline_file_document_outline_24, NavigationRoute.SchemaList),
                    HubEntry("方案包下载", "下载 Base / Pro 方案包", R.drawable.ic_baseline_download_24, NavigationRoute.WanxiangDownload),
                    HubEntry("方案包管理", "导入、切换与删除", R.drawable.ic_baseline_folder_24, NavigationRoute.PackageList),
                    HubEntry("方案库", "检查更新与拉取", R.drawable.ic_baseline_folder_sync_24, NavigationRoute.SchemeTool),
                    HubEntry("用户词典", "导入、启用与同步", R.drawable.ic_baseline_book_24, NavigationRoute.UserDict),
                ),
            ),
            HubGroup(
                "同步与更新",
                listOf(
                    HubEntry("配置与同步", "导出、导入与 WebDAV", R.drawable.ic_baseline_share_24, NavigationRoute.Profile),
                    HubEntry("数据迁移", "内部存储与外部目录整体搬移", R.drawable.ic_baseline_folder_sync_24, NavigationRoute.DataMigration),
                    HubEntry("更新", "检查新版本", R.drawable.ic_baseline_refresh_reversed_24, NavigationRoute.Update),
                    HubEntry("自定义更新", "自定义更新任务", R.drawable.ic_baseline_sync_24, NavigationRoute.CustomTaskSettings),
                    HubEntry(
                        "文本编辑器",
                        "直接编辑配置文件",
                        R.drawable.ic_baseline_file_document_edit_outline_24,
                        onClick = {
                            requireContext().startActivity(Intent(requireContext(), FileBrowserActivity::class.java))
                        },
                    ),
                ),
            ),
            HubGroup(
                "关于",
                listOf(
                    HubEntry("关于", "版本与项目信息", R.drawable.ic_bamboo_24, NavigationRoute.About),
                    HubEntry("开发者选项", "调试与诊断", R.drawable.ic_baseline_outline_bug_report_24, NavigationRoute.Developer),
                    HubEntry("开源许可", "第三方许可", R.drawable.ic_baseline_file_document_outline_24, NavigationRoute.License),
                    HubEntry("高级", "高级设置", R.drawable.ic_baseline_tune_24, NavigationRoute.Advanced),
                ),
            ),
        )

    companion object {
        private const val KEY_TAB = "hub_tab"

        /** 方案名解析不到时的重试间隔与上限（迁移后 rime 重新部署需要几秒）。 */
        private const val SCHEME_RETRY_DELAY_MS = 1500L
        private const val SCHEME_MAX_RETRIES = 6

        private const val KEYBOARD_HEADER = "布局、按键、手势与声音"
        private const val APPEARANCE_HEADER = "主题、配色与设置页外观"
        private const val EXTENSION_HEADER = "AI、学习与扩展面板"
        private const val SYSTEM_HEADER = "方案、同步与关于"

        private val ENTRY_INPUT_HABITS =
            HubEntry("输入习惯", "中英切换 · 上划输入符号", R.drawable.ic_baseline_keyboard_24, NavigationRoute.General)
        private val ENTRY_CANDIDATES =
            HubEntry("候选栏", "候选数量与排序", R.drawable.ic_baseline_list_alt_24, NavigationRoute.CandidatesWindow)
        private val ENTRY_SOUND =
            HubEntry("按键声音与震动", "音量、震动与长按延迟", R.drawable.ic_baseline_tune_24, NavigationRoute.VirtualKeyboard)
        private val ENTRY_AI =
            HubEntry("AI 助手", "服务、模式与提示词", R.drawable.ic_baseline_star_24, NavigationRoute.BambooAi)
        private val ENTRY_REVERT =
            HubEntry("回退", "逐次回退上屏文字", R.drawable.ic_baseline_undo_24, NavigationRoute.BambooAction)
        private val ENTRY_GLOSSARY =
            HubEntry("外语学习", "生词本与复习", R.drawable.ic_baseline_language_24, NavigationRoute.Glossary)
        private val ENTRY_WANXIANG =
            HubEntry("万象拼音", "方案包基础与当前布局", R.drawable.ic_baseline_settings_24, NavigationRoute.Wanxiang)
    }
}
