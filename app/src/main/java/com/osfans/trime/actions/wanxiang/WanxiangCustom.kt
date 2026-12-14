/*
 * SPDX-FileCopyrightText: 2025 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.actions.wanxiang

import com.osfans.trime.actions.ids.IdsConfig
import com.osfans.trime.actions.ids.idsConfigOrNull
import com.osfans.trime.data.packaging.CustomSignature
import com.osfans.trime.data.packaging.SchemaPackStore
import com.osfans.trime.data.packaging.SchemaPackageManager
import com.osfans.trime.infer.NnlmModelPack
import org.json.JSONObject
import com.osfans.trime.util.appContext
import timber.log.Timber
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 把 [WanxiangPrefs] 的状态写成 rime 的 custom 文件。
 *
 * 写法约定（2026-11 重写，解决"两个 patch 并存"）：
 *
 *  * 每个文件**永远只有一个顶层 `patch:`**。写盘前会自检，不满足就抛错、不落盘。
 *  * 有托管块 → 只替换块内；块外内容原样保留。
 *  * 没有托管块（旧版本留下的、或 librime 自己重写的）→ 先规范化：
 *    备份成 `*.bak-legacy-*`，把块外我们不管的键（用户加的）搬进新托管块，其余丢弃。
 *  * 我们管的键只有四个 + `schema_list`，见 [MANAGED_KEYS]。
 */
object WanxiangCustom {

    /** Base 包（内置）的 26 键方案 id。 */
    const val SCHEMA_BASE_26 = WANXIANG_SCHEMA_BASE_26

    /** Base 包（内置）的九键方案 id（官方自带，Pro 没有九键）。 */
    const val SCHEMA_BASE_T9 = WANXIANG_SCHEMA_BASE_T9

    /** Pro 包（下载）的 26 键方案 id。 */
    const val SCHEMA_PRO_26 = WANXIANG_SCHEMA_PRO_26

    private const val DEFAULT_CUSTOM = "default.custom.yaml"

    // ---- 方案快照：切换 T9/Base/Pro 时各自恢复「最后一次部署该方案」的 custom 全文 ----
    private fun snapshotDir(): File =
        File(appContext.filesDir, "wanxiang-snapshots").apply { mkdirs() }

    private fun snapshotFile(schema: String): File = File(snapshotDir(), "$schema.yaml")

    /** 当前该往哪个包写：活动包是 Pro 就写 Pro，否则按 Base。 */
    /** 当前活动包**如果**是我们的 Base/Pro 就返回它，否则 null（分项设置只在这种情况可写）。 */
    fun currentPackage(): String? {
        val id = SchemaPackageManager.activePackageId
        return if (id == SchemaPackStore.BASE_ID || id == SchemaPackStore.PRO_ID) id else null
    }

    fun activePackage(): String =
        if (SchemaPackStore.isActive(SchemaPackStore.PRO_ID)) {
            SchemaPackStore.PRO_ID
        } else {
            SchemaPackStore.BASE_ID
        }

    /**
     * 这次配置该落到哪个包 —— 唯一判据。
     *
     * 辅助码是「选包」的开关：要辅助码就是 Pro（Pro 没有「不用辅助码」这一档），
     * 不要辅助码就是 Base（Base 词库本来就没有辅码列）。九键只能用 Base。
     */
    fun targetPackage(): String {
        val wantsAux = WanxiangPrefs.aux != WanxiangPrefs.AUX_NONE
        val slotFitsPro = WanxiangPrefs.layout != WanxiangPrefs.LAYOUT_9
        return if (wantsAux && slotFitsPro) SchemaPackStore.PRO_ID else SchemaPackStore.BASE_ID
    }

    /** 包 + 键盘形态 → 该包的方案 id。Pro 没有九键，永远是 26 键那个。 */
    fun schemaOf(pkgId: String, layout: Int): String = when {
        pkgId == SchemaPackStore.PRO_ID -> SCHEMA_PRO_26
        layout == WanxiangPrefs.LAYOUT_9 -> SCHEMA_BASE_T9
        else -> SCHEMA_BASE_26
    }

    /** 方案 id → 它自己的 custom 文件名；目录仍由 pkgId 决定。 */
    fun customFileName(schemaId: String): String = WanxiangPatch.customFileName(schemaId)

    /** 包里对应 [schemaId] 的那份 custom 文件。 */
    private fun customFileFor(pkgId: String, schemaId: String): File =
        File(SchemaPackStore.dir(pkgId), customFileName(schemaId))

    /**
     * 这个包配置过没有：看它的方案 custom 在不在（Base 两份任一、Pro 一份）。
     *
     * 只装包不写 custom = 裸包，用户还没选过输入方式，不该拿默认值替他配。
     */
    fun isConfigured(pkgId: String = activePackage()): Boolean {
        val dir = SchemaPackStore.dir(pkgId)
        if (!dir.isDirectory) return false
        val schemas = if (pkgId == SchemaPackStore.PRO_ID) {
            listOf(SCHEMA_PRO_26)
        } else {
            listOf(SCHEMA_BASE_26, SCHEMA_BASE_T9)
        }
        return schemas.any { File(dir, customFileName(it)).isFile }
    }

    /** algebra 节点前缀：Base 用 `base/`，Pro 用 `pro/`。 */
    private fun sectionOf(pkgId: String): String =
        if (pkgId == SchemaPackStore.PRO_ID) "pro" else "base"

    /** 包里装的是不是 Pro（决定辅助码能不能写）。 */
    fun isPro(pkgId: String): Boolean = pkgId == SchemaPackStore.PRO_ID

