// SPDX-FileCopyrightText: 2026 BambooIME contributors
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.core

import java.util.concurrent.ConcurrentHashMap

/**
 * 运行时选项的最近已知值，供主线程快速读取。
 *
 * 主线程同步调用 `rime.run { getRuntimeOption(...) }` 会派发到 rime-main 并等待结果；
 * 部署/重启期间 rime-main 正忙于维护任务，这些同步读会把主线程整段卡住（切键盘卡顿的根因）。
 * 这里由 OptionMessage、setRuntimeOption、getRuntimeOption 维护一份缓存：
 * 有缓存直接用；缓存未命中且引擎空闲时才同步读一次；部署/重启期间不读，
 * 由 [resolveRuntimeOption] 返回调用方给的默认值。缓存会在引擎启动/重启时清空。
 */
object RuntimeOptionCache {
    private val values = ConcurrentHashMap<String, Boolean>()

    fun put(
        option: String,
        value: Boolean,
    ) {
        values[option] = value
    }

    fun get(option: String): Boolean? = values[option]

    fun clear() {
        values.clear()
    }
}

/**
 * 读取运行时选项的决策（纯函数，便于单测）：
 * 1. 缓存命中：直接用缓存；
 * 2. 部署/重启中：不阻塞主线程，直接返回 [default]；
 * 3. 引擎空闲且未缓存：同步读一次（异常时返回 [default]）。
 */
internal fun resolveRuntimeOption(
    cached: Boolean?,
    deploying: Boolean,
    default: Boolean,
    reader: () -> Boolean,
): Boolean =
    when {
        cached != null -> cached
        deploying -> default
        else -> runCatching(reader).getOrDefault(default)
    }
