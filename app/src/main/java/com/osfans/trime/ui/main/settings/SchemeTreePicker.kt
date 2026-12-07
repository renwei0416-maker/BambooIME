/*
 * BambooIME - 方案挑取器
 *
 * 以目录树的形式浏览远端方案，勾选要拉取的文件；勾目录等于勾它下面所有文件。
 * 确认时返回「sourcePath → targetPath」映射：A 保持仓库相对路径，B 丢掉祖先路径。
 * 用户 m02058/m02062 定的规则：全新拉取默认全选，增量拉取默认只选有变化的文件；
 * B 模式重名时弹「自动改名 / 跳过重名 / 取消」，不静默覆盖。
 *
 * m01290 起加了「对比 / 本地 / 包内」三个页签：先看远端与本地差异，再决定勾哪些文件；
 * 「本地」页只读展示目标目录现有结构，「包内」页是远端仓库或 Release zip 的结构。
 */
package com.osfans.trime.ui.main.settings

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.ListView
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.osfans.trime.R
import com.osfans.trime.data.scheme.DiffStatus
import com.osfans.trime.data.scheme.Placement
import com.osfans.trime.data.scheme.PlacementResult
import com.osfans.trime.data.scheme.SchemeDiffItem
import com.osfans.trime.data.scheme.SchemeNode
import com.osfans.trime.data.scheme.SchemeSelection
import com.osfans.trime.ui.common.buildDialog
import java.util.Locale

object SchemeTreePicker {

    /**
     * @param tree 远端方案目录树（根节点 path 为空串）
     * @param statusOf 每个文件的状态文案（新增/有更新/未变化/本地已改），用于行内提示
     * @param defaultSelected 默认勾选的文件路径（仓库相对路径）
     * @param localTree 本地目标目录的树（只读展示），目标为空时传 null
     * @param diff 远端与本地逐路径对比结果（空列表表示不显示「对比」页）
     * @param title 对话框标题
     * @param confirmLabel 确认按钮文案（Release 流程用「开始释放」）
     * @param onCancel 用户取消/退出挑取器时调用（Release 流程用来删掉临时 zip）
     * @param onConfirm 确认回调：映射好的 sourcePath → targetPath，以及放置方式
     */
    fun show(
        context: Context,
        tree: SchemeNode,
        statusOf: (String) -> String = { "" },
        defaultSelected: Set<String>,
        localTree: SchemeNode? = null,
        diff: List<SchemeDiffItem> = emptyList(),
        title: String = "选择要拉取的文件",
        confirmLabel: String = "开始拉取",
        onCancel: () -> Unit = {},
        onConfirm: (mapping: Map<String, String>, placement: Placement) -> Unit,
    ) {
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_scheme_tree, null)
        val summaryView = view.findViewById<TextView>(R.id.compareSummary)
        val tabs = view.findViewById<RadioGroup>(R.id.compareTabs)
        val tabDiff = view.findViewById<RadioButton>(R.id.tabDiff)
        val tabLocal = view.findViewById<RadioButton>(R.id.tabLocal)
        val tabRemote = view.findViewById<RadioButton>(R.id.tabRemote)
        val pathView = view.findViewById<TextView>(R.id.treePath)
        val placementGroup = view.findViewById<RadioGroup>(R.id.treePlacement)
        val listView = view.findViewById<ListView>(R.id.treeList)
        val infoView = view.findViewById<TextView>(R.id.treeInfo)
        val upButton = view.findViewById<Button>(R.id.treeUp)
        val selectAllButton = view.findViewById<Button>(R.id.treeSelectAll)
        val clearButton = view.findViewById<Button>(R.id.treeClear)

        val sizes = LinkedHashMap<String, Long>()
        collectFiles(tree, sizes)
        val selected = LinkedHashSet<String>()
        defaultSelected.forEach { if (sizes.containsKey(it)) selected += it }

        val hasDiff = diff.isNotEmpty()
        val hasLocal = localTree != null
        var mode = if (hasDiff) Mode.DIFF else Mode.REMOTE
        var remoteDir = tree
        var localDir = localTree ?: tree

        fun filesUnder(node: SchemeNode): List<String> =
            if (node.isDir) node.children.flatMap { filesUnder(it) } else listOf(node.path)

        fun isFullySelected(dir: SchemeNode): Boolean {
            val files = filesUnder(dir)
            return files.isNotEmpty() && files.all { it in selected }
        }

