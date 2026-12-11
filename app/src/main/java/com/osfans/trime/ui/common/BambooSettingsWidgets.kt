/*
 * SPDX-FileCopyrightText: 2025 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.common

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceViewHolder
import com.osfans.trime.R
import com.osfans.trime.ui.main.settings.DialogSeekBarPreference
import com.osfans.trime.ui.main.settings.EditTextIntPreference

/**
 * 子页模板的三块积木：分类头、右对齐取值行、页尾恢复胶囊。
 *
 * 放在 ui.common 里，任何设置页都能直接用，不必继承苍竹那两个页的基类。
 */

/** 普通可点击行；禁用时整行降透明度，避免「看起来能点、点了没反应」。 */
class EnabledDimPreference(context: Context) : Preference(context) {
    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        holder.itemView.alpha = if (isEnabled) 1f else 0.4f
    }
}

/** 分类头：标题 + 灰色说明，样式见 `preference_bamboo_category.xml`。 */
class BambooCategoryPreference(context: Context) : PreferenceCategory(context) {
    private var subtitleText: CharSequence? = null

    fun setSubtitle(text: CharSequence?) {
        subtitleText = text
        notifyChanged()
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        holder.itemView.findViewById<TextView>(R.id.bamboo_cat_title)?.text = title
        val subtitleView = holder.itemView.findViewById<TextView>(R.id.bamboo_cat_subtitle)
        subtitleView?.text = subtitleText
        subtitleView?.isVisible = !subtitleText.isNullOrEmpty()
    }
}

/**
 * 取值行的统一绑定：标题、说明、右端取值、`›`、行尾恢复槽。
 *
 * 单独抽出来是因为 [`BambooValuePreference`]、[`BambooListPreference`]、
 * [`BambooEditTextPreference`]、[`BambooSeekBarPreference`] 共用同一套版式，
 * 颜色/可见性必须每次绑定都重设（AndroidX rebind 会把颜色刷回主题默认）。
 */
internal fun PreferenceViewHolder.bindBambooValueRow(
    titleText: CharSequence?,
    hintText: CharSequence?,
    valueText: CharSequence?,
    onRestore: (() -> Unit)?,
) {
    val tokens = SettingsTokensResolver.resolve(itemView.context)
    itemView.findViewById<TextView>(R.id.bamboo_value_title)?.apply {
        text = titleText
        setTextColor(tokens.textPrimary)
    }
    itemView.findViewById<TextView>(R.id.bamboo_value_hint)?.apply {
        text = hintText ?: ""
        setTextColor(tokens.textSecondary)
        isVisible = !hintText.isNullOrEmpty()
    }
    itemView.findViewById<TextView>(R.id.bamboo_value_text)?.apply {
        text = valueText ?: ""
        setTextColor(tokens.textSecondary)
        isVisible = !valueText.isNullOrEmpty()
    }
    itemView.findViewById<TextView>(R.id.bamboo_value_chevron)?.setTextColor(tokens.textSecondary)
    itemView.findViewById<ImageView>(R.id.bamboo_value_restore)?.apply {
        setColorFilter(tokens.textSecondary)
        alpha = 0.55f
        visibility = if (onRestore == null) View.INVISIBLE else View.VISIBLE
        setOnClickListener { onRestore?.invoke() }
    }
}

/** 标题 + 右侧取值 + `›` 的行。取值走单独的 TextView，长值省略不换行。 */
class BambooValuePreference(context: Context) : Preference(context) {
    var value: CharSequence? = null
    var hint: CharSequence? = null

    /** 单项恢复默认；为 null 时不显示行尾恢复按钮。 */
    var onRestore: (() -> Unit)? = null

    init {
        layoutResource = R.layout.preference_bamboo_value
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        holder.bindBambooValueRow(title, hint, value, onRestore)
    }
}

/** 列表项：取值显示当前条目的名字，点开仍是 AndroidX 自带的单选对话框。 */
open class BambooListPreference(context: Context) : ListPreference(context) {
    var onRestore: (() -> Unit)? = null

    init {
        layoutResource = R.layout.preference_bamboo_value
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        holder.bindBambooValueRow(title, null, entry, onRestore)
    }
}

/**
 * 文本项：版式与 [`BambooValuePreference`] 相同，点击行为由创建方接管
 * （设置页统一用 [BambooDialogs] 的深色输入框，不再弹系统白板对话框）。
 */
open class BambooEditTextPreference(context: Context) : EditTextPreference(context) {
    var onRestore: (() -> Unit)? = null

    init {
        layoutResource = R.layout.preference_bamboo_value
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        val text = summaryProvider?.provideSummary(this) ?: this.text.orEmpty()
        holder.bindBambooValueRow(title, null, text, onRestore)
    }

    /** 外部改过文本后刷新行显示（`notifyChanged` 是 protected，页面里调不到）。 */
    fun reload() {
        notifyChanged()
    }
}

/**
 * 数值项：沿用 [DialogSeekBarPreference] 的取整/单位逻辑（对话框本身已套
 * `Theme_DialogTheme`），只把行版式换成模板的取值行。
 */
open class BambooSeekBarPreference
    @JvmOverloads
    constructor(
        context: Context,
        attrs: AttributeSet? = null,
    ) : DialogSeekBarPreference(context, attrs) {
    var onRestore: (() -> Unit)? = null

    init {
        layoutResource = R.layout.preference_bamboo_value
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        val text = summaryProvider?.provideSummary(this) ?: ""
        holder.bindBambooValueRow(title, null, text, onRestore)
    }

    /** 写回偏好默认值并刷新行显示。 */
    fun restoreDefaultValue() {
        persistInt(default)
        notifyChanged()
    }
}

/** 整数文本项：沿用 [EditTextIntPreference] 的夹取与持久化，版式换成模板取值行。 */
open class BambooEditTextIntPreference(context: Context) : EditTextIntPreference(context) {
    var onRestore: (() -> Unit)? = null

    init {
        layoutResource = R.layout.preference_bamboo_value
    }

    /** 当前持久化的整数（对话框与行内显示共用）。 */
    val shownValue: Int get() = getPersistedInt(defaultValue)

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        holder.bindBambooValueRow(title, null, "$shownValue $unit".trim(), onRestore)
    }
}

/** 页尾「恢复本页默认」：描边胶囊按钮 + 一行灰色说明。 */
class BambooRestorePreference(context: Context) : Preference(context) {
    var caption: CharSequence? = null

    init {
        layoutResource = R.layout.preference_bamboo_restore
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        val tokens = SettingsTokensResolver.resolve(context)
        val density = context.resources.displayMetrics.density
        holder.itemView.findViewById<TextView>(R.id.bamboo_restore_button)?.apply {
            setTextColor(tokens.textSecondary)
            background =
                GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    setColor(Color.TRANSPARENT)
                    setStroke((1.1f * density).toInt(), tokens.divider)
                    cornerRadius = 999f * density
                }
        }
        holder.itemView.findViewById<TextView>(R.id.bamboo_restore_caption)?.apply {
            text = caption
            setTextColor(tokens.textSecondary)
        }
    }
}
