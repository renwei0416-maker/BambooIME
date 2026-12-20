/*
 * SPDX-FileCopyrightText: 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.stats

import android.os.SystemClock
import androidx.room.withTransaction
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.util.appContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber
import java.security.MessageDigest
import java.time.LocalDate

/**
 * In-memory aggregator for input statistics.
 *
 * Events are collected cheaply on the caller thread and periodically flushed to
 * [InputStatsDatabase] in batched transactions, so committing text never blocks on disk.
 */
object InputStatsRepository {
    private const val FLUSH_DELAY_MS = 2_000L
    private const val MAX_PENDING_ROWS = 64
    private const val MAX_ACTIVE_GAP_MS = 10_000L

    private data class DailyKey(
        val day: String,
        val origin: String,
        val dimension: String,
        val bucket: Int,
    )

    private data class KeyDaily(
        val day: String,
        val keyId: String,
    )

    private class DailyDelta(
        var entries: Long = 0,
        var chars: Long = 0,
        var activeMs: Long = 0,
        var timedChars: Long = 0,
    )

    private class SchemaDelta(
        var name: String,
        var entries: Long = 0,
        var chars: Long = 0,
        var lastUsedAt: Long,
    )

    private class CodeDelta(
        var codingKeys: Long = 0,
        var codingChars: Long = 0,
    )

    private class SpeedDelta(
        var peakSpeed: Long = 0,
        var keyPresses: Long = 0,
        var keyActiveMs: Long = 0,
    )

