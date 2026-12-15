/*
 * SPDX-FileCopyrightText: 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.actions.bamboo

import android.view.inputmethod.InputConnection
import com.osfans.trime.link.VoiceOverlayUiBridge
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import java.lang.reflect.Proxy

class VoiceComposingTest :
    StringSpec({
        "writePreview records the actual string and retract clears only the composing preview" {
            VoiceComposing.reset()
            val token = VoiceComposing.beginSession()
            val fake = FakeConnection(body = "前文")

            VoiceComposing.writePreview(token, fake.ic, "你好")
            fake.text shouldBe "前文你好"
            fake.events shouldBe listOf("finish", "setComposing:你好")

            VoiceComposing.retract(token, fake.ic) shouldBe true
            fake.text shouldBe "前文"
            fake.events shouldBe listOf(
                "finish",
                "setComposing:你好",
                "setComposing:",
                "finish",
            )
            fake.events.filter { it.startsWith("delete") }.shouldBeEmpty()
            // 第二次撤回无事可做，绝不能再去删一次正文。
            VoiceComposing.retract(token, fake.ic) shouldBe false
        }

        "retract preserves earlier committed text even if delete ignores composing" {
            VoiceComposing.reset()
            val token = VoiceComposing.beginSession()
            val fake = FakeConnection(body = "前文", autoCommitPreview = true)

            VoiceComposing.writePreview(token, fake.ic, "你好")
            fake.body shouldBe "前文你好"
            VoiceComposing.retract(token, fake.ic) shouldBe true
            // 预览已被编辑器自动提交成正文：只清 composing，不再按长度删掉识别内容。
            fake.text shouldBe "前文你好"
            fake.composing shouldBe null
        }

        "first preview finishes leftover composing instead of replacing previous text" {
            VoiceComposing.reset()
            val token = VoiceComposing.beginSession()
            val fake = FakeConnection(body = "上一句", composing = "旧预览")

            VoiceComposing.writePreview(token, fake.ic, "新一句")
            fake.body shouldBe "上一句旧预览"
            fake.composing shouldBe "新一句"

            VoiceComposing.retract(token, fake.ic) shouldBe true
            fake.text shouldBe "上一句旧预览"
        }

        "retract keeps body text when the editor was modified by the user" {
            VoiceComposing.reset()
            val token = VoiceComposing.beginSession()
            val fake = FakeConnection(body = "前文")

            VoiceComposing.writePreview(token, fake.ic, "你好")
            // 用户/编辑器在光标前改过内容：只清组合区，不按旧基线删正文。
            fake.body = "前文别的"
            VoiceComposing.retract(token, fake.ic) shouldBe true
            fake.text shouldBe "前文别的"
        }

        "empty preview writes nothing and retract is a no-op" {
            VoiceComposing.reset()
            val token = VoiceComposing.beginSession()
            val fake = FakeConnection()
            VoiceComposing.writePreview(token, fake.ic, "")
            fake.events.shouldBeEmpty()
            VoiceComposing.retract(token, fake.ic) shouldBe false
        }

        "settle commits final once when there was no preview" {
            VoiceComposing.reset()
            val token = VoiceComposing.beginSession()
            val fake = FakeConnection(body = "前文")

            VoiceComposing.settle(token, fake.ic, "你好") shouldBe "你好"
            fake.text shouldBe "前文你好"
            fake.events shouldBe listOf("finish", "commit:你好")
            VoiceComposing.isActive(token) shouldBe false
        }

        "settle keeps the displayed preview and only appends the final tail" {
            VoiceComposing.reset()
            val token = VoiceComposing.beginSession()
            val fake = FakeConnection(body = "前文")

            VoiceComposing.writePreview(token, fake.ic, "你好")
            VoiceComposing.settle(token, fake.ic, "你好世界") shouldBe "你好世界"
            fake.text shouldBe "前文你好世界"
            fake.events shouldBe listOf(
                "finish",
                "setComposing:你好",
                "finish",
                "commit:世界",
            )
            fake.events.filter { it.startsWith("delete") }.shouldBeEmpty()
            VoiceComposing.isActive(token) shouldBe false
        }

        "settle handles an auto-committed preview without duplicating it" {
            VoiceComposing.reset()
            val token = VoiceComposing.beginSession()
            val fake = FakeConnection(body = "前文", autoCommitPreview = true)

            VoiceComposing.writePreview(token, fake.ic, "你好")
            fake.body shouldBe "前文你好"
            VoiceComposing.settle(token, fake.ic, "你好世界") shouldBe "你好世界"
            fake.text shouldBe "前文你好世界"
            fake.events shouldBe listOf(
                "finish",
                "setComposing:你好",
                "finish",
                "commit:世界",
            )
        }

        "settle keeps the preview when the final text revises it" {
            VoiceComposing.reset()
            val token = VoiceComposing.beginSession()
            val fake = FakeConnection(body = "前文")

            VoiceComposing.writePreview(token, fake.ic, "你好")
            VoiceComposing.settle(token, fake.ic, "您好") shouldBe "你好"
            fake.text shouldBe "前文你好"
            fake.events shouldBe listOf("finish", "setComposing:你好", "finish")
            VoiceComposing.isActive(token) shouldBe false
        }

        "settle does nothing when the preview is no longer at the cursor" {
            VoiceComposing.reset()
            val token = VoiceComposing.beginSession()
            val fake = FakeConnection(body = "前文")

            VoiceComposing.writePreview(token, fake.ic, "你好")
            // 用户取消了组合区并改了正文，光标前不再是本会话的预览。
            fake.body = "前文别的"
            fake.composing = null
            val events = fake.events.toList()

            VoiceComposing.settle(token, fake.ic, "你好世界") shouldBe null
            fake.text shouldBe "前文别的"
            fake.events shouldBe events + listOf("finish")
            VoiceComposing.isActive(token) shouldBe false
        }

        "a stale session can neither write nor retract the current preview" {
            VoiceComposing.reset()
            val fake = FakeConnection(body = "前文")
            val oldToken = VoiceComposing.beginSession()
            VoiceComposing.writePreview(oldToken, fake.ic, "旧预览")
            fake.text shouldBe "前文旧预览"

            // 新会话开始时只会清掉旧会话的 composing 预览，并换发新令牌。
            val newToken = VoiceComposing.beginSession()
            fake.text shouldBe "前文"
            fake.events shouldBe listOf(
                "finish",
                "setComposing:旧预览",
                "setComposing:",
                "finish",
            )

            VoiceComposing.writePreview(newToken, fake.ic, "新预览")
            fake.text shouldBe "前文新预览"
            val eventsAfterNewPreview = fake.events.toList()

            // 旧会话迟到：写入被忽略，撤回/结束也碰不到新会话的预览。
            VoiceComposing.writePreview(oldToken, fake.ic, "旧会话迟到")
            VoiceComposing.retract(oldToken, fake.ic) shouldBe false
            VoiceComposing.endSession(oldToken, fake.ic) shouldBe false
            VoiceComposing.isActive(oldToken) shouldBe false
            VoiceComposing.isActive(newToken) shouldBe true
            fake.events shouldBe eventsAfterNewPreview
            fake.text shouldBe "前文新预览"

            // 只有当前会话能清掉自己的预览。
            VoiceComposing.retract(newToken, fake.ic) shouldBe true
            fake.text shouldBe "前文"
            fake.events shouldBe eventsAfterNewPreview + listOf(
                "setComposing:",
                "finish",
            )
        }

        "late preview from a stale session cannot replace the current session preview" {
            VoiceComposing.reset()
            val fake = FakeConnection(body = "前文")
            val oldToken = VoiceComposing.beginSession()
            VoiceComposing.writePreview(oldToken, fake.ic, "旧预览")
            val newToken = VoiceComposing.beginSession()
            VoiceComposing.writePreview(newToken, fake.ic, "新预览")

            // 旧会话回调迟到并尝试覆盖预览：新会话的预览必须原样保留。
            VoiceComposing.writePreview(oldToken, fake.ic, "旧会话迟到")
            fake.text shouldBe "前文新预览"

            VoiceComposing.retract(newToken, fake.ic) shouldBe true
            fake.text shouldBe "前文"
        }

        "endSession clears the session state so late writes are rejected" {
            VoiceComposing.reset()
            val token = VoiceComposing.beginSession()
            val fake = FakeConnection(body = "前文")
            VoiceComposing.writePreview(token, fake.ic, "你好")
            VoiceComposing.endSession(token, fake.ic) shouldBe true
            VoiceComposing.isActive(token) shouldBe false
            fake.text shouldBe "前文"

            val events = fake.events.toList()
            VoiceComposing.writePreview(token, fake.ic, "迟到")
            VoiceComposing.writePreview(token, fake.ic, "")
            VoiceComposing.retract(token, fake.ic) shouldBe false
            VoiceComposing.endSession(token, fake.ic) shouldBe false
            fake.events shouldBe events
        }

        "stale voice session cannot clear or overwrite the overlay of a new session" {
            VoiceOverlayUiBridge.clear()
            val events = mutableListOf<String>()
            VoiceOverlayUiBridge.onRecordingStarted = { events.add("start") }
            VoiceOverlayUiBridge.onAmplitude = { events.add("amp:$it") }
            VoiceOverlayUiBridge.onDone = { events.add("done") }

            VoiceComposing.reset()
            val oldToken = VoiceComposing.beginSession()
            val newToken = VoiceComposing.beginSession()
            VoiceOverlayUiBridge.bindSession(newToken)

            VoiceOverlayUiBridge.recordingStarted(oldToken)
            VoiceOverlayUiBridge.amplitude(oldToken, 0.5f)
            VoiceOverlayUiBridge.done(oldToken)
            events.shouldBeEmpty()

            VoiceOverlayUiBridge.amplitude(newToken, 0.7f)
            VoiceOverlayUiBridge.done(newToken)
            events shouldBe listOf("amp:0.7", "done")
            VoiceOverlayUiBridge.clear()
        }

        "VoiceFinalOnce delivers only one final per session" {
            val once = VoiceFinalOnce()
            once.claim() shouldBe true
            once.claim() shouldBe false
            once.reset()
            once.claim() shouldBe true
        }
    })

/**
 * 尽量模拟编辑框对组合区的常见口径：
 *  - `getTextBeforeCursor` 默认包含组合区；
 *  - `autoCommitPreview` 模拟编辑器自动把预览提交成正文。
 */
