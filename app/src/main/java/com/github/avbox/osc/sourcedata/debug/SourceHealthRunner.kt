package com.github.avbox.osc.sourcedata.debug

import com.github.avbox.osc.api.ApiConfig
import com.github.avbox.osc.api.SiteHealthChecker
import com.github.avbox.osc.data.PlaybackPorts
import com.github.avbox.osc.net.HttpClients
import com.github.avbox.osc.bean.AbsSortXml
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.sourcedata.PushDetailResolver
import com.github.avbox.osc.sourcedata.SourceChannel
import com.github.avbox.osc.sourcedata.SourceHelper
import com.github.avbox.osc.sourcedata.SourceResultParser
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.SourceHealthSettingsState
import com.github.avbox.osc.util.SourceSearchKeywords
import com.github.avbox.osc.util.net.Http
import com.github.avbox.osc.util.net.HttpRequest
import com.github.catvod.crawler.Spider
import com.github.catvod.crawler.SpiderNull
import com.github.catvod.crawler.SpiderReaper
import com.google.gson.Gson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLException

/**
 * 批量源体检执行器：按站点类型走与生产一致的首轮加载（spider 的 homeContent、HTTP 接口站点的
 * 分类请求），用「能否解析出分类」判可用，并把每次结果以权威采样写回 [SiteHealthChecker]。
 *
 * 与 SourceDebugger 的差异：这里只取分类/影片计数，不产出原始返回与日志，便于一次扫完全部站点。
 */
class SourceHealthRunner {

    private val gson = Gson()
    private val parser = SourceResultParser(
        gson,
        SourceChannel(),
        SourceChannel(),
        PushDetailResolver(gson, SourceChannel()),
    )
    private val extendCache = ConcurrentHashMap<String, String>()
    private val active = ConcurrentHashMap.newKeySet<Call>()

    /** 取消全部在跑的探测：中断 Future 并让 spider 放弃当前请求。 */
    fun cancel() {
        active.forEach { it.cancel() }
        active.clear()
    }

    /** 并发扫描，每完成一个回调一次；顺序不保证，由调用方排序。 */
    suspend fun run(
        beans: List<SourceBean>,
        timeoutMs: Long,
        onProgress: (HealthProbeResult, Int, Int) -> Unit,
        onPaused: (Boolean) -> Unit = {},
    ): List<HealthProbeResult> {
        // 并发取自体检设置（源诊断面板滑杆）：开跑时读一次，跑动中改值下次生效
        val httpSlots = Semaphore(SourceHealthSettingsState.threads)
        val spiderSlots = Semaphore(SourceHealthSettingsState.spiderThreads)
        // 体检期间让闲时补查/切源补查让路，同一个站点不要被两条链路各探一次
        SiteHealthChecker.beginBatch()
        return try {
            coroutineScope {
                val total = beans.size
                val done = AtomicInteger()
                // 接口源先跑（快、不建引擎），spider 源排在后面（会临时建引擎，少量并发）
                beans.sortedBy { if (it.type == TYPE_SPIDER) 1 else 0 }.map { bean ->
                    async(Dispatchers.IO) {
                        val slot = if (bean.type == TYPE_SPIDER) spiderSlots else httpSlots
                        slot.withPermit {
                            awaitPlaybackIdle(onPaused)
                            val row = probe(bean, timeoutMs)
                            onProgress(row, done.incrementAndGet(), total)
                            row
                        }
                    }
                }.awaitAll()
            }
        } finally {
            SiteHealthChecker.endBatch()
        }
    }

    /** 播放优先：有播放页或播放会话时挂起体检，播放结束后自动继续。 */
    private suspend fun awaitPlaybackIdle(onPaused: (Boolean) -> Unit) {
        if (!isPlaybackBusy()) return
        onPaused(true)
        while (isPlaybackBusy()) delay(PAUSE_POLL_MS)
        onPaused(false)
    }

    private fun isPlaybackBusy(): Boolean {
        val ports = PlaybackPorts.ports ?: return false
        // 不能看 currentVod：播放页退出后 controller 仍保留上一次的 vod，会把体检永久卡在暂停
        return runCatching { ports.hasAttachedPage() || ports.isPlaybackActive() }.getOrDefault(false)
    }

