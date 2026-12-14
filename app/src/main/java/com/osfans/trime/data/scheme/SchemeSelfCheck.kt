/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.scheme

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/**
 * 轻量词库自检：检查 schema 的 `translator.dictionary` 与 `import_tables`，
 * 并递归检查词库文件自身的 `import_tables` 指向的词库文件是否存在。
 *
 * YAML 解析通过 [parseYaml] 注入，返回值与 `LuaThemeBridge.nativeParseYaml` 一致：
 * 某个键对应的 JSON 文本。这样本类可以在 JVM 单测里跑。
 */
object SchemeSelfCheck {
    data class Missing(
        val schemaId: String,
        val dictionary: String,
    )

    data class Result(
        val checkedSchemas: Int,
        val missing: List<Missing>,
    ) {
        val isClean: Boolean
            get() = missing.isEmpty()
    }

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val SCHEMA_IMPORT_KEYS = listOf("translator.import_tables", "import_tables")

    fun check(packageDir: File, parseYaml: (File, String) -> String): Result =
        check(packageDir, parseYaml, null)

    /**
     * @param schemaFiles 只检查给定的 schema 文件；传 null 时检查包目录下全部 *.schema.yaml。
     */
    fun check(
        packageDir: File,
        parseYaml: (File, String) -> String,
        schemaFiles: List<File>?,
    ): Result {
        val schemas = (schemaFiles ?: packageDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".schema.yaml") }
            ?.sortedBy { it.name }
            .orEmpty()).sortedBy { it.name }
        if (schemas.isEmpty()) return Result(0, emptyList())

        val missing = ArrayList<Missing>()
        for (schema in schemas) {
            val schemaId = schema.nameWithoutExtension.removeSuffix(".schema")
            val refs = LinkedHashSet<String>()
            resolveDictionary(schema, parseYaml)?.let { refs.add(it) }
            refs.addAll(resolveTableList(schema, parseYaml, SCHEMA_IMPORT_KEYS))
            val visited = HashSet<String>()
            for (ref in refs) {
                collectMissing(packageDir, schemaId, ref, parseYaml, visited, missing)
            }
        }
        return Result(schemas.size, missing)
    }

    private fun collectMissing(
        packageDir: File,
        schemaId: String,
        ref: String,
        parseYaml: (File, String) -> String,
        visited: MutableSet<String>,
        missing: MutableList<Missing>,
    ) {
        val normalized = normalize(ref)
        if (normalized.isEmpty() || !visited.add("ref:$normalized")) return
        val file = resolveFile(packageDir, normalized)
        if (file == null) {
            missing.add(Missing(schemaId, ref))
            return
        }
        if (!visited.add("file:${file.absolutePath}")) return
        // 词库文件自身的 import_tables 也可能指向不存在的词库，递归检查。
        for (child in resolveTableList(file, parseYaml, listOf("import_tables"))) {
            collectMissing(packageDir, schemaId, child, parseYaml, visited, missing)
        }
    }

    private fun resolveDictionary(schema: File, parseYaml: (File, String) -> String): String? {
        val raw = runCatching { parseYaml(schema, "translator.dictionary") }.getOrNull()?.trim().orEmpty()
        if (raw.isEmpty() || raw == "null" || raw == "~") return null
        return runCatching {
            json.parseToJsonElement(raw).jsonPrimitive.contentOrNull
        }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() && it != "null" && it != "~" }
    }

    private fun resolveTableList(
        file: File,
        parseYaml: (File, String) -> String,
        keys: List<String>,
    ): List<String> {
        for (key in keys) {
            val raw = runCatching { parseYaml(file, key) }.getOrNull()?.trim().orEmpty()
            if (raw.isEmpty() || raw == "null" || raw == "~") continue
            val element = runCatching { json.parseToJsonElement(raw) }.getOrNull() ?: continue
            val array = element as? JsonArray ?: continue
            val refs = array.mapNotNull { item ->
                when (item) {
                    is JsonPrimitive -> item.contentOrNull
                    else -> item.jsonObject["table"]?.jsonPrimitive?.contentOrNull
                }
            }.map { it.trim() }.filter { it.isNotEmpty() && it != "null" && it != "~" }
            if (refs.isNotEmpty()) return refs
        }
        return emptyList()
    }

    private fun normalize(ref: String): String =
        ref.trim().replace('\\', '/').removePrefix("./")

    /** 词库引用在包目录里对应的文件；`translator.dictionary` 常写成不带扩展名的路径。 */
    private fun resolveFile(packageDir: File, normalized: String): File? {
        val candidates = buildList {
            add(normalized)
            if (!normalized.endsWith(".dict.yaml") && !normalized.endsWith(".txt")) {
                add("$normalized.dict.yaml")
                add("$normalized.txt")
            }
        }
        return candidates.map { File(packageDir, it) }.firstOrNull { it.isFile }
    }
}
