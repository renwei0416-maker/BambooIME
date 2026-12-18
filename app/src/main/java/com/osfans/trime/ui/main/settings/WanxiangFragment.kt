/*
 * SPDX-FileCopyrightText: 2025 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main.settings

import android.app.AlertDialog
import android.content.ClipData
import android.content.Context
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceScreen
import androidx.preference.PreferenceViewHolder
import com.osfans.trime.R
import com.osfans.trime.actions.wanxiang.WanxiangCustom
import com.osfans.trime.actions.wanxiang.WanxiangPrefs
import com.osfans.trime.actions.wanxiang.WanxiangSchemaDefaults
import com.osfans.trime.actions.wanxiang.WanxiangSchemaSettings
import com.osfans.trime.daemon.RimeDaemon
import com.osfans.trime.ime.pinyinselector.PinyinSelector
import com.osfans.trime.data.packaging.SchemaPackageManager
import com.osfans.trime.data.packaging.SchemaPackStore
import com.osfans.trime.ui.common.BambooClick
import com.osfans.trime.ui.common.BambooCategoryPreference
import com.osfans.trime.ui.common.PaddingPreferenceFragment
import com.osfans.trime.ui.common.RESTORE_BUTTON_TAG
import com.osfans.trime.ui.common.addDelegateRestoreAll
import com.osfans.trime.ui.common.rebuildPreferencesKeepingScroll
import com.osfans.trime.util.addPreference
import com.osfans.trime.util.isStorageAvailable
import com.osfans.trime.util.requestExternalStoragePermission
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 「万象拼音」设置页。
 *
 * 设置按当前生效的方案分三套：Base 主方案 `wanxiang`（26/18/14/9 键）、
 * 官方 Base 九键 `wanxiang_t9`、Pro `wanxiang_pro`（26/18/14/9 键）。
 * 写入位置由「包目录 + 方案 id」共同决定：
 *  - `wanxiang-base/wanxiang.custom.yaml`
 *  - `wanxiang-base/wanxiang_t9.custom.yaml`
 *  - `wanxiang-pro/wanxiang_pro.custom.yaml`
 *
 * 所有设置项的默认值都取自官方方案；值等于默认值时不写进 custom（见 [WanxiangSchemaDefaults]）。
 */
class WanxiangFragment : PaddingPreferenceFragment() {

    private val rime = RimeDaemon.createSession(javaClass.name)

    /** 当前挂着的单选/多选/输入对话框；页面销毁时要主动关掉，否则它的回调会在 detach 之后触发。 */
    private var activeDialog: AlertDialog? = null

