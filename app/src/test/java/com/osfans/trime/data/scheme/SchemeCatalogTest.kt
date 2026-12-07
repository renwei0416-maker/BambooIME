/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.scheme

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe

class SchemeCatalogTest : StringSpec({
    val json = """
        {
          "version": 1,
          "updatedAt": "2026-12-06",
          "schemes": [
            {
              "id": "rime-ice",
              "name": "雾凇拼音",
              "repo": "iDvel/rime-ice",
              "branch": "main",
              "exclude": ["others/**", "*.png"],
              "estSize": 48,
              "note": "维护活跃"
            },
            {
              "id": "rime-wanxiang",
              "name": "万象拼音",
              "repo": "amzxyz/rime-wanxiang",
              "branch": "wanxiang",
              "type": "release",
              "release": "always",
              "synthesizeDefault": true,
              "schemaList": ["wanxiang", "wanxiang_hanxin"]
            }
          ]
        }
    """.trimIndent()

    "解析清单并填入默认值" {
        val entries = SchemeCatalog.parse(json)

        entries.map { it.id } shouldContainExactly listOf("rime-ice", "rime-wanxiang")
        val ice = entries.first()
        ice.type shouldBe "git"
        ice.isRelease shouldBe false
        ice.root shouldBe ""
        ice.release shouldBe "auto"
        ice.synthesizeDefault shouldBe false
        ice.schemaList shouldBe emptyList()
        ice.estSize shouldBe 48
    }

    "release 类型与变体字段" {
        val wanxiang = SchemeCatalog.parse(json).first { it.id == "rime-wanxiang" }
        wanxiang.isRelease shouldBe true
        wanxiang.release shouldBe "always"
        wanxiang.synthesizeDefault shouldBe true
        wanxiang.schemaList shouldContainExactly listOf("wanxiang", "wanxiang_hanxin")
        wanxiang.host shouldBe "github.com"
    }

    "exclude 转换成过滤器" {
        val ice = SchemeCatalog.parse(json).first()
        ice.filter().keep("others/a.yaml") shouldBe false
        ice.filter().keep("logo.png") shouldBe false
        ice.filter().keep("cn_dicts/base.dict.yaml") shouldBe true
    }

    "git 源带上仓库、分支与子目录" {
        val source = SchemeCatalog.parse(json).first().gitSource()
        source.repo shouldBe "iDvel/rime-ice"
        source.branch shouldBe "main"
        source.root shouldBe ""
        source.toManifestSource().type shouldBe "git"
    }

    "未知字段被忽略，空清单不报错" {
        SchemeCatalog.parse("""{"version":2,"schemes":[{"id":"x","future":true}]}""")
            .single().id shouldBe "x"
        SchemeCatalog.parse("""{"schemes":[]}""") shouldBe emptyList()
    }
})
