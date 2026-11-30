package com.github.avbox.osc.util

/** 体检试搜用的通用作品名：选各站大概率收录的影视/剧集/小说，按顺序试到命中为止。 */
object SourceSearchKeywords {

    val CANDIDATES = listOf("流浪地球", "庆余年", "三体")

    const val MAX_ATTEMPTS = 3

    const val TIMEOUT_MS = 5_000L
}