    private const val BEGIN = "# >>> BambooIME managed（这一段由「万象拼音」设置页生成，手改会被覆盖）"
    private const val END = "# <<< BambooIME managed"

    private const val HEADER = "# 由 BambooIME「万象拼音」设置页生成；块外内容会保留，块内每次重写。"

    private const val SEC_ALGEBRA = "  # ── 编码方式（双拼 / 辅助码 / 键位） ──"
    private const val SEC_CANDIDATE = "  # ── 候选窗 ──"
    private const val SEC_ADVANCED = "  # ── 进阶设置 ──"
    private const val SEC_IDS = "  # ── IDS 部件反查 ──"
    private const val SEC_NNLM = "  # ── 长句重排（NNLM） ──"
    private const val NNLM_SENTENCE_CUTOFF = 0.2

    /** 开长句重排时一并写入的整句截断阈值；条数读设置页的 N（translator/max_sentences）。关掉时这两行会被删掉，回到引擎默认的 1 条。 */

    /** 由本对象管理的 patch 子键；其余子键视为用户自定义，规范化时保留。 */
    private val MANAGED_KEYS =
        setOf(
            "speller/algebra",
            "menu/page_size",
            "translator/enable_user_dict",
            "translator/contextual_suggestions",
            "super_tips/tips_key",
            "wanxiang_lookup/key",
            "wanxiang_reverse/prefix",
            "quick_symbol_text/trigger",
            "partial_commit/control_digits",
            "partial_commit/first_key",
            "partial_commit/last_key",
            "schema_list",
            "nnlm/enabled",
            "nnlm/debug_log",
            "nnlm/min_chars",
            "nnlm/count",
            "nnlm/margin",
            "nnlm/margin_long",
            "filters/+",
            "translator/max_sentences",
            "translator/sentence_cutoff_threshold",
            "nnlm/model_kind",
        ) + WanxiangSchemaDefaults.QUICK_SYMBOL_LETTERS.map { "quick_symbol_text/symkey/$it" }

    /** 按包 + 布局决定用哪个方案。 */
    fun activeSchema(pkgId: String, layout: Int): String = schemaOf(pkgId, layout)

    /** 要启用哪些方案：**一次只有一个**。 */
    fun enabledSchemas(pkgId: String, layout: Int): Array<String> = arrayOf(schemaOf(pkgId, layout))

    // ------------------------------------------------------------ algebra

    /**
     * 顺序照官方模板：模糊音 → 编码方案 → 辅助码 → 键位映射。
     *
     * 键位映射必须放最后（9/14/18/26 都是「字母级别」的折叠，放在前面会把源码改掉）。
     */
    fun algebraNodes(
        pkgId: String = activePackage(),
        schemaId: String = schemaOf(pkgId, WanxiangPrefs.layout),
    ): List<String> {
        // 九键方案有自己的编码，绝不能把 26 键 algebra 写进 wanxiang_t9.custom.yaml。
        if (schemaId == SCHEMA_BASE_T9) return emptyList()
        val fuzzy = WanxiangPrefs.settingsFor(schemaId).fuzzy
        return algebraNodes(
            pkgId = pkgId,
            fuzzy = fuzzy,
            encode = WanxiangPrefs.encode,
            scheme = WanxiangPrefs.scheme,
            aux = WanxiangPrefs.aux,
            layout = WanxiangPrefs.layout,
        )
    }

    private fun algebraNodes(
        pkgId: String,
        fuzzy: Set<String>,
        encode: String,
        scheme: String,
        aux: Int,
        layout: Int,
    ): List<String> {
        val nodes = mutableListOf<String>()
        WanxiangPrefs.FUZZY_KEYS.forEach { key ->
            if (fuzzy.contains(key)) nodes += "wanxiang_algebra:/模糊音_$key"
        }
        // 节点前缀跟着包走：Base 的词库没有辅码列，必须用 base/ 那一套
        val section = sectionOf(pkgId)
        nodes += if (encode == WanxiangPrefs.ENCODE_QUANPIN) {
            "wanxiang_algebra:/$section/全拼"
        } else {
            "wanxiang_algebra:/$section/$scheme"
        }
        // 辅助码只在 Pro 词库上才有意义（Base 词库不带 `;辅码` 列）
        if (section == "pro") {
            when (aux) {
                WanxiangPrefs.AUX_DIRECT -> nodes += "wanxiang_algebra:/pro/直接辅助"
                WanxiangPrefs.AUX_INDIRECT -> nodes += "wanxiang_algebra:/pro/间接辅助"
                // Pro 词库每个音节都带 `;辅码`（如 `ā;ek`），只有挂「直接辅助」/「间接辅助」
                // 时才会被剥掉。所以 Pro 不存在「不用辅助码」这一档 —— 不用辅助码就配 Base。
                else -> Unit
            }
        }
        nodes += when (layout) {
            WanxiangPrefs.LAYOUT_18 -> "wanxiang_algebra:/18jian"
            WanxiangPrefs.LAYOUT_14 -> "wanxiang_algebra:/14jian"
            else -> "wanxiang_algebra:/26jian"
        }
        return nodes
    }

    // ------------------------------------------------------------ 渲染

