package com.github.avbox.desktop.data

import com.github.avbox.osc.bean.LiveChannelItem
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.net.Http
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import java.net.URLEncoder
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/**
 * 桌面端直播 EPG / 回看：
 *  - 按频道 `epg` 地址拉当天节目单，兼容 XMLTV 与常见 JSON 结构；
 *  - 回看地址规则移植手机端 `LiveEpgParser`（source/replace 模板 + `/PLTV/` playseek 兜底）。
 */
object DesktopLiveEpg {

    data class Program(val title: String, val startMs: Long, val endMs: Long) {
        fun isLive(now: Long = System.currentTimeMillis()): Boolean = now in startMs until endMs
        fun isPast(now: Long = System.currentTimeMillis()): Boolean = now >= endMs
    }

    private val ZONE = ZoneId.of("Asia/Shanghai")
    private val DAY_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd")

    /** 与手机端 `LiveEpgController` 一致的兜底地址：频道与配置都没给 epg 时使用。 */
    private const val DEFAULT_EPG_ADDRESS = "http://epg.51zmt.top:8000/api/diyp/?ch={name}&date={date}"

    /**
     * 拉取节目单：地址优先级 `频道 epg → 配置 lives.epg → 内置默认地址`。
     * 模板/需 `ch=` 的地址会依次尝试频道名候选（名称、tvg-name、tvg-id、去清晰度后缀），
     * 第一个返回非空结果的候选即采用。
     */
    suspend fun load(
        item: LiveChannelItem,
        defaultEpg: String = "",
        date: LocalDate = LocalDate.now(),
    ): List<Program> =
        withContext(Dispatchers.IO) {
            val names = candidateNames(item)
            val primary = item.channelEpg.orEmpty().trim().ifBlank { defaultEpg.trim() }
            val fallback = defaultEpg.trim().ifBlank { DEFAULT_EPG_ADDRESS }
            val addresses = LinkedHashSet<String>()
            if (primary.isNotEmpty()) addresses.add(primary)
            addresses.add(fallback)
            for (address in addresses) {
                val programs = fetch(address, names, item, date)
                if (programs.isNotEmpty()) return@withContext programs.sortedBy { it.startMs }
            }
            emptyList()
        }

    private suspend fun fetch(
        address: String,
        names: List<String>,
        item: LiveChannelItem,
        date: LocalDate,
    ): List<Program> {
        // XMLTV 地址是整份节目单，不需要按频道名拼接，只请求一次；
        // 其余地址按候选名重试，限制前 5 个，避免服务不可达时串行等待过久
        val template = address.contains("{name}") || address.contains("{date}")
        val targets = if (template || !isXmlAddress(address)) {
            names.take(5)
        } else {
            listOf(names.firstOrNull().orEmpty())
        }
        for (name in targets) {
            val url = buildUrl(address, name, date)
            val result = runCatching { Http.get(url) }
            val body = result.getOrNull()
            if (body.isNullOrBlank()) {
                result.exceptionOrNull()?.let {
                    AppLog.e("echo-desktop epg request failed: " + (it.message ?: url))
                }
                continue
            }
            val text = body.trim()
            val programs = if (isXml(text)) parseXml(text, item, name, date) else parseJson(text, date)
            if (programs.isNotEmpty()) return programs
        }
        return emptyList()
    }

    /** 回看地址；不支持回看返回 null。 */
    fun catchupUrl(item: LiveChannelItem, program: Program, sourceIndex: Int = 0): String? {
        val url = item.channelUrls?.getOrNull(sourceIndex)?.substringBefore("$").orEmpty()
        if (url.isBlank()) return null
        val catchup = item.channelCatchup
        val source = catchup?.let { obj ->
            runCatching { if (obj.has("source") && obj.get("source").isJsonPrimitive) obj.get("source").asString else "" }
                .getOrNull().orEmpty()
        }.orEmpty()
        if (source.isNotEmpty()) {
            val formatted = formatTokens(source, program)
            val type = catchup?.let { obj ->
                runCatching { if (obj.has("type") && obj.get("type").isJsonPrimitive) obj.get("type").asString else "" }
                    .getOrNull()
            }.orEmpty()
            if (type.equals("default", ignoreCase = true)) return formatted
            val replace = catchup?.let { obj ->
                runCatching { if (obj.has("replace") && obj.get("replace").isJsonPrimitive) obj.get("replace").asString else "" }
                    .getOrNull().orEmpty()
            }.orEmpty()
            return append(url, replace, formatted)
        }
        if (!url.contains("/PLTV/")) return null
        val seek = "?playseek=" + format(startMs(program), "yyyyMMddHHmmss") +
            "-" + format(endMs(program), "yyyyMMddHHmmss")
        return append(url, "/PLTV/,/TVOD/", seek)
    }

