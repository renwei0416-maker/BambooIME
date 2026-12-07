/*
 * SPDX-FileCopyrightText: 2026 BambooIME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.scheme.net

import com.osfans.trime.data.scheme.SchemeEntry
import com.osfans.trime.data.scheme.SchemeFilter
import com.osfans.trime.data.scheme.SchemeHost
import com.osfans.trime.data.scheme.SchemeMirror
import com.osfans.trime.data.scheme.SchemeSnapshot
import com.osfans.trime.data.scheme.ShaKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * 方案源访问：tree 列表、Release 列表、raw 下载。
 *
 * 支持 GitHub 与 Gitee（[SchemeHost]）；两个主机的 git tree 结构一致，差异只在
 * API 地址、raw 地址与「分支名要先换成 commit sha」。
 * GitHub 的 raw/资产下载可走 [SchemeMirror] 镜像，失败自动回退原始地址。
 * 所有请求都在 IO 线程执行，失败统一抛 [SchemeHostException]，由 UI 直接展示 message。
 */
class SchemeHostClient(
    private val token: String = "",
) {
    class SchemeHostException(message: String, cause: Throwable? = null) : Exception(message, cause)

    data class RawEntry(val path: String, val size: Long, val sha: String)

    data class TreeResult(
        val treeSha: String,
        val snapshot: SchemeSnapshot,
        val truncated: Boolean,
    )

    data class AssetInfo(val name: String, val size: Long, val url: String)

    data class ReleaseInfo(
        val tag: String,
        val name: String,
        val publishedAt: String,
        val assets: List<AssetInfo>,
        /** 更新说明正文；GitHub/Gitee 的 releases 接口同一次请求就会返回，不额外发请求。 */
        val body: String = "",
    ) {
        val zipAssets: List<AssetInfo>
            get() = assets.filter { it.name.endsWith(".zip", ignoreCase = true) }
    }

    data class Candidate(
        val root: String,
        val hasDefault: Boolean,
        val schemaIds: List<String>,
    )

    data class RepoProbe(
        val repo: String,
        val host: SchemeHost,
        val defaultBranch: String,
        val candidates: List<Candidate>,
    )

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        // 整个调用（连接 + 读 + 写）的总时限：镜像只回几个字节然后不再发数据时，靠它兜底。
        .callTimeout(5, TimeUnit.MINUTES)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    /** 正在进行的网络调用；取消下载时由 UI 调用 [cancelActiveCalls] 立即打断阻塞读。 */
    private val activeCalls = java.util.concurrent.CopyOnWriteArraySet<Call>()

    /**
     * 取消当前所有进行中的请求（下载中途点「取消」时用）。
     * 仅打断网络等待，磁盘清理由调用方在 NonCancellable 里完成。
     */
    fun cancelActiveCalls() {
        activeCalls.forEach { runCatching { it.cancel() } }
        activeCalls.clear()
    }

    /** branch → commit sha 缓存（Gitee 用），逐文件下载时不必每次请求 branches。 */
    private val refCache = HashMap<String, String>()

    suspend fun fetchRawTree(
        ownerRepo: String,
        branch: String,
        host: SchemeHost = SchemeHost.GITHUB,
    ): Pair<String, List<RawEntry>> = withContext(Dispatchers.IO) {
        val ref = resolveRef(ownerRepo, branch, host)
        val root = parseObject(getJson(host.treeUrl(ownerRepo, ref), host))
        val treeSha = root["sha"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val truncated = root["truncated"]?.jsonPrimitive?.booleanOrNull == true
        if (truncated) {
            throw SchemeHostException("仓库文件列表过长（${host.displayName} 返回了截断结果），暂不支持同步")
        }
        val tree = root["tree"] as? JsonArray ?: JsonArray(emptyList())
        val entries = tree.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            if (obj["type"]?.jsonPrimitive?.contentOrNull != "blob") return@mapNotNull null
            val path = obj["path"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            // Gitee 的 tree 偶尔不带 size，用 -1 表示「未知」，校验时跳过大小比对
            val size = obj["size"]?.jsonPrimitive?.longOrNull ?: -1L
            val sha = obj["sha"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            RawEntry(path, size, sha)
        }
        treeSha to entries
    }

    /** 拉取仓库最新快照（只含过滤器允许的文件）。 */
    suspend fun fetchTree(
        ownerRepo: String,
        branch: String,
        root: String = "",
        filter: SchemeFilter = SchemeFilter(),
        host: SchemeHost = SchemeHost.GITHUB,
    ): TreeResult {
        val (treeSha, rawEntries) = fetchRawTree(ownerRepo, branch, host)
        val prefix = root.trim('/').let { if (it.isEmpty()) "" else "$it/" }
        val entries = LinkedHashMap<String, SchemeEntry>()
        for (raw in rawEntries) {
            if (prefix.isNotEmpty() && !raw.path.startsWith(prefix)) continue
            val relative = raw.path.removePrefix(prefix)
            if (!filter.keep(relative)) continue
            entries[relative] = SchemeEntry(relative, raw.size, raw.sha)
        }
        return TreeResult(treeSha, SchemeSnapshot(ShaKind.GIT_BLOB_SHA1, entries), false)
    }

    suspend fun listReleases(
        ownerRepo: String,
        perPage: Int = 30,
        host: SchemeHost = SchemeHost.GITHUB,
    ): List<ReleaseInfo> =
        withContext(Dispatchers.IO) {
            val array = json.parseToJsonElement(
                getJson(host.releasesUrl(ownerRepo, perPage), host),
            ) as? JsonArray ?: JsonArray(emptyList())
            array.mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                val tag = obj["tag_name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val assets = (obj["assets"] as? JsonArray).orEmpty().mapNotNull { assetElement ->
                    val asset = assetElement as? JsonObject ?: return@mapNotNull null
                    val name = asset["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    val size = asset["size"]?.jsonPrimitive?.longOrNull ?: -1L
                    val url = asset["browser_download_url"]?.jsonPrimitive?.contentOrNull ?: ""
                    AssetInfo(name, size, url)
                }
                ReleaseInfo(
                    tag = tag,
                    name = obj["name"]?.jsonPrimitive?.contentOrNull ?: tag,
                    publishedAt = obj["published_at"]?.jsonPrimitive?.contentOrNull
                        ?: obj["created_at"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    assets = assets,
                    body = obj["body"]?.jsonPrimitive?.contentOrNull ?: "",
                )
            }
        }

    /** 下载 raw 文件（不占 API 限额）；GitHub 可走镜像。 */
    suspend fun downloadRaw(
        ownerRepo: String,
        branch: String,
        path: String,
        dest: File,
        onProgress: ((received: Long, total: Long) -> Unit)? = null,
        host: SchemeHost = SchemeHost.GITHUB,
        useMirror: Boolean = SchemeMirror.isEnabled(),
    ) = withContext(Dispatchers.IO) {
        val url = host.rawUrl(ownerRepo, resolveRef(ownerRepo, branch, host), path)
        download(url, dest, onProgress, host, useMirror)
    }

    /** 读取任意文本资源（如远程方案清单），不写盘。 */
    suspend fun fetchText(
        url: String,
        useMirror: Boolean = false,
        host: SchemeHost = SchemeHost.GITHUB,
    ): String = withContext(Dispatchers.IO) {
        val candidates = if (useMirror && host.mirrorable) {
            // 尊重设置页的「镜像加速」开关：关掉时只走原始地址。
            SchemeMirror.candidates(url, SchemeMirror.isEnabled())
        } else {
            listOf(url)
        }
        var lastError: Exception? = null
        for (candidate in candidates) {
            try {
                val response = client.newCall(request(candidate, "text/plain, application/json", host)).execute()
                response.use {
                    if (!it.isSuccessful) throw httpError(it.code, host)
                    return@withContext it.body.string()
                }
            } catch (e: SchemeHostException) {
                lastError = e
                if (e.message?.contains("HTTP 404") == true) throw e
            } catch (e: IOException) {
                lastError = e
            }
        }
        throw lastError ?: SchemeHostException("网络请求失败")
    }

    /** 下载到文件；[host] 用于错误文案，[useMirror] 只对 GitHub 生效。 */
    suspend fun download(
        url: String,
        dest: File,
        onProgress: ((received: Long, total: Long) -> Unit)? = null,
        host: SchemeHost = SchemeHost.GITHUB,
        useMirror: Boolean = false,
    ) = withContext(Dispatchers.IO) {
        // 先写 .part，完整下载后再改名：取消/失败时删掉半截文件，不把坏包留给后续流程。
        val part = File(dest.parentFile, "${dest.name}.part")
        val candidates =
            if (useMirror && host.mirrorable && url.startsWith("http")) {
                SchemeMirror.candidates(url, SchemeMirror.isEnabled())
            } else {
                listOf(url)
            }
        var lastError: Exception? = null
        try {
            for (candidate in candidates) {
                // 用户点过「取消」后不要再换镜像重试，直接把取消抛出去。
                currentCoroutineContext().ensureActive()
                try {
                    downloadOnce(candidate, part, onProgress, host)
                    if (!part.renameTo(dest)) {
                        throw SchemeHostException("下载完成后改名失败：${dest.name}")
                    }
                    return@withContext
                } catch (e: IOException) {
                    // 取消时 call.cancel() 会让 read() 抛 IOException，这里先判断是否真的被取消。
                    currentCoroutineContext().ensureActive()
                    lastError = e
                    dest.delete()
                } catch (e: SchemeHostException) {
                    lastError = e
                    dest.delete()
                    if (e.message?.contains("HTTP 404") == true) throw e
                }
            }
            throw lastError ?: SchemeHostException("下载失败：$url")
        } finally {
            // 协程被取消时也会走到这里，半截文件不会留在缓存里。
            if (part.exists()) part.delete()
        }
    }

    private suspend fun downloadOnce(
        url: String,
        dest: File,
        onProgress: ((received: Long, total: Long) -> Unit)?,
        host: SchemeHost,
    ) {
        dest.parentFile?.mkdirs()
        val request = request(url, accept = "*/*", host = host)
        val call = client.newCall(request)
        activeCalls.add(call)
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) throw httpError(response.code, host)
                val body = response.body
                val total = body.contentLength().takeIf { it > 0 } ?: -1L
                var received = 0L
                body.byteStream().use { input ->
                    dest.outputStream().buffered().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            // 取消按钮/页面关闭会 cancel 协程，这里要及时停下来，不再继续下载。
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            received += read
                            onProgress?.invoke(received, total)
                        }
                    }
                }
            }
        } finally {
            activeCalls.remove(call)
        }
    }

    /**
     * 探测仓库（自定义仓库入口）：默认分支 + 候选方案根。
     * 候选 = 含 `*.schema.yaml` 的目录，并标注该目录是否也有 `default.yaml`。
     */
    suspend fun probeRepo(ownerRepo: String, host: SchemeHost = SchemeHost.GITHUB): RepoProbe {
        val repoBody = withContext(Dispatchers.IO) {
            parseObject(getJson(host.repoUrl(ownerRepo), host))
        }
        val defaultBranch = repoBody["default_branch"]?.jsonPrimitive?.contentOrNull
            ?: throw SchemeHostException("无法读取仓库默认分支：$ownerRepo")
        val (_, rawEntries) = fetchRawTree(ownerRepo, defaultBranch, host)
        val schemaGroups = rawEntries
            .filter { it.path.endsWith(".schema.yaml") }
            .groupBy { it.path.substringBeforeLast('/', "") }
        val dirsWithDefault = rawEntries
            .filter { it.path.endsWith("default.yaml") }
            .map { it.path.removeSuffix("default.yaml").trimEnd('/') }
            .toSet()
        val candidates = schemaGroups.map { (root, files) ->
            Candidate(
                root = root,
                hasDefault = root in dirsWithDefault,
                schemaIds = files
                    .map { it.path.substringAfterLast('/').removeSuffix(".schema.yaml") }
                    .sorted(),
            )
        }.sortedWith(compareBy({ it.root.count { c -> c == '/' } }, { it.root }))
        return RepoProbe(ownerRepo, host, defaultBranch, candidates)
    }

    /** Gitee 的 tree API 只认 commit sha，分支名要先解析一次；结果按实例缓存，避免逐文件重复请求。 */
    private fun resolveRef(ownerRepo: String, branch: String, host: SchemeHost): String {
        if (host != SchemeHost.GITEE) return branch
        if (isCommitSha(branch)) return branch
        val key = "${host.id}/$ownerRepo/$branch"
        synchronized(refCache) { refCache[key] }?.let { return it }
        val url = "${host.repoUrl(ownerRepo)}/branches/${encodeSegment(branch)}"
        val body = parseObject(getJson(url, host))
        val sha = body["commit"]?.let { commit ->
            (commit as? JsonObject)?.get("sha")?.jsonPrimitive?.contentOrNull
        } ?: body["name"]?.jsonPrimitive?.contentOrNull?.let { branch }
            ?: throw SchemeHostException("无法解析分支：$branch")
        synchronized(refCache) { refCache[key] = sha }
        return sha
    }

    private fun isCommitSha(value: String): Boolean =
        value.length == 40 && value.all { it.isDigit() || it in 'a'..'f' }

    private fun getJson(url: String, host: SchemeHost): String {
        val accept = if (host == SchemeHost.GITHUB) "application/vnd.github+json" else "application/json"
        val request = request(url, accept = accept, host = host)
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw httpError(response.code, host)
            return response.body.string()
        }
    }

    private fun request(url: String, accept: String, host: SchemeHost): Request {
        val finalUrl = if (host == SchemeHost.GITEE && token.isNotEmpty() && url.contains("?").not()) {
            "$url?access_token=${encodeSegment(token)}"
        } else if (host == SchemeHost.GITEE && token.isNotEmpty()) {
            "$url&access_token=${encodeSegment(token)}"
        } else {
            url
        }
        return Request.Builder()
            .url(finalUrl)
            .header("User-Agent", USER_AGENT)
            .header("Accept", accept)
            .apply { if (token.isNotEmpty() && host == SchemeHost.GITHUB) header("Authorization", "Bearer $token") }
            .build()
    }

    private fun httpError(code: Int, host: SchemeHost): SchemeHostException {
        val name = host.displayName
        val hint = when (code) {
            401, 403, 429 -> "$name 拒绝访问（可能是限流或私有仓库）"
            404 -> "仓库、分支或文件不存在"
            in 500..599 -> "$name 服务暂时不可用"
            else -> "网络请求失败"
        }
        return SchemeHostException("$hint（HTTP $code）")
    }

    private fun parseObject(text: String): JsonObject =
        json.parseToJsonElement(text) as? JsonObject
            ?: throw SchemeHostException("响应格式不正确")

    companion object {
        private const val USER_AGENT = "BambooIME-scheme-sync"

        private fun encodeSegment(value: String): String =
            URLEncoder.encode(value, "UTF-8").replace("+", "%20")

        /** 接受 `https://github.com/owner/repo`、`gitee.com/owner/repo`、`owner/repo`。 */
        fun normalizeRepo(input: String): String? {
            var text = input.trim()
            if (text.isEmpty()) return null
            text = text.removePrefix("https://").removePrefix("http://")
            text = text.removePrefix("www.")
            text = text.removePrefix("github.com/").removePrefix("gitee.com/")
            text = text.trimEnd('/').removeSuffix(".git")
            val parts = text.split('/').filter { it.isNotBlank() }
            if (parts.size < 2) return null
            return "${parts[0]}/${parts[1]}"
        }
    }
}