    /**
     * 重写托管块：algebra（仅 Base 26 / Pro）+ 只与官方默认不同的设置行 + IDS/NNLM。
     *
     * 九键没有 algebra；当它所有设置都是默认且没有 IDS/NNLM 时块里只有空 `patch:`，
     * 由调用方删除文件而不是留下无效 YAML。
     */
    private fun renderCustomBlock(
        schemaId: String,
        pkgId: String,
        nodes: List<String>,
        settings: WanxiangSchemaSettings,
        ids: IdsConfig? = idsConfigOrNull(),
    ): String = buildString {
        val v = WanxiangSchemaDefaults.normalize(schemaId, settings)
        appendLine(BEGIN)
        appendLine("patch:")
        if (nodes.isNotEmpty()) {
            appendLine(SEC_ALGEBRA)
            appendLine("  speller/algebra:")
            appendLine("    __patch:")
            nodes.forEach { appendLine("      - $it") }
        }
        val settingLines = WanxiangPatch.settingsLines(schemaId, v)
        var candidateCommented = false
        var advancedCommented = false
        settingLines.forEach { line ->
            val trimmed = line.trimStart()
            val advanced = trimmed.startsWith("super_tips/") ||
                trimmed.startsWith("wanxiang_lookup/") ||
                trimmed.startsWith("wanxiang_reverse/") ||
                trimmed.startsWith("quick_symbol_text/") ||
                trimmed.startsWith("partial_commit/")
            if (advanced && !advancedCommented) {
                appendLine(SEC_ADVANCED)
                advancedCommented = true
            } else if (!advanced && !candidateCommented) {
                appendLine(SEC_CANDIDATE)
                candidateCommented = true
            }
            appendLine(line)
        }
        if (ids != null) {
            appendLine(SEC_IDS)
            IDS_ENGINE_LINES.forEach { appendLine(it) }
            appendIdsSection(ids) { appendLine(it) }
        }
        val nnlm = nnlmLines(ids != null)
        if (nnlm.isNotEmpty()) {
            appendLine(SEC_NNLM)
            nnlm.forEach { appendLine(it) }
        }
        append(END)
    }

    private fun renderSchemaListBlock(schema: String): String = buildString {
        appendLine(BEGIN)
        appendLine("patch:")
        appendLine("  schema_list:")
        appendLine("    - schema: $schema")
        append(END)
    }

    // ------------------------------------------------------------ 当前方案

    /**
     * 当前真正在用的方案。设置页改哪份 custom，全看它。
     *
     * 引擎没起（冷启动直接进设置）时退回我们自己的记录，避免显示成「没配置」。
     */
    fun detectedSchemaId(): String? {
        val live = com.osfans.trime.daemon.RimeDaemon.currentSchemaId
        if (live.isNotBlank() && live != ".default") return live
        return when (SchemaPackageManager.activePackageId) {
            SchemaPackStore.BASE_ID ->
                if (WanxiangPrefs.layout == WanxiangPrefs.LAYOUT_9) SCHEMA_BASE_T9 else SCHEMA_BASE_26
            SchemaPackStore.PRO_ID -> SCHEMA_PRO_26
            else -> null
        }
    }

    /** 六种判定里只留五种：Base 26 / Base 九键 / Pro / 别人的方案 / 没配置。 */
    enum class Scope { BASE_26, BASE_9, PRO_26, FOREIGN, NONE }

    fun currentScope(): Scope {
        val schema = detectedSchemaId() ?: return Scope.NONE
        return when {
            SchemaPackageManager.activePackageId == SchemaPackStore.BASE_ID && schema == SCHEMA_BASE_26 ->
                Scope.BASE_26
            SchemaPackageManager.activePackageId == SchemaPackStore.BASE_ID && schema == SCHEMA_BASE_T9 ->
                Scope.BASE_9
            SchemaPackageManager.activePackageId == SchemaPackStore.PRO_ID && schema == SCHEMA_PRO_26 ->
                Scope.PRO_26
            else -> Scope.FOREIGN
        }
    }

    /** 这个作用域改哪份 custom；null = 不归我们管，不写。 */
    fun scopeTarget(): String? = when (currentScope()) {
        Scope.BASE_26, Scope.BASE_9 -> SchemaPackStore.BASE_ID
        Scope.PRO_26 -> SchemaPackStore.PRO_ID
        else -> null
    }

    /** 当前作用域对应的 schema_id；null = 不归我们管。 */
    fun currentSchemaForWrite(): String? = when (currentScope()) {
        Scope.BASE_26 -> SCHEMA_BASE_26
        Scope.BASE_9 -> SCHEMA_BASE_T9
        Scope.PRO_26 -> SCHEMA_PRO_26
        else -> null
    }

    /** 能不能在设置页里改设置。三个万象方案各自有自己的 custom 文件，都可写。 */
    fun scopeEditable(): Boolean = when (currentScope()) {
        Scope.BASE_26, Scope.BASE_9, Scope.PRO_26 -> true
        else -> false
    }

    // ------------------------------------------------------------ 部件反查（IDS）

    /**
     * 挂进 `engine` 的四行。
     *
     * processors / segmentors / filters 是**有序链**，必须排在 ascii-composer、recognizer 之前，
     * 才能在 `I` / `O` 起头时先被拦下来；translators 是并行合并候选、顺序只影响排序，所以用 `+` 追加
     * —— 与插件作者 `examples/attach.patch.yaml` 的写法一致。
     */
    private val IDS_ENGINE_LINES = listOf(
        "  engine/processors/@before 0: ids_reverse_processor",
        "  engine/segmentors/@before 0: ids_reverse_segmentor",
        // translators 是**列表**，`/+` 只接受列表追加；写成标量会让 librime 打
        // "trying to append string to non scalar" 并让整个 patch 失败（部署中断）。
        "  engine/translators/+:",
        "    - ids_reverse_translator",
        "  engine/filters/@before 0: ids_reverse_filter",
    )

