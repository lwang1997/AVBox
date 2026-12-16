package com.github.avbox.osc.ui.page

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Environment
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.avbox.osc.R
import com.github.avbox.osc.api.ApiConfig
import com.github.avbox.osc.api.SiteHealthChecker
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.sourcedata.debug.HealthOutcome
import com.github.avbox.osc.sourcedata.debug.HealthProbeResult
import com.github.avbox.osc.sourcedata.debug.SourceHealthCache
import com.github.avbox.osc.sourcedata.debug.SourceHealthReport
import com.github.avbox.osc.sourcedata.debug.SourceHealthRunner
import com.github.avbox.osc.ui.SourceHealthService
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.SourceHealthSettingsState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** 状态与行模型来自 `:ui` 的共享体检契约（桌面端同款），这里只做探测与状态持有。 */
class SourceHealthViewModel : ViewModel() {

    companion object {
        /**
         * 进程级实例：源诊断页被系统回收或用户划掉时，正在跑的体检不随之取消；
         * 重新进入页面拿到的还是同一个实例，进度与已出结果都还在。
         */
        val shared: SourceHealthViewModel by lazy { SourceHealthViewModel() }
    }

    private val runner = SourceHealthRunner()
    private val _state = MutableStateFlow(SourceHealthUiState())
    val state: StateFlow<SourceHealthUiState> = _state.asStateFlow()

    private val rawRows = CopyOnWriteArrayList<HealthProbeResult>()
    private var job: Job? = null
    private var generation = 0
    private var startedAt = 0L

    /** 体检期间的宿主 Context（服务启停用），只存 applicationContext。 */
    @Volatile
    private var appContext: Context? = null

    init {
        reloadSources()
        restoreCache()
    }

    /** 复用上次结果；订阅换过之后只保留仍然存在的站点，避免残留幽灵行。 */
    private fun restoreCache() {
        val snapshot = SourceHealthCache.load()
        if (snapshot.rows.isEmpty()) return
        val currentKeys = runCatching { checkableSources() }
            .getOrDefault(emptyList())
            .mapNotNull { it.key }
            .toSet()
        val rows = if (currentKeys.isEmpty()) {
            snapshot.rows
        } else {
            snapshot.rows.filter { it.key in currentKeys }
        }
        if (rows.isEmpty()) return
        rawRows.clear()
        rawRows.addAll(rows)
        val uiRows = SourceHealthReport.sorted(rows).map { it.toUi() }
        _state.update {
            it.copy(
                rows = uiRows,
                summary = summarizeRows(uiRows, snapshot.elapsedMs),
                finishedAt = snapshot.finishedAt,
                done = uiRows.size,
                total = uiRows.size,
            )
        }
    }

    private fun persistCache() {
        val rows = rawRows.toList()
        if (rows.isEmpty()) return
        val current = _state.value
        SourceHealthCache.save(
            SourceHealthCache.Snapshot(
                finishedAt = current.finishedAt,
                elapsedMs = current.summary.elapsedMs,
                rows = rows,
            ),
        )
    }

    fun reloadSources() {
        val count = runCatching { checkableSources() }.getOrDefault(emptyList()).size
        _state.update { it.copy(available = count) }
    }

    fun start(context: Context) {
        if (_state.value.running) return
        if (!ensureOnline(context)) return
        appContext = context.applicationContext
        launch(checkableSources(), resetRows = true)
    }

    fun retestFailed(context: Context) {
        if (_state.value.running) return
        if (!ensureOnline(context)) return
        appContext = context.applicationContext
        val failedKeys = rawRows.asSequence()
            .filter { it.outcome == HealthOutcome.FAIL }
            .map { it.key }
            .toSet()
        if (failedKeys.isEmpty()) return
        launch(checkableSources().filter { it.key in failedKeys }, resetRows = false)
    }

    /**
     * 没网时不启动：一次断网会把所有站点记成失败，并覆盖掉上一次有效的体检结果。
     * 巡检中途断网由执行器按站点跳过，不会写坏站点状态。
     */
    private fun ensureOnline(context: Context): Boolean {
        if (SiteHealthChecker.isOnline()) return true
        Toast.makeText(context, R.string.health_offline, Toast.LENGTH_SHORT).show()
        return false
    }

