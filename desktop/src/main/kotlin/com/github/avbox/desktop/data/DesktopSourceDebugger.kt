package com.github.avbox.desktop.data

import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.sourcedata.SourceJsonParser
import com.github.avbox.osc.sourcedata.debug.SourceRedactor
import com.github.avbox.osc.util.AppLog
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.Locale

/** 源工具支持的动作（对应手机端 `DebugAction` 的桌面可用子集）。 */
enum class DesktopDebugAction { LOAD, HOME, CATEGORY, SEARCH, DETAIL, PLAY }

data class DesktopDebugRequest(
    val source: SourceBean,
    val action: DesktopDebugAction = DesktopDebugAction.LOAD,
    val tid: String = "",
    val page: Int = 1,
    val key: String = "",
    val ids: String = "",
    val flag: String = "",
    val id: String = "",
    val timeoutMs: Long = 20_000L,
)

data class DesktopDebugStep(val name: String, val elapsedMs: Long, val detail: String)

data class DesktopDebugResult(
    val ok: Boolean,
    val action: DesktopDebugAction,
    val engine: String,
    val raw: String?,
    val summary: String?,
    val error: String?,
    val steps: List<DesktopDebugStep>,
    val logExcerpt: String?,
    val finishedAt: Long,
)

/**
 * 桌面端单源调试执行器（对齐手机 `SourceDebugger` 的核心能力）。
 *
 * - 请求统一走 [DesktopSourceClient.rawCall]，与生产路径同一套地址/参数；
 * - 不写 KV、不投递生产 channel，只在内存里产出结果；
 * - 原文/摘要/错误/日志统一经 `SourceRedactor` 脱敏后再展示。
 */
object DesktopSourceDebugger {

    private val gson = Gson()

    fun parsePage(text: String): Int = text.trim().toIntOrNull()?.takeIf { it > 0 } ?: 1

    /** 与手机端同款引擎判定，附加 drpy2 / csp_ 等可读信息。 */
    fun describeEngine(source: SourceBean): String {
        val api = source.api.orEmpty()
        val ext = source.ext.orEmpty()
        return when {
            source.type == 0 -> "XML API"
            api.endsWith(".js") || api.contains(".js?") ->
                if (api.contains("drpy", true) || ext.contains("drpy", true)) "JS / drpy2" else "JS"
            api.contains(".py") -> "Python"
            api.contains("csp_") -> "Jar / csp_"
            api.startsWith("http://", true) || api.startsWith("https://", true) -> "API / Jar"
            else -> "Jar"
        }
    }

    suspend fun execute(
        client: DesktopSourceClient,
        request: DesktopDebugRequest,
    ): DesktopDebugResult = withContext(Dispatchers.IO) {
        val source = request.source
        val engine = describeEngine(source)
        val logBaseline = AppLog.snapshot().lastOrNull()?.time ?: 0L
        val steps = ArrayList<DesktopDebugStep>()
        var raw: String? = null
        var error: String? = null

        if (!client.supports(source)) {
            error = client.unsupportedReason(source)
        } else if (request.action == DesktopDebugAction.LOAD) {
            val t0 = System.currentTimeMillis()
            raw = buildLoadInfo(source, engine)
            steps += DesktopDebugStep("LOAD", System.currentTimeMillis() - t0, "engine=$engine")
        } else {
            val t0 = System.currentTimeMillis()
            try {
                val outcome = withTimeout(request.timeoutMs) {
                    client.rawCall(
                        source = source,
                        action = request.action,
                        tid = request.tid,
                        page = request.page,
                        key = request.key,
                        ids = request.ids,
                        flag = request.flag,
                        id = request.id,
                    )
                }
                steps += DesktopDebugStep(
                    "REQUEST",
                    System.currentTimeMillis() - t0,
                    "action=" + request.action.name,
                )
                when (outcome) {
                    is DesktopSourceClient.Outcome.Ok -> raw = outcome.value
                    is DesktopSourceClient.Outcome.Err -> error = outcome.message
                }
            } catch (e: TimeoutCancellationException) {
                error = "调用超时（${request.timeoutMs}ms）"
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                error = t.message ?: t.javaClass.simpleName
            }
        }

        val summary = if (error == null) {
            val t = System.currentTimeMillis()
            val text = summarize(request.action, raw, source)
            steps += DesktopDebugStep("PARSE", System.currentTimeMillis() - t, "summaryLen=" + text.length)
            text
        } else {
            null
        }

        DesktopDebugResult(
            ok = error == null,
            action = request.action,
            engine = engine,
            raw = raw?.let { SourceRedactor.redact(it) },
            summary = summary?.let { SourceRedactor.redact(it) },
            error = error?.let { SourceRedactor.redact(it) },
            steps = steps,
            logExcerpt = collectLogExcerpt(logBaseline),
            finishedAt = System.currentTimeMillis(),
        )
    }

