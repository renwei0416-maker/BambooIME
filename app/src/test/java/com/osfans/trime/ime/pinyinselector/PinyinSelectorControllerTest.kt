// SPDX-FileCopyrightText: 2015 - 2026 Rime community
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.ime.pinyinselector

import com.osfans.trime.core.CompositionProto
import com.osfans.trime.core.RimeApi
import com.osfans.trime.core.RimeMessage
import com.osfans.trime.daemon.RimeSession
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.lang.reflect.Proxy

private class FakeRime {
    var raw = ""
    var rawSetCount = 0
    val messages = MutableSharedFlow<RimeMessage<*>>()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    private val api: RimeApi =
        Proxy.newProxyInstance(
            RimeApi::class.java.classLoader,
            arrayOf(RimeApi::class.java),
        ) { proxy, method, args ->
            when (method.name) {
                "getRawInput" -> raw

                "setRawInput" -> {
                    raw = args!![0] as String
                    rawSetCount++
                    true
                }

                "getMessageFlow" -> messages

                "toString" -> "FakeRimeApi"

                "hashCode" -> System.identityHashCode(proxy)

                "equals" -> proxy === args?.get(0)

                else -> error("Unexpected RimeApi call: ${method.name}")
            }
        } as RimeApi

    val session =
        object : RimeSession {
            override fun <T> run(block: suspend RimeApi.() -> T): T = runBlocking { block(api) }

            override suspend fun <T> runOnReady(block: suspend RimeApi.() -> T): T = block(api)

            override fun runIfReady(block: suspend RimeApi.() -> Unit) {
                scope.launch { block(api) }
            }

            override val lifecycleScope: CoroutineScope get() = scope
        }

    fun destroy() {
        scope.cancel()
    }
}

private fun type(
    controller: PinyinSelectorController,
    rime: FakeRime,
    text: String,
) {
    for (c in text) {
        controller.onKeyChar(c.toString())
        rime.raw += c
    }
}

private fun FakeRime.compose(
    preedit: String,
    selStart: Int = 0,
    selEnd: Int = preedit.length,
    cursorPos: Int = preedit.length,
) {
    runBlocking {
        messages.emit(
            RimeMessage.CompositionMessage(
                CompositionProto(
                    length = preedit.length,
                    cursorPos = cursorPos,
                    selStart = selStart,
                    selEnd = selEnd,
                    preedit = preedit,
                ),
            ),
        )
    }
}