    private fun launch(beans: List<SourceBean>, resetRows: Boolean) {
        if (beans.isEmpty()) {
            reloadSources()
            return
        }
        val gen = ++generation
        job?.cancel()
        runner.cancel()
        if (resetRows) rawRows.clear()
        startedAt = System.currentTimeMillis()
        _state.update { current ->
            if (resetRows) {
                SourceHealthUiState(
                    running = true,
                    total = beans.size,
                    available = beans.size,
                )
            } else {
                current.copy(
                    running = true,
                    done = 0,
                    total = beans.size,
                    currentName = "",
                    paused = false,
                )
            }
        }
        // 息屏/后台继续跑：前台服务保进程不被冻结，唤醒锁保 CPU 不挂起
        appContext?.let(SourceHealthService::start)
        job = viewModelScope.launch {
            try {
                runner.run(
                    beans = beans,
                    timeoutMs = SourceHealthSettingsState.timeoutSeconds * 1000L,
                    onProgress = { row, done, total ->
                        if (gen == generation) publish(row, done, total)
                    },
                    onPaused = { paused ->
                        if (gen == generation) _state.update { it.copy(paused = paused) }
                    },
                )
                if (gen == generation) finish(gen)
            } catch (e: CancellationException) {
                if (gen == generation) finish(gen)
                throw e
            }
        }
    }

    fun cancel() {
        generation++
        job?.cancel()
        job = null
        runner.cancel()
        _state.update { it.copy(running = false, currentName = "", paused = false) }
        appContext?.let(SourceHealthService::stop)
        persistCache()
    }

    fun exportReport(context: Context) {
        val rows = rawRows.toList()
        if (rows.isEmpty()) {
            Toast.makeText(context, R.string.health_empty, Toast.LENGTH_SHORT).show()
            return
        }
        val summary = SourceHealthReport.summarize(rows, _state.value.summary.elapsedMs)
        val finishedAt = _state.value.finishedAt.takeIf { it > 0L } ?: System.currentTimeMillis()
        val report = SourceHealthReport.buildReport(rows, summary, finishedAt)
        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "debug")
        if (!dir.exists() && !dir.mkdirs()) {
            Toast.makeText(context, R.string.debug_export_failed, Toast.LENGTH_SHORT).show()
            return
        }
        val file = File(dir, "source-health-$finishedAt.txt")
        val ok = try {
            file.writeText(report, Charsets.UTF_8)
            true
        } catch (th: Throwable) {
            AppLog.e("SourceHealthViewModel export failed: ${th.message}")
            false
        }
        if (!ok) {
            Toast.makeText(context, R.string.debug_export_failed, Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(context, context.getString(R.string.debug_saved_to, file.absolutePath), Toast.LENGTH_LONG).show()
        runCatching {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            context.startActivity(
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "text/plain")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                },
            )
        }
    }

    fun copyFailures(context: Context) {
        val text = SourceHealthReport.failuresText(rawRows.toList())
        if (text.isBlank()) {
            Toast.makeText(context, R.string.health_copy_empty, Toast.LENGTH_SHORT).show()
            return
        }
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        manager.setPrimaryClip(ClipData.newPlainText("AVBox Source Health", text))
        Toast.makeText(context, R.string.debug_copied, Toast.LENGTH_SHORT).show()
    }

    override fun onCleared() {
        cancel()
        super.onCleared()
    }

    private fun finish(gen: Int) {
        if (gen != generation) return
        _state.update {
            it.copy(
                running = false,
                currentName = "",
                paused = false,
                finishedAt = System.currentTimeMillis(),
                summary = summarizeRows(it.rows, System.currentTimeMillis() - startedAt),
            )
        }
        appContext?.let(SourceHealthService::stop)
        persistCache()
    }

    private fun publish(row: HealthProbeResult, done: Int, total: Int) {
        rawRows.removeIf { it.key == row.key }
        rawRows.add(row)
        _state.update { st ->
            val rows = (st.rows.filter { it.key != row.key } + row.toUi()).sortedWith(
                compareBy({ it.status.ordinal }, { -it.latencyMs }, { it.name }),
            )
            st.copy(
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

    private fun checkableSources(): List<SourceBean> {
        val homeKey = runCatching { ApiConfig.get().homeSourceBean().key }.getOrNull()
        return ApiConfig.get().getSourceBeanList()
            .filter { it.key != "push_agent" && !it.api.orEmpty().trim().startsWith("custom_") }
            // hide=1 的线路不在列表展示，体检不列；首页源例外
            .filter { !it.isHidden() || it.key == homeKey }
    }
}
