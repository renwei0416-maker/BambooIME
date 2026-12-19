/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime

import android.app.Application
import com.osfans.trime.util.BambooLog
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import com.osfans.trime.data.clipboard.ClipboardHistoryStore
import com.osfans.trime.data.clipboard.SyncClipboardManager
import com.osfans.trime.data.storage.UserDataMigration
import com.osfans.trime.data.CacheJanitor
import com.osfans.trime.data.db.ClipboardHelper
import com.osfans.trime.data.db.SyncEntryType
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.lua.LuaSeed
import com.osfans.trime.data.theme.BambooThemeSeed
import com.osfans.trime.core.NnlmContext
import com.osfans.trime.data.theme.ColorManager
import com.osfans.trime.actions.bamboo.BambooPrefs
import com.osfans.trime.actions.phrase.PhrasePrefs
import com.osfans.trime.actions.phrase.PhraseStore
import com.osfans.trime.data.theme.ThemeManager
import com.osfans.trime.update.UpdateCenter
import com.osfans.trime.ime.clipboard.ScreenshotClipboardWatcher
import com.osfans.trime.link.MultiModelRecognizer
import com.osfans.trime.link.SherpaSpeechClient
import com.osfans.trime.link.WxSpeechClient
import com.osfans.trime.actions.ocr.OcrRecognizer
import com.osfans.trime.actions.handwriting.HandwritingRecognizer
import com.osfans.trime.data.prefs.MemoryPrefs
import com.osfans.trime.util.memory.IdleReclaimer
import com.osfans.trime.receiver.RimeIntentReceiver
import com.osfans.trime.ui.main.LogActivity
import com.osfans.trime.util.CrashLogExporter
import com.osfans.trime.util.MainThreadWatchdog
import com.osfans.trime.util.isNightMode
import com.osfans.trime.util.toast
import com.osfans.trime.worker.BackgroundSyncWork
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.delay
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import splitties.systemservices.clipboardManager
import timber.log.Timber
import kotlin.system.exitProcess

/**
 * Custom Application class.
 * Application class will only be created once when the app run,
 * so you can init a "global" class here, whose methods serve other
 * classes everywhere.
 */
class TrimeApplication : Application() {
    val coroutineScope = MainScope() + CoroutineName("TrimeApplication")

    private val rimeIntentReceiver = RimeIntentReceiver()

    private fun registerBroadcastReceiver() {
        val intentFilter =
            IntentFilter().apply {
                addAction(RimeIntentReceiver.ACTION_DEPLOY)
                addAction(RimeIntentReceiver.ACTION_SYNC_USER_DATA)
            }
        ContextCompat.registerReceiver(
            this,
            rimeIntentReceiver,
            intentFilter,
            PERMISSION_TEST_INPUT_METHOD,
            null,
            ContextCompat.RECEIVER_EXPORTED,
        )
    }

