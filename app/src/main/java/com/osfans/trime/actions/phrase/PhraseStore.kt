/*
 * SPDX-FileCopyrightText: 2026 BambooIME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.actions.phrase

import android.os.SystemClock
import com.osfans.trime.TrimeApplication
import timber.log.Timber
import java.io.File

/**
 * 「自定义短语」的持久层。
 *
 * 文件放在**程序自己的目录**（`filesDir/phrases/custom_phrase.tsv`），不放 rime 用户目录，
 * 也不写进任何方案：升级 APK 不会覆盖，rime 部署也不会碰它。
 *
 * 首次启动从 APK `assets/phrases/custom_phrase.tsv` 播种一次；之后用户删光了也不会再回来。
 */
object PhraseStore {
    private const val ASSET_PATH = "phrases/custom_phrase.tsv"
    private const val FILE_NAME = "custom_phrase.tsv"
    private const val HEADER =
        "# 自定义短语：内容<TAB>编码[<TAB>权重]，权重越大越靠前；空行和 # 开头的行忽略\n"

    /** 候选为空时做前缀匹配的最短编码长度；1 个字母就弹会太吵。 */
    const val PREFIX_MIN_CHARS = 2

    /** 前缀匹配一次最多放出多少条，避免占满整个候选栏。 */
    const val PREFIX_LIMIT = 9

    /** 前缀扫描时最多收集这么多条再排序，防止极端大词库在按键路径上无界排序。 */
    private const val PREFIX_GATHER_CAP = 2000

    /**
     * 一次读盘的产物：按文件顺序排列的原始条目 + 按编码分好、已排好序的索引
     * + 按编码升序（同编码保持文件顺序）的列表，供前缀二分查找。
     */
    private data class Snapshot(
        val entries: List<PhraseEntry>,
        val byCode: Map<String, List<PhraseEntry>>,
        val sortedByCode: List<PhraseEntry>,
    )

    private val lock = Any()

    @Volatile
    private var snapshot: Snapshot? = null

    @Volatile
    private var lastReadAt: Long = 0L

    /** 文件修改时间，用来发现「外部导入/手改」后自动重读。 */
    @Volatile
    private var lastMtime: Long = -1L

    fun file(): File =
        File(TrimeApplication.getInstance().filesDir, "phrases/$FILE_NAME")

    private fun ensureParent(f: File) {
        val parent = f.parentFile ?: return
        if (!parent.exists()) parent.mkdirs()
    }

    /**
     * 首次启动播种：APK 里带一份（可以只有表头），用户目录里没有就复制过去。
     *
     * 只在文件不存在时写，之后**永不覆盖**——用户删掉的词条不会因为升级又回来。
     */
    fun ensureSeeded() {
        runCatching {
            val f = file()
            if (f.exists()) return
            ensureParent(f)
            val asset = TrimeApplication.getInstance().assets.open(ASSET_PATH)
            asset.use { input ->
                f.outputStream().use { out -> input.copyTo(out) }
            }
            Timber.i("phrase: seeded ${f.absolutePath}")
        }.onFailure {
            // APK 里没有 assets 文件也不能让功能挂掉：写个表头空文件。
            runCatching {
                val f = file()
                ensureParent(f)
                if (!f.exists()) f.writeText(HEADER)
            }
            Timber.w(it, "phrase: seed from assets failed")
        }
    }

    fun entries(): List<PhraseEntry> = current().entries

    /** 编码命中（整码精确），按权重从大到小、同权重保持文件顺序。 */
    fun lookup(code: String): List<PhraseEntry> {
        if (code.isBlank()) return emptyList()
        val key = normalizeCode(code)
        if (key.isEmpty()) return emptyList()
        return current().byCode[key] ?: emptyList()
    }

