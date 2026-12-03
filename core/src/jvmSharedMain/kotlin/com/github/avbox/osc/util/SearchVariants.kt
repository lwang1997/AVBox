package com.github.avbox.osc.util

import java.util.Locale

/**
 * 为片名生成续作回退词，只处理结尾的续作标记。
 *
 * 不处理年份、`第X集`、非结尾数字，也不改变精确匹配语义。
 */
object SearchVariants {

    private val chineseDigits = arrayOf("零", "一", "二", "三", "四", "五", "六", "七", "八", "九", "十")

    private val trailingDigit = Regex("^(.*[^0-9])([2-9])$")

    private val trailingSeasonCn = Regex("^(.*[^0-9])\\s*第([零一二三四五六七八九十两\\d]+)季$")

    private val trailingSeasonEn = Regex("^(.*[^0-9]?)\\s*(?:season|s)\\s*([2-9])$", RegexOption.IGNORE_CASE)

    private val trailingRoman = Regex("^(.*[^IVXivx])\\s*(II|III|IV|V|VI)$")

    private val romanValues = mapOf("II" to 2, "III" to 3, "IV" to 4, "V" to 5, "VI" to 6)

    fun variants(title: String): List<String> {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return emptyList()
        val result = LinkedHashSet<String>()

        trailingDigit.matchEntire(trimmed)?.let { match ->
            val base = match.groupValues[1].trim()
            val n = match.groupValues[2].toIntOrNull()
            if (base.isNotEmpty() && n != null) {
                result += "$base 第${cn(n)}季"
                result += "$base${match.groupValues[2]} 第${cn(n)}季"
            }
        }

        trailingSeasonCn.matchEntire(trimmed)?.let { match ->
            val base = match.groupValues[1].trim()
            val n = toArabic(match.groupValues[2])
            if (isCleanBase(base) && n != null) {
                result += "$base$n"
                result += "$base $n"
            }
        }

        trailingSeasonEn.matchEntire(trimmed)?.let { match ->
            val base = match.groupValues[1].trim()
            val n = match.groupValues[2].toIntOrNull()
            if (isCleanBase(base) && n != null) {
                result += "$base 第${cn(n)}季"
                result += "$base$n"
            }
        }

        trailingRoman.matchEntire(trimmed)?.let { match ->
            val base = match.groupValues[1].trim()
            val n = romanValues[match.groupValues[2].uppercase(Locale.ROOT)]
            if (isCleanBase(base) && n != null) {
                result += "$base$n"
                result += "$base 第${cn(n)}季"
            }
        }

        result.remove(trimmed)
        return result.take(2)
    }

    private fun cn(n: Int): String = chineseDigits.getOrElse(n) { n.toString() }

    /** 片名本身已带数字结尾时不再叠加续作词，避免「斗罗大陆22」。 */
    private fun isCleanBase(base: String): Boolean =
        base.isNotEmpty() && !base.last().isDigit()

    private fun toArabic(raw: String): Int? {
        if (raw.isEmpty()) return null
        raw.toIntOrNull()?.let { return it }
        if (raw == "两") return 2
        if (raw == "十") return 10
        if (raw.length == 1) {
            val index = "零一二三四五六七八九".indexOf(raw)
            if (index >= 0) return index
        }
        return null
    }
}
