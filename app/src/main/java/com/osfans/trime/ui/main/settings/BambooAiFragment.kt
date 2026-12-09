/*
 * SPDX-FileCopyrightText: 2025 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main.settings

import android.content.Intent
import android.os.Bundle
import com.osfans.trime.actions.bamboo.AiMode
import com.osfans.trime.actions.bamboo.BambooPrefs
import com.osfans.trime.ui.common.BambooDialogs
import com.osfans.trime.ui.main.MainActivity
import com.osfans.trime.ui.main.NavigationRoute

/**
 * 「AI 助手」设置页：AI 服务、发送方式、模式与提示词。
 *
 * 从原「回退与AI」页拆出；回退设置仍在 [BambooActionFragment]，
 * 扩展总开关在「扩展」Tab 顶部公共卡里。
 */
class BambooAiFragment : BambooActionBaseFragment() {
    override fun onCreatePreferences(
        savedInstanceState: Bundle?,
        rootKey: String?,
    ) {
        preferenceScreen = preferenceManager.createPreferenceScreen(requireContext()).apply {
            val plan = restorePlan()

            addSwitch("启用 AI 模式", "输入触发码进入 AI 模式；关掉后触发码、组合键与双击都不再拦截", BambooPrefs.aiEnabled) {
                BambooPrefs.aiEnabled = it
            }

            addBambooCategory("连接与服务", "接口地址、模型与密钥") {
                addValue(
                    "接口地址",
                    BambooPrefs.aiBaseUrl.ifEmpty { "未设置" },
                    "例如 https://api.openai.com/v1",
                ) {
                    editText("接口地址", BambooPrefs.aiBaseUrl, hint = "https://api.openai.com/v1") {
                        BambooPrefs.aiBaseUrl = it
                        rebuild()
                    }
                }
                addValue(
                    "模型",
                    BambooPrefs.aiModel.ifEmpty { "未设置" },
                    "服务端支持的模型名，例如 gpt-4o-mini",
                ) {
                    editText("模型名", BambooPrefs.aiModel, hint = "gpt-4o-mini") {
                        BambooPrefs.aiModel = it
                        rebuild()
                    }
                }
                addValue(
                    "API Key",
                    if (BambooPrefs.aiApiKey.isEmpty()) "未设置" else "已设置 · ${BambooPrefs.aiApiKey.length} 位",
                    "只保存在本机 Android Keystore，不随备份外泄",
                ) {
                    editText("API Key", BambooPrefs.aiApiKey, password = true) {
                        BambooPrefs.aiApiKey = it
                        rebuild()
                    }
                }
                if (BambooPrefs.aiApiKey.isNotEmpty()) {
                    addValue("清除已保存的密钥", "清除", "换手机或怀疑泄露时点这里；清除后需重新填写") {
                        BambooDialogs.confirm(context, "清除 API Key？", "清除后需要重新填写才能继续使用 AI。", "清除") {
                            BambooPrefs.aiApiKey = ""
                            rebuild()
                        }
                    }
                }
            }

            addBambooCategory("发送与触发", "双击、组合键与发送内容") {
                addSwitch(
                    "双击发送键发送",
                    "在 AI 模式下连按两下「${BambooPrefs.aiSendKey}」发送",
                    BambooPrefs.aiDoubleTapEnabled,
                ) {
                    BambooPrefs.aiDoubleTapEnabled = it
                }
                addValue("双击键", BambooPrefs.aiSendKey, "双击这个键发送，仅上方开关打开时生效") {
                    editText("双击键", BambooPrefs.aiSendKey, hint = "/") {
                        BambooPrefs.aiSendKey = it
                        rebuild()
                    }
                }
                addValue("双击间隔", "${BambooPrefs.aiDoubleMs} 毫秒", "两次点击之间的最大间隔") {
                    editText("双击间隔（毫秒）", BambooPrefs.aiDoubleMs.toString(), numeric = true) {
                        it.toIntOrNull()?.let { n -> BambooPrefs.aiDoubleMs = n }
                        rebuild()
                    }
                }
                addSwitch(
                    "快捷组合键发送",
                    "按 ${BambooPrefs.aiCombo} 发送，主要给外接键盘",
                    BambooPrefs.aiComboEnabled,
                ) {
                    BambooPrefs.aiComboEnabled = it
                }
                addValue(
                    "AI 快捷组合键",
                    BambooPrefs.aiCombo,
                    "只对模拟按键/外接键盘有效；键位也可直接绑动作名 BambooAiSend",
                ) {
                    editText("AI 快捷组合键", BambooPrefs.aiCombo, hint = "ctrl+;") {
                        BambooPrefs.aiCombo = it
                        rebuild()
                    }
                }
                addSwitch(
                    "未进模式时也发默认模式",
                    "没进入任何 AI 模式时，组合键与剪贴板码发给默认的 ai; 模式",
                    BambooPrefs.aiFallbackDefault,
                ) {
                    BambooPrefs.aiFallbackDefault = it
                }
                addValue(
                    "退出 AI 模式",
                    BambooPrefs.aiExitCode.ifEmpty { "未设置" },
                    "再打一次进入时的 AI 码也能退出",
                ) {
                    editText("退出码", BambooPrefs.aiExitCode, hint = "例如 tc;") {
                        BambooPrefs.aiExitCode = it
                        rebuild()
                    }
                }
                addValue(
                    "发送剪贴板",
                    BambooPrefs.aiClipCode.ifEmpty { "未设置" },
                    "AI 模式下按一下就把剪贴板发给它",
                ) {
                    editText("剪贴板码", BambooPrefs.aiClipCode, hint = "例如 jt;") {
                        BambooPrefs.aiClipCode = it
                        rebuild()
                    }
                }
                addValue("发送内容", sourceLabel(), "决定发正在拼写的内容，还是上次上屏的内容") {
                    chooseSource()
                }
            }

            addBambooCategory("剪贴板转发", "把剪贴板内容发给当前模式") {
                addSwitch(
                    "剪贴板：快捷码生效",
                    "开＝打 ${BambooPrefs.aiClipCode} 就把剪贴板发给当前模式",
                    BambooPrefs.clipCodeEnabled,
                ) {
                    BambooPrefs.clipCodeEnabled = it
                }
                addSwitch(
                    "剪贴板：快捷组合键生效",
                    "开＝按下面的组合键把剪贴板发给当前模式",
                    BambooPrefs.clipComboEnabled,
                ) {
                    BambooPrefs.clipComboEnabled = it
                }
                addValue(
                    "剪贴板快捷组合键",
                    BambooPrefs.clipCombo,
                    "仅对外接键盘 / send: 绑定有效；也可直接用动作名 BambooAiClip",
                ) {
                    editText("剪贴板快捷组合键", BambooPrefs.clipCombo, hint = "ctrl+alt+;") {
                        BambooPrefs.clipCombo = it
                        rebuild()
                    }
                }
            }

            addBambooCategory("文本与输出", "按句切分与上屏方式") {
                addSwitch(
                    "非编码时只发结束符号之后",
                    "开＝按结束符号切开，只发最后一句；关＝发上一次上屏的整段",
                    BambooPrefs.aiSentenceOnly,
                ) {
                    BambooPrefs.aiSentenceOnly = it
                }
                addValue("结束符号", BambooPrefs.aiSentenceMarks, "中英标点都能断句") {
                    editText("结束符号", BambooPrefs.aiSentenceMarks, hint = "。？！!?") {
                        BambooPrefs.aiSentenceMarks = it
                        rebuild()
                    }
                }
                addSwitch(
                    "发送后丢弃拼写候选",
                    "开＝只上屏 AI 结果；关＝先把候选上屏再上屏结果",
                    BambooPrefs.aiDiscardComposition,
                ) {
                    BambooPrefs.aiDiscardComposition = it
                }
            }

            addBambooCategory("请求参数", "温度、长度与超时") {
                addValue("温度", BambooPrefs.aiTemperature.toString(), "0~2，越高越发散") {
                    editText("温度 0~2", BambooPrefs.aiTemperature.toString()) {
                        it.toFloatOrNull()?.let { f -> BambooPrefs.aiTemperature = f }
                        rebuild()
                    }
                }
                addValue("最大 token", BambooPrefs.aiMaxTokens.toString(), "单次回复的长度上限") {
                    editText("最大 token", BambooPrefs.aiMaxTokens.toString(), numeric = true) {
                        it.toIntOrNull()?.let { n -> BambooPrefs.aiMaxTokens = n }
                        rebuild()
                    }
                }
                addValue("超时", "${BambooPrefs.aiTimeoutMs / 1000} 秒", "请求超时即放弃，不影响继续输入") {
                    editText("超时（秒）", (BambooPrefs.aiTimeoutMs / 1000).toString(), numeric = true) {
                        (it.toIntOrNull()?.times(1000))?.let { ms -> BambooPrefs.aiTimeoutMs = ms }
                        rebuild()
                    }
                }
            }

            addBambooCategory("AI 模式与提示词", "每个模式一套提示词；再打一次同一个码就退出") {
                BambooPrefs.aiModes.forEach { mode ->
                    addValue(
                        "${mode.code}　${mode.name}",
                        "",
                        mode.prompt.replace('\n', ' ').take(48),
                    ) { editMode(mode) }
                }
                addValue("＋ 新增模式", "", "自定义快捷码、模式提示和提示词") {
                    editMode(AiMode("new;", "", ""), isNew = true)
                }
                addValue("恢复默认提示词", "", "把快捷码、模式提示和提示词都恢复成内置默认") {
                    BambooPrefs.aiModes = BambooPrefs.defaults()
                    rebuild()
                }
            }

            // 动作名（token）的完整总表在独立页「按键动作调用」，这里只留一个去处入口。
            addBambooCategory("相关设置", "键位写法和触发方式的说明") {
                addValue("动作名总表", "", "全部 token、写法和注意事项都在「按键动作调用」页") {
                    requireContext().startActivity(
                        Intent(requireContext(), MainActivity::class.java).apply {
                            putExtra(MainActivity.EXTRA_SETTINGS_ROUTE, NavigationRoute.BambooTokens)
                        },
                    )
                }
                addValue("和「快捷组合键」的关系", "", "键位绑定 vs 模拟按键，两条路互不影响") {
                    showComboVsToken()
                }
            }

            attachRestores(plan)
            addRestoreAll(plan, "只重置本页：AI 服务、发送方式、剪贴板、参数与提示词；回退与扩展总开关不受影响。")
        }
    }

