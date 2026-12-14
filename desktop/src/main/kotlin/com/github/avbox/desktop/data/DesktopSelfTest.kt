package com.github.avbox.desktop.data

import androidx.compose.ui.graphics.asSkiaBitmap
import com.github.avbox.desktop.danmaku.DesktopDanmaku
import com.github.avbox.desktop.page.episodeLines
import com.github.avbox.desktop.player.DesktopMpvPlayer
import com.github.avbox.desktop.DesktopNetLogServer
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.net.HttpClients
import com.github.avbox.osc.util.net.NetLog
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import java.io.File

/**
 * 桌面端数据层自检（无 GUI）：`AVBox --selftest`。
 *
 * 依次验证「读配置 → 分类 → 列表 → 详情 → 搜索」，把每一步的结果打到 stdout。
 * 本机 GUI 截图不可靠（窗口枚举/抓屏受限），用这个入口能确定数据层是否真的通了。
 */
object DesktopSelfTest {

    fun run(dataDir: File, onlyKey: String? = null): Int = runBlocking {
        val repo = DesktopConfigRepository(dataDir)
        DesktopPyBridge.apiBase = { repo.apiUrl }
        val client = DesktopSourceClient(globalJar = { repo.spiderJar }, pySource = { DesktopPyBridge.get() }, configUrl = { repo.apiUrl })
        println("[selftest] dataDir=" + dataDir.absolutePath + " api_url=" + repo.apiUrl)

        val loaded = repo.load(useCache = true)
        val sites = loaded.getOrElse {
            println("[selftest] FAIL 配置加载: " + it.message)
            return@runBlocking 1
        }
        println("[selftest] 站点 ${sites.size} 个，首页源=" + (repo.homeSource()?.key ?: "无") + "，耗时 " + repo.lastLoadMillis + " ms")

        val supported = sites.filter { client.supports(it) }
        val candidates = if (onlyKey != null) {
            supported.filter { it.key == onlyKey }.ifEmpty {
                println("[selftest] FAIL 配置里没有 key=" + onlyKey + " 的源")
                return@runBlocking 4
            }
        } else {
            supported.take(6)
        }
        if (candidates.isEmpty()) {
            println("[selftest] FAIL 没有桌面端支持的源（type=1/4）")
            return@runBlocking 2
        }

        var ok = 0
        for (site in candidates) {
            if (probe(client, site)) {
                ok++
                if (onlyKey == null && ok >= 2) break
            }
        }
        println("[selftest] 通过 " + ok + "/" + candidates.size + " 个源")

        // Room 数据层冒烟（DesktopGraph 建库 + 读写一条记录）
        val dbOk = runCatching {
            DesktopGraph.dataDir = dataDir
            val info = com.github.avbox.osc.bean.VodInfo(
                id = "selftest-id", name = "selftest", sourceKey = "selftest-src",
                seriesFlags = arrayListOf(com.github.avbox.osc.bean.VodInfo.VodSeriesFlag("默认")),
                seriesMap = linkedMapOf("默认" to arrayListOf(com.github.avbox.osc.bean.VodInfo.VodSeries("第1集", "http://example/1.m3u8"))),
            )
            val history = DesktopGraph.historyRepository
            history.insertVodRecord("selftest-src", info)
            val roundtrip = history.getVodInfo("selftest-src", "selftest-id")
            check(roundtrip?.name == "selftest") { "record roundtrip mismatch" }
            history.deleteVodRecord("selftest-src", info)
        }
        dbOk.fold(
            onSuccess = { println("[selftest] Room 数据层 OK（建库/写入/读回/删除）") },
            onFailure = { println("[selftest] FAIL Room 数据层: " + it.message) },
        )

        if (ok == 0) 3 else 0
    }

    /**
     * 批量体检链路自检（无 GUI）：`AVBox --selftest-health [源key] [--limit N]`。
     *
     * 走与「源工具 → 批量体检」完全相同的 [DesktopSourceHealthController] + [DesktopSourceHealthRunner]：
     * 打印每站结论与汇总，并核对结论是否真的写回了 [DesktopSiteHealth]（首页/换源标识读的就是它）。
     */
    fun runHealth(dataDir: File, onlyKey: String? = null, limit: Int = 0): Int = runBlocking {
        val repo = DesktopConfigRepository(dataDir)
        DesktopPyBridge.apiBase = { repo.apiUrl }
        val client = DesktopSourceClient(
            globalJar = { repo.spiderJar },
            pySource = { DesktopPyBridge.get() },
            configUrl = { repo.apiUrl },
        )
        val sites = repo.load(useCache = true).getOrElse {
            println("[selftest-health] FAIL 配置加载: " + it.message)
            return@runBlocking 1
        }
        var targets = sites.filter { bean ->
            val key = bean.key
            val api = bean.api.orEmpty().trim()
            !key.isNullOrEmpty() && api.isNotEmpty() && !api.startsWith("custom_") &&
                key != "push_agent" && bean.type in setOf(0, 1, 3, 4)
        }
        if (onlyKey != null) {
            targets = targets.filter { it.key == onlyKey }
            if (targets.isEmpty()) {
                println("[selftest-health] FAIL 没有可体检的 key=" + onlyKey)
                return@runBlocking 4
            }
        }
        if (limit > 0) targets = targets.take(limit)
        println(
            "[selftest-health] dataDir=" + dataDir.absolutePath + " 站点 " + sites.size +
                " 个，本轮体检 " + targets.size + " 个，网络=" + DesktopSiteHealth.isOnline(),
        )
        if (targets.isEmpty()) {
            println("[selftest-health] FAIL 没有可体检站点")
            return@runBlocking 2
        }

        val controller = DesktopSourceHealthController(this, client) { targets }
        controller.refreshSources()
        println("[selftest-health] available=" + controller.state.value.available)
        controller.start()
        val deadline = System.currentTimeMillis() + 10 * 60 * 1000
        while (controller.state.value.running && System.currentTimeMillis() < deadline) {
            kotlinx.coroutines.delay(300)
        }
        val state = controller.state.value
        if (state.running) {
            println("[selftest-health] FAIL 10 分钟未跑完")
            controller.cancel()
            return@runBlocking 5
        }
        if (state.rows.isEmpty()) {
            println("[selftest-health] FAIL 没有任何结果行")
            return@runBlocking 6
        }
        state.rows.forEach { row ->
            println(
                "[selftest-health] " + label(row.status) + " " + row.name + " (" + row.key + ") " +
                    row.engine + " " + row.latencyMs + "ms " + row.detail,
            )
        }
        val summary = state.summary
        println(
            "[selftest-health] 汇总 total=" + summary.total + " ok=" + summary.ok + " slow=" + summary.slow +
                " fail=" + summary.fail + " skip=" + summary.skip + " elapsed=" + summary.elapsedMs + "ms" +
                " finishedAt=" + state.finishedAt,
        )

        // 结论是否写回站点健康：跳过类（未参与探测）允许没有条目，其余必须与面板一致
        val health = DesktopSiteHealth.results.value
        var mismatch = 0
        state.rows.forEach { row ->
            val actual = health[row.key]?.state
            val expected = when (row.status) {
                com.github.avbox.osc.ui.page.HealthStatus.FAIL -> com.github.avbox.osc.bean.SiteHealth.State.BAD
                com.github.avbox.osc.ui.page.HealthStatus.SKIP -> com.github.avbox.osc.bean.SiteHealth.State.NO_LIST
                com.github.avbox.osc.ui.page.HealthStatus.SLOW -> com.github.avbox.osc.bean.SiteHealth.State.SLOW
                com.github.avbox.osc.ui.page.HealthStatus.OK -> com.github.avbox.osc.bean.SiteHealth.State.GOOD
            }
            if (row.status == com.github.avbox.osc.ui.page.HealthStatus.SKIP && actual == null) return@forEach
            if (actual != expected) {
                mismatch++
                println("[selftest-health] WARN 写回不一致 " + row.key + " 期望=" + expected + " 实际=" + actual)
            }
        }
        println("[selftest-health] 健康写回 " + (state.rows.size - mismatch) + "/" + state.rows.size + " 一致")

        // 面板的筛选/排序口径：失败在最前，同档按耗时从慢到快
        val sorted = state.rows.sortedWith(compareBy({ it.status.ordinal }, { -it.latencyMs }, { it.name }))
        println("[selftest-health] 排序一致=" + (sorted.map { it.key } == state.rows.map { it.key }))

        val usable = summary.ok + summary.slow
        val code = if (usable > 0 && mismatch == 0 && state.summary.total == state.rows.size) 0 else 3
        println("[selftest-health] exit=" + code)
        code
    }

