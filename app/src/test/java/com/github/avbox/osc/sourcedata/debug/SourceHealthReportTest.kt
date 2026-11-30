package com.github.avbox.osc.sourcedata.debug

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceHealthReportTest {

    private fun row(
        key: String = "k",
        name: String = "站点",
        outcome: HealthOutcome = HealthOutcome.OK,
        latencyMs: Long = 100L,
        classes: Int = 10,
        videos: Int = 0,
        detail: String = "",
    ): HealthProbeResult = HealthProbeResult(
        key = key,
        name = name,
        engine = "Jar / csp_",
        type = 3,
        outcome = outcome,
        latencyMs = latencyMs,
        classes = classes,
        videos = videos,
        detail = detail,
    )

    @Test
    fun outcomeOf_marksFastSuccessOk() {
        assertEquals(HealthOutcome.OK, SourceHealthReport.outcomeOf(true, 500L))
        assertEquals(HealthOutcome.OK, SourceHealthReport.outcomeOf(true, SourceHealthReport.SLOW_MS))
    }

    @Test
    fun outcomeOf_marksSlowSuccessSlow() {
        assertEquals(HealthOutcome.SLOW, SourceHealthReport.outcomeOf(true, SourceHealthReport.SLOW_MS + 1))
    }

    @Test
    fun outcomeOf_marksFailureRegardlessOfLatency() {
        assertEquals(HealthOutcome.FAIL, SourceHealthReport.outcomeOf(false, 10L))
        assertEquals(HealthOutcome.FAIL, SourceHealthReport.outcomeOf(false, 60_000L))
    }

    @Test
    fun classify_errorAlwaysFails() {
        assertEquals(HealthOutcome.FAIL, SourceHealthReport.classify(true, true, true, 100L))
        assertEquals(HealthOutcome.FAIL, SourceHealthReport.classify(true, false, true, 100L))
    }

    @Test
    fun classify_withClassesUsesLatencyBands() {
        assertEquals(HealthOutcome.OK, SourceHealthReport.classify(false, true, false, 100L))
        assertEquals(HealthOutcome.SLOW, SourceHealthReport.classify(false, true, false, 9_000L))
    }

    @Test
    fun classify_noClassesOnlySkipsWhenSearchWorks() {
        assertEquals(HealthOutcome.SKIP, SourceHealthReport.classify(false, false, true, 200L))
        assertEquals(HealthOutcome.FAIL, SourceHealthReport.classify(false, false, false, 200L))
    }

    @Test
    fun summarize_countsEachBucket() {
        val summary = SourceHealthReport.summarize(
            listOf(
                row(key = "a", outcome = HealthOutcome.OK),
                row(key = "b", outcome = HealthOutcome.OK),
                row(key = "c", outcome = HealthOutcome.SLOW),
                row(key = "d", outcome = HealthOutcome.FAIL),
                row(key = "e", outcome = HealthOutcome.SKIP),
            ),
            elapsedMs = 1234L,
        )
        assertEquals(5, summary.total)
        assertEquals(2, summary.ok)
        assertEquals(1, summary.slow)
        assertEquals(1, summary.fail)
        assertEquals(1, summary.skip)
        assertEquals(1234L, summary.elapsedMs)
    }

    @Test
    fun summarize_emptyListHasZeroTotals() {
        val summary = SourceHealthReport.summarize(emptyList())
        assertEquals(0, summary.total)
        assertEquals(0, summary.fail)
    }

    @Test
    fun sorted_putsFailuresFirstAndSlowestFirst() {
        val rows = listOf(
            row(key = "ok-fast", outcome = HealthOutcome.OK, latencyMs = 100L),
            row(key = "ok-slow-phase", outcome = HealthOutcome.SLOW, latencyMs = 9_000L),
            row(key = "fail", outcome = HealthOutcome.FAIL, latencyMs = 15_000L),
            row(key = "skip", outcome = HealthOutcome.SKIP, latencyMs = 0L),
            row(key = "slow-slower", outcome = HealthOutcome.SLOW, latencyMs = 12_000L),
        )
        val order = SourceHealthReport.sorted(rows).map { it.key }
        assertEquals(listOf("fail", "slow-slower", "ok-slow-phase", "skip", "ok-fast"), order)
    }

    @Test
    fun buildReport_containsEverySectionAndSummary() {
        val rows = listOf(
            row(key = "a", name = "甲", outcome = HealthOutcome.FAIL, latencyMs = 15_000L, classes = 0, detail = "超时（15000ms）"),
            row(key = "b", name = "乙", outcome = HealthOutcome.SLOW, latencyMs = 9_500L),
            row(key = "c", name = "丙", outcome = HealthOutcome.SKIP, classes = 0, detail = "推送占位源，不参与体检"),
            row(key = "d", name = "丁", outcome = HealthOutcome.OK, latencyMs = 800L, videos = 20),
        )
        val summary = SourceHealthReport.summarize(rows, 30_000L)
        val report = SourceHealthReport.buildReport(rows, summary, 1_700_000_000_000L)
        assertTrue(report.contains("AVBox 源体检报告"))
        assertTrue(report.contains("[失败] 1"))
        assertTrue(report.contains("[偏慢] 1"))
        assertTrue(report.contains("[跳过] 1"))
        assertTrue(report.contains("[正常] 1"))
        assertTrue(report.contains("甲"))
        assertTrue(report.contains("超时（15000ms）"))
        assertTrue(report.contains("影片 20 条"))
        assertTrue(report.contains("本次结果已按权威采样写入站点健康状态"))
    }

    @Test
    fun buildReport_doesNotRepeatCategoryCounts() {
        val rows = listOf(
            row(key = "a", name = "甲", outcome = HealthOutcome.OK, classes = 4, detail = "分类 4 个"),
        )
        val report = SourceHealthReport.buildReport(
            rows,
            SourceHealthReport.summarize(rows),
            1_700_000_000_000L,
        )
        assertEquals(1, Regex("分类 4 个").findAll(report).count())
    }

    @Test
    fun buildReport_listsNoListSitesAsSkipped() {
        val rows = listOf(
            row(
                key = "search",
                name = "某搜索",
                outcome = HealthOutcome.SKIP,
                classes = 0,
                detail = "无分类（可能仅搜索源）",
            ),
        )
        val report = SourceHealthReport.buildReport(
            rows,
            SourceHealthReport.summarize(rows),
            1_700_000_000_000L,
        )
        assertTrue(report.contains("[跳过] 1"))
        assertTrue(report.contains("无分类（可能仅搜索源）"))
    }

    @Test
    fun buildReport_redactsSensitiveValues() {
        val rows = listOf(
            row(
                key = "leak",
                outcome = HealthOutcome.FAIL,
                classes = 0,
                detail = "GET https://host/api?token=abc123 failed",
            ),
        )
        val report = SourceHealthReport.buildReport(rows, SourceHealthReport.summarize(rows), 1_700_000_000_000L)
        assertFalse(report.contains("abc123"))
        assertTrue(report.contains("token=***"))
    }

    @Test
    fun failuresText_listsOnlyFailures() {
        val rows = listOf(
            row(key = "a", name = "甲", outcome = HealthOutcome.FAIL, detail = "分类为空"),
            row(key = "b", name = "乙", outcome = HealthOutcome.OK),
        )
        val text = SourceHealthReport.failuresText(rows)
        assertTrue(text.contains("失败 1 个"))
        assertTrue(text.contains("甲"))
        assertFalse(text.contains("乙"))
    }

    @Test
    fun failuresText_emptyWhenNoFailure() {
        val rows = listOf(row(key = "a", outcome = HealthOutcome.OK))
        assertEquals("", SourceHealthReport.failuresText(rows))
    }
}
