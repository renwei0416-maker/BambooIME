/*
 * SPDX-FileCopyrightText: 2025 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.common

import android.content.Context
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import androidx.preference.SwitchPreferenceCompat
import com.osfans.trime.R

/**
 * 设置项右侧的「↺ 恢复默认」按钮。
 *
 * 只占**同一行**结尾的一小块（标题行最右边，紧挨开关/数值），不再单独占一行——设置项多的页面
 * 如果每条都多一行，列表会长一倍，找起来更费劲。
 *
 * 挂载点按顺序尝试：
 * 1. `UnPressableLinearLayout` —— **滑块行（SeekBarPreference）专用**，它的布局里根本没有
 *    `android.R.id.widget_frame`，按钮要和 SeekBar 排在同一行右侧（`seekbar_value` 隐藏时右边空着）；
 * 2. `android.R.id.widget_frame` —— 开关/普通行的行尾 FrameLayout；
 * 3. 整行容器末尾（兜底）。
 *
 * 按钮做成 44dp 最小热区 + 无边界水波纹，纯 `↺` 字符太小点不中。
 */
internal const val RESTORE_BUTTON_TAG = "bamboo_restore_button"

/**
 * 给一行偏好注入「↺ 恢复默认」按钮。
 *
 * **对齐规则**：槽位固定 26dp，永远贴在卡片行的最右边（`›`/开关都在它左边）；
 * 没有默认值的行槽位保留但按钮 INVISIBLE，保证整页恢复按钮落在同一列。
 *
 * 挂载点：
 * 1. 滑块行（SeekBarPreference 没有 widget_frame）→ 滑槽所在那一行的末尾；
 * 2. 其它行 → 整行末尾。
 */
internal fun PreferenceViewHolder.ensureRestoreButton(onRestore: (() -> Unit)?) {
    val row = itemView as? ViewGroup ?: return
    val ctx = row.context
    val density = ctx.resources.displayMetrics.density
    fun dp(value: Int) = (value * density).toInt()
    val existing = row.findViewWithTag<View>(RESTORE_BUTTON_TAG) as? ImageView
    val button =
        existing ?: run {
            val tokens = SettingsTokensResolver.resolve(ctx)
            val view =
                ImageView(ctx).apply {
                    tag = RESTORE_BUTTON_TAG
                    setImageResource(R.drawable.ic_bamboo_restore)
                    setColorFilter(tokens.textSecondary)
                    alpha = 0.55f
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                    minimumWidth = dp(26)
                    minimumHeight = dp(44)
                    setPadding(dp(6), dp(6), dp(6), dp(6))
                }
            val host = findRestoreHost(row) ?: return
            val lp =
                if (host is LinearLayout) {
                    LinearLayout.LayoutParams(dp(26), dp(44)).apply { gravity = Gravity.CENTER_VERTICAL }
                } else {
                    ViewGroup.LayoutParams(dp(26), dp(44))
                }
            host.addView(view, lp)
            view
        }
    // 没有默认值时保留槽位（INVISIBLE 仍占宽），保证同一页所有恢复按钮在同一竖线上
    button.visibility = if (onRestore == null) View.INVISIBLE else View.VISIBLE
    button.setOnClickListener { onRestore?.invoke() }
}

/** 深度优先找滑块行的 `UnPressableLinearLayout`（SeekBarPreference 里包着 SeekBar 的那层）。 */
private fun findSeekBarRow(root: ViewGroup): LinearLayout? {
    for (i in 0 until root.childCount) {
        val child = root.getChildAt(i)
        if (child is ViewGroup) {
            if (child.javaClass.name.endsWith("UnPressableLinearLayout")) {
                return child as? LinearLayout
            }
            findSeekBarRow(child)?.let { return it }
        }
    }
    return null
}

/** 滑块行挂到滑槽行末尾；其它行挂到整行末尾（都在卡片最右边）。 */
private fun findRestoreHost(row: ViewGroup): ViewGroup? = findSeekBarRow(row) ?: row

