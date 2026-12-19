/*
 * SPDX-FileCopyrightText: 2026 BambooIME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.common

import android.content.Context
import android.util.AttributeSet
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

class DeployStatusBannerTest :
    StringSpec({
        "提供布局注入所需的 Context AttributeSet 构造函数" {
            val parameterTypes =
                DeployStatusBanner::class.java.constructors.map { it.parameterTypes.toList() }

            (listOf(Context::class.java, AttributeSet::class.java) in parameterTypes) shouldBe true
        }
    })
