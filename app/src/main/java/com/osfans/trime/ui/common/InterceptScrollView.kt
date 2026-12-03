/*
 * SPDX-FileCopyrightText: 2026 BambooIME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.common

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.widget.ScrollView

/**
 * 设置页里「固定高度、可在框内滚动」的小滚动框（短语列表用）。
 *
 * 为什么不用 `OnTouchListener`：列表每一行都是 clickable 的，按下事件由行处理，
 * 挂在 ScrollView 上的 OnTouchListener 根本不会被调用，于是 `requestDisallowInterceptTouchEvent`
 * 永远不执行，拖动就被外层设置页的 RecyclerView 抢走（表现为「框里滑不动、整页跟着滚」）。
 *
 * `dispatchTouchEvent` 是必经之路，手指落在哪一行都会先经过这里，所以在这里决定
 * 「框内还能滚就自己滚，滚到顶/底再交还给外层」。
 */
class InterceptScrollView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = android.R.attr.scrollViewStyle,
) : ScrollView(context, attrs, defStyleAttr) {
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE ->
                parent?.requestDisallowInterceptTouchEvent(
                    canScrollVertically(1) || canScrollVertically(-1),
                )
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                parent?.requestDisallowInterceptTouchEvent(false)
        }
        return super.dispatchTouchEvent(ev)
    }
}
