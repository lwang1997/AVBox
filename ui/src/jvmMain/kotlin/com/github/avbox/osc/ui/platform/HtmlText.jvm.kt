package com.github.avbox.osc.ui.platform

private val TAG_REGEX = Regex("<[^>]*>")
private val ENTITIES = linkedMapOf(
    "&amp;" to "&", "&lt;" to "<", "&gt;" to ">", "&quot;" to "\"",
    "&apos;" to "'", "&nbsp;" to " ", "&#39;" to "'", "&quot;" to "\"",
)

/** 桌面端简易实现：剥标签 + 常见实体解码。 */
actual fun htmlToPlainText(html: String): String {
    var text = html.replace(TAG_REGEX, "")
    for ((entity, ch) in ENTITIES) text = text.replace(entity, ch)
    text = Regex("&#(\\d+);").replace(text) { m -> (m.groupValues[1].toIntOrNull()?.toChar() ?: ' ').toString() }
    return text
}