    /** 导出用报告（已脱敏）。 */
    fun buildReport(request: DesktopDebugRequest, result: DesktopDebugResult): String {
        val bean = request.source
        return buildString {
            append("AVBox 源调试报告\n")
            append("时间：").append(formatTime(result.finishedAt)).append('\n')
            append("源：").append(bean.name.orEmpty()).append(" (").append(bean.key.orEmpty()).append(")\n")
            append("引擎：").append(result.engine).append('\n')
            append("动作：").append(result.action.name).append('\n')
            append("状态：").append(if (result.ok) "成功" else "失败").append('\n')
            append("配置：api=").append(bean.api.orEmpty())
                .append(" ext=").append(bean.ext.orEmpty())
                .append(" jar=").append(bean.jar.orEmpty()).append('\n')
            append("参数：tid=").append(request.tid)
                .append(" pg=").append(request.page)
                .append(" key=").append(request.key)
                .append(" ids=").append(request.ids)
                .append(" flag=").append(request.flag)
                .append(" id=").append(request.id).append('\n')
            append("步骤：").append(
                result.steps.joinToString(" | ") { "${it.name} ${it.elapsedMs}ms ${it.detail}" },
            ).append('\n')
            append("\n[原始返回]\n").append(result.raw ?: "(空)").append('\n')
            append("\n[解析摘要]\n").append(result.summary ?: "(空)").append('\n')
            if (result.error != null) append("\n[异常]\n").append(result.error).append('\n')
            if (result.logExcerpt != null) append("\n[日志摘录]\n").append(result.logExcerpt).append('\n')
        }
    }

    // ------------------------------------------------------------------

    private fun buildLoadInfo(source: SourceBean, engine: String): String = buildString {
        append("engine=").append(engine).append('\n')
        append("type=").append(source.type).append('\n')
        append("api=").append(source.api.orEmpty()).append('\n')
        append("ext=").append(source.ext.orEmpty()).append('\n')
        append("jar=").append(source.jar.orEmpty())
    }

    private fun summarize(
        action: DesktopDebugAction,
        raw: String?,
        source: SourceBean,
    ): String {
        if (raw.isNullOrBlank()) return "空返回"
        val text = raw.trim()
        return when (action) {
            DesktopDebugAction.LOAD -> text
            DesktopDebugAction.HOME, DesktopDebugAction.CATEGORY -> summarizeList(text, home = action == DesktopDebugAction.HOME)
            DesktopDebugAction.SEARCH, DesktopDebugAction.DETAIL -> summarizeList(text, home = false)
            DesktopDebugAction.PLAY -> summarizePlay(text)
        }
    }