    /**
     * 候选为空时的模糊命中：编码以 [input] 开头的所有短语。
     *
     * 只在 rime 一条候选都出不来（生僻首字母、非音节编码等）时由 [PhraseDecorator] 调用；
     * 用快照里按编码排好序的列表做二分，成本 O(log n + 命中数)，不做全表扫描。
     *
     * 排序：编码完全相等的排最前 → 权重降序 → 编码短的在前（更接近打完）→ 文件顺序；
     * 最多返回 [limit] 条。前缀短于 [PREFIX_MIN_CHARS] 直接返回空。
     */
    fun lookupPrefix(input: String, limit: Int = PREFIX_LIMIT): List<PhraseEntry> {
        val key = normalizeCode(input)
        if (key.length < PREFIX_MIN_CHARS) return emptyList()
        val list = current().sortedByCode
        if (list.isEmpty()) return emptyList()
        var lo = 0
        var hi = list.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (list[mid].code < key) lo = mid + 1 else hi = mid
        }
        val matched = ArrayList<PhraseEntry>(minOf(limit, 16))
        var i = lo
        while (i < list.size && matched.size < PREFIX_GATHER_CAP && list[i].code.startsWith(key)) {
            matched.add(list[i])
            i++
        }
        if (matched.isEmpty()) return emptyList()
        return matched
            .sortedWith(
                compareByDescending<PhraseEntry> { it.code == key }
                    .thenByDescending { it.weight }
                    .thenBy { it.code.length },
            )
            .take(limit)
    }

    /** 按「内容+编码」判断是否已存在；两列都相同视为同一条。 */
    fun find(text: String, code: String): PhraseEntry? =
        current().entries.firstOrNull { it.text == text && it.code == normalizeCode(code) }

    /** 添加（已存在则取较大权重，不产生重复条目）。返回是否新增。 */
    fun add(text: String, code: String, weight: Int): Boolean {
        val t = text.trim()
        val c = normalizeCode(code)
        if (t.isEmpty() || c.isEmpty()) return false
        val w = weight.coerceIn(0, 9999)
        val old = entries()
        val hit = old.indexOfFirst { it.text == t && it.code == c }
        val next = if (hit >= 0) {
            old.toMutableList().also { list ->
                list[hit] = list[hit].copy(weight = maxOf(list[hit].weight, w))
            }
        } else {
            old + PhraseEntry(t, c, w)
        }
        save(next)
        return hit < 0
    }

    /** 修改第 [index] 条：原地替换（位置不变）；若改完与另一条「内容+编码」重复，按权重合并保留靠前的。 */
    fun updateAt(index: Int, entry: PhraseEntry): Boolean {
        val old = entries()
        if (index !in old.indices) return false
        val t = entry.text.trim()
        val c = normalizeCode(entry.code)
        if (t.isEmpty() || c.isEmpty()) return false
        val next =
            old.toMutableList().also {
                it[index] = PhraseEntry(t, c, entry.weight.coerceIn(0, 9999))
            }
        save(dedupe(next))
        return true
    }

    /** 删除第 [index] 条（按当前文件顺序）。 */
    fun removeAt(index: Int): PhraseEntry? {
        val old = entries()
        if (index !in old.indices) return null
        val removed = old[index]
        save(old.toMutableList().also { it.removeAt(index) })
        return removed
    }

    fun replaceAll(list: List<PhraseEntry>) {
        save(dedupe(list))
    }

    /**
     * 导入合并：同「内容+编码」保留较大权重；其余追加。返回 (新增, 更新) 计数。
     */
    fun merge(imported: List<PhraseEntry>): Pair<Int, Int> {
        val old = entries().toMutableList()
        var added = 0
        var updated = 0
        imported.forEach { entry ->
            val t = entry.text.trim()
            val c = normalizeCode(entry.code)
            if (t.isEmpty() || c.isEmpty()) return@forEach
            val w = entry.weight.coerceIn(0, 9999)
            val idx = old.indexOfFirst { it.text == t && it.code == c }
            if (idx >= 0) {
                if (w > old[idx].weight) {
                    old[idx] = old[idx].copy(weight = w)
                    updated++
                }
            } else {
                old += PhraseEntry(t, c, w)
                added++
            }
        }
        if (added > 0 || updated > 0) save(old)
        return added to updated
    }

    /** 导出成标准 TSV（有权重才写第三列）。 */
    fun exportText(): String = serialize(entries())

    /** 解析任意来源的 TSV 文本；坏行跳过，不抛异常。 */
    fun parse(text: String): List<PhraseEntry> =
        text.removePrefix("\uFEFF")
            .lineSequence()
            .map { it.trimEnd('\r', '\n') }
            .filter { line -> line.isNotBlank() && !line.trimStart().startsWith("#") }
            .mapNotNull { line -> parseLine(line) }
            .toList()

    private fun parseLine(line: String): PhraseEntry? {
        val parts = line.split('\t', '\uFF1A', '：')
        if (parts.size < 2) return null
        val text = parts[0].trim()
        val code = normalizeCode(parts[1])
        if (text.isEmpty() || code.isEmpty()) return null
        val weight = parts.getOrNull(2)?.trim()?.toIntOrNull() ?: 0
        return PhraseEntry(text, code, weight.coerceIn(0, 9999))
    }

    private fun normalizeCode(code: String): String =
        code.trim().lowercase().filterNot { it.isWhitespace() }

    private fun serialize(list: List<PhraseEntry>): String = buildString {
        list.forEach { e ->
            append(e.text).append('\t').append(e.code)
            if (e.weight != 0) append('\t').append(e.weight)
            append('\n')
        }
    }

    private fun dedupe(list: List<PhraseEntry>): List<PhraseEntry> {
        val seen = LinkedHashMap<String, PhraseEntry>()
        list.forEach { e ->
            val t = e.text.trim()
            val c = normalizeCode(e.code)
            if (t.isEmpty() || c.isEmpty()) return@forEach
            val key = t + '\u0000' + c
            val w = e.weight.coerceIn(0, 9999)
            val prev = seen[key]
            seen[key] = if (prev == null) PhraseEntry(t, c, w) else prev.copy(weight = maxOf(prev.weight, w))
        }
        return seen.values.toList()
    }

    private fun save(list: List<PhraseEntry>) {
        synchronized(lock) {
            val clean = dedupe(list)
            runCatching {
                val f = file()
                ensureParent(f)
                f.writeText(serialize(clean))
                lastMtime = f.lastModified()
            }.onFailure { Timber.e(it, "phrase: save failed") }
            // 重建快照：文件顺序就是用户看到的顺序，索引按权重排。
            snapshot = Snapshot(clean, buildIndex(clean), sortByCode(clean))
            lastReadAt = SystemClock.elapsedRealtime()
        }
    }

    private fun current(): Snapshot {
        val s = snapshot
        if (s != null) {
            // 文件被外部改过（导入后重读 / 用户手动编辑）：体积小，重读一次即可。
            if (SystemClock.elapsedRealtime() - lastReadAt < 1000L) return s
            val mtime = runCatching { file().lastModified() }.getOrDefault(lastMtime)
            if (mtime == lastMtime) {
                lastReadAt = SystemClock.elapsedRealtime()
                return s
            }
        }
        return synchronized(lock) { readLocked() }
    }

    private fun readLocked(): Snapshot {
        ensureSeeded()
        val f = file()
        val list = runCatching { parse(f.readText()) }.getOrElse {
            Timber.e(it, "phrase: read failed")
            emptyList()
        }
        lastMtime = runCatching { f.lastModified() }.getOrDefault(-1L)
        lastReadAt = SystemClock.elapsedRealtime()
        return Snapshot(list, buildIndex(list), sortByCode(list)).also { snapshot = it }
    }

    private fun buildIndex(list: List<PhraseEntry>): Map<String, List<PhraseEntry>> =
        list.groupBy { it.code }
            .mapValues { (_, items) -> items.sortedByDescending { it.weight } }

    /** 按编码升序；`sortedWith` 是稳定排序，同编码仍是文件顺序（前缀结果排序的最后一级兜底）。 */
    private fun sortByCode(list: List<PhraseEntry>): List<PhraseEntry> =
        list.sortedWith(compareBy { it.code })

    /** 设置页用：清空后重新读盘。 */
    fun reload() {
        synchronized(lock) {
            snapshot = null
            lastReadAt = 0L
        }
    }
}