    /** 「进阶设置」是否展开；翻页/重建时尽量保持。 */
    private var advancedExpanded = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        advancedExpanded = savedInstanceState?.getBoolean(KEY_ADVANCED, false) ?: false
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_ADVANCED, advancedExpanded)
    }

    override fun onCreatePreferences(
        savedInstanceState: Bundle?,
        rootKey: String?,
    ) {
        // Rime 没起来（比如没给「所有文件访问权限」）时 WanxiangPrefs 还是未初始化状态，
        // 这里兜底初始化一次，避免整页直接抛 "WanxiangPrefs.init() 未调用"。
        WanxiangPrefs.init(requireContext())
        rebuildPreferencesKeepingScroll { buildScreen() }
    }

    override fun onDestroyView() {
        dismissActiveDialog()
        super.onDestroyView()
    }

    override fun onDestroy() {
        RimeDaemon.destroySession(javaClass.name)
        super.onDestroy()
    }

    private fun dismissActiveDialog() {
        runCatching { activeDialog?.dismiss() }
        activeDialog = null
    }

    private fun buildScreen() {
        val ctx = context ?: return
        val scope = WanxiangCustom.currentScope()
        val schemaId = WanxiangCustom.currentSchemaForWrite()
        val editable = schemaId != null && WanxiangCustom.scopeEditable()
        val settings = schemaId?.let { WanxiangPrefs.settingsFor(it) }
            ?: WanxiangSchemaDefaults.defaults(WanxiangCustom.SCHEMA_BASE_26)
        val defaults = schemaId?.let { WanxiangSchemaDefaults.defaults(it) }
            ?: WanxiangSchemaDefaults.defaults(WanxiangCustom.SCHEMA_BASE_26)
        val schemaForDefaults = schemaId ?: WanxiangCustom.SCHEMA_BASE_26
        val supportsFuzzy = WanxiangSchemaDefaults.supportsFuzzy(schemaForDefaults)
        val supportsQuickSymbols = WanxiangSchemaDefaults.supportsQuickSymbols(schemaForDefaults)
        val supportsPartialCommit = WanxiangSchemaDefaults.supportsPartialCommit(schemaForDefaults)
        val target = WanxiangCustom.scopeTarget()
        val lockedSummary = scopeBlockedReason(scope)
        preferenceScreen =
            preferenceManager.createPreferenceScreen(ctx).apply {
                if (!ctx.isStorageAvailable()) {
                    addRow(
                        title = "还没给「所有文件访问权限」",
                        summary = "输入法和万象拼音都要读写 Documents/BambooIME。" +
                            "点这里去授权，授完再回到这一页。",
                    ) { ctx.requestExternalStoragePermission() }
                }
                addRow(
                    title = when (scope) {
                        WanxiangCustom.Scope.BASE_26,
                        WanxiangCustom.Scope.BASE_9,
                        WanxiangCustom.Scope.PRO_26,
                        -> "当前生效：${scopeLabel(scope)}"
                        WanxiangCustom.Scope.FOREIGN -> "当前生效：不是内置方案"
                        WanxiangCustom.Scope.NONE -> "还没配置"
                    },
                    summary = when (scope) {
                        WanxiangCustom.Scope.BASE_26,
                        WanxiangCustom.Scope.BASE_9,
                        WanxiangCustom.Scope.PRO_26,
                        -> buildString {
                            append(layoutLabel()).append(" · ").append(encodeLabel())
                            if (target != null && schemaId != null) {
                                append(" · 改的是 ")
                                append(target).append('/').append(WanxiangCustom.customFileName(schemaId))
                            }
                        }
                        else -> lockedSummary
                    },
                )
                addBambooCategory("方案设置", "改完点「应用并部署」生效") {
                    addAccentRow(
                        title = "输入方案配置向导",
                        summary = "键盘 → 编码 → 方案，选完自动应用",
                    ) {
                        runCatching {
                            findNavController().navigate(
                                com.osfans.trime.ui.main.NavigationRoute.WanxiangSetup,
                            )
                        }.onFailure { toast("打不开向导：${it.message}") }
                    }

                    addRow(
                        title = "方案包与下载",
                        summary = downloadSummary(),
                    ) {
                        runCatching {
                            findNavController().navigate(
                                com.osfans.trime.ui.main.NavigationRoute.WanxiangDownload,
                            )
                        }.onFailure { toast("打不开下载页：${it.message}") }
                    }

                    settingRow(
                        title = "候选个数",
                        summary = if (!editable) {
                            lockedSummary
                        } else {
                            "${settings.pageSize} 个（官方默认 ${defaults.pageSize}）"
                        },
                        enabled = editable,
                        restore = if (editable) {
                            {
                                editSchemaSettings {
                                    it.copy(pageSize = WanxiangSchemaDefaults.PAGE_SIZE)
                                }
                            }
                        } else {
                            null
                        },
                    ) {
                        pickInt(
                            "候选个数",
                            (3..6).map { it to "$it 个" },
                            settings.pageSize,
                        ) { value ->
                            editSchemaSettings { it.copy(pageSize = value) }
                        }
                    }

                    settingRow(
                        title = "自动调频",
                        summary = if (!editable) {
                            lockedSummary
                        } else {
                            val onOff = if (settings.autoFrequency) "开启" else "关闭"
                            val def = if (defaults.autoFrequency) "开启" else "关闭"
                            "$onOff（官方默认$def）"
                        },
                        enabled = editable,
                        restore = if (editable) {
                            {
                                editSchemaSettings {
                                    it.copy(autoFrequency = defaults.autoFrequency)
                                }
                            }
                        } else {
                            null
                        },
                    ) {
                        pickBool("自动调频", settings.autoFrequency) { value ->
                            editSchemaSettings { it.copy(autoFrequency = value) }
                        }
                    }

                    settingRow(
                        title = "上下文联想",
                        summary = if (!editable) {
                            lockedSummary
                        } else {
                            val onOff = if (settings.contextualSuggestions) "开启" else "关闭"
                            val def = if (defaults.contextualSuggestions) "开启" else "关闭"
                            "$onOff（官方默认$def）"
                        },
                        enabled = editable,
                        restore = if (editable) {
                            {
                                editSchemaSettings {
                                    it.copy(contextualSuggestions = defaults.contextualSuggestions)
                                }
                            }
                        } else {
                            null
                        },
                    ) {
                        pickBool("上下文联想", settings.contextualSuggestions) { value ->
                            editSchemaSettings { it.copy(contextualSuggestions = value) }
                        }
                    }

                    if (supportsFuzzy) {
                        settingRow(
                            title = "模糊音",
                            summary = if (!editable) {
                                lockedSummary
                            } else if (settings.fuzzy.isEmpty()) {
                                "全部关闭（官方默认）"
                            } else {
                                WanxiangPrefs.FUZZY_KEYS
                                    .filter { settings.fuzzy.contains(it) }
                                    .joinToString("、") { WanxiangPrefs.FUZZY_LABELS[it] ?: it }
                            },
                            enabled = editable,
                            restore = if (editable) {
                                {
                                    editSchemaSettings { it.copy(fuzzy = emptySet()) }
                                }
                            } else {
                                null
                            },
                        ) {
                            pickFuzzy()
                        }
                    }

                    addRow(
                        title = "进阶设置 ${if (advancedExpanded) "▾" else "▸"}",
                        summary = when {
                            !editable -> lockedSummary
                            advancedExpanded -> "点击收起"
                            else -> "点击展开（提示键、反查键" +
                                (if (supportsQuickSymbols) "、快速符号" else "") +
                                (if (supportsPartialCommit) "、以词定字" else "") + "）"
                        },
                    ) {
                        if (editable) {
                            advancedExpanded = !advancedExpanded
                            refresh()
                        }
                    }

                    if (advancedExpanded) {
                        settingRow(
                            title = "提示触发键",
                            summary = if (!editable) {
                                lockedSummary
                            } else {
                                keySummary(
                                    WanxiangSchemaDefaults.tipsSymbol(settings.tipsKey),
                                    WanxiangSchemaDefaults.tipsSymbol(defaults.tipsKey),
                                )
                            },
                            enabled = editable,
                            restore = if (editable) {
                                {
                                    editSchemaSettings {
                                        it.copy(tipsKey = WanxiangSchemaDefaults.TIPS_KEY)
                                    }
                                }
                            } else {
                                null
                            },
                        ) {
                            promptText(
                                "提示触发键",
                                WanxiangSchemaDefaults.tipsSymbol(settings.tipsKey),
                                "输入单个符号，如 ,",
                                validate = { symbol ->
                                    when {
                                        symbol.length != 1 || symbol[0].isWhitespace() ->
                                            "请输入单个符号"
                                        WanxiangSchemaDefaults.tipsKeyName(symbol) == null ->
                                            "暂不支持这个符号，可用英文标点，如 , . ; : / \\ ` [ ]"
                                        else -> null
                                    }
                                },
                            ) { symbol ->
                                WanxiangSchemaDefaults.tipsKeyName(symbol)?.let { name ->
                                    editSchemaSettings { it.copy(tipsKey = name) }
                                }
                            }
                        }

                        settingRow(
                            title = "反查引导键",
                            summary = if (!editable) {
                                lockedSummary
                            } else {
                                keySummary(settings.reverseKey, defaults.reverseKey)
                            },
                            enabled = editable,
                            restore = if (editable) {
                                {
                                    editSchemaSettings {
                                        it.copy(reverseKey = WanxiangSchemaDefaults.REVERSE_KEY)
                                    }
                                }
                            } else {
                                null
                            },
                        ) {
                            promptText(
                                "反查引导键",
                                settings.reverseKey,
                                "引导反查的键，如 ` 或 /",
                            ) { value ->
                                editSchemaSettings { it.copy(reverseKey = value) }
                            }
                        }

                        if (supportsQuickSymbols) {
                            settingRow(
                                title = "快速符号触发符",
                                summary = if (!editable) {
                                    lockedSummary
                                } else {
                                    keySummary(
                                        WanxiangSchemaDefaults.quickSymbolTriggerSymbol(
                                            settings.quickSymbolTrigger,
                                        ),
                                        WanxiangSchemaDefaults.quickSymbolTriggerSymbol(
                                            defaults.quickSymbolTrigger,
                                        ),
                                    )
                                },
                                enabled = editable,
                                restore = if (editable) {
                                    {
                                        editSchemaSettings {
                                            it.copy(
                                                quickSymbolTrigger = defaults.quickSymbolTrigger,
                                            )
                                        }
                                    }
                                } else {
                                    null
                                },
                            ) {
                                promptText(
                                    "快速符号触发符",
                                    WanxiangSchemaDefaults.quickSymbolTriggerSymbol(
                                        settings.quickSymbolTrigger,
                                    ),
                                    "输入单个符号，如 /",
                                    validate = { symbol ->
                                        if (symbol.length == 1 && !symbol[0].isWhitespace()) {
                                            null
                                        } else {
                                            "请输入单个符号"
                                        }
                                    },
                                ) { symbol ->
                                    editSchemaSettings {
                                        it.copy(
                                            quickSymbolTrigger =
                                                WanxiangSchemaDefaults.quickSymbolTriggerRegex(
                                                    symbol,
                                                ),
                                        )
                                    }
                                }
                            }

                            val customQuickSymbols = WanxiangSchemaDefaults.QUICK_SYMBOL_LETTERS.count { letter ->
                                val current = settings.quickSymbols[letter]
                                    ?: WanxiangSchemaDefaults.QUICK_SYMBOLS.getValue(letter)
                                current != WanxiangSchemaDefaults.QUICK_SYMBOLS.getValue(letter)
                            }
                            settingRow(
                                title = "快速符号映射",
                                summary = if (!editable) {
                                    lockedSummary
                                } else if (customQuickSymbols == 0) {
                                    "官方默认 26 项"
                                } else {
                                    "已自定义 $customQuickSymbols 项（共 26 项）"
                                },
                                enabled = editable,
                                restore = if (editable) {
                                    {
                                        editSchemaSettings {
                                            it.copy(quickSymbols = WanxiangSchemaDefaults.QUICK_SYMBOLS)
                                        }
                                    }
                                } else {
                                    null
                                },
                            ) {
                                editQuickSymbols()
                            }
                        }

                        if (supportsPartialCommit) {
                            settingRow(
                                title = "以词定字",
                                summary = if (!editable) {
                                    lockedSummary
                                } else {
                                    val onOff = if (settings.partialCommitEnabled) "开启" else "关闭"
                                    val def = if (defaults.partialCommitEnabled) "开启" else "关闭"
                                    "$onOff（官方默认$def）"
                                },
                                enabled = editable,
                                restore = if (editable) {
                                    {
                                        editSchemaSettings {
                                            it.copy(
                                                partialCommitEnabled = defaults.partialCommitEnabled,
                                            )
                                        }
                                    }
                                } else {
                                    null
                                },
                            ) {
                                pickBool("以词定字", settings.partialCommitEnabled) { value ->
                                    editSchemaSettings { it.copy(partialCommitEnabled = value) }
                                }
                            }

                            settingRow(
                                title = "以词定字起始键",
                                summary = if (!editable) {
                                    lockedSummary
                                } else {
                                    keySummary(settings.firstKey, defaults.firstKey)
                                },
                                enabled = editable,
                                restore = if (editable) {
                                    {
                                        editSchemaSettings {
                                            it.copy(firstKey = WanxiangSchemaDefaults.FIRST_KEY)
                                        }
                                    }
                                } else {
                                    null
                                },
                            ) {
                                promptText(
                                    "以词定字起始键",
                                    settings.firstKey,
                                    "截取候选词开头的按键，如 [",
                                ) { value ->
                                    editSchemaSettings { it.copy(firstKey = value) }
                                }
                            }

                            settingRow(
                                title = "以词定字结束键",
                                summary = if (!editable) {
                                    lockedSummary
                                } else {
                                    keySummary(settings.lastKey, defaults.lastKey)
                                },
                                enabled = editable,
                                restore = if (editable) {
                                    {
                                        editSchemaSettings {
                                            it.copy(lastKey = WanxiangSchemaDefaults.LAST_KEY)
                                        }
                                    }
                                } else {
                                    null
                                },
                            ) {
                                promptText(
                                    "以词定字结束键",
                                    settings.lastKey,
                                    "截取候选词末尾的按键，如 ]",
                                ) { value ->
                                    editSchemaSettings { it.copy(lastKey = value) }
                                }
                            }
                        }
                    }

                    accentSettingRow(
                        title = "应用并部署",
                        summary = if (schemaId != null && WanxiangPrefs.hasPendingChanges(schemaId)) {
                            "有未应用的改动 —— 点这里写盘并重新部署（约 1–4 分钟）"
                        } else {
                            "当前配置已应用"
                        },
                    ) {
                        applyAndDeploy()
                    }

                    settingRow(
                        title = "恢复官方默认",
                        summary = "只把当前方案这页的设置恢复成官方默认，然后应用；" +
                            "编码方式、键盘形态、辅助码不动（那些在「输入方案配置向导」里）",
                    ) {
                        confirmRestoreDefaults()
                    }
                }

                addBambooCategory("布局切换/编码显示", "只影响万象 Base/Pro 的布局自动切换与编码区显示") {
                    addRow(
                        title = "自动布局切换",
                        summary = if (WanxiangPrefs.autoLayoutSync) {
                            "开启：切到 26/18/14/9 键时自动改写转写并部署；同布局互切不部署"
                        } else {
                            "关闭（默认）：不自动改写转写，也不自动部署"
                        },
                        restore = {
                            WanxiangPrefs.autoLayoutSync = false
                            refresh()
                        },
                    ) {
                        pickBool("自动布局切换", WanxiangPrefs.autoLayoutSync) { value ->
                            WanxiangPrefs.autoLayoutSync = value
                            refresh()
                        }
                    }

                    addRow(
                        title = "编码显示",
                        summary = "万象 Base/Pro 双拼下，T9/18键/14键的布局键盘上的编码显示：${codeDisplayLabel()}",
                        restore = {
                            WanxiangPrefs.codeDisplay = WanxiangPrefs.CODE_DISPLAY_ORIGINAL
                            refresh()
                            syncSidebarRuntimeOption()
                        },
                    ) {
                        pickInt(
                            "编码显示",
                            WanxiangPrefs.CODE_DISPLAY_LABELS.mapIndexed { index, label -> index to label },
                            WanxiangPrefs.CODE_DISPLAYS.indexOf(WanxiangPrefs.codeDisplay).coerceAtLeast(0),
                        ) { index ->
                            WanxiangPrefs.codeDisplay =
                                WanxiangPrefs.CODE_DISPLAYS.getOrElse(index) { WanxiangPrefs.CODE_DISPLAY_ORIGINAL }
                            refresh()
                            syncSidebarRuntimeOption()
                        }
                    }
                }

                addBambooCategory("说明", "装之前先知道这几件事") {
                    addRow(
                        title = "体积与耗时",
                        summary = "包内 67.3 MB；部署后 `build/` 约 70–90 MB；首次部署 1–2 分钟。" +
                            "九键（T9）需要更大的 word 表，首次会再久一点。",
                    )

                    addRow(
                        title = "都带了什么",
                        summary = "官方 Base：26 键（全拼或任意双拼）、九键、英文、混输、反查、自定义短语；" +
                            "26/18/14/9 键都按你选的编码生成转写。要辅助码请装 Pro 变体。",
                    )

                    addRow(
                        title = "许可与署名",
                        summary = "词库与配置来自 amzxyz/rime-wanxiang（CC-BY-4.0）。" +
                            "九键按当前编码生成转写，未改动词库；官方 `wanxiang_t9` 方案仍保留。",
                    ) {
                        runCatching {
                            startActivity(
                                Intent(
                                    Intent.ACTION_VIEW,
                                    android.net.Uri.parse("https://github.com/amzxyz/rime-wanxiang"),
                                ),
                            )
                        }
                    }
                }

                addDelegateRestoreAll {
                    WanxiangCustom.currentSchemaForWrite()?.let { WanxiangPrefs.resetSettings(it) }
                    refresh()
                }
            }
    }

    // ---------------------------------------------------------------- 动作

    private fun enable() {
        val context = requireContext()
        lifecycleScope.launch {
            val ready = withContext(Dispatchers.IO) { SchemaPackStore.ensureBaseCopied(context) }
            if (!ready) {
                toast("释放失败：检查 Documents 目录是否可写")
                return@launch
            }
            val target = WanxiangCustom.currentPackage()
            if (target == null) {
                goWizard()
                return@launch
            }
            val wrote = withContext(Dispatchers.IO) { WanxiangCustom.writeAll(target) }
            if (!wrote) {
                toast("写入配置失败：检查 Documents 目录是否可写")
                return@launch
            }
            toast("正在部署，请稍候…")
            deployToOurPackage()
            rebuildPreferencesKeepingScroll { buildScreen() }
        }
    }

    private fun confirmDelete() {
        val ourId = WanxiangCustom.activePackage()
        AlertDialog.Builder(requireContext())
            .setTitle("删除已释放的文件")
            .setMessage(
                "只会删除 `$ourId` 这个目录（${SchemaPackStore.sizeText(ourId)}）。\n\n" +
                    "如果当前正在使用它，删掉后键盘会没有可用方案，请先切到别的包。",
            )
            .setNegativeButton("取消", null)
            .setPositiveButton("删除") { _, _ ->
                val ok = SchemaPackStore.deleteFiles(ourId)
                toast(if (ok) "已删除" else "删除失败，可能正在被占用")
                rebuildPreferencesKeepingScroll { buildScreen() }
            }
            .show()
    }

    private fun showDirDialog() {
        val dir: File = SchemaPackStore.dir(WanxiangCustom.activePackage())
        if (!dir.exists()) dir.mkdirs()
        AlertDialog.Builder(requireContext())
            .setTitle("方案包目录")
            .setMessage(dir.absolutePath)
            .setNeutralButton("复制路径") { _, _ ->
                runCatching {
                    val manager = requireContext().getSystemService(ClipboardManager::class.java)
                    manager?.setPrimaryClip(ClipData.newPlainText("path", dir.absolutePath))
                }
                toast("路径已复制")
            }
            .setNegativeButton("取消", null)
            .setPositiveButton("打开文件夹") { _, _ ->
                runCatching {
                    val uri =
                        FileProvider.getUriForFile(
                            requireContext(),
                            requireContext().packageName + ".fileprovider",
                            dir,
                        )
                    startActivity(
                        Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(uri, "resource/folder")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        },
                    )
                }.onFailure { toast("打不开文件夹：${it.message}") }
            }
            .show()
    }

    // ---------------------------------------------------------------- 方案设置

    /**
     * 能不能改：两个包一个都没装才拦人。
     *
     * 这里不判断「当前活动包」—— 落盘目标是 `WanxiangCustom.scopeTarget()`，
     * 由当前作用于的方案决定；「应用并部署」时再按目标解包 / 切包。
     */
    private fun ensureWritable(): Boolean {
        val anyInstalled = SchemaPackStore.isInstalled(SchemaPackStore.BASE_ID) ||
            SchemaPackStore.isInstalled(SchemaPackStore.PRO_ID)
        if (!anyInstalled) {
            goWizard()
            return false
        }
        return true
    }

    /** 没配好就引导去向导；这里绝不解包、不切包。 */
    private fun goWizard() {
        dismissActiveDialog()
        val dialog =
            AlertDialog.Builder(requireContext())
                .setTitle("先配好万象拼音")
                .setMessage("这些设置要先走向导配一次，配好之后回来就能改。")
                .setNegativeButton("取消", null)
                .setPositiveButton("去输入方案配置向导") { _, _ ->
                    runCatching {
                        findNavController().navigate(
                            com.osfans.trime.ui.main.NavigationRoute.WanxiangSetup,
                        )
                    }.onFailure { toast("打不开向导：${it.message}") }
                }
                .create()
        dialog.setOnDismissListener { if (activeDialog === dialog) activeDialog = null }
        activeDialog = dialog
        dialog.show()
    }

    /**
     * 「方案设置」里的行统一走这里：先过守卫，再执行。
     *
     * 必须写成 PreferenceGroup 的扩展函数：buildScreen() 是在
     * createPreferenceScreen(...).apply { ... } 里跑的，此时 preferenceScreen 还没赋值，
     * 用 preferenceScreen.addRow() 会拿到 null 直接崩（踩过）。
     */
    private fun PreferenceGroup.settingRow(
        title: String,
        summary: String,
        enabled: Boolean = true,
        restore: (() -> Unit)? = null,
        onClick: () -> Unit,
    ) {
        addRow(
            title = title,
            summary = summary,
            restore = if (enabled) restore else null,
        ) {
            if (enabled && ensureWritable()) onClick()
        }.apply { isEnabled = enabled }
    }

    private fun editSchemaSettings(transform: (WanxiangSchemaSettings) -> WanxiangSchemaSettings) {
        val schemaId = WanxiangCustom.currentSchemaForWrite() ?: return
        WanxiangPrefs.updateSettings(schemaId, transform)
        refresh()
    }

    private fun keySummary(
        value: String,
        default: String,
    ): String = "当前「$value」（官方默认「$default」）"

    private fun scopeLabel(scope: WanxiangCustom.Scope): String = when (scope) {
        WanxiangCustom.Scope.BASE_26 -> "万象 Base（主方案）"
        WanxiangCustom.Scope.BASE_9 -> "万象 Base（官方九键）"
        WanxiangCustom.Scope.PRO_26 -> "万象 Pro"
        else -> "—"
    }

    private fun scopeBlockedReason(scope: WanxiangCustom.Scope): String = when (scope) {
        WanxiangCustom.Scope.BASE_9 -> "九键方案不支持模糊音、快速符号或以词定字"
        WanxiangCustom.Scope.FOREIGN ->
            "您使用的不是内置的 Base 方案以及万象 Pro 方案。不对您自己的方案提供修改。"
        WanxiangCustom.Scope.NONE -> "请先在「输入方案配置向导」里配置你的输入方案"
        else -> "当前方案不支持"
    }

    private fun downloadSummary(): String {
        val pkg = WanxiangCustom.activePackage()
        val v = SchemaPackStore.variantOf(pkg)
        val title = com.osfans.trime.actions.wanxiang.WanxiangVariants.installedNote(v)
        return when {
            !SchemaPackStore.isInstalled(pkg) -> "下载辅助码词库、语法模型"
            SchemaPackStore.isOutdated(pkg) -> "当前：$title · 有新版本可更新"
            else -> "当前：$title"
        }
    }

    private fun encodeLabel(): String =
        if (WanxiangPrefs.encode == WanxiangPrefs.ENCODE_QUANPIN) {
            "全拼"
        } else {
            "双拼 · ${WanxiangPrefs.scheme}"
        }

    private fun codeDisplayLabel(): String =
        WanxiangPrefs.CODE_DISPLAY_LABELS[
            WanxiangPrefs.CODE_DISPLAYS.indexOf(WanxiangPrefs.codeDisplay).coerceAtLeast(0)
        ]

    private fun layoutLabel(): String = when (WanxiangPrefs.layout) {
        WanxiangPrefs.LAYOUT_18 -> "18 键"
        WanxiangPrefs.LAYOUT_14 -> "14 键"
        WanxiangPrefs.LAYOUT_9 -> "九宫格（9 键）"
        else -> "全键盘（26 键）"
    }

    private fun refresh() {
        // 页面已经销毁/正在销毁时（比如部署的协程刚回来、或对话框回调晚于 onDestroyView），
        // 重建页面会撞上 requireContext() 抛 "not attached to a context"，直接放弃。
        if (!isAdded || view == null) return
        rebuildPreferencesKeepingScroll { buildScreen() }
    }

    /** 编码显示档位变化后立刻应用 Rime 的 full_pinyin 运行时选项（切换键盘/重开会话时会再次同步）。 */
    private fun syncSidebarRuntimeOption() {
        lifecycleScope.launch {
            runCatching { rime.runOnReady { PinyinSelector.syncRuntimeOption(this) } }
        }
    }

    private fun pickInt(
        title: String,
        items: List<Pair<Int, String>>,
        current: Int,
        onPick: (Int) -> Unit,
    ) {
        val ctx = context ?: return
        val labels = items.map { it.second }.toTypedArray()
        val checked = items.indexOfFirst { it.first == current }.coerceAtLeast(0)
        dismissActiveDialog()
        val dialog =
            AlertDialog.Builder(ctx)
                .setTitle(title)
                .setSingleChoiceItems(labels, checked) { dlg, which ->
                    dlg.dismiss()
                    if (isAdded) onPick(items[which].first)
                }
                .setNegativeButton("取消", null)
                .create()
        dialog.setOnDismissListener { if (activeDialog === dialog) activeDialog = null }
        activeDialog = dialog
        dialog.show()
    }

    private fun pickBool(
        title: String,
        current: Boolean,
        onPick: (Boolean) -> Unit,
    ) {
        val ctx = context ?: return
        dismissActiveDialog()
        val dialog =
            AlertDialog.Builder(ctx)
                .setTitle(title)
                .setSingleChoiceItems(
                    arrayOf("开启", "关闭"),
                    if (current) 0 else 1,
                ) { dlg, which ->
                    dlg.dismiss()
                    if (isAdded) onPick(which == 0)
                }
                .setNegativeButton("取消", null)
                .create()
        dialog.setOnDismissListener { if (activeDialog === dialog) activeDialog = null }
        activeDialog = dialog
        dialog.show()
    }

    private fun pickFuzzy() {
        val ctx = context ?: return
        val schemaId = WanxiangCustom.currentSchemaForWrite() ?: return
        val current = WanxiangPrefs.settingsFor(schemaId).fuzzy
        val labels =
            WanxiangPrefs.FUZZY_KEYS.map { WanxiangPrefs.FUZZY_LABELS[it] ?: it }.toTypedArray()
        val checked = WanxiangPrefs.FUZZY_KEYS.map { current.contains(it) }.toBooleanArray()
        val working = current.toMutableSet()
        dismissActiveDialog()
        val dialog =
            AlertDialog.Builder(ctx)
                .setTitle("模糊音")
                .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                    val key = WanxiangPrefs.FUZZY_KEYS[which]
                    if (isChecked) working.add(key) else working.remove(key)
                }
                .setNegativeButton("取消", null)
                .setPositiveButton("好") { _, _ ->
                    if (isAdded) {
                        WanxiangPrefs.updateSettings(schemaId) { it.copy(fuzzy = working) }
                        refresh()
                    }
                }
                .create()
        dialog.setOnDismissListener { if (activeDialog === dialog) activeDialog = null }
        activeDialog = dialog
        dialog.show()
    }

    private fun promptText(
        title: String,
        initial: String,
        hint: String,
        validate: (String) -> String? = { value ->
            if (value.isEmpty() || value.any { it.isWhitespace() }) {
                "不能为空，且不能包含空白字符"
            } else {
                null
            }
        },
        onOk: (String) -> Unit,
    ) {
        val ctx = context ?: return
        val input =
            EditText(ctx).apply {
                setText(initial)
                this.hint = hint
                isSingleLine = true
                setSelection(text.length)
            }
        val density = ctx.resources.displayMetrics.density
        val pad = (20 * density).toInt()
        val container =
            FrameLayout(ctx).apply {
                setPadding(pad, (8 * density).toInt(), pad, 0)
                addView(input)
            }
        dismissActiveDialog()
        val dialog =
            AlertDialog.Builder(ctx)
                .setTitle(title)
                .setView(container)
                .setNegativeButton("取消", null)
                .setPositiveButton("确定", null)
                .create()
        dialog.setOnDismissListener { if (activeDialog === dialog) activeDialog = null }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val value = input.text.toString().trim()
                val error = validate(value)
                if (error != null) {
                    toast(error)
                } else {
                    dialog.dismiss()
                    if (isAdded) onOk(value)
                }
            }
        }
        activeDialog = dialog
        dialog.show()
    }

    private fun editQuickSymbols() {
        val ctx = context ?: return
        val schemaId = WanxiangCustom.currentSchemaForWrite() ?: return
        val current = WanxiangPrefs.settingsFor(schemaId)
        val input =
            EditText(ctx).apply {
                setText(WanxiangSchemaDefaults.formatQuickSymbols(current))
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                minLines = 8
                maxLines = 12
                setSelection(0)
            }
        val density = ctx.resources.displayMetrics.density
        val pad = (20 * density).toInt()
        val container =
            FrameLayout(ctx).apply {
                setPadding(pad, (8 * density).toInt(), pad, 0)
                addView(input)
            }
        dismissActiveDialog()
        val dialog =
            AlertDialog.Builder(ctx)
                .setTitle("快速符号映射")
                .setMessage("每行 字母=内容；\\t 表示 Tab，\\\\ 表示反斜杠；删掉某行恢复该项默认")
                .setView(container)
                .setNegativeButton("取消", null)
                .setPositiveButton("确定", null)
                .create()
        dialog.setOnDismissListener { if (activeDialog === dialog) activeDialog = null }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val parsed = WanxiangSchemaDefaults.parseQuickSymbols(input.text.toString())
                if (parsed == null) {
                    toast("格式不对：每行应为 字母=内容，字母限定 a-z 且不能重复")
                } else {
                    dialog.dismiss()
                    if (isAdded) {
                        WanxiangPrefs.updateSettings(schemaId) { it.copy(quickSymbols = parsed) }
                        refresh()
                    }
                }
            }
        }
        activeDialog = dialog
        dialog.show()
    }

    private fun applyAndDeploy() {
        val target = WanxiangCustom.scopeTarget()
        val schemaId = WanxiangCustom.currentSchemaForWrite()
        if (target == null || schemaId == null) {
            toast(scopeBlockedReason(WanxiangCustom.currentScope()))
            return
        }
        lifecycleScope.launch {
            // 目标是 Base 而没解包：直接解（67 MB，几秒），解完再配。
            if (target == SchemaPackStore.BASE_ID && !SchemaPackStore.isInstalled(SchemaPackStore.BASE_ID)) {
                toast("正在释放内置方案包…")
                val copied = withContext(Dispatchers.IO) { SchemaPackStore.ensureBaseCopied(requireContext()) }
                if (!copied) {
                    toast("释放内置包失败：检查 Documents 目录是否可写")
                    return@launch
                }
            }

            // 目标是 Pro 而没装：不能替用户下载，提示去下载。
            if (target == SchemaPackStore.PRO_ID && !SchemaPackStore.isInstalled(SchemaPackStore.PRO_ID)) {
                toast("还没装 Pro 词库：先去「方案包与下载」装一个带辅助码的")
                return@launch
            }

            toast("正在写入配置…")
            val ok = withContext(Dispatchers.IO) {
                WanxiangCustom.applySettings(
                    pkgId = target,
                    schemaId = schemaId,
                    settings = WanxiangPrefs.settingsFor(schemaId),
                )
            }
            if (!ok) {
                toast("写入失败：检查 Documents 目录是否可写")
                return@launch
            }
            toast("正在部署，请稍候…")
            deployToOurPackage(target, fullCheck = false)
            refresh()
        }
    }

    /**
     * 切到**我们这个包**并重新部署。
     *
     * 注意：这里不能用 `selectSchemaCrossPackage("wanxiang_pro")` —— 那个 API 是按方案 id
     * 反查包的，用户自己的包里也有同名 `wanxiang_pro` 时会被切到人家的包（实测踩过）。
     * 所以一律按包 id 激活，部署则由 `restartRime` 完成（它会读 `default.custom.yaml`
     * 里的 schema_list，我们刚刚只写了一个方案）。
     *
     * [fullCheck] 只在**装包/换包/更新包**时用 true（无条件重编词库，2–4 分钟）；
     * 应用设置只需要重新生成方案配置，走 false 的增量比对（只重建改动项，几十秒）。
     */
    private suspend fun deployToOurPackage(
        pkgId: String = WanxiangCustom.targetPackage(),
        fullCheck: Boolean = true,
    ) {
        SchemaPackageManager.setActivePackageId(pkgId)
        runCatching { RimeDaemon.restartRime(fullCheck = fullCheck) }
            .onFailure { toast("部署失败：${it.message ?: it.javaClass.simpleName}") }
    }

    private fun confirmRestoreDefaults() {
        val schemaId = WanxiangCustom.currentSchemaForWrite() ?: return
        val defaults = WanxiangSchemaDefaults.defaults(schemaId)
        val scope = WanxiangCustom.currentScope()
        val message = buildString {
            append("只恢复「").append(scopeLabel(scope)).append("」这一套页面设置：\n\n")
            append("· 候选个数 → ").append(defaults.pageSize).append('\n')
            append("· 自动调频 → ").append(if (defaults.autoFrequency) "开启" else "关闭").append('\n')
            append("· 上下文联想 → ").append(if (defaults.contextualSuggestions) "开启" else "关闭").append('\n')
            if (WanxiangSchemaDefaults.supportsFuzzy(schemaId)) {
                append("· 模糊音 → 全部关闭\n")
            }
            append("· 提示触发键 → ")
                .append(WanxiangSchemaDefaults.tipsSymbol(defaults.tipsKey))
                .append('\n')
            append("· 反查引导键 → ").append(defaults.reverseKey).append('\n')
            if (WanxiangSchemaDefaults.supportsQuickSymbols(schemaId)) {
                append("· 快速符号 → 官方默认（触发式与 26 项映射）\n")
            }
            if (WanxiangSchemaDefaults.supportsPartialCommit(schemaId)) {
                append("· 以词定字 → ")
                    .append(if (defaults.partialCommitEnabled) "开启" else "关闭")
                    .append("（起始键 ")
                    .append(defaults.firstKey)
                    .append("，结束键 ")
                    .append(defaults.lastKey)
                    .append("）\n")
            }
            append("\n编码方式、键盘形态、辅助码不受影响（那些在「输入方案配置向导」里改）。\n")
            append("改完会立刻写盘并重新部署一次。")
        }
        dismissActiveDialog()
        val dialog =
            AlertDialog.Builder(requireContext())
                .setTitle("恢复官方默认")
                .setMessage(message)
                .setNegativeButton("取消", null)
                .setPositiveButton("恢复") { _, _ ->
                    if (isAdded) {
                        WanxiangPrefs.resetSettings(schemaId)
                        applyAndDeploy()
                    }
                }
                .create()
        dialog.setOnDismissListener { if (activeDialog === dialog) activeDialog = null }
        activeDialog = dialog
        dialog.show()
    }

    private fun toast(text: String) {
        if (isAdded) Toast.makeText(requireContext(), text, Toast.LENGTH_SHORT).show()
    }

    // ---------------------------------------------------------------- 行构造

    private fun PreferenceScreen.addBambooCategory(
        title: String,
        subtitle: String,
        block: PreferenceGroup.() -> Unit,
    ) {
        val header =
            BambooCategoryPreference(context).apply {
                layoutResource = R.layout.preference_bamboo_category
                isIconSpaceReserved = false
                isPersistent = false
                setTitle(title)
                setSubtitle(subtitle)
            }
        addPreference(header)
        header.block()
    }

    private fun PreferenceGroup.addAccentRow(
        title: String,
        summary: String,
        onClick: () -> Unit,
    ) {
        addPreference(
            com.osfans.trime.util.AccentBarRow(context).apply {
                setTitle(title)
                setSummary(summary)
                isIconSpaceReserved = false
                isPersistent = false
                setOnPreferenceClickListener {
                    onClick()
                    false
                }
            },
        )
    }

    private fun PreferenceGroup.accentSettingRow(
        title: String,
        summary: String,
        enabled: Boolean = true,
        onClick: () -> Unit,
    ) {
        addPreference(
            CompactAccentBarRow(context).apply {
                setTitle(title)
                setSummary(summary)
                isIconSpaceReserved = false
                isPersistent = false
                isEnabled = enabled
                setOnPreferenceClickListener {
                    if (enabled && ensureWritable()) onClick()
                    false
                }
            },
        )
    }

    private fun PreferenceGroup.addRow(
        title: String,
        summary: String,
        restore: (() -> Unit)? = null,
        onClick: (() -> Unit)? = null,
    ) {
        addPreference(
            CompactClickRow(context).apply {
                this.title = title
                this.summary = summary
                onRestore = restore
                isIconSpaceReserved = false
                isPersistent = false
                // 纯说明行（onClick == null）绑一个永远返回 false 的监听：
                // 点击有按下反馈但什么也不发生，比留空更像设置项。
                setOnPreferenceClickListener {
                    onClick?.invoke()
                    false
                }
            },
        )
    }

    /**
     * 万象拼音页专用紧凑行：取消系统布局的 64dp 最小高度、文字上下留白和恢复按钮的 44dp 高度，
     * 目标总高约 30dp，比默认行明显更矮；不影响「输入方案配置向导」入口。
     */
    private fun compactSettingRow(view: View) {
        val density = view.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        view.minimumHeight = 0
        // 默认行本身没有上下 padding，这里保持 0：旧版加 6dp padding 反而把行撑高了。
        view.setPaddingRelative(view.paddingStart, 0, view.paddingEnd, 0)
        val content = view.findViewById<View>(android.R.id.title)?.parent as? ViewGroup
        (content?.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
            lp.topMargin = 0
            lp.bottomMargin = 0
            content.layoutParams = lp
        }
        listOf(android.R.id.title, android.R.id.summary).forEach { id ->
            (view.findViewById<View>(id) as? TextView)?.apply {
                includeFontPadding = false
                setLineSpacing(0f, 1f)
            }
        }
        // 行尾恢复按钮是行高的另一个下限：只在本页缩到 30dp（其它页面仍保持 44dp 热区）。
        view.findViewWithTag<View>(RESTORE_BUTTON_TAG)?.let { button ->
            button.minimumHeight = dp(30)
            button.setPadding(dp(3), dp(3), dp(3), dp(3))
            button.layoutParams = button.layoutParams?.apply { height = dp(30) }
        }
    }

    private open inner class CompactClickRow(
        context: Context,
    ) : BambooClick(context) {
        override fun onBindViewHolder(holder: PreferenceViewHolder) {
            super.onBindViewHolder(holder)
            compactSettingRow(holder.itemView)
        }
    }

    private open inner class CompactAccentBarRow(
        context: Context,
    ) : com.osfans.trime.util.AccentBarRow(context) {
        override fun onBindViewHolder(holder: PreferenceViewHolder) {
            super.onBindViewHolder(holder)
            compactSettingRow(holder.itemView)
        }
    }

    private companion object {
        private const val KEY_ADVANCED = "wanxiang_advanced_expanded"
    }
}