    private suspend fun probe(bean: SourceBean, timeoutMs: Long): HealthProbeResult {
        val started = System.currentTimeMillis()
        val key = bean.key.orEmpty()
        val name = bean.name.orEmpty().ifBlank { key }
        val engine = SourceDebugger.describeEngine(bean)
        skipReason(bean)?.let { reason ->
            return HealthProbeResult(key, name, engine, bean.type, HealthOutcome.SKIP, 0, detail = reason)
        }
        // 没网时逐个去探只会得到一串失败，还会把整份订阅标红：直接跳过，等有网再检
        if (!SiteHealthChecker.isOnline()) {
            return HealthProbeResult(
                key = key,
                name = name,
                engine = engine,
                type = bean.type,
                outcome = HealthOutcome.SKIP,
                latencyMs = 0,
                detail = "设备当前无网络，未检测",
            )
        }

        var classes = 0
        var videos = 0
        var error: String? = null
        try {
            val counts = if (bean.type == TYPE_SPIDER) {
                probeSpider(bean, timeoutMs)
            } else {
                probeHttp(bean, timeoutMs)
            }
            classes = counts.first
            videos = counts.second
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            error = describeError(t)
        }

        var searchWorks = false
        if (error == null && classes <= 0) {
            // 无分类不等于站点坏了：先试搜，搜得到才算“仅搜索源”
            searchWorks = verifySearch(bean, timeoutMs)
            if (!searchWorks) error = "分类为空且搜索无结果"
        }

        val latency = System.currentTimeMillis() - started
        val outcome = SourceHealthReport.classify(
            hasError = error != null,
            hasClasses = classes > 0,
            searchWorks = searchWorks,
            latencyMs = latency,
        )
        when (outcome) {
            HealthOutcome.FAIL -> SiteHealthChecker.recordManualCheck(bean.key, ok = false, latency)
            HealthOutcome.SKIP -> SiteHealthChecker.recordNoListCheck(bean.key, latency)
            else -> SiteHealthChecker.recordManualCheck(bean.key, ok = true, latency)
        }
        val detail = error ?: if (classes > 0) detailOf(classes, videos) else "无分类，搜索可用（仅搜索源）"
        return HealthProbeResult(
            key = key,
            name = name,
            engine = engine,
            type = bean.type,
            outcome = outcome,
            latencyMs = latency,
            classes = classes,
            videos = videos,
            detail = SourceDebugger.redact(detail).take(600),
        )
    }

    private suspend fun probeSpider(bean: SourceBean, timeoutMs: Long): Pair<Int, Int> =
        withContext(Dispatchers.IO) {
            val reused = runCatching { ApiConfig.get().isEngineLoaded(bean) }.getOrDefault(true)
            val call = Call()
            active.add(call)
            try {
                val result = call.run(timeoutMs, "echo--health--" + bean.key) {
                    val spider = ApiConfig.get().getCSP(bean)
                    call.bind(spider)
                    if (spider is SpiderNull) throw IllegalStateException("返回 SpiderNull（引擎脚本/jar 未就绪）")
                    SpiderReaper.track(spider) { spider.homeContent(true) }
                }
                if (result.timedOut) throw HealthTimeout(timeoutMs)
                result.error?.let { throw it }
                val raw = result.value ?: throw IllegalStateException("空返回")
                countsOf(parser.sortJson(null, raw) ?: parser.sortXml(null, raw))
            } finally {
                active.remove(call)
                if (!reused) releaseTemporaryEngine(bean)
            }
        }

    /**
     * 试搜验证：分类为空的站点用两个通用关键词各搜一次，任何一个能解析出影片就算可用。
     * 只用于体检（用户主动触发），闲时补查不做，避免后台额外请求。
     */
    private suspend fun verifySearch(bean: SourceBean, timeoutMs: Long): Boolean {
        val budget = minOf(timeoutMs, SEARCH_VERIFY_TIMEOUT_MS)
        for (index in 0 until minOf(SEARCH_ATTEMPTS, SEARCH_KEYWORDS.size)) {
            val keyword = SEARCH_KEYWORDS[index]
            val raw = when (bean.type) {
                TYPE_SPIDER -> searchSpider(bean, keyword, budget)
                TYPE_XML_API -> searchHttp(bean, keyword, budget)
                TYPE_JSON_API -> searchHttp(bean, keyword, budget)
                TYPE_EXTENDED_API -> searchHttp(bean, keyword, budget)
                else -> null
            } ?: continue
            if (countVideos(bean, raw) > 0) return true
        }
        return false
    }

