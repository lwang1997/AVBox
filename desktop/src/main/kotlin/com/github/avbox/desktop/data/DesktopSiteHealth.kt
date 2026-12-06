package com.github.avbox.desktop.data

import com.github.avbox.osc.bean.SiteHealth
import com.github.avbox.osc.bean.SourceBean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 桌面端站点健康采样（对齐手机 `SiteHealthChecker` 的判定口径，只保留桌面需要的部分）：
 *
 * 1. 真实使用：每次首页分类请求（[DesktopSourceClient.sorts]）都会记录成功与耗时；
 * 2. 打开源抽屉时，对还没有采样数据的站点做一轮低并发补查。
 *
 * 与手机端一致：成功且 <=8s 为良好，成功但更慢为偏慢；连续两次失败才判异常，
 * 单次失败只降为偏慢。结果只保存在内存中，桌面重启后重新采样。
 */
object DesktopSiteHealth {

    private const val GOOD_MAX_MS = 8_000L
    private const val PROBE_TIMEOUT_MS = 20_000L
    private const val PROBE_CONCURRENCY = 3

    /** 同一站点在补查窗口内不重复探测，避免反复开关抽屉打爆源站。 */
    private const val FRESH_MS = 5L * 60 * 1000

    private const val BAD_AFTER_FAILS = 2

    private val _results = MutableStateFlow<Map<String, SiteHealth>>(emptyMap())
    val results: StateFlow<Map<String, SiteHealth>> = _results.asStateFlow()

    private val failCounts = ConcurrentHashMap<String, Int>()
    private val probing = AtomicBoolean(false)

    private val _isProbing = MutableStateFlow(false)
    /** 是否有补查/体检在跑（源工具页用）。 */
    val isProbing: StateFlow<Boolean> = _isProbing.asStateFlow()

    /** 记录一次真实请求结果。 */
    fun record(source: SourceBean, ok: Boolean, elapsedMs: Long, via: String = SiteHealth.VIA_USE) {
        val key = source.key ?: return
        val state = if (ok) {
            failCounts.remove(key)
            if (elapsedMs <= GOOD_MAX_MS) SiteHealth.State.GOOD else SiteHealth.State.SLOW
        } else {
            val count = (failCounts[key] ?: 0) + 1
            failCounts[key] = count
            if (count >= BAD_AFTER_FAILS) SiteHealth.State.BAD else SiteHealth.State.SLOW
        }
        _results.value = _results.value + (
            key to SiteHealth(
                key = key,
                state = state,
                latencyMs = elapsedMs,
                checkedAt = System.currentTimeMillis(),
                via = via,
            )
        )
    }

    /**
     * 打开源抽屉时触发：对没有近期采样、且桌面端能访问的站点并行补查。
     * 已经在跑或没有待查站点时直接返回。
     */
    fun probe(
        scope: CoroutineScope,
        sources: List<SourceBean>,
        supports: (SourceBean) -> Boolean,
        force: Boolean = false,
        probe: suspend (SourceBean) -> Unit,
    ) {
        if (!probing.compareAndSet(false, true)) return
        _isProbing.value = true
        val now = System.currentTimeMillis()
        val targets = sources.filter { bean ->
            val key = bean.key
            key != null && supports(bean) &&
                (force || _results.value[key]?.let { now - it.checkedAt > FRESH_MS } != false)
        }
        if (targets.isEmpty()) {
            probing.set(false)
            _isProbing.value = false
            return
        }
        scope.launch(Dispatchers.IO) {
            try {
                val gate = Semaphore(PROBE_CONCURRENCY)
                coroutineScope {
                    targets.map { bean ->
                        async {
                            gate.withPermit {
                                val ok = withTimeoutOrNull(PROBE_TIMEOUT_MS) {
                                    runCatching { probe(bean) }.isSuccess
                                } ?: false
                                if (!ok) {
                                    record(bean, false, PROBE_TIMEOUT_MS, SiteHealth.VIA_IDLE)
                                }
                            }
                        }
                    }.awaitAll()
                }
            } finally {
                probing.set(false)
                _isProbing.value = false
            }
        }
    }
}
