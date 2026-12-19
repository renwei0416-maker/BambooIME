/*
 * SPDX-FileCopyrightText: 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.stats

object InputStats {
    const val ORIGIN_RIME = "rime"
    const val ORIGIN_VOICE = "voice"

    // Historical rows written before voice engines were merged into one total.
    const val LEGACY_ORIGIN_VOICE_BUILTIN = "voice_builtin"
    const val LEGACY_ORIGIN_VOICE_AIDL = "voice_aidl"

    const val UNKNOWN_SCHEMA_ID = "unknown"
}
