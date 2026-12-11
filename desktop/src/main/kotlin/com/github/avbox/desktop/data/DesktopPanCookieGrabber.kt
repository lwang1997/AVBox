package com.github.avbox.desktop.data

import com.github.avbox.osc.util.AppLog
import com.google.gson.JsonParser
import java.io.File
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.TimeUnit

/**
 * 自动读取网盘登录 Cookie：用 Chromium 内核浏览器的 DevTools 协议（CDP）取 Cookie。
 *
 * 思路：
 * 1. 用一个**独立配置目录**（`<数据目录>/browser-profile`）启动 Edge / Chrome，
 *    带 `--remote-debugging-port=<空闲端口>`。独立 profile 才允许开调试端口
 *    （用户正在用的浏览器实例是带不了调试端口的）；
 * 2. 轮询 `http://127.0.0.1:<port>/json/version` 拿 `webSocketDebuggerUrl`；
 * 3. 通过 WebSocket 发 `Storage.getCookies`——**browser target 上的这个方法能拿到全部
 *    Cookie，包括 HttpOnly**（HttpOnly 的登录态正是 F12 里最难复制的那部分）；
 * 4. 命中登录态关键字就落盘，然后关掉这个浏览器实例。
 *
 * 配置目录是复用的，所以第二次点「一键登录」通常已带登录态，几乎瞬间完成。
 */
object DesktopPanCookieGrabber {

    /** 一个可用作 CDP 宿主的浏览器。 */
    data class Browser(val exe: File, val name: String)

    data class Cookie(
        val name: String,
        val value: String,
        val domain: String,
        val path: String,
        val expires: Double,
        val httpOnly: Boolean,
    )

    data class GrabResult(
        val ok: Boolean,
        val cookie: String,
        val cookieCount: Int,
        val message: String,
    )

    /** 数据目录（与桌面端其他文件一致，`-Duser.home` 重定向对自检有效）。 */
    fun profileDir(): File =
        File(File(System.getProperty("user.home"), ".avbox"), "browser-profile").apply { mkdirs() }

    /** 找可用的 Chromium 内核浏览器：环境变量 `AVBOX_BROWSER` 优先，然后 Edge / Chrome 常见路径。 */
    fun findBrowser(): Browser? {
        val env = System.getenv("AVBOX_BROWSER")
        if (!env.isNullOrBlank()) {
            val f = File(env)
            if (f.isFile) return Browser(f, f.nameWithoutExtension)
        }
        val candidates = listOf(
            System.getenv("ProgramFiles(x86)")?.let { "$it/Microsoft/Edge/Application/msedge.exe" },
            System.getenv("ProgramFiles")?.let { "$it/Microsoft/Edge/Application/msedge.exe" },
            System.getenv("LOCALAPPDATA")?.let { "$it/Microsoft/Edge/Application/msedge.exe" },
            System.getenv("ProgramFiles(x86)")?.let { "$it/Google/Chrome/Application/chrome.exe" },
            System.getenv("ProgramFiles")?.let { "$it/Google/Chrome/Application/chrome.exe" },
            System.getenv("LOCALAPPDATA")?.let { "$it/Google/Chrome/Application/chrome.exe" },
        )
        for (path in candidates) {
            if (path == null) continue
            val f = File(path)
            if (f.isFile) return Browser(f, if (f.name.contains("msedge", true)) "Edge" else "Chrome")
        }
        return null
    }

    private fun freePort(): Int = ServerSocket(0).use { it.localPort }

