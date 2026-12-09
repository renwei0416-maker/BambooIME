/*
 * SPDX-FileCopyrightText: 2026 BambooIME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main.settings

import com.osfans.trime.ui.common.BambooCategoryPreference

import android.os.Bundle
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceScreen
import com.osfans.trime.R
import com.osfans.trime.actions.bamboo.BambooPrefs
import com.osfans.trime.actions.glossary.GlossaryPrefs
import com.osfans.trime.actions.wanxiang.WanxiangPrefs
import com.osfans.trime.ui.main.NavigationRoute
import com.osfans.trime.util.navigateWithAnim
import androidx.navigation.fragment.findNavController
import com.osfans.trime.ui.common.BambooClick
import com.osfans.trime.data.prefs.MemoryPrefs
import com.osfans.trime.util.memory.IdleReclaimer
import com.osfans.trime.ui.common.BambooSwitch
import com.osfans.trime.ui.common.addDelegateRestoreAll
import com.osfans.trime.ui.common.PaddingPreferenceFragment
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.doAfterTextChanged
import android.text.InputType
import android.widget.EditText
import android.widget.Toast
import android.widget.FrameLayout

/**
 * 「其它扩展功能设置」：面板行为、键盘形态与几个零散开关。
 *
 * 这些不属于「万象拼音」（方案包、编码方案那些），也不属于某个具体模块，
 * 单独放一页；以后面板上加东西也往这里添。
 */
class PanelQuickFragment : PaddingPreferenceFragment() {
    override fun onCreatePreferences(
        savedInstanceState: Bundle?,
        rootKey: String?,
    ) {
        preferenceScreen = preferenceManager.createPreferenceScreen(requireContext()).also {
            buildScreen(it)
        }
    }

    private fun buildScreen(screen: PreferenceScreen) {
        val context = requireContext()

        screen.addBambooCategory("键盘", "换输入框时用不用恢复你上次的键盘") {
            addPreference(
                BambooSwitch(context).apply {
                    key = "restore_keyboard"
                    title = "进输入框时恢复键盘"
                    isChecked = WanxiangPrefs.restoreKeyboard
                    summary =
                        if (WanxiangPrefs.restoreKeyboard) {
                            "开：换输入框后还停在上面选的形态（以及你上次手动切的键盘）"
                        } else {
                            "关：不干预，手动切了就一直手动"
                        }
                    isIconSpaceReserved = false
                    setOnPreferenceChangeListener { _, newValue ->
                        WanxiangPrefs.restoreKeyboard = newValue as Boolean
                        refreshScreen()
                        true
                    }
                    onRestore = {
                        WanxiangPrefs.restoreKeyboard = true
                        refreshScreen()
                    }
                },
            )
            // 「按方案记忆」是上面那个开关的补充：万象三套方案一直会记，
            // 这个开关只决定 rime-ice / 自建方案这类「不像万象」的方案要不要各记各的。
            addPreference(
                BambooSwitch(context).apply {
                    key = "remember_keyboard_per_schema"
                    title = "每个方案记住键盘布局"
                    isChecked = WanxiangPrefs.rememberKeyboardPerSchema
                    summary = "开：所有方案都保持切换的键盘布局。关：收起后下次切回默认键盘。"
                    isIconSpaceReserved = false
                    setOnPreferenceChangeListener { _, newValue ->
                        WanxiangPrefs.rememberKeyboardPerSchema = newValue as Boolean
                        refreshScreen()
                        true
                    }
                    onRestore = {
                        WanxiangPrefs.rememberKeyboardPerSchema = true
                        refreshScreen()
                    }
                },
            )
        }

        screen.addBambooCategory("面板", "长按「切换键」弹什么；主题显式绑定长按时以主题为准") {}
        screen.addPreference(
            BambooSwitch(context).apply {
                key = "panel_long_press"
                title = "长按切换键打开面板"
                isChecked = WanxiangPrefs.panelOnLongPress
                summary =
                    if (WanxiangPrefs.panelOnLongPress) {
                        "开＝长按中英键弹「键盘与方案」，单击仍切中英；" +
                            "四排七键 / 辅助码提示 / 小鹤 已固定长按开面板，不受此开关影响"
                    } else {
                        "关＝长按弹主题自带的那排键盘；四排七键 / 辅助码提示 / 小鹤 仍固定开面板"
                    }
                isIconSpaceReserved = false
                setOnPreferenceChangeListener { _, newValue ->
                    WanxiangPrefs.panelOnLongPress = newValue as Boolean
                    refreshScreen()
                    true
                }
                onRestore = {
                    WanxiangPrefs.panelOnLongPress = true
                    refreshScreen()
                }
            },
        )
        screen.addPreference(
            BambooSwitch(context).apply {
                key = "panel_actions"
                title = "面板显示功能入口"
                isChecked = WanxiangPrefs.panelShowActions
                summary = "第三排：手写、拍照、AI 模式、外语学习、剪贴板"
                isIconSpaceReserved = false
                setOnPreferenceChangeListener { _, newValue ->
                    WanxiangPrefs.panelShowActions = newValue as Boolean
                    true
                }
                onRestore = {
                    WanxiangPrefs.panelShowActions = true
                    refreshScreen()
                }
            },
        )

        screen.addBambooCategory("快捷码", "打在编码里、以分号结束即生效") {}
        screen.addPreference(
            BambooClick(context).apply {
                key = "codes_overview"
                title = "全部快捷码"
                summary = "看看现在都能打哪些码"
                isIconSpaceReserved = false
                setOnPreferenceClickListener {
                    showCodes()
                    true
                }
            },
        )
        screen.addPreference(
            BambooClick(context).apply {
                key = "reset_first_hint"
                title = "重新显示首次提示"
                summary = "把「还没配好」那张提示卡的状态清掉，切回键盘会再弹一次"
                isIconSpaceReserved = false
                setOnPreferenceClickListener {
                    WanxiangPrefs.resetHint()
                    toast("已重置，切回键盘会再弹一次")
                    refreshScreen()
                    true
                }
            },
        )
    
        buildMemorySection(screen)
        screen.addDelegateRestoreAll {
            // 公共收集不认 ValueSliderPreference（保留时长）；「键盘」分类里的两行重复写回是幂等的
            WanxiangPrefs.restoreKeyboard = true
            WanxiangPrefs.rememberKeyboardPerSchema = true
            MemoryPrefs.keepAliveMinutes = MemoryPrefs.KEEP_ALIVE_DEFAULT
            refreshScreen()
        }
}

