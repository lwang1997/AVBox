package com.github.avbox.osc.sourcedata.debug

import com.github.avbox.osc.api.ApiConfig
import com.github.avbox.osc.api.ConfigParser
import com.github.avbox.osc.bean.AbsXml
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.sourcedata.PushDetailResolver
import com.github.avbox.osc.sourcedata.SourceChannel
import com.github.avbox.osc.sourcedata.SourceResultParser
import com.github.avbox.osc.util.AppLog
import com.github.catvod.crawler.Spider
import com.github.catvod.crawler.SpiderNull
import com.github.catvod.crawler.SpiderReaper
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.function.Supplier

/**
 * 进程内源调试执行器。
 *
 * 设计约束（见 skill/review/source-debug-ide-plan-20261129.md）：
 * - 取 spider 统一走 ApiConfig.get().getCSP()，与生产路径一致；
 * - 用 SpiderReaper.track() 保活，但不调用 SiteHealthChecker.track()，不污染站点健康；
 * - 临时源只在内存构造 SourceBean，不写 KV / 生产配置；
 * - 结果原文与日志统一脱敏，复用 SpiderDebug 的敏感字段口径。
 */
class SourceDebugger {

    private val gson = Gson()
    private val searchChannel = SourceChannel<AbsXml?>()
    private val detailChannel = SourceChannel<AbsXml?>()
    private val parser = SourceResultParser(gson, searchChannel, detailChannel, PushDetailResolver(gson, detailChannel))

    /** 当前正在执行的调用句柄；取消时先 cancel future + spider.cancelByTag()。 */
    @Volatile
    private var activeCall: DebugCall? = null

    fun cancel() {
        activeCall?.cancel()
    }

    /** 执行一次调试，全部阻塞操作在 IO 线程。任何异常都汇总进 DebugResult，不向外抛。 */
    suspend fun execute(request: DebugRequest): DebugResult = withContext(Dispatchers.IO) {
        val steps = mutableListOf<DebugStep>()
        val logBaseline = AppLog.snapshot().lastOrNull()?.time ?: 0L
        var spider: Spider? = null
        var raw: String? = null
        var error: String? = null

        try {
            val t0 = System.currentTimeMillis()
            spider = ApiConfig.get().getCSP(request.source)
            steps += DebugStep("LOAD", System.currentTimeMillis() - t0, "engine=" + describeEngine(request.source))
            if (spider is SpiderNull) {
                error = "加载失败：返回 SpiderNull（引擎脚本/jar 未就绪或 api 无法识别）"
            }

            if (error == null && request.action == DebugAction.LOAD) {
                val bean = request.source
                raw = buildString {
                    append("engine=").append(describeEngine(request.source)).append('\n')
                    append("spider=").append(spider?.javaClass?.simpleName).append('\n')
                    append("api=").append(bean.api.orEmpty()).append('\n')
                    append("ext=").append(bean.ext.orEmpty()).append('\n')
                    append("jar=").append(bean.jar.orEmpty())
                }
            }

            if (error == null && request.action != DebugAction.LOAD) {
                val t1 = System.currentTimeMillis()
                val call = DebugCall()
                activeCall = call
                val outcome: Outcome<String?> = call.run(request.timeoutMs, "echo--debug--" + request.source.key, spider) {
                    SpiderReaper.track(spider) {
                        invoke(spider, request)
                    }
                }
                steps += DebugStep("INVOKE", System.currentTimeMillis() - t1, "action=" + request.action.name)
                when {
                    outcome.timedOut -> error = "调用超时（${request.timeoutMs}ms）"
                    outcome.error != null -> error = formatError(outcome.error)
                    else -> raw = outcome.value
                }
                activeCall = null
            }
        } catch (th: Throwable) {
            error = formatError(th)
        } finally {
            activeCall = null
        }

        val summary = if (error == null) {
            try {
                val t2 = System.currentTimeMillis()
                val text = summarize(request.action, raw, request.source.key.orEmpty())
                steps += DebugStep("PARSE", System.currentTimeMillis() - t2, "summaryLen=" + text.length)
                text
            } catch (th: Throwable) {
                steps += DebugStep("PARSE", 0, "失败：${th.javaClass.simpleName}")
                "解析失败，请查看原始返回"
            }
        } else {
            null
        }

        val logExcerpt = collectLogExcerpt(logBaseline)
        DebugResult(
            ok = error == null,
            action = request.action,
            engine = describeEngine(request.source),
            raw = raw?.let { redact(it) },
            parsedSummary = summary?.let { redact(it) },
            error = error?.let { redact(it) },
            steps = steps,
            logExcerpt = logExcerpt,
            finishedAt = System.currentTimeMillis(),
        )
    }

