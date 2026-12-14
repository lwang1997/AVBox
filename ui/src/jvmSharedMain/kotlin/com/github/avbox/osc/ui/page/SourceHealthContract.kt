package com.github.avbox.osc.ui.page

/**
 * 源体检面板的共享契约（手机 `SourceHealthViewModel` 与桌面 `DesktopSourceHealthController`
 * 各自把自己的探测结果映射成这里的模型）。
 *
 * 只含基础类型：页面因此不需要 import sourcedata，符合「Composable 只渲染」的门禁口径。
 */

/** 体检状态档位；枚举顺序即列表展示优先级（失败 → 偏慢 → 跳过 → 正常）。 */
enum class HealthStatus { FAIL, SLOW, SKIP, OK }

/** 列表行。 */
data class HealthRowUi(
    val key: String,
    val name: String,
    val engine: String,
    val status: HealthStatus,
    val latencyMs: Long,
    val classes: Int,
    val videos: Int,
    val detail: String,
)

/** 一次体检的汇总计数。 */
data class HealthSummaryUi(
    val total: Int = 0,
    val ok: Int = 0,
    val slow: Int = 0,
    val fail: Int = 0,
    val skip: Int = 0,
    val elapsedMs: Long = 0L,
)

data class SourceHealthUiState(
    val running: Boolean = false,
    val done: Int = 0,
    val total: Int = 0,
    val currentName: String = "",
    val available: Int = 0,
    val rows: List<HealthRowUi> = emptyList(),
    val summary: HealthSummaryUi = HealthSummaryUi(),
    val finishedAt: Long = 0L,
    /** 有播放会话时体检会挂起等待，UI 据此提示。 */
    val paused: Boolean = false,
)

/** 体检面板动作：导出文件、写剪贴板这类平台差异全部留在宿主侧。 */
class SourceHealthActions(
    val onStart: () -> Unit = {},
    val onRetestFailed: () -> Unit = {},
    val onCancel: () -> Unit = {},
    val onExport: () -> Unit = {},
    val onCopyFailures: () -> Unit = {},
)
