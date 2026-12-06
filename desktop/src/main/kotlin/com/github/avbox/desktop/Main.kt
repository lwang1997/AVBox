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
import com.github.avbox.desktop.data.DesktopConfigRepository
import com.github.avbox.desktop.data.DesktopGraph
import com.github.avbox.desktop.data.DesktopSourceClient
import com.github.avbox.desktop.page.DesktopBrowsePage
import com.github.avbox.desktop.page.DesktopFollowingPage
import com.github.avbox.desktop.page.DesktopPlayerLauncher
import com.github.avbox.desktop.page.DesktopPlayerPage
import com.github.avbox.desktop.page.DesktopRecordsPage
import com.github.avbox.desktop.page.DesktopSettingsPage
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
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.PropertiesFileStore
import com.github.avbox.osc.util.TmdbImageQuality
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
    DesktopPlatform.install(dataDir, versionName = "1.4.5")
    // Room 数据层根（懒建库；HistoryWriter 注入在 DesktopDatabase.get 内完成）
    DesktopGraph.dataDir = dataDir
    // 与上游桌面版同构的 kv.properties：可直接读到它们写下的 api_url / desktop_* / cache_*
    KV.install(PropertiesFileStore(dataDir))
    // HttpClients 是 :core 里的共享 OkHttp 客户端（含 DoH / 代理选择器），业务请求都走它
    HttpClients.init()
    AppLog.i("echo-desktop boot dataDir=" + dataDir.absolutePath)

    // 无 GUI 自检：AVBox --selftest [源key]（验证「配置 → 分类 → 列表 → 详情 → 搜索」整条链路）
    if (args.contains("--selftest")) {
        val only = args.dropWhile { it != "--selftest" }.drop(1).firstOrNull { !it.startsWith("-") }
        val code = com.github.avbox.desktop.data.DesktopSelfTest.run(dataDir, only)
        println("[selftest] exit=" + code)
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

    application {
        val geometry = DesktopWindowStateStore.load()
        // 返回栈：共享层的 Sheet/Dialog 都用 PlatformBackHandler 压栈，桌面必须提供分发器，
        // 否则任何弹层一显示就抛 "No PlatformBackDispatcher provided"（AWT 弹窗），表现为「一点就报错」
        val backDispatcher = remember { PlatformBackDispatcher() }
        val windowState = rememberWindowState(
            size = DpSize(geometry.width.dp, geometry.height.dp),
            position = if (geometry.hasPosition) WindowPosition(geometry.x.dp, geometry.y.dp) else WindowPosition.PlatformDefault,
            placement = if (geometry.maximized) WindowPlacement.Maximized else WindowPlacement.Floating,
        )
        val windowIcon = remember { loadWindowIcon() }
        val playerSession by DesktopPlayerLauncher.session.collectAsState()
        val closeApp = {
            DesktopWindowStateStore.save(
                WindowGeometry(
                    x = windowState.position.x.value.toInt(),
                    y = windowState.position.y.value.toInt(),
                    width = windowState.size.width.value.toInt(),
                    height = windowState.size.height.value.toInt(),
                    maximized = windowState.placement == WindowPlacement.Maximized,
                ),
            )
            exitApplication()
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
            // 栈空时不消费，让播放页自己的按键处理接管
            onPreviewKeyEvent = { event ->
                if (event.type == KeyEventType.KeyUp &&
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
            LaunchedEffect(Unit) {
                DesktopWindowHost.toggleFullscreen = {
                    if (DesktopWindowHost.fullscreenActive) {
                        DesktopWindowHost.fullscreenActive = false
                        windowState.placement = placementBeforeFullscreen
                        DesktopFullscreenWin.exit("AVBox Desktop")
                        false
                    } else {
                        DesktopWindowHost.fullscreenActive = true
                        placementBeforeFullscreen = windowState.placement
                        windowState.placement = WindowPlacement.Fullscreen
                        // Compose / AWT 的全屏都留着标题栏，这里把装饰位也去掉
                        val screen = java.awt.Toolkit.getDefaultToolkit().screenSize
                        DesktopFullscreenWin.enter("AVBox Desktop", screen.width, screen.height)
                        true
                    }
                }
                DesktopWindowHost.exitFullscreen = {
                    if (DesktopWindowHost.fullscreenActive) {
                        DesktopWindowHost.fullscreenActive = false
                        windowState.placement = placementBeforeFullscreen
                    }
                    DesktopFullscreenWin.exit("AVBox Desktop")
                }
                DesktopWindowHost.isFullscreen = { DesktopWindowHost.fullscreenActive }
            }
            // Coil3 单例：JVM 上走 OkHttp 网络抓取 + 内存缓存（AsyncImage 直接可用）
            setSingletonImageLoaderFactory { context ->
                ImageLoader.Builder(context)
                    .components {
                        add(OkHttpNetworkFetcherFactory())
                    }
                    .crossfade(true)
                    .build()
            }
            // 与手机端同一个主题实现（:ui 的 AVBoxTheme），平台差异由 PlatformTheme 的 jvm actual 处理
            CompositionLocalProvider(LocalPlatformBackDispatcher provides backDispatcher) {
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
        // 独立播放窗口：主窗口保留在后台，可继续浏览；关闭播放窗口即结束会话
        playerSession?.let { launch ->
            // 同一窗口内换片源/换集时按会话重建播放页，避免旧 mpv 实例与下标残留
            key(launch) {
                DesktopPlayerWindow(launch = launch, onClose = { DesktopPlayerLauncher.close() })
            }
        }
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
    val windowIcon = remember { loadWindowIcon() }
    val windowTitle = remember(launch.title) { launch.title.ifBlank { "AVBox 播放器" } }
    Window(
        icon = windowIcon,
        onCloseRequest = onClose,
        title = windowTitle,
        state = windowState,
        decoration = WindowDecoration.SystemDefault,
        // 全屏时置顶，保证盖住任务栏；普通窗口不受影响
        alwaysOnTop = fullscreen,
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
                // 先改 Win32 样式再同步 Compose placement：句柄直取，不再按标题查找
                val entered = DesktopFullscreenWin.enter(
                    window,
                    bounds.width,
                    bounds.height,
                    bounds.x,
                    bounds.y,
                )
                if (entered) {
                    windowState.placement = WindowPlacement.Fullscreen
                    fullscreen = true
                }
            }
            fullscreen
        }
        DisposableEffect(Unit) {
            onDispose {
                if (fullscreen) DesktopFullscreenWin.exit(window)
            }
        }
        val playerBack = remember { PlatformBackDispatcher() }
        CompositionLocalProvider(LocalPlatformBackDispatcher provides playerBack) {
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
                    onClose = onClose,
                    fullscreen = fullscreen,
                    onToggleFullscreen = toggleFullscreen,
                )
            }
        }
    }
}

@Composable
private fun FrameWindowScope.Shell(dataDir: File, debugUi: Boolean, onClose: () -> Unit) {
    // 数据层单例：配置仓库（KV api_url + 磁盘缓存）+ 源访问客户端（type=1/4 纯 HTTP）
    val repo = remember { DesktopConfigRepository(dataDir) }
    val client = remember { DesktopSourceClient(globalJar = { repo.spiderJar }) }
    if (debugUi) {
        DebugShell(repo, client, dataDir)
    } else {
        // 详情/分区/设置子页等二级页面：隐藏左侧 tab 栏，内容铺满窗口
        var secondaryOpen by remember { mutableStateOf(false) }
        // 详情页与原版一致：内容从窗口顶部开始（背幕铺到标题栏下），其余页面让出 36dp 标题栏
        var detailOpen by remember { mutableStateOf(false) }
        DesktopWindowFrame(
            onClose = onClose,
            immersiveTitleBar = detailOpen,
            contentTopInset = if (detailOpen) 0.dp else 36.dp,
        ) {
        // 产品壳：与手机端同一个 MainShell（:ui 共享代码），导航视觉完全一致
        MainShell(
            tabs = listOf(
                MainShellTab(Res.string.tab_home, Res.drawable.ic_tab_home),
                MainShellTab(Res.string.tab_following, Res.drawable.ic_tab_following),
                MainShellTab(Res.string.tab_records, Res.drawable.ic_tab_records),
                MainShellTab(Res.string.tab_mine, Res.drawable.ic_tab_mine),
            ),
            page = { index, contentPadding, _ ->
                when (index) {
                    0 -> DesktopBrowsePage(
                        repo = repo,
                        client = client,
                        contentPadding = contentPadding,
                        onSecondaryOpenChange = { secondaryOpen = it },
                        onDetailOpenChange = { detailOpen = it },
                    )
                    1 -> DesktopFollowingPage(
                        repo = repo,
                        client = client,
                        contentPadding = contentPadding,
                        onSecondaryOpenChange = { secondaryOpen = it },
                        onDetailOpenChange = { detailOpen = it },
                    )
                    2 -> DesktopRecordsPage(
                        repo = repo,
                        client = client,
                        contentPadding = contentPadding,
                        onSecondaryOpenChange = { secondaryOpen = it },
                        onDetailOpenChange = { detailOpen = it },
                    )
                    else -> DesktopSettingsPage(
                        repo = repo,
                        versionName = "1.4.5",
                        contentPadding = contentPadding,
                        onSecondaryOpenChange = { secondaryOpen = it },
                    )
                }
            },
            // 原版桌面固定左侧竖排玻璃胶囊（不随窗口宽度切成底部栏）
            navAxisOverride = NavAxis.Vertical,
            navHidden = secondaryOpen,
        )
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
