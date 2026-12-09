/*
 * SPDX-FileCopyrightText: 2025 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main.settings

import android.content.Context
import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceScreen
import androidx.preference.PreferenceViewHolder
import com.osfans.trime.R
import com.osfans.trime.actions.bamboo.AiMode
import com.osfans.trime.actions.bamboo.BambooPrefs
import com.osfans.trime.ui.common.BambooCategoryPreference
import com.osfans.trime.ui.common.BambooClick
import com.osfans.trime.ui.common.BambooRestorePreference
import com.osfans.trime.ui.common.BambooSwitch
import com.osfans.trime.ui.common.BambooDialogs
import com.osfans.trime.ui.common.BambooField
import com.osfans.trime.ui.common.BambooValuePreference
import com.osfans.trime.ui.common.PaddingPreferenceFragment
import com.osfans.trime.ui.common.rebuildPreferencesKeepingScroll
import com.osfans.trime.util.addPreference

/**
 * 苍竹扩展设置页的公共基类：「回退」页与「AI 助手」页共用。
 *
 * 刻意不用 PreferenceFragmentCompat 的自动持久化——这些配置存在独立的
 * SharedPreferences（[BambooPrefs]）里，改完立即生效，不需要部署方案。
 */
abstract class BambooActionBaseFragment : PaddingPreferenceFragment() {
    /** 分类头：标题 + 灰色说明。 */
    protected fun PreferenceScreen.addBambooCategory(
        title: String,
        subtitle: String,
        block: PreferenceGroup.() -> Unit,
    ) {
        val header =
            BambooCategoryPreference(context).apply {
                layoutResource = R.layout.preference_bamboo_category
                isIconSpaceReserved = false
                isPersistent = false
                setTitle(title)
                setSubtitle(subtitle)
            }
        addPreference(header)
        header.block()
    }

    protected fun PreferenceGroup.addSwitch(
        title: String,
        summary: String,
        checked: Boolean,
        onChange: (Boolean) -> Unit,
    ): BambooSwitch {
        val pref =
            BambooSwitch(context).apply {
                this.title = title
                this.summary = summary
                isChecked = checked
                isIconSpaceReserved = false
                isPersistent = false
                setOnPreferenceChangeListener { _, newValue ->
                    onChange(newValue as Boolean)
                    true
                }
            }
        addPreference(pref)
        return pref
    }

    /**
     * 页尾的「恢复本页默认」：一枚描边胶囊 + 一行说明。
     *
     * 放在页面最后调用；不再在页首占一行文字，也不再每行挂放大的 `↺`。
     */
    protected fun PreferenceScreen.addRestoreAll(
        actions: Collection<() -> Unit>,
        summary: String,
    ) {
        addPreference(
            BambooRestorePreference(context).apply {
                caption = summary
                isIconSpaceReserved = false
                isPersistent = false
                setOnPreferenceClickListener {
                    BambooDialogs.confirm(context, "恢复本页默认", summary) {
                        actions.forEach { runCatching { it() } }
                        onRestoreExtra()
                        rebuild()
                    }
                    true
                }
            },
        )
    }

    protected fun PreferenceScreen.addRestoreAll(
        plan: Map<String, Pair<String, () -> Unit>>,
        summary: String,
    ) {
        addPreference(
            BambooRestorePreference(context).apply {
                caption = summary
                isIconSpaceReserved = false
                isPersistent = false
                setOnPreferenceClickListener {
                    BambooDialogs.confirm(context, "恢复本页默认", summary) {
                        plan.values.forEach { runCatching { it.second() } }
                        onRestoreExtra()
                        rebuild()
                    }
                    true
                }
            },
        )
    }

