/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.scheme

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.FileInputStream
import java.util.ArrayDeque

/**
 * 方案目录体检：找出 Rime 加载方案所必需、但目录里缺失或写错的东西。
 *
 * 不假设方案来自内置清单：任意仓库、任意手放目录都能检测。YAML 解析由调用方注入
 * （App 里用 [com.osfans.trime.data.theme.LuaThemeBridge.nativeParseYaml]），
 * 单测里可以传一个假的解析器。
 */
object SchemeChecker {
    private const val DEFAULT_FILE = "default.yaml"
    private const val CUSTOM_FILE = "default.custom.yaml"
    private const val SCHEMA_SUFFIX = ".schema.yaml"

    /** schema 文件里 schema_id 的真实位置是 `schema:` 段下（Rime 的 schema 文件结构）。 */
    private const val SCHEMA_ID_KEY = "schema.schema_id"

    /** 坏掉的 schema_list 里会出现字面量 `null` 项，用它标记后由修复逻辑删除。 */
    private const val NULL_ID = "null"
    private const val MAX_SCAN_DEPTH = 3

    /** 这些目录里通常是仓库自带的说明/构建产物，不当作方案根。 */
    private val SKIP_DIRS =
        setOf(".git", ".github", "build", "sync", "docs", "others", "recipes", "test", "tests")

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * 检测 [dir]。
     *
     * @param parseYaml 解析 YAML 的某个键，返回 JSON 文本；文件读不了或键不存在返回 null。
     */
    fun check(dir: File, parseYaml: (File, String) -> String?): SchemeHealth.Report =
        check(dir, parseYaml, null)

