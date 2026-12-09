/*
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.osfans.trime.ui.common

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.PorterDuff
import android.graphics.drawable.ColorDrawable
import android.util.TypedValue
import android.view.Menu
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.appcompat.widget.Toolbar
import androidx.core.view.WindowInsetsControllerCompat
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceGroupAdapter
import androidx.recyclerview.widget.RecyclerView
import com.osfans.trime.R

/**
 * 把设计 token 刷到设置界面的窗口、工具栏和列表上。
 *
 * P11 起 [SettingsTokensResolver] 会按「跟随键盘主题配色」开关决定 token 来路：
 * 开启时整页用主题派生的底色/卡片/文字/强调色，关闭时用固定的石墨·雾蓝。
 * `applyWindow` / `applyToolbar` 仍保留原来的 `SettingsPalette` 参数，仅为不破坏调用方签名，
 * 内部一律以 token 为准。
 */
object SettingsStyler {
    private const val SIDE_PADDING_DP = 14f
    private const val CATEGORY_TEXT_SP = 11.5f

    /** 窗口底色与状态栏 / 导航栏图标的深浅。 */
    fun applyWindow(activity: Activity, palette: SettingsPalette) {
        val tokens = SettingsTokensResolver.resolve(activity)
        val window = activity.window
        window.setBackgroundDrawable(ColorDrawable(tokens.background))
        window.decorView.setBackgroundColor(tokens.background)
        @Suppress("DEPRECATION")
        window.statusBarColor = tokens.background
        @Suppress("DEPRECATION")
        window.navigationBarColor = tokens.background
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !tokens.isDark
            isAppearanceLightNavigationBars = !tokens.isDark
        }
    }

    /** 顶部工具栏：卡片色作底、主文字色作字。 */
    fun applyToolbar(toolbar: Toolbar?, palette: SettingsPalette) {
        if (toolbar == null) return
        val tokens = SettingsTokensResolver.resolve(toolbar.context)
        toolbar.background = ColorDrawable(tokens.background)
        toolbar.setTitleTextColor(tokens.textPrimary)
        toolbar.setSubtitleTextColor(tokens.textSecondary)
        val tint = ColorStateList.valueOf(tokens.textPrimary)
        toolbar.navigationIcon = toolbar.navigationIcon?.apply { setTintList(tint) }
        toolbar.overflowIcon = toolbar.overflowIcon?.apply { setTintList(tint) }
        applyToolbarMenu(toolbar.menu, toolbar.context)
    }

    /** 工具栏菜单图标同样跟主文字色走（按 token 取色，避免和「跟随主题」不一致）。 */
    fun applyToolbarMenu(
        menu: Menu,
        context: android.content.Context,
    ) {
        val tokens = SettingsTokensResolver.resolve(context)
        val tint = ColorStateList.valueOf(tokens.textPrimary)
        for (index in 0 until menu.size()) menu.getItem(index).icon?.setTintList(tint)
    }

    /**
     * 设置页列表：固定底色 + 左右 20dp 留白 + 卡片分组装饰 + 行内文字/控件着色。
     *
     * 注意：卡片的圆角背景由 [SettingsCardDecoration] 画在子 View 下面，
     * 行本身保持透明，这样点击水波纹仍然完整。
     */
    fun applyPreferenceList(list: RecyclerView, palette: SettingsPalette) {
        val tokens = SettingsTokensResolver.resolve(list.context)
        val side = (SIDE_PADDING_DP * list.resources.displayMetrics.density).toInt()
        list.setBackgroundColor(tokens.background)
        list.clipToPadding = false
        val top = (4f * list.resources.displayMetrics.density).toInt()
        val bottom = (24f * list.resources.displayMetrics.density).toInt()
        list.setPadding(side, top, side, bottom)
        while (list.itemDecorationCount > 0) list.removeItemDecorationAt(0)
        list.addItemDecoration(SettingsCardDecoration(list.context, tokens.card, tokens.divider))
        list.addOnChildAttachStateChangeListener(
            object : RecyclerView.OnChildAttachStateChangeListener {
                override fun onChildViewAttachedToWindow(view: View) {
                    applyRowIn(list, view, tokens)
                    // onBindViewHolder 会在 attach 之后重设颜色，这里补一次
                    view.post { applyRowIn(list, view, tokens) }
                }

                override fun onChildViewDetachedFromWindow(view: View) = Unit
            },
        )
        retintVisible(list, tokens)
        list.post { retintVisible(list, tokens) }
        // rebind 后系统会按主题重设颜色（深色下标题变黑）；每次布局完成都重涂一遍
        list.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> retintVisible(list, tokens) }
        observeAdapterChanges(list, tokens)
    }

    /**
     * 改设置值时 AndroidX 走 notifyChanged() → 同一行**原地 rebind**（不 detach/attach），
     * 上面的 attach 监听不会再触发，涂过的颜色被主题属性重新覆盖（标题变浅）。
     * 所以还要监听 adapter 数据变化，变化后把可见行再涂一遍。
     */
    private fun observeAdapterChanges(list: RecyclerView, tokens: SettingsTokens) {
        if (list.tag != null) return
        val marker = Any()
        list.tag = marker
        fun register() {
            val adapter = list.adapter ?: return
            adapter.registerAdapterDataObserver(
                object : RecyclerView.AdapterDataObserver() {
                    override fun onChanged() = scheduleRetint(list, tokens)

                    override fun onItemRangeChanged(positionStart: Int, itemCount: Int) =
                        scheduleRetint(list, tokens)

                    override fun onItemRangeChanged(positionStart: Int, itemCount: Int, payload: Any?) =
                        scheduleRetint(list, tokens)

                    override fun onItemRangeInserted(positionStart: Int, itemCount: Int) =
                        scheduleRetint(list, tokens)

                    override fun onItemRangeRemoved(positionStart: Int, itemCount: Int) =
                        scheduleRetint(list, tokens)
                },
            )
        }
        register()
        if (list.adapter == null) list.post { if (list.tag === marker) register() }
    }

    private fun scheduleRetint(list: RecyclerView, tokens: SettingsTokens) {
        list.post { retintVisible(list, tokens) }
    }

    private fun retintVisible(list: RecyclerView, tokens: SettingsTokens) {
        for (index in 0 until list.childCount) applyRowIn(list, list.getChildAt(index), tokens)
    }

    private fun applyRowIn(list: RecyclerView, view: View, tokens: SettingsTokens) {
        val adapter = list.adapter as? PreferenceGroupAdapter
        val position = list.getChildAdapterPosition(view)
        val item = if (adapter == null || position == RecyclerView.NO_POSITION) {
            null
        } else {
            runCatching { adapter.getItem(position) }.getOrNull()
        }
        if (item is BambooClick && item.selfStyled) return
        tintText(view, tokens, isCategory = item is PreferenceCategory)
        // 旧页（系统布局）也压一压行高：左右留白保持，垂直 padding 收到 6dp
        val styled = item == null || item is BambooClick || item is BambooCategoryPreference ||
            item is BambooRestorePreference || item.javaClass.simpleName == "BambooSwitch" ||
            item.javaClass.simpleName == "ValueSliderPreference"
        if (!styled && item !is PreferenceCategory) {
            val density = view.resources.displayMetrics.density
            val v = (6f * density).toInt()
            view.setPaddingRelative(view.paddingLeft, v, view.paddingRight, v)
        }
    }

    private fun tintText(view: View, tokens: SettingsTokens, isCategory: Boolean) {
        when (view.id) {
            R.id.bamboo_cat_bar -> view.visibility = View.GONE
            R.id.bamboo_cat_title -> (view as? TextView)?.apply {
                setTextColor(tokens.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, CATEGORY_TEXT_SP)
                letterSpacing = 0.02f
            }
            R.id.bamboo_cat_subtitle -> (view as? TextView)?.apply {
                setTextColor(tokens.textSecondary)
                alpha = 0.75f
            }
            android.R.id.title -> (view as? TextView)?.apply {
                if (isCategory) {
                    setTextColor(tokens.textSecondary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, CATEGORY_TEXT_SP)
                } else {
                    setTextColor(tokens.textPrimary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                }
            }
            android.R.id.summary -> (view as? TextView)?.apply {
                setTextColor(tokens.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            }
            android.R.id.icon -> (view as? ImageView)?.setColorFilter(tokens.accent, PorterDuff.Mode.SRC_IN)
            else -> when (view) {
                is SwitchCompat -> tintBambooSwitch(view, tokens)
                is SeekBar -> tintSeekBar(view, tokens)
                is TextView -> setTextColorSafe(view, tokens.textSecondary)
            }
        }
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) tintText(view.getChildAt(index), tokens, isCategory)
        }
    }

    private fun setTextColorSafe(view: TextView, color: Int) {
        // 数值（右侧当前值）用强调色更醒目；其余说明文字保持次文字色
        view.setTextColor(color)
    }

    internal fun tintBambooSwitch(view: SwitchCompat, tokens: SettingsTokens) {
        val thumb = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(tokens.accent, if (tokens.isDark) 0xFF6E7773.toInt() else 0xFFC9D1CC.toInt()),
        )
        val track = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(withAlpha(tokens.accent, 0.55f), if (tokens.isDark) 0xFF333A38.toInt() else 0xFFDDE4DF.toInt()),
        )
        runCatching {
            view.thumbTintList = thumb
            view.trackTintList = track
        }
    }

    private fun tintSeekBar(view: SeekBar, tokens: SettingsTokens) {
        runCatching {
            view.progressTintList = ColorStateList.valueOf(tokens.accent)
            view.progressBackgroundTintList =
                ColorStateList.valueOf(if (tokens.isDark) 0xFF333A38.toInt() else 0xFFDDE4DF.toInt())
            view.thumbTintList = ColorStateList.valueOf(tokens.accent)
        }
    }

    private fun withAlpha(color: Int, alpha: Float): Int {
        val a = (alpha.coerceIn(0f, 1f) * 255).toInt()
        return (color and 0x00FFFFFF) or (a shl 24)
    }
}
