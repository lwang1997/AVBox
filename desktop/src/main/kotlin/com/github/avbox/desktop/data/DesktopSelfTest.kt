package com.github.avbox.desktop.data

import androidx.compose.ui.graphics.asSkiaBitmap
import com.github.avbox.desktop.page.episodeLines
import com.github.avbox.desktop.player.DesktopMpvPlayer
import com.github.avbox.osc.bean.SourceBean
import kotlinx.coroutines.runBlocking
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
        val client = DesktopSourceClient(globalJar = { repo.spiderJar })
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
    fun runMpv(dataDir: File, mpvDir: String?, url: String?): Int = runBlocking {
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

        val target: Triple<String, Map<String, String>, Boolean> = url?.let { Triple(it, emptyMap(), false) }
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

        val target: Triple<String, Map<String, String>, Boolean> = url?.let { Triple(it, emptyMap(), false) }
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
        val client = DesktopSourceClient(globalJar = { repo.spiderJar })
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

    /** 自动找一个真实可播的剧集：ffzy 首个分类 → 第 1 条 → 详情 → play 接口解析首集直链。 */
    private suspend fun firstPlayableUrl(
        dataDir: File,
    ): Triple<String, Map<String, String>, Boolean>? {
        val repo = DesktopConfigRepository(dataDir)
        val client = DesktopSourceClient(globalJar = { repo.spiderJar })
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
