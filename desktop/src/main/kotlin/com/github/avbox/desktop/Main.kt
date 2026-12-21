package com.github.avbox.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowDecoration
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import coil3.compose.setSingletonImageLoaderFactory
import coil3.ImageLoader
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import okhttp3.OkHttpClient
import com.github.avbox.desktop.data.DesktopConfigRepository
import com.github.avbox.desktop.data.DesktopGraph
import com.github.avbox.desktop.data.DesktopSourceClient
import com.github.avbox.desktop.page.DesktopBrowsePage
import com.github.avbox.desktop.page.DesktopFollowingPage
import com.github.avbox.desktop.page.DesktopLivePage
import com.github.avbox.desktop.page.DesktopPlayerLauncher
import com.github.avbox.desktop.page.DesktopPlayerPage
import com.github.avbox.desktop.page.DesktopRecordsPage
import com.github.avbox.desktop.page.DesktopSettingsPage
import com.github.avbox.desktop.page.DesktopToastHost
import com.github.avbox.desktop.page.DesktopUpdateDialog
import com.github.avbox.desktop.page.LocalPlayerKeyRouter
import com.github.avbox.desktop.page.PlayerKeyRouter
import com.github.avbox.desktop.page.PlayerLaunch
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.net.HttpClients
import com.github.avbox.osc.ui.navbar.NavAxis
import com.github.avbox.osc.ui.platform.LocalPlatformBackDispatcher
import com.github.avbox.osc.ui.platform.PlatformLoadingIndicator
import com.github.avbox.osc.ui.platform.PlatformBackDispatcher
import com.github.avbox.osc.ui.page.ConfigTmdbActions
import com.github.avbox.osc.ui.page.ConfigTmdbScreen
import com.github.avbox.osc.ui.page.ConfigTmdbState
import com.github.avbox.osc.ui.page.MainShell
import com.github.avbox.osc.ui.page.MainShellTab
import com.github.avbox.osc.ui.page.TmdbPosterStyle
import com.github.avbox.osc.ui.page.ThemeSettingsScreen
import com.github.avbox.osc.ui.page.TmdbTest
import com.github.avbox.osc.ui.theme.AVBoxTheme
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.HomeSettings
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.PropertiesFileStore
import com.github.avbox.osc.util.TmdbImageQuality
import com.github.avbox.osc.util.VodPicHeaders
import com.github.avbox.ui.resources.Res
import com.github.avbox.ui.resources.ic_tab_following
import com.github.avbox.ui.resources.ic_tab_home
import com.github.avbox.ui.resources.ic_tab_mine
import com.github.avbox.ui.resources.ic_tab_records
import com.github.avbox.ui.resources.tab_following
import com.github.avbox.ui.resources.tab_home
import com.github.avbox.ui.resources.tab_mine
import com.github.avbox.ui.resources.tab_records
import kotlinx.coroutines.launch
import java.io.File

/** 窗口/任务栏图标：与 jpackage 使用同一枚 PNG（资源在 desktop/src/main/resources/icons）。 */
private fun loadWindowIcon(): BitmapPainter? = runCatching {
    val stream = object {}.javaClass.getResourceAsStream("/icons/app.png") ?: return null
    stream.use { BitmapPainter(javax.imageio.ImageIO.read(it).toComposeImageBitmap()) }
}.getOrNull()

/** 托盘图标：与窗口/jpackage 同一枚 PNG。 */
private fun loadTrayImage(): java.awt.Image? = runCatching {
    object {}.javaClass.getResourceAsStream("/icons/app.png")?.use { javax.imageio.ImageIO.read(it) }
}.getOrNull()

/** 从托盘恢复主窗口：显示并置前。 */
private fun showMainWindow(window: java.awt.Window) {
    runCatching {
        window.isVisible = true
        window.toFront()
        window.requestFocus()
    }
}

/** 桌面端数据目录：`~/.avbox`（与安装目录分离，便于升级不丢配置）。 */
private fun appDataDir(): File = File(System.getProperty("user.home"), ".avbox")

/** 顶部调试入口：共享 UI、配置解析、桌面专属页。 */
private enum class DebugTab(val title: String) {
    Browse("浏览（真实数据）"),
    Theme("共享 UI（主题设置）"),
    Tmdb("共享 UI（TMDB 配置页）"),
    ConfigDebug("配置诊断"),
    Folder("分区页（桌面）"),
    Web("网页（JavaFX WebView）"),
    Log("桌面日志"),
}

