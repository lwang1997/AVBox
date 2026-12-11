package com.github.avbox.desktop.page

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import com.github.avbox.osc.ui.platform.PlatformLoadingIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.unit.dp
import javafx.application.Platform
import javafx.concurrent.Worker
import javafx.embed.swing.JFXPanel
import javafx.scene.Scene
import javafx.scene.web.WebView
import javax.swing.JPanel

/**
 * 桌面端 WebView 宿主（JavaFX WebView 嵌入 SwingPanel），对齐上游 `DesktopWebHost`。
 *
 * - JavaFX 的 WebView 必须在 JavaFX Application Thread 上创建/操作；
 * - JFXPanel 负责把 JavaFX 场景桥接进 Swing 组件树，再由 Compose 的 SwingPanel 嵌入；
 * - release 时回到 FX 线程清空引擎，避免窗口关闭后残留 WebEngine 引用。
 */
object DesktopWebHost {

    private const val BLANK_URL = "about:blank"

    @Volatile
    private var fxPanel: JFXPanel? = null

    @Volatile
    private var engine: javafx.scene.web.WebEngine? = null

    @Volatile
    private var loadingCallback: ((Boolean) -> Unit)? = null

    @Volatile
    private var userAgent: String? = null

    /** 当前已加载的地址：`update` 里只有它变了才重新 load。 */
    @Volatile
    private var currentUrl: String? = null

    /** 桌面浏览器 UA：JavaFX 默认 UA 带 "JavaFX"，网盘登录页会直接拦。 */
    const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36 Edg/126.0.0.0"

    /** 返回一个可直接放进 SwingPanel 的 JFXPanel，并导航到 url。 */
    fun attach(url: String, ua: String? = null, onLoading: (Boolean) -> Unit = {}): JFXPanel {
        loadingCallback = onLoading
        userAgent = ua
        val target = url.ifBlank { BLANK_URL }
        currentUrl = target
        val panel = fxPanel ?: createPanel().also { fxPanel = it }
        onFx {
            userAgent?.let { engine?.userAgent = it }
            engine?.load(target)
        }
        return panel
    }

    /** 导航到新地址（复用同一个 WebEngine）。 */
    fun load(url: String) {
        val target = url.ifBlank { BLANK_URL }
        currentUrl = target
        onFx { engine?.load(target) }
    }

    /** 地址真的变了才重新载入：给 SwingPanel 的 `update` 用。 */
    fun loadIfChanged(url: String) {
        val target = url.ifBlank { BLANK_URL }
        if (target != currentUrl) load(target)
    }

    fun release() {
        currentUrl = BLANK_URL
        onFx { engine?.load(BLANK_URL) }
    }

    /** 关闭窗口时调用：清空引擎与容器引用。 */
    fun shutdown() {
        onFx { engine?.load(BLANK_URL) }
        engine = null
        fxPanel = null
        loadingCallback = null
    }

    private fun createPanel(): JFXPanel {
        val panel = JFXPanel()
        Platform.runLater {
            val view = WebView()
            val webEngine = view.engine
            engine = webEngine
            webEngine.loadWorker.stateProperty().addListener { _, _, state ->
                when (state) {
                    Worker.State.SCHEDULED, Worker.State.RUNNING -> loadingCallback?.invoke(true)
                    Worker.State.SUCCEEDED, Worker.State.FAILED, Worker.State.CANCELLED -> loadingCallback?.invoke(false)
                    else -> Unit
                }
            }
            panel.scene = Scene(view)
        }
        return panel
    }

    private fun onFx(block: () -> Unit) {
        if (Platform.isFxApplicationThread()) block() else Platform.runLater(block)
    }
}

/**
 * 桌面网页页：地址栏 + 返回/刷新 + WebView 区域。
 * 与上游 DesktopWebPage 的职责一致（打开任意 URL；登录第三方页面后的 cookie 由调用方读取）。
 */
@Composable
fun DesktopWebPage(
    initialUrl: String,
    onNavigateBack: () -> Unit,
) {
    var url by remember { mutableStateOf(initialUrl) }
    var input by remember { mutableStateOf(initialUrl) }
    var loading by remember { mutableStateOf(true) }

    DisposableEffect(Unit) {
        onDispose { DesktopWebHost.release() }
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconButton(onClick = onNavigateBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
            }
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium,
                placeholder = { Text("输入网址") },
                shape = RoundedCornerShape(12.dp),
            )
            TextButton(onClick = {
                if (input.isNotBlank() && input != url) {
                    url = input
                    loading = true
                    DesktopWebHost.load(input)
                }
            }) { Text("打开") }
            IconButton(onClick = {
                loading = true
                DesktopWebHost.load(url)
            }) {
                Icon(Icons.Filled.Refresh, contentDescription = "刷新")
            }
        }
        Box(Modifier.fillMaxSize()) {
            // update 每次重组都会跑：这里只做「url 变了才重载」，否则 onLoading 改 state
            // 触发重组 → 再 load → 再来一次，页面会一直白屏。
            SwingPanel(
                factory = { DesktopWebHost.attach(url) { loading = it } },
                modifier = Modifier.fillMaxSize(),
                update = { DesktopWebHost.loadIfChanged(url) },
            )
            if (loading) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    PlatformLoadingIndicator(Modifier.size(40.dp))
                }
            }
        }
    }
}
