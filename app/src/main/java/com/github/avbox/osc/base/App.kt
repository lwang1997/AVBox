package com.github.avbox.osc.base

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.StrictMode
import android.os.SystemClock

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner

import com.github.catvod.crawler.JsLoader
import com.github.avbox.osc.BuildConfig
import com.github.avbox.osc.boot.BootGuard
import com.github.avbox.osc.data.AppDataManager
import com.github.avbox.osc.data.AppGraph
import com.github.avbox.osc.data.SubtitleCachePort
import com.github.avbox.osc.data.WatchProgressCache
import com.github.avbox.osc.download.DownloadManager
import com.github.avbox.osc.download.DownloadSettings
import com.github.avbox.osc.follow.FollowReminderWorker
import com.github.avbox.osc.io.FileUtils
import com.github.avbox.osc.net.HttpClients
import com.github.avbox.osc.proxy.ProxyController
import com.github.avbox.osc.server.ControlManager
import com.github.avbox.osc.sync.AutoSync
import com.github.avbox.osc.util.AndroidLogSink
import com.github.avbox.osc.util.AndroidPlatformEnv
import com.github.avbox.osc.ui.platform.AndroidUiContext
import com.github.avbox.osc.ui.platform.PlatformApp
import com.github.avbox.osc.ui.platform.PlatformBuildInfo
import com.github.avbox.osc.util.AppContextHolder
import com.github.avbox.osc.util.ActivityStack
import com.github.avbox.osc.util.EpgUtil
import com.github.avbox.osc.util.KVKeys
import com.github.avbox.osc.player.core.KernelPlayType
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.LocalePort
import com.github.avbox.osc.util.LanguageManager
import com.github.avbox.osc.util.LanguageState
import com.github.avbox.osc.util.MmkvKeyValueStore
import com.github.avbox.osc.util.PendingRestart
import com.github.avbox.osc.util.Probe
import com.github.avbox.osc.util.VodImages
import com.github.avbox.osc.util.restartApp
import com.whl.quickjs.android.QuickJSLoader

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

import me.jessyan.autosize.AutoSizeConfig
import me.jessyan.autosize.unit.Subunits

class App : Application() {