    private data class FlushBatch(
        val daily: Map<DailyKey, DailyDelta>,
        val schemas: Map<String, SchemaDelta>,
        val keys: Map<KeyDaily, Long>,
        val code: Map<String, CodeDelta>,
        val speed: Map<String, SpeedDelta>,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val flushMutex = Mutex()
    private val lock = Any()
    private val pendingDaily = HashMap<DailyKey, DailyDelta>()
    private val pendingSchemas = HashMap<String, SchemaDelta>()
    private val pendingKeys = HashMap<KeyDaily, Long>()
    private val pendingCode = HashMap<String, CodeDelta>()
    private val pendingSpeed = HashMap<String, SpeedDelta>()
    private val speedTracker = InputStatsSpeedTracker()

    @Volatile
    private var flushJob: Job? = null

    @Volatile
    private var lastRimeCommitAt: Long = 0L

    private val database: InputStatsDatabase by lazy {
        InputStatsDatabase.get(appContext)
    }

    /**
     * Records one recognizable virtual key action for the heatmap. Letters and
     * digits also count toward code-length; function keys do not.
     */
    fun recordKey(
        keyCode: Int,
        keyText: String?,
    ) {
        if (!isEnabled()) return
        val sample = InputStatsKeys.classify(keyCode, keyText) ?: return
        val day = LocalDate.now().toString()
        val keyAt = SystemClock.elapsedRealtime()
        val shouldFlush = synchronized(lock) {
            speedTracker.recordKey(sample, keyAt, day)?.let(::applySpeedDeltaLocked)
            val key = KeyDaily(day, sample.id)
            pendingKeys[key] = (pendingKeys[key] ?: 0L) + 1L
            if (sample.isCodeKey) {
                pendingCode.getOrPut(day) { CodeDelta() }.codingKeys += 1
            }
            pendingRowCountLocked() >= MAX_PENDING_ROWS
        }
        scheduleFlush()
        if (shouldFlush) flushAsync()
    }

    /**
     * Records the key-activity part of a physical key-down. Coding keys are
     * added separately by [recordCodingKey] only after the key reaches Rime and
     * is known not to be a candidate-selection digit.
     */
    fun recordHardwareKey(
        keyCode: Int,
        unicodeChar: Int,
        metaState: Int,
    ) {
        if (!isEnabled()) return
        val sample = InputStatsKeys.classifyHardware(keyCode, unicodeChar, metaState) ?: return
        val day = LocalDate.now().toString()
        val keyAt = SystemClock.elapsedRealtime()
        val shouldFlush = synchronized(lock) {
            speedTracker.recordKey(sample, keyAt, day)?.let(::applySpeedDeltaLocked)
            val key = KeyDaily(day, sample.id)
            pendingKeys[key] = (pendingKeys[key] ?: 0L) + 1L
            pendingRowCountLocked() >= MAX_PENDING_ROWS
        }
        scheduleFlush()
        if (shouldFlush) flushAsync()
    }

    /** Counts one physical coding key accepted by Rime. */
    fun recordCodingKey() {
        if (!isEnabled()) return
        val day = LocalDate.now().toString()
        val shouldFlush = synchronized(lock) {
            pendingCode.getOrPut(day) { CodeDelta() }.codingKeys += 1
            pendingRowCountLocked() >= MAX_PENDING_ROWS
        }
        scheduleFlush()
        if (shouldFlush) flushAsync()
    }

    fun recordRimeCommit(
        text: String,
        schemaId: String,
        schemaName: String,
    ) {
        if (!isEnabled()) return
        val commitAt = SystemClock.elapsedRealtime()
        val sample = InputStatsClassifier.classify(text)
        val day = LocalDate.now().toString()
        if (sample == null) {
            lastRimeCommitAt = commitAt
            synchronized(lock) {
                speedTracker.recordCommit(hanCount = 0, at = commitAt, day = day)
            }
            return
        }
        val previousCommitAt = lastRimeCommitAt
        lastRimeCommitAt = commitAt
        val gap = commitAt - previousCommitAt
        val activeDurationMs = if (previousCommitAt > 0L && gap in 1..MAX_ACTIVE_GAP_MS) {
            gap
        } else {
            0L
        }
        val timedHanCount = if (activeDurationMs > 0L) sample.hanCount.toLong() else 0L

        val dimension = schemaId.ifEmpty { InputStats.UNKNOWN_SCHEMA_ID }
        val displayName = schemaName.ifEmpty { dimension }
        val now = System.currentTimeMillis()

        val shouldFlush = synchronized(lock) {
            speedTracker.recordCommit(sample.hanCount, commitAt, day)?.let(::applySpeedDeltaLocked)
            val key = DailyKey(day, InputStats.ORIGIN_RIME, dimension, sample.bucket)
            pendingDaily.getOrPut(key) { DailyDelta() }.apply {
                entries += 1
                chars += sample.hanCount
                activeMs += activeDurationMs
                timedChars += timedHanCount
            }
            pendingCode.getOrPut(day) { CodeDelta() }.codingChars += sample.hanCount
            if (dimension != InputStats.UNKNOWN_SCHEMA_ID) {
                val schema = pendingSchemas.getOrPut(dimension) {
                    SchemaDelta(name = displayName, lastUsedAt = now)
                }
                if (schemaName.isNotEmpty()) {
                    schema.name = schemaName
                }
                schema.entries += 1
                schema.chars += sample.hanCount
                schema.lastUsedAt = now
            }
            pendingRowCountLocked() >= MAX_PENDING_ROWS
        }
        scheduleFlush()
        if (shouldFlush) flushAsync()
    }

    fun recordVoice(text: String) {
        if (!isEnabled()) return
        if (text.isBlank()) return
        val hanCount = InputStatsClassifier.countHan(text)
        val bucket = hanCount.coerceAtMost(InputStatsClassifier.MAX_BUCKET)
        val day = LocalDate.now().toString()

        val shouldFlush = synchronized(lock) {
            val key = DailyKey(day, InputStats.ORIGIN_VOICE, InputStats.ORIGIN_VOICE, bucket)
            pendingDaily.getOrPut(key) { DailyDelta() }.apply {
                entries += 1
                chars += hanCount
            }
            pendingRowCountLocked() >= MAX_PENDING_ROWS
        }
        scheduleFlush()
        if (shouldFlush) flushAsync()
    }

    fun markSchemaUsed(
        schemaId: String,
        schemaName: String,
    ) {
        if (!isEnabled()) return
        if (schemaId.isEmpty()) return
        val now = System.currentTimeMillis()

        synchronized(lock) {
            val schema = pendingSchemas.getOrPut(schemaId) {
                SchemaDelta(name = schemaName.ifEmpty { schemaId }, lastUsedAt = now)
            }
            schema.name = schemaName.ifEmpty { schema.name }
            schema.lastUsedAt = now
        }
        scheduleFlush()
    }

    fun flushAsync() {
        scope.launch { flush() }
    }

    fun clear() {
        scope.launch {
            flushMutex.withLock {
                synchronized(lock) {
                    clearPendingLocked()
                }
                try {
                    val dao = database.inputStatsDao()
                    database.withTransaction {
                        dao.deleteAllDaily()
                        dao.deleteAllSchemas()
                        dao.deleteAllKeys()
                        dao.deleteAllCodeUsage()
                        dao.deleteAllSpeedUsage()
                    }
                } catch (t: Throwable) {
                    Timber.e(t, "Failed to clear input statistics")
                }
            }
        }
    }

    fun observeSnapshot(): Flow<InputStatsSnapshot> {
        val dao = database.inputStatsDao()
        return combine(
            dao.observeDailyStats(),
            dao.observeSchemaUsage(),
            dao.observeKeyUsage(),
            dao.observeCodeUsage(),
            dao.observeSpeedUsage(),
        ) { daily, schemas, keys, code, speed ->
            InputStatsSnapshot.build(
                daily = daily,
                schemas = schemas,
                today = LocalDate.now().toString(),
                keyUsage = keys,
                codeUsage = code,
                speedUsage = speed,
            )
        }.distinctUntilChanged()
    }

    suspend fun exportBackupData(): InputStatsBackupData {
        flush()
        val dao = database.inputStatsDao()
        return InputStatsBackupData(
            daily = dao.getAllDaily().map { row ->
                InputStatsBackupDaily(
                    day = row.day,
                    origin = row.origin,
                    dimension = row.dimension,
                    bucket = row.bucket,
                    entryCount = row.entryCount,
                    charCount = row.charCount,
                    activeMs = row.activeMs,
                    timedChars = row.timedChars,
                )
            },
            schemas = dao.getAllSchemas().map { row ->
                InputStatsBackupSchema(
                    schemaId = row.schemaId,
                    schemaName = row.schemaName,
                    entryCount = row.entryCount,
                    charCount = row.charCount,
                    lastUsedAt = row.lastUsedAt,
                )
            },
            keyUsage = dao.getAllKeys().map { row ->
                InputStatsBackupKey(
                    day = row.day,
                    keyId = row.keyId,
                    count = row.count,
                )
            },
            codeUsage = dao.getAllCodeUsage().map { row ->
                InputStatsBackupCode(
                    day = row.day,
                    codingKeys = row.codingKeys,
                    codingChars = row.codingChars,
                )
            },
            speedUsage = dao.getAllSpeedUsage().map { row ->
                InputStatsBackupSpeed(
                    day = row.day,
                    peakSpeed = row.peakSpeed,
                    keyPresses = row.keyPresses,
                    keyActiveMs = row.keyActiveMs,
                )
            },
        )
    }

    suspend fun importBackupData(data: InputStatsBackupData) {
        flushMutex.withLock {
            synchronized(lock) {
                clearPendingLocked()
            }
            val dao = database.inputStatsDao()
            database.withTransaction {
                dao.deleteAllDaily()
                dao.deleteAllSchemas()
                dao.deleteAllKeys()
                dao.deleteAllCodeUsage()
                dao.deleteAllSpeedUsage()
                data.daily.forEach { row ->
                    dao.insertDaily(
                        InputStatsDailyEntity(
                            day = row.day,
                            origin = row.origin,
                            dimension = row.dimension,
                            bucket = row.bucket,
                            entryCount = row.entryCount,
                            charCount = row.charCount,
                            activeMs = row.activeMs,
                            timedChars = row.timedChars,
                        ),
                    )
                }
                data.schemas.forEach { row ->
                    dao.insertSchema(
                        InputStatsSchemaEntity(
                            schemaId = row.schemaId,
                            schemaName = row.schemaName,
                            entryCount = row.entryCount,
                            charCount = row.charCount,
                            lastUsedAt = row.lastUsedAt,
                        ),
                    )
                }
                data.keyUsage.forEach { row ->
                    dao.insertKey(
                        InputStatsKeyEntity(
                            day = row.day,
                            keyId = row.keyId,
                            count = row.count,
                        ),
                    )
                }
                data.codeUsage.forEach { row ->
                    dao.insertCodeUsage(
                        InputStatsCodeEntity(
                            day = row.day,
                            codingKeys = row.codingKeys,
                            codingChars = row.codingChars,
                        ),
                    )
                }
                data.speedUsage.forEach { row ->
                    dao.insertSpeedUsage(
                        InputStatsSpeedEntity(
                            day = row.day,
                            peakSpeed = row.peakSpeed,
                            keyPresses = row.keyPresses,
                            keyActiveMs = row.keyActiveMs,
                        ),
                    )
                }
            }
        }
    }

    suspend fun computeFingerprint(): String {
        val data = exportBackupData()
        val content = StringBuilder()
        data.daily
            .sortedWith(
                compareBy<InputStatsBackupDaily> { it.day }
                    .thenBy { it.origin }
                    .thenBy { it.dimension }
                    .thenBy { it.bucket },
            )
            .forEach { row ->
                content
                    .append(row.day).append('\t')
                    .append(row.origin).append('\t')
                    .append(row.dimension).append('\t')
                    .append(row.bucket).append('\t')
                    .append(row.entryCount).append('\t')
                    .append(row.charCount).append('\t')
                    .append(row.activeMs).append('\t')
                    .append(row.timedChars).append('\n')
            }
        data.schemas
            .sortedBy { it.schemaId }
            .forEach { row ->
                content
                    .append(row.schemaId).append('\t')
                    .append(row.schemaName).append('\t')
                    .append(row.entryCount).append('\t')
                    .append(row.charCount).append('\t')
                    .append(row.lastUsedAt).append('\n')
            }
        data.keyUsage
            .sortedWith(compareBy<InputStatsBackupKey> { it.day }.thenBy { it.keyId })
            .forEach { row ->
                content
                    .append("key\t")
                    .append(row.day).append('\t')
                    .append(row.keyId).append('\t')
                    .append(row.count).append('\n')
            }
        data.codeUsage
            .sortedBy { it.day }
            .forEach { row ->
                content
                    .append("code\t")
                    .append(row.day).append('\t')
                    .append(row.codingKeys).append('\t')
                    .append(row.codingChars).append('\n')
            }
        data.speedUsage
            .sortedBy { it.day }
            .forEach { row ->
                content
                    .append("speed\t")
                    .append(row.day).append('\t')
                    .append(row.peakSpeed).append('\t')
                    .append(row.keyPresses).append('\t')
                    .append(row.keyActiveMs).append('\n')
            }
        return MessageDigest
            .getInstance("SHA-256")
            .digest(content.toString().toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    private fun isEnabled(): Boolean = runCatching {
        AppPrefs.defaultInstance().general.inputStatistics.getValue()
    }.getOrDefault(true)

    private fun scheduleFlush() {
        synchronized(lock) {
            if (flushJob?.isActive == true) return
            flushJob = scope.launch {
                delay(FLUSH_DELAY_MS)
                flush()
            }
        }
    }

    private fun pendingRowCountLocked(): Int = pendingDaily.size + pendingSchemas.size + pendingKeys.size + pendingCode.size + pendingSpeed.size

    private fun clearPendingLocked() {
        pendingDaily.clear()
        pendingSchemas.clear()
        pendingKeys.clear()
        pendingCode.clear()
        pendingSpeed.clear()
        speedTracker.reset()
        lastRimeCommitAt = 0L
    }

    private fun applySpeedDeltaLocked(delta: InputStatsSpeedTracker.Delta) {
        val speed = pendingSpeed.getOrPut(delta.day) { SpeedDelta() }
        speed.peakSpeed = maxOf(speed.peakSpeed, delta.peakSpeed)
        speed.keyPresses += delta.keyPresses
        speed.keyActiveMs += delta.keyActiveMs
    }

    private fun hasPending(): Boolean = synchronized(lock) {
        pendingRowCountLocked() > 0
    }

    private suspend fun flush() {
        flushMutex.withLock {
            val batch = synchronized(lock) {
                if (pendingRowCountLocked() == 0) {
                    flushJob = null
                    return@withLock
                }
                val dailySnapshot = pendingDaily.mapValues { (_, delta) ->
                    DailyDelta(
                        entries = delta.entries,
                        chars = delta.chars,
                        activeMs = delta.activeMs,
                        timedChars = delta.timedChars,
                    )
                }
                val schemaSnapshot = pendingSchemas.mapValues { (_, delta) ->
                    SchemaDelta(
                        name = delta.name,
                        entries = delta.entries,
                        chars = delta.chars,
                        lastUsedAt = delta.lastUsedAt,
                    )
                }
                val keySnapshot = pendingKeys.toMap()
                val codeSnapshot = pendingCode.mapValues { (_, delta) ->
                    CodeDelta(
                        codingKeys = delta.codingKeys,
                        codingChars = delta.codingChars,
                    )
                }
                val speedSnapshot = pendingSpeed.mapValues { (_, delta) ->
                    SpeedDelta(
                        peakSpeed = delta.peakSpeed,
                        keyPresses = delta.keyPresses,
                        keyActiveMs = delta.keyActiveMs,
                    )
                }
                pendingDaily.clear()
                pendingSchemas.clear()
                pendingKeys.clear()
                pendingCode.clear()
                pendingSpeed.clear()
                FlushBatch(
                    daily = dailySnapshot,
                    schemas = schemaSnapshot,
                    keys = keySnapshot,
                    code = codeSnapshot,
                    speed = speedSnapshot,
                )
            }

            try {
                val dao = database.inputStatsDao()
                database.withTransaction {
                    batch.daily.forEach { (key, delta) ->
                        val updated = dao.updateDaily(
                            day = key.day,
                            origin = key.origin,
                            dimension = key.dimension,
                            bucket = key.bucket,
                            entryCount = delta.entries,
                            charCount = delta.chars,
                            activeMs = delta.activeMs,
                            timedChars = delta.timedChars,
                        )
                        if (updated == 0) {
                            dao.insertDaily(
                                InputStatsDailyEntity(
                                    day = key.day,
                                    origin = key.origin,
                                    dimension = key.dimension,
                                    bucket = key.bucket,
                                    entryCount = delta.entries,
                                    charCount = delta.chars,
                                    activeMs = delta.activeMs,
                                    timedChars = delta.timedChars,
                                ),
                            )
                        }
                    }
                    batch.schemas.forEach { (schemaId, delta) ->
                        val updated = dao.updateSchema(
                            schemaId = schemaId,
                            schemaName = delta.name,
                            entryCount = delta.entries,
                            charCount = delta.chars,
                            lastUsedAt = delta.lastUsedAt,
                        )
                        if (updated == 0) {
                            dao.insertSchema(
                                InputStatsSchemaEntity(
                                    schemaId = schemaId,
                                    schemaName = delta.name,
                                    entryCount = delta.entries,
                                    charCount = delta.chars,
                                    lastUsedAt = delta.lastUsedAt,
                                ),
                            )
                        }
                    }
                    batch.keys.forEach { (key, count) ->
                        val updated = dao.updateKey(
                            day = key.day,
                            keyId = key.keyId,
                            count = count,
                        )
                        if (updated == 0) {
                            dao.insertKey(
                                InputStatsKeyEntity(
                                    day = key.day,
                                    keyId = key.keyId,
                                    count = count,
                                ),
                            )
                        }
                    }
                    batch.code.forEach { (day, delta) ->
                        val updated = dao.updateCodeUsage(
                            day = day,
                            codingKeys = delta.codingKeys,
                            codingChars = delta.codingChars,
                        )
                        if (updated == 0) {
                            dao.insertCodeUsage(
                                InputStatsCodeEntity(
                                    day = day,
                                    codingKeys = delta.codingKeys,
                                    codingChars = delta.codingChars,
                                ),
                            )
                        }
                    }
                    batch.speed.forEach { (day, delta) ->
                        val updated = dao.updateSpeedUsage(
                            day = day,
                            peakSpeed = delta.peakSpeed,
                            keyPresses = delta.keyPresses,
                            keyActiveMs = delta.keyActiveMs,
                        )
                        if (updated == 0) {
                            dao.insertSpeedUsage(
                                InputStatsSpeedEntity(
                                    day = day,
                                    peakSpeed = delta.peakSpeed,
                                    keyPresses = delta.keyPresses,
                                    keyActiveMs = delta.keyActiveMs,
                                ),
                            )
                        }
                    }
                }
            } catch (t: Throwable) {
                Timber.e(t, "Failed to flush input statistics")
                synchronized(lock) {
                    batch.daily.forEach { (key, delta) ->
                        pendingDaily.getOrPut(key) { DailyDelta() }.apply {
                            entries += delta.entries
                            chars += delta.chars
                            activeMs += delta.activeMs
                            timedChars += delta.timedChars
                        }
                    }
                    batch.schemas.forEach { (schemaId, delta) ->
                        pendingSchemas.getOrPut(schemaId) {
                            SchemaDelta(name = delta.name, lastUsedAt = delta.lastUsedAt)
                        }.apply {
                            name = delta.name
                            entries += delta.entries
                            chars += delta.chars
                            lastUsedAt = maxOf(lastUsedAt, delta.lastUsedAt)
                        }
                    }
                    batch.keys.forEach { (key, count) ->
                        pendingKeys[key] = (pendingKeys[key] ?: 0L) + count
                    }
                    batch.code.forEach { (day, delta) ->
                        pendingCode.getOrPut(day) { CodeDelta() }.apply {
                            codingKeys += delta.codingKeys
                            codingChars += delta.codingChars
                        }
                    }
                    batch.speed.forEach { (day, delta) ->
                        pendingSpeed.getOrPut(day) { SpeedDelta() }.apply {
                            peakSpeed = maxOf(peakSpeed, delta.peakSpeed)
                            keyPresses += delta.keyPresses
                            keyActiveMs += delta.keyActiveMs
                        }
                    }
                }
            } finally {
                synchronized(lock) { flushJob = null }
            }
        }

        if (hasPending()) scheduleFlush()
    }
}