@OptIn(ExperimentalComposeUiApi::class)
fun main(args: Array<String>) {
    val dataDir = appDataDir()
    val debugUi = args.contains("--debug-ui")
    DesktopPlatform.install(dataDir, versionName = DesktopVersion.current)
    // UI 线程卡顿探针：卡顿时日志里会出现 `edt stall Nms`，用来区分 EDT 被堵还是渲染/网络慢
    DesktopRenderDiagnostics.startEdtWatchdog()
    // Room 数据层根（懒建库；HistoryWriter 注入在 DesktopDatabase.get 内完成）
    DesktopGraph.dataDir = dataDir
    // 观看进度后端：手机端在 App.onCreate 里接到 Room 的 cache 表，桌面端漏接的话
    // WatchProgressStore 写进 Noop 端口 → 进度只存在内存索引里，起播永远从 0 开始
    com.github.avbox.osc.data.WatchProgressCache.port = DesktopGraph.cacheRepository
    // 下载引擎：复用同一张 download_task 表，启动时把未完成任务停到「已暂停」
    com.github.avbox.desktop.data.DesktopDownloadManager.bootstrap(dataDir)
    // 与上游桌面版同构的 kv.properties：可直接读到它们写下的 api_url / desktop_* / cache_*
    KV.install(PropertiesFileStore(dataDir))
    // HttpClients 是 :core 里的共享 OkHttp 客户端（含 DoH / 代理选择器），业务请求都走它
    HttpClients.init()
    // 手动代理配置在 HttpClients 初始化之后注入，未启用时保持系统代理行为
    com.github.avbox.desktop.data.DesktopProxy.applyNow()
    AppLog.i("echo-desktop boot dataDir=" + dataDir.absolutePath)

    // AVBox --version：打印版本号后退出。打包产物是 GUI 子系统，stdout 可能被吞，
    // 所以同时写进 ~/.avbox/log/avbox.log，CI/本地都用这条核对版本注入是否生效。
    if (args.contains("--version")) {
        val v = DesktopVersion.current
        println("[version] " + v)
        AppLog.i("echo-desktop version=" + v)
        kotlin.system.exitProcess(0)
    }

    // 云同步：开了「启动时自动上传」就在后台补一次上传，不阻塞窗口创建
    if (com.github.avbox.desktop.data.DesktopSyncConfig.autoEnabled &&
        com.github.avbox.desktop.data.DesktopSyncConfig.configured
    ) {
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            com.github.avbox.desktop.data.DesktopSyncManager.autoSyncOnStart(dataDir, DesktopVersion.current)
        }
    }

    // 常驻本地服务（127.0.0.1:9978）：/cache /proxy /file 三类路由，源脚本的
    // `http://127.0.0.1:9978/file/TVBox/bili_cookie.txt` 这类地址靠它才连得上。
    runCatching {
        com.github.avbox.desktop.DesktopLocalServer.ensure(
            cacheRoot = File(dataDir, "py/cache"),
            fileRoot = com.github.avbox.desktop.DesktopLocalServer.defaultFileRoot(dataDir),
        )
    }.onFailure { AppLog.e("echo-desktop local server start failed: " + it.message) }

    // 5266：手机端是 spider.jar 下载的 pvideo 二进制在跑（只有 Android/Linux ELF，Windows 没有），
    // 「线路自带弹幕」（play 返回的 `do=appdanmu`）全靠它。桌面用同协议的弹幕服务顶上，
    // 这样 jar 的 Danmu.AppDanmu → getDanmuFrom5266 原生链路不用改就能出数据。
    runCatching { com.github.avbox.desktop.danmaku.DesktopDanmuServer.ensure() }

    // 托盘菜单渲染自检：AVBox --selftest-tray [--out <png>]
    // 专门盯「AWT 画中文变方块」：走与托盘完全相同的菜单代码，截图落盘人工核看
    if (args.contains("--selftest-tray")) {
        val out = args.dropWhile { it != "--out" }.drop(1).firstOrNull { !it.startsWith("-") }
        val png = if (out != null) File(out) else File(dataDir, "log/tray-menu.png")
        val code = com.github.avbox.desktop.data.DesktopSelfTest.runTray(png)
        println("[selftest-tray] exit=" + code)
        kotlin.system.exitProcess(code)
    }

    // 无 GUI 自检：AVBox --selftest [源key]（验证「配置 → 分类 → 列表 → 详情 → 搜索」整条链路）
    if (args.contains("--selftest")) {
        val only = args.dropWhile { it != "--selftest" }.drop(1).firstOrNull { !it.startsWith("-") }
        val code = com.github.avbox.desktop.data.DesktopSelfTest.run(dataDir, only)
        println("[selftest] exit=" + code)
        kotlin.system.exitProcess(code)
    }

    // 网盘直链分段代理吞吐自检：
    // AVBox --selftest-pan-stream <直链> [--threads n] [--secs n] [--cookie <文件>] [--baseline]
    if (args.contains("--selftest-pan-stream")) {
        val rest = args.dropWhile { it != "--selftest-pan-stream" }.drop(1)
        val target = rest.firstOrNull { !it.startsWith("-") }
        if (target.isNullOrBlank()) {
            println("[selftest-pan-stream] 用法: --selftest-pan-stream <直链> [--threads 4] [--secs 8] [--cookie 文件] [--baseline]")
            kotlin.system.exitProcess(2)
        }
        fun option(name: String, fallback: Int): Int {
            val index = rest.indexOf(name)
            return if (index >= 0) rest.getOrNull(index + 1)?.toIntOrNull() ?: fallback else fallback
        }
        val cookieIndex = rest.indexOf("--cookie")
        val cookieFile = if (cookieIndex >= 0) rest.getOrNull(cookieIndex + 1)?.let { java.io.File(it) } else null
        val code = com.github.avbox.desktop.data.DesktopSelfTest.runPanStream(
            url = target,
            threads = option("--threads", 4),
            seconds = option("--secs", 8),
            cookieFile = cookieFile,
            baseline = rest.contains("--baseline"),
        )
        println("[selftest-pan-stream] exit=" + code)
        kotlin.system.exitProcess(code)
    }

    // 网盘登录链路自检：AVBox --selftest-pan <quark|uc>（JavaFX WebView 打开登录页）
    if (args.contains("--selftest-pan")) {
        val id = args.dropWhile { it != "--selftest-pan" }.drop(1).firstOrNull { !it.startsWith("-") } ?: "quark"
        val code = com.github.avbox.desktop.data.DesktopSelfTest.runPan(id)
        println("[selftest-pan] exit=" + code)
        kotlin.system.exitProcess(code)
    }

    // 网盘 Cookie 自动读取自检：AVBox --selftest-pan-grab [quark|uc|baidu] [--headful]
    // 起一个带 CDP 调试端口的浏览器实例，读一次 Storage.getCookies 并打印结果（不保存）。
    if (args.contains("--selftest-pan-grab")) {
        val rest = args.dropWhile { it != "--selftest-pan-grab" }.drop(1)
        val id = rest.firstOrNull { !it.startsWith("-") } ?: "quark"
        val target = com.github.avbox.desktop.data.DesktopPanLogin.target(id)
        if (target == null) {
            println("[selftest-pan-grab] unknown target " + id)
            kotlin.system.exitProcess(2)
        }
        val headless = !rest.contains("--headful")
        if (rest.contains("--grab")) {
            // 跑真实轮询链路（登录等待 → 判据 → 关闭浏览器），用 --timeout 控制时长
            val index = rest.indexOf("--timeout")
            val timeout = if (index >= 0) rest.getOrNull(index + 1)?.toLongOrNull() ?: 8_000L else 8_000L
            println("[selftest-pan-grab] grab timeout=" + timeout)
            val result = com.github.avbox.desktop.data.DesktopPanCookieGrabber.grab(
                target = target,
                timeoutMs = timeout,
                onStatus = { text -> println("[selftest-pan-grab] status=" + text) },
            )
            println("[selftest-pan-grab] ok=" + result.ok + " msg=" + result.message + " cookies=" + result.cookieCount)
            println("[selftest-pan-grab] exit=" + if (!result.ok && result.message.contains("超时")) 0 else 1)
            kotlin.system.exitProcess(if (!result.ok && result.message.contains("超时")) 0 else 1)
        }
        println("[selftest-pan-grab] browser=" +
            (com.github.avbox.desktop.data.DesktopPanCookieGrabber.findBrowser()?.let { it.name + " " + it.exe.path } ?: "NONE"))
        val result = com.github.avbox.desktop.data.DesktopPanCookieGrabber.peek(target, headless)
        println("[selftest-pan-grab] " + result.message)
        println("[selftest-pan-grab] sample=" + result.cookie.take(200))
        println("[selftest-pan-grab] exit=" + if (result.cookieCount > 0) 0 else 1)
        kotlin.system.exitProcess(if (result.cookieCount > 0) 0 else 1)
    }

    // 网盘凭证补全自检：AVBox --selftest-pan-repair [--check]
    // --check 只打印现状（不写文件）；否则跑一次 repairIncomplete() 并核对结果。
    if (args.contains("--selftest-pan-repair")) {
        val checkOnly = args.contains("--check")
        val login = com.github.avbox.desktop.data.DesktopPanLogin
        for (t in login.targets) {
            val cookie = login.savedCookie(t)
            println(
                "[selftest-pan-repair] " + t.id + " cookie=" + cookie.length + "B" +
                    " needsRepair=" + login.needsRepair(t) +
                    " account=" + (login.savedAccount(t)?.let { it.nickname + "/" + it.memberType } ?: "-"),
            )
        }
        if (!checkOnly) {
            val fixed = login.repairIncomplete()
            println("[selftest-pan-repair] repaired=" + fixed)
            for (t in login.targets) {
                println(
                    "[selftest-pan-repair] after " + t.id +
                        " account=" + (login.savedAccount(t)?.let { it.nickname + "/" + it.memberType } ?: "-"),
                )
            }
        }
        println("[selftest-pan-repair] exit=0")
        kotlin.system.exitProcess(0)
    }

    // 转存后延迟清理自检：AVBox --selftest-pan-clean-after [quark|uc]
    // 模拟 GUI 常驻进程：调度 cleanAfter 后保持进程存活，验证延迟任务确实执行（删掉本次副本）
    if (args.contains("--selftest-pan-clean-after")) {
        val site = args.dropWhile { it != "--selftest-pan-clean-after" }.drop(1)
            .firstOrNull { !it.startsWith("-") } ?: "quark"
        println("[selftest-pan-clean-after] schedule site=" + site)
        com.github.avbox.desktop.data.DesktopPanTempCleaner.cleanAfter(site, 1500)
        Thread.sleep(4000)
        println("[selftest-pan-clean-after] exit=0")
        kotlin.system.exitProcess(0)
    }

    // 网盘转存临时目录清理自检：AVBox --selftest-pan-clean [quark|uc]
    if (args.contains("--selftest-pan-clean")) {
        val sites = args.dropWhile { it != "--selftest-pan-clean" }.drop(1)
            .filter { !it.startsWith("-") }
            .ifEmpty { listOf("quark", "uc") }
        for (site in sites) {
            val r = com.github.avbox.desktop.data.DesktopPanTempCleaner.clean(site)
            println(
                "[selftest-pan-clean] " + site + " dir=" + r.dirFid +
                    " deleted=" + r.deleted + " msg=" + r.message,
            )
        }
        println("[selftest-pan-clean] exit=0")
        kotlin.system.exitProcess(0)
    }

    // 直播链路自检：AVBox --selftest-live（配置里的 lives 数组 → 远程 m3u/txt → 频道）
    if (args.contains("--selftest-live")) {
        val code = com.github.avbox.desktop.data.DesktopSelfTest.live(dataDir)
        println("[selftest-live] exit=" + code)
        kotlin.system.exitProcess(code)
    }

    // libmpv 播放内核自检：AVBox --selftest-mpv [url] [--mpv-dir <dll目录>]
    if (args.contains("--selftest-mpv")) {
        val rest = args.dropWhile { it != "--selftest-mpv" }.drop(1)
        var url: String? = null
        var mpvDir: String? = null
        var i = 0
        while (i < rest.size) {
            when {
                rest[i] == "--mpv-dir" -> { mpvDir = rest.getOrNull(i + 1); i += 2 }
                rest[i].startsWith("-") -> i++
                else -> { url = rest[i]; i++ }
            }
        }
        val code = com.github.avbox.desktop.data.DesktopSelfTest.runMpv(dataDir, mpvDir, url)
        println("[selftest-mpv] exit=" + code)
        kotlin.system.exitProcess(code)
    }

    // 全量站点体检：AVBox --selftest-sources（遍历全部站点的 sorts+category，定位切换站点报错）
    if (args.contains("--selftest-sources")) {
        val code = com.github.avbox.desktop.data.DesktopSelfTest.runSources(dataDir)
        println("[selftest-sources] exit=" + code)
        kotlin.system.exitProcess(code)
    }

    // 批量体检链路自检：AVBox --selftest-health [源key] [--limit N]
    if (args.contains("--selftest-health")) {
        val rest = args.dropWhile { it != "--selftest-health" }.drop(1)
        val limitIndex = rest.indexOf("--limit")
        val limitValueIndex = if (limitIndex >= 0) limitIndex + 1 else -1
        val limit = rest.getOrNull(limitValueIndex)?.toIntOrNull() ?: 0
        val key = rest.withIndex()
            .firstOrNull { (index, value) -> !value.startsWith("-") && index != limitValueIndex }
            ?.value
        val code = com.github.avbox.desktop.data.DesktopSelfTest.runHealth(dataDir, key, limit)
        println("[selftest-health] exit=" + code)
        kotlin.system.exitProcess(code)
    }

    // 局域网网络日志面板自检：AVBox --selftest-netlog [--port N]
    if (args.contains("--selftest-netlog")) {
        val rest = args.dropWhile { it != "--selftest-netlog" }.drop(1)
        val portIndex = rest.indexOf("--port")
        val port = if (portIndex >= 0) {
            rest.getOrNull(portIndex + 1)?.toIntOrNull() ?: com.github.avbox.desktop.DesktopNetLogServer.DEFAULT_PORT
        } else {
            com.github.avbox.desktop.DesktopNetLogServer.DEFAULT_PORT
        }
        val code = com.github.avbox.desktop.data.DesktopSelfTest.runNetLog(port)
        println("[selftest-netlog] exit=" + code)
        kotlin.system.exitProcess(code)
    }

    // 单源原始响应：AVBox --selftest-raw <源key> <动作> [tid]（看未解析原文，定位空列表）
    if (args.contains("--selftest-raw")) {
        val rest = args.dropWhile { it != "--selftest-raw" }.drop(1).filter { !it.startsWith("-") }
        if (rest.size < 2) {
            println("[selftest-raw] 用法: --selftest-raw <源key> <LOAD|HOME|CATEGORY|SEARCH|DETAIL|PLAY> [tid|ids|id] [flag]")
            kotlin.system.exitProcess(2)
        }
        val code = com.github.avbox.desktop.data.DesktopSelfTest.runRaw(
            dataDir, rest[0], rest[1], rest.getOrNull(2), rest.getOrNull(3),
        )
        println("[selftest-raw] exit=" + code)
        kotlin.system.exitProcess(code)
    }

    // /proxy 通用分发自检：AVBox --selftest-proxy [do] [key=value…]（默认 do=ck）
    if (args.contains("--selftest-proxy")) {
        val rest = args.dropWhile { it != "--selftest-proxy" }.drop(1)
        val action = rest.firstOrNull { !it.contains('=') } ?: "ck"
        val extra = rest.filter { it.contains('=') }.mapNotNull {
            val i = it.indexOf('=')
            if (i <= 0) null else it.substring(0, i) to it.substring(i + 1)
        }.toMap()
        val code = com.github.avbox.desktop.data.DesktopSelfTest.runProxyProbe(dataDir, action, extra)
        println("[selftest-proxy] exit=" + code)
        kotlin.system.exitProcess(code)
    }

    // 5266 弹幕服务自检（替代 jar 的 pvideo）：AVBox --selftest-5266 [剧名]
    if (args.contains("--selftest-5266")) {
        val rest = args.dropWhile { it != "--selftest-5266" }.drop(1).filter { !it.startsWith("--") }
        val code = com.github.avbox.desktop.data.DesktopSelfTest.runDanmu5266(
            rest.firstOrNull() ?: "疯狂动物城2",
        )
        kotlin.system.exitProcess(code)
    }

    // 弹幕搜索自检（不依赖站点）：AVBox --selftest-danmu-search "<剧名>" [集名]
    if (args.contains("--selftest-danmu-search")) {
        val rest = args.dropWhile { it != "--selftest-danmu-search" }.drop(1).filter { !it.startsWith("--") }
        if (rest.isEmpty()) {
            println("[selftest-danmu-search] 用法: --selftest-danmu-search \"<剧名>\" [集名]")
            kotlin.system.exitProcess(2)
        }
        val code = com.github.avbox.desktop.data.DesktopSelfTest.runDanmuSearch(rest[0], rest.getOrNull(1))
        kotlin.system.exitProcess(code)
    }

    // 弹幕链路自检：AVBox --selftest-danmaku <源key> <vodId> [lineFlag]
    if (args.contains("--selftest-danmaku")) {
        val rest = args.dropWhile { it != "--selftest-danmaku" }.drop(1).filter { !it.startsWith("-") }
        if (rest.size < 2) {
            println("[selftest-danmaku] 用法: --selftest-danmaku <源key> <vodId> [lineFlag]")
            kotlin.system.exitProcess(2)
        }
        val code = com.github.avbox.desktop.data.DesktopSelfTest.runDanmaku(
            dataDir, rest[0], rest[1], rest.getOrNull(2),
        )
        kotlin.system.exitProcess(code)
    }

    // 单集播放解析自检：AVBox --selftest-play <源key> <剧集id> [flag] [--vod <vodId>] [--mpv]
    // 传 --vod 时先 detail 再逐条线路试播（py 源必须这样走：解码状态挂在 detail 上）。
    if (args.contains("--selftest-play")) {
        val withMpv = args.contains("--mpv")
        val vodId = args.indexOf("--vod").takeIf { it >= 0 }?.let { args.getOrNull(it + 1) }
        val rest = args.dropWhile { it != "--selftest-play" }.drop(1)
            .filter { !it.startsWith("-") }
            .filter { it != vodId }
        if (rest.isEmpty() || (rest.size < 2 && vodId == null)) {
            println("[selftest-play] 用法: --selftest-play <源key> <剧集id> [flag] [--vod <vodId>] [--mpv]")
            kotlin.system.exitProcess(2)
        }
        val code = com.github.avbox.desktop.data.DesktopSelfTest.runPlay(
            dataDir, rest[0], rest.getOrNull(1).orEmpty(), rest.getOrNull(2), withMpv, vodId,
        )
        println("[selftest-play] exit=" + code)
        kotlin.system.exitProcess(code)
    }

    // 封面图自检：AVBox --selftest-images [源key] [--out <目录>]（验证 vod_pic 抓取+解码+落盘）
    if (args.contains("--selftest-images")) {
        val rest = args.dropWhile { it != "--selftest-images" }.drop(1)
        var only: String? = null
        var out: String? = null
        var i = 0
        while (i < rest.size) {
            when {
                rest[i] == "--out" -> { out = rest.getOrNull(i + 1); i += 2 }
                rest[i].startsWith("-") -> i++
                else -> { only = rest[i]; i++ }
            }
        }
        val code = com.github.avbox.desktop.data.DesktopSelfTest.runImages(
            dataDir,
            only,
            File(out ?: ".temp/out/covers"),
        )
        println("[selftest-images] exit=" + code)
        kotlin.system.exitProcess(code)
    }

    // sw 渲染链自检：AVBox --selftest-render [url]（render host → sink → Skia 位图非黑）
    if (args.contains("--selftest-render")) {
        val rest = args.dropWhile { it != "--selftest-render" }.drop(1)
        var url: String? = null
        var mpvDir: String? = null
        var i = 0
        while (i < rest.size) {
            when {
                rest[i] == "--mpv-dir" -> { mpvDir = rest.getOrNull(i + 1); i += 2 }
                rest[i].startsWith("-") -> i++
                else -> { url = rest[i]; i++ }
            }
        }
        val code = com.github.avbox.desktop.data.DesktopSelfTest.runRender(dataDir, mpvDir, url)
        println("[selftest-render] exit=" + code)
        kotlin.system.exitProcess(code)
    }

    // 浏览器残留实例诊断：AVBox --selftest-pan-clean
    // 打印能否读到命令行、命中几个占用登录配置目录的进程、清理结果。
    if (args.contains("--selftest-pan-clean")) {
        val profile = com.github.avbox.desktop.data.DesktopPanCookieGrabber.profileDir()
        println("[pan-clean] profile=" + profile.absolutePath)
        var total = 0
        var empty = 0
        var matched = 0
        ProcessHandle.allProcesses().forEach { ph ->
            val cmd = runCatching { ph.info().commandLine().orElse("") }.getOrDefault("")
            if (cmd.contains("msedge", ignoreCase = true) || cmd.contains("chrome", ignoreCase = true)) {
                total++
                if (cmd.isEmpty()) empty++
                if (cmd.contains("browser-profile", ignoreCase = true)) {
                    matched++
                    println("[pan-clean] hit pid=" + ph.pid() + " alive=" + ph.isAlive + " cmd=" + cmd.take(150))
                }
            }
        }
        println("[pan-clean] edge/chrome processes=" + total + " emptyCmd=" + empty + " matched=" + matched)
        val killed = com.github.avbox.desktop.data.DesktopPanCookieGrabber.cleanStale(profile)
        println("[pan-clean] cleanStale returned " + killed)
        Thread.sleep(1_500)
        val after = ProcessHandle.allProcesses()
            .filter { ph ->
                runCatching { ph.info().commandLine().orElse("") }.getOrDefault("")
                    .contains("browser-profile", ignoreCase = true)
            }
            .count()
        println("[pan-clean] remaining matched=" + after)
        kotlin.system.exitProcess(0)
    }

    // 自动登录链路自检（走真实 UI 协程，等价于点「登录」）：
    // AVBox --selftest-pan-grab-ui quark [--out png] [--secs 12]
    if (args.contains("--selftest-pan-grab-ui")) {
        val rest = args.dropWhile { it != "--selftest-pan-grab-ui" }.drop(1)
        var out = ""
        var id = "quark"
        var secs = 12
        var i = 0
        while (i < rest.size) {
            when {
                rest[i] == "--out" -> { out = rest.getOrNull(i + 1).orEmpty(); i += 2 }
                rest[i] == "--secs" -> { secs = rest.getOrNull(i + 1)?.toIntOrNull() ?: 12; i += 2 }
                rest[i].startsWith("-") -> i++
                else -> { id = rest[i]; i++ }
            }
        }
        val png = if (out.isNotBlank()) File(out) else File(dataDir, "log/pan-grab-ui.png")
        Thread {
            Thread.sleep(secs * 1000L)
            runCatching {
                png.parentFile?.mkdirs()
                val shot = java.awt.Robot().createScreenCapture(
                    java.awt.Rectangle(java.awt.Toolkit.getDefaultToolkit().screenSize),
                )
                javax.imageio.ImageIO.write(shot, "png", png)
                println("[selftest-pan-grab-ui] shot=" + png.absolutePath)
            }.onFailure { println("[selftest-pan-grab-ui] shot failed: " + it) }
            println("[selftest-pan-grab-ui] exit=0")
            kotlin.system.exitProcess(0)
        }.apply { isDaemon = true }.start()
        application(exitProcessOnExit = false) {
            Window(
                title = "AVBox-Desktop",
                onCloseRequest = {},
                state = rememberWindowState(size = DpSize(1180.dp, 760.dp)),
                decoration = WindowDecoration.SystemDefault,
                alwaysOnTop = true,
            ) {
                val back = remember { PlatformBackDispatcher() }
                CompositionLocalProvider(LocalPlatformBackDispatcher provides back) {
                    com.github.avbox.desktop.page.DesktopPanLoginPage(
                        onBack = {},
                        autoGrabTargetId = id,
                    )
                }
            }
        }
        return
    }

    // 网盘登录界面渲染自检：AVBox --selftest-pan-ui [list|quark|uc|baidu] [--out <png>]
    // 真起 Compose 窗口 → Robot 截屏。传具体网盘 id 时会连带弹出「粘贴 Cookie」对话框。
    if (args.contains("--selftest-pan-ui")) {
        val rest = args.dropWhile { it != "--selftest-pan-ui" }.drop(1)
        var out = ""
        var id = "list"
        var i = 0
        while (i < rest.size) {
            when {
                rest[i] == "--out" -> { out = rest.getOrNull(i + 1).orEmpty(); i += 2 }
                rest[i].startsWith("-") -> i++
                else -> { id = rest[i]; i++ }
            }
        }
        val png = if (out.isNotBlank()) File(out) else File(dataDir, "log/pan-ui.png")
        val targetId = if (id == "list") null else com.github.avbox.desktop.data.DesktopPanLogin.target(id)?.id
        Thread {
            Thread.sleep(9_000)
            runCatching {
                png.parentFile?.mkdirs()
                val shot = java.awt.Robot().createScreenCapture(
                    java.awt.Rectangle(java.awt.Toolkit.getDefaultToolkit().screenSize),
                )
                javax.imageio.ImageIO.write(shot, "png", png)
                println("[selftest-pan-ui] shot=" + png.absolutePath)
            }.onFailure { println("[selftest-pan-ui] shot failed: " + it) }
            println("[selftest-pan-ui] exit=0")
            kotlin.system.exitProcess(0)
        }.apply { isDaemon = true }.start()
        application(exitProcessOnExit = false) {
            Window(
                title = "AVBox-Desktop",
                onCloseRequest = {},
                state = rememberWindowState(size = DpSize(1180.dp, 760.dp)),
                decoration = WindowDecoration.SystemDefault,
                alwaysOnTop = true,
            ) {
                val back = remember { PlatformBackDispatcher() }
                CompositionLocalProvider(LocalPlatformBackDispatcher provides back) {
                    com.github.avbox.desktop.page.DesktopPanLoginPage(
                        onBack = {},
                        initialTargetId = targetId,
                    )
                }
            }
        }
        return
    }

    application {
        val geometry = DesktopWindowStateStore.load()
        // 返回栈：共享层的 Sheet/Dialog 都用 PlatformBackHandler 压栈，桌面必须提供分发器，
        // 否则任何弹层一显示就抛 "No PlatformBackDispatcher provided"（AWT 弹窗），表现为「一点就报错」
        val backDispatcher = remember { PlatformBackDispatcher() }
        // 内嵌播放页的快捷键路由：窗口层先分发，焦点在控制条按钮上也能收到空格/Esc
        val windowKeyRouter = remember { PlayerKeyRouter() }
        val windowState = rememberWindowState(
            size = DpSize(geometry.width.dp, geometry.height.dp),
            position = if (geometry.hasPosition) WindowPosition(geometry.x.dp, geometry.y.dp) else WindowPosition.PlatformDefault,
            placement = if (geometry.maximized) WindowPlacement.Maximized else WindowPlacement.Floating,
        )
        val windowIcon = remember { loadWindowIcon() }
        // 托盘/最小化到托盘：托盘可用且设置开启时，关闭或最小化只隐藏窗口
        var mainWindow by remember { mutableStateOf<java.awt.Window?>(null) }
        var trayIcon by remember { mutableStateOf<java.awt.TrayIcon?>(null) }
        fun closeToTrayEnabled(): Boolean =
            runCatching { KV.get("desktop_close_to_tray", true) }.getOrDefault(true)
        fun saveGeometry() {
            DesktopWindowStateStore.save(
                WindowGeometry(
                    x = windowState.position.x.value.toInt(),
                    y = windowState.position.y.value.toInt(),
                    width = windowState.size.width.value.toInt(),
                    height = windowState.size.height.value.toInt(),
                    maximized = windowState.placement == WindowPlacement.Maximized,
                ),
            )
        }
        // 退出/隐藏到托盘前补一次同步（开自动同步才做）。
        // 同步放后台线程，真退出时最多等一小会儿让常见网络跑完，超时就不再等，
        // 避免慢网络把关闭窗口卡住（管理器内部另有 10s 上限，供托盘隐藏这类进程不退出的场景）。
        fun syncOnExit(maxWaitMs: Long) {
            val worker = Thread(
                {
                    kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) {
                        com.github.avbox.desktop.data.DesktopSyncManager.syncOnExit(dataDir, DesktopVersion.current)
                    }
                },
                "avbox-sync-exit",
            ).apply { isDaemon = true }
            worker.start()
            runCatching { worker.join(maxWaitMs) }
        }
        val quit: () -> Unit = {
            syncOnExit(1_500L)
            saveGeometry()
            exitApplication()
        }
        val closeApp: () -> Unit = {
            val win = mainWindow
            if (win != null && trayIcon != null && closeToTrayEnabled()) {
                // 隐藏到托盘：进程仍活，同步直接在后台跑，不等
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                    com.github.avbox.desktop.data.DesktopSyncManager.syncOnExit(dataDir, DesktopVersion.current)
                }
                saveGeometry()
                win.isVisible = false
            } else {
                syncOnExit(1_500L)
                saveGeometry()
                exitApplication()
            }
        }
        Window(
            icon = windowIcon,
            onCloseRequest = closeApp,
            // 与原版一致：无边框 + 自绘标题栏；调试壳保留系统标题栏方便排查
            decoration = if (debugUi) {
                WindowDecoration.SystemDefault
            } else {
                WindowDecoration.Undecorated(8.dp)
            },
            title = "AVBox-Desktop",
            state = windowState,
            // Esc / Backspace 统一走返回栈：弹层关闭、页面后退都能生效；
            // 内嵌播放页在栈顶时优先把按键交给播放页（Esc=退全屏/收面板），
            // 播放页未消费再走返回栈，栈空时也不消费，让页面自己的按键处理接管
            onPreviewKeyEvent = { event ->
                if (windowKeyRouter.dispatch(event)) {
                    true
                } else if (event.type == KeyEventType.KeyUp &&
                    (event.key == Key.Escape || event.key == Key.Backspace)
                ) {
                    backDispatcher.dispatch()
                } else {
                    false
                }
            },
        ) {
            // 播放页要真正全屏（隐藏标题栏 + 覆盖任务栏）：WindowState 只在这里能拿到，
            // 用接缝把切换闭包注册给子页面。退出时还原到进入前的放置状态（最大化 / 浮动）。
            var placementBeforeFullscreen by remember { mutableStateOf(WindowPlacement.Maximized) }
            var sizeBeforeFullscreen by remember { mutableStateOf(DpSize(1000.dp, 760.dp)) }
            var positionBeforeFullscreen by remember {
                mutableStateOf<WindowPosition>(WindowPosition.PlatformDefault)
            }
            LaunchedEffect(Unit) {
                DesktopWindowHost.toggleFullscreen = {
                    if (DesktopWindowHost.fullscreenActive) {
                        DesktopWindowHost.fullscreenActive = false
                        DesktopFullscreenWin.exit(window)
                        windowState.placement = placementBeforeFullscreen
                        windowState.size = sizeBeforeFullscreen
                        windowState.position = positionBeforeFullscreen
                        false
                    } else {
                        DesktopWindowHost.fullscreenActive = true
                        placementBeforeFullscreen = windowState.placement
                        sizeBeforeFullscreen = windowState.size
                        positionBeforeFullscreen = windowState.position
                        // 同样不走 WindowPlacement.Fullscreen（AWT 独占全屏切显示模式，卡几秒）
                        windowState.placement = WindowPlacement.Floating
                        // Compose / AWT 的全屏都留着标题栏，这里把装饰位也去掉
                        val screen = java.awt.Toolkit.getDefaultToolkit().screenSize
                        val entered = DesktopFullscreenWin.enter(window, screen.width, screen.height)
                        if (!entered) windowState.placement = WindowPlacement.Fullscreen
                        true
                    }
                }
                DesktopWindowHost.exitFullscreen = {
                    if (DesktopWindowHost.fullscreenActive) {
                        DesktopWindowHost.fullscreenActive = false
                        DesktopFullscreenWin.exit(window)
                        windowState.placement = placementBeforeFullscreen
                        windowState.size = sizeBeforeFullscreen
                        windowState.position = positionBeforeFullscreen
                    } else {
                        DesktopFullscreenWin.exit(window)
                    }
                }
                DesktopWindowHost.isFullscreen = { DesktopWindowHost.fullscreenActive }
            }

            // 记录主窗口引用，供托盘菜单「显示主窗口」与关闭到托盘使用
            LaunchedEffect(window) {
                mainWindow = window
                // 渲染后端/窗口 alpha 的一次性快照：排查「能出窗口但播放黑」时先看这条
                DesktopRenderDiagnostics.logOnce(window)
            }

            // 系统托盘：左键/双击恢复窗口，右键菜单可退出
            DisposableEffect(window) {
                val image = if (java.awt.SystemTray.isSupported()) loadTrayImage() else null
                if (image == null) {
                    onDispose { }
                } else {
                    // 菜单走 Swing（DesktopTrayMenu）：AWT 的 PopupMenu 在本机 JBR 21 上
                    // 中文全是「口口」方块，换字体也没用，详见该文件注释
                    val entries = DesktopTrayMenu.items(
                        "显示主窗口" to { showMainWindow(window) },
                        "" to {},
                        "退出 AVBox" to { quit() },
                    )
                    val icon = java.awt.TrayIcon(image, "AVBox").apply {
                        isImageAutoSize = true
                        addActionListener { showMainWindow(window) }
                        addMouseListener(object : java.awt.event.MouseAdapter() {
                            override fun mousePressed(e: java.awt.event.MouseEvent) = popupIfNeeded(e)
                            override fun mouseReleased(e: java.awt.event.MouseEvent) = popupIfNeeded(e)

                            private fun popupIfNeeded(e: java.awt.event.MouseEvent) {
                                if (!e.isPopupTrigger) return
                                val point = java.awt.MouseInfo.getPointerInfo()?.location ?: return
                                DesktopTrayMenu.showAt(point, entries)
                            }
                        })
                    }
                    val added = runCatching { java.awt.SystemTray.getSystemTray().add(icon) }.isSuccess
                    if (added) trayIcon = icon
                    com.github.avbox.desktop.data.DesktopNotifier.attach(if (added) icon else null)
                    onDispose {
                        DesktopTrayMenu.hide()
                        runCatching { java.awt.SystemTray.getSystemTray().remove(icon) }
                        trayIcon = null
                        com.github.avbox.desktop.data.DesktopNotifier.attach(null)
                    }
                }
            }

            // 最小化到托盘：托盘可用且设置开启时，隐藏窗口并从任务栏移除
            LaunchedEffect(windowState.isMinimized) {
                if (windowState.isMinimized && trayIcon != null && closeToTrayEnabled()) {
                    window.isVisible = false
                    windowState.isMinimized = false
                }
            }
            // Coil3 单例：JVM 上走 OkHttp 网络抓取 + 内存缓存（AsyncImage 直接可用）。
            // 复用 HttpClients.defaultClient（含代理 / DoH），再挂 VodPicHeaders —— 站点的 vod_pic
            // 常把 @Referer / @Cookie / @Headers 塞在地址尾巴里，不剥离就是整串拿去请求，必然 404。
            // 手机端 VodImages 挂的是同一个拦截器，两端行为一致。
            val pictureClient = remember {
                (HttpClients.defaultClient ?: OkHttpClient.Builder().build())
                    .newBuilder()
                    .addInterceptor(VodPicHeaders.interceptor)
                    .build()
            }
            setSingletonImageLoaderFactory { context ->
                ImageLoader.Builder(context)
                    .components {
                        add(OkHttpNetworkFetcherFactory(callFactory = { pictureClient }))
                    }
                    .crossfade(true)
                    .build()
            }
            // 与手机端同一个主题实现（:ui 的 AVBoxTheme），平台差异由 PlatformTheme 的 jvm actual 处理
            CompositionLocalProvider(
                LocalPlatformBackDispatcher provides backDispatcher,
                LocalPlayerKeyRouter provides windowKeyRouter,
            ) {
                AVBoxTheme(manageStatusBarIcons = false) {
                    // 无边框窗口下不能再套一层方形 Surface，否则会盖住 16dp 圆角
                    if (debugUi) {
                        Surface(modifier = Modifier.fillMaxSize()) {
                            Shell(dataDir, debugUi, closeApp)
                        }
                    } else {
                        Shell(dataDir, debugUi, closeApp)
                    }
                }
            }
        }
        // 独立播放窗口：主窗口保留在后台，可继续浏览；关闭播放窗口即结束会话。
        DesktopPlayerSessionWindow()
    }
}

