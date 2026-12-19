// SPDX-FileCopyrightText: 2026 BambooIME contributors
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.actions

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class SchemaRedeployTest :
    StringSpec({
        "共享锁让第二个写盘部署等第一个完成后再进入" {
            runBlocking {
                val firstEntered = CompletableDeferred<Unit>()
                val releaseFirst = CompletableDeferred<Unit>()
                val order = mutableListOf<String>()

                val first =
                    launch(Dispatchers.Default) {
                        SchemaRedeploy.serialized {
                            order += "first-start"
                            firstEntered.complete(Unit)
                            releaseFirst.await()
                            order += "first-end"
                        }
                    }
                firstEntered.await()
                val second =
                    launch(Dispatchers.Default) {
                        SchemaRedeploy.serialized { order += "second-start" }
                    }
                // 第二个任务已启动，但锁还在第一个任务手里，不能先写。
                delay(100)
                order shouldBe listOf("first-start")

                releaseFirst.complete(Unit)
                first.join()
                second.join()
                order shouldBe listOf("first-start", "first-end", "second-start")
            }
        }

        "只有定向重载成功或完整重启收到部署完成才算已部署" {
            SchemaRedeploy.Outcome.TARGETED.deployed shouldBe true
            SchemaRedeploy.Outcome.RESTARTED.deployed shouldBe true
            SchemaRedeploy.Outcome.FAILED.deployed shouldBe false
            SchemaRedeploy.Outcome.WRITE_FAILED.deployed shouldBe false
        }

        "引擎正在部署时不能切到定向重载，即使方案与活动包都匹配" {
            canUseTargetedDeploy(
                currentSchemaId = "wanxiang",
                targetSchemaId = "wanxiang",
                activePackageId = "wanxiang-base",
                targetPackageId = "wanxiang-base",
                engineBusy = false,
            ) shouldBe true
            canUseTargetedDeploy(
                currentSchemaId = "wanxiang",
                targetSchemaId = "wanxiang",
                activePackageId = "wanxiang-base",
                targetPackageId = "wanxiang-base",
                engineBusy = true,
            ) shouldBe false
        }

        "源方案文件不存在时不能定向重载" {
            canUseTargetedDeploy(
                currentSchemaId = "wanxiang",
                targetSchemaId = "wanxiang",
                activePackageId = "wanxiang-base",
                targetPackageId = "wanxiang-base",
                schemaFileExists = true,
            ) shouldBe true
            canUseTargetedDeploy(
                currentSchemaId = "wanxiang",
                targetSchemaId = "wanxiang",
                activePackageId = "wanxiang-base",
                targetPackageId = "wanxiang-base",
                schemaFileExists = false,
            ) shouldBe false
        }

        "定向成功不回退，定向失败时只回退一次并按回退结果返回" {
            runBlocking {
                var targetedCalls = 0
                var fallbackCalls = 0

                val success =
                    redeployWithFallback(
                        canTarget = { true },
                        targeted = {
                            targetedCalls++
                            true
                        },
                        fallback = {
                            fallbackCalls++
                            SchemaRedeploy.Outcome.FAILED
                        },
                    )
                success shouldBe SchemaRedeploy.Outcome.TARGETED
                targetedCalls shouldBe 1
                fallbackCalls shouldBe 0

                val rejected =
                    redeployWithFallback(
                        canTarget = { true },
                        targeted = {
                            targetedCalls++
                            false
                        },
                        fallback = {
                            fallbackCalls++
                            SchemaRedeploy.Outcome.RESTARTED
                        },
                    )
                rejected shouldBe SchemaRedeploy.Outcome.RESTARTED
                targetedCalls shouldBe 2
                fallbackCalls shouldBe 1
            }
        }

        "定向抛异常时只回退一次；不满足前提时不尝试定向" {
            runBlocking {
                var targetedCalls = 0
                var fallbackCalls = 0
                var failures = 0

                val failed =
                    redeployWithFallback(
                        canTarget = { true },
                        onTargetFailure = { failures++ },
                        targeted = {
                            targetedCalls++
                            error("定向部署异常")
                        },
                        fallback = {
                            fallbackCalls++
                            SchemaRedeploy.Outcome.FAILED
                        },
                    )
                failed shouldBe SchemaRedeploy.Outcome.FAILED
                targetedCalls shouldBe 1
                fallbackCalls shouldBe 1
                failures shouldBe 1

                val skipped =
                    redeployWithFallback(
                        canTarget = { false },
                        targeted = {
                            targetedCalls++
                            true
                        },
                        fallback = {
                            fallbackCalls++
                            SchemaRedeploy.Outcome.RESTARTED
                        },
                    )
                skipped shouldBe SchemaRedeploy.Outcome.RESTARTED
                targetedCalls shouldBe 1
                fallbackCalls shouldBe 2
            }
        }

        "完整重启只有在重启成功且收到部署完成时才算已部署" {
            restartOutcome(restarted = true, deployState = true) shouldBe
                SchemaRedeploy.Outcome.RESTARTED
            restartOutcome(restarted = true, deployState = false) shouldBe SchemaRedeploy.Outcome.FAILED
            restartOutcome(restarted = true, deployState = null) shouldBe SchemaRedeploy.Outcome.FAILED
            restartOutcome(restarted = false, deployState = true) shouldBe SchemaRedeploy.Outcome.FAILED
            restartOutcome(restarted = false, deployState = null) shouldBe SchemaRedeploy.Outcome.FAILED
        }

        "共享锁在前一个写盘部署抛异常后仍会释放" {
            runBlocking {
                val firstEntered = CompletableDeferred<Unit>()
                val releaseFirst = CompletableDeferred<Unit>()
                val order = mutableListOf<String>()

                val first =
                    launch(Dispatchers.Default) {
                        runCatching {
                            SchemaRedeploy.serialized {
                                order += "first-start"
                                firstEntered.complete(Unit)
                                releaseFirst.await()
                                error("写入失败")
                            }
                        }
                    }
                firstEntered.await()
                val second =
                    launch(Dispatchers.Default) {
                        SchemaRedeploy.serialized { order += "second-start" }
                    }
                delay(100)
                order shouldBe listOf("first-start")

                releaseFirst.complete(Unit)
                first.join()
                second.join()
                order shouldBe listOf("first-start", "second-start")
            }
        }

        "等待方取消不会中断已入队的写入与部署" {
            runBlocking {
                val firstEntered = CompletableDeferred<Unit>()
                val releaseFirst = CompletableDeferred<Unit>()
                val order = mutableListOf<String>()

                val first =
                    launch(Dispatchers.Default) {
                        SchemaRedeploy.serialized {
                            firstEntered.complete(Unit)
                            releaseFirst.await()
                        }
                    }
                firstEntered.await()
                val dropped =
                    launch(Dispatchers.Default) {
                        SchemaRedeploy.serialized { order += "queued" }
                    }
                delay(100)
                dropped.cancel()
                dropped.join()
                releaseFirst.complete(Unit)
                withTimeout(5000) {
                    SchemaRedeploy.serialized { order += "drain" }
                }
                first.join()
                order shouldBe listOf("queued", "drain")
            }
        }

        "部署提示只在对应终态自动收起" {
            try {
                RedeployStatus.phase.value shouldBe RedeployStatus.Phase.IDLE
                RedeployStatus.begin()
                RedeployStatus.phase.value shouldBe RedeployStatus.Phase.DEPLOYING
                RedeployStatus.finish(deployed = true)
                RedeployStatus.phase.value shouldBe RedeployStatus.Phase.DONE
                RedeployStatus.dismiss(RedeployStatus.Phase.DEPLOYING)
                RedeployStatus.phase.value shouldBe RedeployStatus.Phase.DONE
                RedeployStatus.dismiss(RedeployStatus.Phase.DONE)
                RedeployStatus.phase.value shouldBe RedeployStatus.Phase.IDLE

                RedeployStatus.begin()
                RedeployStatus.finish(deployed = false)
                RedeployStatus.phase.value shouldBe RedeployStatus.Phase.FAILED
                RedeployStatus.dismiss(RedeployStatus.Phase.DONE)
                RedeployStatus.phase.value shouldBe RedeployStatus.Phase.FAILED
                RedeployStatus.dismiss(RedeployStatus.Phase.FAILED)
                RedeployStatus.phase.value shouldBe RedeployStatus.Phase.IDLE
            } finally {
                RedeployStatus.dismiss(RedeployStatus.Phase.DONE)
                RedeployStatus.dismiss(RedeployStatus.Phase.FAILED)
            }
        }
    })