    private val IDS_ENGINE_PREFIXES = listOf(
        "engine/processors/@before 0:",
        "engine/segmentors/@before 0:",
        "engine/translators/+:",
        "- ids_reverse_translator",
        "engine/filters/@before 0:",
    )

    /**
     * 部署产物：`<包目录>/build/<schema_id>.schema.yaml`。设置页拿它做「有没有真的合并进去」自检。
     */
    fun deployedArtifact(
        pkgId: String,
        schemaId: String = schemaOf(pkgId, WanxiangPrefs.layout),
    ): File = File(SchemaPackStore.dir(pkgId), "build/$schemaId.schema.yaml")

    /** 包里对应方案的 custom 文件（设置页读回校验 / 回滚用）。 */
    fun customFile(
        pkgId: String,
        schemaId: String = schemaOf(pkgId, WanxiangPrefs.layout),
    ): File = customFileFor(pkgId, schemaId)

    /**
     * 把最近一份 `.bak*` 还原回 custom 文件。
     *
     * 只在「写完读回校验不一致」时用：宁可退回上一次的正确状态，也不留一个半截文件。
     * [backup] 的命名是 `<file>.bak-<stamp>` / `<file>.bak-legacy-<stamp>`，按修改时间取最新。
     */
    fun restoreLatestBackup(
        pkgId: String,
        schemaId: String = schemaOf(pkgId, WanxiangPrefs.layout),
    ): Boolean = runCatching {
        val file = customFileFor(pkgId, schemaId)
        val latest = file.parentFile
            ?.listFiles { f -> f.isFile && f.name.startsWith("${file.name}.bak") }
            ?.maxByOrNull { it.lastModified() }
            ?: return@runCatching false
        latest.copyTo(file, overwrite = true)
        true
    }.getOrDefault(false)

    /** 把 `ids_reverse:` 这一段拼出来（缩进两格，与 `menu/page_size` 同级）。 */
    private fun appendIdsSection(ids: IdsConfig, sink: (String) -> Unit) {
        sink("  ids_reverse:")
        sink("    data_file: \"${ids.dataFile}\"")
        sink("    search_prefix: ${ids.searchPrefix}")
        sink("    search_tag: ids_reverse_search")
        sink("    hybrid_prefix: ${ids.hybridPrefix}")
        sink("    hybrid_tag: ids_reverse_hybrid")
        sink("    max_results: ${ids.maxResults}")
        // 上游插件已用 Rime 拼写代数取代 `shuangpin_scheme`：空列表 = 全拼，不写这个字段。
        if (ids.algebra.isNotEmpty()) {
            sink("    algebra:")
            for (rule in ids.algebra) sink("      - \"$rule\"")
        }
        sink("    show_pinyin: ${ids.showPinyin}")
        sink("    show_ids: ${ids.showIds}")
        sink("    show_unicode: ${ids.showUnicode}")
        sink("    show_block: ${ids.showBlock}")
        sink("    ids_format: ${ids.idsFormat}")
        sink("    variant_trigger: \"${ids.variantTrigger}\"")
        sink("    variant_replace_key: \"${ids.variantReplaceKey}\"")
        if (ids.disabledBlocks.isNotBlank()) sink("    disabled_blocks: ${ids.disabledBlocks}")
        if (ids.searchTips.isNotBlank()) sink("    search_tips: \"${ids.searchTips}\"")
        if (ids.hybridTips.isNotBlank()) sink("    hybrid_tips: \"${ids.hybridTips}\"")
    }

    /** 删掉整段 `name:`（含它下面所有缩进更深的行）。 */
    private fun removeSection(lines: MutableList<String>, name: String) {
        val start = lines.indexOfFirst { it.trimStart().startsWith("$name:") }
        if (start < 0) return
        val indent = lines[start].indexOfFirst { !it.isWhitespace() }
        var end = start + 1
        while (end < lines.size) {
            val line = lines[end]
            if (line.isBlank()) {
                end++
                continue
            }
            val ind = line.indexOfFirst { !it.isWhitespace() }
            if (ind > indent) end++ else break
        }
        lines.subList(start, end).clear()
    }

    /** 长句重排只在「开关打开 + 模型已安装」时才写进 custom，否则引擎加载空 filter 白跑。 */
    private fun nnlmActive(): Boolean =
        NnlmModelPack.enabled(appContext) && NnlmModelPack.anyInstalled(appContext)

    /**
     * 长句重排写在 custom 里的几行：filter **追加到 filters 末尾**。
     * 去重由 uniquifier 先做，我们只把得分最高的那条挪到第一位、其余原序，
     * 所以跑在 uniquifier 之后也照样生效（完全相同文本的重复项和顺序无关）；
     * 这样就不用去数 uniquifier 的下标，Base/Pro/IDS/九键全走同一套。
     * 再放开引擎的整句条数（`script_translator` 默认只造 1 条，重排就无从排起）。
     */
    private fun nnlmLines(hasIds: Boolean): List<String> = if (!nnlmActive()) {
        emptyList()
    } else {
        // 固定追加到 filters 末尾（uniquifier 之后）：只改顺序，与去重顺序无关。
        // `/+` 追加列表必须写成两行（标量会让 librime 报
        // "trying to append string to non scalar" 并中断部署）。
        val insert = listOf("  engine/filters/+:", "    - lua_filter@*bamboo_nnlm")
        // 生成参数（与 NNLM 无关，但它们决定整句候选的条数，重排要靠它们）。
        // 固定 6：不改引擎生成条数（用户要求不干扰 rime 候选生成）；
        // nnlm/count 仍读设置页 N（默认 9），实际取 min(6, N)。
        val generation = listOf(
            "  translator/max_sentences: 6",
            "  translator/sentence_cutoff_threshold: $NNLM_SENTENCE_CUTOFF",
        )
        // NNLM 自身：N=取样个数、K=门槛、model_kind、debug_log（仅 debug 版）
        val nnlm = listOf(
            "  nnlm/enabled: true",
            "  nnlm/count: ${NnlmModelPack.maxSentences(appContext)}",
            "  nnlm/margin: ${NnlmModelPack.margin(appContext)}",
            "  nnlm/margin_long: ${NnlmModelPack.marginLong(appContext)}",
            "  nnlm/min_chars: ${NnlmModelPack.minChars(appContext)}",
            "  nnlm/model_kind: ${NnlmModelPack.modelKind(appContext)}",
            "  nnlm/debug_log: ${com.osfans.trime.BuildConfig.DEBUG}",
        )
        nnlm + insert + generation
    }


