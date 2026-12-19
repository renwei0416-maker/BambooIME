/*
 * SPDX-FileCopyrightText: 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.actions.bamboo

import com.osfans.trime.data.stats.InputStatsRepository
import com.osfans.trime.ime.core.TrimeInputMethodService
import timber.log.Timber

/**
 * 语音识别结果 → AI 的桥。
 *
 * 语音链路有两条（内置 sherpa / 外部 asrkb 服务），两条最后都会拿到一段 final 文本；
 * 这里是**唯一的收口**：判断要不要发给当前 AI 模式，并负责把识别文本落到编辑框。
 *
 * 语义（固定）：
 *  - 识别文本上屏时只显示一次，**不删除、不替换、不重复提交**；final 相对预览只追加新尾巴。
 *  - AI 用同一段 final 文本独立发请求，成功结果追加在识别文本后面。
 *  - AI 失败时只提示，不再补上屏原文（旧设置项已移除）。
 *  - 关闭「同时上屏识别到的文字」时，AI 接管输出，识别文本不作为正文留下。
 *
 * 调用约定（重要）：调用方拿到的 final 文本**一律交给这里**，自己不要再上屏；
 * 是不是发了 AI 由返回值告知（只用于日志/调试，行为已经全在这里决定）。
 */
object VoiceAi {
    /**
     * @param text 识别出的最终文本。
     * @param sessionToken 该 final 所属语音会话的令牌（[VoiceComposing.beginSession] 返回）。
     *        只有当前会话的令牌才能写/定稿/结束自己的预览。
     * @return true = 已经把这段文字发给 AI；false = 只上屏（原来的行为）。
     */
    suspend fun handleFinal(
        service: TrimeInputMethodService,
        text: String,
        sessionToken: Int,
    ): Boolean {
        // 旧会话（令牌已被新会话作废）的 final 绝不能在这一刻再往编辑框里写，
        // 否则松手很久之后新会话开始，迟到的旧识别结果会改动已经上屏的内容。
        if (!VoiceComposing.isActive(sessionToken)) {
            Timber.d("voice ai: stale session final dropped")
            return false
        }
        val ic = service.currentInputConnection
        val source = text.trim()
        if (source.isEmpty()) {
            VoiceComposing.endSession(sessionToken, ic)
            return false
        }
        // Every in-app voice engine ends here, so count them as one unsegmented total.
        InputStatsRepository.recordVoice(source)
        val commitSource = VoiceAiPrefs.commitSource

        if (commitSource) {
            // 原文先上屏（只显示一次，已经显示的部分不删不改），再决定发不发 AI。
            // 这条路径不经过 service.commitText（账本的唯一钩子），所以要自己记账，
            // 否则「未进模式的语音上屏」用 qq/ 回退不掉。
            val shown = VoiceComposing.settle(sessionToken, ic, source)
            if (shown != null) RevertLedger.record(shown)
            val sent = dispatch(service, source)
            Timber.d("voice ai: handled, commitSource=true, sent=%s", sent)
            return sent
        }

        // 不同时上屏：先看要不要发 AI。
        val sent = dispatch(service, source)
        if (!sent) {
            // AI 没接管（未进模式/太短/文曲星）：识别文本仍然正常上屏一次。
            val shown = VoiceComposing.settle(sessionToken, ic, source)
            if (shown != null) RevertLedger.record(shown)
            Timber.d("voice ai: not sent, source committed once")
            return false
        }

        // AI 接管输出：清掉未定稿的 composing 预览，不提交原文；失败也不会再补。
        VoiceComposing.endSession(sessionToken, ic)
        Timber.d("voice ai: sent, commitSource=false")
        return true
    }

    private suspend fun dispatch(
        service: TrimeInputMethodService,
        source: String,
    ): Boolean = runCatching { BambooActions.dispatchVoiceText(service, source) }
        .getOrElse { e ->
            Timber.w(e, "voice ai: dispatch failed")
            false
        }
}
