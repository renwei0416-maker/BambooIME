/*
 * SPDX-FileCopyrightText: 2025 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.actions.wanxiang

import com.osfans.trime.actions.ids.IdsConfig
import com.osfans.trime.actions.ids.idsConfigOrNull
import com.osfans.trime.actions.correction.CorrectionManager
import com.osfans.trime.data.packaging.CustomWriteLock
import com.osfans.trime.data.packaging.CustomSignature
import com.osfans.trime.data.packaging.PackageSchemaList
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
 *  * 有托管块 → 只替换托管块；块外内容原样保留。
 *  * 所有模块生成的内容都收在顶部托管块里；用户自己的 patch 子键统一放在块外底部，
 *    两者之间由一行 [USER_SECTION] 注释分隔。用户区仍然缩进在同一个 `patch:` 下，
 *    所以全文依旧只有一个顶层 `patch:`。
 *  * 没有托管块（旧版本留下的、或 librime 自己重写的）→ 先规范化：
 *    备份成 `*.bak-legacy-*`，把块外我们不管的键（用户加的）搬进新托管块，其余丢弃。
 *  * 我们管的键只有四个 + `schema_list`，见 [MANAGED_KEYS]。
 *  * `patch:` 段里的注释（包括顶格写的注释）只是注释：不结束该段，也不算子键。
 *  * 拼音纠错模块写在 `patch:` 里的块（[CorrectionManager] 的两个标记之间）在重写托管块时原样保留。
 */
object WanxiangCustom {

    /** Base 包（内置）的 26 键方案 id。 */
    const val SCHEMA_BASE_26 = WANXIANG_SCHEMA_BASE_26

    /** 官方 Base 九键方案 id（胶囊可切进官方 T9；键盘 9 键的自建转写走 Base/Pro 主方案）。 */
    const val SCHEMA_BASE_T9 = WANXIANG_SCHEMA_BASE_T9

    /** Pro 包（下载）的 26 键方案 id。 */
    const val SCHEMA_PRO_26 = WANXIANG_SCHEMA_PRO_26

    private const val DEFAULT_CUSTOM = "default.custom.yaml"

    /**
     * 当前活动包里确实有万象 Base / Pro 主方案就返回它（按目录判断，不要求 manifest 或内置包 id）。
     * 官方 `wanxiang_t9` 和别人的普通方案不算。
     */
    fun currentPackage(): String? {
        val id = SchemaPackageManager.activePackageId
        if (id.isBlank()) return null
        return id.takeIf { SchemaPackStore.hasSchemaFiles(SchemaPackStore.dir(it)) }
    }

    /**
     * 找一个确实装着指定角色主方案的包：优先当前活动包，其次规范目录（wanxiang-base/pro）。
     *
     * 判据是目录里的 `wanxiang.schema.yaml` / `wanxiang_pro.schema.yaml`，不是
     * `pkg-manifest.json`：用户手动拷入、没有下载器 manifest 的包也要能用。
     */
    fun packageForRole(pro: Boolean): String? {
        val schemaFile = if (pro) "$SCHEMA_PRO_26.schema.yaml" else "$SCHEMA_BASE_26.schema.yaml"
        fun hasRole(pkgId: String): Boolean = File(SchemaPackStore.dir(pkgId), schemaFile).isFile
        val active = SchemaPackageManager.activePackageId
        if (active.isNotBlank() && hasRole(active)) return active
        val canonical = if (pro) SchemaPackStore.PRO_ID else SchemaPackStore.BASE_ID
        return canonical.takeIf(::hasRole)
    }

    fun activePackage(): String =
        currentPackage() ?: if (SchemaPackStore.isActive(SchemaPackStore.PRO_ID)) {
            SchemaPackStore.PRO_ID
        } else {
            SchemaPackStore.BASE_ID
        }

    /**
     * 这次配置该落到哪个包 —— 唯一判据。
     *
     * 辅助码是「选包」的开关：要辅助码就是 Pro（Pro 没有「不用辅助码」这一档），
     * 不要辅助码就是 Base（Base 词库本来就没有辅码列）。
     */
    fun targetPackage(): String {
        val wantsAux = WanxiangPrefs.aux != WanxiangPrefs.AUX_NONE
        val canonical = if (wantsAux) SchemaPackStore.PRO_ID else SchemaPackStore.BASE_ID
        return packageForRole(wantsAux) ?: canonical
    }

    /**
     * 包 + 键盘形态 → 该包的主方案 id。
     *
     * 26/18/14/9 键都由同一主方案的 `speller/algebra` 派生（Base `wanxiang`、Pro `wanxiang_pro`），
     * 所以布局不再决定方案 id；官方 `wanxiang_t9` 只在胶囊切到它时作为 live schema 单独处理。
     */
    fun schemaOf(pkgId: String, layout: Int): String {
        // 纯逻辑测试里没有 Android 的 DataManager，读不到目录时按规范包 id 兜底。
        // 真机上仍以目录里的主方案文件为准，手动拷入的 Pro 不要求目录叫内置 id。
        val dir = runCatching { SchemaPackStore.dir(pkgId) }.getOrNull()
        if (dir != null) {
            if (File(dir, "$SCHEMA_PRO_26.schema.yaml").isFile) return SCHEMA_PRO_26
            if (File(dir, "$SCHEMA_BASE_26.schema.yaml").isFile) return SCHEMA_BASE_26
        }
        return if (pkgId == SchemaPackStore.PRO_ID) SCHEMA_PRO_26 else SCHEMA_BASE_26
    }

    /** 目录里有 Pro 主方案就按 Pro 处理；不要求目录名是内置的 wanxiang-pro。 */
    internal fun schemaIdInDir(dir: File): String =
        if (File(dir, "$SCHEMA_PRO_26.schema.yaml").isFile) SCHEMA_PRO_26 else SCHEMA_BASE_26

    /** 方案 id → 它自己的 custom 文件名；目录仍由 pkgId 决定。 */
    fun customFileName(schemaId: String): String = WanxiangPatch.customFileName(schemaId)

    /** 指定目录里对应 [schemaId] 的那份 custom 文件；目录不一定是内置 Base/Pro 包。 */
    fun customFileInDir(dir: File, schemaId: String): File =
        File(dir, customFileName(schemaId))

    /** 包里对应 [schemaId] 的那份 custom 文件。 */
    private fun customFileFor(pkgId: String, schemaId: String): File =
        customFileInDir(SchemaPackStore.dir(pkgId), schemaId)

    /**
     * 这个包配置过没有：看它的方案 custom 在不在（Base 两份任一、Pro 一份）。
     *
     * 只装包不写 custom = 裸包，用户还没选过输入方式，不该拿默认值替他配。
     */
    fun isConfigured(pkgId: String = activePackage()): Boolean {
        val dir = SchemaPackStore.dir(pkgId)
        if (!dir.isDirectory) return false
        val schemas = listOf(SCHEMA_BASE_26, SCHEMA_BASE_T9, SCHEMA_PRO_26)
            .filter { File(dir, "$it.schema.yaml").isFile }
        return schemas.any { File(dir, customFileName(it)).isFile }
    }

    /** 目录里装的是不是 Pro（决定辅助码能不能写）；不依赖目录名是否叫内置 id。 */
    fun isPro(pkgId: String): Boolean {
        val dir = runCatching { SchemaPackStore.dir(pkgId) }.getOrNull()
        if (dir != null) {
            if (File(dir, "$SCHEMA_PRO_26.schema.yaml").isFile) return true
            if (File(dir, "$SCHEMA_BASE_26.schema.yaml").isFile) return false
        }
        return pkgId == SchemaPackStore.PRO_ID
    }

    private const val BEGIN = "# >>> BambooIME managed（这一段由「万象拼音」设置页生成，手改会被覆盖）"
    private const val END = "# <<< BambooIME managed"

