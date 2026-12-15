/*
 * SPDX-FileCopyrightText: 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.actions.bamboo

import android.view.inputmethod.InputConnection
import java.util.concurrent.atomic.AtomicBoolean
import timber.log.Timber

/**
 * 语音识别过程中写进编辑框的「临时预览」的唯一出入口。
 *
 * 规则：
 *  - 识别中的流式文本只写 composing 预览；所有写/清/定稿都必须持有当前会话令牌。
 *  - **定稿永远不删除、不替换已经显示的内容**：预览已经显示时，final 只追加预览后面
 *    多出来的尾巴；final 与预览不一致时保留预览原文，绝不回删。没有预览时才一次性
 *    `commitText(final)`。
 *  - 会话取消/清理只清 composing 预览（`setComposingText("", 1)`），不再用
 *    `deleteSurroundingText` 按长度删正文：编辑器自动提交过预览时，按长度删删掉的是
 *    前面已经上屏的正文，表现就是新说的一句替换了旧内容。
 *  - 语音会话之间必须有硬边界：旧会话（外部回调迟到、协程收尾）绝不能写出或改动新会话的
 *    预览；会话结束立即清空预览记录。
 */
internal object VoiceComposing {
    private data class PreviewSnapshot(
        val written: String,
        val connection: InputConnection?,
    )

    private val lock = Any()

    private var nextSessionToken = 0

    /** 当前有效会话的令牌；0 表示当前没有语音会话。 */
    private var activeToken = 0

    private var lastWritten: String? = null

    private var lastConnection: InputConnection? = null

    /**
     * 开始一个新的语音会话，返回本会话令牌。
     *
     * 上一会话残留的 composing 预览会先被清掉（只清组合区，不动正文），然后清空旧状态
     * 并分配新令牌。必须在主线程调用。
     */
    fun beginSession(): Int {
        val old: PreviewSnapshot?
        synchronized(lock) {
            old =
                lastWritten?.let {
                    PreviewSnapshot(it, lastConnection)
                }
            lastWritten = null
            lastConnection = null
            activeToken = 0
        }
        if (old != null) {
            clearComposingPreview(old.connection)
        }
        synchronized(lock) {
            activeToken = ++nextSessionToken
            return activeToken
        }
    }

    /** 只有当前会话的令牌有效。 */
    fun isActive(token: Int): Boolean = synchronized(lock) { token != 0 && token == activeToken }

    /** 新会话/强制停止时丢弃记录，不碰编辑框。 */
    fun reset() {
        synchronized(lock) {
            activeToken = 0
            lastWritten = null
            lastConnection = null
        }
    }

    /**
     * 只有 [token] 是当前会话时才写入预览；旧会话迟到的回调在这里直接丢弃。
     *
     * 本会话第一次写预览前，先把编辑器里现有的组合区定稿成正文，避免 `setComposingText`
     * 顶掉用户之前的输入。定稿本身不删除任何内容。
     */
    fun writePreview(
        token: Int,
        connection: InputConnection?,
        text: String,
    ) {
        if (connection == null) return
        if (!isActive(token)) return
        if (text.isEmpty()) {
            retract(token, connection)
            return
        }
        val firstOfSession =
            synchronized(lock) {
                token == activeToken && (lastWritten == null || lastConnection !== connection)
            }
        if (firstOfSession) {
            runCatching { connection.finishComposingText() }
                .onFailure { Timber.w(it, "voice composing: settle composing before preview failed") }
        }
        val ok =
            runCatching {
                connection.setComposingText(text, 1)
            }.getOrElse {
                Timber.w(it, "voice composing: write preview failed")
                false
            }
        if (ok) {
            synchronized(lock) {
                if (token != activeToken) return
                lastWritten = text
                lastConnection = connection
            }
        }
    }

