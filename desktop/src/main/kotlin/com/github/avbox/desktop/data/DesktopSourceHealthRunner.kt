package com.github.avbox.desktop.data

import com.github.avbox.osc.bean.AbsSortXml
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.sourcedata.debug.HealthOutcome
import com.github.avbox.osc.sourcedata.debug.HealthProbeResult
import com.github.avbox.osc.sourcedata.debug.SourceHealthReport
import com.github.avbox.osc.sourcedata.debug.SourceRedactor
import com.github.avbox.osc.util.SourceHealthSettingsState
import com.github.avbox.osc.util.SourceSearchKeywords
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLException

/**
 * 桌面端批量体检执行器（与手机 `SourceHealthRunner` 同一套判据）：
 *
 * - 逐站点跑一次与生产一致的首页加载（[DesktopSourceClient.sorts]），能解析出分类才算可用；
 * - 分类为空不等于站点坏了：用通用关键词试搜一次，出影片即判为「仅搜索源」（SKIP）；
 * - 结论以权威采样写回 [DesktopSiteHealth]，首页与换源列表的标识同步刷新。
 *
 * 与手机端的差异：桌面端没有播放页概念，不做播放挂起。并发与超时读同一套体检设置
 * （[SourceHealthSettingsState]），动态 jar 源少量并发（会临时建引擎），接口源并发。
 */
class DesktopSourceHealthRunner(private val client: DesktopSourceClient) {

    @Volatile
    private var cancelled = false

    /** 取消后不再把在途结论写回站点健康（避免“取消体检”之后状态又被改）。 */
    fun cancel() {
        cancelled = true
    }

    /** 并发扫描，每完成一个回调一次；顺序不保证，由调用方排序。 */
    suspend fun run(
        beans: List<SourceBean>,
        timeoutMs: Long = SourceHealthSettingsState.timeoutSeconds * 1000L,
        onProgress: (HealthProbeResult, Int, Int) -> Unit,
    ): List<HealthProbeResult> {
        cancelled = false
        // 并发取自体检设置（源诊断面板滑杆）：开跑时读一次，跑动中改值下次生效
        val httpSlots = Semaphore(SourceHealthSettingsState.threads)
        val spiderSlots = Semaphore(SourceHealthSettingsState.spiderThreads)
        // 体检期间让闲时补查让路：同一个站点不要被两条链路各探一次
        DesktopSiteHealth.beginBatch()
        return try {
            coroutineScope {
                val total = beans.size
                val done = AtomicInteger()
                // 接口源先跑（快、不建引擎），jar 源排在后面逐个加载
                beans.sortedBy { if (it.type == TYPE_SPIDER) 1 else 0 }.map { bean ->
                    async(Dispatchers.IO) {
                        val slot = if (bean.type == TYPE_SPIDER) spiderSlots else httpSlots
                        slot.withPermit {
                            val row = probe(bean, timeoutMs)
                            onProgress(row, done.incrementAndGet(), total)
                            row
                        }
                    }
                }.awaitAll()
            }
        } finally {
            DesktopSiteHealth.endBatch()
        }
    }