        fun checkedDirs(): Set<String> {
            val result = LinkedHashSet<String>()
            fun walk(dir: SchemeNode) {
                if (dir.isDir && dir.path.isNotEmpty() && isFullySelected(dir)) result += dir.path
                dir.children.filter { it.isDir }.forEach { walk(it) }
            }
            walk(tree)
            return result
        }

        fun placement(): Placement =
            if (placementGroup.checkedRadioButtonId == R.id.placementFlat) Placement.FLAT else Placement.REPO_PATH

        fun infoText(): String {
            val bytes = selected.sumOf { sizes[it] ?: 0L }
            val mapped = SchemeSelection.mapPaths(selected, placement(), checkedDirs())
            return buildString {
                append("已选 ${selected.size} 个文件 · ${formatSize(bytes)}")
                val hasDefault = filesUnder(tree).any { it == "default.yaml" }
                if (hasDefault && "default.yaml" !in selected) {
                    append("\n注意：没有勾选 default.yaml，装完在方案包里可能不显示")
                }
                if (mapped.hasConflicts) {
                    append("\nB 模式有 ${mapped.conflicts.size} 个重名路径，确认时会提示处理")
                }
            }
        }

        fun renderSummary() {
            if (!hasDiff) {
                summaryView.visibility = View.GONE
                return
            }
            summaryView.visibility = View.VISIBLE
            summaryView.text = buildString {
                append("新增 ${diff.count { it.status == DiffStatus.ADDED }}")
                append(" · 修改 ${diff.count { it.status == DiffStatus.MODIFIED }}")
                append(" · 未变化 ${diff.count { it.status == DiffStatus.UNCHANGED }}")
                val localOnly = diff.count { it.status == DiffStatus.LOCAL_ONLY }
                if (localOnly > 0) append(" · 仅本地 $localOnly")
                append("\n共 ${formatSize(diff.filter { it.status != DiffStatus.LOCAL_ONLY }.sumOf { it.size })}")
            }
        }

        // render() 要用 adapter，而点目录进入时又要回调 render()：
        // Kotlin 局部函数不能前向引用，所以先声明 adapter、再定义 render()，最后才构造 adapter。
        lateinit var diffAdapter: DiffAdapter
        lateinit var remoteAdapter: TreeAdapter
        var localAdapter: TreeAdapter? = null

        fun render() {
            val treeMode = mode != Mode.DIFF
            upButton.visibility = if (treeMode) View.VISIBLE else View.GONE
            selectAllButton.visibility = if (mode == Mode.LOCAL) View.GONE else View.VISIBLE
            clearButton.visibility = if (mode == Mode.LOCAL) View.GONE else View.VISIBLE
            when (mode) {
                Mode.DIFF -> {
                    listView.adapter = diffAdapter
                    diffAdapter.refresh()
                    pathView.text = "远端与本地对比（勾选要写入的文件）"
                }
                Mode.REMOTE -> {
                    listView.adapter = remoteAdapter
                    remoteAdapter.refresh(remoteDir)
                    pathView.text = if (remoteDir.path.isEmpty()) {
                        "包内根目录 /"
                    } else {
                        "包内 / ${remoteDir.path}/"
                    }
                    upButton.isEnabled = remoteDir.path.isNotEmpty()
                }
                Mode.LOCAL -> {
                    val adapter = localAdapter
                    if (adapter != null) {
                        listView.adapter = adapter
                        adapter.refresh(localDir)
                    }
                    pathView.text = if (localDir.path.isEmpty()) {
                        "本地目录 /"
                    } else {
                        "本地 / ${localDir.path}/"
                    }
                    upButton.isEnabled = localDir.path.isNotEmpty()
                }
            }
            infoView.text = infoText()
        }

        diffAdapter = DiffAdapter(
            context = context,
            items = diff,
            isSelected = { path -> path in selected },
            onToggle = { item ->
                if (item.status != DiffStatus.LOCAL_ONLY) {
                    if (item.path in selected) selected.remove(item.path) else selected.add(item.path)
                    render()
                }
            },
        )
        remoteAdapter = TreeAdapter(
            context = context,
            isSelected = { path -> path in selected },
            selectedCount = { node -> filesUnder(node).count { it in selected } },
            statusOf = statusOf,
            showCheck = true,
            onToggle = { node ->
                val files = filesUnder(node)
                if (files.all { it in selected }) {
                    selected.removeAll(files.toSet())
                } else {
                    selected.addAll(files)
                }
            },
            onEnter = { node ->
                // 进目录后立刻重绘，并把列表滚回顶部；不写 render() 就得点「清空」才刷新。
                remoteDir = node
                render()
                listView.setSelection(0)
            },
        )
        if (localTree != null) {
            localAdapter = TreeAdapter(
                context = context,
                isSelected = { false },
                selectedCount = { 0 },
                statusOf = { "" },
                showCheck = false,
                onToggle = {},
                onEnter = { node ->
                    localDir = node
                    render()
                    listView.setSelection(0)
                },
            )
        }