    private fun label(status: com.github.avbox.osc.ui.page.HealthStatus): String = when (status) {
        com.github.avbox.osc.ui.page.HealthStatus.OK -> "OK  "
        com.github.avbox.osc.ui.page.HealthStatus.SLOW -> "SLOW"
        com.github.avbox.osc.ui.page.HealthStatus.FAIL -> "FAIL"
        com.github.avbox.osc.ui.page.HealthStatus.SKIP -> "SKIP"
    }

    /**
     * 直播链路自检（无 GUI）：`AVBox --selftest-live`。
     *
     * 配置里的 `lives` 有两种形态：内联 `{group, channels}` 分组，和 `{name,type,url}`
     * 直播源定义（要远程拉 m3u/txt 才有频道）。这里把「源定义 → 实际拉取 → 分组/频道数」
     * 整条链路打出来，直播页空白时先跑这个。
     */
    fun live(dataDir: File): Int = runBlocking {
        val repo = DesktopConfigRepository(dataDir)
        println("[selftest-live] dataDir=" + dataDir.absolutePath + " api_url=" + repo.apiUrl)
        val loaded = repo.load(useCache = true)
        val sites = loaded.getOrElse {
            println("[selftest-live] FAIL 配置加载: " + it.message)
            return@runBlocking 1
        }
        println("[selftest-live] 站点 " + sites.size + " 个")
        val sources = repo.liveSources()
        println("[selftest-live] 内联直播源 " + sources.size + " 个")
        sources.forEachIndexed { index, source ->
            println(
                "[selftest-live]   #" + index + " " + source.name + " type=" + source.type +
                    " epg=" + source.epg.ifEmpty { "(空)" } + " url=" + source.url,
            )
        }
        println(
            "[selftest-live] live_api_url=" + repo.liveApiUrl.ifEmpty { "(空)" } +
                " 当前生效源=" + repo.liveSourceUrl().ifEmpty { "(空)" },
        )
        val groups = repo.loadLive(useCache = false).getOrElse {
            println("[selftest-live] FAIL 直播加载: " + it.message)
            return@runBlocking 2
        }
        val channels = groups.sumOf { it.liveChannels?.size ?: 0 }
        println(
            "[selftest-live] 分组 " + groups.size + " 个 / 频道 " + channels +
                " 个，默认 EPG=" + repo.defaultEpg().ifEmpty { "(空)" },
        )
        for (group in groups.take(4)) {
            val list = group.liveChannels.orEmpty()
            println(
                "[selftest-live] - " + group.groupName + " " + list.size + " 频道: " +
                    list.take(3).joinToString(", ") {
                        it.channelName.orEmpty() + "(" + it.channelUrls.orEmpty().size + "线路)"
                    },
            )
        }
        if (channels == 0) 3 else 0
    }

    private suspend fun probe(client: DesktopSourceClient, site: SourceBean): Boolean {
        val name = site.key ?: site.name ?: "?"
        val sorts = client.sorts(site)
        val sortXml = when (sorts) {
            is DesktopSourceClient.Outcome.Ok -> sorts.value
            is DesktopSourceClient.Outcome.Err -> {
                println("[selftest] - " + name + " 分类失败: " + sorts.message)
                return false
            }
        }
        val classes = sortXml.classes?.sortList.orEmpty()
        println("[selftest] - " + name + " 分类 " + classes.size + " 个: " + classes.take(6).joinToString { (it.name ?: "?") })

        val first = classes.firstOrNull() ?: run {
            val rec = sortXml.list?.videoList.orEmpty()
            println("[selftest]   " + name + " 无分类，推荐位 " + rec.size + " 条")
            return rec.isNotEmpty()
        }
        val list = client.category(site, first.id.orEmpty(), 1)
        val movie = when (list) {
            is DesktopSourceClient.Outcome.Ok -> list.value?.movie
            is DesktopSourceClient.Outcome.Err -> {
                println("[selftest]   " + name + " 列表失败: " + list.message)
                return false
            }
        }
        val videos = movie?.videoList.orEmpty()
        println(
            "[selftest]   " + name + " 分类「" + (first.name ?: "?") + "」第 1 页 "
                + videos.size + " 条 / 共 " + movie?.pagecount + " 页"
                + "，示例=" + (videos.firstOrNull()?.name ?: "-"),
        )
        val target = videos.firstOrNull() ?: return false
        val id = target.id ?: return false
        val detail = client.detail(site, id)
        val detailOk = when (detail) {
            is DesktopSourceClient.Outcome.Ok -> {
                val video = detail.value
                val lines = video?.episodeLines().orEmpty()
                println(
                    "[selftest]   " + name + " 详情「" + (video?.name ?: "?") + "」线路 "
                        + lines.size + " 条，首条剧集 " + (lines.firstOrNull()?.second?.size ?: 0) + " 集",
                )
                lines.isNotEmpty()
            }
            is DesktopSourceClient.Outcome.Err -> {
                println("[selftest]   " + name + " 详情失败: " + detail.message)
                false
            }
        }
        // 搜索单独一条链路（ac=detail&wd=...）
        val keyword = target.name.orEmpty()
        if (keyword.isNotEmpty()) {
            when (val found = client.search(site, keyword)) {
                is DesktopSourceClient.Outcome.Ok -> println(
                    "[selftest]   " + name + " 搜索「" + keyword + "」→ "
                        + found.value?.movie?.videoList.orEmpty().size + " 条",
                )
                is DesktopSourceClient.Outcome.Err ->
                    println("[selftest]   " + name + " 搜索失败: " + found.message)
            }
        }
        return detailOk
    }

    /**
     * libmpv 播放内核自检（无 GUI）：`AVBox --selftest-mpv [url] [--mpv-dir <dll目录>]`。
     *
     * 不给 url 时自动从 ffzy 取一个真实剧集地址。全程 vo=null/ao=null（无头），
     * 验证「dll 加载 → init → loadfile → PREPARED → playback-time 前进 → 暂停/恢复 → release」。
     */
    fun runMpv(
        dataDir: File,
        mpvDir: String?,
        url: String?,
        headers: Map<String, String> = emptyMap(),
    ): Int = runBlocking {
        val dirCandidates = listOfNotNull(mpvDir, System.getenv("AVBOX_MPV_DIR"), dataDir.absolutePath)
        val dll = dirCandidates.map { File(it, "libmpv-2.dll") }.firstOrNull { it.exists() }
        if (dll != null) {
            com.github.avbox.desktop.player.MpvLibrary.explicitLibraryPath = dll.absolutePath
            println("[selftest-mpv] dll=" + dll.absolutePath)
        } else {
            println("[selftest-mpv] dll 未在候选目录，尝试候选链与系统 PATH")
        }
        if (com.github.avbox.desktop.player.MpvLibrary.load() == null) {
            println("[selftest-mpv] FAIL libmpv 加载失败")
            return@runBlocking 1
        }
        println("[selftest-mpv] libmpv 加载成功")

        val target: Triple<String, Map<String, String>, Boolean> = url?.let {
            Triple(it, headers, it.contains(".m3u8", ignoreCase = true))
        }
            ?: firstPlayableUrl(dataDir) ?: run {
                println("[selftest-mpv] FAIL 取不到可播放地址")
                return@runBlocking 2
            }
        println("[selftest-mpv] play url=" + target.first)
        if (target.second.isNotEmpty()) println("[selftest-mpv] headers=" + target.second.keys)

        val holder = object : com.github.avbox.desktop.player.MpvKernelListener {
            var onFileLoadedAction: (() -> Unit)? = null
            var errored: (() -> Unit)? = null

            override fun onFileLoaded() {
                println("[selftest-mpv] onFileLoaded")
                onFileLoadedAction?.invoke()
            }

            override fun onEndFile(reason: Int, error: Int) {
                if (reason == com.github.avbox.desktop.player.MpvLibrary.END_FILE_REASON_ERROR) {
                    errored?.invoke()
                }
            }
        }
        val player = DesktopMpvPlayer.open(listener = holder, voOverride = "null")
        if (player == null) {
            println("[selftest-mpv] FAIL mpv 内核初始化失败")
            return@runBlocking 1
        }
        val prepared = java.util.concurrent.CountDownLatch(1)
        var err: String? = null
        holder.onFileLoadedAction = { prepared.countDown() }
        holder.errored = { err = "onEndFile(ERROR)" }
        player.load(target.first, target.second, hls = target.third)

        if (!prepared.await(45, java.util.concurrent.TimeUnit.SECONDS)) {
            println("[selftest-mpv] FAIL 45s 未 PREPARED err=" + err)
            player.close()
            return@runBlocking 3
        }

        var t0 = 0L
        for (i in 0 until 30) {
            t0 = player.snapshot().positionMs
            if (t0 > 0) break
            kotlinx.coroutines.delay(1000)
        }
        val dur = player.snapshot().durationMs
        println("[selftest-mpv] duration=" + dur + " ms，playback-time=" + t0 + " ms")
        if (dur <= 0L || t0 <= 0L) {
            println("[selftest-mpv] FAIL duration/playback-time 无效")
            player.close()
            return@runBlocking 4
        }

        kotlinx.coroutines.delay(1500)
        val t1 = player.snapshot().positionMs
        println("[selftest-mpv] 1.5s 后 playback-time=" + t1 + " ms")
        if (t1 <= t0) {
            println("[selftest-mpv] FAIL playback-time 未前进")
            player.close()
            return@runBlocking 5
        }

        // 暂停/恢复走事件泵的 snapshot 轮询路径
        player.pause()
        kotlinx.coroutines.delay(800)
        val paused = player.snapshot().paused
        player.play()
        kotlinx.coroutines.delay(800)
        val resumed = !player.snapshot().paused
        println("[selftest-mpv] pause=" + paused + " resume=" + resumed)

        player.seekTo(dur / 2)
        kotlinx.coroutines.delay(800)
        println("[selftest-mpv] seek 到中点后 playback-time=" + player.snapshot().positionMs + " ms")

        player.close()
        if (!paused || !resumed) {
            println("[selftest-mpv] FAIL 暂停/恢复状态机异常")
            return@runBlocking 6
        }
        println("[selftest-mpv] PASS")
        0
    }

