/*
 * SPDX-FileCopyrightText: 2026 BambooIME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main.settings

import com.osfans.trime.ui.common.BambooCategoryPreference

import android.app.Activity

import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceScreen
import androidx.preference.PreferenceViewHolder
import com.osfans.trime.R
import com.osfans.trime.actions.phrase.PhraseEntry
import com.osfans.trime.actions.phrase.PhrasePrefs
import com.osfans.trime.actions.phrase.PhraseStore
import com.osfans.trime.ui.common.BambooSwitch
import com.osfans.trime.ui.common.InterceptScrollView
import com.osfans.trime.ui.common.addDelegateRestoreAll
import com.osfans.trime.ui.common.PaddingPreferenceFragment
import com.osfans.trime.ui.main.PhraseEditActivity
import com.osfans.trime.ui.common.rebuildPreferencesKeepingScroll
import com.osfans.trime.util.addPreference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * 「自定义短语」设置页。
 *
 * 短语存在程序目录（filesDir/phrases/custom_phrase.tsv），与万象方案、用户目录无关；
 * 改完立即生效，不用部署方案、不用重启输入法。
 *
 * 「已添加 N 条」下面是固定高度的列表：最多显示 10 行，条目少时按实际行数收缩，
 * 条目多时在框内上下滚动，整页长度不再随短语数量增长。
 */
