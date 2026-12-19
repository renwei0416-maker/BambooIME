/*
 * SPDX-FileCopyrightText: 2026 BambooIME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.actions.correction

import android.content.Context
import com.osfans.trime.actions.SchemaRedeploy
import com.osfans.trime.data.base.DataManager
import com.osfans.trime.data.packaging.CustomWriteLock
import com.osfans.trime.data.packaging.SchemaPackageManager
import com.osfans.trime.data.prefs.CorrectionPrefs
import com.osfans.trime.daemon.RimeDaemon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 「拼音纠错」规则落地。
 *
 * 设计上不动布局、不重编译词典：把当前方案的纠错开关、邻接表、类型开关
 * 和强度写进 `<userDataDir>/<schema>.custom.yaml` 的 `patch:` 里，再让
 * Rime 重新部署。引擎侧（librime）读的键：
 *
 *   translator/enable_correction
 *   translator/correction_neighbors     邻键表（键盘层生成）
 *   translator/correction_transpose     顺序纠错（写反）
 *   translator/correction_lead_bias     强度（自然对数，越大越保守）
 *
 * 纠错候选天然带 `is_correction` + 权重惩罚，落在打对的候选之后。
 */
object CorrectionManager {
    /** 纠错块的起止标记；[com.osfans.trime.actions.wanxiang.WanxiangCustom] 重写托管块时要识别并保留它。 */
    internal const val MARK_BEGIN = "# >>> bamboo-pinyin-correction"
    internal const val MARK_END = "# <<< bamboo-pinyin-correction"

    private val ROWS = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")

    data class ApplyResult(
        val ok: Boolean,
        val message: String,
        val schema: String = "",
        /** 本次是否真的改写了文件；已经关闭且文件里没有纠错块时为 false，不需要部署。 */
        val changed: Boolean = false,
    )

    /** 主流程：读偏好 → 找当前方案 → 写 patch → 返回结果（部署由调用方做）。 */
    fun apply(context: Context): ApplyResult {
        val schema = RimeDaemon.currentSchemaId
        if (schema.isBlank()) return ApplyResult(false, "没有可用的 Rime 方案")
        val file = File(DataManager.userDataDir, "$schema.custom.yaml")

        if (!CorrectionPrefs.isEnabled(context)) {
            return if (removeBlock(file)) {
                ApplyResult(true, "已关闭拼音纠错，重新部署后生效", schema, changed = true)
            } else {
                ApplyResult(true, "拼音纠错已关闭", schema)
            }
        }

        val double = when (CorrectionPrefs.mode(context)) {
            CorrectionPrefs.MODE_DOUBLE -> true
            CorrectionPrefs.MODE_FULL -> false
            else -> isDoublePinyinSchema(context, schema)
        }
        // 只有万象 Pro 的全拼和辅助码会冲突；其他方案（含万象 base）照常写 patch。
        if (isWanxiangProSchema(schema) && !double) {
            return ApplyResult(
                false,
                "万象 Pro 方案不支持全拼纠错：请把输入方式切到「双拼」，或换用其他方案",
                schema,
            )
        }

        val block = buildBlock(context)

        return runCatching {
            writeBlock(file, block)
            CorrectionPrefs.markApplied(context, schema)
            val kind = if (double) "双拼" else "全拼"
             ApplyResult(true, "已为「$schema」写入${kind}纠错，重新部署后生效", schema, changed = true)
        }.getOrElse {
            ApplyResult(false, "写入失败：${it.message}", schema)
        }
    }

    /**
     * 「应用并部署」：和 [apply] 一样先写当前方案的 custom patch，只有真的改动了文件才部署。
     * 写盘和部署整段持有 [SchemaRedeploy] 的共享锁；当前方案/活动包一致时定向重载，否则或
     * 失败时回退完整重启。已经关闭且没有块可删时不会无意义地重启引擎。
     */
    suspend fun applyAndDeploy(context: Context): ApplyResult {
        return SchemaRedeploy.serialized {
            val result = withContext(Dispatchers.IO) { apply(context) }
            if (!result.ok || !result.changed) return@serialized result
            val target = SchemaPackageManager.activePackageId
            val file = File(DataManager.userDataDir, "${result.schema}.schema.yaml")
            val outcome =
                SchemaRedeploy.redeployLocked(
                    targetPackageId = target,
                    schemaId = result.schema,
                    schemaFile = file,
                    fallbackSilent = false,
                )
            when (outcome) {
                SchemaRedeploy.Outcome.TARGETED, SchemaRedeploy.Outcome.RESTARTED ->
                    result.copy(message = "已写入并部署，回键盘试试")
                SchemaRedeploy.Outcome.FAILED ->
                    result.copy(
                        ok = false,
                        message = "已写入「${result.schema}」，但部署失败或超时，请稍后重试",
                    )
                SchemaRedeploy.Outcome.WRITE_FAILED -> result
            }
        }
    }

    /** 万象 Pro：只有它的全拼会和辅助码冲突；万象 base、雾凇等一律照常 patch。 */
    fun isWanxiangProSchema(schemaId: String): Boolean {
        val id = schemaId.lowercase()
        return id.startsWith("wanxiang_pro") || id.startsWith("wanxiang-pro")
    }

