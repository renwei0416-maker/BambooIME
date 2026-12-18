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
 * 另有胶囊切方案时的布局对齐（[prepareLayoutForSchemaSwitch]/[deployAfterSchemaSwitch]）：
 * 「自动切换布局」开启且目标是 Base/Pro 主方案时，在切方案的同时把目标方案转写对齐到全局
 * 布局偏好，避免换了方案后布局回到旧类别；胶囊本身仍只切方案，不写任何方案偏好。
 * 26 键的多个皮肤键盘（默认、无数字行、四排七列、小鹤辅助码提示、Pro）共用 `/26jian`，
 * 同类别互切不写盘也不部署；只有实际写入的布局节点和目标不同才重写 custom 并部署。
 * 官方 `wanxiang_t9` 方案由胶囊单独切换，这里只记布局，不碰它的转写。
 *
 * 写盘目标跟着「当前活动方案所在的文件夹」走：用户把万象 Base/Pro 方案放进自己的文件夹
 * 并设为活动包时，就改那个文件夹里的 `<liveSchemaId>.custom.yaml` 并部署它，不去写内置
 * `wanxiang-base` / `wanxiang-pro` 包目录。Base/Pro 语义由 live schema id 决定；不属于
 * 万象 Base/Pro 主方案的 live schema 一律不 patch、不部署。
 */
object WanxiangLayoutSync {

    /** 串行化并发的布局同步，避免快速连切时重复写盘/部署。 */
    private val mutex = Mutex()

    /**
     * 面板布局切换从点击到部署结束都在进行中；期间面板里的键盘格与方案标签都要禁用，
     * 键盘输入也由 [RimeDaemon.isInputLocked] 一并锁住。标记统一放在 [RimeDaemon]，
     * 与胶囊切方案共用同一把「切换中」锁。
     */
    val isSwitching: Boolean get() = RimeDaemon.isSwitching

    /**
     * 胶囊切方案/面板布局切换开始前占用「切换中」标记（主线程调用），两者互斥。
     * 返回 false 表示上一次切换还没结束，调用方应提示并忽略本次点击。
     */
    fun tryBeginPanelSwitch(): Boolean = RimeDaemon.tryBeginSwitch()

    /** 胶囊切方案（含切完后的布局部署）或布局切换结束，释放占用标记。 */
    fun endPanelSwitch() {
        RimeDaemon.endSwitch()
    }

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
        if (!tryBeginPanelSwitch()) return
        TrimeApplication.getInstance().coroutineScope.launch(Dispatchers.IO) {
            try {
                sync(fallbackSchemaId = liveSchemaId)
            } finally {
                endPanelSwitch()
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
            val activePkg = SchemaPackageManager.activePackageId.ifBlank { return }
            val target =
                resolveLayoutSyncTarget(live, activePkg, SchemaPackStore.dir(activePkg)) ?: return
            if (!needsLayoutRewriteForTarget(target)) return
            if (!WanxiangCustom.writeLayoutInDir(target.dir, target.schemaId)) {
                Timber.w(
                    "wanxiang layout: writeLayoutInDir failed, pkg=%s dir=%s schema=%s layout=%d",
                    target.packageId,
                    target.dir,
                    target.schemaId,
                    WanxiangPrefs.layout,
                )
                return
            }
            // 用户主动切到另一布局类别且确实触发了重写/部署：在切完键盘后给出提示。
            deployLayout(target, notify = true)
        }
    }

