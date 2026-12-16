package com.github.avbox.osc.api

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.github.avbox.osc.bean.SiteHealth
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.data.PlaybackPorts
import com.github.avbox.osc.util.AppContextHolder
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.SourceBodyCheck
import com.github.avbox.osc.util.SourceSearchKeywords
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.KVKeys
import com.github.avbox.osc.net.HttpClients
import com.github.avbox.osc.util.net.Http
import com.github.avbox.osc.util.net.HttpRequest
import com.github.avbox.osc.util.net.NetLog
import com.github.catvod.crawler.Spider
import com.github.catvod.crawler.SpiderNull
import com.github.catvod.crawler.SpiderReaper
import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * 站点健康状态。状态只来自三类真实采样：
 *  1. 站点被实际使用时（首页 / 列表 / 搜索 / 详情 / API 源请求）记录成功与耗时；
 *  2. 播放结果（起播耗时、取流失败、播放超时）；
 *  3. 闲时对最近没被用过的站点做一次低优先级 `homeContent(true)` 补查。
 *
 * 移除静态检查：本地文件在不在，不能代表站点可用。
 * 结果用 Gson JSON 存 KV，UI 通过 [results] 只读观察，不提供任何手动检测入口。
 */
object SiteHealthChecker {

    /** 成功且 <=8s 为良好，>8s 为偏慢。慢不再等于异常，避免慢站点被误标红。 */
    const val GOOD_MAX_MS = 8_000L
    /** 连续失败达到该次数才判异常；单次失败（搜索抖动/偶发空数据）只降偏慢。 */
    private const val BAD_AFTER_FAILS = 2

    private const val PROBE_TIMEOUT_MS = 20_000L
    private const val TYPE_XML_API = 0
    private const val TYPE_JSON_API = 1
    private const val TYPE_SPIDER = 3
    private const val TYPE_EXTENDED_API = 4
    private const val IDLE_START_DELAY_MS = 10_000L
    private const val IDLE_RECHECK_MS = 60_000L
    private const val FOREGROUND_ROUND_DELAY_MS = 3_000L
    private const val IDLE_MIN_GAP_MS = 30_000L
    /** 良好状态 30 分钟内不重复探测；异常/偏慢 5 分钟复检，能较快纠正偶发误判。 */
    private const val IDLE_FRESH_MS = 30L * 60 * 1000
    private const val PROBLEM_FRESH_MS = 5L * 60 * 1000
    private const val IDLE_QUIET_MS = 12_000L
    /** 网络可用性缓存：批量体检每个站点都要问一次，避免反复跨进程查询 ConnectivityService。 */
    private const val ONLINE_CACHE_MS = 5_000L
    private const val IDLE_GAP_MS = 1_000L
    private const val IDLE_BATCH_SIZE = 10
    private const val IDLE_ROUND_BUDGET_MS = 45_000L
    private const val SEARCH_VERIFY_TIMEOUT_MS = SourceSearchKeywords.TIMEOUT_MS
    private val SEARCH_KEYWORDS = SourceSearchKeywords.CANDIDATES

    private val gson = GsonBuilder()
        .registerTypeAdapter(SiteHealth.State::class.java, SiteHealth.StateAdapter)
        .create()

    private val _results: MutableStateFlow<Map<String, SiteHealth>> by lazy {
        MutableStateFlow(loadRaw())
    }
    val results: StateFlow<Map<String, SiteHealth>> by lazy { _results.asStateFlow() }

