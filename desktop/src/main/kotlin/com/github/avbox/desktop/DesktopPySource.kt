package com.github.avbox.desktop

import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.sourcedata.ProxyPayload
import com.github.avbox.osc.sourcedata.SpiderHost
import com.github.avbox.osc.util.AppLog
import java.io.Closeable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

class DesktopPySource(
    private val process: DesktopPyProcess,
    /** 把 `./py/xxx.py` 这类相对插件路径解析成绝对 URL；默认原样返回。 */
    private val resolveApi: (String) -> String = { it },
) : Closeable {

    private val hosts = ConcurrentHashMap<String, DesktopSpiderHost>()

    private val generation = AtomicLong(0)

    private val createLock = Any()

    @Volatile
    private var lastKey: String? = null

    fun generation(): Long = generation.get()

    fun process(): DesktopPyProcess = process

    fun invalidate() {
        generation.incrementAndGet()
        val stale = ArrayList(hosts.values)
        hosts.clear()
        for (host in stale) {
            runCatching { host.close() }
        }
    }

    fun get(bean: SourceBean): SpiderHost? {
        val rawApi = bean.api?.trim().orEmpty()
        if (!rawApi.contains(".py")) return null
        val plugin = resolveApi(rawApi)
        if (plugin.isEmpty()) return null
        val siteKey = bean.key
        if (siteKey.isNullOrEmpty()) return null

        val startGeneration = generation.get()
        hosts[siteKey]?.let { host ->
            if (generation.get() == startGeneration) {
                lastKey = siteKey
                return host
            }
            hosts.remove(siteKey)
            runCatching { host.close() }
        }

        synchronized(createLock) {
            hosts[siteKey]?.let { existing ->
                if (generation.get() == startGeneration) {
                    lastKey = siteKey
                    return existing
                }
            }
            val started = process.startSpider(siteKey, plugin, bean.ext)
            if (started == null) {
                AppLog.e(DesktopPyProcess.TAG, "py source unavailable: $siteKey", null)
                return null
            }
            val host = DesktopSpiderHost(process, siteKey, plugin, bean.ext, started.name, started.handle)
            if (generation.get() != startGeneration) {
                runCatching { host.close() }
                return null
            }
            lastKey = siteKey
            hosts[siteKey] = host
            AppLog.i("py source ready: $siteKey")
            return host
        }
    }

    fun proxyLocal(params: Map<String, String>): ProxyPayload? {
        val key = lastKey ?: hosts.keys.firstOrNull() ?: return null
        val host = hosts[key] ?: return null
        return host.proxyLocal(params)
    }

    override fun close() {
        invalidate()
        process.close()
    }
}
