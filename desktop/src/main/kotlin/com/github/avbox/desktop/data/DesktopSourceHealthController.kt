package com.github.avbox.desktop.data

import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.sourcedata.debug.HealthOutcome
import com.github.avbox.osc.sourcedata.debug.HealthProbeResult
import com.github.avbox.osc.sourcedata.debug.SourceHealthReport
import com.github.avbox.osc.ui.page.HealthRowUi
import com.github.avbox.osc.ui.page.HealthStatus
import com.github.avbox.osc.ui.page.HealthSummaryUi
import com.github.avbox.osc.ui.page.SourceHealthUiState
import com.github.avbox.osc.ui.platform.PlatformToast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 桌面端源体检控制器（对应手机 `SourceHealthViewModel`）：
 * 持有 [SourceHealthUiState]，把面板动作接到 [DesktopSourceHealthRunner]，
 * 导出/复制的平台差异（文件、剪贴板、Toast）留在这里，面板只渲染共享 `:ui` 版本。
 *
 * 结果不落盘（桌面重启后重新采样），与 [DesktopSiteHealth] 的内存口径一致。
 */
class DesktopSourceHealthController(
    private val scope: CoroutineScope,
    private val client: DesktopSourceClient,
    private val sources: () -> List<SourceBean>,
) {

    private val runner = DesktopSourceHealthRunner(client)
    private val _state = MutableStateFlow(SourceHealthUiState())
    val state: StateFlow<SourceHealthUiState> = _state.asStateFlow()

    private val rawRows = CopyOnWriteArrayList<HealthProbeResult>()
    private var job: Job? = null
    private var generation = 0
    private var startedAt = 0L

    /** 站点列表加载/变化后刷新「当前可体检站点数」。 */
    fun refreshSources() {
        _state.update { it.copy(available = checkableSources().size) }
    }

    fun start() {
        if (_state.value.running) return
        launch(checkableSources(), resetRows = true)
    }

    fun retestFailed() {
        if (_state.value.running) return
        val failedKeys = rawRows.asSequence()
            .filter { it.outcome == HealthOutcome.FAIL }
            .map { it.key }
            .toSet()
        if (failedKeys.isEmpty()) return
        launch(checkableSources().filter { it.key in failedKeys }, resetRows = false)
    }

    fun cancel() {
        generation++
        job?.cancel()
        job = null
        runner.cancel()
        _state.update { it.copy(running = false, currentName = "", paused = false) }
    }

    fun exportReport() {
        val rows = rawRows.toList()
        if (rows.isEmpty()) {
            PlatformToast.show("还没有体检结果")
            return
        }
        val summary = SourceHealthReport.summarize(rows, _state.value.summary.elapsedMs)
        val finishedAt = _state.value.finishedAt.takeIf { it > 0L } ?: System.currentTimeMillis()
        val report = SourceHealthReport.buildReport(rows, summary, finishedAt)
        val dir = File(File(System.getProperty("user.home"), ".avbox"), "debug")
        val file = File(dir, "source-health-$finishedAt.txt")
        val ok = runCatching {
            if (!dir.exists()) dir.mkdirs()
            file.writeText(report, Charsets.UTF_8)
        }.isSuccess
        PlatformToast.show(
            if (ok) "报告已保存：" + file.absolutePath else "导出失败，请检查数据目录权限",
        )
    }

    fun copyFailures() {
        val text = SourceHealthReport.failuresText(rawRows.toList())
        if (text.isBlank()) {
            PlatformToast.show("没有失败站点")
            return
        }
        runCatching {
            Toolkit.getDefaultToolkit().systemClipboard
                .setContents(StringSelection(text), null)
        }.onFailure { PlatformToast.show("复制失败：" + (it.message ?: "未知错误")) }
    }

    private fun launch(beans: List<SourceBean>, resetRows: Boolean) {
        if (beans.isEmpty()) {
            refreshSources()
            return
        }
        val current = ++generation
        job?.cancel()
        runner.cancel()
        if (resetRows) rawRows.clear()
        startedAt = System.currentTimeMillis()
        _state.update { state ->
            if (resetRows) {
                SourceHealthUiState(
                    running = true,
                    total = beans.size,
                    available = beans.size,
                )
            } else {
                state.copy(
                    running = true,
                    done = 0,
                    total = beans.size,
                    currentName = "",
                    paused = false,
                )
            }
        }
        job = scope.launch {
            try {
                runner.run(
                    beans = beans,
                    onProgress = { row, done, total ->
                        if (current == generation) publish(row, done, total)
                    },
                )
                if (current == generation) finish()
            } catch (e: CancellationException) {
                if (current == generation) finish()
                throw e
            }
        }
    }

    private fun finish() {
        _state.update {
            it.copy(
                running = false,
                currentName = "",
                paused = false,
                finishedAt = System.currentTimeMillis(),
                summary = summarizeRows(it.rows, System.currentTimeMillis() - startedAt),
            )
        }
    }

    private fun publish(row: HealthProbeResult, done: Int, total: Int) {
        rawRows.removeIf { it.key == row.key }
        rawRows.add(row)
        _state.update { state ->
            val rows = (state.rows.filter { it.key != row.key } + row.toUi()).sortedWith(
                compareBy({ it.status.ordinal }, { -it.latencyMs }, { it.name }),
            )
            state.copy(
                done = done,
                total = total,
                currentName = row.name,
                rows = rows,
                summary = summarizeRows(rows, System.currentTimeMillis() - startedAt),
            )
        }
    }

    private fun summarizeRows(rows: List<HealthRowUi>, elapsedMs: Long): HealthSummaryUi = HealthSummaryUi(
        total = rows.size,
        ok = rows.count { it.status == HealthStatus.OK },
        slow = rows.count { it.status == HealthStatus.SLOW },
        fail = rows.count { it.status == HealthStatus.FAIL },
        skip = rows.count { it.status == HealthStatus.SKIP },
        elapsedMs = elapsedMs.coerceAtLeast(0L),
    )

    private fun HealthProbeResult.toUi(): HealthRowUi = HealthRowUi(
        key = key,
        name = name,
        engine = engine,
        status = when (outcome) {
            HealthOutcome.FAIL -> HealthStatus.FAIL
            HealthOutcome.SLOW -> HealthStatus.SLOW
            HealthOutcome.SKIP -> HealthStatus.SKIP
            HealthOutcome.OK -> HealthStatus.OK
        },
        latencyMs = latencyMs,
        classes = classes,
        videos = videos,
        detail = detail,
    )

    private fun checkableSources(): List<SourceBean> = sources().filter { bean ->
        val key = bean.key
        val api = bean.api.orEmpty().trim()
        !key.isNullOrEmpty() && api.isNotEmpty() && !api.startsWith("custom_") &&
            key != "push_agent" && bean.type in CHECKABLE_TYPES
    }

    companion object {
        private val CHECKABLE_TYPES = setOf(0, 1, 3, 4)
    }
}
