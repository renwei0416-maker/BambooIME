/*
 * SPDX-FileCopyrightText: 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.bar

import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.data.theme.model.ToolBar

/**
 * 工具条按钮的元信息，以及「工具栏设置」写偏好的唯一入口。
 *
 * 为什么按 action 记、不按下标：
 *  * 主题一换，按钮数量与顺序都会变，下标会把「隐藏第 2 个」错记到别的功能上；
 *  * action 是主题作者写的稳定标识（undo / redo / clipboard…），换主题后同一功能还能对上号。
 */
object ToolbarItems {
    private val prefs get() = AppPrefs.defaultInstance().keyboard

    data class Item(
        /** 勾选与隐藏都按它记；主题里同一个 action 出现两次会一起隐藏。 */
        val key: String,
        val label: String,
        /** 主题里的前景样式（`ic@undo` 之类），设置框里用来画原图标；空表示主题只写了文字。 */
        val iconStyle: String,
    )

    fun items(theme: Theme): List<Item> {
        val raw = theme.toolBar.buttons.mapIndexed { index, button ->
            Item(
                key = keyOf(button, index),
                label = labelOf(button),
                iconStyle = button.foreground.style,
            )
        }
        // 主题里两个「外观/输入法」类按钮会一起落到「切换输入法」，用户分不清谁是谁。
        // 按用户真机确认的口径：工具栏顺序里前一个是悬浮键盘、后一个是伸缩键盘。
        val dup = raw.indices.filter { raw[it].label == "切换输入法" }
        if (dup.size == 2) {
            return raw.mapIndexed { index, item ->
                when (index) {
                    dup[0] -> item.copy(label = "悬浮键盘")
                    dup[1] -> item.copy(label = "伸缩键盘")
                    else -> item
                }
            }
        }
        return raw
    }

    fun keyOf(button: ToolBar.Button, index: Int): String =
        when {
            button.action.isNotEmpty() -> button.action
            button.longPressAction.isNotEmpty() -> button.longPressAction
            else -> "index:$index"
        }

    fun hiddenKeys(): Set<String> =
        prefs.toolbarHiddenItems.getValue()
            .split('\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()

    fun isHidden(key: String): Boolean = key in hiddenKeys()

    fun hideToolbar(): Boolean = prefs.hideInputBar.getValue()

    fun setHidden(key: String, hidden: Boolean) {
        val now = hiddenKeys().toMutableSet()
        if (hidden) now.add(key) else now.remove(key)
        prefs.toolbarHiddenItems.setValue(now.sorted().joinToString("\n"))
        prefs.notifyChange(AppPrefs.Keyboard.TOOLBAR_HIDDEN_ITEMS)
    }

    /**
     * 只写值、不广播：hideInputBar 广播会触发「重建输入视图」（面板会被一起关掉），
     * 面板里的开关要求就地生效，由调用方随后刷新顶栏。
     */
    fun setHideToolbar(hidden: Boolean) {
        prefs.hideInputBar.setValue(hidden)
    }

    // ------------------------------------------------------------ 隐藏工具栏的 20dp 把手

    /** 把手整体不透明度 0–100，默认 50。 */
    fun handleAlpha(): Int = prefs.toolbarHandleAlpha.getValue().coerceIn(0, 100)

    /** 只写值、不广播，拖动滑条时就地生效。 */
    fun setHandleAlpha(percent: Int) {
        prefs.toolbarHandleAlpha.setValue(percent.coerceIn(0, 100))
    }

    /**
     * 主题按钮大多只写图标、不写文字；这里给常见功能补中文名，认不出的退回 action 原文，
     * 保证设置框里每一项都「有图标 + 有名」。
     */
    private fun labelOf(button: ToolBar.Button): String {
        val all = (button.action + " " + button.longPressAction).lowercase()
        return when {
            all.contains("undo") -> "撤销"
            all.contains("redo") -> "重做"
            all.contains("clipboard") || all.contains("paste") -> "剪贴板"
            all.contains("symbol") -> "符号面板"
            all.contains("handwriting") || all.contains("draw") -> "手写"
            all.contains("camera") -> "拍照"
            all.contains("voice") || all.contains("asr") -> "语音输入"
            all.contains("screenshot") || all.contains("shot") -> "截图"
            all.contains("emoji") -> "表情"
            all.contains("schema") || all.contains("ime") || all.contains("switch") -> "切换输入法"
            all.contains("settings") -> "设置"
            button.action.isNotEmpty() -> button.action
            button.longPressAction.isNotEmpty() -> button.longPressAction
            else -> "按钮"
        }
    }
}
