package com.github.avbox.desktop

import com.github.avbox.desktop.python.PyProcessDeadException
import com.github.avbox.desktop.python.PyReply
import com.github.avbox.desktop.python.PyTimeoutException
import com.github.avbox.osc.sourcedata.ProxyPayload
import com.github.avbox.osc.sourcedata.SpiderHost
import com.github.avbox.osc.util.AppLog
import org.json.JSONObject
import java.io.Closeable

private const val OP_DETAIL = "detail"

private const val DETAIL_NO_REPLY = "源服务无响应"

/**
 * detail / play 的单独超时。
 *
 * 站点脚本（如多多影视）在 `playerContent` 里要先拿解码参数、再请求站点解码接口，
 * 内部按 3 次重试 × 15 秒设计，实测一次 play 可能跑 40~50 秒。沿用 20 秒的通用
 * 请求超时会让 play 必然超时，而超时一旦触发重建就更糟（见 [DesktopSpiderHost.invoke]）。
 */
private const val DETAIL_TIMEOUT_MS = 45_000L
private const val PLAY_TIMEOUT_MS = 60_000L

/** detail/play 连续超时多少次判定 spider 实例卡死（需要重建）。 */
private const val MAX_CONSECUTIVE_TIMEOUTS = 2

class DesktopSpiderHost(
    private val process: DesktopPyProcess,
    private val siteKey: String,
    private val plugin: String,
    private val extend: String?,
    private val startName: String?,
    handle: String,
    private val requestTimeoutMs: Long = DesktopPyProcess.REQUEST_TIMEOUT_MS,
    private val proxyTimeoutMs: Long = DesktopPyProcess.PROXY_TIMEOUT_MS,
) : SpiderHost, Closeable {

    override val name: String?
        get() = startName

    override val key: String?
        get() = siteKey

    @Volatile
    private var handle: String = handle

    /**
     * 最近一次 detail 的入参。
     *
     * py 站点脚本把「当前影片」的解码状态（self._src_map / self._vod_name / _episode_map）
     * 存在 spider 实例里，play 依赖它。python 进程重启或 handle 失效后实例是全新的，
     * 状态全空 → play 解码失败。重建时用它把状态重放回来。
     */
    @Volatile
    private var lastDetailIds: List<String>? = null

    /**
     * 「当前这份解码状态是由哪个 handle 建立的」。
     *
     * 用于区分两种 play 解码失败：
     *  - `detailHandle == handle`：状态就是这个实例刚建的，没丢 → 失败是站点/线路自己拒绝
     *    （多多影视的 PO蓝光、ZJ4K 等就是这类），重建也没用，不要白花 10 秒；
     *  - `detailHandle != handle`：中间换过实例（进程重启 / handle 失效），状态确实没了
     *    → 才值得重建 + 重放 detail。
     */
    @Volatile
    private var detailHandle: String? = null

    /** 同一 handle 连续超时次数；达到阈值说明实例卡死，需要重建。 */
    private val consecutiveTimeouts = java.util.concurrent.atomic.AtomicInteger(0)

    /**
     * 重建 spider 实例并重放最近一次 detail，恢复脚本的解码状态。
     *
     * 返回 false 表示「不需要重建」：说明实例没换过，状态还在，解码失败是站点侧拒绝。
     */
    fun resetDecoderState(): Boolean {
        if (detailHandle != null && detailHandle == handle) return false
        return rebuild() != null
    }

    override fun home(filter: Boolean): String? = text("home", mapOf("filter" to filter))

    override fun homeVideo(): String? = text("homeVideo")

    override fun category(tid: String?, pg: String, filter: Boolean, extend: HashMap<String, String>?): String? =
        text("category", mapOf("tid" to tid, "page" to pg, "filter" to filter, "extend" to mapJson(extend)))

    override fun detail(ids: List<String>): String? {
        lastDetailIds = ids
        val result = text("detail", mapOf("ids" to ids))
        // detail 成功说明这份解码状态就是这个实例刚建立的
        if (result != null) detailHandle = handle
        return result
    }

    override fun search(key: String?, quick: Boolean): String? = text("search", mapOf("wd" to key, "quick" to quick))

    override fun play(flag: String?, id: String, vipFlags: List<String>?): String? =
        text("play", mapOf("flag" to flag, "id" to id, "vipFlags" to vipFlags.orEmpty()))

    override fun live(url: String?): String? = text("live", mapOf("url" to url))

    override fun action(action: String): String? = text("action", mapOf("action" to action))

    override fun manualVideoCheck(): Boolean = flag("manualVideoCheck")

    override fun isVideoFormat(url: String?): Boolean = flag("isVideoFormat", mapOf("url" to url.orEmpty()))

    override fun proxyLocal(params: Map<String, String>?): ProxyPayload? {
        val reply = attempt("proxy", { current ->
            mapOf("handle" to current, "params" to mapJson(params))
        }, proxyTimeoutMs) ?: run {
            AppLog.e(DesktopPyProcess.TAG, "py proxy null reply: $siteKey", null)
            return null
        }
        if (!reply.ok) {
            AppLog.e(DesktopPyProcess.TAG, "py proxy rejected: $siteKey ${reply.error}", null)
            if (isHandleGone(reply)) rebuild()
            return null
        }
        val list = reply.result as? List<*> ?: return null
        val status = (list.getOrNull(0) as? Number)?.toInt() ?: 200
        val mime = list.getOrNull(1)?.toString() ?: "application/octet-stream"
        val body = when (val payload = list.getOrNull(2)) {
            null -> ByteArray(0)
            is ByteArray -> payload
            else -> payload.toString().toByteArray(Charsets.UTF_8)
        }
        val headers = (list.getOrNull(3) as? Map<*, *>)?.entries?.associate { (headerKey, headerValue) ->
            headerKey.toString() to headerValue.toString()
        }
        return ProxyPayload(status, mime, body, headers)
    }

    override fun destroy() {
        process.destroySpider(handle)
    }

    override fun close() {
        destroy()
    }

    private fun text(op: String, extra: Map<String, Any?> = emptyMap()): String? {
        val reply = invoke(op, { current ->
            val params = LinkedHashMap<String, Any?>(extra)
            params["handle"] = current
            params
        }, timeoutFor(op)) ?: run {
            if (op == OP_DETAIL) DesktopDetailFailure.record(siteKey, DETAIL_NO_REPLY)
            return null
        }
        if (!reply.ok) {
            AppLog.d(DesktopPyProcess.TAG, "py $op failed: $siteKey ${reply.error}")
            if (op == OP_DETAIL) DesktopDetailFailure.record(siteKey, reply.error)
            return null
        }
        return reply.result as? String
    }

    /**
     * 布尔型 op（`manualVideoCheck` / `isVideoFormat`）：py 侧返回 JSON true/false。
     *
     * 用 [attempt] 而不是 [invoke]：这两个判定只是播放前的顺带一问，没必要为了它
     * 重建实例并重放 detail；真失败时随后的 play 会自己走重建路径。
     */
    private fun flag(op: String, extra: Map<String, Any?> = emptyMap()): Boolean {
        val reply = attempt(op, { current ->
            val params = LinkedHashMap<String, Any?>(extra)
            params["handle"] = current
            params
        }) ?: return false
        if (!reply.ok) return false
        return when (val value = reply.result) {
            is Boolean -> value
            is String -> value.trim().equals("true", true) || value.trim() == "1"
            is Number -> value.toInt() != 0
            else -> false
        }
    }

    /** 单个 op 的超时：detail/play 要等站点解码，不能按通用 20 秒掐断。 */
    private fun timeoutFor(op: String): Long = when (op) {
        OP_DETAIL -> DETAIL_TIMEOUT_MS
        "play" -> PLAY_TIMEOUT_MS
        else -> requestTimeoutMs
    }

    private fun invoke(
        op: String,
        params: (String) -> Map<String, Any?>,
        timeoutMs: Long = requestTimeoutMs,
    ): PyReply? {
        val first = attempt(op, params, timeoutMs)
        if (first != null && first.ok) return first
        // 超时/进程异常（first == null）**不重建**：
        // 重建会换掉整份 spider 实例，而 detail 建立的解码状态（脚本里的
        // self._src_map / self._vod_name / self._episode_map）都挂在原实例上。
        // 一旦重建，play 只能拿到空状态 → 解码失败 → 返回 parse=1 + 加密串 → 播不了。
        // 慢源的正确处理是让本次失败、用户重试，而不是把整个实例连同状态一起丢掉。
        if (first == null) return null
        // 只有 handle 真的不存在（python 进程重启过）才重建
        if (!isHandleGone(first)) return first
        val rebuilt = rebuild() ?: return first
        return attempt(op, params, timeoutMs)
    }

    private fun attempt(op: String, params: (String) -> Map<String, Any?>, timeoutMs: Long = requestTimeoutMs): PyReply? {
        val current = handle
        return try {
            val reply = process.call(op, params(current), timeoutMs)
            if (reply.ok) consecutiveTimeouts.set(0)
            reply
        } catch (timeout: PyTimeoutException) {
            AppLog.e(DesktopPyProcess.TAG, "py $op timeout: $siteKey", null)
            noteTimeout(op)
            null
        } catch (dead: PyProcessDeadException) {
            AppLog.e(DesktopPyProcess.TAG, "py $op dead: $siteKey", null)
            null
        } catch (th: Throwable) {
            AppLog.e(DesktopPyProcess.TAG, "py $op error: $siteKey", th)
            null
        }
    }

    /**
     * 连续超时兜底：单次超时保留 handle（状态还在，重试往往就好）；
     * 连续 [MAX_CONSECUTIVE_TIMEOUTS] 次说明这个 spider 实例已经卡死，
     * 它上面的锁会被永久占住，后续同 handle 的请求全部排队超时。
     * 这时才重建（重建会自动重放 detail 恢复状态）。
     */
    private fun noteTimeout(op: String) {
        if (op != OP_DETAIL && op != "play") return
        if (consecutiveTimeouts.incrementAndGet() < MAX_CONSECUTIVE_TIMEOUTS) return
        consecutiveTimeouts.set(0)
        AppLog.e(DesktopPyProcess.TAG, "py $op 连续超时，重建 spider: $siteKey", null)
        rebuild()
    }

    private fun rebuild(): String? {
        val started = process.startSpider(siteKey, plugin, extend) ?: return null
        handle = started.handle
        detailHandle = null
        // 新实例是空状态：把上次 detail 重放一遍，让脚本重新建立 _src_map/_vod_name/
        // _episode_map。否则 play 会在空状态上解码失败（返回 parse=1 + 加密串）。
        // 失败不影响重建本身（detail 也可能真的取不到），交给后续请求按需重试。
        val ids = lastDetailIds
        if (ids != null) {
            runCatching {
                val replay = process.call(OP_DETAIL, mapOf("handle" to started.handle, "ids" to ids), DETAIL_TIMEOUT_MS)
                // 重放成功 = 新实例已经握有解码状态，再解码失败就属于站点侧拒绝，不必再重建
                if (replay.ok) detailHandle = started.handle
            }.onFailure { AppLog.d(DesktopPyProcess.TAG, "py detail replay failed: $siteKey ${it.message}") }
        }
        return started.handle
    }

    private fun isHandleGone(reply: PyReply): Boolean {
        return reply.error?.contains("unknown handle") == true
    }

    private fun mapJson(map: Map<String, String>?): String {
        val json = JSONObject()
        map?.forEach { (entryKey, value) ->
            json.put(entryKey, value)
        }
        return json.toString()
    }
}
