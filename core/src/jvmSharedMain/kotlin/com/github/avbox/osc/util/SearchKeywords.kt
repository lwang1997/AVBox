package com.github.avbox.osc.util

/**
 * 站内搜索的关键词候选。
 *
 * 同一部剧在不同站点写法不一样：有的站点叫「庆余年 第二季」，有的叫「庆余年2」，
 * 还有的把「更新至30集」「国语版」「1080P」直接拼在片名里。只拿追剧条目里存的那个
 * 名字原样搜一次，就会出现「站点明明有、偏偏搜不到」。这里给出按命中率排序的候选词，
 * 调用方逐条试、命中即停；[SearchVariants] 负责续作编号，本类负责摘掉装饰词。
 *
 * 只做保守的尾部/括号清理，原片名永远排第一，避免把「名侦探柯南 剧场版」这类
 * 真片名拆坏后反而搜不到。
 */
object SearchKeywords {

    private const val MAX_CANDIDATES = 4

    /** 括号里带这些词的整段视为装饰（更新至30集 / 国语版 / 1080P），从片名里摘掉。 */
    private val bracketDecoration = Regex(
        "[\\[【(（][^\\]】)）]{0,24}(?:更新|完结|完結|全\\s*\\d+\\s*集|国语|粵語|粤语|中字|字幕|高清|蓝光|HD|4K|1080|720|版)" +
            "[^\\]】)）]{0,24}[\\]】)）]",
        RegexOption.IGNORE_CASE,
    )

    /** 结尾的更新进度 / 完结标记 / 画质词，如「更新至30集」「全40集」「已完结」「1080P」。 */
    private val tailDecoration = Regex(
        "[\\s·\\-—_]*(?:更新至\\s*\\d+\\s*集|更新\\s*\\d+\\s*集|全\\s*\\d+\\s*集|已完结|已完結|完结|完結|" +
            "第\\s*\\d+\\s*集|4K|2160P|1080P|720P|HD|WEB-?DL|REMUX)\\s*$",
        RegexOption.IGNORE_CASE,
    )

    /** 结尾的年份标记，如「(2024)」「（2024）」「2024年」。 */
    private val tailYear = Regex(
        "[\\s·\\-—_]*(?:[(（]\\s*(?:19|20)\\d{2}\\s*[)）]|(?:19|20)\\d{2}\\s*年)\\s*$",
    )

    /** 结尾的季标记（兜底）：删掉后至少能把整部剧搜出来交给用户挑。 */
    private val tailSeason = Regex("[\\s·\\-—_]*第\\s*[零一二三四五六七八九十两\\d]+\\s*季\\s*$")

    private val multipleSpaces = Regex("\\s+")

    /** 按命中率从高到低返回关键词候选；原片名恒为第一项。 */
    fun candidates(title: String?): List<String> {
        val raw = title?.trim().orEmpty()
        if (raw.isEmpty()) return emptyList()
        val base = stripDecorations(raw)
        val result = LinkedHashSet<String>(MAX_CANDIDATES)
        result += raw
        result += SearchVariants.variants(raw)
        if (base != raw) {
            result += base
            result += SearchVariants.variants(base)
        }
        result += stripSeason(base)
        return result.map { it.trim() }
            .filter { it.isNotEmpty() }
            .take(MAX_CANDIDATES)
    }

    /** 摘掉更新集数、画质、语种、年份这些站点自加的尾巴；摘空了就退回原片名。 */
    private fun stripDecorations(raw: String): String {
        var text = bracketDecoration.replace(raw, " ")
        text = tailDecoration.replace(text, "")
        text = tailYear.replace(text, "")
        text = multipleSpaces.replace(text, " ").trim()
        text = text.trim(' ', '-', '_', '·', '|', '/')
        return text.ifEmpty { raw }
    }

    private fun stripSeason(text: String): String {
        val stripped = tailSeason.replace(text, "").trim()
        return if (stripped.isEmpty()) text else stripped
    }
}
