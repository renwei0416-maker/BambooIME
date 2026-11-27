/*
 * SPDX-FileCopyrightText: 2026 BambooIME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.actions.autopunct

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.inputmethod.InputConnection
import com.osfans.trime.actions.bamboo.RevertLedger
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.infer.PunctModelActions
import com.osfans.trime.link.MultiModelRecognizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 「自动标点」。
 *
 * 每次上屏都会进来一次（[onCommitted]），但真正干活的只有「这次上屏让文本跨过了一个
 * 句末标点」的情形：先把光标前那一段抠出来交给标点模型，模型返回整段重写后的文本，
 * 我们再整段替换掉。判定全部在本地、几微秒；模型只在命中时跑（10–40 ms，后台线程）。
 *
 * 三条硬约束：
 * 1. 只改「光标前、上一个段界之后」那一段，前面的文字一概不动；
 * 2. 改写前回读一次光标前文本，和当初抠出来的完全一致才动手（防止用户已经继续打字）；
 * 3. 回退记账先 [RevertLedger.consume] 掉原来那几次上屏、再 [RevertLedger.record] 新文本，
 *    这样 `qq/` 一次回退删掉的是用户看到的整句。
 */
object AutoPunct {
    private const val WINDOW = 256

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val main = Handler(Looper.getMainLooper())
    private val busy = AtomicBoolean(false)
    private var lastHash = 0

    /** 上次「攒够 N 字兜底」触发时，光标前的汉字总数；用于避免过阈值后每打一个字都跑模型。 */
    private var lastFallbackHanzi = 0

    /** 由 [TrimeInputMethodService.commitText] 在末尾调用。不会抛异常。 */
    fun onCommitted(
        service: TrimeInputMethodService,
        committed: String,
    ) {
        if (committed.isEmpty()) return
        if (!AutoPunctPrefs.enabled) return
        val ctx: Context = service.applicationContext
        if (!PunctModelActions.isInstalled(ctx)) return
        val ic = service.currentInputConnection ?: return

        val before =
            runCatching { ic.getTextBeforeCursor(WINDOW, 0)?.toString() }.getOrNull()
                ?: return
        if (before.isEmpty()) return

        val segment =
            AutoPunctParser.findSegment(
                before = before,
                justCommitted = committed,
                enders = AutoPunctPrefs.enders,
                minHanzi = AutoPunctPrefs.minHanzi,
                maxHanzi = AutoPunctPrefs.maxHanzi,
                fallbackHanzi = AutoPunctPrefs.fallbackHanzi,
            ) ?: return

        if (segment.fallback) {
            val total = AutoPunctParser.hanziCount(before)
            val need = AutoPunctPrefs.fallbackHanzi
            if (need > 0 && lastFallbackHanzi > 0 && total - lastFallbackHanzi < need) return
            lastFallbackHanzi = total
        }

        val hash = segment.text.hashCode()
        if (hash == lastHash) return
        if (!busy.compareAndSet(false, true)) return

        scope.launch {
            try {
                val out = runCatching { MultiModelRecognizer.punctuate(ctx, segment.text) }.getOrNull()
                val fixed = out?.trim().orEmpty()
                if (fixed.isEmpty() || fixed == segment.text) {
                    lastHash = hash
                    return@launch
                }
                main.post { rewrite(ic, segment, fixed, hash) }
            } catch (e: Throwable) {
                Timber.w(e, "AutoPunct: 推理失败")
            } finally {
                busy.set(false)
            }
        }
    }

    private fun rewrite(
        ic: InputConnection,
        segment: AutoPunctParser.Segment,
        fixed: String,
        hash: Int,
    ) {
        val now =
            runCatching { ic.getTextBeforeCursor(segment.charCount, 0)?.toString() }.getOrNull()
        if (now != segment.text) return

        val ok =
            runCatching {
                ic.deleteSurroundingText(segment.codePoints, 0)
                if (!ic.commitText(fixed, 1)) throw IllegalStateException("commitText 失败")
                true
            }.getOrDefault(false)

        if (!ok) {
            runCatching { ic.commitText(segment.text, 1) }
            return
        }

        RevertLedger.consume(segment.codePoints)
        RevertLedger.record(fixed)
        lastHash = hash
    }
}
