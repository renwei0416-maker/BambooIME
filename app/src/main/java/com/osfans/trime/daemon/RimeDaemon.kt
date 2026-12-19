// SPDX-FileCopyrightText: 2015 - 2024 Rime community
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.daemon

import android.app.PendingIntent
import android.content.Intent
import android.graphics.Color
import androidx.core.app.NotificationCompat
import com.osfans.trime.R
import com.osfans.trime.TrimeApplication
import com.osfans.trime.core.Rime
import com.osfans.trime.core.RimeApi
import com.osfans.trime.core.RuntimeOptionCache
import com.osfans.trime.core.resolveRuntimeOption
import com.osfans.trime.data.base.DataManager
import com.osfans.trime.core.RimeLifecycle
import com.osfans.trime.core.RimeMessage
import com.osfans.trime.core.lifecycleScope
import com.osfans.trime.core.whenReady
import com.osfans.trime.data.stats.InputStatsRepository
import com.osfans.trime.ui.main.LogActivity
import com.osfans.trime.util.CrashLogExporter
import com.osfans.trime.util.appContext
import com.osfans.trime.util.createNotificationChannel
import com.osfans.trime.util.readText
import com.osfans.trime.util.subprocess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import splitties.systemservices.notificationManager
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Manage the singleton instance of [Rime]
 *
 * To use rime, client should call [createSession] to obtain a [RimeSession],
 * and call [destroySession] on client destroyed. Client should not leak the instance of [RimeApi],
 * and must use [RimeSession] to access rime functionalities.
 *
 * The instance of [Rime] always exists,but whether the dispatcher runs and callback works depend on clients, i.e.
 * if no clients are connected, [Rime.finalize] will be called.
 *
 * Functions are thread-safe in this class.
 *
 * Adapted from [fcitx5-android/FcitxDaemon.kt](https://github.com/fcitx5-android/fcitx5-android/blob/364afb44dcf0d9e3db3d43a21a32601b2190cbdf/app/src/main/java/org/fcitx/fcitx5/android/daemon/FcitxDaemon.kt)
 */
object RimeDaemon {
    private val realRime by lazy { Rime() }

    private val rimeImpl by lazy { object : RimeApi by realRime {} }

    private val sessions = ConcurrentHashMap<String, RimeSession>()

    /**
     * 引擎生命周期控制线程：所有 startup / finalize / restart / 部署都在这里排队，
     * 主线程只投递任务，不再等待引擎锁。
     */
    private val controlDispatcher =
        Executors
            .newSingleThreadExecutor { runnable ->
                Thread(runnable, "rime-control").apply { isDaemon = true }
            }.asCoroutineDispatcher()
    private val controlScope = CoroutineScope(SupervisorJob() + controlDispatcher)

    /** 部署期间暂时没有会话也不能停引擎；结束后由 [leaseEngine] 归还。 */
    private val engineLeases = AtomicInteger(0)

    /** restartRime 正在执行（含 rime-main 内的 finalize + startup 等待期间）。 */
    private val restartInProgress = AtomicBoolean(false)

    /** 面板切换（切方案/切布局）从点击起占住，直到写盘、部署与重载全部结束。 */
    private val switchInProgress = AtomicBoolean(false)

    /** 是否有一次面板切换正在进行（含随后的部署/重载）。 */
    val isSwitching: Boolean get() = switchInProgress.get()

    /** 占用「切换中」标记（主线程调用）；返回 false 表示上一次切换还没结束。 */
    fun tryBeginSwitch(): Boolean = switchInProgress.compareAndSet(false, true)

    /** 释放「切换中」标记（可重复调用）。 */
    fun endSwitch() {
        switchInProgress.set(false)
    }

    /**
     * 输入锁：切换中，或引擎正在部署/重启。期间虚拟/物理键盘的按键一律不进 Rime，
     * 主线程读运行时选项只走缓存/默认值，等部署或重载结束后自动恢复输入。
     */
    val isInputLocked: Boolean
        get() = switchInProgress.get() || restartInProgress.get() || Rime.isDeploying

    private fun establish(name: String) = object : RimeSession {
        private inline fun <T> ensureEstablished(block: () -> T) = if (sessions.containsKey(name)) {
            block()
        } else {
            throw IllegalStateException("Session $name is not established")
        }

        override fun <T> run(block: suspend RimeApi.() -> T): T = ensureEstablished {
            runBlocking { block(rimeImpl) }
        }

        override suspend fun <T> runOnReady(block: suspend RimeApi.() -> T): T = ensureEstablished {
            realRime.lifecycle.whenReady { block(rimeImpl) }
        }

        override fun runIfReady(block: suspend RimeApi.() -> Unit) {
            ensureEstablished {
                if (realRime.isReady) {
                    realRime.lifecycleScope.launch {
                        block(rimeImpl)
                    }
                }
            }
        }

        override val lifecycleScope: CoroutineScope
            get() = realRime.lifecycle.lifecycleScope
    }

    fun createSession(name: String): RimeSession {
        sessions[name]?.let { return it }
        val session = establish(name)
        val existing = sessions.putIfAbsent(name, session)
        if (existing != null) return existing
        scheduleReconcile()
        return session
    }

    fun destroySession(name: String) {
        if (sessions.remove(name) != null) {
            scheduleReconcile()
        }
    }

    /**
     * 在引擎控制线程上补做「有会话/有租约 -> 启动，二者都没有 -> 停止」的状态转换。
     *
     * 会话的增删不阻塞主线程；若启动尚未完成就已经没有会话，等 READY 后再停，避免在
     * STARTING 状态下调用 finalize 被忽略而留下空跑的引擎。
     */
    private suspend fun reconcileEngine() {
        if (sessions.isNotEmpty() || engineLeases.get() > 0) {
            if (realRime.lifecycle.currentState == RimeLifecycle.State.STOPPED) {
                realRime.startup()
            }
            return
        }
        when (realRime.lifecycle.currentState) {
            RimeLifecycle.State.READY -> realRime.finalize()
            RimeLifecycle.State.STARTING -> {
                realRime.lifecycle.whenReady {
                    if (sessions.isEmpty() && engineLeases.get() == 0 &&
                        realRime.lifecycle.currentState == RimeLifecycle.State.READY
                    ) {
                        realRime.finalize()
                    }
                }
            }
            RimeLifecycle.State.STOPPING, RimeLifecycle.State.STOPPED -> Unit
        }
    }

    private fun scheduleReconcile() {
        controlScope.launch { reconcileEngine() }
    }

    /**
     * 部署/重载期间占住引擎，防止最后一个会话刚好销毁时把引擎 finalize 掉。
     * 必须在 IO/工作线程调用；关闭时若已无会话会把引擎停掉。
     */
    fun acquireEngineLease(): AutoCloseable {
        engineLeases.incrementAndGet()
        scheduleReconcile()
        val released = AtomicBoolean(false)
        return AutoCloseable {
            if (released.compareAndSet(false, true)) {
                engineLeases.decrementAndGet()
                scheduleReconcile()
            }
        }
    }

    /**
     * Reuse a session for remote service
     */
    fun getFirstSessionOrNull() = sessions.firstNotNullOfOrNull { it.value }

    val isAsciiMode: Boolean get() = realRime.statusCached.isAsciiMode
    val isComposing: Boolean get() = realRime.statusCached.isComposing

    /** 当前方案 id；引擎没起时为空串（设置页判「改哪份 custom」用）。 */
    val currentSchemaId: String
        get() = if (realRime.isReady) realRime.statusCached.schemaId.orEmpty() else ""

    /**
     * 引擎正在部署/重启，或刚启动还没有可用方案。
     *
     * 覆盖全量部署、静默重启、restartRime 执行中、startup 维护任务以及 schema 未就绪期间；
     * 键盘切换只在!isDeploying 时记录记忆、回写布局并触发布局 patch/部署。
     */
    val isDeploying: Boolean
        get() =
            restartInProgress.get() ||
                Rime.isDeploying ||
                !realRime.isReady ||
                currentSchemaId.isBlank()

    /**
     * 主线程读运行时选项：优先读 [RuntimeOptionCache]；缓存未命中且引擎空闲时才同步读一次，
     * 部署/重启期间不做同步读、直接返回 [default]，避免主线程卡在 rime-main 队列上。
     */
    fun runtimeOption(
        option: String,
        default: Boolean = false,
    ): Boolean =
        resolveRuntimeOption(
            cached = RuntimeOptionCache.get(option),
            deploying = isDeploying || switchInProgress.get(),
            default = default,
        ) {
            getFirstSessionOrNull()?.run { getRuntimeOption(option) } ?: default
        }

    private val deployStateListeners = CopyOnWriteArrayList<(RimeMessage.DeployMessage.State) -> Unit>()

    /** 监听部署状态（静默部署也会回调）；返回取消注册的函数。 */
    fun addDeployStateListener(listener: (RimeMessage.DeployMessage.State) -> Unit): () -> Unit {
        deployStateListeners.add(listener)
        return { deployStateListeners.remove(listener) }
    }

    val hasMenu: Boolean get() = realRime.hasMenu
    val isPaging: Boolean get() = realRime.paging

    private const val CHANNEL_ID = "rime-daemon"
    private const val MESSAGE_ID = 2331
    private var restartId = 0

    /** 静默部署（自动布局同步等）期间不弹「部署中」通知；部署结束或超时后恢复。 */
    @Volatile
    private var suppressDeployNotification = false

    private const val SUPPRESS_DEPLOY_TIMEOUT = 30_000L

    init {
        createNotificationChannel(
            CHANNEL_ID,
            appContext.getString(R.string.rime_daemon),
        )
        TrimeApplication.getInstance().coroutineScope.launch {
            realRime.messageFlow.collect {
                handleRimeMessage(it)
            }
        }
    }

    private inline fun sendNotification(
        id: Int,
        buildAction: NotificationCompat.Builder.() -> Unit,
    ) {
        val builder =
            NotificationCompat
                .Builder(appContext, CHANNEL_ID)
                .setContentTitle(appContext.getString(R.string.rime_daemon))
        builder.buildAction()
        builder.build().let { notificationManager.notify(id, it) }
    }

    /**
     * Restart Rime instance to deploy while keep the session
     *
     * 重启在 rime-main 线程内原地完成（[Rime.restartEngine]），dispatcher 全程不停：
     * 期间键盘绘制/输入等 rime 调用排队等待，不会抛 "Dispatcher is not in running state!"。
     *
     * @param silent 不弹「正在重新启动 Rime / 部署中」通知（自动布局同步用）
     */
    suspend fun restartRime(fullCheck: Boolean = false, silent: Boolean = false): Boolean =
        withContext(controlDispatcher) {
            restartRimeOnControl(fullCheck, silent)
        }

    private fun restartRimeOnControl(fullCheck: Boolean, silent: Boolean): Boolean {
        restartInProgress.set(true)
        try {
            val id = restartId++
            if (!fullCheck && !silent) {
                sendNotification(id) {
                    setSmallIcon(R.drawable.ic_baseline_sync_24)
                    setContentTitle(appContext.getString(R.string.rime_daemon))
                    setContentText(appContext.getString(R.string.restarting_rime))
                    setOngoing(true)
                    setProgress(100, 0, true)
                    setPriority(NotificationCompat.PRIORITY_HIGH)
                }
            }
            if (silent) {
                suppressDeployNotification = true
                TrimeApplication.getInstance().coroutineScope.launch {
                    delay(SUPPRESS_DEPLOY_TIMEOUT)
                    suppressDeployNotification = false
                }
            }
            val ok = if (realRime.isReady) {
                runBlocking { realRime.restartEngine() }
            } else {
                // 引擎没在运行（例如没有任何会话）或正在启动：沿用启动路径，别往已停止的
                // dispatcher 派发任务。
                realRime.startup()
                false
            }
            if (!fullCheck && !silent) {
                notificationManager.cancel(id)
            }
            if (!ok) {
                // 兜底：退回原来的整机重启，保证一定能恢复。
                realRime.finalize()
                realRime.startup()
            }
            return ok
        } finally {
            restartInProgress.set(false)
        }
    }

    /**
     * 定向部署单个方案并原地重载（面板布局切换用）。
     *
     * 在 rime-main 线程内串行执行、与 [restartRime] 共用 [lock]，不发通知也不发 DeployMessage；
     * 前提不满足或失败返回 false，调用方回退 [restartRime]。
     */
    suspend fun deploySchemaAndReload(schemaFile: String, schemaId: String): Boolean =
        withContext(controlDispatcher) {
            if (!realRime.isReady) return@withContext false
            restartInProgress.set(true)
            try {
                runBlocking { realRime.deploySchemaAndReload(schemaFile, schemaId) }
            } finally {
                restartInProgress.set(false)
            }
        }

    private suspend fun handleRimeMessage(it: RimeMessage<*>) {
        if (it is RimeMessage.CommitTextMessage) {
            val text = it.data.text
            if (!text.isNullOrEmpty()) {
                val status = realRime.statusCached
                InputStatsRepository.recordRimeCommit(
                    text = text,
                    schemaId = status.schemaId,
                    schemaName = status.schemaName,
                )
            }
            return
        }
        if (it is RimeMessage.SchemaMessage) {
            InputStatsRepository.markSchemaUsed(it.data.id, it.data.name)
            return
        }
        if (it is RimeMessage.DeployMessage) {
            deployStateListeners.forEach { listener ->
                runCatching { listener(it.data) }
            }
            if (suppressDeployNotification) {
                if (it.data != RimeMessage.DeployMessage.State.Start) {
                    suppressDeployNotification = false
                }
                return
            }
            val buildNotification: NotificationCompat.Builder.() -> Unit
            when (it.data) {
                RimeMessage.DeployMessage.State.Start -> {
                    buildNotification = {
                        setSmallIcon(R.drawable.ic_baseline_refresh_reversed_24)
                        setContentText(appContext.getString(R.string.deploy_progress))
                        setProgress(0, 0, true)
                        setOngoing(true)
                        setAutoCancel(false)
                        setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    }
                    withContext(Dispatchers.IO) { subprocess("logcat", "--clear") }
                }

                RimeMessage.DeployMessage.State.Success -> {
                    buildNotification = {
                        setSmallIcon(R.drawable.ic_baseline_refresh_reversed_24)
                        setColor(Color.GREEN)
                        setContentText(appContext.getString(R.string.deploy_finish))
                        setOngoing(false)
                        setTimeoutAfter(3000L)
                        setAutoCancel(true)
                        setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    }
                }

                RimeMessage.DeployMessage.State.Failure -> {
                    // glog tags its logcat output with ProgramInvocationShortName(),
                    // i.e. the `app_name` passed to RimeTraits (see rime_jni.cc).
                    val log =
                        buildString {
                            appendLine("userDataDir: ${DataManager.userDataDir}")
                            appendLine("sharedDataDir: ${DataManager.sharedDataDir}")
                            appendLine()
                            append(
                                subprocess(
                                    "logcat", "-v", "brief", "-s", "rime.bambooime:W", "-d",
                                ).readText(),
                            )
                        }
                    try {
                        CrashLogExporter.exportDeployFailure(appContext, log)
                    } catch (_: Exception) {}
                    val intent =
                        Intent(appContext, LogActivity::class.java).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                            putExtra(LogActivity.FROM_DEPLOY, true)
                            putExtra(LogActivity.DEPLOY_FAILURE_TRACE, log)
                        }
                    buildNotification = {
                        setSmallIcon(R.drawable.ic_baseline_warning_24)
                        setColor(Color.YELLOW)
                        setContentText(appContext.getString(R.string.view_deploy_failure_log))
                        setContentIntent(
                            PendingIntent.getActivity(
                                appContext,
                                0,
                                intent,
                                PendingIntent.FLAG_ONE_SHOT or
                                    PendingIntent.FLAG_IMMUTABLE,
                            ),
                        )
                        setOngoing(false)
                        setAutoCancel(true)
                        setPriority(NotificationCompat.PRIORITY_HIGH)
                    }
                }
            }
            sendNotification(MESSAGE_ID, buildNotification)
        }
    }
}
