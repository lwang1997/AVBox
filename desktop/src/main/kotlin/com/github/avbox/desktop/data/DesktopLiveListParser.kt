package com.github.avbox.desktop.data

import com.github.avbox.osc.bean.LiveChannelGroup
import com.github.avbox.osc.bean.LiveChannelItem
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.util.ArrayList
import java.util.LinkedHashMap

/**
 * 远程直播列表解析（对齐手机端 `TxtSubscribe` 的 m3u / txt 口径，另支持配置 JSON）。
 *
 * - m3u：`#EXTM3U x-tvg-url="…"` + `#EXTINF:-1 tvg-id/tvg-name/group-title/…,频道名` + 地址行；
 * - txt：`分组名,#genre#` 分段，随后 `频道名,地址1#地址2`；
 * - json：完整配置（含 `lives`）、`lives` 数组或 `{channels:[…]}`。
 *
 * 同分组同名频道合并线路；分组名支持 `名称_密码`。
 */
object DesktopLiveListParser {

    data class Parsed(val groups: List<LiveChannelGroup>, val defaultEpg: String)

    fun parse(text: String?): Parsed {
        val raw = text?.trim()?.trimStart('\uFEFF')?.takeIf { it.isNotEmpty() }
            ?: return Parsed(emptyList(), "")
        if (raw.startsWith("{") || raw.startsWith("[")) {
            parseJson(raw)?.let { return it }
        }
        return if (raw.contains("#EXTM3U", true) || raw.contains("#EXTINF", true)) {
            parseM3u(raw)
        } else {
            parseTxt(raw)
        }
    }

    // ------------------------------------------------------------------

    private fun parseJson(raw: String): Parsed? {
        val element = runCatching { JsonParser.parseString(raw) }.getOrNull() ?: return null
        if (element.isJsonArray) return Parsed(DesktopLiveParser.parseArray(element.asJsonArray), "")
        if (!element.isJsonObject) return null
        val obj = element.asJsonObject
        val result = DesktopLiveParser.parse(obj)
        if (result.groups.isNotEmpty() || result.defaultEpg.isNotEmpty()) {
            return Parsed(result.groups, result.defaultEpg)
        }
        val channels = obj.get("channels")?.takeIf { it.isJsonArray }?.asJsonArray ?: return null
        val single = JsonArray().apply {
            add(JsonObject().apply {
                addProperty("group", "直播")
                add("channels", channels)
            })
        }
        return Parsed(DesktopLiveParser.parseArray(single), "")
    }

    private fun parseM3u(text: String): Parsed {
        val groups = LinkedHashMap<String, LiveChannelGroup>()
        var defaultEpg = ""
        var pending: Entry? = null
        for (line in text.lineSequence()) {
            val item = line.trim()
            if (item.isEmpty()) continue
            when {
                item.startsWith("#EXTM3U", true) -> {
                    defaultEpg = attr(item, "x-tvg-url").ifEmpty { attr(item, "url-tvg") }
                }

                item.startsWith("#EXTINF", true) -> pending = parseExtInf(item)

                item.startsWith("#") -> Unit // #EXTVLCOPT 等附加指令暂不解析

                else -> {
                    val entry = pending
                    pending = null
                    if (entry != null && !entry.name.isNullOrBlank()) {
                        addChannel(groups, entry.group, entry, listOf(item))
                    }
                }
            }
        }
        return Parsed(finish(groups), defaultEpg)
    }

    private fun parseTxt(text: String): Parsed {
        val groups = LinkedHashMap<String, LiveChannelGroup>()
        var currentGroup = "直播"
        for (line in text.lineSequence()) {
            val item = line.trim().trimStart('\uFEFF')
            if (item.isEmpty() || item.startsWith("#")) continue
            if (item.endsWith("#genre#", ignoreCase = true)) {
                // `分组名,#genre#`：去掉标记与分隔逗号
                currentGroup = item.dropLast("#genre#".length).trim().trimEnd(',').trim()
                    .ifEmpty { "直播" }
                continue
            }
            val index = item.indexOf(',')
            if (index <= 0) continue
            val name = item.substring(0, index).trim()
            if (name.isEmpty()) continue
            val urls = item.substring(index + 1)
                .split('#')
                .map { it.trim() }
                .filter { it.contains("://") }
            if (urls.isEmpty()) continue
            addChannel(groups, currentGroup, Entry(name), urls)
        }
        return Parsed(finish(groups), "")
    }

    private class Entry(
        val name: String,
        val logo: String = "",
        val epg: String = "",
        val tvgId: String = "",
        val tvgName: String = "",
        val group: String = "直播",
    )

    private fun parseExtInf(line: String): Entry {
        val comma = line.lastIndexOf(',')
        val name = if (comma >= 0) line.substring(comma + 1).trim() else ""
        return Entry(
            name = name,
            logo = attr(line, "tvg-logo"),
            epg = attr(line, "tvg-url"),
            tvgId = attr(line, "tvg-id"),
            tvgName = attr(line, "tvg-name"),
            group = attr(line, "group-title").ifEmpty { "直播" },
        )
    }

    private fun attr(line: String, key: String): String =
        ATTRIBUTE.findAll(line)
            .firstOrNull { it.groupValues[1].equals(key, true) }
            ?.groupValues?.getOrNull(2)
            ?.trim()
            .orEmpty()

    private fun addChannel(
        groups: LinkedHashMap<String, LiveChannelGroup>,
        groupName: String,
        entry: Entry,
        urls: List<String>,
    ) {
        val group = groups.getOrPut(groupName) {
            LiveChannelGroup().apply {
                this.groupName = groupName
                liveChannels = ArrayList()
            }
        }
        val channels = group.liveChannels ?: ArrayList<LiveChannelItem>().also { group.liveChannels = it }
        val existing = channels.firstOrNull { it.channelName == entry.name }
        if (existing != null) {
            val merged = ArrayList(existing.channelUrls.orEmpty())
            urls.forEach { if (!merged.contains(it)) merged.add(it) }
            existing.channelUrls = merged
            return
        }
        channels.add(
            LiveChannelItem().apply {
                channelName = entry.name
                channelLogo = entry.logo
                channelEpg = entry.epg
                channelTvgId = entry.tvgId
                channelTvgName = entry.tvgName
                channelUrls = ArrayList(urls)
            },
        )
    }

    /** 展开 `名称_密码` 分组名，并按分组序号/频道序号编号。 */
    private fun finish(groups: LinkedHashMap<String, LiveChannelGroup>): List<LiveChannelGroup> {
        val out = ArrayList<LiveChannelGroup>()
        var groupIndex = 0
        for (group in groups.values) {
            val parts = group.groupName.orEmpty().split("_", limit = 2)
            group.groupName = parts[0]
            group.groupPassword = parts.getOrElse(1) { "" }
            group.groupIndex = groupIndex++
            group.liveChannels.orEmpty().forEachIndexed { index, channel ->
                channel.channelIndex = index
                channel.channelNum = index + 1
            }
            out.add(group)
        }
        return out
    }

    private val ATTRIBUTE = Regex("([\\w-]+)=\"([^\"]*)\"")
}
