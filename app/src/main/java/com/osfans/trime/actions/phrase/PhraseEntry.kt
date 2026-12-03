/*
 * SPDX-FileCopyrightText: 2026 BambooIME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.actions.phrase

/**
 * 一条自定义短语。
 *
 * 文件格式：`内容<TAB>编码[<TAB>权重]`，例如 `奥比克	abk`、`又是	yzui	3`。
 *
 * - [code] 统一转小写后匹配（rime 的原始输入就是小写字母，双拼/全拼都一样）。
 * - [weight] 只决定**同编码的多条短语**谁在前面，不参与和 rime 自己候选的比较；
 *   短语永远在最前，权重越大越靠前，缺省为 0。
 */
data class PhraseEntry(
    val text: String,
    val code: String,
    val weight: Int = 0,
)
