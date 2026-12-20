/*
 * SPDX-FileCopyrightText: 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.stats

import android.view.KeyEvent
import java.util.Locale
import kotlin.math.roundToLong

/**
 * Logical key classification for input statistics.
 *
 * The heatmap is intentionally layout-agnostic: a key is stored by what it means
 * (for example `a`, `space`, `backspace`), not by where it sits on a 9/14/18/26
 * key keyboard. The UI can draw that on one standard QWERTY layout.
 */
object InputStatsKeys {
    data class KeySample(
        val id: String,
        val isCodeKey: Boolean,
    )

    data class KeyCap(
        val id: String,
        val label: String,
        val weight: Float = 1f,
    )

    private fun letters(chars: String): List<KeyCap> = chars.map { KeyCap(id = it.toString(), label = it.uppercaseChar().toString()) }

    /** Canonical keyboard shown by the in-app heatmap and the share card. */
    val heatmapRows: List<List<KeyCap>> =
        listOf(
            letters("qwertyuiop"),
            letters("asdfghjkl"),
            listOf(KeyCap("shift", "⇧", 1.25f)) +
                letters("zxcvbnm") +
                KeyCap("backspace", "⌫", 1.25f),
            listOf(
                KeyCap("voice", "语音", 1.05f),
                KeyCap("comma", "，", 0.95f),
                KeyCap("space", "空格", 4f),
                KeyCap("period", "。", 0.95f),
                KeyCap("enter", "↵", 1.05f),
            ),
        )

    val heatmapIds: Set<String> = heatmapRows.flatten().mapTo(linkedSetOf()) { it.id }

    /** One-decimal share of all displayed key presses. */
    fun percentText(
        count: Long,
        total: Long,
    ): String {
        if (total <= 0L || count <= 0L) return "0.0"
        val tenths = (count * 1000.0 / total).roundToLong()
        return "${tenths / 10}.${tenths % 10}"
    }

    /**
     * Classifies a virtual key action. Digits and Latin letters are coding keys and
     * participate in code-length; function keys only participate in key usage.
     */
    fun classify(
        keyCode: Int,
        keyText: String?,
    ): KeySample? {
        when (keyCode) {
            in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> {
                val letter = 'a' + (keyCode - KeyEvent.KEYCODE_A)
                return KeySample(letter.toString(), isCodeKey = true)
            }

            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> {
                val digit = '0' + (keyCode - KeyEvent.KEYCODE_0)
                return KeySample(digit.toString(), isCodeKey = true)
            }

            KeyEvent.KEYCODE_SPACE -> return KeySample("space", isCodeKey = false)

            KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_FORWARD_DEL -> return KeySample("backspace", isCodeKey = false)

            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> return KeySample("enter", isCodeKey = false)

            KeyEvent.KEYCODE_COMMA -> return KeySample("comma", isCodeKey = false)

            KeyEvent.KEYCODE_PERIOD -> return KeySample("period", isCodeKey = false)

            KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT -> return KeySample("shift", isCodeKey = false)

            KeyEvent.KEYCODE_VOICE_ASSIST -> return KeySample("voice", isCodeKey = false)

            in KeyEvent.KEYCODE_GRAVE..KeyEvent.KEYCODE_SLASH,
            in KeyEvent.KEYCODE_AT..KeyEvent.KEYCODE_PLUS,
            KeyEvent.KEYCODE_TAB,
            -> return KeySample(OTHER_KEY_ID, isCodeKey = false)
        }
        return classifyText(keyText)
    }

