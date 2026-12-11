package com.github.avbox.desktop.data

import com.github.avbox.osc.util.AppLog
import javafx.application.Platform
import javafx.embed.swing.JFXPanel
import javafx.scene.Scene
import javafx.scene.web.WebView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/**
 * 隐藏 WebView 嗅探：执行页面 JS，等待播放器把真实地址写进 video/网络请求后再取出来。
 *
 * 只作为 HTTP 文本嗅探失败后的兜底，用于 `parse=1` / `playUrl` 这类动态页面；
 * WebView 不显示，串行复用同一个实例，避免并发占用内存。
 */
object DesktopWebSniffer {

    private val mutex = Mutex()

    @Volatile
    private var host: JFXPanel? = null

    @Volatile
    private var engine: javafx.scene.web.WebEngine? = null

    suspend fun sniff(
        pageUrl: String,
        userAgent: String?,
        timeoutMs: Long = 14_000L,
    ): String? = withContext(Dispatchers.IO) {
        if (!pageUrl.startsWith("http", ignoreCase = true)) return@withContext null
        mutex.withLock {
            withTimeoutOrNull(timeoutMs) {
                runCatching { sniffInternal(pageUrl, userAgent) }
                    .onFailure { AppLog.e("echo-desktop web-sniff failed: " + it.message) }
                    .getOrNull()
            }
        }
    }

    private suspend fun sniffInternal(pageUrl: String, userAgent: String?): String? {
        ensureView()
        val webEngine = engine ?: return null
        onFxCall {
            if (!userAgent.isNullOrBlank()) webEngine.userAgent = userAgent
            webEngine.load(pageUrl)
        }
        repeat(10) { attempt ->
            delay(if (attempt == 0) 1500L else 900L)
            val collected = onFxCall {
                runCatching { webEngine.executeScript(JS_COLLECT) as? String }.getOrNull()
            }.orEmpty()
            selectMedia(collected.lineSequence().filter { it.isNotBlank() }.toList())?.let { return it }

            // video 元素还没出现时，从整页 HTML 里兜底扫一遍
            val html = onFxCall {
                runCatching {
                    webEngine.executeScript(
                        "document.documentElement ? document.documentElement.outerHTML : ''",
                    ) as? String
                }.getOrNull()
            }.orEmpty()
            if (html.isNotBlank()) {
                selectMedia(MEDIA_REGEX.findAll(html).map { it.value }.toList())?.let { return it }
            }
        }
        return null
    }

    private fun ensureView() {
        if (engine != null) return
        synchronized(this) {
            if (engine != null) return
            // JFXPanel 构造时完成 JavaFX Toolkit 初始化；不挂到窗口，WebEngine 仍可加载页面
            val panel = JFXPanel()
            onFxCall {
                val view = WebView()
                view.isContextMenuEnabled = false
                panel.scene = Scene(view)
                engine = view.engine
            }
            host = panel
        }
    }

    private fun <T> onFxCall(block: () -> T): T {
        if (Platform.isFxApplicationThread()) return block()
        val task = FutureTask(block)
        Platform.runLater(task)
        return task.get(8, TimeUnit.SECONDS)
    }

    /** 与 `DesktopSourceClient.pickMedia` 同口径：优先 m3u8，排除广告/预告。 */
    internal fun selectMedia(candidates: List<String>): String? = candidates
        .asSequence()
        .map { it.trim().replace("\\/", "/") }
        .filter { it.startsWith("http", ignoreCase = true) }
        .filterNot {
            val lower = it.lowercase(Locale.ROOT)
            lower.contains("advert") || lower.contains("trailer") || lower.contains("sample")
        }
        .distinct()
        .toList()
        .let { list ->
            list.firstOrNull { it.contains(".m3u8", ignoreCase = true) }
                ?: list.firstOrNull { it.contains(".mp4", ignoreCase = true) }
        }

    internal val MEDIA_REGEX = Regex(
        """https?://[^\s"'<>\\]+?\.(?:m3u8|mp4|flv|mkv)(?:\?[^\s"'<>\\]*)?""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * 返回所有疑似媒体地址（每行一个）。
     * 覆盖 video/source 元素、Resource Timing 与常见全局变量。
     */
    private const val JS_COLLECT = """
        (function () {
          var out = [];
          function add(u) {
            if (!u || typeof u !== 'string') return;
            if (!/^(https?:)?\/\//i.test(u)) return;
            if (/\.(m3u8|mp4|flv|mkv|ts)(\?|#|$)/i.test(u)) out.push(u);
          }
          try {
            document.querySelectorAll('video,source').forEach(function (el) {
              add(el.src); add(el.currentSrc); add(el.getAttribute('src'));
            });
          } catch (e) {}
          try {
            performance.getEntriesByType('resource').forEach(function (e) { add(e.name); });
          } catch (e) {}
          try {
            ['url', 'videoUrl', 'playUrl', 'm3u8', 'mp4', 'player_url', 'video_url', 'src']
              .forEach(function (k) {
                var v = window[k];
                if (typeof v === 'string') add(v);
              });
          } catch (e) {}
          return out.join('\n');
        })()
    """
}