    /**
     * 胶囊切方案前调用：自动布局同步开启且目标是 Base/Pro 主方案时，按全局当前布局把目标包里
     * 目标方案的 custom 预写到位，让切换方案后仍是用户现在用的布局（全拼/双拼/辅助码等方案偏好
     * 不动，只改转写）。
     *
     * - 跨包（Base ↔ Pro 等，[samePackage] 为 false）：预写的文件会随 `switchPackage` 重启触发的
     *   那次增量部署一并编译，切完不用再部署一次。
     * - 同包（如官方 T9 → Base，[samePackage] 为 true）：`selectSchema` 不重启引擎，返回
     *   [SchemaSwitchLayoutFlow.DEPLOY_AFTER_SWITCH]，调用方切完方案后调用 [deployAfterSchemaSwitch]。
     * - 自动布局同步关闭、目标不是 Base/Pro 主方案、布局本来就一致、写入失败或引擎正忙：
     *   返回 [SchemaSwitchLayoutFlow.NONE]，调用方只切方案，不额外部署。
     *
     * 官方 T9 与非万象方案不在此列（[shouldSyncLayoutOnSchemaSwitch] 为 false），不碰它们的转写。
     */
    internal suspend fun prepareLayoutForSchemaSwitch(
        packageId: String,
        targetSchemaId: String,
        samePackage: Boolean,
    ): SchemaSwitchLayoutFlow {
        if (!WanxiangPrefs.isReady()) return SchemaSwitchLayoutFlow.NONE
        if (schemaSwitchLayoutFlow(WanxiangPrefs.autoLayoutSync, targetSchemaId, samePackage) ==
            SchemaSwitchLayoutFlow.NONE
        ) {
            return SchemaSwitchLayoutFlow.NONE
        }
        return mutex.withLock {
            if (RimeDaemon.isDeploying) return@withLock SchemaSwitchLayoutFlow.NONE
            // 等锁期间开关、布局或活动包可能变了：进锁后再判一次。
            val flow = schemaSwitchLayoutFlow(WanxiangPrefs.autoLayoutSync, targetSchemaId, samePackage)
            if (flow == SchemaSwitchLayoutFlow.NONE) return@withLock SchemaSwitchLayoutFlow.NONE
            val target =
                resolveLayoutSyncTarget(targetSchemaId, packageId, SchemaPackStore.dir(packageId))
                    ?: return@withLock SchemaSwitchLayoutFlow.NONE
            if (!needsLayoutRewriteForTarget(target)) return@withLock SchemaSwitchLayoutFlow.NONE
            if (!WanxiangCustom.writeLayoutInDir(target.dir, target.schemaId)) {
                Timber.w(
                    "wanxiang layout: writeLayoutInDir failed before schema switch, pkg=%s schema=%s",
                    packageId,
                    targetSchemaId,
                )
                return@withLock SchemaSwitchLayoutFlow.NONE
            }
            flow
        }
    }

    /**
     * 同包切到 Base/Pro 主方案后调用：把 [prepareLayoutForSchemaSwitch] 预写的目标布局编译进引擎
     * （目标已是当前方案，优先定向部署并重载；失败回退整机重启，由 librime 按改动项增量部署）。
     *
     * 返回是否确认部署成功。不弹「正在切换布局」之类提示：对用户来说这只是切方案的收尾。
     */
    internal suspend fun deployAfterSchemaSwitch(packageId: String, targetSchemaId: String): Boolean =
        mutex.withLock {
            if (!WanxiangPrefs.isReady() || !WanxiangPrefs.autoLayoutSync) return@withLock false
            val target =
                resolveLayoutSyncTarget(targetSchemaId, packageId, SchemaPackStore.dir(packageId))
                    ?: return@withLock false
            deployLayout(target, notify = false)
        }

    /** 目标方案当前布局是否与全局布局偏好不一致（九键旧格式、Pro 缺辅助码也算不一致）。 */
    private fun needsLayoutRewriteForTarget(target: LayoutSyncTarget): Boolean {
        val desired = WanxiangPrefs.layout
        val schema = target.schemaId
        val applied =
            WanxiangCustom.appliedLayoutInDir(target.dir, schema) ?: WanxiangPrefs.LAYOUT_26
        // 旧版九键把字面公式塞进了 __patch（librime 当引用，转写整体不生效），需要重写升级。
        val staleT9 =
            desired == WanxiangPrefs.LAYOUT_9 &&
                !WanxiangCustom.isT9FormatCurrentInDir(target.dir, schema)
        // 旧版 Pro 同步可能把辅助码节点丢掉；布局没变也要重写修复，否则切回来仍然打不了字。
        val missingProAux = target.pro && WanxiangCustom.isProAuxMissingInDir(target.dir, schema)
        return needsLayoutRewrite(applied, desired, staleT9, missingProAux)
    }