    private fun classifyText(raw: String?): KeySample? {
        if (raw == null) return null
        if (raw == " ") return KeySample("space", isCodeKey = false)
        val text = raw.trim()
        if (text.isEmpty()) return null
        if (text.length == 1) {
            val c = text[0]
            if (c in 'a'..'z' || c in 'A'..'Z') {
                return KeySample(c.lowercaseChar().toString(), isCodeKey = true)
            }
            if (c in '0'..'9') return KeySample(c.toString(), isCodeKey = true)
            return when (c) {
                '，', ',' -> KeySample("comma", isCodeKey = false)
                '。', '.', '．' -> KeySample("period", isCodeKey = false)
                '⇧' -> KeySample("shift", isCodeKey = false)
                '⌫' -> KeySample("backspace", isCodeKey = false)
                '↵', '\n' -> KeySample("enter", isCodeKey = false)
                else -> if (Character.isISOControl(c)) null else KeySample(OTHER_KEY_ID, isCodeKey = false)
            }
        }
        return when (text.lowercase(Locale.ROOT)) {
            "空格", "space", "spacebar" -> KeySample("space", isCodeKey = false)
            "回车", "换行", "enter", "return" -> KeySample("enter", isCodeKey = false)
            "退格", "删除", "backspace", "delete", "del" -> KeySample("backspace", isCodeKey = false)
            "shift", "上档", "换档", "大写", "上档键" -> KeySample("shift", isCodeKey = false)
            "语音", "语音输入", "voice", "voice_assist" -> KeySample("voice", isCodeKey = false)
            else -> null
        }
    }

    /**
     * Classifies a physical key-down. [unicodeChar] is preferred over [keyCode]
     * so shifted punctuation (for example Shift+1 producing `!`) is not mistaken
     * for a coding digit. Command shortcuts still count as key activity, but not
     * as code-length input.
     */
    fun classifyHardware(
        keyCode: Int,
        unicodeChar: Int,
        metaState: Int,
    ): KeySample? {
        val text = unicodeChar
            .takeIf { it in Char.MIN_VALUE.code..Char.MAX_VALUE.code && !Character.isISOControl(it) }
            ?.toChar()
            ?.toString()
        val sample = if (text != null) {
            classifyText(text) ?: KeySample(OTHER_KEY_ID, isCodeKey = false)
        } else {
            classify(keyCode, null) ?: classifyHardwareNavigation(keyCode) ?: return null
        }
        if (sample.isCodeKey && hasCommandModifier(metaState)) {
            return sample.copy(isCodeKey = false)
        }
        return sample
    }

    /**
     * Whether a physical key value sent to Rime is a code-length key. Candidate
     * selection digits are deliberately excluded, while T9/style schemas that
     * consume digits as input still count them.
     */
    fun isHardwareCodeInput(
        rimeValue: Int,
        hasCommandModifier: Boolean,
        selectingCandidate: Boolean,
    ): Boolean {
        if (hasCommandModifier) return false
        val char = rimeValue.takeIf { it in Char.MIN_VALUE.code..Char.MAX_VALUE.code }?.toChar() ?: return false
        return when (char) {
            in 'a'..'z', in 'A'..'Z' -> true
            in '0'..'9' -> !selectingCandidate
            else -> false
        }
    }

    /** A digit selects a candidate only when the current menu both has candidates and exposes it as a select key. */
    fun isCandidateSelectionDigit(
        rimeValue: Int,
        candidateCount: Int,
        selectKeys: String?,
    ): Boolean {
        if (candidateCount <= 0 || rimeValue !in '0'.code..'9'.code) return false
        return selectKeys?.contains(rimeValue.toChar()) == true
    }

    private fun hasCommandModifier(metaState: Int): Boolean = metaState and (KeyEvent.META_CTRL_ON or KeyEvent.META_ALT_ON or KeyEvent.META_META_ON) != 0

    private fun classifyHardwareNavigation(keyCode: Int): KeySample? = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_UP,
        KeyEvent.KEYCODE_DPAD_DOWN,
        KeyEvent.KEYCODE_DPAD_LEFT,
        KeyEvent.KEYCODE_DPAD_RIGHT,
        KeyEvent.KEYCODE_MOVE_HOME,
        KeyEvent.KEYCODE_MOVE_END,
        KeyEvent.KEYCODE_PAGE_UP,
        KeyEvent.KEYCODE_PAGE_DOWN,
        KeyEvent.KEYCODE_INSERT,
        KeyEvent.KEYCODE_ESCAPE,
        -> KeySample(OTHER_KEY_ID, isCodeKey = false)

        else -> null
    }

    /** Effective key presses outside the canonical heatmap (other punctuation/navigation keys). */
    private const val OTHER_KEY_ID = "punct"
}