/**
 * 独立播放窗口的宿主。
 *
 * 会话状态只在这个小组合里读取 —— 如果在上层读，切换会话会让主窗口整棵树跟着重组，
 * 点「播放」到播放窗口出现之间就多出一段主界面重组耗时。
 */
@Composable
private fun DesktopPlayerSessionWindow() {
    val session by DesktopPlayerLauncher.session.collectAsState()
    // 内嵌模式由 Shell 自己在主窗口里渲染，这里不创建窗口。
    val launch = session?.takeIf { !it.inline } ?: return
    // 同一窗口内换片源/换集时按会话重建播放页，避免旧 mpv 实例与下标残留
    key(launch) {
        DesktopPlayerWindow(launch = launch, onClose = { DesktopPlayerLauncher.close() })
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun DesktopPlayerWindow(launch: PlayerLaunch, onClose: () -> Unit) {
    val windowState = rememberWindowState(
        size = DpSize(1280.dp, 800.dp),
        position = WindowPosition(Alignment.Center),
    )
    var fullscreen by remember { mutableStateOf(false) }
    var placementBefore by remember { mutableStateOf(WindowPlacement.Floating) }
    // Win32 直接改的是原生窗口，Compose 的 WindowState 会同步成全屏尺寸；
    // 退出时必须显式还原进入前的 size/position，否则只改 placement 回不到原大小
    var sizeBefore by remember { mutableStateOf(DpSize(1280.dp, 800.dp)) }
    var positionBefore by remember {
        mutableStateOf<WindowPosition>(WindowPosition(Alignment.Center))
    }
    // 画中画：同一个窗口缩成小窗置顶，mpv 实例与播放进度不重建
    var pipMode by remember { mutableStateOf(false) }
    var pipSizeBefore by remember { mutableStateOf(DpSize(1280.dp, 800.dp)) }
    var pipPositionBefore by remember {
        mutableStateOf<WindowPosition>(WindowPosition(Alignment.Center))
    }
    val windowIcon = remember { loadWindowIcon() }
    val windowTitle = remember(launch.title) { launch.title.ifBlank { "AVBox 播放器" } }
    // 播放页快捷键在窗口层预览分发：焦点落在控制条按钮上时空格/Esc 也不会被按钮吃掉
    val playerKeyRouter = remember { PlayerKeyRouter() }
    Window(
        icon = windowIcon,
        onCloseRequest = onClose,
        title = windowTitle,
        state = windowState,
        decoration = WindowDecoration.SystemDefault,
        onPreviewKeyEvent = { event ->
            playerKeyRouter.dispatch(event)
        },
        // 全屏 / 画中画都置顶：全屏盖住任务栏，画中画悬浮在其它窗口之上
        alwaysOnTop = fullscreen || pipMode,
    ) {
        val toggleFullscreen: () -> Boolean = {
            if (fullscreen) {
                DesktopFullscreenWin.exit(window)
                windowState.placement = placementBefore
                windowState.size = sizeBefore
                windowState.position = positionBefore
                fullscreen = false
            } else {
                placementBefore = windowState.placement
                sizeBefore = windowState.size
                positionBefore = windowState.position
                // 按当前显示器边界铺满，避免多屏时跑到主屏
                val bounds = window.graphicsConfiguration?.bounds
                    ?: java.awt.Rectangle(java.awt.Toolkit.getDefaultToolkit().screenSize)
                // 不要用 WindowPlacement.Fullscreen：Compose 在 Windows 上会转成
                // GraphicsDevice.setFullScreenWindow（AWT 独占全屏，切显示模式，进出都卡几秒）。
                // 先把放置状态归位，再由 Win32 直接铺满 + 去装饰，句柄直取，不按标题查找。
                windowState.placement = WindowPlacement.Floating
                val entered = DesktopFullscreenWin.enter(
                    window,
                    bounds.width,
                    bounds.height,
                    bounds.x,
                    bounds.y,
                )
                if (!entered) {
                    // 非 Windows（或取不到原生句柄）时回退 Compose 全屏：慢一点但可用
                    windowState.placement = WindowPlacement.Fullscreen
                }
                fullscreen = true
            }
            fullscreen
        }
        // 画中画开关：进入时存下当前大小/位置再缩到右下角；退出时原样还原
        val togglePip: () -> Unit = {
            if (pipMode) {
                pipMode = false
                windowState.size = pipSizeBefore
                windowState.position = pipPositionBefore
                windowState.placement = WindowPlacement.Floating
            } else {
                if (fullscreen) toggleFullscreen()
                pipSizeBefore = windowState.size
                pipPositionBefore = windowState.position
                windowState.placement = WindowPlacement.Floating
                windowState.size = DpSize(426.dp, 240.dp)
                windowState.position = WindowPosition(Alignment.BottomEnd)
                pipMode = true
            }
        }
        DisposableEffect(Unit) {
            onDispose {
                if (fullscreen) DesktopFullscreenWin.exit(window)
            }
        }
        val playerBack = remember { PlatformBackDispatcher() }
        CompositionLocalProvider(
            LocalPlatformBackDispatcher provides playerBack,
            LocalPlayerKeyRouter provides playerKeyRouter,
        ) {
            AVBoxTheme(manageStatusBarIcons = false) {
                DesktopPlayerPage(
                    client = launch.client,
                    source = launch.source,
                    playFlag = launch.playFlag,
                    url = launch.url,
                    title = launch.title,
                    episodes = launch.episodes,
                    initialIndex = launch.index,
                    vodInfo = launch.vodInfo,
                    localFile = launch.localFile,
                    live = launch.live,
                    liveHeaders = launch.liveHeaders,
                    musicMode = launch.music,
                    triedLineFlags = launch.triedLineFlags,
                    onClose = onClose,
                    fullscreen = fullscreen,
                    onToggleFullscreen = toggleFullscreen,
                    pipMode = pipMode,
                    onTogglePip = togglePip,
                )
            }
        }
    }
}

@Composable
private fun FrameWindowScope.Shell(dataDir: File, debugUi: Boolean, onClose: () -> Unit) {
    // 数据层单例：配置仓库（KV api_url + 磁盘缓存）+ 源访问客户端（type=1/4 纯 HTTP）
    val repo = remember { DesktopConfigRepository(dataDir) }
    com.github.avbox.desktop.data.DesktopPyBridge.apiBase = { repo.apiUrl }
    val client = remember { DesktopSourceClient(globalJar = { repo.spiderJar }, pySource = { com.github.avbox.desktop.data.DesktopPyBridge.get() }, configUrl = { repo.apiUrl }) }
    // 网盘凭证补全：夸克/UC 的文件被 jar 解析成 {cookie, nickname, member_type}，
    // 旧版本只写了 cookie，jar 会把这种文件当「未登录」→ 播放报「还未登录夸克账号」。
    // 启动时静默补一次（失败不影响使用，重新登录会覆盖）。
    LaunchedEffect(Unit) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { com.github.avbox.desktop.data.DesktopPanLogin.repairIncomplete() }
        }
    }
    // 播放内核预热：dll 加载 + JNA 接口绑定只做一次，提前放后台完成，
    // 点「播放」时就不用再等这一段（缺 dll 时静默返回 null，不影响启动）
    LaunchedEffect(Unit) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.github.avbox.desktop.player.MpvLibrary.load()
        }
    }
    // 追剧更新提醒：启动后后台核对一次；是否提醒由条目的更新日/更新时刻/开关决定
    LaunchedEffect(repo, client) {
        val updates = com.github.avbox.desktop.data.DesktopFollowReminder.checkOnLaunch(client, repo)
        if (updates.isNotEmpty()) {
            val text = updates.take(3).joinToString("；") { "${it.title} 更新至第${it.to}集" } +
                if (updates.size > 3) " 等 ${updates.size} 部" else ""
            com.github.avbox.desktop.data.DesktopNotifier.notify("追剧更新", text)
        }
    }
    // 启动静默检查更新：等首屏稳定再查，只在「发现更高版本」时弹窗；设置里可关。
    // 手动入口仍在设置页顶部（点版本号）。
    var startupUpdate by remember {
        mutableStateOf<com.github.avbox.desktop.data.DesktopUpdateInfo?>(null)
    }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(8_000L)
        val enabled = runCatching {
            com.github.avbox.osc.util.KV.get("desktop_auto_check_update", true)
        }.getOrDefault(true)
        if (!enabled) return@LaunchedEffect
        val info = runCatching {
            com.github.avbox.desktop.data.DesktopUpdateChecker.fetchLatest()
        }.getOrNull() ?: return@LaunchedEffect
        if (com.github.avbox.desktop.data.DesktopUpdateChecker.isNewer(info, DesktopVersion.current)) {
            startupUpdate = info
        }
    }
    if (debugUi) {
        DebugShell(repo, client, dataDir)
    } else {
        // 详情/分区/设置子页等二级页面：隐藏左侧 tab 栏，内容铺满窗口
        var secondaryOpen by remember { mutableStateOf(false) }
        // 详情页与原版一致：内容从窗口顶部开始（背幕铺到标题栏下），其余页面让出 36dp 标题栏
        var detailOpen by remember { mutableStateOf(false) }
        // 直播：与手机端一致，作为导航中间的独立入口（不是普通 tab），进入后收起导航
        var liveOpen by remember { mutableStateOf(false) }
        // 直播页内的全屏态：真全屏要连自绘标题栏一起收掉，否则画面上下会留一条 36dp 的窗口条
        var liveFullscreen by remember { mutableStateOf(false) }
        // 设置页「下载管理」入口：跳到记录 tab 并直接落在下载分段（复用已有下载内容）
        var recordsStartAtDownload by remember { mutableStateOf(false) }
        // 内嵌播放：设置里选择「直接在当前界面播放」时，播放器覆盖主窗口内容
        val playerSession by DesktopPlayerLauncher.session.collectAsState()
        val inlineSession = playerSession?.takeIf { it.inline }
        var inlineFullscreen by remember { mutableStateOf(false) }
        // 首页沉浸布局（hero 版式）：画面铺到窗口顶端，自绘标题栏按钮浮在画面上
        var currentTab by remember { mutableStateOf(0) }
        var homeVisible by remember { mutableStateOf(true) }
        val homeLayout by HomeSettings.layoutFlow.collectAsState()
        val homeImmersive = currentTab == 0 && homeVisible && inlineSession == null && !liveOpen &&
            homeLayout == HomeSettings.HomeLayout.Horizontal
        val immersiveTitleBar = detailOpen ||
            (inlineSession != null && inlineFullscreen) ||
            homeImmersive ||
            (liveOpen && liveFullscreen)
        DesktopWindowFrame(
            onClose = onClose,
            // 内嵌播放全屏 / 详情页 / 首页 hero 版式时让出标题栏，其余页面仍保留可拖拽的标题栏
            immersiveTitleBar = immersiveTitleBar,
            // 直播全屏：整窗不要任何窗口条（标题栏按钮也不画），Esc 退出全屏后再回来
            hideTitleBar = liveOpen && liveFullscreen,
            contentTopInset = if (immersiveTitleBar) 0.dp else 36.dp,
        ) {
        Box(Modifier.fillMaxSize()) {
        // 动态 jar 的 Android 对话框宿主：注册一次即可，之后 jar 弹的窗都画在这里
        remember { AndroidUiHost.install() }
        // 启动检查到的新版本：弹窗与设置页共用一套（下载/进度/拉起安装器都在里面）
        startupUpdate?.let { info ->
            DesktopUpdateDialog(
                info = info,
                dataDir = repo.dataDir,
                onDismiss = { startupUpdate = null },
            )
        }
        // 产品壳：与手机端同一个 MainShell（:ui 共享代码），tab 顺序与 app 完全一致
        MainShell(
            tabs = listOf(
                MainShellTab(Res.string.tab_home, Res.drawable.ic_tab_home),
                MainShellTab(Res.string.tab_records, Res.drawable.ic_tab_records),
                MainShellTab(Res.string.tab_following, Res.drawable.ic_tab_following),
                MainShellTab(Res.string.tab_mine, Res.drawable.ic_tab_mine),
            ),
            page = { index, contentPadding, selectTab ->
                when (index) {
                    0 -> DesktopBrowsePage(
                        repo = repo,
                        client = client,
                        contentPadding = contentPadding,
                        onSecondaryOpenChange = { secondaryOpen = it },
                        onDetailOpenChange = { detailOpen = it },
                        onHomeVisibleChange = { homeVisible = it },
                        // 「继续观看」的「全部」：切到观看记录 tab（与设置页「打开下载」同一机制）
                        onOpenRecords = { selectTab(1) },
                    )
                    1 -> DesktopRecordsPage(
                        repo = repo,
                        client = client,
                        contentPadding = contentPadding,
                        startAtDownload = recordsStartAtDownload,
                        onDownloadTabShown = { recordsStartAtDownload = false },
                        onSecondaryOpenChange = { secondaryOpen = it },
                        onDetailOpenChange = { detailOpen = it },
                    )
                    2 -> DesktopFollowingPage(
                        repo = repo,
                        client = client,
                        contentPadding = contentPadding,
                        onSecondaryOpenChange = { secondaryOpen = it },
                        onDetailOpenChange = { detailOpen = it },
                    )
                    else -> DesktopSettingsPage(
                        repo = repo,
                        client = client,
                        versionName = DesktopVersion.current,
                        contentPadding = contentPadding,
                        onOpenDownloads = {
                            recordsStartAtDownload = true
                            selectTab(1)
                        },
                        onSecondaryOpenChange = { secondaryOpen = it },
                    )
                }
            },
            onLiveAction = { liveOpen = true },
            // 原版桌面固定左侧竖排玻璃胶囊（不随窗口宽度切成底部栏）
            navAxisOverride = NavAxis.Vertical,
            navHidden = secondaryOpen || liveOpen,
            onPageChanged = { currentTab = it },
        )
        if (liveOpen) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                DesktopLivePage(
                    repo = repo,
                    client = client,
                    onBack = {
                        liveOpen = false
                        liveFullscreen = false
                    },
                    onFullscreenChange = { liveFullscreen = it },
                )
            }
        }
        // 内嵌播放器：覆盖导航与页面内容，关闭后回到原来的浏览/详情状态
        if (inlineSession != null) {
            // 换集/换源时按会话重建播放页，避免旧 mpv 实例与下标残留
            key(inlineSession) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = androidx.compose.ui.graphics.Color.Black,
            ) {
                DesktopPlayerPage(
                    client = inlineSession.client,
                    source = inlineSession.source,
                    playFlag = inlineSession.playFlag,
                    url = inlineSession.url,
                    title = inlineSession.title,
                    episodes = inlineSession.episodes,
                    initialIndex = inlineSession.index,
                    vodInfo = inlineSession.vodInfo,
                    localFile = inlineSession.localFile,
                    live = inlineSession.live,
                    liveHeaders = inlineSession.liveHeaders,
                    musicMode = inlineSession.music,
                    triedLineFlags = inlineSession.triedLineFlags,
                    onClose = {
                        if (inlineFullscreen) {
                            DesktopWindowHost.exitFullscreen?.invoke()
                            inlineFullscreen = false
                        }
                        DesktopPlayerLauncher.close()
                    },
                    fullscreen = inlineFullscreen,
                    onToggleFullscreen = {
                        val next = DesktopWindowHost.toggleFullscreen?.invoke() ?: false
                        inlineFullscreen = next
                        next
                    },
                    pipMode = false,
                    onTogglePip = {},
                    pipAvailable = false,
                )
            }
            }
            DisposableEffect(Unit) {
                onDispose {
                    if (inlineFullscreen) DesktopWindowHost.exitFullscreen?.invoke()
                }
            }
        }
        // jar（配置中心等）弹出的 Android 对话框画在最上层，点击回调 jar 自己的 listener
        AndroidDialogHost()
        // 轻提示：消费 PlatformToast 队列（TMDB 测试 / 设置 / 播放器等所有 show() 的提示）
        DesktopToastHost()
        }
        }
    }
}

