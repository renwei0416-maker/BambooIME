/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.base

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import java.io.File
import java.nio.file.Files

class ThemeMediaMarkerTest :
    StringSpec({
        "确保主题目录存在并写入空的 .nomedia 标记" {
            val directory = File(Files.createTempDirectory("theme-marker").toFile(), "themes")

            ThemeMediaMarker.ensure(directory) shouldBe directory

            directory.isDirectory shouldBe true
            directory.resolve(".nomedia").let {
                it.isFile shouldBe true
                it.length() shouldBe 0L
            }
        }

        "已有的 .nomedia 不会被覆盖" {
            val directory = Files.createTempDirectory("theme-marker-existing").toFile()
            val marker = directory.resolve(".nomedia").apply { writeText("keep\n") }

            ThemeMediaMarker.ensure(directory)

            marker.readText() shouldBe "keep\n"
        }
    })
