package com.github.avbox.desktop.data

import com.github.avbox.osc.api.ConfigParser
import com.github.avbox.osc.bean.LiveChannelGroup
import com.github.avbox.osc.bean.LiveChannelItem
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.DefaultConfig
import com.github.avbox.osc.util.HeaderGuard
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.util.ArrayList
import java.util.HashMap

/**
 * 桌面端直播频道解析：与手机端 `ApiConfig.loadLives` 保持同一份数据契约
 * （`lives[].group` / `channels[]` / `urls[]` + logo/epg/ua/referer/header 等）。
 *
 * 只依赖 `:core` 的纯 JVM 工具，不涉及 Spider / Android 专有逻辑；
 * 同分组内同名频道按手机端规则合并线路。
 */
object DesktopLiveParser {

    /**
     * `lives` 解析结果：分组频道 + 全局默认 EPG 地址（对象形式的 `lives.epg`），
     * 以及远程直播列表地址（`lives.url` 或直接 `"lives": "http://…/live.txt"`）。
     */
    data class Result(
        val groups: List<LiveChannelGroup>,
        val defaultEpg: String,
        val url: String = "",
    )

    fun parse(root: JsonObject?): Result {
        val lives = root?.get("lives") ?: return Result(emptyList(), "")
        if (lives.isJsonPrimitive) {
            // "lives": "http://…/live.txt"（m3u/txt 列表）
            return Result(emptyList(), "", lives.asString.trim())
        }
        if (lives.isJsonArray) return Result(parseArray(lives.asJsonArray), "")
        if (!lives.isJsonObject) return Result(emptyList(), "")
        val obj = lives.asJsonObject
        val defaultEpg = DefaultConfig.safeJsonString(obj, "epg", "").trim()
        val url = DefaultConfig.safeJsonString(obj, "url", "").trim()
        val groupsArray = obj.get("groups")?.takeIf { it.isJsonArray }?.asJsonArray
        val channelsArray = obj.get("channels")?.takeIf { it.isJsonArray }?.asJsonArray
        val groups = when {
            groupsArray != null -> parseArray(groupsArray)
            // 只有 channels：视为单个「直播」分组
            channelsArray != null -> {
                val single = com.google.gson.JsonArray().apply {
                    add(com.google.gson.JsonObject().apply {
                        addProperty("group", "直播")
                        add("channels", channelsArray)
                    })
                }
                parseArray(single)
            }
            else -> emptyList()
        }
        return Result(groups, defaultEpg, url)
    }

    fun parseArray(livesArray: JsonArray): List<LiveChannelGroup> {
        val groups = ArrayList<LiveChannelGroup>()
        var groupIndex = 0
        var channelNum = 0
        for (groupElement in livesArray) {
            if (!groupElement.isJsonObject) continue
            val groupJson = groupElement.asJsonObject
            val group = LiveChannelGroup().apply {
                this.groupIndex = groupIndex++
                liveChannels = ArrayList()
            }
            val rawName = DefaultConfig.safeJsonString(groupJson, "group", "").trim()
            // 分组名 `名称_密码`：密码非空时进入该组需要输入
            val parts = rawName.split("_", limit = 2)
            group.groupName = parts[0]
            group.groupPassword = parts.getOrElse(1) { "" }

            val channelsJson = groupJson.get("channels")
            if (channelsJson == null || !channelsJson.isJsonArray) {
                groups.add(group)
                continue
            }
            var channelIndex = 0
            for (channelElement in channelsJson.asJsonArray) {
                if (!channelElement.isJsonObject) continue
                val obj = channelElement.asJsonObject
                val urls = DefaultConfig.safeJsonStringList(obj, "urls")
                if (urls.isEmpty()) {
                    AppLog.i("echo-desktop live skip channel without url")
                    continue
                }
                val item = LiveChannelItem().apply {
                    channelLogo = DefaultConfig.safeJsonString(obj, "logo", "")
                    channelEpg = DefaultConfig.safeJsonString(obj, "epg", "")
                    channelUa = DefaultConfig.safeJsonString(obj, "ua", "")
                    channelClick = DefaultConfig.safeJsonString(obj, "click", "")
                    channelFormat = DefaultConfig.safeJsonString(obj, "format", "")
                    channelOrigin = DefaultConfig.safeJsonString(obj, "origin", "")
                    channelReferer = DefaultConfig.safeJsonString(obj, "referer", "")
                    channelTvgId = DefaultConfig.safeJsonString(obj, "tvg-id", "")
                    channelTvgName = DefaultConfig.safeJsonString(obj, "tvg-name", "")
                }
                if (obj.has("parse")) {
                    runCatching { item.channelParse = obj.get("parse").asInt }
                }
                ConfigParser.parseLiveCatchup(obj)?.let { item.channelCatchup = it }
                if (obj.has("header") && obj.get("header").isJsonObject) {
                    val header = HashMap<String, String>()
                    for ((key, value) in obj.getAsJsonObject("header").entrySet()) {
                        if (value == null || !value.isJsonPrimitive) continue
                        val raw = value.asString
                        // 与手机端一致：过滤不允许发给第三方的头
                        if (!HeaderGuard.isSendable(key, raw)) continue
                        header[key] = raw
                    }
                    item.channelHeader = header
                }
                val sourceNames = ArrayList<String>()
                val sourceUrls = ArrayList<String>()
                urls.forEachIndexed { index, url ->
                    // `地址$线路名`：$ 后是展示名，没有就用「线路N」
                    val split = url.split("$", limit = 2)
                    sourceUrls.add(split[0])
                    sourceNames.add(split.getOrElse(1) { "线路" + (index + 1) })
                }
                val name = ConfigParser.parseLiveChannelName(obj, sourceUrls)
                if (name.isEmpty()) {
                    AppLog.i("echo-desktop live skip channel without name/url")
                    continue
                }
                item.channelName = name
                item.channelSourceNames = sourceNames
                item.channelUrls = sourceUrls
                if (merge(group.liveChannels ?: ArrayList<LiveChannelItem>().also { group.liveChannels = it }, item)) {
                    item.channelIndex = channelIndex++
                    item.channelNum = ++channelNum
                }
            }
            groups.add(group)
        }
        return groups
    }

    /** 同名频道合并线路；返回 true 表示这是新频道。 */
    private fun merge(items: MutableList<LiveChannelItem>, newItem: LiveChannelItem): Boolean {
        val old = items.firstOrNull {
            it.channelName != null && it.channelName == newItem.channelName
        }
        if (old == null) {
            items.add(newItem)
            return true
        }
        val oldUrls = old.channelUrls ?: ArrayList<String>().also { old.channelUrls = it }
        val oldNames = old.channelSourceNames ?: ArrayList<String>().also { old.channelSourceNames = it }
        while (oldNames.size < oldUrls.size) {
            oldNames.add("线路" + (oldNames.size + 1))
        }
        newItem.channelUrls?.forEachIndexed { index, url ->
            if (oldUrls.contains(url)) return@forEachIndexed
            oldUrls.add(url)
            oldNames.add(newItem.channelSourceNames?.getOrNull(index) ?: ("线路" + (oldNames.size + 1)))
        }
        old.channelUrls = oldUrls
        old.channelSourceNames = oldNames
        return false
    }
}