    /** 当前地址是否具备回看能力（有 catchup 配置或 PLTV 地址）。 */
    fun canCatchup(item: LiveChannelItem, sourceIndex: Int = 0): Boolean {
        val catchup = item.channelCatchup
        val hasSource = catchup != null && runCatching {
            catchup.has("source") && catchup.get("source").isJsonPrimitive &&
                catchup.get("source").asString.isNotBlank()
        }.getOrDefault(false)
        if (hasSource) {
            val regex = runCatching {
                if (catchup!!.has("regex") && catchup.get("regex").isJsonPrimitive) {
                    catchup.get("regex").asString
                } else {
                    ""
                }
            }.getOrNull().orEmpty()
            if (regex.isBlank()) return true
            val url = item.channelUrls?.getOrNull(sourceIndex).orEmpty()
            return runCatching { url.contains(regex) || Regex(regex).containsMatchIn(url) }
                .getOrDefault(false)
        }
        return item.channelUrls?.getOrNull(sourceIndex)?.contains("/PLTV/") == true
    }

    // ------------------------------------------------------------------
    // 地址构造
    // ------------------------------------------------------------------

    private fun buildUrl(address: String, channelName: String, date: LocalDate): String {
        val day = date.format(DAY_FORMAT)
        val name = channelName.trim()
        if (address.contains("{name}") || address.contains("{date}")) {
            return address.replace("{name}", encode(name)).replace("{date}", day)
        }
        if (isXmlAddress(address)) return address
        val sep = if (address.contains('?')) "&" else "?"
        return address + sep + "ch=" + encode(name) + "&date=" + day
    }

    private fun isXmlAddress(address: String): Boolean =
        address.substringBefore('?').lowercase(Locale.ROOT).endsWith(".xml")

    /**
     * 频道名候选：频道名（完整 / 首个空格前）、简化 CCTV 名、tvg-name、tvg-id，
     * 以及去掉「高清 / 4K / 频道」等后缀的变体。用于 EPG 地址查询名与 XMLTV 名称匹配。
     */
    private fun candidateNames(item: LiveChannelItem): List<String> {
        val values = ArrayList<String>()
        val channelName = item.channelName.orEmpty().trim()
        if (channelName.isNotEmpty()) {
            values.add(channelName)
            values.add(channelName.substringBefore(' ').trim())
            compactCctv(channelName)?.let { values.add(it) }
        }
        item.channelTvgName.orEmpty().trim().takeIf { it.isNotEmpty() }?.let { values.add(it) }
        item.channelTvgId.orEmpty().trim().takeIf { it.isNotEmpty() }?.let { values.add(it) }

        val out = LinkedHashSet<String>()
        for (value in values) {
            if (value.isEmpty()) continue
            out.add(value)
            val stripped = stripQualitySuffix(value)
            if (stripped.isNotEmpty() && stripped != value) out.add(stripped)
        }
        if (out.isEmpty()) out.add("")
        return out.toList()
    }

    private val CCTV_PATTERN = Regex("""(?i)^(CCTV\d+(?:\+|K)?)(?:[\u4e00-\u9fa5].*|$)""")
    private val QUALITY_SUFFIX = Regex(
        """(超高清|高清|标清|超清|蓝光|频道|4K|8K|FHD|UHD|HD|SD)$""",
        RegexOption.IGNORE_CASE,
    )

    /** `CCTV1 高清` / `CCTV-1综合` → `CCTV1`，与手机端 `normalizeEpgChannelName` 同口径。 */
    private fun compactCctv(name: String): String? {
        val compact = name.replace("-", "").replace(" ", "")
        return CCTV_PATTERN.find(compact)?.groupValues?.getOrNull(1)
            ?.takeIf { it.isNotEmpty() }
            ?.uppercase(Locale.ROOT)
    }

    private fun stripQualitySuffix(value: String): String {
        var current = value.trim()
        var changed = true
        while (changed) {
            changed = false
            val match = QUALITY_SUFFIX.find(current)
            if (match != null && match.range.first > 0) {
                current = current.substring(0, match.range.first).trim()
                changed = true
            }
        }
        return current
    }

    private fun encode(value: String): String =
        runCatching { URLEncoder.encode(value, "UTF-8").replace("+", "%20") }.getOrDefault(value)

