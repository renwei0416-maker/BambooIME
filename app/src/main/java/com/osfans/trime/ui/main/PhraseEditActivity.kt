/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.ColorInt
import com.osfans.trime.R
import com.osfans.trime.actions.ocr.ThemeContrast
import com.osfans.trime.actions.phrase.PhraseEntry
import com.osfans.trime.actions.phrase.PhraseStore
import com.osfans.trime.data.theme.ColorManager
import com.osfans.trime.ime.core.TrimeInputMethodService

/**
 * 添加 / 修改一条自定义短语。
 *
 * 为什么是 Activity 而不是键盘区里的卡片：输入法窗口**不能给自己打字**（系统会把
 * 输入法当作「该输入框需要谁」的答案，自己指回自己）。换成普通 Activity 之后，
 * 系统会让**我们的键盘**给真实的 EditText 打字，中文候选、英文、数字、符号都走
 * 原生路径，不需要在键盘层拦截按键。
 *
 * 外观：卡片跟随**当前键盘主题**取色（不是 App 的日/夜间），取
 * `back_color` / `key_back_color` / `key_text_color` / `key_symbol_color` /
 * `hilited_candidate_back_color` 等主题 token，对比度不足时用 [ThemeContrast]
 * 兜底（与 `KeyPanelWindow` 同一套规则）。
 */
class PhraseEditActivity : Activity() {
    private lateinit var cardView: View
    private lateinit var grabberView: View
    private lateinit var accentView: View
    private lateinit var titleView: TextView
    private lateinit var textLabel: TextView
    private lateinit var codeLabel: TextView
    private lateinit var weightLabel: TextView
    private lateinit var textInput: EditText
    private lateinit var codeInput: EditText
    private lateinit var weightInput: EditText
    private lateinit var cancelButton: Button
    private lateinit var okButton: Button

    @ColorInt private var cardBg = 0xFF1F2321.toInt()
    @ColorInt private var textColor = 0xFFF2F0E8.toInt()
    @ColorInt private var subColor = 0xFF8A8A80.toInt()
    @ColorInt private var fieldBg = 0xFF2B302B.toInt()
    @ColorInt private var fieldBorder = 0xFF3C4046.toInt()
    @ColorInt private var accent = 0xFF6FAE8F.toInt()
    @ColorInt private var onAccent = 0xFF10201A.toInt()

