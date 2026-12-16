// SPDX-FileCopyrightText: 2026 BambooIME contributors
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.core

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/**
 * 主线程读运行时选项的决策：缓存优先；部署/重启期间不同步读 rime-main。
 */
class RuntimeOptionCacheTest :
    StringSpec({
        "缓存命中时直接用缓存值，不再调用读取器" {
            var reads = 0
            resolveRuntimeOption(
                cached = true,
                deploying = false,
                default = false,
                reader = { reads++; false },
            ) shouldBe true
            resolveRuntimeOption(
                cached = false,
                deploying = true,
                default = true,
                reader = { reads++; true },
            ) shouldBe false
            reads shouldBe 0
        }

        "缓存未命中且部署/重启中时返回默认值，不调用读取器" {
            var reads = 0
            resolveRuntimeOption(
                cached = null,
                deploying = true,
                default = false,
                reader = { reads++; true },
            ) shouldBe false
            resolveRuntimeOption(
                cached = null,
                deploying = true,
                default = true,
                reader = { reads++; false },
            ) shouldBe true
            reads shouldBe 0
        }

        "缓存未命中且引擎空闲时同步读一次" {
            var reads = 0
            resolveRuntimeOption(
                cached = null,
                deploying = false,
                default = false,
                reader = { reads++; true },
            ) shouldBe true
            resolveRuntimeOption(
                cached = null,
                deploying = false,
                default = true,
                reader = { reads++; false },
            ) shouldBe false
            reads shouldBe 2
        }

        "读取器抛异常时返回默认值" {
            resolveRuntimeOption(
                cached = null,
                deploying = false,
                default = true,
                reader = { error("boom") },
            ) shouldBe true
        }

        "选项缓存可以写入、读取和清空" {
            RuntimeOptionCache.clear()
            RuntimeOptionCache.get("_hide_key_symbol") shouldBe null
            RuntimeOptionCache.put("_hide_key_symbol", true)
            RuntimeOptionCache.get("_hide_key_symbol") shouldBe true
            RuntimeOptionCache.put("_hide_key_symbol", false)
            RuntimeOptionCache.get("_hide_key_symbol") shouldBe false
            RuntimeOptionCache.clear()
            RuntimeOptionCache.get("_hide_key_symbol") shouldBe null
        }
    })
