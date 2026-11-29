package com.github.avbox.osc.util

/**
 * 集名展示清洗：只去掉推广括号、画质词与文件扩展名，不修改原始数据。
 */
object EpisodeTitleCleaner {

    private val promoBracket = Regex(
        "[\\[【(（][^\\]】)）]*(?:扫码|掃碼|关注|關注|公众号|公眾號|APP|下载|下載|广告|廣告|网址|網址|www\\.|https?://)[^\\]】)）]*[\\]】)）]",
        RegexOption.IGNORE_CASE,
    )

    private val leadingBracket = Regex("^\\s*[\\[【][^\\]】]{1,12}[\\]】]\\s*")

    private val qualityWord = Regex(
        "(?i)(?<![A-Z0-9])(?:4K|2160P|1080P|720P|HD|WEB-?DL|BDRIP|REMUX)(?![A-Z0-9])",
    )

    private val fileExtension = Regex("(?i)\\.(?:mp4|mkv|avi|flv|ts|m3u8)$")

    fun clean(name: String?): String {
        if (name.isNullOrBlank()) return ""
        val original = name.trim()
        var text = promoBracket.replace(original, " ")
        text = leadingBracket.replace(text, "")
        text = fileExtension.replace(text, "")
        text = qualityWord.replace(text, " ")
        text = text.replace(Regex("\\s+"), " ").trim()
        text = text.trim(' ', '-', '_', '·', '|', '/')
        return text.ifEmpty { original }
    }
}
