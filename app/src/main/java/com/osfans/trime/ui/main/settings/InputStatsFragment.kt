/*
 * SPDX-FileCopyrightText: 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.osfans.trime.R
import com.osfans.trime.data.stats.InputStatsPeriodSummary
import com.osfans.trime.data.stats.InputStatsRange
import com.osfans.trime.data.stats.InputStatsRepository
import com.osfans.trime.data.stats.InputStatsSnapshot
import com.osfans.trime.ui.common.SettingsTokens
import com.osfans.trime.ui.common.SettingsTokensResolver
import com.osfans.trime.ui.common.confirmDialog
import com.osfans.trime.ui.main.settings.stats.InputStatsDashboardView
import com.osfans.trime.ui.main.settings.stats.InputStatsShareCard
import com.osfans.trime.util.getUriForFile
import com.osfans.trime.util.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Input report entry point. The report is native views + Canvas; no Compose
 * runtime is pulled into this settings screen.
 */
class InputStatsFragment : Fragment() {
    private var selectedRange = InputStatsRange.LAST_7_DAYS
    private var latestSnapshot: InputStatsSnapshot? = null
    private var dashboard: InputStatsDashboardView? = null
    private var tokens: SettingsTokens? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        selectedRange = savedInstanceState
            ?.getString(STATE_RANGE)
            ?.let { name -> runCatching { InputStatsRange.valueOf(name) }.getOrNull() }
            ?: InputStatsRange.LAST_7_DAYS
        InputStatsRepository.flushAsync()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        val resolvedTokens = SettingsTokensResolver.resolve(requireContext()).also { tokens = it }
        return InputStatsDashboardView(requireContext(), resolvedTokens).also { view ->
            dashboard = view
            view.setSelectedRange(selectedRange)
            view.onRangeSelected = { range ->
                selectedRange = range
                renderLatest()
            }
            view.onShareRequested = { snapshot, summary -> shareReport(snapshot, summary) }
            view.onCopyRequested = { summary -> copySummary(summary) }
            view.onClearRequested = { confirmClear() }
        }
    }

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)
        viewLifecycleOwner.lifecycleScope.launch {
            InputStatsRepository.observeSnapshot().collect { snapshot ->
                latestSnapshot = snapshot
                render(snapshot)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_RANGE, selectedRange.name)
    }

    override fun onDestroyView() {
        dashboard = null
        super.onDestroyView()
    }

    private fun renderLatest() {
        latestSnapshot?.let(::render)
    }

    private fun render(snapshot: InputStatsSnapshot) {
        dashboard?.show(snapshot, snapshot.summary(selectedRange))
    }

    private fun shareReport(
        snapshot: InputStatsSnapshot,
        summary: InputStatsPeriodSummary,
    ) {
        val context = requireContext().applicationContext
        val currentTokens = tokens ?: return
        val text = InputStatsShareCard.buildText(snapshot, summary)
        viewLifecycleOwner.lifecycleScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val bitmap = InputStatsShareCard.render(currentTokens, snapshot, summary)
                    val directory = File(context.cacheDir, "stats")
                    directory.mkdirs()
                    directory.listFiles()
                        ?.filter { it.isFile && it.name.startsWith(FILE_PREFIX) && it.name.endsWith(".png") }
                        ?.forEach { it.delete() }
                    val file = File(directory, "$FILE_PREFIX${System.currentTimeMillis()}.png")
                    try {
                        FileOutputStream(file).use { output ->
                            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                                "Unable to encode the input report"
                            }
                        }
                    } finally {
                        bitmap.recycle()
                    }
                    file
                }
            }
            if (!isAdded) return@launch
            result.onSuccess { file -> launchShareChooser(file, text) }
                .onFailure { context.toast("生成统计图失败，请稍后重试") }
        }
    }

    private fun launchShareChooser(
        file: File,
        text: String,
    ) {
        val context = requireContext()
        val uri = context.getUriForFile(file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, text)
            putExtra(Intent.EXTRA_SUBJECT, "BambooIME 输入报告")
            clipData = ClipData.newUri(context.contentResolver, "BambooIME 输入报告", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(send, "分享输入报告").apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { startActivity(chooser) }
            .onFailure { context.toast("没有可用的分享应用") }
    }

    private fun copySummary(summary: InputStatsPeriodSummary) {
        val snapshot = latestSnapshot ?: return
        val context = requireContext()
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        if (clipboard == null) {
            context.toast("无法访问剪贴板")
            return
        }
        val text = InputStatsShareCard.buildText(snapshot, summary)
        clipboard.setPrimaryClip(ClipData.newPlainText("BambooIME 输入报告", text))
        context.toast("统计摘要已复制")
    }

    private fun confirmClear() {
        val context = context ?: return
        context.confirmDialog(
            title = R.string.stats_clear,
            message = R.string.stats_clear_confirm,
            onConfirm = {
                InputStatsRepository.clear()
                if (isAdded) context.toast(R.string.stats_cleared)
            },
        )
    }

    private companion object {
        const val STATE_RANGE = "input_stats_range"
        const val FILE_PREFIX = "bambooime-input-report-"
    }
}
