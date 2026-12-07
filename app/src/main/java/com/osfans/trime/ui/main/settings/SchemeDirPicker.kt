/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main.settings

import android.content.Context
import android.os.Build
import android.os.Environment
import android.view.LayoutInflater
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import com.osfans.trime.R
import com.osfans.trime.data.base.DataManager
import com.osfans.trime.ui.common.buildDialog
import com.osfans.trime.util.toast
import java.io.File

/**
 * 方案工具的目录选择器。
 *
 * 两个根：App 自己的「方案目录」（`userDataBaseDir`，能被方案包管理发现）
 * 与「其它目录」（外部存储根，需要「所有文件访问权限」）。
 */
object SchemeDirPicker {
    fun show(
        context: Context,
        onPick: (File) -> Unit,
        startDir: File? = null,
        title: String = "选择目录",
    ) {
        val schemeRoot = DataManager.userDataBaseDir
        val anyRoot = Environment.getExternalStorageDirectory()
        var current = startDir?.takeIf { it.isDirectory } ?: schemeRoot

        val view = LayoutInflater.from(context).inflate(R.layout.dialog_scheme_dir, null)
        val pathView = view.findViewById<TextView>(R.id.dirPath)
        val listView = view.findViewById<ListView>(R.id.dirList)
        val adapter = ArrayAdapter<String>(context, android.R.layout.simple_list_item_1)
        listView.adapter = adapter

        fun childDirs(dir: File): List<File> = dir.listFiles()
            .orEmpty()
            .filter { it.isDirectory && !it.name.startsWith(".") && it.canRead() }
            .sortedBy { it.name.lowercase() }

        fun render() {
            pathView.text = current.absolutePath
            adapter.clear()
            adapter.addAll(childDirs(current).map { it.name })
            adapter.notifyDataSetChanged()
        }

        listView.setOnItemClickListener { _, _, position, _ ->
            val dirs = childDirs(current)
            if (position in dirs.indices) {
                current = dirs[position]
                render()
            }
        }

        view.findViewById<Button>(R.id.rootSchemeBtn).setOnClickListener {
            current = schemeRoot
            render()
        }
        view.findViewById<Button>(R.id.rootAnyBtn).setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
                context.toast("需要「所有文件访问权限」才能浏览其它目录")
                return@setOnClickListener
            }
            current = anyRoot
            render()
        }
        view.findViewById<Button>(R.id.upBtn).setOnClickListener {
            val parent = current.parentFile
            if (parent != null && parent.canRead()) {
                current = parent
                render()
            }
        }
        view.findViewById<Button>(R.id.newBtn).setOnClickListener {
            promptNewFolder(context, current) { created ->
                current = created
                render()
            }
        }

        render()
        context.buildDialog()
            .setTitle(title)
            .setView(view)
            .setPositiveButton("用这个目录") { _, _ -> onPick(current) }
            .setNegativeButton("取消", null)
            .show()
    }

    /** 直接在「方案目录」根下新建一个包目录（方案工具的主入口之一）。 */
    fun promptNewPackageDir(
        context: Context,
        onCreated: (File) -> Unit,
    ) {
        val root = DataManager.userDataBaseDir
        promptNewFolder(context, root) { created -> onCreated(created) }
    }

    private fun promptNewFolder(
        context: Context,
        parent: File,
        onCreated: (File) -> Unit,
    ) {
        val input = EditText(context).apply {
            hint = "新目录名，例如 rime-frost"
            setSingleLine()
            setTextColor(context.getColor(com.osfans.trime.R.color.text))
        }
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 0)
            addView(input)
        }
        context.buildDialog()
            .setTitle("在 ${parent.name} 下新建目录")
            .setView(container)
            .setPositiveButton("创建") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isEmpty() || name.contains('/') || name.contains('\\') || name.contains(':')) {
                    context.toast("目录名不合法")
                    return@setPositiveButton
                }
                val dir = File(parent, name)
                if (dir.exists()) {
                    context.toast("目录已存在")
                } else if (dir.mkdirs()) {
                    onCreated(dir)
                } else {
                    context.toast("无法创建目录")
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }
}
