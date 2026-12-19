/*
 * SPDX-FileCopyrightText: 2026 BambooIME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.actions

import com.osfans.trime.core.RimeMessage
import com.osfans.trime.daemon.RimeDaemon
import com.osfans.trime.data.packaging.SchemaPackageManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.io.File

/**
 * 把「各模块写自己的 custom patch」串行化，并在写完后用最短路径让引擎生效。
 *
 * 多个模块（布局同步、万象设置、IDS、NNLM、拼音纠错）都会改同一份 `*.custom.yaml`，
 * 写完还要部署。若各写各的、各部署各的，快连点或同时应用时会互相覆盖文件或并发重启。
 * 这里用一把协程锁盖住「写 → 部署结果确认」的整个窗口；各模块仍只改自己的节点。
 *
 * 部署优先走定向编译并重载当前方案（只重编这份方案，不重启引擎）。只有当前方案和活动包
 * 都与目标一致、引擎空闲且源方案文件存在时才可用；否则或失败时回退一次完整的引擎重启，避免把
 * 未生效的方案/文件状态误报成部署成功。
 *
 * 线程约束：本对象调用 [RimeDaemon.deploySchemaAndReload]/[RimeDaemon.restartRime] 时都会切到
 * IO；持锁后仍不得在 rime-main 线程里等待本锁（见 [serialized] 的调用方约束）。
 */
object SchemaRedeploy {
    /** [deployed] 为 true 表示本次写入已确认生效（定向重载成功或完整重启并收到部署完成）。 */
    enum class Outcome {
        TARGETED,
        RESTARTED,
        FAILED,
        WRITE_FAILED,
        ;

        val deployed: Boolean get() = this == TARGETED || this == RESTARTED
    }

    /** 跨模块共享的「写 custom → 部署」串行锁。 */
    private val gate = Mutex()

    /**
     * 写盘与部署在进程级作用域里排队执行。
     *
     * 设置页、输入法都可能先销毁；调用方协程取消只代表它不再等待结果，已经入队的写入和
     * 部署必须继续跑完，否则会留下写了一半的 custom 或没有生效的部署。
     */
    private val workerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * 在共享锁内执行 [block]；写盘与部署必须作为一个整体放在回调里。
     *
     * [block] 在进程级工作协程里运行，调用方取消不会打断它；等待结果的一方仍可取消。
     *
     * 持有本锁期间不得切到 rime-main 后同步等待（例如不要放到 `postRimeJob` 里），
     * 否则另一处正在 IO 上等部署完成、rime-main 又在等本锁时会互相卡死。
     */
    suspend fun <T> serialized(block: suspend () -> T): T {
        val result = CompletableDeferred<T>()
        workerScope.launch {
            try {
                result.complete(gate.withLock { block() })
            } catch (t: Throwable) {
                result.completeExceptionally(t)
            }
        }
        return result.await()
    }

    /**
     * 在共享锁内执行 [write] 并在其返回 true 后部署 [schemaId]。
     *
     * [write] 只负责改写 custom 与必要的活动包切换，不做部署；返回 false 表示未写入/已回滚，
     * 此时不触发任何引擎动作。[schemaFile] 是该方案在包目录里的源方案文件（定向部署的目标）。
     * [fallbackSilent] 仅影响回退完整重启时是否弹进度通知。
     */
    suspend fun applyAndRedeploy(
        targetPackageId: String,
        schemaId: String,
        schemaFile: File,
        fallbackSilent: Boolean = false,
        write: suspend () -> Boolean,
    ): Outcome =
        serialized {
            val written =
                runCatching { withContext(Dispatchers.IO) { write() } }
                    .onFailure { Timber.w(it, "schema redeploy: write failed, schema=%s", schemaId) }
                    .getOrDefault(false)
            if (!written) {
                Outcome.WRITE_FAILED
            } else {
                redeployLocked(targetPackageId, schemaId, schemaFile, fallbackSilent)
            }
        }