    /** 清掉上一次写进去的整句重排三行；开关关掉或换方案时要能复原。 */
    private fun MutableList<String>.dropNnlmLines() {
        removeAll { line ->
            val t = line.trimStart()
            t.startsWith("engine/filters/+:") ||
                t.startsWith("\"engine/filters/+\":") ||
                t.startsWith("engine/filters/@before ") ||
                t.startsWith("\"engine/filters/@before ") ||
                t.contains("bamboo_nnlm") ||
                t.contains("nnlm_filter@nnlm") ||
                t.startsWith("filters/+:") ||
                t.startsWith("\"filters/+\":") ||
                t.startsWith("translator/max_sentences:") ||
                t.startsWith("translator/sentence_cutoff_threshold:") ||
                t.startsWith("nnlm/enabled:") ||
                t.startsWith("nnlm/debug_log:") ||
                t.startsWith("nnlm/min_chars:") ||
                t.startsWith("nnlm/count:") ||
                t.startsWith("nnlm/margin:") ||
                t.startsWith("nnlm/margin_long:") ||
                t.startsWith("nnlm/model_kind:") ||
                t.startsWith("- nnlm_filter@nnlm") ||
                t.startsWith("# ── ")
        }
    }

    // ------------------------------------------------------------ 合并写入

    /** 取出现有托管块（含首尾标记行）。 */
    private fun blockOf(text: String): String {
        val b = text.indexOf(BEGIN)
        val e = text.indexOf(END)
        return if (b >= 0 && e > b) text.substring(b, e + END.length) else ""
    }

    /**
     * 只改托管块里由设置页管的行；路径按 `pkgId`（目录）+ [schemaId]（文件名）一起确定。
     *
     * 默认值不写：等于官方默认的键会被删掉；algebra 行、用户加的子键保持不动。
     */
    private fun mergeBlock(
        block: String,
        schemaId: String,
        settings: WanxiangSchemaSettings,
        ids: IdsConfig? = idsConfigOrNull(),
    ): String {
        val v = WanxiangSchemaDefaults.normalize(schemaId, settings)
        val lines = block.lines().toMutableList()

        lines.removeAll { it.trimStart().startsWith("- wanxiang_algebra:/模糊音_") }
        if (schemaId == SCHEMA_BASE_T9) removeSection(lines, "speller/algebra")
        // 部件反查：先整段清掉再按开关插回，避免反复「应用」堆叠出重复行。
        lines.removeAll { line -> IDS_ENGINE_PREFIXES.any { line.trimStart().startsWith(it) } }
        removeSection(lines, "ids_reverse")
        lines.dropNnlmLines()

        val wanted = WanxiangPatch.fuzzyAlgebraNodes(schemaId, v.fuzzy)
            .map { "      - $it" }
        if (wanted.isNotEmpty()) {
            val at = lines.indexOfFirst { it.trim() == "__patch:" }
            if (at >= 0) lines.addAll(at + 1, wanted)
        }

        val managedPrefixes = listOf(
            "menu/page_size:",
            "translator/enable_user_dict:",
            "translator/contextual_suggestions:",
            "super_tips/tips_key:",
            "wanxiang_lookup/key:",
            "wanxiang_reverse/prefix:",
            "quick_symbol_text/trigger:",
            "quick_symbol_text/symkey/",
            "partial_commit/control_digits:",
            "partial_commit/first_key:",
            "partial_commit/last_key:",
        )
        lines.removeAll { line ->
            val t = line.trimStart()
            managedPrefixes.any { t.startsWith(it) }
        }

        val addedSettings = WanxiangPatch.settingsLines(schemaId, v)
        if (addedSettings.isNotEmpty()) {
            val end = lines.indexOfFirst { it.trim() == END }
            val at = if (end >= 0) end else lines.size
            lines.addAll(at, addedSettings)
        }

        if (ids != null) {
            val end = lines.indexOfFirst { it.trim() == END }
            val at = if (end >= 0) end else lines.size
            val added = buildList {
                addAll(IDS_ENGINE_LINES)
                appendIdsSection(ids) { add(it) }
            }
            lines.addAll(at, added)
        }

        val nnlm = nnlmLines(ids != null)
        if (nnlm.isNotEmpty()) {
            val end = lines.indexOfFirst { it.trim() == END }
            val at = if (end >= 0) end else lines.size
            lines.addAll(at, nnlm)
        }

        // 分组注释：每次重写都重新插一遍，跟着对应组走；模块关掉时连注释一起没了。
        fun commentBeforeAny(prefixes: List<String>, comment: String) {
            val i = lines.indexOfFirst { line -> prefixes.any { line.trimStart().startsWith(it) } }
            if (i > 0 && !lines[i - 1].trimStart().startsWith("# ──")) lines.add(i, comment)
        }
        commentBeforeAny(listOf("speller/algebra:"), SEC_ALGEBRA)
        commentBeforeAny(
            listOf(
                "menu/page_size:",
                "translator/enable_user_dict:",
                "translator/contextual_suggestions:",
            ),
            SEC_CANDIDATE,
        )
        commentBeforeAny(
            listOf(
                "super_tips/tips_key:",
                "wanxiang_lookup/key:",
                "wanxiang_reverse/prefix:",
                "quick_symbol_text/trigger:",
                "quick_symbol_text/symkey/",
                "partial_commit/",
            ),
            SEC_ADVANCED,
        )
        if (ids != null) commentBeforeAny(listOf("engine/processors/@before 0: ids_reverse_processor"), SEC_IDS)
        if (nnlm.isNotEmpty()) commentBeforeAny(listOf("nnlm/enabled:"), SEC_NNLM)

        return lines.joinToString("\n")
    }

