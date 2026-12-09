/*
 * SPDX-License-Identifier: GPL-3.0-only
 */

package com.osfans.trime.ui.main.settings

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.Menu
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.lifecycle.lifecycleScope
import com.osfans.trime.R
import com.osfans.trime.data.packaging.PackageSchemaList
import com.osfans.trime.data.packaging.PackageStateManager
import com.osfans.trime.data.packaging.SchemaPackage
import com.osfans.trime.data.packaging.SchemaPackageManager
import com.osfans.trime.data.theme.ThemeManager
import com.osfans.trime.ui.common.SettingsTokens
import com.osfans.trime.ui.common.SettingsTokensResolver
import com.osfans.trime.ui.common.buildDialog
import com.osfans.trime.util.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * 「方案包管理」页（P5 重做，原地展开）。
 *
 * 旧版每行只有 `包名 (已启用/总数)` + 两个大按钮，点整行弹出多选对话框并**顺带切包**，
 * 用户看不出「勾选=启用」还是「勾选=切换」。新版把两层语义拆开：
 *  - 点包名行 → 原地展开包内方案列表；
 *  - 方案行右侧开关 = 该方案是否启用（写该包的 schema_list）；
 *  - 点方案行 = 把该方案设为当前输入方案（必要时自动切到该包）。
 */
class PackageListFragment : ProgressFragment() {
    private lateinit var container: LinearLayout
    private var packages: List<SchemaPackage> = emptyList()
    private var enabledIds: Map<String, Set<String>> = emptyMap()
    private var activeSchemaId: String? = null
    private val expanded = mutableSetOf<String>()
    private var busy = false

    override suspend fun initialize(): View {
        val ctx = requireContext()
        val tokens = SettingsTokensResolver.resolve(ctx)
        container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }
        val scroll = ScrollView(ctx).apply {
            isFillViewport = true
            setBackgroundColor(tokens.background)
            clipToPadding = false
            setPadding(dp(18f), dp(10f), dp(18f), dp(28f))
            addView(container, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        refresh()
        return scroll
    }

    // ------------------------------------------------------------------ data

    private fun refresh() {
        lifecycleScope.launch {
            // 第一屏只枚举目录、不解析方案名：包多、方案多时也能立刻出页面
            val (fastPackages, fastEnabled) = withContext(Dispatchers.IO) {
                SchemaPackageManager.readSnapshot(parseNames = false)
            }
            if (!isAdded || !::container.isInitialized) return@launch
            packages = fastPackages
            enabledIds = fastEnabled
            render()

            // 当前方案要等引擎就绪，放到后台，不挡首屏
            lifecycleScope.launch {
                val current = withContext(Dispatchers.IO) {
                    runCatching { rime.runOnReady { selectedSchemaId() } }.getOrNull()
                }
                if (!isAdded || current == null || current == activeSchemaId) return@launch
                activeSchemaId = current
                render()
            }

            // 第二遍补方案显示名（每个 .schema.yaml 都要 native YAML 解析），完成后原地重绘
            val (named, namedEnabled) = withContext(Dispatchers.IO) {
                SchemaPackageManager.readSnapshot(parseNames = true)
            }
            if (!isAdded) return@launch
            packages = named
            enabledIds = namedEnabled
            render()
        }
    }

    // ------------------------------------------------------------------ render

    private fun render() {
        if (!::container.isInitialized) return
        val ctx = requireContext()
        val tokens = SettingsTokensResolver.resolve(ctx)
        container.removeAllViews()

        val activePkgId = SchemaPackageManager.activePackageId
        val activePkgName = packages.firstOrNull { it.id == activePkgId }?.name ?: activePkgId
        val activeSchemaName = packages
            .firstOrNull { it.id == activePkgId }
            ?.schemas
            ?.firstOrNull { it.id == activeSchemaId }
            ?.name
            ?: activeSchemaId.orEmpty()
        val totalEnabled = packages.sumOf { enabledIds[it.id]?.size ?: 0 }

        container.addView(statusCard(activePkgName, activeSchemaName, totalEnabled, tokens))
        container.addView(hintText("打开开关＝该方案在输入法中可用；点方案＝切换为当前输入方案。", tokens), topMargin(12f))

        if (packages.isEmpty()) {
            container.addView(hintText("没有发现方案包。先在「进阶 › 方案包下载」里装一个。", tokens), topMargin(16f))
            return
        }

        packages.forEachIndexed { index, pkg ->
            container.addView(packageCard(pkg, tokens), topMargin(if (index == 0) 10f else 8f))
        }

        container.addView(
            hintText("每个包各自保存一份启用清单；切换当前方案会立即生效。", tokens),
            topMargin(14f),
        )
    }

    private fun statusCard(
        pkgName: String,
        schemaName: String,
        totalEnabled: Int,
        tokens: SettingsTokens,
    ): View {
        val card = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBackground(tokens.card, 14f, tokens.divider)
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
        }
        card.addView(label("当前使用", 11.5f, tokens.textSecondary))
        card.addView(label("$pkgName · ${schemaName.ifBlank { "未启用方案" }}", 17f, tokens.textPrimary, bold = true), topMargin(3f))
        card.addView(
            label(
                "${packages.size} 个方案包 · 已启用 $totalEnabled 个方案",
                12f,
                tokens.textSecondary,
            ),
            topMargin(5f),
        )
        return card
    }

