/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.scheme

import com.osfans.trime.data.base.DataManager
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.File

/** 用户自己粘贴 URL 添加的方案源，持久化后出现在方案库列表里。 */
@Serializable
data class CustomSchemeSource(
    val id: String,
    val name: String = "",
    val host: String = SchemeCatalogEntry.HOST,
    val repo: String,
    val branch: String,
    val root: String = "",
    val synthesizeDefault: Boolean = false,
    val schemaList: List<String> = emptyList(),
    val note: String = "",
) {
    /** 转成与内置清单同构的条目，后续安装/更新流程完全复用。 */
    fun toCatalogEntry(): SchemeCatalogEntry = SchemeCatalogEntry(
        id = id,
        name = name.ifBlank { repo },
        host = host,
        repo = repo,
        branch = branch,
        type = "git",
        root = root,
        synthesizeDefault = synthesizeDefault,
        schemaList = schemaList,
        note = note,
    )
}

/**
 * `.bamboo-sources.json`：自定义仓库列表（与方案包清单 `.bamboo-scheme.json` 分开存）。
 * 解析失败时返回空列表，不影响内置清单。
 */
object CustomSourceStore {
    const val FILE_NAME = ".bamboo-sources.json"

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        prettyPrint = true
    }

    @Serializable
    private data class StoreFile(
        val version: Int = 1,
        val sources: List<CustomSchemeSource> = emptyList(),
    )

    fun defaultFile(): File = File(DataManager.userDataBaseDir, FILE_NAME)

    fun read(file: File = defaultFile()): List<CustomSchemeSource> {
        if (!file.isFile) return emptyList()
        return runCatching {
            json.decodeFromString<StoreFile>(file.readText()).sources
        }.getOrElse {
            Timber.w(it, "读取自定义方案源失败")
            emptyList()
        }
    }

    fun write(sources: List<CustomSchemeSource>, file: File = defaultFile()): Boolean = runCatching {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(json.encodeToString(StoreFile(sources = sources)))
        if (!temp.renameTo(file)) {
            temp.copyTo(file, overwrite = true)
            temp.delete()
        }
        true
    }.getOrElse {
        Timber.w(it, "写入自定义方案源失败")
        false
    }

    /** 按 repo 去重添加；已存在时返回 false。 */
    fun add(source: CustomSchemeSource, file: File = defaultFile()): Boolean {
        val list = read(file).toMutableList()
        if (list.any { it.repo == source.repo && it.host == source.host && it.root == source.root }) return false
        list.add(source)
        return write(list, file)
    }

    fun remove(source: CustomSchemeSource, file: File = defaultFile()): Boolean =
        write(read(file).filterNot { it.id == source.id }, file)
}
