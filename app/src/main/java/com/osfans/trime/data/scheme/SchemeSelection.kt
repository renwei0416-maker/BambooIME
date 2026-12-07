/*
 * BambooIME - 方案工具：远程仓库文件树与「勾选文件 → 落盘路径」映射
 *
 * 用户 m02058 定的两种放置方式：
 * - REPO_PATH（A）：不管在挑取器里导航到哪一层，落地路径永远等于仓库内相对路径。
 *   例：仓库 aaa/bbb/ccc/ttt.yaml 选中后落到 <目标>/aaa/bbb/ccc/ttt.yaml。
 * - FLAT（B）：丢掉选中条目以上的祖先路径，被选中的文件/文件夹本身成为目标目录的直接子项。
 *   例：选中 aaa/bbb/ccc/ttt.yaml 与目录 aaa/bbb/ccc/ppp/ → <目标>/ttt.yaml、<目标>/ppp/…
 *
 * 这里只做纯计算：构建树、默认勾选集合、路径映射与重名检测。
 */
package com.osfans.trime.data.scheme

/** 放置方式：保持仓库相对路径 / 拍平到目标根目录。 */
enum class Placement(val id: String, val displayName: String) {
    REPO_PATH("repo", "A 保持仓库路径"),
    FLAT("flat", "B 直接释放到目标目录");

    companion object {
        fun of(id: String?): Placement = entries.firstOrNull { it.id == id } ?: REPO_PATH
    }
}

/** 挑取器里的一棵树（目录只用于展示，文件是勾选的最小单位）。 */
data class SchemeNode(
    val name: String,
    val path: String,
    val isDir: Boolean,
    val size: Long,
    val children: List<SchemeNode>,
    val fileCount: Int,
    val totalBytes: Long,
) {
    val descendants: Sequence<SchemeNode>
        get() = children.asSequence().flatMap { sequenceOf(it) + it.descendants }
}

/** 路径映射的结果：sourcePath → targetPath，以及 FLAT 下的重名分组。 */
data class PlacementResult(
    val mapping: Map<String, String>,
    val conflicts: Map<String, List<String>>,
) {
    val hasConflicts: Boolean get() = conflicts.isNotEmpty()

    /** 映射后仍保持「每个目标路径唯一」，重名取第一条（调用方应先处理 conflicts）。 */
    fun uniqueMapping(): Map<String, String> {
        val seen = HashSet<String>()
        return mapping.filterValues { seen.add(it) }
    }
}

object SchemeSelection {

    /** 由快照（path 已相对方案根）构建目录树，根节点 path 为空串。 */
    fun buildTree(entries: Collection<SchemeEntry>): SchemeNode {
        val root = MutableNode("", "")
        entries.forEach { entry ->
            var cursor = root
            val segments = entry.path.trim('/').split('/').filter { it.isNotEmpty() }
            segments.forEachIndexed { index, segment ->
                val isFile = index == segments.lastIndex
                val path = segments.take(index + 1).joinToString("/")
                cursor = if (isFile) {
                    cursor.files += SchemeNode(
                        name = segment,
                        path = path,
                        isDir = false,
                        size = entry.size,
                        children = emptyList(),
                        fileCount = 1,
                        totalBytes = entry.size,
                    )
                    cursor
                } else {
                    cursor.dirs.getOrPut(segment) { MutableNode(segment, path) }
                }
            }
        }
        return root.freeze()
    }

    /** 全新拉取默认全选；增量拉取默认只选要写入（新增 + 修改）的文件。 */
    fun defaultSelection(plan: SyncPlan?): Set<String> =
        if (plan == null) {
            emptySet()
        } else {
            plan.changed.mapTo(LinkedHashSet()) { it.path }
        }

    /**
     * 计算落盘映射。
     *
     * @param selected 勾选的文件路径（仓库相对路径）
     * @param placement A 或 B
     * @param checkedDirs 勾选为「全选」的目录路径（B 模式用它判断被选中的顶层条目；
     *        只勾了目录里部分文件时该目录不在此集合里，按单个文件处理）
     */
    fun mapPaths(
        selected: Set<String>,
        placement: Placement,
        checkedDirs: Set<String> = emptySet(),
    ): PlacementResult {
        val mapping = LinkedHashMap<String, String>()
        selected.sorted().forEach { path ->
            val normalized = path.trim('/')
            val target = when (placement) {
                Placement.REPO_PATH -> normalized
                Placement.FLAT -> flatten(normalized, checkedDirs)
            }
            if (target.isNotEmpty()) mapping[normalized] = target
        }
        val grouped = mapping.entries.groupBy({ it.value }, { it.key })
        val conflicts = grouped.filterValues { it.size > 1 }
        return PlacementResult(mapping = mapping, conflicts = conflicts)
    }

    /** B 模式：找到最深的「被整选」祖先目录，丢掉它以上的路径，保留它自己的名字。 */
    private fun flatten(path: String, checkedDirs: Set<String>): String {
        val dirs = checkedDirs
            .map { it.trim('/') }
            .filter { it.isNotEmpty() && path.startsWith("$it/") }
            .sortedByDescending { it.length }
        val root = dirs.firstOrNull()
        if (root == null) return path.substringAfterLast('/')
        val own = root.substringAfterLast('/')
        val rest = path.removePrefix("$root/")
        return if (own.isEmpty()) rest else "$own/$rest"
    }
}

/** 构建期用的可变节点，避免每次插入都重建列表。 */
private class MutableNode(val name: String, val path: String) {
    val dirs = LinkedHashMap<String, MutableNode>()
    val files = mutableListOf<SchemeNode>()

    fun freeze(): SchemeNode {
        val children = dirs.values.map { it.freeze() } + files.sortedBy { it.name }
        return SchemeNode(
            name = name,
            path = path,
            isDir = true,
            size = 0L,
            children = children,
            fileCount = children.sumOf { it.fileCount },
            totalBytes = children.sumOf { it.totalBytes },
        )
    }
}