/** 带「↺ 恢复默认」按钮的开关；使用苍竹紧凑开关行（恢复槽固定在最右）。 */
open class BambooSwitch
    @JvmOverloads
    constructor(
        context: Context,
        attrs: AttributeSet? = null,
    ) : SwitchPreferenceCompat(context, attrs) {
        var onRestore: (() -> Unit)? = null

        init {
            layoutResource = R.layout.preference_bamboo_switch
        }

        override fun onBindViewHolder(holder: PreferenceViewHolder) {
            super.onBindViewHolder(holder)
            val tokens = SettingsTokensResolver.resolve(context)
            // 每次绑定都重设文字颜色：改值后 AndroidX 原地 rebind 会把颜色刷回主题默认（深色下变黑）
            holder.itemView.findViewById<TextView>(android.R.id.title)?.apply {
                setTextColor(tokens.textPrimary)
                text = title
            }
            holder.itemView.findViewById<TextView>(android.R.id.summary)?.apply {
                setTextColor(tokens.textSecondary)
                text = summary
                visibility = if (summary.isNullOrEmpty()) View.GONE else View.VISIBLE
            }
            val switch = holder.itemView.findViewById<SwitchCompat>(R.id.bamboo_switch_widget)
            switch?.let {
                it.setOnCheckedChangeListener(null)
                it.isChecked = isChecked
                it.isEnabled = isEnabled
                SettingsStyler.tintBambooSwitch(it, tokens)
                bindSwitchListener(it)
            }
            holder.itemView.findViewById<ImageView>(R.id.bamboo_switch_restore)?.apply {
                setColorFilter(tokens.textSecondary)
                alpha = 0.55f
                visibility = if (onRestore == null) View.INVISIBLE else View.VISIBLE
                setOnClickListener { onRestore?.invoke() }
            }
        }

        /** 开关点击：先问监听器，拒绝就把视觉状态退回去并重新挂监听（否则第二次点不动）。 */
        private fun bindSwitchListener(view: SwitchCompat) {
            view.setOnCheckedChangeListener { v, checked ->
                if (callChangeListener(checked)) {
                    if (isChecked != checked) isChecked = checked
                } else {
                    (v as? SwitchCompat)?.let { sw ->
                        sw.setOnCheckedChangeListener(null)
                        sw.isChecked = isChecked
                        bindSwitchListener(sw)
                    }
                }
            }
        }
    }

/** 带「↺ 恢复默认」按钮的普通可点条目。 */
open class BambooClick
    @JvmOverloads
    constructor(
        context: Context,
        attrs: AttributeSet? = null,
    ) : Preference(context, attrs) {
        var onRestore: (() -> Unit)? = null

        /** 该行自己负责配色（例如暗红强调行）；统一样式应跳过它，别把颜色刷掉。 */
        open val selfStyled: Boolean get() = false

        override fun onBindViewHolder(holder: PreferenceViewHolder) {
            super.onBindViewHolder(holder)
            holder.ensureRestoreButton(onRestore)
        }
    }

/**
 * 重建整个设置页，但**保持滚动位置**。
 *
 * 设置页每次改一项都 `preferenceScreen.removeAll()` + 重新建页，RecyclerView 会滚回顶部；
 * 列表一长，调一项就丢位置（恢复默认尤其明显）。这里记下「第一个可见项 + 它的顶边偏移」，
 * 重建完成后按同样的位置滚回去。
 */
private fun findRecyclerView(root: android.view.View?): RecyclerView? {
    if (root == null) return null
    if (root is RecyclerView) return root
    if (root is android.view.ViewGroup) {
        for (i in 0 until root.childCount) {
            findRecyclerView(root.getChildAt(i))?.let { return it }
        }
    }
    return null
}

internal fun Fragment.rebuildPreferencesKeepingScroll(rebuild: () -> Unit) {
    val recycler = findRecyclerView(view)
    val manager = recycler?.layoutManager as? LinearLayoutManager
    val position = manager?.findFirstVisibleItemPosition() ?: RecyclerView.NO_POSITION
    val offset =
        if (position != RecyclerView.NO_POSITION) {
            manager?.findViewByPosition(position)?.top ?: 0
        } else {
            0
        }
    rebuild()
    if (recycler != null && position != RecyclerView.NO_POSITION) {
        recycler.post {
            (recycler.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(position, offset)
        }
    }
}
