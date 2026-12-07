/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.scheme

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/**
 * 轻量词库自检：只检查 schema 的 `translator.dictionary` 与 `translator.import_tables`
 * 指向的词库文件是否存在，不做引用图解析（P2）。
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

    fun check(packageDir: File, parseYaml: (File, String) -> String): Result {
        val schemas = packageDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".schema.yaml") }
            ?.sortedBy { it.name }
            .orEmpty()
        if (schemas.isEmpty()) return Result(0, emptyList())

        val missing = ArrayList<Missing>()
        for (schema in schemas) {
            val schemaId = schema.nameWithoutExtension.removeSuffix(".schema")
            val refs = LinkedHashSet<String>()
            resolveDictionary(schema, parseYaml)?.let { refs.add(it) }
            refs.addAll(resolveImports(schema, parseYaml))
            for (ref in refs) {
                if (!exists(packageDir, ref)) missing.add(Missing(schemaId, ref))
            }
        }
        return Result(schemas.size, missing)
    }

    private fun resolveDictionary(schema: File, parseYaml: (File, String) -> String): String? {
        val raw = runCatching { parseYaml(schema, "translator.dictionary") }.getOrNull() ?: return null
        return runCatching {
            json.parseToJsonElement(raw).jsonPrimitive.contentOrNull
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    private fun resolveImports(schema: File, parseYaml: (File, String) -> String): List<String> {
        val raw = listOf("translator.import_tables", "import_tables")
            .firstNotNullOfOrNull { key ->
                runCatching { parseYaml(schema, key) }.getOrNull()?.takeIf { it.isNotBlank() }
            } ?: return emptyList()
        return runCatching {
            val element = json.parseToJsonElement(raw)
            val array = if (element is JsonArray) element else JsonArray(emptyList())
            array.mapNotNull { item ->
                when (item) {
                    is JsonPrimitive -> item.contentOrNull
                    else -> item.jsonObject["table"]?.jsonPrimitive?.contentOrNull
                }
            }
        }.getOrNull().orEmpty()
    }

    /** 词库引用是否能在包目录里找到对应文件。 */
    private fun exists(packageDir: File, ref: String): Boolean {
        val normalized = ref.trim().replace('\\', '/').removePrefix("./")
        if (normalized.isEmpty()) return false
        // translator.dictionary 常写成 "cn_dicts/base"（不带扩展名），也允许写完整文件名
        val candidates = buildList {
            add(normalized)
            if (!normalized.endsWith(".dict.yaml") && !normalized.endsWith(".txt")) {
                add("$normalized.dict.yaml")
                add("$normalized.txt")
            }
        }
        return candidates.any { File(packageDir, it).isFile }
    }
}