    /**
     * 设置页「应用并部署」用这个：按 [schemaId] 改对应文件里的设置行，不重建 algebra。
     *
     * @return 写入成功与否；[pkgId] 目录不存在直接返回 false（不去创建）。
     */
    fun applySettings(
        pkgId: String,
        schemaId: String,
        settings: WanxiangSchemaSettings,
        ids: IdsConfig? = idsConfigOrNull(),
    ): Boolean = runCatching {
        val dir = SchemaPackStore.dir(pkgId)
        if (!dir.isDirectory) {
            Timber.w("wanxiang: applySettings skipped, %s not installed", pkgId)
            return@runCatching false
        }
        val file = customFileFor(pkgId, schemaId)
        val old = if (file.isFile) file.readText() else ""
        val v = WanxiangSchemaDefaults.normalize(schemaId, settings)
        val base = if (hasMarkers(old)) {
            blockOf(old)
        } else {
            renderCustomBlock(
                schemaId = schemaId,
                pkgId = pkgId,
                nodes = if (schemaId == SCHEMA_BASE_T9) emptyList() else algebraNodes(pkgId, schemaId),
                settings = v,
                ids = ids,
            )
        }
        val merged = mergeBlock(base, schemaId, v, ids)
        if (isEffectivelyEmptyBlock(merged)) {
            if (file.isFile) {
                backup(file, "reset")
                file.delete()
            }
        } else {
            writeManaged(file, merged)
        }
        captureSnapshot(pkgId, schemaId)
        WanxiangPrefs.markApplied(schemaId, v)
        true
    }.getOrElse {
        Timber.w(it, "wanxiang: applySettings failed")
        false
    }

    @Deprecated("Use applySettings(pkgId, schemaId, settings, ids)")
    fun applySettings(
        pkgId: String,
        fuzzy: Set<String>,
        pageSize: Int,
        contextual: Boolean,
        ids: IdsConfig? = idsConfigOrNull(),
    ): Boolean {
        val schemaId = schemaOf(pkgId, WanxiangPrefs.layout)
        val base = WanxiangPrefs.settingsFor(schemaId)
        return applySettings(
            pkgId,
            schemaId,
            base.copy(fuzzy = fuzzy, pageSize = pageSize, contextualSuggestions = contextual),
            ids,
        )
    }

    private fun isEffectivelyEmptyBlock(block: String): Boolean = block.lines().none { line ->
        val t = line.trim()
        t.isNotEmpty() && t != "patch:" && t != BEGIN.trim() && t != END.trim() && !t.startsWith("#")
    }

    // ------------------------------------------------------------ 写入

    /** 把 [block] 塞进 [file] 的托管块位置，并保证全文只有一个顶层 `patch:`。 */
    private fun writeManaged(
        file: File,
        block: String,
    ) {
        val old = if (file.isFile) runCatching { file.readText() }.getOrNull() else null
        if (old != null && old.isNotBlank()) {
            backup(file, if (hasMarkers(old)) "bak" else "bak-legacy")
        }

        val text = when {
            old.isNullOrBlank() -> HEADER + "\n" + block + "\n"
            else -> normalize(old, block)
        }

        val patches = countTopLevelPatches(text)
        check(patches == 1) {
            "wanxiang: ${file.name} 归一化后仍有 $patches 个 patch:，拒绝写入"
        }
        // 只有 default.custom.yaml 需要 rime 的 customization 签名块
        val signed = if (file.name == DEFAULT_CUSTOM) CustomSignature.apply(text) else text
        file.writeText(signed)
        Timber.d("wanxiang: wrote ${file.name} (${signed.length} chars, patch=$patches)")
    }

    private fun hasMarkers(text: String): Boolean {
        val b = text.indexOf(BEGIN)
        val e = text.indexOf(END)
        return b >= 0 && e > b
    }

    /**
     * 没有（或残缺）托管块时的规范化：保留块外非 patch 内容 + 用户自定义的 patch 子键，
     * 丢掉旧 patch 里我们管的键，最后拼成「一个托管块」。
     */
    private fun normalize(
        old: String,
        block: String,
    ): String {
        var outside = old
        val b = old.indexOf(BEGIN)
        val e = old.indexOf(END)
        if (b >= 0 && e > b) {
            outside = old.substring(0, b) + "\n" + old.substring(e + END.length)
        }
        // 从块外剥掉所有顶层 patch 段，同时收集用户自定义子键
        val (rest, extras) = stripPatchBlocks(outside)
        val merged = if (extras.isEmpty()) block else insertExtras(block, extras)
        val head = rest.trim()
        return buildString {
            if (head.isNotEmpty()) {
                appendLine(head)
                appendLine()
            } else {
                appendLine(HEADER)
            }
            appendLine(merged)
        }
    }

