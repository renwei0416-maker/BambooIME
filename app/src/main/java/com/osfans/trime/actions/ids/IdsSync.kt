/*
 * SPDX-FileCopyrightText: 2026 BambooIME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.actions.ids

import com.osfans.trime.actions.SchemaRedeploy
import com.osfans.trime.actions.wanxiang.WanxiangCustom
import com.osfans.trime.actions.wanxiang.WanxiangPrefs
import com.osfans.trime.data.packaging.SchemaPackageManager
import com.osfans.trime.data.packaging.SchemaPackStore
import com.osfans.trime.link.IdsDataManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 把「部件反查」的开关状态同步进万象方案，然后部署。
 *
 * 这是**唯一**会写 IDS patch 的地方。以前「写不写」由 `idsConfigOrNull()` 的默认值决定，
 * 而它把「开关关着」和「数据没装」都当成 null（= 清空），于是「删数据 → 下载 → 点应用」
 * 这条路上会静默把配置抹掉。
 *
 * 规则只有一条：[IdsPrefs.enabled] 且数据已安装 → 写入 ids 段；否则摘掉 ids 段。
 * 写完必须读回校验，不一致就用最近一份备份回滚，且不部署。
 *
 * 写盘与部署整段在 [SchemaRedeploy] 的共享锁内完成：写完先激活目标包，当前方案与目标一致时
 * 定向重载，不满足或失败才回退完整重启。这样和其它模块同时「应用」时不会交错覆盖 custom。
 */
object IdsSync {
    /** [ids] 表示这次写完后的状态是「有 IDS」还是「没有 IDS」。 */
    data class Outcome(
        val ok: Boolean,
        val ids: Boolean,
        val message: String,
    )

    suspend fun applyAndDeploy(target: String): Outcome = withContext(Dispatchers.IO) {
        val wantIds = IdsPrefs.enabled && IdsDataManager.isInstalled()
        if (IdsPrefs.enabled && !IdsDataManager.isInstalled()) {
            // 开关开着但数据没装：既不能写（部署必失败），也不该清（把用户已有配置留着）。
            return@withContext Outcome(false, false, "数据没装，未改动方案")
        }

        val schemaId = WanxiangCustom.currentSchemaForWrite()
            ?: return@withContext Outcome(false, false, "当前方案不是万象方案")
        val schemaFile = File(SchemaPackStore.dir(target), "$schemaId.schema.yaml")
        var failure: Outcome? = null
        val redeployed =
            SchemaRedeploy.applyAndRedeploy(
                targetPackageId = target,
                schemaId = schemaId,
                schemaFile = schemaFile,
                fallbackSilent = false,
            ) {
                val written = WanxiangCustom.applySettings(
                    pkgId = target,
                    schemaId = schemaId,
                    settings = WanxiangPrefs.settingsFor(schemaId),
                    ids = if (wantIds) idsConfigOrNull() else null,
                )
                if (!written) {
                    failure = Outcome(false, wantIds, "写入失败：检查 Documents 目录是否可写")
                    return@applyAndRedeploy false
                }

                val file = WanxiangCustom.customFile(target, schemaId)
                val text = if (file.isFile) runCatching { file.readText() }.getOrDefault("") else ""
                val hasIds = text.contains("ids_reverse")
                if (hasIds != wantIds) {
                    WanxiangCustom.restoreLatestBackup(target, schemaId)
                    failure = Outcome(
                        false,
                        hasIds,
                        if (wantIds) "写入后没找到 ids_reverse，已回滚" else "摘除后仍有 ids_reverse，已回滚",
                    )
                    return@applyAndRedeploy false
                }
                SchemaPackageManager.setActivePackageId(target)
                true
            }
        failure?.let { return@withContext it }
        when (redeployed) {
            SchemaRedeploy.Outcome.WRITE_FAILED ->
                Outcome(false, wantIds, "写入失败：检查 Documents 目录是否可写")
            SchemaRedeploy.Outcome.TARGETED, SchemaRedeploy.Outcome.RESTARTED ->
                Outcome(true, wantIds, if (wantIds) "已写入并部署" else "已摘除并部署")
            SchemaRedeploy.Outcome.FAILED ->
                Outcome(
                    false,
                    wantIds,
                    if (wantIds) "已写入，但部署失败或超时" else "已摘除，但部署失败或超时",
                )
        }
    }
}
