package com.osfans.trime.data.packaging

import com.osfans.trime.core.SchemaItem
import com.osfans.trime.data.base.DataManager
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.theme.LuaThemeBridge
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import timber.log.Timber
import java.io.File

data class SchemaPackage(
    val id: String,
    val name: String,
    val schemas: List<SchemaItem>,
    val path: File,
)

object SchemaPackageManager {
    private val prefs by lazy { AppPrefs.defaultInstance() }

    private val excludedDirs = setOf("themes", "textmate", "voice", "build", ".cache", "lib")

    val activePackageId: String
        get() = prefs.profile.activePackageId.getValue()

    fun setActivePackageId(id: String) {
        prefs.profile.activePackageId.setValue(id)
    }

    /**
     * A fresh install has no active package yet, which makes `DataManager.userDataDir`
     * fall back to the shared data dir; librime then deploys from a directory that has
     * no schema and reports a bare "failure". When exactly one package is present,
     * selecting it automatically avoids that dead end. More than one package still
     * requires an explicit choice.
     */
    fun ensureActivePackage(): String {
        val current = activePackageId
        if (current.isNotEmpty()) return current
        val packages = discoverPackages()
        if (packages.size == 1) {
            val id = packages.first().id
            setActivePackageId(id)
            Timber.i("no active package, auto-selected the only one: %s", id)
            return id
        }
        return current
    }

    private fun isPackageDir(dir: File): Boolean {
        if (!dir.isDirectory) return false
        if (dir.name in excludedDirs) return false
        if (dir.name.startsWith(".")) return false
        val hasDefault = File(dir, "default.yaml").exists()
        val hasSchema = dir.listFiles()?.any { it.name.endsWith(".schema.yaml") } ?: false
        if (!hasDefault) {
            Timber.d("discoverPackages: ${dir.absolutePath} skipped, no default.yaml")
        }
        if (!hasSchema) {
            Timber.d("discoverPackages: ${dir.absolutePath} skipped, no .schema.yaml files")
        }
        return hasDefault && hasSchema
    }

    private fun buildPackage(dir: File, parseNames: Boolean): SchemaPackage {
        val id = dir.name
        val schemas = discoverSchemasInDir(dir, parseNames)
        val customName = PackageStateManager.getCustomName(dir.name)
        val name = customName ?: dir.name
        return SchemaPackage(id = id, name = name, schemas = schemas, path = dir)
    }

    /**
     * @param parseNames 是否解析每个 `.schema.yaml` 里的显示名。
     *   解析要走 native YAML，包和方案多时很贵；设置页首屏先传 `false`
     *   （方案名先显示 id），后台再补一遍完整结果，页面就不必等扫描。
     */
    fun discoverPackages(parseNames: Boolean = true): List<SchemaPackage> {
        val candidates = mutableMapOf<String, File>()

        val sharedDir = DataManager.externalFilesDir
        Timber.d("discoverPackages: scanning sharedDir=$sharedDir, exists=${sharedDir.exists()}")
        if (sharedDir.exists() && sharedDir.isDirectory) {
            val sharedChildren = sharedDir.listFiles()?.filter { it.isDirectory }
            Timber.d("discoverPackages: sharedDir children: ${sharedChildren?.map { it.name }}")
            sharedChildren?.forEach { dir ->
                if (isPackageDir(dir)) {
                    Timber.d("discoverPackages: found package in shared: ${dir.name}")
                    candidates.putIfAbsent(dir.name, dir)
                }
            }
        }

        val userDir = DataManager.userDataBaseDir
        Timber.d("discoverPackages: scanning userDir=$userDir, exists=${userDir.exists()}")
        if (userDir.exists() && userDir.isDirectory) {
            val userChildren = userDir.listFiles()?.filter { it.isDirectory }
            Timber.d("discoverPackages: userDir children: ${userChildren?.map { it.name }}")
            userChildren?.forEach { dir ->
                if (isPackageDir(dir)) {
                    Timber.d("discoverPackages: found package in userDir: ${dir.name}")
                    candidates[dir.name] = dir
                }
            }
        }

        val result = candidates.values.map { buildPackage(it, parseNames) }.sortedBy { it.name }
        Timber.d("discoverPackages: result size=${result.size}, packages=${result.map { it.id }}")
        result.forEach { pkg ->
            Timber.d("discoverPackages: pkg id=${pkg.id} name=${pkg.name} schemas=${pkg.schemas.map { it.id }}")
        }
        return result
    }

