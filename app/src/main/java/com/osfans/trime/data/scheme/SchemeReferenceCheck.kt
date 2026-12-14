/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.scheme

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File

/**
 * 方案引用检查：找出 schema 里指向不存在文件的引用，避免方案部署后组件或配置悄悄失效。
 *
 * 只检查「引用指向的文件是否存在于方案根或 shared 目录」，不模拟 Rime 的完整配置编译，
 * 也不改写任何文件。YAML 由调用方注入的解析器（app 里是 nativeParseYaml，键传空串取整份
 * 文档）转成 JSON 后遍历。
 */
object SchemeReferenceCheck {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Rime 只在三段配置里识别 import_preset（见 librime legacy_preset_config_plugin.cc）。 */
    private val PRESET_SECTIONS = listOf("key_binder", "punctuator", "recognizer")

    /** engine 下的组件列表；其中的 lua_* 组件可能引用 lua/ 下的模块。 */
    private val ENGINE_LISTS = listOf("processors", "segmentors", "translators", "filters")

    /** 这些顶层配置段只有在 engine 里有对应组件时才会生效。 */
    private val ENGINE_SECTIONS = listOf(
        "punctuator" to "punctuator",
        "key_binder" to "key_binder",
        "recognizer" to "recognizer",
        "speller" to "speller",
    )

    fun check(
        root: File,
        schemaFiles: List<File>,
        sharedDir: File?,
        parseYaml: (File, String) -> String?,
    ): List<SchemeHealth.Item> {
        val items = mutableListOf<SchemeHealth.Item>()
        schemaFiles.forEach { schemaFile ->
            val doc = parseDocument(schemaFile, parseYaml) ?: return@forEach
            checkDependencies(schemaFile, doc, root, sharedDir, items)
            checkImportPresets(schemaFile, doc, root, sharedDir, items)
            checkPatches(schemaFile, doc, root, sharedDir, items)
            checkOpencc(schemaFile, doc, root, sharedDir, items)
            checkLuaComponents(schemaFile, doc, root, sharedDir, items)
            checkEngineSections(schemaFile, doc, items)
        }
        return items
    }

    /** 解析器读不出、报错或结果不是对象时返回 null，静默跳过该文件。 */
    private fun parseDocument(file: File, parseYaml: (File, String) -> String?): JsonObject? {
        val raw = runCatching { parseYaml(file, "") }.getOrNull()?.trim().orEmpty()
        if (raw.isEmpty() || raw == "null" || raw == "~") return null
        val obj = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
        if (obj.size == 1 && obj["error"] is JsonPrimitive) return null
        return obj
    }

    private fun checkDependencies(
        schemaFile: File,
        doc: JsonObject,
        root: File,
        sharedDir: File?,
        items: MutableList<SchemeHealth.Item>,
    ) {
        val schema = doc["schema"] as? JsonObject ?: return
        val deps = schema["dependencies"].stringList()
        val missing = deps.filter { it.isNotBlank() }.filterNot { dep ->
            existsIn(root, sharedDir, schemaFileName(dep))
        }
        if (missing.isNotEmpty()) {
            items += SchemeHealth.Item(
                SchemeHealth.Severity.WARNING,
                "schema.dependencies 引用的方案不存在：${missing.joinToString("、") { schemaFileName(it) }}（Rime 会跳过这个依赖，部署可继续）",
                schemaFile,
            )
        }
    }

    private fun schemaFileName(dep: String): String = when {
        dep.endsWith(".schema.yaml") -> dep
        dep.endsWith(".schema") -> "$dep.yaml"
        else -> "$dep.schema.yaml"
    }

    private fun checkImportPresets(
        schemaFile: File,
        doc: JsonObject,
        root: File,
        sharedDir: File?,
        items: MutableList<SchemeHealth.Item>,
    ) {
        PRESET_SECTIONS.forEach { section ->
            val block = doc[section] as? JsonObject ?: return@forEach
            val preset = block["import_preset"].stringOrNull()?.trim().orEmpty()
            if (preset.isEmpty()) return@forEach
            val fileName = if (preset.endsWith(".yaml")) preset else "$preset.yaml"
            if (!existsIn(root, sharedDir, fileName)) {
                items += SchemeHealth.Item(
                    SchemeHealth.Severity.ERROR,
                    "$section.import_preset 引用的 $fileName 不存在（包内和 shared/ 都没有）",
                    schemaFile,
                )
            }
        }
    }