    /** 去掉所有 `^patch:` 段，返回（剩余文本, 未托管的子键原文块）。 */
    private fun stripPatchBlocks(text: String): Pair<String, List<String>> {
        val lines = text.lines()
        val rest = mutableListOf<String>()
        val extras = mutableListOf<String>()
        var inPatch = false
        var childIndent = -1
        var currentKey: String? = null
        var currentBlock = mutableListOf<String>()

        fun flush() {
            val key = currentKey
            if (key != null && currentBlock.isNotEmpty() && key !in MANAGED_KEYS) {
                extras += currentBlock
            }
            currentKey = null
            currentBlock = mutableListOf()
        }

        lines.forEach { line ->
            if (line.startsWith("patch:") && line.trim() == "patch:") {
                flush()
                inPatch = true
                childIndent = -1
                return@forEach
            }
            if (inPatch) {
                val indent = line.length - line.trimStart().length
                if (line.isBlank()) return@forEach
                if (indent == 0) {
                    // patch 段结束，交还给 rest
                    flush()
                    inPatch = false
                    rest += line
                    return@forEach
                }
                // 子键缩进取「patch 下第一条子行」的缩进：2 空格、4 空格、tab 一视同仁
                if (childIndent < 0) childIndent = indent
                if (indent == childIndent) {
                    flush()
                    val key = line.trim().substringBefore(':').trim()
                    currentKey = key
                    currentBlock = mutableListOf(line)
                    return@forEach
                }
                currentBlock += line
                return@forEach
            }
            rest += line
        }
        flush()
        return rest.joinToString("\n") to extras
    }

    /** 把用户自定义子键插到托管块里 `# <<< BambooIME managed` 之前。 */
    private fun insertExtras(
        block: String,
        extras: List<String>,
    ): String {
        val idx = block.indexOf(END)
        if (idx < 0) return block
        val injected = extras.joinToString("\n") { it.trimEnd() }
        return block.substring(0, idx) + injected + "\n" + block.substring(idx)
    }

    private fun countTopLevelPatches(text: String): Int =
        text.lines().count { it.startsWith("patch:") && it.trim() == "patch:" }

    private fun backup(
        file: File,
        kind: String,
    ) {
        runCatching {
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            val bak = File(file.parentFile, "${file.name}.$kind-$stamp")
            file.copyTo(bak, overwrite = true)
            // 只留最近 3 份
            file.parentFile?.listFiles { f -> f.name.startsWith("${file.name}.$kind-") }
                ?.sortedByDescending { it.name }
                ?.drop(3)
                ?.forEach { it.delete() }
        }.onFailure { Timber.w(it, "wanxiang: backup ${file.name} failed") }
    }

    /**
     * 首次释放内置包时调用：只在文件**不存在**时写一份默认配置。
     *
     * 不需要 [WanxiangPrefs] 初始化（释放发生在后台线程、可能早于输入法启动）。
     */
    fun writeInitialConfigIfMissing(
        dir: File,
        pkgId: String = SchemaPackStore.BASE_ID,
    ) {
        runCatching {
            dir.mkdirs()
            val schemaId = schemaOf(pkgId, WanxiangPrefs.LAYOUT_26)
            val main = File(dir, customFileName(schemaId))
            if (!main.exists()) {
                val nodes = if (schemaId == SCHEMA_BASE_T9) {
                    emptyList()
                } else {
                    algebraNodes(
                        pkgId = pkgId,
                        fuzzy = emptySet(),
                        encode = WanxiangPrefs.ENCODE_QUANPIN,
                        scheme = WanxiangPrefs.SCHEMES.first(),
                        aux = WanxiangPrefs.AUX_NONE,
                        layout = WanxiangPrefs.LAYOUT_26,
                    )
                }
                writeManaged(
                    main,
                    renderCustomBlock(
                        schemaId = schemaId,
                        pkgId = pkgId,
                        nodes = nodes,
                        settings = WanxiangSchemaDefaults.defaults(schemaId),
                        ids = null,
                    ),
                )
            }
            val defaultsFile = File(dir, DEFAULT_CUSTOM)
            if (!defaultsFile.exists()) {
                writeManaged(defaultsFile, renderSchemaListBlock(schemaOf(pkgId, WanxiangPrefs.LAYOUT_26)))
            }
        }.onFailure { Timber.w(it, "wanxiang: writeInitialConfigIfMissing failed") }
    }

    /** 生成 `schema_list`（只放 [enabledSchemas] 里的那一个）。 */
    private fun writeSchemaList(pkgId: String): Boolean {
        val file = File(SchemaPackStore.dir(pkgId), DEFAULT_CUSTOM)
        return runCatching {
            writeManaged(file, renderSchemaListBlock(schemaOf(pkgId, WanxiangPrefs.layout)))
            true
        }.onFailure { Timber.w(it, "wanxiang: write $DEFAULT_CUSTOM failed") }
            .getOrDefault(false)
    }