    /** 方案 id 看起来是双拼吗？（26 键双拼 / 万象双拼） */
    fun isDoublePinyinSchema(context: Context, schemaId: String): Boolean {
        val id = schemaId.lowercase()
        if (id.startsWith("wanxiang")) {
            // 万象的双拼/全拼由「万象拼音」面板记录，这里只读，不改它的配置。
            return context.getSharedPreferences("bamboo_wanxiang", Context.MODE_PRIVATE)
                .getString("encode", "quanpin") == "shuangpin"
        }
        return id.contains("double_pinyin") ||
            id.contains("flypy") ||
            id.contains("_zrm") ||
            id.contains("ziranma")
    }

    // ---- 邻接表 ----------------------------------------------------------

    fun neighborSpec(): String {
        val map = buildNeighbours()
        return map.entries.sortedBy { it.key }
            .joinToString(";") { (ch, set) -> "$ch:" + set.sorted().joinToString("") }
    }

    private fun buildNeighbours(): Map<Char, MutableSet<Char>> {
        val map = LinkedHashMap<Char, MutableSet<Char>>()
        ROWS.forEachIndexed { rowIndex, row ->
            row.forEachIndexed { col, ch ->
                val set = map.getOrPut(ch) { linkedSetOf() }
                row.getOrNull(col - 1)?.let { set.add(it) }
                row.getOrNull(col + 1)?.let { set.add(it) }
                for (otherRow in listOf(ROWS.getOrNull(rowIndex - 1), ROWS.getOrNull(rowIndex + 1))) {
                    otherRow ?: continue
                    if (otherRow.length > row.length) {
                        otherRow.getOrNull(col)?.let { set.add(it) }
                        otherRow.getOrNull(col + 1)?.let { set.add(it) }
                    } else {
                        otherRow.getOrNull(col - 1)?.let { set.add(it) }
                        otherRow.getOrNull(col)?.let { set.add(it) }
                    }
                }
            }
        }
        map.forEach { (_, set) -> set.remove(' ') }
        map.remove(' ')
        return map
    }

    private fun buildBlock(context: Context): String {
        // 邻键开关关掉时写空表：引擎仍会建 corrector（顺序纠错照常生效），
        // 但没有任何邻键替换。
        val neighbors = if (CorrectionPrefs.neighborsEnabled(context)) neighborSpec() else ""
        // 注意：Rime 的 patch 是「按路径覆盖」而不是深合并。
        // 写成 `translator:\n  enable_correction: true` 会把整个 translator 节点替换掉，
        // 丢掉 dictionary / prism 等配置，导致方案一个候选都出不来（rime_ice 实测）。
        // 因此这里必须用 `translator/xxx` 路径键，只覆盖叶子节点。
        return buildString {
            appendLine("  $MARK_BEGIN")
            appendLine("  \"translator/enable_correction\": true")
            appendLine("  \"translator/correction_neighbors\": \"$neighbors\"")
            appendLine("  \"translator/correction_transpose\": ${CorrectionPrefs.transposition(context)}")
            appendLine("  \"translator/correction_transpose_level\": ${CorrectionPrefs.transposeLevel(context)}")
            appendLine("  \"translator/correction_lead_bias\": ${CorrectionPrefs.leadBias(context)}")
            append("  $MARK_END")
        }
    }

    // ---- 写文件 ----------------------------------------------------------

    private fun writeBlock(file: File, block: String) = CustomWriteLock.withLock {
        val original = if (file.exists()) file.readText() else "patch:\n"
        val eol = if (original.contains("\r\n")) "\r\n" else "\n"
        val normalized = original.replace("\r\n", "\n")
        val stripped = removeBlockText(normalized)
        val patched = insertAfterPatch(stripped, block, eol)
        file.parentFile?.mkdirs()
        file.writeText(patched.replace("\n", eol))
    }

    private fun insertAfterPatch(text: String, block: String, eol: String): String {
        // `patch:` 可能写成 `patch:` 或 `patch: {}`（空映射）两种形式
        val patchLine = Regex("(?m)^patch:[ \\t]*(?:\\{\\})?[ \\t]*$")
        val match = patchLine.find(text)
        if (match == null) {
            val base = text.trimEnd('\n')
            return "$base${eol}patch:${eol}$block${eol}"
        }
        val before = text.substring(0, match.range.first) + "patch:"
        val after = text.substring(match.range.last + 1)
        return "$before$eol$block$after"
    }

    private fun removeBlock(file: File): Boolean = CustomWriteLock.withLock {
        if (!file.exists()) return false
        val original = file.readText()
        val cleaned = removeBlockText(original.replace("\r\n", "\n"))
        if (cleaned == original.replace("\r\n", "\n")) return false
        val eol = if (original.contains("\r\n")) "\r\n" else "\n"
        file.writeText(cleaned.replace("\n", eol))
        return true
    }

    private fun removeBlockText(text: String): String {
        val regex = Regex(
            "(?ms)^[ \\t]*${Regex.escape(MARK_BEGIN)}.*?${Regex.escape(MARK_END)}[^\\n]*\\n?",
        )
        val cleaned = text.replace(regex, "")
        // 删掉托管块后 patch 可能只剩一个空的 `patch:`（YAML 里是 null），补成空映射更稳
        return Regex("(?m)^patch:[ \\t]*\\n?[ \\t\\n]*\\z").replace(cleaned, "patch: {}\n")
    }
}