    /** 标题 + 右侧当前取值 + `›` 的行：取值直接显示在行内，不再挤进 summary。 */
    protected fun PreferenceGroup.addValue(
        title: String,
        value: String,
        hint: String? = null,
        visible: Boolean = true,
        onClick: () -> Unit,
    ): BambooValuePreference {
        val pref =
            BambooValuePreference(context).apply {
                this.title = title
                this.value = value
                this.hint = hint
                isVisible = visible
                isIconSpaceReserved = false
                isPersistent = false
                setOnPreferenceClickListener {
                    onClick()
                    true
                }
            }
        addPreference(pref)
        return pref
    }

    /** 恢复默认时的额外动作（例如把提示词也恢复）。 */
    protected open fun onRestoreExtra() = Unit

    /**
     * 把 [plan] 里的恢复动作挂到每一项**自己的行尾按钮**上。
     *
     * 不做插行：恢复按钮由 [BambooClick] / [BambooSwitch] 在 `onBindViewHolder` 里画在
     * 标题行最右侧（见 `ui/common/PrefRestore.kt`），所以这里只按标题把 lambda 塞进去。
     * 这样设置项再多，行数也不会翻倍。
     */
    protected fun PreferenceScreen.attachRestores(plan: Map<String, Pair<String, () -> Unit>>) {
        fun walk(group: PreferenceGroup) {
            for (i in 0 until group.preferenceCount) {
                val pref = group.getPreference(i)
                if (pref is PreferenceCategory) {
                    walk(pref)
                    continue
                }
                val entry = plan[pref.title?.toString().orEmpty()] ?: continue
                val action = {
                    runCatching { entry.second() }
                    rebuild()
                }
                when (pref) {
                    is BambooClick -> pref.onRestore = action
                    is BambooSwitch -> pref.onRestore = action
                    is BambooValuePreference -> pref.onRestore = action
                    is ValueSliderPreference -> pref.onRestore = action
                    else -> {}
                }
            }
        }

        walk(this)
    }

    protected open fun rebuild() {
        // 保持滚动位置：改一项/恢复默认后直接滚回顶部很难受
        rebuildPreferencesKeepingScroll {
            preferenceScreen.removeAll()
            onCreatePreferences(null, null)
        }
    }

    protected fun editText(
        title: String,
        initial: String,
        hint: String? = null,
        numeric: Boolean = false,
        password: Boolean = false,
        onOk: (String) -> Unit,
    ) {
        BambooDialogs.input(requireContext(), title, initial, hint, numeric, password) { onOk(it) }
    }

    protected fun editMode(
        mode: AiMode,
        isNew: Boolean = false,
    ) {
        BambooDialogs.editor(
            requireContext(),
            if (isNew) "新增 AI 模式" else "编辑 ${mode.name}",
            listOf(
                BambooField("快捷码", mode.code, "例如 rs;"),
                BambooField("模式提示", mode.name, "例如 英文翻译"),
                BambooField("提示词", mode.prompt, "发送给 AI 的指令", multiline = true),
            ),
            onOk = { values ->
                val code = values[0]
                val name = values[1].ifEmpty { code }
                val prompt = values[2]
                if (code.length < 2 || prompt.isEmpty()) {
                    Toast.makeText(requireContext(), "快捷码与提示词都不能为空", Toast.LENGTH_SHORT).show()
                } else {
                    val list = BambooPrefs.aiModes.toMutableList()
                    val idx = list.indexOfFirst { it.code == mode.code && it.key == mode.key }
                    val updated = AiMode(code, name, prompt, mode.key)
                    if (idx >= 0) list[idx] = updated else list.add(updated)
                    BambooPrefs.aiModes = list
                }
                rebuild()
            },
            neutral = "删除",
            onNeutral = {
                BambooPrefs.aiModes =
                    BambooPrefs.aiModes.filterNot { it.code == mode.code && it.key == mode.key }
                rebuild()
            },
        )
    }

    protected fun labelView(text: String): TextView =
        TextView(requireContext()).apply {
            this.text = text
            setPadding(0, (10 * resources.displayMetrics.density).toInt(), 0, 2)
        }
}
