/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main.settings

import androidx.appcompat.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.MarginLayoutParams
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Spinner
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import com.osfans.trime.R
import com.osfans.trime.data.base.DataManager
import com.osfans.trime.data.packaging.PackageSchemaList
import com.osfans.trime.data.packaging.SchemaPackageManager
import com.osfans.trime.data.scheme.CustomSchemeSource
import com.osfans.trime.data.scheme.CustomSourceStore
import com.osfans.trime.data.scheme.SchemeBackups
import com.osfans.trime.data.scheme.SchemeCatalog
import com.osfans.trime.data.scheme.SchemeCatalogEntry
import com.osfans.trime.data.scheme.SchemeChecker
import com.osfans.trime.data.scheme.SchemeDiffItem
import com.osfans.trime.data.scheme.SchemeEntry
import com.osfans.trime.data.scheme.SchemeDiff
import com.osfans.trime.data.scheme.SchemeFilter
import com.osfans.trime.data.scheme.SchemeHealth
import com.osfans.trime.data.scheme.SchemeRepair
import com.osfans.trime.data.scheme.DiffStatus
import com.osfans.trime.data.scheme.SchemeHistoryStore
import com.osfans.trime.data.scheme.SchemeHost
import com.osfans.trime.data.scheme.SchemeUpdateChecker
import com.osfans.trime.data.scheme.SchemeUpdateStatus
import com.osfans.trime.data.scheme.SchemeImport
import com.osfans.trime.data.scheme.SchemeManifestSource
import com.osfans.trime.data.scheme.SchemeManifestStore
import com.osfans.trime.data.scheme.SchemeMirror
import com.osfans.trime.data.scheme.Placement
import com.osfans.trime.data.scheme.SchemeSelfCheck
import com.osfans.trime.data.scheme.SchemeSelection
import com.osfans.trime.data.scheme.SchemeSnapshot
import com.osfans.trime.data.scheme.SchemeStatus
import com.osfans.trime.data.scheme.SchemeSyncApplier
import com.osfans.trime.data.scheme.SchemeSyncPlanner
import com.osfans.trime.data.scheme.SchemeZip
import com.osfans.trime.data.scheme.SyncMode
import com.osfans.trime.data.scheme.ShaKind
import com.osfans.trime.data.scheme.net.SchemeHostClient
import com.osfans.trime.receiver.RimeIntentReceiver
import com.osfans.trime.ui.main.NavigationRoute
import com.osfans.trime.ui.common.BambooDialogs
import com.osfans.trime.ui.common.buildDialog
import com.osfans.trime.ui.common.SettingsTokens
import com.osfans.trime.ui.common.SettingsTokensResolver
import com.osfans.trime.util.navigateWithAnim
import com.osfans.trime.util.toast
import com.osfans.trime.util.buildAppDataFolderIntent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import timber.log.Timber
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 方案工具页。
 *
 * 数据层沿用 [com.osfans.trime.data.scheme] 下的清单/快照/比对/应用器：
 * - 热门方案：内置清单里的 6 个方案，选中后展开三种拉取方式与目标目录；
 * - 自选拉取方案：粘贴 GitHub / Gitee 仓库链接，探测分支与方案根；
 * - 工具区：差异预览、本地修改检查、同步历史、备份管理、导入为方案包等。
 *
 * 「全新拉取」「直接覆盖」都不做逐文件比对，直接按远端快照覆盖；
 * 「增量拉取」「对比差别」才逐个文件比对，并列出新增/修改/远端已删。
 */
class SchemeToolFragment : Fragment() {
    private lateinit var statusTitle: TextView
    private lateinit var statusSubtitle: TextView
    private lateinit var statusBadges: LinearLayout
    private lateinit var schemeSpinner: Spinner
    private lateinit var schemeMeta: TextView
    private lateinit var schemeBadge: TextView
    private lateinit var schemeModes: RadioGroup
    private lateinit var schemeModeFresh: RadioButton
    private lateinit var schemeModeRelease: RadioButton
    private lateinit var schemeModeIncremental: RadioButton
    private lateinit var localTargetPath: TextView
    private lateinit var localDirBtn: Button
    private lateinit var localZipBtn: Button
    private lateinit var localTargetPickBtn: Button
    private lateinit var localStartBtn: Button
    private lateinit var localHint: TextView

    /** 本地更新：目标=方案目录（默认当前方案目录）；来源=本地目录或 zip 包。 */
    private var localTargetDir: File? = null
    private var localSourceDir: File? = null
    private var localZipUri: Uri? = null
    private lateinit var schemeTarget: TextView
    private lateinit var schemePickBtn: Button
    private lateinit var schemeNewBtn: Button
    private lateinit var schemeStartBtn: Button
    private lateinit var schemeActions: LinearLayout
    private lateinit var customSaved: LinearLayout
    private lateinit var repoInput: EditText
    private lateinit var probeBtn: Button
    private lateinit var probeState: TextView
    private lateinit var customModes: RadioGroup
    private lateinit var customModeFresh: RadioButton
    private lateinit var customModeRelease: RadioButton
    private lateinit var customModeIncremental: RadioButton
    private lateinit var customTarget: TextView
    private lateinit var customPickBtn: Button
    private lateinit var customNewBtn: Button
    private lateinit var customStartBtn: Button
    private lateinit var healthPickBtn: Button
    private lateinit var toolList: LinearLayout
    private lateinit var busyOverlay: View
    private lateinit var busyProgress: ProgressBar
    private lateinit var busyText: TextView
    private lateinit var busyCancel: Button
    private lateinit var footer: TextView

    /** 整页配色（随「跟随键盘主题配色」/系统深浅在 onViewCreated、onResume 重算）。 */
    private lateinit var tokens: SettingsTokens
    private lateinit var style: SchemeToolStyle

    /** 状态徽标的内容与语义色；换 token 后按 state 重绘。 */
    private val badgeState = mutableListOf<Pair<String, BadgeTone>>()
    private var badgeTap: (() -> Unit)? = null

    private enum class BadgeTone { SUB, DANGER, SUCCESS, WARN }

