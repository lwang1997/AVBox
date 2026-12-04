package com.github.avbox.osc.sourcedata.debug

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 体检结论；枚举顺序即列表展示优先级（失败 → 偏慢 → 跳过 → 正常）。 */
enum class HealthOutcome { FAIL, SLOW, SKIP, OK }

/** 单站点探测结果。detail 已按 [SourceDebugger.redact] 口径脱敏。 */
data class HealthProbeResult(
    val key: String,
    val name: String,
    val engine: String,
    val type: Int,
    val outcome: HealthOutcome,
    val latencyMs: Long,
    val classes: Int = 0,
    val videos: Int = 0,
    val detail: String = "",
)

/** 一次体检的汇总计数。 */
data class HealthSummary(
    val total: Int = 0,
    val ok: Int = 0,
    val slow: Int = 0,
    val fail: Int = 0,
    val skip: Int = 0,
    val elapsedMs: Long = 0L,
)

/** 纯逻辑：定档、排序、汇总、报告文本。无 Android 依赖，便于 JVM 单测。 */
object SourceHealthReport {

    /** 与 SiteHealthChecker.GOOD_MAX_MS 同口径：超过即记为偏慢。 */
    const val SLOW_MS = 8_000L

    fun outcomeOf(ok: Boolean, latencyMs: Long): HealthOutcome = when {
        !ok -> HealthOutcome.FAIL
        latencyMs > SLOW_MS -> HealthOutcome.SLOW
        else -> HealthOutcome.OK
    }

    /**
     * 综合判定：异常 → 失败；有分类按耗时分档；无分类但搜索可用 → 跳过（仅搜索源）；
     * 无分类且搜索也不可用 → 失败（不放过真问题）。
     */
    fun classify(hasError: Boolean, hasClasses: Boolean, searchWorks: Boolean, latencyMs: Long): HealthOutcome = when {
        hasError -> HealthOutcome.FAIL
        hasClasses -> outcomeOf(true, latencyMs)
        searchWorks -> HealthOutcome.SKIP
        else -> HealthOutcome.FAIL
    }

    fun summarize(rows: List<HealthProbeResult>, elapsedMs: Long = 0L): HealthSummary = HealthSummary(
        total = rows.size,
        ok = rows.count { it.outcome == HealthOutcome.OK },
        slow = rows.count { it.outcome == HealthOutcome.SLOW },
        fail = rows.count { it.outcome == HealthOutcome.FAIL },
        skip = rows.count { it.outcome == HealthOutcome.SKIP },
        elapsedMs = elapsedMs,
    )

    fun sorted(rows: List<HealthProbeResult>): List<HealthProbeResult> =
        rows.sortedWith(compareBy({ it.outcome.ordinal }, { -it.latencyMs }, { it.name }))

    fun buildReport(rows: List<HealthProbeResult>, summary: HealthSummary, finishedAt: Long): String {
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(finishedAt))
        val text = buildString {
            append("AVBox 源体检报告\n")
            append("时间：").append(time).append('\n')
            append("耗时：").append(seconds(summary.elapsedMs)).append('\n')
            append("站点：总数 ").append(summary.total)
                .append(" · 可用 ").append(summary.ok)
                .append(" · 偏慢 ").append(summary.slow)
                .append(" · 失败 ").append(summary.fail)
                .append(" · 跳过 ").append(summary.skip)
                .append('\n')
            append("判据：分类为空或请求异常记为失败；耗时 > ").append(SLOW_MS / 1000).append("s 记为偏慢\n")
            appendSection("失败", rows, HealthOutcome.FAIL)
            appendSection("偏慢", rows, HealthOutcome.SLOW)
            appendSection("跳过", rows, HealthOutcome.SKIP)
            appendSection("正常", rows, HealthOutcome.OK)
            append("\n[说明]\n本次结果已按权威采样写入站点健康状态，首页与换源列表的站点标识会同步更新。\n")
        }
        return SourceRedactor.redact(text)
    }

    fun failuresText(rows: List<HealthProbeResult>): String {
        val failed = sorted(rows).filter { it.outcome == HealthOutcome.FAIL }
        if (failed.isEmpty()) return ""
        return buildString {
            append("源体检：失败 ").append(failed.size).append(" 个\n")
            failed.forEach { row ->
                append("- ").append(row.name).append(" (").append(row.key).append(") · ")
                append(row.engine).append(" · ").append(seconds(row.latencyMs))
                if (row.detail.isNotBlank()) append(" · ").append(row.detail)
                append('\n')
            }
        }.let { SourceRedactor.redact(it) }
    }

    private fun StringBuilder.appendSection(title: String, rows: List<HealthProbeResult>, outcome: HealthOutcome) {
        val matched = sorted(rows).filter { it.outcome == outcome }
        append('\n').append('[').append(title).append("] ").append(matched.size).append('\n')
        if (matched.isEmpty()) {
            append("(无)\n")
            return
        }
        matched.forEach { row -> append("- ").append(line(row)).append('\n') }
    }

    private fun line(row: HealthProbeResult): String = buildString {
        append(row.name).append(" (").append(row.key).append(") · ").append(row.engine)
        append(" · ").append(seconds(row.latencyMs))
        if (row.detail.isNotBlank()) {
            append(" · ").append(row.detail)
        } else {
            if (row.classes > 0) append(" · 分类 ").append(row.classes).append(" 个")
            if (row.videos > 0) append(" · 影片 ").append(row.videos).append(" 条")
        }
    }

    private fun seconds(ms: Long): String = String.format(Locale.ROOT, "%.1fs", ms / 1000.0)
}
