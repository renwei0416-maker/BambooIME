/*
 * SPDX-FileCopyrightText: 2026 BambooIME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.infer

import android.content.Context
import android.net.Uri
import com.osfans.trime.data.base.DataManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber
import java.io.File
import java.security.MessageDigest

/**
 * 长句重排模型（nnlm.bin）的下载、导入与删除。
 *
 * 模型文件放在 `shared/nnlm/` 下（与 librime 的 user_data_dir 一致），`nnlm.bin` 是 WTNN 格式，
 * `nnlm_wechat.bin` 是微信输入法格式，二者都由 librime 的 `nnlm_filter` 读取。模型本身不随 APK 分发，只提供下载与导入。
 */
object NnlmModelPack {
    const val FILE_NAME = "nnlm.bin"
    const val WECHAT_FILE_NAME = "nnlm_wechat.bin"

    const val SIZE = 8_640_942L
    const val SHA256 = "d50289dfd10c8a4a0da49fc412bdc61a37c6f63ef1a1cbec4bdb74bf5bb7b52b"

    private const val RELEASE_TAG = "nnlm-model-2026-11"
    private const val PREF = "nnlm"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_MAX_SENTENCES = "max_sentences"
    private const val KEY_CUTOFF_TENTHS = "cutoff_tenths"
    private const val KEY_MIN_CHARS = "min_chars"
    private const val KEY_CONTEXT_CHARS = "context_chars"
    private const val KEY_MODEL_KIND = "model_kind"

    /** 打分条数默认值（写进 `nnlm/count`；生成条数 `translator/max_sentences` 固定 6、不读这里）。 */
    const val DEFAULT_MAX_SENTENCES = 6

    /** 整句候选阈值默认值，按「十分之一」存：2 = 0.2。 */
    const val DEFAULT_CUTOFF_TENTHS = 2
    /** 重排门槛默认值：少于这么多字就不重排。 */
    const val DEFAULT_MIN_CHARS = 3

    /** 读取上文的档位（字）：0 = 不读。 */
    val CONTEXT_CHARS = listOf(0, 8, 16, 24, 30)

    /** 默认读光标前 30 个字。 */
    const val DEFAULT_CONTEXT_CHARS = 30

    private const val BUFFER = 256 * 1024

    private val urls =
        listOf(
            "https://cnb.cool/renwei.co/BambooIME/-/releases/download/$RELEASE_TAG/nnlm.bin",
            "https://github.com/renwei0416-maker/BambooIME/releases/download/$RELEASE_TAG/nnlm.bin",
        )

    private val http by lazy { OkHttpClient.Builder().build() }

    /**
     * 模型目录。
     *
     * **必须**放在 `shared/nnlm/`：原生 filter 用的是 librime 的
     * `get_user_data_dir()`，那个目录就是 `…/BambooIMEDebug/shared`。
     * 早先写到 `…/BambooIMEDebug/nnlm/`（base 目录），导致 filter 永远读不到模型。
     */
    fun dir(context: Context): File {
        val current = File(DataManager.sharedDataDir, "nnlm")
        migrateFromUserDataBase(context, current)
        return current
    }

    /** 旧版本把模型下到了 `…/nnlm/`，这里一次性搬过来（不删微信模型的判断留给用户）。 */
    private fun migrateFromUserDataBase(
        context: Context,
        target: File,
    ) {
        runCatching {
            val legacy = File(DataManager.userDataBaseDir, "nnlm")
            if (!legacy.isDirectory || legacy.absolutePath == target.absolutePath) return
            val entries = legacy.listFiles() ?: return
            if (entries.isEmpty()) return
            target.mkdirs()
            entries.forEach { from ->
                val to = File(target, from.name)
                if (to.exists()) return@forEach
                runCatching { from.copyTo(to, overwrite = false) }
            }
        }.onFailure { Timber.w(it, "NnlmModelPack migrate failed") }
    }

    fun file(context: Context): File = File(dir(context), FILE_NAME)

    fun wechatFile(context: Context): File = File(dir(context), WECHAT_FILE_NAME)

    fun isInstalled(context: Context): Boolean = file(context).let { it.isFile && it.length() == SIZE }

    fun isWechatInstalled(context: Context): Boolean = wechatFile(context).isFile

    fun anyInstalled(context: Context): Boolean = isInstalled(context) || isWechatInstalled(context)