    // ------------------------------------------------------------------
    // XMLTV
    // ------------------------------------------------------------------

    private fun isXml(text: String): Boolean =
        text.startsWith("<?xml") || text.startsWith("<tv") || text.contains("<programme")

    private fun parseXml(
        text: String,
        item: LiveChannelItem,
        probedName: String,
        date: LocalDate,
    ): List<Program> {
        val doc = runCatching {
            val factory = DocumentBuilderFactory.newInstance().apply {
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
                runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
            }
            factory.newDocumentBuilder().parse(InputSource(StringReader(text)))
        }.getOrElse {
            AppLog.e("echo-desktop epg xml parse failed: " + it.message)
            return emptyList()
        }

        // 多频道 XMLTV：先精确匹配，没命中再用双向 contains 兜底（兼容「CCTV1」与「CCTV-1 高清」写法差异）
        val wanted = LinkedHashSet<String>()
        for (candidate in candidateNames(item) + probedName) {
            val norm = normalize(candidate)
            if (norm.isNotEmpty()) wanted.add(norm)
        }
        val wantedList = wanted.toList()
        val exactIds = HashSet<String>()
        val looseIds = HashSet<String>()
        val channels = doc.getElementsByTagName("channel")
        for (i in 0 until channels.length) {
            val channel = channels.item(i) as? Element ?: continue
            val id = channel.getAttribute("id")
            val names = ArrayList<String>()
            names.add(id)
            val displays = channel.getElementsByTagName("display-name")
            for (j in 0 until displays.length) {
                names.add(displays.item(j).textContent.orEmpty())
            }
            val normalized = names.map { normalize(it) }.filter { it.isNotEmpty() }
            when {
                normalized.any { it in wanted } -> exactIds.add(id)
                normalized.any { name -> matchesAny(name, wantedList) } -> looseIds.add(id)
            }
        }
        val matchedIds = if (exactIds.isNotEmpty()) exactIds else looseIds

        val dayStart = date.atStartOfDay(ZONE).toInstant().toEpochMilli()
        val dayEnd = date.plusDays(1).atStartOfDay(ZONE).toInstant().toEpochMilli()
        val out = ArrayList<Program>()
        val programmes = doc.getElementsByTagName("programme")
        for (i in 0 until programmes.length) {
            val element = programmes.item(i) as? Element ?: continue
            val channelId = element.getAttribute("channel")
            val channelKey = normalize(channelId)
            val keep = (channelId.isNotEmpty() && channelId in matchedIds) ||
                (channelKey.isNotEmpty() && channelKey in wanted)
            if (!keep) continue
            val start = parseXmlTime(element.getAttribute("start")) ?: continue
            var end = parseXmlTime(element.getAttribute("stop")) ?: (start + 30 * 60_000L)
            if (end <= start) end = start + 30 * 60_000L
            if (start >= dayEnd || end <= dayStart) continue
            val title = element.getElementsByTagName("title").item(0)?.textContent?.trim().orEmpty()
            if (title.isEmpty()) continue
            out.add(Program(title, start, end))
        }
        return out
    }

    private fun matchesAny(name: String, wanted: List<String>): Boolean {
        if (name.isEmpty()) return false
        return wanted.any { it.isNotEmpty() && (name == it || name.contains(it) || it.contains(name)) }
    }

    private fun parseXmlTime(raw: String): Long? {
        val value = raw.trim()
        if (value.length < 14) return null
        val zoned = runCatching {
            OffsetDateTime.parse(value, DateTimeFormatter.ofPattern("yyyyMMddHHmmss Z", Locale.ROOT))
                .toInstant().toEpochMilli()
        }.getOrNull()
        if (zoned != null) return zoned
        return runCatching {
            val local = LocalDateTime.parse(value.substring(0, 14), DateTimeFormatter.ofPattern("yyyyMMddHHmmss"))
            local.atZone(ZONE).toInstant().toEpochMilli()
        }.getOrNull()
    }

    // ------------------------------------------------------------------
    // JSON（epg_data / data / list 三种常见结构）
    // ------------------------------------------------------------------