    private const val HEADER = "# 由 BambooIME「万象拼音」设置页生成；块外内容会保留，块内每次重写。"

    /** 托管块与用户自定义区之间的唯一分隔注释；用户区放在 END 之后，仍缩进在同一个 patch: 下。 */
    private const val USER_SECTION = "# ── 以下是你自己的自定义 patch（BambooIME 不会改动） ──"

    private const val SEC_ALGEBRA = "  # ── 编码方式（双拼 / 辅助码 / 键位） ──"
    private const val SEC_CANDIDATE = "  # ── 候选窗 ──"
    private const val SEC_ADVANCED = "  # ── 进阶设置 ──"
    private const val SEC_IDS = "  # ── IDS 部件反查 ──"
    private const val SEC_NNLM = "  # ── 长句重排（NNLM） ──"
    private const val NNLM_SENTENCE_CUTOFF = 0.2
    private val OWN_SECTION_COMMENTS = setOf(SEC_ALGEBRA, SEC_CANDIDATE, SEC_ADVANCED, SEC_IDS, SEC_NNLM)
        .map { it.trim() }
        .toSet()

    /** 开长句重排时一并写入的整句截断阈值；条数读设置页的 N（translator/max_sentences）。关掉时这两行会被删掉，回到引擎默认的 1 条。 */

    /** 由本对象管理的 patch 子键；其余子键视为用户自定义，规范化时保留。 */
    private val MANAGED_KEYS =
        setOf(
            "speller/algebra",
            "speller/initials",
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
            "translator/max_sentences",
            "translator/sentence_cutoff_threshold",
            "nnlm/model_kind",
            "ids_reverse",
            "engine/processors/@before 0",
            "engine/segmentors/@before 0",
            "engine/filters/@before 0",
            "engine/translators/@after last",
        ) + WanxiangSchemaDefaults.QUICK_SYMBOL_LETTERS.map { "quick_symbol_text/symkey/$it" }

    /**
     * 多个模块共用的 `/+` 列表键。WanxiangCustom 不能把整段当作自有键丢掉，只清自己的项，
     * 其余模块的项在 [normalize] 时并回托管块里的同名列表。
     */
    private val SHARED_LIST_KEYS =
        setOf(
            "engine/translators/+",
            "engine/filters/+",
            "filters/+",
            "speller/algebra/+",
            "speller/algebra/0+",
        )