    /**
     * 把刚写好的布局编译进引擎。优先定向部署当前方案并重载；前提不满足或失败时回退整机重启。
     * [notify] 只在用户直接点面板布局键盘时为 true（沿用「正在切换布局」/「布局切换部署完成」提示）。
     */
    private suspend fun deployLayout(target: LayoutSyncTarget, notify: Boolean): Boolean {
        val desired = WanxiangPrefs.layout
        val schema = target.schemaId
        if (notify) {
            withContext(Dispatchers.Main) {
                TrimeApplication.getInstance().applicationContext.toast(LAYOUT_SWITCH_START_NOTICE)
            }
        }
        val deployed =
            runCatching {
                val schemaFile = schemaSourceFile(target.dir, schema)
                canUseTargetedDeploy(
                    currentSchemaId = RimeDaemon.currentSchemaId,
                    targetSchemaId = schema,
                    activePackageId = SchemaPackageManager.activePackageId,
                    targetPackageId = target.packageId,
                ) && schemaFile.isFile && RimeDaemon.deploySchemaAndReload(schemaFile.absolutePath, schema)
            }.onFailure {
                Timber.w(
                    it,
                    "wanxiang layout: targeted deploy failed, pkg=%s schema=%s",
                    target.packageId,
                    schema,
                )
            }.getOrDefault(false)
        if (deployed) {
            if (notify) toastLayoutDeployed()
            return true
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
                        Timber.w(
                            it,
                            "wanxiang layout: deploy failed, pkg=%s layout=%d",
                            target.packageId,
                            desired,
                        )
                    }
                    .getOrDefault(false)
            if (!restarted) done.complete(false)
            val succeeded = withTimeoutOrNull(LAYOUT_SWITCH_NOTICE_TIMEOUT) { done.await() } == true
            if (succeeded && notify) toastLayoutDeployed()
            return succeeded
        } finally {
            removeListener()
        }
    }

    private suspend fun toastLayoutDeployed() {
        withContext(Dispatchers.Main) {
            TrimeApplication.getInstance().applicationContext.toast(LAYOUT_SWITCH_DONE_TOAST)
        }
    }
}

/** 部署/重启期间不 patch、不部署；只有自动布局同步开启且当前是万象主方案时才同步。 */
internal val WANXIANG_LAYOUT_SYNC_SCHEMAS =
    setOf(WanxiangCustom.SCHEMA_BASE_26, WanxiangCustom.SCHEMA_PRO_26)

/**
 * 布局同步写盘目标：当前活动包目录 + 实际加载的万象主方案。
 *
 * 目录必须真的包含 `<liveSchemaId>.schema.yaml`；缺文件或 live schema 不是万象 Base/Pro
 * 主方案时返回 null（跳过，不写任何文件夹，也不回退到内置包目录）。
 */
internal data class LayoutSyncTarget(
    val packageId: String,
    val dir: File,
    val schemaId: String,
    val pro: Boolean,
)

internal fun resolveLayoutSyncTarget(
    liveSchemaId: String,
    activePackageId: String,
    packageDir: File,
): LayoutSyncTarget? {
    if (liveSchemaId !in WANXIANG_LAYOUT_SYNC_SCHEMAS) return null
    if (activePackageId.isBlank()) return null
    if (!schemaSourceFile(packageDir, liveSchemaId).isFile) return null
    return LayoutSyncTarget(
        packageId = activePackageId,
        dir = packageDir,
        schemaId = liveSchemaId,
        pro = liveSchemaId == WanxiangCustom.SCHEMA_PRO_26,
    )
}

internal fun shouldRunLayoutSync(
    deploying: Boolean,
    autoLayoutSync: Boolean,
    liveSchemaId: String,
): Boolean = !deploying && autoLayoutSync && liveSchemaId in WANXIANG_LAYOUT_SYNC_SCHEMAS

/**
 * 胶囊切方案后是否需要为自动布局同步做额外动作。
 *
 * - [NONE]：不碰布局（自动同步关闭、目标不是 Base/Pro 主方案，或无需重写）。
 * - [PREWRITE_BEFORE_SWITCH]：跨包切换前预写目标包目录的目标方案 custom，随切换重启的增量部署生效。
 * - [DEPLOY_AFTER_SWITCH]：同包切换（selectSchema 不重启引擎）后需要再让引擎重载一次。
 */
