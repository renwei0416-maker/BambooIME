/*
 * SPDX-FileCopyrightText: 2026 BambooIME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main.settings

import android.os.Bundle
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.SwitchPreferenceCompat
import com.osfans.trime.R
import com.osfans.trime.actions.correction.CorrectionManager
import com.osfans.trime.daemon.RimeDaemon
import com.osfans.trime.data.prefs.CorrectionPrefs
import com.osfans.trime.ui.common.PaddingPreferenceFragment
import com.osfans.trime.ui.common.rebuildPreferencesKeepingScroll
import kotlinx.coroutines.launch

/**
 * 「拼音纠错」设置页。
 *
 * 只负责收集意图并调用 [CorrectionManager] 落配置；每改一项不立刻写盘，
 * 用户点「应用并部署」才写 `<schema>.custom.yaml` 并重启 Rime。
 *
 * 顺序：启用 → 输入方式 →（双拼方案，仅双拼时）→ 邻键纠错 → 邻键纠错强度
 * → 顺序纠错 → 顺序纠错收紧度 → 应用并部署。全拼/双拼共用同一套邻键与顺序纠错。
 */
class PinyinCorrectionFragment : PaddingPreferenceFragment() {
    override fun onCreatePreferences(
        savedInstanceState: Bundle?,
        rootKey: String?,
    ) {
        rebuildPreferencesKeepingScroll { buildScreen() }
    }

    private fun buildScreen() {
        val ctx = requireContext()
        val mode = CorrectionPrefs.mode(ctx)
        val schema = RimeDaemon.currentSchemaId
        val doubleActive = when (mode) {
            CorrectionPrefs.MODE_DOUBLE -> true
            CorrectionPrefs.MODE_FULL -> false
            else -> CorrectionManager.isDoublePinyinSchema(ctx, schema)
        }
        preferenceScreen =
            preferenceManager.createPreferenceScreen(ctx).apply {
                addPreference(
                    SwitchPreferenceCompat(ctx).apply {
                        key = "enabled"
                        title = "启用拼音纠错"
                        summary = "按真实键盘容错：按偏一格、按反顺序"
                        isPersistent = false
                        isChecked = CorrectionPrefs.isEnabled(ctx)
                        setOnPreferenceChangeListener { _, newValue ->
                            CorrectionPrefs.setEnabled(ctx, newValue as Boolean)
                            true
                        }
                    },
                )

                addPreference(
                    ListPreference(ctx).apply {
                        key = "mode"
                        title = "输入方式"
                        summary = "%s"
                        entries = arrayOf<CharSequence>("自动识别（推荐）", "全拼", "双拼")
                        entryValues = arrayOf<CharSequence>(
                            CorrectionPrefs.MODE_AUTO,
                            CorrectionPrefs.MODE_FULL,
                            CorrectionPrefs.MODE_DOUBLE,
                        )
                        isPersistent = false
                        value = mode
                        setOnPreferenceChangeListener { _, newValue ->
                            CorrectionPrefs.setMode(ctx, newValue as String)
                            rebuildPreferencesKeepingScroll { buildScreen() }
                            true
                        }
                    },
                )

                if (doubleActive) {
                    addPreference(
                        ListPreference(ctx).apply {
                            key = "double_scheme"
                            title = "双拼方案"
                            summary = "%s"
                            entries = CorrectionPrefs.DOUBLE_SCHEMES.values.toTypedArray<CharSequence>()
                            entryValues = CorrectionPrefs.DOUBLE_SCHEMES.keys.toTypedArray<CharSequence>()
                            isPersistent = false
                            value = CorrectionPrefs.doubleScheme(ctx)
                            setOnPreferenceChangeListener { _, newValue ->
                                CorrectionPrefs.setDoubleScheme(ctx, newValue as String)
                                true
                            }
                        },
                    )
                }

                addPreference(
                    SwitchPreferenceCompat(ctx).apply {
                        key = "neighbors"
                        title = "邻键纠错"
                        summary = "按到旁边的键也能出想打的词（全拼、双拼都适用）"
                        isPersistent = false
                        isChecked = CorrectionPrefs.neighborsEnabled(ctx)
                        setOnPreferenceChangeListener { _, newValue ->
                            CorrectionPrefs.setNeighborsEnabled(ctx, newValue as Boolean)
                            true
                        }
                    },
                )

                addPreference(
                    Preference(ctx).apply {
                        key = "lead_level"
                        title = "邻键纠错强度"
                        summary = CorrectionPrefs.LEAD_BIAS_LEVELS.keys
                            .elementAtOrNull(CorrectionPrefs.leadLevel(ctx)) ?: "保守"
                        setOnPreferenceClickListener {
                            showLeadDialog()
                            true
                        }
                    },
                )

                addPreference(
                    SwitchPreferenceCompat(ctx).apply {
                        key = "transposition"
                        title = "顺序纠错"
                        summary = "两个字母打反也能出想打的词，如 shenem 出「什么」"
                        isPersistent = false
                        isChecked = CorrectionPrefs.transposition(ctx)
                        setOnPreferenceChangeListener { _, newValue ->
                            CorrectionPrefs.setTransposition(ctx, newValue as Boolean)
                            rebuildPreferencesKeepingScroll { buildScreen() }
                            true
                        }
                    },
                )

                addPreference(
                    Preference(ctx).apply {
                        key = "transpose_level"
                        title = "顺序纠错收紧度"
                        summary = if (CorrectionPrefs.transposition(ctx)) {
                            CorrectionPrefs.TRANSPOSE_LEVELS.keys
                                .elementAtOrNull(CorrectionPrefs.transposeLevel(ctx)) ?: "标准"
                        } else {
                            "顺序纠错已关闭"
                        }
                        isEnabled = CorrectionPrefs.transposition(ctx)
                        setOnPreferenceClickListener {
                            showTransposeDialog()
                            true
                        }
                    },
                )

                addPreference(
                    Preference(ctx).apply {
                        key = "apply"
                        title = "应用并部署"
                        summary = "写入当前方案并重启输入法，可能会闪一下"
                        setOnPreferenceClickListener {
                            applyNow()
                            true
                        }
                    },
                )
            }
    }

