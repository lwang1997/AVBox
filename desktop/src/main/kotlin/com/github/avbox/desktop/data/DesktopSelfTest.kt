package com.github.avbox.desktop.data

import com.github.avbox.desktop.page.episodeLines
import com.github.avbox.desktop.player.MpvKernelPlayer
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
        val client = DesktopSourceClient()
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
            System.setProperty("jna.library.path", dll.parentFile.absolutePath)
            println("[selftest-mpv] dll=" + dll.absolutePath)
        } else {
            println("[selftest-mpv] dll 未在候选目录，尝试系统 PATH")
        }
        if (com.github.avbox.desktop.player.CLibMpv.Holder.lib == null) {
            println("[selftest-mpv] FAIL libmpv 加载失败")
            return@runBlocking 1
        }
        println("[selftest-mpv] libmpv 加载成功")

        val target = url ?: firstPlayableUrl(dataDir) ?: run {
            println("[selftest-mpv] FAIL 取不到可播放地址")
            return@runBlocking 2
        }
        println("[selftest-mpv] play url=" + target)

        val player = MpvKernelPlayer()
        player.extraOptions = mapOf("vo" to "null", "ao" to "null")
        val prepared = java.util.concurrent.CountDownLatch(1)
        var err: String? = null
        player.playerEventListener = object : com.github.avbox.osc.player.core.KernelPlayerBase.Listener {
            override fun onError() {
                err = "onError"
            }

            override fun onCompletion() {
                println("[selftest-mpv] onCompletion")
            }

            override fun onInfo(what: Int, extra: Int) {}

            override fun onPrepared() {
                println("[selftest-mpv] onPrepared")
                prepared.countDown()
            }

            override fun onVideoSizeChanged(width: Int, height: Int) {
                println("[selftest-mpv] onVideoSizeChanged " + width + "x" + height)
            }
        }
        player.initPlayer()
        player.setDataSource(target, null)
        player.prepareAsync()
        player.start()

        if (!prepared.await(45, java.util.concurrent.TimeUnit.SECONDS)) {
            println("[selftest-mpv] FAIL 45s 未 PREPARED err=" + err)
            player.release()
            return@runBlocking 3
        }

        var t0 = 0L
        for (i in 0 until 30) {
            t0 = player.currentPosition
            if (t0 > 0) break
            kotlinx.coroutines.delay(1000)
        }
        val dur = player.duration
        println("[selftest-mpv] duration=" + dur + " ms，playback-time=" + t0 + " ms")
        if (dur <= 0L || t0 <= 0L) {
            println("[selftest-mpv] FAIL duration/playback-time 无效")
            player.release()
            return@runBlocking 4
        }

        kotlinx.coroutines.delay(1500)
        val t1 = player.currentPosition
        println("[selftest-mpv] 1.5s 后 playback-time=" + t1 + " ms")
        if (t1 <= t0) {
            println("[selftest-mpv] FAIL playback-time 未前进")
            player.release()
            return@runBlocking 5
        }

        // 暂停/恢复走的是事件循环的 property-change 路径
        player.pause()
        kotlinx.coroutines.delay(800)
        val paused = !player.isPlaying
        player.start()
        kotlinx.coroutines.delay(800)
        val resumed = player.isPlaying
        println("[selftest-mpv] pause=" + paused + " resume=" + resumed)

        player.seekTo(dur / 2)
        kotlinx.coroutines.delay(800)
        println("[selftest-mpv] seek 到中点后 playback-time=" + player.currentPosition + " ms")

        player.release()
        if (!paused || !resumed) {
            println("[selftest-mpv] FAIL 暂停/恢复状态机异常")
            return@runBlocking 6
        }
        println("[selftest-mpv] PASS")
        0
    }

    /** 自动找一个真实可播的剧集地址：ffzy 首个分类 → 第 1 条 → 详情 → 首集。 */
    private suspend fun firstPlayableUrl(dataDir: File): String? {
        val repo = DesktopConfigRepository(dataDir)
        val client = DesktopSourceClient()
        val sites = repo.load(useCache = true).getOrNull() ?: return null
        val site = sites.firstOrNull { it.key == "ffzy" && client.supports(it) }
            ?: sites.firstOrNull { client.supports(it) } ?: return null
        val sorts = when (val s = client.sorts(site)) {
            is DesktopSourceClient.Outcome.Ok -> s.value ?: return null
            is DesktopSourceClient.Outcome.Err -> return null
        }
        val first = sorts.classes?.sortList?.firstOrNull() ?: return null
        val list = when (val l = client.category(site, first.id.orEmpty(), 1)) {
            is DesktopSourceClient.Outcome.Ok -> l.value?.movie?.videoList.orEmpty()
            is DesktopSourceClient.Outcome.Err -> return null
        }
        val video = list.firstOrNull() ?: return null
        val detail = when (val d = client.detail(site, video.id.orEmpty())) {
            is DesktopSourceClient.Outcome.Ok -> d.value ?: return null
            is DesktopSourceClient.Outcome.Err -> return null
        }
        return detail.episodeLines().firstOrNull()?.second?.firstOrNull()?.second?.takeIf { it.isNotEmpty() }
    }
}