    private fun summarizeList(text: String, home: Boolean): String {
        val sort = runCatching { SourceJsonParser.parseSort(gson, text) }.getOrNull()
            ?: DesktopXmlSourceParser.parseSort(text)
        val classes = sort?.classes?.sortList.orEmpty()
        val videos = sort?.list?.videoList.orEmpty()
        if (!home && classes.isEmpty() && videos.isEmpty()) {
            // 分类列表通常只有 list 字段，parseSort 也能解析；这里再兜一次 parseList
            val parsed = runCatching { SourceJsonParser.parseList(gson, text) }.getOrNull()
                ?: DesktopXmlSourceParser.parseList(text)
            val listVideos = parsed?.movie?.videoList.orEmpty()
            if (listVideos.isNotEmpty()) return describeVideos(listVideos)
        }
        if (classes.isEmpty() && videos.isEmpty()) return summarizeRaw(text)
        return buildString {
            if (classes.isNotEmpty()) {
                append("分类 ").append(classes.size).append(" 个：")
                append(classes.mapNotNull { it.name }.take(8).joinToString("、"))
                if (videos.isNotEmpty()) append('\n')
            }
            if (videos.isNotEmpty()) append(describeVideos(videos))
        }
    }

    private fun describeVideos(videos: List<com.github.avbox.osc.bean.Movie.Video>): String = buildString {
        append("影片 ").append(videos.size).append(" 条：")
        append(videos.mapNotNull { it.name }.take(8).joinToString("、"))
        val lines = videos.firstOrNull()?.urlBean?.infoList.orEmpty()
        if (lines.isNotEmpty()) {
            append('\n').append("线路 ").append(lines.size).append(" 条：")
            append(lines.mapNotNull { it.flag }.take(8).joinToString("、"))
        }
    }

    private fun summarizePlay(text: String): String {
        val obj = runCatching { JsonParser.parseString(text) }.getOrNull()
            ?.takeIf { it.isJsonObject }?.asJsonObject ?: return text.take(300)
        return buildString {
            val url = obj.str("url")
            val playUrl = obj.str("playUrl")
            if (url.isNotEmpty()) append("url=").append(url.take(160)).append('\n')
            if (playUrl.isNotEmpty()) append("playUrl=").append(playUrl.take(160)).append('\n')
            append("flag=").append(obj.str("flag"))
                .append(" parse=").append(obj.str("parse"))
                .append(" jx=").append(obj.str("jx"))
        }
    }

    private fun JsonObject.str(key: String): String =
        get(key)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()

    /** 无结构化结果时的轻量摘要（JSON list / class 或 XML 计数）。 */
    private fun summarizeRaw(text: String): String {
        runCatching { JsonParser.parseString(text) }.getOrNull()?.let { element ->
            if (element.isJsonObject) {
                val obj = element.asJsonObject
                obj.get("list")?.takeIf { it.isJsonArray }?.asJsonArray?.let { list ->
                    val names = (0 until minOf(list.size(), 8)).mapNotNull { i ->
                        runCatching { list[i].asJsonObject.get("vod_name")?.asString }.getOrNull()
                    }
                    return "影片 " + list.size() + " 条：" + names.joinToString("、")
                }
            }
        }
        return when {
            text.contains("<video") -> "XML 影片 " + count(text, "<video") + " 条"
            text.contains("<class") || text.contains("<sort") -> "XML 分类 " + count(text, "<sort") + " 个"
            else -> text.take(200)
        }
    }

    private fun count(text: String, token: String): Int {
        var n = 0
        var from = 0
        while (true) {
            val i = text.indexOf(token, from)
            if (i < 0) break
            n++
            from = i + token.length
        }
        return n
    }

    private fun collectLogExcerpt(baselineMs: Long): String? {
        val lines = AppLog.snapshot()
            .filter { it.time >= baselineMs && it.text.startsWith("echo-") }
            .takeLast(80)
            .map { "${it.level} ${it.text}" }
        if (lines.isEmpty()) return null
        return SourceRedactor.redact(lines.joinToString("\n"))
    }

    private fun formatTime(ms: Long): String =
        java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(java.util.Date(ms))
}