    /** 内存占用：空闲后释放语音/手写/识图三个模型。 */
    private fun buildMemorySection(screen: PreferenceScreen) {
        val context = requireContext()
        screen.addBambooCategory(
            "内存占用",
            "只影响语音、手写、拍照识字这三个模型；方案词库和主题不受影响",
        ) {}

        screen.addPreference(
            BambooSwitch(context).apply {
                key = "memory_idle_release"
                title = "空闲后释放模型"
                isChecked = MemoryPrefs.idleRelease
                summary =
                    if (MemoryPrefs.idleRelease) {
                        "开（默认）＝一段时间不用就把模型从内存里放掉，下次用再加载"
                    } else {
                        "关＝一直常驻内存（随点随用，但占用更多）"
                    }
                isIconSpaceReserved = false
                setOnPreferenceChangeListener { _, newValue ->
                    MemoryPrefs.idleRelease = newValue as Boolean
                    refreshScreen()
                    true
                }
                onRestore = {
                    MemoryPrefs.idleRelease = true
                    refreshScreen()
                }
            },
        )

        val keepAlive =
            ValueSliderPreference(context).apply {
                key = "memory_keep_alive"
                title = "保留时长"
                description = "空闲多久才释放模型"
                unit = " 分钟"
                min = MemoryPrefs.KEEP_ALIVE_MIN
                max = MemoryPrefs.KEEP_ALIVE_MAX
                seekBarIncrement = 1
                defaultValue = MemoryPrefs.KEEP_ALIVE_DEFAULT
                isPersistent = false
                isEnabled = MemoryPrefs.idleRelease
                value = MemoryPrefs.keepAliveMinutes
                refreshSummary()
                setOnPreferenceChangeListener { _, newValue ->
                    MemoryPrefs.keepAliveMinutes = newValue as Int
                    refreshSummary()
                    true
                }
            }
        keepAlive.onRestore = {
            MemoryPrefs.keepAliveMinutes = MemoryPrefs.KEEP_ALIVE_DEFAULT
            keepAlive.value = MemoryPrefs.KEEP_ALIVE_DEFAULT
            keepAlive.refreshSummary()
        }
        screen.addPreference(keepAlive)

        screen.addPreference(
            BambooSwitch(context).apply {
                key = "memory_voice_pin"
                title = "语音模型常驻"
                isChecked = MemoryPrefs.voicePinned
                summary =
                    if (MemoryPrefs.voicePinned) {
                        "开＝语音不参与空闲释放（下次提住就能说，代价是常驻内存）"
                    } else {
                        "关（默认）＝语音也按上面的保留时长释放"
                    }
                isIconSpaceReserved = false
                setOnPreferenceChangeListener { _, newValue ->
                    MemoryPrefs.voicePinned = newValue as Boolean
                    refreshScreen()
                    true
                }
                onRestore = {
                    MemoryPrefs.voicePinned = false
                    refreshScreen()
                }
            },
        )

        screen.addPreference(
            BambooClick(context).apply {
                key = "memory_release_now"
                title = "立即释放一次"
                summary = heldSummary()
                isIconSpaceReserved = false
                setOnPreferenceClickListener {
                    val done = IdleReclaimer.releaseAll(ignorePinned = true)
                    toast(if (done.isEmpty()) "当前没有需要释放的模型" else "已释放：" + done.joinToString("、"))
                    refreshScreen()
                    true
                }
            },
        )

        screen.addPreference(
            BambooClick(context).apply {
                key = "memory_status"
                title = "进程内存占用"
                summary = processMemorySummary()
                isIconSpaceReserved = false
                isSelectable = false
            },
        )

        screen.addPreference(modelRow(context, "memory_model_voice", "voice", "语音模型"))
        screen.addPreference(modelRow(context, "memory_model_handwriting", "handwriting", "手写模型"))
        screen.addPreference(modelRow(context, "memory_model_ocr", "ocr", "识图模型"))
    }