    private val generation = AtomicInteger()
    private val idleScheduled = AtomicBoolean(false)
    private val idleRunning = AtomicBoolean(false)
    private val roundExecutor: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "site-health-round").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }
    }

    private val refreshExecutor: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "site-health-refresh").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }
    }
    private val probeExecutor: ExecutorService = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "site-health-probe").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }
    }

    private val foreground = AtomicBoolean(false)

    private val lifecycleBound = AtomicBoolean(false)

    @Volatile
    private var lastUseAt = 0L

    @Volatile
    private var lastRoundStartedAt = 0L

    /** 连续失败计数：成功清零。只在连续失败时判异常，避免偶发抖动误报。 */
    private val failCounts = ConcurrentHashMap<String, Int>()

    /** 当前在跑的补查；真实使用到来时立刻取消，保证内容加载/播放优先。 */
    private val activeProbe = AtomicReference<ProbeCall?>()

    /** 正在跑的主动体检数量（可能短暂重叠）。>0 时闲时补查让路，避免同一站点被两条链路同时探测。 */
    private val batchCount = AtomicInteger()

    @Volatile
    private var onlineCheckedAt = 0L

    @Volatile
    private var online = true

    /** 写结果的互斥：并发体检完成时刻接近，读-改-写会互相覆盖丢更新。 */
    private val recordLock = Any()

    /**
     * 设备当前是否有可用网络。没网时所有失败都不该算到站点头上（否则一次断网会把整份订阅标红），
     * 所以记录失败前先看这里；取不到 Context（极早期启动）时按有网处理，不阻断原有逻辑。
     */
    fun isOnline(): Boolean {
        val now = System.currentTimeMillis()
        if (now - onlineCheckedAt < ONLINE_CACHE_MS) return online
        val context = AppContextHolder.context()
        val result = if (context == null) {
            true
        } else {
            runCatching {
                val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                    ?: return@runCatching true
                val network = manager.activeNetwork ?: return@runCatching false
                manager.getNetworkCapabilities(network)
                    ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
            }.getOrDefault(true)
        }
        online = result
        onlineCheckedAt = now
        return result
    }

    /**
     * 主动体检开始/结束。体检期间暂停闲时补查与切源补查，并掐掉在跑的补查：
     * 否则同一站点会被体检和补查各请求一次，既慢又可能让两条链路的结论互相覆盖。
     */
    fun beginBatch() {
        batchCount.incrementAndGet()
        activeProbe.get()?.cancel()
    }

    fun endBatch() {
        batchCount.updateAndGet { count -> if (count > 0) count - 1 else 0 }
    }

    private fun batchRunning(): Boolean = batchCount.get() > 0

    fun bumpGeneration() {
        generation.incrementAndGet()
    }

    /** 应用启动后开始常驻低频补查；只在应用处于前台时真正探测。 */
    fun onAppLaunch() {
        bindLifecycle()
        if (!idleScheduled.compareAndSet(false, true)) return
        roundExecutor.scheduleWithFixedDelay(
            { runIdleRound() },
            IDLE_START_DELAY_MS,
            IDLE_RECHECK_MS,
            TimeUnit.MILLISECONDS,
        )
    }

    /** 自己订阅前后台，避免 base 反过来依赖 api（那会造出包循环）。 */
    private fun bindLifecycle() {
        if (!lifecycleBound.compareAndSet(false, true)) return
        runCatching {
            val owner = ProcessLifecycleOwner.get()
            owner.lifecycle.addObserver(object : DefaultLifecycleObserver {
                override fun onStart(source: LifecycleOwner) {
                    onForeground()
                }

                override fun onStop(source: LifecycleOwner) {
                    onBackground()
                }
            })
            if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) onForeground()
        }.onFailure { t ->
            AppLog.e("echo-site-health lifecycle bind failed: " + t.message)
        }
    }

    /** 回到前台：补一轮，让用户打开 App 就能看到较新的状态。 */
    fun onForeground() {
        foreground.set(true)
        roundExecutor.schedule(
            { runIdleRound() },
            FOREGROUND_ROUND_DELAY_MS,
            TimeUnit.MILLISECONDS,
        )
    }

    /** 切到后台：停止补查，避免后台耗电与流量。 */
    fun onBackground() {
        foreground.set(false)
    }

    /** 真实使用到来：记账并立刻掐掉在跑的补查，保证内容加载/播放优先。 */
    fun noteUse() {
        lastUseAt = System.currentTimeMillis()
        activeProbe.get()?.cancel()
    }

    /**
     * 切换到一个站点时，若状态已过期则安排一次低优先级补查。
     * 真实首页加载会先记录结果，执行时再判一次新鲜度即可避免重复请求。
     */
    fun ensureFresh(bean: SourceBean) {
        noteUse()
        // 体检自己在逐个站点取结论，切源补查再插一脚只会重复请求
        if (batchRunning()) return
        val key = bean.key ?: return
        if (key.isEmpty()) return
        refreshExecutor.schedule(
            {
                try {
                    if (!batchRunning() && !isFresh(key)) probe(bean)
                } catch (t: Throwable) {
                    AppLog.e("echo-site-health switch probe failed: " + t.message)
                }
            },
            1L,
            TimeUnit.SECONDS,
        )
    }

    /** 包住一次 spider 调用，用真实结果更新站点状态；不改变原有异常语义。 */
    fun <T> track(
        key: String?,
        spider: Spider?,
        emptyIsBad: Boolean = true,
        authoritative: Boolean = false,
        op: String = "",
        block: () -> T,
    ): T {
        if (key.isNullOrEmpty()) return SpiderReaper.track(spider, block)
        noteUse()
        val name = sourceName(key)
        val start = System.nanoTime()
        return try {
            val value = NetLog.withSite(key, name) { SpiderReaper.track(spider, block) }
            val cost = elapsed(start)
            record(key, !emptyIsBad || !isBlank(value), cost, SiteHealth.VIA_USE, authoritative)
            logSiteEvent(op, key, name, !emptyIsBad || !isBlank(value), cost, value, null)
            value
        } catch (e: CancellationException) {
            // 用户取消（例如取消搜索）不代表站点异常
            throw e
        } catch (t: Throwable) {
            val cost = elapsed(start)
            record(key, ok = false, cost, SiteHealth.VIA_USE)
            logSiteEvent(op, key, name, false, cost, null, t)
            throw t
        }
    }

    /**
     * 包住一次挂起调用（HTTP 类站点），语义同 [track]。
     * [validate] 用于判定业务结果是否有效：默认非空即可，分类加载等场景可传入更严格的条件
     * （例如必须解析出有效分类），避免「接口通了但分类是空的」被误判为良好。
     *
     * 注意：这里不用 [NetLog.withSite] 包 [block] —— 挂起函数恢复时可能换线程，
     * ThreadLocal 会留在原线程上串味；站点归属由 [HttpRequest.site] 在请求上显式带上。
     */
    suspend fun <T> observe(
        key: String?,
        emptyIsBad: Boolean = true,
        validate: (T) -> Boolean = { !isBlank(it) },
        authoritative: Boolean = false,
        op: String = "",
        block: suspend () -> T,
    ): T {
        if (key.isNullOrEmpty()) return block()
        noteUse()
        val name = sourceName(key)
        val start = System.nanoTime()
        return try {
            val value = block()
            val cost = elapsed(start)
            val ok = !emptyIsBad || validate(value)
            record(key, ok, cost, SiteHealth.VIA_USE, authoritative)
            logSiteEvent(op, key, name, ok, cost, value, null)
            value
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            val cost = elapsed(start)
            record(key, ok = false, cost, SiteHealth.VIA_USE)
            logSiteEvent(op, key, name, false, cost, null, t)
            throw t
        }
    }

    /**
     * 播放侧采样。起播成功按耗时分档，播放失败/超时降为偏慢：
     * 单部影片的问题不足以把整个站点标为异常，所以这里最低只到 SLOW。
     * 另外不允许一次播放成功把已被接口判为异常的站点洗回良好。
     */
    fun recordPlayback(key: String?, ok: Boolean, latencyMs: Long) {
        if (key.isNullOrEmpty()) return
        // 没网时的播放失败是设备问题，不是站点问题
        if (!ok && !isOnline()) return
        val state = when {
            !ok -> SiteHealth.State.SLOW
            latencyMs <= GOOD_MAX_MS -> SiteHealth.State.GOOD
            else -> SiteHealth.State.SLOW
        }
        // 分类是硬指标：接口已判异常/偏慢（含空分类）的站点，不因一次播放成功被洗回良好。
        val current = _results.value[key]?.state
        if (state == SiteHealth.State.GOOD &&
            (current == SiteHealth.State.BAD || current == SiteHealth.State.SLOW)) return
        recordState(key, state, latencyMs.coerceAtLeast(0L), SiteHealth.VIA_PLAY)
        val level = when {
            !ok -> NetLog.LEVEL_ERROR
            latencyMs > GOOD_MAX_MS -> NetLog.LEVEL_WARN
            else -> NetLog.LEVEL_INFO
        }
        NetLog.event(
            NetLog.TAG_PLAYER,
            if (ok) "起播 · " + latencyMs + "ms" else "播放失败",
            level,
            key,
            sourceName(key),
        )
    }

    /**
     * 主动体检结论：单次结论即可定档，失败直接判异常（不等连续两次），
     * 避免「体检说失败、首页线路标识还显示偏慢」的不一致。
     */
    fun recordManualCheck(key: String?, ok: Boolean, latencyMs: Long) {
        if (key.isNullOrEmpty()) return
        if (!ok && !isOnline()) return
        failCounts[key] = 0
        val state = when {
            !ok -> SiteHealth.State.BAD
            latencyMs > GOOD_MAX_MS -> SiteHealth.State.SLOW
            else -> SiteHealth.State.GOOD
        }
        recordState(key, state, latencyMs.coerceAtLeast(0L), SiteHealth.VIA_IDLE)
    }

    /**
     * 首页能解析但没有分类：站点可能只实现搜索（列表不可用），
     * 不当成“异常”标红，单独记 NO_LIST。
     */
    fun recordNoListCheck(key: String?, latencyMs: Long) {
        if (key.isNullOrEmpty()) return
        failCounts[key] = 0
        recordState(key, SiteHealth.State.NO_LIST, latencyMs.coerceAtLeast(0L), SiteHealth.VIA_IDLE)
    }

    fun clearResults() {
        KV.delete(KVKeys.SITE_HEALTH_RESULTS)
        KV.delete(KVKeys.SITE_HEALTH_CHECKED_AT)
        KV.delete(KVKeys.SITE_HEALTH_IDLE_LAST_AT)
        failCounts.clear()
        _results.value = emptyMap()
    }

    private fun runIdleRound() {
        if (!idleRunning.compareAndSet(false, true)) return
        val startedAt = System.currentTimeMillis()
        if (startedAt - lastRoundStartedAt < IDLE_MIN_GAP_MS) {
            idleRunning.set(false)
            return
        }
        lastRoundStartedAt = startedAt
        val gen = generation.get()
        try {
            if (!isIdle()) return
            // 正在体检或设备没网：本轮补查没有意义，也别把失败记到站点头上
            if (batchRunning() || !isOnline()) return
            val beans = staleBeans()
            if (beans.isEmpty()) {
                KV.put(KVKeys.SITE_HEALTH_IDLE_LAST_AT, System.currentTimeMillis())
                return
            }
            for (bean in beans) {
                if (gen != generation.get()) return
                // 用户在操作、有播放页或播放会话时立刻停，不打断真实使用
                if (!isIdle()) return
                if (batchRunning() || !isOnline()) return
                if (System.currentTimeMillis() - startedAt > IDLE_ROUND_BUDGET_MS) return
                probe(bean)
                Thread.sleep(IDLE_GAP_MS)
            }
            KV.put(KVKeys.SITE_HEALTH_IDLE_LAST_AT, System.currentTimeMillis())
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (t: Throwable) {
            AppLog.e("echo-site-health idle round failed: " + t.message)
        } finally {
            idleRunning.set(false)
        }
    }

    /** 闲时判定：正在播放或有页面附着时不打扰；最近有真实使用则让路。 */
    private fun isIdle(): Boolean {
        if (!foreground.get()) return false
        if (PlaybackPorts.ports?.hasAttachedPage() == true) return false
        // 后台/画中画播放时也停：不让补查抢带宽，也不动 proxy 正在用的 spider 路由
        if (PlaybackPorts.ports?.isPlaybackActive() == true) return false
        return System.currentTimeMillis() - lastUseAt >= IDLE_QUIET_MS
    }

    /** 待补查站点：当前首页源优先，其余按上次检测时间从旧到新。 */
    private fun staleBeans(): List<SourceBean> {
        val now = System.currentTimeMillis()
        val homeKey = runCatching { ApiConfig.get().homeSourceBean().key }.getOrNull()
        return ApiConfig.get().getSourceBeanList()
            .filter { !it.key.isNullOrEmpty() && !isControl(it) }
            // 隐藏线路（hide=1）不出现在列表里，状态没人看，不补查；首页源例外
            .filter { !it.isHidden() || it.key == homeKey }
            .filter { isStale(it.key.orEmpty(), now) }
            // 不为补查新建 JS/Python 引擎：没加载过的 spider 源交给真实使用
            .filter { it.type != TYPE_SPIDER || runCatching { ApiConfig.get().isEngineLoaded(it) }.getOrDefault(false) }
            .sortedWith(
                compareBy(
                    { it.key != homeKey },
                    { _results.value[it.key]?.checkedAt ?: 0L },
                ),
            )
            .take(IDLE_BATCH_SIZE)
    }

    private fun isStale(key: String, now: Long): Boolean {
        val health = _results.value[key] ?: return true
        val freshMs = when (health.state) {
            SiteHealth.State.BAD, SiteHealth.State.SLOW -> PROBLEM_FRESH_MS
            else -> IDLE_FRESH_MS
        }
        return health.checkedAt <= 0L || now - health.checkedAt >= freshMs
    }

    private fun isFresh(key: String): Boolean = !isStale(key, System.currentTimeMillis())

    /** 一次真实补查；Future 超时隔离，避免坏站点长期占住闲时线程。 */
    private fun probe(bean: SourceBean) {
        val key = bean.key ?: return
        val gen = generation.get()
        val call = ProbeCall()
        activeProbe.set(call)
        val task: Future<ProbeResult?> = probeExecutor.submit(Callable {
            when (bean.type) {
                TYPE_SPIDER -> probeSpider(bean, call)
                TYPE_XML_API -> probeHttp(bean, xml = true, extended = false)
                TYPE_JSON_API -> probeHttp(bean, xml = false, extended = false)
                TYPE_EXTENDED_API -> probeHttp(bean, xml = false, extended = true)
                else -> null
            }
        })
        call.future = task
        try {
            val result = task.get(PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            if (result != null && gen == generation.get()) {
                if (result.ok) {
                    record(key, true, result.latencyMs, SiteHealth.VIA_IDLE, authoritative = true)
                } else if (searchWorks(bean)) {
                    // 有响应但没分类、搜索可用：只供搜索的站点，不标红
                    recordNoListCheck(key, result.latencyMs)
                } else {
                    record(key, false, PROBE_TIMEOUT_MS, SiteHealth.VIA_IDLE)
                }
            }
        } catch (e: CancellationException) {
            // 被真实使用抢占：本次结果作废，不写状态
        } catch (e: TimeoutException) {
            task.cancel(true)
            if (gen == generation.get()) record(key, false, PROBE_TIMEOUT_MS, SiteHealth.VIA_IDLE)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (t: Throwable) {
            if (gen == generation.get()) record(key, false, PROBE_TIMEOUT_MS, SiteHealth.VIA_IDLE)
        } finally {
            activeProbe.compareAndSet(call, null)
        }
    }

    /** 单次补查句柄：取消时中断线程并让 spider 放弃请求。 */
    private class ProbeCall {

        @Volatile
        var future: Future<*>? = null

        @Volatile
        var spider: Spider? = null

        fun cancel() {
            future?.cancel(true)
            try {
                spider?.cancelByTag()
            } catch (t: Throwable) {
                AppLog.d("echo-site-health", "cancel probe failed: " + t.message)
            }
        }
    }

    private fun probeSpider(bean: SourceBean, call: ProbeCall): ProbeResult? {
        val start = System.nanoTime()
        val spider = ApiConfig.get().getCSP(bean)
        call.spider = spider
        // SpiderNull = 引擎脚本/jar 没起来，不能当成站点不可用
        if (spider is SpiderNull) return null
        // 与真实首页加载保持一致：分类是硬指标，必须解析出有效分类才算可用
        val body = NetLog.withSite(bean.key, bean.name) {
            SpiderReaper.track(spider) { spider.homeContent(true) }
        }
        return ProbeResult(SourceBodyCheck.hasJsonClasses(body), elapsed(start))
    }

    /** 试搜确认：无分类的站点用两个通用关键词各搜一次，能出影片才算“仅搜索”。 */
    private fun searchWorks(bean: SourceBean): Boolean {
        for (keyword in SEARCH_KEYWORDS) {
            val body = when (bean.type) {
                TYPE_SPIDER -> searchSpiderBody(bean, keyword)
                TYPE_XML_API, TYPE_JSON_API, TYPE_EXTENDED_API -> searchHttpBody(bean, keyword)
                else -> null
            } ?: continue
            if (SourceBodyCheck.hasVideoResults(body)) return true
        }
        return false
    }

    private fun searchSpiderBody(bean: SourceBean, keyword: String): String? {
        val key = bean.key ?: return null
        val holder = arrayOfNulls<Spider>(1)
        val future = probeExecutor.submit(Callable {
            val spider = ApiConfig.get().getCSP(bean)
            holder[0] = spider
            if (spider is SpiderNull) null
            else NetLog.withSite(bean.key, bean.name) {
                SpiderReaper.track(spider) { spider.searchContent(keyword, false) }
            }
        })
        return try {
            future.get(SEARCH_VERIFY_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (e: CancellationException) {
            null
        } catch (e: TimeoutException) {
            future.cancel(true)
            runCatching { holder[0]?.cancelByTag() }
            null
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            null
        } catch (t: Throwable) {
            AppLog.i("echo-site-health search failed: " + key + " " + t.message)
            null
        }
    }

    private fun searchHttpBody(bean: SourceBean, keyword: String): String? {
        val api = bean.api ?: return null
        val request: HttpRequest.() -> Unit = {
            site(bean.key, bean.name)
            for ((headerKey, headerValue) in bean.header.orEmpty()) headers(headerKey, headerValue)
            params("wd", keyword)
            if (bean.type == TYPE_JSON_API || bean.type == TYPE_EXTENDED_API) params("ac", "detail")
            if (bean.type == TYPE_EXTENDED_API) params("quick", "false")
        }
        val probeClient = runCatching { HttpClients.probeClient() }.getOrNull()
        return try {
            runBlocking {
                withTimeoutOrNull(SEARCH_VERIFY_TIMEOUT_MS) {
                    if (probeClient != null) Http.get(api, probeClient, request) else Http.get(api, request)
                }
            }
        } catch (t: Throwable) {
            null
        }
    }

    /** 接口类站点（type 0/1/4）没有 spider，补查直接取分类接口。 */
    private fun probeHttp(bean: SourceBean, xml: Boolean, extended: Boolean): ProbeResult {
        val start = System.nanoTime()
        val api = requireNotNull(bean.api) { "source api missing" }
        val request: HttpRequest.() -> Unit = {
            site(bean.key, bean.name)
            for ((headerKey, headerValue) in bean.header.orEmpty()) headers(headerKey, headerValue)
            if (extended) params("filter", "true")
        }
        val probeClient = runCatching { HttpClients.probeClient() }.getOrNull()
        val body = runBlocking {
            if (probeClient != null) Http.get(api, probeClient, request) else Http.get(api, request)
        }
        val ok = if (xml) SourceBodyCheck.hasXmlClasses(body) else SourceBodyCheck.hasJsonClasses(body)
        return ProbeResult(ok, elapsed(start))
    }

    private data class ProbeResult(val ok: Boolean, val latencyMs: Long)

    /**
     * [authoritative] 表示这次采样的是站点硬指标（首页分类 / 闲时补查）。
     * 只有权威来源能把已被判异常的站点恢复为良好；搜索、详情等旁路成功不得洗白。
     */
    private fun record(
        key: String,
        ok: Boolean,
        latencyMs: Long,
        via: String,
        authoritative: Boolean = false,
    ) {
        if (!ok) {
            // 断网/飞行模式下不记失败：这类失败与站点无关，记了会把整份订阅标红
            if (!isOnline()) return
            val fails = (failCounts[key] ?: 0) + 1
            failCounts[key] = fails
            // 单次失败只降偏慢；异常要连续失败才判，避免搜索偶发失败/空数据误报
            recordState(
                key,
                if (fails >= BAD_AFTER_FAILS) SiteHealth.State.BAD else SiteHealth.State.SLOW,
                latencyMs,
                via,
            )
        } else {
            failCounts[key] = 0
            val current = _results.value[key]?.state
            val state = when {
                latencyMs > GOOD_MAX_MS -> SiteHealth.State.SLOW
                !authoritative && (current == SiteHealth.State.BAD || current == SiteHealth.State.SLOW) -> SiteHealth.State.SLOW
                else -> SiteHealth.State.GOOD
            }
            recordState(key, state, latencyMs, via)
        }
    }

    private fun recordState(key: String, state: SiteHealth.State, latencyMs: Long, via: String) {
        synchronized(recordLock) {
            val now = System.currentTimeMillis()
            val next = HashMap(_results.value)
            next[key] = SiteHealth(key, state, latencyMs.coerceAtLeast(0L), now, via)
            _results.value = next
            KV.put(KVKeys.SITE_HEALTH_RESULTS, gson.toJson(next))
            KV.put(KVKeys.SITE_HEALTH_CHECKED_AT, now)
        }
    }

    private fun isBlank(value: Any?): Boolean {
        if (value == null) return true
        return value is CharSequence && value.isBlank()
    }

    private fun sourceName(key: String): String =
        runCatching { ApiConfig.get().getSource(key)?.name }.getOrNull().orEmpty()

    /**
     * 站点层日志：让面板能看出「哪个站点、做了什么、结果如何」。
     * [op] 为空时只更新健康状态、不写日志（例如 `SourceHelper.siteGet` 的内部请求，
     * 已经在网络层带上了站点归属，不必再刷一条事件）。
     */
    private fun logSiteEvent(
        op: String,
        key: String,
        name: String,
        ok: Boolean,
        costMs: Long,
        value: Any?,
        error: Throwable?,
    ) {
        if (op.isEmpty()) return
        val text = if (error != null) {
            op + "失败 · " + costMs + "ms · " + error.javaClass.simpleName +
                (error.message?.take(120)?.let { ": " + it } ?: "")
        } else {
            val size = (value as? CharSequence)?.length ?: -1
            op + (if (ok) "完成" else "返回空") + " · " + costMs + "ms" +
                (if (size >= 0) " · " + size + " 字节" else "")
        }
        val level = when {
            error != null -> NetLog.LEVEL_ERROR
            !ok -> NetLog.LEVEL_WARN
            else -> NetLog.LEVEL_INFO
        }
        NetLog.event(NetLog.TAG_SOURCE, text, level, key, name)
    }

    private fun elapsed(startNano: Long): Long =
        ((System.nanoTime() - startNano) / 1_000_000L).coerceAtLeast(0L)

    private fun isControl(bean: SourceBean): Boolean =
        bean.api.orEmpty().trim().startsWith("custom_")

    private fun loadRaw(): Map<String, SiteHealth> {
        val raw = KV.get(KVKeys.SITE_HEALTH_RESULTS, "")
        if (raw.isBlank()) return emptyMap()
        return try {
            val type = object : TypeToken<Map<String, SiteHealth>>() {}.type
            val decoded: Map<String, SiteHealth> = gson.fromJson(raw, type) ?: emptyMap()
            // 旧缓存是静态快扫产物（via 为空）；UNKNOWN 是不带颜色的空壳，丢掉后按过期重新补查
            decoded.filterValues {
                it.state != SiteHealth.State.UNKNOWN &&
                    (it.via == SiteHealth.VIA_USE || it.via == SiteHealth.VIA_PLAY || it.via == SiteHealth.VIA_IDLE)
            }
        } catch (t: Throwable) {
            AppLog.e("echo-site-health cache decode failed: " + t.message)
            emptyMap()
        }
    }
}