private class FakeConnection(
    body: String = "",
    composing: String? = null,
    private val autoCommitPreview: Boolean = false,
) {
    var body: String = body
    var composing: String? = composing
    val events = mutableListOf<String>()

    val text: String
        get() = body + (composing ?: "")

    val ic: InputConnection =
        Proxy.newProxyInstance(
            InputConnection::class.java.classLoader,
            arrayOf(InputConnection::class.java),
        ) { _, method, args ->
            when (method.name) {
                "getTextBeforeCursor" -> {
                    val n = args[0] as Int
                    text.takeLast(n)
                }
                "setComposingText" -> {
                    events += "setComposing:${args[0]}"
                    val newText = args[0] as CharSequence
                    if (autoCommitPreview) {
                        this@FakeConnection.body += newText
                        this@FakeConnection.composing = null
                    } else {
                        this@FakeConnection.composing = newText.toString()
                    }
                    true
                }
                "finishComposingText" -> {
                    events += "finish"
                    this@FakeConnection.composing?.let {
                        this@FakeConnection.body += it
                        this@FakeConnection.composing = null
                    }
                    true
                }
                "deleteSurroundingText" -> {
                    val n = args[0] as Int
                    events += "delete:$n,${args[1]}"
                    val current = text
                    val keep = (current.length - n).coerceAtLeast(0)
                    this@FakeConnection.body = current.substring(0, keep)
                    this@FakeConnection.composing = null
                    true
                }
                "commitText" -> {
                    events += "commit:${args[0]}"
                    this@FakeConnection.composing = null
                    this@FakeConnection.body += args[0] as CharSequence
                    true
                }
                else -> defaultValue(method.returnType)
            }
        } as InputConnection

    private fun defaultValue(type: Class<*>): Any? =
        when (type) {
            java.lang.Boolean.TYPE -> false
            java.lang.Integer.TYPE -> 0
            java.lang.Long.TYPE -> 0L
            java.lang.Float.TYPE -> 0f
            java.lang.Double.TYPE -> 0.0
            java.lang.Short.TYPE -> 0.toShort()
            java.lang.Byte.TYPE -> 0.toByte()
            java.lang.Character.TYPE -> '\u0000'
            else -> null
        }
}