    private var editIndex: Int = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_phrase_edit)
        cardView = findViewById(R.id.phrase_edit_card)
        grabberView = findViewById(R.id.phrase_edit_grabber)
        accentView = findViewById(R.id.phrase_edit_accent)
        titleView = findViewById(R.id.phrase_edit_title)
        textLabel = findViewById(R.id.phrase_edit_label_text)
        codeLabel = findViewById(R.id.phrase_edit_label_code)
        weightLabel = findViewById(R.id.phrase_edit_label_weight)
        textInput = findViewById(R.id.phrase_edit_text)
        codeInput = findViewById(R.id.phrase_edit_code)
        weightInput = findViewById(R.id.phrase_edit_weight)
        cancelButton = findViewById(R.id.phrase_edit_cancel)
        okButton = findViewById(R.id.phrase_edit_ok)

        styleWindow()
        applyTheme()

        editIndex = intent.getIntExtra(EXTRA_INDEX, -1)
        titleView.text = if (editIndex >= 0) "修改短语" else "添加短语"
        intent.getStringExtra(EXTRA_TEXT)?.let { textInput.setText(it) }
        intent.getStringExtra(EXTRA_CODE)?.let { codeInput.setText(it) }
        intent.getIntExtra(EXTRA_WEIGHT, 0).takeIf { it != 0 }?.let { weightInput.setText(it.toString()) }
        if (textInput.text.isNullOrEmpty()) textInput.requestFocus() else codeInput.requestFocus()

        // 编码框是普通文本（不是密码框），但为了少按一次中/英，焦点一进编码就切英文、回内容切中文。
        // 现在这里是真实 EditText，ascii 模式下的字母会正常提交进输入框。
        textInput.setOnFocusChangeListener { _, hasFocus ->
            textInput.background = fieldDrawable(hasFocus)
            if (hasFocus) applyAsciiMode(false)
        }
        codeInput.setOnFocusChangeListener { _, hasFocus ->
            codeInput.background = fieldDrawable(hasFocus)
            if (hasFocus) applyAsciiMode(true)
        }
        weightInput.setOnFocusChangeListener { _, hasFocus ->
            weightInput.background = fieldDrawable(hasFocus)
        }
        // requestFocus 发生在监听器注册之前，首次焦点不会触发回调，这里补一次描边状态。
        listOf(textInput, codeInput, weightInput).forEach { it.background = fieldDrawable(it.hasFocus()) }

        cancelButton.setOnClickListener { finish() }
        okButton.setOnClickListener { save() }
    }

    // ------------------------------------------------------------ 外观

    /** 透明窗口 + 全屏暗背景，让卡片自己就是对话框。 */
    private fun styleWindow() {
        val w = window ?: return
        w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        w.setDimAmount(0.55f)
        val screenWidth = resources.displayMetrics.widthPixels
        w.setLayout(minOf((screenWidth * 0.90f).toInt(), dp(420)), ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    /** 按当前键盘主题取色；任何一步失败都退回内置暗色，不影响表单可用。 */
    private fun applyTheme() {
        fun color(key: String, fallback: Int): Int =
            runCatching { ColorManager.getColorOr(key, fallback) }.getOrDefault(fallback)

        val rawBack = color("back_color", cardBg)
        cardBg = when {
            Color.alpha(rawBack) == 255 -> rawBack
            else -> color("keyboard_back_color", cardBg).let {
                if (Color.alpha(it) == 255) it else 0xFF1F2321.toInt()
            }
        }
        val ink = color("key_text_color", textColor)
        textColor = ThemeContrast.readableOn(cardBg, ink)
        subColor = ThemeContrast.readableOn(cardBg, color("key_symbol_color", subColor), ThemeContrast.MIN_SUB)
        fieldBg = ThemeContrast.distinctFrom(cardBg, color("key_back_color", fieldBg), 1.12)

        // 描边：优先主题 key_border_color；若它和输入框底色几乎同色（有些主题把边框设成底色），
        // 用「次要文字色混进底色」得到的中间灰兜底。
        val themedBorder = color("key_border_color", 0)
        fieldBorder = if (themedBorder != 0 && ThemeContrast.ratio(themedBorder, fieldBg) >= 1.2) {
            themedBorder
        } else {
            blend(fieldBg, subColor, 0.45f)
        }

        // 主色三级回退，保证实心按钮不会「融」进卡片：
        // 1) 候选选中底色——catppuccin / Gboard 暗色这类主题这里就是饱和强调色；
        // 2) 候选选中文字色——cjn（选中底透明、选中字是红）、Gboard 亮色（底色太浅、文字是深藏青）；
        // 3) 按键高亮色，再不行用主题无关的竹绿兜底。
        val candidateBack = color("hilited_candidate_back_color", 0)
        val candidateText = color("hilited_candidate_text_color", 0)
        accent = when {
            candidateBack != 0 &&
                Color.alpha(candidateBack) == 255 &&
                ThemeContrast.ratio(candidateBack, cardBg) >= 1.35 -> candidateBack
            candidateText != 0 && ThemeContrast.ratio(candidateText, cardBg) >= 3.0 -> candidateText
            else -> ThemeContrast.distinctFrom(cardBg, color("hilited_key_back_color", 0xFF6FAE8F.toInt()), 1.5)
        }
        onAccent = ThemeContrast.readableOn(accent, color("hilited_candidate_text_color", textColor))

        // ---- 卡片
        cardView.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(18).toFloat()
            setColor(cardBg)
        }
        grabberView.background = GradientDrawable().apply {
            cornerRadius = dp(2).toFloat()
            setColor(withAlpha(accent, 0x88))
        }
        accentView.background = GradientDrawable().apply {
            cornerRadius = dp(2).toFloat()
            setColor(accent)
        }

        // ---- 文字
        titleView.setTextColor(textColor)
        listOf(textLabel, codeLabel, weightLabel).forEach { it.setTextColor(subColor) }

        // ---- 输入框
        val hintColor = blend(fieldBg, subColor, 0.55f)
        listOf(textInput, codeInput, weightInput).forEach { input ->
            input.setTextColor(textColor)
            input.setHintTextColor(hintColor)
            input.highlightColor = withAlpha(accent, 0x55)
            input.background = fieldDrawable(false)
        }

        // ---- 按钮：取消=描边，保存=主色实心
        cancelButton.backgroundTintList = null
        cancelButton.setTextColor(textColor)
        cancelButton.background = ripple(
            GradientDrawable().apply {
                cornerRadius = dp(19).toFloat()
                setColor(Color.TRANSPARENT)
                setStroke(dp(1), fieldBorder)
            },
            withAlpha(accent, 0x33),
        )

        okButton.backgroundTintList = null
        okButton.setTextColor(onAccent)
        okButton.background = ripple(
            GradientDrawable().apply {
                cornerRadius = dp(19).toFloat()
                setColor(accent)
            },
            withAlpha(onAccent, 0x33),
        )
    }

    private fun fieldDrawable(focused: Boolean): Drawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(10).toFloat()
            setColor(fieldBg)
            setStroke(dp(if (focused) 2 else 1), if (focused) accent else fieldBorder)
        }

    private fun ripple(content: Drawable, rippleColor: Int): Drawable =
        RippleDrawable(ColorStateList.valueOf(rippleColor), content, null)

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    /** 两种颜色按 [amount] 混合（[amount]=0 取 [a]，1 取 [b]）。 */
    @ColorInt
    private fun blend(
        @ColorInt a: Int,
        @ColorInt b: Int,
        amount: Float,
    ): Int {
        val f = amount.coerceIn(0f, 1f)
        fun mix(x: Int, y: Int) = (x + (y - x) * f).toInt().coerceIn(0, 255)
        return Color.rgb(
            mix(Color.red(a), Color.red(b)),
            mix(Color.green(a), Color.green(b)),
            mix(Color.blue(a), Color.blue(b)),
        )
    }

    @ColorInt
    private fun withAlpha(
        @ColorInt color: Int,
        alpha: Int,
    ): Int = Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))

    // ------------------------------------------------------------ 输入逻辑（未改）

    private fun applyAsciiMode(on: Boolean) {
        TrimeInputMethodService.current?.postRimeJob { setRuntimeOption("ascii_mode", on) }
    }

    private fun save() {
        val text = textInput.text.toString().trim()
        val code = codeInput.text.toString().trim()
        val weight = weightInput.text.toString().trim().toIntOrNull()?.coerceIn(0, 9999) ?: 0
        when {
            text.isEmpty() -> toast("内容不能为空")
            code.isEmpty() -> toast("编码不能为空")
            editIndex >= 0 -> {
                val ok = PhraseStore.updateAt(editIndex, PhraseEntry(text, code.lowercase(), weight))
                if (!ok) {
                    toast("这条已经不存在了")
                    return
                }
                toast("已保存：$text")
            }
            else -> {
                PhraseStore.add(text, code, weight)
                toast("已添加：$text")
            }
        }
        setResult(RESULT_OK, Intent().putExtra(EXTRA_SAVED_TEXT, text))
        finish()
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    companion object {
        const val EXTRA_INDEX = "index"
        const val EXTRA_TEXT = "text"
        const val EXTRA_CODE = "code"
        const val EXTRA_WEIGHT = "weight"
        const val EXTRA_SAVED_TEXT = "saved_text"

        /**
         * @param newTask 从输入法服务里直接拉起时必须为 true（服务不是 Activity 上下文）。
         *                从设置页拉起时 false，这样 ActivityResult 才能回传保存结果。
         */
        fun intent(
            context: Context,
            text: String? = null,
            code: String? = null,
            weight: Int = 0,
            index: Int = -1,
            newTask: Boolean = false,
        ) = Intent(context, PhraseEditActivity::class.java).apply {
            putExtra(EXTRA_TEXT, text)
            putExtra(EXTRA_CODE, code)
            putExtra(EXTRA_WEIGHT, weight)
            putExtra(EXTRA_INDEX, index)
            if (newTask) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}
