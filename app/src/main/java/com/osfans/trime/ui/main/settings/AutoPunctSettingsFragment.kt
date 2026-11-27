/*
 * SPDX-FileCopyrightText: 2026 BambooIME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main.settings

import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceScreen
import com.osfans.trime.R
import com.osfans.trime.actions.autopunct.AutoPunctPrefs
import com.osfans.trime.infer.PunctModelActions
import com.osfans.trime.ui.common.BambooSwitch
import com.osfans.trime.ui.common.PaddingPreferenceFragment
import com.osfans.trime.ui.common.buildDialog
import com.osfans.trime.ui.common.rebuildPreferencesKeepingScroll
import com.osfans.trime.util.addPreference
import com.osfans.trime.util.navigateWithAnim
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 「自动标点」设置页。
 *
 * 入口在「输入增强」。配置存在独立的 SharedPreferences（[AutoPunctPrefs]）里，
 * 改完立即生效，不用部署方案、不用重启输入法。
 *
 * 标点模型和「语音输入」页用的是同一份（同一个目录、同一套下载/导入/删除），
 * 任一处装上，另一处立刻显示「已安装」。
 */
class AutoPunctSettingsFragment : PaddingPreferenceFragment() {
    private val mainHandler = Handler(Looper.getMainLooper())

    /** 模型状态行，下载时要能就地刷新摘要。 */
    private var modelPref: Preference? = null

    /** 正在下载，避免重复点。 */
    private var busy = false