class PhraseSettingsFragment : PaddingPreferenceFragment() {
    private val phraseEditorLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                PhraseStore.reload()
                rebuildScreen()
                result.data?.getStringExtra(PhraseEditActivity.EXTRA_SAVED_TEXT)?.let { toast("已保存：$it") }
            }
        }

    private val pickImport =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@registerForActivityResult
            importFile(uri)
        }

    private val pickExport =
        registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
            if (uri == null) return@registerForActivityResult
            exportFile(uri)
        }

    override fun onCreatePreferences(
        savedInstanceState: Bundle?,
        rootKey: String?,
    ) {
        rebuildScreen()
    }

    private fun rebuildScreen() {
        rebuildPreferencesKeepingScroll { buildScreen() }
    }

    private fun buildScreen() {
        PhraseStore.reload()
        val entries = PhraseStore.entries()
        preferenceScreen =
            preferenceManager.createPreferenceScreen(requireContext()).apply {
                addCategory("开关", "关着的时候与原版完全一样，候选、按键都不受影响") {
                    addSwitch(
                        "启用自定义短语",
                        "输入编码后，命中的短语排在候选第一位；关掉立即恢复原样",
                        current = PhrasePrefs.enabled,
                        onRestore = {
                            PhrasePrefs.enabled = true
                            rebuildScreen()
                        },
                    ) {
                        PhrasePrefs.enabled = it
                    }
                }

                addCategory("添加", "内容<TAB>编码[<TAB>权重]，权重只影响同一编码下的先后") {
                    addRow("添加一条短语", "在弹窗里分别填内容、编码，权重可留空（默认 0）") {
                        showAddDialog()
                    }
                }

                addCategory(
                    "已添加 ${entries.size} 条",
                    "点任意一条可以修改或删除；编码重复时按权重从大到小排",
                ) {
                    addPreference(
                        PhraseListPreference(requireContext()).apply {
                            key = "phrase_list"
                            rowCount = entries.size
                            binder = { container -> bindRows(container, entries) }
                        },
                    )
                    // 内联框只露前 10 行，这里给一个整屏可滑动的入口，条目多时也不受手势影响
                    addPreference(
                        Preference(requireContext()).apply {
                            key = "phrase_manage"
                            title = "管理全部条目"
                            summary = "共 ${entries.size} 条 · 点开一个可滑动的列表，逐条修改或删除"
                            isIconSpaceReserved = false
                            setOnPreferenceClickListener {
                                showAllDialog()
                                true
                            }
                        },
                    )
                }

                addCategory("导入导出", "TSV 文本：内容<TAB>编码[<TAB>权重]，一行一条") {
                    addRow("导入…", "从文件选择器挑一个 TSV/TXT；与已有条目合并，同内容同编码保留较大权重") {
                        runCatching { pickImport.launch(arrayOf("text/*", "*/*")) }
                    }
                    addRow("导出…", "把全部短语写到一个文本文件，可备份或拿到电脑上编辑") {
                        runCatching {
                            pickExport.launch("custom_phrase_${System.currentTimeMillis()}.txt")
                        }
                    }
                    addRow("清除全部短语", "清空所有短语，不可恢复；建议先导出一份备份") {
                        confirmClearAll()
                    }
                    addRow("文件位置", PhraseStore.file().absolutePath)
                }

                addDelegateRestoreAll {
                    PhrasePrefs.enabled = true
                    rebuildScreen()
                }
            }
    }

    // ---- 动作 ----

    private fun showAddDialog() = launchPhraseEditor(null, -1)

    /** 修改复用同一个 Activity：带上原值和下标，保存时原地更新。 */
    private fun launchPhraseEditor(
        existing: PhraseEntry?,
        index: Int,
    ) {
        phraseEditorLauncher.launch(
            PhraseEditActivity.intent(
                requireContext(),
                text = existing?.text,
                code = existing?.code,
                weight = existing?.weight ?: 0,
                index = index,
            ),
        )
    }

    /** 点列表里的一条：修改 / 删除 / 取消。 */
    private fun showActions(
        index: Int,
        entry: PhraseEntry,
    ) {
        AlertDialog.Builder(requireContext())
            .setTitle(entry.text)
            .setMessage("编码 ${entry.code}" + if (entry.weight != 0) " · 权重 ${entry.weight}" else "")
            .setPositiveButton("修改") { _, _ -> launchPhraseEditor(entry, index) }
            .setNeutralButton("删除") { _, _ -> confirmDelete(index, entry) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** 全部条目：系统列表弹窗（自带滚动，不受设置页嵌套手势影响）。 */
    private fun showAllDialog() {
        val entries = PhraseStore.entries()
        if (entries.isEmpty()) {
            toast("还没有短语")
            return
        }
        val labels =
            entries.map { entry ->
                buildString {
                    append(entry.text)
                    append("　　")
                    append(entry.code)
                    if (entry.weight != 0) append(" · 权重 ").append(entry.weight)
                }
            }
        val adapter = ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, labels)
        var dialog: AlertDialog? = null
        dialog =
            AlertDialog.Builder(requireContext())
                .setTitle("全部短语（${entries.size} 条）")
                .setAdapter(adapter) { _, which ->
                    dialog?.dismiss()
                    showActions(which, entries[which])
                }
                .setNegativeButton(R.string.cancel, null)
                .create()
        dialog.show()
    }

    private fun confirmDelete(index: Int, entry: PhraseEntry) {
        AlertDialog.Builder(requireContext())
            .setTitle("删除短语")
            .setMessage("确定删除「${entry.text}」（${entry.code}）吗？")
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton("删除") { _, _ ->
                PhraseStore.removeAt(index)
                rebuildScreen()
            }
            .show()
    }

    /** 清空全部短语：先确认；清空只重写文件表头，不动开关/日志设置。 */
    private fun confirmClearAll() {
        val entries = PhraseStore.entries()
        if (entries.isEmpty()) {
            toast("还没有短语")
            return
        }
        val dialog =
            AlertDialog.Builder(requireContext())
                .setTitle("清除全部短语（${entries.size} 条）")
                .setMessage("建议先导出保存，清除后所有短语将无法寻回。")
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton("清除") { _, _ ->
                    PhraseStore.replaceAll(emptyList())
                    rebuildScreen()
                    toast("已清除 ${entries.size} 条短语")
                }
                .show()
        // 破坏性操作按钮用酒红色，浅色/深色主题各取一档保证对比度。
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(wineRed())
    }

    /** 酒红：浅色主题用深酒红，深色主题调亮一档，避免在暗底上看不清。 */
    private fun wineRed(): Int =
        if ((resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        ) {
            0xFFD46A7E.toInt()
        } else {
            0xFF8C1C30.toInt()
        }

    private fun importFile(uri: Uri) {
        val ctx = requireContext()
        lifecycleScope.launch {
            val result =
                withContext(Dispatchers.IO) {
                    runCatching {
                        val text =
                            ctx.contentResolver.openInputStream(uri)?.use {
                                it.bufferedReader(Charsets.UTF_8).readText()
                            } ?: return@runCatching null
                        PhraseStore.merge(PhraseStore.parse(text))
                    }
                }
            if (!isAdded) return@launch
            result
                .onSuccess { pair ->
                    if (pair == null) {
                        toast("读取不到文件内容")
                    } else {
                        Toast.makeText(
                            ctx,
                            "导入完成：新增 ${pair.first} 条，更新 ${pair.second} 条",
                            Toast.LENGTH_SHORT,
                        ).show()
                        rebuildScreen()
                    }
                }.onFailure {
                    Timber.w(it, "phrase: import failed")
                    toast("导入失败：${it.message ?: it.javaClass.simpleName}")
                }
        }
    }

    private fun exportFile(uri: Uri) {
        val ctx = requireContext()
        lifecycleScope.launch {
            // 必须保留 Result 区分成功/失败：早先用 getOrElse 把两者压成一个值，
            // 成功时 use{} 返回的是 Unit（非 null），被误判成「导出失败：kotlin.Unit」。
            val result =
                withContext(Dispatchers.IO) {
                    runCatching {
                        val count = PhraseStore.entries().size
                        val out =
                            ctx.contentResolver.openOutputStream(uri)
                                ?: error("系统没有给出写入流")
                        out.use { it.write(PhraseStore.exportText().toByteArray(Charsets.UTF_8)) }
                        count
                    }
                }
            if (!isAdded) return@launch
            result
                .onSuccess { count -> toast("已导出 $count 条短语") }
                .onFailure {
                    Timber.w(it, "phrase: export failed")
                    toast("导出失败：${it.message ?: it.javaClass.simpleName}")
                }
        }
    }

    private fun toast(message: String) {
        Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show()
    }

    // ---- 短语列表（固定高度、框内滚动、紧凑行） ----

    private fun bindRows(container: LinearLayout, entries: List<PhraseEntry>) {
        container.removeAllViews()
        val density = resources.displayMetrics.density
        val rowHeight = (ROW_HEIGHT_DP * density).toInt()
        if (entries.isEmpty()) {
            container.addView(
                TextView(requireContext()).apply {
                    text = "还没有短语，点上面「添加一条短语」开始"
                    textSize = 12f
                    setTextColor(themeColor(android.R.attr.textColorSecondary))
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams =
                        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, rowHeight)
                },
            )
            return
        }
        entries.forEachIndexed { index, entry ->
            container.addView(buildRow(entry, index, density, rowHeight))
        }
    }

    private fun buildRow(
        entry: PhraseEntry,
        index: Int,
        density: Float,
        rowHeight: Int,
    ): LinearLayout {
        val ctx = requireContext()
        val row =
            LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, rowHeight)
                themeBackground(android.R.attr.selectableItemBackground)?.let { background = it }
                isClickable = true
                isFocusable = true
                setOnClickListener { showActions(index, entry) }
            }
        row.addView(
            TextView(ctx).apply {
                text = entry.text
                textSize = 13f
                setTextColor(themeColor(android.R.attr.textColorPrimary))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams =
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            },
        )
        row.addView(
            TextView(ctx).apply {
                text =
                    buildString {
                        append("编码 ").append(entry.code)
                        if (entry.weight != 0) append(" · 权重 ").append(entry.weight)
                    }
                textSize = 11f
                setTextColor(themeColor(android.R.attr.textColorSecondary))
                maxLines = 1
                layoutParams =
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { marginStart = (8 * density).toInt() }
            },
        )
        return row
    }

    private fun themeColor(attr: Int): Int {
        val out = TypedValue()
        return if (requireContext().theme.resolveAttribute(attr, out, true)) out.data else 0xFF000000.toInt()
    }

    private fun themeBackground(attr: Int): Drawable? {
        val out = TypedValue()
        return if (requireContext().theme.resolveAttribute(attr, out, true) && out.resourceId != 0) {
            ContextCompat.getDrawable(requireContext(), out.resourceId)
        } else {
            null
        }
    }

    /** 固定高度可滚动的短语列表：最多 10 行，不足 10 行按实际行数收缩。 */
    private class PhraseListPreference(context: Context) : Preference(context) {
        var rowCount: Int = 0
        var binder: ((LinearLayout) -> Unit)? = null

        init {
            layoutResource = R.layout.preference_phrase_list
            isPersistent = false
            isIconSpaceReserved = false
            isSelectable = false
        }

        override fun onBindViewHolder(holder: PreferenceViewHolder) {
            super.onBindViewHolder(holder)
            val scroll =
                holder.itemView.findViewById<InterceptScrollView>(R.id.phrase_list_scroll) ?: return
            val container = holder.itemView.findViewById<LinearLayout>(R.id.phrase_list_container) ?: return
            val density = context.resources.displayMetrics.density
            val visibleRows = rowCount.coerceIn(1, 10)
            scroll.layoutParams =
                scroll.layoutParams.apply {
                    height = (visibleRows * ROW_HEIGHT_DP * density).toInt()
                }
            binder?.invoke(container)
        }
    }

    // ---- 通用小控件（与其它设置页保持一致） ----

    private fun PreferenceScreen.addCategory(
        title: String,
        subtitle: String?,
        block: PreferenceCategory.() -> Unit,
    ) {
        val category =
            BambooCategoryPreference(requireContext()).apply {
                layoutResource = R.layout.preference_bamboo_category
                isIconSpaceReserved = false
                isPersistent = false
                key = title
                setTitle(title)
                if (subtitle != null) setSubtitle(subtitle)
            }
        addPreference(category)
        category.block()
    }

    private fun PreferenceScreen.addRow(
        title: String,
        subtitle: String,
        onClick: (() -> Unit)? = null,
    ) {
        addPreference(
            Preference(requireContext()).apply {
                key = "row_$title"
                this.title = title
                summary = subtitle
                isIconSpaceReserved = true
                isPersistent = false
                if (onClick != null) {
                    setOnPreferenceClickListener {
                        onClick()
                        true
                    }
                }
            },
        )
    }

    private fun PreferenceScreen.addSwitch(
        title: String,
        subtitle: String,
        current: Boolean,
        onRestore: (() -> Unit)? = null,
        onChange: (Boolean) -> Unit,
    ) {
        addPreference(
            BambooSwitch(requireContext()).apply {
                key = "sw_$title"
                this.title = title
                summary = subtitle
                isChecked = current
                isPersistent = false
                this.onRestore = onRestore
                setOnPreferenceChangeListener { _, value ->
                    onChange(value as Boolean)
                    true
                }
            },
        )
    }

    private companion object {
        /** 列表行高：13sp 文字行（约 18sp）之上留一点空隙，10 行 = 300dp。 */
        const val ROW_HEIGHT_DP = 30
    }
}
