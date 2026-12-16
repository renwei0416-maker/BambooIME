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
 * 四条硬约束：
 * 1. 只改「光标前、上一个段界之后」那一段，前面的文字一概不动；
 * 2. 用户手打的句末标点**不送模型**（只用来判断这句打完了），最终标点一律以模型为准；
 *    模型没给出结果时保留原样，绝不白删用户打的标点；
 * 3. 改写前回读一次光标前文本，和当初抠出来的完全一致才动手（防止用户已经继续打字）；
 * 4. 回退记账先 [RevertLedger.consume] 掉原来那几次上屏、再 [RevertLedger.record] 新文本，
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
                fallbackHanzi =
                    if (AutoPunctPrefs.fallbackEnabled) {
                        AutoPunctPrefs.fallbackHanzi
                    } else {
                        0
                    },
            ) ?: return

        if (segment.fallback) {
            val total = AutoPunctParser.hanziCount(before)
            val need = AutoPunctPrefs.fallbackHanzi
            if (need > 0 && lastFallbackHanzi > 0 && total - lastFallbackHanzi < need) return
            lastFallbackHanzi = total
        }

        val hash = segment.raw.hashCode()
        if (hash == lastHash) return
        if (!busy.compareAndSet(false, true)) return

        scope.launch {
            try {
                val out =
                    runCatching { MultiModelRecognizer.punctuate(ctx, segment.text) }.getOrNull()
                val fixed = out?.trim().orEmpty()
                if (fixed.isEmpty() || fixed == segment.text) {
                    // 模型没改动（或没结果）→ 原样保留，连用户手打的那个标点也不动。
                    lastHash = hash
                    busy.set(false)
                    return@launch
                }
                main.post {
                    try {
                        rewrite(ic, segment, fixed, hash)
                    } finally {
                        busy.set(false)
                    }
                }
            } catch (e: Throwable) {
                Timber.w(e, "AutoPunct: 推理失败")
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
            runCatching { ic.getTextBeforeCursor(segment.raw.length, 0)?.toString() }.getOrNull()
        if (now != segment.raw) return

        val finalText = assemble(segment, fixed) ?: return
        if (finalText == segment.raw) {
            lastHash = hash
            return
        }

        val ok =
            runCatching {
                ic.deleteSurroundingText(segment.codePoints, 0)
                if (!ic.commitText(finalText, 1)) throw IllegalStateException("commitText 失败")
                true
            }.getOrDefault(false)

        if (!ok) {
            runCatching { ic.commitText(segment.raw, 1) }
            return
        }

        RevertLedger.consume(segment.codePoints)
        RevertLedger.record(finalText)
        lastHash = hash
    }

    /**
     * 把模型输出拼成最终要上屏的文本：
     * 模型输出 + （必要时补一个句末标点）+ 用户手打的右引号/右括号。
     */
    private fun assemble(
        segment: AutoPunctParser.Segment,
        fixed: String,
    ): String? {
        var s = fixed.trimEnd()
        if (s.isEmpty()) return null
        if (!AutoPunctParser.isTerminalPunct(s.last())) {
            s += if (segment.lastEnder.isNotEmpty()) segment.lastEnder else "。"
        }
        return if (segment.closers.isEmpty() || s.endsWith(segment.closers)) {
            s
        } else {
            s + segment.closers
        }
    }
}
