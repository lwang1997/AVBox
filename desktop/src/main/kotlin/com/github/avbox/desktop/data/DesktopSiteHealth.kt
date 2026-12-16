package com.github.avbox.desktop.data

import com.github.avbox.osc.bean.SiteHealth
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.util.net.NetLog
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
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * 桌面端站点健康采样（对齐手机 `SiteHealthChecker` 的判定口径，只保留桌面需要的部分）：
 *
 * 1. 真实使用：每次首页分类请求（[DesktopSourceClient.sorts]）都会记录成功与耗时；
 * 2. 打开源抽屉时，对还没有采样数据的站点做一轮低并发补查；
 * 3. 用户主动体检（[DesktopSourceHealthRunner]）的结论是权威采样，单次即可定档。
 *
 * 与手机端一致：成功且 <=8s 为良好，成功但更慢为偏慢；连续两次失败才判异常，
 * 单次失败只降为偏慢。断网时任何失败都不记账（否则一次断网会把整份订阅标红）。
 * 结果只保存在内存中，桌面重启后重新采样。
 */
object DesktopSiteHealth {

    private const val GOOD_MAX_MS = 8_000L
    private const val PROBE_TIMEOUT_MS = 20_000L
    private const val PROBE_CONCURRENCY = 3

    /** 同一站点在补查窗口内不重复探测，避免反复开关抽屉打爆源站。 */
    private const val FRESH_MS = 5L * 60 * 1000

    private const val BAD_AFTER_FAILS = 2

    /** 网络可用性缓存：体检每个站点都要问一次，避免反复枚举网卡。 */
    private const val ONLINE_CACHE_MS = 5_000L

    private val _results = MutableStateFlow<Map<String, SiteHealth>>(emptyMap())
    val results: StateFlow<Map<String, SiteHealth>> = _results.asStateFlow()

    private val failCounts = ConcurrentHashMap<String, Int>()
    private val probing = AtomicBoolean(false)

    /** 正在跑的主动体检数量。>0 时闲时补查让路，避免同一站点被两条链路各探一次。 */
    private val batchCount = AtomicInteger()

    @Volatile
    private var onlineCheckedAt = 0L

    @Volatile
    private var online = true

    /**
     * 桌面端是否有可用网络：枚举非回环且已启用的网卡。
     * 取不到网卡列表（极少数受限环境）时按有网处理，不阻断原有逻辑。
     */
    fun isOnline(): Boolean {
        val now = System.currentTimeMillis()
        if (now - onlineCheckedAt < ONLINE_CACHE_MS) return online
        val result = runCatching {
            NetworkInterface.getNetworkInterfaces().toList().any { card ->
                card.isUp && !card.isLoopback && card.inetAddresses.toList().any { !it.isLoopbackAddress }
            }
        }.getOrDefault(true)
        online = result
        onlineCheckedAt = now
        return result
    }

    /** 主动体检开始/结束：期间闲时补查让路。 */
    fun beginBatch() {
        batchCount.incrementAndGet()
    }

    fun endBatch() {
        batchCount.updateAndGet { count -> if (count > 0) count - 1 else 0 }
    }

    private fun batchRunning(): Boolean = batchCount.get() > 0

    /** 记录一次真实请求结果。 */
    fun record(source: SourceBean, ok: Boolean, elapsedMs: Long, via: String = SiteHealth.VIA_USE) {
        val key = source.key ?: return
        if (!ok && !isOnline()) return
        val state = if (ok) {
            failCounts.remove(key)
            if (elapsedMs <= GOOD_MAX_MS) SiteHealth.State.GOOD else SiteHealth.State.SLOW
        } else {
            val count = (failCounts[key] ?: 0) + 1
            failCounts[key] = count
            if (count >= BAD_AFTER_FAILS) SiteHealth.State.BAD else SiteHealth.State.SLOW
        }
        write(key, state, elapsedMs, via)
        // 局域网日志：让桌面面板也能看出「哪个站点、首页/补查、结果如何」
        val label = if (via == SiteHealth.VIA_USE) "首页" else "补查"
        NetLog.event(
            NetLog.TAG_SOURCE,
            label + (if (ok) "完成" else "失败") + " · " + elapsedMs + "ms",
            if (ok) NetLog.LEVEL_INFO else NetLog.LEVEL_ERROR,
            key,
            source.name.orEmpty(),
        )
    }

    /**
     * 主动体检结论：单次结论即可定档，失败直接判异常（不等连续两次），
     * 避免「体检说失败、首页线路标识还显示偏慢」的不一致。
     */
    fun recordManual(key: String?, ok: Boolean, latencyMs: Long) {
        if (key.isNullOrEmpty()) return
        if (!ok && !isOnline()) return
        failCounts[key] = 0
        val state = when {
            !ok -> SiteHealth.State.BAD
            latencyMs > GOOD_MAX_MS -> SiteHealth.State.SLOW
            else -> SiteHealth.State.GOOD
        }
        write(key, state, latencyMs, SiteHealth.VIA_IDLE)
    }

    /** 首页能解析但没有分类：站点可能只实现搜索，不当成“异常”标红。 */
    fun recordNoListCheck(key: String?, latencyMs: Long) {
        if (key.isNullOrEmpty()) return
        failCounts[key] = 0
        write(key, SiteHealth.State.NO_LIST, latencyMs, SiteHealth.VIA_IDLE)
    }

    private fun write(key: String, state: SiteHealth.State, latencyMs: Long, via: String) {
        synchronized(this) {
            _results.value = _results.value + (
                key to SiteHealth(
                    key = key,
                    state = state,
                    latencyMs = latencyMs.coerceAtLeast(0L),
                    checkedAt = System.currentTimeMillis(),
                    via = via,
                )
                )
        }
    }

    /**
     * 打开源抽屉时触发：对没有近期采样、且桌面端能访问的站点并行补查。
     * 已经在跑、正在体检或没有待查站点时直接返回。
     */
    fun probe(
        scope: CoroutineScope,
        sources: List<SourceBean>,
        supports: (SourceBean) -> Boolean,
        force: Boolean = false,
        probe: suspend (SourceBean) -> Unit,
    ) {
        if (batchRunning()) return
        if (!probing.compareAndSet(false, true)) return
        val now = System.currentTimeMillis()
        val targets = sources.filter { bean ->
            val key = bean.key
            key != null && supports(bean) &&
                (force || _results.value[key]?.let { now - it.checkedAt > FRESH_MS } != false)
        }
        if (targets.isEmpty()) {
            probing.set(false)
            return
        }
        scope.launch(Dispatchers.IO) {
            try {
                val gate = Semaphore(PROBE_CONCURRENCY)
                coroutineScope {
                    targets.map { bean ->
                        async {
                            gate.withPermit {
                                // 体检开始后立刻让路：同一个站点不要被两条链路各探一次
                                if (batchRunning()) return@withPermit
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
            }
        }
    }
}
