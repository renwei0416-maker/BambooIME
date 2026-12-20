/*
 * SPDX-FileCopyrightText: 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.stats

import android.view.KeyEvent
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe

class InputStatsKeysTest :
    StringSpec({
        "uses one unique canonical QWERTY heatmap" {
            InputStatsKeys.heatmapIds shouldBe InputStatsKeys.heatmapRows.flatten().map { it.id }.toSet()
            InputStatsKeys.heatmapIds.size shouldBe 33
            InputStatsKeys.heatmapRows.flatten().map { it.id }.toSet() shouldBe InputStatsKeys.heatmapIds
        }

        "classifies letters and digits as coding keys without layout geometry" {
            InputStatsKeys.classify(KeyEvent.KEYCODE_A, null) shouldBe InputStatsKeys.KeySample("a", true)
            InputStatsKeys.classify(KeyEvent.KEYCODE_Z, null) shouldBe InputStatsKeys.KeySample("z", true)
            InputStatsKeys.classify(KeyEvent.KEYCODE_0, null) shouldBe InputStatsKeys.KeySample("0", true)
            InputStatsKeys.classify(KeyEvent.KEYCODE_9, null) shouldBe InputStatsKeys.KeySample("9", true)
            InputStatsKeys.classify(0, "A") shouldBe InputStatsKeys.KeySample("a", true)
            InputStatsKeys.classify(0, " 7 ") shouldBe InputStatsKeys.KeySample("7", true)
        }

        "classifies function and punctuation keys but excludes them from code length" {
            InputStatsKeys.classify(0, " ") shouldBe InputStatsKeys.KeySample("space", false)
            InputStatsKeys.classify(0, "空格") shouldBe InputStatsKeys.KeySample("space", false)
            InputStatsKeys.classify(0, "，") shouldBe InputStatsKeys.KeySample("comma", false)
            InputStatsKeys.classify(0, "。") shouldBe InputStatsKeys.KeySample("period", false)
            InputStatsKeys.classify(0, "！") shouldBe InputStatsKeys.KeySample("punct", false)
            InputStatsKeys.classify(0, "？") shouldBe InputStatsKeys.KeySample("punct", false)
            InputStatsKeys.classify(KeyEvent.KEYCODE_AT, null) shouldBe InputStatsKeys.KeySample("punct", false)
            InputStatsKeys.heatmapIds.contains("punct") shouldBe false
            InputStatsKeys.classify(0, "⌫") shouldBe InputStatsKeys.KeySample("backspace", false)
            InputStatsKeys.classify(KeyEvent.KEYCODE_ENTER, null) shouldBe InputStatsKeys.KeySample("enter", false)
            InputStatsKeys.classify(0, "Shift") shouldBe InputStatsKeys.KeySample("shift", false)
            InputStatsKeys.classify(0, "语音") shouldBe InputStatsKeys.KeySample("voice", false)
        }

        "ignores unknown text, non-typing actions and empty labels" {
            InputStatsKeys.classify(0, null) shouldBe null
            InputStatsKeys.classify(0, "") shouldBe null
            InputStatsKeys.classify(0, "BambooSymbol") shouldBe null
            InputStatsKeys.classify(0, "中文") shouldBe null
            InputStatsKeys.classify(KeyEvent.KEYCODE_F1, null) shouldBe null
            InputStatsKeys.classify(0, "BambooAiSend") shouldNotBe InputStatsKeys.KeySample("a", true)
        }

        "classifies physical typing keys without losing shifted punctuation" {
            InputStatsKeys.classifyHardware(KeyEvent.KEYCODE_A, 'a'.code, 0) shouldBe InputStatsKeys.KeySample("a", true)
            InputStatsKeys.classifyHardware(KeyEvent.KEYCODE_A, 'A'.code, KeyEvent.META_SHIFT_ON) shouldBe
                InputStatsKeys.KeySample("a", true)
            InputStatsKeys.classifyHardware(KeyEvent.KEYCODE_1, '1'.code, 0) shouldBe InputStatsKeys.KeySample("1", true)
            InputStatsKeys.classifyHardware(KeyEvent.KEYCODE_1, '!'.code, KeyEvent.META_SHIFT_ON) shouldBe
                InputStatsKeys.KeySample("punct", false)
            InputStatsKeys.classifyHardware(KeyEvent.KEYCODE_SPACE, ' '.code, 0) shouldBe
                InputStatsKeys.KeySample("space", false)
            InputStatsKeys.classifyHardware(KeyEvent.KEYCODE_DEL, 0, 0) shouldBe
                InputStatsKeys.KeySample("backspace", false)
            InputStatsKeys.classifyHardware(KeyEvent.KEYCODE_ENTER, 0, 0) shouldBe
                InputStatsKeys.KeySample("enter", false)
            InputStatsKeys.classifyHardware(KeyEvent.KEYCODE_SHIFT_LEFT, 0, 0) shouldBe
                InputStatsKeys.KeySample("shift", false)
            InputStatsKeys.classifyHardware(KeyEvent.KEYCODE_COMMA, ','.code, 0) shouldBe
                InputStatsKeys.KeySample("comma", false)
            InputStatsKeys.classifyHardware(KeyEvent.KEYCODE_DPAD_LEFT, 0, 0) shouldBe
                InputStatsKeys.KeySample("punct", false)
        }

        "excludes command shortcuts and candidate-selection digits from code input" {
            InputStatsKeys.classifyHardware(KeyEvent.KEYCODE_A, 'a'.code, KeyEvent.META_CTRL_ON) shouldBe
                InputStatsKeys.KeySample("a", false)
            InputStatsKeys.classifyHardware(KeyEvent.KEYCODE_A, 'a'.code, KeyEvent.META_ALT_ON) shouldBe
                InputStatsKeys.KeySample("a", false)
            InputStatsKeys.isHardwareCodeInput('a'.code, hasCommandModifier = false, selectingCandidate = false) shouldBe
                true
            InputStatsKeys.isHardwareCodeInput('A'.code, hasCommandModifier = false, selectingCandidate = false) shouldBe
                true
            InputStatsKeys.isHardwareCodeInput('1'.code, hasCommandModifier = false, selectingCandidate = false) shouldBe
                true
            InputStatsKeys.isHardwareCodeInput('1'.code, hasCommandModifier = false, selectingCandidate = true) shouldBe
                false
            InputStatsKeys.isHardwareCodeInput('!'.code, hasCommandModifier = false, selectingCandidate = false) shouldBe
                false
            InputStatsKeys.isHardwareCodeInput('a'.code, hasCommandModifier = true, selectingCandidate = false) shouldBe
                false
        }

        "recognizes candidate-selection digits from the menu state" {
            InputStatsKeys.isCandidateSelectionDigit('1'.code, candidateCount = 5, selectKeys = "12345") shouldBe true
            InputStatsKeys.isCandidateSelectionDigit('6'.code, candidateCount = 5, selectKeys = "12345") shouldBe false
            InputStatsKeys.isCandidateSelectionDigit('1'.code, candidateCount = 0, selectKeys = "12345") shouldBe false
            InputStatsKeys.isCandidateSelectionDigit('1'.code, candidateCount = 5, selectKeys = "") shouldBe false
            InputStatsKeys.isCandidateSelectionDigit('1'.code, candidateCount = 5, selectKeys = null) shouldBe false
            InputStatsKeys.isCandidateSelectionDigit(' '.code, candidateCount = 5, selectKeys = " 12345") shouldBe false
            InputStatsKeys.isCandidateSelectionDigit('a'.code, candidateCount = 5, selectKeys = "abcde") shouldBe false
        }

        "shows displayed key percentages with one decimal place" {
            InputStatsKeys.percentText(1, 33) shouldBe "3.0"
            InputStatsKeys.percentText(2, 33) shouldBe "6.1"
            InputStatsKeys.percentText(1, 6) shouldBe "16.7"
            InputStatsKeys.percentText(5, 10) shouldBe "50.0"
            InputStatsKeys.percentText(0, 10) shouldBe "0.0"
            InputStatsKeys.percentText(1, 0) shouldBe "0.0"
        }
    })
