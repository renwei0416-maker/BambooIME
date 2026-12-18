package com.osfans.trime.core

import java.io.File
import org.yaml.snakeyaml.DumperOptions
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor
import org.yaml.snakeyaml.representer.Representer

/**
 * librime 的 [DetectModifications](rime/lever/deployment_tasks.cc) 以用户目录下
 * `user.yaml` 的 `var/last_build_time` 为水位：只要用户目录 / 共享目录本身或其中
 * 任意顶层 `*.yaml`（`user.yaml` 除外）的 mtime 比它新，下一次
 * `start_maintenance(full_check = false)`（典型场景：切到别的输入法再切回
 * BambooIME，引擎重启）就会判定工作区有改动并整机部署一次。
 *
 * 定向部署（`deploy_schema` → `schema_update`）只重编一个方案，不会像
 * `workspace_update` 那样刷新这个水位。于是刚写完的 `<schema>.custom.yaml`（以及
 * 被备份/写入过文件的包目录的 mtime）会一直显得「比上次部署新」，造成用户什么都
 * 没改却被部署一次。定向部署成功并重载方案后，由 [markBuilt] 把水位推进到当前
 * 时间——语义上等同一次只产出该方案的 workspace 更新。
 *
 * 注意：librime 的 Switcher 在引擎存活期间长期持有一份 user 配置的内存副本，
 * 切换方案或退出时整份写回。为避免旧副本把这里写入的值覆盖回旧时间戳，
 * librime 侧 `switcher.cc` 的 `SyncLastBuildTime` 会在保存前合并磁盘上的
 * `var/last_build_time`。
 */
object WorkspaceBuildTime {
    const val FILE_NAME = "user.yaml"
    const val LAST_BUILD_TIME_KEY = "last_build_time"
    private const val VAR_KEY = "var"

    /** 读 `var/last_build_time`，文件/字段缺失或无法解析时返回 null。 */
    fun readLastBuildTime(file: File): Long? =
        runCatching {
            if (!file.isFile) return null
            val root = load(file) as? Map<*, *> ?: return null
            val varMap = root[VAR_KEY] as? Map<*, *> ?: return null
            (varMap[LAST_BUILD_TIME_KEY] as? Number)?.toLong()
        }.getOrNull()

    /**
     * 把 `var/last_build_time` 推进到 [nowSeconds]。只增不减：时钟回拨时保留原值，
     * 否则水位倒退会让旧文件重新显得「比部署新」。其余键原样保留。
     *
     * @return 是否成功写回。`user.yaml` 不存在或结构异常时返回 false 且不创建/不改写
     *   文件，让 librime 按原逻辑（首次启动）去部署。
     */
    fun markBuilt(
        file: File,
        nowSeconds: Long = System.currentTimeMillis() / 1000L,
    ): Boolean {
        if (!file.isFile) return false
        return runCatching {
            val root = load(file) as? MutableMap<*, *> ?: return false
            @Suppress("UNCHECKED_CAST")
            val map = root as MutableMap<Any?, Any?>
            val existing = map[VAR_KEY]
            val varMap: MutableMap<Any?, Any?> =
                when (existing) {
                    null -> LinkedHashMap<Any?, Any?>().also { map[VAR_KEY] = it }
                    is MutableMap<*, *> -> {
                        @Suppress("UNCHECKED_CAST")
                        existing as MutableMap<Any?, Any?>
                    }
                    else -> return false
                }
            val previous = (varMap[LAST_BUILD_TIME_KEY] as? Number)?.toLong() ?: 0L
            // librime 以 int 存这个字段（2038 问题仍在），别写出越界值。
            val stamp =
                maxOf(previous, nowSeconds)
                    .coerceAtMost(Int.MAX_VALUE.toLong())
                    .coerceAtLeast(0L)
            varMap[LAST_BUILD_TIME_KEY] = stamp.toInt()
            file.writeText(dump(map))
            true
        }.getOrDefault(false)
    }

    private fun load(file: File): Any? = Yaml(SafeConstructor(LoaderOptions())).load<Any?>(file.readText())

    private fun dump(map: Map<Any?, Any?>): String {
        val options =
            DumperOptions().apply {
                defaultFlowStyle = DumperOptions.FlowStyle.BLOCK
                isPrettyFlow = true
                indent = 2
            }
        val yaml = Yaml(SafeConstructor(LoaderOptions()), Representer(options), options)
        return yaml.dump(map)
    }
}