    /**
     * 把当前方案的状态全部写盘（不动 rime，不部署）。返回是否全部成功。
     *
     * 只写当前布局对应的那份 custom；默认设置不落盘（块为空时删掉文件）。
     */
    fun writeAll(pkgId: String = activePackage()): Boolean {
        if (!SchemaPackStore.isInstalled(pkgId)) return false
        val schemaId = schemaOf(pkgId, WanxiangPrefs.layout)
        val settings = WanxiangPrefs.settingsFor(schemaId)
        val ok = runCatching {
            val file = customFileFor(pkgId, schemaId)
            val block = renderCustomBlock(
                schemaId = schemaId,
                pkgId = pkgId,
                nodes = algebraNodes(pkgId, schemaId),
                settings = settings,
            )
            if (isEffectivelyEmptyBlock(block)) {
                if (file.isFile) {
                    backup(file, "reset")
                    file.delete()
                }
            } else {
                writeManaged(file, block)
            }
        }.onFailure { Timber.w(it, "wanxiang: write custom of $pkgId failed") }
            .isSuccess && writeSchemaList(pkgId)

        if (ok) {
            WanxiangPrefs.markApplied(schemaId, settings)
            captureSnapshot(pkgId, schemaId)
        }
        return ok
    }

    /** 部署写盘成功后，把该方案当前 custom 全文存成快照（切换时恢复用）。 */
    private fun captureSnapshot(pkgId: String, schemaId: String) {
        runCatching {
            val custom = customFileFor(pkgId, schemaId)
            if (custom.isFile) {
                custom.copyTo(snapshotFile(schemaId), overwrite = true)
            } else {
                snapshotFile(schemaId).delete()
            }
        }.onFailure { Timber.w(it, "wanxiang: capture snapshot $schemaId failed") }
    }

    /**
     * 切到 [schema] 前调用：把该方案「最后一次部署」的 custom 全文原样拷回。
     *
     * 三个方案各用各的 custom 文件和快照；没有快照就保持现状，不再拿 Base 的块去生成九键。
     */
    fun restoreSnapshot(schema: String) {
        if (schema != SCHEMA_BASE_26 && schema != SCHEMA_BASE_T9 && schema != SCHEMA_PRO_26) return
        runCatching {
            val pkg =
                if (schema == SCHEMA_PRO_26) SchemaPackStore.PRO_ID else SchemaPackStore.BASE_ID
            val target = customFileFor(pkg, schema)
            val snap = snapshotFile(schema)
            if (snap.isFile) {
                val content = snap.readText()
                if (target.isFile && target.readText() == content) return@runCatching
                backup(target, "switch")
                target.writeText(content)
            }
        }.onFailure { Timber.w(it, "wanxiang: restore snapshot $schema failed") }
    }

    /**
     * 启动时自检：每个方案的 custom（以及 default.custom）出现多个 `patch:` 时就地归一化。
     *
     * @return 是否真的修过
     */
    fun repairIfNeeded(): Boolean {
        var fixed = false
        listOf(SchemaPackStore.BASE_ID, SchemaPackStore.PRO_ID)
            .filter { SchemaPackStore.isInstalled(it) }
            .forEach { pkgId ->
                val dir = SchemaPackStore.dir(pkgId)
                val schemas = if (pkgId == SchemaPackStore.PRO_ID) {
                    listOf(SCHEMA_PRO_26)
                } else {
                    listOf(SCHEMA_BASE_26, SCHEMA_BASE_T9)
                }
                schemas.forEach { schemaId ->
                    val f = File(dir, customFileName(schemaId))
                    val broken = runCatching {
                        f.isFile && countTopLevelPatches(f.readText()) > 1
                    }.getOrDefault(false)
                    if (broken) {
                        Timber.w("wanxiang: %s/%s 发现重复 patch:，开始归一化", pkgId, schemaId)
                        if (applySettings(pkgId, schemaId, WanxiangPrefs.settingsFor(schemaId))) {
                            fixed = true
                        }
                    }
                }
                val defaultFile = File(dir, DEFAULT_CUSTOM)
                val defaultBroken = runCatching {
                    defaultFile.isFile && countTopLevelPatches(defaultFile.readText()) > 1
                }.getOrDefault(false)
                if (defaultBroken && writeSchemaList(pkgId)) fixed = true
            }
        return fixed
    }

    /** 当前生效方案的简要摘要（预览页用）。 */
    fun summary(): String = buildString {
        append("输入方式：").append(
            when (WanxiangPrefs.layout) {
                WanxiangPrefs.LAYOUT_9 -> "九宫格（9 键）"
                WanxiangPrefs.LAYOUT_18 -> "18 键"
                WanxiangPrefs.LAYOUT_14 -> "14 键（用 26 键键盘模拟）"
                else -> "全键盘（26 键）"
            },
        ).append('\n')
        if (WanxiangPrefs.layout == WanxiangPrefs.LAYOUT_9) {
            append("编码方案：全拼（九键固定全拼）\n")
        } else {
            append("编码方案：").append(
                if (WanxiangPrefs.encode == WanxiangPrefs.ENCODE_QUANPIN) "全拼" else WanxiangPrefs.scheme,
            ).append('\n')
        }
        append("辅助码：").append(
            when (WanxiangPrefs.aux) {
                WanxiangPrefs.AUX_DIRECT -> "直接辅助"
                WanxiangPrefs.AUX_INDIRECT -> "间接辅助"
                else -> "关闭"
            },
        ).append('\n')
        append("候选数：").append(
            WanxiangPrefs.settingsFor(activeSchema(activePackage(), WanxiangPrefs.layout)).pageSize,
        ).append('\n')
        append("方案包：").append(if (isPro(activePackage())) "Pro（下载）" else "Base（内置）")
            .append('\n')
        append("启用方案：").append(activeSchema(activePackage(), WanxiangPrefs.layout))
    }

}