        tabs.visibility = if (hasDiff || hasLocal) View.VISIBLE else View.GONE
        tabDiff.visibility = if (hasDiff) View.VISIBLE else View.GONE
        tabLocal.visibility = if (hasLocal) View.VISIBLE else View.GONE
        tabRemote.visibility = View.VISIBLE
        when (mode) {
            Mode.DIFF -> tabDiff.isChecked = true
            Mode.LOCAL -> tabLocal.isChecked = true
            Mode.REMOTE -> tabRemote.isChecked = true
        }
        tabs.setOnCheckedChangeListener { _, checkedId ->
            mode = when (checkedId) {
                R.id.tabDiff -> Mode.DIFF
                R.id.tabLocal -> Mode.LOCAL
                else -> Mode.REMOTE
            }
            render()
        }

        upButton.setOnClickListener {
            when (mode) {
                Mode.REMOTE -> remoteDir = findDir(tree, remoteDir.path.substringBeforeLast('/', ""))
                Mode.LOCAL -> localDir = findDir(localTree ?: tree, localDir.path.substringBeforeLast('/', ""))
                Mode.DIFF -> return@setOnClickListener
            }
            render()
        }
        selectAllButton.setOnClickListener {
            selected.clear()
            selected.addAll(sizes.keys)
            render()
        }
        clearButton.setOnClickListener {
            selected.clear()
            render()
        }
        placementGroup.setOnCheckedChangeListener { _, _ -> render() }
        renderSummary()
        render()