    /** 5 档强度：分段滑条对话框，拖动吸附到档位。 */
    private fun showLeadDialog() {
        val ctx = requireContext()
        val levels = CorrectionPrefs.LEAD_BIAS_LEVELS.keys.toList()
        val density = resources.displayMetrics.density
        val pad = (20 * density).toInt()
        val label = TextView(ctx).apply {
            text = levels[CorrectionPrefs.leadLevel(ctx).coerceIn(0, levels.lastIndex)]
            textSize = 16f
            setPadding(pad, pad, pad, 0)
        }
        val seek = SeekBar(ctx).apply {
            max = levels.lastIndex
            progress = CorrectionPrefs.leadLevel(ctx).coerceIn(0, levels.lastIndex)
            setPadding(pad, pad, pad, pad)
            setOnSeekBarChangeListener(
                object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                        label.text = levels[p.coerceIn(0, levels.lastIndex)]
                    }

                    override fun onStartTrackingTouch(sb: SeekBar?) = Unit

                    override fun onStopTrackingTouch(sb: SeekBar?) = Unit
                },
            )
        }
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(label, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(seek, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        AlertDialog.Builder(ctx)
            .setTitle("邻键纠错强度")
            .setView(container)
            .setPositiveButton("确定") { _, _ ->
                CorrectionPrefs.setLeadLevel(ctx, seek.progress)
                rebuildPreferencesKeepingScroll { buildScreen() }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /** 顺序纠错收紧度：3 档单选。 */
    private fun showTransposeDialog() {
        val ctx = requireContext()
        val levels = CorrectionPrefs.TRANSPOSE_LEVELS.keys.toList()
        AlertDialog.Builder(ctx)
            .setTitle("顺序纠错收紧度")
            .setSingleChoiceItems(
                levels.toTypedArray(),
                CorrectionPrefs.transposeLevel(ctx),
            ) { dialog, which ->
                CorrectionPrefs.setTransposeLevel(ctx, which)
                dialog.dismiss()
                rebuildPreferencesKeepingScroll { buildScreen() }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun applyNow() {
        val ctx = requireContext()
        val result = CorrectionManager.apply(ctx)
        Toast.makeText(ctx, result.message, Toast.LENGTH_LONG).show()
        if (!result.ok) return
        lifecycleScope.launch {
            runCatching { RimeDaemon.restartRime(false) }
                .onFailure {
                    Toast.makeText(ctx, "部署失败：${it.message}", Toast.LENGTH_LONG).show()
                }
            Toast.makeText(ctx, "已重新部署，回键盘试试", Toast.LENGTH_SHORT).show()
        }
    }
}