    override fun onRestoreExtra() {
        BambooPrefs.aiModes = BambooPrefs.defaults()
    }

    private fun restorePlan(): Map<String, Pair<String, () -> Unit>> =
        linkedMapOf(
            "启用 AI 模式" to ("开" to { BambooPrefs.aiEnabled = true }),
            "接口地址" to (BambooPrefs.DEFAULT_AI_BASE_URL to { BambooPrefs.aiBaseUrl = BambooPrefs.DEFAULT_AI_BASE_URL }),
            "模型" to (BambooPrefs.DEFAULT_AI_MODEL to { BambooPrefs.aiModel = BambooPrefs.DEFAULT_AI_MODEL }),
            "双击发送键发送" to ("关" to { BambooPrefs.aiDoubleTapEnabled = false }),
            "快捷组合键发送" to ("开" to { BambooPrefs.aiComboEnabled = true }),
            "未进模式时也发默认模式" to ("开" to { BambooPrefs.aiFallbackDefault = true }),
            "AI 快捷组合键" to (BambooPrefs.DEFAULT_AI_COMBO to { BambooPrefs.aiCombo = BambooPrefs.DEFAULT_AI_COMBO }),
            "双击键" to ("/" to { BambooPrefs.aiSendKey = "/" }),
            "剪贴板：快捷码生效" to ("开" to { BambooPrefs.clipCodeEnabled = true }),
            "剪贴板：快捷组合键生效" to ("开" to { BambooPrefs.clipComboEnabled = true }),
            "剪贴板快捷组合键" to (BambooPrefs.DEFAULT_CLIP_COMBO to {
                BambooPrefs.clipCombo = BambooPrefs.DEFAULT_CLIP_COMBO
            }),
            "退出 AI 模式" to ("tc;" to { BambooPrefs.aiExitCode = "tc;" }),
            "发送剪贴板" to ("jt;" to { BambooPrefs.aiClipCode = "jt;" }),
            "发送内容" to ("自动" to { BambooPrefs.aiSource = BambooPrefs.SOURCE_AUTO }),
            "非编码时只发结束符号之后" to ("开" to { BambooPrefs.aiSentenceOnly = true }),
            "结束符号" to (BambooPrefs.DEFAULT_SENTENCE_MARKS to {
                BambooPrefs.aiSentenceMarks = BambooPrefs.DEFAULT_SENTENCE_MARKS
            }),
            "发送后丢弃拼写候选" to ("开" to { BambooPrefs.aiDiscardComposition = true }),
            "双击间隔" to ("1000 毫秒" to { BambooPrefs.aiDoubleMs = 1000 }),
            "温度" to ("0.7" to { BambooPrefs.aiTemperature = 0.7f }),
            "最大 token" to ("1024" to { BambooPrefs.aiMaxTokens = 1024 }),
            "超时" to ("30 秒" to { BambooPrefs.aiTimeoutMs = 30_000 }),
        )