        // 点确认后先置 confirmed，避免 dismiss 时把成功当取消。
        var confirmed = false
        val dialog = context.buildDialog()
            .setTitle(title)
            .setView(view)
            .setPositiveButton(confirmLabel, null)
            .setNegativeButton("取消", null)
            .create()
        dialog.setOnDismissListener {
            if (!confirmed) onCancel()
        }
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (selected.isEmpty()) {
                toastFrom(context, "先勾选要写入的文件")
                return@setOnClickListener
            }
            val choice = placement()
            val result = SchemeSelection.mapPaths(selected, choice, checkedDirs())
            if (!result.hasConflicts) {
                confirmed = true
                dialog.dismiss()
                onConfirm(result.mapping, choice)
                return@setOnClickListener
            }
            resolveConflicts(context, result) { resolved ->
                confirmed = true
                dialog.dismiss()
                onConfirm(resolved, choice)
            }
        }
    }

    private enum class Mode {
        DIFF,
        LOCAL,
        REMOTE,
    }

    /** B 模式重名：自动改名 / 跳过重名 / 取消。 */
    private fun resolveConflicts(
        context: Context,
        result: PlacementResult,
        onResolved: (Map<String, String>) -> Unit,
    ) {
        val items = arrayOf(
            "自动改名（第二个起加 -2、-3）",
            "跳过重名文件（只写第一个）",
            "取消",
        )
        context.buildDialog()
            .setTitle("有 ${result.conflicts.size} 个重名路径")
            .setMessage(
                result.conflicts.entries.take(8).joinToString("\n") { (target, sources) ->
                    "$target ← ${sources.joinToString(", ")}"
                },
            )
            .setItems(items) { _, which ->
                when (which) {
                    0 -> {
                        val used = HashSet<String>()
                        val renamed = LinkedHashMap<String, String>()
                        result.mapping.forEach { (source, target) ->
                            var candidate = target
                            var index = 2
                            while (!used.add(candidate)) {
                                candidate = renameWithIndex(target, index++)
                            }
                            renamed[source] = candidate
                        }
                        onResolved(renamed)
                    }
                    1 -> onResolved(result.uniqueMapping())
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun renameWithIndex(path: String, index: Int): String {
        val dir = path.substringBeforeLast('/', "")
        val name = path.substringAfterLast('/')
        val dot = name.lastIndexOf('.')
        val renamed = if (dot > 0) {
            name.substring(0, dot) + "-" + index + name.substring(dot)
        } else {
            "$name-$index"
        }
        return if (dir.isEmpty()) renamed else "$dir/$renamed"
    }

    private fun collectFiles(node: SchemeNode, out: MutableMap<String, Long>) {
        if (node.isDir) node.children.forEach { collectFiles(it, out) } else out[node.path] = node.size
    }

    private fun findDir(tree: SchemeNode, path: String): SchemeNode {
        if (path.isEmpty()) return tree
        var cursor = tree
        path.split('/').forEach { segment ->
            cursor = cursor.children.firstOrNull { it.isDir && it.name == segment } ?: return tree
        }
        return cursor
    }

    private fun formatSize(bytes: Long): String = when {
        bytes >= 1L shl 30 -> String.format(Locale.ROOT, "%.1f GB", bytes / 1073741824.0)
        bytes >= 1L shl 20 -> String.format(Locale.ROOT, "%.1f MB", bytes / 1048576.0)
        bytes >= 1024 -> String.format(Locale.ROOT, "%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    private fun toastFrom(context: Context, text: String) {
        android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_SHORT).show()
    }

    /** 对比页的扁平列表：一行一个文件，状态在前、路径与大小在后。 */
    private class DiffAdapter(
        private val context: Context,
        private val items: List<SchemeDiffItem>,
        private val isSelected: (String) -> Boolean,
        private val onToggle: (SchemeDiffItem) -> Unit,
    ) : BaseAdapter() {
        fun refresh() = notifyDataSetChanged()

        override fun getCount(): Int = items.size
        override fun getItem(position: Int): SchemeDiffItem = items[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = convertView
                ?: LayoutInflater.from(context).inflate(R.layout.item_scheme_tree, parent, false)
            val item = items[position]
            val check = row.findViewById<CheckBox>(R.id.treeCheck)
            val name = row.findViewById<TextView>(R.id.treeName)
            val meta = row.findViewById<TextView>(R.id.treeMeta)
            val open = row.findViewById<TextView>(R.id.treeOpen)
            open.visibility = View.GONE
            name.text = item.path
            meta.text = "${item.status.label} · ${formatSize(item.size)}"
            val selectable = item.status != DiffStatus.LOCAL_ONLY
            check.visibility = if (selectable) View.VISIBLE else View.GONE
            check.isChecked = selectable && isSelected(item.path)
            check.setOnClickListener { if (selectable) onToggle(item) }
            row.setOnClickListener { if (selectable) onToggle(item) }
            return row
        }
    }

    /** 目录树列表：目录可进入、可整选；文件可单独勾选。 */
    private class TreeAdapter(
        private val context: Context,
        private val isSelected: (String) -> Boolean,
        private val selectedCount: (SchemeNode) -> Int,
        private val statusOf: (String) -> String,
        private val showCheck: Boolean,
        private val onToggle: (SchemeNode) -> Unit,
        private val onEnter: (SchemeNode) -> Unit,
    ) : BaseAdapter() {
        private val rows = ArrayList<SchemeNode>()

        fun refresh(dir: SchemeNode) {
            rows.clear()
            rows.addAll(dir.children.sortedWith(compareBy({ !it.isDir }, { it.name.lowercase() })))
            notifyDataSetChanged()
        }

        override fun getCount(): Int = rows.size
        override fun getItem(position: Int): SchemeNode = rows[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = convertView
                ?: LayoutInflater.from(context).inflate(R.layout.item_scheme_tree, parent, false)
            val node = rows[position]
            val check = row.findViewById<CheckBox>(R.id.treeCheck)
            val name = row.findViewById<TextView>(R.id.treeName)
            val meta = row.findViewById<TextView>(R.id.treeMeta)
            val open = row.findViewById<TextView>(R.id.treeOpen)

            name.text = if (node.isDir) "${node.name}/" else node.name
            open.visibility = if (node.isDir) View.VISIBLE else View.GONE
            check.visibility = if (showCheck) View.VISIBLE else View.GONE
            val status = statusOf(node.path)
            if (node.isDir) {
                val picked = selectedCount(node)
                val files = node.fileCount
                check.isChecked = files > 0 && picked == files
                meta.text = buildString {
                    append("$files 个文件 · ${formatSize(node.totalBytes)}")
                    if (picked in 1 until files) append(" · 已选 $picked")
                    if (status.isNotEmpty()) append(" · ").append(status)
                }
            } else {
                check.isChecked = isSelected(node.path)
                meta.text = buildString {
                    append(formatSize(node.size))
                    if (status.isNotEmpty()) append(" · ").append(status)
                }
            }

            check.setOnClickListener { if (showCheck) onToggle(node) }
            row.setOnClickListener {
                if (node.isDir) {
                    onEnter(node)
                } else if (showCheck) {
                    onToggle(node)
                }
            }
            return row
        }
    }
}