    /** 按 DebugAction 分派到 Spider 的真实方法，签名严格按 Spider.kt。 */
    private fun invoke(spider: Spider?, request: DebugRequest): String? {
        val sp = spider ?: return null
        return when (request.action) {
            DebugAction.LOAD -> describeEngine(request.source)
            DebugAction.HOME -> sp.homeContent(request.filter)
            DebugAction.HOME_VIDEO -> sp.homeVideoContent()
            DebugAction.CATEGORY -> sp.categoryContent(
                request.tid.ifEmpty { null },
                request.pg,
                request.filter,
                parseExtend(request.extend),
            )
            DebugAction.SEARCH -> sp.searchContent(request.key.ifEmpty { null }, request.quick, request.pg)
            DebugAction.DETAIL -> sp.detailContent(request.ids)
            DebugAction.PLAY -> sp.playerContent(request.flag.ifEmpty { null }, request.id, request.vipFlags)
            DebugAction.ACTION -> sp.action(request.actionArg)
        }
    }

    /** 解析摘要：列表/详情走 SourceResultParser（result 传 null，绝不投递生产 channel）；失败回退轻量摘要。 */
    private suspend fun summarize(action: DebugAction, raw: String?, sourceKey: String): String {
        if (raw.isNullOrBlank()) return "空返回"
        return when (action) {
            DebugAction.HOME, DebugAction.HOME_VIDEO, DebugAction.CATEGORY -> {
                val sort = parser.sortJson(null, raw) ?: parser.sortXml(null, raw)
                if (sort == null) {
                    summarizeRaw(action, raw)
                } else {
                    val sortList = sort.classes?.sortList.orEmpty()
                    val videos = sort.list?.videoList.orEmpty()
                    buildString {
                        if (sortList.isNotEmpty()) {
                            append("分类 ${sortList.size} 个：")
                            append(sortList.mapNotNull { it.name }.take(8).joinToString("、"))
                            append('\n')
                        }
                        if (videos.isNotEmpty()) {
                            append("影片 ${videos.size} 条：")
                            append(videos.mapNotNull { it.name }.take(8).joinToString("、"))
                        }
                        if (isEmpty()) append("解析成功但无分类/影片数据")
                    }
                }
            }
            DebugAction.SEARCH, DebugAction.DETAIL -> {
                val abs = parser.json(null, raw, sourceKey) ?: parser.xml(null, raw, sourceKey)
                val videos = abs?.movie?.videoList.orEmpty()
                if (abs == null) {
                    summarizeRaw(action, raw)
                } else {
                    buildString {
                        append("影片 ${videos.size} 条：")
                        append(videos.mapNotNull { it.name }.take(8).joinToString("、"))
                        if (!abs.msg.isNullOrBlank()) append("\nmsg=").append(abs.msg)
                    }
                }
            }
            else -> summarizeRaw(action, raw)
        }
    }

    private fun collectLogExcerpt(baselineMs: Long): String? {
        val lines = AppLog.snapshot()
            .filter { it.time >= baselineMs && it.text.startsWith("echo-") }
            .takeLast(80)
            .map { "${it.level} ${it.text}" }
        if (lines.isEmpty()) return null
        return redact(lines.joinToString("\n"))
    }