    /** 本地 zip：先选文件，再走与 Release 包相同的差异挑取与写入。 */
    private val pickLocalZipLauncher =
        registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                localZipUri = uri
                localSourceDir = null
                updateLocalTargetText()
            }
        }

    private val client = SchemeHostClient()
    private var entries: List<SchemeCatalogEntry> = emptyList()
    private var customSources: List<CustomSchemeSource> = emptyList()
    private var customTargetDir: File? = null
    private var customEntry: SchemeCatalogEntry? = null
    private var task: Job? = null
    private var mirrorRow: SchemeToolRowView? = null
    private var downloadStartedAt = 0L
    private var lastProgressAt = 0L
    private var lastProgressBytes = 0L
    private val parseJson = Json {
        isLenient = true
        ignoreUnknownKeys = true
    }

    /** 下拉框当前列出的方案（内置 + 自定义仓库）。 */
    private var shownEntries: List<SchemeCatalogEntry> = emptyList()
    private var selectedEntry: SchemeCatalogEntry? = null
    private var schemeTargetDir: File? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = inflater.inflate(R.layout.fragment_scheme_tool, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        bindViews(view)
        applyTheme()
        buildToolList()
        schemeSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                shownEntries.getOrNull(position)?.let { selectScheme(it) }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        schemeModes.setOnCheckedChangeListener { _, _ -> updateSchemeStartLabel() }
        schemePickBtn.setOnClickListener { pickSchemeDir() }
        schemeNewBtn.setOnClickListener {
            SchemeDirPicker.promptNewPackageDir(requireContext()) { dir ->
                schemeTargetDir = dir
                updateSchemeTargetText()
            }
        }
        schemeStartBtn.setOnClickListener { startSelected() }
        localTargetDir = defaultLocalTarget()
        updateLocalTargetText()
        localTargetPickBtn.setOnClickListener { pickLocalTargetDir() }
        localDirBtn.setOnClickListener { pickLocalDir() }
        localZipBtn.setOnClickListener { launchLocalZipPick() }
        localStartBtn.setOnClickListener { startLocalUpdate() }
        probeBtn.setOnClickListener { probeCustomRepo() }
        customPickBtn.setOnClickListener { pickDirForCustom() }
        customNewBtn.setOnClickListener {
            SchemeDirPicker.promptNewPackageDir(requireContext()) { dir ->
                customTargetDir = dir
                customTarget.text = "目标：" + dir.absolutePath
            }
        }
        customModes.setOnCheckedChangeListener { _, _ -> updateCustomStartLabel() }
        customStartBtn.setOnClickListener { startCustom() }
        healthPickBtn.setOnClickListener { chooseHealthDir() }
        busyCancel.setOnClickListener { cancelCurrentTask() }
        cleanupOldCache()
        reload()
    }

    override fun onStart() {
        super.onStart()
        if (localTargetDir == null) {
            localTargetDir = defaultLocalTarget()
        }
        updateLocalTargetText()
    }

    override fun onResume() {
        super.onResume()
        // 从别的页面回来、或系统深浅/「跟随键盘主题配色」变了，重算一次整页配色。
        if (isAdded && view != null) applyTheme()
    }

    /** 按 SettingsTokensResolver 给整页上色：开跟随＝键盘主题色，关跟随＝设置页深浅色。 */
    private fun applyTheme() {
        val root = view ?: return
        val context = context ?: return
        tokens = SettingsTokensResolver.resolve(context)
        style = SchemeToolStyle(context, tokens)
        style.applyTo(root)
        rebuildSchemeActionsIfReady()
        renderBadges()
        if (::localStartBtn.isInitialized) style.syncEnabledAlpha(localStartBtn)
    }

    /** 换色后快捷按钮条需要按新 tokens 重画（按钮是代码建的，不在布局 tag 里）。 */
    private fun rebuildSchemeActionsIfReady() {
        if (!::schemeActions.isInitialized) return
        val entry = selectedEntry ?: return
        rebuildSchemeActions(entry)
    }

    private fun bindViews(root: View) {
        statusTitle = root.findViewById(R.id.statusTitle)
        statusSubtitle = root.findViewById(R.id.statusSubtitle)
        statusBadges = root.findViewById(R.id.statusBadges)
        schemeSpinner = root.findViewById(R.id.schemeSpinner)
        schemeMeta = root.findViewById(R.id.schemeMeta)
        schemeBadge = root.findViewById(R.id.schemeBadge)
        schemeModes = root.findViewById(R.id.schemeModes)
        schemeModeFresh = root.findViewById(R.id.schemeModeFresh)
        schemeModeRelease = root.findViewById(R.id.schemeModeRelease)
        schemeModeIncremental = root.findViewById(R.id.schemeModeIncremental)
        schemeTarget = root.findViewById(R.id.schemeTarget)
        schemePickBtn = root.findViewById(R.id.schemePickBtn)
        schemeNewBtn = root.findViewById(R.id.schemeNewBtn)
        schemeStartBtn = root.findViewById(R.id.schemeStartBtn)
        schemeActions = root.findViewById(R.id.schemeActions)
        localTargetPath = root.findViewById(R.id.localTargetPath)
        localTargetPickBtn = root.findViewById(R.id.localTargetPickBtn)
        localDirBtn = root.findViewById(R.id.localDirBtn)
        localZipBtn = root.findViewById(R.id.localZipBtn)
        localStartBtn = root.findViewById(R.id.localStartBtn)
        localHint = root.findViewById(R.id.localHint)
        customSaved = root.findViewById(R.id.customSaved)
        repoInput = root.findViewById(R.id.repoInput)
        probeBtn = root.findViewById(R.id.probeBtn)
        probeState = root.findViewById(R.id.probeState)
        customModes = root.findViewById(R.id.customModes)
        customModeFresh = root.findViewById(R.id.customModeFresh)
        customModeRelease = root.findViewById(R.id.customModeRelease)
        customModeIncremental = root.findViewById(R.id.customModeIncremental)
        customTarget = root.findViewById(R.id.customTarget)
        customPickBtn = root.findViewById(R.id.customPickBtn)
        customNewBtn = root.findViewById(R.id.customNewBtn)
        customStartBtn = root.findViewById(R.id.customStartBtn)
        healthPickBtn = root.findViewById(R.id.healthPickBtn)
        toolList = root.findViewById(R.id.toolList)
        busyOverlay = root.findViewById(R.id.busyOverlay)
        busyProgress = root.findViewById(R.id.busyBar)
        busyText = root.findViewById(R.id.busyText)
        busyCancel = root.findViewById(R.id.busyCancel)
        footer = root.findViewById(R.id.footer)
    }

    // ───────────────────────────── 加载与渲染 ─────────────────────────────

    private fun reload() {
        entries = runCatching { SchemeCatalog.load(requireContext()) }.getOrDefault(emptyList())
        customSources = runCatching { CustomSourceStore.read() }.getOrDefault(emptyList())
        renderSchemePanel()
        renderSavedSources()
        refreshStatusCard()
        footer.text = "共 ${entries.size} 个内置方案 · ${customSources.size} 个自定义仓库 · 镜像${if (SchemeMirror.isEnabled()) "已开启" else "已关闭"}"
    }

    /** 用一个下拉框列出方案，选中后再显示这个方案的选项。 */
    private fun renderSchemePanel() {
        shownEntries = entries + customSources.map { it.toCatalogEntry() }
        val names = shownEntries.map { schemeLabel(it) }
        val adapter =
            object : ArrayAdapter<String>(requireContext(), R.layout.item_scheme_spinner, names) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                    super.getView(position, convertView, parent).apply {
                        (this as TextView).setTextColor(tokens.textPrimary)
                    }

                override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View =
                    super.getDropDownView(position, convertView, parent).apply {
                        (this as TextView).setTextColor(tokens.textPrimary)
                    }
            }
        adapter.setDropDownViewResource(R.layout.item_scheme_spinner_dropdown)
        schemeSpinner.adapter = adapter
        schemeSpinner.setPopupBackgroundDrawable(style.card())
        if (shownEntries.isEmpty()) {
            schemeMeta.text = "内置清单为空，试试「工具」里的「刷新内置方案清单」。"
            schemeBadge.text = ""
            schemeActions.removeAllViews()
            schemeStartBtn.isEnabled = false
            style.syncEnabledAlpha(schemeStartBtn)
            return
        }
        schemeStartBtn.isEnabled = true
        style.syncEnabledAlpha(schemeStartBtn)
        val keepId = selectedEntry?.id ?: SchemaPackageManager.activePackageId
        val index = shownEntries.indexOfFirst { it.id == keepId }.coerceAtLeast(0)
        schemeSpinner.setSelection(index, false)
        selectScheme(shownEntries[index])
    }

    private fun schemeLabel(entry: SchemeCatalogEntry): String = buildString {
        append(entry.name.ifEmpty { entry.id })
        // 「Release」不写在下拉标题里，避免显示成「万象拼音 · Release」；来源在详情里说明。
        if (isInstalled(entry)) append(" · 已安装")
    }

    private fun selectScheme(entry: SchemeCatalogEntry) {
        selectedEntry = entry
        schemeTargetDir = null
        schemeMeta.text = buildMeta(entry)
        when {
            entry.isRelease -> schemeModeRelease.isChecked = true
            isInstalled(entry) -> schemeModeIncremental.isChecked = true
            else -> schemeModeFresh.isChecked = true
        }
        updateSchemeTargetText()
        updateSchemeBadge()
        updateSchemeStartLabel()
        rebuildSchemeActions(entry)
    }

    private fun buildMeta(entry: SchemeCatalogEntry): String = buildString {
        append(entry.host).append('/').append(entry.repo).append('@').append(entry.branch)
        if (entry.root.isNotEmpty()) append(" · 根目录 ").append(entry.root)
        if (entry.estSize > 0) append(" · 约 ").append(entry.estSize).append(" MB")
        if (entry.note.isNotEmpty()) append("\n").append(entry.note)
    }

    private fun currentSchemeTarget(): File =
        schemeTargetDir ?: selectedEntry?.let { defaultTarget(it) } ?: DataManager.userDataBaseDir

    private fun updateSchemeTargetText() {
        val dir = currentSchemeTarget()
        val inSchemeDir = dir.parentFile?.absolutePath == DataManager.userDataBaseDir.absolutePath
        schemeTarget.text = buildString {
            append("目标：").append(dir.absolutePath)
            append(if (inSchemeDir) "（方案目录）" else "（其它目录，拉完要「导入为方案包」）")
        }
    }

    private fun updateSchemeBadge() {
        val entry = selectedEntry ?: return
        val dir = currentSchemeTarget()
        val manifest = SchemeManifestStore.read(dir)
        val latest = if (dir.isDirectory) SchemeHistoryStore.read(dir).firstOrNull() else null
        schemeBadge.text = when {
            manifest == null && !(dir.isDirectory && SchemeZip.isSchemeRoot(dir)) -> "未安装"
            manifest == null -> "已安装（外部放入，没有同步清单）"
            latest != null -> buildString {
                append("已安装 · 上次同步 ").append(humanTime(latest.time))
                if (latest.commit.isNotEmpty()) append(" · commit ").append(latest.commit.take(7))
            }

            else -> buildString {
                append("已安装 · 同步于 ").append(humanTime(manifest.updatedAt))
                if (manifest.lastCommit.isNotEmpty()) append(" · commit ").append(manifest.lastCommit.take(7))
            }
        }
    }

    private fun updateSchemeStartLabel() {
        val entry = selectedEntry ?: return
        schemeStartBtn.text = when (schemeModes.checkedRadioButtonId) {
            R.id.schemeModeFresh -> "全新拉取"
            R.id.schemeModeRelease -> "选择 Release 资产"
            else -> if (isInstalled(entry)) "增量拉取" else "增量拉取（还没装过）"
        }
    }

    private fun pickSchemeDir() {
        val entry = selectedEntry ?: return
        SchemeDirPicker.show(
            requireContext(),
            onPick = { dir ->
                schemeTargetDir = dir
                updateSchemeTargetText()
                updateSchemeBadge()
            },
            startDir = schemeTargetDir ?: defaultTarget(entry),
        )
    }

    private fun rebuildSchemeActions(entry: SchemeCatalogEntry) {
        schemeActions.removeAllViews()
        schemeActions.addView(smallButton("打开目录") { openDir(currentSchemeTarget()) })
        schemeActions.addView(smallButton("备份与恢复") { showBackups(entry, currentSchemeTarget()) })
        schemeActions.addView(smallButton("导入为方案包") { importDir(entry, currentSchemeTarget()) })
        schemeActions.addView(smallButton("方案包管理") {
            findNavController().navigateWithAnim(NavigationRoute.PackageList)
        })
        schemeActions.addView(smallButton("更多") { showMoreActions(entry) })
    }

    private fun showMoreActions(entry: SchemeCatalogEntry) {
        val items = mutableListOf("检查更新（与远端对比）", "本地修改检查", "同步历史", "备份管理")
        if (customSources.any { it.id == entry.id }) items += "移出自定义仓库"
        if (isInstalled(entry)) items += "删除方案"
        dialogBuilder()
            .setTitle("更多操作")
            .setItems(items.toTypedArray()) { _, which ->
                when (items[which]) {
                    "检查更新（与远端对比）" -> previewActiveDiff()
                    "本地修改检查" -> checkActiveLocal()
                    "同步历史" -> showActiveHistory()
                    "备份管理" -> showBackups(entry, currentSchemeTarget())
                    "移出自定义仓库" -> removeCustomSource(entry)
                    "删除方案" -> confirmDelete(entry)
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun removeCustomSource(entry: SchemeCatalogEntry) {
        val source = customSources.firstOrNull { it.id == entry.id } ?: return
        runCatching { CustomSourceStore.remove(source) }
        safeToast("已移出自定义仓库")
        reload()
    }

    private fun renderSavedSources() {
        customSaved.removeAllViews()
        if (customSources.isEmpty()) {
            customSaved.visibility = View.GONE
            return
        }
        customSaved.visibility = View.VISIBLE
        customSaved.addView(hintRow("已记住的仓库（点一下回填）"))
        customSources.forEach { source ->
            val row = TextView(requireContext()).apply {
                text = "▸ ${source.name} · ${source.host}/${source.repo}@${source.branch}"
                textSize = 12f
                tag = SchemeToolStyle.TAG_TEXT
                setTextColor(tokens.textPrimary)
                setPadding(0, dp(6), 0, dp(6))
                setOnClickListener {
                    repoInput.setText("https://${source.host}/${source.repo}")
                    customTargetDir = File(DataManager.userDataBaseDir, source.id)
                    customTarget.text = "目标：" + customTargetDir!!.absolutePath
                    probeCustomRepo()
                }
            }
            customSaved.addView(row)
        }
    }

    // ───────────────────────────── 目录选择 ─────────────────────────────
    private fun hintRow(text: String): TextView = TextView(requireContext()).apply {
        this.text = text
        textSize = 12f
        tag = SchemeToolStyle.TAG_SUB
        setTextColor(tokens.textSecondary)
        setPadding(0, dp(6), 0, dp(6))
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    // ───────────────────────────── 拉取入口 ─────────────────────────────

    private fun startSelected() {
        val entry = selectedEntry ?: return
        val target = currentSchemeTarget()
        when (schemeModes.checkedRadioButtonId) {
            R.id.schemeModeFresh -> startFresh(entry, target)
            R.id.schemeModeRelease -> showReleasePicker(entry, target)
            else -> startIncremental(entry, target)
        }
    }

    private fun defaultTarget(entry: SchemeCatalogEntry): File =
        File(DataManager.userDataBaseDir, entry.id)

    private fun isInstalled(entry: SchemeCatalogEntry): Boolean {
        val dir = defaultTarget(entry)
        return SchemeManifestStore.read(dir) != null || (dir.isDirectory && SchemeZip.isSchemeRoot(dir))
    }

    private fun smallButton(text: String, onClick: () -> Unit): Button =
        Button(requireContext(), null, android.R.attr.buttonBarButtonStyle).apply {
            this.text = text
            textSize = 12f
            tag = SchemeToolStyle.TAG_SECONDARY
            backgroundTintList = null
            isAllCaps = false
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            setPadding(dp(10), dp(6), dp(10), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { rightMargin = dp(6) }
            setOnClickListener { onClick() }
            style.applyTags(this)
        }

    private fun pickDirForCustom() {
        SchemeDirPicker.show(
            requireContext(),
            onPick = { dir ->
                customTargetDir = dir
                customTarget.text = "目标：" + dir.absolutePath
            },
            startDir = customTargetDir,
        )
    }

    /** 自定义仓库主按钮的文案跟着模式与安装状态走。 */
    private fun updateCustomStartLabel() {
        val entry = customEntry
        customStartBtn.text = when (customModes.checkedRadioButtonId) {
            R.id.customModeFresh -> "全新拉取"
            R.id.customModeRelease -> "选择 Release 资产"
            else -> if (entry != null && isInstalled(entry)) "增量拉取" else "增量拉取（还没装过）"
        }
    }

    /** 挑取器需要的一次远端快照（以及本地对比结果）。 */
    private data class PickedSource(
        val tree: SchemeHostClient.TreeResult,
        val local: SchemeSnapshot?,
    ) {
        /** 远端与本地逐路径对比，供挑取器的「对比」页使用。 */
        val diff: List<SchemeDiffItem> by lazy {
            SchemeDiff.compute(tree.snapshot.entries.values, local?.entries)
        }
    }

    /** 全新拉取：先读文件树让用户勾选，再按选中的文件覆盖写入。 */
    private fun startFresh(entry: SchemeCatalogEntry, target: File) {
        confirmTargetIfNeeded(entry, target) { disposition ->
            fetchThenPick(
                title = "读取远端文件树",
                load = {
                    val tree = client.fetchTree(
                        ownerRepo = entry.repo,
                        branch = entry.branch,
                        root = entry.root,
                        filter = entry.filter(),
                        host = entry.hostEnum(),
                    )
                    val local = if (target.isDirectory && !SchemeImport.isEmptyDir(target)) {
                        withContext(Dispatchers.IO) {
                            SchemeSnapshot.fromDirectory(target, tree.snapshot.shaKind, entry.filter())
                        }
                    } else {
                        null
                    }
                    PickedSource(tree = tree, local = local)
                },
                defaultSelected = { picked -> picked.tree.snapshot.entries.keys.toSet() },
                statusOf = { picked, path -> picked.diff.statusLabel(path) },
            ) { picked, mapping, placement ->
                applyPicked(entry, target, picked, mapping, placement, SyncMode.OVERWRITE, disposition)
            }
        }
    }

    /** 增量拉取：先比对本地，默认只勾选新增/修改的文件。 */
    private fun startIncremental(entry: SchemeCatalogEntry, target: File) {
        if (!target.isDirectory) {
            safeToast("目标目录还没有方案，请先用「全新拉取」")
            return
        }
        fetchThenPick(
            title = "比对本地文件",
            load = {
                val tree = client.fetchTree(
                    ownerRepo = entry.repo,
                    branch = entry.branch,
                    root = entry.root,
                    filter = entry.filter(),
                    host = entry.hostEnum(),
                )
                val local = withContext(Dispatchers.IO) {
                    SchemeSnapshot.fromDirectory(target, tree.snapshot.shaKind, entry.filter())
                }
                val picked = PickedSource(tree = tree, local = local)
                if (picked.diff.none { it.status != DiffStatus.UNCHANGED }) {
                    null
                } else {
                    picked
                }
            },
            defaultSelected = { picked ->
                picked.diff
                    .filter { it.status == DiffStatus.ADDED || it.status == DiffStatus.MODIFIED }
                    .mapTo(LinkedHashSet()) { it.path }
            },
            statusOf = { picked, path -> picked.diff.statusLabel(path) },
        ) { picked, mapping, placement ->
            askIncrementalDisposition(target) { disposition ->
                applyPicked(entry, target, picked, mapping, placement, SyncMode.INCREMENTAL, disposition)
            }
        }
    }

    /** 读到远端后弹挑取器：默认勾选、状态文案交给调用方决定。 */
    private fun fetchThenPick(
        title: String,
        load: suspend () -> PickedSource?,
        defaultSelected: (PickedSource) -> Set<String>,
        statusOf: (PickedSource, String) -> String,
        onConfirm: (PickedSource, Map<String, String>, Placement) -> Unit,
    ) {
        if (task?.isActive == true) {
            safeToast("有任务正在进行")
            return
        }
        task = viewLifecycleOwner.lifecycleScope.launch {
            setBusy(true, title)
            val picked = try {
                load()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "读取远端失败：$title")
                safeToast(e.message ?: "读取远端失败")
                null
            } finally {
                setBusy(false, "")
            }
            if (picked == null) {
                return@launch
            }
            val files = picked.tree.snapshot.entries.values.sortedBy { it.path }
            if (files.isEmpty()) {
                safeToast("远端没有可同步的文件")
                return@launch
            }
            SchemeTreePicker.show(
                context = requireContext(),
                tree = SchemeSelection.buildTree(files),
                statusOf = { path -> statusOf(picked, path) },
                defaultSelected = defaultSelected(picked),
                localTree = picked.local?.let { SchemeSelection.buildTree(it.entries.values) },
                diff = picked.diff,
                title = if (picked.local == null) "选择要拉取的文件" else "对比差异，选择要拉取的文件",
                confirmLabel = "开始拉取",
                onConfirm = { mapping, placement -> onConfirm(picked, mapping, placement) },
            )
        }
    }

    /** 增量写入前确认要不要先备份。 */
    private fun askIncrementalDisposition(
        target: File,
        onReady: (SchemeSyncApplier.Disposition) -> Unit,
    ) {
        if (SchemeImport.isEmptyDir(target)) {
            onReady(SchemeSyncApplier.Disposition.BACKUP)
            return
        }
        val items = arrayOf(
            "先备份再写入（保留 .backup-时间戳）",
            "直接写入（不备份）",
        )
        dialogBuilder()
            .setTitle("写入方式")
            .setItems(items) { _, which ->
                onReady(
                    if (which == 0) {
                        SchemeSyncApplier.Disposition.BACKUP
                    } else {
                        SchemeSyncApplier.Disposition.DIRECT
                    },
                )
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /** 对比结果里某个路径的状态文案；没有时就返回空串。 */
    private fun List<SchemeDiffItem>.statusLabel(path: String): String =
        firstOrNull { it.path == path }?.status?.label.orEmpty()

    /** 把挑取结果映射成目标路径后写入；只写勾选的文件，其余本地文件不动。 */
    private fun applyPicked(
        entry: SchemeCatalogEntry,
        target: File,
        picked: PickedSource,
        mapping: Map<String, String>,
        placement: Placement,
        mode: SyncMode,
        disposition: SchemeSyncApplier.Disposition,
    ) {
        val snapshot = picked.tree.snapshot
        val targeted = mapping.mapNotNull { (source, dest) ->
            snapshot.entries[source]?.copy(path = dest)
        }.sortedBy { it.path }
        if (targeted.isEmpty()) {
            safeToast("没有可写入的文件")
            return
        }
        val remote = SchemeSnapshot(shaKind = snapshot.shaKind, entries = targeted.associateBy { it.path })
        val sourceOf = mapping.entries.associate { (source, dest) -> dest to source }
        Timber.d(
            "挑取写入：%d 个文件，放置方式 %s，目标 %s",
            targeted.size,
            placement.displayName,
            target.absolutePath,
        )
        launchTask("拉取 ${targeted.size} 个文件") {
            val local = if (mode == SyncMode.INCREMENTAL) {
                withContext(Dispatchers.IO) {
                    SchemeSnapshot.fromDirectory(target, snapshot.shaKind, entry.filter())
                }
            } else {
                null
            }
            val plan = SchemeSyncPlanner.plan(remote, local)
            val applier = SchemeSyncApplier(target)
            val result = withContext(Dispatchers.IO) {
                applier.applyFromGit(
                    entries = targeted,
                    kept = 0,
                    kind = snapshot.shaKind,
                    mode = mode,
                    disposition = disposition,
                    download = { file, dest ->
                        client.downloadRaw(
                            ownerRepo = entry.repo,
                            branch = entry.branch,
                            path = prefixOf(entry) + (sourceOf[file.path] ?: file.path),
                            dest = dest,
                            onProgress = { received, total -> progressBytes(file.path, received, total) },
                            host = entry.hostEnum(),
                        )
                    },
                    onProgress = { p -> progressCount(p.done, p.total) },
                )
            }
            finishSync(
                entry, target, remote, picked.tree.treeSha, result, mode, disposition,
                added = plan.added.size, modified = plan.modified.size,
            )
        }
    }


    private fun prefixOf(entry: SchemeCatalogEntry): String =
        entry.root.trim('/').let { if (it.isEmpty()) "" else "$it/" }

    // ───────────────────────────── Release 流程 ─────────────────────────────

    private fun showReleasePicker(entry: SchemeCatalogEntry, target: File) {
        launchTask("获取 Release 列表") {
            val releases = withContext(Dispatchers.IO) {
                client.listReleases(entry.repo, host = entry.hostEnum())
            }.filter { it.zipAssets.isNotEmpty() }
            if (releases.isEmpty()) {
                safeToast("该仓库没有带 zip 的 Release")
                return@launchTask
            }
            // 扁平化成「版本头 + 该版本资产」两段，交给带两套 viewType 的适配器渲染。
            val rows = ArrayList<ReleaseRow>()
            releases.forEach { release ->
                rows += ReleaseRow.Header(release)
                release.zipAssets.forEach { rows += ReleaseRow.Asset(release, it) }
            }
            val context = requireContext()
            val view = LayoutInflater.from(context).inflate(R.layout.dialog_release_list, null)
            val list = view.findViewById<ListView>(R.id.releaseList)
            val dialog = dialogBuilder()
                .setTitle("选择 Release")
                .setView(view)
                .setNegativeButton("取消", null)
                .create()
            list.adapter = ReleaseListAdapter(context, rows) { row ->
                when (row) {
                    is ReleaseRow.Header -> {
                        dialog.dismiss()
                        showReleaseNotes(entry, target, row.release)
                    }
                    is ReleaseRow.Asset -> {
                        dialog.dismiss()
                        installRelease(entry, target, row.release, row.asset)
                    }
                }
            }
            dialog.show()
        }
    }

    /** 某个 Release 的更新说明 + 该版本的 zip 资产；点资产进入「直接覆盖 / 对比差别」。 */
    private fun showReleaseNotes(
        entry: SchemeCatalogEntry,
        target: File,
        release: SchemeHostClient.ReleaseInfo,
    ) {
        val context = requireContext()
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_release_notes, null)
        view.findViewById<TextView>(R.id.notesMeta).text = buildString {
            append(releaseDate(release.publishedAt))
            append(" · ")
            append(release.name.ifEmpty { release.tag })
            append(" · ${release.zipAssets.size} 个包")
        }
        val body = release.body.trim()
        view.findViewById<TextView>(R.id.notesBody).text =
            if (body.isEmpty()) "该版本没有更新说明" else body
        view.findViewById<TextView>(R.id.notesSection).text = "这个版本的包"

        val assetsView = view.findViewById<LinearLayout>(R.id.notesAssets)
        val notesDialog = dialogBuilder()
            .setTitle("更新说明 · ${release.tag}")
            .setView(view)
            .setNegativeButton("关闭", null)
            .create()
        release.zipAssets.forEach { asset ->
            val row = LayoutInflater.from(context).inflate(R.layout.item_release_asset, assetsView, false)
            row.findViewById<TextView>(R.id.assetName).text = asset.name
            row.findViewById<TextView>(R.id.assetSize).text = formatMb(asset.size)
            row.setOnClickListener {
                notesDialog.dismiss()
                installRelease(entry, target, release, asset)
            }
            assetsView.addView(row)
        }
        notesDialog.show()
    }

    private fun installRelease(
        entry: SchemeCatalogEntry,
        target: File,
        release: SchemeHostClient.ReleaseInfo,
        asset: SchemeHostClient.AssetInfo,
    ) {
        launchTask("下载 ${asset.name}") {
            val appContext = requireContext().applicationContext
            val zipDir = File(appContext.cacheDir, "scheme-zips/${entry.id}")
            // 下载先写 .part（SchemeHostClient 内部完成），完成后才改名为 zipFile。
            val zipFile = File(zipDir, asset.name)
            // 每次尝试都用新的暂存目录；挑取器确认后才解压，取消/失败立即删掉。
            val stagedDir = File(
                appContext.cacheDir,
                "scheme-stage/${entry.id}-${release.tag}-${System.currentTimeMillis()}",
            )
            var handedOff = false
            try {
                withContext(Dispatchers.IO) {
                    zipDir.mkdirs()
                    client.download(
                        url = asset.url,
                        dest = zipFile,
                        onProgress = { received, total -> progressBytes(asset.name, received, total) },
                        host = entry.hostEnum(),
                        useMirror = entry.hostEnum().mirrorable,
                    )
                }
                // 只读包内目录、先让用户看结构挑文件，此时不解压；大包也不用整包落盘。
                stageText("读取包内文件…")
                val entries = withContext(Dispatchers.IO) {
                    SchemeZip.listEntries(zipFile, entry.filter())
                }
                if (entries.isEmpty()) throw IllegalStateException("方案包里没有可同步的文件")
                // 和目标目录逐路径比对，挑取器第一页就能看到「新增 / 有更新 / 未变化 / 仅本地」。
                stageText("对比本地文件…")
                val local = withContext(Dispatchers.IO) {
                    if (target.isDirectory && !SchemeImport.isEmptyDir(target)) {
                        SchemeSnapshot.fromDirectory(target, ShaKind.SHA256, entry.filter())
                    } else {
                        null
                    }
                }
                val remoteEntries = entries.map { SchemeEntry(it.path, it.size, it.sha) }
                val diff = SchemeDiff.compute(remoteEntries, local?.entries)
                if (local != null && diff.none { it.status == DiffStatus.ADDED || it.status == DiffStatus.MODIFIED }) {
                    safeToast("与本地一致，无需更新")
                    return@launchTask
                }
                // 本地非空时默认只勾选新增/修改；本地为空时默认全选。
                val selected = if (local == null) {
                    entries.mapTo(LinkedHashSet()) { it.path }
                } else {
                    diff.filter { it.status == DiffStatus.ADDED || it.status == DiffStatus.MODIFIED }
                        .mapTo(LinkedHashSet()) { it.path }
                }
                val host = view ?: return@launchTask
                handedOff = true
                host.post {
                    val ctx = view?.context ?: return@post
                    SchemeTreePicker.show(
                        context = ctx,
                        tree = SchemeSelection.buildTree(remoteEntries),
                        statusOf = { path -> diff.statusLabel(path) },
                        defaultSelected = selected,
                        localTree = local?.let { SchemeSelection.buildTree(it.entries.values) },
                        diff = diff,
                        title = "选择要释放的文件",
                        confirmLabel = "开始释放",
                        onCancel = {
                            viewLifecycleOwner.lifecycleScope.launch {
                                withContext(NonCancellable + Dispatchers.IO) { zipFile.delete() }
                            }
                        },
                    ) { mapping, placement ->
                        startReleaseStaged(
                            entry, target, release, asset, zipFile, stagedDir, mapping, placement,
                        )
                    }
                }
            } finally {
                if (!handedOff) {
                    withContext(NonCancellable + Dispatchers.IO) {
                        zipFile.delete()
                        stagedDir.deleteRecursively()
                    }
                }
            }
        }
    }

    /** 按挑取结果只解压勾选的文件（A 保持包内路径 / B 直接释放），再走原有的写入流程。 */
    private fun startReleaseStaged(
        entry: SchemeCatalogEntry,
        target: File,
        release: SchemeHostClient.ReleaseInfo,
        asset: SchemeHostClient.AssetInfo,
        zipFile: File,
        stagedDir: File,
        mapping: Map<String, String>,
        placement: Placement,
    ) {
        startZipStaged(entry, target, zipFile, stagedDir, mapping, placement, release.tag, asset.name)
    }

    /** 本地 zip 与 Release zip 共用的解压 / 校验 / 落盘流程；[tag] 为空表示本地来源。 */
    private fun startZipStaged(
        entry: SchemeCatalogEntry,
        target: File,
        zipFile: File,
        stagedDir: File,
        mapping: Map<String, String>,
        placement: Placement,
        tag: String,
        asset: String,
    ) {
        launchTask("解压 ${mapping.size} 个文件") {
            val job = currentCoroutineContext()[Job]
            // 解压/哈希是阻塞循环，用 Job 状态做取消检查，点取消后能在下一段 64KB 就停下。
            val checkActive = {
                if (job != null && !job.isActive) throw CancellationException("已取消")
            }
            var handedOff = false
            val cacheFiles = listOf(zipFile, stagedDir)
            try {
                stageText("解压 ${mapping.size} 个文件…")
                withContext(Dispatchers.IO) {
                    SchemeZip.extractSelected(
                        zip = zipFile,
                        destDir = stagedDir,
                        selected = mapping.keys,
                        destOf = { mapping[it] ?: it },
                        checkActive = checkActive,
                    )
                }
                stageText("计算文件校验…")
                // 解压时已按 A/B 映射好路径；这里不再二次过滤，否则 B 模式丢前缀后可能被误删。
                val snapshot = withContext(Dispatchers.IO) {
                    SchemeSnapshot.fromDirectory(
                        root = stagedDir,
                        shaKind = ShaKind.SHA256,
                        filter = SchemeFilter(),
                        checkActive = checkActive,
                    )
                }
                if (snapshot.entries.isEmpty()) throw IllegalStateException("没有解压出任何文件")
                val files = snapshot.entries.values.sortedBy { it.path }
                Timber.d(
                    "zip 挑取完成：%d 个文件，放置方式 %s，暂存 %s",
                    files.size,
                    placement.displayName,
                    stagedDir.absolutePath,
                )

                // 差异清单已经在挑取器里看过并确认了；这里只按勾选写入，不再二次比对。
                val host = view ?: return@launchTask
                handedOff = true
                host.post {
                    confirmTargetIfNeeded(entry, target) { disposition ->
                        applyStaged(
                            entry, target, stagedDir, snapshot, files, tag, asset,
                            SyncMode.OVERWRITE, disposition, added = files.size, cacheFiles = cacheFiles,
                        )
                    }
                }
            } finally {
                if (!handedOff) {
                    withContext(NonCancellable + Dispatchers.IO) {
                        zipFile.delete()
                        stagedDir.deleteRecursively()
                    }
                }
            }
        }
    }

    private fun applyStaged(
        entry: SchemeCatalogEntry,
        target: File,
        root: File,
        snapshot: SchemeSnapshot,
        files: List<SchemeEntry>,
        tag: String,
        asset: String,
        mode: SyncMode,
        disposition: SchemeSyncApplier.Disposition,
        added: Int,
        modifiedCount: Int = 0,
        cacheFiles: List<File> = emptyList(),
    ) {
        launchTask("释放 ${files.size} 个文件") {
            try {
                val applier = SchemeSyncApplier(target)
                val result = withContext(Dispatchers.IO) {
                    applier.applyFromStaged(
                        sourceRoot = root,
                        entries = files,
                        mode = mode,
                        disposition = disposition,
                        onProgress = { p -> progressCount(p.done, p.total) },
                    )
                }
                finishSync(entry, target, snapshot, tag, result, mode, disposition, added = added, modified = modifiedCount, tag = tag, asset = asset)
            } finally {
                // Release 拉取的 zip 与解压目录用完即删，成功、失败、取消都不留垃圾。
                if (cacheFiles.isNotEmpty()) {
                    withContext(NonCancellable + Dispatchers.IO) {
                        cacheFiles.forEach { it.deleteRecursively() }
                    }
                }
            }
        }
    }

    // ───────────────────────────── 自定义仓库 ─────────────────────────────

    private fun probeCustomRepo() {
        val raw = repoInput.text.toString().trim()
        if (raw.isEmpty()) {
            safeToast("先粘贴仓库链接")
            return
        }
        val host = SchemeHost.detect(raw)
        val repo = SchemeHostClient.normalizeRepo(raw)
        if (repo == null) {
            safeToast("链接格式无法识别，例：https://github.com/owner/repo")
            return
        }
        launchTask("探测 $repo") {
            val probe = withContext(Dispatchers.IO) { client.probeRepo(repo, host) }
            if (probe.candidates.isEmpty()) {
                safeToast("没找到方案根（含 *.schema.yaml 的目录）")
                return@launchTask
            }
            val labels = probe.candidates.map {
                val root = it.root.ifEmpty { "（仓库根）" }
                "$root · default.yaml:${if (it.hasDefault) "有" else "无（用内置共享默认）"} · ${it.schemaIds.size} 个 schema"
            }.toTypedArray()
            dialogBuilder()
                .setTitle("选择方案根（${probe.repo}@${probe.defaultBranch}）")
                .setItems(labels) { _, which ->
                    val candidate = probe.candidates[which]
                    val id = repo.substringAfter('/').ifEmpty { "scheme" }
                    val entry = SchemeCatalogEntry(
                        id = id,
                        name = id,
                        host = probe.host.id,
                        repo = probe.repo,
                        branch = probe.defaultBranch,
                        type = "git",
                        root = candidate.root,
                        synthesizeDefault = !candidate.hasDefault,
                        schemaList = candidate.schemaIds,
                    )
                    customEntry = entry
                    customTargetDir = customTargetDir ?: defaultTarget(entry)
                    customTarget.text = customTargetDir!!.absolutePath
                    probeState.text = "已选：${entry.host}/${entry.repo}@${entry.branch} · 方案根 ${candidate.root.ifEmpty { "（根）" }}"
                    saveCustomSource(entry)
                }
                .setNegativeButton("取消", null)
                .show()
        }
    }

    private fun saveCustomSource(entry: SchemeCatalogEntry) {
        val source = CustomSchemeSource(
            id = entry.id,
            name = entry.name,
            host = entry.host,
            repo = entry.repo,
            branch = entry.branch,
            root = entry.root,
            synthesizeDefault = entry.synthesizeDefault,
            schemaList = entry.schemaList,
        )
        runCatching { CustomSourceStore.add(source) }
        customSources = runCatching { CustomSourceStore.read() }.getOrDefault(customSources)
        renderSavedSources()
        footer.text = "共 ${entries.size} 个内置方案 · ${customSources.size} 个自定义仓库 · 镜像${if (SchemeMirror.isEnabled()) "已开启" else "已关闭"}"
    }

    private fun startCustom() {
        val entry = customEntry ?: run {
            safeToast("先「探测」并选好方案根")
            return
        }
        val target = customTargetDir ?: defaultTarget(entry)
        when (customModes.checkedRadioButtonId) {
            R.id.customModeFresh -> startFresh(entry, target)
            R.id.customModeRelease -> showReleasePicker(entry, target)
            else -> startIncremental(entry, target)
        }
    }

    // ───────────────────────────── 目录与处置方式 ─────────────────────────────

    /** 目标目录非空时先问处置方式，空目录直接写入。 */
    private fun confirmTargetIfNeeded(
        entry: SchemeCatalogEntry,
        target: File,
        onReady: (SchemeSyncApplier.Disposition) -> Unit,
    ) {
        if (!target.isDirectory || SchemeImport.isEmptyDir(target)) {
            onReady(SchemeSyncApplier.Disposition.BACKUP)
            return
        }
        val items = arrayOf(
            "备份后覆盖（先复制到 .backup-时间戳）",
            "直接覆盖（不备份）",
            "清空后覆盖（删现有文件，保留旧的 .backup-*）",
        )
        Timber.d("目标目录非空：%s（%s）", target.absolutePath, items.size)
        val dialog =
            dialogBuilder()
                .setTitle("目标目录非空")
                .setMessage(target.absolutePath)
                .setPositiveButton(items[0]) { _, _ ->
                    Timber.d("处置方式：BACKUP")
                    onReady(SchemeSyncApplier.Disposition.BACKUP)
                }
                .setNeutralButton(items[1]) { _, _ ->
                    Timber.d("处置方式：DIRECT")
                    onReady(SchemeSyncApplier.Disposition.DIRECT)
                }
                .setNegativeButton("取消", null)
                .show()
        dialog.setOnShowListener {
            // 「清空后覆盖」用长按「直接覆盖」触发，避免第三条按钮挤掉取消。
            dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setOnLongClickListener {
                Timber.d("处置方式：CLEAR")
                onReady(SchemeSyncApplier.Disposition.CLEAR)
                true
            }
        }
    }

    // ───────────────────────────── 收尾：清单 / 历史 / 自检 ─────────────────────────────

    private suspend fun finishSync(
        entry: SchemeCatalogEntry,
        target: File,
        snapshot: SchemeSnapshot,
        commit: String,
        result: SchemeSyncApplier.Result,
        mode: SyncMode,
        disposition: SchemeSyncApplier.Disposition,
        added: Int,
        modified: Int,
        tag: String = "",
        asset: String = "",
    ) {
        val failed = result.failures.map { it.path }.toSet()
        val synced = snapshot.entries.keys - failed
        val isReleaseSource = tag.isNotEmpty()
        val source = if (isReleaseSource) {
            SchemeManifestSource(
                type = "release",
                host = entry.host,
                repo = entry.repo,
                branch = "",
                root = "",
                tag = tag,
                asset = asset,
            )
        } else {
            SchemeManifestSource(
                type = "git",
                host = entry.host,
                repo = entry.repo,
                branch = entry.branch,
                root = entry.root,
            )
        }
        val manifest = SchemeManifestStore.build(source, snapshot, lastCommit = commit, files = synced)
        withContext(Dispatchers.IO) {
            SchemeManifestStore.write(target, manifest)
            SchemeUpdateChecker.invalidate()
            SchemeHistoryStore.append(
                target,
                SchemeHistoryStore.newRecord().copy(
                    host = entry.host,
                    repo = entry.repo,
                    branch = entry.branch,
                    root = entry.root,
                    tag = tag,
                    asset = asset,
                    commit = commit,
                    mode = if (mode == SyncMode.OVERWRITE) "overwrite" else "incremental",
                    disposition = disposition.name.lowercase(Locale.US),
                    written = result.written.size,
                    added = added,
                    modified = modified,
                    deleted = result.deleted.size,
                    bytes = result.written.sumOf { snapshot.entries[it]?.size ?: 0L },
                    failures = result.failures.size,
                    backupName = result.backupDir?.name.orEmpty(),
                ),
            )
        }

        val missingDicts = withContext(Dispatchers.IO) { runSelfCheck(target) }
        if (isImportedPackage(target)) {
            withContext(Dispatchers.IO) { preselectSchemas(entry, target) }
        }
        updateSchemeBadge()
        refreshStatusCard()
        showResultDialog(entry, target, snapshot, result, missingDicts, isReleaseSource)
    }

    private fun runSelfCheck(target: File): List<SchemeSelfCheck.Missing> = runCatching {
        if (!SchemeZip.isSchemeRoot(target)) return@runCatching emptyList()
        SchemeSelfCheck.check(target) { file, key ->
            com.osfans.trime.data.theme.LuaThemeBridge.nativeParseYaml(file.absolutePath, key)
        }.missing
    }.getOrElse {
        Timber.w(it, "词库自检失败")
        emptyList()
    }

    /** 只有落在 userDataBaseDir 下的方案包才需要预选 schema。 */
    private fun isImportedPackage(target: File): Boolean =
        target.parentFile?.absolutePath == DataManager.userDataBaseDir.absolutePath

    private fun preselectSchemas(entry: SchemeCatalogEntry, target: File) {
        val customFile = File(target, "default.custom.yaml")
        if (customFile.isFile) return
        val ids = entry.schemaList.ifEmpty { parseSchemaList(File(target, "default.yaml")) }
        if (ids.isEmpty()) return
        PackageSchemaList.write(entry.id, ids)
    }

    // ───────────────────────────── 方案检测修复 ─────────────────────────────

    private fun chooseHealthDir() {
        SchemeDirPicker.show(
            requireContext(),
            onPick = { dir -> runHealthCheck(dir) },
            startDir = currentSchemeTarget(),
            title = "选择要检测的方案目录",
        )
    }

    private fun runHealthCheck(dir: File) {
        launchTask("检测方案…") {
            stageText("扫描 ${dir.name}/ …")
            val report = withContext(Dispatchers.IO) { detectScheme(dir) }
            view?.post { showHealthReport(report) }
        }
    }

    private fun detectScheme(dir: File): SchemeHealth.Report = SchemeChecker.check(
        dir = dir,
        parseYaml = { file, key ->
            runCatching {
                com.osfans.trime.data.theme.LuaThemeBridge.nativeParseYaml(file.absolutePath, key)
            }.getOrNull()
        },
        sharedDir = runCatching { DataManager.sharedDataDir }.getOrNull(),
    )

    private fun showHealthReport(report: SchemeHealth.Report) {
        val context = context ?: return
        val fixRows = mutableListOf<HealthFixRow>()
        val hasFixes = report.fixes.isNotEmpty()
        BambooDialogs.custom(
            context = context,
            title = "方案检测 · ${report.status.label}",
            negative = "关闭",
            positive = if (hasFixes) "应用修复" else null,
            onPositive = if (hasFixes) {
                {
                    val selected = fixRows.mapNotNull { it.selected() }
                    if (selected.isEmpty()) {
                        safeToast("没有勾选任何修复项")
                    } else {
                        report.root?.let { root -> confirmRepair(root, selected) }
                    }
                }
            } else {
                null
            },
        ) { ctx, tk ->
            val column = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            column.addView(buildHealthHeader(ctx, tk, report))
            if (report.items.none { it.severity != SchemeHealth.Severity.INFO }) {
                column.addView(healthBanner(ctx, tk, "没有发现需要处理的问题", tk.success))
            }
            if (report.items.isNotEmpty()) {
                column.addView(healthSection(ctx, tk, "检测结果（${report.items.size}）"))
                report.items.forEach { item -> column.addView(healthItemRow(ctx, tk, item)) }
            }
            if (hasFixes) {
                column.addView(healthSection(ctx, tk, "可修复项（取消勾选可跳过）"))
                report.fixes.forEach { fix -> fixRows += addHealthFixRow(ctx, tk, column, fix) }
            }
            column
        }
    }

    private fun buildHealthHeader(context: Context, tk: SettingsTokens, report: SchemeHealth.Report): View {
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val top = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val statusColor = when (report.status) {
            SchemeHealth.Status.HEALTHY -> tk.success
            SchemeHealth.Status.REPAIRABLE -> tk.warning
            SchemeHealth.Status.BROKEN -> tk.danger
        }
        top.addView(healthChip(context, report.status.label, statusColor))
        val root = report.root
        val detail = if (root == null) {
            "未找到方案根目录"
        } else {
            "${report.schemas.size} 个 schema · 根目录 ${root.name.ifEmpty { root.absolutePath }}"
        }
        top.addView(
            TextView(context).apply {
                text = detail
                textSize = 12f
                setTextColor(tk.textSecondary)
                setPadding(dp(10), 0, 0, 0)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        column.addView(top)
        val counts = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, 0)
        }
        listOf(
            Triple(SchemeHealth.Severity.FATAL, "致命", tk.danger),
            Triple(SchemeHealth.Severity.ERROR, "错误", tk.danger),
            Triple(SchemeHealth.Severity.WARNING, "警告", tk.warning),
            Triple(SchemeHealth.Severity.INFO, "提示", tk.textSecondary),
        ).forEachIndexed { index, (severity, label, color) ->
            val chip = healthChip(context, "$label ${report.count(severity)}", color)
            if (index > 0) {
                chip.layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { marginStart = dp(6) }
            }
            counts.addView(chip)
        }
        column.addView(counts)
        return column
    }

    private fun healthChip(context: Context, label: String, color: Int): TextView {
        val density = context.resources.displayMetrics.density
        return TextView(context).apply {
            text = label
            textSize = 11.5f
            setTextColor(color)
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(
                (9 * density).toInt(),
                (3 * density).toInt(),
                (9 * density).toInt(),
                (3 * density).toInt(),
            )
            background = GradientDrawable().apply {
                setColor((color and 0x00FFFFFF) or 0x26000000)
                cornerRadius = 9f * density
            }
        }
    }

    private fun healthSection(context: Context, tk: SettingsTokens, text: String): TextView =
        TextView(context).apply {
            this.text = text
            textSize = 12f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(tk.textSecondary)
            setPadding(0, dp(14), 0, dp(4))
        }

    private fun healthBanner(context: Context, tk: SettingsTokens, text: String, color: Int): TextView {
        val density = context.resources.displayMetrics.density
        return TextView(context).apply {
            this.text = text
            textSize = 12.5f
            setTextColor(color)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                setColor((color and 0x00FFFFFF) or 0x1F000000)
                cornerRadius = 12f * density
                setStroke(dp(1), tk.divider)
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(12) }
        }
    }

    private fun healthItemRow(context: Context, tk: SettingsTokens, item: SchemeHealth.Item): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            setPadding(0, dp(6), 0, dp(6))
        }
        val color = when (item.severity) {
            SchemeHealth.Severity.FATAL, SchemeHealth.Severity.ERROR -> tk.danger
            SchemeHealth.Severity.WARNING -> tk.warning
            SchemeHealth.Severity.INFO -> tk.textSecondary
        }
        row.addView(healthChip(context, item.severity.label, color))
        val textColumn = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        textColumn.addView(
            TextView(context).apply {
                text = item.message
                textSize = 12.5f
                setTextColor(tk.textPrimary)
                setLineSpacing(dp(2).toFloat(), 1.4f)
            },
        )
        item.file?.name?.takeIf { it.isNotEmpty() }?.let { name ->
            textColumn.addView(
                TextView(context).apply {
                    text = name
                    textSize = 11f
                    setTextColor(tk.textSecondary)
                    setPadding(0, dp(2), 0, 0)
                },
            )
        }
        row.addView(
            textColumn,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8) },
        )
        return row
    }

    private fun addHealthFixRow(
        context: Context,
        tk: SettingsTokens,
        parent: LinearLayout,
        fix: SchemeHealth.Fix,
    ): HealthFixRow {
        val density = context.resources.displayMetrics.density
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = GradientDrawable().apply {
                setColor(tk.chip)
                cornerRadius = 12f * density
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(6) }
        }
        val tint = ColorStateList.valueOf(tk.accent)
        val check = CheckBox(context).apply {
            text = healthFixLabel(fix)
            textSize = 12.5f
            setTextColor(tk.textPrimary)
            buttonTintList = tint
            isChecked = true
        }
        box.addView(check)
        val schemaChecks = mutableListOf<Pair<CheckBox, SchemeHealth.SchemaRef>>()
        if (fix.kind == SchemeHealth.FixKind.CREATE_DEFAULT || fix.kind == SchemeHealth.FixKind.APPEND_TO_LIST) {
            val nested = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(22), 0, 0, 0)
            }
            fix.schemas.forEach { schema ->
                val schemaCheck = CheckBox(context).apply {
                    text = schema.id
                    textSize = 11.5f
                    setTextColor(tk.textSecondary)
                    buttonTintList = tint
                    isChecked = true
                }
                nested.addView(schemaCheck)
                schemaChecks += schemaCheck to schema
            }
            box.addView(nested)
        }
        parent.addView(box)
        return HealthFixRow(fix, check, schemaChecks)
    }

    private fun healthFixLabel(fix: SchemeHealth.Fix): String = when (fix.kind) {
        SchemeHealth.FixKind.CREATE_DEFAULT -> "生成 default.yaml（列出 ${fix.schemas.size} 个 schema）"
        SchemeHealth.FixKind.APPEND_TO_LIST -> "把 ${fix.schemas.size} 个 schema 补进 schema_list"
        SchemeHealth.FixKind.REMOVE_FROM_LIST -> "从 schema_list 移除 ${fix.schemas.size} 个失效项"
        SchemeHealth.FixKind.REMOVE_BOM -> "去掉 ${fix.target.name} 的 UTF-8 BOM"
    }

    private fun confirmRepair(root: File, fixes: List<SchemeHealth.Fix>) {
        launchTask("生成修复预览…") {
            val plan = withContext(Dispatchers.IO) { SchemeRepair.plan(root, fixes) }
            if (plan.isEmpty) {
                safeToast("没有需要写入的内容")
                return@launchTask
            }
            view?.post { showRepairPreview(root, plan) }
        }
    }

    private fun showRepairPreview(root: File, plan: SchemeRepair.Plan) {
        val context = context ?: return
        BambooDialogs.custom(
            context = context,
            title = "修复预览 · ${plan.changes.size} 个文件",
            negative = "取消",
            positive = "写入",
            onPositive = { applyRepair(root, plan) },
        ) { ctx, tk ->
            val density = ctx.resources.displayMetrics.density
            val column = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            column.addView(
                TextView(ctx).apply {
                    text = "将写入 ${plan.changes.size} 个文件；原文件会先备份到 .backup-检测修复-时间戳/"
                    textSize = 12f
                    setTextColor(tk.textSecondary)
                    setLineSpacing(dp(2).toFloat(), 1.4f)
                },
            )
            plan.changes.forEach { change ->
                val created = change.action == SchemeRepair.Action.CREATE
                val header = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(12), 0, dp(6))
                }
                header.addView(
                    TextView(ctx).apply {
                        text = change.file.name
                        textSize = 12.5f
                        setTypeface(typeface, Typeface.BOLD)
                        setTextColor(tk.textPrimary)
                    },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                )
                header.addView(healthChip(ctx, if (created) "新建" else "覆盖", if (created) tk.success else tk.warning))
                column.addView(header)
                column.addView(
                    TextView(ctx).apply {
                        text = change.preview.take(4000)
                        textSize = 11f
                        setTypeface(Typeface.MONOSPACE)
                        setTextColor(tk.textPrimary)
                        setLineSpacing(dp(2).toFloat(), 1.3f)
                        setPadding(dp(10), dp(8), dp(10), dp(8))
                        background = GradientDrawable().apply {
                            setColor(tk.background)
                            cornerRadius = 10f * density
                            setStroke(dp(1), tk.divider)
                        }
                    },
                )
            }
            column
        }
    }

    private fun applyRepair(root: File, plan: SchemeRepair.Plan) {
        launchTask("应用修复…") {
            val result = withContext(Dispatchers.IO) { SchemeRepair.apply(plan) }
            val message = buildString {
                append("写入 ${result.written.size} 个文件")
                if (result.failures.isNotEmpty()) append("，失败 ${result.failures.size} 个")
                result.backupDir?.let { append("；原文件备份在 ${it.name}/") }
            }
            safeToast(message)
            if (result.failures.isNotEmpty()) {
                Timber.w("方案修复失败：${result.failures.joinToString("；")}")
            }
            if (result.written.isNotEmpty() && isUnderUserDataDir(root)) {
                runCatching {
                    val context = requireContext()
                    context.sendBroadcast(Intent(RimeIntentReceiver.ACTION_DEPLOY).setPackage(context.packageName))
                }.onFailure { Timber.w(it, "触发重新部署失败") }
            }
            val report = withContext(Dispatchers.IO) { detectScheme(root) }
            view?.post { showHealthReport(report) }
        }
    }

    private fun isUnderUserDataDir(dir: File): Boolean {
        val base = runCatching { DataManager.userDataBaseDir }.getOrNull() ?: return false
        val rootPath = base.absolutePath
        return dir.absolutePath == rootPath || dir.absolutePath.startsWith(rootPath + File.separator)
    }

    /** 一条可勾选的修复动作；生成/追加时子项是参与写入的 schema。 */
    private class HealthFixRow(
        private val fix: SchemeHealth.Fix,
        private val check: CheckBox,
        private val schemaChecks: List<Pair<CheckBox, SchemeHealth.SchemaRef>>,
    ) {
        fun selected(): SchemeHealth.Fix? {
            if (!check.isChecked) return null
            return when (fix.kind) {
                SchemeHealth.FixKind.CREATE_DEFAULT, SchemeHealth.FixKind.APPEND_TO_LIST -> {
                    val schemas = schemaChecks.filter { it.first.isChecked }.map { it.second }
                    if (schemas.isEmpty()) null else fix.withSchemas(schemas)
                }
                else -> fix
            }
        }
    }

    private fun parseSchemaList(file: File): List<String> {
        if (!file.isFile) return emptyList()
        return runCatching {
            val text = com.osfans.trime.data.theme.LuaThemeBridge.nativeParseYaml(file.absolutePath, "schema_list")
            val array = parseJson.parseToJsonElement(text) as? JsonArray ?: return emptyList()
            array.mapNotNull { element ->
                (element as? JsonObject)
                    ?.get("schema")
                    ?.let { it as? JsonPrimitive }
                    ?.contentOrNull
            }
        }.getOrDefault(emptyList())
    }

    private fun showResultDialog(
        entry: SchemeCatalogEntry,
        target: File,
        snapshot: SchemeSnapshot,
        result: SchemeSyncApplier.Result,
        missingDicts: List<SchemeSelfCheck.Missing>,
        release: Boolean,
    ) {
        val message = buildString {
            append("写入 ${result.written.size} 个文件")
            if (result.deleted.isNotEmpty()) append("，删除 ${result.deleted.size} 个")
            if (result.failures.isNotEmpty()) append("，失败 ${result.failures.size} 个")
            append("。")
            result.backupDir?.let { append("\n旧内容已备份到 ${it.name}") }
            if (missingDicts.isNotEmpty()) {
                append("\n\n缺少词库：")
                missingDicts.take(8).forEach { append("\n· ${it.schemaId} → ${it.dictionary}") }
                if (missingDicts.size > 8) append("\n…共 ${missingDicts.size} 个")
            }
            if (!release && result.failures.isNotEmpty()) {
                append("\n\n可以点下面的「重试失败文件」。")
            }
        }
        val dialog = dialogBuilder()
            .setTitle("完成：${entry.name.ifEmpty { entry.id }}")
            .setMessage(message)
            .setPositiveButton("关闭", null)
        if (isImportedPackage(target)) {
            dialog.setNeutralButton("去方案包管理") { _, _ ->
                findNavController().navigateWithAnim(NavigationRoute.PackageList)
            }
        }
        if (result.failures.isNotEmpty() && !release) {
            dialog.setNegativeButton("重试失败文件") { _, _ ->
                retryFailed(entry, target, snapshot, result.failures.map { it.path })
            }
        }
        dialog.show()
    }

    private fun retryFailed(entry: SchemeCatalogEntry, target: File, snapshot: SchemeSnapshot, paths: List<String>) {
        val entries = paths.mapNotNull { snapshot.entries[it] }
        if (entries.isEmpty()) {
            safeToast("没有可重试的路径")
            return
        }
        launchTask("重试 ${entries.size} 个文件") {
            val applier = SchemeSyncApplier(target)
            val result = withContext(Dispatchers.IO) {
                applier.applyFromGit(
                    entries = entries,
                    kept = 0,
                    kind = snapshot.shaKind,
                    mode = SyncMode.INCREMENTAL,
                    disposition = SchemeSyncApplier.Disposition.DIRECT,
                    download = { file, dest ->
                        client.downloadRaw(
                            ownerRepo = entry.repo,
                            branch = entry.branch,
                            path = prefixOf(entry) + file.path,
                            dest = dest,
                            onProgress = { received, total -> progressBytes(file.path, received, total) },
                            host = entry.hostEnum(),
                        )
                    },
                    onProgress = { p -> progressCount(p.done, p.total) },
                )
            }
            if (result.failures.isEmpty()) {
                safeToast("重试完成")
            } else {
                safeToast("仍有 ${result.failures.size} 个失败")
            }
            updateSchemeBadge()
            refreshStatusCard()
        }
    }

    // ───────────────────────────── 状态卡与工具区 ─────────────────────────────

    private fun refreshStatusCard() {
        // 这里只用到包名和目录，不解析每个 scheme 的显示名，避免主线程走 native YAML
        val pkg = SchemaPackageManager.getActivePackage(parseNames = false)
        if (pkg == null) {
            statusTitle.text = "当前方案：未选择"
            statusSubtitle.text = "先把一个方案拉进「方案目录」，再到方案包管理里切换。"
            setBadges()
            return
        }
        val pkgId = pkg.id
        val dir = File(DataManager.userDataBaseDir, pkgId)
        statusTitle.text = "当前方案：${pkg.name.ifEmpty { pkgId }}（$pkgId）"
        val manifest = SchemeManifestStore.read(dir)
        val latest = SchemeHistoryStore.read(dir).firstOrNull()
        statusSubtitle.text = buildString {
            if (latest != null) {
                append("上次同步 ${humanTime(latest.time)} · ${latest.label}")
                if (latest.commit.isNotEmpty()) append(" · commit ${latest.commit.take(7)}")
            } else if (manifest != null) {
                append("同步于 ${humanTime(manifest.updatedAt)}")
                if (manifest.lastCommit.isNotEmpty()) append(" · commit ${manifest.lastCommit.take(7)}")
            } else {
                append("这个方案不是用方案工具装的，没有同步记录")
            }
        }
        setBadges("正在检查本地改动…" to BadgeTone.SUB)
        val ctx = requireContext()
        viewLifecycleOwner.lifecycleScope.launch {
            val (status, cachedUpdate) = withContext(Dispatchers.IO) {
                val local = manifest?.let { runCatching { SchemeStatus.detect(dir, it) }.getOrNull() }
                // 更新状态：先用 6 小时缓存，没有缓存再联网查一次
                local to runCatching { SchemeUpdateChecker.cached() }.getOrNull()
            }
            if (!isAdded) return@launch
            val badges = mutableListOf<Pair<String, BadgeTone>>()
            when {
                status == null -> Unit
                status.hasChanges -> badges += "⚠ 本地有改动：${status.summary}" to BadgeTone.DANGER
                else -> badges += "✓ 本地与上次同步一致" to BadgeTone.SUCCESS
            }
            updateBadgeOf(cachedUpdate)?.let { badges += it }
            setBadgesWithAction(badges, tapActionFor(cachedUpdate))
            if (cachedUpdate != null) return@launch
            val fresh = runCatching { SchemeUpdateChecker.check(ctx) }.getOrNull() ?: return@launch
            if (!isAdded) return@launch
            updateBadgeOf(fresh)?.let { badge ->
                setBadgesWithAction(badges + badge, tapActionFor(fresh))
            }
        }
    }

    /** 更新状态徽标；没有同步清单就不额外提示（副标题已经说明来路）。 */
    private fun updateBadgeOf(status: SchemeUpdateStatus?): Pair<String, BadgeTone>? =
        when (status) {
            SchemeUpdateStatus.HasUpdate -> "有新版本可用" to BadgeTone.WARN
            SchemeUpdateStatus.UpToDate -> "已是最新" to BadgeTone.SUCCESS
            SchemeUpdateStatus.Unknown -> "待检查" to BadgeTone.SUB
            SchemeUpdateStatus.NoManifest, null -> null
        }

    /** 有新版本时点徽标直接看 diff，省得再找「检查更新」那一行。 */
    private fun tapActionFor(status: SchemeUpdateStatus?): (() -> Unit)? =
        if (status == SchemeUpdateStatus.HasUpdate) fun() { previewActiveDiff() } else null

    /** 状态卡下方的徽标（每个徽标一个独立胶囊 TextView）。 */
    private fun setBadges(vararg badges: Pair<String, BadgeTone>) {
        setBadgesWithAction(badges.toList(), null)
    }

    private fun setBadgesWithAction(
        badges: List<Pair<String, BadgeTone>>,
        onTap: (() -> Unit)? = null,
    ) {
        badgeState.clear()
        badgeState.addAll(badges.filter { it.first.isNotEmpty() })
        badgeTap = onTap
        renderBadges()
    }

    /** 按当前 tokens 重画徽标；主题切换后在 onResume 里复用。 */
    private fun renderBadges() {
        statusBadges.removeAllViews()
        val onTap = badgeTap
        badgeState.forEach { (text, tone) ->
            statusBadges.addView(
                TextView(requireContext()).apply {
                    this.text = text
                    setTextColor(toneColor(tone))
                    textSize = 11f
                    tag = SchemeToolStyle.TAG_CHIP
                    background = style.chip()
                    setPadding(dp(10), dp(4), dp(10), dp(4))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { rightMargin = dp(6) }
                    if (onTap != null) {
                        isClickable = true
                        setOnClickListener { onTap() }
                    }
                },
            )
        }
    }

    private fun toneColor(tone: BadgeTone): Int = when (tone) {
        BadgeTone.SUB -> tokens.textSecondary
        BadgeTone.DANGER -> tokens.danger
        BadgeTone.SUCCESS -> tokens.success
        BadgeTone.WARN -> tokens.warning
    }

    private fun humanTime(iso: String): String {
        if (iso.isEmpty()) return "未知时间"
        return runCatching {
            val parser = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            val date: Date = parser.parse(iso) ?: return iso
            SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(date)
        }.getOrDefault(iso)
    }

    private fun buildToolList() {
        toolList.removeAllViews()
        toolList.addView(toolRow("检查更新", "对比当前方案与远端，列出新增/修改/远端已删") { previewActiveDiff() })
        toolList.addView(toolRow("本地修改检查", "看看哪些文件被手改过或缺失") { checkActiveLocal() })
        toolList.addView(toolRow("同步历史", "最近 30 次拉取的来源、commit、文件数") { showActiveHistory() })
        toolList.addView(toolRow("备份管理", "恢复或删除 .backup-* 备份") { showActiveBackups() })
        toolList.addView(toolRow("导入为方案包", "把「其它目录」里拉好的方案复制进方案目录") { pickImportSource() })
        toolList.addView(toolRow("方案包管理", "切换方案包、勾选 schema、部署") {
            findNavController().navigateWithAnim(NavigationRoute.PackageList)
        })
        toolList.addView(toolRow("刷新内置方案清单", "从 docs/scheme-catalog.json 拉最新清单") { refreshCatalog() })
        val (mirrorTitle, mirrorSubtitle) = mirrorLabels()
        mirrorRow = toolRow(mirrorTitle, mirrorSubtitle, divider = false).also { row ->
            row.setOnClickListener {
                SchemeMirror.setEnabled(!SchemeMirror.isEnabled())
                val (title, subtitle) = mirrorLabels()
                row.setRowText(title, subtitle)
                footer.text = "共 ${entries.size} 个内置方案 · ${customSources.size} 个自定义仓库 · 镜像${if (SchemeMirror.isEnabled()) "已开启" else "已关闭"}"
            }
            toolList.addView(row)
        }
    }

    private fun mirrorLabels(): Pair<String, String> =
        "下载加速（镜像）：${if (SchemeMirror.isEnabled()) "已开启" else "已关闭"}" to
        "GitHub 下载先走 ghfast.top / gh-proxy.com，失败自动回退"

    private fun toolRow(
        title: String,
        subtitle: String,
        divider: Boolean = true,
        onClick: (() -> Unit)? = null,
    ): SchemeToolRowView = SchemeToolRowView(requireContext()).apply {
        setRowText(title, subtitle)
        showDivider(divider)
        style.applyTags(this)
        onClick?.let { block -> setOnClickListener { block() } }
    }

    /** 工具区一行：标题 + 说明 + 右侧箭头 + 底部细分隔线。 */
    private class SchemeToolRowView(
        context: Context,
    ) : LinearLayout(context) {
        private val titleView: TextView
        private val subtitleView: TextView
        private val dividerView: View

        init {
            orientation = VERTICAL
            tag = SchemeToolStyle.TAG_ROW
            isClickable = true
            titleView = TextView(context).apply {
                textSize = 14f
                tag = SchemeToolStyle.TAG_TEXT
            }
            subtitleView = TextView(context).apply {
                textSize = 11f
                tag = SchemeToolStyle.TAG_SUB
                setLineSpacing(dp(2).toFloat(), 1f)
                visibility = GONE
            }
            val texts = LinearLayout(context).apply {
                orientation = VERTICAL
                addView(
                    titleView,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ),
                )
                addView(
                    subtitleView,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ),
                )
            }
            val chevron = TextView(context).apply {
                text = "›"
                textSize = 18f
                tag = SchemeToolStyle.TAG_SUB
                setPadding(dp(8), 0, 0, 0)
            }
            val content = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(13), 0, dp(13))
                addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(
                    chevron,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ),
                )
            }
            dividerView = View(context).apply {
                tag = SchemeToolStyle.TAG_DIVIDER
            }
            addView(
                content,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
            addView(
                dividerView,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)),
            )
        }

        fun setRowText(title: String, subtitle: String) {
            titleView.text = title
            subtitleView.text = subtitle
            subtitleView.visibility = if (subtitle.isEmpty()) GONE else VISIBLE
        }

        fun showDivider(show: Boolean) {
            dividerView.visibility = if (show) VISIBLE else GONE
        }

        private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
    }

    private fun activeEntry(): SchemeCatalogEntry? {
        val id = SchemaPackageManager.activePackageId
        return entries.firstOrNull { it.id == id }
            ?: customSources.firstOrNull { it.id == id }?.toCatalogEntry()
    }

    private fun previewActiveDiff() {
        val entry = activeEntry()
        val pkg = SchemaPackageManager.getActivePackage()
        if (entry == null || pkg == null) {
            safeToast("当前方案不在清单里，无法对比远端")
            return
        }
        val target = File(DataManager.userDataBaseDir, pkg.id)
        launchTask("对比 ${entry.name}") {
            val tree = withContext(Dispatchers.IO) {
                client.fetchTree(entry.repo, entry.branch, entry.root, entry.filter(), entry.hostEnum())
            }
            val local = withContext(Dispatchers.IO) {
                if (target.isDirectory) SchemeSnapshot.fromDirectory(target, tree.snapshot.shaKind, entry.filter()) else null
            }
            val plan = SchemeSyncPlanner.plan(tree.snapshot, local)
            val status = withContext(Dispatchers.IO) {
                SchemeManifestStore.read(target)?.let { SchemeStatus.detect(target, it) }
            }
            val message = buildString {
                append("新增 ${plan.added.size} 个 · 修改 ${plan.modified.size} 个 · 未变化 ${plan.unchanged.size} 个")
                if (plan.removed.isNotEmpty()) append("\n远端已删 ${plan.removed.size} 个")
                if (status?.hasChanges == true) append("\n\n本地有改动：${status.summary}")
            }
            dialogBuilder().setTitle("与远端的差异").setMessage(message).setPositiveButton("知道了", null).show()
        }
    }

    private fun checkActiveLocal() {
        val pkg = SchemaPackageManager.getActivePackage()
        val dir = pkg?.let { File(DataManager.userDataBaseDir, it.id) }
        val manifest = dir?.let { SchemeManifestStore.read(it) }
        if (dir == null || manifest == null) {
            safeToast("当前方案没有同步清单")
            return
        }
        launchTask("检查本地改动") {
            val status = withContext(Dispatchers.IO) { SchemeStatus.detect(dir, manifest) }
            val message = buildString {
                if (!status.hasChanges) {
                    append("本地与上次同步一致。")
                } else {
                    if (status.modified.isNotEmpty()) {
                        append("被修改 ${status.modified.size} 个：\n")
                        status.modified.take(10).forEach { append("· $it\n") }
                    }
                    if (status.missing.isNotEmpty()) {
                        append("\n缺失 ${status.missing.size} 个：\n")
                        status.missing.take(10).forEach { append("· $it\n") }
                    }
                }
            }
            dialogBuilder().setTitle("本地状态").setMessage(message).setPositiveButton("知道了", null).show()
        }
    }

    private fun showActiveHistory() {
        val pkg = SchemaPackageManager.getActivePackage() ?: return
        val records = SchemeHistoryStore.read(File(DataManager.userDataBaseDir, pkg.id))
        if (records.isEmpty()) {
            safeToast("还没有同步记录")
            return
        }
        val labels = records.map { "${humanTime(it.time)} · ${it.label} · ${it.written} 个文件" }.toTypedArray()
        dialogBuilder()
            .setTitle("同步历史")
            .setItems(labels) { _, which -> showHistoryDetail(records[which]) }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun showHistoryDetail(record: com.osfans.trime.data.scheme.SchemeHistoryRecord) {
        val message = buildString {
            append("来源：${record.host}/${record.repo}@${record.branch.ifEmpty { record.tag }}")
            if (record.root.isNotEmpty()) append("\n方案根：${record.root}")
            if (record.asset.isNotEmpty()) append("\n资产：${record.asset}")
            append("\ncommit：${record.commit.ifEmpty { "（Release 包）" }}")
            append("\n方式：${record.mode} · ${record.disposition}")
            append("\n新增 ${record.added} 个 · 修改 ${record.modified} 个 · 删除 ${record.deleted} 个")
            if (record.failures > 0) append("\n失败 ${record.failures} 个")
            if (record.backupName.isNotEmpty()) append("\n备份：${record.backupName}")
        }
        dialogBuilder().setTitle("同步详情").setMessage(message).setPositiveButton("关闭", null).show()
    }

    private fun showActiveBackups() {
        val pkg = SchemaPackageManager.getActivePackage() ?: return
        showBackupsForDir(File(DataManager.userDataBaseDir, pkg.id), pkg.id)
    }

    private fun showBackups(entry: SchemeCatalogEntry, dir: File) = showBackupsForDir(dir, entry.id)

    private fun showBackupsForDir(dir: File, label: String) {
        val backups = SchemeBackups.list(dir)
        if (backups.isEmpty()) {
            safeToast("没有备份")
            return
        }
        val labels = backups.map { "${it.name} · ${it.fileCount} 个文件 · ${formatMb(it.bytes)}" }.toTypedArray()
        dialogBuilder()
            .setTitle("备份（$label）")
            .setItems(labels) { _, which ->
                val backup = backups[which]
                dialogBuilder()
                    .setTitle(backup.name)
                    .setItems(arrayOf("恢复这个备份", "删除这个备份")) { _, action ->
                        if (action == 0) {
                            launchTask("恢复备份") {
                                val saved = withContext(Dispatchers.IO) { SchemeBackups.restore(dir, backup.dir) }
                                safeToast("已恢复；恢复前状态存到 ${saved?.name ?: "（无）"}")
                                updateSchemeBadge()
                                refreshStatusCard()
                            }
                        } else {
                            runCatching { SchemeBackups.delete(dir, backup.dir) }
                            safeToast("已删除")
                        }
                    }
                    .setNegativeButton("取消", null)
                    .show()
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun pickImportSource() {
        SchemeDirPicker.show(
            requireContext(),
            onPick = pick@{ source ->
                if (!source.isDirectory) {
                    safeToast("不是目录")
                    return@pick
                }
            val input = EditText(requireContext()).apply {
                setText(source.name)
                setSingleLine()
            }
            val container = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(48, 24, 48, 0)
                addView(input)
            }
            dialogBuilder()
                .setTitle("导入为方案包")
                .setMessage("把 ${source.name} 复制到方案目录，作为「${source.name}」方案包。")
                .setView(container)
                .setPositiveButton("导入") { _, _ ->
                    val name = input.text.toString().trim()
                    if (name.isEmpty() || name.contains('/') || name.contains('\\')) {
                        safeToast("名字不合法")
                        return@setPositiveButton
                    }
                    launchTask("导入 $name") {
                        withContext(Dispatchers.IO) {
                            SchemeImport.importAsPackage(source, File(DataManager.userDataBaseDir, name))
                        }
                        safeToast("已导入 $name，去方案包管理里切换")
                        reload()
                    }
                }
                .setNegativeButton("取消", null)
                .show()
            },
        )
    }

    // ───────────────────────────── 本地更新源（本地 zip / 本地目录） ─────────────────────────────

    /** 本地更新的目标：默认当前方案目录；用户可改选数据目录下的任意文件夹。 */
    private fun defaultLocalTarget(): File {
        val active = SchemaPackageManager.activePackageId
        val activeDir = active?.let { File(DataManager.userDataBaseDir, it) }
        return if (activeDir != null && activeDir.isDirectory) activeDir else DataManager.userDataBaseDir
    }

    private fun updateLocalTargetText() {
        val dir = localTargetDir ?: defaultLocalTarget()
        localTargetPath.text = dir.absolutePath
        localStartBtn.isEnabled = localSourceDir != null || localZipUri != null
        style.syncEnabledAlpha(localStartBtn)
        localHint.text = when {
            localSourceDir != null ->
                "更新目录：${localSourceDir!!.absolutePath}\n点「开始对比并更新」与上面的方案目录比对，只写入勾选的文件。"
            localZipUri != null ->
                "更新 zip 包：已选择\n点「开始对比并更新」与上面的方案目录比对，只写入勾选的文件。"
            else ->
                "选好方案目录后，点「选择更新目录」或「选择更新 zip 包」挑本地来源，再点「开始对比并更新」；只对比并写入勾选的文件，写入前先备份。"
        }
    }

    private fun pickLocalTargetDir() {
        SchemeDirPicker.show(
            requireContext(),
            onPick = { dir ->
                val root = DataManager.userDataBaseDir.absolutePath
                if (dir.absolutePath != root && !dir.absolutePath.startsWith(root + File.separator)) {
                    safeToast("只能选数据目录下的文件夹")
                } else {
                    localTargetDir = dir
                    updateLocalTargetText()
                }
            },
            startDir = localTargetDir ?: defaultLocalTarget(),
            title = "选择方案目录",
        )
    }

    /** 目标目录所属方案：内置/自定义方案按目录匹配；其它目录按默认过滤规则处理。 */
    private fun entryForDir(dir: File): SchemeCatalogEntry =
        shownEntries.firstOrNull { it.packageDir().absolutePath == dir.absolutePath }
            ?: SchemeCatalogEntry(id = dir.name)

    /** 更新目录来源：只记录来源，点「开始对比并更新」时才比对。 */
    private fun pickLocalDir() {
        SchemeDirPicker.show(
            requireContext(),
            onPick = { source ->
                localSourceDir = source
                localZipUri = null
                updateLocalTargetText()
            },
            title = "选择更新目录",
        )
    }

    /** 本地 zip：挑一个 zip，只记录来源；点「开始对比并更新」时才比对。 */
    private fun launchLocalZipPick() {
        runCatching { pickLocalZipLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) }
            .onFailure { safeToast("没有可用的文件选择器") }
    }

    /** 「开始对比并更新」：按已选来源（目录/zip）与方案目录比对并写入。 */
    private fun startLocalUpdate() {
        val target = localTargetDir ?: defaultLocalTarget().also { localTargetDir = it }
        val sourceDir = localSourceDir
        val zipUri = localZipUri
        val targetPath = runCatching { target.canonicalPath }.getOrDefault(target.absolutePath)
        when {
            sourceDir != null -> {
                val sourcePath = runCatching { sourceDir.canonicalPath }.getOrDefault(sourceDir.absolutePath)
                if (sourcePath == targetPath || sourcePath.startsWith(targetPath + File.separator)) {
                    safeToast("源目录不能是目标目录或其子目录")
                    return
                }
                localSourceDir = null
                updateLocalTargetText()
                startLocalDirUpdate(entryForDir(target), target, sourceDir)
            }
            zipUri != null -> {
                localZipUri = null
                updateLocalTargetText()
                startLocalZipUpdate(zipUri)
            }
            else -> safeToast("先选择更新目录或更新 zip 包")
        }
    }

    /** 本地 zip：复制到缓存 → 只读列表 → 与方案目录比对 → 挑取 → 解压/写入。 */
    private fun startLocalZipUpdate(uri: Uri) {
        val target = localTargetDir ?: defaultLocalTarget().also { localTargetDir = it }
        updateLocalTargetText()
        val entry = entryForDir(target)
        val appContext = requireContext().applicationContext
        val zipDir = File(appContext.cacheDir, "scheme-zips/${entry.id}")
        val stamp = System.currentTimeMillis()
        val zipFile = File(zipDir, "local-$stamp.zip")
        val stagedDir = File(appContext.cacheDir, "scheme-stage/${entry.id}-local-$stamp")
        launchTask("读取本地 zip") {
            var handedOff = false
            try {
                stageText("复制 zip 到缓存…")
                withContext(Dispatchers.IO) {
                    zipDir.mkdirs()
                    appContext.contentResolver.openInputStream(uri)?.use { input ->
                        zipFile.outputStream().use { output -> input.copyTo(output) }
                    } ?: throw IllegalStateException("无法读取所选的 zip 文件")
                }
                stageText("读取包内文件…")
                val entries = withContext(Dispatchers.IO) {
                    SchemeZip.listEntries(zipFile, entry.filter())
                }
                if (entries.isEmpty()) throw IllegalStateException("zip 里没有可同步的文件")
                stageText("对比本地文件…")
                val local = withContext(Dispatchers.IO) {
                    if (target.isDirectory && !SchemeImport.isEmptyDir(target)) {
                        SchemeSnapshot.fromDirectory(target, ShaKind.SHA256, entry.filter())
                    } else {
                        null
                    }
                }
                val sourceEntries = entries.map { SchemeEntry(it.path, it.size, it.sha) }
                val diff = SchemeDiff.compute(sourceEntries, local?.entries)
                if (local != null && diff.none { it.status == DiffStatus.ADDED || it.status == DiffStatus.MODIFIED }) {
                    safeToast("与本地一致，无需更新")
                    return@launchTask
                }
                val selected = if (local == null) {
                    entries.mapTo(LinkedHashSet()) { it.path }
                } else {
                    diff.filter { it.status == DiffStatus.ADDED || it.status == DiffStatus.MODIFIED }
                        .mapTo(LinkedHashSet()) { it.path }
                }
                val host = view ?: return@launchTask
                handedOff = true
                host.post {
                    val ctx = view?.context ?: return@post
                    SchemeTreePicker.show(
                        context = ctx,
                        tree = SchemeSelection.buildTree(sourceEntries),
                        statusOf = { path -> diff.statusLabel(path) },
                        defaultSelected = selected,
                        localTree = local?.let { SchemeSelection.buildTree(it.entries.values) },
                        diff = diff,
                        title = "选择要写入的文件",
                        confirmLabel = "开始写入",
                        onCancel = {
                            viewLifecycleOwner.lifecycleScope.launch {
                                withContext(NonCancellable + Dispatchers.IO) { zipFile.delete() }
                            }
                        },
                    ) { mapping, placement ->
                        startZipStaged(entry, target, zipFile, stagedDir, mapping, placement, "", zipFile.name)
                    }
                }
            } finally {
                if (!handedOff) {
                    withContext(NonCancellable + Dispatchers.IO) {
                        zipFile.delete()
                        stagedDir.deleteRecursively()
                    }
                }
            }
        }
    }

    /** 本地目录：扫描 → 与目标目录比对 → 挑取 → 复制到暂存 → 写入。 */
    private fun startLocalDirUpdate(entry: SchemeCatalogEntry, target: File, sourceDir: File) {
        val appContext = requireContext().applicationContext
        val stagedDir = File(appContext.cacheDir, "scheme-stage/${entry.id}-dir-${System.currentTimeMillis()}")
        launchTask("读取本地目录") {
            var handedOff = false
            try {
                stageText("扫描源目录…")
                val sourceSnapshot = withContext(Dispatchers.IO) {
                    SchemeSnapshot.fromDirectory(sourceDir, ShaKind.SHA256, entry.filter())
                }
                if (sourceSnapshot.entries.isEmpty()) throw IllegalStateException("源目录里没有可同步的文件")
                stageText("对比本地文件…")
                val local = withContext(Dispatchers.IO) {
                    if (target.isDirectory && !SchemeImport.isEmptyDir(target)) {
                        SchemeSnapshot.fromDirectory(target, ShaKind.SHA256, entry.filter())
                    } else {
                        null
                    }
                }
                val sourceEntries = sourceSnapshot.entries.values.toList()
                val diff = SchemeDiff.compute(sourceEntries, local?.entries)
                if (local != null && diff.none { it.status == DiffStatus.ADDED || it.status == DiffStatus.MODIFIED }) {
                    safeToast("与本地一致，无需更新")
                    return@launchTask
                }
                val selected = if (local == null) {
                    sourceEntries.mapTo(LinkedHashSet()) { it.path }
                } else {
                    diff.filter { it.status == DiffStatus.ADDED || it.status == DiffStatus.MODIFIED }
                        .mapTo(LinkedHashSet()) { it.path }
                }
                val host = view ?: return@launchTask
                handedOff = true
                host.post {
                    val ctx = view?.context ?: return@post
                    SchemeTreePicker.show(
                        context = ctx,
                        tree = SchemeSelection.buildTree(sourceEntries),
                        statusOf = { path -> diff.statusLabel(path) },
                        defaultSelected = selected,
                        localTree = local?.let { SchemeSelection.buildTree(it.entries.values) },
                        diff = diff,
                        title = "选择要写入的文件",
                        confirmLabel = "开始写入",
                    ) { mapping, placement ->
                        startDirStaged(entry, target, sourceDir, stagedDir, mapping, placement)
                    }
                }
            } finally {
                if (!handedOff) {
                    withContext(NonCancellable + Dispatchers.IO) {
                        stagedDir.deleteRecursively()
                    }
                }
            }
        }
    }

    /** 把本地目录里勾选的文件按 A/B 映射复制到暂存目录，再走统一的校验与写入。 */
    private fun startDirStaged(
        entry: SchemeCatalogEntry,
        target: File,
        sourceDir: File,
        stagedDir: File,
        mapping: Map<String, String>,
        placement: Placement,
    ) {
        launchTask("准备 ${mapping.size} 个文件") {
            val job = currentCoroutineContext()[Job]
            val checkActive = {
                if (job != null && !job.isActive) throw CancellationException("已取消")
            }
            var handedOff = false
            val cacheFiles = listOf(stagedDir)
            try {
                stageText("复制 ${mapping.size} 个文件…")
                withContext(Dispatchers.IO) {
                    mapping.forEach { (srcPath, destPath) ->
                        checkActive()
                        val src = File(sourceDir, srcPath)
                        if (!src.isFile) throw IllegalStateException("源文件不存在：$srcPath")
                        val dest = File(stagedDir, destPath)
                        dest.parentFile?.mkdirs()
                        src.copyTo(dest, overwrite = true)
                    }
                }
                stageText("计算文件校验…")
                val snapshot = withContext(Dispatchers.IO) {
                    SchemeSnapshot.fromDirectory(
                        root = stagedDir,
                        shaKind = ShaKind.SHA256,
                        filter = SchemeFilter(),
                        checkActive = checkActive,
                    )
                }
                if (snapshot.entries.isEmpty()) throw IllegalStateException("没有复制出任何文件")
                val files = snapshot.entries.values.sortedBy { it.path }
                Timber.d(
                    "本地目录挑取完成：%d 个文件，放置方式 %s，暂存 %s",
                    files.size,
                    placement.displayName,
                    stagedDir.absolutePath,
                )
                val host = view ?: return@launchTask
                handedOff = true
                host.post {
                    confirmTargetIfNeeded(entry, target) { disposition ->
                        applyStaged(
                            entry, target, stagedDir, snapshot, files, "", "本地目录",
                            SyncMode.OVERWRITE, disposition, added = files.size, cacheFiles = cacheFiles,
                        )
                    }
                }
            } finally {
                if (!handedOff) {
                    withContext(NonCancellable + Dispatchers.IO) {
                        stagedDir.deleteRecursively()
                    }
                }
            }
        }
    }

    private fun openDir(dir: File) {
        if (!dir.isDirectory) {
            safeToast("目录不存在：${dir.absolutePath}")
            return
        }
        safeToast(dir.absolutePath)
        requireContext().startActivity(Intent(requireContext(), com.osfans.trime.ui.texteditor.FileBrowserActivity::class.java))
    }

    private fun importDir(entry: SchemeCatalogEntry, dir: File) {
        if (!dir.isDirectory) {
            safeToast("目录不存在")
            return
        }
        val target = File(DataManager.userDataBaseDir, entry.id)
        if (target.exists()) {
            safeToast("方案目录里已经有 ${entry.id}")
            return
        }
        launchTask("导入 ${entry.id}") {
            withContext(Dispatchers.IO) { SchemeImport.importAsPackage(dir, target) }
            safeToast("已导入 ${entry.id}，去方案包管理里切换")
            reload()
        }
    }

    private fun confirmDelete(entry: SchemeCatalogEntry) {
        if (entry.id == SchemaPackageManager.activePackageId) {
            safeToast("这是当前方案包，先去「方案包管理」切到别的包再删")
            return
        }
        dialogBuilder()
            .setTitle("删除方案？")
            .setMessage("会删除 ${entry.packageDir().absolutePath}（含备份与同步清单）。")
            .setPositiveButton("删除") { _, _ ->
                val ok = SchemaPackageManager.deletePackage(entry.id)
                safeToast(if (ok) "已删除" else "删除失败")
                reload()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun refreshCatalog() {
        launchTask("刷新方案清单") {
            val text = withContext(Dispatchers.IO) { client.fetchText(CATALOG_URL, useMirror = true) }
            if (SchemeCatalog.saveCache(text)) {
                safeToast("清单已更新")
                reload()
            } else {
                safeToast("清单格式不对，未保存")
            }
        }
    }

    // ───────────────────────────── 进度与任务 ─────────────────────────────

    private fun launchTask(title: String, block: suspend () -> Unit) {
        if (task?.isActive == true) {
            safeToast("有任务正在进行")
            return
        }
        task = viewLifecycleOwner.lifecycleScope.launch {
            setBusy(true, title)
            try {
                block()
            } catch (e: CancellationException) {
                Timber.d("方案工具任务已取消：$title")
                throw e
            } catch (e: Exception) {
                Timber.w(e, "方案工具任务失败：$title")
                safeToast(e.message ?: "失败")
            } finally {
                setBusy(false, "")
            }
        }
    }

    /**
     * 任务可能在界面关闭后才走到提示逻辑，此时 [requireContext] 会抛
     * IllegalStateException（Fragment not attached to a context），所以统一走这里。
     */
    private fun safeToast(message: String) {
        val ctx = context
        if (ctx != null) {
            ctx.toast(message)
        } else {
            Timber.w("界面已关闭，未显示的提示：%s", message)
        }
    }

    /** 进度遮罩上的「取消」：立即关遮罩并打断网络调用，清理交给任务 finally（不可取消）。 */
    private fun cancelCurrentTask() {
        val job = task
        if (job == null || !job.isActive) {
            setBusy(false, "")
            return
        }
        Timber.d("用户取消方案工具任务")
        client.cancelActiveCalls()
        job.cancel()
        setBusy(false, "")
        safeToast("已取消，正在清理下载缓存")
    }

    /** 清掉上次进程遗留的下载/解压缓存（取消、崩溃或强制退出都可能留下）。 */
    private fun cleanupOldCache() {
        val ctx = context ?: return
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            val removed = File(ctx.cacheDir, "scheme-zips").deleteRecursively()
            File(ctx.cacheDir, "scheme-unzip").deleteRecursively()
            if (removed) Timber.d("已清理方案工具下载缓存")
        }
    }

    private fun setBusy(busy: Boolean, text: String) {
        view?.post {
            busyOverlay.visibility = if (busy) View.VISIBLE else View.GONE
            busyCancel.visibility = if (busy) View.VISIBLE else View.GONE
            busyCancel.isEnabled = busy
            busyProgress.isIndeterminate = busy && text.isNotEmpty()
            if (busy) {
                busyProgress.progress = 0
                busyText.text = text
                downloadStartedAt = 0L
                lastProgressAt = 0L
                lastProgressBytes = 0L
            }
        }
    }

    /** 下载/解压阶段切换文案，避免一直停在「下载 xxx」。 */
    private fun stageText(text: String) {
        view?.post { busyText.text = text }
    }

    private fun progressCount(done: Int, total: Int) {
        if (total <= 0) return
        view?.post {
            busyProgress.isIndeterminate = false
            busyProgress.progress = (done * 100 / total).coerceIn(0, 100)
            busyText.text = "写入文件 $done / $total"
        }
    }

    private fun progressBytes(path: String, received: Long, total: Long) {
        val now = SystemClock.elapsedRealtime()
        if (downloadStartedAt == 0L) downloadStartedAt = now
        view?.post {
            // 速度每 300ms 采样一次，避免频繁刷新导致文案抖动。
            var speed = 0L
            if (now - lastProgressAt >= 300 && lastProgressAt > 0) {
                speed = (received - lastProgressBytes) * 1000 / (now - lastProgressAt)
                lastProgressAt = now
                lastProgressBytes = received
            } else if (lastProgressAt == 0L) {
                lastProgressAt = now
                lastProgressBytes = received
            }
            val speedText = if (speed > 0) " · ${formatMb(speed)}/s" else ""
            busyText.text = if (total > 0) {
                busyProgress.isIndeterminate = false
                busyProgress.progress = (received * 100 / total).coerceIn(0, 100).toInt()
                "下载 ${formatMb(received)} / ${formatMb(total)}（${received * 100 / total}%）$speedText"
            } else {
                "下载 ${formatMb(received)}$speedText"
            }
        }
    }

    private fun dialogBuilder(): AlertDialog.Builder = requireContext().buildDialog()

    /** Release 列表的一行：版本头，或该版本的一个 zip 资产。 */
    private sealed class ReleaseRow {
        class Header(val release: SchemeHostClient.ReleaseInfo) : ReleaseRow()
        class Asset(val release: SchemeHostClient.ReleaseInfo, val asset: SchemeHostClient.AssetInfo) : ReleaseRow()
    }

    /** 两套 viewType 的小适配器：版本头（日期分组）+ 资产行。 */
    private class ReleaseListAdapter(
        private val context: Context,
        private val rows: List<ReleaseRow>,
        private val onClick: (ReleaseRow) -> Unit,
    ) : BaseAdapter() {
        override fun getCount(): Int = rows.size
        override fun getItem(position: Int): ReleaseRow = rows[position]
        override fun getItemId(position: Int): Long = position.toLong()
        override fun getItemViewType(position: Int): Int = if (rows[position] is ReleaseRow.Header) 0 else 1
        override fun getViewTypeCount(): Int = 2

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = rows[position]
            val view = when (row) {
                is ReleaseRow.Header ->
                    (convertView ?: inflate(parent, R.layout.item_release_header))
                        .also { bindHeader(it, row.release) }
                is ReleaseRow.Asset ->
                    (convertView ?: inflate(parent, R.layout.item_release_asset))
                        .also { bindAsset(it, row.asset) }
            }
            view.setOnClickListener { onClick(row) }
            return view
        }

        private fun inflate(parent: ViewGroup, layout: Int): View =
            LayoutInflater.from(context).inflate(layout, parent, false)

        private fun bindHeader(view: View, release: SchemeHostClient.ReleaseInfo) {
            view.findViewById<TextView>(R.id.releaseDate).text = releaseDate(release.publishedAt)
            view.findViewById<TextView>(R.id.releaseTag).text = release.tag
            view.findViewById<TextView>(R.id.releaseName).text = release.name.ifEmpty { release.tag }
            view.findViewById<TextView>(R.id.releaseCount).text = "${release.zipAssets.size} 个包"
        }

        private fun bindAsset(view: View, asset: SchemeHostClient.AssetInfo) {
            view.findViewById<TextView>(R.id.assetName).text = asset.name
            view.findViewById<TextView>(R.id.assetSize).text = formatMb(asset.size)
        }
    }

    private companion object {
        const val CATALOG_URL = "https://raw.githubusercontent.com/renwei0416-maker/BambooIME/main/docs/scheme-catalog.json"
    }
}

/** 从 ISO-8601（如 2024-05-01T12:34:56Z）取日期部分；取不到时显示「日期未知」。 */
private fun releaseDate(iso: String): String {
    val date = iso.take(10)
    return if (date.length == 10 && date[4] == '-' && date[7] == '-') date else "日期未知"
}

/** 体积文案：与页面里其他大小提示保持一致。 */
private fun formatMb(bytes: Long): String = when {
    bytes <= 0 -> "0 MB"
    bytes >= 1024L * 1024 * 1024 -> String.format(Locale.US, "%.1f GB", bytes / 1024.0 / 1024 / 1024)
    bytes >= 1024L * 1024 -> String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024)
    else -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
}