    override fun attachBaseContext(base: Context) {
        // T1：日志与 KV 的实现已移入 :core，平台后端在这里注入。
        // 先装日志后端，之后每一步的日志都能进 logcat；此时 KV 尚未安装，
        // AppLog 读开关会回落到 BuildConfig.DEBUG（与合并前一致）。
        AppLog.sink = AndroidLogSink()
        // T2：PlatformEnv（目录/版本/assets）与 MainThread 必须在共享层任何代码之前就位，
        // 因为 :core 的 FileUtils / UserAgentPool / HttpClients 都从这里取平台能力。
        AndroidPlatformEnv.install(base)
        Probe.debug = BuildConfig.DEBUG
        Probe.step("kvInit") { KV.install(MmkvKeyValueStore(base)) }
        KV.onGet = Probe::countKvCall
        LocalePort.install { LanguageManager.resolve() }
        // 「跟随系统」档的 locale 从基础 Context 的 Configuration 取（稳定），
        // 不用 Locale.getDefault()——它会被 WebView 初始化等在运行中改写（i18n 坑 16）。
        LanguageState.systemLocaleSource = {
            val config = base.resources.configuration
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) config.locales.get(0)
            else @Suppress("DEPRECATION") config.locale
        }
        super.attachBaseContext(LanguageManager.wrap(base))
    }

    private var bootLastMs = 0L

    private fun bootMark(step: String) {
        if (!BuildConfig.DEBUG) return
        val now = SystemClock.elapsedRealtime()
        AppLog.i("echo-boot $step dt=" + (now - bootLastMs) + "ms")
        bootLastMs = now
    }

    override fun onCreate() {
        super.onCreate()
        bootLastMs = SystemClock.elapsedRealtime()
        installStrictMode()
        bootMark("installStrictMode")
        instance = this
        AppContextHolder.install(this)
        AndroidUiContext.install(this)
        PlatformBuildInfo.proxyCoreVersion = ProxyController.CORE_VERSION
        installUiPorts()
        BootGuard.install()
        bootMark("bootGuard")
        initParams()
        PendingRestart.clear()
        bootMark("initParams")
        Probe.trace("boot:httpClients") { HttpClients.init() }
        bootMark("httpClients")
        Probe.trace("boot:proxyController") { ProxyController.init(this) }
        bootMark("proxyController")
        Probe.trace("boot:epgUtil") { EpgUtil.init() }
        bootMark("epgUtil")
        Probe.trace("boot:controlManager") { ControlManager.init(this) }
        bootMark("controlManager")
        Probe.trace("boot:appDataManager") { AppDataManager.init() }
        bootMark("appDataManager")
        installSubtitleCachePort()
        bootMark("subtitleCachePort")
        installWatchProgressCachePort()
        bootMark("watchProgressCachePort")
        Probe.trace("boot:downloadManager") { DownloadManager.bootstrap() }
        bootMark("downloadManager")
        Probe.trace("boot:autoSize") {
            AutoSizeConfig.getInstance().setCustomFragment(true).unitsManager
                .setSupportDP(false)
                .setSupportSP(false)
                .setSupportSubunits(Subunits.MM)
        }
        bootMark("autoSize")
        Probe.trace("boot:quickJSLoader") { loadQuickJs() }
        bootMark("quickJSLoader")
        Probe.trace("boot:vodImages") { VodImages.init() }
        bootMark("vodImages")
        Thread({
            FileUtils.ensureNoMediaMarker()
            Probe.trace("boot:cleanPlayerCache") { FileUtils.cleanPlayerCache() }
        }, "exo-cache-boot").start()
        Probe.trace("boot:autoSync") { AutoSync.onAppLaunch() }
        Probe.trace("boot:followReminder") { FollowReminderWorker.ensureScheduled(this) }
        installAutoSyncLifecycle()
        bootMark("onCreateDone")
    }

    /**
     * `:ui` 需要的两个进程级端口：
     * - 切换语言后重启应用（Android 侧重新拉起启动 Activity 再自杀）
     * - 订阅源自带的弹幕接口地址（设置页据此区分"已设置 / 跟随线路 / 未设置"）
     */
    private fun installUiPorts() {
        PlatformApp.restart = { restartApp(this) }
        // 关掉「仅 Wi-Fi」后立刻放行队列里等网络的任务（下载队列是 Android 侧实现）。
        DownloadSettings.onWifiOnlyDisabled = { DownloadManager.retryPending() }
    }

    /**
     * T2：`:source` 的字幕引擎通过端口落库，不认识 Room。
     * 这里把端口接到 `AppGraph.cacheRepository`（Room 实现），保持原有缓存行为。
     */
    /** 观看进度缓存后端（Room）；桌面端没有 Room，默认走 :core 的空实现。 */
    private fun installWatchProgressCachePort() {
        WatchProgressCache.port = AppGraph.cacheRepository
    }

    private fun installSubtitleCachePort() {
        SubtitleCachePort.saver = { key, path ->
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                try {
                    AppGraph.cacheRepository.save(key, path)
                } catch (e: Exception) {
                    AppLog.e("SubtitleCache", e)
                }
            }
        }
    }

    /** 前后台同步：ON_START 拉增量，ON_STOP 把本机改动推上去（进程被杀则无法保证） */
    private fun installAutoSyncLifecycle() {
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                AutoSync.onForeground()
            }

            override fun onStop(owner: LifecycleOwner) {
                AutoSync.onBackground()
            }
        })
    }

    private fun loadQuickJs() {
        val previous = StrictMode.allowThreadDiskReads()
        try {
            QuickJSLoader.init()
        } finally {
            StrictMode.setThreadPolicy(previous)
        }
    }

    private fun initParams() {
        KV.put(KVKeys.PLAYER_IS_LIVE, false)
        if (!KV.contains(KVKeys.PLAY_TYPE)) {
            KV.put(KVKeys.PLAY_TYPE, 2)
        } else {
            val playType = KV.get(KVKeys.PLAY_TYPE, 2)
            // KernelPlayType.MPV = libmpv 内置内核：它也是内置实现，
            // 不能被当成「未知外置播放器」重置回 2。
            if (playType == 0 || playType == 1 ||
                (playType > 2 && playType != 13 && playType != KernelPlayType.MPV)
            ) {
                KV.put(KVKeys.PLAY_TYPE, 2)
            }
        }
    }

    private fun installStrictMode() {
        if (!BuildConfig.DEBUG) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        StrictMode.setThreadPolicy(
            StrictMode.ThreadPolicy.Builder()
                .detectDiskReads()
                .detectDiskWrites()
                .detectNetwork()
                .penaltyLog()
                .build()
        )
        StrictMode.setVmPolicy(
            StrictMode.VmPolicy.Builder()
                .detectLeakedSqlLiteObjects()
                .detectLeakedClosableObjects()
                .detectActivityLeaks()
                .detectFileUriExposure()
                .penaltyLog()
                .build()
        )
    }

    override fun onTerminate() {
        super.onTerminate()
        JsLoader.destroy()
    }

    fun getCurrentActivity(): Activity {
        return ActivityStack.getInstance().currentActivity()
    }


    companion object {
        private var instance: App? = null

        var dashData: String? = null

        @JvmStatic
        fun getInstance(): App? {
            return instance
        }
    }
}