class PinyinSelectorControllerTest :
    StringSpec({
        "t9 prefix is preserved when selecting pinyin" {
            val rime = FakeRime()
            val controller = PinyinSelectorController(rime.session, PinyinSelectorLayout.T9)
            try {
                type(controller, rime, "O426")
                controller.buildRimeInput() shouldBe "O426"

                val token = controller.computeCandidates().first { it.pinYin == "han" }
                token.pos shouldBe 1
                token.raw shouldBe "426"

                controller.onSelectPinyin(token.pos, token.raw, token.pinYin)
                rime.raw shouldBe "Ohan'"
            } finally {
                controller.destroy()
                rime.destroy()
            }
        }

        "t9 prefix survives backspace" {
            val rime = FakeRime()
            val controller = PinyinSelectorController(rime.session, PinyinSelectorLayout.T9)
            try {
                type(controller, rime, "I4646")
                controller.onBackspace() shouldBe true
                controller.updateRimeInput()
                rime.raw shouldBe "I464"
            } finally {
                controller.destroy()
                rime.destroy()
            }
        }

        "t9 prefix survives undoing a selected pinyin" {
            val rime = FakeRime()
            val controller = PinyinSelectorController(rime.session, PinyinSelectorLayout.T9)
            try {
                type(controller, rime, "O426")
                val token = controller.computeCandidates().first { it.pinYin == "han" }
                controller.onSelectPinyin(token.pos, token.raw, token.pinYin)
                rime.raw shouldBe "Ohan'"

                controller.onBackspace() shouldBe true
                controller.updateRimeInput()
                rime.raw shouldBe "O426"
            } finally {
                controller.destroy()
                rime.destroy()
            }
        }

        "key14 uppercase prefix is skipped when computing candidates" {
            val rime = FakeRime()
            val controller = PinyinSelectorController(rime.session, PinyinSelectorLayout.KEY14)
            try {
                type(controller, rime, "Igab")
                val token = controller.computeCandidates().first { it.pinYin == "han" }
                token.pos shouldBe 1
                controller.onSelectPinyin(token.pos, token.raw, token.pinYin)
                rime.raw shouldBe "Ihan'"
            } finally {
                controller.destroy()
                rime.destroy()
            }
        }

        "externally changed raw is preserved when selecting pinyin" {
            val rime = FakeRime()
            val controller = PinyinSelectorController(rime.session, PinyinSelectorLayout.T9)
            try {
                type(controller, rime, "O426")
                // ids-reverse replaces the pending code with a component.
                rime.raw = "O重新'"
                type(controller, rime, "426")

                // The token was computed from the stale sidebar model.
                controller.onSelectPinyin(1, "426", "han")
                rime.raw shouldBe "O重新'han'"
            } finally {
                controller.destroy()
                rime.destroy()
            }
        }

        "stale selection is ignored after external raw change" {
            val rime = FakeRime()
            val controller = PinyinSelectorController(rime.session, PinyinSelectorLayout.T9)
            try {
                type(controller, rime, "O426")
                rime.raw = "O重新'"

                controller.onSelectPinyin(1, "426", "han")
                rime.raw shouldBe "O重新'"
                controller.computeCandidates().shouldBeEmpty()
            } finally {
                controller.destroy()
                rime.destroy()
            }
        }

        "post key sync adopts external raw before the next selection" {
            val rime = FakeRime()
            val controller = PinyinSelectorController(rime.session, PinyinSelectorLayout.T9)
            try {
                type(controller, rime, "O426")
                rime.raw = "O重新'"
                controller.onRimeInputChanged(rime.raw)
                controller.buildRimeInput() shouldBe "O重新'"

                type(controller, rime, "426")
                val token = controller.computeCandidates().first { it.pinYin == "han" }
                token.pos shouldBe 4
                token.raw shouldBe "426"
                controller.onSelectPinyin(token.pos, token.raw, token.pinYin)
                rime.raw shouldBe "O重新'han'"
            } finally {
                controller.destroy()
                rime.destroy()
            }
        }

        "wanxiang t9 writes back physical digit codes" {
            val rime = FakeRime()
            val controller =
                PinyinSelectorController(
                    rime.session,
                    PinyinSelectorLayout.T9,
                    layoutProvider = { PinyinSelectorLayout.T9_ZRM },
                    physicalWriteBack = { true },
                )
            try {
                type(controller, rime, "45")
                val token = controller.computeCandidates().first { it.pinYin == "han" }
                token.raw shouldBe "45"
                token.display shouldBe "han"

                controller.onSelectPinyin(token.pos, token.raw, token.pinYin)
                rime.raw shouldBe "45"

                controller.onBackspace() shouldBe true
                controller.updateRimeInput()
                rime.raw shouldBe "45"
            } finally {
                controller.destroy()
                rime.destroy()
            }
        }

        "wanxiang key14 writes back physical key letters" {
            val rime = FakeRime()
            val controller =
                PinyinSelectorController(
                    rime.session,
                    PinyinSelectorLayout.KEY14,
                    layoutProvider = { PinyinSelectorLayout.KEY14_ZRM },
                    physicalWriteBack = { true },
                )
            try {
                type(controller, rime, "gj")
                val token = controller.computeCandidates().first { it.pinYin == "han" }
                token.raw shouldBe "gj"

                controller.onSelectPinyin(token.pos, token.raw, token.pinYin)
                rime.raw shouldBe "gj"
            } finally {
                controller.destroy()
                rime.destroy()
            }
        }

        "layout provider without physical writeback keeps scheme code letters" {
            val rime = FakeRime()
            val controller =
                PinyinSelectorController(
                    rime.session,
                    PinyinSelectorLayout.T9,
                    layoutProvider = { PinyinSelectorLayout.T9_ZRM },
                    physicalWriteBack = { false },
                )
            try {
                type(controller, rime, "45")
                val token = controller.computeCandidates().first { it.pinYin == "han" }
                controller.onSelectPinyin(token.pos, token.raw, token.pinYin)
                rime.raw shouldBe "hj"
            } finally {
                controller.destroy()
                rime.destroy()
            }
        }

        "t9 combo model lists legal scheme codes and single keys for the pending digit pair" {
            val rime = FakeRime()
            val layout = PinyinSelectorLayout.T9_FLYPY
            var mode = CodeDisplayMode.SHUANGPIN
            val controller =
                PinyinSelectorController(
                    rime.session,
                    layout,
                    layoutProvider = { layout },
                    codeDisplayModeProvider = { mode },
                )
            try {
                type(controller, rime, "83")
                val tokens = controller.computeCandidates()
                tokens.map { it.pinYin } shouldBe
                    listOf("td", "te", "ud", "ue", "uf", "vd", "ve", "vf", "t", "u", "v")
                tokens.map { it.pos }.distinct() shouldBe listOf(0)
                tokens.map { it.raw }.toSet() shouldBe setOf("83", "8")
                tokens.takeLast(3).map { it.raw } shouldBe listOf("8", "8", "8")
                tokens.all { it.display == it.pinYin } shouldBe true
                tokens.none { it.pinYin == "tf" } shouldBe true

                // 非原编码的两档（全拼 / 双拼码）按键组合相同；左栏只列当前组。
                mode = CodeDisplayMode.QUANPIN
                controller.computeCandidates() shouldBe tokens
            } finally {
                controller.destroy()
                rime.destroy()
            }
        }

        "t9 combo model single key consumes one digit and regroups the rest" {
            val rime = FakeRime()
            val layout = PinyinSelectorLayout.T9_FLYPY
            val controller =
                PinyinSelectorController(
                    rime.session,
                    layout,
                    layoutProvider = { layout },
                    codeDisplayModeProvider = { CodeDisplayMode.SHUANGPIN },
                )
            var latest: List<PinyinSelectorController.PinYinToken> = emptyList()
            controller.onCandidatesChanged = { latest = it }
            try {
                type(controller, rime, "83639474")
                latest.map { it.pinYin }.take(3) shouldBe listOf("td", "te", "ud")
                val single = latest.first { it.raw == "8" && it.pinYin == "v" }
                controller.onSelectPinyin(single.pos, single.raw, single.pinYin)
                rime.raw shouldBe "v3639474"
                rime.rawSetCount shouldBe 1
                // 选完立即按剩余数字重新分组：v3639474 → 36。
                latest.map { it.pos }.distinct() shouldBe listOf(1)
                latest.map { it.raw }.toSet() shouldBe setOf("36", "3")
                latest.takeLast(3).map { it.pinYin } shouldBe listOf("d", "e", "f")
                val combos = latest.filter { it.raw == "36" }
                combos.map { it.pinYin } shouldContain "dm"
                combos.map { it.pinYin } shouldContain "en"
                combos.map { it.pinYin } shouldContain "dn"
                combos.map { it.pinYin } shouldContain "do"
                combos.map { it.pinYin } shouldContain "fo"
                combos.all { it.pinYin in PinyinSelectorPinYin.validTwoKeyCodes(layout) } shouldBe true

                val singleD = latest.first { it.raw == "3" && it.pinYin == "d" }
                controller.onSelectPinyin(singleD.pos, singleD.raw, singleD.pinYin)
                rime.raw shouldBe "vd639474"
                rime.rawSetCount shouldBe 2
                latest.map { it.pos }.distinct() shouldBe listOf(2)
                latest.takeLast(3).map { it.pinYin } shouldBe listOf("m", "n", "o")
            } finally {
                controller.destroy()
                rime.destroy()
            }
        }

        "t9 combo model two-letter choice consumes both digits and keeps the rest" {
            val rime = FakeRime()
            val layout = PinyinSelectorLayout.T9_FLYPY
            val controller =
                PinyinSelectorController(
                    rime.session,
                    layout,
                    layoutProvider = { layout },
                    codeDisplayModeProvider = { CodeDisplayMode.SHUANGPIN },
                )
            try {
                type(controller, rime, "83639474")
                val first = controller.computeCandidates().first { it.raw == "83" && it.pinYin == "vd" }
                controller.onSelectPinyin(first.pos, first.raw, first.pinYin)
                rime.raw shouldBe "vd639474"
                rime.rawSetCount shouldBe 1
                val next = controller.computeCandidates()
                next.map { it.pos }.distinct() shouldBe listOf(2)
                next.map { it.raw }.toSet() shouldBe setOf("63", "6")
                next.takeLast(3).map { it.pinYin } shouldBe listOf("m", "n", "o")

                val combo = next.first { it.raw == "63" && it.pinYin == "me" }
                controller.onSelectPinyin(combo.pos, combo.raw, combo.pinYin)
                rime.raw shouldBe "vdme9474"
                rime.rawSetCount shouldBe 2
                val third = controller.computeCandidates()
                third.map { it.pos }.distinct() shouldBe listOf(4)
                third.takeLast(4).map { it.pinYin } shouldBe listOf("w", "x", "y", "z")
            } finally {
                controller.destroy()
                rime.destroy()
            }
        }

        "t9 combo model lists only single keys for an unpaired digit" {
            val rime = FakeRime()
            val layout = PinyinSelectorLayout.T9_FLYPY
            val controller =
                PinyinSelectorController(
                    rime.session,
                    layout,
                    layoutProvider = { layout },
                    codeDisplayModeProvider = { CodeDisplayMode.SHUANGPIN },
                )
            try {
                type(controller, rime, "7")
                val seven = controller.computeCandidates()
                seven.map { it.pinYin } shouldBe listOf("p", "q", "r", "s")
                seven.all { it.pos == 0 && it.raw == "7" } shouldBe true

                // 已提交的字母前缀不影响分组：v3 → 只看剩下的 3。
                controller.clear()
                type(controller, rime, "v3")
                val afterLetter = controller.computeCandidates()
                afterLetter.map { it.pinYin } shouldBe listOf("d", "e", "f")
                afterLetter.all { it.pos == 1 && it.raw == "3" } shouldBe true
            } finally {
                controller.destroy()
                rime.destroy()
            }
        }

        "t9 combo model returns nothing without pending digits" {
            val rime = FakeRime()
            val layout = PinyinSelectorLayout.T9_FLYPY
            val controller =
                PinyinSelectorController(
                    rime.session,
                    layout,
                    layoutProvider = { layout },
                    codeDisplayModeProvider = { CodeDisplayMode.SHUANGPIN },
                )
            try {
                controller.computeCandidates().shouldBeEmpty()
                type(controller, rime, "uf")
                controller.computeCandidates().shouldBeEmpty()
                // 选中完整双拼组合后没有剩余数字 → 侧栏为空。
                controller.clear()
                type(controller, rime, "83")
                val token = controller.computeCandidates().first { it.raw == "83" && it.pinYin == "uf" }
                controller.onSelectPinyin(token.pos, token.raw, token.pinYin)
                rime.raw shouldBe "uf"
                controller.computeCandidates().shouldBeEmpty()
            } finally {
                controller.destroy()
                rime.destroy()
            }
        }

        "t9 combo model ignores stale tokens after the raw input changed" {
            val rime = FakeRime()
            val layout = PinyinSelectorLayout.T9_FLYPY
            val controller =
                PinyinSelectorController(
                    rime.session,
                    layout,
                    layoutProvider = { layout },
                    codeDisplayModeProvider = { CodeDisplayMode.SHUANGPIN },
                )
            try {
                type(controller, rime, "83")
                val token = controller.computeCandidates().first { it.raw == "83" && it.pinYin == "td" }
                rime.raw = "94"
                controller.onRimeInputChanged("94")
                controller.onSelectPinyin(token.pos, token.raw, token.pinYin)
                rime.raw shouldBe "94"
                rime.rawSetCount shouldBe 0
                val tokens = controller.computeCandidates()
                tokens.map { it.pos }.distinct() shouldBe listOf(0)
                tokens.none { it.pinYin == "td" } shouldBe true
                // 旧 token 的 raw 长度也不匹配当前组。
                controller.onSelectPinyin(0, "8", "t")
                rime.raw shouldBe "94"
                rime.rawSetCount shouldBe 0
            } finally {
                controller.destroy()
                rime.destroy()
            }
        }

        "t9 combo model backspace defers to rime and follows the new raw" {
            val rime = FakeRime()
            val layout = PinyinSelectorLayout.T9_FLYPY
            val controller =
                PinyinSelectorController(
                    rime.session,
                    layout,
                    layoutProvider = { layout },
                    codeDisplayModeProvider = { CodeDisplayMode.SHUANGPIN },
                )
            try {
                type(controller, rime, "83")
                controller.onBackspace() shouldBe false
                rime.raw shouldBe "83"
                rime.rawSetCount shouldBe 0

                // Rime 删掉最后一个字符后，模型跟随新的 raw 重新分组。
                rime.raw = "8"
                controller.onRimeInputChanged("8")
                val remaining = controller.computeCandidates()
                remaining.map { it.pinYin } shouldBe listOf("t", "u", "v")
                remaining.all { it.pos == 0 && it.raw == "8" } shouldBe true

                rime.raw = ""
                controller.onRimeInputChanged("")
                controller.computeCandidates().shouldBeEmpty()
            } finally {
                controller.destroy()
                rime.destroy()
            }
        }

        "t9 combo model backspace undoes the last choice before leaving the keypad" {
            val rime = FakeRime()
            val layout = PinyinSelectorLayout.T9_FLYPY
            val controller =
                PinyinSelectorController(
                    rime.session,
                    layout,
                    layoutProvider = { layout },
                    codeDisplayModeProvider = { CodeDisplayMode.SHUANGPIN },
                )
            try {
                type(controller, rime, "8363")
                var token = controller.computeCandidates().first { it.raw == "83" && it.pinYin == "vd" }
                controller.onSelectPinyin(token.pos, token.raw, token.pinYin)
                token = controller.computeCandidates().first { it.raw == "63" && it.pinYin == "me" }
                controller.onSelectPinyin(token.pos, token.raw, token.pinYin)
                rime.raw shouldBe "vdme"

                // 第一次退格：只撤销最近一次选择，把这一组的数字恢复出来重新列出选项。
                controller.onBackspace() shouldBe true
                controller.updateRimeInput()
                rime.raw shouldBe "vd63"
                rime.rawSetCount shouldBe 3
                var candidates = controller.computeCandidates()
                candidates.map { it.pos }.distinct() shouldBe listOf(2)
                candidates.map { it.raw }.toSet() shouldBe setOf("63", "6")
                candidates.takeLast(3).map { it.pinYin } shouldBe listOf("m", "n", "o")
                candidates.any { it.raw == "63" && it.pinYin == "me" } shouldBe true

                // 第二次退格：继续撤销上一组选择，回到最开始输入的 8363。
                controller.onBackspace() shouldBe true
                controller.updateRimeInput()
                rime.raw shouldBe "8363"
                candidates = controller.computeCandidates()
                candidates.map { it.pos }.distinct() shouldBe listOf(0)
                candidates.map { it.raw }.toSet() shouldBe setOf("83", "8")
                candidates.any { it.raw == "83" && it.pinYin == "vd" } shouldBe true

                // 选择已经全部撤销：再按退格是普通删除，交还 Rime 逐字删。
                controller.onBackspace() shouldBe false
                rime.raw = "836"
                controller.onRimeInputChanged("836")
                rime.raw shouldBe "836"
                candidates = controller.computeCandidates()
                candidates.map { it.pos }.distinct() shouldBe listOf(0)
                candidates.any { it.raw == "83" && it.pinYin == "vd" } shouldBe true
                controller.onBackspace() shouldBe false
            } finally {
                controller.destroy()
                rime.destroy()
            }
        }

        "t9 combo model backspace undoes a single-key choice without eating input" {
            val rime = FakeRime()
            val layout = PinyinSelectorLayout.T9_FLYPY
            val controller =
                PinyinSelectorController(
                    rime.session,
                    layout,
                    layoutProvider = { layout },
                    codeDisplayModeProvider = { CodeDisplayMode.SHUANGPIN },
                )
            try {
                type(controller, rime, "83")
                val single = controller.computeCandidates().first { it.raw == "8" && it.pinYin == "v" }
                controller.onSelectPinyin(single.pos, single.raw, single.pinYin)
                rime.raw shouldBe "v3"
                controller.computeCandidates().map { it.pinYin } shouldBe listOf("d", "e", "f")

                // 退格只撤销这个选择：恢复被替换掉的数字 8，得到 83 并重新列出这一组选项；
                // 而不是删成 8，更不是把字母 v 删掉。
                controller.onBackspace() shouldBe true
                controller.updateRimeInput()
                rime.raw shouldBe "83"
                val restored = controller.computeCandidates()
                restored.map { it.pos }.distinct() shouldBe listOf(0)
                restored.any { it.raw == "83" && it.pinYin == "vd" } shouldBe true
                restored.any { it.raw == "8" && it.pinYin == "v" } shouldBe true

                // 没有可撤销的选择之后，退格交还 Rime，跟随它删掉最后一个字符。
                controller.onBackspace() shouldBe false
                rime.raw = "8"
                controller.onRimeInputChanged("8")
                rime.raw shouldBe "8"
                controller.computeCandidates().map { it.pinYin } shouldBe listOf("t", "u", "v")
                controller.onBackspace() shouldBe false
            } finally {
                controller.destroy()
                rime.destroy()
            }
        }

        "t9 combo model backspace history is dropped when the raw input changes externally" {
            val rime = FakeRime()
            val layout = PinyinSelectorLayout.T9_FLYPY
            val controller =
                PinyinSelectorController(
                    rime.session,
                    layout,
                    layoutProvider = { layout },
                    codeDisplayModeProvider = { CodeDisplayMode.SHUANGPIN },
                )
            try {
                type(controller, rime, "83")
                val token = controller.computeCandidates().first { it.raw == "83" && it.pinYin == "vd" }
                controller.onSelectPinyin(token.pos, token.raw, token.pinYin)
                rime.raw shouldBe "vd"

                // 外部改动（例如 Rime 自己改了 raw）之后，旧的撤销记录失效，退格不再回滚组合选择。
                rime.raw = "94"
                controller.onRimeInputChanged("94")
                rime.raw shouldBe "94"
                rime.rawSetCount shouldBe 1
                controller.onBackspace() shouldBe false
                rime.raw shouldBe "94"
                controller.computeCandidates().map { it.pos }.distinct() shouldBe listOf(0)

                // 空历史不生效：退格完全走 Rime 原有删除。
                rime.raw = "9"
                controller.onRimeInputChanged("9")
                controller.computeCandidates().map { it.pinYin } shouldBe listOf("w", "x", "y", "z")
            } finally {
                controller.destroy()
                rime.destroy()
            }
        }

        "t9 combo model writes back chosen codes in every supported scheme" {
            for (scheme in PinyinSelectorScheme.entries.filter { it != PinyinSelectorScheme.FULL }) {
                val layout = PinyinSelectorLayout.forKeys("t9", scheme)
                val rime = FakeRime()
                val controller =
                    PinyinSelectorController(
                        rime.session,
                        layout,
                        layoutProvider = { layout },
                        codeDisplayModeProvider = { CodeDisplayMode.SHUANGPIN },
                    )
                try {
                    type(controller, rime, "83")
                    val tokens = controller.computeCandidates()
                    tokens.map { it.pinYin }.takeLast(3) shouldBe listOf("t", "u", "v")
                    val combos = tokens.filter { it.raw == "83" }
                    combos.all { it.pinYin in PinyinSelectorPinYin.validTwoKeyCodes(layout) } shouldBe true
                    combos.all { it.pinYin.length == 2 } shouldBe true
                    val pick = combos.firstOrNull() ?: tokens.last()
                    controller.onSelectPinyin(pick.pos, pick.raw, pick.pinYin)
                    rime.raw shouldBe if (pick.raw.length == 2) pick.pinYin else pick.pinYin + "3"
                    rime.rawSetCount shouldBe 1
                    if (pick.raw.length == 2) {
                        // 两位组合消费掉整组数字后没有剩余数字。
                        controller.computeCandidates().shouldBeEmpty()
                    } else {
                        // 单键只消费一位数字，剩下的数字继续成组。
                        controller.computeCandidates().map { it.pos }.distinct() shouldBe listOf(1)
                        controller.computeCandidates().map { it.pinYin } shouldBe listOf("d", "e", "f")
                    }
                } finally {
                    controller.destroy()
                    rime.destroy()
                }
            }
        }

        "t9 combo model is not used for non-t9 layouts" {
            val rime = FakeRime()
            val layout = PinyinSelectorLayout.forKeys("26", PinyinSelectorScheme.FLYPY)
            val controller =
                PinyinSelectorController(
                    rime.session,
                    layout,
                    layoutProvider = { layout },
                    codeDisplayModeProvider = { CodeDisplayMode.SHUANGPIN },
                )
            try {
                type(controller, rime, "83")
                controller.computeCandidates().shouldBeEmpty()
                val token = PinyinSelectorController.PinYinToken(0, "8", "t")
                controller.onSelectPinyin(token.pos, token.raw, token.pinYin)
                rime.raw shouldBe "83"
                rime.rawSetCount shouldBe 0
            } finally {
                controller.destroy()
                rime.destroy()
            }
        }

        "original display keeps the legacy sidebar model and ignores accurate preedit" {
            val rime = FakeRime()
            val layout = PinyinSelectorLayout.T9_FLYPY
            val controller =
                PinyinSelectorController(
                    rime.session,
                    layout,
                    layoutProvider = { layout },
                    codeDisplayModeProvider = { CodeDisplayMode.ORIGINAL },
                )
            try {
                type(controller, rime, "45")
                val before = controller.computeCandidates()
                before.any { it.pinYin == "han" } shouldBe true
                rime.compose("quan bu")
                controller.computeCandidates() shouldBe before
            } finally {
                controller.destroy()
                rime.destroy()
            }
        }
    })