    private fun discoverSchemasInDir(dir: File, parseNames: Boolean): List<SchemaItem> = dir.listFiles()
        ?.filter { it.name.endsWith(".schema.yaml") }
        ?.map { file ->
            val id = file.nameWithoutExtension.removeSuffix(".schema")
            val name = if (parseNames) {
                runCatching {
                    val json = LuaThemeBridge.nativeParseYaml(file.absolutePath, "schema.name")
                    com.osfans.trime.data.theme.Theme.json.decodeFromString<String>(json)
                }.getOrDefault(id)
            } else {
                id
            }
            SchemaItem(id = id, name = name)
        }
        ?.sortedBy { it.name }
        ?: emptyList()

    fun getActivePackage(parseNames: Boolean = true): SchemaPackage? =
        discoverPackages(parseNames).find { it.id == activePackageId }

    fun getEnabledSchemaIds(packageId: String): Set<String> {
        val customFile = File(DataManager.userDataBaseDir, "$packageId/default.custom.yaml")
        if (!customFile.exists()) {
            Timber.d("getEnabledSchemaIds: $customFile not found")
            return emptySet()
        }
        return try {
            val json = LuaThemeBridge.nativeParseYaml(customFile.absolutePath, "patch.schema_list")
            val arr = com.osfans.trime.data.theme.Theme.json.parseToJsonElement(json).jsonArray
            arr.mapNotNull { it.jsonObject["schema"]?.jsonPrimitive?.content }.toSet()
        } catch (e: Exception) {
            Timber.w(e, "getEnabledSchemaIds: failed to parse $customFile")
            emptySet()
        }
    }

    fun getAllEnabledSchemaIds(): Map<String, Set<String>> = getAllEnabledSchemaIds(discoverPackages())

    /** 复用调用方已经扫描好的包列表，避免为启用清单再全量扫一遍目录。 */
    fun getAllEnabledSchemaIds(packages: List<SchemaPackage>): Map<String, Set<String>> =
        packages.associate { pkg -> pkg.id to getEnabledSchemaIds(pkg.id) }

    /**
     * 一次拿到「包列表 + 启用清单」。设置页首屏用 `parseNames=false` 即可秒开。
     */
    fun readSnapshot(parseNames: Boolean = false): Pair<List<SchemaPackage>, Map<String, Set<String>>> {
        val packages = discoverPackages(parseNames)
        return packages to getAllEnabledSchemaIds(packages)
    }

    fun getAllSchemas(): List<Pair<SchemaItem, SchemaPackage>> {
        val result = discoverPackages().flatMap { pkg ->
            pkg.schemas.map { it to pkg }
        }.sortedBy { (schema, _) -> schema.name.ifEmpty { schema.id } }
        Timber.d("getAllSchemas: size=${result.size}")
        result.forEach { (schema, pkg) ->
            Timber.d("getAllSchemas: schema=${schema.id} name=${schema.name} pkg=${pkg.id}")
        }
        return result
    }

    fun findPackageForSchema(schemaId: String): String? {
        Timber.d("findPackageForSchema: looking for schemaId=$schemaId")
        return discoverPackages().find { pkg ->
            pkg.schemas.any { it.id == schemaId }
        }?.also {
            Timber.d("findPackageForSchema: found in pkg=${it.id}")
        }?.id
    }

    fun deletePackage(packageId: String): Boolean {
        if (packageId == activePackageId) {
            Timber.w("Cannot delete active package")
            return false
        }
        var deleted = false
        File(DataManager.userDataBaseDir, packageId).let {
            if (it.exists()) deleted = it.deleteRecursively() || deleted
        }
        PackageStateManager.removeState(packageId)
        return deleted
    }

    fun installPackage(source: File): Boolean {
        if (!source.isDirectory) return false
        val id = source.name
        val dest = File(DataManager.userDataBaseDir, id)
        if (dest.exists()) {
            Timber.w("Package '$id' already installed")
            return false
        }
        return source.copyRecursively(dest, overwrite = false)
    }
}