    private fun modelRow(
        context: android.content.Context,
        key: String,
        name: String,
        label: String,
    ): BambooClick =
        BambooClick(context).apply {
            this.key = key
            title = label
            summary = modelSummary(name)
            isIconSpaceReserved = false
            isSelectable = false
        }

    /**
     * 模型占用只能实测：取上次加载前后的进程 PSS 差值，并标注是否仍在内存。
     */
    /**
     * 模型状态：主句说「在不在内存」，实测增量只作补充。
     *
     * 增量是整进程 PSS 的前后差值，测不到（0）时如实说「未测出增量」，
     * 不能因为没测到就说「还没加载过」——那是两件事。
     */
    private fun modelSummary(name: String): String {
        val mb = MemoryPrefs.measuredMb(name)
        val held = com.osfans.trime.util.memory.IdleReclaimer.isHeld(name)
        return when {
            held && mb > 0 -> "当前在内存 · 上次加载实测 +$mb MB"
            held -> "当前在内存 · 未测出增量"
            mb > 0 -> "已释放 · 上次加载实测 +$mb MB"
            else -> "未加载"
        }
    }

    private fun processMemorySummary(): String {
        val snapshot =
            com.osfans.trime.util.memory.MemoryProbe.snapshot(requireContext().applicationContext)
        if (snapshot.totalMb <= 0) return heldSummary()
        return "${snapshot.totalMb} MB（native ${snapshot.nativeMb} · java ${snapshot.javaMb}）\n" +
            heldSummary()
    }

    private fun updateMemoryStatus() {
        runCatching {
            preferenceScreen?.findPreference<androidx.preference.Preference>("memory_status")?.summary =
                processMemorySummary()
            preferenceScreen?.findPreference<androidx.preference.Preference>("memory_model_voice")?.summary =
                modelSummary("voice")
            preferenceScreen?.findPreference<androidx.preference.Preference>("memory_model_handwriting")?.summary =
                modelSummary("handwriting")
            preferenceScreen?.findPreference<androidx.preference.Preference>("memory_model_ocr")?.summary =
                modelSummary("ocr")
        }
    }

    private val memoryTicker =
        object : Runnable {
            override fun run() {
                updateMemoryStatus()
                memoryHandler.postDelayed(this, MEMORY_REFRESH_MS)
            }
        }

    private var memoryTicking = false

    private fun startMemoryTicker() {
        if (memoryTicking) return
        memoryTicking = true
        memoryHandler.postDelayed(memoryTicker, MEMORY_REFRESH_MS)
    }

    private fun stopMemoryTicker() {
        memoryTicking = false
        memoryHandler.removeCallbacks(memoryTicker)
    }

    /** 当前被持有的模型，给「立即释放」那行做说明。 */
    private fun heldSummary(): String {
        val held = IdleReclaimer.heldLabels()
        return if (held.isEmpty()) "当前没有加载任何模型" else "当前持有：" + held.joinToString("、")
    }

    override fun onResume() {
        super.onResume()
        startMemoryTicker()
    }

    override fun onPause() {
        super.onPause()
        stopMemoryTicker()
    }

    private fun toast(msg: String) {
        Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show()
    }

    private val memoryHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private companion object {
        const val MEMORY_REFRESH_MS = 2_000L
    }

    private fun refreshScreen() {
        val screen = preferenceScreen ?: return
        screen.removeAll()
        buildScreen(screen)
    }

private fun showCodes() {
        val lines =
            buildList {
                add("外语学习：${GlossaryPrefs.code}")
                add("文曲星：${BambooPrefs.wenquxingCode}")
                add("退出（一键收工）：${BambooPrefs.aiExitCode}")
                add("发送剪贴板：${BambooPrefs.aiClipCode}")
                BambooPrefs.aiModes.forEach { add("AI·${it.name}：${it.code}") }
            }
        AlertDialog.Builder(requireContext())
            .setTitle("全部快捷码")
            .setMessage(lines.joinToString("\n"))
            .setPositiveButton("知道了", null)
            .show()
    }

    /** 带副标题的分类（与其它设置页同一个写法）。 */
    private fun PreferenceScreen.addBambooCategory(
        title: String,
        subtitle: String,
        block: PreferenceCategory.() -> Unit,
    ) {
        val category =
            BambooCategoryPreference(requireContext()).apply {
                layoutResource = R.layout.preference_bamboo_category
                isIconSpaceReserved = false
                isPersistent = false
                key = title
                setTitle(title)
                setSubtitle(subtitle)
            }
        addPreference(category)
        category.block()
    }
}