    companion object {

        /** 与 SpiderLoader.getCSP() 同款判定，附加 drpy2 / csp_ 等可读信息。 */
        @JvmStatic
        fun describeEngine(bean: SourceBean): String {
            val api = bean.api.orEmpty()
            val ext = bean.ext.orEmpty()
            return when {
                api.endsWith(".js") || api.contains(".js?") ->
                    if (api.contains("drpy", ignoreCase = true) || ext.contains("drpy", ignoreCase = true)) "JS / drpy2" else "JS"
                api.contains(".py") -> "Python"
                api.contains("csp_") -> "Jar / csp_"
                api.startsWith("http://", ignoreCase = true) || api.startsWith("https://", ignoreCase = true) -> "API / Jar"
                else -> "Jar"
            }
        }

        /** 逗号 / 中文逗号 / 空白 / 换行分隔，去空。 */
        @JvmStatic
        fun parseIds(text: String?): List<String> = splitList(text)

        @JvmStatic
        fun parseVipFlags(text: String?): List<String> = splitList(text)

        private fun splitList(text: String?): List<String> {
            if (text.isNullOrBlank()) return emptyList()
            return text.split(Regex("[,\\uFF0C\\s;\\uFF1B]+"))
                .map { it.trim() }
                .filter { it.isNotEmpty() }
        }

        /** extend 输入为 JSON 对象，转为 categoryContent 需要的 HashMap。 */
        @JvmStatic
        fun parseExtend(text: String?): HashMap<String, String>? {
            if (text.isNullOrBlank()) return null
            return try {
                val element = JsonParser.parseString(text)
                if (!element.isJsonObject) return null
                val obj = element.asJsonObject
                val map = HashMap<String, String>()
                for ((key, value) in obj.entrySet()) {
                    if (value.isJsonNull) continue
                    map[key] = if (value.isJsonPrimitive) value.asString else value.toString()
                }
                map.ifEmpty { null }
            } catch (ignored: Throwable) {
                null
            }
        }

        /**
         * 展示配置：raw 为用户/订阅原值；fixed 为模拟 fixContentPath() 后的值。
         * configUrl 为空时不调用 ConfigParser（避免依赖 App 上下文），fixed 直接等于 raw。
         */
        @JvmStatic
        fun describeConfig(bean: SourceBean, configUrl: String = ""): DebugConfigInfo {
            val rawApi = bean.api.orEmpty()
            val rawExt = bean.ext.orEmpty()
            val rawJar = bean.jar.orEmpty()
            val (fixedApi, fixedExt, fixedJar) = fixFields(rawApi, rawExt, rawJar, configUrl)
            return DebugConfigInfo(
                name = bean.name.orEmpty(),
                key = bean.key.orEmpty(),
                type = bean.type,
                rawApi = rawApi,
                rawExt = rawExt,
                rawJar = rawJar,
                fixedApi = fixedApi,
                fixedExt = fixedExt,
                fixedJar = fixedJar,
                engine = describeEngine(bean),
                timeoutSeconds = bean.playTimeoutSeconds(),
                drpyQueryProtected = isDrpyQueryProtected(fixedExt),
            )
        }

        private fun fixFields(api: String, ext: String, jar: String, configUrl: String): Triple<String, String, String> {
            if (configUrl.isBlank()) return Triple(api, ext, jar)
            return try {
                val json = Gson().toJson(
                    mapOf("api" to api, "ext" to ext, "jar" to jar),
                )
                val fixed = ConfigParser.fixContentPath(configUrl, json, Supplier { ApiConfig.localFileBase() })
                val obj: JsonObject = JsonParser.parseString(fixed).asJsonObject
                Triple(
                    jsonString(obj, "api", api),
                    jsonString(obj, "ext", ext),
                    jsonString(obj, "jar", jar),
                )
            } catch (th: Throwable) {
                AppLog.e("SourceDebugger fixContentPath failed: ${th.message}")
                Triple(api, ext, jar)
            }
        }

        /** ext 里 .js?query 中仍保留 ./ 或 ../，说明全局替换没有误伤 query 相对路径。 */
        @JvmStatic
        fun isDrpyQueryProtected(ext: String): Boolean {
            val q = ext.substringAfter('?', "")
            if (q.isEmpty()) return false
            if (!ext.contains(".js?")) return false
            return q.contains("../") || q.contains("./")
        }

        /** 纯文本轻量摘要：无 Android 依赖，用于回退与单测。 */
        @JvmStatic
        fun summarizeRaw(action: DebugAction, raw: String?): String {
            if (raw.isNullOrBlank()) return "空返回"
            val text = raw.trim()
            return try {
                val element = JsonParser.parseString(text)
                if (element.isJsonObject) {
                    val obj = element.asJsonObject
                    val list = obj.getAsJsonArray("list")
                    if (list != null && list.size() > 0) {
                        val names = (0 until minOf(list.size(), 8)).mapNotNull { i ->
                            jsonString(list[i].asJsonObject, "vod_name", "").ifBlank { null }
                        }
                        return "影片 ${list.size()} 条：" + names.joinToString("、")
                    }
                    val classes = jsonSortArray(obj)
                    if (classes != null && classes.size() > 0) {
                        val names = (0 until minOf(classes.size(), 8)).mapNotNull { i ->
                            jsonString(classes[i].asJsonObject, "sort_name", "").ifBlank { null }
                        }
                        return "分类 ${classes.size()} 个：" + names.joinToString("、")
                    }
                    if (action == DebugAction.PLAY) {
                        return "url=" + jsonString(obj, "url", "").take(120) +
                            " playUrl=" + jsonString(obj, "playUrl", "").take(80) +
                            " flag=" + jsonString(obj, "flag", "") +
                            " parse=" + jsonString(obj, "parse", "") +
                            " jx=" + jsonString(obj, "jx", "")
                    }
                    if (obj.has("msg")) return "msg=" + jsonString(obj, "msg", "")
                }
                text.take(200)
            } catch (ignored: Throwable) {
                when {
                    text.contains("<video") -> "XML 影片 " + count(text, "<video") + " 条"
                    text.contains("<class") || text.contains("<sort") ->
                        "XML 分类 " + count(text, "<sort") + " 个"
                    else -> text.take(200)
                }
            }
        }

        private fun jsonString(obj: JsonObject, key: String, fallback: String): String {
            val el = obj.get(key) ?: return fallback
            return if (el.isJsonNull) fallback else el.asString
        }

        private fun jsonSortArray(obj: JsonObject): com.google.gson.JsonArray? {
            val clazz = obj.get("class") ?: return null
            if (clazz.isJsonArray) {
                val arr = clazz.asJsonArray
                // 顶层 class 为数组时，sort 信息直接挂在元素上
                if (arr.size() > 0 && arr[0].isJsonObject && arr[0].asJsonObject.has("sort_name")) return arr
                return null
            }
            if (clazz.isJsonObject) return clazz.asJsonObject.getAsJsonArray("sort")
            return null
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

        /** 与 SpiderDebug.SENSITIVE 同口径（大小写不敏感子串）。 */
        private val SENSITIVE = arrayOf(
            "token", "cookie", "authorization", "headers", "password",
            "secret", "oauth", "x-client-id", "x-device-id", "sign=",
        )

        private val KV_PATTERN = Regex(
            "(?i)(\"(?:token|cookie|authorization|headers|password|secret|oauth|x-client-id|x-device-id|sign)\"\\s*:\\s*)" +
                "(\"(?:[^\"\\\\]|\\\\.)*\"|[^,}\\s]+)",
        )
        private val EQ_PATTERN = Regex(
            "(?i)\\b(token|cookie|authorization|password|secret|oauth|x-client-id|x-device-id|sign)=([^&\\s\"']+)",
        )
        private val BEARER_PATTERN = Regex("(?i)(Bearer\\s+)[A-Za-z0-9._~+/=-]+")

        /** 导出/展示前二次脱敏：key=value 与 JSON 字段值统一打码，纯敏感行整行打码。 */
        @JvmStatic
        fun redact(text: String): String {
            var out = KV_PATTERN.replace(text) { m ->
                val original = m.groupValues[2]
                m.groupValues[1] + if (original.startsWith("\"")) "\"***\"" else "***"
            }
            out = EQ_PATTERN.replace(out) { m -> m.groupValues[1] + "=***" }
            out = BEARER_PATTERN.replace(out) { m -> m.groupValues[1] + "***" }
            return out.lines().joinToString("\n") { line ->
                val lower = line.lowercase(java.util.Locale.ROOT)
                if (SENSITIVE.any { lower.contains(it) } && !lower.contains("***")) {
                    "*** 已隐藏敏感行 ***"
                } else {
                    line
                }
            }
        }

        /** 报告文本（导出用），全部字段已脱敏。 */
        @JvmStatic
        fun buildReport(request: DebugRequest, result: DebugResult): String {
            val bean = request.source
            return buildString {
                append("AVBox 源调试报告\n")
                append("时间：").append(java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date(result.finishedAt))).append('\n')
                append("源：").append(bean.name.orEmpty()).append(" (").append(bean.key.orEmpty()).append(")\n")
                append("引擎：").append(result.engine).append('\n')
                append("动作：").append(result.action.name).append('\n')
                append("状态：").append(if (result.ok) "成功" else "失败").append('\n')
                append("配置：api=").append(bean.api.orEmpty()).append(" ext=").append(bean.ext.orEmpty()).append(" jar=").append(bean.jar.orEmpty()).append('\n')
                append("参数：filter=").append(request.filter).append(" tid=").append(request.tid)
                    .append(" pg=").append(request.pg).append(" extend=").append(request.extend)
                    .append(" key=").append(request.key).append(" quick=").append(request.quick)
                    .append(" ids=").append(request.ids.joinToString(","))
                    .append(" flag=").append(request.flag).append(" id=").append(request.id)
                    .append(" vipFlags=").append(request.vipFlags.joinToString(","))
                    .append(" action=").append(request.actionArg).append('\n')
                append("步骤：").append(result.steps.joinToString(" | ") { "${it.name} ${it.elapsedMs}ms ${it.detail}" }).append('\n')
                append("\n[原始返回]\n").append(result.raw ?: "(空)").append('\n')
                append("\n[解析摘要]\n").append(result.parsedSummary ?: "(空)").append('\n')
                if (result.error != null) append("\n[异常]\n").append(result.error).append('\n')
                if (result.logExcerpt != null) append("\n[日志摘录]\n").append(result.logExcerpt).append('\n')
            }.let { redact(it) }
        }

        /** 临时源的独立 key，避免与真实站点 key 冲突。 */
        @JvmStatic
        fun tempKey(api: String, ext: String, jar: String): String {
            val raw = "$api|$ext|$jar"
            val digest = MessageDigest.getInstance("MD5").digest(raw.toByteArray(Charsets.UTF_8))
            val hex = digest.joinToString("") { "%02x".format(it) }
            return "debug_$hex"
        }

        /** 临时源类型归一，UI 传 JS / PY / JAR 的任意大小写别名。 */
        @JvmStatic
        fun normalizeTempKind(kind: String?): String = when (kind?.trim()?.uppercase(java.util.Locale.ROOT)) {
            "PY", "PYTHON", "PY3" -> "PY"
            "JAR", "CSP", "CSP_JAR" -> "JAR"
            else -> "JS"
        }

        @JvmStatic
        fun tempExtension(kind: String?): String = when (normalizeTempKind(kind)) {
            "PY" -> "py"
            "JAR" -> "jar"
            else -> "js"
        }

        @JvmStatic
        fun tempDefaultName(kind: String?): String = when (normalizeTempKind(kind)) {
            "PY" -> "debug-py"
            "JAR" -> "debug-jar"
            else -> "debug-js"
        }

        /**
         * 临时源无需手填名称：默认名 + api 短 hash，既省去输入又能在报告里区分不同来源。
         * seed 为空时退化为不带 hash 的默认名。
         */
        @JvmStatic
        fun tempDisplayName(kind: String?, seed: String): String {
            val base = tempDefaultName(kind)
            if (seed.isBlank()) return base
            val digest = MessageDigest.getInstance("MD5").digest(seed.toByteArray(Charsets.UTF_8))
            val hex = digest.joinToString("") { "%02x".format(it) }.take(6)
            return "$base-$hex"
        }

        /** 落盘文件名，digest 为内容/uri 的 md5 十六进制；只取前 12 位避免路径过长。 */
        @JvmStatic
        fun tempFileName(kind: String?, digestHex: String): String {
            val hex = digestHex.ifBlank { System.currentTimeMillis().toString() }.take(12)
            return "debug-${normalizeTempKind(kind).lowercase(java.util.Locale.ROOT)}-$hex.${tempExtension(kind)}"
        }

        /**
         * 由落盘绝对路径生成可直接填进 SourceBean 的 api。
         * - JS 走 clan://localhost/...，由 FileUtils.loadModule 经本机 /file/ 读取；
         * - Python 走 file://<绝对路径>，由 app.py downloadPlugin 特判；
         * - Jar 由调用方填 jar=file://<绝对路径>，api 仍是 csp_类名。
         */
        @JvmStatic
        fun tempApi(kind: String?, absolutePath: String, storageRoot: String): String {
            val path = absolutePath.trim()
            if (normalizeTempKind(kind) == "PY") return "file://$path"
            val rel = if (storageRoot.isNotBlank() && path.startsWith(storageRoot)) {
                path.substring(storageRoot.length).trimStart('/')
            } else {
                path.trimStart('/')
            }
            return "clan://localhost/$rel"
        }

        @JvmStatic
        fun tempJarPath(absolutePath: String): String = "file://${absolutePath.trim()}"

        private fun formatError(th: Throwable): String {
            val sw = java.io.StringWriter()
            th.printStackTrace(java.io.PrintWriter(sw))
            return sw.toString().take(2000)
        }
    }