    override fun onCreate() {
        super.onCreate()
        installCrashHandler()
        instance = this
        try {
            if (BuildConfig.DEBUG) {
                Timber.plant(
                    object : Timber.DebugTree() {
                        override fun createStackElementTag(element: StackTraceElement): String = "${super.createStackElementTag(element)}|${element.fileName}:${element.lineNumber}"

                        override fun log(
                            priority: Int,
                            tag: String?,
                            message: String,
                            t: Throwable?,
                        ) {
                            super.log(
                                priority,
                                "[${Thread.currentThread().name}] ${tag?.substringBefore('|')}",
                                "${tag?.substringAfter('|')}] $message",
                                t,
                            )
                        }
                    },
                )
            } else {
                Timber.plant(
                    object : Timber.Tree() {
                        override fun isLoggable(
                            tag: String?,
                            priority: Int,
                        ): Boolean = priority >= Log.WARN

                        override fun log(
                            priority: Int,
                            tag: String?,
                            message: String,
                            t: Throwable?,
                        ) {
                            // 正式包只保留警告与错误；DEBUG/INFO 调用由 R8 去掉，这里再兜底过滤。
                            if (priority < Log.WARN) return
                            // 正式包里不输出开发期的诊断流水（下载测速、词库安装等）。
                            if (message.startsWith("glossary:") ||
                                message.startsWith("Glossary mirror:") ||
                                message.startsWith("Voice model")
                            ) {
                                return
                            }
                            if (t != null) {
                                Log.println(
                                    priority,
                                    "[${Thread.currentThread().name}]",
                                    "$message\n${Log.getStackTraceString(t)}",
                                )
                            } else {
                                Log.println(priority, "[${Thread.currentThread().name}]", message)
                            }
                        }
                    },
                )
            }
            // 主线程心跳看门狗是调试诊断：正式包不启线程、不写 watchdog 日志。
            if (BuildConfig.BAMBOO_LOG_TO_FILE) {
                MainThreadWatchdog.start()
            }
            val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(applicationContext)
            val appPrefs = AppPrefs.initDefault(sharedPreferences)
            // 上次数据目录迁移若中途中断，按 journal 收尾（以已写入的 pref 为准）。
            // 必须放在 AppPrefs.initDefault 之后：recoverIfNeeded 依赖 pref 判断该保留哪一侧，
            // 否则读不到 pref 会在「pref 已切换、源目录未删」时误删目标目录。
            runCatching { UserDataMigration.recoverIfNeeded(applicationContext) }
            // 旧版本把内部目录写成 /data/data/…，统一归位为 canonical 写法并修正被误记的外部位置。
            runCatching { UserDataMigration.normalizePrefs(applicationContext) }
            // 出厂主题（Gboard）+ 字体先铺到用户主题目录，必须在首次读取主题之前。
            BambooThemeSeed.ensure(this)
            LuaSeed.ensure(this)
            ThemeManager.initNative()
            // 打开 native 侧 nnlm 日志开关（debug 版才真正写文件）。必须在 native 初始化之后，
            // 否则 loadLibrary/setDebugNative 会因 native 未就绪而失败并被静默吞掉。
            runCatching { NnlmContext.warmUp() }
            // 自定义短语：读开关，并把内置种子文件铺到程序目录（只在文件缺失时铺一次，升级不覆盖）。
            PhrasePrefs.init(this)
            runCatching { PhraseStore.ensureSeeded() }
            // 后台静默检查更新：启动 20 秒后跑一次，一天最多一次（UpdateCenter 内部判断）。
            coroutineScope.launch {
                delay(20_000L)
                runCatching { UpdateCenter.silentCheck(applicationContext) }
                    .getOrNull()
                    ?.let { toast(getString(R.string.update_found_toast, it.versionName)) }
            }
            // record last pid for crash logs
            appPrefs.internal.pid.apply {
                val currentPid = Process.myPid()
                lastPid = getValue()
                Timber.d("Last pid is $lastPid. Set it to current pid: $currentPid")
                setValue(currentPid)
            }
            ClipboardHelper.init(applicationContext)
            initScreenshotWatcher(sharedPreferences)
            initSyncClipboardManager(sharedPreferences)
            registerBroadcastReceiver()
            MemoryPrefs.init(applicationContext)
            registerIdleReclaimers()
            registerScreenOffReceiver()
            startWorkManager()
            coroutineScope.launch {
                // 正式包默认不产生任何日志文件；只有用户主动打开「日志落盘」才写。
                if (BuildConfig.BAMBOO_LOG_TO_FILE) {
                    runCatching { CrashLogExporter.checkAndExportHistoricalExits(applicationContext, getLastPid()) }
                    runCatching { CrashLogExporter.cleanupOldLogs() }
                }
            }
            // 兜底清理历史下载残留：只删 7 天前的 sherpa_* 半截 zip / *.tmp / *.part，不碰正在用的文件
            coroutineScope.launch {
                runCatching { CacheJanitor.purgeStale(applicationContext) }
            }
        } catch (e: Exception) {
            e.fillInStackTrace()
            return
        }
    }