    private suspend fun probe(bean: SourceBean, timeoutMs: Long): HealthProbeResult {
        val started = System.currentTimeMillis()
        val key = bean.key.orEmpty()
        val name = bean.name.orEmpty().ifBlank { key }
        val engine = DesktopSourceDebugger.describeEngine(bean)
        skipReason(bean)?.let { reason ->
            return HealthProbeResult(
                key = key,
                name = name,
                engine = engine,
                type = bean.type,
                outcome = HealthOutcome.SKIP,
                latencyMs = 0,
                detail = reason,
            )
        }
        // Python 源的首轮要先下载并启动 .py 脚本、再发首页请求：单站超时不能低于桥内部的
        // 请求超时（20s），否则脚本还没返回就被判死，看起来像「体检不支持 py 源」。
        val budget = if (client.isPythonSource(bean)) maxOf(timeoutMs, PY_MIN_TIMEOUT_MS) else timeoutMs
        // 没网时逐个去探只会得到一串失败，还会把整份订阅标红：直接跳过，等有网再检
        if (!DesktopSiteHealth.isOnline()) {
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
            val outcome = probeSorts(bean, budget) ?: throw HealthTimeout(budget)
            when (outcome) {
                is DesktopSourceClient.Outcome.Ok -> {
                    classes = outcome.value.classes?.sortList?.size ?: 0
                    videos = outcome.value.list?.videoList?.size ?: 0
                }
                is DesktopSourceClient.Outcome.Err -> error = outcome.message
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            error = describeError(t)
        }

        var searchWorks = false
        if (error == null && classes <= 0) {
            // 无分类不等于站点坏了：先试搜，搜得到才算“仅搜索源”
            searchWorks = verifySearch(bean, budget)
            if (!searchWorks) error = "分类为空且搜索无结果"
        }
        // `client.sorts` 内部会吞掉取消异常并以 Err 返回，超时在这里还原成可读文案
        if (error != null) error = readableError(error.orEmpty())

        val latency = System.currentTimeMillis() - started
        val outcome = SourceHealthReport.classify(
            hasError = error != null,
            hasClasses = classes > 0,
            searchWorks = searchWorks,
            latencyMs = latency,
        )
        if (!cancelled) {
            when (outcome) {
                HealthOutcome.FAIL -> DesktopSiteHealth.recordManual(key, ok = false, latency)
                HealthOutcome.SKIP -> DesktopSiteHealth.recordNoListCheck(key, latency)
                else -> DesktopSiteHealth.recordManual(key, ok = true, latency)
            }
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
            detail = SourceRedactor.redact(detail).take(600),
        )
    }

    /**
     * 首轮加载 + 单站超时。接口源的 HTTP 走可取消的 OkHttp 通道，协程超时就能掐断；
     * jar / py 的 `homeContent` 是阻塞调用，协程取消要等它自己超时（常 30s+），
     * 所以放到独立线程里 `Future.get(timeout)`，超时后中断线程并让 spider 放弃请求
     * （与手机 `SourceHealthRunner.Call` 同一套做法）。
     */
    private suspend fun probeSorts(
        bean: SourceBean,
        timeoutMs: Long,
    ): DesktopSourceClient.Outcome<AbsSortXml>? {
        if (bean.type != TYPE_SPIDER) {
            return withTimeoutOrNull(timeoutMs) { client.sorts(bean, recordHealth = false) }
        }
        return withContext(Dispatchers.IO) {
            val executor = Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "desktop-health").apply { isDaemon = true }
            }
            val future = executor.submit(
                Callable { runBlocking { client.sorts(bean, recordHealth = false) } },
            )
            try {
                future.get(timeoutMs, TimeUnit.MILLISECONDS)
            } catch (e: TimeoutException) {
                future.cancel(true)
                runCatching { client.jarSpider(bean)?.cancelByTag() }
                null
            } catch (e: ExecutionException) {
                throw e.cause ?: e
            } finally {
                executor.shutdownNow()
            }
        }
    }

    /** 试搜验证：分类为空的站点用通用关键词各搜一次，任何一个能解析出影片就算可用。 */
    private suspend fun verifySearch(bean: SourceBean, timeoutMs: Long): Boolean {
        val budget = minOf(timeoutMs, SourceSearchKeywords.TIMEOUT_MS)
        val attempts = minOf(SourceSearchKeywords.MAX_ATTEMPTS, SourceSearchKeywords.CANDIDATES.size)
        for (index in 0 until attempts) {
            val outcome = withTimeoutOrNull(budget) {
                client.search(bean, SourceSearchKeywords.CANDIDATES[index])
            } ?: continue
            if (outcome is DesktopSourceClient.Outcome.Ok &&
                !outcome.value?.movie?.videoList.isNullOrEmpty()
            ) {
                return true
            }
        }
        return false
    }

    /**
     * 协程超时被上游吞掉后只剩一句英文消息，这里换成本地文案。
     *
     * 不带「上限 15s」这类数字：jar 源的 `homeContent` 是阻塞调用，协程取消打不断，
     * 实际耗时会超过阈值（行上展示的是真实毫秒数），写死期限会和它自相矛盾。
     */
    private fun readableError(message: String): String =
        if (message.contains("Timed out waiting", ignoreCase = true)) "请求超时（源站未响应）" else message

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

    /** 不参与体检的站点：控制类/占位源、缺失 key/api、以及桌面端跑不起来的源类型。 */
    private fun skipReason(bean: SourceBean): String? {
        val api = bean.api.orEmpty().trim()
        return when {
            bean.key.isNullOrEmpty() -> "缺少 key"
            api.isEmpty() -> "缺少 api"
            api.startsWith("custom_") -> "控制类源，不参与体检"
            bean.key == "push_agent" -> "推送占位源，不参与体检"
            bean.type !in CHECKABLE_TYPES -> "不支持的类型（type=${bean.type}）"
            // py 桥不可用时逐个去探只会得到一串失败：整批跳过，把原因挂在行上等环境修好再检
            client.isPythonSource(bean) && !client.pyBridgeReady() ->
                "桌面端不支持：" + client.unsupportedReason(bean)
            !client.supports(bean) -> "桌面端不支持：" + client.unsupportedReason(bean)
            else -> null
        }
    }

    private class HealthTimeout(timeoutMs: Long) : IllegalStateException("超时（${timeoutMs}ms）")

    companion object {
        private const val TYPE_SPIDER = 3
        private val CHECKABLE_TYPES = setOf(0, 1, 3, 4)

        /** Python 源的单站超时下限：高于桥内部 20s 请求超时，留出脚本启动余量。 */
        private const val PY_MIN_TIMEOUT_MS = 25_000L
    }
}