    fun enabled(context: Context): Boolean = sp(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(
        context: Context,
        value: Boolean,
    ) {
        sp(context).edit().putBoolean(KEY_ENABLED, value).apply()
    }

    /** 整句候选条数：1–10，默认 6，写进方案 `translator/max_sentences`。 */
    fun maxSentences(context: Context): Int =
        sp(context).getInt(KEY_MAX_SENTENCES, DEFAULT_MAX_SENTENCES).coerceIn(2, 15)

    fun setMaxSentences(
        context: Context,
        value: Int,
    ) {
        sp(context).edit().putInt(KEY_MAX_SENTENCES, value.coerceIn(2, 15)).apply()
    }

    /** 整句候选阈值，只有 0.1/0.2/0.3/0.4 四档；内部按十分之一存整数。 */
    fun cutoffTenths(context: Context): Int =
        sp(context).getInt(KEY_CUTOFF_TENTHS, DEFAULT_CUTOFF_TENTHS).coerceIn(1, 4)

    fun setCutoffTenths(
        context: Context,
        tenths: Int,
    ) {
        sp(context).edit().putInt(KEY_CUTOFF_TENTHS, tenths.coerceIn(1, 4)).apply()
    }

    /** 写进方案时的阈值文本，固定一位小数（`0.2`）。 */
    fun cutoffText(context: Context): String =
        String.format(java.util.Locale.US, "%.1f", cutoffTenths(context) / 10f)

    /** 门槛 K：首条汉字数少于它就不重排（2–15，默认 3），写进方案 `nnlm/min_chars`。 */
    fun minChars(context: Context): Int = sp(context).getInt(KEY_MIN_CHARS, DEFAULT_MIN_CHARS).coerceIn(2, 15)

    fun setMinChars(context: Context, value: Int) {
        sp(context).edit().putInt(KEY_MIN_CHARS, value.coerceIn(2, 15)).apply()
    }

    /** 上下文长度：读光标前几个字（0/8/16/24，默认 24；0 = 不读）。 */
    fun contextChars(context: Context): Int =
        sp(context).getInt(KEY_CONTEXT_CHARS, DEFAULT_CONTEXT_CHARS).let { if (it in CONTEXT_CHARS) it else DEFAULT_CONTEXT_CHARS }

    fun setContextChars(context: Context, value: Int) {
        val v = if (value in CONTEXT_CHARS) value else DEFAULT_CONTEXT_CHARS
        sp(context).edit().putInt(KEY_CONTEXT_CHARS, v).apply()
    }

    /**
     * 用哪个模型：`auto`（先自训后微信）/ `wtnn`（只自训）/ `wechat`（只微信）。
     * 写进方案 `nnlm/model_kind`，由原生 filter 解析。
     */
    val MODEL_KINDS = listOf("auto", "wtnn", "wechat")

    fun modelKind(context: Context): String =
        sp(context).getString(KEY_MODEL_KIND, "auto").let { if (it in MODEL_KINDS) it!! else "auto" }

    fun setModelKind(context: Context, value: String) {
        val v = if (value in MODEL_KINDS) value else "auto"
        sp(context).edit().putString(KEY_MODEL_KIND, v).apply()
    }

    /** 设置页显示用：把内部值翻成中文。 */
    fun modelKindText(context: Context): String =
        when (modelKind(context)) {
            "wtnn" -> "只用自训模型"
            "wechat" -> "只用微信模型"
            else -> "自动（优先自训）"
        }

    /** 设置页副标题用：装上没有、多大、哪种格式。 */
    fun summary(context: Context): String {
        val wtnn = file(context)
        val wechat = wechatFile(context)
        val parts = mutableListOf<String>()
        if (wtnn.isFile) parts += "自训 ${wtnn.length() / (1024 * 1024)} MB"
        if (wechat.isFile) parts += "微信 ${wechat.length() / (1024 * 1024)} MB"
        return if (parts.isEmpty()) "未安装" else "已安装 · " + parts.joinToString(" · ")
    }

    suspend fun download(context: Context, onProgress: (Float) -> Unit) {
        val target = file(context)
        target.parentFile?.mkdirs()
        var lastError: Throwable? = null
        for (url in urls) {
            val tmp = File(target.parentFile, "$FILE_NAME.tmp")
            try {
                downloadTo(url, tmp, onProgress)
                val got = sha256(tmp)
                if (!got.equals(SHA256, ignoreCase = true)) {
                    tmp.delete()
                    throw IllegalStateException("校验失败：$got")
                }
                if (target.exists()) target.delete()
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
                onProgress(1f)
                return
            } catch (ce: CancellationException) {
                // 取消（返回/停止）：删半截 tmp，不留残包
                tmp.delete()
                throw ce
            } catch (e: Throwable) {
                tmp.delete()
                lastError = e
                Timber.w(e, "NnlmModelPack: download failed %s", url)
            }
        }
        throw lastError ?: IllegalStateException("没有可用的下载源")
    }

    /** 导入：按文件头自动分辨 WTNN 与微信格式，落到对应文件名。 */
    suspend fun installFromUri(
        context: Context,
        uri: Uri,
        onProgress: (Float) -> Unit,
    ) {
        val dir = dir(context)
        dir.mkdirs()
        val tmp = File(dir, "import.tmp")
        withContext(Dispatchers.IO) {
            val input = context.contentResolver.openInputStream(uri) ?: error("无法读取所选文件")
            input.use { src ->
                tmp.outputStream().use { dst ->
                    val buffer = ByteArray(BUFFER)
                    while (true) {
                        val n = src.read(buffer)
                        if (n <= 0) break
                        dst.write(buffer, 0, n)
                    }
                }
            }
        }
        onProgress(1f)
        val wechat = isWechatFile(tmp)
        val dest = if (wechat) wechatFile(context) else file(context)
        if (!wechat && !isWtnnFile(tmp)) {
            tmp.delete()
            error("文件不是可识别的长句模型")
        }
        if (dest.exists()) dest.delete()
        if (!tmp.renameTo(dest)) {
            tmp.copyTo(dest, overwrite = true)
            tmp.delete()
        }
    }

    fun delete(
        context: Context,
        wechat: Boolean,
    ): Boolean {
        val f = if (wechat) wechatFile(context) else file(context)
        return !f.exists() || f.delete()
    }

    private fun downloadTo(
        url: String,
        target: File,
        onProgress: (Float) -> Unit,
    ): Unit =
        run {
            val response = http.newCall(Request.Builder().url(url).build()).execute()
            response.use { r ->
                if (!r.isSuccessful) error("HTTP ${r.code}")
                val body = r.body ?: error("响应为空")
                val total = body.contentLength().takeIf { it > 0 } ?: SIZE
                body.byteStream().use { input ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(BUFFER)
                        var copied = 0L
                        while (true) {
                            val n = input.read(buffer)
                            if (n <= 0) break
                            output.write(buffer, 0, n)
                            copied += n
                            onProgress((copied.toFloat() / total).coerceIn(0f, 0.99f))
                        }
                    }
                }
            }
        }

