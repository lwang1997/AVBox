package com.github.avbox.osc.sourcedata.debug

import com.github.avbox.osc.bean.SourceBean

/** 源调试动作。参数名对齐 FongMi，调用签名严格按 AVBox Spider.kt。 */
enum class DebugAction {
    LOAD,
    HOME,
    HOME_VIDEO,
    CATEGORY,
    SEARCH,
    DETAIL,
    PLAY,
    ACTION,
}

/**
 * 一次调试调用的全部输入。临时源在这里只构造内存 SourceBean，不写生产配置。
 */
data class DebugRequest(
    val source: SourceBean,
    val action: DebugAction,
    val timeoutMs: Long,
    val filter: Boolean = false,
    val tid: String = "",
    val pg: String = "1",
    val extend: String = "",
    val key: String = "",
    val quick: Boolean = false,
    val ids: List<String> = emptyList(),
    val flag: String = "",
    val id: String = "",
    val vipFlags: List<String> = emptyList(),
    val actionArg: String = "",
    /** 临时源的配置地址，仅用于展示 fixContentPath() 结果，不写生产配置。 */
    val configUrl: String = "",
)

/** 一次调试中的计时步骤。 */
data class DebugStep(
    val name: String,
    val elapsedMs: Long,
    val detail: String,
)

/** 调试结果。raw / parsedSummary / error / logExcerpt 均已按 SpiderDebug 口径脱敏。 */
data class DebugResult(
    val ok: Boolean,
    val action: DebugAction,
    val engine: String,
    val raw: String?,
    val parsedSummary: String?,
    val error: String?,
    val steps: List<DebugStep>,
    val logExcerpt: String?,
    val finishedAt: Long,
)

/** 源配置展示（LOAD 阶段与配置区共用）。 */
data class DebugConfigInfo(
    val name: String,
    val key: String,
    val type: Int,
    val rawApi: String,
    val rawExt: String,
    val rawJar: String,
    val fixedApi: String,
    val fixedExt: String,
    val fixedJar: String,
    val engine: String,
    val timeoutSeconds: Int,
    /** ext 中 .js?query 内的相对路径是否仍保留（采集之王修复的验证点）。 */
    val drpyQueryProtected: Boolean,
)

/** 页面唯一状态容器，由 ViewModel 以只读 StateFlow 暴露。 */
data class DebugUiState(
    val sourceNames: List<String> = emptyList(),
    val selectedIndex: Int = -1,
    val running: Boolean = false,
    val config: DebugConfigInfo? = null,
    val current: DebugResult? = null,
    val history: List<DebugResult> = emptyList(),
)
