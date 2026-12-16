// SPDX-FileCopyrightText: 2026 BambooIME contributors
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.actions.wanxiang

import com.osfans.trime.data.packaging.CustomSignature
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/**
 * 内容没变时不重复写 custom：只刷新 `customization:` 里的 `modified_time`
 * 不算改动，否则 librime 会按文件时间判定源文件变化而重建 workspace。
 */
class WanxiangManagedWriteTest :
    StringSpec({
        val body = "patch:\n  schema_list:\n    - schema: wanxiang"

        "default.custom 只有签名时间变化时视为未改动" {
            val old = "customization:\n  modified_time: \"Sat Nov 15 08:12:00 2026\"\n$body"
            val next = "customization:\n  modified_time: \"Sun Nov 16 09:13:01 2026\"\n$body"
            (old == next) shouldBe false
            WanxiangCustom.isUnchangedManagedWrite("default.custom.yaml", old, next) shouldBe true
        }

        "default.custom 正文变化时视为有改动" {
            val old = CustomSignature.apply(body)
            val changed = "patch:\n  schema_list:\n    - schema: wanxiang_pro"
            WanxiangCustom.isUnchangedManagedWrite("default.custom.yaml", old, changed) shouldBe false
        }

        "default.custom 没有签名块的老文件需要补写一次" {
            WanxiangCustom.isUnchangedManagedWrite("default.custom.yaml", body, body) shouldBe false
        }

        "其他 custom 文件整文相同才算未改动" {
            WanxiangCustom.isUnchangedManagedWrite("wanxiang.custom.yaml", body, body) shouldBe true
            WanxiangCustom.isUnchangedManagedWrite("wanxiang.custom.yaml", body, "$body\n# changed") shouldBe false
        }

        "磁盘上没有文件时总是写入" {
            WanxiangCustom.isUnchangedManagedWrite("default.custom.yaml", null, body) shouldBe false
            WanxiangCustom.isUnchangedManagedWrite("wanxiang.custom.yaml", null, body) shouldBe false
        }

        "strip 去掉签名块并保留正文，hasSignature 识别顶层签名" {
            val signed = CustomSignature.apply(body)
            CustomSignature.hasSignature(signed) shouldBe true
            CustomSignature.hasSignature(body) shouldBe false
            CustomSignature.strip(signed) shouldBe body
            CustomSignature.strip(body) shouldBe body
        }

        "strip 不误删缩进的 customization 子行" {
            val text = "customization:\n  distribution_code_name: bambooime\npatch:\n  schema_list:\n    - schema: wanxiang"
            CustomSignature.strip(text) shouldBe "patch:\n  schema_list:\n    - schema: wanxiang"
        }
    })