    /**
     * 检测 [dir]，并把 [sharedDir]（app 的 shared 数据目录）纳入引用检查的搜索范围。
     *
     * @param parseYaml 解析 YAML 的某个键，返回 JSON 文本；文件读不了或键不存在返回 null。
     */
    fun check(
        dir: File,
        parseYaml: (File, String) -> String?,
        sharedDir: File?,
    ): SchemeHealth.Report {
        val items = mutableListOf<SchemeHealth.Item>()
        if (!dir.isDirectory) {
            return SchemeHealth.Report(
                requestedDir = dir,
                root = null,
                schemas = emptyList(),
                items = listOf(SchemeHealth.Item(SchemeHealth.Severity.FATAL, "目录不存在：${dir.absolutePath}")),
            )
        }
        val root = locateRoot(dir)
        if (root == null) {
            return SchemeHealth.Report(
                requestedDir = dir,
                root = null,
                schemas = emptyList(),
                items = listOf(
                    SchemeHealth.Item(
                        SchemeHealth.Severity.FATAL,
                        "没有找到方案文件（*.schema.yaml），这不是一个方案目录",
                    ),
                ),
            )
        }
        if (root != dir) {
            items += SchemeHealth.Item(
                SchemeHealth.Severity.INFO,
                "检测目录下没有方案文件，已自动定位到子目录 ${root.name}/",
            )
        }

        val schemaFiles = root.listFiles { file -> file.isFile && file.name.endsWith(SCHEMA_SUFFIX) }
            ?.sortedBy { it.name }
            .orEmpty()
        if (schemaFiles.isEmpty()) {
            items += SchemeHealth.Item(
                SchemeHealth.Severity.FATAL,
                "方案根目录里没有 *.schema.yaml",
                root,
            )
            return SchemeHealth.Report(dir, root, emptyList(), sortItems(items))
        }

        val defaultFile = File(root, DEFAULT_FILE)
        val customFile = File(root, CUSTOM_FILE)
        val sharedDefaultFile = sharedDir?.let { File(it, DEFAULT_FILE) }?.takeIf { it.isFile }

        val patchObject: JsonObject? = if (customFile.isFile) {
            runCatching {
                val raw = parseYaml(customFile, "patch") ?: return@runCatching null
                json.parseToJsonElement(raw).jsonObject
            }.getOrNull()
        } else {
            null
        }
        val patchIds: List<String>? = patchObject?.get("schema_list")?.let { parseIdList(it.toString()) }
        val baseDefaultFile = if (defaultFile.isFile) defaultFile else sharedDefaultFile
        val baseIds = baseDefaultFile
            ?.let { file -> parseIdList(runCatching { parseYaml(file, "schema_list") }.getOrNull()) }
            .orEmpty()
        val effectiveIds = patchIds ?: baseIds

        val schemas = schemaFiles.map { file ->
            val fileName = file.name.removeSuffix(SCHEMA_SUFFIX)
            val declared = parseSchemaId(file, parseYaml)
            if (declared == null) {
                if (fileName in effectiveIds) {
                    items += SchemeHealth.Item(
                        SchemeHealth.Severity.ERROR,
                        "schema 里没有 schema_id（schema.schema_id），Rime 部署该方案会失败",
                        file,
                    )
                } else {
                    items += SchemeHealth.Item(
                        SchemeHealth.Severity.WARNING,
                        "schema 里没有 schema_id（schema.schema_id），该方案当前未启用",
                        file,
                    )
                }
            } else if (declared != fileName) {
                items += SchemeHealth.Item(
                    SchemeHealth.Severity.WARNING,
                    "schema_id「$declared」与文件名「$fileName」不一致，Rime 会按 schema_id 找词典",
                    file,
                )
            }
            SchemeHealth.SchemaRef(declared ?: fileName, file)
        }

        if (!defaultFile.isFile) {
            if (sharedDefaultFile == null) {
                items += SchemeHealth.Item(
                    SchemeHealth.Severity.FATAL,
                    "缺少 default.yaml：Rime 没有方案列表，输入法无法加载这套方案",
                    root,
                    SchemeHealth.Fix(SchemeHealth.FixKind.CREATE_DEFAULT, defaultFile, schemas),
                )
            } else {
                items += SchemeHealth.Item(
                    SchemeHealth.Severity.INFO,
                    "包内没有 default.yaml，使用内置共享默认 default.yaml",
                    sharedDefaultFile,
                )
            }
        }

        val fromPatch = patchIds != null
        if (effectiveIds.isEmpty()) {
            if (!fromPatch && defaultFile.isFile) {
                items += SchemeHealth.Item(
                    SchemeHealth.Severity.WARNING,
                    "default.yaml 的 schema_list 为空或读不出来",
                    defaultFile,
                    SchemeHealth.Fix(SchemeHealth.FixKind.APPEND_TO_LIST, defaultFile, schemas),
                )
            }
        } else {
            val missing = effectiveIds.filter { id -> schemas.none { it.id == id } }
            if (missing.isNotEmpty()) {
                if (fromPatch) {
                    items += SchemeHealth.Item(
                        SchemeHealth.Severity.ERROR,
                        "default.custom.yaml 的 schema_list 引用了 ${missing.size} 个不存在的 schema：${missing.joinToString("、")}",
                        customFile,
                    )
                } else if (defaultFile.isFile) {
                    items += SchemeHealth.Item(
                        SchemeHealth.Severity.ERROR,
                        "schema_list 引用了 ${missing.size} 个不存在的 schema：${missing.joinToString("、")}",
                        defaultFile,
                        SchemeHealth.Fix(
                            SchemeHealth.FixKind.REMOVE_FROM_LIST,
                            defaultFile,
                            missing.map { id -> SchemeHealth.SchemaRef(id, defaultFile) },
                        ),
                    )
                } else {
                    items += SchemeHealth.Item(
                        SchemeHealth.Severity.ERROR,
                        "共享 default.yaml 的 schema_list 引用了 ${missing.size} 个不存在的 schema：${missing.joinToString("、")}",
                        sharedDefaultFile,
                    )
                }
            }
            val notListed = schemas.filter { schema -> schema.id !in effectiveIds }
            if (notListed.isNotEmpty() && !fromPatch && defaultFile.isFile) {
                items += SchemeHealth.Item(
                    SchemeHealth.Severity.WARNING,
                    "有 ${notListed.size} 个 schema 没列进 schema_list，Rime 不会加载：${notListed.joinToString("、") { it.id }}",
                    defaultFile,
                    SchemeHealth.Fix(SchemeHealth.FixKind.APPEND_TO_LIST, defaultFile, notListed),
                )
            }
        }

        val nested = findNestedSchemaFiles(root)
        if (nested.isNotEmpty()) {
            val parent = nested.first().parentFile
            items += SchemeHealth.Item(
                SchemeHealth.Severity.ERROR,
                "方案文件在子目录 ${parent.name}/ 里，Rime 只读取方案根目录，需要把 ${nested.size} 个文件挪到根目录",
                parent,
            )
        }

        val enabledSchemas = schemas.filter { it.id in effectiveIds }
        if (enabledSchemas.isNotEmpty()) {
            runCatching {
                SchemeSelfCheck.check(root, { file, key -> parseYaml(file, key) ?: "" }, enabledSchemas.map { it.file })
            }.getOrNull()?.missing.orEmpty()
                .distinctBy { it.schemaId to it.dictionary }
                .forEach { missing ->
                    items += SchemeHealth.Item(
                        SchemeHealth.Severity.ERROR,
                        "词典文件缺失：${missing.dictionary}（schema ${missing.schemaId}）",
                        root,
                    )
                }

            runCatching {
                SchemeReferenceCheck.check(root, enabledSchemas.map { it.file }, sharedDir, parseYaml)
            }.getOrNull().orEmpty().forEach { items += it }
        }

        if (patchObject != null) {
            val listElement = patchObject["schema_list"]
            if (listElement != null && parseIdList(listElement.toString()).isEmpty()) {
                items += SchemeHealth.Item(
                    SchemeHealth.Severity.WARNING,
                    "default.custom.yaml 的 patch.schema_list 为空，Rime 不会加载任何方案（可在方案包管理里启用方案）",
                    customFile,
                )
            }
            val copied = patchObject.keys.filter {
                it != "schema_list" && it != "schema_list/+" && !it.endsWith("/+")
            }
            if (copied.isNotEmpty()) {
                items += SchemeHealth.Item(
                    SchemeHealth.Severity.INFO,
                    "default.custom.yaml 里还有 ${copied.size} 个 patch 键不会被复制（${copied.take(5).joinToString("、")}）",
                    customFile,
                )
            }
        }

        (listOf(defaultFile, customFile) + schemaFiles).filter { it.isFile }.forEach { file ->
            if (hasUtf8Bom(file)) {
                items += SchemeHealth.Item(
                    SchemeHealth.Severity.WARNING,
                    "文件带 UTF-8 BOM，Rime 可能解析失败",
                    file,
                    SchemeHealth.Fix(SchemeHealth.FixKind.REMOVE_BOM, file),
                )
            }
        }

        root.listFiles { file -> file.isDirectory && file.name.startsWith(".backup-") }?.forEach { backup ->
            items += SchemeHealth.Item(
                SchemeHealth.Severity.INFO,
                "存在备份目录 ${backup.name}，确认没问题后可以删除",
                backup,
            )
        }

        return SchemeHealth.Report(dir, root, schemas, sortItems(items))
    }

