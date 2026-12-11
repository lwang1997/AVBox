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

    /** 固定调试端口：残留实例一定还占着它，便于用 CDP 关掉。 */
    private const val DEBUG_PORT = 19222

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
        val profile = profileDir()
        // 关键：Chromium 同一 user-data-dir 只允许一个主进程。若上一轮残留实例还在，
        // 新进程会「在现有浏览器会话中打开」后立即退出 —— 调试端口永远起不来，
        // 用户看到的就是窗口闪一下没了。所以启动前必须清干净。
        val killed = cleanStale(profile)
        if (killed > 0) log("cleaned stale browser pids=" + killed)
        ensureShutdownCleanup(profile)
        onStatus("正在启动 " + browser.name + " 登录窗口…")
        val session = runCatching { startSession(browser, target.loginUrl, profile) }.getOrElse {
            log("start failed: " + it)
            return GrabResult(false, "", 0, "启动浏览器失败：" + it.message)
        }
        val process = session.first
        val port = session.second
        val wsUrl = session.third
        try {
            if (wsUrl == null) {
                log("endpoint failed after retries alive=" + process.isAlive)
                return GrabResult(false, "", 0, "浏览器没能起来（调试端口未响应），请重试或改用手动粘贴")
            }
            log("endpoint ok " + wsUrl)
            onStatus("请在弹出的浏览器窗口里完成 " + target.name + " 登录，登录成功后会自动保存")
            val deadline = System.currentTimeMillis() + timeoutMs
            var best = 0
            var miss = 0
            var rounds = 0
            while (System.currentTimeMillis() < deadline) {
                if (cancelled()) {
                    log("cancelled by user")
                    return GrabResult(false, "", best, "已取消")
                }
                // 存活判定用调试端点，不用进程句柄：Edge 有时会把请求转交给已有实例后自己退出，
                // 句柄没了但窗口还在，按句柄判会立刻放弃并把窗口一起杀掉（表现为「闪一下就没了」）。
                val up = probeEndpoint(port)
                if (!up) {
                    miss++
                    log("endpoint down miss=" + miss + " alive=" + process.isAlive)
                    if (miss >= 8) {
                        return GrabResult(
                            false,
                            "",
                            best,
                            if (process.isAlive) "浏览器无响应，请重试" else "浏览器窗口已关闭，未取到登录态",
                        )
                    }
                } else {
                    miss = 0
                }
                val cookies = runCatching { readCookies(wsUrl) }.getOrDefault(emptyList())
                val header = headerFor(target, cookies)
                // 只统计本站的 Cookie（浏览器里还有一堆别的站点的，不能拿来报数）
                val filtered = header.split(';').count { it.contains('=') }
                if (filtered > best) best = filtered
                rounds++
                if (rounds <= 3 || rounds % 20 == 0) {
                    log("poll#" + rounds + " raw=" + cookies.size + " site=" + filtered + " up=" + up + " alive=" + process.isAlive)
                }
                if (DesktopPanLogin.looksLoggedIn(target, header)) {
                    // 夸克/UC 的凭证文件还要求 nickname + member_type（jar 的「已登录」判据是三者都非空），
                    // 所以这里必须顺着 Cookie 再把账号信息查回来，否则存下去等于没登录。
                    val account = DesktopPanLogin.fetchAccount(target, header)
                    if (account == null && target.memberApi != null) {
                        if (rounds % 4 == 1) log("cookie ready but account api rejected round=" + rounds)
                        onStatus("已拿到登录 Cookie，正在校验账号信息…")
                    } else {
                        log("logged in raw=" + cookies.size + " saved=" + filtered)
                        val saved = DesktopPanLogin.save(target, header, account)
                        val nickname = account?.nickname.orEmpty()
                        return GrabResult(
                            saved,
                            header,
                            filtered,
                            when {
                                !saved -> "取到 Cookie 但写入失败，请检查目录权限"
                                nickname.isNotEmpty() -> "登录成功（" + nickname + "），已保存 " + filtered + " 条 Cookie"
                                else -> "登录成功，已保存 " + filtered + " 条 Cookie"
                            },
                        )
                    }
                }
                if (filtered > 0) {
                    onStatus("已取到 " + filtered + " 条 Cookie，等待登录完成…")
                }
                val step = System.currentTimeMillis() + 1_200
                while (System.currentTimeMillis() < step) {
                    if (cancelled()) {
                        log("cancelled by user")
                        return GrabResult(false, "", best, "已取消")
                    }
                    Thread.sleep(200)
                }
            }
            log("timeout rounds=" + rounds + " best=" + best)
            return GrabResult(false, "", best, "等待超时，可改用手动粘贴 Cookie")
        } finally {
            closeBrowser(wsUrl, process)
        }
    }

    /** 调试端点是否还活着（比进程句柄可靠）。 */
    private fun probeEndpoint(port: Int): Boolean = runCatching {
        val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build()
        try {
            val req = java.net.http.HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/json/version"))
                .timeout(Duration.ofSeconds(1)).GET().build()
            client.send(req, java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode() == 200
        } finally {
            runCatching { client.close() }
        }
    }.getOrDefault(false)

    /** 收尾：先用 CDP `Browser.close` 让浏览器自己退，再兜底杀进程树。 */
    private fun closeBrowser(wsUrl: String?, process: Process) {
        if (wsUrl != null) {
            runCatching { cdpFire(wsUrl, """{"id":99,"method":"Browser.close"}""") }
        }
        // 给浏览器几百毫秒自己退干净
        runCatching { process.waitFor(1500, TimeUnit.MILLISECONDS) }
        killTree(process)
        log("closed pid=" + process.pid() + " alive=" + process.isAlive)
    }

    /**
     * 启动一个干净的浏览器会话。
     *
     * 端口固定（[DEBUG_PORT]）：上一轮若因为崩溃/强杀留下实例，它一定还占着这个端口，
     * 用 CDP `Browser.close` 就能把它关掉 —— 比按进程名/命令行去杀可靠得多
     * （实测某些环境下 `ProcessHandle.info().commandLine()` 全为空，进程枚举拿不到东西）。
     * 固定端口被别的程序占了就退到随机端口再试一次。
     */
    private fun startSession(
        browser: Browser,
        url: String,
        profile: File,
        headless: Boolean = false,
    ): Triple<Process, Int, String?> {
        val stale = listOfNotNull(readMarkerPort(profile), DEBUG_PORT).distinct()
        stale.forEach { port -> closeExistingOn(port) }
        cleanStale(profile)
        var last: Process? = null
        var lastPort = 0
        val candidates = listOf(DEBUG_PORT, freePort())
        for ((index, port) in candidates.withIndex()) {
            lastPort = port
            log("launch#" + (index + 1) + " " + browser.name + " port=" + port + " profile=" + profile.absolutePath)
            val process = runCatching { launch(browser, url, port, profile, headless) }.getOrElse {
                log("launch#" + (index + 1) + " failed " + it)
                null
            } ?: continue
            last = process
            writeMarkerPort(profile, port)
            val ws = awaitEndpoint(port, 15_000)
            log("endpoint#" + (index + 1) + " " + (ws ?: "none") + " alive=" + process.isAlive)
            if (ws != null) return Triple(process, port, ws)
            closeBrowser(null, process)
        }
        return Triple(last ?: error("launch failed"), lastPort, null)
    }

    /** 关掉占着 [port] 的旧实例（CDP `Browser.close`），并等端口释放。 */
    private fun closeExistingOn(port: Int): Boolean {
        val ws = awaitEndpoint(port, 1_200) ?: return false
        log("closing stale browser on port " + port + " " + ws)
        runCatching { cdpFire(ws, """{"id":99,"method":"Browser.close"}""") }
        val until = System.currentTimeMillis() + 6_000
        while (System.currentTimeMillis() < until) {
            if (!probeEndpoint(port)) {
                log("stale browser on " + port + " closed")
                return true
            }
            Thread.sleep(200)
        }
        log("stale browser on " + port + " still alive")
        return false
    }

    private fun markerFile(profile: File) = File(profile, ".debug-port")

    private fun readMarkerPort(profile: File): Int? =
        runCatching { markerFile(profile).readText().trim().toInt() }.getOrNull()

    private fun writeMarkerPort(profile: File, port: Int) {
        runCatching { markerFile(profile).writeText(port.toString()) }
    }

    /**
     * 杀掉所有使用本配置目录的浏览器进程（含子进程），返回命中个数。
     *
     * 同一 `--user-data-dir` 只能有一个浏览器主进程：残留实例会让新启动的进程
     * 「在现有浏览器会话中打开」后立刻退出，调试端口永远不起来。
     * 用命令行匹配（Edge/Chrome 的所有子进程都带 `--user-data-dir`）。
     */
    fun cleanStale(profile: File): Int {
        val key = profile.absolutePath.lowercase().replace('\\', '/').trimEnd('/')
        if (key.isEmpty()) return 0
        val me = ProcessHandle.current().pid()
        val hit = mutableListOf<ProcessHandle>()
        ProcessHandle.allProcesses().forEach { ph ->
            if (ph.pid() == me) return@forEach
            val cmd = runCatching { ph.info().commandLine().orElse("") }.getOrDefault("")
            if (cmd.isEmpty()) return@forEach
            if (!cmd.lowercase().replace('\\', '/').contains(key)) return@forEach
            hit += ph
        }
        if (hit.isEmpty()) return 0
        hit.forEach { ph -> runCatching { ph.destroy() } }
        val until = System.currentTimeMillis() + 800
        while (System.currentTimeMillis() < until && hit.any { it.isAlive }) Thread.sleep(100)
        hit.filter { it.isAlive }.forEach { ph -> runCatching { ph.destroyForcibly() } }
        return hit.size
    }

    @Volatile
    private var shutdownHookInstalled = false

    /** AVBox 退出时顺手关掉登录用浏览器，避免残留实例锁住配置目录。 */
    private fun ensureShutdownCleanup(profile: File) {
        if (shutdownHookInstalled) return
        shutdownHookInstalled = true
        runCatching {
            Runtime.getRuntime().addShutdownHook(
                Thread {
                    runCatching { cleanStale(profile) }
                },
            )
        }
    }

    private fun log(text: String) {
        println("[pan-grab] " + text)
        AppLog.i("echo-desktop pan-grab " + text)
    }

    /** 只取一次 Cookie 头（自检/调试用，不保存）。 */
    fun peek(target: DesktopPanLogin.Target, headless: Boolean = true, waitMs: Long = 20_000): GrabResult {
        val browser = findBrowser() ?: return GrabResult(false, "", 0, "没找到 Edge 或 Chrome")
        val profile = profileDir()
        ensureShutdownCleanup(profile)
        val session = runCatching { startSession(browser, target.loginUrl, profile, headless) }
            .getOrElse { return GrabResult(false, "", 0, "启动失败：" + it.message) }
        val process = session.first
        val wsUrl = session.third
        return try {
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
            closeBrowser(wsUrl, process)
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
            // 不要留后台常驻进程：残留实例会锁住配置目录，让下一次启动被「转发」掉
            "--disable-background-mode",
        )
        if (headless) cmd += "--headless=new"
        cmd += url
        AppLog.i("echo-desktop pan grab launch " + browser.name + " port=" + port)
        // stdout/stderr 必须重定向到文件：
        // 桌面端是 jpackage 的 GUI 进程，本身没有有效控制台句柄，
        // 子进程继承到无效 std handle 时 Chromium 会提前退出（窗口「闪一下就没了」）。
        val outFile = File(
            File(System.getProperty("user.home"), ".avbox/log"),
            "browser-launch.log",
        )
        outFile.parentFile?.mkdirs()
        return ProcessBuilder(cmd)
            .redirectErrorStream(true)
            .redirectOutput(ProcessBuilder.Redirect.appendTo(outFile))
            .start()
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

    /** 只发不等响应（`Browser.close` 会让连接直接断，收响应会抛）。 */
    private fun cdpFire(wsUrl: String, message: String) {
        val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()
        try {
            val listener = Collector()
            val ws = client.newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(2))
                .buildAsync(URI.create(wsUrl), listener)
                .get(3, TimeUnit.SECONDS)
            runCatching { ws.sendText(message, true).get(2, TimeUnit.SECONDS) }
            runCatching { ws.abort() }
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
