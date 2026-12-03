package com.github.avbox.osc.ui.platform

/**
 * HTML → 纯文本。
 *
 * 替代 `android.text.Html.fromHtml(...)`：桌面端没有 android.text，
 * 而 Compose 的 `AnnotatedString` 也不需要富文本，只要干净的换行与实体解码。
 *
 * 规则：
 * - `<br>` / 块级标签（p/div/li/h1..h6/tr）→ 换行
 * - 其余标签丢弃
 * - 常见命名实体与数字实体解码
 * - 连续空白折叠为单个空格，多余空行折叠为一个换行
 */
object PlatformText {

    private val blockBreakTags = setOf(
        "p", "div", "br", "li", "ul", "ol", "tr", "td", "th",
        "h1", "h2", "h3", "h4", "h5", "h6", "blockquote", "section", "article", "hr",
    )

    private val namedEntities = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'",
        "nbsp" to " ", "ensp" to " ", "emsp" to " ", "thinsp" to " ",
        "hellip" to "…", "mdash" to "—", "ndash" to "–", "middot" to "·",
        "bull" to "•", "copy" to "©", "reg" to "®", "trade" to "™",
        "ldquo" to "“", "rdquo" to "”", "lsquo" to "‘", "rsquo" to "’",
        "laquo" to "«", "raquo" to "»", "times" to "×", "divide" to "÷",
        "deg" to "°", "plusmn" to "±", "frac12" to "½", "sup2" to "²",
    )

    @JvmStatic
    fun htmlToPlainText(html: String?): String {
        if (html.isNullOrEmpty()) return ""
        val out = StringBuilder(html.length)
        var i = 0
        while (i < html.length) {
            val c = html[i]
            when {
                c == '<' -> {
                    val end = html.indexOf('>', i + 1)
                    if (end < 0) {
                        // 未闭合的 '<' 当作普通字符
                        out.append(c)
                        i++
                        continue
                    }
                    val tag = html.substring(i + 1, end).trim()
                    if (tag.isNotEmpty() && !tag.startsWith("!") && !tag.startsWith("?")) {
                        val closing = tag.startsWith("/")
                        val name = tagNameOf(if (closing) tag.substring(1) else tag)
                        if (name in blockBreakTags) out.append('\n')
                    }
                    i = end + 1
                }
                c == '&' -> {
                    val end = html.indexOf(';', i + 1)
                    if (end < 0 || end - i > 10) {
                        out.append(c)
                        i++
                    } else {
                        val entity = html.substring(i + 1, end)
                        out.append(entityValue(entity) ?: "&$entity;")
                        i = end + 1
                    }
                }
                else -> {
                    out.append(c)
                    i++
                }
            }
        }
        return normalizeWhitespace(out)
    }

    private fun tagNameOf(tag: String): String {
        val name = StringBuilder()
        for (c in tag) {
            if (c.isLetterOrDigit()) name.append(c.lowercaseChar()) else break
        }
        return name.toString()
    }

    private fun entityValue(entity: String): String? {
        if (entity.isEmpty()) return null
        if (entity[0] == '#') {
            val code = if (entity.length > 1 && (entity[1] == 'x' || entity[1] == 'X')) {
                entity.substring(2).toIntOrNull(16)
            } else {
                entity.substring(1).toIntOrNull(10)
            } ?: return null
            if (code <= 0 || code > 0x10FFFF) return null
            return String(Character.toChars(code))
        }
        return namedEntities[entity.lowercase()]
    }

    private fun normalizeWhitespace(raw: CharSequence): String {
        val sb = StringBuilder(raw.length)
        var lastWasSpace = false
        var newlines = 0
        for (c in raw) {
            when {
                c == '\n' -> {
                    newlines++
                    if (newlines > 2) continue
                    // 去掉行尾空格
                    while (sb.isNotEmpty() && sb[sb.length - 1] == ' ') sb.setLength(sb.length - 1)
                    sb.append('\n')
                    lastWasSpace = false
                }
                c == ' ' || c == '\t' || c == '\r' -> {
                    if (lastWasSpace || sb.isEmpty() || sb[sb.length - 1] == '\n') continue
                    sb.append(' ')
                    lastWasSpace = true
                }
                else -> {
                    sb.append(c)
                    lastWasSpace = false
                    newlines = 0
                }
            }
        }
        return sb.toString().trim()
    }
}