    private val importLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) importModel(uri)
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
        val resetters = mutableListOf<() -> Unit>()
        preferenceScreen =
            preferenceManager.createPreferenceScreen(requireContext()).apply {
                addRestoreAll(resetters)

                addCategory("自动标点", "每写完一句，把这一段交给标点模型补标点；改完立即生效") {
                    addSwitch(
                        "自动标点",
                        "开＝输入法每上屏一次就检查是否结束了一句，结束了就把这一段整段重写；" +
                            "关＝完全不介入，标点全按你打的来",
                        default = false,
                        current = AutoPunctPrefs.enabled,
                        resetters = resetters,
                    ) {
                        AutoPunctPrefs.enabled = it
                        if (it && !PunctModelActions.isInstalled(requireContext())) promptDownloadModel()
                    }
                    addEnders()
                    addFallbackSlider(resetters)
                    addModelRows()
                }

                addCategory("说明", "什么情况下不处理") {
                    addRow(
                        "只改刚打完的这一段",
                        "从光标往前找到最后一个句末标点，只重写它到光标之间的这段；更早的文字一个字都不动",
                    )
                    addRow(
                        "英文段落跳过",
                        "这一段里汉字不到一半（纯英文、纯数字）就整段跳过，不送模型",
                    )
                    addRow(
                        "模型没装也能开开关",
                        "开着但模型没装时不会做任何事，也不报错；装上模型后从下一次上屏开始生效",
                    )
                    addRow(
                        "App 不允许改写时自动跳过",
                        "少数输入框读得到但改不了，遇到就放弃，绝不会删掉你已经打出来的字",
                    )
                    addRow(
                        "回退键照常",
                        "改完的这一段仍然算「一次上屏」，回退一次删掉整段（含补上的标点）",
                    )
                }
            }
    }

    // ═══════════════════════════════════════════════════════════
    // 断句符号
    // ═══════════════════════════════════════════════════════════

    /** 用户能选的断句符号；`\n` 在界面上显示成「换行」。 */
    private val enderCandidates =
        listOf("。", "？", "！", "?", "!", "…", "～", "；", "：", ",", "、", "\n")

    private fun labelOf(ender: String): String = if (ender == "\n") "换行" else ender

    private fun PreferenceScreen.addEnders() {
        val pref =
            Preference(requireContext()).apply {
                key = "autopunct_enders"
                title = "断句符号"
                summary = endersSummary()
                isIconSpaceReserved = true
                isPersistent = false
                setOnPreferenceClickListener {
                    showEndersDialog(this)
                    true
                }
            }
        addPreference(pref)
    }

    private fun endersSummary(): String {
        val current = AutoPunctPrefs.enders
        val shown = enderCandidates.filter { it in current }.map(::labelOf)
        if (shown.isEmpty()) return "一个都没选（等同于关闭）"
        return shown.joinToString(" ")
    }

    private fun showEndersDialog(pref: Preference) {
        val current = AutoPunctPrefs.enders
        val checked = BooleanArray(enderCandidates.size) { enderCandidates[it] in current }
        val labels = enderCandidates.map(::labelOf).toTypedArray()
        requireContext()
            .buildDialog()
            .setTitle("断句符号")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                checked[which] = isChecked
            }.setNegativeButton(R.string.cancel, null)
            .setPositiveButton("确定") { _, _ ->
                val picked = enderCandidates.filterIndexed { index, _ -> checked[index] }.toSet()
                AutoPunctPrefs.enders = picked
                pref.summary = endersSummary()
            }.show()
    }

    // ═══════════════════════════════════════════════════════════
    // 标点模型（与「语音输入」页共用同一份）
    // ═══════════════════════════════════════════════════════════

    private fun PreferenceScreen.addModelRows() {
        val status =
            Preference(requireContext()).apply {
                key = "autopunct_model_status"
                title = "标点模型"
                summary = PunctModelActions.summary(requireContext())
                isIconSpaceReserved = true
                isPersistent = false
                setOnPreferenceClickListener {
                    downloadModel()
                    true
                }
            }
        modelPref = status
        addPreference(status)

        addPreference(
            Preference(requireContext()).apply {
                key = "autopunct_model_import"
                title = "从文件导入"
                summary = "用系统的文件选择器挑一个 .zip（离线安装用）"
                isIconSpaceReserved = true
                isPersistent = false
                setOnPreferenceClickListener {
                    importLauncher.launch(importMimeTypes)
                    true
                }
            },
        )

        addPreference(
            Preference(requireContext()).apply {
                key = "autopunct_model_delete"
                title = "删除标点模型"
                summary = "删掉后「语音输入」页也一起变成未安装（同一个文件）"
                isIconSpaceReserved = true
                isPersistent = false
                setOnPreferenceClickListener {
                    confirmDeleteModel()
                    true
                }
            },
        )
    }

    private val importMimeTypes =
        arrayOf(
            "application/zip",
            "application/octet-stream",
            "application/x-zip-compressed",
            "*/*",
        )

    private fun promptDownloadModel() {
        requireContext()
            .buildDialog()
            .setTitle("还没装标点模型")
            .setMessage(
                "「自动标点」需要标点模型（约 72 MB）。\n\n" +
                    "它和「语音输入」页用的是同一份：在哪里下载都行，装一次两边都认。",
            ).setNegativeButton(R.string.cancel, null)
            .setNeutralButton("去语音输入页") { _, _ ->
                findNavController().navigateWithAnim(
                    com.osfans.trime.ui.main.NavigationRoute.VoiceInput,
                )
            }.setPositiveButton("去下载") { _, _ -> downloadModel() }
            .show()
    }

    private fun downloadModel() {
        if (busy) {
            toastText("正在处理，请稍候")
            return
        }
        if (PunctModelActions.isInstalled(requireContext())) {
            toastText("模型已安装，无需重复下载")
            return
        }
        busy = true
        val ctx = requireContext().applicationContext
        lifecycleScope.launch {
            val ok =
                withContext(Dispatchers.IO) {
                    runCatching {
                        PunctModelActions.download(ctx) { ratio, label ->
                            mainHandler.post {
                                modelPref?.summary = "${percent(ratio)} · $label"
                            }
                        }
                    }.getOrDefault(false)
                }
            busy = false
            modelPref?.summary = PunctModelActions.summary(requireContext())
            toastText(if (ok) "已安装标点模型" else "下载失败，检查网络后重试")
        }
    }

    private fun importModel(uri: Uri) {
        if (busy) {
            toastText("正在处理，请稍候")
            return
        }
        busy = true
        val ctx = requireContext().applicationContext
        lifecycleScope.launch {
            val ok =
                withContext(Dispatchers.IO) {
                    runCatching {
                        PunctModelActions.importFrom(ctx, uri) { ratio, label ->
                            mainHandler.post {
                                modelPref?.summary = "${percent(ratio)} · $label"
                            }
                        }
                    }.getOrDefault(false)
                }
            busy = false
            modelPref?.summary = PunctModelActions.summary(requireContext())
            toastText(if (ok) "已安装标点模型" else "导入失败：文件不是有效的模型包")
        }
    }

    private fun confirmDeleteModel() {
        if (!PunctModelActions.isInstalled(requireContext())) {
            toastText("还没装标点模型")
            return
        }
        requireContext()
            .buildDialog()
            .setTitle("删除标点模型？")
            .setMessage("「语音输入」页用的是同一份，删掉后那边也一起变成未安装。")
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton("删除") { _, _ ->
                val ok = PunctModelActions.delete(requireContext())
                modelPref?.summary = PunctModelActions.summary(requireContext())
                toastText(if (ok) "已删除" else "删除失败")
            }.show()
    }

    private fun percent(ratio: Float): String = "${(ratio * 100).toInt()}%"

    private fun toastText(message: String) {
        Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show()
    }

    // ═══════════════════════════════════════════════════════════
    // 通用小工具（照 AutoPairSettingsFragment 的写法）
    // ═══════════════════════════════════════════════════════════

    /** 「没打标点时，攒够多少字也补一次」——滑块 20–120 字，默认 [AutoPunctPrefs.DEFAULT_FALLBACK_HANZI]。 */
    private fun PreferenceCategory.addFallbackSlider(resetters: MutableList<() -> Unit>) {
        val def = AutoPunctPrefs.DEFAULT_FALLBACK_HANZI
        val pref =
            ValueSliderPreference(requireContext()).apply {
                key = "autopunct_fallback_hanzi"
                description = "没打标点时，累计这么多字也补一次标点"
                unit = " 字"
                defaultValue = def
                min = 20
                max = 120
                seekBarIncrement = 1
                showSeekBarValue = true
                isIconSpaceReserved = false
                isPersistent = false
                value = AutoPunctPrefs.fallbackHanzi.coerceIn(min, max)
                setOnPreferenceChangeListener { _, newValue ->
                    AutoPunctPrefs.fallbackHanzi = (newValue as Int).coerceIn(min, max)
                    true
                }
                onRestore = {
                    value = def
                    AutoPunctPrefs.fallbackHanzi = def
                }
                refreshSummary()
            }
        addPreference(pref)
        resetters.add {
            AutoPunctPrefs.fallbackHanzi = def
            pref.value = def
            pref.refreshSummary()
        }
    }

    private fun PreferenceScreen.addRestoreAll(resetters: MutableList<() -> Unit>) {
        addPreference(
            Preference(requireContext()).apply {
                key = "restore_all_autopunct"
                title = "恢复本页默认"
                summary = "把自动标点、断句符号恢复成出厂值（不动模型）"
                isIconSpaceReserved = true
                isPersistent = false
                setOnPreferenceClickListener {
                    requireContext()
                        .buildDialog()
                        .setTitle("恢复本页默认")
                        .setMessage("本页的设置都会恢复成默认值，确定吗？")
                        .setNegativeButton(R.string.cancel, null)
                        .setPositiveButton("恢复") { _, _ ->
                            resetters.forEach { runCatching { it() } }
                            rebuildScreen()
                        }.show()
                    true
                }
            },
        )
    }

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
                setSubtitle(subtitle)
            }
        addPreference(category)
        category.block()
    }

    /** 纯文字条目：显式保留图标位，否则文字会比其他行更靠左。 */
    private fun PreferenceScreen.addRow(
        title: String,
        subtitle: String,
    ) {
        addPreference(
            Preference(requireContext()).apply {
                key = "row_$title"
                this.title = title
                summary = subtitle
                isIconSpaceReserved = true
                isPersistent = false
            },
        )
    }

    private fun PreferenceScreen.addSwitch(
        title: String,
        subtitle: String,
        default: Boolean,
        current: Boolean,
        resetters: MutableList<() -> Unit>,
        onChange: (Boolean) -> Unit,
    ) {
        val pref =
            BambooSwitch(requireContext()).apply {
                key = "sw_$title"
                this.title = title
                summary = subtitle
                isChecked = current
                isPersistent = false
                setOnPreferenceChangeListener { _, value ->
                    onChange(value as Boolean)
                    true
                }
            }
        // `pref.isChecked = x` 是程序赋值，不会触发 OnPreferenceChangeListener（它只响应用户点击），
        // 所以必须先 onChange 写 prefs，再同步视图，否则界面与生效值脱钩。
        val restore = {
            onChange(default)
            pref.isChecked = default
        }
        pref.onRestore = restore
        resetters.add(restore)
        addPreference(pref)
    }
}