    /**
     * sw 渲染链自检（无 GUI）：`AVBox --selftest-render [url] [--mpv-dir <dll目录>]`。
     *
     * 与 --selftest-mpv 的差别：vo=libmpv + [MpvRenderHost] 完整渲染循环，
     * 验证「render context → sw buffer → publish → pull → Skia 位图非全黑」，
     * 直接对应「桌面黑屏有声音」症状。
     */
    fun runRender(dataDir: File, mpvDir: String?, url: String?): Int = runBlocking {
        val dirCandidates = listOfNotNull(mpvDir, System.getenv("AVBOX_MPV_DIR"), dataDir.absolutePath)
        val dll = dirCandidates.map { File(it, "libmpv-2.dll") }.firstOrNull { it.exists() }
        if (dll != null) {
            com.github.avbox.desktop.player.MpvLibrary.explicitLibraryPath = dll.absolutePath
            println("[selftest-render] dll=" + dll.absolutePath)
        }
        if (com.github.avbox.desktop.player.MpvLibrary.load() == null) {
            println("[selftest-render] FAIL libmpv 加载失败")
            return@runBlocking 1
        }

        val target: Triple<String, Map<String, String>, Boolean> = url?.let {
            Triple(it, emptyMap(), false)
        }
            ?: firstPlayableUrl(dataDir) ?: run {
                println("[selftest-render] FAIL 取不到可播放地址")
                return@runBlocking 2
            }
        println("[selftest-render] play url=" + target.first)

        val sink = com.github.avbox.desktop.player.MpvFrameSink()
        val holder = object : com.github.avbox.desktop.player.MpvKernelListener {
            var onLoaded: (() -> Unit)? = null
            override fun onFileLoaded() { onLoaded?.invoke() }
            override fun onEndFile(reason: Int, error: Int) {
                if (reason == com.github.avbox.desktop.player.MpvLibrary.END_FILE_REASON_ERROR) {
                    println("[selftest-render] mpv END_FILE(ERROR) " + error)
                }
            }
        }
        val player = DesktopMpvPlayer.open(listener = holder)
        if (player == null) {
            println("[selftest-render] FAIL mpv 内核初始化失败")
            return@runBlocking 1
        }
        val host = player.createRenderHost(sink)
        if (host == null) {
            println("[selftest-render] FAIL mpv_render_context_create 失败")
            player.close()
            return@runBlocking 3
        }
        println("[selftest-render] render host started")
        // 排障开关：AVBOX_ANIME4K=1 时按当前设置挂上 Anime4K 链，验证 mpv 能接受 glsl-shaders
        if (System.getenv("AVBOX_ANIME4K") == "1") {
            com.github.avbox.desktop.player.Anime4kRuntime.apply(player, true)
            println("[selftest-render] anime4k applied gpu=" + player.gpuRenderActive)
        }

        val loaded = java.util.concurrent.CountDownLatch(1)
        holder.onLoaded = { loaded.countDown() }
        sink.requestSurface(1280, 720, 0, 0)
        player.load(target.first, target.second, hls = target.third)

        if (!loaded.await(45, java.util.concurrent.TimeUnit.SECONDS)) {
            println("[selftest-render] FAIL 45s 未 PREPARED")
            host.close(); player.close()
            return@runBlocking 4
        }
        // 等渲染线程产出帧（30s）
        var image: androidx.compose.ui.graphics.ImageBitmap? = null
        val deadline = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < deadline) {
            sink.requestSurface(1280, 720, player.currentVideoSize().first, player.currentVideoSize().second)
            if (sink.publishedFrames > 0) {
                image = sink.pull()
                if (image != null) break
            }
            kotlinx.coroutines.delay(200)
        }
        println("[selftest-render] publishedFrames=" + sink.publishedFrames)
        if (image == null) {
            println("[selftest-render] FAIL 渲染链无帧产出（黑屏根因复现）")
            host.close(); player.close()
            return@runBlocking 5
        }