    /** 上述共用列表里属于 WanxiangCustom 自己的项。speller 的常量在文件靠后声明，按需取避免初始化顺序问题。 */
    private fun ownSharedListItems(key: String): Set<String> =
        when (key) {
            "engine/translators/+" -> setOf("- ids_reverse_translator")
            "engine/filters/+" -> setOf("- lua_filter@*bamboo_nnlm")
            "filters/+" -> setOf("- nnlm_filter@nnlm")
            "speller/algebra/+" -> t9AlgebraRules().map { "- $it" }.toSet()
            "speller/algebra/0+" -> setOf("- $T9_INPUT_METHOD_MARKER")
            else -> emptySet()
        }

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
        val aux = if (isPro(pkgId)) {
            val existing = runCatching {
                val file = customFileFor(pkgId, schemaId)
                if (file.isFile) file.readText() else null
            }.getOrNull()
            effectiveProAux(WanxiangPrefs.aux, existing)
        } else {
            WanxiangPrefs.aux
        }
        return algebraNodes(
            pkgId = pkgId,
            fuzzy = fuzzy,
            encode = WanxiangPrefs.encode,
            scheme = WanxiangPrefs.scheme,
            aux = aux,
            layout = WanxiangPrefs.layout,
        )
    }

    /**
     * 按目录里的方案 custom 计算 algebra 节点。
     *
     * Base / Pro 语义由 [schemaId] 决定，与目录名是不是内置包无关：用户自己文件夹下的
     * `wanxiang_pro` 仍要用 `pro/` 节点，`wanxiang` 仍要用 `base/` 节点。
     */
    internal fun algebraNodesInDir(dir: File, schemaId: String): List<String> {
        if (schemaId == SCHEMA_BASE_T9) return emptyList()
        val pro = schemaId == SCHEMA_PRO_26
        val fuzzy = WanxiangPrefs.settingsFor(schemaId).fuzzy
        val aux = if (pro) {
            val existing = runCatching {
                val file = customFileInDir(dir, schemaId)
                if (file.isFile) file.readText() else null
            }.getOrNull()
            effectiveProAux(WanxiangPrefs.aux, existing)
        } else {
            WanxiangPrefs.aux
        }
        return algebraNodes(
            pro = pro,
            fuzzy = fuzzy,
            encode = WanxiangPrefs.encode,
            scheme = WanxiangPrefs.scheme,
            aux = aux,
            layout = WanxiangPrefs.layout,
        )
    }

    /**
     * Pro 的全局辅助码偏好是「不用」时，优先沿用现有 custom 里已经写进去的辅助码，
     * 没有可沿用的才回退到 Pro 官方默认的「直接辅助」。
     *
     * 单靠全局偏好会在「Pro 在用、向导里选了不用/被重置过」时把辅助码节点丢掉；
     * Pro 词库每个音节都带 `;辅码`，缺了节点会完全打不出字。
     */
    internal fun effectiveProAux(preferredAux: Int, existingCustomText: String?): Int {
        if (preferredAux == WanxiangPrefs.AUX_DIRECT || preferredAux == WanxiangPrefs.AUX_INDIRECT) {
            return preferredAux
        }
        return auxOfCustomText(existingCustomText) ?: WanxiangPrefs.AUX_DIRECT
    }

    /** 从 custom 文本读出已经写入的 Pro 辅助码节点；只看托管块，忽略注释行。 */
    internal fun auxOfCustomText(text: String?): Int? {
        val source = text?.takeIf { hasMarkers(it) }?.let { blockOf(it) } ?: text ?: return null
        return source.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .mapNotNull { line ->
                when {
                    line.contains("wanxiang_algebra:/pro/直接辅助") -> WanxiangPrefs.AUX_DIRECT
                    line.contains("wanxiang_algebra:/pro/间接辅助") -> WanxiangPrefs.AUX_INDIRECT
                    else -> null
                }
            }
            .lastOrNull()
    }

    /** 旧版同步写出的 Pro 托管块缺少辅助码节点时返回 true，用于同布局场景下也能触发重写修复。 */
    internal fun proAuxMissingInCustomText(text: String?): Boolean =
        text != null && hasMarkers(text) && auxOfCustomText(text) == null

    internal fun algebraNodes(
        pkgId: String,
        fuzzy: Set<String>,
        encode: String,
        scheme: String,
        aux: Int,
        layout: Int,
    ): List<String> = algebraNodes(isPro(pkgId), fuzzy, encode, scheme, aux, layout)

    /** 按「是否 Pro」生成 algebra 节点；目录/包名不参与语义判断。 */
    internal fun algebraNodes(
        pro: Boolean,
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
        // 节点前缀跟着方案语义走：Base 的词库没有辅码列，必须用 base/ 那一套
        val section = if (pro) "pro" else "base"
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
                // 时才会被剥掉。所以 Pro 不存在「不用辅助码」这一档；兜底永远落直接辅助。
                else -> nodes += "wanxiang_algebra:/pro/直接辅助"
            }
        }
        nodes += layoutAlgebraNodes(layout)
        return nodes
    }

    /** 九键源规则末尾的无操作标记，用来识别已生成的九键转写；旧版只有 `9jian` 的配置不算。 */
    internal const val T9_ALGEBRA_MARKER = "xform/⓽//"

    /**
     * 九键转写「保留小写方案码字母，同时派生数字写法」的格式标记。
     *
     * 旧版把字母全部 xlit 成数字，字典索引里只剩数字，读不到方案码；新版照官方
     * `wanxiang_t9.schema.yaml` 的写法：先 derive 一份大写副本，再把大写 xlit 成数字，
     * 小写方案码原样保留，所以字母与数字都能命中。旧 custom 缺这一行就判定为过期，自动重写部署。
     */
    internal const val T9_CODE_MARKER = "derive/^(.*)$/\\U$1/"

    /**
     * 万象 Lua 识别九键输入法的标记（官方 `wanxiang_t9` 同样用 `xform/ⅱ//`）。
     *
     * 主方案原本是 26 键 algebra（小鹤双拼带 `xform/Ⅲ//` 等标记），必须把 `ⅱ` 插到列表下标 0，
     * 否则 Lua 会先识别出双拼类型，super_processor 会把数字当成选词键（按 8 再按 3 直接选候选）。
     */
    internal const val T9_INPUT_METHOD_MARKER = "xform/ⅱ//"

    /**
     * 九键键位映射。
     *
     * 不能直接挂官方 `9jian`：它只把字母折叠成数字，Base/Pro 的双拼方案会产出 `;`（ing）、
     * Pro 辅助码会带 `/`，且主方案 `initials` 不含数字，结果九键打不出来。
     * 这里先在无调拼写上做一次性 9 键归一，再把字母（含 Pro 辅助码的大写字母）映射到数字。
     *
     * 这些是**字面公式**，必须写进 `speller/algebra/+`。不能塞进 `speller/algebra.__patch`：
     * librime 的 `__patch` 会把列表里的字符串一律当作引用路径（也不支持列表项直接写公式）。
     */
    private val T9_ALGEBRA_RULES = listOf(
        "erase/.*\\d.*/",
        "xform/◯/;/",
        "xlit/;/4/",
        "xform|/||",
        T9_CODE_MARKER,
        "xlit/ABCDEFGHIJKLMNOPQRSTUVWXYZ/22233344455566677778889999/",
        T9_ALGEBRA_MARKER,
    )

    internal fun t9AlgebraRules(): List<String> = T9_ALGEBRA_RULES

    /** 26/18/14/9 键共用的布局转写节点。 */
    internal fun layoutAlgebraNodes(layout: Int): List<String> = when (layout) {
        WanxiangPrefs.LAYOUT_18 -> listOf("wanxiang_algebra:/18jian")
        WanxiangPrefs.LAYOUT_14 -> listOf("wanxiang_algebra:/14jian")
        // 九键字面公式由 [t9AlgebraRules] 写进 speller/algebra/+，这里没有引用节点。
        WanxiangPrefs.LAYOUT_9 -> emptyList()
        else -> listOf("wanxiang_algebra:/26jian")
    }

    /** 主方案九键额外需要的 initials（官方完整 T9 同样带数字）。 */
    internal const val T9_INITIALS =
        "zyxwvutsrqponmlkjihgfedcbaZYXWVUTSRQPONMLKJIHGFEDCBA9876543210/"

    /** 只有 Base/Pro 主方案的九键才补数字 initials；官方 `wanxiang_t9` 本身已有。 */
    internal fun needsT9Initials(schemaId: String, layout: Int): Boolean =
        layout == WanxiangPrefs.LAYOUT_9 && schemaId != SCHEMA_BASE_T9

    /** 九键字面公式是否已经以新版形式（`speller/algebra/+`）写入。 */
    internal fun hasT9AlgebraSection(text: String?): Boolean {
        val source = text?.takeIf { hasMarkers(it) }?.let { blockOf(it) } ?: text ?: return false
        return source.lineSequence().any { line ->
            val t = line.trim()
            t.startsWith("speller/algebra/+:") || t.startsWith("\"speller/algebra/+\":")
        }
    }

    /** 该文件里的九键转写是否已是可生效的新格式（`speller/algebra/+`）。 */
    fun isT9FormatCurrent(pkgId: String, schemaId: String): Boolean {
        return isT9FormatCurrentInDir(SchemaPackStore.dir(pkgId), schemaId)
    }

    /** 指定目录里的九键转写是否已是可生效的新格式（`speller/algebra/+`）。 */
    fun isT9FormatCurrentInDir(dir: File, schemaId: String): Boolean {
        val file = customFileInDir(dir, schemaId)
        if (!file.isFile) return false
        val text = runCatching { file.readText() }.getOrNull()
        return hasT9AlgebraSection(text) && hasT9InputMethodMarker(text) && hasT9CodeMarker(text)
    }

    /** 九键 algebra 是否已是保留小写方案码 + 派生数字的新格式（旧版字母全转数字的不算）。 */
    internal fun hasT9CodeMarker(text: String?): Boolean {
        val source = text?.takeIf { hasMarkers(it) }?.let { blockOf(it) } ?: text ?: return false
        return source.lineSequence().any { it.trim() == "- $T9_CODE_MARKER" }
    }

    /** Lua 是否能在 algebra 开头识别出九键输入法（必须有前置的 `speller/algebra/0+` 标记）。 */
    internal fun hasT9InputMethodMarker(text: String?): Boolean {
        val source = text?.takeIf { hasMarkers(it) }?.let { blockOf(it) } ?: text ?: return false
        var expectMarker = false
        for (raw in source.lineSequence()) {
            val t = raw.trim()
            if (t.isEmpty() || t.startsWith("#")) continue
            if (expectMarker) return t == "- $T9_INPUT_METHOD_MARKER"
            if (t == "speller/algebra/0+:" || t == "\"speller/algebra/0+\":") {
                expectMarker = true
            }
        }
        return false
    }

    /** 生成托管块里的 algebra 行（纯函数，便于单测校验 `__patch` 与 `/+` 的边界）。 */
    internal fun algebraSectionLines(nodes: List<String>, t9: Boolean): List<String> = buildList {
        if (nodes.isNotEmpty()) {
            add("  speller/algebra:")
            add("    __patch:")
            nodes.forEach { add("      - $it") }
        }
        if (t9) {
            add("  speller/algebra/+:")
            t9AlgebraRules().forEach { add("    - $it") }
            add("  speller/algebra/0+:")
            add("    - $T9_INPUT_METHOD_MARKER")
        }
    }

    // ------------------------------------------------------------ 渲染

    /**
     * 重写托管块：algebra（Base / Pro 主方案）+ 只与官方默认不同的设置行 + IDS/NNLM。
     *
     * 官方 T9 不写 algebra；当它所有设置都是默认且没有 IDS/NNLM 时块里只有空 `patch:`，
     * 由调用方删除文件而不是留下无效 YAML。
     */
    private fun renderCustomBlock(
        schemaId: String,
        pkgId: String,
        nodes: List<String>,
        settings: WanxiangSchemaSettings,
        ids: IdsConfig? = idsConfigOrNull(),
        t9Initials: Boolean = false,
    ): String = buildString {
        val v = WanxiangSchemaDefaults.normalize(schemaId, settings)
        appendLine(BEGIN)
        appendLine("patch:")
        val algebraLines = algebraSectionLines(nodes, t9Initials)
        if (algebraLines.isNotEmpty()) {
            appendLine(SEC_ALGEBRA)
            algebraLines.forEach { appendLine(it) }
        }
        if (t9Initials) {
            appendLine("  speller/initials: $T9_INITIALS")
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
        val nnlm = nnlmLines()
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
        val pkg = currentPackage() ?: return null
        return schemaOf(pkg, WanxiangPrefs.layout)
    }

    /** 六种判定里只留五种：Base 26 / Base 九键 / Pro / 别人的方案 / 没配置。 */
    enum class Scope { BASE_26, BASE_9, PRO_26, FOREIGN, NONE }

    fun currentScope(): Scope {
        val schema = detectedSchemaId() ?: return Scope.NONE
        val pkg = currentPackage() ?: return Scope.FOREIGN
        val dir = SchemaPackStore.dir(pkg)
        val hasBase = File(dir, "$SCHEMA_BASE_26.schema.yaml").isFile
        val hasT9 = File(dir, "$SCHEMA_BASE_T9.schema.yaml").isFile
        val hasPro = File(dir, "$SCHEMA_PRO_26.schema.yaml").isFile
        return when {
            schema == SCHEMA_BASE_26 && hasBase -> Scope.BASE_26
            schema == SCHEMA_BASE_T9 && hasT9 -> Scope.BASE_9
            schema == SCHEMA_PRO_26 && hasPro -> Scope.PRO_26
            else -> Scope.FOREIGN
        }
    }

    /** 这个作用域改哪份 custom；null = 不归我们管，不写。 */
    fun scopeTarget(): String? = when (currentScope()) {
        Scope.BASE_26, Scope.BASE_9, Scope.PRO_26 -> currentPackage()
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
     * 才能在 `I` / `O` 起头时先被拦下来，所以用 `@before 0`。
     * translators 是并行合并候选、顺序只影响排序，用列表锚点 `@after last` 追加到末尾
     * —— 与插件作者 `examples/attach.patch.yaml` 里 `+` 的追加语义一致，但不写 `/+`：
     *
     * 但 **不能用 `/+` 追加**：custom 的 `patch:` 里只要同时有 `__include`（如用户自己引入的
     * renwei 配置），librime 在合并 include 时会用 MergeTree 把整张 patch map 写回，期间
     * `StripOperator` 会把字面键 `engine/translators/+` 改成普通键 `engine/translators`，
     * 随后 PatchLiteral 把它当普通赋值，整张 translators 列表只剩我们的这一项。
     * 用不带 `/+` 的列表锚点 `@after last` 插到末尾，include 合并不会改写它。
     */
    internal val IDS_ENGINE_LINES = listOf(
        "  engine/processors/@before 0: ids_reverse_processor",
        "  engine/segmentors/@before 0: ids_reverse_segmentor",
        // 不要改回 `engine/translators/+`：见上方 KDoc，custom 里有 __include 时会被吞成覆盖。
        "  engine/translators/@after last: ids_reverse_translator",
        "  engine/filters/@before 0: ids_reverse_filter",
    )

    /** IDS 自己写出的标量/列表项；清理时只认这些值，不按整条 engine 路径误删别人的模块。 */
    private val IDS_OWN_LINES = setOf(
        "engine/processors/@before 0: ids_reverse_processor",
        "engine/segmentors/@before 0: ids_reverse_segmentor",
        "engine/translators/@after last: ids_reverse_translator",
        "engine/filters/@before 0: ids_reverse_filter",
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

    /**
     * 只从某个 `/+` 列表里删除指定的一条自有项；列表里若还有别人的项就保留列表，
     * 空了才一并删掉列表键。绝不按整条 `engine/filters/+` 路径清空合作模块的追加项。
     */
    private fun MutableList<String>.removeOwnListItems(key: String, item: String) {
        var i = 0
        while (i < size) {
            val t = get(i).trimStart()
            val colon = t.indexOf(':')
            val candidate = if (colon >= 0) t.substring(0, colon).trim().trim('"', '\'') else ""
            if (candidate != key) {
                i++
                continue
            }
            val indent = get(i).length - t.length
            var j = i + 1
            var removed = false
            while (j < size) {
                val child = get(j)
                val childTrim = child.trimStart()
                if (childTrim.isNotEmpty() && child.length - childTrim.length <= indent) break
                if (child.trim() == item) {
                    removeAt(j)
                    removed = true
                } else {
                    j++
                }
            }
            val remains = (i + 1 until j).any { get(it).isNotBlank() }
            if (!remains) removeAt(i) else if (removed) i++ else i++
        }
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
    private fun nnlmLines(): List<String> = if (!nnlmActive()) {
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
            t.startsWith("translator/max_sentences:") ||
                t.startsWith("translator/sentence_cutoff_threshold:") ||
                t.startsWith("nnlm/")
        }
        removeAll { line ->
            val t = line.trim()
            // 旧版曾用 @before 写 NNLM；只删值明确属于 NNLM 的那条。
            t.startsWith("engine/filters/@before ") && t.contains("bamboo_nnlm") ||
                t.startsWith("\"engine/filters/@before ") && t.contains("bamboo_nnlm") ||
                t == "- nnlm_filter@nnlm"
        }
        removeOwnListItems("engine/filters/+", "- lua_filter@*bamboo_nnlm")
        removeOwnListItems("filters/+", "- nnlm_filter@nnlm")
    }

    // ------------------------------------------------------------ 合并写入

    /** 取出现有托管块（含首尾标记行）。 */
    private fun blockOf(text: String): String {
        val b = text.indexOf(BEGIN)
        val e = text.indexOf(END)
        return if (b >= 0 && e > b) text.substring(b, e + END.length) else ""
    }

    private val LAYOUT_ALGEBRA = Regex("""wanxiang_algebra:/(26|18|14)jian\b""")

    /**
     * 从 custom 全文里读出**实际已经写进去**的键位布局。
     *
     * 只看托管块（有标记时；块外用户的注释/旧内容不算）；没有托管块就看全文。
     * 忽略 `#` 注释行；没有布局节点返回 null（调用方按方案默认 26 处理）。
     */
    fun layoutOfCustomText(text: String?): Int? {
        val source = text?.takeIf { hasMarkers(it) }?.let { blockOf(it) } ?: text ?: return null
        return source.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .mapNotNull { line ->
                LAYOUT_ALGEBRA.find(line)?.groupValues?.get(1)?.toIntOrNull()
                    ?: if (line.contains(T9_ALGEBRA_MARKER)) WanxiangPrefs.LAYOUT_9 else null
            }
            .lastOrNull()
    }

    /** 读该包该主方案的 custom，返回实际写入的键位布局；没有文件/没有节点返回 null。 */
    fun appliedLayout(pkgId: String, schemaId: String): Int? {
        return appliedLayoutInDir(SchemaPackStore.dir(pkgId), schemaId)
    }

    /** 读指定目录里该主方案的 custom，返回实际写入的键位布局；没有文件/没有节点返回 null。 */
    fun appliedLayoutInDir(dir: File, schemaId: String): Int? {
        val file = customFileInDir(dir, schemaId)
        if (!file.isFile) return null
        return layoutOfCustomText(runCatching { file.readText() }.getOrNull())
    }

    /** 当前 Pro custom 的托管块缺辅助码节点（旧版同步写坏过）。 */
    fun isProAuxMissing(pkgId: String, schemaId: String): Boolean {
        if (!isPro(pkgId)) return false
        return isProAuxMissingInDir(SchemaPackStore.dir(pkgId), schemaId)
    }

    /** 指定目录里的 Pro custom 托管块缺辅助码节点（旧版同步写坏过）。 */
    fun isProAuxMissingInDir(dir: File, schemaId: String): Boolean {
        val file = customFileInDir(dir, schemaId)
        if (!file.isFile) return false
        return proAuxMissingInCustomText(runCatching { file.readText() }.getOrNull())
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
        t9Initials: Boolean = false,
    ): String {
        val v = WanxiangSchemaDefaults.normalize(schemaId, settings)
        val lines = block.lines().toMutableList()

        lines.removeAll { it.trimStart().startsWith("- wanxiang_algebra:/模糊音_") }
        lines.removeAll { it.trimStart().startsWith("speller/initials:") }
        // `speller/algebra/+` 里的九键公式是生成物，每次合并都按当前布局重建，避免 9→26 后残留；
        // 这个 `/+` 也可能有别的模块追加项，所以只摘自己的公式，不能整段删掉。
        t9AlgebraRules().forEach { lines.removeOwnListItems("speller/algebra/+", "- $it") }
        lines.removeOwnListItems("speller/algebra/0+", "- $T9_INPUT_METHOD_MARKER")
        if (schemaId == SCHEMA_BASE_T9) {
            removeSection(lines, "speller/algebra")
        }
        // 部件反查 / NNLM：只清理自己拥有的行、值和注释，不动其他模块的 engine patch。
        lines.removeAll { it.trim() in IDS_OWN_LINES }
        // 旧版 IDS 把 translators 写在共用 `/+` 列表里；升级后顺手清掉自己的那一项。
        // 列表里若还有别的模块的项就保留，绝不整段删掉。
        lines.removeOwnListItems("engine/translators/+", "- ids_reverse_translator")
        removeSection(lines, "ids_reverse")
        lines.dropNnlmLines()
        lines.removeAll { it.trim() in OWN_SECTION_COMMENTS }

        val wanted = WanxiangPatch.fuzzyAlgebraNodes(schemaId, v.fuzzy)
            .map { "      - $it" }
        if (wanted.isNotEmpty()) {
            val at = lines.indexOfFirst { it.trim() == "__patch:" }
            if (at >= 0) lines.addAll(at + 1, wanted)
        }
        if (t9Initials) {
            val at = lines.indexOfFirst { it.trim() == END }.let { if (it >= 0) it else lines.size }
            val t9Lines = buildList {
                add("  speller/algebra/+:")
                t9AlgebraRules().forEach { add("    - $it") }
                add("  speller/algebra/0+:")
                add("    - $T9_INPUT_METHOD_MARKER")
            }
            lines.addAll(at, t9Lines)
            val afterT9 = lines.indexOfFirst { it.trim() == END }.let { if (it >= 0) it else lines.size }
            lines.add(afterT9, "  speller/initials: $T9_INITIALS")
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

        val nnlm = nnlmLines()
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

        // 外部模块的共用列表项被保留在旧托管块里，而 IDS/NNLM 又会生成自己的同名列表；
        // 合并成一个 YAML 键，重复应用也不会越写越多。
        lines.coalesceSharedListSections()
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
    ): Boolean = CustomWriteLock.withLock {
        runCatching {
        val dir = SchemaPackStore.dir(pkgId)
        if (!dir.isDirectory) {
            Timber.w("wanxiang: applySettings skipped, %s not installed", pkgId)
            return@runCatching false
        }
        val file = customFileFor(pkgId, schemaId)
        val old = if (file.isFile) file.readText() else ""
        val v = WanxiangSchemaDefaults.normalize(schemaId, settings)
        val t9 = needsT9Initials(schemaId, WanxiangPrefs.layout)
        // 旧版把九键字面公式误放进 __patch（会被 librime 当引用，转写整体不生效）；设置页应用时顺手升级。
        val legacyT9 = t9 && !hasT9AlgebraSection(old)
        val base = if (hasMarkers(old) && !legacyT9) {
            blockOf(old)
        } else {
            renderCustomBlock(
                schemaId = schemaId,
                pkgId = pkgId,
                nodes = if (schemaId == SCHEMA_BASE_T9) emptyList() else algebraNodes(pkgId, schemaId),
                settings = v,
                ids = ids,
                t9Initials = t9,
            )
        }
        val merged = mergeBlock(base, schemaId, v, ids, t9)
        if (isEffectivelyEmptyBlock(merged)) {
            if (file.isFile) {
                backup(file, "reset")
                file.delete()
            }
        } else {
            writeManaged(file, merged)
        }
        WanxiangPrefs.markApplied(schemaId, v)
        true
        }.getOrElse {
            Timber.w(it, "wanxiang: applySettings failed")
            false
        }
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
        val text = when {
            old.isNullOrBlank() -> HEADER + "\n" + block + "\n"
            else -> normalize(old, block)
        }

        val patches = countTopLevelPatches(text)
        check(patches == 1) {
            "wanxiang: ${file.name} 归一化后仍有 $patches 个 patch:，拒绝写入"
        }
        // 内容没变就不落盘：既不刷新 modified_time，也不产生无意义的备份。
        // 尤其是 default.custom.yaml —— librime 按文件改动时间判断源文件是否变化，
        // 只因为签名里的 modified_time 变了就写盘，会触发整个 workspace 重建。
        if (isUnchangedManagedWrite(file.name, old, text)) return
        if (old != null && old.isNotBlank()) {
            backup(file, if (hasMarkers(old)) "bak" else "bak-legacy")
        }
        // 只有 default.custom.yaml 需要 rime 的 customization 签名块
        val signed = if (file.name == DEFAULT_CUSTOM) CustomSignature.apply(text) else text
        file.writeText(signed)
        Timber.d("wanxiang: wrote ${file.name} (${signed.length} chars, patch=$patches)")
    }

    /**
     * 这次写入是否和磁盘内容一样。
     *
     * default.custom.yaml 里的 `customization:` 签名带 `modified_time`，每次 apply 都会变，
     * 所以只比较去掉签名后的正文；其他 custom 文件直接整文比较。
     * 没有签名块的老文件返回 false，会按新格式补写一次签名。
     */
    internal fun isUnchangedManagedWrite(fileName: String, old: String?, next: String): Boolean {
        if (old == null) return false
        return if (fileName == DEFAULT_CUSTOM) {
            CustomSignature.hasSignature(old) &&
                CustomSignature.strip(old) == CustomSignature.strip(next)
        } else {
            old == next
        }
    }

    private fun hasMarkers(text: String): Boolean {
        val b = text.indexOf(BEGIN)
        val e = text.indexOf(END)
        return b >= 0 && e > b
    }

    /**
     * 没有（或残缺）托管块时的规范化：保留块外非 patch 内容 + 用户自定义的 patch 子键，
     * 丢掉旧 patch 里我们管的键，最后拼成「顶部一个托管块 + 底部用户区」。
     *
     * 另外处理旧解析把**顶格注释**误当成 patch 段结束留下的两类历史遗留：
     *  - 没有托管块的旧文件：注释后面的子键不会再被截断成"块外内容"，
     *    而是按普通用户子键收进托管块（见 [stripPatchBlocks]）；
     *  - 已经写坏的文件（有托管块，但 `patch:` 外面漂着一段缩进的行）：见 [orphanPatchBody]。
     *
     * 旧布局把用户子键和托管键一起塞在 BEGIN/END 里；新布局把用户子键挪到 END 之后、
     * [USER_SECTION] 之下。托管块里只留下各模块生成的内容，二者互不穿插。
     */
    internal fun normalize(
        old: String,
        block: String,
    ): String {
        // 拼音纠错模块的块就写在 `patch:` 正下方（落在托管标记区间里）；先把它整块抽出来，
        // 稍后原样插回托管块内。否则一次切换布局/改设置就会把用户的拼音纠错配置悄悄丢掉。
        val (oldWithoutCorrection, oldCorrection) = extractCorrectionBlock(old)
        val (newWithoutCorrection, newCorrection) = extractCorrectionBlock(block)
        var outside = oldWithoutCorrection
        val b = oldWithoutCorrection.indexOf(BEGIN)
        val e = oldWithoutCorrection.indexOf(END)
        val marked = b >= 0 && e > b
        // 旧托管块里的用户子键（上次规范化搬进去的、或 applySettings 带着的）也要接着保留：
        // 只替换我们管的键，不能把用户自己的 patch 子键连同旧块一起丢掉。
        var regionExtras: List<String> = emptyList()
        if (marked) {
            val region = oldWithoutCorrection.substring(b + BEGIN.length, e)
            regionExtras = stripPatchBlocks(region).second
            outside = oldWithoutCorrection.substring(0, b) + "\n" + oldWithoutCorrection.substring(e + END.length)
        }
        // 新布局的用户区在 END 之后：先按分隔注释摘出来，否则会被 orphanPatchBody 当成旧缺陷孤儿。
        val userSection = extractUserSection(outside)
        if (userSection != null) outside = userSection.text
        // 从块外剥掉所有顶层 patch 段，同时收集用户自定义子键
        val (rest, extras) = stripPatchBlocks(outside)
        // 块外漂着的缩进孤儿（旧缺陷写坏的文件）→ 重新缩进后按同一套子键分类收回托管块
        val orphan = if (marked) orphanPatchBody(rest) else null
        val rescued = orphan?.let { stripPatchBlocks("patch:\n" + reindentOrphan(it)).second }.orEmpty()
        // applySettings 传进来的 block 可能是旧布局的托管块（用户子键还夹在里面）；
        // 先拆出纯托管块，用户子键稍后和块外收集到的用户内容一起去底部。
        val (managedBase, blockUserExtras) = splitBlockUserExtras(newWithoutCorrection)
        var mergedBlock = managedBase
        // 纠错块是模块生成的内容，始终留在顶部托管块里（紧跟在 patch: 之后）。
        listOfNotNull(newCorrection, oldCorrection)
            .map { it.trimEnd() }
            .distinct()
            .forEach { if (!mergedBlock.contains(it)) mergedBlock = insertCorrection(mergedBlock, it) }

        // 共用列表要按“项”合并而不是整块追加：IDS、NNLM、纠错等模块可能各写同一个 `/+`。
        val plainExtras = mutableListOf<String>()
        val candidates = blockUserExtras + regionExtras + extras + userSection?.extras.orEmpty() + rescued
        for (raw in candidates) {
            val trimmed = raw.trimEnd()
            if (trimmed.isEmpty()) continue
            val sharedKey = sharedListKeyOf(trimmed)
            if (sharedKey != null) {
                val cleaned = cleanSharedListBlock(trimmed, sharedKey) ?: continue
                mergedBlock = mergeSharedListBlock(mergedBlock, cleaned, sharedKey)
            } else if (!mergedBlock.contains(trimmed) && plainExtras.none { it == trimmed }) {
                plainExtras += trimmed
            }
        }
        val head = if (orphan != null) "" else rest.trim()
        return buildString {
            if (head.isNotEmpty()) {
                appendLine(head)
                appendLine()
            } else {
                appendLine(HEADER)
                appendLine()
            }
            appendLine(mergedBlock)
            if (plainExtras.isNotEmpty()) {
                appendLine()
                appendLine(USER_SECTION)
                plainExtras.forEach { appendLine(it) }
            }
        }
    }

    /** END 之后的用户区（见 [USER_SECTION]）：去掉分隔注释后的全文 + 用户 patch 子键原文块。 */
    private data class ExtractedUserSection(val text: String, val extras: List<String>)

    /**
     * 从块外文本里摘出底部用户区：分隔注释之后的缩进子键按 `patch:` 子键解析，
     * 剩余仍顶格的旧块外内容留在 [ExtractedUserSection.text] 里继续走原有流程。
     */
    private fun extractUserSection(text: String): ExtractedUserSection? {
        val lines = text.lines()
        val marker = lines.indexOfFirst { it.trim() == USER_SECTION }
        if (marker < 0) return null
        val before = lines.subList(0, marker).joinToString("\n")
        val tail = lines.subList(marker + 1, lines.size).joinToString("\n")
        val (rest, extras) = stripPatchBlocks("patch:\n$tail")
        val leftover = rest.trim()
        val remaining = when {
            leftover.isEmpty() -> before
            before.isBlank() -> leftover
            else -> before.trimEnd('\n') + "\n" + leftover
        }
        return ExtractedUserSection(remaining, extras)
    }

    /**
     * 把 block 拆成「纯托管块」和「用户子键原文块」。
     *
     * 旧布局里 applySettings 会把用户子键一起带出来；新布局要求托管块只留模块内容。
     * 共用 `/+` 列表属于模块内容，留在托管块里；只有不在 [MANAGED_KEYS] / [SHARED_LIST_KEYS]
     * 里的顶层子键才是用户内容。用户写在托管键前面的普通注释也一起归到用户区，避免丢失。
     */
    private fun splitBlockUserExtras(block: String): Pair<String, List<String>> {
        val lines = block.lines()
        val begin = lines.indexOfFirst { it == BEGIN }
        val end = lines.indexOfFirst { it == END }
        if (begin < 0 || end <= begin) return block to emptyList()
        val patchLine = (begin + 1 until end).firstOrNull { lines[it].trim() == "patch:" } ?: return block to emptyList()
        val kept = mutableListOf<String>()
        val extras = mutableListOf<String>()
        val pending = mutableListOf<String>()
        var childIndent = -1
        var currentGroup = mutableListOf<String>()
        var currentIsUser = false

        fun finishGroup() {
            if (currentGroup.isEmpty()) return
            if (currentIsUser) {
                extras += currentGroup.joinToString("\n").trimEnd()
            } else {
                kept += currentGroup
            }
            currentGroup = mutableListOf()
            currentIsUser = false
        }

        for (i in patchLine + 1 until end) {
            val line = lines[i]
            val trimmed = line.trimStart()
            if (trimmed.isEmpty() || trimmed == USER_SECTION) continue
            if (trimmed.startsWith("#")) {
                pending += line
                continue
            }
            val indent = line.length - trimmed.length
            if (childIndent < 0) childIndent = indent
            if (indent == childIndent) {
                finishGroup()
                val key = sectionKeyOf(line)
                val isSystem = key != null && (key in MANAGED_KEYS || key in SHARED_LIST_KEYS)
                if (isSystem) {
                    currentGroup += pending
                    pending.clear()
                    currentGroup += line
                    currentIsUser = false
                } else {
                    currentGroup += pending
                    pending.clear()
                    currentGroup += line
                    currentIsUser = true
                }
            } else {
                if (pending.isNotEmpty()) {
                    currentGroup += pending
                    pending.clear()
                }
                currentGroup += line
            }
        }
        finishGroup()
        if (pending.isNotEmpty()) extras += pending.joinToString("\n").trimEnd()
        val rebuilt = lines.subList(begin, patchLine + 1) + kept + lines[end]
        return rebuilt.joinToString("\n") to extras
    }

    /** 把纠错模块块紧跟到 `patch:` 之后；纠错块是模块内容，不属于底部用户区。 */
    private fun insertCorrection(block: String, correction: String): String {
        val lines = block.lines().toMutableList()
        val patchLine = lines.indexOfFirst { it.trim() == "patch:" }
        if (patchLine < 0) return block
        lines.addAll(patchLine + 1, correction.lines())
        return lines.joinToString("\n")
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
        // 还没归属到某个键的注释：patch: 与第一个子键之间、或两个子键之间。
        // 遇到下一个键时挂到它前面；文件尾/段尾仍无主 → 放进 extras（仍然留在 patch 里）。
        val pending = mutableListOf<String>()

        fun flush() {
            val key = currentKey
            if (key != null && currentBlock.isNotEmpty() && key !in MANAGED_KEYS) {
                extras.add(currentBlock.joinToString("\n"))
            }
            currentKey = null
            currentBlock = mutableListOf()
        }

        fun flushPending() {
            if (pending.isNotEmpty()) {
                // 分组注释由 WanxiangCustom 自己按当前状态重建；旧注释不能再当用户内容搬回去。
                val kept = pending.filterNot { it.trim() in OWN_SECTION_COMMENTS }
                if (kept.isNotEmpty()) extras.add(kept.joinToString("\n"))
                pending.clear()
            }
        }

        lines.forEach { line ->
            if (line.startsWith("patch:") && line.trim() == "patch:") {
                flush()
                flushPending()
                inPatch = true
                childIndent = -1
                return@forEach
            }
            if (inPatch) {
                if (line.isBlank()) return@forEach
                val starts = line.trimStart()
                // 注释（无论顶不顶格）只是注释：不结束 patch 段，也不参与子键缩进判定。
                // 旧实现把顶格的注释当成 patch 段结束，后面的子键被写到 patch: 之外全部失效。
                if (starts.startsWith("#")) {
                    pending += line
                    return@forEach
                }
                val indent = line.length - starts.length
                if (indent == 0) {
                    // patch 段结束，交还给 rest
                    flush()
                    flushPending()
                    inPatch = false
                    rest += line
                    return@forEach
                }
                // 子键缩进取「patch 下第一条子行」的缩进：2 空格、4 空格、tab 一视同仁
                if (childIndent < 0) childIndent = indent
                if (indent == childIndent) {
                    flush()
                    val key = starts.substringBefore(':').trim()
                    currentKey = key
                    currentBlock = mutableListOf()
                    if (pending.isNotEmpty()) {
                        if (key !in MANAGED_KEYS) {
                            // 用户子键前面的注释跟着用户块走（保留在托管块里）
                            currentBlock.addAll(pending.filterNot { it.trim() in OWN_SECTION_COMMENTS })
                        } else {
                            // 自动生成的分组注释丢弃；用户写在托管键前的普通注释仍保留下来。
                            extras += pending.filterNot { it.trim() in OWN_SECTION_COMMENTS }
                        }
                        pending.clear()
                    }
                    currentBlock += line
                    return@forEach
                }
                // 比子键缩进更深：当前键的续行（或当前键下更深层的子项）
                if (currentKey != null) {
                    if (pending.isNotEmpty()) {
                        currentBlock.addAll(pending)
                        pending.clear()
                    }
                    currentBlock += line
                }
                return@forEach
            }
            rest += line
        }
        flush()
        flushPending()
        return rest.joinToString("\n") to extras
    }

    /**
     * 取出拼音纠错模块写在 `patch:` 里的那个块（[CorrectionManager.MARK_BEGIN] 到 MARK_END 的行）。
     * 返回（去掉该块后的全文, 该块原文或 null）。
     */
    private fun extractCorrectionBlock(text: String): Pair<String, String?> {
        val lines = text.lines()
        val start = lines.indexOfFirst { it.trimStart().startsWith(CorrectionManager.MARK_BEGIN) }
        if (start < 0) return text to null
        val end = (start + 1 until lines.size).firstOrNull {
            lines[it].trimStart().startsWith(CorrectionManager.MARK_END)
        } ?: return text to null
        val block = lines.subList(start, end + 1).joinToString("\n")
        val rest = (lines.subList(0, start) + lines.subList(end + 1, lines.size)).joinToString("\n")
        return rest to block
    }

    /**
     * 托管块之外遗留的「缩进孤儿」：没有任何顶格键领头的缩进内容。
     *
     * 旧缺陷把顶格注释当成 patch 段结束，注释后面的子键被原样写到了 `patch:` 之外
     * （Rime 只认 `patch:` 里的键，这些内容全部失效）。返回从开头到第一条顶格内容行之前的原文
     * 供 [normalize] 收回托管块；正常的块外内容（顶格键/注释）返回 null。
     */
    internal fun orphanPatchBody(outside: String): String? {
        val lines = outside.lines()
        val first = lines.indexOfFirst { it.isNotBlank() && !it.trimStart().startsWith("#") }
        if (first < 0) return null
        val head = lines[first]
        if (head.length == head.trimStart().length) return null
        val stop = (first + 1 until lines.size).firstOrNull { i ->
            val t = lines[i].trimStart()
            t.isNotEmpty() && !t.startsWith("#") && lines[i].length == t.length
        } ?: lines.size
        return lines.subList(0, stop).joinToString("\n").trimEnd('\n')
    }

    /** 把孤儿内容整体缩进到托管块的子键层级（2 空格），保留原有嵌套层级与注释。 */
    private fun reindentOrphan(orphan: String): String {
        val lines = orphan.lines()
        val minIndent = lines.mapNotNull { line ->
            val t = line.trimStart()
            if (t.isEmpty() || t.startsWith("#")) null else line.length - t.length
        }.minOrNull() ?: 0
        return lines.joinToString("\n") { line ->
            val t = line.trimStart()
            when {
                t.isEmpty() -> ""
                t.startsWith("#") -> "  $line"
                else -> "  " + line.drop(minOf(minIndent, line.length - t.length))
            }
        }
    }

    /** 有托管块的文件，块外是否漂着孤儿内容（旧缺陷写坏的文件，启动自检用）。 */
    private fun hasOrphanOutside(text: String): Boolean {
        if (!hasMarkers(text)) return false
        val (withoutCorrection, _) = extractCorrectionBlock(text)
        val b = withoutCorrection.indexOf(BEGIN)
        val e = withoutCorrection.indexOf(END)
        if (b < 0 || e <= b) return false
        var outside = withoutCorrection.substring(0, b) + "\n" + withoutCorrection.substring(e + END.length)
        // 新布局的用户区（END 之后的分隔注释 + 子键）是合法内容，不是旧缺陷留下的孤儿。
        extractUserSection(outside)?.let { outside = it.text }
        return orphanPatchBody(stripPatchBlocks(outside).first) != null
    }

    /** 旧布局把用户子键夹在 BEGIN/END 里的托管块中；启动自检时据此一次性迁到新的底部用户区。 */
    private fun hasInlineUserExtras(text: String): Boolean {
        if (!hasMarkers(text)) return false
        val (withoutCorrection, _) = extractCorrectionBlock(text)
        val block = blockOf(withoutCorrection)
        if (block.isEmpty()) return false
        return splitBlockUserExtras(block).second.isNotEmpty()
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

    /** 一个 YAML 映射键（不含列表项和注释）；只识别 `key: value` 形式。 */
    private fun sectionKeyOf(line: String): String? {
        val t = line.trimStart()
        if (t.isEmpty() || t.startsWith("#") || t.startsWith("-")) return null
        val colon = t.indexOf(':')
        if (colon < 0) return null
        return t.substring(0, colon).trim().trim('"', '\'')
    }

    /** 这个补丁块是不是由多个模块共用的 `/+` 列表。 */
    private fun sharedListKeyOf(block: String): String? {
        val first = block.lineSequence().map { it.trimStart() }
            .firstOrNull { it.isNotEmpty() && !it.startsWith("#") } ?: return null
        return sectionKeyOf(first)?.takeIf { it in SHARED_LIST_KEYS }
    }

    /**
     * 去掉共用列表里 WanxiangCustom 自己的项；别人的项原样保留。没有剩余项时返回 null（整块可丢）。
     */
    private fun cleanSharedListBlock(block: String, key: String): String? {
        val own = ownSharedListItems(key)
        val lines = block.lines().filterNot { it.trim() in own }
        val first = lines.indexOfFirst { it.isNotBlank() && !it.trimStart().startsWith("#") }
        if (first < 0) return null
        val inline = lines[first].substringAfter(':', "").trim()
        if (inline.isEmpty() && lines.none { it.trimStart().startsWith("-") }) return null
        return lines.joinToString("\n").trimEnd()
    }

    /** 把清洗后的共用列表项并进托管块同名列表；没有同名列表才整块插入。 */
    private fun mergeSharedListBlock(block: String, extra: String, key: String): String {
        val blockLines = block.lines().toMutableList()
        val start = blockLines.indexOfFirst {
            val t = it.trimStart()
            !t.startsWith("-") && sectionKeyOf(it) == key
        }
        if (start < 0) return insertExtras(block, listOf(extra))

        val headerIndent = blockLines[start].length - blockLines[start].trimStart().length
        var end = start + 1
        while (end < blockLines.size) {
            val line = blockLines[end]
            val t = line.trimStart()
            if (t.isNotEmpty() && line.length - t.length <= headerIndent) break
            end++
        }
        val existing = blockLines.subList(start + 1, end).map { it.trim() }.toMutableSet()
        val extraLines = extra.lines()
        val extraHeader = extraLines.indexOfFirst { it.isNotBlank() && !it.trimStart().startsWith("#") }
        val extraIndent = extraLines[extraHeader].length - extraLines[extraHeader].trimStart().length
        val shift = headerIndent - extraIndent
        val additions = mutableListOf<String>()
        for (line in extraLines.drop(extraHeader + 1)) {
            if (line.isBlank()) continue
            val adjusted = when {
                shift > 0 -> " ".repeat(shift) + line
                shift < 0 -> line.drop(minOf(-shift, line.length - line.trimStart().length))
                else -> line
            }
            if (adjusted.trim() !in existing) {
                existing += adjusted.trim()
                additions += adjusted
            }
        }
        if (additions.isEmpty()) return block
        blockLines.addAll(end, additions)
        return blockLines.joinToString("\n")
    }

    /** 同一个共用 `/+` 在块里出现多次时并成一段（保留首段位置、去重列表项）。 */
    private fun MutableList<String>.coalesceSharedListSections() {
        for (key in SHARED_LIST_KEYS) {
            var i = 1
            while (i < size) {
                if (!isListHeader(get(i), key)) {
                    i++
                    continue
                }
                val first = indexOfFirst { isListHeader(it, key) }
                if (first < 0 || first == i) {
                    i++
                    continue
                }
                val firstEnd = sectionEnd(first)
                val secondEnd = sectionEnd(i)
                val seen = (first + 1 until firstEnd).map { get(it).trim() }.toMutableSet()
                val additions = mutableListOf<String>()
                for (k in i + 1 until secondEnd) {
                    val line = get(k)
                    if (line.isNotBlank() && line.trim() !in seen) {
                        seen += line.trim()
                        additions += line
                    }
                }
                subList(i, secondEnd).clear()
                subList(firstEnd, firstEnd).clear()
                addAll(firstEnd, additions)
            }
        }
    }

    private fun isListHeader(line: String, key: String): Boolean =
        !line.trimStart().startsWith("-") && sectionKeyOf(line) == key

    private fun MutableList<String>.sectionEnd(start: Int): Int {
        val indent = get(start).length - get(start).trimStart().length
        var end = start + 1
        while (end < size) {
            val line = get(end)
            val t = line.trimStart()
            if (t.isNotEmpty() && line.length - t.length <= indent) break
            end++
        }
        return end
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
        CustomWriteLock.withLock {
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
    }

    /** 把当前方案补进 `schema_list`，保留同包中已经启用的其他万象方案。 */
    private fun writeSchemaList(pkgId: String): Boolean {
        return PackageSchemaList.ensure(pkgId, schemaOf(pkgId, WanxiangPrefs.layout))
    }

    /**
     * 把当前方案的状态全部写盘（不动 rime，不部署）。返回是否全部成功。
     *
     * 只写当前布局对应的那份 custom；默认设置不落盘（块为空时删掉文件）。
     */
    fun writeAll(pkgId: String = activePackage()): Boolean = CustomWriteLock.withLock {
        if (!SchemaPackStore.isUsable(pkgId)) return false
        val schemaId = schemaOf(pkgId, WanxiangPrefs.layout)
        val settings = WanxiangPrefs.settingsFor(schemaId)
        val t9 = needsT9Initials(schemaId, WanxiangPrefs.layout)
        val ok = runCatching {
            val file = customFileFor(pkgId, schemaId)
            val block = renderCustomBlock(
                schemaId = schemaId,
                pkgId = pkgId,
                nodes = algebraNodes(pkgId, schemaId),
                settings = settings,
                t9Initials = t9,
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
        }
        ok
    }

    /**
     * 只重写指定目录里 [schemaId] 方案的 custom 托管块（布局同步用）。返回是否写盘成功。
     *
     * 目录可以是内置 Base/Pro 包，也可以是用户自己建的万象方案目录；Base/Pro 语义由
     * [schemaId] 决定，不按目录名判断。与 [writeAll] 不同，这里不改 `default.custom.yaml`
     * 的 `schema_list`。
     */
    fun writeLayoutInDir(dir: File, schemaId: String): Boolean = CustomWriteLock.withLock {
        if (!dir.isDirectory) return false
        val settings = WanxiangPrefs.settingsFor(schemaId)
        val t9 = needsT9Initials(schemaId, WanxiangPrefs.layout)
        val ok = runCatching {
            val file = customFileInDir(dir, schemaId)
            val block = renderCustomBlock(
                schemaId = schemaId,
                pkgId = if (schemaId == SCHEMA_PRO_26) SchemaPackStore.PRO_ID else SchemaPackStore.BASE_ID,
                nodes = algebraNodesInDir(dir, schemaId),
                settings = settings,
                t9Initials = t9,
            )
            if (isEffectivelyEmptyBlock(block)) {
                if (file.isFile) {
                    backup(file, "reset")
                    file.delete()
                }
            } else {
                writeManaged(file, block)
            }
        }.onFailure { Timber.w(it, "wanxiang: write layout custom of %s failed", dir) }
            .isSuccess

        if (ok) WanxiangPrefs.markApplied(schemaId, settings)
        ok
    }

    /**
             * 启动时自检：每个方案的 custom（以及 default.custom）出现多个 `patch:`、
             * 托管块外漂着旧缺陷留下的缩进孤儿，或仍是「用户子键夹在托管块里」的旧布局时，
             * 就地归一化到「顶部模块区 + 底部用户区」。
     *
     * @return 是否真的修过
     */
    fun repairIfNeeded(): Boolean {
        var fixed = false
        listOf(SchemaPackStore.BASE_ID, SchemaPackStore.PRO_ID, SchemaPackageManager.activePackageId)
            .filter { it.isNotBlank() && SchemaPackStore.isUsable(it) }
            .distinct()
            .forEach { pkgId ->
                val dir = SchemaPackStore.dir(pkgId)
                val schemas = listOf(SCHEMA_BASE_26, SCHEMA_BASE_T9, SCHEMA_PRO_26)
                    .filter { File(dir, "$it.schema.yaml").isFile }
                schemas.forEach { schemaId ->
                    val f = File(dir, customFileName(schemaId))
                    if (needsRepair(f)) {
                        Timber.w("wanxiang: %s/%s 发现重复 patch:、孤儿内容或旧布局用户内容，开始归一化", pkgId, schemaId)
                        if (applySettings(pkgId, schemaId, WanxiangPrefs.settingsFor(schemaId))) {
                            fixed = true
                        }
                    }
                }
                val defaultFile = File(dir, DEFAULT_CUSTOM)
                if (needsRepair(defaultFile) && writeSchemaList(pkgId)) fixed = true
            }
        return fixed
    }

    /** 启动自检判据：重复 `patch:`、块外缩进孤儿（见 [orphanPatchBody]），或旧布局内嵌的用户子键。 */
    internal fun needsRepairText(text: String): Boolean =
        countTopLevelPatches(text) > 1 || hasOrphanOutside(text) || hasInlineUserExtras(text)

    private fun needsRepair(file: File): Boolean = runCatching {
        if (!file.isFile) return@runCatching false
        needsRepairText(file.readText())
    }.getOrDefault(false)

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
        append("编码方案：").append(
            if (WanxiangPrefs.encode == WanxiangPrefs.ENCODE_QUANPIN) "全拼" else WanxiangPrefs.scheme,
        ).append('\n')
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
        append("方案包：").append(if (isPro(activePackage())) "Pro" else "Base")
            .append('\n')
        append("启用方案：").append(activeSchema(activePackage(), WanxiangPrefs.layout))
    }

}