    /** 「和快捷组合键的关系」：解释两条触发通路。 */
    private fun showComboVsToken() {
        val ctx = requireContext()
        val text =
            """
            触发 AI 有两条互不影响的路：

            【一】键位绑定（动作名，推荐）
              · 主题里把 token 直接写在键位上，例如
                swipe_up = "BambooAiSend"
              · 点下去就直接执行，跟「触发方式」里的开关无关；
              · 主题里回车键的上滑/右滑用的就是这条。

            【二】模拟按键（快捷组合键）
              · 键位上写 send: "Control+semicolon"，等于替用户按了 Ctrl+;，
                再由输入法识别成 AI 发送；
              · 只在「快捷组合键」里配的键有效，改了键位写法就对不上；
              · 主要给外接键盘 / 硬件键盘用，也可以给自定义键位留一条退路。

            两者最终调用的是同一个发送逻辑（同样的模式判定、
            同样的剪贴板取值、同样的上屏），只是入口不同。

            · 想改组合键：本页「AI 快捷组合键」「剪贴板快捷组合键」；
            · 「双击发送键发送」「快捷组合键发送」是两个独立开关，可以都关掉；
              都关掉之后，动作名和快捷码（如 lt;）照常可用 —— 它们不走这两条路；
            · 组合键保留主要是为了外接键盘；屏幕键位建议直接用动作名，
              这样以后改组合键也不会把键位搞失效。
            · 想用动作名：本页「动作名总表」里有全部可绑的名字。
            """.trimIndent()
        BambooDialogs.message(ctx, "组合键 vs 动作名", text)
    }

    private fun sourceLabel(): String =
        when (BambooPrefs.aiSource) {
            BambooPrefs.SOURCE_COMPOSITION -> "只用正在拼写的内容"
            BambooPrefs.SOURCE_COMMITTED -> "只用上次上屏的内容"
            else -> "自动：有拼写用拼写"
        }

    private fun chooseSource() {
        val ctx = requireContext()
        val options = arrayOf("有拼写用拼写，没有就用上次上屏", "只用正在拼写的内容", "只用上次上屏的内容")
        val values =
            arrayOf(
                BambooPrefs.SOURCE_AUTO,
                BambooPrefs.SOURCE_COMPOSITION,
                BambooPrefs.SOURCE_COMMITTED,
            )
        val checked = values.indexOf(BambooPrefs.aiSource).coerceAtLeast(0)
        BambooDialogs.choose(ctx, "发送内容", options.toList(), checked) { which ->
            BambooPrefs.aiSource = values[which]
            rebuild()
        }
    }
}