    private data class Outcome<T>(
        val value: T?,
        val error: Throwable?,
        val timedOut: Boolean,
    )

    /** 带外部取消能力的单次调用：Future + cancel(true)，超时自动中断。 */
    private class DebugCall {

        @Volatile
        private var executor: ExecutorService? = null

        @Volatile
        private var future: Future<*>? = null

        @Volatile
        private var spider: Spider? = null

        fun <T> run(timeoutMs: Long, tag: String, spider: Spider?, task: Callable<T>): Outcome<T> {
            this.spider = spider
            val ex = Executors.newSingleThreadExecutor { r -> Thread(r, "source-debug") }
            executor = ex
            return try {
                val f = ex.submit(task)
                future = f
                val value = f.get(timeoutMs, TimeUnit.MILLISECONDS)
                Outcome(value, null, false)
            } catch (e: TimeoutException) {
                AppLog.i("$tag-timeout(${timeoutMs}ms)")
                future?.cancel(true)
                cancelSpider()
                Outcome(null, e, true)
            } catch (e: ExecutionException) {
                Outcome(null, e.cause ?: e, false)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                Outcome(null, e, false)
            } finally {
                ex.shutdown()
                executor = null
                future = null
                this.spider = null
            }
        }

        fun cancel() {
            future?.cancel(true)
            cancelSpider()
            executor?.shutdownNow()
        }

        private fun cancelSpider() {
            try {
                spider?.cancelByTag()
            } catch (th: Throwable) {
                AppLog.e("SourceDebugger cancelByTag failed: ${th.message}")
            }
        }
    }
}