    /** 解析 schema 文件里的 schema_id，读不到返回 null。 */
    internal fun parseSchemaId(file: File, parseYaml: (File, String) -> String?): String? =
        listOf(SCHEMA_ID_KEY, "schema_id")
            .firstNotNullOfOrNull { key -> parseYaml(file, key).usableScalar() }

    /** 解析 schema_list（原生层返回 JSON 数组，元素可能是对象或字符串）。 */
    internal fun parseIdList(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        val element = runCatching { json.parseToJsonElement(raw) }.getOrNull() ?: return emptyList()
        return when (element) {
            is JsonArray -> element.mapNotNull { item -> idOfElement(item) }
            is JsonObject -> listOfNotNull(idOfElement(element))
            else -> emptyList()
        }.filter { it.isNotBlank() }
    }

    private fun idOfElement(element: kotlinx.serialization.json.JsonElement): String? = when (element) {
        is JsonObject -> {
            val value = element["schema"] ?: element["name"]
            when {
                value == null || value is JsonNull -> NULL_ID
                value is JsonPrimitive -> value.contentOrNull
                else -> null
            }
        }
        is JsonNull -> NULL_ID
        is JsonPrimitive -> element.contentOrNull
        else -> null
    }

    /**
     * 原生解析器在「键不存在」时会返回字面量 `null` 字符串，而不是 Kotlin null；
     * 这里把 `null`、`~`、空串一律当作「读不到」，避免把字面量 `null` 当成 schema id。
     */
    private fun String?.usableScalar(): String? {
        if (this == null) return null
        val text = trim()
        if (text.isEmpty() || text == "null" || text == "~") return null
        val parsed = runCatching { json.parseToJsonElement(text).jsonPrimitive.contentOrNull }.getOrNull()
        val value = (parsed ?: text.trim('"', '\'')).trim()
        return value.takeIf { it.isNotEmpty() && it != "null" && it != "~" }
    }

