/*
 * SPDX-FileCopyrightText: 2025 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.actions.wanxiang

import com.osfans.trime.TrimeApplication
import com.osfans.trime.core.RimeMessage
import com.osfans.trime.daemon.RimeDaemon
import com.osfans.trime.data.packaging.SchemaPackageManager
import com.osfans.trime.data.packaging.SchemaPackStore
import com.osfans.trime.util.toast
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.io.File

/**
 * 用户在「键盘与方案」面板里点选布局键盘后，把 Base/Pro 主方案的键位转写同步到所选的 26/18/14/9 键布局。
 *
 * 只有面板里的布局键盘点击会触发 patch 与部署（由面板入口决定，不按键盘 id 自动决定）；
 * 自动恢复键盘、主题选项 `_keyboard_*`、方案更新都只切键盘，不改写也不部署。
 * 26 键的多个皮肤键盘（默认、无数字行、四排七列、小鹤辅助码提示、Pro）共用 `/26jian`，
 * 同类别互切不写盘也不部署；只有实际写入的布局节点和目标不同才重写 custom 并部署。
 * 官方 `wanxiang_t9` 方案由胶囊单独切换，这里只记布局，不碰它的转写。
 */
object WanxiangLayoutSync {

    /** 串行化并发的布局同步，避免快速连切时重复写盘/部署。 */
    private val mutex = Mutex()

    /** 面板布局切换从点击到部署结束都在进行中；期间面板里的键盘格与方案标签都要禁用。 */
    @Volatile
    private var switching = false

    val isSwitching: Boolean get() = switching

    /**
     * 面板里点选布局键盘（主线程调用）。
     *
     * 布局偏好只记用户在面板里的主动选择；自动同步开关关闭时到此为止，
     * 不 patch 也不部署（等同于这套布局同步逻辑不运行）。
     * 只有自动同步开启、当前是 Base/Pro 主方案且引擎空闲时才补丁并部署。
     */
    fun onPanelLayoutSelected(liveSchemaId: String, keyboardId: String) {
        if (!WanxiangPrefs.isReady()) return
        val layout = WanxiangKeyboard.layoutForKeyboard(keyboardId) ?: return
        val preferred = keyboardLayoutForPreference(fromUser = true, layout = layout) ?: return
        if (WanxiangPrefs.layout != preferred) {
            WanxiangPrefs.layout = preferred
        }
        if (!shouldRunLayoutSync(RimeDaemon.isDeploying, WanxiangPrefs.autoLayoutSync, liveSchemaId)) {
            return
        }
        switching = true
        TrimeApplication.getInstance().coroutineScope.launch(Dispatchers.IO) {
            try {
                sync(fallbackSchemaId = liveSchemaId)
            } finally {
                switching = false
            }
        }
    }

