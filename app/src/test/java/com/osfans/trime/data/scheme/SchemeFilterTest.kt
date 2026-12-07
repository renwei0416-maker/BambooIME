/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.scheme

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

class SchemeFilterTest : StringSpec({
    val filter = SchemeFilter()

    "保留方案真正需要的文件" {
        filter.keep("default.yaml") shouldBe true
        filter.keep("cn_dicts/base.dict.yaml") shouldBe true
        filter.keep("others/select.yaml") shouldBe true
        filter.keep("demo.schema.yaml") shouldBe true
    }

    "排除应用的方案选择文件，避免上游覆盖" {
        filter.keep("default.custom.yaml") shouldBe false
    }

    "排除隐藏文件与目录" {
        filter.keep(".github/workflows/ci.yml") shouldBe false
        filter.keep(".git/HEAD") shouldBe false
        filter.keep(".bamboo-scheme.json") shouldBe false
        filter.keep(".staging/x.yaml") shouldBe false
    }

    "排除全局噪音目录" {
        filter.keep("build/x.yaml") shouldBe false
        filter.keep("docs/x.yaml") shouldBe false
        filter.keep("program/x.yaml") shouldBe false
        filter.keep("recipes/x.yaml") shouldBe false
        filter.keep("test/x.yaml") shouldBe false
    }

    "排除全局噪音文件" {
        filter.keep("README.md") shouldBe false
        filter.keep("logo.png") shouldBe false
        filter.keep("plum.exe") shouldBe false
        filter.keep("weasel.custom.yaml") shouldBe false
        filter.keep("squirrel.yaml") shouldBe false
        filter.keep("LICENSE") shouldBe false
        filter.keep("CHANGELOG.md") shouldBe false
    }

    "others 目录只保留 yaml" {
        filter.keep("others/维基频.txt") shouldBe false
        filter.keep("others/zhihu.bin") shouldBe false
        filter.keep("others/a.yaml") shouldBe true
    }

    "方案自定义 exclude 生效" {
        val custom = SchemeFilter(listOf("others/**", "themes/**", "*.ico"))
        custom.keep("others/a.yaml") shouldBe false
        custom.keep("themes/a.yaml") shouldBe false
        custom.keep("app.ico") shouldBe false
        custom.keep("cn_dicts/base.dict.yaml") shouldBe true
    }

    "无斜杠的模式按文件名匹配，带斜杠按完整路径匹配" {
        val custom = SchemeFilter(listOf("*.txt", "dicts/special.yaml"))
        custom.keep("cn_dicts/base.txt") shouldBe false
        custom.keep("dicts/special.yaml") shouldBe false
        custom.keep("other/special.yaml") shouldBe true
    }

    "反斜杠路径与首尾斜杠会被规范化" {
        filter.keep("\\cn_dicts\\base.dict.yaml") shouldBe true
        filter.keep("/default.yaml/") shouldBe true
        filter.keep("   ") shouldBe false
    }
})