    /** 检查 `__patch` / `__include` 的外部配置文件引用（`filename[.yaml]:/path`）。 */
    private fun checkPatches(
        schemaFile: File,
        doc: JsonObject,
        root: File,
        sharedDir: File?,
        items: MutableList<SchemeHealth.Item>,
    ) {
        val refs = mutableListOf<Pair<String, String>>()

        fun collect(value: JsonElement, location: String) {
            when (value) {
                is JsonPrimitive -> externalConfigRef(value)?.let { refs += it to location }
                is JsonArray -> value.forEach { item ->
                    if (item is JsonPrimitive) externalConfigRef(item)?.let { refs += it to location }
                }
                else -> Unit
            }
        }

        fun walk(element: JsonElement, path: String) {
            when (element) {
                is JsonObject -> element.forEach { (key, value) ->
                    val next = if (path.isEmpty()) key else "$path.$key"
                    if (key == "__patch" || key == "__include") {
                        collect(value, next)
                    } else {
                        walk(value, next)
                    }
                }
                is JsonArray -> element.forEachIndexed { index, value -> walk(value, "$path[$index]") }
                else -> Unit
            }
        }

        walk(doc, "")
        val missing = refs
            .filter { (name, _) -> !existsIn(root, sharedDir, name) }
            .distinctBy { it.first to it.second }
        if (missing.isNotEmpty()) {
            val shown = missing.take(5).joinToString("、") { (name, where) -> "$name（$where）" }
            val suffix = if (missing.size > 5) " 等 ${missing.size} 处" else ""
            items += SchemeHealth.Item(
                SchemeHealth.Severity.ERROR,
                "__patch/__include 引用的配置文件不存在：$shown$suffix",
                schemaFile,
            )
        }
    }

    /** `filename[.yaml]:/path` 里的外部配置文件；本地路径（无 `:/`）返回 null。 */
    private fun externalConfigRef(primitive: JsonPrimitive): String? {
        if (!primitive.isString) return null
        val ref = primitive.content.trim()
        val colon = ref.indexOf(':')
        if (colon <= 0) return null
        if (!ref.substring(colon + 1).trimStart().startsWith("/")) return null
        val id = ref.substring(0, colon).trim()
        if (id.isEmpty() || id.startsWith(".") || id.startsWith("/")) return null
        return if (id.endsWith(".yaml")) id else "$id.yaml"
    }

    private fun checkOpencc(
        schemaFile: File,
        doc: JsonObject,
        root: File,
        sharedDir: File?,
        items: MutableList<SchemeHealth.Item>,
    ) {
        val missing = mutableListOf<String>()
        walkTree(doc) { key, value, path ->
            if (key == "opencc_config") {
                val config = value.stringOrNull()?.trim().orEmpty()
                if (config.isNotEmpty() && !isOpenccPresent(root, sharedDir, config)) {
                    missing += "$config（$path）"
                }
            }
        }
        if (missing.isNotEmpty()) {
            val shown = missing.take(5).joinToString("、")
            val suffix = if (missing.size > 5) " 等 ${missing.size} 处" else ""
            items += SchemeHealth.Item(
                SchemeHealth.Severity.WARNING,
                "opencc_config 引用的 opencc 配置不存在：$shown$suffix（相关转换/emoji 过滤会失效）",
                schemaFile,
            )
        }
    }

    private fun isOpenccPresent(root: File, sharedDir: File?, config: String): Boolean {
        val direct = File(config)
        if (direct.isAbsolute) return direct.isFile
        return listOf(root, sharedDir).filterNotNull().any { File(it, "opencc/$config").isFile }
    }