    private fun searchSpider(bean: SourceBean, keyword: String, timeoutMs: Long): String? {
        val call = Call()
        active.add(call)
        try {
            val result = call.run(timeoutMs, "echo--health-search--" + bean.key) {
                val spider = ApiConfig.get().getCSP(bean)
                call.bind(spider)
                if (spider is SpiderNull) null else SpiderReaper.track(spider) { spider.searchContent(keyword, false) }
            }
            return if (result.timedOut) null else result.value
        } finally {
            active.remove(call)
        }
    }

    private suspend fun searchHttp(bean: SourceBean, keyword: String, timeoutMs: Long): String? {
        val api = bean.api ?: return null
        val extend = if (bean.type == TYPE_EXTENDED_API) {
            withContext(Dispatchers.IO) {
                runCatching {
                    SourceHelper.getFixUrl(extendCache, gson, bean.ext, bean.playTimeoutSeconds().toLong())
                }.getOrNull()
            }
        } else {
            null
        }
        val request: HttpRequest.() -> Unit = {
            site(bean.key, bean.name)
            for ((headerKey, headerValue) in bean.header.orEmpty()) headers(headerKey, headerValue)
            params("wd", keyword)
            if (bean.type == TYPE_JSON_API || bean.type == TYPE_EXTENDED_API) params("ac", "detail")
            if (bean.type == TYPE_EXTENDED_API) {
                params("quick", "false")
                if (!extend.isNullOrEmpty()) params("extend", extend)
            }
        }
        val probeClient = runCatching { HttpClients.probeClient() }.getOrNull()
        return try {
            withTimeoutOrNull(timeoutMs) {
                if (probeClient != null) {
                    Http.get(api, probeClient, request)
                } else {
                    SourceHelper.siteGet(bean, trackHealth = false, request)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            null
        }
    }

    private suspend fun countVideos(bean: SourceBean, raw: String?): Int {
        if (raw.isNullOrBlank()) return 0
        return try {
            val abs = if (bean.type == TYPE_XML_API) {
                parser.xml(null, raw, bean.key)
            } else {
                parser.json(null, raw, bean.key)
            }
            abs?.movie?.videoList?.size ?: 0
        } catch (t: Throwable) {
            0
        }
    }

    /** 体检临时拉起的引擎用完即释放，避免几十个 JS 上下文常驻。 */
    private fun releaseTemporaryEngine(bean: SourceBean) {
        val key = bean.key.orEmpty()
        if (key.isEmpty()) return
        val homeKey = runCatching { ApiConfig.get().homeSourceBean().key }.getOrNull()
        if (key == homeKey) return
        if (isPlaybackBusy()) return
        runCatching { ApiConfig.get().releaseTemporaryEngine(bean) }
    }

    private suspend fun probeHttp(bean: SourceBean, timeoutMs: Long): Pair<Int, Int> {
        val api = requireNotNull(bean.api) { "source api missing" }
        val extend = if (bean.type == TYPE_EXTENDED_API) {
            withContext(Dispatchers.IO) {
                runCatching {
                    SourceHelper.getFixUrl(extendCache, gson, bean.ext, bean.playTimeoutSeconds().toLong())
                }.getOrNull()
            }
        } else {
            null
        }
        val request: HttpRequest.() -> Unit = {
            site(bean.key, bean.name)
            for ((headerKey, headerValue) in bean.header.orEmpty()) headers(headerKey, headerValue)
            if (bean.type == TYPE_EXTENDED_API) {
                params("filter", "true")
                if (!extend.isNullOrEmpty()) params("extend", extend)
            }
        }
        val probeClient = runCatching { HttpClients.probeClient() }.getOrNull()
        val body = withTimeoutOrNull(timeoutMs) {
            if (probeClient != null) {
                Http.get(api, probeClient, request)
            } else {
                SourceHelper.siteGet(bean, trackHealth = false, request)
            }
        } ?: throw HealthTimeout(timeoutMs)
        val sort = if (bean.type == TYPE_XML_API) {
            parser.sortXml(null, body)
        } else {
            parser.sortJson(null, body)
        }
        return countsOf(sort)
    }

    private fun countsOf(sort: AbsSortXml?): Pair<Int, Int> = Pair(
        sort?.classes?.sortList?.size ?: 0,
        sort?.list?.videoList?.size ?: 0,
    )

    private fun detailOf(classes: Int, videos: Int): String = buildString {
        append("分类 ").append(classes).append(" 个")
        if (videos > 0) append(" · 影片 ").append(videos).append(" 条")
    }

    /** 把底层异常翻译成一眼能看懂的原因；原始消息保留在括号里便于排查。 */
    private fun describeError(t: Throwable): String {
        val label = when (t) {
            is SocketTimeoutException -> "网络超时"
            is UnknownHostException -> "域名解析失败"
            is ConnectException -> "连接失败"
            is SSLException -> "证书或 TLS 失败"
            is IOException -> "网络错误"
            else -> null
        }
        val message = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
        val text = when {
            label == null -> message
            message == label || message.contains(label) -> message
            else -> "$label（$message）"
        }
        return text.take(300)
    }

    private fun skipReason(bean: SourceBean): String? {
        val api = bean.api.orEmpty().trim()
        return when {
            bean.key.isNullOrEmpty() -> "缺少 key"
            api.isEmpty() -> "缺少 api"
            api.startsWith("custom_") -> "控制类源，不参与体检"
            bean.key == "push_agent" -> "推送占位源，不参与体检"
            bean.type !in CHECKABLE_TYPES -> "不支持的类型（type=${bean.type}）"
            else -> null
        }
    }

    private class HealthTimeout(timeoutMs: Long) : IllegalStateException("超时（${timeoutMs}ms）")

    private data class Bounded<T>(
        val value: T?,
        val error: Throwable?,
        val timedOut: Boolean,
    )

    /** 单次阻塞探测：Future + 超时，超时后中断并让 spider 放弃请求。 */
    private inner class Call {

        @Volatile
        private var executor: ExecutorService? = null

        @Volatile
        private var future: Future<*>? = null

        @Volatile
        private var spider: Spider? = null

        fun bind(spider: Spider?) {
            this.spider = spider
        }

        fun <T> run(timeoutMs: Long, tag: String, task: Callable<T>): Bounded<T> {
            val ex = Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "source-health").apply { isDaemon = true }
            }
            executor = ex
            return try {
                val f = ex.submit(task)
                future = f
                Bounded(f.get(timeoutMs, TimeUnit.MILLISECONDS), null, false)
            } catch (e: TimeoutException) {
                AppLog.i("$tag-timeout(${timeoutMs}ms)")
                future?.cancel(true)
                Bounded(null, null, true)
            } catch (e: ExecutionException) {
                Bounded(null, e.cause ?: e, false)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                Bounded(null, e, false)
            } finally {
                ex.shutdown()
                executor = null
                future = null
                spider = null
            }
        }

        fun cancel() {
            future?.cancel(true)
            executor?.shutdownNow()
            try {
                spider?.cancelByTag()
            } catch (t: Throwable) {
                AppLog.e("echo--health-cancel-failed: ${t.message}")
            }
        }
    }

    companion object {
        private const val SEARCH_VERIFY_TIMEOUT_MS = SourceSearchKeywords.TIMEOUT_MS
        private const val SEARCH_ATTEMPTS = SourceSearchKeywords.MAX_ATTEMPTS
        private val SEARCH_KEYWORDS = SourceSearchKeywords.CANDIDATES
        private const val PAUSE_POLL_MS = 1_000L
        private const val TYPE_XML_API = 0
        private const val TYPE_JSON_API = 1
        private const val TYPE_SPIDER = 3
        private const val TYPE_EXTENDED_API = 4
        private val CHECKABLE_TYPES = setOf(0, 1, 3, 4)
    }
}
