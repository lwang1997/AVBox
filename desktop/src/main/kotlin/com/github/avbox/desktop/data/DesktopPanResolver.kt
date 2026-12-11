package com.github.avbox.desktop.data

import com.github.avbox.osc.util.AppLog
import java.net.URLDecoder

/**
 * 网盘播放地址解析：把 jar 生成的「手机端代理地址」换成真实直链。
 *
 * jar 里 `Pan` 系爬虫播放网盘文件时，返回的是
 * `http://127.0.0.1:-1/proxy?do=pan&site=quark&shareId=…&fileId=…&fileToken=…` ——
 * 手机端由 App 内置的 `/proxy` 服务负责「转存 + 取 download_url + 带 Cookie 转发」。
 * 桌面端没有这个服务，直接丢给 mpv 必然 404（端口还是 -1，连 URI 都解析不了）。
 *
 * 好在 jar 自己带了解析能力：`merge.F.a.c(site, shareId, fileId, fileToken)`
 * 返回 `[直链, 线程数]`（夸克/UC 都是先转存到自己的临时目录再取 download_url）。
 * 这里通过 jar 的类加载器反射调用它，得到的地址配合 play 响应里的 header
 * （Cookie / Referer / UA）就能直接喂给 mpv，而且支持拖动进度。
 */
object DesktopPanResolver {

    /**
     * 解析结果：直链 + jar 建议的下载线程数。
     *
     * 手机端 jar 的 `merge.F.a.c(...)` 返回 `[直链, 线程数]`，线程数原本给内置代理（GO/Java
     * 多线程模式）用；桌面这边交给 [DesktopPanStream] 决定分段并发度。
     */
    data class Resolved(val url: String, val threads: Int)

    /** 是否是 jar 的网盘代理地址。 */
    fun isProxyUrl(url: String): Boolean =
        url.contains("/proxy?") && url.contains("do=pan")

    private const val RESOLVER_CLASS = "com.github.catvod.spider.merge.F.a"

    /**
     * 解析出真实直链；解析不了抛异常（由调用方转成用户可读的错误）。
     *
     * @param loader 该源所用 jar 的类加载器（[com.github.avbox.desktop.jarhost.DesktopJarSpiderLoader.classLoaderFor]）
     */
    fun resolve(url: String, loader: ClassLoader?): Resolved {
        if (loader == null) throw IllegalStateException("没有可用的 jar 类加载器")
        val site = queryParam(url, "site")
        val shareId = queryParam(url, "shareId")
        val fileId = queryParam(url, "fileId")
        val fileToken = queryParam(url, "fileToken")
        if (site.isEmpty() || fileId.isEmpty()) {
            throw IllegalStateException("代理地址缺少 site/fileId")
        }
        val result = try {
            val clazz = loader.loadClass(RESOLVER_CLASS)
            val method = clazz.getMethod(
                "c",
                String::class.java,
                String::class.java,
                String::class.java,
                String::class.java,
            )
            method.invoke(null, site, shareId, fileId, fileToken) as? Array<*>
        } catch (t: Throwable) {
            val cause = (t.cause ?: t).let { it.message ?: it.javaClass.simpleName }
            AppLog.e("echo-desktop pan resolve failed site=" + site + ": " + cause)
            throw IllegalStateException(cause, t)
        }
        val direct = result?.getOrNull(0) as? String
        if (direct.isNullOrBlank()) {
            AppLog.e("echo-desktop pan resolve empty site=" + site + " fileId=" + fileId)
            throw IllegalStateException("网盘没有返回直链（可能未登录、分享失效或需要转存失败）")
        }
        val threads = (result.getOrNull(1) as? Number)?.toInt()
            ?: (result.getOrNull(1) as? String)?.trim()?.toIntOrNull()
            ?: 0
        AppLog.i(
            "echo-desktop pan resolve ok site=" + site +
                " fileId=" + fileId.take(12) + " threads=" + threads +
                " url=" + direct.take(120),
        )
        return Resolved(direct, threads)
    }

    /** 从 URL 的 query 里取参数（不能用 `URI`：jar 给的端口是 `-1`）。 */
    private fun queryParam(url: String, key: String): String {
        val query = url.substringAfter('?', "")
        if (query.isEmpty()) return ""
        for (part in query.split('&')) {
            val index = part.indexOf('=')
            if (index <= 0) continue
            if (!part.substring(0, index).equals(key, ignoreCase = true)) continue
            return runCatching {
                URLDecoder.decode(part.substring(index + 1), "UTF-8")
            }.getOrDefault(part.substring(index + 1))
        }
        return ""
    }
}