    /**
     * 注册三个可空闲释放的模型：语音、手写、拍照识字。
     *
     * 释放只清 native 会话，模型文件仍在用户目录；下一次使用由各模块自行懒加载。
     */
    private fun registerIdleReclaimers() {
        IdleReclaimer.register(
            IdleReclaimer.Entry(
                name = "voice",
                label = "语音",
                // 解码中的会话不算「闲置」：MultiModelRecognizer 的 native 会话正在用，
                // 释放与解码并发就是 use-after-free（过去键盘进程消失的主因之一）。
                isBusy = {
                    SherpaSpeechClient.isHolding() || WxSpeechClient.isHolding() ||
                        MultiModelRecognizer.isBusy()
                },
                release = {
                    SherpaSpeechClient.releaseEngineForMemoryPressure()
                    WxSpeechClient.releaseEngineForMemoryPressure()
                    // 「其它多模型」（Paraformer / SenseVoice）的识别会话由本类独立持有，
                    // 前面两个客户端放不掉它，必须单独释放。
                    MultiModelRecognizer.release()
                },
                loaded = {
                    SherpaSpeechClient.isEngineLoaded() || WxSpeechClient.isEngineLoaded() ||
                        MultiModelRecognizer.isLoaded()
                },
                pinned = { MemoryPrefs.voicePinned },
            ),
        )
        IdleReclaimer.register(
            IdleReclaimer.Entry(
                name = "handwriting",
                label = "手写",
                isBusy = { com.osfans.trime.actions.handwriting.HandwritingWindow.isBoardVisible },
                release = { HandwritingRecognizer.release() },
                loaded = { HandwritingRecognizer.isReady },
            ),
        )
        IdleReclaimer.register(
            IdleReclaimer.Entry(
                name = "ocr",
                label = "识图",
                isBusy = { com.osfans.trime.actions.ocr.OcrWindow.isPanelVisible },
                release = { OcrRecognizer.release() },
                loaded = { OcrRecognizer.isReady() },
            ),
        )
        IdleReclaimer.start()
    }