    private fun parseJson(text: String, date: LocalDate): List<Program> {
        val root = runCatching { JsonParser.parseString(text) }.getOrNull() ?: return emptyList()
        val array = when {
            root.isJsonArray -> root.asJsonArray
            root.isJsonObject -> {
                val obj = root.asJsonObject
                sequenceOf("epg_data", "data", "list")
                    .mapNotNull { key -> obj.get(key)?.takeIf { it.isJsonArray }?.asJsonArray }
                    .firstOrNull()
                    ?: obj.get("data")?.takeIf { it.isJsonObject }?.asJsonObject?.let { data ->
                        sequenceOf("epg_data", "list")
                            .mapNotNull { key -> data.get(key)?.takeIf { it.isJsonArray }?.asJsonArray }
                            .firstOrNull()
                    }
            }
            else -> null
        } ?: return emptyList()

        val out = ArrayList<Program>()
        for (element in array) {
            if (!element.isJsonObject) continue
            val obj = element.asJsonObject
            val title = obj.str("title") ?: obj.str("name") ?: continue
            if (title.isBlank()) continue
            val start = parseJsonTime(obj.str("start") ?: obj.str("start_time") ?: obj.str("starttime"), date)
                ?: continue
            var end = parseJsonTime(obj.str("end") ?: obj.str("end_time") ?: obj.str("endtime"), date)
                ?: (start + 30 * 60_000L)
            if (end <= start) end += 24 * 60 * 60_000L
            out.add(Program(title.trim(), start, end))
        }
        return out
    }

    private fun parseJsonTime(raw: String?, date: LocalDate): Long? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null
        value.toLongOrNull()?.let { number ->
            return if (number < 10_000_000_000L) number * 1000 else number
        }
        val patterns = listOf(
            "yyyy-MM-dd HH:mm:ss",
            "yyyy-MM-dd HH:mm",
            "yyyy/MM/dd HH:mm:ss",
            "yyyy/MM/dd HH:mm",
        )
        for (pattern in patterns) {
            runCatching {
                val local = LocalDateTime.parse(value, DateTimeFormatter.ofPattern(pattern))
                return local.atZone(ZONE).toInstant().toEpochMilli()
            }
        }
        // 只有时分：按 EPG 当天补日期
        val timeOnly = listOf("HH:mm:ss", "HH:mm")
        for (pattern in timeOnly) {
            runCatching {
                val time = java.time.LocalTime.parse(value, DateTimeFormatter.ofPattern(pattern))
                return date.atTime(time).atZone(ZONE).toInstant().toEpochMilli()
            }
        }
        return null
    }

    private fun com.google.gson.JsonObject.str(key: String): String? =
        get(key)?.takeIf { it.isJsonPrimitive }?.asString

    private fun normalize(value: String): String =
        value.lowercase(Locale.ROOT).replace(Regex("""[\s\-_.·]+"""), "")

    // ------------------------------------------------------------------
    // 回看模板
    // ------------------------------------------------------------------

    private val TOKEN = Regex("""(\$?\{[^}]*})""")
    private val TAG = Regex("""\{([^}]*)}""")

    private fun formatTokens(source: String, program: Program): String =
        TOKEN.replace(source) { match -> formatToken(match.groupValues[1], program) }

    private fun formatToken(token: String, program: Program): String {
        val tag = TAG.find(token)?.groupValues?.get(1) ?: return ""
        if (tag.startsWith("utcend:")) return (endMs(program) / 1000).toString()
        if (tag.startsWith("utc:")) return (startMs(program) / 1000).toString()
        val close = tag.indexOf(')')
        if (tag.startsWith("(b") && close >= 0) {
            return format(startMs(program), tag.substring(close + 1))
        }
        if (tag.startsWith("(e") && close >= 0) {
            return format(endMs(program), tag.substring(close + 1))
        }
        return ""
    }

    private fun append(url: String, replace: String, source: String): String {
        var replayUrl = url
        var finalSource = source
        val parts = replace.split(",", limit = 2)
        if (parts.size == 2 && parts[0].isNotEmpty()) {
            runCatching { replayUrl = replayUrl.replace(Regex(parts[0]), parts[1]) }
        }
        val query = replayUrl.indexOf('?')
        if (query >= 0 && query < replayUrl.length - 1) finalSource = finalSource.replace("?", "&")
        return replayUrl + finalSource
    }

    private fun format(timeMs: Long, pattern: String): String {
        if (pattern == "timestamp") return (timeMs / 1000).toString()
        return runCatching {
            DateTimeFormatter.ofPattern(pattern, Locale.getDefault())
                .format(java.time.Instant.ofEpochMilli(timeMs).atZone(ZONE))
        }.getOrDefault("")
    }

    private fun startMs(program: Program): Long = program.startMs

    private fun endMs(program: Program): Long = program.endMs
}
