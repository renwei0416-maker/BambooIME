package com.osfans.trime.core

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import java.io.File
import java.nio.file.Files

/**
 * 定向部署后必须把 user.yaml 的 var/last_build_time 推进到当前时间，否则 librime
 * 的 DetectModifications 会在下一次引擎启动（切走再切回输入法）时把刚写的
 * `<schema>.custom.yaml` 当成未部署的改动，重复触发整机部署。
 */
class WorkspaceBuildTimeTest :
    StringSpec({
        fun tempDir(): File = Files.createTempDirectory("workspace-build-time-test").toFile()

        fun withTempDir(block: (File) -> Unit) {
            val dir = tempDir()
            try {
                block(dir)
            } finally {
                dir.deleteRecursively()
            }
        }

        val realisticUserYaml =
            """
            var:
              last_build_time: 1700000000
              option:
                full_pinyin: true
                ascii_mode: false
              previously_selected_schema: wanxiang_pro
              schema_access_time:
                wanxiang_pro: 1700000123
            other:
              keep: "值"
              list:
                - a
                - b
            """.trimIndent()

        "markBuilt advances last_build_time and keeps the rest of user.yaml" {
            withTempDir { dir ->
                val file = File(dir, WorkspaceBuildTime.FILE_NAME)
                file.writeText(realisticUserYaml)

                WorkspaceBuildTime.markBuilt(file, nowSeconds = 1800000000L) shouldBe true

                WorkspaceBuildTime.readLastBuildTime(file) shouldBe 1800000000L
                val text = file.readText()
                text shouldContain "previously_selected_schema: wanxiang_pro"
                text shouldContain "full_pinyin: true"
                text shouldContain "ascii_mode: false"
                text shouldContain "wanxiang_pro: 1700000123"
                text shouldContain "keep:"
                // 仍是 librime 能读回的 YAML，而不是把文件写坏成纯文本。
                val reloaded = org.yaml.snakeyaml.Yaml().load<Map<*, *>>(text)
                val varMap = reloaded["var"] as Map<*, *>
                (varMap["last_build_time"] as Number).toLong() shouldBe 1800000000L
                (varMap["option"] as Map<*, *>)["full_pinyin"] shouldBe true
                (reloaded["other"] as Map<*, *>)["keep"] shouldBe "值"
            }
        }

        "markBuilt creates var and last_build_time when var is missing" {
            withTempDir { dir ->
                val file = File(dir, WorkspaceBuildTime.FILE_NAME)
                file.writeText("other:\n  keep: 1\n")

                WorkspaceBuildTime.markBuilt(file, nowSeconds = 1800000000L) shouldBe true

                WorkspaceBuildTime.readLastBuildTime(file) shouldBe 1800000000L
                file.readText() shouldContain "keep: 1"
            }
        }

        "clock rollback never lowers the existing watermark" {
            withTempDir { dir ->
                val file = File(dir, WorkspaceBuildTime.FILE_NAME)
                file.writeText("var:\n  last_build_time: 1900000000\n")

                WorkspaceBuildTime.markBuilt(file, nowSeconds = 1800000000L) shouldBe true

                WorkspaceBuildTime.readLastBuildTime(file) shouldBe 1900000000L
            }
        }

        "missing user.yaml is not created so librime can still do its first deploy" {
            withTempDir { dir ->
                val file = File(dir, WorkspaceBuildTime.FILE_NAME)

                WorkspaceBuildTime.markBuilt(file, nowSeconds = 1800000000L) shouldBe false

                file.exists() shouldBe false
                WorkspaceBuildTime.readLastBuildTime(file) shouldBe null
            }
        }

        "unparseable user.yaml is left untouched" {
            withTempDir { dir ->
                val file = File(dir, WorkspaceBuildTime.FILE_NAME)
                val broken = "var:\n  last_build_time: [unclosed\n"
                file.writeText(broken)

                WorkspaceBuildTime.markBuilt(file, nowSeconds = 1800000000L) shouldBe false

                file.readText() shouldBe broken
            }
        }

        "readLastBuildTime returns null when the field is absent" {
            withTempDir { dir ->
                val file = File(dir, WorkspaceBuildTime.FILE_NAME)
                file.writeText("var:\n  previously_selected_schema: wanxiang_pro\n")

                WorkspaceBuildTime.readLastBuildTime(file) shouldBe null
            }
        }
    })
