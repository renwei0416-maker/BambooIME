/*
 * SPDX-FileCopyrightText: 2015 - 2024 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.osfans.trime.data.prefs

import android.content.Context
import androidx.annotation.StringRes
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import com.osfans.trime.R
import com.osfans.trime.ui.common.BambooDialogs
import com.osfans.trime.ui.common.BambooEditTextIntPreference
import com.osfans.trime.ui.common.BambooEditTextPreference
import com.osfans.trime.ui.common.BambooField
import com.osfans.trime.ui.common.BambooListPreference
import com.osfans.trime.ui.common.BambooSeekBarPreference
import com.osfans.trime.ui.common.BambooSwitch
import com.osfans.trime.ui.main.settings.DialogSeekBarPreference
import android.widget.EditText as AndroidEditText

abstract class PreferenceDelegateUi<T : Preference>(
    val key: String,
    private val enableUiOn: (() -> Boolean)? = null,
) {
    abstract fun createUi(context: Context): T

    fun isEnabled() = enableUiOn?.invoke() ?: true

    class StringLike(
        @StringRes
        val title: Int,
        key: String,
        val defaultValue: String,
        @StringRes
        val summary: Int? = null,
        enableUiOn: (() -> Boolean)? = null,
    ) : PreferenceDelegateUi<Preference>(key, enableUiOn) {
        override fun createUi(context: Context) = Preference(context).apply {
            key = this@StringLike.key
            isIconSpaceReserved = false
            isSingleLineTitle = false
            setDefaultValue(defaultValue)
            if (this@StringLike.summary != null) {
                setSummary(this@StringLike.summary)
            }
            setTitle(this@StringLike.title)
        }
    }

    class Switch(
        @StringRes
        val title: Int,
        key: String,
        val defaultValue: Boolean,
        @StringRes
        val summary: Int? = null,
        enableUiOn: (() -> Boolean)? = null,
    ) : PreferenceDelegateUi<BambooSwitch>(key, enableUiOn) {
        override fun createUi(context: Context) = BambooSwitch(context).apply {
            key = this@Switch.key
            isIconSpaceReserved = false
            isSingleLineTitle = false
            setDefaultValue(defaultValue)
            if (this@Switch.summary != null) {
                setSummary(this@Switch.summary)
            }
            setTitle(this@Switch.title)
            onRestore = { isChecked = defaultValue }
        }
    }

    class StringList<T : Any>(
        @StringRes
        val title: Int,
        key: String,
        val defaultValue: T,
        val serializer: PreferenceDelegate.Serializer<T>,
        val entryValues: List<T>,
        @StringRes
        val entryLabels: List<Int>,
        enableUiOn: (() -> Boolean)? = null,
    ) : PreferenceDelegateUi<BambooListPreference>(key, enableUiOn) {
        override fun createUi(context: Context) = BambooListPreference(context).apply {
            key = this@StringList.key
            isIconSpaceReserved = false
            isSingleLineTitle = false
            entryValues = this@StringList.entryValues.map { serializer.serialize(it) }.toTypedArray()
            setDefaultValue(serializer.serialize(defaultValue))
            setTitle(this@StringList.title)
            entries = this@StringList.entryLabels.map { context.getString(it) }.toTypedArray()
            setDialogTitle(this@StringList.title)
            onRestore = { value = serializer.serialize(defaultValue) }
        }
    }

    class UniversalStringList<T : Any>(
        @StringRes
        val title: Int,
        key: String,
        val defaultValue: T,
        val entryValues: (() -> List<String>),
        val entryLabels: ((Context) -> List<CharSequence>),
        enableUiOn: (() -> Boolean)? = null,
    ) : PreferenceDelegateUi<BambooListPreference>(key, enableUiOn) {
        override fun createUi(context: Context) = BambooListPreference(context).apply {
            key = this@UniversalStringList.key
            isIconSpaceReserved = false
            isSingleLineTitle = false
            entryValues = this@UniversalStringList.entryValues().toTypedArray()
            setDefaultValue(defaultValue.toString())
            setTitle(this@UniversalStringList.title)
            entries = this@UniversalStringList.entryLabels(context).toTypedArray()
            setDialogTitle(this@UniversalStringList.title)
            onRestore = { value = defaultValue.toString() }
        }
    }

    class EditText(
        @StringRes
        val title: Int,
        key: String,
        val defaultValue: String,
        @StringRes
        val message: Int? = null,
        enableUiOn: (() -> Boolean)? = null,
        val onBindEditText: ((AndroidEditText) -> Unit)? = null,
        @StringRes
        val summaryCountFormat: Int? = null,
        val password: Boolean = false,
    ) : PreferenceDelegateUi<BambooEditTextPreference>(key, enableUiOn) {
        override fun createUi(context: Context) = BambooEditTextPreference(context).apply {
            key = this@EditText.key
            isIconSpaceReserved = false
            isSingleLineTitle = false
            summaryProvider = if (this@EditText.password) {
                Preference.SummaryProvider<EditTextPreference> { pref ->
                    val text = pref.sharedPreferences?.getString(pref.key, "") ?: ""
                    if (text.isEmpty()) {
                        context.getString(R.string.disable)
                    } else {
                        "••••••••"
                    }
                }
            } else if (this@EditText.summaryCountFormat != null) {
                Preference.SummaryProvider<EditTextPreference> { pref ->
                    val text = pref.sharedPreferences?.getString(pref.key, "") ?: ""
                    val count = text.lines().count { it.isNotBlank() }
                    if (count == 0) {
                        context.getString(R.string.disable)
                    } else {
                        context.getString(this@EditText.summaryCountFormat, count)
                    }
                }
            } else {
                EditTextPreference.SimpleSummaryProvider.getInstance()
            }
            setDefaultValue(this@EditText.defaultValue)
            setTitle(this@EditText.title)
            onRestore = { text = defaultValue }
            setOnPreferenceClickListener {
                val multiline = this@EditText.summaryCountFormat != null
                BambooDialogs.editor(
                    context,
                    context.getString(this@EditText.title),
                    listOf(
                        BambooField(
                            label = "",
                            initial = text.orEmpty(),
                            hint = this@EditText.message?.let(context::getString),
                            numeric = false,
                            password = this@EditText.password,
                            multiline = multiline,
                        ),
                    ),
                    { values -> text = values.firstOrNull().orEmpty() },
                    null,
                    null,
                )
                true
            }
        }
    }

    class EditTextInt(
        @StringRes
        val title: Int,
        key: String,
        val defaultValue: Int,
        val min: Int,
        val max: Int,
        val unit: String = "",
        enableUiOn: (() -> Boolean)? = null,
    ) : PreferenceDelegateUi<BambooEditTextIntPreference>(key, enableUiOn) {
        override fun createUi(context: Context) = BambooEditTextIntPreference(context).apply {
            key = this@EditTextInt.key
            isIconSpaceReserved = false
            isSingleLineTitle = false
            setDefaultValue(this@EditTextInt.defaultValue)
            setTitle(this@EditTextInt.title)
            min = this@EditTextInt.min
            max = this@EditTextInt.max
            unit = this@EditTextInt.unit
            onRestore = { setText(this@EditTextInt.defaultValue.toString()) }
            setOnPreferenceClickListener {
                val current = shownValue.toString()
                val rangeHint = "范围 ${this@EditTextInt.min} – ${this@EditTextInt.max}".trim()
                BambooDialogs.input(
                    context,
                    context.getString(this@EditTextInt.title),
                    current,
                    rangeHint,
                    numeric = true,
                ) { value -> setText(value) }
                true
            }
        }
    }

    class SeekBarInt(
        @StringRes
        val title: Int,
        key: String,
        val defaultValue: Int,
        val min: Int,
        val max: Int,
        val unit: String = "",
        val step: Int = 1,
        @StringRes
        val defaultLabel: Int? = null,
        val useMinAsDefault: Boolean = false,
        enableUiOn: (() -> Boolean)? = null,
    ) : PreferenceDelegateUi<BambooSeekBarPreference>(key, enableUiOn) {
        override fun createUi(context: Context) = BambooSeekBarPreference(context).apply {
            key = this@SeekBarInt.key
            isIconSpaceReserved = false
            isSingleLineTitle = false
            summaryProvider = DialogSeekBarPreference.SimpleSummaryProvider
            this@SeekBarInt.defaultLabel?.let { systemDefaultText = context.getString(it) }
            setDefaultValue(this@SeekBarInt.defaultValue)
            setTitle(this@SeekBarInt.title)
            min = this@SeekBarInt.min
            max = this@SeekBarInt.max
            unit = this@SeekBarInt.unit
            step = this@SeekBarInt.step
            useMinAsDefault = this@SeekBarInt.useMinAsDefault
            onRestore = { restoreDefaultValue() }
        }
    }
}
