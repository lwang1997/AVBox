package com.github.avbox.osc.util.update

import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.KVKeys
import com.github.avbox.osc.util.net.Http
import com.google.gson.JsonParser

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 更新加速前缀清单：直连 + 镜像前缀。
 *
 * 内置一份兜底，同时支持远端下发（24h 一次，结果落 KV 并缓存到进程内）。
 * 镜像失效时改 `update-mirrors.json` 即可，不必发版；远端拿不到就退回内置，
 * 所以不会比写死更差。
 *
 * 走热路径时不阻塞：本次用缓存/内置清单，过期清单在后台异步刷新，下次生效。
 *
 * 安全边界：远端只允许下发**前缀**（`https://xxx/`），最终地址恒为
 * `前缀 + GitHub 原始地址`，不能把用户引到任意下载源。
 */
object UpdateMirrors {

    private const val REPO = "lwang1997/AVBox"

    private const val TTL_MS = 24 * 60 * 60 * 1000L

    private const val CONFIG_TIMEOUT_MS = 5000L

    private const val MAX_PREFIXES = 8

    private const val MAX_PREFIX_LENGTH = 200

    /**
     * 内置兜底：2026-12-16 实测筛选（ghfast.top / hub.gitmirror.com / gh.llkk.cc / ghproxy.net 已失效移除）；
     * 2026-12-24 复测再剔除 gh-proxy.com（首包 28s、吞吐 9KB/s，下不动一个 67MB 的包）。
     */
    private val BUILT_IN = listOf(
        "https://cdn.gh-proxy.com/",
        "https://gh.nxnow.top/",
    )

    /**
     * 已知不可用前缀：[sanitize] 对**远端下发与本地 KV 缓存**一并过滤。
     * 只清内置清单不够——远端清单 24h 才刷新一次，旧缓存会把下架的镜像又带回来。
     */
    private val DENY = setOf("https://gh-proxy.com/")

    /** 配置源：必须独立于镜像本身，任一可用即可。 */
    private val CONFIG_URLS = listOf(
        "https://raw.githubusercontent.com/$REPO/main/update-mirrors.json",
        "https://cdn.jsdelivr.net/gh/$REPO@main/update-mirrors.json",
        "https://cdn.gh-proxy.com/https://raw.githubusercontent.com/$REPO/main/update-mirrors.json",
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var session: List<String>? = null

    @Volatile
    private var sessionAt: Long = 0L

    @Volatile
    private var refreshing: Boolean = false

    /**
     * 可用的前缀清单，首项恒为空串（GitHub 直连）。
     *
     * 只读缓存不阻塞：清单过期时在后台刷新，刷新完成后对后续检查生效。
     */
    suspend fun prefixes(): List<String> {
        val before = session
        if (before != null) {
            refreshIfStale()
            return before
        }
        val stored = readCache()
        val resolved = remembered(stored?.first ?: BUILT_IN)
        sessionAt = stored?.second ?: 0L
        refreshIfStale()
        return resolved
    }

    /** 只做前缀拼接：prefix 为空表示直连。 */
    fun join(prefix: String, url: String): String = if (prefix.isEmpty()) url else prefix + url

    private fun remembered(list: List<String>): List<String> {
        val merged = (listOf("") + list).distinct()
        session = merged
        return merged
    }

    /** 只有过期且当前没有在刷时才起一次后台任务，避免并发重复请求。 */
    private fun refreshIfStale() {
        if (System.currentTimeMillis() - sessionAt <= TTL_MS) return
        if (refreshing) return
        refreshing = true
        scope.launch {
            try {
                val remote = fetchRemote() ?: return@launch
                writeCache(remote)
                remembered(remote)
                sessionAt = System.currentTimeMillis()
            } finally {
                refreshing = false
            }
        }
    }

    private suspend fun fetchRemote(): List<String>? = coroutineScope {
        CONFIG_URLS
            .map { url ->
                async(Dispatchers.IO) {
                    runCatching {
                        withTimeoutOrNull(CONFIG_TIMEOUT_MS) { Http.once(url) }
                    }.getOrNull()
                }
            }
            .awaitAll()
            .firstNotNullOfOrNull { body -> sanitize(body) }
    }

    /** 解析并校验远端清单：只收 https 前缀，数量与长度都设上限。 */
    internal fun sanitize(body: String?): List<String>? {
        val text = body?.trim().orEmpty()
        if (text.isEmpty()) return null
        val array = runCatching {
            JsonParser.parseString(text).asJsonObject.getAsJsonArray("mirrors")
        }.getOrNull() ?: return null
        val prefixes = LinkedHashSet<String>()
        for (element in array) {
            if (!element.isJsonPrimitive) continue
            val prefix = runCatching { element.asString.trim() }.getOrNull().orEmpty()
            if (!prefix.startsWith("https://") || !prefix.endsWith("/")) continue
            if (prefix.length > MAX_PREFIX_LENGTH || prefix.contains(' ')) continue
            if (prefix in DENY) continue
            prefixes.add(prefix)
            if (prefixes.size >= MAX_PREFIXES) break
        }
        if (prefixes.isEmpty()) return null
        AppLog.i("echo-update mirrors parsed count=" + prefixes.size)
        return prefixes.toList()
    }

    private fun readCache(): Pair<List<String>, Long>? {
        val text = runCatching { KV.get<String>(KVKeys.UPDATE_MIRRORS) }.getOrNull() ?: return null
        val parsed = sanitize(text) ?: return null
        val at = runCatching { KV.get(KVKeys.UPDATE_MIRRORS_AT, 0L) }.getOrNull() ?: 0L
        return parsed to at
    }

    private fun writeCache(prefixes: List<String>) {
        val payload = prefixes.joinToString(prefix = "{\"mirrors\":[", postfix = "]}") { "\"" + it + "\"" }
        runCatching {
            KV.put(KVKeys.UPDATE_MIRRORS, payload)
            KV.put(KVKeys.UPDATE_MIRRORS_AT, System.currentTimeMillis())
        }
    }
}
