/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.bar.ui

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.core.view.children
import com.google.android.flexbox.AlignItems
import com.google.android.flexbox.FlexDirection
import com.google.android.flexbox.FlexboxLayout
import com.google.android.flexbox.JustifyContent
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.data.theme.model.ToolBar
import com.osfans.trime.ime.bar.ToolbarItems
import splitties.dimensions.dp
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.view

class ButtonsBarUi(
    override val ctx: Context,
    private val theme: Theme,
    private val onButtonClick: ((String) -> Unit)? = null,
) : Ui {
    override val root = view(::FlexboxLayout) {
        alignItems = AlignItems.CENTER
        justifyContent = JustifyContent.SPACE_EVENLY
        flexDirection = FlexDirection.ROW_REVERSE
    }

    /** 主题 `tool_bar.buttons` 的第一个按钮（显示在工具条最右端）；被隐藏时为 null。 */
    var firstButton: ToolButton? = null
        private set

    private val defaultButtonSize = theme.generalStyle.run { candidateViewHeight + commentHeight }

    private fun toolButton(
        buttonConfig: ToolBar.Button?,
        @DrawableRes icon: Int = 0,
    ): ToolButton = if (buttonConfig != null) {
        ToolButton(ctx, buttonConfig).apply {
            setOnClickListener { onButtonClick?.invoke(buttonConfig.action) }
            val longPressAction = buttonConfig.longPressAction
            if (longPressAction.isNotEmpty()) {
                setOnLongClickListener {
                    onButtonClick?.invoke(longPressAction)
                    true
                }
            }
        }
    } else {
        ToolButton(ctx, icon).apply {
            setOnClickListener { onButtonClick?.invoke("") }
        }
    }

    init {
        rebuild()
    }

    /**
     * 按「工具栏设置」里的勾选状态重建按钮（换主题、改勾选都走这里）。
     *
     * 勾选状态按 action 记，所以这里跳过被隐藏的项而不是留下空位：隐藏 = 不占宽度。
     */
    fun rebuild() {
        root.removeAllViews()
        val buttons = theme.toolBar.buttons
        firstButton = buttons.firstOrNull()
            ?.takeUnless { ToolbarItems.isHidden(ToolbarItems.keyOf(it, 0)) }
            ?.let { toolButton(it) }

        buttons.drop(1).forEachIndexed { offset, config ->
            if (ToolbarItems.isHidden(ToolbarItems.keyOf(config, offset + 1))) return@forEachIndexed
            val button = toolButton(config)
            val size = getButtonSize(config)
            val lParams = FlexboxLayout.LayoutParams(size.first, size.second)
            root.addView(button, lParams)
        }
    }

    internal fun getButtonSize(config: ToolBar.Button?, customDefaultSize: Int = defaultButtonSize): Pair<Int, Int> {
        val sizeList = config?.size?.takeIf { it.size == 2 } ?: List(2) { customDefaultSize }
        val (width, height) = sizeList

        val finalWidth = if (width >= 0) ctx.dp(width) else width
        val finalHeight = if (height >= 0) ctx.dp(height) else height

        return finalWidth to finalHeight
    }

    fun updateStyle() {
        root.children.forEach { (it as ToolButton).updateStyle() }
    }
}
