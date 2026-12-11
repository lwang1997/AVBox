package com.github.avbox.desktop.data

import com.github.avbox.desktop.DesktopPyProcess
import com.github.avbox.desktop.DesktopPyRuntime
import com.github.avbox.desktop.DesktopPySource
import com.github.avbox.osc.util.AppLog

/**
 * Python 爬虫桥的进程级单例宿主。
 *
 * 所有 [DesktopSourceClient] 实例共用同一个 CPython 子进程，避免多开进程；
 * 运行时从环境变量 `AVBOX_PYTHON` / `AVBOX_PY_RUNNER` 定位（不随包分发 python）。
 * 环境不具备时静默降级为 null，桌面端仍可用 HTTP / jar 源。
 */
object DesktopPyBridge {

    @Volatile
    private var source: DesktopPySource? = null

    @Volatile
    private var attempted = false

    /** 站点配置提供者，由配置仓库装配后回填，供 python 侧 local proxy 使用。 */
    @Volatile
    var sitesProvider: () -> List<Map<String, Any?>> = { emptyList() }

    /** 配置 api_url 基址，用于把 `./py/xxx.py` 解析成绝对 URL。 */
    @Volatile
    var apiBase: () -> String = { "" }

    /** 把相对插件路径拼到配置基址；绝对地址原样返回。 */
    private fun resolveApi(api: String): String {
        if (api.startsWith("http://", true) || api.startsWith("https://", true) ||
            api.startsWith("file:", true) || api.startsWith("clan://", true)
        ) return api
        val base = apiBase().trim()
        if (base.isEmpty()) return api
        return try {
            java.net.URI(base).resolve(api).toString()
        } catch (t: Throwable) {
            api
        }
    }

    fun get(): DesktopPySource? {
        source?.let { return it }
        if (attempted) return null
        synchronized(this) {
            if (attempted) return source
            attempted = true
            val runtime = DesktopPyRuntime.fromEnvironment()
            if (!runtime.isAvailable()) {
                AppLog.i("desktop py bridge disabled: python=" + runtime.pythonExecutable + " runner=" + runtime.runnerScript)
                return null
            }
            source = try {
                val process = runtime.createProcess { sitesProvider() }
                val created = DesktopPySource(process, resolveApi = { resolveApi(it) })
                process.localServer().proxy = { params -> created.proxyLocal(params) }
                created
            } catch (t: Throwable) {
                AppLog.e("desktop py bridge init failed: " + t.message, t)
                null
            }
            AppLog.i("desktop py bridge ready=" + (source != null))
            return source
        }
    }

    /** 配置变更后让 python 侧重建 host（插件/站点变化）。 */
    fun invalidate() {
        source?.invalidate()
    }
}