internal enum class SchemaSwitchLayoutFlow { NONE, PREWRITE_BEFORE_SWITCH, DEPLOY_AFTER_SWITCH }

/** 切到 [targetSchemaId] 时是否要按全局布局偏好同步转写：官方 T9 与非万象方案一律不同步。 */
internal fun shouldSyncLayoutOnSchemaSwitch(autoLayoutSync: Boolean, targetSchemaId: String): Boolean =
    autoLayoutSync && targetSchemaId in WANXIANG_LAYOUT_SYNC_SCHEMAS

/**
 * 见 [SchemaSwitchLayoutFlow]。纯决策：真正的写盘/部署与条件复核在 object 内部。
 *
 * 跨包切换即使 `switchPackage` 内部已经 select 了上次记住的方案，目标布局也必须在重启前
 * 预写到位，librime 的 maintenance 才会把改动一并编译；同包切换不重启引擎，只能切完再部署。
 */
internal fun schemaSwitchLayoutFlow(
    autoLayoutSync: Boolean,
    targetSchemaId: String,
    samePackage: Boolean,
): SchemaSwitchLayoutFlow = when {
    !shouldSyncLayoutOnSchemaSwitch(autoLayoutSync, targetSchemaId) -> SchemaSwitchLayoutFlow.NONE
    samePackage -> SchemaSwitchLayoutFlow.DEPLOY_AFTER_SWITCH
    else -> SchemaSwitchLayoutFlow.PREWRITE_BEFORE_SWITCH
}

/** 面板切换是否应被拒绝：引擎正在部署，或上一次布局切换（含回退整机重启）还没结束。 */
internal fun isPanelSwitchBlocked(deploying: Boolean, layoutSwitching: Boolean): Boolean =
    deploying || layoutSwitching

/**
 * 面板 T9/Base 胶囊属于内置 Base 包，Pro 胶囊属于 Pro 包。
 *
 * 返回 null 表示不是胶囊管的三套方案之一：调用方只提示「未部署该方案」，不去猜包。
 */
internal fun panelSchemaPackage(schemaId: String): String? = when (schemaId) {
    WanxiangCustom.SCHEMA_BASE_T9, WanxiangCustom.SCHEMA_BASE_26 -> SchemaPackStore.BASE_ID
    WanxiangCustom.SCHEMA_PRO_26 -> SchemaPackStore.PRO_ID
    else -> null
}

/**
 * 目标方案是否真的可切：包已安装，且包目录里存在同名的 `<schema>.schema.yaml`。
 *
 * 只看 `pkg-manifest.json` 会把装了包但缺方案文件的半残包当成可用；这时已经在
 * 引擎里 select 也会失败，所以切之前先按文件确认。
 */
internal fun isPanelSchemaDeployed(
    installed: Boolean,
    pkgDir: File,
    schemaId: String,
): Boolean = installed && schemaSourceFile(pkgDir, schemaId).isFile

/**
 * 对齐设置页「方案包管理」的 useSchema：没启用就追加到启用清单末尾，保留其它已启用项；
 * 已启用则原样返回（不重复、不乱序，顺手去掉重复项）。
 */
internal fun schemasAfterEnabling(enabled: List<String>, schemaId: String): List<String> =
    enabled.distinct().let { if (schemaId in it) it else it + schemaId }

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
internal const val SCHEMA_NOT_DEPLOYED_TOAST = "未部署该方案"
internal const val SCHEMA_LIST_WRITE_FAILED_TOAST = "写入方案列表失败"
internal const val SCHEMA_SWITCH_FAILED_TOAST = "切换失败，稍后再试"
internal const val SCHEMA_SWITCHING_TOAST = "方案正在切换"

/** 只有用户主动切到另一布局类别且确实触发重写/部署时才提示「正在切换布局」。 */
internal fun layoutSwitchStartNotice(fromUser: Boolean, needsRewrite: Boolean): String? =
    if (fromUser && needsRewrite) LAYOUT_SWITCH_START_NOTICE else null
