/*
 * SPDX-FileCopyrightText: 2025 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.common

import androidx.preference.Preference
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceScreen
import com.osfans.trime.R
import com.osfans.trime.ui.main.settings.ValueSliderPreference

/**
 * 用一个平铺的 delegate 页拼出「分类头 + 取值行」的模板页。
 *
 * delegate 页的行是按 key 注册的普通 Preference；这里只负责重排与分组，
 * 行本身的版式、恢复按钮由 PreferenceDelegateUi 创建时挂好，两项互不干扰。
 */
data class DelegateSection(
    /** 分类标题，直接写中文，与 BambooActionBaseFragment 的分类头保持一致。 */
    val title: String,
    val subtitle: String? = null,
    val keys: List<String>,
)

/**
 * 按 [sections] 重排当前屏幕：每段插一个 [BambooCategoryPreference]，
 * 段内按 [DelegateSection.keys] 的顺序搬运已注册的行。
 *
 * 未被任何段收走的行按原顺序补在末尾，保证新增 key 不会因为漏配分组而消失。
 */
internal fun PreferenceScreen.applyDelegateSections(sections: List<DelegateSection>) {
    val existing = (0 until preferenceCount).map { getPreference(it) }
    if (existing.isEmpty()) return
    removeAll()
    val used = mutableSetOf<String>()
    sections.forEachIndexed { index, section ->
        val category =
            BambooCategoryPreference(context).apply {
                key = "section_$index"
                layoutResource = R.layout.preference_bamboo_category
                isPersistent = false
                isIconSpaceReserved = false
                setTitle(section.title)
                setSubtitle(section.subtitle)
            }
        addPreference(category)
        section.keys.forEach { key ->
            existing.firstOrNull { it.key == key }?.let {
                category.addPreference(it)
                used += key
            }
        }
    }
    existing.filter { it.key?.let { k -> k !in used } ?: true }.forEach(::addPreference)
}

/**
 * 页尾「恢复本页默认」：收集本页所有带 `onRestore` 的行，二次确认后一起写回。
 *
 * 必须在 [applyDelegateSections] 之后再调用，这样收集到的是最终出现的行。
 */
internal fun PreferenceScreen.addDelegateRestoreAll(extra: (() -> Unit)? = null) {
    val actions = mutableListOf<() -> Unit>()
    fun Preference.collectRestore() {
        when (this) {
            is BambooSwitch -> onRestore?.let(actions::add)
            is BambooClick -> onRestore?.let(actions::add)
            is BambooValuePreference -> onRestore?.let(actions::add)
            is BambooListPreference -> onRestore?.let(actions::add)
            is BambooEditTextPreference -> onRestore?.let(actions::add)
            is BambooEditTextIntPreference -> onRestore?.let(actions::add)
            is BambooSeekBarPreference -> onRestore?.let(actions::add)
            is ValueSliderPreference -> onRestore?.let(actions::add)
            else -> Unit
        }
        if (this is PreferenceGroup) {
            for (i in 0 until preferenceCount) {
                getPreference(i)?.collectRestore()
            }
        }
    }
    this.collectRestore()
    if (actions.isEmpty() && extra == null) return
    addPreference(
        BambooRestorePreference(context).apply {
            key = "bamboo_restore_page_defaults"
            isPersistent = false
            isIconSpaceReserved = false
            caption = context.getString(R.string.settings_restore_page_caption)
            setOnPreferenceClickListener {
                BambooDialogs.confirm(
                    context,
                    context.getString(R.string.settings_restore_page_confirm_title),
                    context.getString(R.string.settings_restore_page_confirm_message),
                ) {
                    actions.forEach { runCatching { it() } }
                    extra?.invoke()
                }
                true
            }
        },
    )
}