    /** 息屏时用户不在打字，把三个模型都放掉。 */
    private fun registerScreenOffReceiver() {
        ContextCompat.registerReceiver(
            this,
            object : android.content.BroadcastReceiver() {
                override fun onReceive(context: android.content.Context?, intent: android.content.Intent?) {
                    if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                        IdleReclaimer.releaseAll()
                    }
                }
            },
            IntentFilter(Intent.ACTION_SCREEN_OFF),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        IdleReclaimer.onTrimMemory(level)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        try {
            ColorManager.onSystemNightModeChange(newConfig.isNightMode())
        } catch (e: Exception) {
            Timber.w(e, "Something wrong on configuration changed")
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        // 三个语音识别会话都常驻输入法进程：内存吃紧时全部放掉，下次使用时各自懒加载。
        // 有任何一个正在用（按住说话 / 正在解码）就整体放弃，避免释放掉正在解码的 native 句柄。
        val busy = SherpaSpeechClient.isHolding() || WxSpeechClient.isHolding() ||
            MultiModelRecognizer.isBusy()
        if (!busy) {
            runCatching { SherpaSpeechClient.releaseEngineForMemoryPressure() }
            runCatching { WxSpeechClient.releaseEngineForMemoryPressure() }
            runCatching { MultiModelRecognizer.release() }
        }
    }

    /**
     * 崩溃取证：debug 也装上，把堆栈写进 `Documents/BambooIME[Debug]/logs/`。
     *
     * 上游原本只在 release 装（debug 指望 logcat），但我们没有 adb，
     * 所以 debug 下也必须落文件，否则「输入法整个消失」这类崩溃查不到原因。
     */
    private fun installCrashHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            // 同上：正式包默认不写崩溃文件，避免用户目录被日志撑大。
            if (BuildConfig.BAMBOO_LOG_TO_FILE) {
                runCatching { CrashLogExporter.exportCrash(applicationContext, error) }
            }
            runCatching {
                BambooLog.core.d(
                    "crash",
                    "thread=" + thread.name + " " + error.javaClass.name + ": " + error.message,
                )
                BambooLog.core.d("crash", error.stackTraceToString())
            }
            if (BuildConfig.DEBUG) {
                // debug：写完文件就交回系统默认处理（进程结束），不弹 LogActivity 打断手势
                previous?.uncaughtException(thread, error) ?: exitProcess(10)
            } else {
                val crashTime = System.currentTimeMillis()
                val sharedPrefs = PreferenceManager.getDefaultSharedPreferences(applicationContext)
                val lastCrashTimePrefKey = "last_crash_time"
                val lastCrashTime = sharedPrefs.getLong(lastCrashTimePrefKey, -1L)
                sharedPrefs.edit(commit = true) {
                    putLong(lastCrashTimePrefKey, crashTime)
                }
                if (crashTime - lastCrashTime <= 10_000L) {
                    // continuous crashes within 10 seconds, maybe in a crash loop. just bail
                    exitProcess(10)
                }
                runCatching {
                    startActivity(
                        Intent(applicationContext, LogActivity::class.java).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                            putExtra(LogActivity.FROM_CRASH, true)
                            val truncated =
                                error.stackTraceToString().let {
                                    if (it.length > MAX_STACKTRACE_SIZE) {
                                        it.take(MAX_STACKTRACE_SIZE) + "<truncated>"
                                    } else {
                                        it
                                    }
                                }
                            putExtra(LogActivity.CRASH_STACK_TRACE, truncated)
                        },
                    )
                }
                exitProcess(10)
            }
        }
    }

    private fun startWorkManager() {
        coroutineScope.launch {
            BackgroundSyncWork.start(applicationContext)
        }
    }

    private fun initSyncClipboardManager(sharedPreferences: SharedPreferences) {
        val appPrefs = AppPrefs.defaultInstance()
        val clipboardPrefs = appPrefs.clipboard
        val historyStore = ClipboardHistoryStore(ClipboardHelper.clipboardSyncDao)

        val mainHandler = Handler(Looper.getMainLooper())

        val manager = SyncClipboardManager(
            context = applicationContext,
            prefs = clipboardPrefs,
            scope = coroutineScope,
            listener = object : SyncClipboardManager.Listener {
                override fun onPulledNewContent(text: String) {
                    mainHandler.post {
                        applicationContext.toast(R.string.sync_clipboard_pulled_toast)
                        coroutineScope.launch {
                            ClipboardHelper.importRemoteEntry(text)
                        }
                    }
                }

                override fun onUploadSuccess() {}

                override fun onUploadFailed(reason: String?) {
                    mainHandler.post {
                        val msg = resources.getString(
                            R.string.sync_clipboard_upload_failed_toast,
                            reason ?: "unknown",
                        )
                        applicationContext.toast(msg)
                    }
                }

                override fun onFilePulled(type: SyncEntryType, fileName: String, serverFileName: String) {
                    mainHandler.post {
                        val msg = resources.getString(
                            R.string.sync_clipboard_file_received_toast,
                            fileName,
                        )
                        applicationContext.toast(msg)
                    }
                }
            },
            clipboardStore = historyStore,
        )
        syncClipboardManager = manager

        if (clipboardPrefs.syncClipboardEnabled) {
            manager.start()
        }

        sharedPreferences.registerOnSharedPreferenceChangeListener { _, key ->
            if (key == null) return@registerOnSharedPreferenceChangeListener
            if (key == AppPrefs.Clipboard.SYNC_CLIPBOARD_ENABLED ||
                key == AppPrefs.Clipboard.SYNC_CLIPBOARD_SERVER_BASE ||
                key == AppPrefs.Clipboard.SYNC_CLIPBOARD_USERNAME ||
                key == AppPrefs.Clipboard.SYNC_CLIPBOARD_PASSWORD ||
                key == AppPrefs.Clipboard.SYNC_CLIPBOARD_AUTO_PULL ||
                key == AppPrefs.Clipboard.SYNC_CLIPBOARD_PULL_INTERVAL_SEC ||
                key == AppPrefs.Clipboard.SYNC_CLIPBOARD_SERVER_TYPE ||
                key == AppPrefs.Clipboard.SYNC_CLIPBOARD_S3_REGION ||
                key == AppPrefs.Clipboard.SYNC_CLIPBOARD_S3_BUCKET ||
                key == AppPrefs.Clipboard.SYNC_CLIPBOARD_S3_OBJECT_PREFIX ||
                key == AppPrefs.Clipboard.SYNC_CLIPBOARD_S3_FORCE_PATH_STYLE ||
                key == AppPrefs.Clipboard.SYNC_CLIPBOARD_SIGNALR_ENABLED ||
                key == AppPrefs.Clipboard.SYNC_CLIPBOARD_AUTO_DOWNLOAD_MAX_SIZE ||
                key == AppPrefs.Clipboard.SYNC_CLIPBOARD_WEBDAV_REMOTE_PATH
            ) {
                Timber.d("Sync clipboard pref changed: $key")
                manager.onPrefsChanged()
            }
        }
    }

    private var screenshotWatcher: ScreenshotClipboardWatcher? = null

    private fun initScreenshotWatcher(sharedPreferences: SharedPreferences) {
        val appPrefs = AppPrefs.defaultInstance()
        val screenshotWatchPref = appPrefs.clipboard.clipboardScreenshotWatch
        Timber.d("Screenshot watcher init: preference value = ${screenshotWatchPref.getValue()}")
        if (screenshotWatchPref.getValue()) {
            startScreenshotWatcher()
        }
        sharedPreferences.registerOnSharedPreferenceChangeListener { _, key ->
            if (key == AppPrefs.Clipboard.CLIPBOARD_SCREENSHOT_WATCH) {
                Timber.d("Screenshot watch pref changed: ${screenshotWatchPref.getValue()}")
                if (screenshotWatchPref.getValue()) {
                    startScreenshotWatcher()
                } else {
                    stopScreenshotWatcher()
                }
            }
        }
    }

    private fun startScreenshotWatcher() {
        if (screenshotWatcher == null) {
            screenshotWatcher = ScreenshotClipboardWatcher(
                this,
                clipboardManager,
            )
        }
        screenshotWatcher?.start()
    }

    private fun stopScreenshotWatcher() {
        screenshotWatcher?.stop()
        screenshotWatcher = null
    }

    companion object {
        private var instance: TrimeApplication? = null
        private var lastPid: Int? = null

        fun getInstance() = instance ?: throw IllegalStateException("Trime application is not created!")

        fun getLastPid() = lastPid

        private var syncClipboardManager: SyncClipboardManager? = null

        fun getSyncClipboardManager() = syncClipboardManager

        private const val MAX_STACKTRACE_SIZE = 128000

        /**
         * This permission is requested by com.android.shell, makes it possible to start
         * deploy from `adb shell am` command:
         * ```sh
         * adb shell am broadcast -a com.osfans.trime.action.DEPLOY
         * ```
         * https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-7.0.0_r1/packages/Shell/AndroidManifest.xml#67
         *
         * other candidate: android.permission.TEST_INPUT_METHOD requires Android 14
         * https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-14.0.0_r1/packages/Shell/AndroidManifest.xml#628
         */
        const val PERMISSION_TEST_INPUT_METHOD = "android.permission.READ_INPUT_STATE"
    }
}