    private fun packageCard(pkg: SchemaPackage, tokens: SettingsTokens): View {
        val ctx = requireContext()
        val active = pkg.id == SchemaPackageManager.activePackageId
        val enabled = enabledIds[pkg.id] ?: emptySet()
        val isExpanded = pkg.id in expanded

        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBackground(tokens.card, 14f, tokens.divider)
            clipToOutline = true
        }

        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), dp(13f), dp(14f), dp(13f))
            foreground = rippleMask(14f)
            isClickable = true
            isFocusable = true
            setOnClickListener { toggleExpanded(pkg.id) }
        }
        val column = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val titleRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(label(pkg.name, 15f, tokens.textPrimary, bold = true))
        if (active) {
            titleRow.addView(badge("使用中", tokens), startMargin(8f))
        }
        column.addView(titleRow)
        column.addView(
            label("${pkg.schemas.size} 个方案 · 已启用 ${enabled.size} 个", 12f, tokens.textSecondary),
            topMargin(3f),
        )
        header.addView(column, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(label(if (isExpanded) "▾" else "▸", 13f, tokens.textSecondary))
        val more = label("⋯", 20f, tokens.textSecondary).apply {
            gravity = Gravity.CENTER
            setPadding(dp(10f), 0, dp(10f), 0)
            isClickable = true
            setOnClickListener { showPackageMenu(it, pkg) }
        }
        header.addView(more)
        card.addView(header)

        if (isExpanded) {
            if (pkg.schemas.isEmpty()) {
                card.addView(hairline(tokens))
                card.addView(
                    hintText("这个包里还没有方案（缺 .schema.yaml）。", tokens).apply {
                        setPadding(dp(16f), dp(10f), dp(16f), dp(10f))
                    },
                )
            } else {
                pkg.schemas.forEach { schema ->
                    card.addView(hairline(tokens))
                    card.addView(schemaRow(pkg, schema.id, schema.name.ifEmpty { schema.id }, schema.id in enabled, tokens))
                }
            }
        }
        return card
    }

    private fun schemaRow(
        pkg: SchemaPackage,
        schemaId: String,
        title: String,
        enabled: Boolean,
        tokens: SettingsTokens,
    ): View {
        val ctx = requireContext()
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), dp(10f), dp(14f), dp(10f))
            foreground = rippleMask(14f)
            isClickable = true
            isFocusable = true
            setOnClickListener { useSchema(pkg, schemaId) }
        }
        val column = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val titleRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(label(title, 14.5f, tokens.textPrimary))
        val isCurrent = pkg.id == SchemaPackageManager.activePackageId && schemaId == activeSchemaId
        if (isCurrent) {
            titleRow.addView(badge("当前", tokens), startMargin(8f))
        }
        column.addView(titleRow)
        column.addView(label(schemaId, 11.5f, tokens.textSecondary), topMargin(2f))
        row.addView(column, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val switch = SwitchCompat(ctx).apply {
            isChecked = enabled
            thumbTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(tokens.accent, if (tokens.isDark) 0xFF6E7773.toInt() else 0xFFC9D1CC.toInt()),
            )
            trackTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(withAlpha(tokens.accent, 0.55f), if (tokens.isDark) 0xFF333A38.toInt() else 0xFFDDE4DF.toInt()),
            )
            setOnCheckedChangeListener { _, checked ->
                if (busy) return@setOnCheckedChangeListener
                val current = enabledIds[pkg.id] ?: emptySet()
                val next = if (checked) current + schemaId else current - schemaId
                if (next.isEmpty()) {
                    isChecked = true
                    requireContext().toast("至少要保留一个已启用的方案")
                    return@setOnCheckedChangeListener
                }
                setEnabledSchemas(pkg, next)
            }
        }
        row.addView(switch, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return row
    }

    // ---------------------------------------------------------------- actions

    private fun toggleExpanded(pkgId: String) {
        if (!expanded.add(pkgId)) expanded.remove(pkgId)
        render()
    }

    private fun showPackageMenu(anchor: View, pkg: SchemaPackage) {
        val menu = PopupMenu(requireContext(), anchor)
        menu.menu.add(Menu.NONE, 1, 0, R.string.package_rename)
        menu.menu.add(Menu.NONE, 2, 1, R.string.delete)
        menu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> {
                    showRenameDialog(pkg)
                    true
                }
                2 -> {
                    showDeleteDialog(pkg)
                    true
                }
                else -> false
            }
        }
        menu.show()
    }

    private fun showRenameDialog(pkg: SchemaPackage) {
        val editText = EditText(requireContext()).apply { setText(pkg.name) }
        val layout = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20f), dp(6f), dp(20f), 0)
            addView(editText)
        }
        requireContext().buildDialog(R.string.package_rename)
            .setView(layout)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val newName = editText.text.toString().trim()
                if (newName.isEmpty()) return@setPositiveButton
                PackageStateManager.setCustomName(pkg.id, newName)
                packages = packages.map { if (it.id == pkg.id) it.copy(name = newName) else it }
                render()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showDeleteDialog(pkg: SchemaPackage) {
        if (pkg.id == SchemaPackageManager.activePackageId) {
            requireContext().toast("正在使用这个包，先切到别的包再删")
            return
        }
        requireContext().buildDialog(R.string.delete)
            .setMessage(getString(R.string.package_confirm_delete, pkg.name))
            .setPositiveButton(R.string.delete) { _, _ ->
                lifecycleScope.launch {
                    val ok = withContext(Dispatchers.IO) { SchemaPackageManager.deletePackage(pkg.id) }
                    if (!ok) requireContext().toast("删除失败")
                    refresh()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun setEnabledSchemas(pkg: SchemaPackage, ids: Set<String>) {
        if (busy) return
        busy = true
        lifecycleScope.launch {
            try {
                val ok = withContext(Dispatchers.IO) { PackageSchemaList.write(pkg.id, ids.toList()) }
                if (!ok) {
                    requireContext().toast("写入方案列表失败")
                    return@launch
                }
                // 当前包改了启用清单：若当前方案被关掉，切到剩下的第一个
                if (pkg.id == SchemaPackageManager.activePackageId) {
                    val current = runCatching { rime.runOnReady { selectedSchemaId() } }.getOrNull()
                    if (current == null || current !in ids) {
                        val next = ids.first()
                        runCatching { rime.runOnReady { selectSchema(next) } }
                            .onFailure { Timber.w(it, "PackageList: selectSchema failed") }
                        activeSchemaId = next
                    }
                }
                enabledIds = enabledIds.toMutableMap().apply { put(pkg.id, ids) }
                render()
            } finally {
                busy = false
            }
        }
    }

    private fun useSchema(pkg: SchemaPackage, schemaId: String) {
        val enabled = enabledIds[pkg.id] ?: emptySet()
        if (schemaId !in enabled) {
            // 点了一个没启用的方案：先写进该包启用清单，再切过去
            setEnabledAndSelect(pkg, enabled + schemaId, schemaId)
        } else {
            selectSchemaNow(pkg, schemaId)
        }
    }

    private fun setEnabledAndSelect(pkg: SchemaPackage, ids: Set<String>, schemaId: String) {
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) { PackageSchemaList.write(pkg.id, ids.toList()) }
            if (!ok) {
                requireContext().toast("写入方案列表失败")
                return@launch
            }
            enabledIds = enabledIds.toMutableMap().apply { put(pkg.id, ids) }
            selectSchemaNow(pkg, schemaId)
        }
    }

    private fun selectSchemaNow(pkg: SchemaPackage, schemaId: String) {
        lifecycleScope.launch {
            val switched = runCatching {
                rime.runOnReady {
                    if (SchemaPackageManager.activePackageId != pkg.id) switchPackage(pkg.id)
                    selectSchema(schemaId)
                }
            }.onFailure {
                Timber.w(it, "PackageList: switch/select failed")
                requireContext().toast("切换失败，稍后再试")
            }
            if (switched.isFailure) return@launch
            PackageStateManager.updateSchemaAndTheme(
                pkg.id,
                lastSchemaId = schemaId,
                lastThemeId = ThemeManager.prefs.selectedTheme.getValue(),
            )
            activeSchemaId = schemaId
            render()
        }
    }

    // ------------------------------------------------------------------ views

    private fun cardBackground(fill: Int, radiusDp: Float, stroke: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dpf(radiusDp)
            setStroke(dp(1f).coerceAtLeast(1), stroke)
        }

    private fun rippleMask(radiusDp: Float): RippleDrawable =
        RippleDrawable(
            ColorStateList.valueOf(0x1410181E),
            null,
            GradientDrawable().apply {
                setColor(0xFFFFFFFF.toInt())
                cornerRadius = dpf(radiusDp)
            },
        )

    private fun badge(text: String, tokens: SettingsTokens): TextView =
        label(text, 10.5f, tokens.accent, bold = true).apply {
            background = GradientDrawable().apply {
                setColor(withAlpha(tokens.accent, 0.14f))
                cornerRadius = dpf(9f)
            }
            setPadding(dp(7f), dp(2f), dp(7f), dp(2f))
        }

    private fun label(text: String, sizeSp: Float, color: Int, bold: Boolean = false): TextView =
        TextView(requireContext()).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
            setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }

    private fun hintText(text: String, tokens: SettingsTokens): TextView =
        label(text, 12f, tokens.textSecondary).apply {
            setPadding(dp(4f), 0, dp(4f), 0)
            alpha = 0.9f
            setLineSpacing(0f, 1.2f)
        }

    private fun hairline(tokens: SettingsTokens): View =
        View(requireContext()).apply {
            setBackgroundColor(tokens.divider)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(1f).coerceAtLeast(1),
            ).apply {
                marginStart = dp(16f)
                marginEnd = dp(16f)
            }
        }

    private fun topMargin(dpValue: Float): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(dpValue)
        }

    private fun startMargin(dpValue: Float): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(dpValue)
        }

    private fun dp(value: Float): Int = dpf(value).toInt()

    private fun dpf(value: Float): Float = value * resources.displayMetrics.density

    private fun withAlpha(color: Int, alpha: Float): Int {
        val a = (alpha.coerceIn(0f, 1f) * 255).toInt()
        return (color and 0x00FFFFFF) or (a shl 24)
    }
}