    private fun checkLuaComponents(
        schemaFile: File,
        doc: JsonObject,
        root: File,
        sharedDir: File?,
        items: MutableList<SchemeHealth.Item>,
    ) {
        val engine = doc["engine"] as? JsonObject ?: return
        val missing = LinkedHashSet<String>()
        ENGINE_LISTS.forEach { listName ->
            val entries = engine[listName] as? JsonArray ?: return@forEach
            entries.forEach { entry ->
                val prescription = componentPrescription(entry) ?: return@forEach
                val module = luaModuleOf(prescription) ?: return@forEach
                if (!luaModuleExists(root, sharedDir, module)) missing += module
            }
        }
        if (missing.isNotEmpty()) {
            items += SchemeHealth.Item(
                SchemeHealth.Severity.WARNING,
                "lua 组件引用的模块不存在：${missing.joinToString("、") { "lua/${it.replace('.', '/')}.lua" }}（对应组件会加载失败）",
                schemaFile,
            )
        }
    }

    private fun componentPrescription(element: JsonElement): String? = when (element) {
        is JsonPrimitive -> element.contentOrNull
        is JsonObject -> (element["name"] as? JsonPrimitive)?.contentOrNull
        else -> null
    }

    /**
     * `lua_filter@*search@radical_pinyin` 这种写法：第一个 @ 前是组件类；第二个 @ 前的
     * 规格去掉前导 `*` 后就是要 require 的模块。没有前导 `*` 时取 rime.lua 里的全局函数，
     * 这里不查文件。
     */
    private fun luaModuleOf(prescription: String): String? {
        val parts = prescription.split('@')
        if (parts.size < 2 || !parts[0].startsWith("lua_")) return null
        val spec = parts[1].trim()
        if (!spec.startsWith("*")) return null
        val module = spec.removePrefix("*").substringBefore('*').trim()
        return module.takeIf { it.isNotEmpty() }
    }

    private fun luaModuleExists(root: File, sharedDir: File?, module: String): Boolean {
        val path = module.replace('.', '/')
        val candidates = listOf("lua/$path.lua", "lua/$path/init.lua")
        return listOf(root, sharedDir).filterNotNull().any { dir ->
            candidates.any { File(dir, it).isFile }
        }
    }

    private fun checkEngineSections(
        schemaFile: File,
        doc: JsonObject,
        items: MutableList<SchemeHealth.Item>,
    ) {
        val engine = doc["engine"] as? JsonObject ?: return
        if (engine.containsKey("__patch") || engine.containsKey("__include")) return
        val classes = mutableSetOf<String>()
        ENGINE_LISTS.forEach { listName ->
            val entries = engine[listName] as? JsonArray ?: return@forEach
            entries.forEach { entry ->
                componentPrescription(entry)
                    ?.substringBefore('@')
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { classes += it }
            }
        }
        if (classes.isEmpty()) return
        ENGINE_SECTIONS.forEach { (section, klass) ->
            if (doc[section] is JsonObject && klass !in classes) {
                items += SchemeHealth.Item(
                    SchemeHealth.Severity.WARNING,
                    "配置了 $section 段，但 engine 组件列表里没有 $klass，这段配置不会生效",
                    schemaFile,
                )
            }
        }
    }

    private fun walkTree(
        element: JsonElement,
        path: String = "",
        visit: (key: String, value: JsonElement, path: String) -> Unit,
    ) {
        when (element) {
            is JsonObject -> element.forEach { (key, value) ->
                val next = if (path.isEmpty()) key else "$path.$key"
                visit(key, value, next)
                walkTree(value, next, visit)
            }
            is JsonArray -> element.forEachIndexed { index, value ->
                walkTree(value, "$path[$index]", visit)
            }
            else -> Unit
        }
    }

    private fun existsIn(root: File, sharedDir: File?, relativePath: String): Boolean {
        if (File(root, relativePath).isFile) return true
        return sharedDir != null && File(sharedDir, relativePath).isFile
    }

    private fun JsonElement?.stringOrNull(): String? = (this as? JsonPrimitive)?.contentOrNull

    private fun JsonElement?.stringList(): List<String> = when (this) {
        is JsonPrimitive -> listOfNotNull(contentOrNull)
        is JsonArray -> mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        else -> emptyList()
    }
}