@Composable
private fun DebugShell(
    repo: DesktopConfigRepository,
    client: DesktopSourceClient,
    dataDir: File,
) {
    var tab by remember { mutableStateOf(DebugTab.Browse) }
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DebugTab.entries.forEach { entry ->
                FilterChip(
                    selected = tab == entry,
                    onClick = { tab = entry },
                    label = { Text(entry.title) },
                )
            }
        }
        HorizontalDivider()
        Box(modifier = Modifier.fillMaxSize()) {
            when (tab) {
                DebugTab.Browse -> com.github.avbox.desktop.page.DesktopBrowsePage(repo, client)
                DebugTab.Theme -> ThemeSettingsScreen(onNavigateBack = {})
                DebugTab.Tmdb -> SharedTmdbDemo()
                DebugTab.ConfigDebug -> ConfigScreen(dataDir, repo)
                DebugTab.Folder -> com.github.avbox.desktop.page.DesktopFolderDemo()
                DebugTab.Web -> com.github.avbox.desktop.page.DesktopWebPage(
                    initialUrl = "https://www.bing.com",
                    onNavigateBack = {},
                )
                DebugTab.Log -> com.github.avbox.desktop.page.DesktopLogPage()
            }
        }
    }
}

/**
 * 直接渲染 `:ui` 里的 `ConfigTmdbScreen`（与手机端逐行同一份代码）。
 *
 * 这里只喂假 state / 空 actions，用来验收「共享 Compose UI 能在桌面端编译并正常显示」；
 * 真正的配置读写接 AppBootstrap 后再替换。
 */