    /**
     * 已经持有 [serialized] 锁、且刚写完 [schemaId] 的 custom 时调用：让引擎重新编译并加载。
     *
 * 定向部署的前提是当前方案就是目标方案、活动包就是目标包、引擎空闲，且源方案文件存在。
 * 任一项不满足、定向部署抛异常或返回 false，都回退一次完整重启并等待部署结果；不会重复弹提示。
     */
    suspend fun redeployLocked(
        targetPackageId: String,
        schemaId: String,
        schemaFile: File,
        fallbackSilent: Boolean = false,
    ): Outcome {
        RedeployStatus.begin()
        var lease: AutoCloseable? = null
        var outcome = Outcome.FAILED
        try {
            lease = RimeDaemon.acquireEngineLease()
            outcome =
                withContext(Dispatchers.IO) {
                    redeployWithFallback(
                        canTarget = {
                            canUseTargetedDeploy(
                                currentSchemaId = RimeDaemon.currentSchemaId,
                                targetSchemaId = schemaId,
                                activePackageId = SchemaPackageManager.activePackageId,
                                targetPackageId = targetPackageId,
                                engineBusy = RimeDaemon.isDeploying,
                                schemaFileExists = schemaFile.isFile,
                            )
                        },
                        onTargetFailure = {
                            Timber.w(
                                it,
                                "schema redeploy: targeted deploy failed, pkg=%s schema=%s",
                                targetPackageId,
                                schemaId,
                            )
                        },
                        targeted = { RimeDaemon.deploySchemaAndReload(schemaFile.absolutePath, schemaId) },
                        fallback = { restartForDeploy(fallbackSilent) },
                    )
                }
            return outcome
        } finally {
            lease?.close()
            RedeployStatus.finish(outcome.deployed)
        }
    }

    /** 完整重启的兜底：先注册结果监听再重启，最多等 [REDEPLOY_WAIT_TIMEOUT_MS]。 */
    private suspend fun restartForDeploy(silent: Boolean): Outcome =
        withContext(Dispatchers.IO) {
            val done = CompletableDeferred<Boolean>()
            val removeListener =
                RimeDaemon.addDeployStateListener { state ->
                    when (state) {
                        RimeMessage.DeployMessage.State.Success -> done.complete(true)
                        RimeMessage.DeployMessage.State.Failure -> done.complete(false)
                        RimeMessage.DeployMessage.State.Start -> Unit
                    }
                }
            try {
                val restarted =
                    runCatching { RimeDaemon.restartRime(fullCheck = false, silent = silent) }
                        .onFailure { Timber.w(it, "schema redeploy: full restart failed") }
                        .getOrDefault(false)
                val deployState =
                    if (restarted) {
                        withTimeoutOrNull(REDEPLOY_WAIT_TIMEOUT_MS) { done.await() }
                    } else {
                        null
                    }
                restartOutcome(restarted, deployState)
            } finally {
                removeListener()
            }
        }
}

/**
 * 定向优先、失败回退一次的控制流（单独成函数以便单测各分支）。
 *
 * [canTarget] 为 false 时不尝试定向；[targeted] 返回 false 或抛异常只进入 [fallback] 一次，
 * 最终结果完全由实际走通的那条路径决定，不把未确认的定向尝试算作成功。
 */
internal suspend fun redeployWithFallback(
    canTarget: () -> Boolean,
    onTargetFailure: (Throwable) -> Unit = {},
    targeted: suspend () -> Boolean,
    fallback: suspend () -> SchemaRedeploy.Outcome,
): SchemaRedeploy.Outcome {
    val succeeded =
        runCatching { canTarget() && targeted() }
            .onFailure(onTargetFailure)
            .getOrDefault(false)
    return if (succeeded) SchemaRedeploy.Outcome.TARGETED else fallback()
}

/** 完整重启必须先返回成功，并且真正收到部署完成；超时、失败或未启动都按失败处理。 */
internal fun restartOutcome(
    restarted: Boolean,
    deployState: Boolean?,
): SchemaRedeploy.Outcome =
    if (restarted && deployState == true) {
        SchemaRedeploy.Outcome.RESTARTED
    } else {
        SchemaRedeploy.Outcome.FAILED
    }

/**
 * 定向部署的前提：当前方案就是目标方案、活动包就是要写转写的包，且引擎此刻不在部署中。
 *
 * 仅判断前提；源方案文件是否存在、实际部署成败由 [SchemaRedeploy.redeployLocked] 检查。
 */
internal fun canUseTargetedDeploy(
    currentSchemaId: String,
    targetSchemaId: String,
    activePackageId: String,
    targetPackageId: String,
    engineBusy: Boolean = false,
    schemaFileExists: Boolean = true,
): Boolean =
    !engineBusy &&
        schemaFileExists &&
        currentSchemaId == targetSchemaId &&
        activePackageId == targetPackageId

/** 定向部署最多等待一次部署结果上报；超时按失败处理，交给调用方提示。 */
internal const val REDEPLOY_WAIT_TIMEOUT_MS = 30_000L
