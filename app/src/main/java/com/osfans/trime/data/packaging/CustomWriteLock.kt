/*
 * SPDX-FileCopyrightText: 2026 BambooIME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.packaging

import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * 同一份 custom 可能被万象设置、拼音纠错、方案启用清单依次读改写。
 * 读和写必须放在同一把进程内锁里，否则交错执行时后写者会用旧快照覆盖前写者。
 * 锁可重入：协调层内部调用另一个 writer 不会自锁。
 */
internal object CustomWriteLock {
    private val lock = ReentrantLock()

    inline fun <T> withLock(block: () -> T): T = lock.withLock(block)
}