    /**
     * 启动浏览器并等待登录，命中登录态就保存。
     *
     * [onStatus] 在后台线程被调用（UI 侧自行切线程）；[cancelled] 每 400ms 检查一次。
     */
    fun grab(
        target: DesktopPanLogin.Target,
        timeoutMs: Long = 300_000,
        onStatus: (String) -> Unit = {},
        cancelled: () -> Boolean = { false },
    ): GrabResult {
        val browser = findBrowser()
            ?: return GrabResult(false, "", 0, "没找到 Edge 或 Chrome，请改用手动粘贴 Cookie")
        val port = freePort()
        val profile = profileDir()
        onStatus("正在启动 " + browser.name + " 登录窗口…")
        val process = runCatching { launch(browser, target.loginUrl, port, profile) }.getOrElse {
            return GrabResult(false, "", 0, "启动浏览器失败：" + it.message)
        }
        try {
            val wsUrl = awaitEndpoint(port, 20_000)
                ?: return GrabResult(false, "", 0, "浏览器调试端口没起来（可能有同配置目录的实例在运行），请稍后重试")
            onStatus("请在弹出的浏览器窗口里完成 " + target.name + " 登录，登录成功后会自动保存")
            val deadline = System.currentTimeMillis() + timeoutMs
            var best = 0
            while (System.currentTimeMillis() < deadline) {
                if (cancelled()) return GrabResult(false, "", best, "已取消")
                if (!process.isAlive) return GrabResult(false, "", best, "浏览器窗口已关闭，未取到登录态")
                val cookies = runCatching { readCookies(wsUrl) }.getOrDefault(emptyList())
                if (cookies.isNotEmpty()) best = cookies.size
                val header = headerFor(target, cookies)
                if (DesktopPanLogin.looksLoggedIn(target, header)) {
                    val saved = DesktopPanLogin.save(target, header)
                    return GrabResult(
                        saved,
                        header,
                        cookies.size,
                        if (saved) "登录成功，已保存 " + cookies.size + " 条 Cookie" else "取到 Cookie 但写入失败，请检查目录权限",
                    )
                }
                if (cookies.isNotEmpty()) {
                    onStatus("已取到 " + cookies.size + " 条 Cookie，等待登录完成…")
                }
                val step = System.currentTimeMillis() + 1_200
                while (System.currentTimeMillis() < step) {
                    if (cancelled()) return GrabResult(false, "", best, "已取消")
                    Thread.sleep(200)
                }
            }
            return GrabResult(false, "", best, "等待超时，可改用手动粘贴 Cookie")
        } finally {
            killTree(process)
        }
    }

    /** 只取一次 Cookie 头（自检/调试用，不保存）。 */
    fun peek(target: DesktopPanLogin.Target, headless: Boolean = true, waitMs: Long = 20_000): GrabResult {
        val browser = findBrowser() ?: return GrabResult(false, "", 0, "没找到 Edge 或 Chrome")
        val port = freePort()
        val process = runCatching { launch(browser, target.loginUrl, port, profileDir(), headless) }
            .getOrElse { return GrabResult(false, "", 0, "启动失败：" + it.message) }
        return try {
            val wsUrl = awaitEndpoint(port, 25_000)
            if (wsUrl == null) {
                GrabResult(false, "", 0, "调试端口没起来")
            } else {
                // 页面刚打开时 Cookie 还没下来，等一会儿（最多 20s）再取
                var cookies = emptyList<Cookie>()
                val waitUntil = System.currentTimeMillis() + waitMs
                while (System.currentTimeMillis() < waitUntil) {
                    cookies = runCatching { readCookies(wsUrl) }.getOrDefault(emptyList())
                    if (cookies.isNotEmpty()) break
                    Thread.sleep(700)
                }
                val header = headerFor(target, cookies)
                GrabResult(
                    DesktopPanLogin.looksLoggedIn(target, header),
                    header,
                    cookies.size,
                    "cookies=" + cookies.size + " loggedIn=" + DesktopPanLogin.looksLoggedIn(target, header),
                )
            }
        } finally {
            killTree(process)
        }
    }

    private fun launch(
        browser: Browser,
        url: String,
        port: Int,
        profile: File,
        headless: Boolean = false,
    ): Process {
        val cmd = mutableListOf(
            browser.exe.absolutePath,
            "--remote-debugging-port=" + port,
            // Chrome 111+ 对非 devtools 页面的 WS 连接校验 Origin，放开即可
            "--remote-allow-origins=*",
            "--user-data-dir=" + profile.absolutePath,
            "--no-first-run",
            "--no-default-browser-check",
            "--disable-sync",
        )
        if (headless) cmd += "--headless=new"
        cmd += url
        AppLog.i("echo-desktop pan grab launch " + browser.name + " port=" + port)
        return ProcessBuilder(cmd).redirectErrorStream(true).start()
    }

