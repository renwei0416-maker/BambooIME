/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.scheme

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

class SchemeHostTest : StringSpec({
    "GitHub 与 Gitee 的 raw 地址不同" {
        SchemeHost.GITHUB.rawUrl("o/r", "main", "a/b.yaml") shouldBe
            "https://raw.githubusercontent.com/o/r/main/a/b.yaml"
        SchemeHost.GITEE.rawUrl("o/r", "main", "a/b.yaml") shouldBe
            "https://gitee.com/o/r/raw/main/a/b.yaml"
    }

    "raw 地址逐段编码中文与空格" {
        SchemeHost.GITHUB.rawUrl("o/r", "feature/新分支", "cn_dicts/词典 1.yaml") shouldBe
            "https://raw.githubusercontent.com/o/r/feature%2F%E6%96%B0%E5%88%86%E6%94%AF/" +
            "cn_dicts/%E8%AF%8D%E5%85%B8%201.yaml"
    }

    "tree 与 releases 地址带 API 前缀" {
        SchemeHost.GITHUB.treeUrl("o/r", "main") shouldBe
            "https://api.github.com/repos/o/r/git/trees/main?recursive=1"
        SchemeHost.GITEE.treeUrl("o/r", "main") shouldBe
            "https://gitee.com/api/v5/repos/o/r/git/trees/main?recursive=1"
        SchemeHost.GITHUB.releasesUrl("o/r", 30) shouldBe
            "https://api.github.com/repos/o/r/releases?per_page=30"
        SchemeHost.GITEE.releasesUrl("o/r", 10) shouldBe
            "https://gitee.com/api/v5/repos/o/r/releases?per_page=10"
        SchemeHost.GITEE.repoUrl("o/r") shouldBe "https://gitee.com/api/v5/repos/o/r"
    }

    "主机解析接受 id、枚举名与空值" {
        SchemeHost.of("gitee.com") shouldBe SchemeHost.GITEE
        SchemeHost.of("GITHUB") shouldBe SchemeHost.GITHUB
        SchemeHost.of("GitHub") shouldBe SchemeHost.GITHUB
        SchemeHost.of(null) shouldBe SchemeHost.GITHUB
        SchemeHost.of("") shouldBe SchemeHost.GITHUB
        SchemeHost.of("gitlab.com") shouldBe SchemeHost.GITHUB
    }

    "从用户输入的 URL 识别主机" {
        SchemeHost.detect("https://gitee.com/o/r") shouldBe SchemeHost.GITEE
        SchemeHost.detect("GITEE.COM/o/r") shouldBe SchemeHost.GITEE
        SchemeHost.detect("https://github.com/o/r") shouldBe SchemeHost.GITHUB
        SchemeHost.detect("o/r") shouldBe SchemeHost.GITHUB
    }

    "只有 GitHub 可以套镜像" {
        SchemeHost.GITHUB.mirrorable shouldBe true
        SchemeHost.GITEE.mirrorable shouldBe false
    }
})
