package com.github.avbox.osc.api

/**
 * TheIntroDB 社区片头/片尾时间轴的纯数据模型。
 *
 * 放 `:core` 是为了让 `:ui` 的片头跳过判定（`IntroSkipEvaluator`）不依赖 app 侧的网络 API；
 * 网络请求与解析仍留在 app 的 `TheIntroDbApi`。
 */
data class IntroSegment(val startMs: Long, val endMs: Long)

data class IntroTimestamps(
    val intro: List<IntroSegment>,
    val credits: List<IntroSegment>,
) {
    val hasIntro: Boolean get() = intro.isNotEmpty()

    val hasCredits: Boolean get() = credits.isNotEmpty()

    val isEmpty: Boolean get() = intro.isEmpty() && credits.isEmpty()
}
