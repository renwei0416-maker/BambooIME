/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main.settings

import android.content.Intent
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.osfans.trime.data.base.DataManager
import com.osfans.trime.data.storage.UserDataMigration
import com.osfans.trime.ui.common.buildDialog
import com.osfans.trime.ui.texteditor.FileBrowserActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.system.exitProcess

/**
 * 「数据迁移」的共用逻辑：当前目录、目标目录、带进度执行与重启提示。
 *
 * 只有两档目录（已与用户确认）：App 私有的 `filesDir/BambooIME`，或公开的
 * `Documents/BambooIME`。迁移时整个数据文件夹一起搬走，另一侧删除；完成后必须重启进程，
 * 输入法在系统下次聚焦时会自动重建。
 */
object UserDataDirUi {
    fun isInternalMode(): Boolean = DataManager.isInternalMode

    fun modeLabel(): String = if (DataManager.isInternalMode) "程序内部目录" else "外部存储目录"

    fun currentPath(): String = DataManager.userDataBaseDir.absolutePath

    fun summary(): String = "${modeLabel()} · ${currentPath()}"

    fun internalTarget(): File = DataManager.internalDataDir

    fun externalTarget(): File = DataManager.externalTargetDir

    /** 同一目录的 canonical 比较：`/data/data/…` 与 `/data/user/0/…` 视为同一路径。 */
    fun samePath(a: File, b: File): Boolean =
        runCatching { a.canonicalPath }.getOrDefault(a.absolutePath) ==
            runCatching { b.canonicalPath }.getOrDefault(b.absolutePath)

    /** 迁移到 [target]：先确认，再带进度执行，最后提示重启。 */
    fun startMigration(
        fragment: Fragment,
        target: File,
        onChanged: () -> Unit = {},
    ) {
        val ctx = fragment.requireContext()
        val source = DataManager.userDataBaseDir
        if (samePath(source, target)) {
            ctx.buildDialog(null)
                .setTitle("无需迁移")
                .setMessage("当前已经在「${modeLabel()}」下。")
                .setPositiveButton("知道了", null)
                .show()
            return
        }
        // 统计文件与字节数要走 IO：用户目录可能上万个文件，不能压在主线程上。
        val checking = ctx.buildDialog(null)
            .setTitle("迁移数据目录")
            .setMessage("正在统计文件…")
            .setCancelable(false)
            .create()
        checking.show()
        fragment.lifecycleScope.launch {
            val plan = withContext(Dispatchers.IO) { UserDataMigration.plan(source, target) }
            runCatching { if (checking.isShowing) checking.dismiss() }
            if (!fragment.isAdded) return@launch
            if (!plan.ok) {
                ctx.buildDialog(null)
                    .setTitle("无法迁移")
                    .setMessage(plan.error ?: "目标不可用")
                    .setPositiveButton("知道了", null)
                    .show()
                return@launch
            }
            val targetLabel = if (samePath(target, DataManager.internalDataDir)) {
                "程序内部目录"
            } else {
                "外部存储目录"
            }
            val message = buildString {
                appendLine("当前位置：${modeLabel()}")
                appendLine(currentPath())
                appendLine()
                appendLine("迁移到：$targetLabel")
                appendLine(plan.target.absolutePath)
                appendLine()
                appendLine("共 ${plan.files} 个文件，${UserDataMigration.formatBytes(plan.bytes)}")
                appendLine()
                append("迁移期间键盘不可用；成功后原位置会被删除，并需要重启 App 才能生效。")
            }
            ctx.buildDialog(null)
                .setTitle("迁移数据目录")
                .setMessage(message)
                .setPositiveButton("开始迁移") { _, _ ->
                    runMigration(fragment, plan, onChanged)
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    private fun runMigration(
        fragment: Fragment,
        plan: UserDataMigration.Plan,
        onChanged: () -> Unit,
    ) {
        val ctx = fragment.requireContext()
        val appContext = ctx.applicationContext
        val progress = ctx.buildDialog(null)
            .setTitle("正在迁移数据…")
            .setMessage("准备中…")
            .setCancelable(false)
            .create()
        progress.show()
        fragment.lifecycleScope.launch {
            var lastProgressAt = 0L
            val result = withContext(Dispatchers.IO) {
                UserDataMigration.execute(appContext, plan) { copied, total ->
                    val now = System.currentTimeMillis()
                    if (now - lastProgressAt >= 200L || copied >= total) {
                        lastProgressAt = now
                        fragment.activity?.runOnUiThread {
                            progress.setMessage(
                                "${UserDataMigration.formatBytes(copied)} / ${UserDataMigration.formatBytes(total)}",
                            )
                        }
                    }
                }
            }
            runCatching { if (progress.isShowing) progress.dismiss() }
            onChanged()
            val activity = fragment.activity ?: return@launch
            activity.runOnUiThread {
                result.onSuccess {
                    ctx.buildDialog(null)
                        .setTitle("迁移完成")
                        .setMessage(
                            "数据目录已切换到：\n${plan.target.absolutePath}\n\n" +
                                "需要重启 App 才能让键盘和设置页使用新位置。重启期间键盘会短暂不可用，系统会在下次输入时自动恢复。",
                        )
                        .setPositiveButton("立即重启") { _, _ -> restartApp(fragment) }
                        .setNegativeButton("稍后", null)
                        .show()
                }.onFailure { error ->
                    ctx.buildDialog(null)
                        .setTitle("迁移失败")
                        .setMessage(error.message ?: "未知错误；当前目录与数据未改动。")
                        .setPositiveButton("知道了", null)
                        .show()
                }
            }
        }
    }

    fun openBrowser(
        fragment: Fragment,
        root: File = DataManager.userDataBaseDir,
    ) {
        fragment.startActivity(
            Intent(fragment.requireContext(), FileBrowserActivity::class.java)
                .putExtra(FileBrowserActivity.EXTRA_ROOT_PATH, root.absolutePath),
        )
    }

    /** 迁移记录：由 [UserDataMigration] 落盘，一行一次。 */
    fun lastMoveRecord(context: android.content.Context): String? {
        val file = File(context.filesDir, UserDataMigration.HISTORY_NAME)
        if (!file.isFile) return null
        return runCatching { file.readLines().lastOrNull { it.isNotBlank() } }.getOrNull()
    }

    /**
     * 重启 App：先起新的任务栈，再结束当前进程。
     *
     * 只结束进程不重启的话，键盘要等用户下次聚焦输入框才会重建，而且设置页会停在半死状态；
     * 所以先显式拉起启动 Activity，再 kill 自己。
     */
    private fun restartApp(fragment: Fragment) {
        val ctx = fragment.requireContext().applicationContext
        val intent = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        if (intent != null) {
            runCatching { ctx.startActivity(intent) }
        }
        fragment.requireActivity().finishAffinity()
        android.os.Process.killProcess(android.os.Process.myPid())
        exitProcess(0)
    }
}