    private suspend fun sync(fallbackSchemaId: String) {
        mutex.withLock {
            if (!WanxiangPrefs.isReady()) return
            // 重新读一遍最新状态：后台任务排队期间用户可能又切了一次
            val live = RimeDaemon.currentSchemaId.ifBlank { fallbackSchemaId }
            if (!shouldRunLayoutSync(RimeDaemon.isDeploying, WanxiangPrefs.autoLayoutSync, live)) {
                return
            }
            val desired = WanxiangPrefs.layout
            val pkg =
                if (live == WanxiangCustom.SCHEMA_PRO_26) {
                    SchemaPackStore.PRO_ID
                } else {
                    SchemaPackStore.BASE_ID
                }
            if (!SchemaPackStore.isInstalled(pkg)) return
            val schema = WanxiangCustom.schemaOf(pkg, desired)
            val applied = WanxiangCustom.appliedLayout(pkg, schema) ?: WanxiangPrefs.LAYOUT_26
            // 旧版九键把字面公式塞进了 __patch（librime 当引用，转写整体不生效），需要重写升级。
            val staleT9 =
                desired == WanxiangPrefs.LAYOUT_9 && !WanxiangCustom.isT9FormatCurrent(pkg, schema)
            // 旧版 Pro 同步可能把辅助码节点丢掉；布局没变也要重写修复，否则切回来仍然打不了字。
            val missingProAux = WanxiangCustom.isProAuxMissing(pkg, schema)
            if (!needsLayoutRewrite(applied, desired, staleT9, missingProAux)) return
            if (!WanxiangCustom.writeAll(pkg)) {
                Timber.w("wanxiang layout: writeAll failed, pkg=%s layout=%d", pkg, desired)
                return
            }
            // 用户主动切到另一布局类别且确实触发了重写/部署：在切完键盘后给出提示。
            withContext(Dispatchers.Main) {
                TrimeApplication.getInstance().applicationContext.toast(LAYOUT_SWITCH_START_NOTICE)
            }
            val deployed =
                runCatching {
                    val schemaFile = schemaSourceFile(SchemaPackStore.dir(pkg), schema)
                    canUseTargetedDeploy(
                        currentSchemaId = RimeDaemon.currentSchemaId,
                        targetSchemaId = schema,
                        activePackageId = SchemaPackageManager.activePackageId,
                        targetPackageId = pkg,
                    ) && schemaFile.isFile && RimeDaemon.deploySchemaAndReload(schemaFile.absolutePath, schema)
                }.onFailure {
                    Timber.w(it, "wanxiang layout: targeted deploy failed, pkg=%s schema=%s", pkg, schema)
                }.getOrDefault(false)
            if (deployed) {
                withContext(Dispatchers.Main) {
                    TrimeApplication.getInstance().applicationContext.toast(LAYOUT_SWITCH_DONE_TOAST)
                }
                return
            }
            // 定向部署不满足前提或失败：回退原来的整机重启路径（librime 自己按改动项增量重建）。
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
                    runCatching { RimeDaemon.restartRime(fullCheck = false, silent = true) }
                        .onFailure {
                            done.complete(false)
                            Timber.w(it, "wanxiang layout: deploy failed, pkg=%s layout=%d", pkg, desired)
                        }
                        .getOrDefault(false)
                if (!restarted) done.complete(false)
                val succeeded =
                    withTimeoutOrNull(LAYOUT_SWITCH_NOTICE_TIMEOUT) { done.await() } == true
                if (succeeded) {
                    withContext(Dispatchers.Main) {
                        TrimeApplication.getInstance().applicationContext.toast(
                            LAYOUT_SWITCH_DONE_TOAST,
                        )
                    }
                }
            } finally {
                removeListener()
            }
        }
    }
}

/** 部署/重启期间不 patch、不部署；只有自动布局同步开启且当前是万象主方案时才同步。 */
internal val WANXIANG_LAYOUT_SYNC_SCHEMAS =
    setOf(WanxiangCustom.SCHEMA_BASE_26, WanxiangCustom.SCHEMA_PRO_26)

internal fun shouldRunLayoutSync(
    deploying: Boolean,
    autoLayoutSync: Boolean,
    liveSchemaId: String,
): Boolean = !deploying && autoLayoutSync && liveSchemaId in WANXIANG_LAYOUT_SYNC_SCHEMAS

/** 面板切换是否应被拒绝：引擎正在部署，或上一次布局切换（含回退整机重启）还没结束。 */
internal fun isPanelSwitchBlocked(deploying: Boolean, layoutSwitching: Boolean): Boolean =
    deploying || layoutSwitching

/** 快速部署的前提：当前方案就是目标方案，且活动包就是要写转写的包。 */
internal fun canUseTargetedDeploy(
    currentSchemaId: String,
    targetSchemaId: String,
    activePackageId: String,
    targetPackageId: String,
): Boolean = currentSchemaId == targetSchemaId && activePackageId == targetPackageId

/** 包目录下的源方案文件：定向部署直接编译它，不经过 schema_list。 */
internal fun schemaSourceFile(pkgDir: File, schemaId: String): File =
    File(pkgDir, "$schemaId.schema.yaml")

/** 实际布局、九键格式或 Pro 辅助码节点与目标不一致时才重写并部署。 */
internal fun needsLayoutRewrite(
    applied: Int,
    desired: Int,
    staleT9: Boolean,
    missingProAux: Boolean = false,
): Boolean = applied != desired || staleT9 || missingProAux

/** 自动路径不产生布局偏好写入；只有用户主动切换才返回要记住的布局。 */
internal fun keyboardLayoutForPreference(fromUser: Boolean, layout: Int): Int? =
    if (fromUser) layout else null

internal const val LAYOUT_SWITCH_START_NOTICE = "正在切换布局"
internal const val LAYOUT_SWITCH_DONE_TOAST = "布局切换部署完成"
internal const val LAYOUT_SWITCH_BUSY_TOAST = "上一次布局切换正在部署"
internal const val LAYOUT_SWITCH_NOTICE_TIMEOUT = 30_000L

/** 只有用户主动切到另一布局类别且确实触发重写/部署时才提示「正在切换布局」。 */
internal fun layoutSwitchStartNotice(fromUser: Boolean, needsRewrite: Boolean): String? =
    if (fromUser && needsRewrite) LAYOUT_SWITCH_START_NOTICE else null
