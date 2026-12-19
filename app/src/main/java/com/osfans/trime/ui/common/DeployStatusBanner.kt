/*
 * SPDX-FileCopyrightText: 2026 BambooIME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.common

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.TextView
import androidx.annotation.StringRes
import com.osfans.trime.R
import com.osfans.trime.actions.RedeployStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * 显示在设置页或键盘上方的部署提示。
 *
 * 它只是状态展示层：不接收点击，也不参与部署控制；键盘的按键禁用在输入法层完成。
 */
class DeployStatusBanner @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : TextView(context, attrs) {
    init {
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        setTextColor(Color.WHITE)
        setPadding(dp(18), dp(9), dp(18), dp(9))
        background =
            GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(0xCC202124.toInt())
            }
        elevation = dp(6).toFloat()
        isClickable = false
        isFocusable = false
        visibility = View.GONE
    }

    /** 订阅进程级部署状态；scope 结束时自动取消收集。 */
    fun bind(scope: CoroutineScope) {
        scope.launch {
            RedeployStatus.phase.collectLatest { phase ->
                when (phase) {
                    RedeployStatus.Phase.IDLE -> visibility = View.GONE
                    RedeployStatus.Phase.DEPLOYING -> {
                        show(R.string.deploy_status_running)
                    }
                    RedeployStatus.Phase.DONE -> {
                        show(R.string.deploy_status_done)
                        delay(DONE_VISIBLE_MS)
                        RedeployStatus.dismiss(RedeployStatus.Phase.DONE)
                    }
                    RedeployStatus.Phase.FAILED -> {
                        show(R.string.deploy_status_failed)
                        delay(FAILED_VISIBLE_MS)
                        RedeployStatus.dismiss(RedeployStatus.Phase.FAILED)
                    }
                }
            }
        }
    }

    private fun show(
        @StringRes textRes: Int,
    ) {
        setText(textRes)
        visibility = View.VISIBLE
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    private companion object {
        const val DONE_VISIBLE_MS = 1_500L
        const val FAILED_VISIBLE_MS = 3_000L
    }
}