@Composable
private fun SharedTmdbDemo() {
    var state by remember {
        mutableStateOf(
            ConfigTmdbState(
                enabled = true,
                posterStyle = TmdbPosterStyle.Fixed,
                logoEnabled = true,
                imageQuality = TmdbImageQuality.Standard,
                apiKey = "",
                apiBase = "",
                imageBase = "",
            ),
        )
    }
    var testing by remember { mutableStateOf(TmdbTest.None) }
    val actions = remember {
        ConfigTmdbActions(
            setEnabled = { state = state.copy(enabled = it) },
            setPosterStyle = { state = state.copy(posterStyle = it) },
            setLogoEnabled = { state = state.copy(logoEnabled = it) },
            setImageQuality = { state = state.copy(imageQuality = it) },
            setApiKey = { state = state.copy(apiKey = it) },
            setApiBase = { state = state.copy(apiBase = it) },
            setImageBase = { state = state.copy(imageBase = it) },
            commitApiBase = {},
            commitImageBase = {},
            testApi = { testing = TmdbTest.Api },
            testImage = { testing = TmdbTest.Image },
        )
    }
    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            "共享 UI 冒烟：:ui 的 ConfigTmdbScreen 直接跑在 Compose Desktop 上（同一份源码）",
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ConfigTmdbScreen(state = state, actions = actions, testing = testing)
    }
}

