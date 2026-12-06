package com.github.avbox.desktop.page

import com.github.avbox.desktop.data.DesktopSourceClient
import com.github.avbox.osc.bean.SourceBean
import java.util.concurrent.ConcurrentHashMap

/**
 * 下一集直链预解析缓存。
 *
 * 桌面端没有双播放器预缓冲，能省掉的主要是「站点 play 接口」的往返延迟：
 * 播放接近结尾时提前解析下一集，切集时直接命中缓存，起播更快。
 * 直链通常带时效（数分钟），所以缓存只保留 2 分钟。
 */
internal object DesktopPreloadCache {

    private const val TTL_MS = 2 * 60 * 1000L

    private data class Entry(val result: DesktopSourceClient.PlayResult, val at: Long)

    private val entries = ConcurrentHashMap<String, Entry>()

    fun get(source: SourceBean, url: String, playFlag: String?): DesktopSourceClient.PlayResult? {
        val key = keyOf(source, url, playFlag)
        val entry = entries[key] ?: return null
        if (System.currentTimeMillis() - entry.at > TTL_MS) {
            entries.remove(key)
            return null
        }
        return entry.result
    }

    fun put(source: SourceBean, url: String, playFlag: String?, result: DesktopSourceClient.PlayResult) {
        entries[keyOf(source, url, playFlag)] = Entry(result, System.currentTimeMillis())
    }

    fun clear() = entries.clear()

    private fun keyOf(source: SourceBean, url: String, playFlag: String?): String =
        listOf(source.key.orEmpty(), playFlag.orEmpty(), url).joinToString("\u0001")
}