    private fun isWtnnFile(file: File): Boolean {
        if (!file.isFile || file.length() < 12) return false
        val head = ByteArray(4)
        file.inputStream().use { it.read(head) }
        return String(head, Charsets.US_ASCII) == "WTNN"
    }

    private fun isWechatFile(file: File): Boolean {
        if (!file.isFile || file.length() < 16) return false
        val head = ByteArray(16)
        file.inputStream().use { it.read(head) }
        if (head[0].toInt() != 1) return false
        val len =
            (head[1].toInt() and 0xFF) or
                ((head[2].toInt() and 0xFF) shl 8) or
                ((head[3].toInt() and 0xFF) shl 16) or
                ((head[4].toInt() and 0xFF) shl 24)
        if (len <= 0 || 5L + len > file.length()) return false
        // TFLite flatbuffer 的标识符 "TFL3" 位于模型体偏移 4
        return String(head, 9, 3, Charsets.US_ASCII) == "TFL"
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER)
            while (true) {
                val n = input.read(buffer)
                if (n <= 0) break
                digest.update(buffer, 0, n)
            }
        }
        val sb = StringBuilder()
        for (b in digest.digest()) sb.append("%02x".format(b))
        return sb.toString()
    }

    // ---- 换位门槛（margin，单位 nats）----
    /** 短句门槛（首条 3 字及以下）：默认 8，保守。 */
    const val DEFAULT_MARGIN = 8
    const val KEY_MARGIN = "nnlm_margin"

    /** 长句门槛（首条 5 字及以上）：默认 3，长句上下文足、模型更可靠。 */
    const val DEFAULT_MARGIN_LONG = 3
    const val KEY_MARGIN_LONG = "nnlm_margin_long"

    fun margin(context: Context): Int = sp(context).getInt(KEY_MARGIN, DEFAULT_MARGIN).coerceIn(0, 20)

    fun setMargin(
        context: Context,
        value: Int,
    ) {
        sp(context).edit().putInt(KEY_MARGIN, value.coerceIn(0, 20)).apply()
    }

    fun marginLong(context: Context): Int =
        sp(context).getInt(KEY_MARGIN_LONG, DEFAULT_MARGIN_LONG).coerceIn(0, 20)

    fun setMarginLong(
        context: Context,
        value: Int,
    ) {
        sp(context).edit().putInt(KEY_MARGIN_LONG, value.coerceIn(0, 20)).apply()
    }

    private fun sp(context: Context) = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
}
