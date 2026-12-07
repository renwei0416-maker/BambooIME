/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.scheme

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe

class SchemeMirrorTest : StringSpec({
    val raw = "https://raw.githubusercontent.com/o/r/main/default.yaml"

    "关闭镜像时只给原始地址" {
        SchemeMirror.candidates(raw, enabled = false) shouldContainExactly listOf(raw)
    }

    "开启镜像时先镜像后原始地址" {
        SchemeMirror.candidates(raw, enabled = true, prefixes = listOf("https://ghfast.top/", "https://gh-proxy.com/")) shouldContainExactly
            listOf("https://ghfast.top/$raw", "https://gh-proxy.com/$raw", raw)
    }

    "空前缀不会重复原始地址" {
        SchemeMirror.candidates(raw, enabled = true, prefixes = listOf("", "https://m/")) shouldContainExactly
            listOf("https://m/$raw", raw)
    }

    "空地址返回空列表" {
        SchemeMirror.candidates("   ", enabled = true) shouldBe emptyList()
    }

    "地址两端空白会被裁掉" {
        SchemeMirror.candidates("  $raw  ", enabled = false) shouldContainExactly listOf(raw)
    }
})