    /** 找方案根：当前目录有 schema 文件就用它，否则向下最多 3 层找第一个。 */
    internal fun locateRoot(dir: File): File? {
        if (hasSchemaFile(dir)) return dir
        val queue = ArrayDeque<Pair<File, Int>>()
        dir.listFiles()?.filter { it.isDirectory && isScannable(it) }?.sortedBy { it.name }
            ?.forEach { queue += it to 1 }
        while (queue.isNotEmpty()) {
            val (current, depth) = queue.removeFirst()
            if (hasSchemaFile(current)) return current
            if (depth < MAX_SCAN_DEPTH) {
                current.listFiles()?.filter { it.isDirectory && isScannable(it) }?.sortedBy { it.name }
                    ?.forEach { queue += it to depth + 1 }
            }
        }
        return null
    }

    /** 找根目录以下子目录里的 schema 文件（这些位置 Rime 不会加载）。 */
    internal fun findNestedSchemaFiles(root: File): List<File> {
        val found = mutableListOf<File>()
        fun walk(current: File, depth: Int) {
            if (depth > MAX_SCAN_DEPTH) return
            current.listFiles()?.forEach { child ->
                when {
                    child.isDirectory && isScannable(child) -> walk(child, depth + 1)
                    child.isFile && child.name.endsWith(SCHEMA_SUFFIX) -> found += child
                }
            }
        }
        root.listFiles()?.filter { it.isDirectory && isScannable(it) }?.forEach { walk(it, 1) }
        return found.sortedBy { it.absolutePath }
    }

    /** 文件开头是否有 UTF-8 BOM。 */
    internal fun hasUtf8Bom(file: File): Boolean = runCatching {
        FileInputStream(file).use { input ->
            val head = ByteArray(3)
            val read = input.read(head)
            read == 3 && head[0] == 0xEF.toByte() && head[1] == 0xBB.toByte() && head[2] == 0xBF.toByte()
        }
    }.getOrDefault(false)

    private fun hasSchemaFile(dir: File): Boolean =
        dir.listFiles { file -> file.isFile && file.name.endsWith(SCHEMA_SUFFIX) }?.isNotEmpty() == true

    private fun isScannable(dir: File): Boolean = !dir.name.startsWith(".") && dir.name !in SKIP_DIRS

    private fun sortItems(items: List<SchemeHealth.Item>): List<SchemeHealth.Item> =
        items.sortedWith(compareBy({ it.severity.ordinal }, { it.message }))
}