        // 位图像素校验：非黑字节计数（API 不可用时跳过）
        var nonBlack = -1
        runCatching {
            val bmp = image.asSkiaBitmap()
            val pixels = bmp.readPixels(bmp.imageInfo, 0, 0, 0)
            if (pixels != null && pixels.isNotEmpty()) {
                nonBlack = 0
                var i = 0
                while (i < pixels.size) {
                    if (i % 4 != 3 && pixels[i].toInt() != 0) nonBlack++
                    i++
                }
            }
        }
        println("[selftest-render] bitmap " + (image.width) + "x" + (image.height) + " 非黑字节=" + nonBlack)
        host.close(); player.close()
        if (nonBlack == 0) {
            println("[selftest-render] FAIL 位图全黑（渲染参数/格式不对）")
            return@runBlocking 6
        }
        println("[selftest-render] PASS")
        0
    }

    /**
     * 全量站点体检（无 GUI）：`AVBox --selftest-sources`。
     * 遍历所有 type=1/4 站点跑 sorts + 首分类第 1 页（即 UI「站点切换」触发的两条请求），
     * 输出每个站点的 OK/FAIL 与原因，用于定位「切站点报错」。
     */
    fun runSources(dataDir: File): Int = runBlocking {
        val repo = DesktopConfigRepository(dataDir)
        val client = DesktopSourceClient(globalJar = { repo.spiderJar }, pySource = { com.github.avbox.desktop.data.DesktopPyBridge.get() }, configUrl = { repo.apiUrl })
        val sites = repo.load(useCache = true).getOrElse {
            println("[selftest-sources] FAIL 配置加载: " + it.message)
            return@runBlocking 1
        }
        val supported = sites.filter { client.supports(it) }
        val unsupported = sites - supported.toSet()
        println("[selftest-sources] 共 ${sites.size} 站，支持 ${supported.size}，不支持 ${unsupported.size}（" +
            unsupported.take(3).joinToString { it.key ?: "?" } + "…）")

        var ok = 0
        val failures = mutableListOf<String>()
        for (site in supported) {
            val name = site.key ?: site.name ?: "?"
            val started = System.currentTimeMillis()
            val sorts = client.sorts(site)
            when (sorts) {
                is DesktopSourceClient.Outcome.Err -> {
                    failures += "$name sorts: ${sorts.message}"
                    println("[selftest-sources] $name FAIL sorts: ${sorts.message} (${System.currentTimeMillis() - started}ms)")
                    continue
                }
                is DesktopSourceClient.Outcome.Ok -> {}
            }
            val classes = sorts.value.classes?.sortList.orEmpty()
            val first = classes.firstOrNull()
            val listOutcome = if (first != null) {
                client.category(site, first.id.orEmpty(), 1)
            } else {
                null
            }
            val listOk = when (listOutcome) {
                null -> true
                is DesktopSourceClient.Outcome.Ok -> {
                    val n = listOutcome.value?.movie?.videoList.orEmpty().size
                    if (n == 0) {
                        failures += "$name category「${first?.name}」空列表"
                        println("[selftest-sources] $name WARN 分类 ${classes.size} 个但「${first?.name}」空列表 (${System.currentTimeMillis() - started}ms)")
                        true
                    } else {
                        println("[selftest-sources] $name OK 分类 ${classes.size} 个，首页 ${n} 条 (${System.currentTimeMillis() - started}ms)")
                        true
                    }
                }
                is DesktopSourceClient.Outcome.Err -> {
                    failures += "$name category: ${listOutcome.message}"
                    println("[selftest-sources] $name FAIL category: ${listOutcome.message} (${System.currentTimeMillis() - started}ms)")
                    false
                }
            }
            if (listOk) ok++
        }
        println("[selftest-sources] 通过 $ok/${supported.size}")
        failures.take(12).forEach { println("[selftest-sources]   ✗ $it") }
        if (ok == 0) 2 else 0
    }

    /**
     * 封面图自检（无 GUI）：`AVBox --selftest-images [源key] [--out <目录>]`。
     *
     * 走**和 UI 完全相同**的图片链路：`HttpClients.defaultClient` + `VodPicHeaders.interceptor`
     * （站点常把 `@Referer`/`@Cookie`/`@Headers` 塞在 vod_pic 尾巴上，不剥离就是整串拿去请求）。
     * 每条都把原始字节落盘成文件，能直接用看图工具确认「抓到的是不是真海报」。
     */
    fun runImages(dataDir: File, onlyKey: String?, outDir: File): Int = runBlocking {
        val repo = DesktopConfigRepository(dataDir)
        DesktopPyBridge.apiBase = { repo.apiUrl }
        val client = DesktopSourceClient(globalJar = { repo.spiderJar }, pySource = { DesktopPyBridge.get() }, configUrl = { repo.apiUrl })
        outDir.mkdirs()
        outDir.listFiles()?.forEach { it.delete() }
        println("[selftest-images] out=" + outDir.absolutePath)

        val sites = repo.load(useCache = true).getOrElse {
            println("[selftest-images] FAIL 配置加载: " + it.message)
            return@runBlocking 1
        }
        val supported = sites.filter { client.supports(it) }
        val candidates = if (onlyKey != null) {
            supported.filter { it.key == onlyKey }.ifEmpty {
                println("[selftest-images] FAIL 没有 key=" + onlyKey + " 的源")
                return@runBlocking 4
            }
        } else {
            supported
        }

        // 收集带封面的条目：最多看 6 个源的首页，凑够 12 张就停
        val targets = mutableListOf<Pair<String, String>>() // 条目名 to 原始 vod_pic
        for (site in candidates) {
            if (targets.size >= 12) break
            val name = site.key ?: site.name ?: "?"
            val sorts = (client.sorts(site) as? DesktopSourceClient.Outcome.Ok)?.value ?: continue
            val first = sorts.classes?.sortList.orEmpty().firstOrNull()
            val movie = if (first != null) {
                (client.category(site, first.id.orEmpty(), 1) as? DesktopSourceClient.Outcome.Ok)?.value?.movie
            } else {
                sorts.list
            }
            val videos = movie?.videoList.orEmpty()
            val withPic = videos.filter { !it.pic.isNullOrBlank() }
            println("[selftest-images] $name 首页 " + videos.size + " 条，带封面 " + withPic.size + " 条")
            for (v in withPic) {
                if (targets.size >= 12) break
                targets += (v.name ?: "?") to v.pic.orEmpty()
            }
        }
        if (targets.isEmpty()) {
            println("[selftest-images] FAIL 没有取到任何 vod_pic")
            return@runBlocking 2
        }

        val picClient = (com.github.avbox.osc.net.HttpClients.defaultClient
            ?: okhttp3.OkHttpClient.Builder().build())
            .newBuilder()
            .addInterceptor(com.github.avbox.osc.util.VodPicHeaders.interceptor)
            .build()

        var ok = 0
        targets.forEachIndexed { index, (name, raw) ->
            val parsed = com.github.avbox.osc.util.VodPicHeaders.parse(raw)
            val url = parsed?.first ?: raw
            val headers = parsed?.second.orEmpty()
            val started = System.currentTimeMillis()
            val result = runCatching {
                val request = okhttp3.Request.Builder().url(url).apply {
                    headers.forEach { (k, v) -> header(k, v) }
                }.build()
                picClient.newCall(request).execute().use { resp ->
                    val bytes = resp.body?.bytes() ?: ByteArray(0)
                    Triple(resp.code, resp.header("Content-Type").orEmpty(), bytes)
                }
            }
            val elapsed = System.currentTimeMillis() - started
            result.fold(
                onSuccess = { (code, type, bytes) ->
                    // 站点常常返回 application/octet-stream（尤其带防盗链的图床），按魔数兜底更准
                    val ext = when {
                        type.contains("png", true) -> "png"
                        type.contains("webp", true) -> "webp"
                        type.contains("gif", true) -> "gif"
                        type.contains("jpeg", true) || type.contains("jpg", true) -> "jpg"
                        bytes.startsWith(0xFF, 0xD8) -> "jpg"
                        bytes.startsWith(0x89, 0x50, 0x4E, 0x47) -> "png"
                        bytes.size > 12 && String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF" -> "webp"
                        bytes.size > 3 && String(bytes, 0, 3, Charsets.US_ASCII) == "GIF" -> "gif"
                        else -> "bin"
                    }
                    val file = File(outDir, "%02d.%s".format(index, ext))
                    file.writeBytes(bytes)
                    var dims = "解码失败"
                    var decoded = false
                    runCatching {
                        val image = org.jetbrains.skia.Image.makeFromEncoded(bytes)
                        dims = image.width.toString() + "x" + image.height
                        decoded = image.width >= 100 && image.height >= 100
                        image.close()
                    }
                    if (code in 200..299 && decoded) ok++
                    println(
                        "[selftest-images] " + (if (code in 200..299 && decoded) "OK  " else "FAIL")
                            + " #" + index + " " + name + " http=" + code + " " + type
                            + " " + bytes.size + "B " + dims + " " + elapsed + "ms → " + file.name
                    )
                    if (headers.isNotEmpty()) {
                        println("[selftest-images]      headers=" + headers.keys + " url=" + url.take(110))
                    }
                },
                onFailure = { e ->
                    println("[selftest-images] FAIL #" + index + " " + name + " " + (e.message ?: e.javaClass.simpleName) + " " + elapsed + "ms url=" + url.take(110))
                },
            )
        }
        println("[selftest-images] 可显示 " + ok + "/" + targets.size + " 张")
        if (ok == 0) 3 else 0
    }

    /**
     * 单源原始响应诊断：`AVBox --selftest-raw <源key> <LOAD|HOME|CATEGORY|SEARCH|DETAIL|PLAY> [tid]`。
     *
     * 打印**未解析的原文**（经 SourceRedactor 脱敏），用来判断「jar 源返回空列表」到底
     * 是站点没数据，还是解析/桩类出问题。
     */
    /**
     * 单集播放解析自检：`AVBox --selftest-play <源key> <剧集id|-> [flag] [--vod <vodId>] [--mpv]`。
     *
     * 走生产同一条 [DesktopSourceClient.play] 路径（含 play 接口 JSON 归一化、
     * 本地代理地址还原），打印最终交给播放器的地址与请求头，并探一次直链可达性。
     *
     * 传了 `--vod` 时先调 detail 再逐条线路试播，模拟 App 里「点开详情 → 点某一集」的
     * 真实顺序。这一步对 py 源是必需的：站点脚本把解码参数存在 spider 实例上，
     * 没有 detail 打底，play 只会返回 `parse=1` + 脚本内部加密 id。
     */
    fun runPlay(
        dataDir: File,
        key: String,
        episodeId: String,
        flag: String?,
        playInMpv: Boolean = false,
        vodId: String? = null,
    ): Int = runBlocking {
        val repo = DesktopConfigRepository(dataDir)
        DesktopPyBridge.apiBase = { repo.apiUrl }
        val client = DesktopSourceClient(
            globalJar = { repo.spiderJar },
            pySource = { DesktopPyBridge.get() },
            configUrl = { repo.apiUrl },
        )
        val sites = repo.load(useCache = true).getOrElse {
            println("[selftest-play] FAIL 配置加载: " + it.message)
            return@runBlocking 1
        }
        val site = sites.firstOrNull { it.key == key }
        if (site == null) {
            println("[selftest-play] FAIL 没有 key=" + key + " 的源")
            return@runBlocking 4
        }

        suspend fun tryPlay(ep: String, lineFlag: String?): Int = when (val outcome = client.play(site, ep, lineFlag)) {
            is DesktopSourceClient.Outcome.Err -> {
                println("[selftest-play] [" + (lineFlag ?: "-") + "] FAIL " + outcome.message)
                3
            }
            is DesktopSourceClient.Outcome.Ok -> {
                val result = outcome.value
                println("[selftest-play] [" + (lineFlag ?: "-") + "] url=" + result.url.take(300))
                println("[selftest-play] [" + (lineFlag ?: "-") + "] hls=" + result.isHls +
                    " needParse=" + result.needParse + " headers=" + result.headers.keys.joinToString(","))
                println("[selftest-play] danmaku=" + (result.danmaku ?: "-"))
                if (result.needParse) {
                    println("[selftest-play] WARN 仍需二级解析，桌面端播放会失败")
                    5
                } else {
                    val reachable = probePlayable(result.url, result.headers)
                    println("[selftest-play] [" + (lineFlag ?: "-") + "] 直链可达=" + reachable)
                    when {
                        !reachable -> 6
                        playInMpv -> {
                            println("[selftest-play] 交给 mpv 起播验证")
                            runMpv(dataDir, null, result.url, result.headers)
                        }
                        else -> 0
                    }
                }
            }
        }

        if (vodId == null) return@runBlocking tryPlay(episodeId, flag)

        val detail = client.detail(site, vodId)
        if (detail is DesktopSourceClient.Outcome.Err) {
            println("[selftest-play] FAIL detail: " + detail.message)
            return@runBlocking 7
        }
        val video = (detail as DesktopSourceClient.Outcome.Ok).value
        val lines = video?.urlBean?.infoList.orEmpty()
        println("[selftest-play] detail ok name=" + video?.name + " lines=" + lines.size +
            " -> " + lines.joinToString(",") { it.flag.orEmpty() })
        if (lines.isEmpty()) return@runBlocking 8
        val ordered = if (flag.isNullOrBlank()) lines else lines.filter { it.flag == flag }.ifEmpty { lines }
        var code = 3
        for (line in ordered.take(4)) {
            val ep = line.beanList?.firstOrNull()?.url
                ?: line.urls?.split("#")?.firstOrNull()?.substringAfter("$")
            if (ep.isNullOrBlank()) continue
            code = tryPlay(ep, line.flag)
            if (code == 0) break
        }
        code
    }

    /**
     * 弹幕链路自检：`AVBox --selftest-danmaku <源key> <vodId> [lineFlag]`。
     *
     * 走与播放页相同的顺序：detail → play → 解析弹幕。判据是有任意一条线路拿到
     * 弹幕条目（站点内联 `danmaku` 或自动搜索任一成功）。
     *
     * 站点内联弹幕地址普遍是 `http://127.0.0.1:<port>/proxy?do=appdanmu…`，
     * 手机端由 spider.jar 的 Proxy 处理；桌面端靠 [DesktopSourceClient.danmakuProxyBody]
     * 在进程内直调 jar。这里顺带把「走 HTTP 会怎样」也打出来，方便对照。
     */
    fun runDanmaku(dataDir: File, key: String, vodId: String, lineFlag: String? = null): Int = runBlocking {
        val repo = DesktopConfigRepository(dataDir)
        DesktopPyBridge.apiBase = { repo.apiUrl }
        val client = DesktopSourceClient(
            globalJar = { repo.spiderJar },
            pySource = { DesktopPyBridge.get() },
            configUrl = { repo.apiUrl },
        )
        val sites = repo.load(useCache = true).getOrElse {
            println("[selftest-danmaku] FAIL 配置加载: " + it.message)
            return@runBlocking 1
        }
        val site = sites.firstOrNull { it.key == key } ?: run {
            println("[selftest-danmaku] FAIL 没有 key=" + key + " 的源")
            return@runBlocking 4
        }
        val detail = client.detail(site, vodId)
        if (detail is DesktopSourceClient.Outcome.Err) {
            println("[selftest-danmaku] FAIL detail: " + detail.message)
            return@runBlocking 7
        }
        val video = (detail as DesktopSourceClient.Outcome.Ok).value
        val vodName = video?.name.orEmpty()
        val lines = video?.urlBean?.infoList.orEmpty()
        println("[selftest-danmaku] detail ok name=" + vodName + " lines=" + lines.size)
        val ordered = if (lineFlag.isNullOrBlank()) lines else lines.filter { it.flag == lineFlag }.ifEmpty { lines }

        for (line in ordered.take(4)) {
            val ep = line.beanList?.firstOrNull()?.url
                ?: line.urls?.split("#")?.firstOrNull()?.substringAfter("$")
            if (ep.isNullOrBlank()) continue
            val play = client.play(site, ep, line.flag)
            if (play is DesktopSourceClient.Outcome.Err) {
                println("[selftest-danmaku] [" + line.flag + "] play FAIL " + play.message)
                continue
            }
            val result = (play as DesktopSourceClient.Outcome.Ok).value
            val inline = result.danmaku
            println("[selftest-danmaku] [" + line.flag + "] inline=" + (inline?.take(120) ?: "-"))
            if (inline != null && inline.contains("do=")) {
                val httpBody = runCatching {
                    java.net.URL(inline).openConnection().let { c ->
                        c.connectTimeout = 5000
                        c.getInputStream().use { it.readBytes().toString(Charsets.UTF_8) }
                    }
                }.getOrElse { "HTTP异常: " + it.message }
                println("[selftest-danmaku] [" + line.flag + "] 直接 HTTP 取到的长度=" + httpBody.length)
                println("[selftest-danmaku] [" + line.flag + "] HTTP body=" +
                    httpBody.replace("\n", " ").replace("\r", "").take(200))
            }
            val items = DesktopDanmaku.resolve(
                inline = inline,
                title = vodName,
                episode = line.beanList?.firstOrNull()?.name.orEmpty(),
                headers = result.headers,
                jarProxy = { params -> client.danmakuProxyBody(params) },
            )
            println("[selftest-danmaku] [" + line.flag + "] items=" + items.size)
            if (items.isNotEmpty()) {
                println("[selftest-danmaku] 首条=" + items.first().timeMs + "ms " + items.first().text.take(40))
                println("[selftest-danmaku] exit=0")
                return@runBlocking 0
            }
        }
        // 内联全失败时单独验自动搜索（用干净剧名）
        val episodes = ordered.firstOrNull()?.beanList.orEmpty()
        val searched = DesktopDanmaku.resolve(
            inline = null,
            title = vodName,
            episode = episodes.firstOrNull()?.name.orEmpty(),
        )
        println("[selftest-danmaku] 自动搜索 items=" + searched.size)
        // 手动搜索链路：候选列表 → 选中后取弹幕
        val results = DesktopDanmaku.searchOnline(vodName, "")
        println("[selftest-danmaku] 手搜候选=" + results.size)
        var manual = 0
        if (results.isNotEmpty()) {
            val picked = results.first()
            manual = DesktopDanmaku.loadSearchResult(picked).size
            println("[selftest-danmaku] 手搜选中「" + picked.name + "」items=" + manual)
        }
        val ok = searched.isNotEmpty() || manual > 0
        println("[selftest-danmaku] exit=" + if (ok) 0 else 3)
        if (ok) 0 else 3
    }

    /**
     * 只验弹幕「按剧名搜索」这条链路：`AVBox --selftest-danmu-search "<剧名>" [集名]`。
     *
     * 用来验证关键词清洗与接口可用性，不需要配合站点（站点给的剧名常是
     * `剧名·[组名]08.mp4[2.33GB]` 这种文件名，直接拿去搜是空的）。
     */
    fun runDanmuSearch(rawTitle: String, rawEpisode: String? = null): Int = runBlocking {
        val cleanTitle = DesktopDanmaku.searchTitle(rawTitle)
        println("[selftest-danmu-search] 原始=" + rawTitle)
        println("[selftest-danmu-search] 清洗后=" + cleanTitle + " 集名=" + (rawEpisode ?: "-"))
        val items = DesktopDanmaku.resolve(
            inline = null,
            title = rawTitle,
            episode = rawEpisode.orEmpty(),
        )
        println("[selftest-danmu-search] 自动搜索 items=" + items.size)
        val results = DesktopDanmaku.searchOnline(rawTitle, rawEpisode.orEmpty())
        println("[selftest-danmu-search] 手搜候选=" + results.size)
        var manual = 0
        if (results.isNotEmpty()) {
            manual = DesktopDanmaku.loadSearchResult(results.first()).size
            println("[selftest-danmu-search] 手搜选中「" + results.first().name + "」items=" + manual)
        }
        println("[selftest-danmu-search] exit=" + if (items.isNotEmpty() || manual > 0) 0 else 3)
        if (items.isNotEmpty() || manual > 0) 0 else 3
    }

    /**
     * 5266 替代服务自检：`AVBox --selftest-5266 [剧名]`。
     *
     * jar 的「线路自带弹幕」靠 `pvideo` 在 5266 上出数据，而 pvideo 只有 Android/Linux
     * ELF、Windows 跑不了，所以桌面用 [DesktopDanmuServer] 顶上。这里直接 HTTP 打三个
     * 端点，验证 jar 拿到的格式对不对（不经过 jar 逻辑，只验服务本身）。
     */
    fun runDanmu5266(keyword: String = "疯狂动物城2"): Int = runBlocking {
        val started = com.github.avbox.desktop.danmaku.DesktopDanmuServer.ensure()
        println("[selftest-5266] ensure=" + started + " keyword=" + keyword)
        if (!started) {
            println("[selftest-5266] exit=2（5266 端口不可用，弹幕会走直接搜索兜底）")
            return@runBlocking 2
        }
        val name = java.net.URLEncoder.encode(keyword, "UTF-8")

        val auto = httpGet("http://127.0.0.1:5266/danmu/auto?name=" + name + "&episode=0&format=xml")
        val autoOk = auto.contains("<d ") && auto.contains("</d>") && auto.startsWith("<?xml")
        println("[selftest-5266] auto len=" + auto.length + " 合格=" + autoOk)
        println("[selftest-5266] auto head=" + auto.take(120).replace('\n', ' '))

        val search = httpGet("http://127.0.0.1:5266/danmu/search?keywords=" + name)
        val searchOk = search.trimStart().startsWith("{") && search.contains("vod_name")
        println("[selftest-5266] search len=" + search.length + " 合格=" + searchOk)
        println("[selftest-5266] search head=" + search.take(180).replace('\n', ' '))

        // jar 的 getDanmuFrom5266 对 episode 的用法：>0 时才按集过滤
        val autoEp = httpGet("http://127.0.0.1:5266/danmu/auto?name=" + name + "&episode=2&format=xml")
        val epOk = autoEp.startsWith("<?xml") && autoEp.contains("<d ")
        println("[selftest-5266] auto(episode=2) len=" + autoEp.length + " 合格=" + epOk)

        val code = if (autoOk && searchOk && epOk) 0 else 3
        println("[selftest-5266] exit=" + code)
        code
    }

    private fun httpGet(url: String): String = runCatching {
        val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 90000
        conn.requestMethod = "GET"
        conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
    }.getOrElse { "ERR:" + it.message }

    fun runRaw(dataDir: File, key: String, action: String, tid: String?, flag: String? = null): Int = runBlocking {        val repo = DesktopConfigRepository(dataDir)
        DesktopPyBridge.apiBase = { repo.apiUrl }
        val client = DesktopSourceClient(globalJar = { repo.spiderJar }, pySource = { DesktopPyBridge.get() }, configUrl = { repo.apiUrl })
        val sites = repo.load(useCache = true).getOrElse {
            println("[selftest-raw] FAIL 配置加载: " + it.message)
            return@runBlocking 1
        }
        val site = sites.firstOrNull { it.key == key } ?: run {
            println("[selftest-raw] FAIL 没有 key=" + key + " 的源")
            return@runBlocking 4
        }
        val act = runCatching { DesktopDebugAction.valueOf(action.uppercase()) }.getOrElse {
            println("[selftest-raw] FAIL 未知动作 " + action)
            return@runBlocking 5
        }
        // 位置参数按动作落到对应字段：分类/搜索吃 tid、详情吃 ids、播放吃 flag+id
        val arg = tid.orEmpty()
        val request = when (act) {
            DesktopDebugAction.CATEGORY -> DesktopDebugRequest(source = site, action = act, tid = arg)
            DesktopDebugAction.SEARCH -> DesktopDebugRequest(source = site, action = act, key = arg)
            DesktopDebugAction.DETAIL -> DesktopDebugRequest(source = site, action = act, ids = arg)
            DesktopDebugAction.PLAY -> DesktopDebugRequest(
                source = site,
                action = act,
                flag = flag.orEmpty(),
                id = arg,
            )
            else -> DesktopDebugRequest(source = site, action = act, tid = arg)
        }
        val result = DesktopSourceDebugger.execute(client, request)
        println("[selftest-raw] ok=" + result.ok + " engine=" + result.engine + " error=" + (result.error ?: "-"))
        result.steps.forEach { println("[selftest-raw]   " + it.name + " " + it.elapsedMs + "ms " + it.detail) }
        println("[selftest-raw] raw(" + (result.raw?.length ?: 0) + "):")
        println(result.raw ?: "-")
        if (result.ok) 0 else 3
    }

    /** 字节前缀判定（封面图自检用，图床常把 jpg 报成 octet-stream）。 */
    private fun ByteArray.startsWith(vararg prefix: Int): Boolean =
        size >= prefix.size && prefix.withIndex().all { (i, v) -> this[i].toInt() and 0xFF == v }

    /** 自动找一个真实可播的剧集：ffzy 首个分类 → 第 1 条 → 详情 → play 接口解析首集直链。 */
    private suspend fun firstPlayableUrl(
        dataDir: File,
    ): Triple<String, Map<String, String>, Boolean>? {
        val repo = DesktopConfigRepository(dataDir)
        val client = DesktopSourceClient(globalJar = { repo.spiderJar }, pySource = { com.github.avbox.desktop.data.DesktopPyBridge.get() }, configUrl = { repo.apiUrl })
        val sites = repo.load(useCache = true).getOrNull() ?: return null
        // 优先 ffzy（历史验证源），其余站点按序兜底——单个源被 CDN 地域封锁时自动换源
        val candidates = sites.filter { client.supports(it) }
            .sortedByDescending { it.key == "ffzy" }
        for (site in candidates) {
            val sorts = when (val s = client.sorts(site)) {
                is DesktopSourceClient.Outcome.Ok -> s.value
                is DesktopSourceClient.Outcome.Err -> continue
            } ?: continue
            val first = sorts.classes?.sortList?.firstOrNull() ?: continue
            val list = when (val l = client.category(site, first.id.orEmpty(), 1)) {
                is DesktopSourceClient.Outcome.Ok -> l.value?.movie?.videoList.orEmpty()
                is DesktopSourceClient.Outcome.Err -> continue
            }
            val video = list.firstOrNull() ?: continue
            val detail = when (val d = client.detail(site, video.id.orEmpty())) {
                is DesktopSourceClient.Outcome.Ok -> d.value
                is DesktopSourceClient.Outcome.Err -> continue
            } ?: continue
            for (line in detail.episodeLines()) {
                for (episode in line.second) {
                    val episodeUrl = episode.second.takeIf { it.isNotEmpty() } ?: continue
                    when (val resolved = client.play(site, episodeUrl, line.first)) {
                        is DesktopSourceClient.Outcome.Ok -> {
                            // 快速探测直链可达（部分 CDN 封机房 IP，先探再进 mpv，不通换源）
                            if (!probePlayable(resolved.value.url, resolved.value.headers)) {
                                println("[selftest-mpv] " + site.key + " 直链不可达（可能 CDN 地域封锁），换源")
                                continue
                            }
                            println("[selftest-mpv] resolved via play 接口（源=" + site.key + " flag=" + line.first + "）")
                            return Triple(resolved.value.url, resolved.value.headers, resolved.value.isHls)
                        }
                        is DesktopSourceClient.Outcome.Err ->
                            println("[selftest-mpv] " + site.key + " episode 解析失败: " + resolved.message)
                    }
                }
            }
        }
        return null
    }

    /** 无依赖直链探测：2xx 且 m3u8 内容里真的有 #EXTM3U（防错误页/限流页假 200）。 */
    /**
     * 托盘菜单渲染自检：`AVBox --selftest-tray [--out <png>]`。
     *
     * 专门用来盯「AWT 画中文变方块」这类只在特定 JRE 上出现的渲染问题：
     * 弹出与托盘同一条代码路径的菜单，Robot 截屏落盘，人眼一看就知道中文是否正常。
     */
    fun runTray(outFile: File): Int = runBlocking {
        if (java.awt.GraphicsEnvironment.isHeadless()) {
            println("[selftest-tray] FAIL 当前环境 headless，无法弹菜单")
            return@runBlocking 1
        }
        val screen = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment()
            .defaultScreenDevice.defaultConfiguration.bounds
        val at = java.awt.Point(screen.x + screen.width / 2 - 80, screen.y + screen.height / 3)
        com.github.avbox.desktop.DesktopTrayMenu.showAt(
            at,
            com.github.avbox.desktop.DesktopTrayMenu.items(
                "显示主窗口" to {},
                "" to {},
                "退出 AVBox" to {},
            ),
        )
        // showAt 走 invokeLater，窗口要等 AWT 线程建好才有尺寸
        var bounds: java.awt.Rectangle? = null
        for (round in 0 until 40) {
            kotlinx.coroutines.delay(100)
            bounds = com.github.avbox.desktop.DesktopTrayMenu.visibleBounds()
            if (bounds != null) break
        }
        if (bounds == null) {
            println("[selftest-tray] FAIL 菜单没弹出来")
            com.github.avbox.desktop.DesktopTrayMenu.hide()
            return@runBlocking 2
        }
        kotlinx.coroutines.delay(400)
        val pad = 24
        val shot = java.awt.Rectangle(bounds.x - pad, bounds.y - pad, bounds.width + pad * 2, bounds.height + pad * 2)
        outFile.parentFile?.mkdirs()
        val image = java.awt.Robot().createScreenCapture(shot)
        javax.imageio.ImageIO.write(image, "png", outFile)
        println("[selftest-tray] 菜单区域 " + bounds.width + "x" + bounds.height + " 截图=" + outFile.absolutePath)
        println("[selftest-tray] PASS（中文是否正常请看截图）")
        com.github.avbox.desktop.DesktopTrayMenu.hide()
        0
    }

    /**
     * 网盘登录链路自检：`AVBox --selftest-pan quark|uc|baidu`
     *
     * 走生产同一条链路：起带 DevTools 调试端口的浏览器 → CDP `Storage.getCookies` 读 Cookie。
     * 未登录时会打印「取到 N 条但无登录态」，用于确认管道通不通（不依赖人工登录）。
     */
    fun runPan(targetId: String, waitMs: Long = 20_000L): Int {
        val target = DesktopPanLogin.target(targetId)
        if (target == null) {
            println("[selftest-pan] 未知网盘 " + targetId + "，可选：" + DesktopPanLogin.targets.joinToString { it.id })
            return 2
        }
        println("[selftest-pan] " + target.name + " url=" + target.loginUrl)
        println("[selftest-pan] cookie 文件=" + DesktopPanLogin.cookieFile(target))
        val browser = DesktopPanCookieGrabber.findBrowser()
        if (browser == null) {
            println("[selftest-pan] FAIL：没找到 Edge / Chrome")
            return 3
        }
        println("[selftest-pan] 浏览器=" + browser.name + " " + browser.exe.path)
        val result = DesktopPanCookieGrabber.peek(target, headless = false, waitMs = waitMs)
        println("[selftest-pan] " + result.message)
        if (result.cookieCount > 0) {
            println("[selftest-pan] cookie 头=" + result.cookie.take(160))
            println("[selftest-pan] PASS（CDP 取 Cookie 可用）")
            return 0
        }
        println("[selftest-pan] FAIL：没取到 Cookie")
        return 1
    }

    /**
     * 网盘直链分段代理吞吐自检：
     * `AVBox --selftest-pan-stream <直链> [--threads n] [--secs n] [--cookie <文件>] [--baseline]`
     *
     * 对比两种取流方式：直链开放式 Range（mpv 默认行为，夸克 CDN 会限速到 ~100KB/s）
     * 与本地分段代理（有界 Range + 多路并发）。`--cookie` 可以给 `quark_cookie.txt` 这种
     * `{"cookie":"…"}` 文件，直链几乎都要带 Cookie 才不是 412。
     */
    fun runPanStream(
        url: String,
        threads: Int,
        seconds: Int,
        cookieFile: File?,
        baseline: Boolean,
    ): Int {
        val cookie = cookieFile?.takeIf { it.isFile }?.let { readCookieValue(it) }.orEmpty()
        val headers = if (cookie.isEmpty()) emptyMap() else mapOf("Cookie" to cookie)
        println("[selftest-pan-stream] url=" + url.take(120))
        println("[selftest-pan-stream] threads=" + threads + " seconds=" + seconds +
            " cookie=" + cookie.length + "B")

        val dir = java.nio.file.Files.createTempDirectory("avbox-panstream").toFile()
        val server = com.github.avbox.desktop.DesktopCacheServer(dir, preferredPort = 0, fileRoot = File(dir, "file"))
        server.start()
        DesktopPanStream.attach(server)
        try {
            val local = DesktopPanStream.wrap(url, headers, threads, "selftest")
            if (local == null) {
                println("[selftest-pan-stream] FAIL：本地代理没有登记成功")
                return 1
            }
            println("[selftest-pan-stream] local=" + local)
            val localBytes = measure(local, emptyMap(), seconds, "bytes=0-")
            val localMbps = localBytes / 1024.0 / 1024.0 / seconds
            println("[selftest-pan-stream] local   bytes=" + localBytes +
                " MBps=" + String.format("%.2f", localMbps))
            if (baseline) {
                val directBytes = measure(url, headers, seconds, "bytes=0-")
                val directMbps = directBytes / 1024.0 / 1024.0 / seconds
                println("[selftest-pan-stream] direct(bytes=0-) bytes=" + directBytes +
                    " MBps=" + String.format("%.2f", directMbps))
                if (directMbps > 0) {
                    println("[selftest-pan-stream] 倍数=" +
                        String.format("%.1fx", localMbps / directMbps))
                }
            }
            val pass = localMbps >= 1.0
            println("[selftest-pan-stream] " + if (pass) "PASS" else "FAIL：代理吞吐低于 1 MB/s")
            return if (pass) 0 else 1
        } finally {
            server.close()
            dir.deleteRecursively()
        }
    }

    /** 读 `{"cookie":"…"}` 里的 cookie；不是 JSON 就当纯文本。 */
    private fun readCookieValue(file: File): String {
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrDefault("").trim()
        if (!text.startsWith("{")) return text
        return runCatching {
            com.google.gson.JsonParser.parseString(text).asJsonObject.get("cookie")?.asString.orEmpty()
        }.getOrDefault("")
    }

    /** 按固定时长读一个地址，返回读到的字节数（超时即断开，模拟播放器边播边取）。 */
    private fun measure(url: String, headers: Map<String, String>, seconds: Int, range: String?): Long {
        val conn = runCatching { java.net.URI(url).toURL().openConnection() as java.net.HttpURLConnection }
            .getOrElse {
                println("[selftest-pan-stream] 打开失败: " + it.message)
                return 0
            }
        conn.connectTimeout = 15_000
        conn.readTimeout = 20_000
        if (range != null) conn.setRequestProperty("Range", range)
        headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
        val deadline = System.currentTimeMillis() + seconds * 1000L
        var total = 0L
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                println("[selftest-pan-stream] HTTP " + code + " " + url.take(80))
                return 0
            }
            conn.inputStream.use { input ->
                val buffer = ByteArray(256 * 1024)
                while (System.currentTimeMillis() < deadline) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                }
            }
        } catch (th: Throwable) {
            // 到时间直接断连接属于预期
        } finally {
            conn.disconnect()
        }
        return total
    }

    /** 在 JavaFX 线程执行并同步取结果（WebEngine 的 getter 有线程检查）。 */    private fun <T> fxCall(block: () -> T): T? {
        if (javafx.application.Platform.isFxApplicationThread()) return runCatching(block).getOrNull()
        val task = java.util.concurrent.FutureTask(block)
        javafx.application.Platform.runLater(task)
        return runCatching { task.get(3, java.util.concurrent.TimeUnit.SECONDS) }.getOrNull()
    }

    /**
     * `/proxy` 通用分发自检：`--selftest-proxy [do] [key=value…]`（默认 `do=ck`）。
     *
     * 先预热一份 jar（`ck` 本地服务也能兜底，但其余 `do` 必须真 jar 在场），再起 9978
     * 常驻服务，直接打 `/proxy?do=…` 看 jar 原生 `Proxy.proxy` 的分发结果。
     */
    fun runProxyProbe(dataDir: File, action: String, extra: Map<String, String>): Int = runBlocking {
        val repo = DesktopConfigRepository(dataDir)
        val client = DesktopSourceClient(globalJar = { repo.spiderJar }, configUrl = { repo.apiUrl })
        val sites = repo.load(useCache = true).getOrElse {
            println("[selftest-proxy] FAIL 配置加载: " + it.message)
            return@runBlocking 1
        }
        val jarLoader = com.github.avbox.desktop.jarhost.DesktopJarHost.shared { repo.apiUrl }
        val warm = sites.firstOrNull { client.supports(it) }
        if (warm != null) {
            runCatching { jarLoader.getSpider(warm, repo.spiderJar) }
                .onFailure { println("[selftest-proxy] 预热 jar 失败（继续）: " + (it.message ?: it.javaClass.simpleName)) }
        }
        com.github.avbox.desktop.DesktopLocalServer.ensure(
            cacheRoot = File(dataDir, "py/cache"),
            fileRoot = com.github.avbox.desktop.DesktopLocalServer.defaultFileRoot(dataDir),
        )
        val port = com.github.avbox.desktop.DesktopLocalServer.current()?.port ?: 0
        if (port <= 0) {
            println("[selftest-proxy] FAIL 本地服务未启动")
            return@runBlocking 3
        }
        val query = StringBuilder("http://127.0.0.1:").append(port).append("/proxy?do=").append(action)
        extra.forEach { (k, v) ->
            query.append('&').append(k).append('=').append(java.net.URLEncoder.encode(v, "UTF-8"))
        }
        val url = query.toString()
        println("[selftest-proxy] GET " + url)
        println("[selftest-proxy] jar Proxy.getUrl()=" + (com.github.avbox.desktop.jarhost.DesktopJarHost.proxyUrl() ?: "null"))
        runCatching {
            val media = java.net.URI("http://127.0.0.1:$port/media").toURL().openConnection() as java.net.HttpURLConnection
            media.connectTimeout = 5000
            media.readTimeout = 5000
            val code = media.responseCode
            val body = media.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            media.disconnect()
            println("[selftest-proxy] /media status=" + code + " body=" + body.take(200))
        }.onFailure { println("[selftest-proxy] /media FAIL " + it.message) }
        return@runBlocking try {
            val conn = java.net.URI(url).toURL().openConnection() as java.net.HttpURLConnection
            conn.connectTimeout = 10_000
            conn.readTimeout = 60_000
            conn.instanceFollowRedirects = false
            val code = conn.responseCode
            val mime = conn.contentType ?: "-"
            val length = conn.getHeaderField("Content-Length") ?: "chunked"
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.use { it.readNBytes(4096) }?.toString(Charsets.UTF_8).orEmpty()
            conn.disconnect()
            println("[selftest-proxy] status=" + code + " mime=" + mime + " len=" + length)
            println("[selftest-proxy] body=" + body.replace("\n", " ").replace("\r", "").take(300))
            if (code in 200..299 && body.isNotEmpty()) 0 else 5
        } catch (th: Throwable) {
            println("[selftest-proxy] FAIL " + (th.message ?: th.javaClass.simpleName))
            5
        }
    }

    /**
     * 局域网网络日志自检：`AVBox --selftest-netlog [--port N]`。
     *
     * 链路：共享 OkHttpClient 的请求被 NetLogInterceptor 记下 → `/netlog/json` 能增量取到 →
     * `/netlog` 返回 HTML 页面；顺带校验敏感查询参数打码与面板开关。
     */
    fun runNetLog(port: Int = DesktopNetLogServer.DEFAULT_PORT): Int {
        var failures = 0
        fun check(name: String, ok: Boolean, detail: String = "") {
            println("[selftest-netlog] " + (if (ok) "OK " else "FAIL ") + name + (if (detail.isEmpty()) "" else " · " + detail))
            if (!ok) failures++
        }

        val panel = DesktopNetLogServer.start(port)
        check("面板启动", panel != null, panel.orEmpty())
        if (panel == null) return 1

        val base = "http://127.0.0.1:" + DesktopNetLogServer.port
        NetLog.clear()
        NetLog.enabled = true

        val html = runCatching { readText(base + "/netlog") }.getOrNull().orEmpty()
        check("页面 HTML", html.contains("<!doctype html>") && html.contains("网络日志"), "bytes=" + html.length)
        check("页面含分类与开关", html.contains("站源") && html.contains("关闭记录"), "")

        // 这一步必须走共享 OkHttpClient，才能验证拦截器确实挂上了；顺带验证站点 tag
        val shared = HttpClients.defaultClient
        val tagged = Request.Builder()
            .url(base + "/netlog/json?since=0")
            .header("X-Selftest", "netlog")
            .tag(NetLog.SiteTag::class.java, NetLog.SiteTag("selftest", "自检源"))
            .build()
        val body = runCatching {
            shared?.newCall(tagged)?.execute()?.use { it.body.string() }
        }.getOrNull().orEmpty()
        check("共享客户端请求", body.contains("\"items\""), "bytes=" + body.length)
        check("请求已入库", NetLog.size() >= 1, "size=" + NetLog.size())

        // 站点事件行：面板要能看出「哪个站点、做了什么」
        NetLog.withSite("selftest", "自检源") {
            NetLog.event(NetLog.TAG_SOURCE, "自检事件", NetLog.LEVEL_INFO)
        }

        val after = runCatching { readText(base + "/netlog/json?since=0") }.getOrNull().orEmpty()
        check("JSON 含新条目", after.contains("/netlog/json"), after.take(120))
        check("JSON 含站点归属", after.contains("\"site\":\"selftest\"") && after.contains("自检源"))
        check("JSON 含事件行", after.contains("\"kind\":\"event\"") && after.contains("自检事件"))
        check("JSON 含分类字段", after.contains("\"tag\":\"source\"") && after.contains("\"level\":"))
        check("JSON 含响应类型", after.contains("\"mime\":"))
        check("JSON 含请求头", after.contains("\"reqHeaders\":\"X-Selftest"))
        check("JSON 含响应预览", after.contains("\"preview\":\"{"))

        // 开关：关闭后新请求不再入库，页面 JSON 同步反映状态
        runCatching { readText(base + "/netlog/disable") }
        val sizeBefore = NetLog.size()
        runCatching { shared?.newCall(Request.Builder().url(base + "/netlog/json?since=0").build())?.execute()?.close() }
        check("关闭后不采集", NetLog.size() == sizeBefore, "size=" + NetLog.size() + " before=" + sizeBefore)
        check("JSON 反映已关闭", runCatching { readText(base + "/netlog/json?since=0") }.getOrNull()
            .orEmpty().contains("\"enabled\":false"))
        runCatching { readText(base + "/netlog/enable") }
        check("开关可恢复", NetLog.enabled)

        // 总开关（日志记录）关闭时，整块 /netlog 路由都不该还能访问
        com.github.avbox.osc.util.AppLog.setLogEnabled(false)
        val blocked = runCatching { httpStatus(base + "/netlog") }.getOrDefault(-1)
        check("总开关关闭后路由 404", blocked == 404, "code=" + blocked)
        com.github.avbox.osc.util.AppLog.setLogEnabled(true)
        val reopened = runCatching { httpStatus(base + "/netlog") }.getOrDefault(-1)
        check("总开关恢复后可访问", reopened == 200, "code=" + reopened)

        val masked = NetLog.sanitize("https://example.com/api/list?token=secret123&id=42")
        check("敏感参数打码", !masked.contains("secret123") && masked.contains("id=42"), masked)

        DesktopNetLogServer.stop()
        check("面板已关闭", !DesktopNetLogServer.running())
        println("[selftest-netlog] failures=" + failures)
        return if (failures == 0) 0 else 1
    }

    private fun httpStatus(url: String): Int {
        val conn = java.net.URI(url).toURL().openConnection() as java.net.HttpURLConnection
        conn.connectTimeout = 5_000
        conn.readTimeout = 5_000
        return try {
            conn.responseCode
        } finally {
            conn.disconnect()
        }
    }

    private fun readText(url: String): String {
        val conn = java.net.URI(url).toURL().openConnection() as java.net.HttpURLConnection
        conn.connectTimeout = 5_000
        conn.readTimeout = 5_000
        return try {
            conn.inputStream.use { it.readBytes() }.toString(Charsets.UTF_8)
        } finally {
            conn.disconnect()
        }
    }

    private fun probePlayable(url: String, headers: Map<String, String>): Boolean {
        return try {
            val conn = java.net.URI(url).toURL().openConnection() as java.net.HttpURLConnection
            conn.connectTimeout = 10_000
            conn.readTimeout = 10_000
            conn.instanceFollowRedirects = true
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            val code = conn.responseCode
            var contentOk = true
            if (code in 200..299) {
                val head = conn.inputStream.use { it.readNBytes(512) }.toString(Charsets.UTF_8)
                // m3u8 必须看到 playlist 头；直连 mp4/其他格式只要求有字节
                contentOk = if (url.contains(".m3u8", ignoreCase = true)) {
                    head.contains("#EXTM3U")
                } else {
                    head.isNotEmpty()
                }
            }
            conn.disconnect()
            println("[selftest-mpv] probe " + code + (if (contentOk) "" else "（内容异常，视为不可达）"))
            code in 200..299 && contentOk
        } catch (t: Throwable) {
            println("[selftest-mpv] probe failed: " + t.message)
            false
        }
    }
}
