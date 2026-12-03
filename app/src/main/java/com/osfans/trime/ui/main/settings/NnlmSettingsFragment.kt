/*
 * BambooIME - 候选重排（NNLM 长句重排）独立设置页
 *
 * 从「输入增强」页拆出来的一整页：模型下载/导入/删除、取样个数 N、门槛字数 K、
 * 换位门槛（领先幅度）、模型选择、上次运行结果、应用并部署。
 */
package com.osfans.trime.ui.main.settings

import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import androidx.preference.SwitchPreferenceCompat
import com.osfans.trime.R
import com.osfans.trime.actions.wanxiang.WanxiangCustom
import com.osfans.trime.actions.wanxiang.WanxiangPrefs
import com.osfans.trime.core.NnlmContext
import com.osfans.trime.daemon.RimeDaemon
import com.osfans.trime.data.packaging.SchemaPackageManager
import com.osfans.trime.data.packaging.SchemaPackStore
import com.osfans.trime.infer.NnlmModelPack
import com.osfans.trime.ui.common.PaddingPreferenceFragment
import com.osfans.trime.ui.common.rebuildPreferencesKeepingScroll
import com.osfans.trime.util.appContext
import com.osfans.trime.util.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class NnlmSettingsFragment : PaddingPreferenceFragment() {

    private val importNnlm =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@registerForActivityResult
            lifecycleScope.launch {
                val ok = runCatching {
                    withContext(Dispatchers.IO) { NnlmModelPack.installFromUri(appContext, uri) {} }
                }.isSuccess
                if (ok) {
                    appContext.toast("导入成功：${NnlmModelPack.summary(appContext)}")
                    rebuildScreen()
                } else {
                    appContext.toast("导入失败：不是可识别的模型文件")
                }
            }
        }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        rebuildScreen()
    }

    private fun rebuildScreen() {
        rebuildPreferencesKeepingScroll { buildScreen() }
    }

    private fun buildScreen() {
        val resetters = mutableListOf<() -> Unit>()
        val screen = preferenceManager.createPreferenceScreen(requireContext())
        preferenceScreen = screen

        // 页首能耗提醒
        row(
            screen,
            "能耗提醒",
            "开启后每次按键都会跑一次模型推理（约 10–30 ms），会明显增加耗电；不用长句纠错时可以关掉。",
        )

        // 总开关
        val toggle = SwitchPreferenceCompat(requireContext()).apply {
            key = "nnlm_enabled"
            title = "启用长句重排"
            summary = "开＝把整句候选按语言模型重排（会增加能耗）；关＝完全不参与，也不加载模型"
            isIconSpaceReserved = true
            isPersistent = false
            isChecked = NnlmModelPack.enabled(appContext)
            setOnPreferenceChangeListener { _, newValue ->
                val on = newValue as Boolean
                NnlmModelPack.setEnabled(appContext, on)
                true
            }
        }
        screen.addPreference(toggle)
        resetters.add {
            toggle.isChecked = false
            NnlmModelPack.setEnabled(appContext, false)
        }

        // 取样个数 N
        screen.addPreference(
            slider(
                key = "nnlm_max_sentences",
                description = "取样个数 N：只在前 N 个候选里挑，N 越大越慢，但被重排的机会更多",
                unit = " 个",
                min = 2,
                max = 15,
                def = NnlmModelPack.DEFAULT_MAX_SENTENCES,
                current = NnlmModelPack.maxSentences(appContext),
                onChange = { NnlmModelPack.setMaxSentences(appContext, it) },
                resetters = resetters,
            ),
        )

        // 门槛字数 K
        screen.addPreference(
            slider(
                key = "nnlm_min_chars",
                description = "门槛字数 K：首条少于 K 个汉字就不重排",
                unit = " 个字",
                min = 2,
                max = 15,
                def = NnlmModelPack.DEFAULT_MIN_CHARS,
                current = NnlmModelPack.minChars(appContext),
                onChange = { NnlmModelPack.setMinChars(appContext, it) },
                resetters = resetters,
            ),
        )

        // 短句门槛（3 字及以下）
        screen.addPreference(
            slider(
                key = "nnlm_margin",
                description = "短句门槛（3 字及以下）：模型必须比第一位领先这么多才换位；0＝只要更好就换，20≈不换",
                unit = " nats",
                min = 0,
                max = 20,
                def = NnlmModelPack.DEFAULT_MARGIN,
                current = NnlmModelPack.margin(appContext),
                onChange = { NnlmModelPack.setMargin(appContext, it) },
                resetters = resetters,
            ),
        )

        // 长句门槛（5 字及以上）
        screen.addPreference(
            slider(
                key = "nnlm_margin_long",
                description = "长句门槛（5 字及以上）：长句上下文更足、模型更可靠，可比短句门槛低一些",
                unit = " nats",
                min = 0,
                max = 20,
                def = NnlmModelPack.DEFAULT_MARGIN_LONG,
                current = NnlmModelPack.marginLong(appContext),
                onChange = { NnlmModelPack.setMarginLong(appContext, it) },
                resetters = resetters,
            ),
        )

        // 防抖滑块已去掉：主护栏是字数自适应的换位门槛（margin/margin_long）

        // 模型选择
        row(
            screen,
            "模型选择",
            "当前：${NnlmModelPack.modelKindText(appContext)}（两个都装时才会用到）",
            key = "nnlm_model_kind",
        ) { pickModelKind() }

        row(screen, "当前模型", NnlmModelPack.summary(appContext))

        row(
            screen,
            "上次运行结果",
            NnlmContext.recentStatus() ?: "暂无记录（切到键盘打几个字再回来看）",
        )

        row(
            screen,
            "下载模型",
            "自训模型 ${NnlmModelPack.SIZE / (1024 * 1024)} MB，国内走 CNB、失败自动换 GitHub",
            key = "nnlm_download",
        ) { confirmDownload() }

        row(
            screen,
            "从文件导入",
            "支持自训模型与微信 nlrgpt2_nnlm.bin，按文件头自动分辨",
            key = "nnlm_import",
        ) { importNnlm.launch(arrayOf("*/*")) }

        row(
            screen,
            "删除已装模型",
            if (NnlmModelPack.anyInstalled(appContext)) {
                "删除后会同时关闭长句重排"
            } else {
                "当前没有可删除的模型"
            },
            key = "nnlm_delete",
        ) { deleteModels() }

        row(
            screen,
            "应用并部署",
            "把上面两个参数写进方案并重新部署（几十秒）",
            key = "nnlm_apply_deploy",
        ) { applyAndDeploy() }

        // 恢复本页默认
        row(
            screen,
            "恢复本页默认",
            "把候选重排的全部设置恢复成出厂值",
            key = "restore_all_nnlm",
        ) {
            resetters.forEach { it() }
            appContext.toast("已恢复本页默认")
            rebuildScreen()
        }
    }

    private fun row(
        screen: androidx.preference.PreferenceScreen,
        title: String,
        subtitle: String?,
        key: String? = null,
        onClick: (() -> Unit)? = null,
    ) {
        val pref = Preference(requireContext()).apply {
            if (key != null) this.key = key
            this.title = title
            summary = subtitle
            isIconSpaceReserved = true
            isPersistent = false
            if (onClick != null) {
                setOnPreferenceClickListener {
                    onClick()
                    true
                }
            }
        }
        screen.addPreference(pref)
    }

    private fun slider(
        key: String,
        description: String,
        unit: String,
        min: Int,
        max: Int,
        def: Int,
        current: Int,
        onChange: (Int) -> Unit,
        resetters: MutableList<() -> Unit>,
    ): ValueSliderPreference {
        val pref = ValueSliderPreference(requireContext()).apply {
            this.key = key
            this.description = description
            this.unit = unit
            this.defaultValue = def
            this.min = min
            this.max = max
            this.seekBarIncrement = 1
            this.showSeekBarValue = true
            this.isIconSpaceReserved = false
            this.isPersistent = false
            this.value = current.coerceIn(min, max)
            setOnPreferenceChangeListener { _, newValue ->
                onChange((newValue as Int).coerceIn(min, max))
                true
            }
            onRestore = {
                this.value = def
                onChange(def)
            }
            refreshSummary()
        }
        resetters.add {
            pref.value = def
            onChange(def)
            pref.refreshSummary()
        }
        return pref
    }

    private fun pickModelKind() {
        val kinds = NnlmModelPack.MODEL_KINDS
        val labels = kinds.map { kind ->
            when (kind) {
                "auto" -> "自动（装了哪个用哪个）"
                "wtnn" -> "自训模型 nnlm.bin"
                "wechat" -> "微信 nlrgpt2_nnlm.bin"
                else -> kind
            }
        }.toTypedArray()
        val current = NnlmModelPack.modelKind(appContext)
        val index = kinds.indexOf(current).coerceAtLeast(0)
        AlertDialog.Builder(requireContext())
            .setTitle("长句重排用哪个模型")
            .setSingleChoiceItems(labels, index) { dialog, which ->
                NnlmModelPack.setModelKind(appContext, kinds[which])
                dialog.dismiss()
                rebuildScreen()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun confirmDownload() {
        AlertDialog.Builder(requireContext())
            .setTitle("下载模型")
            .setMessage(
                "将下载自训模型（${NnlmModelPack.SIZE / (1024 * 1024)} MB）。" +
                    "国内优先走 CNB，失败自动换 GitHub。",
            )
            .setPositiveButton(android.R.string.ok) { _, _ -> downloadModel() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun downloadModel() {
        lifecycleScope.launch {
            appContext.toast("开始下载…")
            val ok = runCatching {
                withContext(Dispatchers.IO) { NnlmModelPack.download(appContext) {} }
            }.isSuccess
            if (ok) {
                appContext.toast("已安装：${NnlmModelPack.summary(appContext)}")
                rebuildScreen()
            } else {
                appContext.toast("下载失败，可稍后重试或改用「从文件导入」")
            }
        }
    }

    private fun deleteModels() {
        if (!NnlmModelPack.anyInstalled(appContext)) {
            appContext.toast("当前没有可删除的模型")
            return
        }
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                NnlmModelPack.setEnabled(appContext, false)
                NnlmModelPack.delete(appContext, wechat = false)
                NnlmModelPack.delete(appContext, wechat = true)
            }
            appContext.toast("已删除模型并关闭长句重排")
            rebuildScreen()
        }
    }

    private fun applyAndDeploy() {
        val target = WanxiangCustom.scopeTarget()
        if (target == null) {
            appContext.toast("当前方案不支持改这里（请切回万象拼音 26 键再试）")
            return
        }
        if (target == SchemaPackStore.BASE_ID && !SchemaPackStore.isInstalled(SchemaPackStore.BASE_ID)) {
            appContext.toast("还没装万象 Base 方案包")
            return
        }
        val ok = WanxiangCustom.applySettings(
            target,
            WanxiangPrefs.fuzzy,
            WanxiangPrefs.pageSize,
            WanxiangPrefs.contextual,
        )
        if (!ok) {
            appContext.toast("写入方案失败，请查看日志")
            return
        }
        runCatching { SchemaPackageManager.setActivePackageId(target) }
        RimeDaemon.restartRime(fullCheck = false)
        appContext.toast("已写入方案并重新部署")
        rebuildScreen()
    }
}