/** 配置加载的三态。 */
private sealed interface LoadState {
    data object Idle : LoadState
    data object Loading : LoadState
    data class Ok(
        val sites: List<SourceBean>,
        val bytes: Int,
        val millis: Long,
        val resolvedUrl: String,
    ) : LoadState
    data class Failed(val message: String) : LoadState
}

@Composable
private fun ConfigScreen(dataDir: File, repo: DesktopConfigRepository) {
    val scope = rememberCoroutineScope()
    var apiUrl by remember { mutableStateOf(repo.apiUrl) }
    var state by remember { mutableStateOf<LoadState>(LoadState.Idle) }

    fun trigger() {
        state = LoadState.Loading
        scope.launch {
            val startedAt = System.currentTimeMillis()
            state = repo.loadFrom(apiUrl.trim(), useCache = false).fold(
                onSuccess = { sites ->
                    LoadState.Ok(
                        sites = sites,
                        bytes = repo.lastLoadBytes,
                        millis = System.currentTimeMillis() - startedAt,
                        resolvedUrl = repo.resolvedUrl,
                    )
                },
                onFailure = { t -> LoadState.Failed((t.message ?: t.javaClass.simpleName)) },
            )
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("AVBox 桌面端 · 站点配置", style = MaterialTheme.typography.headlineSmall)
        Text(
            "api_url 读自 " + File(dataDir, "kv.properties").absolutePath + "，解析全部走 :core 与 Android 端同一份 ConfigParser。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = apiUrl,
                onValueChange = { apiUrl = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                label = { Text("配置地址（api_url）") },
                placeholder = { Text("http://host/sites.json") },
            )
            Button(onClick = ::trigger, enabled = apiUrl.isNotBlank() && state !is LoadState.Loading) {
                Text(if (state is LoadState.Loading) "加载中…" else "加载配置")
            }
        }

        StatusRow(state)

        Card(
            modifier = Modifier.fillMaxWidth().weight(1f),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        ) {
            when (val current = state) {
                is LoadState.Ok -> SiteList(current.sites)
                is LoadState.Failed -> CenteredHint("加载失败：" + current.message)
                LoadState.Loading -> CenteredHint("正在拉取并解析配置…", showSpinner = true)
                LoadState.Idle -> CenteredHint("点击「加载配置」开始")
            }
        }

        Text(
            "日志：" + AppLog.fileLogPath().ifEmpty { "（不可写）" },
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun StatusRow(state: LoadState) {
    val text = when (state) {
        LoadState.Idle -> "未加载"
        LoadState.Loading -> "请求中…"
        is LoadState.Failed -> "失败"
        is LoadState.Ok ->
        
            "解析出 ${state.sites.size} 个站点 · ${state.bytes} 字节 · ${state.millis} ms"
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (state is LoadState.Loading) {
            PlatformLoadingIndicator(Modifier.size(18.dp))
        }
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = if (state is LoadState.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
        if (state is LoadState.Ok) {
            Text(
                state.resolvedUrl,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SiteList(sites: List<SourceBean>) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("名称", modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
            Text("key", modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
            Text("type", modifier = Modifier.width(56.dp), style = MaterialTheme.typography.labelMedium)
            Text("api", modifier = Modifier.weight(1.4f), style = MaterialTheme.typography.labelMedium)
        }
        HorizontalDivider()
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(sites) { site ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        site.name ?: "",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        site.key ?: "",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        site.type.toString(),
                        modifier = Modifier.width(56.dp),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )
                    Text(
                        site.api ?: "",
                        modifier = Modifier.weight(1.4f),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun CenteredHint(text: String, showSpinner: Boolean = false) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (showSpinner) PlatformLoadingIndicator(Modifier.size(40.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
