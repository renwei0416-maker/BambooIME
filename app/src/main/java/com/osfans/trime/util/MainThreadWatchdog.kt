// SPDX-FileCopyrightText: 2026 BambooIME contributors
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.util

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import timber.log.Timber
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 主线程心跳看门狗（只读诊断，不改变任何状态）。
 *
 * 主线程被同步等待或长计算卡住超过 [THRESHOLD_MS] 时，把主线程当前堆栈写到
 * `logs/watchdog-*.txt` 并打一条 WARN 日志，便于定位「卡在面板/键盘之间」到底是哪里在等。
 * 心跳由主线程自己投递：主线程一旦卡住，心跳就停，看门狗线程（非主线程）负责落盘堆栈。
 */
object MainThreadWatchdog {
    const val THRESHOLD_MS = 4_000L
    private const val HEARTBEAT_INTERVAL_MS = 250L
    private const val POLL_INTERVAL_MS = 500L
    private const val DUMP_STACK_DEPTH = 80

    @Volatile
    private var running = false

    @Volatile
    private var lastHeartbeat = 0L

    @Volatile
    private var lastDumpAt = 0L

    private var thread: Thread? = null
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    private val heartbeat =
        object : Runnable {
            override fun run() {
                if (!running) return
                lastHeartbeat = SystemClock.uptimeMillis()
                mainHandler.postDelayed(this, HEARTBEAT_INTERVAL_MS)
            }
        }

    /** 幂等：应用启动时调用一次即可。必须在主线程调用（投递首个心跳）。 */
    fun start(thresholdMs: Long = THRESHOLD_MS) {
        if (running) return
        running = true
        lastHeartbeat = SystemClock.uptimeMillis()
        lastDumpAt = 0L
        mainHandler.post(heartbeat)
        thread =
            Thread({ watch(thresholdMs) }, "BambooMainThreadWatchdog").apply {
                isDaemon = true
                start()
            }
    }

    fun stop() {
        running = false
        mainHandler.removeCallbacks(heartbeat)
        thread?.interrupt()
        thread = null
    }

    private fun watch(thresholdMs: Long) {
        while (running) {
            try {
                Thread.sleep(POLL_INTERVAL_MS)
            } catch (_: InterruptedException) {
                return
            }
            val now = SystemClock.uptimeMillis()
            val stalledMs = now - lastHeartbeat
            if (stalledMs < thresholdMs) continue
            // 持续卡住时每超过一个阈值再打一次堆栈，避免刷屏。
            if (lastDumpAt != 0L && now - lastDumpAt < thresholdMs) continue
            lastDumpAt = now
            dumpMainThreadStack(stalledMs)
        }
    }

    private fun dumpMainThreadStack(stalledMs: Long) {
        runCatching {
            val mainThread = Looper.getMainLooper().thread
            val stackTrace = mainThread.stackTrace
            val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
            val body =
                buildString {
                    appendLine(
                        "MainThreadWatchdog: 主线程已 ${stalledMs}ms 未响应（阈值 ${THRESHOLD_MS}ms）",
                    )
                    appendLine("时间: $time")
                    appendLine("线程: ${mainThread.name} (${mainThread.state})")
                    appendLine("--- 主线程堆栈 ---")
                    stackTrace.take(DUMP_STACK_DEPTH).forEach { appendLine("    at $it") }
                }
            Timber.w(body)
            CrashLogExporter.exportWatchdogStack(body)
        }
    }
}