    /**
     * 定稿 [token] 会话的 final 文本：识别文字只显示一次，且不删除任何已显示内容。
     *
     * @return 实际留在编辑框里的本会话文字（用于回退账本）；无法确认/未写入时返回 null。
     *         调用后会话令牌失效。必须在主线程调用。
     */
    fun settle(
        token: Int,
        connection: InputConnection?,
        finalText: String,
    ): String? {
        if (finalText.isEmpty()) return null
        val snapshot: PreviewSnapshot?
        synchronized(lock) {
            if (token == 0 || token != activeToken) return null
            snapshot =
                lastWritten?.let {
                    PreviewSnapshot(it, lastConnection)
                }
            lastWritten = null
            lastConnection = null
            activeToken = 0
        }
        val ic = connection ?: snapshot?.connection ?: return null
        if (snapshot == null) {
            // 没有本会话预览时，先定稿可能存在的旧组合区，避免 commitText 顶掉用户之前的输入。
            runCatching { ic.finishComposingText() }
                .onFailure { Timber.w(it, "voice composing: finish composing before commit failed") }
            return runCatching {
                ic.commitText(finalText, 1)
                finalText
            }.getOrElse {
                Timber.w(it, "voice composing: commit final failed")
                null
            }
        }
        val written = snapshot.written
        // 先把组合区定稿成普通正文（不改变显示内容）。
        runCatching { ic.finishComposingText() }
            .onFailure {
                Timber.w(it, "voice composing: finish composing before settle failed")
                return null
            }
        // 只有确认本会话的预览正好贴在光标前时才继续追加；用户移动光标或改过文本就什么都不做，
        // 宁可保留已显示的内容，也绝不删改。
        val before =
            runCatching { ic.getTextBeforeCursor(written.length, 0)?.toString() }.getOrNull()
                ?: return null
        if (before != written) return null
        if (!finalText.startsWith(written)) {
            // ASR 改了前面的词：保留预览原文，不回删、不重复提交。
            return written
        }
        val remainder = finalText.substring(written.length)
        if (remainder.isEmpty()) return written
        return runCatching {
            ic.commitText(remainder, 1)
            finalText
        }.getOrElse {
            Timber.w(it, "voice composing: append final tail failed")
            written
        }
    }

    /**
     * 清掉 [token] 会话的 composing 预览。只清组合区，不删除已经提交的正文。
     * 只有当前会话令牌能清；旧会话返回 false。
     * 返回本次是否清掉了预览记录。
     */
    fun retract(
        token: Int,
        connection: InputConnection?,
    ): Boolean {
        val snapshot: PreviewSnapshot?
        synchronized(lock) {
            if (token == 0 || token != activeToken) return false
            snapshot =
                lastWritten?.let {
                    PreviewSnapshot(it, lastConnection)
                } ?: return false
            lastWritten = null
            lastConnection = null
        }
        val ic = connection ?: snapshot?.connection ?: return false
        clearComposingPreview(ic)
        return true
    }

    /**
     * 结束 [token] 会话：清掉自己的 composing 预览并清空会话状态。
     * 旧会话的迟到调用不会影响新会话。
     */
    fun endSession(
        token: Int,
        connection: InputConnection?,
    ): Boolean {
        val snapshot: PreviewSnapshot?
        synchronized(lock) {
            if (token == 0 || token != activeToken) return false
            snapshot =
                lastWritten?.let {
                    PreviewSnapshot(it, lastConnection)
                }
            lastWritten = null
            lastConnection = null
            activeToken = 0
        }
        if (snapshot == null) return false
        val ic = connection ?: snapshot?.connection ?: return false
        clearComposingPreview(ic)
        return true
    }

    /**
     * 强制结束当前会话（输入法窗口收起/切换时）：只清当前会话自己的 composing 预览并清空状态。
     */
    fun cancelActive(connection: InputConnection?): Boolean {
        val token = synchronized(lock) { activeToken }
        if (token == 0) return false
        return endSession(token, connection)
    }

    /**
     * 只清 composing 区域：`setComposingText("", 1)` + `finishComposingText()`。
     * 不用 `deleteSurroundingText`：编辑器若已把预览自动提交成正文，按长度删会删掉正文。
     */
    private fun clearComposingPreview(connection: InputConnection?) {
        if (connection == null) return
        runCatching {
            connection.setComposingText("", 1)
            connection.finishComposingText()
        }.onFailure { Timber.w(it, "voice composing: clear composing preview failed") }
    }
}

/** 保证一个会话的 final 文本只交给 [VoiceAi] 一次（豆包免 Key 正常收尾与断连保底会竞态）。 */
internal class VoiceFinalOnce {
    private val delivered = AtomicBoolean(false)

    fun reset() {
        delivered.set(false)
    }

    fun claim(): Boolean = delivered.compareAndSet(false, true)
}