    /** 轮询 `/json/version` 直到拿到 browser 级 WebSocket 地址。 */
    private fun awaitEndpoint(port: Int, timeoutMs: Long): String? {
        val deadline = System.currentTimeMillis() + timeoutMs
        val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()
        try {
            while (System.currentTimeMillis() < deadline) {
                val text = runCatching {
                    val req = java.net.http.HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/json/version"))
                        .timeout(Duration.ofSeconds(2)).GET().build()
                    val resp = client.send(req, java.net.http.HttpResponse.BodyHandlers.ofString())
                    if (resp.statusCode() == 200) resp.body() else null
                }.getOrNull()
                if (text != null) {
                    val ws = runCatching {
                        JsonParser.parseString(text).asJsonObject.get("webSocketDebuggerUrl")?.asString
                    }.getOrNull()
                    if (!ws.isNullOrBlank()) return ws
                }
                Thread.sleep(400)
            }
            return null
        } finally {
            runCatching { client.close() }
        }
    }

    /** 一次性的 CDP 请求：`Storage.getCookies`。 */
    fun readCookies(wsUrl: String): List<Cookie> {
        val json = cdpCall(wsUrl, """{"id":1,"method":"Storage.getCookies"}""")
        val array = JsonParser.parseString(json).asJsonObject
            .getAsJsonObject("result")?.getAsJsonArray("cookies") ?: return emptyList()
        return array.mapNotNull { element ->
            runCatching {
                val o = element.asJsonObject
                Cookie(
                    name = o.get("name").asString,
                    value = o.get("value").asString,
                    domain = o.get("domain").asString,
                    path = o.get("path")?.asString ?: "/",
                    expires = o.get("expires")?.asDouble ?: -1.0,
                    httpOnly = o.get("httpOnly")?.asBoolean ?: false,
                )
            }.getOrNull()
        }
    }

    private fun cdpCall(wsUrl: String, message: String): String {
        val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build()
        try {
            val listener = Collector()
            val ws = client.newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .buildAsync(URI.create(wsUrl), listener)
                .get(5, TimeUnit.SECONDS)
            try {
                ws.sendText(message, true).get(5, TimeUnit.SECONDS)
                return listener.await(6)
            } finally {
                runCatching { ws.sendClose(WebSocket.NORMAL_CLOSURE, "bye") }
                runCatching { ws.abort() }
            }
        } finally {
            runCatching { client.close() }
        }
    }

    private class Collector : WebSocket.Listener {
        private val body = StringBuilder()
        private val done = CompletableFuture<String>()

        override fun onOpen(webSocket: WebSocket) {
            webSocket.request(1)
        }

        override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
            body.append(data)
            if (last) {
                done.complete(body.toString())
                return null
            }
            webSocket.request(1)
            return null
        }

        override fun onError(webSocket: WebSocket, error: Throwable) {
            done.completeExceptionally(error)
        }

        fun await(seconds: Long): String = done.get(seconds, TimeUnit.SECONDS)
    }

    /** 按 `loginUrl` 的 host 过滤出该站会带上的 Cookie 串（`k=v; k2=v2`）。 */
    fun headerFor(target: DesktopPanLogin.Target, cookies: List<Cookie>): String {
        val host = runCatching { URI.create(target.loginUrl).host.orEmpty() }.getOrDefault("")
        if (host.isEmpty()) return ""
        val now = System.currentTimeMillis() / 1000.0
        val picked = cookies.filter { c ->
            val domain = c.domain.removePrefix(".")
            val domainOk = host == domain || host.endsWith("." + domain)
            val alive = c.expires < 0 || c.expires > now
            domainOk && alive && c.name.isNotEmpty() && c.value.isNotEmpty() &&
                !c.value.contains(';') && !c.value.contains('\n')
        }
        // 登录态键排前面：便于人工核对，也不影响 jar 侧解析
        val sorted = picked.sortedByDescending { c -> target.loginKeys.any { it == c.name } }
        return sorted.joinToString("; ") { it.name + "=" + it.value }
    }

    private fun killTree(process: Process) {
        runCatching { process.descendants().forEach { runCatching { it.destroy() } } }
        runCatching { process.destroy() }
        if (process.isAlive) runCatching { process.destroyForcibly() }
        runCatching { process.descendants().forEach { runCatching { it.destroyForcibly() } } }
    }
}
