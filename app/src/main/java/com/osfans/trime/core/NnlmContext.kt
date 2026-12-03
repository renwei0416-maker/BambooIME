/*
 * BambooIME
 * Copyright (C) 2026 renwei0416-maker
 *
 * 长句重排（NNLM）的上下文/日志桥。
 *
 * lua filter 每一帧都会调 set(input, context)：把「当前编码」和「光标前的上文」
 * 交给 native，native 顺便把上一次决策摘要返回给设置页显示。
 */
package com.osfans.trime.core

import com.osfans.trime.BuildConfig
import timber.log.Timber

object NnlmContext {
    @JvmStatic
    private external fun setNative2(input: String, context: String): String

    @JvmStatic
    private external fun setDebugNative(on: Boolean)

    @JvmStatic
    private external fun setEditorContextNative(text: String)

    private var lastStatus: String? = null
    private var debugInited = false
    private var debugWarned = false

    /**
     * 只在**成功**时置位：native 还没就绪时失败，下一次按键/上屏会再试，直到日志真的打开。
     *
     * 早先是先置位再 runCatching，一次失败（例如 App 启动早期 librime 还没加载）
     * 就让 nnlm.log 整个进程都不生成（见 HANDOFF §7 已知问题）。
     */
    private fun ensureDebugFlag() {
        if (debugInited) return
        runCatching {
            // native 方法在 librime.so 里、由 rime_jni 加载；App 启动早期对 Rime 类的引用
            // 可能还没发生，不先加载库会抛 UnsatisfiedLinkError，日志开关就永远打不开。
            System.loadLibrary("rime_jni")
            setDebugNative(BuildConfig.DEBUG)
            debugInited = true
        }.onFailure {
            if (!debugWarned) {
                debugWarned = true
                Timber.w(it, "NnlmContext.setDebugNative failed (next input retries)")
            }
        }
    }

    /** 启动时显式打开 native 日志开关（普通打字不经过 set()，否则日志永远不开）。 */
  fun warmUp() {
    ensureDebugFlag()
  }

  /** 把「光标前的真实上文」推给 native；lua 侧通过 bamboo_nnlm_editor_context() 读取。 */
  fun pushEditorText(text: String) {
        ensureDebugFlag()
        runCatching { setEditorContextNative(text.takeLast(64)) }
            .onFailure { Timber.w(it, "NnlmContext.pushEditorText failed") }
    }

  fun set(input: String, context: String) {
        ensureDebugFlag()
        runCatching { setNative2(input, context) }
            .onSuccess { status ->
                if (status.isNotEmpty() && status != lastStatus) {
                    lastStatus = status
                    Timber.d("nnlm: %s", status)
                }
            }
            .onFailure { Timber.w(it, "NnlmContext.set failed") }
    }

    fun clear() = set("", "")

    fun recentStatus(): String? = lastStatus
}
