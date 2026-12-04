package com.github.avbox.desktop.data

import com.github.avbox.desktop.page.episodeLines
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
}
