/*
 * SPDX-FileCopyrightText: 2025 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.common

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.isVisible

/**
 * 苍竹设置页统一弹窗。
 *
 * 系统 AlertDialog 在本应用的深色页上一律是白板、黑字、直角，和设置页完全两个世界。
 * 这里用自绘卡片统一成：卡片底 + 20dp 圆角 + 1dp 描边、标题墨色 16.5sp、说明次要色、
 * 取消/确定为页内文字按钮；输入框是描边浅底，不再是一根下划线。
 *
 * 颜色全部取自 [SettingsTokensResolver]，深浅色与设置页同步。
 */
class BambooField(
    val label: String,
    val initial: String = "",
    val hint: String? = null,
    val numeric: Boolean = false,
    val password: Boolean = false,
    val multiline: Boolean = false,
)

object BambooDialogs {
    /**
     * 自定义内容弹窗：沿用设置页卡片样式（卡片底、20dp 圆角、1dp 描边、标题与文字颜色都取自
     * [SettingsTokens]），[content] 返回的内容自动放进可滚动区域，最高约占屏幕 56%。
     */
    fun custom(
        context: Context,
        title: String,
        negative: String = "关闭",
        positive: String? = null,
        onNegative: (() -> Unit)? = null,
        onPositive: (() -> Unit)? = null,
        content: (Context, SettingsTokens) -> View,
    ): Dialog {
        val card = Card(context)
        card.title(title)
        val maxHeight = (context.resources.displayMetrics.heightPixels * 0.56f).toInt()
        val scroll =
            object : ScrollView(context) {
                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    super.onMeasure(
                        widthMeasureSpec,
                        MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST),
                    )
                }
            }
        val contentView = content(context, card.tokens)
        scroll.addView(
            contentView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        card.content(scroll)
        card.negative(negative) {
            card.dismiss()
            onNegative?.invoke()
        }
        if (positive != null && onPositive != null) {
            card.positive(positive) {
                card.dismiss()
                onPositive()
            }
        }
        return card.show()
    }

    /** 单行输入（快捷码、数值、密钥……）。 */
    fun input(
        context: Context,
        title: String,
        initial: String,
        hint: String?,
        numeric: Boolean = false,
        password: Boolean = false,
        onOk: (String) -> Unit,
    ) {
        val field = BambooField("", initial, hint, numeric, password)
        editor(context, title, listOf(field), { values -> onOk(values.first()) }, null)
    }

    /** 单选项。 */
    fun choose(
        context: Context,
        title: String,
        options: List<String>,
        checked: Int,
        onPick: (Int) -> Unit,
    ) {
        val card = Card(context)
        card.title(title)
        val tokens = card.tokens
        val density = context.resources.displayMetrics.density
        val rows = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        options.forEachIndexed { index, label ->
            val row =
                LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, (13 * density).toInt(), 0, (13 * density).toInt())
                    val typed = TypedValue()
                    if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, typed, true)) {
                        setBackgroundResource(typed.resourceId)
                    }
                    setOnClickListener {
                        onPick(index)
                        card.dismiss()
                    }
                }
            val dot =
                TextView(context).apply {
                    text = if (index == checked) "●" else "○"
                    textSize = 13f
                    setTextColor(if (index == checked) tokens.accent else tokens.textSecondary)
                    setPadding(0, 0, (10 * density).toInt(), 0)
                    includeFontPadding = false
                }
            val text =
                TextView(context).apply {
                    text = label
                    textSize = 14.5f
                    setTextColor(if (index == checked) tokens.textPrimary else tokens.textPrimary)
                }
            row.addView(dot)
            row.addView(
                text,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            rows.addView(row)
        }
        card.content(rows)
        card.negative("取消") { card.dismiss() }
        card.show()
    }

    /** 纯文本说明弹窗。 */
    fun message(
        context: Context,
        title: String,
        text: String,
    ) {
        val card = Card(context)
        card.title(title)
        card.body(text)
        card.positive("关闭", false) { card.dismiss() }
        card.show()
    }

    /** 纯内容弹窗（例如「当前取色」清单）。 */
    fun message(
        context: Context,
        title: String,
        content: View,
    ) {
        val card = Card(context)
        card.title(title)
        val scroll = ScrollView(context).apply { addView(content) }
        card.content(scroll)
        card.positive("关闭", false) { card.dismiss() }
        card.show()
    }

    /** 确认/提示（例如「恢复本页默认」）。 */
    fun confirm(
        context: Context,
        title: String,
        message: String,
        positive: String = "恢复",
        danger: Boolean = true,
        onConfirm: () -> Unit,
    ) {
        val card = Card(context)
        card.title(title)
        card.body(message)
        card.negative("取消") { card.dismiss() }
        card.positive(positive, danger) {
            card.dismiss()
            onConfirm()
        }
        card.show()
    }

    /** 多选（词包这类「挑几个启用」）。 */
    fun multiChoose(
        context: Context,
        title: String,
        labels: List<String>,
        checked: BooleanArray,
        onToggle: (Int, Boolean) -> Unit,
    ) {
        val card = Card(context)
        card.title(title)
        val tokens = card.tokens
        val density = context.resources.displayMetrics.density
        val rows = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        labels.forEachIndexed { index, label ->
            val row =
                LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, (13 * density).toInt(), 0, (13 * density).toInt())
                }
            val check =
                TextView(context).apply {
                    text = if (checked[index]) "✓" else ""
                    textSize = 14f
                    setTextColor(tokens.accent)
                    width = (24 * density).toInt()
                    includeFontPadding = false
                }
            val text =
                TextView(context).apply {
                    text = label
                    textSize = 14.5f
                    setTextColor(tokens.textPrimary)
                }
            row.addView(check)
            row.addView(text, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.setOnClickListener {
                checked[index] = !checked[index]
                check.text = if (checked[index]) "✓" else ""
                onToggle(index, checked[index])
            }
            rows.addView(row)
        }
        card.content(rows)
        card.negative("取消") { card.dismiss() }
        card.positive("好", false) { card.dismiss() }
        card.show()
    }

    /** 一组操作（例如「词包目录」：复制路径 / 打开文件夹）。 */
    fun actions(
        context: Context,
        title: String,
        message: String,
        items: List<Pair<String, () -> Unit>>,
    ) {
        val card = Card(context)
        card.title(title)
        card.body(message)
        val density = context.resources.displayMetrics.density
        val rows = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        items.forEach { (label, action) ->
            rows.addView(
                TextView(context).apply {
                    text = label
                    textSize = 14.5f
                    setTextColor(card.tokens.textPrimary)
                    setPadding(0, (14 * density).toInt(), 0, (14 * density).toInt())
                    setOnClickListener {
                        card.dismiss()
                        action()
                    }
                },
            )
        }
        card.content(rows)
        card.negative("取消") { card.dismiss() }
        card.show()
    }

    /** 多字段编辑（例如 AI 模式：快捷码 / 提示 / 提示词）。 */
    fun editor(
        context: Context,
        title: String,
        fields: List<BambooField>,
        onOk: (List<String>) -> Unit,
        neutral: String? = null,
        onNeutral: (() -> Unit)? = null,
    ) {
        val card = Card(context)
        card.title(title)
        val tokens = card.tokens
        val density = context.resources.displayMetrics.density
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val inputs = mutableListOf<EditText>()
        fields.forEach { field ->
            if (field.label.isNotEmpty()) {
                column.addView(
                    TextView(context).apply {
                        text = field.label
                        textSize = 12f
                        setTextColor(tokens.textSecondary)
                        setPadding(0, (12 * density).toInt(), 0, (5 * density).toInt())
                    },
                )
            }
            val input =
                EditText(context).apply {
                    setText(field.initial)
                    field.hint?.let { hint = it }
                    textSize = 15f
                    setTextColor(tokens.textPrimary)
                    setHintTextColor(tokens.textSecondary)
                    setPadding((12 * density).toInt(), (10 * density).toInt(), (12 * density).toInt(), (10 * density).toInt())
                    background =
                        GradientDrawable().apply {
                            setColor(tokens.background)
                            cornerRadius = 12 * density
                            setStroke((1 * density).toInt(), tokens.divider)
                        }
                    inputType =
                        when {
                            field.password -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                            field.numeric -> InputType.TYPE_CLASS_NUMBER
                            field.multiline -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                            else -> InputType.TYPE_CLASS_TEXT
                        }
                    if (field.multiline) {
                        minLines = 3
                        maxLines = 12
                        gravity = Gravity.TOP
                    } else {
                        setSingleLine()
                    }
                }
            inputs += input
            column.addView(
                input,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
        card.content(column)
        if (neutral != null) {
            card.neutral(
                neutral,
                danger = true,
            ) {
                card.dismiss()
                onNeutral?.invoke()
            }
        }
        card.negative("取消") { card.dismiss() }
        card.positive("确定") { onOk(inputs.map { it.text.toString().trim() }) }
        card.softKeyboard()
        card.show()
    }

    private class Card(val context: Context) {
        val tokens = SettingsTokensResolver.resolve(context)
        private val density = context.resources.displayMetrics.density
        private val root =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(18), dp(20), dp(12))
                background =
                    GradientDrawable().apply {
                        setColor(tokens.card)
                        cornerRadius = 20 * density
                        setStroke(dp(1), tokens.divider)
                    }
            }
        private val buttons =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                setPadding(0, dp(16), 0, 0)
            }
        private var dialog: Dialog? = null
        private var content: View? = null
        private var bodyView: TextView? = null

        fun title(text: String) {
            root.addView(
                TextView(context).apply {
                    this.text = text
                    textSize = 16.5f
                    setTextColor(tokens.textPrimary)
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                },
            )
        }

        fun body(text: String) {
            bodyView =
                TextView(context).apply {
                    this.text = text
                    textSize = 13f
                    setTextColor(tokens.textSecondary)
                    setLineSpacing(dp(3).toFloat(), 1f)
                    setPadding(0, dp(10), 0, 0)
                }
            root.addView(bodyView)
        }

        fun content(view: View) {
            content?.let { root.removeView(it) }
            content = view
            root.addView(view, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        }

        private fun buttonStyle(text: String, color: Int, bold: Boolean = false) =
            TextView(context).apply {
                this.text = text
                textSize = 14.5f
                setTextColor(color)
                if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
                gravity = Gravity.CENTER
                minHeight = dp(44)
                setPadding(dp(14), 0, dp(14), 0)
                val typed = TypedValue()
                if (context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, typed, true)) {
                    setBackgroundResource(typed.resourceId)
                }
            }

        fun negative(text: String, action: () -> Unit) {
            val b = buttonStyle(text, tokens.textSecondary)
            b.setOnClickListener { action() }
            buttons.addView(b)
        }

        fun positive(text: String, danger: Boolean = false, action: () -> Unit) {
            val b = buttonStyle(text, if (danger) dangerColor() else tokens.accent, bold = true)
            b.setOnClickListener { action() }
            buttons.addView(b)
        }

        fun neutral(text: String, danger: Boolean = false, action: () -> Unit) {
            val b = buttonStyle(text, if (danger) dangerColor() else tokens.textSecondary)
            b.setOnClickListener { action() }
            buttons.addView(b, 0)
        }

        private fun dangerColor() = tokens.danger

        fun softKeyboard() {
            dialog?.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }

        fun show(): Dialog {
            root.addView(buttons)
            val d = Dialog(context)
            d.setContentView(root)
            d.window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                val metrics = context.resources.displayMetrics
                val width = (metrics.widthPixels - dp(48)).coerceAtLeast(dp(240))
                setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
                setGravity(Gravity.CENTER)
            }
            dialog = d
            d.setOnShowListener {
                content?.let { c ->
                    if (c is LinearLayout && c.childCount > 0) {
                        // 让输入框自动获得焦点（仅编辑类弹窗）
                        (c.getChildAt(c.childCount - 1) as? EditText)?.requestFocus()
                    }
                }
            }
            d.show()
            softKeyboard()
            return d
        }

        fun dismiss() {
            dialog?.dismiss()
        }

        private fun dp(value: Int) = (value * density).toInt()
        private fun dp(value: Float) = (value * density).toInt()
    }
}
