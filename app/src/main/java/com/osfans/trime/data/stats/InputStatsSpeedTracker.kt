/*
 * SPDX-FileCopyrightText: 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.stats

/**
 * Pure, clock-injected calculator for the two newer speed metrics.
 *
 * Peak speed is estimated from committed Han characters in a sliding 10 second
 * window (chars × 6). Keystroke speed only counts effective keyboard keys and
 * the active intervals spent around them; voice input and idle time beyond the
 * activity gap are excluded.
 */
internal class InputStatsSpeedTracker(
    private val windowMs: Long = WINDOW_MS,
    private val minWindowChars: Int = MIN_WINDOW_CHARS,
    private val maxActiveGapMs: Long = MAX_ACTIVE_GAP_MS,
) {
    data class Delta(
        val day: String,
        val peakSpeed: Long = 0,
        val keyPresses: Long = 0,
        val keyActiveMs: Long = 0,
    )

    private data class CommitEvent(
        val at: Long,
        val hanCount: Int,
    )

    private val commits = ArrayDeque<CommitEvent>()
    private var lastKeyAt = 0L

    fun recordKey(
        sample: InputStatsKeys.KeySample,
        now: Long,
        day: String,
    ): Delta? {
        if (sample.id == VOICE_KEY_ID) return null
        val gap = if (lastKeyAt > 0L && now >= lastKeyAt) now - lastKeyAt else -1L
        lastKeyAt = now
        val activeMs = gap.takeIf { it in 1..maxActiveGapMs } ?: 0L
        return Delta(day = day, keyPresses = 1, keyActiveMs = activeMs)
    }

    fun recordCommit(
        hanCount: Int,
        at: Long,
        day: String,
    ): Delta? {
        val gap = if (lastKeyAt > 0L && at >= lastKeyAt) at - lastKeyAt else -1L
        lastKeyAt = 0L
        val activeMs = gap.takeIf { it in 1..maxActiveGapMs } ?: 0L
        if (hanCount <= 0) return null

        while (commits.isNotEmpty() && commits.last().at > at) {
            commits.removeLast()
        }
        commits.addLast(CommitEvent(at, hanCount))
        while (commits.isNotEmpty() && at - commits.first().at > windowMs) {
            commits.removeFirst()
        }
        val windowChars = commits.sumOf { it.hanCount }
        val peakSpeed = if (windowChars >= minWindowChars) {
            windowChars * 60_000L / windowMs
        } else {
            0L
        }
        if (peakSpeed == 0L && activeMs == 0L) return null
        return Delta(day = day, peakSpeed = peakSpeed, keyActiveMs = activeMs)
    }

    fun reset() {
        commits.clear()
        lastKeyAt = 0L
    }

    companion object {
        private const val WINDOW_MS = 10_000L
        private const val MIN_WINDOW_CHARS = 5
        private const val MAX_ACTIVE_GAP_MS = 10_000L
        private const val VOICE_KEY_ID = "voice"
    }
}
